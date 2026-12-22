package com.eduardo.teams.incursion;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.compass.EventCompassManager.CompassEventType;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.util.XaeroWaypointUtil;
import com.eduardo.teams.voice.TeamVoicechatIntegration;
import com.eduardo.teams.zone.ZoneManager;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.EndGateway;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.Display;
import org.bukkit.entity.DragonFireball;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Evento Epico: INCURSAO (/incursao) — estilo Vingadores: Doomsday.
 * Suporta 2 tipos de Incursao no ceu:
 * 1) MULTIVERSO: Planeta Invertido de 500 blocos de diametro com 3 Pilares da Realidade + Nucleo.
 * 2) END: Ilha do End IDENTICA a original, DE CABECA PARA BAIXO no ceu, com as 10 Torres de Obsidiana
 *         penduradas de cabeca para baixo, 10 Cristais do End (2 com gaiola de barras de ferro),
 *         Fonte do Portal do End invertida e o Dragao do End DE CABECA PARA BAIXO (Dinnerbone)
 *         voando e virando suavemente, 100% preso na ilha e sem quebrar blocos do mundo original!
 */
public class IncursionManager {

    public enum IncursionType {
        MULTIVERSO,
        END
    }

    public static final int PLANET_RADIUS = 250; // 500 blocos de diametro!
    public static final int PLANET_HEIGHT_ABOVE_GROUND = 50;
    public static final int PLANET_MAX_CURVE_RISE = 95;
    public static final int MULTIVERSE_ARENA_RADIUS = 26;

    // Ilha do End Invertida (identica a ilha principal do End original + ilhotas satelite)
    public static final int END_MAIN_ISLAND_RADIUS = 88;
    public static final int END_TOWER_RING_RADIUS = 43; // Raio exato das 10 torres do End vanilla!
    public static final int END_DRAGON_MAX_RADIUS = 56; // Raio maximo de voo do Dragao (nunca sai da ilha!)
    public static final int END_CRYSTAL_COUNT = 10; // 10 torres identicas ao End vanilla!
    public static final double END_MUSIC_TRIGGER_RADIUS = 100.0; // Toca musica 1x completa ao chegar a <= 100 blocos!

    public static final int DEFAULT_DURATION_SECONDS = 15 * 60; // 15 minutos

    // Pontuacao MULTIVERSO
    public static final int PILLAR_MAX_HP = 150;
    public static final int POINTS_PILLAR_DESTROY = 40;
    public static final int POINTS_CORE_STABILIZE = 200;
    public static final int CORE_CAPTURE_SECONDS = 45;
    public static final double CORE_CAPTURE_RADIUS = 7.5;

    // Pontuacao END (Ilha do End Invertida + Dragao)
    public static final double DRAGON_MAX_HEALTH = 400.0;
    public static final int POINTS_CRYSTAL_DESTROY = 15;
    public static final int POINTS_DRAGON_DAMAGE_POOL = 150;
    public static final int POINTS_DRAGON_LAST_HIT = 100;

    private static final int BUILD_CHUNKS_PER_TICK = 6;
    private static final int CLEANUP_CHUNKS_PER_TICK = 10;
    private static final int IMPACT_CHUNKS_PER_TICK = 5;
    private static final int MAX_INFLIGHT_CHUNKS = 18;
    private static final int IMPACT_SCAN_RADIUS = 240;

    private record SavedSkyIsland(String worldName, int centerX, int centerZ, int skySurfaceY) {}

    public static class RealityPillar {
        final int index;
        final Location coreBlockLoc;
        int hp = PILLAR_MAX_HP;
        boolean destroyed = false;
        UUID hologramId;

        RealityPillar(int index, Location coreBlockLoc) {
            this.index = index;
            this.coreBlockLoc = coreBlockLoc;
        }
    }

    private record EndSatelliteIslet(int cx, int cz, int surfaceY, int radius, int topHeight) {}

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private final NamespacedKey incursionEntityKey;
    private BaseManager baseManager;
    private ZoneManager zoneManager;
    private EventCompassManager compassManager;
    private TeamVoicechatIntegration voicechatIntegration;

    private boolean active = false;
    private boolean cleaningUp = false;
    private IncursionType currentType = IncursionType.END;
    private World world;
    private int centerX;
    private int centerZ;
    private int planetLowestY = 120;
    private int arenaY = 121;
    // Para o tipo END: endSurfaceY = plano de End Stone de cabeca para baixo; endCombatPlatformY = plataformas de combate abaixo das torres
    private int endSurfaceY = 142;
    private int endCombatPlatformY = 108;
    private Location groundPortalCenter;
    private Location arenaCenter;
    private long noiseSeed = 1337L;

    private final List<EndSatelliteIslet> endIslets = new ArrayList<>();
    private final Map<Long, List<Integer>> planetBlocksByChunk = new HashMap<>();
    private final Map<Location, BlockData> groundOriginalBlocks = new HashMap<>();
    private final Set<Location> arenaPlacedBlocks = new HashSet<>();

    private final Deque<long[]> buildChunkQueue = new ArrayDeque<>();
    private final Deque<Long> cleanupChunkQueue = new ArrayDeque<>();
    private int inFlightBuildChunks = 0;
    private int inFlightCleanupChunks = 0;
    private int totalBuildChunks = 0;
    private int builtChunksCount = 0;

    // Estado MULTIVERSO
    private final List<RealityPillar> pillars = new ArrayList<>();
    private final Set<UUID> spawnedMobIds = new HashSet<>();
    private UUID coreHologramId;
    private boolean coreUnlocked = false;
    private String capturingTeamKey = null;
    private String capturingTeamName = null;
    private int coreCaptureProgress = 0;

    // Estado END (Dragao de cabeca para baixo + 10 Cristais pendurados)
    private UUID dragonEntityId = null;
    private final Set<UUID> endCrystalIds = new HashSet<>();
    private final Map<String, Double> dragonDamageByTeam = new LinkedHashMap<>();
    private String lastDragonHitterTeam = null;
    private String lastDragonHitterPlayer = null;
    private boolean dragonDefeated = false;
    private double dragonOrbitAngle = 0.0;
    private int dragonAiTicks = 0;
    private int dragonPerchTicks = 0;
    private UUID activeBeamCrystalId = null;
    private BukkitTask dragonAiTask;

    private final List<UUID> hologramIds = new ArrayList<>();
    private final Map<UUID, Long> portalCooldownMs = new HashMap<>();
    // Portais permanentes abertos ao matar o Dragao da Incursao do End (persistem apos reiniciar!)
    private final List<Location> permanentEndPortals = new ArrayList<>();
    private final List<SavedSkyIsland> savedSkyIslands = new ArrayList<>();
    private final Set<UUID> musicHeardPlayers = new HashSet<>();
    private final File portalStorageFile;
    private BukkitTask permanentPortalTask;

    // Estado do evento /impacto (queda e fusao da Ilha do End no chao)
    private boolean impacting = false;
    private World impactWorld;
    private int impactCenterX;
    private int impactCenterZ;
    private int impactSkySurfaceY;
    private int impactGroundCenterY;
    private boolean impactHasPortal = false;
    private long impactNoiseSeed = 4242L;
    private final Deque<long[]> impactChunkQueue = new ArrayDeque<>();
    private int inFlightImpactChunks = 0;
    private int totalImpactChunks = 0;
    private int processedImpactChunks = 0;
    private BukkitTask impactTask;
    private BukkitTask impactCountdownTask;

    private int totalDurationSeconds = DEFAULT_DURATION_SECONDS;
    private int remainingSeconds = 0;
    private int tickCounter = 0;
    private boolean prevStorm = false;
    private boolean prevThundering = false;
    private long prevWorldTime = 6000L;

    private BossBar bossBar;
    private BukkitTask buildTask;
    private BukkitTask tickTask;
    private BukkitTask cleanupTask;

