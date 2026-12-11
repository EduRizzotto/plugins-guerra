package com.eduardo.teams.manager;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.voice.TeamVoicechatIntegration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Gerencia todos os times, convites pendentes, persistencia em YAML e exibicao de tags.
 */
public class TeamManager {

    public enum PromptType {
        CREATE_TEAM,
        CHANGE_TAG
    }

    private final TeamsPlugin plugin;
    private final Map<String, Team> teamsByName = new LinkedHashMap<>();
    private final Map<UUID, Team> playerTeamMap = new HashMap<>();
    // Mapa de Jogador Convidado -> Nome do Time (em minusculo)
    private final Map<UUID, String> pendingInvites = new HashMap<>();
    // Mapa de Jogador -> Acao aguardando digitacao no chat (via GUI)
    private final Map<UUID, PromptType> chatPrompts = new HashMap<>();

    // Estatisticas de PvP por jogador (UUID -> [kills, deaths])
    public record PlayerStats(int kills, int deaths) {}
    private record CombatTag(UUID attackerId, long timestamp) {}

    public static final int POINTS_PVP_KILL = 20;
    public static final int POINTS_PVP_DEATH_LOSS = 20;
    public static final int POINTS_AIRDROP_FIRST = 15;
    public static final int POINTS_HUNT_KILL_PREY = 50;
    public static final int POINTS_HUNT_SURVIVE = 40;
    public static final int POINTS_RELIC_WIN = 60;
    public static final int POINTS_KOTH_WIN = 50;
    public static final int POINTS_CONVOY_WIN = 80;
    public static final int POINTS_CONVOY_PARTIAL = 30;
    public static final int POINTS_METEOR_CORE = 1;
    public static final int POINTS_METEOR_CENTRAL_CORE = 5;
    public static final int POINTS_SABOTAGE_DETONATE = 75;
    public static final int POINTS_SABOTAGE_DEFUSE = 38;
    public static final int POINTS_BLOODMOON_ESSENCE = 3;
    public static final int POINTS_HORSE_RACE_1ST = 70;
    public static final int POINTS_HORSE_RACE_2ND = 50;
    public static final int POINTS_HORSE_RACE_3RD = 35;
    public static final int POINTS_BOAT_RACE_1ST = 45;
    public static final int POINTS_BOAT_RACE_2ND = 30;
    public static final int POINTS_BOAT_RACE_3RD = 20;
    public static final int POINTS_BANK_LOCK = 5;
    public static final int POINTS_BANK_VAULT = 45;
    public static final int POINTS_SPIDER_TOP_DAMAGE = 40;
    public static final int POINTS_SPIDER_SECOND_DAMAGE = 20;
    public static final int POINTS_SPIDER_LAST_HIT = 15;
    public static final int POINTS_SPIDER_MINION = 1;
    public static final int POINTS_SKY_TARGET_NORMAL = 4;
    public static final int POINTS_SKY_TARGET_BOSS = 18;
    public static final int BOUNTY_STREAK_3 = 10;
    public static final int BOUNTY_STREAK_5 = 20;
    public static final int BOUNTY_STREAK_8 = 35;
    public static final int BOUNTY_STREAK_10 = 50;
    public static final int POINTS_BATTLE_ROYALE_WIN = 500;

    private static final long COMBAT_TAG_DURATION_MS = 15_000L;
    private static final long PVP_KILL_COOLDOWN_MS = 5L * 60L * 1000L; // 5 minutos por vitima
    private final Map<UUID, PlayerStats> playerStatsMap = new HashMap<>();
    private final Map<UUID, Integer> playerKillStreaks = new HashMap<>();
    private boolean streaksMigrated = false;
    private final Map<UUID, CombatTag> lastDamageMap = new HashMap<>();
    // Mapa victimUUID -> ultimo killer resolvido no PlayerDeathEvent (valido por 5s para HuntListener e QuestListener)
    private final Map<UUID, CombatTag> lastResolvedKillerMap = new HashMap<>();
    // Mapa "killerUUID:victimUUID" -> timestamp do ultimo abate que concedeu pontos e quest
    private final Map<String, Long> pvpKillCooldownMap = new HashMap<>();
    // Mapa "killerUUID:victimUUID" -> se o ultimo abate processado concedeu recompensa (para sincronizar com QuestListener)
    private final Map<String, Boolean> lastKillRewardedMap = new HashMap<>();
    // Nomes de jogadores (em minusculo) autorizados via /leader add <nome> a criar times
    private final Set<String> authorizedLeaders = new LinkedHashSet<>();

    private File storageFile;
    private FileConfiguration storageConfig;
    private TeamVoicechatIntegration voicechatIntegration;
    private BaseManager baseManager;

