package com.eduardo.teams.horserace;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.compass.EventCompassManager.CompassEventType;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.util.XaeroWaypointUtil;
import com.eduardo.teams.zone.ZoneManager;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Evento Corrida de Cavalos (/corrida):
 * - KeepInventory e ativado automaticamente em todos os mundos durante todo o evento e restaurado ao final!
 * - Fase de Preparacao (45s, pulavel com /corrida largar): jogadores com time usam /corrida entrar e ganham um Cavalo de Corrida veloz.
 * - Largada: PvP (arco/espada) liberado no percurso (~900-1150 blocos) ate o Arco de Chegada.
 * - Elytra, Ender Pearls e Portais ficam bloqueados para corredores.
 * - Podio dos 3 primeiros times diferentes: +100 pts (1o), +60 pts (2o), +35 pts (3o).
 * - Ao terminar, remove todos os cavalos do evento, restaura o Arco de Chegada, restaura KeepInventory e devolve os participantes ao ponto original.
 */
public class HorseRaceManager {

    public enum Phase {
        IDLE,
        PREP,
        RACING
    }

    public static final int PREP_DURATION_SECONDS = 45;
    public static final int RACE_DURATION_SECONDS = 8 * 60; // 8 minutos maximos
    public static final double MIN_FINISH_DISTANCE = 850.0;
    public static final double MAX_FINISH_DISTANCE = 1150.0;
    public static final double START_HOLD_RADIUS = 18.0;
    public static final double FINISH_CROSS_RADIUS = 8.0;
    private static final long HORSE_RESPAWN_COOLDOWN_MS = 15_000L;

    public record PodiumEntry(int position, String teamKey, String teamDisplay, NamedTextColor color, String playerName, int points) {}

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey raceHorseKey;
    private final NamespacedKey raceHoloKey;

    private boolean active = false;
    private boolean startingAsync = false;
    private Phase phase = Phase.IDLE;
    private World world;
    private Location startCenter;
    private Location finishCenter;

    private int phaseSecondsRemaining = 0;
    private int compassTickCounter = 0;
    private UUID finishHologramId;

    // KeepInventory anterior por mundo (para restaurar exatamente como era antes)
    private final Map<String, Boolean> previousKeepInventoryByWorld = new HashMap<>();

    // Participantes, retorno seguro e cavalos do evento
    private final Set<UUID> participants = new HashSet<>();
    private final Map<UUID, Location> savedReturnLocations = new HashMap<>();
    private final Map<UUID, UUID> playerHorseMap = new HashMap<>();
    private final Set<UUID> allSpawnedHorses = new HashSet<>();
    private final Map<UUID, Long> horseRespawnCooldowns = new HashMap<>();

    // Podio (1 entrada por time)
    private final List<PodiumEntry> podium = new ArrayList<>();
    private final Set<String> finishedTeamKeys = new HashSet<>();

    // Blocos da linha de chegada para restauracao limpa
    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final Set<Location> protectedBlocks = new HashSet<>();

    private BossBar bossBar;
    private BukkitTask tickTask;

