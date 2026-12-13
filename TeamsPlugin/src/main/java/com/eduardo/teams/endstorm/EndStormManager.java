package com.eduardo.teams.endstorm;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.compass.EventCompassManager;
import com.eduardo.teams.compass.EventCompassManager.CompassEventType;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.util.XaeroWaypointUtil;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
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
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Endermite;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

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

/**
 * Gerencia o evento Tempestade do End / Fenda do Vazio (/tempestadeend):
 * - Rasga literalmente uma ravina/fenda gigantesca no chao em formato de X (4 lados),
 *   com 200 blocos de comprimento em cada diagonal (-100..+100) e ~10 a 11 blocos de fundura,
 *   como se o End estivesse saindo de dentro do mundo.
 * - Jogadores podem colocar e quebrar blocos livremente na estrutura.
 * - No centro do X ergue-se o Altar com o Cristal da Fenda (500 HP).
 * - Por toda a extensao dos 4 bracos da rachadura nascem os mobs do End
 *   (Endermen da Fenda, Sentinelas Shulker e Parasitas Endermite).
 * - Restaura 100% do terreno original quando o evento termina.
 */
public class EndStormManager {

    public static final int EVENT_DURATION_SECONDS = 10 * 60; // 10 minutos
    public static final int CRYSTAL_MAX_HP = 500;
    public static final int POINTS_DESTROY_CRYSTAL = 70;
    public static final int POINTS_KILL_ENDERMAN = 3;
    public static final int POINTS_KILL_SHULKER = 5;
    public static final int POINTS_KILL_ENDERMITE = 2;

    // 200 blocos de comprimento (-100..+100) em cada diagonal do X (4 lados de 100 blocos) e ~10-11 blocos de fundura
    public static final int RAVINE_HALF_LENGTH = 100; // 201 blocos de ponta a ponta em cada eixo do X
    public static final int RAVINE_MAX_DEPTH = 11;
    public static final int MIN_SPAWN_RADIUS = 200;
    public static final int MAX_SPAWN_RADIUS = 1000;
    private static final int MAX_ACTIVE_GUARDIANS = 36;
    private static final long CRYSTAL_HIT_COOLDOWN_MS = 350L;

    private record ColumnSample(double sdf, double halfWidth, int depth, int refSurfaceY, int stepSeed) {}

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private final NamespacedKey guardianPointKey;
    private final NamespacedKey riftCrystalKey;
    private EventCompassManager compassManager;

    private boolean active = false;
    private int secondsRemaining = 0;
    private int crystalHp = CRYSTAL_MAX_HP;
    private int lastPulseThreshold = CRYSTAL_MAX_HP;

    private Location baseCenter;
    private Location crystalLocation;
    private UUID crystalEntityId;
    private UUID hologramId;
    private BossBar bossBar;
    private BukkitTask tickTask;

    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final List<Location> fissureSpawnPoints = new ArrayList<>();
    private final List<Location> shulkerSentryPoints = new ArrayList<>();
    private final List<Location> fissureParticlePoints = new ArrayList<>();
    private final Set<UUID> activeGuardians = new HashSet<>();
    private final Map<UUID, Long> lastCrystalHitByPlayer = new HashMap<>();
    private final Map<String, Integer> pointsEarnedInStormByTeam = new LinkedHashMap<>();

    public EndStormManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.guardianPointKey = new NamespacedKey(plugin, "endstorm_guardian_pts");
        this.riftCrystalKey = new NamespacedKey(plugin, "endstorm_rift_crystal");
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public void setCompassManager(EventCompassManager compassManager) {
        this.compassManager = compassManager;
    }

    public boolean isActive() {
        return active;
    }

    public int getSecondsRemaining() {
        return secondsRemaining;
    }

    public int getCrystalHp() {
        return crystalHp;
    }

    public Location getBaseCenter() {
        return baseCenter != null ? baseCenter.clone() : null;
    }

    /**
     * Salva o estado original de um bloco antes que um jogador coloque ou quebre blocos na area da Fenda,
     * permitindo que jogadores construam/quebrem livremente durante o evento e ainda restaurando o mapa no final.
     */
    public void recordOriginalBlockBeforePlayerEdit(Block block) {
        if (block != null) {
            recordOriginalBlockDataBeforePlayerEdit(block, block.getBlockData());
        }
    }

    public void recordOriginalBlockDataBeforePlayerEdit(Block block, BlockData originalData) {
        if (!active || block == null || originalData == null || baseCenter == null) {
            return;
        }
        if (!block.getWorld().equals(baseCenter.getWorld())) {
            return;
        }
        int dx = Math.abs(block.getX() - baseCenter.getBlockX());
        int dz = Math.abs(block.getZ() - baseCenter.getBlockZ());
        if (dx <= RAVINE_HALF_LENGTH + 20 && dz <= RAVINE_HALF_LENGTH + 20) {
            Location loc = block.getLocation();
            if (!originalBlocks.containsKey(loc)) {
                originalBlocks.put(loc, originalData.clone());
            }
        }
    }

    public boolean isRiftCrystal(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (crystalEntityId != null && crystalEntityId.equals(entity.getUniqueId())) {
            return true;
        }
        return entity.getPersistentDataContainer().has(riftCrystalKey, PersistentDataType.BYTE);
    }

    public boolean isRiftGuardian(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (activeGuardians.contains(entity.getUniqueId())) {
            return true;
        }
        return entity.getPersistentDataContainer().has(guardianPointKey, PersistentDataType.INTEGER);
    }

    public int getGuardianPoints(Entity entity) {
        if (entity == null) {
            return 0;
        }
        Integer pts = entity.getPersistentDataContainer().get(guardianPointKey, PersistentDataType.INTEGER);
        return pts != null ? pts : 0;
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        stopStorm(false);
    }

    public Location startRandomStorm(World world) {
        Location spawn = world.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        for (int attempt = 0; attempt < 40; attempt++) {
            double angle = rng.nextDouble(0, Math.PI * 2);
            double dist = rng.nextDouble(MIN_SPAWN_RADIUS, MAX_SPAWN_RADIUS);
            int x = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
            int z = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }

            Block highest = world.getHighestBlockAt(x, z);
            Material surface = highest.getType();
            if (surface == Material.WATER || surface == Material.LAVA || surface == Material.KELP_PLANT) {
                continue;
            }
            Location candidate = highest.getLocation();
            double ravineAngle = rng.nextDouble(0, Math.PI);
            startStormAt(candidate, ravineAngle);
            return candidate;
        }

        for (int attempt = 0; attempt < 4; attempt++) {
            double angle = rng.nextDouble(0, Math.PI * 2);
            double dist = rng.nextDouble(MIN_SPAWN_RADIUS, 300);
            int x = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
            int z = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);