    public TeamManager(TeamsPlugin plugin) {
        this.plugin = plugin;
        loadTeams();
    }

    public void setBaseManager(BaseManager baseManager) {
        this.baseManager = baseManager;
        if (baseManager != null) {
            for (BaseManager.TeamBase base : new ArrayList<>(baseManager.getAllBases())) {
                if (getTeamByName(base.getTeamKey()) == null && getTeamByName(base.getTeamDisplayName()) == null) {
                    baseManager.removeBase(base.getTeamKey());
                }
            }
        }
    }

    public void setVoicechatIntegration(TeamVoicechatIntegration voicechatIntegration) {
        this.voicechatIntegration = voicechatIntegration;
    }

    public TeamVoicechatIntegration getVoicechatIntegration() {
        return voicechatIntegration;
    }

    public Collection<Team> getAllTeams() {
        return Collections.unmodifiableCollection(teamsByName.values());
    }

    public boolean canCreateTeam(Player player) {
        if (player == null) {
            return false;
        }
        return player.isOp()
                || player.hasPermission("teams.admin")
                || isAuthorizedLeader(player.getName());
    }

    public boolean isAuthorizedLeader(String playerName) {
        if (playerName == null || playerName.isBlank()) {
            return false;
        }
        return authorizedLeaders.contains(playerName.trim().toLowerCase(Locale.ROOT));
    }

    public boolean addAuthorizedLeader(String playerName) {
        if (playerName == null || playerName.isBlank()) {
            return false;
        }
        boolean added = authorizedLeaders.add(playerName.trim().toLowerCase(Locale.ROOT));
        if (added) {
            saveTeams();
        }
        return added;
    }

    public boolean removeAuthorizedLeader(String playerName) {
        if (playerName == null || playerName.isBlank()) {
            return false;
        }
        boolean removed = authorizedLeaders.remove(playerName.trim().toLowerCase(Locale.ROOT));
        if (removed) {
            saveTeams();
        }
        return removed;
    }

    public Set<String> getAuthorizedLeaders() {
        return Collections.unmodifiableSet(authorizedLeaders);
    }

    public Team getTeamByName(String name) {
        if (name == null) {
            return null;
        }
        return teamsByName.get(name.toLowerCase(Locale.ROOT));
    }

    public Team getPlayerTeam(UUID playerId) {
        return playerTeamMap.get(playerId);
    }

    public boolean isSameTeam(UUID playerA, UUID playerB) {
        if (playerA == null || playerB == null || playerA.equals(playerB)) {
            return false;
        }
        Team teamA = playerTeamMap.get(playerA);
        return teamA != null && teamA.equals(playerTeamMap.get(playerB));
    }

    public boolean isTagTaken(String tag) {
        for (Team t : teamsByName.values()) {
            if (t.getTag().equalsIgnoreCase(tag)) {
                return true;
            }
        }
        return false;
    }

    public Team createTeam(String name, String tag, UUID leaderId) {
        Team team = new Team(name, tag, NamedTextColor.AQUA, leaderId);
        teamsByName.put(name.toLowerCase(Locale.ROOT), team);
        playerTeamMap.put(leaderId, team);
        pendingInvites.remove(leaderId);
        updatePlayerDisplay(Bukkit.getPlayer(leaderId));
        if (voicechatIntegration != null) {
            voicechatIntegration.ensureTeamGroup(team);
        }
        saveTeams();
        return team;
    }

    public void disbandTeam(Team team) {
        if (voicechatIntegration != null) {
            voicechatIntegration.removeTeamGroup(team);
        }
        if (baseManager != null) {
            baseManager.removeBase(team.getName());
        }
        unregisterScoreboardTeam(team);
        teamsByName.remove(team.getName().toLowerCase(Locale.ROOT));
        for (UUID memberId : team.getMembers()) {
            playerTeamMap.remove(memberId);
            updatePlayerDisplay(Bukkit.getPlayer(memberId));
        }
        pendingInvites.values().removeIf(invitedTeam -> invitedTeam.equalsIgnoreCase(team.getName()));
        saveTeamsSoon();
    }

    public void addMember(Team team, UUID playerId) {
        team.addMember(playerId);
        playerTeamMap.put(playerId, team);
        pendingInvites.remove(playerId);
        updatePlayerDisplay(Bukkit.getPlayer(playerId));
        saveTeamsSoon();
    }

    public void removeMember(Team team, UUID playerId) {
        if (voicechatIntegration != null) {
            voicechatIntegration.disconnectFromTeamGroup(team, playerId);
        }
        team.removeMember(playerId);
        playerTeamMap.remove(playerId);
        updatePlayerDisplay(Bukkit.getPlayer(playerId));
        saveTeamsSoon();
    }

