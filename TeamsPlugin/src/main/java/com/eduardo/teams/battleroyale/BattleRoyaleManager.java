package com.eduardo.teams.battleroyale;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.compass.EventCompassManager.CompassEventType;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Gerencia o evento Battle Royale / Grande Final da Guerra (/battleroyale):
 * - Cria uma zona segura com barreira fisica (WorldBorder) comecando em -2000 ate +2000 (raio 2000, diametro 4000).
 * - Apos 5 minutos, diminui suavemente para 1000 (-1000..1000) -> 500 (-500..500) -> 100 (-100..100) -> 20 (-20..20).
 * - Possui comandos de teste para diminuir a borda manualmente a qualquer momento.
 * - Jogadores mortos sao eliminados (viram Espectador ate o fim do evento) e o ultimo time vivo ganha +500 pontos!
 */
public class BattleRoyaleManager {

    /**
     * Fases de raio da borda (blocos para cada lado a partir do centro):
     * 2000 -> 1000 -> 500 -> 100 -> 20
     */
    public static final int[] STAGE_RADII = {2000, 1000, 500, 100, 20};
    /**
     * Tempo de espera (em segundos) em cada fase antes de comecar a diminuir para a proxima:
     * Fase 1 (±2000): 300s (5 min)
     * Fase 2 (±1000): 180s (3 min)
     * Fase 3 (±500):  150s (2m30s)
     * Fase 4 (±100):  120s (2 min)
     * Fase 5 (±20):   Zona Final permanente ate restar 1 time
     */
    public static final int[] STAGE_HOLD_SECONDS = {300, 180, 150, 120, 0};
    /**
     * Duracao da transicao suave de fechamento da borda (em segundos) para a proxima fase:
     * 2000->1000 em 180s | 1000->500 em 90s | 500->100 em 80s | 100->20 em 30s
     */
    public static final int[] STAGE_SHRINK_SECONDS = {180, 90, 80, 30, 0};

    public static final int DEFAULT_TEST_SHRINK_SECONDS = 15;

    public enum PhaseState {
        HOLDING,
        SHRINKING,
        FINAL_ZONE,
        MANUAL_CUSTOM
    }

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;

    private boolean active = false;
    private World arenaWorld;
    private double centerX = 0.0;
    private double centerZ = 0.0;

    // Backup da WorldBorder original do mundo para restaurar 100% ao encerrar
    private Location savedBorderCenter;
    private double savedBorderSize = 59999968.0;
    private double savedDamageAmount = 0.2;
    private double savedDamageBuffer = 5.0;
    private int savedWarningDistance = 5;
    private int savedWarningTimeTicks = 300;

    private int stageIndex = 0; // 0..4 correspondente a STAGE_RADII
    private PhaseState phaseState = PhaseState.HOLDING;
    private int phaseTimerSeconds = 0;
    private int targetRadiusOnShrink = 2000;

    // Participantes vivos e controle de espectadores
    private final Set<UUID> alivePlayers = new LinkedHashSet<>();
    private final Set<String> initialTeamKeys = new LinkedHashSet<>();
    private final Set<String> announcedEliminatedTeams = new HashSet<>();
    private final Set<UUID> putIntoSpectator = new HashSet<>();
    private final Map<UUID, Location> pendingSpectatorRespawn = new HashMap<>();
    private boolean competitiveAutoWin = false;

    private BossBar bossBar;
    private BukkitTask tickTask;