            Block highest = world.getHighestBlockAt(x, z);
            Material surface = highest.getType();
            if (surface == Material.WATER || surface == Material.LAVA || surface == Material.KELP_PLANT) {
                continue;
            }
            Location candidate = highest.getLocation();
            double ravineAngle = rng.nextDouble(0, Math.PI);
            startStormAt(candidate, ravineAngle);
            return candidate;
        }

        int fallbackX = spawn.getBlockX() + 260;
        int fallbackZ = spawn.getBlockZ() + 260;
        Block highest = world.getHighestBlockAt(fallbackX, fallbackZ);
        Location fallback = highest.getLocation();
        startStormAt(fallback, 0.45);
        return fallback;
    }

    public void startStormAt(Location centerLocation, double axisAngleRadians) {
        if (active) {
            stopStorm(false);
        }

        this.baseCenter = centerLocation.toBlockLocation();
        this.active = true;
        this.secondsRemaining = EVENT_DURATION_SECONDS;
        this.crystalHp = CRYSTAL_MAX_HP;
        this.lastPulseThreshold = CRYSTAL_MAX_HP;
        this.pointsEarnedInStormByTeam.clear();
        this.lastCrystalHitByPlayer.clear();

        buildGiantEndRavineX(axisAngleRadians);
        spawnRiftCrystalAndHologram();
        spawnGuaranteedShulkers(8);
        spawnGuardianWave(18);

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.PURPLE,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.showBossBar(this.bossBar);
        }

        updateCompasses();
        broadcastStormStart();
    }

    /**
     * Escava uma ravina gigantesca em formato de X (4 bracos de 100 blocos = 200 blocos de ponta a ponta
     * em cada diagonal, com ~10-11 blocos de fundura), onde as duas fendas de 200 blocos se cruzam no centro.
     */
    private void buildGiantEndRavineX(double baseAngleRad) {
        originalBlocks.clear();
        fissureSpawnPoints.clear();
        shulkerSentryPoints.clear();
        fissureParticlePoints.clear();

        World world = baseCenter.getWorld();
        if (world == null) {
            return;
        }

        int cx = baseCenter.getBlockX();
        int baseCy = findGroundSurfaceY(world, cx, baseCenter.getBlockY(), baseCenter.getBlockZ());
        int cz = baseCenter.getBlockZ();
        this.baseCenter = new Location(world, cx, baseCy, cz);

        // Duas diagonais de 200 blocos (-100..+100) formando um X de 4 lados (+/- 42 graus em relacao ao eixo)
        double[] armAngles = new double[]{
                baseAngleRad + Math.toRadians(42.0),
                baseAngleRad - Math.toRadians(42.0)
        };

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Map<Long, ColumnSample> columnMap = new HashMap<>(24576);

        int steps = RAVINE_HALF_LENGTH * 2 + 1; // 201 passos (-100..+100) por diagonal

        for (int arm = 0; arm < armAngles.length; arm++) {
            double angle = armAngles[arm];
            double dirX = Math.cos(angle);
            double dirZ = Math.sin(angle);
            double perpX = -dirZ;
            double perpZ = dirX;
            double phaseShift = arm * 1.1;

            for (int t = -RAVINE_HALF_LENGTH; t <= RAVINE_HALF_LENGTH; t++) {
                double norm = Math.abs(t) / (double) RAVINE_HALF_LENGTH; // 0.0 no centro, 1.0 nas pontas (100 blocos)

                // Sinuosidade organica de ravina que zera em t = 0 para os 4 bracos se cruzarem exatamente em (cx, cz)
                double centerPinch = Math.min(1.0, Math.abs(t) / 10.0);
                double sway = (Math.sin(t * 0.08 + phaseShift) * 4.5 + Math.sin(t * 0.23 - phaseShift) * 1.6) * centerPinch;
                double sx = cx + t * dirX + sway * perpX;
                double sz = cz + t * dirZ + sway * perpZ;

                int blockSx = (int) Math.round(sx);
                int blockSz = (int) Math.round(sz);
                ensureChunkLoaded(world, blockSx >> 4, blockSz >> 4);

                double shapeProfile = Math.pow(Math.max(0.0, 1.0 - norm * norm), 0.65);
                double jaggedNoise = Math.sin(t * 0.65 + phaseShift) * 0.8 + Math.cos(t * 1.25) * 0.45;
                double hw = Math.max(1.15, 1.1 + 6.4 * shapeProfile + jaggedNoise * (1.0 - 0.5 * norm));
                if (Math.abs(t) <= 7) {
                    hw = Math.max(hw, 7.2); // Cruzamento central do X para o Cristal da Fenda
                }

                int depth = (int) Math.round(3.0 + (RAVINE_MAX_DEPTH - 3.0) * Math.pow(Math.max(0.0, 1.0 - Math.pow(norm, 2.5)), 0.55));
                if (Math.abs(t) <= 75) {
                    depth = Math.max(10, depth);
                }

                int sliceSurfY = findGroundSurfaceY(world, blockSx, baseCy, blockSz);
                sliceSurfY = Math.max(baseCy - 6, Math.min(baseCy + 6, sliceSurfY));

                double outerRadius = hw + 4.2;
                int minWx = (int) Math.floor(sx - outerRadius);
                int maxWx = (int) Math.ceil(sx + outerRadius);
                int minWz = (int) Math.floor(sz - outerRadius);
                int maxWz = (int) Math.ceil(sz + outerRadius);
                int stepSeed = (t + RAVINE_HALF_LENGTH) + arm * 313;

                for (int wx = minWx; wx <= maxWx; wx++) {
                    for (int wz = minWz; wz <= maxWz; wz++) {
                        double dist = Math.hypot(wx - sx, wz - sz);
                        if (dist > outerRadius) {
                            continue;
                        }
                        // SDF: negativo dentro da fenda, positivo na borda externa.
                        // Usar o menor SDF une perfeitamente as duas ravinas de 200 blocos no cruzamento em X!
                        double sdf = dist - hw;
                        long key = packXZ(wx, wz);
                        ColumnSample prev = columnMap.get(key);
                        if (prev == null || sdf < prev.sdf()) {
                            columnMap.put(key, new ColumnSample(sdf, hw, depth, sliceSurfY, stepSeed));
                        }
                    }
                }

                // Registra pontos de spawn e particulas ao longo de todos os 4 bracos do X
                if (t >= -RAVINE_HALF_LENGTH + 4 && t <= RAVINE_HALF_LENGTH - 4 && t % 5 == 0) {
                    fissureParticlePoints.add(new Location(world, blockSx + 0.5, sliceSurfY - depth + 1.5, blockSz + 0.5));
                }
            }
        }

        // Escava e decora todas as colunas das 2 diagonais de 200 blocos do X
        for (Map.Entry<Long, ColumnSample> entry : columnMap.entrySet()) {
            long packed = entry.getKey();
            int wx = unpackX(packed);
            int wz = unpackZ(packed);
            ColumnSample sample = entry.getValue();

            ensureChunkLoaded(world, wx >> 4, wz >> 4);

            double topHalfWidth = sample.halfWidth();
            double distFromSpine = topHalfWidth + sample.sdf();
            int maxDepthHere = sample.depth();
            int surfY = findGroundSurfaceY(world, wx, sample.refSurfaceY(), wz);
            surfY = Math.max(sample.refSurfaceY() - 3, Math.min(sample.refSurfaceY() + 4, surfY));

            if (sample.sdf() <= 0.0) {
                // Dentro da boca da ravina em X
                for (int y = surfY + 1; y <= surfY + 8; y++) {
                    Block above = world.getBlockAt(wx, y, wz);
                    if (!above.getType().isAir()) {
                        setRavineBlock(world, wx, y, wz, Material.AIR);
                    }
                }

                for (int d = 0; d <= maxDepthHere; d++) {
                    int y = surfY - d;
                    double depthRatio = d / (double) Math.max(1, maxDepthHere);
                    double ledgeWave = Math.sin(d * 1.15 + sample.stepSeed() * 0.4) * 0.55;
                    double widthAtDepth = topHalfWidth * (1.0 - 0.34 * depthRatio) + ledgeWave;

                    if (d < maxDepthHere && distFromSpine <= widthAtDepth - 1.15) {
                        setRavineBlock(world, wx, y, wz, Material.AIR);
                    } else if (d == maxDepthHere || distFromSpine <= widthAtDepth) {
                        boolean isBottomFloor = (d >= maxDepthHere - 1) || (distFromSpine <= 1.45 && d >= maxDepthHere - 2);
                        if (isBottomFloor) {
                            if (distFromSpine <= 1.35) {
                                setRavineBlock(world, wx, y - 1, wz,
                                        rng.nextDouble() < 0.7 ? Material.SEA_LANTERN : Material.CRYING_OBSIDIAN);
                                setRavineBlock(world, wx, y, wz,
                                        rng.nextBoolean() ? Material.PURPLE_STAINED_GLASS : Material.MAGENTA_STAINED_GLASS);
                            } else {
                                setRavineBlock(world, wx, y, wz, pickEndRavineMaterial(rng, true));
                                setRavineBlock(world, wx, y - 1, wz, Material.OBSIDIAN);
                            }
                        } else {
                            Material wallMat = pickEndRavineMaterial(rng, false);
                            setRavineBlock(world, wx, y, wz, wallMat);

                            if (d >= 2 && d <= maxDepthHere - 2 && rng.nextDouble() < 0.045) {
                                Block inward = world.getBlockAt(wx, y + 1, wz);
                                if (inward.getType().isAir()) {
                                    setRavineBlock(world, wx, y + 1, wz, Material.END_ROD);
                                }
                            }
                        }
                    } else if (distFromSpine <= widthAtDepth + 1.15) {
                        setRavineBlock(world, wx, y, wz, pickEndRavineMaterial(rng, false));
                    }
                }
            } else {
                // Borda externa / labio da fenda em X (End transbordando para fora)
                double rimDist = sample.sdf();
                double corruptionChance = Math.max(0.0, 1.0 - (rimDist / 4.0));
                if (rng.nextDouble() < corruptionChance * 0.85) {
                    Material rimMat = pickEndRavineMaterial(rng, false);
                    setRavineBlock(world, wx, surfY, wz, rimMat);
                    if (rimDist <= 1.6) {
                        setRavineBlock(world, wx, surfY - 1, wz, Material.END_STONE);
                    }

                    if (rimDist <= 1.8 && rng.nextDouble() < 0.08) {
                        int spikeHeight = rng.nextInt(2, 5);
                        for (int sh = 1; sh <= spikeHeight; sh++) {
                            Material spikeMat = (sh == spikeHeight)
                                    ? Material.END_ROD
                                    : (rng.nextBoolean() ? Material.OBSIDIAN : Material.CRYING_OBSIDIAN);
                            setRavineBlock(world, wx, surfY + sh, wz, spikeMat);
                        }
                    }
                }
            }
        }

        // Constroi o Altar/Monolito central no cruzamento do X (em cx, cz) para o Cristal da Fenda
        int floorY = baseCy - RAVINE_MAX_DEPTH;
        int pedestalTopY = baseCy - 3;

        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                double dSq = dx * dx + dz * dz;
                if (dSq <= 5.0) {
                    for (int y = floorY; y <= pedestalTopY - 1; y++) {
                        Material pillarMat = (Math.abs(dx) <= 1 && Math.abs(dz) <= 1)
                                ? ((y % 2 == 0) ? Material.OBSIDIAN : Material.PURPUR_PILLAR)
                                : Material.END_STONE_BRICKS;
                        setRavineBlock(world, cx + dx, y, cz + dz, pillarMat);
                    }
                }
            }
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                setRavineBlock(world, cx + dx, pedestalTopY, cz + dz, Material.PURPUR_BLOCK);
                for (int clearY = pedestalTopY + 1; clearY <= baseCy + 5; clearY++) {
                    setRavineBlock(world, cx + dx, clearY, cz + dz, Material.AIR);
                }
            }
        }
        setRavineBlock(world, cx, pedestalTopY, cz, Material.CRYING_OBSIDIAN);
        setRavineBlock(world, cx - 1, pedestalTopY + 1, cz - 1, Material.END_ROD);
        setRavineBlock(world, cx + 1, pedestalTopY + 1, cz - 1, Material.END_ROD);
        setRavineBlock(world, cx - 1, pedestalTopY + 1, cz + 1, Material.END_ROD);
        setRavineBlock(world, cx + 1, pedestalTopY + 1, cz + 1, Material.END_ROD);

        this.crystalLocation = new Location(world, cx + 0.5, pedestalTopY + 1.0, cz + 0.5);

        // Constroi 4 pedestais de Purpur na cratera central do X + 8 pedestais ao longo dos 4 bracos para Sentinelas Shulker
        int[][] centralShulkerOffsets = {{-6, -6}, {6, -6}, {-6, 6}, {6, 6}};
        for (int[] off : centralShulkerOffsets) {
            int px = cx + off[0];
            int pz = cz + off[1];
            int py = baseCy - 4;
            setRavineBlock(world, px, py - 1, pz, Material.OBSIDIAN);
            setRavineBlock(world, px, py, pz, Material.PURPUR_BLOCK);
            setRavineBlock(world, px, py + 1, pz, Material.AIR);
            setRavineBlock(world, px, py + 2, pz, Material.AIR);
            shulkerSentryPoints.add(new Location(world, px + 0.5, py + 1.0, pz + 0.5));
        }

        // Coleta pontos seguros de spawn de mobs ao longo de todos os 4 bracos do X (no fundo e nas bordas)
        for (int arm = 0; arm < armAngles.length; arm++) {
            double angle = armAngles[arm];
            double dirX = Math.cos(angle);
            double dirZ = Math.sin(angle);
            double perpX = -dirZ;
            double perpZ = dirX;
            double phaseShift = arm * 1.1;

            // Pedestais de Shulker garantidos ao longo de cada braco do X (em +-20 e +-45 blocos do centro)
            for (int st : new int[]{-45, -20, 20, 45}) {
                double centerPinch = Math.min(1.0, Math.abs(st) / 10.0);
                double sway = (Math.sin(st * 0.08 + phaseShift) * 4.5 + Math.sin(st * 0.23 - phaseShift) * 1.6) * centerPinch;
                int px = (int) Math.round(cx + st * dirX + sway * perpX);
                int pz = (int) Math.round(cz + st * dirZ + sway * perpZ);
                ensureChunkLoaded(world, px >> 4, pz >> 4);
                int py = baseCy - RAVINE_MAX_DEPTH + 3;
                setRavineBlock(world, px, py - 1, pz, Material.OBSIDIAN);
                setRavineBlock(world, px, py, pz, Material.PURPUR_BLOCK);
                setRavineBlock(world, px, py + 1, pz, Material.AIR);
                setRavineBlock(world, px, py + 2, pz, Material.AIR);
                shulkerSentryPoints.add(new Location(world, px + 0.5, py + 1.0, pz + 0.5));
            }

            for (int t = -RAVINE_HALF_LENGTH + 5; t <= RAVINE_HALF_LENGTH - 5; t += 5) {
                double norm = Math.abs(t) / (double) RAVINE_HALF_LENGTH;
                double centerPinch = Math.min(1.0, Math.abs(t) / 10.0);
                double sway = (Math.sin(t * 0.08 + phaseShift) * 4.5 + Math.sin(t * 0.23 - phaseShift) * 1.6) * centerPinch;
                int sx = (int) Math.round(cx + t * dirX + sway * perpX);
                int sz = (int) Math.round(cz + t * dirZ + sway * perpZ);

                double shapeProfile = Math.pow(Math.max(0.0, 1.0 - norm * norm), 0.65);
                double hw = Math.max(1.2, 1.1 + 6.4 * shapeProfile);

                if (Math.abs(t) >= 5) {
                    Location bottomSpawn = findSafeMobFloor(world, sx, baseCy - RAVINE_MAX_DEPTH + 1, sz, baseCy);
                    if (bottomSpawn != null) {
                        fissureSpawnPoints.add(bottomSpawn);
                    }
                }

                int leftX = (int) Math.round(sx + perpX * (hw + 1.0));
                int leftZ = (int) Math.round(sz + perpZ * (hw + 1.0));
                Location leftRimSpawn = findSafeMobFloor(world, leftX, baseCy, leftZ, baseCy + 5);
                if (leftRimSpawn != null) {
                    fissureSpawnPoints.add(leftRimSpawn);
                }

                int rightX = (int) Math.round(sx - perpX * (hw + 1.0));
                int rightZ = (int) Math.round(sz - perpZ * (hw + 1.0));
                Location rightRimSpawn = findSafeMobFloor(world, rightX, baseCy, rightZ, baseCy + 5);
                if (rightRimSpawn != null) {
                    fissureSpawnPoints.add(rightRimSpawn);
                }
            }
        }
    }

    private static long packXZ(int x, int z) {
        return (((long) x) << 32) | (z & 0xffffffffL);
    }

    private static int unpackX(long packed) {
        return (int) (packed >> 32);
    }

    private static int unpackZ(long packed) {
        return (int) packed;
    }

    private void ensureChunkLoaded(World world, int chunkX, int chunkZ) {
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            world.getChunkAt(chunkX, chunkZ).load();
        }
    }

    private Material pickEndRavineMaterial(ThreadLocalRandom rng, boolean isFloor) {
        double r = rng.nextDouble();
        if (isFloor) {
            if (r < 0.35) return Material.END_STONE;
            if (r < 0.58) return Material.OBSIDIAN;
            if (r < 0.78) return Material.CRYING_OBSIDIAN;
            if (r < 0.92) return Material.END_STONE_BRICKS;
            return Material.PURPUR_BLOCK;
        } else {
            if (r < 0.42) return Material.END_STONE;
            if (r < 0.65) return Material.END_STONE_BRICKS;
            if (r < 0.84) return Material.OBSIDIAN;
            if (r < 0.95) return Material.CRYING_OBSIDIAN;
            return Material.PURPUR_PILLAR;
        }
    }

    private int findGroundSurfaceY(World world, int x, int referenceY, int z) {
        int highest = world.getHighestBlockYAt(x, z);
        int y = Math.min(world.getMaxHeight() - 3, Math.max(highest, referenceY + 12));
        int minSearch = Math.max(world.getMinHeight() + 15, referenceY - 18);
        while (y > minSearch) {
            Material mat = world.getBlockAt(x, y, z).getType();
            String name = mat.name();
            if (mat.isSolid()
                    && !name.endsWith("_LEAVES")
                    && !name.endsWith("_LOG")
                    && !name.endsWith("_WOOD")
                    && mat != Material.BAMBOO
                    && mat != Material.MANGROVE_ROOTS
                    && mat != Material.VINE) {
                return y;
            }
            y--;
        }
        return referenceY;
    }

    private Location findSafeMobFloor(World world, int x, int startY, int z, int maxY) {
        int minY = Math.max(world.getMinHeight() + 2, startY - 4);
        int topY = Math.min(world.getMaxHeight() - 3, maxY + 3);
        for (int y = startY; y <= topY; y++) {
            if (isSafeSpawnColumn(world, x, y, z)) {
                return new Location(world, x + 0.5, y, z + 0.5);
            }
        }
        for (int y = startY - 1; y >= minY; y--) {
            if (isSafeSpawnColumn(world, x, y, z)) {
                return new Location(world, x + 0.5, y, z + 0.5);
            }
        }
        return null;
    }

    private boolean isSafeSpawnColumn(World world, int x, int feetY, int z) {
        Block below = world.getBlockAt(x, feetY - 1, z);
        Block feet = world.getBlockAt(x, feetY, z);
        Block head = world.getBlockAt(x, feetY + 1, z);
        Block aboveHead = world.getBlockAt(x, feetY + 2, z);
        return below.getType().isSolid()
                && !feet.getType().isSolid()
                && !head.getType().isSolid()
                && !aboveHead.getType().isSolid();
    }

    private void setRavineBlock(World world, int x, int y, int z, Material material) {
        if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 1) {
            return;
        }
        Block block = world.getBlockAt(x, y, z);
        Location loc = block.getLocation();
        if (!originalBlocks.containsKey(loc)) {
            if (block.getType() == material) {
                return;
            }
            originalBlocks.put(loc, block.getBlockData().clone());
        }
        block.setType(material, false);
    }

    private void spawnRiftCrystalAndHologram() {
        removeCrystalAndHologram();
        World world = crystalLocation.getWorld();
        if (world == null) {
            return;
        }
        ensureChunkLoaded(world, crystalLocation.getBlockX() >> 4, crystalLocation.getBlockZ() >> 4);

        EnderCrystal crystal = world.spawn(crystalLocation, EnderCrystal.class, ec -> {
            ec.setShowingBottom(true);
            ec.setBeamTarget(crystalLocation.clone().add(0, 35, 0));
            ec.setPersistent(false);
            ec.getPersistentDataContainer().set(riftCrystalKey, PersistentDataType.BYTE, (byte) 1);
        });
        this.crystalEntityId = crystal.getUniqueId();

        Location holoLoc = crystalLocation.clone().add(0, 2.5, 0);
        TextDisplay display = world.spawn(holoLoc, TextDisplay.class, td -> {
            td.text(buildHologramText());
            td.setBillboard(Display.Billboard.CENTER);
            td.setSeeThrough(true);
            td.setShadowed(true);
            td.setPersistent(false);
        });
        this.hologramId = display.getUniqueId();
    }

    private Component buildHologramText() {
        return Component.text("🌌 FENDA DA TEMPESTADE DO END 🌌", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.newline())
                .append(Component.text("Cristal da Fenda: ", NamedTextColor.GRAY))
                .append(Component.text(crystalHp + " / " + CRYSTAL_MAX_HP + " HP", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD))
                .append(Component.text(" (+" + POINTS_DESTROY_CRYSTAL + " pts)", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.newline())
                .append(Component.text("Abater Guardiões na Fenda: ", NamedTextColor.YELLOW))
                .append(Component.text("+2 a +5 pts + Ender Pearls & Shulker Shells", NamedTextColor.AQUA));
    }

    private void updateHologramAndBossBar() {
        if (hologramId != null) {
            Entity entity = Bukkit.getEntity(hologramId);
            if (entity instanceof TextDisplay td) {
                td.text(buildHologramText());
            }
        }
        if (bossBar != null) {
            bossBar.name(buildBossBarTitle());
            float hpFraction = Math.max(0.0f, Math.min(1.0f, (float) crystalHp / (float) CRYSTAL_MAX_HP));
            bossBar.progress(hpFraction);
        }
    }

    private Component buildBossBarTitle() {
        return Component.text("🌌 TEMPESTADE DO END ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.text("⏱ " + formatTime(secondsRemaining), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" | Cristal: ", NamedTextColor.GRAY))
                .append(Component.text(crystalHp + "/" + CRYSTAL_MAX_HP + " HP", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
    }

    private void removeCrystalAndHologram() {
        if (crystalEntityId != null) {
            Entity e = Bukkit.getEntity(crystalEntityId);
            if (e != null) {
                e.remove();
            }
            crystalEntityId = null;
        }
        if (hologramId != null) {
            Entity e = Bukkit.getEntity(hologramId);
            if (e != null) {
                e.remove();
            }
            hologramId = null;
        }
    }

    private void removeAllGuardians() {
        for (UUID id : new ArrayList<>(activeGuardians)) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
        activeGuardians.clear();
    }

    private boolean isChunkEntitiesReady(World w, int blockX, int blockZ) {
        if (w == null) return false;
        int cx = blockX >> 4;
        int cz = blockZ >> 4;
        return w.isChunkLoaded(cx, cz) && w.getChunkAt(cx, cz).isEntitiesLoaded();
    }

    public void cleanupOrphansInChunk(org.bukkit.Chunk chunk) {
        if (chunk == null) return;
        for (Entity e : chunk.getEntities()) {
            if (isRiftGuardian(e) || isRiftCrystal(e)) {
                if (!active) {
                    e.remove();
                }
            }
        }
    }

    private void tick() {
        if (!active || baseCenter == null) {
            return;
        }

        secondsRemaining--;

        World world = baseCenter.getWorld();
        if (world != null && isChunkEntitiesReady(world, baseCenter.getBlockX(), baseCenter.getBlockZ())) {
            activeGuardians.removeIf(id -> {
                Entity e = Bukkit.getEntity(id);
                return e == null || !e.isValid() || e.isDead();
            });

            Entity crystal = crystalEntityId != null ? Bukkit.getEntity(crystalEntityId) : null;
            if ((crystal == null || !crystal.isValid()) && crystalHp > 0) {
                spawnRiftCrystalAndHologram();
            }

            world.spawnParticle(Particle.PORTAL, crystalLocation.clone().add(0, 0.5, 0), 35, 2.2, 1.5, 2.2, 0.3);
            world.spawnParticle(Particle.WITCH, crystalLocation.clone().add(0, 0.4, 0), 12, 1.6, 0.8, 1.6, 0.02);

            if (!fissureParticlePoints.isEmpty()) {
                ThreadLocalRandom rng = ThreadLocalRandom.current();
                int samples = Math.min(12, fissureParticlePoints.size());
                for (int i = 0; i < samples; i++) {
                    Location pLoc = fissureParticlePoints.get(rng.nextInt(fissureParticlePoints.size()));
                    if (world.isChunkLoaded(pLoc.getBlockX() >> 4, pLoc.getBlockZ() >> 4)) {
                        world.spawnParticle(Particle.PORTAL, pLoc, 10, 1.8, 2.5, 1.8, 0.25);
                        world.spawnParticle(Particle.END_ROD, pLoc.getX(), pLoc.getY() + 2.0, pLoc.getZ(), 2, 1.4, 2.2, 1.4, 0.02);
                    }
                }
            }

            if (secondsRemaining % 15 == 0 && activeGuardians.size() < MAX_ACTIVE_GUARDIANS) {
                int liveNearby = 0;
                for (Entity ent : world.getNearbyEntities(baseCenter, 125.0, 64.0, 125.0)) {
                    if (isRiftGuardian(ent) && ent.isValid() && !ent.isDead()) {
                        activeGuardians.add(ent.getUniqueId());
                        liveNearby++;
                    }
                }
                if (liveNearby < MAX_ACTIVE_GUARDIANS) {
                    int toSpawn = Math.min(9, MAX_ACTIVE_GUARDIANS - liveNearby);
                    spawnGuardianWave(toSpawn);
                }
            }
        }

        if (secondsRemaining % 5 == 0) {
            updateCompasses();
        }
        updateHologramAndBossBar();

        if (secondsRemaining == 300 || secondsRemaining == 120 || secondsRemaining == 60) {
            int mins = secondsRemaining / 60;
            Bukkit.broadcast(Component.text("🌌 [TEMPESTADE DO END] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                    .append(Component.text("A Fenda em " + formatCoords(baseCenter) + " se fechará em " + mins + (mins == 1 ? " minuto!" : " minutos!"), NamedTextColor.YELLOW))
                    .append(Component.text(" (Cristal: " + crystalHp + "/" + CRYSTAL_MAX_HP + " HP)", NamedTextColor.GRAY)));
        }

        if (secondsRemaining <= 0) {
            Bukkit.broadcast(Component.empty());
            Bukkit.broadcast(Component.text("🌌 A Fenda da Tempestade do End se fechou! O Cristal da Fenda resistiu com " + crystalHp + " HP.", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
            broadcastStormSummary();
            Bukkit.broadcast(Component.empty());
            stopStorm(true);
        }
    }

    /**
     * Spawna Sentinelas Shulker garantidos nos pedestais de Purpur da cratera central e dos 4 bracos do X.
     */
    private void spawnGuaranteedShulkers(int count) {
        if (!active || baseCenter == null || shulkerSentryPoints.isEmpty()) {
            return;
        }
        int limit = Math.min(count, shulkerSentryPoints.size());
        for (int i = 0; i < limit; i++) {
            if (activeGuardians.size() >= MAX_ACTIVE_GUARDIANS) {
                break;
            }
            spawnShulkerAt(shulkerSentryPoints.get(i));
        }
    }

    private Shulker spawnShulkerAt(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return null;
        }
        ensureChunkLoaded(world, loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
        // Garante bloco solido opaco logo abaixo para o Shulker se fixar perfeitamente
        Block below = world.getBlockAt(loc.getBlockX(), loc.getBlockY() - 1, loc.getBlockZ());
        if (!below.getType().isOccluding()) {
            setRavineBlock(world, loc.getBlockX(), loc.getBlockY() - 1, loc.getBlockZ(), Material.PURPUR_BLOCK);
        }
        Location snapped = new Location(world, loc.getBlockX() + 0.5, loc.getBlockY(), loc.getBlockZ() + 0.5);
        Shulker shulker = world.spawn(snapped, Shulker.class, sh -> {
            sh.customName(Component.text("Sentinela Shulker ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                    .append(Component.text("[+" + POINTS_KILL_SHULKER + " pts]", NamedTextColor.GOLD)));
            sh.setCustomNameVisible(true);
            sh.setColor(DyeColor.PURPLE);
            sh.setAttachedFace(BlockFace.DOWN);
            sh.setRemoveWhenFarAway(false);
            sh.setPersistent(false);
            sh.getPersistentDataContainer().set(guardianPointKey, PersistentDataType.INTEGER, POINTS_KILL_SHULKER);
        });
        activeGuardians.add(shulker.getUniqueId());
        world.spawnParticle(Particle.PORTAL, snapped.clone().add(0, 0.8, 0), 20, 0.35, 0.5, 0.35, 0.2);
        return shulker;
    }

    /**
     * Spawna mobs do End espalhados pelos 4 bracos da fenda em X de 200 blocos.
     */
    public void spawnGuardianWave(int count) {
        if (!active || baseCenter == null || count <= 0) {
            return;
        }
        World world = baseCenter.getWorld();
        if (world == null) {
            return;
        }

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            if (activeGuardians.size() >= MAX_ACTIVE_GUARDIANS) {
                break;
            }

            Location spawnLoc;
            if (!fissureSpawnPoints.isEmpty()) {
                spawnLoc = fissureSpawnPoints.get(rng.nextInt(fissureSpawnPoints.size())).clone();
            } else {
                spawnLoc = baseCenter.clone().add(rng.nextDouble(-15, 15), 1.0, rng.nextDouble(-15, 15));
            }

            if (!isChunkEntitiesReady(world, spawnLoc.getBlockX(), spawnLoc.getBlockZ())) {
                continue;
            }

            double roll = rng.nextDouble();
            LivingEntity mob;
            if (roll < 0.55) {
                mob = world.spawn(spawnLoc, Enderman.class, em -> {
                    em.customName(Component.text("Guardião da Fenda ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                            .append(Component.text("[+" + POINTS_KILL_ENDERMAN + " pts]", NamedTextColor.LIGHT_PURPLE)));
                    em.setCustomNameVisible(true);
                    em.setRemoveWhenFarAway(false);
                    em.setPersistent(false);
                    AttributeInstance maxHealth = em.getAttribute(Attribute.MAX_HEALTH);
                    if (maxHealth != null) {
                        maxHealth.setBaseValue(45.0);
                        em.setHealth(45.0);
                    }
                    em.getPersistentDataContainer().set(guardianPointKey, PersistentDataType.INTEGER, POINTS_KILL_ENDERMAN);
                });
                activeGuardians.add(mob.getUniqueId());
                world.spawnParticle(Particle.PORTAL, spawnLoc.clone().add(0, 1, 0), 25, 0.4, 0.8, 0.4, 0.2);
            } else if (roll < 0.82) {
                Location shulkerLoc = !shulkerSentryPoints.isEmpty()
                        ? shulkerSentryPoints.get(rng.nextInt(shulkerSentryPoints.size()))
                        : spawnLoc;
                spawnShulkerAt(shulkerLoc);
            } else {
                mob = world.spawn(spawnLoc, Endermite.class, mite -> {
                    mite.customName(Component.text("Parasita do Vazio ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD)
                            .append(Component.text("[+" + POINTS_KILL_ENDERMITE + " pts]", NamedTextColor.LIGHT_PURPLE)));
                    mite.setCustomNameVisible(true);
                    mite.setRemoveWhenFarAway(false);
                    mite.setPersistent(false);
                    AttributeInstance maxHealth = mite.getAttribute(Attribute.MAX_HEALTH);
                    if (maxHealth != null) {
                        maxHealth.setBaseValue(16.0);
                        mite.setHealth(16.0);
                    }
                    mite.getPersistentDataContainer().set(guardianPointKey, PersistentDataType.INTEGER, POINTS_KILL_ENDERMITE);
                });
                activeGuardians.add(mob.getUniqueId());
                world.spawnParticle(Particle.PORTAL, spawnLoc.clone().add(0, 1, 0), 25, 0.4, 0.8, 0.4, 0.2);
            }
        }
        world.playSound(baseCenter, Sound.ENTITY_ENDERMAN_TELEPORT, 1.4f, 0.7f);
    }

    public void handleCrystalHit(Player attacker, double rawDamage) {
        if (!active || attacker == null || crystalHp <= 0) {
            return;
        }
        if (attacker.getGameMode() == GameMode.SPECTATOR) {
            return;
        }

        Team team = teamManager.getPlayerTeam(attacker.getUniqueId());
        if (team == null) {
            attacker.sendActionBar(Component.text("🌌 Você precisa estar em um time (/team) para atacar o Cristal da Fenda!", NamedTextColor.RED));
            return;
        }

        long now = System.currentTimeMillis();
        Long lastHit = lastCrystalHitByPlayer.get(attacker.getUniqueId());
        if (lastHit != null && (now - lastHit) < CRYSTAL_HIT_COOLDOWN_MS) {
            return;
        }
        lastCrystalHitByPlayer.put(attacker.getUniqueId(), now);

        int dmg = Math.max(4, Math.min(12, (int) Math.round(rawDamage)));
        crystalHp = Math.max(0, crystalHp - dmg);

        World world = crystalLocation.getWorld();
        if (world != null) {
            world.playSound(crystalLocation, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.2f, 0.8f);
            world.spawnParticle(Particle.WITCH, crystalLocation, 18, 0.4, 0.4, 0.4, 0.05);
        }

        attacker.sendActionBar(Component.text("🌌 Cristal da Fenda: ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.text(crystalHp + "/" + CRYSTAL_MAX_HP + " HP ", NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text("(-" + dmg + " HP)", NamedTextColor.RED)));

        updateHologramAndBossBar();

        if (crystalHp > 0 && crystalHp <= lastPulseThreshold - 100) {
            lastPulseThreshold = (crystalHp / 100) * 100;
            triggerVoidPulse();
        }

        if (crystalHp <= 0) {
            handleCrystalDestroyed(attacker, team);
        }
    }

    private void triggerVoidPulse() {
        if (crystalLocation == null || crystalLocation.getWorld() == null) {
            return;
        }
        World world = crystalLocation.getWorld();
        world.playSound(crystalLocation, Sound.ENTITY_ENDERMAN_SCREAM, 1.5f, 0.6f);
        world.playSound(crystalLocation, Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 1.3f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, crystalLocation, 1, 0, 0, 0, 0);
        world.spawnParticle(Particle.WITCH, crystalLocation, 60, 2.5, 1.0, 2.5, 0.08);

        for (Player p : world.getPlayers()) {
            if (p.getLocation().distanceSquared(crystalLocation) <= 121.0) {
                Vector push = p.getLocation().toVector().subtract(crystalLocation.toVector());
                if (push.lengthSquared() < 0.01) {
                    push = new Vector(0.5, 0.4, 0.5);
                } else {
                    push.normalize().multiply(0.95).setY(0.45);
                }
                p.setVelocity(push);
            }
        }

        spawnGuardianWave(10);
        Bukkit.broadcast(Component.text("🌌 [TEMPESTADE DO END] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.text("O Cristal da Fenda liberou um Pulso do Vazio e novos Guardiões emergiram da fenda em X! (" + crystalHp + "/" + CRYSTAL_MAX_HP + " HP)", NamedTextColor.YELLOW)));
    }

    private void handleCrystalDestroyed(Player destroyer, Team team) {
        World world = crystalLocation.getWorld();
        if (world != null) {
            world.playSound(crystalLocation, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.5f, 0.9f);
            world.playSound(crystalLocation, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.1f);
            world.spawnParticle(Particle.EXPLOSION_EMITTER, crystalLocation, 2, 0.4, 0.4, 0.4, 0.0);
            world.spawnParticle(Particle.WITCH, crystalLocation, 120, 3.0, 1.5, 3.0, 0.1);

            Location dropLoc = baseCenter.clone().add(0.5, 1.5, 0.5);
            world.dropItemNaturally(dropLoc, new ItemStack(Material.ENDER_PEARL, 12));
            world.dropItemNaturally(dropLoc, new ItemStack(Material.SHULKER_SHELL, 4));
            world.dropItemNaturally(dropLoc, new ItemStack(Material.GOLDEN_APPLE, 4));
            world.dropItemNaturally(dropLoc, new ItemStack(Material.DIAMOND, 24));
            world.dropItemNaturally(dropLoc, new ItemStack(Material.DRAGON_BREATH, 3));
            world.dropItemNaturally(dropLoc, new ItemStack(Material.EXPERIENCE_BOTTLE, 16));
        }

        recordStormTeamPoints(team, POINTS_DESTROY_CRYSTAL);
        teamManager.awardTeamPoints(
                team,
                POINTS_DESTROY_CRYSTAL,
                "Destruiu o Cristal da Fenda na Tempestade do End (" + destroyer.getName() + ")!"
        );

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("      🌌 CRISTAL DA FENDA DESTRUÍDO! 🌌", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" • ", NamedTextColor.GRAY)
                .append(team.getFormattedTag())
                .append(Component.text(" " + destroyer.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" destruiu o Cristal da Fenda e garantiu ", NamedTextColor.WHITE))
                .append(Component.text("+" + POINTS_DESTROY_CRYSTAL + " PONTOS", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text(" para ", NamedTextColor.WHITE))
                .append(Component.text(team.getName() + "!", team.getColor(), TextDecoration.BOLD)));
        broadcastStormSummary();
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        stopStorm(true);
    }

    public void handleGuardianKilled(LivingEntity guardian, Player killer, List<ItemStack> drops) {
        activeGuardians.remove(guardian.getUniqueId());
        int pts = getGuardianPoints(guardian);
        if (pts <= 0) {
            return;
        }

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (guardian instanceof Shulker) {
            drops.add(new ItemStack(Material.SHULKER_SHELL, 1));
            drops.add(new ItemStack(Material.ENDER_PEARL, rng.nextInt(1, 3)));
        } else if (guardian instanceof Enderman) {
            drops.add(new ItemStack(Material.ENDER_PEARL, rng.nextInt(1, 3)));
            if (rng.nextDouble() < 0.35) {
                drops.add(new ItemStack(Material.CHORUS_FRUIT, rng.nextInt(1, 4)));
            }
        } else {
            if (rng.nextDouble() < 0.65) {
                drops.add(new ItemStack(Material.ENDER_PEARL, 1));
            }
        }

        if (killer == null) {
            return;
        }
        Team team = teamManager.getPlayerTeam(killer.getUniqueId());
        if (team == null) {
            return;
        }

        recordStormTeamPoints(team, pts);
        teamManager.awardTeamPoints(team, pts, "Guardião da Tempestade do End abatido por " + killer.getName() + "!");
    }

    private void recordStormTeamPoints(Team team, int pts) {
        if (team == null || pts <= 0) {
            return;
        }
        String key = team.getName().toLowerCase(Locale.ROOT);
        pointsEarnedInStormByTeam.put(key, pointsEarnedInStormByTeam.getOrDefault(key, 0) + pts);
    }

    public void broadcastStormSummary() {
        if (pointsEarnedInStormByTeam.isEmpty()) {
            return;
        }
        Bukkit.broadcast(Component.text(" • Pontos conquistados na Tempestade do End:", NamedTextColor.LIGHT_PURPLE));
        for (Map.Entry<String, Integer> entry : pointsEarnedInStormByTeam.entrySet()) {
            Team t = teamManager.getTeamByName(entry.getKey());
            String display = t != null ? t.getName() : entry.getKey();
            NamedTextColor c = (t != null && t.getColor() != null) ? t.getColor() : NamedTextColor.WHITE;
            Bukkit.broadcast(Component.text("   - ", NamedTextColor.GRAY)
                    .append(Component.text(display, c, TextDecoration.BOLD))
                    .append(Component.text(": +" + entry.getValue() + " pts", NamedTextColor.GOLD, TextDecoration.BOLD)));
        }
    }

    public void stopStorm(boolean restoreTerrain) {
        this.active = false;
        removeCrystalAndHologram();
        removeAllGuardians();

        if (this.bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(this.bossBar);
            }
            this.bossBar = null;
        }

        if (this.compassManager != null) {
            this.compassManager.removeCompassFromAllPlayers(CompassEventType.END_STORM);
        }

        if (restoreTerrain || !originalBlocks.isEmpty()) {
            // Identifica jogadores dentro da area da tempestade antes de limpar originalBlocks
            List<Player> playersToEvacuate = new ArrayList<>();
            if (baseCenter != null && baseCenter.getWorld() != null) {
                World w = baseCenter.getWorld();
                int cx = baseCenter.getBlockX();
                int cz = baseCenter.getBlockZ();
                for (Player p : w.getPlayers()) {
                    Location pLoc = p.getLocation();
                    Location blockLoc = pLoc.toBlockLocation();
                    boolean inArea = originalBlocks.containsKey(blockLoc)
                            || originalBlocks.containsKey(blockLoc.clone().add(0, 1, 0))
                            || (Math.abs(pLoc.getBlockX() - cx) <= 125 && Math.abs(pLoc.getBlockZ() - cz) <= 125);
                    if (inArea) {
                        playersToEvacuate.add(p);
                    }
                }
            }

            // 1. Restaura primeiro todos os blocos originais (solidos e depois nao-solidos)
            for (Map.Entry<Location, BlockData> entry : originalBlocks.entrySet()) {
                if (entry.getValue().getMaterial().isSolid()) {
                    Location loc = entry.getKey();
                    World w = loc.getWorld();
                    if (w != null) {
                        ensureChunkLoaded(w, loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
                        loc.getBlock().setBlockData(entry.getValue(), false);
                    }
                }
            }
            for (Map.Entry<Location, BlockData> entry : originalBlocks.entrySet()) {
                if (!entry.getValue().getMaterial().isSolid()) {
                    Location loc = entry.getKey();
                    World w = loc.getWorld();
                    if (w != null) {
                        loc.getBlock().setBlockData(entry.getValue(), false);
                    }
                }
            }

            // 2. Apos restaurar o terreno, eleva qualquer jogador preso/soterrado para a superficie segura
            if (baseCenter != null && baseCenter.getWorld() != null) {
                World w = baseCenter.getWorld();
                for (Player p : playersToEvacuate) {
                    if (!p.isOnline() || p.isDead() || !w.equals(p.getWorld())) {
                        continue;
                    }
                    Location cur = p.getLocation();
                    Block feet = cur.getBlock();
                    Block head = cur.clone().add(0, 1, 0).getBlock();
                    int surfaceY = w.getHighestBlockYAt(cur.getBlockX(), cur.getBlockZ());
                    boolean buriedOrUnsafe = !feet.isPassable() || !head.isPassable()
                            || feet.getType() == Material.LAVA || head.getType() == Material.LAVA
                            || cur.getBlockY() <= surfaceY;
                    if (buriedOrUnsafe) {
                        int safeY = Math.max(surfaceY, cur.getBlockY());
                        int maxY = w.getMaxHeight() - 2;
                        while (safeY < maxY) {
                            Block b1 = w.getBlockAt(cur.getBlockX(), safeY + 1, cur.getBlockZ());
                            Block b2 = w.getBlockAt(cur.getBlockX(), safeY + 2, cur.getBlockZ());
                            if (b1.isPassable() && b2.isPassable()
                                    && b1.getType() != Material.LAVA && b2.getType() != Material.LAVA) {
                                break;
                            }
                            safeY++;
                        }
                        p.setFallDistance(0f);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, 4, false, false, false));
                        p.teleport(new Location(w, cur.getX(), safeY + 1.1, cur.getZ(), cur.getYaw(), cur.getPitch()));
                    }
                }
            }
        }
        originalBlocks.clear();
        fissureSpawnPoints.clear();
        shulkerSentryPoints.clear();
        fissureParticlePoints.clear();
    }

    public void updateCompasses() {
        if (!active || baseCenter == null || compassManager == null) {
            return;
        }
        String subtitle = "X: " + baseCenter.getBlockX() + " Y: " + baseCenter.getBlockY() + " Z: " + baseCenter.getBlockZ();
        compassManager.giveOrUpdateAllPlayers(CompassEventType.END_STORM, baseCenter, subtitle);
    }

    public void handlePlayerJoin(Player player) {
        if (active && bossBar != null) {
            player.showBossBar(bossBar);
            updateCompasses();
        }
    }

    private void broadcastStormStart() {
        Title title = Title.title(
                Component.text("🌌 TEMPESTADE DO END", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                Component.text("Uma Fenda em X (200 blocos) abriu em " + formatCoords(baseCenter) + "!", NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(700))
        );

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.9f, 0.8f);
        }
        XaeroWaypointUtil.broadcastWaypoint("Tempestade do End", "E", baseCenter, 5);

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("        🌌 TEMPESTADE DO END INICIADA! 🌌", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" • Uma Fenda gigantesca em X (200 blocos) rasgou o mundo!", NamedTextColor.LIGHT_PURPLE));
        Bukkit.broadcast(Component.text(" • Coordenadas do Centro: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(baseCenter), NamedTextColor.YELLOW, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" • Duração: ", NamedTextColor.GRAY)
                .append(Component.text("10 minutos", NamedTextColor.WHITE)));
        Bukkit.broadcast(Component.text(" • Guardiões da Fenda: ", NamedTextColor.GRAY)
                .append(Component.text("+2 a +5 pts por abate + Ender Pearls & Shulker Shells", NamedTextColor.AQUA)));
        Bukkit.broadcast(Component.text(" • Destruir o Cristal Central (" + CRYSTAL_MAX_HP + " HP): ", NamedTextColor.GRAY)
                .append(Component.text("+" + POINTS_DESTROY_CRYSTAL + " pontos + Loot do Vazio!", NamedTextColor.GOLD, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());
    }

    public static String formatCoords(Location loc) {
        if (loc == null) {
            return "(?)";
        }
        return "X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ();
    }

    private static String formatTime(int totalSec) {
        int m = Math.max(0, totalSec) / 60;
        int s = Math.max(0, totalSec) % 60;
        return String.format("%02d:%02d", m, s);
    }
}