    public void invitePlayer(Team team, UUID targetId) {
        pendingInvites.put(targetId, team.getName().toLowerCase(Locale.ROOT));
    }

    public Team getPendingInvite(UUID playerId) {
        String teamKey = pendingInvites.get(playerId);
        return teamKey != null ? teamsByName.get(teamKey) : null;
    }

    public void clearInvite(UUID playerId) {
        pendingInvites.remove(playerId);
    }

    public void setChatPrompt(UUID playerId, PromptType promptType) {
        if (promptType == null) {
            chatPrompts.remove(playerId);
        } else {
            chatPrompts.put(playerId, promptType);
        }
    }

    public PromptType consumeChatPrompt(UUID playerId) {
        return chatPrompts.remove(playerId);
    }

    public PlayerStats getPlayerStats(UUID playerId) {
        return playerStatsMap.getOrDefault(playerId, new PlayerStats(0, 0));
    }

    public int getKillStreak(UUID playerId) {
        return playerId != null ? playerKillStreaks.getOrDefault(playerId, 0) : 0;
    }

    public int getBountyPointsForStreak(int streak) {
        if (streak >= 10) return BOUNTY_STREAK_10;
        if (streak >= 8) return BOUNTY_STREAK_8;
        if (streak >= 5) return BOUNTY_STREAK_5;
        if (streak >= 3) return BOUNTY_STREAK_3;
        return 0;
    }

    public int getPlayerBountyPoints(UUID playerId) {
        return getBountyPointsForStreak(getKillStreak(playerId));
    }

    public String getStreakTitle(int streak) {
        if (streak >= 10) return "👑 Deus da Guerra";
        if (streak >= 8) return "💀 Lendário";
        if (streak >= 5) return "⚡ Imparável";
        if (streak >= 3) return "🔥 Em Chamas";
        return "";
    }

