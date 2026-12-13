package com.eduardo.teams.boatrace;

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
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Evento Corrida de Barcos no Gelo Azul (/barcos):
 * - PvP 100% DESLIGADO para todos os participantes!
 * - Constroi uma Mega Pista Elevada de Gelo Azul (~260 blocos) com curvas em S, guarda-corpos de vidro azul,
 *   arcos iluminados de cristal/quartzo, pilares de slalom, portal de largada e estadio de chegada.
 * - Jogadores com time usam /barcos entrar e recebem um Barco de Corrida (cor de madeira por time).
 * - Podio (1 vaga por time): 1o +45 pts | 2o +30 pts | 3o +20 pts.
 * - Ao terminar, remove barcos, restaura 100% dos blocos e devolve os jogadores com seguranca.
 */
public class BoatRaceManager {

    public enum Phase {
        IDLE,
        PREP,
        RACING
    }

    public static final int PREP_DURATION_SECONDS = 40;
    public static final int RACE_DURATION_SECONDS = 8 * 60; // 8 minutos maximos
    public static final int TRACK_LENGTH = 1300;
    public static final int GATE_Z_OFFSET = 14;
    public static final int FINISH_Z_OFFSET = 1292;
    private static final long BOAT_RESPAWN_COOLDOWN_MS = 8_000L;

    private static final EntityType[] BOAT_TYPES = {
            EntityType.OAK_BOAT,
            EntityType.SPRUCE_BOAT,
            EntityType.BIRCH_BOAT,
            EntityType.JUNGLE_BOAT,
            EntityType.ACACIA_BOAT,
            EntityType.DARK_OAK_BOAT,
            EntityType.MANGROVE_BOAT,
            EntityType.CHERRY_BOAT
    };

    public record PodiumEntry(int position, String teamKey, String teamDisplay, NamedTextColor color, String playerName, int points) {}

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey raceBoatKey;
    private final NamespacedKey raceHoloKey;

    private boolean active = false;
    private boolean startingAsync = false;
    private Phase phase = Phase.IDLE;
    private World world;
    private int originX;
    private int trackY;
    private int originZ;
    private Location startCenter;
    private Location finishCenter;

    private int phaseSecondsRemaining = 0;
    private int compassTickCounter = 0;
    private UUID startHoloId;
    private UUID finishHoloId;

    private final Set<UUID> participants = new HashSet<>();
    private final Map<UUID, Location> savedReturnLocations = new HashMap<>();
    private final Map<UUID, UUID> playerBoatMap = new HashMap<>();
    private final Set<UUID> allSpawnedBoats = new HashSet<>();
    private final Map<UUID, Long> boatRespawnCooldowns = new HashMap<>();
    private final List<Location> startGateBlocks = new ArrayList<>();

    private final List<PodiumEntry> podium = new ArrayList<>();
    private final Set<String> finishedTeamKeys = new HashSet<>();

    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final Set<Location> protectedBlocks = new HashSet<>();

    private BossBar bossBar;
    private BukkitTask tickTask;

    public BoatRaceManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.raceBoatKey = new NamespacedKey(plugin, "boatrace_boat");
        this.raceHoloKey = new NamespacedKey(plugin, "boatrace_hologram");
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

    public boolean isRaceBoat(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(raceBoatKey, PersistentDataType.BYTE);
    }

    public boolean isProtectedStructureBlock(Block block) {
        return active && block != null && protectedBlocks.contains(normalizeBlockLocation(block.getLocation()));
    }

    public String getStatusSummary() {
        if (startingAsync) {
            return "Construindo a Mega Pista de Gelo Azul...";
        }
        if (!active) {
            return "Nenhuma Corrida de Barcos ativa no momento.";
        }
        String phaseStr = (phase == Phase.PREP) ? "Preparação (Largada em " + phaseSecondsRemaining + "s)" : "Em andamento (" + formatTime(phaseSecondsRemaining) + ")";
        return phaseStr + " | Pilotos: " + participants.size() + " | Pódio: " + podium.size() + "/3 | PvP: DESLIGADO";
    }