    public BattleRoyaleManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
    }

    public void setCompassManager(EventCompassManager compassManager) {
        this.compassManager = compassManager;
    }

    public boolean isActive() {
        return active;
    }

    public World getArenaWorld() {
        return arenaWorld;
    }

    public double getCenterX() {
        return centerX;
    }

    public double getCenterZ() {
        return centerZ;
    }

    public int getStageIndex() {
        return stageIndex;
    }

    public PhaseState getPhaseState() {
        return phaseState;
    }

    public int getPhaseTimerSeconds() {
        return phaseTimerSeconds;
    }

    public int getCurrentRadiusBlocks() {
        if (arenaWorld == null) {
            return STAGE_RADII[stageIndex];
        }
        return (int) Math.round(arenaWorld.getWorldBorder().getSize() / 2.0);
    }

    public int getTargetRadiusOnShrink() {
        return targetRadiusOnShrink;
    }

    public Set<UUID> getAlivePlayers() {
        return Collections.unmodifiableSet(alivePlayers);
    }

    public boolean isAliveParticipant(UUID playerId) {
        return active && playerId != null && alivePlayers.contains(playerId);
    }

    public Location getPendingSpectatorRespawn(UUID playerId) {
        return pendingSpectatorRespawn.remove(playerId);
    }

    public void markPutIntoSpectator(UUID playerId) {
        if (playerId != null) {
            putIntoSpectator.add(playerId);
        }
    }

    private World getDefaultOverworld() {
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                return w;
            }
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    /**
     * Inicia o Battle Royale centrado em (cX, cZ) no mundo Overworld, com borda inicial -2000 ate +2000.
     */
    public boolean startEvent(World world, double cX, double cZ, CommandSender initiator) {
        if (active) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("⚔ O Battle Royale já está ativo! Use /battleroyale status, /battleroyale diminuir ou /battleroyale parar.", NamedTextColor.RED));
            }
            return false;
        }

        World targetWorld = world != null ? world : getDefaultOverworld();
        if (targetWorld == null) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("Não foi possível localizar o mundo principal para iniciar o Battle Royale.", NamedTextColor.RED));
            }
            return false;
        }

        this.arenaWorld = targetWorld;
        this.centerX = Math.floor(cX);
        this.centerZ = Math.floor(cZ);

        // Salva o estado original da WorldBorder para restaurar depois
        WorldBorder border = targetWorld.getWorldBorder();
        this.savedBorderCenter = border.getCenter().clone();
        this.savedBorderSize = border.getSize();
        this.savedDamageAmount = border.getDamageAmount();
        this.savedDamageBuffer = border.getDamageBuffer();
        this.savedWarningDistance = border.getWarningDistance();
        this.savedWarningTimeTicks = border.getWarningTimeTicks();

        // Configura a WorldBorder inicial (-2000 ate +2000 => diametro 4000)
        int initialRadius = STAGE_RADII[0];
        border.setCenter(this.centerX, this.centerZ);
        border.setSize(initialRadius * 2.0);
        // Dano nativo em 0.0 para aplicarmos dano controlado de tempestade sem instakill por distancia
        border.setDamageAmount(0.0);
        border.setDamageBuffer(0.0);
        border.setWarningDistance(25);
        border.setWarningTimeTicks(15 * 20);

        this.stageIndex = 0;
        this.phaseState = PhaseState.HOLDING;
        this.phaseTimerSeconds = STAGE_HOLD_SECONDS[0];
        this.targetRadiusOnShrink = initialRadius;

        this.alivePlayers.clear();
        this.initialTeamKeys.clear();
        this.announcedEliminatedTeams.clear();
        this.putIntoSpectator.clear();
        this.pendingSpectatorRespawn.clear();

        // Registra os participantes vivos e puxa para dentro da borda quem estiver no Nether/End ou fora de ±2000
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            ensurePlayerInsideInitialArena(p, initialRadius);
            this.alivePlayers.add(p.getUniqueId());
            Team t = teamManager.getPlayerTeam(p.getUniqueId());
            if (t != null) {
                this.initialTeamKeys.add(t.getName().toLowerCase(Locale.ROOT));
            }
        }

        this.competitiveAutoWin = (this.initialTeamKeys.size() >= 2);
        this.active = true;

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.BLUE,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        updateCompasses();
        broadcastStartBanner(initialRadius);

        if (!this.competitiveAutoWin && initiator != null) {
            initiator.sendMessage(Component.text("🧪 [Modo de Teste] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("Menos de 2 times vivos online (" + initialTeamKeys.size() + " time). O evento NÃO encerrará sozinho para você testar a borda à vontade! Use ", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.BOLD, false))
                    .append(Component.text("/battleroyale diminuir", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text(" ou ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("/battleroyale borda <raio> [seg]", NamedTextColor.GREEN, TextDecoration.BOLD)));
        }

        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        return true;
    }

    private void ensurePlayerInsideInitialArena(Player player, int initialRadius) {
        if (arenaWorld == null || player == null) {
            return;
        }
        Location loc = player.getLocation();
        double safeMargin = initialRadius - 60.0;
        boolean wrongWorld = (loc.getWorld() == null || !loc.getWorld().equals(arenaWorld));
        double dx = loc.getX() - centerX;
        double dz = loc.getZ() - centerZ;
        boolean outside = Math.abs(dx) > initialRadius - 5.0 || Math.abs(dz) > initialRadius - 5.0;

        if (!wrongWorld && !outside) {
            return;
        }

        double targetX = wrongWorld ? centerX : (centerX + Math.max(-safeMargin, Math.min(safeMargin, dx)));
        double targetZ = wrongWorld ? centerZ : (centerZ + Math.max(-safeMargin, Math.min(safeMargin, dz)));
        Location safeLoc = findSafeSurface(arenaWorld, (int) Math.round(targetX), (int) Math.round(targetZ));
        player.teleport(safeLoc);
        player.sendMessage(Component.text("⚔ Você estava fora da arena inicial do Battle Royale e foi trazido para dentro da Zona Segura!", NamedTextColor.YELLOW));
    }

    private Location findSafeSurface(World world, int x, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) {
            world.getChunkAt(x >> 4, z >> 4).load();
        }
        Block highest = world.getHighestBlockAt(x, z);
        if (highest.getType() == Material.LAVA || highest.getType() == Material.WATER) {
            Location platform = highest.getLocation().add(0, 1, 0);
            highest.setType(Material.COBBLESTONE, false);
            return platform.add(0.5, 0.1, 0.5);
        }
        return highest.getLocation().add(0.5, 1.1, 0.5);
    }

    /**
     * Comando de teste / controle manual: faz a borda comecar a diminuir imediatamente para o proximo estagio
     * (2000 -> 1000 -> 500 -> 100 -> 20) na duracao especificada (padrao 15s em modo teste).
     */
    public boolean triggerManualNextShrink(int durationSeconds, CommandSender sender) {
        if (!active || arenaWorld == null) {
            if (sender != null) {
                sender.sendMessage(Component.text("⚔ O Battle Royale não está ativo! Use /battleroyale iniciar primeiro.", NamedTextColor.RED));
            }
            return false;
        }

        int currentActualRadius = getCurrentRadiusBlocks();
        // Descobre o proximo estagio menor que o raio atual
        int nextStageIdx = -1;
        for (int i = 0; i < STAGE_RADII.length; i++) {
            if (STAGE_RADII[i] < currentActualRadius - 2) {
                nextStageIdx = i;
                break;
            }
        }

        if (nextStageIdx == -1) {
            if (sender != null) {
                sender.sendMessage(Component.text("⚔ A borda já está no tamanho mínimo final (±" + STAGE_RADII[STAGE_RADII.length - 1] + " blocos)! Use /battleroyale borda <raio> se quiser testar outro valor.", NamedTextColor.YELLOW));
            }
            return false;
        }

        int nextRadius = STAGE_RADII[nextStageIdx];
        int shrinkSec = Math.max(0, durationSeconds);

        // o stageIndex representa o estagio de origem antes de concluir o shrink
        this.stageIndex = Math.max(0, nextStageIdx - 1);
        startBorderShrinkToStage(nextStageIdx, shrinkSec, true);

        if (sender != null) {
            sender.sendMessage(Component.text("🧪 [Teste] Borda diminuindo manualmente de ±" + currentActualRadius + " para ±" + nextRadius + " blocos em " + shrinkSec + "s!", NamedTextColor.GREEN));
        }
        return true;
    }

    /**
     * Comando de teste para ir direto a uma das 5 fases (1=2000, 2=1000, 3=500, 4=100, 5=20).
     */
    public boolean jumpToStage(int oneBasedStage, int shrinkSeconds, CommandSender sender) {
        if (!active || arenaWorld == null) {
            if (sender != null) {
                sender.sendMessage(Component.text("⚔ O Battle Royale não está ativo! Use /battleroyale iniciar primeiro.", NamedTextColor.RED));
            }
            return false;
        }
        if (oneBasedStage < 1 || oneBasedStage > STAGE_RADII.length) {
            if (sender != null) {
                sender.sendMessage(Component.text("Informe uma fase de 1 a " + STAGE_RADII.length + " (1=±2000, 2=±1000, 3=±500, 4=±100, 5=±20).", NamedTextColor.RED));
            }
            return false;
        }

        int targetIdx = oneBasedStage - 1;
        int radius = STAGE_RADII[targetIdx];
        WorldBorder border = arenaWorld.getWorldBorder();

        if (shrinkSeconds <= 0) {
            border.setSize(radius * 2.0);
            this.stageIndex = targetIdx;
            this.targetRadiusOnShrink = radius;
            if (targetIdx >= STAGE_RADII.length - 1) {
                this.phaseState = PhaseState.FINAL_ZONE;
                this.phaseTimerSeconds = 0;
            } else {
                this.phaseState = PhaseState.HOLDING;
                this.phaseTimerSeconds = STAGE_HOLD_SECONDS[targetIdx];
            }
            updateBossBar();
            Bukkit.broadcast(Component.text("⚡ [BATTLE ROYALE] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text("A Zona Segura foi ajustada para ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("-" + radius + " até +" + radius, NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text("!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));
        } else {
            this.stageIndex = Math.max(0, targetIdx - 1);
            startBorderShrinkToStage(targetIdx, shrinkSeconds, true);
        }
        return true;
    }

    /**
     * Comando de teste para definir qualquer raio personalizado manualmente (ex: /br borda 300 10).
     */
    public boolean setCustomBorderRadius(int radiusBlocks, int shrinkSeconds, CommandSender sender) {
        if (!active || arenaWorld == null) {
            if (sender != null) {
                sender.sendMessage(Component.text("⚔ O Battle Royale não está ativo! Use /battleroyale iniciar primeiro.", NamedTextColor.RED));
            }
            return false;
        }
        int safeRadius = Math.max(5, Math.min(10000, radiusBlocks));
        int safeSec = Math.max(0, shrinkSeconds);
        WorldBorder border = arenaWorld.getWorldBorder();

        this.targetRadiusOnShrink = safeRadius;
        if (safeSec == 0) {
            border.setSize(safeRadius * 2.0);
            this.phaseState = PhaseState.MANUAL_CUSTOM;
            this.phaseTimerSeconds = 0;
        } else {
            border.changeSize(safeRadius * 2.0, safeSec * 20L);
            this.phaseState = PhaseState.MANUAL_CUSTOM;
            this.phaseTimerSeconds = safeSec;
        }
        updateBossBar();

        Bukkit.broadcast(Component.text("⚠ [BATTLE ROYALE] ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("A barreira está se movendo para ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                .append(Component.text("-" + safeRadius + " até +" + safeRadius, NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(safeSec > 0 ? " em " + safeSec + "s!" : " imediatamente!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.RECORDS, 1.0f, 0.85f);
        }
        return true;
    }

    private void startBorderShrinkToStage(int nextStageIdx, int shrinkSec, boolean manualTrigger) {
        if (arenaWorld == null) {
            return;
        }
        int nextRadius = STAGE_RADII[nextStageIdx];
        WorldBorder border = arenaWorld.getWorldBorder();

        this.targetRadiusOnShrink = nextRadius;
        if (shrinkSec <= 0) {
            border.setSize(nextRadius * 2.0);
            onShrinkCompleted(nextStageIdx);
            return;
        }

        border.changeSize(nextRadius * 2.0, shrinkSec * 20L);
        this.stageIndex = nextStageIdx - 1;
        this.phaseState = PhaseState.SHRINKING;
        this.phaseTimerSeconds = shrinkSec;

        Title alertTitle = Title.title(
                Component.text("⚠ BORDA FECHANDO!", NamedTextColor.RED, TextDecoration.BOLD),
                Component.text("Nova Zona Segura: -" + nextRadius + " até +" + nextRadius + " (" + shrinkSec + "s)", NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))
        );

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("⚠ [BATTLE ROYALE] ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("A BARREIRA ESTÁ DIMINUINDO! ", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text("Corra para dentro de ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                .append(Component.text("X/Z: -" + nextRadius + " até +" + nextRadius, NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text(" (" + shrinkSec + "s)!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));
        Bukkit.broadcast(Component.empty());

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(alertTitle);
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.RECORDS, 1.0f, 0.9f);
        }
        updateBossBar();
    }

    private void onShrinkCompleted(int arrivedStageIdx) {
        this.stageIndex = arrivedStageIdx;
        int currentRadius = STAGE_RADII[arrivedStageIdx];
        this.targetRadiusOnShrink = currentRadius;

        if (arrivedStageIdx >= STAGE_RADII.length - 1) {
            this.phaseState = PhaseState.FINAL_ZONE;
            this.phaseTimerSeconds = 0;
            Bukkit.broadcast(Component.empty());
            Bukkit.broadcast(Component.text("🔥 [BATTLE ROYALE] ", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                    .append(Component.text("ZONA FINAL ATINGIDA (-" + currentRadius + " até +" + currentRadius + ")! ", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text("Lutem até restar apenas 1 equipe viva (+500 pts)!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));
            Bukkit.broadcast(Component.empty());
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, SoundCategory.RECORDS, 0.8f, 1.1f);
            }
        } else {
            this.phaseState = PhaseState.HOLDING;
            this.phaseTimerSeconds = STAGE_HOLD_SECONDS[arrivedStageIdx];
            int nextRadius = STAGE_RADII[arrivedStageIdx + 1];
            int holdMins = this.phaseTimerSeconds / 60;
            int holdSecs = this.phaseTimerSeconds % 60;
            String holdLabel = holdMins > 0
                    ? (holdSecs > 0 ? holdMins + "m " + holdSecs + "s" : holdMins + " min")
                    : (holdSecs + "s");
            Bukkit.broadcast(Component.text("🛡 [BATTLE ROYALE] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("Borda estabilizada em ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("-" + currentRadius + " até +" + currentRadius, NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text("! Próximo fechamento (para ±" + nextRadius + ") em " + holdLabel + ".", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
        }
        updateBossBar();
    }

    private void tick() {
        if (!active || arenaWorld == null) {
            return;
        }

        // 1. Atualiza o cronometro de fases da borda
        if (phaseState == PhaseState.HOLDING) {
            phaseTimerSeconds--;
            if (phaseTimerSeconds == 60 || phaseTimerSeconds == 30 || phaseTimerSeconds == 10 || (phaseTimerSeconds <= 5 && phaseTimerSeconds > 0)) {
                int nextRadius = STAGE_RADII[Math.min(STAGE_RADII.length - 1, stageIndex + 1)];
                Bukkit.broadcast(Component.text("⏳ [BATTLE ROYALE] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.text("A borda vai começar a diminuir para ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                        .append(Component.text("±" + nextRadius, NamedTextColor.RED, TextDecoration.BOLD))
                        .append(Component.text(" em " + phaseTimerSeconds + "s!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, SoundCategory.RECORDS, 0.8f, 1.2f);
                }
            }
            if (phaseTimerSeconds <= 0) {
                int nextIdx = stageIndex + 1;
                if (nextIdx < STAGE_RADII.length) {
                    startBorderShrinkToStage(nextIdx, STAGE_SHRINK_SECONDS[stageIndex], false);
                } else {
                    phaseState = PhaseState.FINAL_ZONE;
                }
            }
        } else if (phaseState == PhaseState.SHRINKING) {
            phaseTimerSeconds--;
            if (phaseTimerSeconds <= 0) {
                int arrivedIdx = Math.min(STAGE_RADII.length - 1, stageIndex + 1);
                onShrinkCompleted(arrivedIdx);
            }
        } else if (phaseState == PhaseState.MANUAL_CUSTOM) {
            if (phaseTimerSeconds > 0) {
                phaseTimerSeconds--;
            }
        }

        // 2. Aplica dano de tempestade controlado para jogadores fora da WorldBorder
        applyOutsideBorderDamage();

        // 3. Atualiza BossBar e Bussolas apontando para o centro seguro
        updateBossBar();
        updateCompasses();

        // 4. Checa se restou apenas 1 time vivo (quando competitivo)
        if (competitiveAutoWin) {
            checkAndHandleVictoryIfFinished();
        }
    }

    private void applyOutsideBorderDamage() {
        if (arenaWorld == null) {
            return;
        }
        WorldBorder border = arenaWorld.getWorldBorder();
        double halfSize = border.getSize() / 2.0;

        // Dano escala conforme a fase avanca (1.0 coracao/s no inicio ate 2.5 coracoes/s no final)
        double damage = switch (stageIndex) {
            case 0 -> 2.0;
            case 1 -> 2.5;
            case 2 -> 3.0;
            case 3 -> 4.0;
            default -> 5.0;
        };

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            Location loc = p.getLocation();
            boolean wrongWorld = (loc.getWorld() == null || !loc.getWorld().equals(arenaWorld));
            boolean outside = wrongWorld
                    || Math.abs(loc.getX() - centerX) > halfSize + 0.35
                    || Math.abs(loc.getZ() - centerZ) > halfSize + 0.35;

            if (outside) {
                p.damage(damage);
                p.playSound(loc, Sound.ENTITY_PLAYER_HURT_ON_FIRE, 0.8f, 0.9f);
                p.getWorld().spawnParticle(Particle.SMOKE, loc.clone().add(0, 1.0, 0), 10, 0.3, 0.5, 0.3, 0.02);
                p.sendActionBar(Component.text("☠ VOCÊ ESTÁ FORA DA ZONA SEGURA! Volte imediatamente para dentro da barreira!", NamedTextColor.RED, TextDecoration.BOLD));
            }
        }
    }

    /**
     * Processa a eliminacao de um jogador (por morte ou desconexao durante o Battle Royale).
     */
    public void handlePlayerEliminated(Player victim, Player killer, boolean disconnected) {
        if (!active || victim == null) {
            return;
        }
        UUID victimId = victim.getUniqueId();
        if (!alivePlayers.remove(victimId)) {
            return;
        }

        Team victimTeam = teamManager.getPlayerTeam(victimId);
        Location deathLoc = victim.getLocation();
        if (arenaWorld != null) {
            double half = Math.max(5.0, (arenaWorld.getWorldBorder().getSize() / 2.0) - 2.0);
            double clampedX = centerX + Math.max(-half, Math.min(half, deathLoc.getX() - centerX));
            double clampedZ = centerZ + Math.max(-half, Math.min(half, deathLoc.getZ() - centerZ));
            double clampedY = Math.max(arenaWorld.getMinHeight() + 10, Math.min(arenaWorld.getMaxHeight() - 10, deathLoc.getY() + 1.5));
            pendingSpectatorRespawn.put(victimId, new Location(arenaWorld, clampedX, clampedY, clampedZ, deathLoc.getYaw(), deathLoc.getPitch()));
        }

        if (compassManager != null) {
            compassManager.removeCompassFromPlayer(victim, CompassEventType.BATTLE_ROYALE);
        }

        int remainingPlayers = alivePlayers.size();
        int remainingTeams = getAliveTeamsMap().size();

        Component victimComp = formatPlayerWithTeam(victim.getName(), victimTeam);
        if (disconnected) {
            Bukkit.broadcast(Component.text("💀 [BATTLE ROYALE] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(victimComp)
                    .append(Component.text(" desconectou e foi ELIMINADO! ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("(" + remainingPlayers + " vivos | " + remainingTeams + " times)", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
        } else if (killer != null && !killer.equals(victim)) {
            Team killerTeam = teamManager.getPlayerTeam(killer.getUniqueId());
            Bukkit.broadcast(Component.text("💀 [BATTLE ROYALE] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(victimComp)
                    .append(Component.text(" foi eliminado por ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(formatPlayerWithTeam(killer.getName(), killerTeam))
                    .append(Component.text("! (" + remainingPlayers + " vivos | " + remainingTeams + " times)", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
        } else {
            Bukkit.broadcast(Component.text("💀 [BATTLE ROYALE] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(victimComp)
                    .append(Component.text(" morreu e foi ELIMINADO! ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("(" + remainingPlayers + " vivos | " + remainingTeams + " times)", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
        }

        // Se o time inteiro da vitima foi zerado, anuncia a eliminacao da equipe!
        if (victimTeam != null) {
            String teamKey = victimTeam.getName().toLowerCase(Locale.ROOT);
            if (!getAliveTeamsMap().containsKey(teamKey) && announcedEliminatedTeams.add(teamKey)) {
                Bukkit.broadcast(Component.text("☠ [EQUIPE ELIMINADA] ", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                        .append(Component.text("Todos os membros do time ", NamedTextColor.RED).decoration(TextDecoration.BOLD, false))
                        .append(victimTeam.getFormattedTag())
                        .append(Component.text(" " + victimTeam.getName(), victimTeam.getColor(), TextDecoration.BOLD))
                        .append(Component.text(" caíram na Grande Final!", NamedTextColor.RED).decoration(TextDecoration.BOLD, false)));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.playSound(p.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.RECORDS, 0.8f, 1.15f);
                }
            }
        }

        updateBossBar();
        if (competitiveAutoWin) {
            checkAndHandleVictoryIfFinished();
        }
    }

    public Map<String, Team> getAliveTeamsMap() {
        Map<String, Team> aliveTeams = new LinkedHashMap<>();
        for (UUID uid : alivePlayers) {
            Player p = Bukkit.getPlayer(uid);
            if (p == null || !p.isOnline()) {
                continue;
            }
            Team t = teamManager.getPlayerTeam(uid);
            if (t != null) {
                aliveTeams.putIfAbsent(t.getName().toLowerCase(Locale.ROOT), t);
            }
        }
        return aliveTeams;
    }

    private void checkAndHandleVictoryIfFinished() {
        if (!active) {
            return;
        }
        Map<String, Team> aliveTeams = getAliveTeamsMap();
        if (aliveTeams.size() == 1) {
            Team winner = aliveTeams.values().iterator().next();
            declareWinnerAndStop(winner);
        } else if (aliveTeams.isEmpty() && alivePlayers.isEmpty()) {
            declareWinnerAndStop(null);
        }
    }

    /**
     * Forca a finalizacao do evento premiando o time sobrevivente (ou com mais jogadores vivos no momento).
     */
    public void forceFinishWithRewards(CommandSender sender) {
        if (!active) {
            if (sender != null) {
                sender.sendMessage(Component.text("⚔ O Battle Royale não está ativo.", NamedTextColor.RED));
            }
            return;
        }

        Team bestTeam = null;
        int bestAliveCount = -1;
        Map<String, Integer> counts = new HashMap<>();
        for (UUID uid : alivePlayers) {
            Player p = Bukkit.getPlayer(uid);
            if (p == null || !p.isOnline()) {
                continue;
            }
            Team t = teamManager.getPlayerTeam(uid);
            if (t != null) {
                String k = t.getName().toLowerCase(Locale.ROOT);
                int c = counts.getOrDefault(k, 0) + 1;
                counts.put(k, c);
                if (c > bestAliveCount) {
                    bestAliveCount = c;
                    bestTeam = t;
                }
            }
        }

        declareWinnerAndStop(bestTeam);
    }

    private void declareWinnerAndStop(Team winnerTeam) {
        if (winnerTeam != null) {
            teamManager.awardTeamPoints(
                    winnerTeam,
                    TeamManager.POINTS_BATTLE_ROYALE_WIN,
                    "GRANDE CAMPEÃO DO BATTLE ROYALE FINAL!"
            );

            Title winTitle = Title.title(
                    Component.text("🏆 " + winnerTeam.getName().toUpperCase() + " VENCEU!", NamedTextColor.GOLD, TextDecoration.BOLD),
                    Component.text("Campeões do Battle Royale Final (+" + TeamManager.POINTS_BATTLE_ROYALE_WIN + " pts)!", NamedTextColor.GREEN),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(6), Duration.ofSeconds(1))
            );

            Component banner = Component.empty()
                    .append(Component.newline())
                    .append(Component.text("================================================", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(Component.text("   🏆 FIM DO BATTLE ROYALE — TEMOS UM CAMPEÃO! 🏆", NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(Component.text(" • Time Sobrevivente: ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                    .append(winnerTeam.getFormattedTag())
                    .append(Component.text(" " + winnerTeam.getName(), winnerTeam.getColor(), TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(Component.text(" • Recompensa Final: ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("+" + TeamManager.POINTS_BATTLE_ROYALE_WIN + " PONTOS!", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(Component.text(" • Pontuação Total da Equipe: ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                    .append(Component.text(winnerTeam.getPoints() + " pts", NamedTextColor.AQUA, TextDecoration.BOLD))
                    .append(Component.newline())
                    .append(Component.text("================================================", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.newline());

            Bukkit.broadcast(banner);
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.showTitle(winTitle);
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.RECORDS, 1.0f, 1.0f);
            }

            // Fogos de artificio nos campeoes vivos
            for (UUID memberId : winnerTeam.getMembers()) {
                Player m = Bukkit.getPlayer(memberId);
                if (m != null && m.isOnline() && !m.isDead()) {
                    spawnVictoryFirework(m.getLocation(), winnerTeam.getColor());
                }
            }
        } else {
            Bukkit.broadcast(Component.text("⚔ [BATTLE ROYALE] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("O evento Battle Royale terminou sem nenhuma equipe sobrevivente!", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.BOLD, false)));
        }

        cleanupAndRestoreWorld(false);
    }

    public void stopCancelled() {
        if (!active) {
            return;
        }
        cleanupAndRestoreWorld(true);
    }

    public void shutdown() {
        if (active) {
            cleanupAndRestoreWorld(false);
        }
    }

    private void cleanupAndRestoreWorld(boolean announceCancelled) {
        this.active = false;
        if (this.tickTask != null) {
            this.tickTask.cancel();
            this.tickTask = null;
        }

        if (this.bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(this.bossBar);
            }
            this.bossBar = null;
        }

        if (this.compassManager != null) {
            this.compassManager.removeCompassFromAllPlayers(CompassEventType.BATTLE_ROYALE);
        }

        // Restaura a WorldBorder original do mundo
        if (this.arenaWorld != null) {
            WorldBorder border = this.arenaWorld.getWorldBorder();
            if (this.savedBorderCenter != null) {
                border.setCenter(this.savedBorderCenter);
            } else {
                border.setCenter(0.0, 0.0);
            }
            border.setSize(this.savedBorderSize);
            border.setDamageAmount(this.savedDamageAmount);
            border.setDamageBuffer(this.savedDamageBuffer);
            border.setWarningDistance(this.savedWarningDistance);
            border.setWarningTimeTicks(this.savedWarningTimeTicks);
        }

        // Restaura ao modo SURVIVAL todos os jogadores que foram colocados em SPECTATOR pelo evento
        Location safeSpawn = (this.arenaWorld != null)
                ? findSafeSurface(this.arenaWorld, (int) Math.round(centerX), (int) Math.round(centerZ))
                : null;
        for (UUID specId : putIntoSpectator) {
            Player p = Bukkit.getPlayer(specId);
            if (p != null && p.isOnline() && p.getGameMode() == GameMode.SPECTATOR) {
                if (safeSpawn != null) {
                    p.teleport(safeSpawn);
                }
                p.setGameMode(GameMode.SURVIVAL);
                p.sendMessage(Component.text("⚔ O Battle Royale terminou! Seu modo de jogo voltou para Sobrevivência.", NamedTextColor.GREEN));
            }
        }

        this.alivePlayers.clear();
        this.initialTeamKeys.clear();
        this.announcedEliminatedTeams.clear();
        this.putIntoSpectator.clear();
        this.pendingSpectatorRespawn.clear();

        if (announceCancelled) {
            Bukkit.broadcast(Component.text("⚔ [BATTLE ROYALE] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text("O evento foi cancelado pelo administrador e a barreira do mundo foi restaurada!", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.BOLD, false)));
        }
    }

    public void handlePlayerJoin(Player player) {
        if (!active || player == null) {
            return;
        }
        if (bossBar != null) {
            player.showBossBar(bossBar);
        }
        if (!alivePlayers.contains(player.getUniqueId()) && !player.isOp() && !player.hasPermission("teams.admin")) {
            if (arenaWorld != null) {
                Location centerTop = findSafeSurface(arenaWorld, (int) Math.round(centerX), (int) Math.round(centerZ)).add(0, 8, 0);
                player.teleport(centerTop);
            }
            player.setGameMode(GameMode.SPECTATOR);
            putIntoSpectator.add(player.getUniqueId());
            player.sendMessage(Component.text("⚔ O Battle Royale Final já está em andamento! Você entrou como Espectador.", NamedTextColor.YELLOW));
        }
    }

    private void updateCompasses() {
        if (!active || compassManager == null || arenaWorld == null) {
            return;
        }
        int curRadius = getCurrentRadiusBlocks();
        Location target = new Location(arenaWorld, centerX, arenaWorld.getSpawnLocation().getY(), centerZ);
        String label = "Centro da Safezone (±" + curRadius + ")";
        for (UUID uid : alivePlayers) {
            Player p = Bukkit.getPlayer(uid);
            if (p != null && p.isOnline() && !p.isDead()) {
                compassManager.giveOrUpdatePlayerCompass(p, CompassEventType.BATTLE_ROYALE, target, label);
            }
        }
    }

    private void updateBossBar() {
        if (bossBar == null || !active) {
            return;
        }
        bossBar.name(buildBossBarTitle());

        float progress = 1.0f;
        if (phaseState == PhaseState.HOLDING) {
            int max = Math.max(1, STAGE_HOLD_SECONDS[stageIndex]);
            progress = Math.max(0.0f, Math.min(1.0f, (float) phaseTimerSeconds / (float) max));
            bossBar.color(BossBar.Color.BLUE);
        } else if (phaseState == PhaseState.SHRINKING) {
            int max = Math.max(1, STAGE_SHRINK_SECONDS[Math.min(stageIndex, STAGE_SHRINK_SECONDS.length - 1)]);
            progress = Math.max(0.0f, Math.min(1.0f, (float) phaseTimerSeconds / (float) max));
            bossBar.color(BossBar.Color.RED);
        } else if (phaseState == PhaseState.FINAL_ZONE) {
            progress = 1.0f;
            bossBar.color(BossBar.Color.PURPLE);
        } else {
            bossBar.color(phaseTimerSeconds > 0 ? BossBar.Color.RED : BossBar.Color.YELLOW);
        }
        bossBar.progress(progress);
    }

    private Component buildBossBarTitle() {
        int curRadius = getCurrentRadiusBlocks();
        int teamsCount = getAliveTeamsMap().size();
        String phaseStr = switch (phaseState) {
            case HOLDING -> "Fecha em " + formatTime(phaseTimerSeconds);
            case SHRINKING -> "FECHANDO p/ ±" + targetRadiusOnShrink + " (" + formatTime(phaseTimerSeconds) + ")";
            case FINAL_ZONE -> "ZONA FINAL (±" + curRadius + ")";
            case MANUAL_CUSTOM -> phaseTimerSeconds > 0
                    ? "Movendo p/ ±" + targetRadiusOnShrink + " (" + formatTime(phaseTimerSeconds) + ")"
                    : "Borda Manual (±" + curRadius + ")";
        };

        return Component.text("⚔ BATTLE ROYALE ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("[Borda: ±" + curRadius + "] ", NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text(phaseStr, phaseState == PhaseState.SHRINKING ? NamedTextColor.GOLD : NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" | Vivos: " + alivePlayers.size() + " (" + teamsCount + " times)", NamedTextColor.GREEN)
                        .decoration(TextDecoration.BOLD, false));
    }

    private void broadcastStartBanner(int initialRadius) {
        Title title = Title.title(
                Component.text("⚔ BATTLE ROYALE FINAL!", NamedTextColor.RED, TextDecoration.BOLD),
                Component.text("Zona Segura: -" + initialRadius + " a +" + initialRadius + " | Vencedor: +500 pts!", NamedTextColor.GOLD),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofMillis(800))
        );

        Component msg = Component.empty()
                .append(Component.newline())
                .append(Component.text("================================================", NamedTextColor.DARK_RED, TextDecoration.BOLD))
                .append(Component.newline())
                .append(Component.text("       ⚔ GRANDE FINAL — BATTLE ROYALE INICIADO! ⚔", NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.newline())
                .append(Component.text(" • Barreira Inicial: ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                .append(Component.text("-" + initialRadius + " até +" + initialRadius, NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text(" (fecha após 5 minutos!)", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                .append(Component.newline())
                .append(Component.text(" • Estágios da Borda: ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                .append(Component.text("±2000 ➔ ±1000 ➔ ±500 ➔ ±100 ➔ ±20", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.newline())
                .append(Component.text(" • Regra de Eliminação: ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                .append(Component.text("Morreu = Eliminado (Espectador)!", NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.newline())
                .append(Component.text(" • Prêmio ao Último Time Vivo: ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                .append(Component.text("+" + TeamManager.POINTS_BATTLE_ROYALE_WIN + " PONTOS!", NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.newline())
                .append(Component.text("================================================", NamedTextColor.DARK_RED, TextDecoration.BOLD))
                .append(Component.newline());

        Bukkit.broadcast(msg);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.RECORDS, 0.9f, 1.0f);
        }
    }

    private void spawnVictoryFirework(Location loc, NamedTextColor teamColor) {
        if (loc.getWorld() == null) {
            return;
        }
        Color c = Color.fromRGB(255, 215, 0);
        if (teamColor != null) {
            c = Color.fromRGB(teamColor.red(), teamColor.green(), teamColor.blue());
        }
        Color finalColor = c;
        loc.getWorld().spawn(loc.clone().add(0, 1, 0), Firework.class, fw -> {
            FireworkMeta meta = fw.getFireworkMeta();
            meta.addEffect(FireworkEffect.builder()
                    .with(FireworkEffect.Type.BALL_LARGE)
                    .withColor(finalColor, Color.YELLOW)
                    .withFade(Color.WHITE)
                    .trail(true)
                    .flicker(true)
                    .build());
            meta.setPower(1);
            fw.setFireworkMeta(meta);
        });
    }

    private Component formatPlayerWithTeam(String playerName, Team team) {
        if (team != null) {
            return team.getFormattedTag()
                    .append(Component.text(" " + playerName, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false));
        }
        return Component.text(playerName, NamedTextColor.WHITE);
    }

    public static String formatTime(int totalSeconds) {
        int m = Math.max(0, totalSeconds) / 60;
        int s = Math.max(0, totalSeconds) % 60;
        return String.format("%02d:%02d", m, s);
    }
}