    public Map<UUID, Integer> getActiveBountyStreaks() {
        Map<UUID, Integer> result = new LinkedHashMap<>();
        for (Map.Entry<UUID, Integer> entry : playerKillStreaks.entrySet()) {
            if (entry.getValue() >= 3) {
                result.put(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    public void resetKillStreakOnNonPvpDeath(UUID victimId, String victimName) {
        if (victimId == null) {
            return;
        }
        int prevStreak = playerKillStreaks.getOrDefault(victimId, 0);
        if (prevStreak > 0) {
            playerKillStreaks.remove(victimId);
            saveTeamsSoon();
            if (prevStreak >= 3) {
                Bukkit.broadcast(Component.text("💀 [KILL STREAK] ", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                        .append(Component.text(victimName != null ? victimName : "Um jogador", NamedTextColor.YELLOW, TextDecoration.BOLD))
                        .append(Component.text(" morreu e perdeu sua sequência de " + prevStreak + " kills (recompensa encerrada).", NamedTextColor.GRAY)));
            }
        }
    }

    public int getTeamPoints(Team team) {
        return team != null ? team.getPoints() : 0;
    }

    /**
     * Adiciona pontos permanentes para uma equipe, avisa os membros online e salva no arquivo.
     * Mesmo que um jogador saia do time depois, esses pontos permanecem na equipe.
     */
    public void awardTeamPoints(Team team, int pointsToAdd, String reason) {
        if (team == null || pointsToAdd <= 0) {
            return;
        }
        team.addPoints(pointsToAdd);
        saveTeams();

        Component msg = Component.text("⭐ [+" + pointsToAdd + " pts] ", NamedTextColor.GOLD)
                .append(Component.text(reason + " ", NamedTextColor.YELLOW))
                .append(Component.text("(Total da equipe: " + team.getPoints() + " pts)", NamedTextColor.GREEN));

        for (UUID memberId : team.getMembers()) {
            Player member = Bukkit.getPlayer(memberId);
            if (member != null && member.isOnline()) {
                member.sendMessage(msg);
            }
        }
    }

    public int getTeamTotalKills(Team team) {
        if (team == null) {
            return 0;
        }
        return team.getTeamKills();
    }

    public int getTeamTotalDeaths(Team team) {
        if (team == null) {
            return 0;
        }
        return team.getTeamDeaths();
    }

    /**
     * Registra que 'attackerId' entrou em combate PvP com 'victimId' (15 segundos).
     */
    public void recordPvpDamage(UUID victimId, UUID attackerId) {
        if (victimId == null || attackerId == null || victimId.equals(attackerId)) {
            return;
        }
        lastDamageMap.put(victimId, new CombatTag(attackerId, System.currentTimeMillis()));
    }

    /**
     * Consulta o oponente recente em combate PvP (ultimos 15s) sem remover a tag.
     */
    public UUID getRecentPvpAttacker(UUID playerId) {
        if (playerId == null) {
            return null;
        }
        CombatTag tag = lastDamageMap.get(playerId);
        if (tag == null) {
            return null;
        }
        if (System.currentTimeMillis() - tag.timestamp() <= COMBAT_TAG_DURATION_MS) {
            return tag.attackerId();
        }
        lastDamageMap.remove(playerId);
        return null;
    }

    /**
     * Retorna quantos segundos faltam para a tag de combate PvP expirar (0 se fora de combate).
     */
    public int getCombatRemainingSeconds(UUID playerId) {
        if (playerId == null) {
            return 0;
        }
        CombatTag tag = lastDamageMap.get(playerId);
        if (tag == null) {
            return 0;
        }
        long elapsed = System.currentTimeMillis() - tag.timestamp();
        long remainingMs = COMBAT_TAG_DURATION_MS - elapsed;
        if (remainingMs <= 0L) {
            lastDamageMap.remove(playerId);
            return 0;
        }
        return (int) Math.ceil(remainingMs / 1000.0);
    }

    /**
     * Remove a tag de combate de um jogador.
     */
    public void clearCombatTag(UUID playerId) {
        if (playerId != null) {
            lastDamageMap.remove(playerId);
        }
    }

    /**
     * Remove a tag de combate de 'playerId' apenas se o ultimo oponente registrado for 'opponentId'.
     */
    public void clearCombatTagIfOpponent(UUID playerId, UUID opponentId) {
        if (playerId == null || opponentId == null) {
            return;
        }
        CombatTag tag = lastDamageMap.get(playerId);
        if (tag != null && opponentId.equals(tag.attackerId())) {
            lastDamageMap.remove(playerId);
        }
    }

    /**
     * Retorna uma copia dos UUIDs atualmente com registro no mapa de combate PvP.
     */
    public List<UUID> getTrackedCombatPlayerIds() {
        return new ArrayList<>(lastDamageMap.keySet());
    }

    /**
     * Retorna o ultimo jogador que atacou a vitima nos ultimos 15 segundos (e limpa o registro).
     */
    public UUID consumeRecentPvpAttacker(UUID victimId) {
        CombatTag tag = lastDamageMap.remove(victimId);
        if (tag == null) {
            return null;
        }
        if (System.currentTimeMillis() - tag.timestamp() <= COMBAT_TAG_DURATION_MS) {
            return tag.attackerId();
        }
        return null;
    }

    /**
     * Registra o assassino efetivo resolvido pelo CombatListener durante o PlayerDeathEvent
     * (incluindo kills indiretas por queda/void/combat-log apos 5s) para que HuntListener
     * e QuestListener possam consultar no mesmo evento mesmo apos o consumo da tag de 15s.
     */
    public void recordResolvedPvpKiller(UUID victimId, UUID killerId) {
        if (victimId == null) {
            return;
        }
        if (killerId == null || killerId.equals(victimId)) {
            lastResolvedKillerMap.remove(victimId);
            return;
        }
        lastResolvedKillerMap.put(victimId, new CombatTag(killerId, System.currentTimeMillis()));
    }

    /**
     * Retorna o assassino resolvido recentemente (ultimos 5s) para esta vitima, sem consumir.
     */
    public UUID getResolvedPvpKiller(UUID victimId) {
        if (victimId == null) {
            return null;
        }
        CombatTag tag = lastResolvedKillerMap.get(victimId);
        if (tag == null) {
            return null;
        }
        if (System.currentTimeMillis() - tag.timestamp() <= 5_000L) {
            return tag.attackerId();
        }
        lastResolvedKillerMap.remove(victimId);
        return null;
    }

    private String toKillPairKey(UUID killerId, UUID victimId) {
        return killerId + ":" + victimId;
    }

    /**
     * Verifica se o assassino esta em cooldown de 5 minutos para ganhar pontos/progresso de quest sobre esta mesma vitima.
     */
    public boolean isPvpKillOnCooldown(UUID killerId, UUID victimId) {
        return getPvpKillCooldownRemainingSeconds(killerId, victimId) > 0;
    }

    /**
     * Retorna quantos segundos faltam para o cooldown de 5 minutos entre (killerId -> victimId) expirar.
     */
    public int getPvpKillCooldownRemainingSeconds(UUID killerId, UUID victimId) {
        if (killerId == null || victimId == null) {
            return 0;
        }
        String key = toKillPairKey(killerId, victimId);
        Long lastTimestamp = pvpKillCooldownMap.get(key);
        if (lastTimestamp == null) {
            return 0;
        }
        long elapsed = System.currentTimeMillis() - lastTimestamp;
        long remainingMs = PVP_KILL_COOLDOWN_MS - elapsed;
        if (remainingMs <= 0L) {
            pvpKillCooldownMap.remove(key);
            return 0;
        }
        return (int) Math.ceil(remainingMs / 1000.0);
    }

    /**
     * Informa se o abate recem-processado em recordPvpKillAndDeath concedeu pontos/recompensa
     * (usado pelo QuestListener no mesmo evento de morte).
     */
    public boolean wasLastKillRewarded(UUID killerId, UUID victimId) {
        if (killerId == null || victimId == null) {
            return false;
        }
        return lastKillRewardedMap.getOrDefault(toKillPairKey(killerId, victimId), false);
    }

    /**
     * Contabiliza 1 kill para o assassino e 1 morte para a vitima (em PvP entre equipes diferentes),
     * somando +20 pontos na equipe do assassino e descontando -10 pontos da equipe da vitima.
     * Ambos os jogadores devem pertencer a times diferentes (jogadores sem time ou do mesmo time nao contam).
     * Possui cooldown de 5 minutos para o mesmo par (assassino -> vitima).
     */
    public void recordPvpKillAndDeath(UUID killerId, UUID victimId) {
        if (killerId == null || victimId == null || killerId.equals(victimId)) {
            return;
        }

        String pairKey = toKillPairKey(killerId, victimId);
        Team killerTeam = getPlayerTeam(killerId);
        Team victimTeam = getPlayerTeam(victimId);

        // A contagem de PvP e pontuacao so ocorre se AMBOS tiverem time e forem de times diferentes
        if (killerTeam == null || victimTeam == null || killerTeam.equals(victimTeam)) {
            lastKillRewardedMap.put(pairKey, false);
            return;
        }

        Player killerPlayer = Bukkit.getPlayer(killerId);
        Player victimPlayer = Bukkit.getPlayer(victimId);
        String killerName = killerPlayer != null ? killerPlayer.getName() : "inimigo";
        String victimName = victimPlayer != null ? victimPlayer.getName() : "inimigo";

        int remainingSec = getPvpKillCooldownRemainingSeconds(killerId, victimId);
        if (remainingSec > 0) {
            lastKillRewardedMap.put(pairKey, false);
            if (playerKillStreaks.remove(victimId) != null) {
                saveTeamsSoon();
            }
            if (killerPlayer != null && killerPlayer.isOnline()) {
                int mins = remainingSec / 60;
                int secs = remainingSec % 60;
                String timeStr = mins > 0 ? (mins + "m " + secs + "s") : (secs + "s");
                killerPlayer.sendMessage(Component.text("⏳ Voce ja abateu " + victimName + " nos ultimos 5 minutos! Pontos de PvP e progresso de quest contra este jogador estarao disponiveis novamente em " + timeStr + ".", NamedTextColor.RED));
            }
            return;
        }

        pvpKillCooldownMap.put(pairKey, System.currentTimeMillis());
        lastKillRewardedMap.put(pairKey, true);

        // Captura e encerra o streak da vitima antes de atualizar
        int victimPreviousStreak = playerKillStreaks.getOrDefault(victimId, 0);
        int claimedBounty = getBountyPointsForStreak(victimPreviousStreak);
        playerKillStreaks.remove(victimId);

        // 1. Atualiza estatisticas e +20 pontos do time do assassino
        PlayerStats killerStats = getPlayerStats(killerId);
        playerStatsMap.put(killerId, new PlayerStats(killerStats.kills() + 1, killerStats.deaths()));
        updatePlayerDisplay(killerPlayer);

        killerTeam.incrementTeamKills();
        killerTeam.addPoints(POINTS_PVP_KILL);
        Component killerMsg = Component.text("⭐ [+" + POINTS_PVP_KILL + " pts] ", NamedTextColor.GOLD)
                .append(Component.text("Abate PvP sobre " + victimName + " ", NamedTextColor.YELLOW))
                .append(Component.text("(Total da equipe: " + killerTeam.getPoints() + " pts)", NamedTextColor.GREEN));
        for (UUID memberId : killerTeam.getMembers()) {
            Player m = Bukkit.getPlayer(memberId);
            if (m != null && m.isOnline()) {
                m.sendMessage(killerMsg);
            }
        }

        // 1b. Resgate de Recompensa (Bounty) caso a vitima estivesse em Kill Streak >= 3
        if (claimedBounty > 0) {
            killerTeam.addPoints(claimedBounty);
            Bukkit.broadcast(Component.text("💀 [RECOMPENSA] ", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                    .append(killerTeam.getFormattedTag())
                    .append(Component.text(" " + killerName, NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" encerrou a sequência de ", NamedTextColor.WHITE))
                    .append(Component.text(victimPreviousStreak + " kills", NamedTextColor.RED, TextDecoration.BOLD))
                    .append(Component.text(" de ", NamedTextColor.WHITE))
                    .append(victimTeam.getFormattedTag())
                    .append(Component.text(" " + victimName, NamedTextColor.WHITE, TextDecoration.BOLD))
                    .append(Component.text(" e resgatou ", NamedTextColor.WHITE))
                    .append(Component.text("+" + claimedBounty + " pts extras!", NamedTextColor.GOLD, TextDecoration.BOLD)));
            if (killerPlayer != null && killerPlayer.isOnline()) {
                killerPlayer.playSound(killerPlayer.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.9f, 1.15f);
            }
        }

        // 1c. Sobe o Kill Streak do assassino e anuncia novos patamares de recompensa
        int newKillerStreak = playerKillStreaks.getOrDefault(killerId, 0) + 1;
        playerKillStreaks.put(killerId, newKillerStreak);
        if (newKillerStreak == 3 || newKillerStreak == 5 || newKillerStreak == 8 || newKillerStreak == 10
                || (newKillerStreak > 10 && newKillerStreak % 5 == 0)) {
            int nextBounty = getBountyPointsForStreak(newKillerStreak);
            String title = getStreakTitle(newKillerStreak);
            Bukkit.broadcast(Component.text("🔥 [KILL STREAK] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(killerTeam.getFormattedTag())
                    .append(Component.text(" " + killerName, NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" atingiu ", NamedTextColor.WHITE))
                    .append(Component.text(newKillerStreak + " kills seguidas ", NamedTextColor.RED, TextDecoration.BOLD))
                    .append(Component.text("(" + title + ")! ", NamedTextColor.GOLD))
                    .append(Component.text("Recompensa pela cabeça: +" + nextBounty + " pts!", NamedTextColor.AQUA, TextDecoration.BOLD)));
            if (newKillerStreak >= 5) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.playSound(p.getLocation(), newKillerStreak >= 8 ? Sound.ENTITY_WITHER_SPAWN : Sound.ENTITY_PLAYER_LEVELUP,
                            SoundCategory.MASTER, 0.35f, 1.3f);
                }
            }
        }

        // 2. Atualiza estatisticas e -10 pontos do time da vitima
        PlayerStats victimStats = getPlayerStats(victimId);
        playerStatsMap.put(victimId, new PlayerStats(victimStats.kills(), victimStats.deaths() + 1));
        updatePlayerDisplay(victimPlayer);

        victimTeam.incrementTeamDeaths();
        victimTeam.addPoints(-POINTS_PVP_DEATH_LOSS);
        Component victimMsg = Component.text("💀 [-" + POINTS_PVP_DEATH_LOSS + " pts] ", NamedTextColor.RED)
                .append(Component.text(victimName + " foi abatido por " + killerName + " ", NamedTextColor.YELLOW))
                .append(Component.text("(Total da equipe: " + victimTeam.getPoints() + " pts)", NamedTextColor.GOLD));
        for (UUID memberId : victimTeam.getMembers()) {
            Player m = Bukkit.getPlayer(memberId);
            if (m != null && m.isOnline()) {
                m.sendMessage(victimMsg);
            }
        }

        saveTeamsSoon();
    }

    /**
     * Formata o sufixo [kills, mortes] para exibicao no Tab e menus.
     */
    public Component formatStatsBracket(int kills, int deaths) {
        return Component.text("[", NamedTextColor.GRAY)
                .append(Component.text(String.valueOf(kills), NamedTextColor.GREEN))
                .append(Component.text(", ", NamedTextColor.GRAY))
                .append(Component.text(String.valueOf(deaths), NamedTextColor.RED))
                .append(Component.text("]", NamedTextColor.GRAY));
    }

    /**
     * Atualiza o nome do jogador na Tablist com a tag colorida do time e [kills, mortes].
     */
    public void updatePlayerDisplay(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        PlayerStats stats = getPlayerStats(player.getUniqueId());
        Component statsSuffix = Component.text(" ").append(formatStatsBracket(stats.kills(), stats.deaths()));

        Team team = getPlayerTeam(player.getUniqueId());
        syncPlayerScoreboardTeam(player, team);
        if (team != null) {
            Component tabName = team.getFormattedTag()
                    .append(Component.text(" " + player.getName(), NamedTextColor.WHITE))
                    .append(statsSuffix);
            player.playerListName(tabName);
        } else {
            player.playerListName(
                    Component.text(player.getName(), NamedTextColor.WHITE)
                            .append(statsSuffix)
            );
        }
    }

    private String toScoreboardTeamName(Team team) {
        return "tp_" + team.getName().toLowerCase(Locale.ROOT);
    }

    /**
     * Sincroniza o jogador no Scoreboard Team correspondente para que o efeito GLOWING
     * apareca exatamente na cor escolhida pelo time.
     */
    private void syncPlayerScoreboardTeam(Player player, Team team) {
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) {
            return;
        }
        Scoreboard scoreboard = manager.getMainScoreboard();
        String entry = player.getName();

        org.bukkit.scoreboard.Team currentSbTeam = scoreboard.getEntryTeam(entry);
        if (team == null) {
            if (currentSbTeam != null && currentSbTeam.getName().startsWith("tp_")) {
                currentSbTeam.removeEntry(entry);
            }
            return;
        }

        String sbName = toScoreboardTeamName(team);
        org.bukkit.scoreboard.Team sbTeam = scoreboard.getTeam(sbName);
        if (sbTeam == null) {
            sbTeam = scoreboard.registerNewTeam(sbName);
            sbTeam.color(team.getColor());
            sbTeam.setAllowFriendlyFire(true);
        } else {
            if (!team.getColor().equals(sbTeam.color())) {
                sbTeam.color(team.getColor());
            }
            if (!sbTeam.allowFriendlyFire()) {
                sbTeam.setAllowFriendlyFire(true);
            }
        }

        if (currentSbTeam != null && !currentSbTeam.equals(sbTeam) && currentSbTeam.getName().startsWith("tp_")) {
            currentSbTeam.removeEntry(entry);
        }
        if (!sbTeam.hasEntry(entry)) {
            sbTeam.addEntry(entry);
        }
    }

    private void unregisterScoreboardTeam(Team team) {
        if (team == null) {
            return;
        }
        ScoreboardManager manager = Bukkit.getScoreboardManager();
        if (manager == null) {
            return;
        }
        org.bukkit.scoreboard.Team sbTeam = manager.getMainScoreboard().getTeam(toScoreboardTeamName(team));
        if (sbTeam != null) {
            sbTeam.unregister();
        }
    }

    /**
     * Atualiza todos os membros online de um time (ex: ao trocar a tag ou a cor).
     */
    public void refreshTeamDisplays(Team team) {
        for (UUID memberId : team.getMembers()) {
            updatePlayerDisplay(Bukkit.getPlayer(memberId));
        }
        if (voicechatIntegration != null) {
            voicechatIntegration.refreshTeamGroup(team);
        }
        saveTeamsSoon();
    }

    public void loadTeams() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        storageFile = new File(plugin.getDataFolder(), "teams.yml");
        if (!storageFile.exists()) {
            return;
        }
        storageConfig = YamlConfiguration.loadConfiguration(storageFile);
        teamsByName.clear();
        playerTeamMap.clear();
        playerStatsMap.clear();
        authorizedLeaders.clear();

        List<String> savedLeaders = storageConfig.getStringList("authorized-leaders");
        for (String leaderName : savedLeaders) {
            if (leaderName != null && !leaderName.isBlank()) {
                authorizedLeaders.add(leaderName.trim().toLowerCase(Locale.ROOT));
            }
        }

        ConfigurationSection statsSection = storageConfig.getConfigurationSection("stats");
        if (statsSection != null) {
            for (String uuidStr : statsSection.getKeys(false)) {
                try {
                    UUID playerId = UUID.fromString(uuidStr);
                    int kills = statsSection.getInt(uuidStr + ".kills", 0);
                    int deaths = statsSection.getInt(uuidStr + ".deaths", 0);
                    playerStatsMap.put(playerId, new PlayerStats(kills, deaths));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        // Carrega streaks salvos; na primeira execucao apos esta atualizacao,
        // qualquer jogador que ja tenha kills > 0 e deaths == 0 recebe automaticamente esse valor como streak inicial!
        playerKillStreaks.clear();
        streaksMigrated = storageConfig.getBoolean("streaks-migrated", false);
        ConfigurationSection streaksSection = storageConfig.getConfigurationSection("streaks");
        if (streaksSection != null) {
            for (String uuidStr : streaksSection.getKeys(false)) {
                try {
                    UUID playerId = UUID.fromString(uuidStr);
                    int streak = streaksSection.getInt(uuidStr, 0);
                    if (streak > 0) {
                        playerKillStreaks.put(playerId, streak);
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        if (!streaksMigrated) {
            for (Map.Entry<UUID, PlayerStats> entry : playerStatsMap.entrySet()) {
                PlayerStats ps = entry.getValue();
                if (ps.deaths() == 0 && ps.kills() > 0 && !playerKillStreaks.containsKey(entry.getKey())) {
                    playerKillStreaks.put(entry.getKey(), ps.kills());
                }
            }
            streaksMigrated = true;
            saveTeamsSoon();
        }

        ConfigurationSection teamsSection = storageConfig.getConfigurationSection("teams");
        if (teamsSection == null) {
            return;
        }

        for (String key : teamsSection.getKeys(false)) {
            ConfigurationSection sec = teamsSection.getConfigurationSection(key);
            if (sec == null) {
                continue;
            }
            String name = sec.getString("name", key);
            String tag = sec.getString("tag", name.substring(0, Math.min(3, name.length())).toUpperCase(Locale.ROOT));
            String colorName = sec.getString("color", "aqua");
            NamedTextColor color = NamedTextColor.NAMES.value(colorName.toLowerCase(Locale.ROOT));
            if (color == null) {
                color = NamedTextColor.AQUA;
            }

            String leaderStr = sec.getString("leader");
            if (leaderStr == null) {
                continue;
            }
            UUID leaderId = UUID.fromString(leaderStr);
            Team team = new Team(name, tag, color, leaderId);

            List<String> memberStrs = sec.getStringList("members");
            for (String mStr : memberStrs) {
                UUID mId = UUID.fromString(mStr);
                team.addMember(mId);
                playerTeamMap.put(mId, team);
            }
            playerTeamMap.put(leaderId, team);

            int fallbackKills = 0;
            int fallbackDeaths = 0;
            for (UUID mId : team.getMembers()) {
                PlayerStats ps = getPlayerStats(mId);
                fallbackKills += ps.kills();
                fallbackDeaths += ps.deaths();
            }

            int savedTeamKills = sec.contains("teamKills") ? sec.getInt("teamKills", fallbackKills) : fallbackKills;
            int savedTeamDeaths = sec.contains("teamDeaths") ? sec.getInt("teamDeaths", fallbackDeaths) : fallbackDeaths;
            int savedPoints = sec.contains("points") ? sec.getInt("points", 0) : (savedTeamKills * POINTS_PVP_KILL);

            team.setTeamKills(savedTeamKills);
            team.setTeamDeaths(savedTeamDeaths);
            team.setPoints(savedPoints);

            teamsByName.put(name.toLowerCase(Locale.ROOT), team);
        }
    }

    private boolean saveScheduled = false;

    public void saveTeamsSoon() {
        if (!plugin.isEnabled()) {
            saveTeams();
            return;
        }
        if (saveScheduled) {
            return;
        }
        saveScheduled = true;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            saveScheduled = false;
            saveTeams();
        }, 40L);
    }

    public void saveTeams() {
        saveScheduled = false;
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        if (storageFile == null) {
            storageFile = new File(plugin.getDataFolder(), "teams.yml");
        }
        storageConfig = new YamlConfiguration();
        for (Team team : teamsByName.values()) {
            String path = "teams." + team.getName().toLowerCase(Locale.ROOT);
            storageConfig.set(path + ".name", team.getName());
            storageConfig.set(path + ".tag", team.getTag());
            storageConfig.set(path + ".color", team.getColor().toString());
            storageConfig.set(path + ".leader", team.getLeader().toString());
            storageConfig.set(path + ".points", team.getPoints());
            storageConfig.set(path + ".teamKills", team.getTeamKills());
            storageConfig.set(path + ".teamDeaths", team.getTeamDeaths());
            List<String> memberIds = team.getMembers().stream().map(UUID::toString).toList();
            storageConfig.set(path + ".members", memberIds);
        }
        for (Map.Entry<UUID, PlayerStats> entry : playerStatsMap.entrySet()) {
            String path = "stats." + entry.getKey();
            storageConfig.set(path + ".kills", entry.getValue().kills());
            storageConfig.set(path + ".deaths", entry.getValue().deaths());
        }
        storageConfig.set("streaks-migrated", streaksMigrated);
        for (Map.Entry<UUID, Integer> entry : playerKillStreaks.entrySet()) {
            if (entry.getValue() > 0) {
                storageConfig.set("streaks." + entry.getKey(), entry.getValue());
            }
        }
        storageConfig.set("authorized-leaders", new ArrayList<>(authorizedLeaders));
        try {
            storageConfig.save(storageFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Erro ao salvar teams.yml: " + e.getMessage());
        }
    }
}