    private int getTrackCenterX(int dz) {
        if (dz <= GATE_Z_OFFSET + 6) {
            return originX;
        }
        if (dz >= FINISH_Z_OFFSET - 10) {
            int ref = FINISH_Z_OFFSET - 10;
            int endCurve = (int) Math.round(Math.sin(ref * 0.018) * 32.0 + Math.sin(ref * 0.048) * 10.0);
            return originX + endCurve;
        }
        double t = dz - (GATE_Z_OFFSET + 6);
        double smoothIn = Math.min(1.0, t / 30.0);
        int offset = (int) Math.round(smoothIn * (Math.sin(dz * 0.018) * 32.0 + Math.sin(dz * 0.048) * 10.0));
        return originX + offset;
    }

    public boolean startEvent(Location optionalOrigin) {
        World overworld = (optionalOrigin != null
                && optionalOrigin.getWorld() != null
                && optionalOrigin.getWorld().getEnvironment() == World.Environment.NORMAL)
                ? optionalOrigin.getWorld()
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

        Location spawn = overworld.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int chosenX;
        int chosenZ;
        if (optionalOrigin != null) {
            chosenX = optionalOrigin.getBlockX();
            chosenZ = optionalOrigin.getBlockZ();
        } else {
            double angle = rng.nextDouble(0, Math.PI * 2);
            double dist = rng.nextDouble(220.0, 620.0);
            chosenX = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
            chosenZ = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
        }

        // Pre-carrega assincronamente os chunks ao longo de toda a mega pista de 1300 blocos (zero lag!)
        Set<Long> neededChunks = new HashSet<>();
        for (int dz = -6; dz <= TRACK_LENGTH + 18; dz += 16) {
            int cxEst = chosenX + (int) Math.round(Math.sin(dz * 0.018) * 32.0 + Math.sin(dz * 0.048) * 10.0);
            for (int ox = -24; ox <= 24; ox += 16) {
                int chunkX = (cxEst + ox) >> 4;
                int chunkZ = (chosenZ + dz) >> 4;
                neededChunks.add((((long) chunkX) << 32) | (chunkZ & 0xffffffffL));
            }
        }

        List<CompletableFuture<?>> futures = new ArrayList<>();
        for (long key : neededChunks) {
            int cx = (int) (key >> 32);
            int cz = (int) key;
            futures.add(overworld.getChunkAtAsync(cx, cz));
        }

        final int fx = chosenX;
        final int fz = chosenZ;
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).thenRun(() ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    this.startingAsync = false;
                    if (!plugin.isEnabled()) {
                        return;
                    }
                    activateTrackAt(overworld, fx, fz);
                })
        );
        return true;
    }

    private void activateTrackAt(World w, int startX, int startZ) {
        this.world = w;
        this.originX = startX;
        this.originZ = startZ;

        // Calcula altura segura acima do terreno mais alto ao longo de toda a pista
        int maxGroundY = 70;
        for (int dz = 0; dz <= TRACK_LENGTH; dz += 16) {
            int cx = getTrackCenterX(dz);
            int y = w.getHighestBlockYAt(cx, startZ + dz);
            if (y > maxGroundY) {
                maxGroundY = y;
            }
        }
        this.trackY = Math.min(w.getMaxHeight() - 25, maxGroundY + 34);

        this.startCenter = new Location(w, originX + 0.5, trackY + 1.0, originZ + 6.5);
        int finishX = getTrackCenterX(FINISH_Z_OFFSET);
        this.finishCenter = new Location(w, finishX + 0.5, trackY + 1.0, originZ + FINISH_Z_OFFSET + 0.5);

        this.phase = Phase.PREP;
        this.phaseSecondsRemaining = PREP_DURATION_SECONDS;
        this.compassTickCounter = 0;
        this.participants.clear();
        this.savedReturnLocations.clear();
        this.playerBoatMap.clear();
        this.allSpawnedBoats.clear();
        this.boatRespawnCooldowns.clear();
        this.startGateBlocks.clear();
        this.podium.clear();
        this.finishedTeamKeys.clear();
        this.originalBlocks.clear();
        this.protectedBlocks.clear();
        this.active = true;

        buildGrandIceTrack();
        spawnHolograms();

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.BLUE,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.AQUA, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" ⛵ CORRIDA DE BARCOS NO GELO AZUL!", NamedTextColor.WHITE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" ❄ Mega pista suspensa de 1.300 blocos de Gelo Azul com curvas, slalom e arcos de cristal!", NamedTextColor.AQUA));
        Bukkit.broadcast(Component.text(" 🕊 PvP DESLIGADO durante a corrida — pura velocidade e drift!", NamedTextColor.GREEN, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" ▶ Digite ", NamedTextColor.YELLOW)
                .append(Component.text("/barcos entrar", NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.text(" para ir para o grid de largada! (Largada em " + PREP_DURATION_SECONDS + "s)", NamedTextColor.YELLOW)));
        Bukkit.broadcast(Component.text(" 🏆 Pódio: 1º +" + TeamManager.POINTS_BOAT_RACE_1ST + " pts | 2º +" + TeamManager.POINTS_BOAT_RACE_2ND + " pts | 3º +" + TeamManager.POINTS_BOAT_RACE_3RD + " pts", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.AQUA, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("Pista-Gelo-Largada", "BG", startCenter, XaeroWaypointUtil.COLOR_AQUA);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.RECORDS, 0.85f, 1.3f);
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
            player.sendMessage(Component.text("⛵ Você precisa pertencer a um time (/team) para correr!", NamedTextColor.RED));
            return false;
        }
        if (participants.contains(player.getUniqueId())) {
            player.sendMessage(Component.text("⛵ Você já está na Corrida de Barcos! Use /barcos barco se precisar de outro barco.", NamedTextColor.YELLOW));
            return false;
        }

        savedReturnLocations.put(player.getUniqueId(), player.getLocation().clone());
        participants.add(player.getUniqueId());

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double ox = rng.nextDouble(-6.0, 6.0);
        double oz = rng.nextDouble(-3.0, 4.0);
        Location gridSpot = new Location(world, originX + 0.5 + ox, trackY + 1.15, originZ + 6.5 + oz, 0.0f, 0.0f);

        player.setFallDistance(0f);
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 4, false, false, false));
        player.teleport(gridSpot);
        spawnAndMountRaceBoat(player, team, gridSpot);

        if (compassManager != null) {
            compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.BOAT_RACE, finishCenter, "Linha de Chegada");
        }
        player.sendMessage(Component.text("⛵ Bem-vindo à Corrida de Barcos no Gelo! PvP está DESLIGADO — faça drift até a chegada!", NamedTextColor.AQUA));
        return true;
    }

    public boolean leaveRace(Player player) {
        if (!active || player == null || !participants.contains(player.getUniqueId())) {
            return false;
        }
        participants.remove(player.getUniqueId());
        removePlayerBoat(player.getUniqueId());
        if (compassManager != null) {
            compassManager.removeCompassFromPlayer(player, CompassEventType.BOAT_RACE);
        }
        Location ret = savedReturnLocations.remove(player.getUniqueId());
        if (ret != null && ret.getWorld() != null && player.isOnline()) {
            player.setFallDistance(0f);
            player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 4, false, false, false));
            player.teleport(ret);
        }
        player.sendMessage(Component.text("⛵ Você saiu da Corrida de Barcos e voltou ao seu local original.", NamedTextColor.YELLOW));
        return true;
    }

    public boolean summonReplacementBoat(Player player) {
        if (!active || player == null || !participants.contains(player.getUniqueId())) {
            return false;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        long last = boatRespawnCooldowns.getOrDefault(player.getUniqueId(), 0L);
        if (now - last < BOAT_RESPAWN_COOLDOWN_MS) {
            long waitSec = Math.max(1, (BOAT_RESPAWN_COOLDOWN_MS - (now - last)) / 1000L);
            player.sendMessage(Component.text("⛵ Aguarde " + waitSec + "s para invocar outro barco!", NamedTextColor.RED));
            return false;
        }
        boatRespawnCooldowns.put(player.getUniqueId(), now);

        Location loc = player.getLocation();
        // Se caiu da pista por algum motivo, coloca de volta no centro da pista naquela altura Z
        if (loc.getBlockY() < trackY - 2) {
            int clampedDz = Math.max(4, Math.min(FINISH_Z_OFFSET - 10, loc.getBlockZ() - originZ));
            loc = new Location(world, getTrackCenterX(clampedDz) + 0.5, trackY + 1.15, originZ + clampedDz + 0.5, 0.0f, 0.0f);
            player.teleport(loc);
        }
        spawnAndMountRaceBoat(player, team, loc);
        player.sendMessage(Component.text("⛵ Novo Barco de Corrida posicionado!", NamedTextColor.GREEN));
        return true;
    }

    private void spawnAndMountRaceBoat(Player player, Team team, Location loc) {
        removePlayerBoat(player.getUniqueId());
        EntityType boatType = BOAT_TYPES[Math.abs(team.getName().hashCode()) % BOAT_TYPES.length];
        Entity boat = loc.getWorld().spawnEntity(loc, boatType);
        boat.setInvulnerable(true);
        boat.setPersistent(false);
        boat.customName(Component.text("⛵ [" + team.getTag() + "] " + player.getName(), team.getColor(), TextDecoration.BOLD));
        boat.setCustomNameVisible(true);
        boat.getPersistentDataContainer().set(raceBoatKey, PersistentDataType.BYTE, (byte) 1);

        playerBoatMap.put(player.getUniqueId(), boat.getUniqueId());
        allSpawnedBoats.add(boat.getUniqueId());
        boat.addPassenger(player);
    }

    private void removePlayerBoat(UUID playerId) {
        UUID boatId = playerBoatMap.remove(playerId);
        if (boatId != null) {
            Entity e = Bukkit.getEntity(boatId);
            if (e != null && e.isValid()) {
                e.eject();
                e.remove();
            }
            allSpawnedBoats.remove(boatId);
        }
    }

    private void beginRacingPhase() {
        this.phase = Phase.RACING;
        this.phaseSecondsRemaining = RACE_DURATION_SECONDS;

        // Abre a barreira vermelha de largada com efeito sonoro e particulas!
        for (Location gateLoc : startGateBlocks) {
            if (gateLoc.getWorld() != null) {
                gateLoc.getBlock().setType(Material.AIR, false);
                gateLoc.getWorld().spawnParticle(Particle.FIREWORK, gateLoc.clone().add(0.5, 0.5, 0.5), 3, 0.2, 0.2, 0.2, 0.05);
            }
        }

        Title goTitle = Title.title(
                Component.text("⛵ LARGADA! ACELERA!", NamedTextColor.AQUA, TextDecoration.BOLD),
                Component.text("Deslize pelo Gelo Azul até o Estádio de Chegada!", NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(2), Duration.ofMillis(400))
        );
        Bukkit.broadcast(Component.text("🏁 [CORRIDA DE BARCOS] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(Component.text("BARREIRA ABERTA! VALENDO!", NamedTextColor.GREEN, TextDecoration.BOLD)));

        for (UUID uid : participants) {
            Player p = Bukkit.getPlayer(uid);
            if (p != null && p.isOnline()) {
                p.showTitle(goTitle);
                p.playSound(p.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.MASTER, 1.0f, 1.2f);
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
            for (UUID uid : new ArrayList<>(participants)) {
                Player p = Bukkit.getPlayer(uid);
                if (p != null && p.isOnline() && p.getWorld().equals(world)) {
                    if (p.getLocation().getBlockZ() >= originZ + GATE_Z_OFFSET - 1 || p.getLocation().getBlockY() < trackY - 2) {
                        teleportBackToTrackSpot(p, 6);
                    }
                }
            }
            if (phaseSecondsRemaining <= 5 && phaseSecondsRemaining > 0) {
                Title cdTitle = Title.title(
                        Component.text("❄ " + phaseSecondsRemaining + "...", NamedTextColor.AQUA, TextDecoration.BOLD),
                        Component.text("Prepare o drift no barco!", NamedTextColor.WHITE),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(100))
                );
                for (UUID uid : participants) {
                    Player p = Bukkit.getPlayer(uid);
                    if (p != null && p.isOnline()) {
                        p.showTitle(cdTitle);
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.PLAYERS, 1.0f, 1.0f + (5 - phaseSecondsRemaining) * 0.18f);
                    }
                }
            }
            if (phaseSecondsRemaining <= 0) {
                beginRacingPhase();
            }
        } else if (phase == Phase.RACING) {
            for (UUID uid : new ArrayList<>(participants)) {
                Player p = Bukkit.getPlayer(uid);
                if (p == null || !p.isOnline() || p.isDead() || !p.getWorld().equals(world)) {
                    continue;
                }
                // Resgata automaticamente para a pista se alguem cair para baixo
                if (p.getLocation().getBlockY() < trackY - 3) {
                    int clampedDz = Math.max(4, Math.min(FINISH_Z_OFFSET - 10, p.getLocation().getBlockZ() - originZ));
                    teleportBackToTrackSpot(p, clampedDz);
                    p.sendActionBar(Component.text("❄ Devolvido à pista de gelo!", NamedTextColor.AQUA));
                    continue;
                }

                // Verifica cruzamento da linha de chegada (dz >= FINISH_Z_OFFSET)
                if (p.getLocation().getBlockZ() >= originZ + FINISH_Z_OFFSET
                        && Math.abs(p.getLocation().getBlockX() - finishCenter.getBlockX()) <= 12) {
                    handlePlayerCrossedFinish(p);
                    if (!active) {
                        return;
                    }
                } else {
                    int pct = Math.max(0, Math.min(99, (int) Math.round(((p.getLocation().getZ() - (originZ + GATE_Z_OFFSET)) * 100.0) / (FINISH_Z_OFFSET - GATE_Z_OFFSET))));
                    p.sendActionBar(Component.text("⛵ Progresso: " + pct + "% | 🕊 PvP OFF | /barcos barco", NamedTextColor.AQUA, TextDecoration.BOLD));
                }
            }

            if (isChunkLoaded(finishCenter)) {
                world.spawnParticle(Particle.SNOWFLAKE, finishCenter.clone().add(0, 3.0, 0), 16, 4.0, 1.5, 1.0, 0.02);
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
                    compassManager.giveOrUpdatePlayerCompass(p, CompassEventType.BOAT_RACE, finishCenter, "Linha de Chegada");
                }
            }
        }
    }

    private void teleportBackToTrackSpot(Player player, int dz) {
        Location spot = new Location(world, getTrackCenterX(dz) + 0.5, trackY + 1.15, originZ + dz + 0.5, 0.0f, 0.0f);
        Entity vehicle = player.getVehicle();
        if (vehicle != null && isRaceBoat(vehicle)) {
            vehicle.eject();
            vehicle.teleport(spot);
            player.teleport(spot);
            vehicle.addPassenger(player);
        } else {
            player.teleport(spot);
            Team t = teamManager.getPlayerTeam(player.getUniqueId());
            if (t != null) {
                spawnAndMountRaceBoat(player, t, spot);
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
            return;
        }

        int pos = podium.size() + 1;
        if (pos > 3) {
            return;
        }
        int pts = switch (pos) {
            case 1 -> TeamManager.POINTS_BOAT_RACE_1ST;
            case 2 -> TeamManager.POINTS_BOAT_RACE_2ND;
            default -> TeamManager.POINTS_BOAT_RACE_3RD;
        };

        finishedTeamKeys.add(teamKey);
        PodiumEntry entry = new PodiumEntry(pos, teamKey, "[" + team.getTag() + "] " + team.getName(), team.getColor(), player.getName(), pts);
        podium.add(entry);

        teamManager.awardTeamPoints(team, pts, pos + "º lugar na Corrida de Barcos no Gelo (" + player.getName() + ")");
        spawnVictoryFireworks(finishCenter.clone().add(0, 3.0, 0), team.getColor());

        String medal = switch (pos) {
            case 1 -> "🥇 1º LUGAR";
            case 2 -> "🥈 2º LUGAR";
            default -> "🥉 3º LUGAR";
        };
        Bukkit.broadcast(Component.text("🏁 [CORRIDA DE BARCOS] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(Component.text(medal + ": ", NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(entry.teamDisplay(), entry.color(), TextDecoration.BOLD))
                .append(Component.text(" (" + player.getName() + ") ganhou ", NamedTextColor.WHITE))
                .append(Component.text("+" + pts + " pts!", NamedTextColor.GOLD, TextDecoration.BOLD)));

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.MASTER, 0.7f, 1.2f);
        }

        Set<String> participatingTeams = new HashSet<>();
        for (UUID uid : participants) {
            Team pt = teamManager.getPlayerTeam(uid);
            if (pt != null) {
                participatingTeams.add(pt.getName().toLowerCase(Locale.ROOT));
            }
        }
        int targetPodium = Math.min(3, Math.max(1, participatingTeams.size()));
        if (podium.size() >= targetPodium) {
            finishRaceWithSummary();
        }
    }

    private void finishRaceWithSummary() {
        List<PodiumEntry> snapshot = new ArrayList<>(podium);
        stopEvent(false);

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.AQUA, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🏁 CORRIDA DE BARCOS NO GELO ENCERRADA!", NamedTextColor.WHITE, TextDecoration.BOLD));
        if (snapshot.isEmpty()) {
            Bukkit.broadcast(Component.text(" Nenhum piloto cruzou a Linha de Chegada a tempo.", NamedTextColor.GRAY));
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
        Bukkit.broadcast(Component.text(" ♻ Pista de Gelo removida e pilotos devolvidos com segurança.", NamedTextColor.GREEN));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.AQUA, TextDecoration.BOLD));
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

        for (UUID boatId : new ArrayList<>(allSpawnedBoats)) {
            Entity e = Bukkit.getEntity(boatId);
            if (e != null && e.isValid()) {
                e.eject();
                e.remove();
            }
        }
        allSpawnedBoats.clear();
        if (world != null) {
            for (Entity e : world.getEntities()) {
                if (isRaceBoat(e)) {
                    e.eject();
                    e.remove();
                }
            }
        }
        playerBoatMap.clear();
        boatRespawnCooldowns.clear();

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

        removeHologram(startHoloId);
        removeHologram(finishHoloId);
        startHoloId = null;
        finishHoloId = null;

        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.BOAT_RACE);
        }

        restoreAllBlocks();
        startGateBlocks.clear();
        podium.clear();
        finishedTeamKeys.clear();

        if (announceCancel) {
            Bukkit.broadcast(Component.text("⛵ [Corrida de Barcos] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("A Corrida de Barcos no Gelo foi encerrada por um administrador.", NamedTextColor.YELLOW)));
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
    }

    // =========================================================================
    // CONSTRUCAO DA MEGA PISTA SUSPENSA DE GELO AZUL
    // =========================================================================

    private void buildGrandIceTrack() {
        for (int dz = 0; dz <= TRACK_LENGTH + 8; dz++) {
            int cx = getTrackCenterX(dz);
            int z = originZ + dz;
            boolean isStartGrid = dz <= GATE_Z_OFFSET;
            boolean isFinishArena = dz >= FINISH_Z_OFFSET - 2;
            int halfWidth = isStartGrid ? 8 : (isFinishArena ? 9 : 6);

            // Piso da pista + bordas luminosas + guarda-corpos de vidro azul
            for (int dx = -halfWidth; dx <= halfWidth; dx++) {
                int x = cx + dx;
                boolean isWall = Math.abs(dx) == halfWidth;
                boolean isCurb = Math.abs(dx) == halfWidth - 1;

                if (isWall) {
                    Material curbBase = (dz % 4 == 0) ? Material.SEA_LANTERN : Material.PRISMARINE_BRICKS;
                    setTrackBlock(x, trackY, z, curbBase);
                    setTrackBlock(x, trackY + 1, z, Material.LIGHT_BLUE_STAINED_GLASS);
                    setTrackBlock(x, trackY + 2, z, (dz % 2 == 0) ? Material.BLUE_STAINED_GLASS : Material.LIGHT_BLUE_STAINED_GLASS);
                } else {
                    Material floorMat;
                    if (dz == GATE_Z_OFFSET - 1 || dz == FINISH_Z_OFFSET || dz == FINISH_Z_OFFSET + 1) {
                        // Faixa xadrez de largada e chegada
                        floorMat = ((x + z) % 2 == 0) ? Material.WHITE_CONCRETE : Material.BLACK_CONCRETE;
                    } else if (isCurb) {
                        floorMat = (dz % 4 < 2) ? Material.CYAN_CONCRETE : Material.WHITE_CONCRETE;
                    } else if (dx == 0 && dz % 6 < 3) {
                        floorMat = Material.PACKED_ICE; // Faixa guia central
                    } else {
                        floorMat = Material.BLUE_ICE; // Gelo azul de alta velocidade!
                    }
                    setTrackBlock(x, trackY, z, floorMat);
                }
            }

            // Parede traseira na largada (dz == 0) e no fim do estadio (dz == TRACK_LENGTH + 8)
            if (dz == 0 || dz == TRACK_LENGTH + 8) {
                for (int dx = -halfWidth; dx <= halfWidth; dx++) {
                    setTrackBlock(cx + dx, trackY + 1, z, Material.PRISMARINE_BRICKS);
                    setTrackBlock(cx + dx, trackY + 2, z, Material.LIGHT_BLUE_STAINED_GLASS);
                }
            }

            // Portao vermelho de largada (some no "JA!")
            if (dz == GATE_Z_OFFSET) {
                for (int dx = -(halfWidth - 1); dx <= (halfWidth - 1); dx++) {
                    for (int dy = 1; dy <= 3; dy++) {
                        Location gLoc = setTrackBlock(cx + dx, trackY + dy, z, Material.RED_STAINED_GLASS);
                        if (gLoc != null) {
                            startGateBlocks.add(gLoc);
                        }
                    }
                }
                buildGrandArch(cx, z, halfWidth, Material.QUARTZ_PILLAR, Material.CYAN_CONCRETE, Material.SEA_LANTERN, 8);
            }

            // Mega Estadio / Arco de Chegada dourado com diamantes
            if (dz == FINISH_Z_OFFSET) {
                buildGrandArch(cx, z, halfWidth, Material.GOLD_BLOCK, Material.DIAMOND_BLOCK, Material.SEA_LANTERN, 10);
            }

            // Arcos iluminados de cristal a cada 64 blocos pelo percurso gigante
            if (dz > GATE_Z_OFFSET + 20 && dz < FINISH_Z_OFFSET - 20 && dz % 64 == 0) {
                buildGrandArch(cx, z, halfWidth, Material.PRISMARINE_BRICKS, Material.BLUE_ICE, Material.SEA_LANTERN, 7);
            }

            // Obstaculos divertidos de Slalom a cada 90 blocos (espaco largo dos dois lados para drift!)
            if (dz > GATE_Z_OFFSET + 40 && dz < FINISH_Z_OFFSET - 40 && dz % 90 == 0) {
                int lane = (dz / 90) % 3;
                int pillarOffset = (lane == 0) ? 0 : (lane == 1 ? -2 : 2);
                for (int dy = 1; dy <= 3; dy++) {
                    setTrackBlock(cx + pillarOffset, trackY + dy, z, dy == 3 ? Material.SEA_LANTERN : Material.PACKED_ICE);
                }
            }
        }
    }

    private void buildGrandArch(int cx, int z, int halfWidth, Material pillarMat, Material accentMat, Material lightMat, int height) {
        for (int dy = 1; dy <= height; dy++) {
            Material m = (dy % 3 == 0) ? lightMat : pillarMat;
            setTrackBlock(cx - halfWidth, trackY + dy, z, m);
            setTrackBlock(cx + halfWidth, trackY + dy, z, m);
        }
        for (int dx = -halfWidth; dx <= halfWidth; dx++) {
            Material topMat = (Math.abs(dx) <= 1) ? lightMat : ((Math.abs(dx) % 2 == 0) ? accentMat : pillarMat);
            setTrackBlock(cx + dx, trackY + height, z, topMat);
            if (Math.abs(dx) <= halfWidth - 2) {
                setTrackBlock(cx + dx, trackY + height + 1, z, (dx == 0) ? lightMat : accentMat);
            }
        }
    }

    private Location setTrackBlock(int x, int y, int z, Material mat) {
        Block b = world.getBlockAt(x, y, z);
        if (!canModifyBlock(b)) {
            return null;
        }
        Location norm = normalizeBlockLocation(b.getLocation());
        originalBlocks.computeIfAbsent(norm, k -> b.getBlockData().clone());
        protectedBlocks.add(norm);
        b.setType(mat, false);
        return norm;
    }

    private boolean canModifyBlock(Block b) {
        Material type = b.getType();
        if (type == Material.BEDROCK || type == Material.BARRIER || type == Material.END_PORTAL_FRAME
                || type == Material.END_PORTAL || type == Material.NETHER_PORTAL) {
            return false;
        }
        return !(b.getState() instanceof TileState);
    }

    private void restoreAllBlocks() {
        for (Map.Entry<Location, BlockData> entry : originalBlocks.entrySet()) {
            Location loc = entry.getKey();
            if (loc.getWorld() != null) {
                if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
                    loc.getWorld().getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4).load();
                }
                loc.getBlock().setBlockData(entry.getValue(), false);
            }
        }
        originalBlocks.clear();
        protectedBlocks.clear();
    }

    private void spawnHolograms() {
        Location startHoloLoc = new Location(world, originX + 0.5, trackY + 5.2, originZ + GATE_Z_OFFSET + 0.5);
        TextDisplay sHolo = world.spawn(startHoloLoc, TextDisplay.class, td -> {
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setSeeThrough(true);
            td.setPersistent(false);
            td.setBackgroundColor(Color.fromARGB(170, 5, 35, 55));
            td.getPersistentDataContainer().set(raceHoloKey, PersistentDataType.BYTE, (byte) 1);
            td.text(Component.text("⛵ LARGADA — CORRIDA DE BARCOS NO GELO", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("🕊 PvP Desligado | Faça drift até o final!", NamedTextColor.GREEN)));
        });
        this.startHoloId = sHolo.getUniqueId();

        Location finishHoloLoc = finishCenter.clone().add(0, 6.2, 0);
        TextDisplay fHolo = world.spawn(finishHoloLoc, TextDisplay.class, td -> {
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setSeeThrough(true);
            td.setPersistent(false);
            td.setBackgroundColor(Color.fromARGB(170, 45, 35, 5));
            td.getPersistentDataContainer().set(raceHoloKey, PersistentDataType.BYTE, (byte) 1);
            td.text(Component.text("🏁 ESTÁDIO DE CHEGADA", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("1º +45 pts | 2º +30 pts | 3º +20 pts", NamedTextColor.YELLOW)));
        });
        this.finishHoloId = fHolo.getUniqueId();
    }

    private void removeHologram(UUID id) {
        if (id != null) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
    }

    private void updateBossBar() {
        if (bossBar == null) {
            return;
        }
        bossBar.name(buildBossBarTitle());
        if (phase == Phase.PREP) {
            bossBar.color(BossBar.Color.BLUE);
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) phaseSecondsRemaining / PREP_DURATION_SECONDS)));
        } else {
            bossBar.color(BossBar.Color.GREEN);
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) phaseSecondsRemaining / RACE_DURATION_SECONDS)));
        }
    }

    private Component buildBossBarTitle() {
        if (phase == Phase.PREP) {
            return Component.text("⛵ CORRIDA DE BARCOS ", NamedTextColor.AQUA, TextDecoration.BOLD)
                    .append(Component.text("| Use /barcos entrar ", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text("| Largada em: " + phaseSecondsRemaining + "s", NamedTextColor.YELLOW));
        }
        return Component.text("⛵ CORRIDA DE BARCOS ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(Component.text("| PvP OFF ", NamedTextColor.GREEN))
                .append(Component.text("| Pódio: " + podium.size() + "/3 ", NamedTextColor.GOLD))
                .append(Component.text("| ⏳ " + formatTime(phaseSecondsRemaining), NamedTextColor.WHITE));
    }

    private void spawnVictoryFireworks(Location loc, NamedTextColor namedColor) {
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        Color fwColor = (namedColor != null) ? Color.fromRGB(namedColor.value()) : Color.AQUA;
        for (int i = 0; i < 4; i++) {
            Location fwLoc = loc.clone().add((i - 1.5) * 2.0, 0.5, 0);
            loc.getWorld().spawn(fwLoc, Firework.class, fw -> {
                FireworkMeta meta = fw.getFireworkMeta();
                meta.addEffect(FireworkEffect.builder()
                        .with(FireworkEffect.Type.BALL_LARGE)
                        .withColor(fwColor, Color.AQUA, Color.WHITE)
                        .withTrail()
                        .build());
                meta.setPower(1);
                fw.setFireworkMeta(meta);
            });
        }
    }

    private boolean isChunkLoaded(Location loc) {
        return loc != null && loc.getWorld() != null && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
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

    private static String formatTime(int totalSeconds) {
        int safe = Math.max(0, totalSeconds);
        int m = safe / 60;
        int s = safe % 60;
        return String.format("%02d:%02d", m, s);
    }
}