    public IncursionManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.incursionEntityKey = new NamespacedKey(plugin, "incursion_entity");
        this.portalStorageFile = new File(plugin.getDataFolder(), "incursion_portals.yml");
        loadPermanentPortals();
        this.permanentPortalTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickPermanentEndPortals, 10L, 10L);
    }

    public void setBaseManager(BaseManager baseManager) {
        this.baseManager = baseManager;
    }

    public void setZoneManager(ZoneManager zoneManager) {
        this.zoneManager = zoneManager;
    }

    public void setCompassManager(EventCompassManager compassManager) {
        this.compassManager = compassManager;
    }

    public void setVoicechatIntegration(TeamVoicechatIntegration voicechatIntegration) {
        this.voicechatIntegration = voicechatIntegration;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isCleaningUp() {
        return cleaningUp;
    }

    public IncursionType getCurrentType() {
        return currentType;
    }

    public int getRemainingSeconds() {
        return remainingSeconds;
    }

    public int getBuildPercent() {
        if (totalBuildChunks <= 0) return 100;
        return Math.min(100, (int) Math.round((builtChunksCount * 100.0) / totalBuildChunks));
    }

    public Location getGroundPortalCenter() {
        return groundPortalCenter;
    }

    public Location getArenaCenter() {
        return arenaCenter;
    }

    public boolean isInPlanetSkyBounds(Block block) {
        if ((!active && !cleaningUp) || block == null || world == null || !block.getWorld().equals(world)) {
            return false;
        }
        int minY = (currentType == IncursionType.END) ? (endCombatPlatformY - 12) : (planetLowestY - 10);
        if (block.getY() < minY) {
            return false;
        }
        int dx = block.getX() - centerX;
        int dz = block.getZ() - centerZ;
        int limit = PLANET_RADIUS + 15;
        return (long) dx * dx + (long) dz * dz <= (long) limit * limit;
    }

    public boolean isIncursionDragon(Entity entity) {
        if (entity == null) return false;
        if (entity instanceof ComplexEntityPart part) {
            entity = part.getParent();
        }
        if (!(entity instanceof EnderDragon)) return false;
        if (dragonEntityId != null && dragonEntityId.equals(entity.getUniqueId())) {
            return true;
        }
        return entity.getPersistentDataContainer().has(incursionEntityKey, PersistentDataType.BYTE);
    }

    public boolean isIncursionCrystal(Entity entity) {
        if (!(entity instanceof EnderCrystal)) return false;
        if (endCrystalIds.contains(entity.getUniqueId())) {
            return true;
        }
        return entity.getPersistentDataContainer().has(incursionEntityKey, PersistentDataType.BYTE);
    }

    public boolean startEvent(Location customCenter, CommandSender initiator) {
        IncursionType randomType = ThreadLocalRandom.current().nextBoolean() ? IncursionType.MULTIVERSO : IncursionType.END;
        return startEvent(randomType, customCenter, initiator);
    }

    public boolean startEvent(IncursionType type, Location customCenter, CommandSender initiator) {
        if (active) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("🌌 Já existe uma Incursão ativa! Use /incursao status ou /incursao parar.", NamedTextColor.RED));
            }
            return false;
        }
        if (cleaningUp) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("🌌 A Incursão anterior ainda está dissolvendo a estrutura no céu. Aguarde alguns segundos!", NamedTextColor.YELLOW));
            }
            return false;
        }

        World targetWorld = null;
        int tx;
        int tz;

        if (customCenter != null && customCenter.getWorld() != null) {
            targetWorld = customCenter.getWorld();
            tx = customCenter.getBlockX();
            tz = customCenter.getBlockZ();
        } else {
            for (World w : Bukkit.getWorlds()) {
                if (w.getEnvironment() == World.Environment.NORMAL) {
                    targetWorld = w;
                    break;
                }
            }
            if (targetWorld == null) {
                if (initiator != null) {
                    initiator.sendMessage(Component.text("🌌 Overworld não encontrado!", NamedTextColor.RED));
                }
                return false;
            }
            Location chosen = findSafeRandomCenter(targetWorld);
            if (chosen == null) {
                if (initiator != null) {
                    initiator.sendMessage(Component.text("🌌 Não foi possível encontrar uma área segura para a Incursão! Tente /incursao aqui.", NamedTextColor.RED));
                }
                return false;
            }
            tx = chosen.getBlockX();
            tz = chosen.getBlockZ();
        }

        if (targetWorld.getEnvironment() != World.Environment.NORMAL) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("🌌 A Incursão só pode ser iniciada no Overworld!", NamedTextColor.RED));
            }
            return false;
        }

        this.currentType = (type != null) ? type : IncursionType.END;
        this.world = targetWorld;
        this.centerX = tx;
        this.centerZ = tz;
        this.noiseSeed = ThreadLocalRandom.current().nextLong();

        if (!world.isChunkLoaded(centerX >> 4, centerZ >> 4)) {
            world.getChunkAt(centerX >> 4, centerZ >> 4).load();
        }
        int surfaceY = Math.max(world.getMinHeight() + 10, Math.min(180, world.getHighestBlockYAt(centerX, centerZ)));
        this.planetLowestY = Math.min(world.getMaxHeight() - PLANET_MAX_CURVE_RISE - 10, surfaceY + PLANET_HEIGHT_ABOVE_GROUND);
        this.arenaY = this.planetLowestY + 1;

        // No tipo END: a superficie de End Stone invertida fica a ~72 blocos do chao,
        // de modo que as 10 torres de obsidiana (20..38 blocos penduradas para baixo) fiquem a ~34..52 blocos do chao!
        this.endSurfaceY = Math.min(world.getMaxHeight() - 55, surfaceY + 72);
        this.endCombatPlatformY = Math.max(surfaceY + 28, this.endSurfaceY - 36);

        this.groundPortalCenter = new Location(world, centerX + 0.5, surfaceY + 1.0, centerZ + 0.5);
        this.arenaCenter = (currentType == IncursionType.END)
                ? new Location(world, centerX + 0.5, surfaceY + 1.0, centerZ + 0.5)
                : new Location(world, centerX + 0.5, this.arenaY + 1.0, centerZ + 0.5);

        this.active = true;
        this.totalDurationSeconds = DEFAULT_DURATION_SECONDS;
        this.remainingSeconds = totalDurationSeconds;
        this.tickCounter = 0;

        this.coreUnlocked = false;
        this.capturingTeamKey = null;
        this.capturingTeamName = null;
        this.coreCaptureProgress = 0;

        this.dragonEntityId = null;
        this.endCrystalIds.clear();
        this.dragonDamageByTeam.clear();
        this.lastDragonHitterTeam = null;
        this.lastDragonHitterPlayer = null;
        this.dragonDefeated = false;
        this.dragonOrbitAngle = 0.0;
        this.dragonAiTicks = 0;
        this.dragonPerchTicks = 0;
        this.activeBeamCrystalId = null;
        if (currentType == IncursionType.END) {
            this.musicHeardPlayers.clear();
        }

        endIslets.clear();
        planetBlocksByChunk.clear();
        groundOriginalBlocks.clear();
        arenaPlacedBlocks.clear();
        pillars.clear();
        spawnedMobIds.clear();
        hologramIds.clear();
        portalCooldownMs.clear();

        this.prevStorm = world.hasStorm();
        this.prevThundering = world.isThundering();
        this.prevWorldTime = world.getTime();
        world.setTime(16000L);
        world.setStorm(true);
        world.setThundering(true);

        if (currentType == IncursionType.END) {
            generateEndSatelliteIslets();
            buildUpsideDownEndStructuresAndDragon();
            registerSavedSkyIsland(world.getName(), centerX, centerZ, endSurfaceY);
        } else {
            buildGroundPortalPad(surfaceY);
            buildMultiverseCoreArena();
        }

        prepareSkyChunkQueue();
        startProgressiveSkyBuilder();

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                currentType == IncursionType.END ? BossBar.Color.PINK : BossBar.Color.PURPLE,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        if (compassManager != null) {
            compassManager.giveOrUpdateAllPlayers(CompassEventType.INCURSION, groundPortalCenter, getCompassLabel());
        }
        String wpName = currentType == IncursionType.END ? "Incursao-End" : "Incursao-Multiverso";
        XaeroWaypointUtil.broadcastWaypoint(wpName, "IN", groundPortalCenter, XaeroWaypointUtil.COLOR_DARK_RED);
        broadcastEventStart();

        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        if (currentType == IncursionType.END) {
            // Roda a cada 1 tick para o Dragao de cabeca para baixo voar e virar o corpo/cabeca 100% fluido!
            this.dragonAiTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickDragonAi, 2L, 1L);
        }
        return true;
    }

    private Location findSafeRandomCenter(World w) {
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 30; attempt++) {
            double dist = rng.nextDouble(350.0, 1100.0);
            double angle = rng.nextDouble(0, Math.PI * 2);
            int x = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
            int z = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
            if (isNearBaseOrZone(w, x, z, 35)) {
                continue;
            }
            return new Location(w, x, 80, z);
        }
        return null;
    }

    private boolean isNearBaseOrZone(World w, int x, int z, int margin) {
        if (baseManager != null) {
            for (BaseManager.TeamBase base : baseManager.getAllBases()) {
                if (base.getWorldName().equalsIgnoreCase(w.getName())
                        && Math.abs(x - base.getCenterX()) <= BaseManager.BASE_RADIUS + margin
                        && Math.abs(z - base.getCenterZ()) <= BaseManager.BASE_RADIUS + margin) {
                    return true;
                }
            }
        }
        if (zoneManager != null) {
            for (ZoneManager.ProtectedZone zone : zoneManager.getZones()) {
                if (zone.getWorldName().equalsIgnoreCase(w.getName())
                        && x >= zone.getMinX() - margin && x <= zone.getMaxX() + margin
                        && z >= zone.getMinZ() - margin && z <= zone.getMaxZ() + margin) {
                    return true;
                }
            }
        }
        return false;
    }

    // =========================================================================
    // 1. CONSTRUCAO PROGRESSIVA NO CEU (ILHA DO END INVERTIDA vs PLANETA)
    // =========================================================================

    private void generateEndSatelliteIslets() {
        endIslets.clear();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        // 14 ilhotas flutuantes de End Stone de cabeca para baixo ao redor da ilha principal (como as ilhas externas do End!)
        for (int i = 0; i < 14; i++) {
            double angle = (Math.PI * 2.0 * i) / 14.0 + rng.nextDouble(-0.18, 0.18);
            double dist = rng.nextDouble(115.0, 210.0);
            int ix = centerX + (int) Math.round(Math.cos(angle) * dist);
            int iz = centerZ + (int) Math.round(Math.sin(angle) * dist);
            int ir = rng.nextInt(14, 28);
            int iy = endSurfaceY + rng.nextInt(-6, 18);
            int topH = Math.max(8, ir / 2 + rng.nextInt(3, 8));
            endIslets.add(new EndSatelliteIslet(ix, iz, iy, ir, topH));
        }
    }

    private void prepareSkyChunkQueue() {
        buildChunkQueue.clear();
        int scanRadius = (currentType == IncursionType.END) ? 240 : PLANET_RADIUS;
        int minCx = (centerX - scanRadius) >> 4;
        int maxCx = (centerX + scanRadius) >> 4;
        int minCz = (centerZ - scanRadius) >> 4;
        int maxCz = (centerZ + scanRadius) >> 4;
        int centerCx = centerX >> 4;
        int centerCz = centerZ >> 4;

        List<long[]> chunks = new ArrayList<>();
        double maxChunkDist = scanRadius + 23.0;
        double maxChunkDistSq = maxChunkDist * maxChunkDist;

        for (int cx = minCx; cx <= maxCx; cx++) {
            int chunkCenterX = (cx << 4) + 8;
            int dx = chunkCenterX - centerX;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int chunkCenterZ = (cz << 4) + 8;
                int dz = chunkCenterZ - centerZ;
                double distSq = (double) dx * dx + (double) dz * dz;
                if (distSq > maxChunkDistSq) continue;

                if (currentType == IncursionType.END) {
                    // So enfileira chunks que realmente intersectam a ilha principal do End OU alguma ilhota satelite!
                    if (!chunkIntersectsEndGeometry(chunkCenterX, chunkCenterZ)) {
                        continue;
                    }
                }
                long sortDistSq = (long) (cx - centerCx) * (cx - centerCx) + (long) (cz - centerCz) * (cz - centerCz);
                chunks.add(new long[]{cx, cz, sortDistSq});
            }
        }

        chunks.sort(Comparator.comparingLong(a -> a[2]));
        buildChunkQueue.addAll(chunks);
        totalBuildChunks = chunks.size();
        builtChunksCount = 0;
        inFlightBuildChunks = 0;
    }

    private boolean chunkIntersectsEndGeometry(int chunkCenterX, int chunkCenterZ) {
        double mainLimit = END_MAIN_ISLAND_RADIUS + 20.0;
        double dx = chunkCenterX - centerX;
        double dz = chunkCenterZ - centerZ;
        if (dx * dx + dz * dz <= mainLimit * mainLimit) {
            return true;
        }
        for (EndSatelliteIslet islet : endIslets) {
            double idx = chunkCenterX - islet.cx;
            double idz = chunkCenterZ - islet.cz;
            double lim = islet.radius + 16.0;
            if (idx * idx + idz * idz <= lim * lim) {
                return true;
            }
        }
        return false;
    }

    private void startProgressiveSkyBuilder() {
        if (buildTask != null) {
            buildTask.cancel();
        }
        buildTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!active || world == null) {
                if (buildTask != null) {
                    buildTask.cancel();
                    buildTask = null;
                }
                return;
            }

            if (buildChunkQueue.isEmpty()) {
                if (inFlightBuildChunks <= 0) {
                    if (buildTask != null) {
                        buildTask.cancel();
                        buildTask = null;
                    }
                    String name = currentType == IncursionType.END
                            ? "A Ilha do End Invertida"
                            : "O Planeta Invertido (500 blocos)";
                    Bukkit.broadcast(Component.text("🌌 [INCURSÃO] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                            .append(Component.text(name + " materializou-se completamente nos céus!", NamedTextColor.YELLOW)));
                }
                return;
            }

            int dispatched = 0;
            while (dispatched < BUILD_CHUNKS_PER_TICK
                    && inFlightBuildChunks < MAX_INFLIGHT_CHUNKS
                    && !buildChunkQueue.isEmpty()) {
                long[] next = buildChunkQueue.poll();
                int cx = (int) next[0];
                int cz = (int) next[1];
                inFlightBuildChunks++;
                dispatched++;

                world.getChunkAtAsync(cx, cz, true).thenAccept(chunk -> {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        inFlightBuildChunks--;
                        if (!active || world == null || chunk == null) {
                            return;
                        }
                        if (currentType == IncursionType.END) {
                            buildEndIslandChunkSlice(chunk);
                        } else {
                            buildMultiversePlanetChunkSlice(chunk);
                        }
                        builtChunksCount++;
                    });
                }).exceptionally(ex -> {
                    Bukkit.getScheduler().runTask(plugin, () -> inFlightBuildChunks--);
                    return null;
                });
            }
        }, 1L, 1L);
    }

    /**
     * Constroi a Ilha Principal do End (identica a do End original, 100% DE CABECA PARA BAIXO!)
     * + ilhotas satelite de End Stone ao redor:
     * - A superficie "plana" de End Stone fica embaixo (endSurfaceY), voltada para a Terra (de onde penduram as 10 torres e a fonte!).
     * - Acima de endSurfaceY, o cone rochoso irregular do End afunila para cima (casca oca de 2 blocos nas bordas = super leve!).
     */
    private void buildEndIslandChunkSlice(Chunk chunk) {
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        int maxWorldY = world.getMaxHeight() - 2;
        long chunkKey = packChunkKey(chunk.getX(), chunk.getZ());
        List<Integer> placed = planetBlocksByChunk.computeIfAbsent(chunkKey, k -> new ArrayList<>(320));

        for (int lx = 0; lx < 16; lx++) {
            int wx = baseX + lx;
            int dx = wx - centerX;
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;
                int dz = wz - centerZ;

                double dist = Math.hypot(dx, dz);
                double edgeNoise = fbm(wx * 0.045, wz * 0.045) * 9.0;
                double effectiveRadius = END_MAIN_ISLAND_RADIUS + edgeNoise;

                if (dist <= effectiveRadius) {
                    double norm = dist / effectiveRadius; // 0.0 centro -> 1.0 borda irregular do End
                    double gentleHill = fbm(wx * 0.03 + 11.2, wz * 0.03 - 7.8);

                    // Superficie de End Stone invertida (levemente ondulada igual ao End original, voltada para baixo!)
                    int bottomSurfaceY = endSurfaceY - (int) Math.round(gentleHill * 2.5 * (1.0 - norm * 0.5));
                    // Parte rochosa que no End original fica EMBAIXO da ilha -> aqui fica EM CIMA (de cabeca para baixo!)
                    double coneFactor = Math.max(0.0, 1.0 - norm * norm);
                    int rockyNoise = (int) Math.round(fbm(wx * 0.08 - 5.1, wz * 0.08 + 19.4) * 5.0);
                    int upperConeY = bottomSurfaceY + Math.max(2, (int) Math.round(34.0 * Math.pow(coneFactor, 0.72)) + rockyNoise);

                    bottomSurfaceY = Math.max(endSurfaceY - 4, Math.min(maxWorldY - 2, bottomSurfaceY));
                    upperConeY = Math.max(bottomSurfaceY + 1, Math.min(maxWorldY, upperConeY));

                    // Coloca a superficie principal de End Stone (voltada para baixo!)
                    placePlanetAirBlock(chunk, lx, bottomSurfaceY, lz, Material.END_STONE, placed);
                    // Coloca a casca superior rochosa (taper invertido da ilha do End!)
                    placePlanetAirBlock(chunk, lx, upperConeY, lz, Material.END_STONE, placed);
                    // Nas bordas da ilha (norm > 0.78), preenche a espessura da falesia de End Stone para ficar 100% solido de lado!
                    if (norm > 0.78) {
                        for (int y = bottomSurfaceY + 1; y < upperConeY; y++) {
                            placePlanetAirBlock(chunk, lx, y, lz, Material.END_STONE, placed);
                        }
                    }
                    continue;
                }

                // Checa ilhotas satelite de End Stone invertidas ao redor
                for (EndSatelliteIslet islet : endIslets) {
                    double idx = wx - islet.cx;
                    double idz = wz - islet.cz;
                    double idist = Math.hypot(idx, idz);
                    double iEdge = islet.radius + fbm(wx * 0.08, wz * 0.08) * 3.5;
                    if (idist <= iEdge) {
                        double inorm = idist / iEdge;
                        int botY = islet.surfaceY;
                        int topY = Math.min(maxWorldY, botY + Math.max(1, (int) Math.round(islet.topHeight * (1.0 - inorm * inorm))));
                        placePlanetAirBlock(chunk, lx, botY, lz, Material.END_STONE, placed);
                        placePlanetAirBlock(chunk, lx, topY, lz, Material.END_STONE, placed);
                        if (inorm > 0.72) {
                            for (int y = botY + 1; y < topY; y++) {
                                placePlanetAirBlock(chunk, lx, y, lz, Material.END_STONE, placed);
                            }
                        }
                        break;
                    }
                }
            }
        }
    }

    private void buildMultiversePlanetChunkSlice(Chunk chunk) {
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        int maxWorldY = world.getMaxHeight() - 2;
        long chunkKey = packChunkKey(chunk.getX(), chunk.getZ());
        List<Integer> placed = planetBlocksByChunk.computeIfAbsent(chunkKey, k -> new ArrayList<>(260));

        double radiusSq = (double) PLANET_RADIUS * PLANET_RADIUS;
        double arenaHoleSq = (double) (MULTIVERSE_ARENA_RADIUS + 6) * (MULTIVERSE_ARENA_RADIUS + 6);

        for (int lx = 0; lx < 16; lx++) {
            int wx = baseX + lx;
            int dx = wx - centerX;
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;
                int dz = wz - centerZ;
                double distSq = (double) dx * dx + (double) dz * dz;
                if (distSq > radiusSq) {
                    continue;
                }

                double dist = Math.sqrt(distSq);
                double t = dist / PLANET_RADIUS;

                double continentNoise = fbm(wx * 0.016, wz * 0.016);
                double detailNoise = fbm(wx * 0.065 + 41.7, wz * 0.065 - 19.3);
                double crackNoise = Math.abs(fbm(wx * 0.032 - 12.4, wz * 0.032 + 73.1));

                int shellY;
                if (distSq < arenaHoleSq) {
                    double domeT = dist / (MULTIVERSE_ARENA_RADIUS + 6.0);
                    shellY = (arenaY + 34) - (int) Math.round(14.0 * domeT * domeT);
                } else {
                    int relief = (int) Math.round(detailNoise * 3.0);
                    shellY = planetLowestY + (int) Math.round(PLANET_MAX_CURVE_RISE * (t * t)) + relief;
                }

                shellY = Math.max(planetLowestY - 4, Math.min(maxWorldY, shellY));
                Material shellMat = pickMultiversePlanetMaterial(t, continentNoise, detailNoise, crackNoise, wx, wz);

                placePlanetAirBlock(chunk, lx, shellY, lz, shellMat, placed);

                if (t > 0.94 && shellY - 1 >= planetLowestY) {
                    Material rimMat = ((wx + wz) & 3) == 0 ? Material.VERDANT_FROGLIGHT : Material.PURPLE_STAINED_GLASS;
                    placePlanetAirBlock(chunk, lx, shellY - 1, lz, rimMat, placed);
                }

                if (distSq >= arenaHoleSq && t < 0.88) {
                    if (continentNoise > 0.34 && detailNoise > 0.36) {
                        int spireLen = Math.min(14, 3 + (int) Math.round((detailNoise - 0.36) * 30.0));
                        Material spireMat = (continentNoise > 0.52) ? Material.DEEPSLATE_BRICKS : Material.BLACKSTONE;
                        for (int h = 1; h <= spireLen; h++) {
                            int sy = shellY - h;
                            if (sy <= arenaY + 6) break;
                            Material m = (h == spireLen && ((wx * 31 + wz) & 7) == 0) ? Material.VERDANT_FROGLIGHT : spireMat;
                            placePlanetAirBlock(chunk, lx, sy, lz, m, placed);
                        }
                    } else if (crackNoise < 0.032 && ((wx * 17 + wz * 13) & 3) == 0) {
                        int len = 2 + Math.abs((wx + wz) % 4);
                        for (int h = 1; h <= len; h++) {
                            int sy = shellY - h;
                            if (sy <= arenaY + 6) break;
                            Material m = (h == len) ? Material.SEA_LANTERN : Material.AMETHYST_BLOCK;
                            placePlanetAirBlock(chunk, lx, sy, lz, m, placed);
                        }
                    }
                }
            }
        }
    }

    private void placePlanetAirBlock(Chunk chunk, int lx, int y, int lz, Material mat, List<Integer> placed) {
        Block block = chunk.getBlock(lx, y, lz);
        if (!block.getType().isAir()) {
            return;
        }
        block.setType(mat, false);
        placed.add(packLocalBlock(lx, y, lz));
    }

    private Material pickMultiversePlanetMaterial(double t, double continent, double detail, double crack, int x, int z) {
        if (t > 0.965) {
            return ((x + z) & 1) == 0 ? Material.CRYING_OBSIDIAN : Material.AMETHYST_BLOCK;
        }
        if (crack < 0.045) {
            if (crack < 0.016) {
                return ((x + z) & 2) == 0 ? Material.VERDANT_FROGLIGHT : Material.SEA_LANTERN;
            }
            return ((x ^ z) & 1) == 0 ? Material.CRYING_OBSIDIAN : Material.AMETHYST_BLOCK;
        }
        if (continent < -0.08) {
            if (continent < -0.32) {
                return detail > 0.25 ? Material.DARK_PRISMARINE : Material.BLUE_CONCRETE;
            }
            return ((x + z) & 7) == 0 ? Material.SEA_LANTERN : Material.CYAN_TERRACOTTA;
        }
        if (continent < 0.03) {
            return detail > 0 ? Material.END_STONE : Material.SANDSTONE;
        }
        if (continent < 0.35) {
            if (detail > 0.28) {
                return Material.MOSS_BLOCK;
            }
            return detail < -0.15 ? Material.SCULK : Material.GREEN_TERRACOTTA;
        }
        if (detail > 0.22) {
            return Material.DEEPSLATE_BRICKS;
        }
        return detail < -0.20 ? Material.BLACKSTONE : Material.DEEPSLATE;
    }

    private double fbm(double x, double z) {
        return valueNoise(x, z) * 0.65 + valueNoise(x * 2.13 + 17.1, z * 2.13 - 9.4) * 0.35;
    }

    private double valueNoise(double x, double z) {
        int xi = (int) Math.floor(x);
        int zi = (int) Math.floor(z);
        double xf = x - xi;
        double zf = z - zi;
        double u = xf * xf * (3.0 - 2.0 * xf);
        double v = zf * zf * (3.0 - 2.0 * zf);

        double aa = hash2D(xi, zi);
        double ba = hash2D(xi + 1, zi);
        double ab = hash2D(xi, zi + 1);
        double bb = hash2D(xi + 1, zi + 1);

        double x1 = aa + u * (ba - aa);
        double x2 = ab + u * (bb - ab);
        return x1 + v * (x2 - x1);
    }

    private double hash2D(int x, int z) {
        long h = noiseSeed ^ (x * 374761393L) ^ (z * 668265263L);
        h = (h ^ (h >>> 13)) * 1274126177L;
        h = h ^ (h >>> 16);
        return ((h & 0xFFFFL) / 32767.5) - 1.0;
    }

    private static long packChunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    private static int packLocalBlock(int lx, int y, int lz) {
        return (lx & 15) | ((lz & 15) << 4) | (((y + 64) & 0xFFF) << 8);
    }

    // =========================================================================
    // 2. ESTRUTURAS DA ILHA DO END INVERTIDA (10 TORRES PENDURADAS + DRAGAO)
    // =========================================================================

    private void buildGroundPortalPad(int surfaceY) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist > 4.4) continue;
                Location loc = new Location(world, centerX + dx, surfaceY, centerZ + dz);
                Block b = loc.getBlock();
                groundOriginalBlocks.putIfAbsent(loc, b.getBlockData().clone());
                Material mat;
                if (dist <= 1.5) {
                    mat = currentType == IncursionType.END ? Material.END_PORTAL_FRAME : Material.VERDANT_FROGLIGHT;
                } else if (dist <= 2.8) {
                    mat = currentType == IncursionType.END ? Material.MAGENTA_STAINED_GLASS : Material.PURPLE_STAINED_GLASS;
                } else {
                    mat = ((dx + dz) & 1) == 0 ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN;
                }
                b.setType(mat, false);

                for (int dy = 1; dy <= 3; dy++) {
                    Location aboveLoc = new Location(world, centerX + dx, surfaceY + dy, centerZ + dz);
                    Block ab = aboveLoc.getBlock();
                    if (!ab.getType().isAir()) {
                        groundOriginalBlocks.putIfAbsent(aboveLoc, ab.getBlockData().clone());
                        ab.setType(Material.AIR, false);
                    }
                }
            }
        }

        Component titleLine = currentType == IncursionType.END
                ? Component.text("🐉 PORTAL DA INCURSÃO DO END", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                : Component.text("🌌 PORTAL DA INCURSÃO", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD);
        Component subLine = currentType == IncursionType.END
                ? Component.text("Pise aqui para subir às plataformas da Ilha Invertida!", NamedTextColor.YELLOW, TextDecoration.BOLD)
                : Component.text("Pise aqui para subir ao Planeta Invertido!", NamedTextColor.GREEN, TextDecoration.BOLD);

        UUID holo = spawnHologram(groundPortalCenter.clone().add(0, 2.2, 0),
                titleLine.append(Component.newline()).append(subLine));
        if (holo != null) {
            hologramIds.add(holo);
        }
    }

    private void ensureChunksLoaded(int radius) {
        int minCx = (centerX - radius - 2) >> 4;
        int maxCx = (centerX + radius + 2) >> 4;
        int minCz = (centerZ - radius - 2) >> 4;
        int maxCz = (centerZ + radius + 2) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!world.isChunkLoaded(cx, cz)) {
                    world.getChunkAt(cx, cz).load();
                }
            }
        }
    }

    /**
     * Constroi as estruturas IDENTICAS ao End original, todas DE CABECA PARA BAIXO penduradas em endSurfaceY:
     * - Fonte central de Bedrock do Portal de Saida pendurada de cabeca para baixo no centro (com Ovo do Dragao na ponta!)
     * - 10 Torres de Obsidiana identicas as do End (raio 43, diametros 5..9, alturas 18..36 penduradas PARA BAIXO!)
     * - 10 Cristais do End pendurados na ponta inferior de cada torre (2 protegidos por gaiola de barras de ferro!)
     * - 4 Plataformas flutuantes de combate ao redor + plataforma central transparente para quem subir sem Elytra!
     * - Dragao do End DE CABECA PARA BAIXO ("Dinnerbone", nametag oculta) com AI fluida e 100% presa na ilha!
     */
    private void buildUpsideDownEndStructuresAndDragon() {
        ensureChunksLoaded(END_TOWER_RING_RADIUS + 20);

        // 1. FONTE DO PORTAL DO END DE CABECA PARA BAIXO pendurada em (centerX, endSurfaceY, centerZ)
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double d = Math.hypot(dx, dz);
                if (d <= 3.3) {
                    setArenaBlock(centerX + dx, endSurfaceY, centerZ + dz, Material.BEDROCK);
                    if (d >= 2.2 && d <= 3.2) {
                        setArenaBlock(centerX + dx, endSurfaceY - 1, centerZ + dz, Material.BEDROCK);
                    }
                }
            }
        }
        // Coluna central da fonte pendurada para baixo (4 blocos) + Ovo de Dragao na ponta inferior!
        for (int dy = 1; dy <= 4; dy++) {
            setArenaBlock(centerX, endSurfaceY - dy, centerZ, Material.BEDROCK);
        }
        setArenaBlock(centerX, endSurfaceY - 5, centerZ, Material.DRAGON_EGG);
        for (int[] off : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            setArenaBlock(centerX + off[0], endSurfaceY - 3, centerZ + off[1], Material.END_ROD);
        }

        coreHologramId = spawnHologram(new Location(world, centerX + 0.5, endSurfaceY - 7.0, centerZ + 0.5),
                Component.text("🐉 ILHA DO END INVERTIDA", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Quebre os 10 Cristais (+15 pts) e mate o Dragão!", NamedTextColor.YELLOW)));
        if (coreHologramId != null) {
            hologramIds.add(coreHologramId);
        }

        // 2. AS 10 TORRES DE OBSIDIANA IDENTICAS AS DO END — PENDURADAS DE CABECA PARA BAIXO!
        // Raios (2 a 4 -> diametros 5 a 9 blocos) e comprimentos variados (18 a 34 blocos pendurando para baixo!)
        int[] towerLengths = {18, 22, 26, 30, 34, 20, 24, 28, 32, 25};
        int[] towerRadii   = { 2,  2,  3,  3,  4,  2,  3,  3,  4,  3};

        for (int i = 0; i < END_CRYSTAL_COUNT; i++) {
            double angle = (Math.PI * 2.0 * i) / END_CRYSTAL_COUNT;
            int px = centerX + (int) Math.round(Math.cos(angle) * END_TOWER_RING_RADIUS);
            int pz = centerZ + (int) Math.round(Math.sin(angle) * END_TOWER_RING_RADIUS);
            int len = towerLengths[i];
            int rad = towerRadii[i];

            // Base da torre fundida no teto de End Stone (endSurfaceY + 2 ate endSurfaceY - len)
            for (int dy = -2; dy <= len; dy++) {
                int y = endSurfaceY - dy;
                for (int tx = -rad; tx <= rad; tx++) {
                    for (int tz = -rad; tz <= rad; tz++) {
                        if (tx * tx + tz * tz <= rad * rad + 1) {
                            setArenaBlock(px + tx, y, pz + tz, Material.OBSIDIAN);
                        }
                    }
                }
            }

            // Bloco de Bedrock na ponta INFERIOR da torre invertida
            int tipY = endSurfaceY - len - 1;
            setArenaBlock(px, tipY, pz, Material.BEDROCK);

            // 2 torres com gaiola de Iron Bars de cabeca para baixo envolvendo o cristal (conectadas com fisica!)
            boolean caged = (i == 1 || i == 2);
            if (caged) {
                for (int cx = -2; cx <= 2; cx++) {
                    for (int cz = -2; cz <= 2; cz++) {
                        boolean isWall = (Math.abs(cx) == 2 || Math.abs(cz) == 2);
                        for (int dy = 1; dy <= 3; dy++) {
                            if (isWall) {
                                setArenaBlock(px + cx, tipY - dy, pz + cz, Material.IRON_BARS, true);
                            }
                        }
                        // Fundo da gaiola invertida (embaixo do cristal)
                        setArenaBlock(px + cx, tipY - 4, pz + cz, Material.IRON_BARS, true);
                    }
                }
            }

            // Cristal do End flutuando sem a base inferior (ec.setShowingBottom(false)) logo abaixo do bedrock da torre invertida!
            Location crystalLoc = new Location(world, px + 0.5, tipY - 1.6, pz + 0.5);
            EnderCrystal crystal = world.spawn(crystalLoc, EnderCrystal.class, ec -> {
                ec.setShowingBottom(false);
                ec.setPersistent(false);
                ec.getPersistentDataContainer().set(incursionEntityKey, PersistentDataType.BYTE, (byte) 1);
            });
            endCrystalIds.add(crystal.getUniqueId());
        }

        // 3. DRAGAO DO END com AI ativa + Phase.HOVER (asas batem e corpo/cabeca giram para onde voa!)
        Location dragonSpawn = new Location(world, centerX + 26.5, endSurfaceY - 18.0, centerZ + 0.5);
        EnderDragon dragon = world.spawn(dragonSpawn, EnderDragon.class, d -> {
            d.customName(Component.text("🐉 Dragão da Incursão", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
            d.setCustomNameVisible(true);
            d.setPersistent(false);
            d.setAI(true);
            d.setPhase(EnderDragon.Phase.HOVER);
            d.getPersistentDataContainer().set(incursionEntityKey, PersistentDataType.BYTE, (byte) 1);
            AttributeInstance maxHp = d.getAttribute(Attribute.MAX_HEALTH);
            if (maxHp != null) {
                maxHp.setBaseValue(DRAGON_MAX_HEALTH);
            }
            d.setHealth(DRAGON_MAX_HEALTH);
        });
        this.dragonEntityId = dragon.getUniqueId();
    }

    private void buildMultiverseCoreArena() {
        ensureChunksLoaded(MULTIVERSE_ARENA_RADIUS);

        for (int dx = -MULTIVERSE_ARENA_RADIUS; dx <= MULTIVERSE_ARENA_RADIUS; dx++) {
            for (int dz = -MULTIVERSE_ARENA_RADIUS; dz <= MULTIVERSE_ARENA_RADIUS; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist > MULTIVERSE_ARENA_RADIUS + 0.3) continue;

                Material floorMat;
                if (dist <= 4.5) {
                    floorMat = dist <= 1.8 ? Material.EMERALD_BLOCK : Material.AMETHYST_BLOCK;
                } else if (dist <= 8.0) {
                    floorMat = ((dx + dz) & 1) == 0 ? Material.CRYING_OBSIDIAN : Material.POLISHED_BLACKSTONE_BRICKS;
                } else if (dist >= MULTIVERSE_ARENA_RADIUS - 1.5) {
                    floorMat = ((dx + dz) & 2) == 0 ? Material.VERDANT_FROGLIGHT : Material.OBSIDIAN;
                } else if (Math.abs(dx) <= 2 || Math.abs(dz) <= 2) {
                    floorMat = Material.DEEPSLATE_TILES;
                } else {
                    floorMat = ((dx + dz) & 1) == 0 ? Material.DEEPSLATE_BRICKS : Material.BLACKSTONE;
                }

                setArenaBlock(centerX + dx, arenaY, centerZ + dz, floorMat);
                if (dist <= MULTIVERSE_ARENA_RADIUS - 2) {
                    setArenaBlock(centerX + dx, arenaY - 1, centerZ + dz, Material.OBSIDIAN);
                }
                if (dist >= MULTIVERSE_ARENA_RADIUS - 0.8 && dist <= MULTIVERSE_ARENA_RADIUS + 0.2 && ((Math.abs(dx) + Math.abs(dz)) % 4 < 2)) {
                    setArenaBlock(centerX + dx, arenaY + 1, centerZ + dz, Material.POLISHED_BLACKSTONE_WALL);
                }
            }
        }

        setArenaBlock(centerX, arenaY + 1, centerZ, Material.CRYING_OBSIDIAN);
        setArenaBlock(centerX, arenaY + 2, centerZ, Material.BEACON);
        setArenaBlock(centerX, arenaY + 3, centerZ, Material.VERDANT_FROGLIGHT);
        for (int[] off : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            setArenaBlock(centerX + off[0], arenaY + 1, centerZ + off[1], Material.AMETHYST_BLOCK);
        }

        coreHologramId = spawnHologram(new Location(world, centerX + 0.5, arenaY + 5.0, centerZ + 0.5),
                Component.text("🌌 NÚCLEO DA INCURSÃO", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("🔒 Destrua os 3 Pilares da Realidade primeiro!", NamedTextColor.RED)));
        if (coreHologramId != null) {
            hologramIds.add(coreHologramId);
        }

        double[] angles = {0.0, Math.toRadians(120.0), Math.toRadians(240.0)};
        for (int i = 0; i < 3; i++) {
            int px = centerX + (int) Math.round(Math.cos(angles[i]) * 16.0);
            int pz = centerZ + (int) Math.round(Math.sin(angles[i]) * 16.0);

            setArenaBlock(px, arenaY + 1, pz, Material.OBSIDIAN);
            setArenaBlock(px, arenaY + 2, pz, Material.CRYING_OBSIDIAN);
            setArenaBlock(px, arenaY + 3, pz, Material.EMERALD_BLOCK);
            setArenaBlock(px, arenaY + 4, pz, Material.AMETHYST_BLOCK);

            Location crystalLoc = new Location(world, px, arenaY + 3, pz);
            RealityPillar pillar = new RealityPillar(i + 1, crystalLoc);
            pillar.hologramId = spawnHologram(crystalLoc.clone().add(0.5, 2.3, 0.5),
                    buildPillarHologram(pillar));
            if (pillar.hologramId != null) {
                hologramIds.add(pillar.hologramId);
            }
            pillars.add(pillar);
        }
    }

    private void setArenaBlock(int x, int y, int z, Material mat) {
        setArenaBlock(x, y, z, mat, false);
    }

    private void setArenaBlock(int x, int y, int z, Material mat, boolean applyPhysics) {
        Location loc = new Location(world, x, y, z);
        Block b = loc.getBlock();
        if (b.getType().isAir() || arenaPlacedBlocks.contains(loc)) {
            b.setType(mat, applyPhysics);
            arenaPlacedBlocks.add(loc);
        }
    }

    private Component buildPillarHologram(RealityPillar pillar) {
        if (pillar.destroyed) {
            return Component.text("✔ PILAR #" + pillar.index + " DESTRUÍDO", NamedTextColor.GRAY, TextDecoration.BOLD);
        }
        return Component.text("💎 PILAR DA REALIDADE #" + pillar.index, NamedTextColor.GREEN, TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text("HP: " + pillar.hp + "/" + PILLAR_MAX_HP + " (Bata/Quebre!)", NamedTextColor.YELLOW));
    }

    // =========================================================================
    // 3. CONTROLADOR DO DRAGAO DE CABECA PARA BAIXO (VIRA P/ ONDE VOA + PRESO)
    // =========================================================================

    private EnderDragon getActiveDragon() {
        if (dragonEntityId == null) return null;
        Entity e = Bukkit.getEntity(dragonEntityId);
        return (e instanceof EnderDragon d && d.isValid() && !d.isDead()) ? d : null;
    }

    private int countAliveCrystals() {
        endCrystalIds.removeIf(uid -> {
            Entity e = Bukkit.getEntity(uid);
            return e == null || !e.isValid() || e.isDead();
        });
        return endCrystalIds.size();
    }

    /**
     * Roda a cada 1 tick com AI ligada + Phase.HOVER:
     * - O Dragao bate as asas normalmente e gira cabeca/pescoco/corpo/cauda exatamente para onde esta voando!
     * - Fica 100% preso no espaco aereo sob a Ilha do End Invertida (nunca escapa nem quebra blocos!).
     */
    private void tickDragonAi() {
        if (!active || currentType != IncursionType.END || dragonDefeated || world == null) {
            return;
        }
        EnderDragon dragon = getActiveDragon();
        if (dragon == null) {
            return;
        }

        // Mantem em Phase.HOVER para a IA vanilla nunca tentar fugir para (0, 0)
        if (dragon.getPhase() != EnderDragon.Phase.HOVER && dragon.getPhase() != EnderDragon.Phase.DYING) {
            dragon.setPhase(EnderDragon.Phase.HOVER);
        }

        dragonAiTicks++;

        // A cada 20s (400 ticks), o Dragao desce perto da plataforma central/fonte por 7s (140 ticks)
        boolean perching = (dragonPerchTicks > 0);
        if (!perching && dragonAiTicks % 400 == 0) {
            dragonPerchTicks = 140;
            perching = true;
            world.playSound(arenaCenter, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.4f, 0.85f);
        }

        Location cur = dragon.getLocation();
        double minFlyY = endCombatPlatformY + 3.5;
        double maxFlyY = endSurfaceY - 7.0;
        double midFlyY = (minFlyY + maxFlyY) * 0.5;

        Location goal;
        if (perching) {
            dragonPerchTicks--;
            goal = new Location(world, centerX + 0.5, endCombatPlatformY + 5.0, centerZ + 0.5);
            if (cur.distanceSquared(goal) <= 9.0 && dragonPerchTicks % 30 == 0) {
                spawnDragonBreathCloud();
            }
            world.spawnParticle(Particle.DRAGON_BREATH, arenaCenter.clone().add(0, 3.0, 0), 6, 2.5, 1.0, 2.5, 0.02);
        } else {
            // Orbita ampla e fluida entre as 10 torres penduradas de obsidiana
            dragonOrbitAngle += 0.024;
            double orbitR = 27.0 + Math.sin(dragonOrbitAngle * 1.3) * 8.0;
            double gx = centerX + 0.5 + Math.cos(dragonOrbitAngle) * orbitR;
            double gz = centerZ + 0.5 + Math.sin(dragonOrbitAngle) * orbitR;
            double gy = midFlyY + Math.sin(dragonOrbitAngle * 1.7) * Math.min(7.0, (maxFlyY - minFlyY) * 0.35);
            goal = new Location(world, gx, Math.max(minFlyY, Math.min(maxFlyY, gy)), gz);
        }

        Vector toGoal = goal.toVector().subtract(cur.toVector());
        double distToGoal = toGoal.length();

        // Velocidade suave (setVelocity + setRotation com AI=true -> o Dragao VIRA o corpo/cabeca/cauda naturalmente!)
        Vector vel;
        float desiredYaw;
        if (perching && distToGoal < 1.5) {
            vel = new Vector(0, 0, 0);
            Player lookTarget = findRandomPlayerOnArena();
            if (lookTarget != null) {
                Vector lookDir = lookTarget.getLocation().toVector().subtract(cur.toVector());
                desiredYaw = computeDragonYaw(lookDir);
            } else {
                dragonOrbitAngle += 0.03;
                desiredYaw = (float) Math.toDegrees(dragonOrbitAngle);
            }
        } else {
            double speed = Math.min(0.85, Math.max(0.25, distToGoal * 0.12));
            vel = toGoal.clone().normalize().multiply(speed);
            desiredYaw = computeDragonYaw(vel);
        }

        // Interpola o yaw suavemente para virar sem dar tranco
        float currentYaw = cur.getYaw();
        float yawDiff = wrapDegrees(desiredYaw - currentYaw);
        float newYaw = wrapDegrees(currentYaw + Math.max(-10.0f, Math.min(10.0f, yawDiff * 0.35f)));

        // Move via teleport suave a cada tick (pois Phase.HOVER zera deltaMovement),
        // mantendo setAI(true) para as asas baterem e o corpo/pescoco/cauda virarem na direcao do voo!
        Location nextLoc = cur.clone().add(vel);
        double dx = nextLoc.getX() - (centerX + 0.5);
        double dz = nextLoc.getZ() - (centerZ + 0.5);
        double horiz = Math.hypot(dx, dz);
        if (horiz > END_DRAGON_MAX_RADIUS) {
            double scale = END_DRAGON_MAX_RADIUS / horiz;
            nextLoc.setX(centerX + 0.5 + dx * scale);
            nextLoc.setZ(centerZ + 0.5 + dz * scale);
        }
        nextLoc.setY(Math.max(minFlyY, Math.min(maxFlyY, nextLoc.getY())));
        nextLoc.setYaw(newYaw);
        nextLoc.setPitch(0.0f);

        dragon.teleport(nextLoc);
        dragon.setRotation(newYaw, 0.0f);

        if (dragonAiTicks % 20 == 0) {
            updateCrystalBeamAndHeal(dragon);
        }

        if (!perching && dragonAiTicks % 100 == 0) {
            fireDragonFireballAtNearestPlayer(dragon);
        }
    }

    private float computeDragonYaw(Vector dir) {
        if (dir.lengthSquared() < 0.0001) return 0.0f;
        // Modelo do EnderDragon e invertido 180 graus em relacao ao yaw padrao do Minecraft
        float rawYaw = (float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ()));
        return wrapDegrees(rawYaw + 180.0f);
    }

    private static float wrapDegrees(float deg) {
        deg %= 360.0f;
        if (deg >= 180.0f) deg -= 360.0f;
        if (deg < -180.0f) deg += 360.0f;
        return deg;
    }

    private void updateCrystalBeamAndHeal(EnderDragon dragon) {
        Location dLoc = dragon.getLocation();
        EnderCrystal nearest = null;
        double bestDistSq = Double.MAX_VALUE;
        int aliveCount = 0;

        for (UUID uid : new ArrayList<>(endCrystalIds)) {
            Entity ent = Bukkit.getEntity(uid);
            if (!(ent instanceof EnderCrystal crystal) || !crystal.isValid() || crystal.isDead()) {
                endCrystalIds.remove(uid);
                continue;
            }
            aliveCount++;
            crystal.setBeamTarget(null);
            double dSq = crystal.getLocation().distanceSquared(dLoc);
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                nearest = crystal;
            }
        }

        if (nearest != null) {
            nearest.setBeamTarget(dLoc.clone());
            activeBeamCrystalId = nearest.getUniqueId();
            AttributeInstance maxAttr = dragon.getAttribute(Attribute.MAX_HEALTH);
            double maxHp = maxAttr != null ? maxAttr.getValue() : DRAGON_MAX_HEALTH;
            double heal = Math.min(6.0, aliveCount * 0.75);
            if (dragon.getHealth() > 0 && dragon.getHealth() < maxHp) {
                dragon.setHealth(Math.min(maxHp, dragon.getHealth() + heal));
            }
        } else {
            activeBeamCrystalId = null;
        }
    }

    private void fireDragonFireballAtNearestPlayer(EnderDragon dragon) {
        Player target = findRandomPlayerOnArena();
        if (target == null) return;

        Location spawnLoc = dragon.getLocation().clone().add(0, -1.5, 0);
        Vector dir = target.getEyeLocation().toVector().subtract(spawnLoc.toVector()).normalize();
        DragonFireball fb = world.spawn(spawnLoc, DragonFireball.class);
        fb.setShooter(dragon);
        fb.setDirection(dir.multiply(0.9));
        world.playSound(spawnLoc, Sound.ENTITY_ENDER_DRAGON_SHOOT, 1.2f, 0.9f);
    }

    private void spawnDragonBreathCloud() {
        Player target = findRandomPlayerOnArena();
        Location cloudLoc = (target != null && target.getLocation().distanceSquared(arenaCenter) <= 35.0 * 35.0)
                ? target.getLocation().clone()
                : arenaCenter.clone().add(ThreadLocalRandom.current().nextDouble(-6, 6), 0.2, ThreadLocalRandom.current().nextDouble(-6, 6));
        int topY = world.getHighestBlockYAt(cloudLoc.getBlockX(), cloudLoc.getBlockZ());
        cloudLoc.setY(Math.min(endCombatPlatformY, topY + 1.05));
        AreaEffectCloud cloud = world.spawn(cloudLoc, AreaEffectCloud.class);
        cloud.setParticle(Particle.DRAGON_BREATH);
        cloud.setRadius(3.5f);
        cloud.setDuration(80);
        cloud.setRadiusPerTick(-0.02f);
        cloud.addCustomEffect(new PotionEffect(PotionEffectType.INSTANT_DAMAGE, 1, 0), true);
        world.playSound(cloudLoc, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.1f);
    }

    private Player findRandomPlayerOnArena() {
        List<Player> candidates = new ArrayList<>();
        double rSq = (END_MAIN_ISLAND_RADIUS + 10.0) * (END_MAIN_ISLAND_RADIUS + 10.0);
        for (Player p : world.getPlayers()) {
            if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE) continue;
            double dx = p.getLocation().getX() - centerX;
            double dz = p.getLocation().getZ() - centerZ;
            if (dx * dx + dz * dz <= rSq) {
                candidates.add(p);
            }
        }
        if (candidates.isEmpty()) return null;
        return candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
    }

    public void handleCrystalDestroyed(EnderCrystal crystal, Player destroyer) {
        if (!active || currentType != IncursionType.END || crystal == null) {
            return;
        }
        if (!endCrystalIds.remove(crystal.getUniqueId())) {
            return;
        }

        if (crystal.getUniqueId().equals(activeBeamCrystalId)) {
            EnderDragon dragon = getActiveDragon();
            if (dragon != null && dragon.getHealth() > 12.0) {
                dragon.damage(12.0, destroyer);
            }
            activeBeamCrystalId = null;
        }

        int left = countAliveCrystals();
        if (destroyer != null) {
            Team team = teamManager.getPlayerTeam(destroyer.getUniqueId());
            if (team != null) {
                teamManager.awardTeamPoints(team, POINTS_CRYSTAL_DESTROY,
                        "Destruiu um Cristal do End na Incursão por " + destroyer.getName());
                Bukkit.broadcast(Component.text("💎 [INCURSÃO DO END] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(team.getFormattedTag())
                        .append(Component.text(" " + destroyer.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                        .append(Component.text(" destruiu um Cristal do End (", NamedTextColor.WHITE))
                        .append(Component.text("+" + POINTS_CRYSTAL_DESTROY + " pts", NamedTextColor.GREEN, TextDecoration.BOLD))
                        .append(Component.text(")! Restam: " + left + "/" + END_CRYSTAL_COUNT + ".", NamedTextColor.GRAY)));
            }
        }
        updateBossBar();
    }

    public void handleDragonDamaged(Player attacker, double damage) {
        if (!active || currentType != IncursionType.END || dragonDefeated || attacker == null || damage <= 0.0) {
            return;
        }
        Team team = teamManager.getPlayerTeam(attacker.getUniqueId());
        if (team == null) {
            return;
        }
        String key = team.getName().toLowerCase(Locale.ROOT);
        dragonDamageByTeam.merge(key, damage, Double::sum);
        lastDragonHitterTeam = team.getName();
        lastDragonHitterPlayer = attacker.getName();
        updateBossBar();
    }

    public void handleDragonDeath(Player killer) {
        if (!active || currentType != IncursionType.END || dragonDefeated) {
            return;
        }
        this.dragonDefeated = true;

        Team killerTeam = (killer != null) ? teamManager.getPlayerTeam(killer.getUniqueId()) : null;
        String killerName = (killer != null) ? killer.getName() : lastDragonHitterPlayer;
        if (killerTeam == null && lastDragonHitterTeam != null) {
            killerTeam = teamManager.getTeamByName(lastDragonHitterTeam);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("       🐉 DRAGÃO DA INCURSÃO DERROTADO! 🐉", NamedTextColor.GOLD, TextDecoration.BOLD));

        if (killerTeam != null) {
            teamManager.awardTeamPoints(killerTeam, POINTS_DRAGON_LAST_HIT,
                    "Golpe final no Dragão da Incursão do End por " + (killerName != null ? killerName : "equipe"));
            Bukkit.broadcast(Component.text(" ⚔ Golpe Final: ", NamedTextColor.YELLOW, TextDecoration.BOLD)
                    .append(killerTeam.getFormattedTag())
                    .append(Component.text(" " + (killerName != null ? killerName : killerTeam.getName()), killerTeam.getColor(), TextDecoration.BOLD))
                    .append(Component.text(" garantiu ", NamedTextColor.WHITE))
                    .append(Component.text("+" + POINTS_DRAGON_LAST_HIT + " PONTOS!", NamedTextColor.GREEN, TextDecoration.BOLD)));
        }

        double totalDmg = dragonDamageByTeam.values().stream().mapToDouble(Double::doubleValue).sum();
        if (totalDmg > 0.0) {
            Bukkit.broadcast(Component.text(" 📊 Pontos por Dano no Dragão (Pool " + POINTS_DRAGON_DAMAGE_POOL + " pts):", NamedTextColor.AQUA, TextDecoration.BOLD));
            List<Map.Entry<String, Double>> sorted = new ArrayList<>(dragonDamageByTeam.entrySet());
            sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
            for (Map.Entry<String, Double> entry : sorted) {
                Team t = teamManager.getTeamByName(entry.getKey());
                if (t == null) continue;
                double pct = entry.getValue() / totalDmg;
                int pts = Math.max(1, (int) Math.round(pct * POINTS_DRAGON_DAMAGE_POOL));
                teamManager.awardTeamPoints(t, pts, "Dano causado no Dragão da Incursão do End (" + Math.round(pct * 100) + "%)");
                Bukkit.broadcast(Component.text("   • ", NamedTextColor.GRAY)
                        .append(t.getFormattedTag())
                        .append(Component.text(" " + t.getName(), t.getColor(), TextDecoration.BOLD))
                        .append(Component.text(": " + Math.round(entry.getValue()) + " dano (" + Math.round(pct * 100) + "%) → ", NamedTextColor.WHITE))
                        .append(Component.text("+" + pts + " pts", NamedTextColor.GREEN, TextDecoration.BOLD)));
            }
        }

        Bukkit.broadcast(Component.text(" • Chuva de loot do End dropada no centro!", NamedTextColor.YELLOW));
        Bukkit.broadcast(Component.text(" • 🌌 O PORTAL DO END INVERTIDO SE ABRIU! A Ilha do End permanecerá no céu para sempre — entre no portal para viajar ao The End verdadeiro!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        dropMultiverseVictoryLoot();
        openUpsideDownEndPortalPermanently();
        spawnVictoryFirework(arenaCenter.clone().add(0, 2, 0), killerTeam != null ? killerTeam.getColor() : NamedTextColor.LIGHT_PURPLE);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_DEATH, 0.7f, 1.0f);
            p.playSound(p.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 1.0f, 1.0f);
        }

        // Finaliza a luta mantendo a Ilha do End Invertida e o Portal permanentes para sempre!
        finalizePermanentEndIncursion();
    }

    /**
     * Abre o Portal do End de cabeca para baixo usando END_GATEWAY (que renderiza o efeito cosmico
     * estrelado do End Portal em TODAS as 6 faces, ficando 100% visivel olhando de baixo para cima!).
     */
    private void openUpsideDownEndPortalPermanently() {
        if (world == null) return;
        int portalY = endSurfaceY - 1;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                double d = Math.hypot(dx, dz);
                if (d > 2.3 || (dx == 0 && dz == 0)) continue;
                Block b = world.getBlockAt(centerX + dx, portalY, centerZ + dz);
                b.setType(Material.END_GATEWAY, false);
                if (b.getState() instanceof EndGateway gw) {
                    gw.setAge(Long.MIN_VALUE); // Evita feixe vertical branco continuo, mantendo o efeito estrelado puro!
                    gw.update(true, false);
                }
            }
        }
        Location portalLoc = new Location(world, centerX + 0.5, portalY, centerZ + 0.5);
        permanentEndPortals.add(portalLoc);
        savePermanentPortals();

        updateHologramText(coreHologramId,
                Component.text("🌌 PORTAL PARA O THE END", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Entre no portal acima para ir ao End verdadeiro!", NamedTextColor.GREEN, TextDecoration.BOLD)));
    }

    /**
     * Encerra a batalha do Dragao mantendo a Ilha do End Invertida, as 10 torres e o portal
     * permanentes para sempre no mundo (sem dissolver os blocos!).
     */
    private void finalizePermanentEndIncursion() {
        this.active = false;
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (dragonAiTask != null) {
            dragonAiTask.cancel();
            dragonAiTask = null;
        }
        // Deixa o buildTask terminar de materializar os ultimos chunks se ainda estiver em 95-99%
        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.INCURSION);
        }
        if (world != null) {
            world.setStorm(prevStorm);
            world.setThundering(prevThundering);
            world.setTime(prevWorldTime);
        }
        for (UUID uid : endCrystalIds) {
            Entity c = Bukkit.getEntity(uid);
            if (c != null) c.remove();
        }
        endCrystalIds.clear();
        dragonEntityId = null;

        // Limpa referencias de rollback para que a ilha fique PARA SEMPRE no mundo!
        planetBlocksByChunk.clear();
        arenaPlacedBlocks.clear();
        groundOriginalBlocks.clear();
        // Mantem o holograma do portal aberto, limpa apenas outros hologramas se houver
        hologramIds.clear();
    }

    private void tickPermanentEndPortals() {
        if (permanentEndPortals.isEmpty()) return;
        double musicRadiusSq = END_MUSIC_TRIGGER_RADIUS * END_MUSIC_TRIGGER_RADIUS;
        for (Location portal : permanentEndPortals) {
            World w = portal.getWorld();
            if (w == null) continue;
            if (w.isChunkLoaded(portal.getBlockX() >> 4, portal.getBlockZ() >> 4)) {
                w.spawnParticle(Particle.PORTAL, portal.clone().add(0, -0.4, 0), 12, 1.4, 0.3, 1.4, 0.15);
            }
            for (Player p : w.getPlayers()) {
                if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) continue;
                Location pLoc = p.getLocation();
                double dx = pLoc.getX() - portal.getX();
                double dz = pLoc.getZ() - portal.getZ();
                double dy = pLoc.getY() - portal.getY();
                double horizSq = dx * dx + dz * dz;
                if (horizSq <= musicRadiusSq) {
                    tryTriggerEndMusicOnce(p);
                }
                if (horizSq <= 2.6 * 2.6 && dy >= -2.5 && dy <= 1.2) {
                    teleportPlayerToRealEnd(p);
                }
            }
        }
    }

    private String getCompassLabel() {
        return currentType == IncursionType.END ? "Ilha do End Invertida" : "Planeta Invertido";
    }

    public String testEndMusic(Player player) {
        if (voicechatIntegration == null) {
            return "🌌 Simple Voice Chat não está integrado neste servidor.";
        }
        if (!voicechatIntegration.isIncursionMusicReady()) {
            return "🌌 A música da Incursão do End ainda está carregando ou não foi encontrada.";
        }
        if (!voicechatIntegration.isPlayerConnectedToVoicechat(player.getUniqueId())) {
            return "🌌 Você precisa estar conectado ao Simple Voice Chat (mod no cliente) para ouvir a música!";
        }
        boolean ok = voicechatIntegration.playIncursionEndMusicToPlayer(player);
        return ok
                ? "🎵 Tocando a música da Incursão do End no seu canal do Simple Voice Chat!"
                : "🌌 Não foi possível iniciar o áudio no seu canal do Simple Voice Chat.";
    }

    private void tryTriggerEndMusicOnce(Player player) {
        if (player == null || !player.isOnline() || voicechatIntegration == null) {
            return;
        }
        UUID uid = player.getUniqueId();
        if (musicHeardPlayers.contains(uid)) {
            return;
        }
        if (voicechatIntegration.playIncursionEndMusicToPlayer(player)) {
            musicHeardPlayers.add(uid);
            savePermanentPortals();
        }
    }

    private void teleportPlayerToRealEnd(Player player) {
        long now = System.currentTimeMillis();
        Long last = portalCooldownMs.get(player.getUniqueId());
        if (last != null && now - last < 4000L) {
            return;
        }
        portalCooldownMs.put(player.getUniqueId(), now);

        if (plugin.getDimensionLockManager() != null
                && plugin.getDimensionLockManager().isEnvironmentBlocked(World.Environment.THE_END)) {
            player.sendActionBar(Component.text("🔒 O The End está fechado por um administrador (/open end)!", NamedTextColor.RED, TextDecoration.BOLD));
            return;
        }

        World realEnd = null;
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.THE_END) {
                realEnd = w;
                break;
            }
        }
        if (realEnd == null) {
            player.sendMessage(Component.text("🌌 O mundo The End não está carregado neste servidor!", NamedTextColor.RED));
            return;
        }

        // Garante plataforma segura de obsidiana no ponto de entrada padrao do End (100, 48, 0)
        int sx = 100;
        int sy = 48;
        int sz = 0;
        if (!realEnd.isChunkLoaded(sx >> 4, sz >> 4)) {
            realEnd.getChunkAt(sx >> 4, sz >> 4).load();
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                realEnd.getBlockAt(sx + dx, sy, sz + dz).setType(Material.OBSIDIAN, false);
                for (int dy = 1; dy <= 3; dy++) {
                    Block above = realEnd.getBlockAt(sx + dx, sy + dy, sz + dz);
                    if (!above.getType().isAir()) {
                        above.setType(Material.AIR, false);
                    }
                }
            }
        }

        Location dest = new Location(realEnd, sx + 0.5, sy + 1.0, sz + 0.5, 90.0f, 0.0f);
        player.teleport(dest);
        player.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.8f);
        player.sendActionBar(Component.text("🌌 Você atravessou a fenda da Incursão e chegou ao The End!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
    }

    private void loadPermanentPortals() {
        permanentEndPortals.clear();
        savedSkyIslands.clear();
        musicHeardPlayers.clear();
        if (!portalStorageFile.exists()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(portalStorageFile);
        List<String> list = cfg.getStringList("portals");
        for (String entry : list) {
            String[] parts = entry.split(",");
            if (parts.length < 4) continue;
            World w = Bukkit.getWorld(parts[0]);
            if (w == null) continue;
            try {
                double x = Double.parseDouble(parts[1]);
                double y = Double.parseDouble(parts[2]);
                double z = Double.parseDouble(parts[3]);
                permanentEndPortals.add(new Location(w, x, y, z));
            } catch (NumberFormatException ignored) {
            }
        }
        for (String entry : cfg.getStringList("skyIslands")) {
            String[] parts = entry.split(",");
            if (parts.length < 4) continue;
            try {
                String wName = parts[0];
                int cx = Integer.parseInt(parts[1]);
                int cz = Integer.parseInt(parts[2]);
                int sy = Integer.parseInt(parts[3]);
                savedSkyIslands.add(new SavedSkyIsland(wName, cx, cz, sy));
            } catch (NumberFormatException ignored) {
            }
        }
        for (String rawUid : cfg.getStringList("musicHeard")) {
            try {
                musicHeardPlayers.add(UUID.fromString(rawUid));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void registerSavedSkyIsland(String worldName, int cx, int cz, int skySurfaceY) {
        savedSkyIslands.removeIf(s -> s.worldName.equalsIgnoreCase(worldName)
                && Math.hypot(s.centerX - cx, s.centerZ - cz) < 40.0);
        savedSkyIslands.add(new SavedSkyIsland(worldName, cx, cz, skySurfaceY));
        savePermanentPortals();
    }

    private void savePermanentPortals() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        YamlConfiguration cfg = new YamlConfiguration();
        List<String> list = new ArrayList<>();
        for (Location loc : permanentEndPortals) {
            if (loc.getWorld() != null) {
                list.add(loc.getWorld().getName() + "," + loc.getX() + "," + loc.getY() + "," + loc.getZ());
            }
        }
        cfg.set("portals", list);
        List<String> islandList = new ArrayList<>();
        for (SavedSkyIsland s : savedSkyIslands) {
            islandList.add(s.worldName + "," + s.centerX + "," + s.centerZ + "," + s.skySurfaceY);
        }
        cfg.set("skyIslands", islandList);
        List<String> heardList = new ArrayList<>(musicHeardPlayers.size());
        for (UUID uid : musicHeardPlayers) {
            heardList.add(uid.toString());
        }
        cfg.set("musicHeard", heardList);
        try {
            cfg.save(portalStorageFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[Incursao] Falha ao salvar incursion_portals.yml: " + e.getMessage());
        }
    }

    // =========================================================================
    // 4. INTERACOES (PORTAL, PILARES DA REALIDADE, NUCLEO DA INCURSAO)
    // =========================================================================

    public void checkPortalEntry(Player player) {
        if (!active || currentType == IncursionType.END || player == null || groundPortalCenter == null || arenaCenter == null) {
            return;
        }
        if (player.getGameMode() == GameMode.SPECTATOR || player.isDead()) {
            return;
        }
        if (!player.getWorld().equals(world)) {
            return;
        }
        if (player.getLocation().distanceSquared(groundPortalCenter) > 3.2 * 3.2) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = portalCooldownMs.get(player.getUniqueId());
        if (last != null && now - last < 4000L) {
            return;
        }
        portalCooldownMs.put(player.getUniqueId(), now);

        Location dest;
        if (currentType == IncursionType.END) {
            int[][] pads = {{54, 0}, {-54, 0}, {0, 54}, {0, -54}};
            int[] pad = pads[ThreadLocalRandom.current().nextInt(pads.length)];
            dest = new Location(world, centerX + pad[0] + 0.5, endCombatPlatformY + 1.2, centerZ + pad[1] + 0.5);
        } else {
            int[][] pads = {{20, 0}, {-20, 0}, {0, 20}, {0, -20}};
            int[] pad = pads[ThreadLocalRandom.current().nextInt(pads.length)];
            dest = new Location(world, centerX + pad[0] + 0.5, arenaY + 1.2, centerZ + pad[1] + 0.5);
        }
        dest.setDirection(arenaCenter.toVector().subtract(dest.toVector()));

        player.teleport(dest);
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 1, false, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 60, 0, false, false, true));
        player.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.7f);
        player.playSound(dest, Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 1.2f);
        String msg = currentType == IncursionType.END
                ? "🐉 Você subiu à Ilha do End Invertida! Quebre os 10 Cristais pendurados e derrote o Dragão!"
                : "🌌 Você entrou no Planeta Invertido! Destrua os Pilares e domine o Núcleo!";
        player.sendActionBar(Component.text(msg, NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
    }

    public boolean isProtectedArenaBlock(Block block) {
        if (!active || block == null || world == null || !block.getWorld().equals(world)) {
            return false;
        }
        if (currentType == IncursionType.END && block.getType() == Material.IRON_BARS) {
            return false;
        }
        Location loc = block.getLocation();
        return arenaPlacedBlocks.contains(loc) || groundOriginalBlocks.containsKey(loc);
    }

    public RealityPillar getPillarAtBlock(Block block) {
        if (!active || currentType != IncursionType.MULTIVERSO || block == null) {
            return null;
        }
        for (RealityPillar p : pillars) {
            if (!p.destroyed
                    && p.coreBlockLoc.getWorld().equals(block.getWorld())
                    && p.coreBlockLoc.getBlockX() == block.getX()
                    && p.coreBlockLoc.getBlockZ() == block.getZ()
                    && Math.abs(p.coreBlockLoc.getBlockY() - block.getY()) <= 2) {
                return p;
            }
        }
        return null;
    }

    public void damagePillar(Player player, RealityPillar pillar, int damage) {
        if (!active || player == null || pillar == null || pillar.destroyed) {
            return;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            player.sendActionBar(Component.text("🌌 Você precisa estar em um time (/team) para participar da Incursão!", NamedTextColor.RED));
            return;
        }

        pillar.hp = Math.max(0, pillar.hp - Math.max(1, damage));
        world.playSound(pillar.coreBlockLoc, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 1.0f, 1.1f);
        world.spawnParticle(Particle.END_ROD, pillar.coreBlockLoc.clone().add(0.5, 0.5, 0.5), 10, 0.4, 0.5, 0.4, 0.06);

        if (pillar.hp <= 0) {
            pillar.destroyed = true;
            for (int dy = -2; dy <= 1; dy++) {
                Location bLoc = pillar.coreBlockLoc.clone().add(0, dy, 0);
                bLoc.getBlock().setType(Material.AIR, false);
            }
            world.strikeLightningEffect(pillar.coreBlockLoc);
            world.spawnParticle(Particle.EXPLOSION_EMITTER, pillar.coreBlockLoc.clone().add(0.5, 0.5, 0.5), 1);

            teamManager.awardTeamPoints(team, POINTS_PILLAR_DESTROY,
                    "Destruiu o Pilar da Realidade #" + pillar.index + " na Incursão por " + player.getName());

            int left = countAlivePillars();
            Bukkit.broadcast(Component.text("💥 [INCURSÃO] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                    .append(team.getFormattedTag())
                    .append(Component.text(" " + player.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" destruiu o Pilar da Realidade #" + pillar.index + " (", NamedTextColor.WHITE))
                    .append(Component.text("+" + POINTS_PILLAR_DESTROY + " pts", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text(")! Restam: " + left + "/3.", NamedTextColor.GRAY)));

            if (left == 0 && !coreUnlocked) {
                unlockCore();
            }
        } else {
            player.sendActionBar(Component.text("💎 Pilar #" + pillar.index + ": ", NamedTextColor.GREEN, TextDecoration.BOLD)
                    .append(Component.text(pillar.hp + "/" + PILLAR_MAX_HP + " HP", NamedTextColor.YELLOW, TextDecoration.BOLD)));
        }

        updateHologramText(pillar.hologramId, buildPillarHologram(pillar));
        updateBossBar();
    }

    private void unlockCore() {
        this.coreUnlocked = true;
        updateHologramText(coreHologramId,
                Component.text("🌌 NÚCLEO DA INCURSÃO LIBERADO!", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Fique no centro por " + CORE_CAPTURE_SECONDS + "s para estabilizar! (+200 pts)", NamedTextColor.YELLOW)));
        world.strikeLightningEffect(arenaCenter);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.7f, 1.2f);
        }
        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("🌌 [INCURSÃO] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.text("TODOS OS PILARES FORAM DESTRUÍDOS! ", NamedTextColor.GREEN, TextDecoration.BOLD))
                .append(Component.text("O Núcleo da Incursão está vulnerável — domine o centro da arena por " + CORE_CAPTURE_SECONDS + "s para ganhar +200 pontos!", NamedTextColor.YELLOW)));
        Bukkit.broadcast(Component.empty());
    }

    private int countAlivePillars() {
        int alive = 0;
        for (RealityPillar p : pillars) {
            if (!p.destroyed) alive++;
        }
        return alive;
    }

    // =========================================================================
    // 5. LOOP PRINCIPAL
    // =========================================================================

    private void tick() {
        if (!active || world == null) {
            return;
        }
        remainingSeconds--;
        tickCounter++;

        if (tickCounter % 10 == 0) {
            world.setTime(16000L);
        }

        if (compassManager != null && groundPortalCenter != null && (tickCounter % 5 == 0)) {
            compassManager.giveOrUpdateAllPlayers(CompassEventType.INCURSION, groundPortalCenter, getCompassLabel());
        }

        if (currentType == IncursionType.MULTIVERSO && groundPortalCenter != null && arenaCenter != null) {
            for (Player p : world.getPlayers()) {
                checkPortalEntry(p);
            }
            if (world.isChunkLoaded(centerX >> 4, centerZ >> 4)) {
                Particle.DustOptions dust1 = new Particle.DustOptions(Color.fromRGB(170, 0, 255), 2.4f);
                Particle.DustOptions dust2 = new Particle.DustOptions(Color.fromRGB(0, 230, 118), 2.4f);
                int startY = groundPortalCenter.getBlockY();
                for (int y = startY; y <= arenaY; y += 5) {
                    Particle.DustOptions dust = ((y + tickCounter) % 2 == 0) ? dust1 : dust2;
                    world.spawnParticle(Particle.DUST, centerX + 0.5, y + 0.5, centerZ + 0.5, 4, 0.8, 0.5, 0.8, 0.0, dust);
                }
                world.spawnParticle(Particle.PORTAL, groundPortalCenter.clone().add(0, 0.6, 0), 25, 1.5, 0.5, 1.5, 0.2);
            }
        }

        if (currentType == IncursionType.MULTIVERSO) {
            if (tickCounter % 35 == 0) {
                spawnDimensionalVariants();
            }
            if (coreUnlocked) {
                tickCoreCapture();
            }
        } else if (currentType == IncursionType.END) {
            double musicRadiusSq = END_MUSIC_TRIGGER_RADIUS * END_MUSIC_TRIGGER_RADIUS;
            for (Player p : world.getPlayers()) {
                if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) continue;
                double dx = p.getLocation().getX() - (centerX + 0.5);
                double dz = p.getLocation().getZ() - (centerZ + 0.5);
                if (dx * dx + dz * dz <= musicRadiusSq) {
                    tryTriggerEndMusicOnce(p);
                }
            }
        }

        updateBossBar();

        if (remainingSeconds == 600 || remainingSeconds == 300 || remainingSeconds == 60) {
            int mins = remainingSeconds / 60;
            Bukkit.broadcast(Component.text("🌌 [INCURSÃO] Faltam " + mins + (mins == 1 ? " minuto" : " minutos") + " para o colapso!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        }

        if (remainingSeconds <= 0) {
            Bukkit.broadcast(Component.text("🌌 [INCURSÃO] O tempo acabou! A fenda dimensional colapsou e a estrutura no céu está se dissolvendo!", NamedTextColor.RED, TextDecoration.BOLD));
            stopEvent(false);
        }
    }

    private void tickCoreCapture() {
        Set<Team> teamsInside = new HashSet<>();
        List<Player> playersInside = new ArrayList<>();
        double rSq = CORE_CAPTURE_RADIUS * CORE_CAPTURE_RADIUS;

        for (Player p : world.getPlayers()) {
            if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (Math.abs(p.getLocation().getY() - arenaCenter.getY()) > 6.0) continue;
            double dx = p.getLocation().getX() - arenaCenter.getX();
            double dz = p.getLocation().getZ() - arenaCenter.getZ();
            if (dx * dx + dz * dz <= rSq) {
                Team t = teamManager.getPlayerTeam(p.getUniqueId());
                if (t != null) {
                    teamsInside.add(t);
                    playersInside.add(p);
                }
            }
        }

        if (teamsInside.size() == 1) {
            Team solo = teamsInside.iterator().next();
            String key = solo.getName().toLowerCase();
            if (key.equals(capturingTeamKey)) {
                coreCaptureProgress++;
            } else {
                capturingTeamKey = key;
                capturingTeamName = solo.getName();
                coreCaptureProgress = 1;
            }
            int pct = Math.min(100, (int) Math.round((coreCaptureProgress * 100.0) / CORE_CAPTURE_SECONDS));
            for (Player p : playersInside) {
                p.sendActionBar(Component.text("🌌 Estabilizando Núcleo [" + solo.getName() + "]: ", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .append(Component.text(pct + "% (" + coreCaptureProgress + "/" + CORE_CAPTURE_SECONDS + "s)", NamedTextColor.YELLOW, TextDecoration.BOLD)));
            }
            world.spawnParticle(Particle.HAPPY_VILLAGER, arenaCenter.clone().add(0, 1.5, 0), 12, 2.0, 1.0, 2.0, 0.05);

            if (coreCaptureProgress >= CORE_CAPTURE_SECONDS) {
                completeMultiverseVictory(solo);
            }
        } else if (teamsInside.size() > 1) {
            for (Player p : playersInside) {
                p.sendActionBar(Component.text("⚔ Núcleo em disputa! Elimine os adversários da área!", NamedTextColor.RED, TextDecoration.BOLD));
            }
        } else if (coreCaptureProgress > 0) {
            coreCaptureProgress = Math.max(0, coreCaptureProgress - 1);
            if (coreCaptureProgress == 0) {
                capturingTeamKey = null;
                capturingTeamName = null;
            }
        }
    }

    private void completeMultiverseVictory(Team winner) {
        teamManager.awardTeamPoints(winner, POINTS_CORE_STABILIZE,
                "Estabilizou o Núcleo da Incursão do Multiverso!");

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("      🏆 INCURSÃO ESTABILIZADA! 🏆", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" • O time ", NamedTextColor.WHITE)
                .append(winner.getFormattedTag())
                .append(Component.text(" " + winner.getName(), winner.getColor(), TextDecoration.BOLD))
                .append(Component.text(" dominou o Núcleo no Planeta Invertido e ganhou ", NamedTextColor.WHITE))
                .append(Component.text("+" + POINTS_CORE_STABILIZE + " PONTOS!", NamedTextColor.GREEN, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" • Chuva de loot do multiverso dropada no centro! O planeta se dissolverá em 12s!", NamedTextColor.YELLOW));
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        dropMultiverseVictoryLoot();
        spawnVictoryFirework(arenaCenter.clone().add(0, 2, 0), winner.getColor());
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
        }

        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> stopEvent(false), 12 * 20L);
    }

    private void dropMultiverseVictoryLoot() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<ItemStack> drops = List.of(
                new ItemStack(Material.NETHERITE_SCRAP, 3),
                new ItemStack(Material.DIAMOND, 24),
                new ItemStack(Material.GOLDEN_APPLE, 12),
                new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 2),
                new ItemStack(Material.TOTEM_OF_UNDYING, 2),
                new ItemStack(Material.EXPERIENCE_BOTTLE, 48),
                new ItemStack(Material.ENDER_PEARL, 16),
                createMultiverseBook()
        );
        for (ItemStack item : drops) {
            Location dropLoc = arenaCenter.clone().add(rng.nextDouble(-3.5, 3.5), 2.5, rng.nextDouble(-3.5, 3.5));
            world.dropItemNaturally(dropLoc, item);
        }
    }

    private ItemStack createMultiverseBook() {
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        if (book.getItemMeta() instanceof EnchantmentStorageMeta meta) {
            meta.addStoredEnchant(Enchantment.MENDING, 1, true);
            meta.addStoredEnchant(Enchantment.UNBREAKING, 3, true);
            book.setItemMeta(meta);
        }
        return book;
    }

    private void spawnDimensionalVariants() {
        spawnedMobIds.removeIf(uid -> {
            Entity e = Bukkit.getEntity(uid);
            return e == null || !e.isValid() || e.isDead();
        });
        if (spawnedMobIds.size() >= 8) {
            return;
        }
        EntityType[] pool = {EntityType.BLAZE, EntityType.WITHER_SKELETON, EntityType.ENDERMAN};
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int i = 0; i < 3; i++) {
            double angle = rng.nextDouble(0, Math.PI * 2);
            double r = rng.nextDouble(10.0, 20.0);
            Location loc = new Location(world, centerX + Math.cos(angle) * r, arenaY + 1.2, centerZ + Math.sin(angle) * r);
            Entity e = world.spawnEntity(loc, pool[rng.nextInt(pool.length)]);
            if (e instanceof LivingEntity mob) {
                mob.customName(Component.text("🌌 Variante Dimensional", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
                mob.setCustomNameVisible(true);
                mob.setPersistent(false);
                spawnedMobIds.add(mob.getUniqueId());
            }
        }
    }

    // =========================================================================
    // 6. ENCERRAMENTO E LIMPEZA ASSINCRONA (INCLUINDO REMOCAO DE NEVE RESIDUAL)
    // =========================================================================

    public void stopEvent(boolean cancelledByAdmin) {
        if (!active) {
            return;
        }
        this.active = false;
        if (buildTask != null) {
            buildTask.cancel();
            buildTask = null;
        }
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (dragonAiTask != null) {
            dragonAiTask.cancel();
            dragonAiTask = null;
        }
        buildChunkQueue.clear();

        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.INCURSION);
        }

        if (world != null) {
            int safetyY = (currentType == IncursionType.END) ? (endCombatPlatformY - 10) : (arenaY - 15);
            for (Player p : world.getPlayers()) {
                if (p.getLocation().getY() >= safetyY
                        && Math.abs(p.getLocation().getBlockX() - centerX) <= PLANET_RADIUS + 15
                        && Math.abs(p.getLocation().getBlockZ() - centerZ) <= PLANET_RADIUS + 15) {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 25 * 20, 0, false, false, true));
                    p.sendActionBar(Component.text("🌌 A estrutura da Incursão está se dissolvendo! Queda Lenta ativada!", NamedTextColor.AQUA, TextDecoration.BOLD));
                }
            }
            world.setStorm(prevStorm);
            world.setThundering(prevThundering);
            world.setTime(prevWorldTime);
        }

        if (dragonEntityId != null) {
            Entity d = Bukkit.getEntity(dragonEntityId);
            if (d != null) d.remove();
            dragonEntityId = null;
        }
        for (UUID uid : endCrystalIds) {
            Entity c = Bukkit.getEntity(uid);
            if (c != null) c.remove();
        }
        endCrystalIds.clear();

        for (UUID uid : hologramIds) {
            Entity ent = Bukkit.getEntity(uid);
            if (ent != null) ent.remove();
        }
        hologramIds.clear();
        for (UUID uid : spawnedMobIds) {
            Entity ent = Bukkit.getEntity(uid);
            if (ent != null) ent.remove();
        }
        spawnedMobIds.clear();
        pillars.clear();

        for (Map.Entry<Location, BlockData> entry : groundOriginalBlocks.entrySet()) {
            entry.getKey().getBlock().setBlockData(entry.getValue(), false);
        }
        groundOriginalBlocks.clear();
        for (Location loc : arenaPlacedBlocks) {
            clearBlockAndSnowAbove(loc.getBlock());
        }
        arenaPlacedBlocks.clear();

        if (cancelledByAdmin) {
            if (voicechatIntegration != null) {
                voicechatIntegration.stopAllIncursionMusic();
            }
            if (currentType == IncursionType.END && world != null) {
                savedSkyIslands.removeIf(s -> s.worldName.equalsIgnoreCase(world.getName())
                        && Math.hypot(s.centerX - centerX, s.centerZ - centerZ) < 40.0);
                savePermanentPortals();
            }
            Bukkit.broadcast(Component.text("🌌 [INCURSÃO] Evento encerrado por um administrador. Dissolvendo a estrutura no céu...", NamedTextColor.YELLOW));
        }

        startProgressivePlanetCleanup();
    }

    private void clearBlockAndSnowAbove(Block b) {
        if (b == null) return;
        Block above = b.getRelative(0, 1, 0);
        if (above.getType() == Material.SNOW) {
            above.setType(Material.AIR, false);
        }
        b.setType(Material.AIR, false);
    }

    private void startProgressivePlanetCleanup() {
        if (planetBlocksByChunk.isEmpty() || world == null) {
            cleaningUp = false;
            return;
        }
        cleaningUp = true;
        cleanupChunkQueue.clear();
        cleanupChunkQueue.addAll(planetBlocksByChunk.keySet());
        inFlightCleanupChunks = 0;

        World cleanupWorld = this.world;
        int maxWorldY = cleanupWorld.getMaxHeight() - 1;
        cleanupTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (cleanupChunkQueue.isEmpty()) {
                if (inFlightCleanupChunks <= 0) {
                    if (cleanupTask != null) {
                        cleanupTask.cancel();
                        cleanupTask = null;
                    }
                    planetBlocksByChunk.clear();
                    cleaningUp = false;
                }
                return;
            }

            int dispatched = 0;
            while (dispatched < CLEANUP_CHUNKS_PER_TICK
                    && inFlightCleanupChunks < MAX_INFLIGHT_CHUNKS
                    && !cleanupChunkQueue.isEmpty()) {
                Long key = cleanupChunkQueue.poll();
                List<Integer> blocks = planetBlocksByChunk.remove(key);
                if (blocks == null || blocks.isEmpty()) continue;

                int cx = (int) (key >> 32);
                int cz = (int) (long) key;
                inFlightCleanupChunks++;
                dispatched++;

                cleanupWorld.getChunkAtAsync(cx, cz, false).thenAccept(chunk -> {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        inFlightCleanupChunks--;
                        if (chunk != null) {
                            for (int packed : blocks) {
                                int lx = packed & 15;
                                int lz = (packed >>> 4) & 15;
                                int y = ((packed >>> 8) & 0xFFF) - 64;
                                if (y + 1 <= maxWorldY) {
                                    Block above = chunk.getBlock(lx, y + 1, lz);
                                    if (above.getType() == Material.SNOW) {
                                        above.setType(Material.AIR, false);
                                    }
                                }
                                chunk.getBlock(lx, y, lz).setType(Material.AIR, false);
                            }
                        }
                    });
                }).exceptionally(ex -> {
                    Bukkit.getScheduler().runTask(plugin, () -> inFlightCleanupChunks--);
                    return null;
                });
            }
        }, 1L, 1L);
    }

    public void shutdown() {
        if (permanentPortalTask != null) {
            permanentPortalTask.cancel();
            permanentPortalTask = null;
        }
        if (voicechatIntegration != null) {
            voicechatIntegration.stopAllIncursionMusic();
        }
        if (buildTask != null) {
            buildTask.cancel();
            buildTask = null;
        }
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (dragonAiTask != null) {
            dragonAiTask.cancel();
            dragonAiTask = null;
        }
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
        if (impactCountdownTask != null) {
            impactCountdownTask.cancel();
            impactCountdownTask = null;
        }
        if (impactTask != null) {
            impactTask.cancel();
            impactTask = null;
        }
        impacting = false;
        impactChunkQueue.clear();
        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.INCURSION);
        }
        if (dragonEntityId != null) {
            Entity d = Bukkit.getEntity(dragonEntityId);
            if (d != null) d.remove();
            dragonEntityId = null;
        }
        for (UUID uid : endCrystalIds) {
            Entity c = Bukkit.getEntity(uid);
            if (c != null) c.remove();
        }
        endCrystalIds.clear();
        for (UUID uid : hologramIds) {
            Entity ent = Bukkit.getEntity(uid);
            if (ent != null) ent.remove();
        }
        hologramIds.clear();
        for (UUID uid : spawnedMobIds) {
            Entity ent = Bukkit.getEntity(uid);
            if (ent != null) ent.remove();
        }
        spawnedMobIds.clear();
        for (Map.Entry<Location, BlockData> entry : groundOriginalBlocks.entrySet()) {
            entry.getKey().getBlock().setBlockData(entry.getValue(), false);
        }
        groundOriginalBlocks.clear();
        for (Location loc : arenaPlacedBlocks) {
            clearBlockAndSnowAbove(loc.getBlock());
        }
        arenaPlacedBlocks.clear();

        if (world != null && !planetBlocksByChunk.isEmpty()) {
            int maxWorldY = world.getMaxHeight() - 1;
            for (Map.Entry<Long, List<Integer>> entry : planetBlocksByChunk.entrySet()) {
                long key = entry.getKey();
                int cx = (int) (key >> 32);
                int cz = (int) (long) key;
                if (world.isChunkLoaded(cx, cz)) {
                    Chunk chunk = world.getChunkAt(cx, cz);
                    for (int packed : entry.getValue()) {
                        int lx = packed & 15;
                        int lz = (packed >>> 4) & 15;
                        int y = ((packed >>> 8) & 0xFFF) - 64;
                        if (y + 1 <= maxWorldY) {
                            Block above = chunk.getBlock(lx, y + 1, lz);
                            if (above.getType() == Material.SNOW) {
                                above.setType(Material.AIR, false);
                            }
                        }
                        chunk.getBlock(lx, y, lz).setType(Material.AIR, false);
                    }
                }
            }
            planetBlocksByChunk.clear();
        }
        active = false;
        cleaningUp = false;
    }

    public void handlePlayerJoin(Player player) {
        if (active && bossBar != null) {
            player.showBossBar(bossBar);
            if (compassManager != null && groundPortalCenter != null) {
                compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.INCURSION, groundPortalCenter, getCompassLabel());
            }
        }
    }

    public void handlePlayerRespawn(Player player) {
        if (!active || player == null || compassManager == null || groundPortalCenter == null) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (active && player.isOnline() && compassManager != null && groundPortalCenter != null) {
                compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.INCURSION, groundPortalCenter, getCompassLabel());
            }
        }, 2L);
    }

    // =========================================================================
    // 7. BOSSBAR, HOLOGRAMAS E ANUNCIOS
    // =========================================================================

    private void updateBossBar() {
        if (bossBar == null) return;
        bossBar.name(buildBossBarTitle());
        if (currentType == IncursionType.END) {
            EnderDragon d = getActiveDragon();
            if (d != null) {
                AttributeInstance maxAttr = d.getAttribute(Attribute.MAX_HEALTH);
                double maxHp = maxAttr != null ? maxAttr.getValue() : DRAGON_MAX_HEALTH;
                bossBar.color(BossBar.Color.PINK);
                bossBar.progress((float) Math.max(0.0, Math.min(1.0, d.getHealth() / maxHp)));
            } else {
                bossBar.color(BossBar.Color.GREEN);
                bossBar.progress(0.0f);
            }
        } else if (coreUnlocked && coreCaptureProgress > 0) {
            bossBar.color(BossBar.Color.GREEN);
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) coreCaptureProgress / CORE_CAPTURE_SECONDS)));
        } else {
            bossBar.color(coreUnlocked ? BossBar.Color.YELLOW : BossBar.Color.PURPLE);
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) remainingSeconds / totalDurationSeconds)));
        }
    }

    private Component buildBossBarTitle() {
        int m = Math.max(0, remainingSeconds) / 60;
        int s = Math.max(0, remainingSeconds) % 60;
        String timeStr = String.format("%02d:%02d", m, s);

        if (currentType == IncursionType.END) {
            EnderDragon d = getActiveDragon();
            int curHp = d != null ? (int) Math.ceil(d.getHealth()) : 0;
            int crystals = countAliveCrystals();
            return Component.text("🐉 INCURSÃO DO END ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                    .append(Component.text("⏱ " + timeStr, NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" | ❤ Dragão: " + curHp + "/" + (int) DRAGON_MAX_HEALTH, NamedTextColor.RED, TextDecoration.BOLD))
                    .append(Component.text(" | 💎 Cristais: " + crystals + "/" + END_CRYSTAL_COUNT, NamedTextColor.AQUA, TextDecoration.BOLD));
        }

        if (coreUnlocked) {
            if (capturingTeamName != null && coreCaptureProgress > 0) {
                int pct = Math.min(100, (int) Math.round((coreCaptureProgress * 100.0) / CORE_CAPTURE_SECONDS));
                return Component.text("🌌 INCURSÃO ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.text("⏱ " + timeStr, NamedTextColor.YELLOW, TextDecoration.BOLD))
                        .append(Component.text(" | Estabilizando (" + capturingTeamName + "): ", NamedTextColor.GREEN))
                        .append(Component.text(pct + "%", NamedTextColor.AQUA, TextDecoration.BOLD));
            }
            return Component.text("🌌 INCURSÃO ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                    .append(Component.text("⏱ " + timeStr, NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" | 🔓 NÚCLEO LIBERADO! Domine o centro!", NamedTextColor.GREEN, TextDecoration.BOLD));
        }
        return Component.text("🌌 INCURSÃO (Planeta Invertido) ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.text("⏱ " + timeStr, NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" | 💎 Pilares: " + countAlivePillars() + "/3", NamedTextColor.GREEN, TextDecoration.BOLD));
    }

    private void broadcastEventStart() {
        boolean isEnd = (currentType == IncursionType.END);
        Title title = Title.title(
                Component.text(isEnd ? "🐉 INCURSÃO DO END!" : "🌌 INCURSÃO DETECTADA!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                Component.text(isEnd
                        ? "A Ilha do End surgiu DE CABEÇA PARA BAIXO no céu com o Dragão!"
                        : "Um Planeta Invertido (500 blocos) está colidindo no céu! Olhe para cima!",
                        isEnd ? NamedTextColor.YELLOW : NamedTextColor.GREEN),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofMillis(800))
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.9f, 0.6f);
            p.playSound(p.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.8f, 0.7f);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        if (isEnd) {
            Bukkit.broadcast(Component.text("       🐉 INCURSÃO DA ILHA DO END INICIADA! 🐉", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
            Bukkit.broadcast(Component.text(" • A ", NamedTextColor.GRAY)
                    .append(Component.text("Ilha do End DE CABEÇA PARA BAIXO", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD))
                    .append(Component.text(" colidiu no céu com 10 Torres de Obsidiana, 10 Cristais e o Dragão invertido!", NamedTextColor.GRAY)));
            Bukkit.broadcast(Component.text(" • Coordenadas no céu: ", NamedTextColor.GRAY)
                    .append(Component.text("X: " + centerX + ", Z: " + centerZ, NamedTextColor.AQUA, TextDecoration.BOLD)));
            Bukkit.broadcast(Component.text(" • Pontos: ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("+" + POINTS_CRYSTAL_DESTROY + " pts/Cristal", NamedTextColor.AQUA, TextDecoration.BOLD))
                    .append(Component.text(" | ", NamedTextColor.GRAY))
                    .append(Component.text("Pool de +" + POINTS_DRAGON_DAMAGE_POOL + " pts por Dano", NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" | ", NamedTextColor.GRAY))
                    .append(Component.text("+" + POINTS_DRAGON_LAST_HIT + " pts Golpe Final!", NamedTextColor.GREEN, TextDecoration.BOLD)));
        } else {
            Bukkit.broadcast(Component.text("        🌌 INCURSÃO DO MULTIVERSO INICIADA! 🌌", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
            Bukkit.broadcast(Component.text(" • Um Planeta Invertido de ", NamedTextColor.GRAY)
                    .append(Component.text("500 blocos de diâmetro", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text(" está colidindo nos céus!", NamedTextColor.GRAY)));
            Bukkit.broadcast(Component.text(" • Portal Gravitacional no chão: ", NamedTextColor.GRAY)
                    .append(Component.text("X: " + centerX + ", Y: " + groundPortalCenter.getBlockY() + ", Z: " + centerZ, NamedTextColor.AQUA, TextDecoration.BOLD)));
            Bukkit.broadcast(Component.text(" • Fase 1: ", NamedTextColor.YELLOW, TextDecoration.BOLD)
                    .append(Component.text("Destrua os 3 Pilares da Realidade (", NamedTextColor.WHITE))
                    .append(Component.text("+" + POINTS_PILLAR_DESTROY + " pts cada", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text(").", NamedTextColor.WHITE)));
            Bukkit.broadcast(Component.text(" • Fase 2: ", NamedTextColor.YELLOW, TextDecoration.BOLD)
                    .append(Component.text("Domine o Núcleo da Incursão por " + CORE_CAPTURE_SECONDS + "s (", NamedTextColor.WHITE))
                    .append(Component.text("+" + POINTS_CORE_STABILIZE + " pts + loot raro!", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(").", NamedTextColor.WHITE)));
        }
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());
    }

    private UUID spawnHologram(Location loc, Component text) {
        if (loc == null || loc.getWorld() == null) return null;
        TextDisplay td = loc.getWorld().spawn(loc, TextDisplay.class, display -> {
            display.text(text);
            display.setBillboard(Display.Billboard.CENTER);
            display.setSeeThrough(true);
            display.setShadowed(true);
            display.setPersistent(false);
        });
        return td.getUniqueId();
    }

    private void updateHologramText(UUID holoId, Component text) {
        if (holoId == null) return;
        Entity ent = Bukkit.getEntity(holoId);
        if (ent instanceof TextDisplay td && td.isValid()) {
            td.text(text);
        }
    }

    private void spawnVictoryFirework(Location loc, NamedTextColor teamColor) {
        if (loc == null || loc.getWorld() == null) return;
        Firework fw = loc.getWorld().spawn(loc, Firework.class);
        FireworkMeta meta = fw.getFireworkMeta();
        meta.addEffect(FireworkEffect.builder()
                .withColor(Color.fromRGB(teamColor != null ? teamColor.value() : 0xAA00FF), Color.LIME)
                .withFade(Color.PURPLE)
                .with(FireworkEffect.Type.BALL_LARGE)
                .trail(true)
                .flicker(true)
                .build());
        meta.setPower(1);
        fw.setFireworkMeta(meta);
    }

    // =========================================================================
    // 8. /IMPACTO — QUEDA E FUSAO DA ILHA DO END INVERTIDA NO CHAO + DESTROCOS
    // =========================================================================

    public boolean isImpacting() {
        return impacting;
    }

    public int getImpactPercent() {
        if (totalImpactChunks <= 0) return 100;
        return Math.min(100, (int) Math.round((processedImpactChunks * 100.0) / totalImpactChunks));
    }

    public boolean startEndIslandImpact(Player initiator) {
        if (initiator == null || !initiator.isOnline()) {
            return false;
        }
        if (impacting) {
            initiator.sendMessage(Component.text("☄ Um impacto da Ilha do End já está em andamento (" + getImpactPercent() + "%)!", NamedTextColor.YELLOW));
            return false;
        }
        if (cleaningUp) {
            initiator.sendMessage(Component.text("☄ Aguarde a limpeza da incursão anterior terminar antes de usar /impacto.", NamedTextColor.YELLOW));
            return false;
        }

        World w = initiator.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) {
            initiator.sendMessage(Component.text("☄ O comando /impacto só pode ser usado no Overworld, embaixo da Ilha do End!", NamedTextColor.RED));
            return false;
        }

        Location pLoc = initiator.getLocation();
        SavedSkyIsland target = locateFloatingEndIslandNear(w, pLoc);
        if (target == null) {
            initiator.sendMessage(Component.text("☄ Nenhuma Ilha do End flutuante foi encontrada acima de você! Fique no chão embaixo da ilha e use /impacto.", NamedTextColor.RED));
            return false;
        }

        // Se a incursao do End encontrada ainda estiver ativa, encerra o combate mantendo a ilha no ceu para colidir agora
        if (active && currentType == IncursionType.END && world != null
                && world.equals(w) && Math.hypot(centerX - target.centerX, centerZ - target.centerZ) <= 240.0) {
            finalizePermanentEndIncursion();
        }

        this.impacting = true;
        this.impactWorld = w;
        this.impactCenterX = target.centerX;
        this.impactCenterZ = target.centerZ;
        this.impactSkySurfaceY = target.skySurfaceY;
        this.impactNoiseSeed = ThreadLocalRandom.current().nextLong();

        // Garante chunk central carregado para detectar portal e altura REAL do chao (sem ser enganado por telhados!)
        if (!w.isChunkLoaded(impactCenterX >> 4, impactCenterZ >> 4)) {
            w.getChunkAt(impactCenterX >> 4, impactCenterZ >> 4).load();
        }
        int detectedGroundY = findRealGroundY(w, impactCenterX, impactCenterZ, Math.max(w.getMinHeight() + 12, impactSkySurfaceY - 42));
        // Se o admin esta no chao abaixo de um telhado/estrutura, usa a menor altura entre o chao detectado e a posicao do admin
        this.impactGroundCenterY = Math.min(detectedGroundY, Math.max(w.getMinHeight() + 16, pLoc.getBlockY() - 1));
        this.impactHasPortal = detectSkyPortalPresence(w, impactCenterX, impactCenterZ, impactSkySurfaceY);

        // Remove hologramas flutuantes antigos no ceu proximo ao centro da ilha
        Location skyCenterLoc = new Location(w, impactCenterX + 0.5, impactSkySurfaceY - 6.0, impactCenterZ + 0.5);
        for (Entity ent : w.getNearbyEntities(skyCenterLoc, 14.0, 14.0, 14.0)) {
            if (ent instanceof TextDisplay) {
                ent.remove();
            }
        }

        // Anuncio dramatico global + contagem regressiva de 3 segundos antes do impacto!
        Title warnTitle = Title.title(
                Component.text("☄ IMPACTO IMINENTE!", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD),
                Component.text("A Ilha do End está DESABANDO sobre a Terra!", NamedTextColor.RED, TextDecoration.BOLD),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(4), Duration.ofMillis(600))
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(warnTitle);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 0.5f);
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.7f, 0.6f);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("         ☄ COLAPSO GRAVITACIONAL DO END! ☄", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" • A Ilha do End acima de ", NamedTextColor.GRAY)
                .append(Component.text("X: " + impactCenterX + ", Z: " + impactCenterZ, NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text(" perdeu sustentação e está DESABANDO e se fundindo com o mundo!", NamedTextColor.YELLOW, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        // Protecao para jogadores na zona do impacto nao sufocarem durante a contagem e a colisao
        for (Player p : w.getPlayers()) {
            double d = Math.hypot(p.getLocation().getX() - impactCenterX, p.getLocation().getZ() - impactCenterZ);
            if (d <= 140.0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 32 * 20, 4, false, false, true));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 28 * 20, 0, false, false, true));
            }
        }

        final int[] sec = {20};
        this.impactCountdownTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!impacting || impactWorld == null) {
                if (impactCountdownTask != null) {
                    impactCountdownTask.cancel();
                    impactCountdownTask = null;
                }
                return;
            }
            if (sec[0] > 0) {
                int remaining = sec[0];
                ThreadLocalRandom rng = ThreadLocalRandom.current();

                // Quantidade de raios e explosoes aumenta conforme o impacto se aproxima
                int lightningCount = remaining <= 5 ? 8 : (remaining <= 10 ? 6 : 4);
                for (int i = 0; i < lightningCount; i++) {
                    double angle = rng.nextDouble(0, Math.PI * 2);
                    double dist = rng.nextDouble(6.0, 80.0);
                    int lx = impactCenterX + (int) Math.round(Math.cos(angle) * dist);
                    int lz = impactCenterZ + (int) Math.round(Math.sin(angle) * dist);
                    int ly = findRealGroundY(impactWorld, lx, lz, Math.max(impactWorld.getMinHeight() + 12, impactSkySurfaceY - 42));
                    Location strikeLoc = new Location(impactWorld, lx + 0.5, ly + 1.0, lz + 0.5);
                    impactWorld.strikeLightningEffect(strikeLoc);
                    impactWorld.spawnParticle(Particle.EXPLOSION_EMITTER, strikeLoc.clone().add(0, 2, 0), 1);
                    impactWorld.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, strikeLoc.clone().add(0, 1.5, 0), 8, 2.5, 1.5, 2.5, 0.03);
                }

                if (remaining == 15 || remaining == 10 || remaining == 5) {
                    Bukkit.broadcast(Component.text("☄ [IMPACTO] ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                            .append(Component.text("A Ilha do End colide com o chão em " + remaining + " segundos!", NamedTextColor.RED, TextDecoration.BOLD)));
                }

                float thunderPitch = 0.50f + (remaining / 20.0f) * 0.25f;
                for (Player p : impactWorld.getPlayers()) {
                    if (Math.hypot(p.getLocation().getX() - impactCenterX, p.getLocation().getZ() - impactCenterZ) <= 260.0) {
                        NamedTextColor color = remaining <= 5 ? NamedTextColor.DARK_RED : (remaining <= 10 ? NamedTextColor.RED : NamedTextColor.GOLD);
                        p.sendActionBar(Component.text("☄ IMPACTO EM " + remaining + "s...", color, TextDecoration.BOLD));
                        p.playSound(p.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.15f, thunderPitch);

                        if (remaining == 20 || remaining == 15 || remaining == 10 || remaining == 5 || remaining == 3 || remaining == 1) {
                            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.95f, 0.55f);
                        }
                        if (remaining % 4 == 0 || remaining <= 5) {
                            p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.0f, remaining <= 5 ? 1.2f : 0.85f);
                        }
                        if (remaining == 12 || remaining == 7 || remaining == 2) {
                            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_AMBIENT, 0.7f, 0.6f);
                        }
                        if (remaining <= 10) {
                            float explodeVol = remaining <= 5 ? 0.9f : 0.55f;
                            p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, explodeVol, 0.5f + rng.nextFloat() * 0.25f);
                        }
                        if (remaining <= 5) {
                            p.playSound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.9f, 0.55f);
                        }
                    }
                }
                sec[0]--;
                return;
            }

            if (impactCountdownTask != null) {
                impactCountdownTask.cancel();
                impactCountdownTask = null;
            }
            beginProgressiveImpact();
        }, 0L, 20L);

        return true;
    }

    private SavedSkyIsland locateFloatingEndIslandNear(World w, Location pLoc) {
        double px = pLoc.getX();
        double pz = pLoc.getZ();

        // 1. Ilha salva em incursion_portals.yml (persiste por dias e apos reinicios!)
        SavedSkyIsland bestSaved = null;
        double bestDist = 250.0;
        for (SavedSkyIsland s : savedSkyIslands) {
            if (!s.worldName.equalsIgnoreCase(w.getName())) continue;
            double d = Math.hypot(s.centerX - px, s.centerZ - pz);
            if (d <= bestDist) {
                bestDist = d;
                bestSaved = s;
            }
        }
        if (bestSaved != null) {
            return bestSaved;
        }

        // 2. Portal permanente no ceu salvo anteriormente (para ilhas geradas antes desta atualizacao!)
        Location bestPortal = null;
        double bestPortalDist = 250.0;
        for (Location portal : permanentEndPortals) {
            if (portal.getWorld() == null || !portal.getWorld().equals(w)) continue;
            if (portal.getBlockY() < pLoc.getBlockY() + 18) continue; // Ja esta no chao
            double d = Math.hypot(portal.getX() - px, portal.getZ() - pz);
            if (d <= bestPortalDist) {
                bestPortalDist = d;
                bestPortal = portal;
            }
        }
        if (bestPortal != null) {
            return new SavedSkyIsland(w.getName(), bestPortal.getBlockX(), bestPortal.getBlockZ(), bestPortal.getBlockY() + 1);
        }

        // 3. Incursao do End atualmente ativa
        if (active && currentType == IncursionType.END && world != null && world.equals(w)) {
            double d = Math.hypot(centerX - px, centerZ - pz);
            if (d <= 250.0) {
                return new SavedSkyIsland(w.getName(), centerX, centerZ, endSurfaceY);
            }
        }

        // 4. Scanner ao vivo no ceu acima do jogador (funciona mesmo sem nenhum dado salvo!)
        return detectSkyEndIslandAbove(w, pLoc);
    }

    private SavedSkyIsland detectSkyEndIslandAbove(World w, Location pLoc) {
        int baseX = pLoc.getBlockX();
        int baseZ = pLoc.getBlockZ();
        int minScanY = Math.max(pLoc.getBlockY() + 20, 95);
        int maxScanY = w.getMaxHeight() - 2;
        if (minScanY >= maxScanY) return null;

        long sumX = 0;
        long sumZ = 0;
        long sumMinY = 0;
        int hits = 0;

        for (int dx = -96; dx <= 96; dx += 4) {
            for (int dz = -96; dz <= 96; dz += 4) {
                int wx = baseX + dx;
                int wz = baseZ + dz;
                if (!w.isChunkLoaded(wx >> 4, wz >> 4)) continue;
                for (int y = minScanY; y <= maxScanY; y += 2) {
                    Material m = w.getBlockAt(wx, y, wz).getType();
                    if (m == Material.END_STONE || m == Material.END_GATEWAY) {
                        sumX += wx;
                        sumZ += wz;
                        sumMinY += y;
                        hits++;
                        break;
                    }
                }
            }
        }

        if (hits < 8) {
            return null;
        }
        int cx = (int) Math.round((double) sumX / hits);
        int cz = (int) Math.round((double) sumZ / hits);
        int estSurfaceY = (int) Math.round((double) sumMinY / hits);
        return new SavedSkyIsland(w.getName(), cx, cz, estSurfaceY);
    }

    private boolean detectSkyPortalPresence(World w, int cx, int cz, int skySurfaceY) {
        for (Location portal : permanentEndPortals) {
            if (portal.getWorld() != null && portal.getWorld().equals(w)
                    && Math.hypot(portal.getX() - cx, portal.getZ() - cz) <= 25.0
                    && portal.getBlockY() >= skySurfaceY - 12) {
                return true;
            }
        }
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -4; dy <= 2; dy++) {
                    int y = skySurfaceY + dy;
                    if (y < w.getMinHeight() || y >= w.getMaxHeight()) continue;
                    if (w.getBlockAt(cx + dx, y, cz + dz).getType() == Material.END_GATEWAY) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void beginProgressiveImpact() {
        if (!impacting || impactWorld == null) return;

        // Som principal de colisao colossal
        for (Player p : impactWorld.getPlayers()) {
            double d = Math.hypot(p.getLocation().getX() - impactCenterX, p.getLocation().getZ() - impactCenterZ);
            if (d <= 350.0) {
                p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.45f);
                p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_DEATH, 0.7f, 0.55f);
                p.playSound(p.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.2f, 0.5f);
            }
        }

        impactChunkQueue.clear();
        int minCx = (impactCenterX - IMPACT_SCAN_RADIUS) >> 4;
        int maxCx = (impactCenterX + IMPACT_SCAN_RADIUS) >> 4;
        int minCz = (impactCenterZ - IMPACT_SCAN_RADIUS) >> 4;
        int maxCz = (impactCenterZ + IMPACT_SCAN_RADIUS) >> 4;
        int centerCx = impactCenterX >> 4;
        int centerCz = impactCenterZ >> 4;

        List<long[]> chunks = new ArrayList<>();
        double maxDistSq = (double) (IMPACT_SCAN_RADIUS + 20) * (IMPACT_SCAN_RADIUS + 20);
        for (int cx = minCx; cx <= maxCx; cx++) {
            int chunkCenterX = (cx << 4) + 8;
            int dx = chunkCenterX - impactCenterX;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int chunkCenterZ = (cz << 4) + 8;
                int dz = chunkCenterZ - impactCenterZ;
                if ((double) dx * dx + (double) dz * dz > maxDistSq) continue;
                long sortDistSq = (long) (cx - centerCx) * (cx - centerCx) + (long) (cz - centerCz) * (cz - centerCz);
                chunks.add(new long[]{cx, cz, sortDistSq});
            }
        }
        // Processa em onda de choque do centro para fora!
        chunks.sort(Comparator.comparingLong(a -> a[2]));
        impactChunkQueue.addAll(chunks);
        totalImpactChunks = chunks.size();
        processedImpactChunks = 0;
        inFlightImpactChunks = 0;

        World w = this.impactWorld;
        this.impactTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!impacting || w == null) {
                if (impactTask != null) {
                    impactTask.cancel();
                    impactTask = null;
                }
                return;
            }

            if (impactChunkQueue.isEmpty()) {
                if (inFlightImpactChunks <= 0) {
                    if (impactTask != null) {
                        impactTask.cancel();
                        impactTask = null;
                    }
                    finishEndIslandImpact();
                }
                return;
            }

            int dispatched = 0;
            while (dispatched < IMPACT_CHUNKS_PER_TICK
                    && inFlightImpactChunks < MAX_INFLIGHT_CHUNKS
                    && !impactChunkQueue.isEmpty()) {
                long[] next = impactChunkQueue.poll();
                int cx = (int) next[0];
                int cz = (int) next[1];
                inFlightImpactChunks++;
                dispatched++;

                w.getChunkAtAsync(cx, cz, false).thenAccept(chunk -> {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        inFlightImpactChunks--;
                        if (!impacting || chunk == null) {
                            return;
                        }
                        processImpactChunkSlice(chunk);
                        processedImpactChunks++;
                    });
                }).exceptionally(ex -> {
                    Bukkit.getScheduler().runTask(plugin, () -> inFlightImpactChunks--);
                    return null;
                });
            }
        }, 1L, 1L);
    }

    private void processImpactChunkSlice(Chunk chunk) {
        World w = chunk.getWorld();
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        int maxWorldY = w.getMaxHeight() - 1;
        int minWorldY = w.getMinHeight() + 2;

        boolean chunkHadImpact = false;
        int effectX = baseX + 8;
        int effectY = impactGroundCenterY + 2;
        int effectZ = baseZ + 8;

        for (int lx = 0; lx < 16; lx++) {
            int wx = baseX + lx;
            int dx = wx - impactCenterX;
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;
                int dz = wz - impactCenterZ;
                double dist = Math.hypot(dx, dz);

                // Faixa vertical onde a Ilha do End / Torres / Fonte / Ilhotas estavam no ceu
                int skyMinY;
                if (dist <= 7.0) {
                    skyMinY = Math.max(minWorldY + 15, impactSkySurfaceY - 8);
                } else if (dist <= END_TOWER_RING_RADIUS + 12.0) {
                    skyMinY = Math.max(minWorldY + 15, impactSkySurfaceY - 41);
                } else {
                    skyMinY = Math.max(minWorldY + 15, impactSkySurfaceY - 10);
                }

                // 1. Escaneia e remove a ilha flutuante no ceu nesta coluna
                boolean hadEndStone = false;
                boolean hadObsidian = false;
                boolean hadBedrock = false;
                boolean hadIronBars = false;
                int obsidianCount = 0;
                int endStoneCount = 0;

                for (int y = skyMinY; y <= maxWorldY; y++) {
                    Block skyBlock = chunk.getBlock(lx, y, lz);
                    Material m = skyBlock.getType();
                    if (m.isAir()) continue;
                    if (!isSkyEndIslandMaterial(m)) continue;

                    if (m == Material.END_STONE) {
                        hadEndStone = true;
                        endStoneCount++;
                    } else if (m == Material.OBSIDIAN) {
                        hadObsidian = true;
                        obsidianCount++;
                    } else if (m == Material.BEDROCK) {
                        hadBedrock = true;
                    } else if (m == Material.IRON_BARS) {
                        hadIronBars = true;
                    }
                    skyBlock.setType(Material.AIR, false);
                }

                // Decide se esta coluna participa da fusao ou da zona de destrocos ao redor
                boolean inDebrisRing = !hadEndStone && !hadObsidian && !hadBedrock
                        && dist > (END_MAIN_ISLAND_RADIUS - 6.0) && dist <= (END_MAIN_ISLAND_RADIUS + 34.0);

                if (!hadEndStone && !hadObsidian && !hadBedrock && !inDebrisRing) {
                    continue;
                }

                // 2. Encontra a superficie real do chao/estruturas abaixo da ilha (ignorando folhas de arvores!)
                int groundY = findColumnGroundY(chunk, lx, lz, skyMinY - 1, minWorldY);
                if (groundY <= minWorldY + 1) continue;

                // Limpa folhas/copa de arvores acima do chao na zona do impacto para a ilha nao ficar "flutuando" em cima de folhas!
                clearLeavesAbove(chunk, lx, lz, groundY + 1, Math.min(skyMinY - 1, groundY + 18));

                chunkHadImpact = true;
                effectY = groundY + 2;

                // 3. Funde a ilha com o chao (destruindo/escavando crateras, rachaduras e estruturas parcialmente) + destrocos!
                fuseColumnWithGround(chunk, lx, lz, wx, wz, groundY, skyMinY - 1, dist,
                        hadEndStone, endStoneCount, hadObsidian, obsidianCount, hadBedrock, hadIronBars, inDebrisRing);
            }
        }

        if (chunkHadImpact) {
            // Efeitos visuais de onda de choque enquanto os chunks desabam
            if (processedImpactChunks % 3 == 0) {
                Location fxLoc = new Location(w, effectX + 0.5, effectY + 1.5, effectZ + 0.5);
                w.spawnParticle(Particle.EXPLOSION_EMITTER, fxLoc, 1);
                w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, fxLoc, 10, 4.0, 2.0, 4.0, 0.04);
                w.spawnParticle(Particle.PORTAL, fxLoc, 18, 4.5, 2.5, 4.5, 0.15);
                if (processedImpactChunks % 9 == 0) {
                    w.strikeLightningEffect(fxLoc);
                }
            }
            // Garante que nenhum jogador neste chunk fique preso/sufocando dentro de blocos recem-fundidos
            liftPlayersSafelyInChunk(chunk);
        }
    }

    private void fuseColumnWithGround(
            Chunk chunk, int lx, int lz, int wx, int wz, int groundY, int skyCeilY, double dist,
            boolean hadEndStone, int endStoneCount,
            boolean hadObsidian, int obsidianCount,
            boolean hadBedrock, boolean hadIronBars,
            boolean inDebrisRing) {

        World w = chunk.getWorld();
        int maxWorldY = w.getMaxHeight() - 2;
        int minWorldY = w.getMinHeight() + 3;
        Block topBlock = chunk.getBlock(lx, groundY, lz);
        Material groundMat = topBlock.getType();

        double n1 = impactFbm(wx * 0.08, wz * 0.08);
        double n2 = impactFbm(wx * 0.19 + 31.7, wz * 0.19 - 14.2);
        double blastNoise = impactFbm(wx * 0.055 - 41.2, wz * 0.055 + 28.6);
        double fissureNoise = Math.abs(impactFbm(wx * 0.042 + 7.3, wz * 0.042 - 19.1));
        double hash = Math.abs(impactHash(wx, wz)); // 0.0 .. 1.0

        // A. MEGA-CRATERA CENTRAL (dist <= 26): rompe QUALQUER estrutura acima e afunda o chao REAL em ate 13 blocos!
        double craterEdge = 25.0 + n2 * 3.5;
        if (dist <= craterEdge) {
            double normC = dist / craterEdge; // 0 centro -> 1 borda da cratera
            int bowlDepth = (int) Math.round(13.0 * Math.pow(Math.max(0.0, 1.0 - normC * normC), 0.85));
            // Usa o chao REAL (impactGroundCenterY) na parte interna para atravessar telhados/predios inteiros e rasgar o chao!
            int refY = (normC < 0.72) ? impactGroundCenterY : Math.min(groundY, impactGroundCenterY + 3);
            int craterFloorY = Math.max(minWorldY + 2, refY - bowlDepth);

            // Escava TUDO de cima (telhados, paredes, chao) ate o fundo real da cratera!
            int carveTop = Math.min(maxWorldY, Math.max(groundY + 6, Math.min(skyCeilY, impactGroundCenterY + 35)));
            carveDownTo(chunk, lx, lz, carveTop, craterFloorY + 1);

            if (dist <= 4.2) {
                safeSetGroundBlock(chunk, lx, craterFloorY - 1, lz, Material.OBSIDIAN);
                safeSetGroundBlock(chunk, lx, craterFloorY, lz, dist <= 2.4 ? Material.BEDROCK : Material.CRYING_OBSIDIAN);
            } else if (normC > 0.84) {
                // Borda quebrada e arrebentada da cratera central
                int rimH = 1 + (int) Math.round(Math.max(0.0, n2 + 0.5) * 2.0);
                for (int dy = 0; dy <= rimH; dy++) {
                    Material m = (dy == rimH && hash > 0.62)
                            ? Material.CRYING_OBSIDIAN
                            : pickCrashedEndMaterial(hash + dy * 0.17, n2, dy == rimH);
                    safeSetGroundBlock(chunk, lx, craterFloorY + dy, lz, m);
                }
            } else {
                // Parede e fundo destruidos da cratera (End Stone, Obsidiana, Magma e pedra exposta)
                Material floorMat = (hash < 0.16)
                        ? Material.MAGMA_BLOCK
                        : (hash < 0.36 ? Material.OBSIDIAN : pickCrashedEndMaterial(hash, n2, true));
                safeSetGroundBlock(chunk, lx, craterFloorY, lz, floorMat);
                if (hash < 0.60) {
                    safeSetGroundBlock(chunk, lx, craterFloorY - 1, lz, Material.DEEPSLATE);
                }
                if (hash < 0.045 && (floorMat == Material.OBSIDIAN || floorMat == Material.END_STONE)
                        && !hasFlammableBlockNearby(w, wx, craterFloorY + 1, wz)) {
                    safeSetGroundBlock(chunk, lx, craterFloorY + 1, lz, Material.FIRE);
                }
            }
            return;
        }

        // B. TORRES DE OBSIDIANA DESABADAS E QUEBRADAS (cravam fundo no chao criando buraco ao redor!)
        if (hadObsidian) {
            int embedDepth = 2 + (int) Math.round(Math.abs(n2) * 2.5);
            int baseY = Math.max(minWorldY + 2, groundY - embedDepth);
            int baseHeight = Math.max(6, Math.min(14, obsidianCount / 2 + 3));
            int jagged = (int) Math.round(n2 * 3.5);
            int pillarHeight = Math.max(4, Math.min(16, baseHeight + jagged));

            // Crava o pilar fundo no solo destruido
            for (int y = baseY; y <= groundY; y++) {
                safeSetGroundBlock(chunk, lx, y, lz, hash < 0.20 ? Material.MAGMA_BLOCK : Material.OBSIDIAN);
            }
            for (int dy = 1; dy <= pillarHeight; dy++) {
                int y = groundY + dy;
                if (y >= maxWorldY) break;
                Material mat;
                if (dy == pillarHeight && hadIronBars && hash < 0.55) {
                    mat = Material.IRON_BARS;
                } else if (dy == pillarHeight && hash < 0.30) {
                    mat = Material.CRYING_OBSIDIAN;
                } else if (hash > 0.84) {
                    mat = Material.CRYING_OBSIDIAN;
                } else if (hash > 0.70 && dy <= 3) {
                    mat = Material.BLACKSTONE;
                } else {
                    mat = Material.OBSIDIAN;
                }
                safeSetGroundBlock(chunk, lx, y, lz, mat);
            }
            return;
        }

        // C. RACHADURAS TECTONICAS / FISSURAS PROFUNDAS (rasgam o chao e partes de construcoes de 4 a 10 blocos fundo!)
        boolean inFissure = (hadEndStone || hadBedrock || inDebrisRing)
                && dist <= END_MAIN_ISLAND_RADIUS + 20.0
                && fissureNoise < 0.068;
        if (inFissure && groundMat != Material.WATER) {
            double crackStrength = 1.0 - (fissureNoise / 0.068); // 1.0 no centro da fenda -> 0.0 na borda
            int crackDepth = Math.max(3, (int) Math.round(3.0 + crackStrength * 7.0 + Math.abs(n2) * 2.0));
            int floorY = Math.max(minWorldY + 2, groundY - crackDepth);

            carveDownTo(chunk, lx, lz, groundY, floorY + 1);

            Material bottomMat;
            if (crackDepth >= 7 && hash < 0.18) {
                bottomMat = Material.LAVA;
            } else if (hash < 0.42) {
                bottomMat = Material.MAGMA_BLOCK;
            } else if (hash < 0.70) {
                bottomMat = Material.CRYING_OBSIDIAN;
            } else {
                bottomMat = Material.OBSIDIAN;
            }
            safeSetGroundBlock(chunk, lx, floorY, lz, bottomMat);
            safeSetGroundBlock(chunk, lx, floorY - 1, lz, Material.OBSIDIAN);
            return;
        }

        // D. CORPO PRINCIPAL DA ILHA DO END E ILHOTAS SATELITE FUNDIDAS + CRATERAS DE DESTRUICAO!
        if (hadEndStone || hadBedrock) {
            boolean isStructure = !isNaturalOverworldTerrain(groundMat);
            boolean isSatelliteIslet = dist > END_MAIN_ISLAND_RADIUS + 10.0;

            // 1) Ilhotas satelite caindo como meteoros: escavam uma cratera real de 3 a 6 blocos no chao!
            if (isSatelliteIslet && !isProtectedGroundBlock(groundMat)) {
                int pitDepth = 2 + (int) Math.round(Math.max(0.0, 1.0 - Math.abs(n2)) * 3.5);
                int floorY = Math.max(minWorldY + 2, groundY - pitDepth);
                carveDownTo(chunk, lx, lz, groundY, floorY + 1);
                Material mat = (hash < 0.18) ? Material.OBSIDIAN : pickCrashedEndMaterial(hash, n2, true);
                safeSetGroundBlock(chunk, lx, floorY, lz, mat);
                if (hash < 0.45 && n1 > 0.15) {
                    safeSetGroundBlock(chunk, lx, floorY + 1, lz, Material.END_STONE);
                }
                return;
            }

            // 2) ESTRUTURA EXISTENTE (casa, muralha, torre, ponte, etc.):
            // Agora PARTE da estrutura e realmente quebrada/arrancada por crateras, enquanto o resto fica fundido e reconhecivel!
            if (isStructure) {
                if (isProtectedGroundBlock(groundMat)) {
                    return; // Baus, shulkers, barris, camas, fornalhas, spawners ficam 100% seguros!
                }
                if (blastNoise < 0.05) {
                    // Bolsao de explosao atravessa e destrói 3 a 9 blocos do telhado/parede/piso, deixando escombros no buraco!
                    int tearDepth = Math.max(3, Math.min(9, (int) Math.round((0.12 - blastNoise) * 14.0)));
                    int floorY = Math.max(minWorldY + 2, groundY - tearDepth);
                    carveDownTo(chunk, lx, lz, groundY, floorY + 1);
                    if (hash < 0.65) {
                        safeSetGroundBlock(chunk, lx, floorY, lz,
                                hash < 0.25 ? Material.COBBLESTONE : pickCrashedEndMaterial(hash, n2, true));
                    }
                    return;
                }
                if (n1 > 0.05) {
                    // Crava End Stone DENTRO do topo da estrutura (substituindo 1 bloco) e sobe 1..2 blocos acima!
                    safeSetGroundBlock(chunk, lx, groundY, lz, pickCrashedEndMaterial(hash, n2, false));
                    int capH = (n1 > 0.45) ? 2 : 1;
                    for (int dy = 1; dy <= capH; dy++) {
                        int y = groundY + dy;
                        if (y >= maxWorldY) break;
                        safeSetGroundBlock(chunk, lx, y, lz, pickCrashedEndMaterial(hash + dy * 0.15, n2, dy == capH));
                    }
                } else if (hash < 0.30) {
                    // Pequeno lascado/buraco de 1..2 blocos no telhado/muro da estrutura
                    carveDownTo(chunk, lx, lz, groundY, groundY - 1);
                }
                return;
            }

            // 3) TERRENO NATURAL (grama, terra, pedra, areia, agua, troncos):
            if (groundMat == Material.WATER) {
                if (n1 > -0.30) {
                    for (int dy = -3; dy <= 1; dy++) {
                        int y = groundY + dy;
                        if (y <= minWorldY || y >= maxWorldY) continue;
                        if (dy == 1 && n2 < 0.20) continue;
                        safeSetGroundBlock(chunk, lx, y, lz, pickCrashedEndMaterial(hash + dy * 0.1, n2, dy >= 0));
                    }
                }
                return;
            }

            // Se cair sobre tronco de arvore, decepa/quebra a arvore!
            if (groundMat.name().endsWith("_LOG")) {
                int cutDepth = 2 + (int) Math.round(hash * 4.0);
                int stumpY = Math.max(minWorldY + 2, groundY - cutDepth);
                carveDownTo(chunk, lx, lz, groundY, stumpY + 1);
                if (hash < 0.55) {
                    safeSetGroundBlock(chunk, lx, stumpY, lz, Material.END_STONE);
                }
                return;
            }

            // BOLSOES DE CRATERAS EXPLODIDAS DENTRO DA ILHA (destroi e afunda partes do chao de 2 a 7 blocos!)
            if (blastNoise < -0.18) {
                int pitDepth = Math.max(2, Math.min(7, (int) Math.round((-blastNoise - 0.12) * 12.0 + Math.abs(n2) * 1.5)));
                int floorY = Math.max(minWorldY + 2, groundY - pitDepth);

                carveDownTo(chunk, lx, lz, groundY, floorY + 1);

                Material pitMat;
                if (hash < 0.12) {
                    pitMat = Material.MAGMA_BLOCK;
                } else if (hash < 0.28) {
                    pitMat = Material.COBBLED_DEEPSLATE;
                } else if (hash < 0.44) {
                    pitMat = Material.COBBLESTONE;
                } else {
                    pitMat = pickCrashedEndMaterial(hash, n2, true);
                }
                safeSetGroundBlock(chunk, lx, floorY, lz, pitMat);
                if (hash < 0.35 && floorY - 1 > minWorldY) {
                    safeSetGroundBlock(chunk, lx, floorY - 1, lz, Material.DEEPSLATE);
                }
                if (hash < 0.025 && (pitMat == Material.OBSIDIAN || pitMat == Material.END_STONE)
                        && !hasFlammableBlockNearby(w, wx, floorY + 1, wz)) {
                    safeSetGroundBlock(chunk, lx, floorY + 1, lz, Material.FIRE);
                }
                return;
            }

            // RESTANTE DA ILHA: placas esmagadas de End Stone fundidas com o terreno natural (e fendas do Overworld)
            if (n1 > -0.28) {
                // Afunda 1 bloco em algumas areas e levanta cristas quebradas em outras (terreno todo acidentado!)
                int baseOffset = (n1 < 0.0) ? -1 : 0;
                if (baseOffset < 0) {
                    carveDownTo(chunk, lx, lz, groundY, groundY);
                }
                int surfY = Math.max(minWorldY + 2, groundY + baseOffset);
                Material surfMat = pickCrashedEndMaterial(hash, n2, true);
                safeSetGroundBlock(chunk, lx, surfY, lz, surfMat);
                if (surfY - 1 > minWorldY && hash < 0.65) {
                    Block below = chunk.getBlock(lx, surfY - 1, lz);
                    if (isNaturalOverworldTerrain(below.getType()) && !isProtectedGroundBlock(below.getType())) {
                        below.setType(hash < 0.22 ? Material.DEEPSLATE : Material.END_STONE, false);
                    }
                }

                int stackHeight = 0;
                if (n1 > 0.22) {
                    stackHeight = 1 + (int) Math.round((n1 - 0.22) * 3.5);
                    if (endStoneCount >= 4 && n2 > 0.25) {
                        stackHeight++;
                    }
                    stackHeight = Math.min(4, stackHeight);
                } else if (hash < 0.10) {
                    stackHeight = 1;
                }

                for (int dy = 1; dy <= stackHeight; dy++) {
                    int y = surfY + dy;
                    if (y >= maxWorldY) break;
                    safeSetGroundBlock(chunk, lx, y, lz, pickCrashedEndMaterial(hash + dy * 0.13, n2, dy == stackHeight));
                }

                int topY = surfY + stackHeight + 1;
                if (topY < maxWorldY && chunk.getBlock(lx, topY, lz).getType().isAir()) {
                    if (hash > 0.965) {
                        chunk.getBlock(lx, topY, lz).setType(Material.END_ROD, false);
                    } else if (hash > 0.915) {
                        chunk.getBlock(lx, topY, lz).setType(Material.END_STONE_BRICK_SLAB, false);
                    } else if (hash > 0.895 && stackHeight >= 1) {
                        chunk.getBlock(lx, topY, lz).setType(Material.END_STONE_BRICK_WALL, false);
                    } else if (hash < 0.016 && (surfMat == Material.OBSIDIAN || surfMat == Material.END_STONE)
                            && !hasFlammableBlockNearby(w, wx, topY, wz)) {
                        chunk.getBlock(lx, topY, lz).setType(Material.FIRE, false);
                    }
                }
            } else {
                // Chao original do Overworld parcialmente afundado e chamuscado entre as placas do End
                if (hash < 0.25) {
                    carveDownTo(chunk, lx, lz, groundY, groundY);
                    safeSetGroundBlock(chunk, lx, groundY - 1, lz, hash < 0.12 ? Material.COBBLESTONE : Material.COARSE_DIRT);
                } else if (hash < 0.50) {
                    safeSetGroundBlock(chunk, lx, groundY, lz, Material.COARSE_DIRT);
                } else if (hash < 0.68) {
                    safeSetGroundBlock(chunk, lx, groundY, lz, Material.GRAVEL);
                } else if (hash < 0.78) {
                    safeSetGroundBlock(chunk, lx, groundY, lz, Material.MAGMA_BLOCK);
                }
            }
            return;
        }

        // E. ANEL EXTERNO DE DESTROCOS + PEQUENAS CRATERAS DE ESTILHACOS ARREMESSADOS!
        if (inDebrisRing && groundMat != Material.WATER && !isProtectedGroundBlock(groundMat)) {
            double edgeProgress = Math.max(0.0, Math.min(1.0, (dist - (END_MAIN_ISLAND_RADIUS - 6.0)) / 40.0));
            // Pequenas crateras secundarias de estilhacos que explodiram ao redor da ilha!
            if (blastNoise < -0.44 && edgeProgress < 0.75) {
                int miniDepth = Math.max(1, (int) Math.round((-blastNoise - 0.40) * 9.0));
                int floorY = Math.max(minWorldY + 2, groundY - miniDepth);
                carveDownTo(chunk, lx, lz, groundY, floorY + 1);
                safeSetGroundBlock(chunk, lx, floorY, lz,
                        hash < 0.40 ? Material.END_STONE : (hash < 0.65 ? Material.OBSIDIAN : Material.COBBLESTONE));
                return;
            }

            if (!isNaturalOverworldTerrain(groundMat)) return;
            double debrisChance = (1.0 - edgeProgress) * 0.34;
            if (hash < debrisChance) {
                if (n2 > 0.28) {
                    int h = (n2 > 0.58) ? 2 : 1;
                    for (int dy = 1; dy <= h; dy++) {
                        int y = groundY + dy;
                        if (y >= maxWorldY) break;
                        Material m = (hash < debrisChance * 0.30)
                                ? Material.OBSIDIAN
                                : (hash < debrisChance * 0.52 ? Material.COBBLED_DEEPSLATE : Material.END_STONE);
                        safeSetGroundBlock(chunk, lx, y, lz, m);
                    }
                } else if (hash < debrisChance * 0.48) {
                    safeSetGroundBlock(chunk, lx, groundY, lz,
                            hash < debrisChance * 0.24 ? Material.COARSE_DIRT : Material.END_STONE);
                    if (groundY + 1 < maxWorldY && chunk.getBlock(lx, groundY + 1, lz).getType().isAir() && hash < debrisChance * 0.22) {
                        chunk.getBlock(lx, groundY + 1, lz).setType(
                                n1 > 0 ? Material.END_STONE_BRICK_SLAB : Material.BLACKSTONE_SLAB, false);
                    }
                } else {
                    safeSetGroundBlock(chunk, lx, groundY, lz,
                            n1 > 0.2 ? Material.BLACKSTONE : Material.COBBLESTONE);
                }
            }
        }
    }

    private void carveDownTo(Chunk chunk, int lx, int lz, int fromY, int toY) {
        int minY = chunk.getWorld().getMinHeight() + 2;
        int maxY = chunk.getWorld().getMaxHeight() - 1;
        int start = Math.min(maxY, fromY);
        int end = Math.max(minY, toY);
        for (int y = start; y >= end; y--) {
            Block b = chunk.getBlock(lx, y, lz);
            Material m = b.getType();
            if (m.isAir() || isProtectedGroundBlock(m) || m == Material.BEDROCK) {
                continue;
            }
            b.setType(Material.AIR, false);
        }
    }

    private void clearLeavesAbove(Chunk chunk, int lx, int lz, int fromY, int toY) {
        int maxY = chunk.getWorld().getMaxHeight() - 1;
        int end = Math.min(maxY, toY);
        for (int y = fromY; y <= end; y++) {
            Block b = chunk.getBlock(lx, y, lz);
            Material m = b.getType();
            if (m.isAir()) continue;
            if (m.name().endsWith("_LEAVES") || isPassableFoliage(m)) {
                b.setType(Material.AIR, false);
            }
        }
    }

    private Material pickCrashedEndMaterial(double hash, double noise, boolean isTop) {
        double h = hash - Math.floor(hash);
        if (h < 0.045) return Material.CRYING_OBSIDIAN;
        if (h < 0.11) return Material.OBSIDIAN;
        if (h < 0.145 && isTop) return Material.MAGMA_BLOCK;
        if (h < 0.22) return Material.END_STONE_BRICKS;
        if (h < 0.27) return Material.PURPUR_BLOCK;
        if (h < 0.34 && noise < -0.15) return Material.BLACKSTONE;
        if (h < 0.40 && noise < -0.25) return Material.COBBLED_DEEPSLATE;
        return Material.END_STONE;
    }

    private void finishEndIslandImpact() {
        World w = this.impactWorld;
        if (w != null) {
            if (!w.isChunkLoaded(impactCenterX >> 4, impactCenterZ >> 4)) {
                w.getChunkAt(impactCenterX >> 4, impactCenterZ >> 4).load();
            }

            // Reconstroi a fonte/portal do End cravada NO FUNDO da mega-cratera central no chao!
            int cy = Math.max(w.getMinHeight() + 6, impactGroundCenterY - 12);
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    double d = Math.hypot(dx, dz);
                    if (d > 3.3) continue;
                    Block base = w.getBlockAt(impactCenterX + dx, cy, impactCenterZ + dz);
                    if (!isProtectedGroundBlock(base.getType())) {
                        base.setType(Material.BEDROCK, false);
                    }
                    if (d >= 2.2 && d <= 3.2) {
                        Block rim = w.getBlockAt(impactCenterX + dx, cy + 1, impactCenterZ + dz);
                        if (!isProtectedGroundBlock(rim.getType())) {
                            rim.setType(Material.BEDROCK, false);
                        }
                    }
                }
            }
            for (int dy = 1; dy <= 3; dy++) {
                w.getBlockAt(impactCenterX, cy + dy, impactCenterZ).setType(Material.BEDROCK, false);
            }
            w.getBlockAt(impactCenterX, cy + 4, impactCenterZ).setType(Material.DRAGON_EGG, false);
            for (int[] off : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                w.getBlockAt(impactCenterX + off[0], cy + 2, impactCenterZ + off[1]).setType(Material.END_ROD, false);
            }

            if (impactHasPortal) {
                int portalY = cy + 1;
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        double d = Math.hypot(dx, dz);
                        if (d > 2.3 || (dx == 0 && dz == 0)) continue;
                        Block b = w.getBlockAt(impactCenterX + dx, portalY, impactCenterZ + dz);
                        b.setType(Material.END_GATEWAY, false);
                        if (b.getState() instanceof EndGateway gw) {
                            gw.setAge(Long.MIN_VALUE);
                            gw.update(true, false);
                        }
                    }
                }

                // Substitui o portal antigo do ceu pelo portal na cratera do chao!
                permanentEndPortals.removeIf(loc -> loc.getWorld() != null && loc.getWorld().equals(w)
                        && Math.hypot(loc.getX() - impactCenterX, loc.getZ() - impactCenterZ) <= 30.0);
                Location newPortalLoc = new Location(w, impactCenterX + 0.5, portalY, impactCenterZ + 0.5);
                permanentEndPortals.add(newPortalLoc);

                spawnHologram(new Location(w, impactCenterX + 0.5, cy + 6.0, impactCenterZ + 0.5),
                        Component.text("🌌 PORTAL PARA O THE END (CRATERA)", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                                .append(Component.newline())
                                .append(Component.text("Entre no portal da cratera para viajar ao The End!", NamedTextColor.GREEN, TextDecoration.BOLD)));
            }

            // Remove esta ilha da lista de ilhas flutuantes no ceu
            savedSkyIslands.removeIf(s -> s.worldName.equalsIgnoreCase(w.getName())
                    && Math.hypot(s.centerX - impactCenterX, s.centerZ - impactCenterZ) <= 45.0);
            savePermanentPortals();

            Location craterLoc = new Location(w, impactCenterX + 0.5, cy + 2.0, impactCenterZ + 0.5);
            w.strikeLightningEffect(craterLoc);
            w.spawnParticle(Particle.EXPLOSION_EMITTER, craterLoc, 3, 4.0, 2.0, 4.0, 0.0);
            XaeroWaypointUtil.broadcastWaypoint("Cratera-End", "CE", craterLoc, XaeroWaypointUtil.COLOR_DARK_RED);

            Bukkit.broadcast(Component.empty());
            Bukkit.broadcast(Component.text("☄ [IMPACTO] ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                    .append(Component.text("A Ilha do End colidiu e se fundiu permanentemente com o chão em ", NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text("X: " + impactCenterX + ", Y: " + cy + ", Z: " + impactCenterZ, NamedTextColor.AQUA, TextDecoration.BOLD))
                    .append(Component.text(impactHasPortal ? " (Portal do End movido para a cratera!)" : "!", NamedTextColor.LIGHT_PURPLE)));
            Bukkit.broadcast(Component.empty());
        }

        this.impacting = false;
        this.impactWorld = null;
        this.impactChunkQueue.clear();
    }

    private int findRealGroundY(World w, int x, int z, int startY) {
        int minY = w.getMinHeight() + 2;
        int clampedStart = Math.min(w.getMaxHeight() - 2, startY);
        for (int y = clampedStart; y >= minY; y--) {
            Material m = w.getBlockAt(x, y, z).getType();
            if (!m.isAir() && !isPassableFoliage(m) && !m.name().endsWith("_LEAVES")) {
                return y;
            }
        }
        return minY;
    }

    private int findColumnGroundY(Chunk chunk, int lx, int lz, int startY, int minY) {
        int clampedStart = Math.min(chunk.getWorld().getMaxHeight() - 2, startY);
        for (int y = clampedStart; y >= minY; y--) {
            Material m = chunk.getBlock(lx, y, lz).getType();
            if (!m.isAir() && !isPassableFoliage(m) && !m.name().endsWith("_LEAVES")) {
                return y;
            }
        }
        return minY;
    }

    private boolean isSkyEndIslandMaterial(Material m) {
        return m == Material.END_STONE
                || m == Material.OBSIDIAN
                || m == Material.BEDROCK
                || m == Material.END_GATEWAY
                || m == Material.END_ROD
                || m == Material.IRON_BARS
                || m == Material.DRAGON_EGG
                || m == Material.SNOW
                || m == Material.ICE
                || m == Material.CRYING_OBSIDIAN
                || m == Material.END_STONE_BRICKS
                || m == Material.PURPUR_BLOCK;
    }

    private boolean isPassableFoliage(Material m) {
        String n = m.name();
        return m == Material.SNOW
                || m == Material.SHORT_GRASS
                || m == Material.TALL_GRASS
                || m == Material.FERN
                || m == Material.LARGE_FERN
                || m == Material.DEAD_BUSH
                || m == Material.VINE
                || m == Material.SEAGRASS
                || m == Material.TALL_SEAGRASS
                || m == Material.KELP
                || m == Material.KELP_PLANT
                || n.endsWith("_FLOWER")
                || n.contains("POPPY")
                || n.contains("DANDELION")
                || n.contains("TULIP")
                || n.contains("ORCHID")
                || n.contains("SAPLING")
                || n.contains("MUSHROOM");
    }

    private boolean isNaturalOverworldTerrain(Material m) {
        if (m == null || m.isAir()) return true;
        String n = m.name();
        return m == Material.GRASS_BLOCK
                || m == Material.DIRT
                || m == Material.COARSE_DIRT
                || m == Material.PODZOL
                || m == Material.ROOTED_DIRT
                || m == Material.MYCELIUM
                || m == Material.MUD
                || m == Material.CLAY
                || m == Material.SAND
                || m == Material.RED_SAND
                || m == Material.SANDSTONE
                || m == Material.RED_SANDSTONE
                || m == Material.GRAVEL
                || m == Material.STONE
                || m == Material.DEEPSLATE
                || m == Material.ANDESITE
                || m == Material.DIORITE
                || m == Material.GRANITE
                || m == Material.TUFF
                || m == Material.CALCITE
                || m == Material.TERRACOTTA
                || m == Material.SNOW_BLOCK
                || m == Material.POWDER_SNOW
                || m == Material.ICE
                || m == Material.PACKED_ICE
                || m == Material.BLUE_ICE
                || m == Material.WATER
                || m == Material.MOSS_BLOCK
                || m == Material.MOSS_CARPET
                || m == Material.DRIPSTONE_BLOCK
                || n.endsWith("_LEAVES")
                || n.endsWith("_LOG")
                || n.endsWith("_ORE")
                || isPassableFoliage(m);
    }

    private boolean isProtectedGroundBlock(Material m) {
        if (m == null || m.isAir()) return false;
        String n = m.name();
        return m == Material.CHEST
                || m == Material.TRAPPED_CHEST
                || m == Material.BARREL
                || m == Material.ENDER_CHEST
                || m == Material.FURNACE
                || m == Material.BLAST_FURNACE
                || m == Material.SMOKER
                || m == Material.HOPPER
                || m == Material.DISPENSER
                || m == Material.DROPPER
                || m == Material.BREWING_STAND
                || m == Material.ENCHANTING_TABLE
                || m == Material.BEACON
                || m == Material.SPAWNER
                || m == Material.CRAFTING_TABLE
                || m == Material.LECTERN
                || m == Material.DECORATED_POT
                || m == Material.RESPAWN_ANCHOR
                || m == Material.LODESTONE
                || m == Material.JUKEBOX
                || m == Material.END_GATEWAY
                || m == Material.END_PORTAL
                || m == Material.NETHER_PORTAL
                || n.contains("SHULKER_BOX")
                || n.endsWith("_BED")
                || n.endsWith("_ANVIL")
                || n.endsWith("_SIGN");
    }

    private void safeSetGroundBlock(Chunk chunk, int lx, int y, int lz, Material mat) {
        World w = chunk.getWorld();
        if (y <= w.getMinHeight() + 1 || y >= w.getMaxHeight() - 1) return;
        Block b = chunk.getBlock(lx, y, lz);
        if (isProtectedGroundBlock(b.getType())) return;
        b.setType(mat, false);
    }

    private boolean hasFlammableBlockNearby(World w, int wx, int wy, int wz) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    Material m = w.getBlockAt(wx + dx, wy + dy, wz + dz).getType();
                    if (m.isFlammable() || m.isBurnable()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void liftPlayersSafelyInChunk(Chunk chunk) {
        World w = chunk.getWorld();
        int minX = chunk.getX() << 4;
        int minZ = chunk.getZ() << 4;
        int maxX = minX + 15;
        int maxZ = minZ + 15;
        for (Player p : w.getPlayers()) {
            Location loc = p.getLocation();
            int px = loc.getBlockX();
            int pz = loc.getBlockZ();
            if (px < minX || px > maxX || pz < minZ || pz > maxZ) continue;
            Block feet = loc.getBlock();
            Block head = feet.getRelative(0, 1, 0);
            if (feet.getType().isSolid() || head.getType().isSolid()) {
                int safeY = Math.max(loc.getBlockY() + 1, w.getHighestBlockYAt(px, pz) + 1);
                Location safe = new Location(w, loc.getX(), safeY, loc.getZ(), loc.getYaw(), loc.getPitch());
                p.teleport(safe);
            }
        }
    }

    private double impactFbm(double x, double z) {
        return impactValueNoise(x, z) * 0.65 + impactValueNoise(x * 2.13 + 17.1, z * 2.13 - 9.4) * 0.35;
    }

    private double impactValueNoise(double x, double z) {
        int xi = (int) Math.floor(x);
        int zi = (int) Math.floor(z);
        double xf = x - xi;
        double zf = z - zi;
        double u = xf * xf * (3.0 - 2.0 * xf);
        double v = zf * zf * (3.0 - 2.0 * zf);

        double aa = impactHash(xi, zi) * 2.0 - 1.0;
        double ba = impactHash(xi + 1, zi) * 2.0 - 1.0;
        double ab = impactHash(xi, zi + 1) * 2.0 - 1.0;
        double bb = impactHash(xi + 1, zi + 1) * 2.0 - 1.0;

        double x1 = aa + u * (ba - aa);
        double x2 = ab + u * (bb - ab);
        return x1 + v * (x2 - x1);
    }

    private double impactHash(int x, int z) {
        long h = impactNoiseSeed ^ (x * 374761393L) ^ (z * 668265263L);
        h = (h ^ (h >>> 13)) * 1274126177L;
        h = h ^ (h >>> 16);
        return (h & 0xFFFFL) / 65535.0;
    }
}