    public HorseRaceManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.raceHorseKey = new NamespacedKey(plugin, "horserace_horse");
        this.raceHoloKey = new NamespacedKey(plugin, "horserace_hologram");
    }

    public void setCompassManager(EventCompassManager compassManager) {
        this.compassManager = compassManager;
    }

    public void setZoneManager(ZoneManager zoneManager) {
        this.zoneManager = zoneManager;
    }

    public void setBaseManager(BaseManager baseManager) {
        this.baseManager = baseManager;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isStartingAsync() {
        return startingAsync;
    }

    public Phase getPhase() {
        return phase;
    }

    public boolean isParticipant(UUID playerId) {
        return active && playerId != null && participants.contains(playerId);
    }

    public boolean isRaceHorse(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(raceHorseKey, PersistentDataType.BYTE);
    }

    public boolean isProtectedStructureBlock(Block block) {
        return active && block != null && protectedBlocks.contains(normalizeBlockLocation(block.getLocation()));
    }

    public String getStatusSummary() {
        if (startingAsync) {
            return "Gerando rota da Corrida de Cavalos...";
        }
        if (!active) {
            return "Nenhuma Corrida de Cavalos ativa no momento.";
        }
        String phaseStr = (phase == Phase.PREP) ? "Preparação (Largada em " + phaseSecondsRemaining + "s)" : "Em andamento (" + formatTime(phaseSecondsRemaining) + ")";
        return phaseStr + " | Participantes: " + participants.size()
                + " | Pódio: " + podium.size() + "/3 | Chegada: " + formatCoords(finishCenter);
    }

    public boolean startEvent(Location optionalStartLocation) {
        World overworld = (optionalStartLocation != null
                && optionalStartLocation.getWorld() != null
                && optionalStartLocation.getWorld().getEnvironment() == World.Environment.NORMAL)
                ? optionalStartLocation.getWorld()
                : getDefaultOverworld();

        if (overworld == null) {
            return false;
        }
        if (active) {
            stopEvent(false);
        }
        if (startingAsync) {
            return false;
        }

        this.startingAsync = true;
        this.world = overworld;

        if (optionalStartLocation != null) {
            Location fixedStart = new Location(overworld,
                    optionalStartLocation.getBlockX(),
                    findSafeSurfaceY(overworld, optionalStartLocation.getBlockX(), optionalStartLocation.getBlockZ()),
                    optionalStartLocation.getBlockZ());
            findFinishLocationAsync(overworld, fixedStart, 0, finishLoc -> {
                this.startingAsync = false;
                if (!plugin.isEnabled()) {
                    return;
                }
                activateRaceAt(overworld, fixedStart, finishLoc);
            });
        } else {
            findStartLocationAsync(overworld, 0, startLoc -> {
                if (!plugin.isEnabled()) {
                    this.startingAsync = false;
                    return;
                }
                findFinishLocationAsync(overworld, startLoc, 0, finishLoc -> {
                    this.startingAsync = false;
                    if (!plugin.isEnabled()) {
                        return;
                    }
                    activateRaceAt(overworld, startLoc, finishLoc);
                });
            });
        }
        return true;
    }

    private void activateRaceAt(World w, Location startLoc, Location finishLoc) {
        this.world = w;
        this.startCenter = normalizeBlockLocation(startLoc);
        this.finishCenter = normalizeBlockLocation(finishLoc);
        this.phase = Phase.PREP;
        this.phaseSecondsRemaining = PREP_DURATION_SECONDS;
        this.compassTickCounter = 0;

        this.participants.clear();
        this.savedReturnLocations.clear();
        this.playerHorseMap.clear();
        this.allSpawnedHorses.clear();
        this.horseRespawnCooldowns.clear();
        this.podium.clear();
        this.finishedTeamKeys.clear();
        this.originalBlocks.clear();
        this.protectedBlocks.clear();
        this.active = true;

        // Ativa KeepInventory em TODOS os mundos durante a corrida e salva o valor original
        this.previousKeepInventoryByWorld.clear();
        for (World gw : Bukkit.getWorlds()) {
            Boolean prev = gw.getGameRuleValue(GameRule.KEEP_INVENTORY);
            this.previousKeepInventoryByWorld.put(gw.getName(), prev != null ? prev : Boolean.FALSE);
            gw.setGameRule(GameRule.KEEP_INVENTORY, true);
        }

        buildFinishArch(this.finishCenter);
        updateFinishHologram();

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.GREEN,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        int totalDist = (int) Math.round(this.startCenter.distance(this.finishCenter));
        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🐴 CORRIDA DE CAVALOS INICIADA!", NamedTextColor.YELLOW, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🛡 KeepInventory está LIGADO durante todo o evento!", NamedTextColor.GREEN, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏁 Percurso: ~" + totalDist + " blocos até ", NamedTextColor.WHITE)
                .append(Component.text(formatCoords(this.finishCenter), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" ▶ Digite ", NamedTextColor.YELLOW)
                .append(Component.text("/corrida entrar", NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.text(" para ir para a largada e receber seu cavalo! (Largada em " + PREP_DURATION_SECONDS + "s)", NamedTextColor.YELLOW)));
        Bukkit.broadcast(Component.text(" 🏆 Pódio: 1º +" + TeamManager.POINTS_HORSE_RACE_1ST + " pts | 2º +" + TeamManager.POINTS_HORSE_RACE_2ND + " pts | 3º +" + TeamManager.POINTS_HORSE_RACE_3RD + " pts", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("Corrida-Chegada", "CH", this.finishCenter, XaeroWaypointUtil.COLOR_GOLD);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.RECORDS, 0.9f, 1.15f);
        }

        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    public boolean forceStartRaceNow() {
        if (!active || phase != Phase.PREP) {
            return false;
        }
        beginRacingPhase();
        return true;
    }

    public boolean joinRace(Player player) {
        if (!active || player == null || !player.isOnline()) {
            return false;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            player.sendMessage(Component.text("🐴 Você precisa pertencer a um time (/team) para participar da Corrida de Cavalos!", NamedTextColor.RED));
            return false;
        }
        if (participants.contains(player.getUniqueId())) {
            player.sendMessage(Component.text("🐴 Você já está participando da Corrida! Use /corrida cavalo se perdeu sua montaria.", NamedTextColor.YELLOW));
            return false;
        }

        // Salva local anterior para devolver o jogador ao final do evento
        savedReturnLocations.put(player.getUniqueId(), player.getLocation().clone());
        participants.add(player.getUniqueId());

        // Teleporta para a Linha de Largada com leve espalhamento para 50+ jogadores nao empilharem no mesmo bloco
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double ox = rng.nextDouble(-6.0, 6.0);
        double oz = rng.nextDouble(-6.0, 6.0);
        int tx = startCenter.getBlockX() + (int) Math.round(ox);
        int tz = startCenter.getBlockZ() + (int) Math.round(oz);
        int ty = findSafeSurfaceY(world, tx, tz) + 1;
        Location spawnSpot = new Location(world, tx + 0.5, ty + 0.2, tz + 0.5);
        // Olha na direcao da linha de chegada
        spawnSpot.setDirection(finishCenter.toVector().subtract(spawnSpot.toVector()));

        player.setFallDistance(0f);
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 4, false, false, false));
        player.teleport(spawnSpot);
        spawnAndMountRaceHorse(player, team, spawnSpot);

        if (compassManager != null) {
            compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.HORSE_RACE, finishCenter, "Linha de Chegada");
        }
        player.sendMessage(Component.text("🐴 Você entrou na Corrida de Cavalos! KeepInventory está LIGADO durante o evento.", NamedTextColor.GREEN));
        return true;
    }

    public boolean leaveRace(Player player) {
        if (!active || player == null || !participants.contains(player.getUniqueId())) {
            return false;
        }
        participants.remove(player.getUniqueId());
        removePlayerHorse(player.getUniqueId());
        if (compassManager != null) {
            compassManager.removeCompassFromPlayer(player, CompassEventType.HORSE_RACE);
        }
        Location ret = savedReturnLocations.remove(player.getUniqueId());
        if (ret != null && ret.getWorld() != null && player.isOnline()) {
            player.setFallDistance(0f);
            player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 4, false, false, false));
            player.teleport(ret);
        }
        player.sendMessage(Component.text("🐴 Você saiu da Corrida de Cavalos e retornou à sua posição anterior.", NamedTextColor.YELLOW));
        return true;
    }

    public boolean summonReplacementHorse(Player player) {
        if (!active || player == null || !participants.contains(player.getUniqueId())) {
            return false;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        long last = horseRespawnCooldowns.getOrDefault(player.getUniqueId(), 0L);
        if (now - last < HORSE_RESPAWN_COOLDOWN_MS) {
            long waitSec = Math.max(1, (HORSE_RESPAWN_COOLDOWN_MS - (now - last)) / 1000L);
            player.sendMessage(Component.text("🐴 Aguarde " + waitSec + "s para invocar outro cavalo de corrida!", NamedTextColor.RED));
            return false;
        }
        horseRespawnCooldowns.put(player.getUniqueId(), now);
        spawnAndMountRaceHorse(player, team, player.getLocation());
        player.sendMessage(Component.text("🐴 Novo Cavalo de Corrida invocado!", NamedTextColor.GREEN));
        return true;
    }

    private void spawnAndMountRaceHorse(Player player, Team team, Location loc) {
        removePlayerHorse(player.getUniqueId());

        Horse horse = loc.getWorld().spawn(loc, Horse.class, h -> {
            h.setAdult();
            h.setTamed(true);
            h.setOwner(player);
            h.setPersistent(false);
            h.setColor(Horse.Color.values()[Math.abs(team.getName().hashCode()) % Horse.Color.values().length]);
            h.setStyle(Horse.Style.WHITEFIELD);
            h.customName(Component.text("🐴 [" + team.getTag() + "] " + player.getName(), team.getColor(), TextDecoration.BOLD));
            h.setCustomNameVisible(true);
            h.getPersistentDataContainer().set(raceHorseKey, PersistentDataType.BYTE, (byte) 1);

            AttributeInstance maxHp = h.getAttribute(Attribute.MAX_HEALTH);
            if (maxHp != null) {
                maxHp.setBaseValue(32.0);
                h.setHealth(32.0);
            }
            AttributeInstance speed = h.getAttribute(Attribute.MOVEMENT_SPEED);
            if (speed != null) {
                speed.setBaseValue(0.34); // Veloz e igual para todos os competidores
            }
            AttributeInstance jump = h.getAttribute(Attribute.JUMP_STRENGTH);
            if (jump != null) {
                jump.setBaseValue(0.88);
            }

            h.getInventory().setSaddle(new ItemStack(Material.SADDLE, 1));
            h.getInventory().setArmor(new ItemStack(Material.GOLDEN_HORSE_ARMOR, 1));
        });

        playerHorseMap.put(player.getUniqueId(), horse.getUniqueId());
        allSpawnedHorses.add(horse.getUniqueId());
        horse.addPassenger(player);
    }

    private void removePlayerHorse(UUID playerId) {
        UUID horseId = playerHorseMap.remove(playerId);
        if (horseId != null) {
            Entity e = Bukkit.getEntity(horseId);
            if (e != null && e.isValid()) {
                e.eject();
                e.remove();
            }
            allSpawnedHorses.remove(horseId);
        }
    }

    private void beginRacingPhase() {
        this.phase = Phase.RACING;
        this.phaseSecondsRemaining = RACE_DURATION_SECONDS;

        Title goTitle = Title.title(
                Component.text("🐴 VALENDO! CORRA!", NamedTextColor.GREEN, TextDecoration.BOLD),
                Component.text("Siga a bússola até a Linha de Chegada! (KeepInventory ON)", NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(2), Duration.ofMillis(400))
        );

        Bukkit.broadcast(Component.text("🏁 [CORRIDA DE CAVALOS] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("LARGADA AUTORIZADA! Corram até ", NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.text(formatCoords(finishCenter), NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text("! PvP liberado, KeepInventory LIGADO!", NamedTextColor.YELLOW)));

        for (UUID uid : participants) {
            Player p = Bukkit.getPlayer(uid);
            if (p != null && p.isOnline()) {
                p.showTitle(goTitle);
                p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.MASTER, 0.7f, 1.3f);
            }
        }
        updateBossBar();
    }

    private void tickSecond() {
        if (!active) {
            return;
        }
        phaseSecondsRemaining--;

        if (phase == Phase.PREP) {
            // Mantem corredores na area de largada durante o aquecimento
            for (UUID uid : new ArrayList<>(participants)) {
                Player p = Bukkit.getPlayer(uid);
                if (p != null && p.isOnline() && p.getWorld().equals(world)) {
                    if (p.getLocation().distanceSquared(startCenter) > START_HOLD_RADIUS * START_HOLD_RADIUS) {
                        Entity vehicle = p.getVehicle();
                        Location back = startCenter.clone().add(0.5, 1.2, 0.5);
                        if (vehicle != null && isRaceHorse(vehicle)) {
                            vehicle.eject();
                            vehicle.teleport(back);
                            p.teleport(back);
                            vehicle.addPassenger(p);
                        } else {
                            p.teleport(back);
                        }
                        p.sendActionBar(Component.text("⏳ Aguarde a largada em " + Math.max(0, phaseSecondsRemaining) + "s!", NamedTextColor.YELLOW, TextDecoration.BOLD));
                    }
                }
            }

            if (phaseSecondsRemaining <= 5 && phaseSecondsRemaining > 0) {
                Title cdTitle = Title.title(
                        Component.text("⏳ " + phaseSecondsRemaining + "...", NamedTextColor.GOLD, TextDecoration.BOLD),
                        Component.text("Prepare sua montaria!", NamedTextColor.YELLOW),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(100))
                );
                for (UUID uid : participants) {
                    Player p = Bukkit.getPlayer(uid);
                    if (p != null && p.isOnline()) {
                        p.showTitle(cdTitle);
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.PLAYERS, 1.0f, 1.0f + (5 - phaseSecondsRemaining) * 0.15f);
                    }
                }
            }

            if (phaseSecondsRemaining <= 0) {
                beginRacingPhase();
            }
        } else if (phase == Phase.RACING) {
            // Verifica cruzamento da linha de chegada e mostra distancia na ActionBar
            double finishSq = FINISH_CROSS_RADIUS * FINISH_CROSS_RADIUS;
            for (UUID uid : new ArrayList<>(participants)) {
                Player p = Bukkit.getPlayer(uid);
                if (p == null || !p.isOnline() || p.isDead() || !p.getWorld().equals(world)) {
                    continue;
                }
                double distSq = p.getLocation().distanceSquared(finishCenter);
                if (distSq <= finishSq) {
                    handlePlayerCrossedFinish(p);
                    if (!active) {
                        return;
                    }
                } else {
                    int dist = (int) Math.round(Math.sqrt(distSq));
                    p.sendActionBar(Component.text("🏁 Chegada a " + dist + "m | 🛡 KeepInventory ON | /corrida cavalo", NamedTextColor.GOLD));
                }
            }

            if (isChunkLoaded(finishCenter)) {
                world.spawnParticle(Particle.FIREWORK, finishCenter.clone().add(0.5, 3.0, 0.5), 8, 2.0, 1.0, 2.0, 0.04);
                updateFinishHologram();
            }

            if (phaseSecondsRemaining <= 0) {
                finishRaceWithSummary();
                return;
            }
        }

        updateBossBar();

        compassTickCounter++;
        if (compassTickCounter >= 3) {
            compassTickCounter = 0;
            for (UUID uid : participants) {
                Player p = Bukkit.getPlayer(uid);
                if (p != null && p.isOnline() && compassManager != null) {
                    compassManager.giveOrUpdatePlayerCompass(p, CompassEventType.HORSE_RACE, finishCenter, "Linha de Chegada");
                }
            }
        }
    }

    private void handlePlayerCrossedFinish(Player player) {
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            return;
        }
        String teamKey = team.getName().toLowerCase(Locale.ROOT);
        if (finishedTeamKeys.contains(teamKey)) {
            return; // Este time ja garantiu posicao no podio
        }

        int pos = podium.size() + 1;
        if (pos > 3) {
            return;
        }
        int pts = switch (pos) {
            case 1 -> TeamManager.POINTS_HORSE_RACE_1ST;
            case 2 -> TeamManager.POINTS_HORSE_RACE_2ND;
            default -> TeamManager.POINTS_HORSE_RACE_3RD;
        };

        finishedTeamKeys.add(teamKey);
        PodiumEntry entry = new PodiumEntry(pos, teamKey, "[" + team.getTag() + "] " + team.getName(), team.getColor(), player.getName(), pts);
        podium.add(entry);

        teamManager.awardTeamPoints(team, pts, pos + "º lugar na Corrida de Cavalos (" + player.getName() + ")");
        spawnVictoryFireworks(finishCenter.clone().add(0.5, 2.0, 0.5), team.getColor());

        String medal = switch (pos) {
            case 1 -> "🥇 1º LUGAR";
            case 2 -> "🥈 2º LUGAR";
            default -> "🥉 3º LUGAR";
        };

        Bukkit.broadcast(Component.text("🏁 [CORRIDA DE CAVALOS] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(medal + ": ", NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(entry.teamDisplay(), entry.color(), TextDecoration.BOLD))
                .append(Component.text(" (" + player.getName() + ") ganhou ", NamedTextColor.WHITE))
                .append(Component.text("+" + pts + " pontos!", NamedTextColor.GOLD, TextDecoration.BOLD)));

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.MASTER, 0.7f, 1.15f);
        }

        // Encerra assim que o podio de 3 times completar (ou todos os times participantes cruzarem)
        Set<String> participatingTeams = new HashSet<>();
        for (UUID uid : participants) {
            Team pt = teamManager.getPlayerTeam(uid);
            if (pt != null) {
                participatingTeams.add(pt.getName().toLowerCase(Locale.ROOT));
            }
        }
        int targetPodiumSize = Math.min(3, Math.max(1, participatingTeams.size()));
        if (podium.size() >= targetPodiumSize) {
            finishRaceWithSummary();
        }
    }

    private void finishRaceWithSummary() {
        List<PodiumEntry> snapshot = new ArrayList<>(podium);
        stopEvent(false);

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏁 CORRIDA DE CAVALOS ENCERRADA!", NamedTextColor.YELLOW, TextDecoration.BOLD));
        if (snapshot.isEmpty()) {
            Bukkit.broadcast(Component.text(" Nenhum corredor cruzou a Linha de Chegada a tempo.", NamedTextColor.GRAY));
        } else {
            for (PodiumEntry e : snapshot) {
                String medal = switch (e.position()) {
                    case 1 -> "🥇 1º";
                    case 2 -> "🥈 2º";
                    default -> "🥉 3º";
                };
                Bukkit.broadcast(Component.text("  " + medal + " ", NamedTextColor.YELLOW, TextDecoration.BOLD)
                        .append(Component.text(e.teamDisplay(), e.color(), TextDecoration.BOLD))
                        .append(Component.text(" (" + e.playerName() + ") — ", NamedTextColor.WHITE))
                        .append(Component.text("+" + e.points() + " pts", NamedTextColor.GOLD, TextDecoration.BOLD)));
            }
        }
        Bukkit.broadcast(Component.text(" 🛡 KeepInventory foi restaurado ao padrão normal do servidor.", NamedTextColor.GREEN));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());
    }

    public void stopEvent(boolean announceCancel) {
        if (!active && !startingAsync) {
            return;
        }
        this.active = false;
        this.startingAsync = false;
        this.phase = Phase.IDLE;

        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }

        // Restaura KeepInventory exatamente ao estado anterior em cada mundo
        for (Map.Entry<String, Boolean> entry : previousKeepInventoryByWorld.entrySet()) {
            World gw = Bukkit.getWorld(entry.getKey());
            if (gw != null) {
                gw.setGameRule(GameRule.KEEP_INVENTORY, entry.getValue() != null && entry.getValue());
            }
        }
        previousKeepInventoryByWorld.clear();

        // Remove todos os cavalos da corrida
        for (UUID horseId : new ArrayList<>(allSpawnedHorses)) {
            Entity e = Bukkit.getEntity(horseId);
            if (e != null && e.isValid()) {
                e.eject();
                e.remove();
            }
        }
        allSpawnedHorses.clear();
        if (world != null) {
            for (Entity e : world.getEntities()) {
                if (isRaceHorse(e)) {
                    e.eject();
                    e.remove();
                }
            }
        }
        playerHorseMap.clear();
        horseRespawnCooldowns.clear();

        // Devolve participantes para o local anterior com seguranca
        for (UUID uid : new ArrayList<>(participants)) {
            Player p = Bukkit.getPlayer(uid);
            Location ret = savedReturnLocations.get(uid);
            if (p != null && p.isOnline() && ret != null && ret.getWorld() != null) {
                p.setFallDistance(0f);
                p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 100, 4, false, false, false));
                p.teleport(ret);
            }
        }
        participants.clear();
        savedReturnLocations.clear();

        // Remove holograma da chegada
        if (finishHologramId != null) {
            Entity e = Bukkit.getEntity(finishHologramId);
            if (e != null) {
                e.remove();
            }
            finishHologramId = null;
        }

        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }

        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.HORSE_RACE);
        }

        restoreAllBlocksSafely();
        podium.clear();
        finishedTeamKeys.clear();

        if (announceCancel) {
            Bukkit.broadcast(Component.text("🐴 [Corrida de Cavalos] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("A Corrida foi encerrada por um administrador e o KeepInventory foi restaurado.", NamedTextColor.YELLOW)));
        }
    }

    public void shutdown() {
        stopEvent(false);
    }

    public void handlePlayerJoin(Player player) {
        if (!active || player == null) {
            return;
        }
        if (bossBar != null) {
            player.showBossBar(bossBar);
        }
        if (participants.contains(player.getUniqueId()) && compassManager != null) {
            compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.HORSE_RACE, finishCenter, "Linha de Chegada");
        }
    }

    public void handlePlayerRespawn(Player player, Location respawnLoc) {
        // Se um participante morrer durante a corrida (com KeepInventory ON), permite invocar cavalo de novo
        if (active && participants.contains(player.getUniqueId())) {
            horseRespawnCooldowns.remove(player.getUniqueId());
            player.sendMessage(Component.text("🐴 KeepInventory protegeu seus itens! Use /corrida cavalo se precisar de outra montaria.", NamedTextColor.GREEN));
        }
    }

    // =========================================================================
    // ARCO DE CHEGADA E RESTAURACAO
    // =========================================================================

    private void buildFinishArch(Location center) {
        World w = center.getWorld();
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();

        // Piso xadrez 7x5
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Material floorMat = ((dx + dz) % 2 == 0) ? Material.WHITE_CONCRETE : Material.BLACK_CONCRETE;
                setArchBlock(w.getBlockAt(cx + dx, cy, cz + dz), floorMat);
                for (int dy = 1; dy <= 5; dy++) {
                    Block above = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (!above.getType().isAir()) {
                        setArchBlock(above, Material.AIR);
                    }
                }
            }
        }

        // 2 Pilares laterais do arco (altura 5)
        for (int dy = 1; dy <= 5; dy++) {
            Material mat = (dy % 2 == 0) ? Material.GOLD_BLOCK : Material.QUARTZ_PILLAR;
            setArchBlock(w.getBlockAt(cx - 3, cy + dy, cz), mat);
            setArchBlock(w.getBlockAt(cx + 3, cy + dy, cz), mat);
        }

        // Travessa superior do arco com lanternas do mar
        for (int dx = -3; dx <= 3; dx++) {
            Material topMat = (dx == 0) ? Material.SEA_LANTERN : ((Math.abs(dx) == 2) ? Material.GOLD_BLOCK : Material.QUARTZ_BLOCK);
            setArchBlock(w.getBlockAt(cx + dx, cy + 5, cz), topMat);
        }
    }

    private void setArchBlock(Block b, Material mat) {
        if (!canModifyBlock(b)) {
            return;
        }
        Location norm = normalizeBlockLocation(b.getLocation());
        originalBlocks.computeIfAbsent(norm, k -> b.getBlockData().clone());
        protectedBlocks.add(norm);
        b.setType(mat, false);
    }

    private boolean canModifyBlock(Block b) {
        Material type = b.getType();
        if (type == Material.BEDROCK || type == Material.BARRIER || type == Material.END_PORTAL_FRAME
                || type == Material.END_PORTAL || type == Material.NETHER_PORTAL) {
            return false;
        }
        return !(b.getState() instanceof TileState);
    }

    private void restoreAllBlocksSafely() {
        if (originalBlocks.isEmpty()) {
            return;
        }
        for (Map.Entry<Location, BlockData> entry : originalBlocks.entrySet()) {
            Location loc = entry.getKey();
            if (loc.getWorld() != null) {
                loc.getBlock().setBlockData(entry.getValue(), false);
            }
        }
        originalBlocks.clear();
        protectedBlocks.clear();
    }

    private void updateFinishHologram() {
        if (finishCenter == null || !isChunkEntitiesReady(finishCenter)) {
            return;
        }
        Location holoLoc = finishCenter.clone().add(0.5, 6.4, 0.5);
        TextDisplay holo = null;
        if (finishHologramId != null) {
            Entity e = Bukkit.getEntity(finishHologramId);
            if (e instanceof TextDisplay td && td.isValid()) {
                holo = td;
            }
        }
        if (holo == null) {
            holo = world.spawn(holoLoc, TextDisplay.class, td -> {
                td.setBillboard(Display.Billboard.CENTER);
                td.setShadowed(true);
                td.setSeeThrough(true);
                td.setPersistent(false);
                td.setBackgroundColor(Color.fromARGB(170, 35, 25, 5));
                td.getPersistentDataContainer().set(raceHoloKey, PersistentDataType.BYTE, (byte) 1);
            });
            finishHologramId = holo.getUniqueId();
        }
        holo.text(
                Component.text("🏁 LINHA DE CHEGADA — CORRIDA DE CAVALOS", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Pódio: " + podium.size() + "/3 times", NamedTextColor.YELLOW))
        );
    }

    private void updateBossBar() {
        if (bossBar == null) {
            return;
        }
        bossBar.name(buildBossBarTitle());
        if (phase == Phase.PREP) {
            bossBar.color(BossBar.Color.GREEN);
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) phaseSecondsRemaining / PREP_DURATION_SECONDS)));
        } else {
            bossBar.color(BossBar.Color.YELLOW);
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) phaseSecondsRemaining / RACE_DURATION_SECONDS)));
        }
    }

    private Component buildBossBarTitle() {
        if (phase == Phase.PREP) {
            return Component.text("🐴 CORRIDA DE CAVALOS ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("| Use /corrida entrar ", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text("| Largada em: " + phaseSecondsRemaining + "s", NamedTextColor.YELLOW));
        }
        return Component.text("🏁 CORRIDA DE CAVALOS ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("| KeepInventory ON ", NamedTextColor.GREEN))
                .append(Component.text("| Pódio: " + podium.size() + "/3 ", NamedTextColor.AQUA))
                .append(Component.text("| ⏳ " + formatTime(phaseSecondsRemaining), NamedTextColor.WHITE));
    }

    private void spawnVictoryFireworks(Location loc, NamedTextColor namedColor) {
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        Color fwColor = (namedColor != null) ? Color.fromRGB(namedColor.value()) : Color.YELLOW;
        for (int i = 0; i < 3; i++) {
            Location fwLoc = loc.clone().add((i - 1) * 1.5, 0.5, (i - 1) * 0.8);
            loc.getWorld().spawn(fwLoc, Firework.class, fw -> {
                FireworkMeta meta = fw.getFireworkMeta();
                meta.addEffect(FireworkEffect.builder()
                        .with(FireworkEffect.Type.BALL_LARGE)
                        .withColor(fwColor, Color.WHITE)
                        .withTrail()
                        .build());
                meta.setPower(1);
                fw.setFireworkMeta(meta);
            });
        }
    }

    // =========================================================================
    // BUSCA ASSINCRONA DE LARGADA E CHEGADA
    // =========================================================================

    private void findStartLocationAsync(World w, int attempt, Consumer<Location> callback) {
        if (!plugin.isEnabled()) {
            return;
        }
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        int x = spawn.getBlockX() + 180;
        int z = spawn.getBlockZ() + 180;
        if (attempt < 20) {
            for (int tries = 0; tries < 25; tries++) {
                double angle = rng.nextDouble(0, Math.PI * 2);
                double dist = rng.nextDouble(150.0, 450.0);
                int candX = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
                int candZ = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
                if (!isLocationUnsafe(w, candX, candZ)) {
                    x = candX;
                    z = candZ;
                    break;
                }
            }
        }
        final int fx = x, fz = z;
        w.getChunkAtAsync(fx >> 4, fz >> 4).thenAccept(chunk -> {
            if (!plugin.isEnabled()) {
                return;
            }
            int y = findSafeSurfaceY(w, fx, fz);
            Block ground = w.getBlockAt(fx, y, fz);
            if ((ground.isLiquid() || !ground.getType().isSolid()) && attempt < 20) {
                findStartLocationAsync(w, attempt + 1, callback);
                return;
            }
            callback.accept(new Location(w, fx, y, fz));
        });
    }

    private void findFinishLocationAsync(World w, Location start, int attempt, Consumer<Location> callback) {
        if (!plugin.isEnabled()) {
            return;
        }
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int x = start.getBlockX() + 950;
        int z = start.getBlockZ();

        if (attempt < 25) {
            for (int tries = 0; tries < 30; tries++) {
                double angle = rng.nextDouble(0, Math.PI * 2);
                double dist = rng.nextDouble(MIN_FINISH_DISTANCE, MAX_FINISH_DISTANCE);
                int candX = start.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
                int candZ = start.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
                if (!isLocationUnsafe(w, candX, candZ)) {
                    x = candX;
                    z = candZ;
                    break;
                }
            }
        }

        final int fx = x, fz = z;
        w.getChunkAtAsync(fx >> 4, fz >> 4).thenAccept(chunk -> {
            if (!plugin.isEnabled()) {
                return;
            }
            int y = findSafeSurfaceY(w, fx, fz);
            Block ground = w.getBlockAt(fx, y, fz);
            if ((ground.isLiquid() || !ground.getType().isSolid() || hasNearbyTileEntities(w, fx, y, fz)) && attempt < 25) {
                findFinishLocationAsync(w, start, attempt + 1, callback);
                return;
            }
            callback.accept(new Location(w, fx, y, fz));
        });
    }

    private boolean isLocationUnsafe(World w, int x, int z) {
        Location probe = new Location(w, x, 64, z);
        if (zoneManager != null && (zoneManager.isBuildProtected(probe) || zoneManager.isPvpBlocked(probe))) {
            return true;
        }
        if (baseManager != null) {
            for (BaseManager.TeamBase base : baseManager.getAllBases()) {
                if (w.getName().equalsIgnoreCase(base.getWorldName())) {
                    if (Math.abs(x - base.getCenterX()) <= BaseManager.BASE_RADIUS + 25
                            && Math.abs(z - base.getCenterZ()) <= BaseManager.BASE_RADIUS + 25) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasNearbyTileEntities(World w, int cx, int cy, int cz) {
        for (int dx = -3; dx <= 3; dx += 2) {
            for (int dz = -2; dz <= 2; dz += 2) {
                for (int dy = 0; dy <= 4; dy++) {
                    if (w.getBlockAt(cx + dx, cy + dy, cz + dz).getState() instanceof TileState) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private int findSafeSurfaceY(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z);
        int minY = w.getMinHeight() + 1;
        while (y > minY) {
            Material type = w.getBlockAt(x, y, z).getType();
            if (type.isAir() || Tag.LEAVES.isTagged(type) || Tag.FLOWERS.isTagged(type)
                    || type == Material.SHORT_GRASS || type == Material.TALL_GRASS
                    || type == Material.SNOW || type == Material.VINE) {
                y--;
                continue;
            }
            break;
        }
        return y;
    }

    private boolean isChunkLoaded(Location loc) {
        return loc != null && loc.getWorld() != null && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
    }

    private boolean isChunkEntitiesReady(Location loc) {
        return isChunkLoaded(loc) && loc.getWorld().getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4).isEntitiesLoaded();
    }

    private static Location normalizeBlockLocation(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        return new Location(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    private World getDefaultOverworld() {
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                return w;
            }
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    public static String formatCoords(Location loc) {
        if (loc == null) {
            return "Desconhecido";
        }
        return "X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ();
    }

    private static String formatTime(int totalSeconds) {
        int safe = Math.max(0, totalSeconds);
        int m = safe / 60;
        int s = safe % 60;
        return String.format("%02d:%02d", m, s);
    }
}
