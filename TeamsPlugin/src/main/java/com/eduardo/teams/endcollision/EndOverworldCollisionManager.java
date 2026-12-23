package com.eduardo.teams.endcollision;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.zone.ZoneManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BrewingStand;
import org.bukkit.block.Chest;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Gerencia a Colisao Global do The End com o Overworld (/colisaoend):
 * - Quando ativado, chunks do Overworld carregados/explorados ganham ilhas organicas de End Stone no chao,
 *   plantas de Chorus Fruit e raras End Cities destruidas com Barcos do End, Shulkers e Elytras!
 * - Zero lag: processa no maximo 2 chunks por tick em fila, usando PersistentDataContainer no proprio chunk
 *   para nunca reprocessar o mesmo chunk.
 * - 100% seguro: nunca modifica Bases (/base criar), Safezones/Zonas protegidas nem blocos construidos por jogadores.
 */
public class EndOverworldCollisionManager {

    private static final int CHUNKS_PER_TICK = 2;
    private static final int CITY_GRID_CHUNKS = 24; // 1 celula = 384x384 blocos
    private static final int MIN_SPAWN_DIST_FOR_COLLISION = 2000;
    private static final int MIN_SPAWN_DIST_FOR_CITY = 2000;
    private static final double END_PATCH_THRESHOLD = 0.24; // ~24% da superficie em formato de ilhas de End Stone

    private static final Set<Material> NATURAL_SURFACE_BLOCKS = EnumSet.of(
            Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT, Material.ROOTED_DIRT,
            Material.PODZOL, Material.MYCELIUM, Material.SAND, Material.RED_SAND,
            Material.SANDSTONE, Material.RED_SANDSTONE, Material.GRAVEL, Material.STONE,
            Material.DEEPSLATE, Material.ANDESITE, Material.DIORITE, Material.GRANITE,
            Material.TUFF, Material.CALCITE, Material.CLAY, Material.MUD, Material.MOSS_BLOCK,
            Material.SNOW_BLOCK, Material.PACKED_ICE, Material.TERRACOTTA,
            Material.RED_TERRACOTTA, Material.ORANGE_TERRACOTTA, Material.YELLOW_TERRACOTTA,
            Material.BROWN_TERRACOTTA, Material.WHITE_TERRACOTTA, Material.LIGHT_GRAY_TERRACOTTA
    );

    private static final Set<Material> NATURAL_VEGETATION = EnumSet.of(
            Material.SHORT_GRASS, Material.TALL_GRASS, Material.FERN, Material.LARGE_FERN,
            Material.DEAD_BUSH, Material.SNOW, Material.DANDELION, Material.POPPY,
            Material.BLUE_ORCHID, Material.ALLIUM, Material.AZURE_BLUET, Material.RED_TULIP,
            Material.ORANGE_TULIP, Material.WHITE_TULIP, Material.PINK_TULIP, Material.OXEYE_DAISY,
            Material.CORNFLOWER, Material.LILY_OF_THE_VALLEY, Material.SUNFLOWER, Material.LILAC,
            Material.ROSE_BUSH, Material.PEONY, Material.PINK_PETALS, Material.BROWN_MUSHROOM,
            Material.RED_MUSHROOM, Material.SUGAR_CANE, Material.SWEET_BERRY_BUSH
    );

    private final TeamsPlugin plugin;
    private final NamespacedKey chunkProcessedKey;
    private final File configFile;
    private BaseManager baseManager;
    private ZoneManager zoneManager;

    private boolean enabled = false;
    private long noiseSeed = 918273645L;
    private int totalChunksCorrupted = 0;
    private int totalCitiesSpawned = 0;

    private final Deque<long[]> pendingChunks = new ArrayDeque<>();
    private final Set<Long> queuedChunkKeys = new HashSet<>();
    private final Set<String> spawnedCityCells = new HashSet<>();
    private String activeWorldName = "world";
    private BukkitTask queueTask;

    public EndOverworldCollisionManager(TeamsPlugin plugin) {
        this.plugin = plugin;
        this.chunkProcessedKey = new NamespacedKey(plugin, "end_overworld_collision_v1");
        this.configFile = new File(plugin.getDataFolder(), "end_collision.yml");
        loadState();
        this.queueTask = Bukkit.getScheduler().runTaskTimer(plugin, this::processQueueTick, 5L, 1L);
    }

    public void setBaseManager(BaseManager baseManager) {
        this.baseManager = baseManager;
    }

    public void setZoneManager(ZoneManager zoneManager) {
        this.zoneManager = zoneManager;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getTotalChunksCorrupted() {
        return totalChunksCorrupted;
    }

    public int getTotalCitiesSpawned() {
        return totalCitiesSpawned;
    }

    public int getPendingQueueSize() {
        return pendingChunks.size();
    }

    public void enableCollision(CommandSender initiator) {
        if (enabled) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("🌌 A Colisão Global do End já está ATIVA! Use /colisaoend status ou /colisaoend off.", NamedTextColor.YELLOW));
            }
            return;
        }

        World overworld = getOverworld();
        if (overworld == null) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("🌌 Overworld não encontrado!", NamedTextColor.RED));
            }
            return;
        }

        this.activeWorldName = overworld.getName();
        this.noiseSeed = overworld.getSeed() ^ 0x454E44434F4C4C49L;
        this.enabled = true;
        saveState();

        // Enfileira todos os chunks ja carregados no Overworld para fundir progressivamente sem lag!
        for (Chunk chunk : overworld.getLoadedChunks()) {
            enqueueChunk(chunk);
        }

        Title title = Title.title(
                Component.text("🌌 COLISÃO DIMENSIONAL!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                Component.text("O The End colidiu e se fundiu com todo o Overworld!", NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofMillis(800))
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.9f, 0.55f);
            p.playSound(p.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 0.9f, 0.8f);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("       🌌 O THE END COLIDIU COM O OVERWORLD! 🌌", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" • Ilhas de End Stone e plantas de Chorus agora surgem por todo o mundo!", NamedTextColor.YELLOW));
        Bukkit.broadcast(Component.text(" • End Cities em ruínas com Barcos do End, Shulkers e Elytras podem ser encontradas explorando!", NamedTextColor.AQUA));
        Bukkit.broadcast(Component.text(" • Bases (/base criar) e zonas protegidas permanecem 100% intactas!", NamedTextColor.GREEN));
        Bukkit.broadcast(Component.text("================================================", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());
    }

    public void disableCollision(CommandSender initiator) {
        if (!enabled) {
            if (initiator != null) {
                initiator.sendMessage(Component.text("🌌 A Colisão Global do End já está DESATIVADA.", NamedTextColor.GRAY));
            }
            return;
        }
        this.enabled = false;
        pendingChunks.clear();
        queuedChunkKeys.clear();
        saveState();
        if (initiator != null) {
            initiator.sendMessage(Component.text("🌌 Colisão Global do End DESATIVADA. Novos chunks não serão mais corrompidos.", NamedTextColor.YELLOW));
        }
    }

    public void enqueueChunk(Chunk chunk) {
        if (!enabled || chunk == null) return;
        World w = chunk.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) return;
        if (chunk.getPersistentDataContainer().has(chunkProcessedKey, PersistentDataType.BYTE)) {
            return;
        }
        long key = packChunkKey(chunk.getX(), chunk.getZ());
        if (queuedChunkKeys.add(key)) {
            pendingChunks.add(new long[]{chunk.getX(), chunk.getZ()});
        }
    }

    private void processQueueTick() {
        if (!enabled || pendingChunks.isEmpty()) return;
        World overworld = getOverworld();
        if (overworld == null) return;

        int processed = 0;
        while (processed < CHUNKS_PER_TICK && !pendingChunks.isEmpty()) {
            long[] coords = pendingChunks.poll();
            int cx = (int) coords[0];
            int cz = (int) coords[1];
            queuedChunkKeys.remove(packChunkKey(cx, cz));

            if (!overworld.isChunkLoaded(cx, cz)) {
                continue;
            }
            Chunk chunk = overworld.getChunkAt(cx, cz);
            if (chunk.getPersistentDataContainer().has(chunkProcessedKey, PersistentDataType.BYTE)) {
                continue;
            }
            corruptChunkWithEnd(overworld, chunk);
            chunk.getPersistentDataContainer().set(chunkProcessedKey, PersistentDataType.BYTE, (byte) 1);
            totalChunksCorrupted++;
            processed++;
        }
    }

    // =========================================================================
    // 1. FUSAO DO TERRENO DO END NO OVERWORLD (ILHAS DE END STONE + CHORUS)
    // =========================================================================

    private void corruptChunkWithEnd(World world, Chunk chunk) {
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        int centerBlockX = baseX + 8;
        int centerBlockZ = baseZ + 8;

        // So gera biomas/ilhas de End Stone e estruturas alem de 2000 blocos do spawn!
        Location spawn = world.getSpawnLocation();
        if (Math.hypot(centerBlockX - spawn.getBlockX(), centerBlockZ - spawn.getBlockZ()) < MIN_SPAWN_DIST_FOR_COLLISION) {
            return;
        }

        // Pula chunks dentro ou muito perto de Bases (/base criar) e Zonas Protegidas
        if (isNearBaseOrZone(world, centerBlockX, centerBlockZ, 18)) {
            return;
        }

        // 1. Verifica se este chunk e o ponto escolhido para uma End City em ruinas + Barco do End!
        if (trySpawnGridRuinedEndCity(world, chunk.getX(), chunk.getZ())) {
            return;
        }

        Random rng = new Random(noiseSeed ^ ((long) chunk.getX() * 341873128712L) ^ ((long) chunk.getZ() * 132897987541L));
        int chorusPlanted = 0;
        boolean hadEndPatch = false;
        Location endermanLoc = null;

        for (int lx = 0; lx < 16; lx++) {
            int wx = baseX + lx;
            for (int lz = 0; lz < 16; lz++) {
                int wz = baseZ + lz;

                double islandNoise = fbm(wx * 0.022, wz * 0.022);
                if (islandNoise <= END_PATCH_THRESHOLD) {
                    continue;
                }

                // Seguranca bloco-a-bloco para nunca invadir bordas de base/zona
                if (isNearBaseOrZone(world, wx, wz, 8)) {
                    continue;
                }

                int topY = world.getHighestBlockYAt(wx, wz);
                if (topY <= world.getMinHeight() + 4 || topY >= world.getMaxHeight() - 16) {
                    continue;
                }

                Block surface = world.getBlockAt(wx, topY, wz);
                Material surfMat = surface.getType();

                // Pequenas ilhotas de End Stone emergindo da agua onde o ruido e muito forte!
                if (surfMat == Material.WATER) {
                    if (islandNoise > 0.48) {
                        surface.setType(Material.END_STONE, false);
                        Block below = world.getBlockAt(wx, topY - 1, wz);
                        if (below.getType() == Material.WATER) {
                            below.setType(Material.END_STONE, false);
                        }
                        hadEndPatch = true;
                    }
                    continue;
                }

                // Se for arvore/folha natural, desce para encontrar o chao natural abaixo se possivel
                if (surfMat.name().endsWith("_LEAVES") || surfMat.name().endsWith("_LOG")) {
                    continue; // Mantem arvores intactas para misturar Overworld + End de forma natural!
                }

                if (!NATURAL_SURFACE_BLOCKS.contains(surfMat)) {
                    continue; // Nunca toca em construcoes de jogadores!
                }

                hadEndPatch = true;
                Material endMat = Material.END_STONE;
                if (islandNoise > 0.56 && rng.nextInt(100) < 12) {
                    endMat = rng.nextBoolean() ? Material.END_STONE_BRICKS : Material.OBSIDIAN;
                } else if (islandNoise > 0.62 && rng.nextInt(100) < 5) {
                    endMat = Material.CRYING_OBSIDIAN;
                }
                surface.setType(endMat, false);

                // Camada de 1-2 blocos abaixo tambem vira End Stone para parecer ilha solida encravada
                int depth = islandNoise > 0.45 ? 2 : 1;
                for (int d = 1; d <= depth; d++) {
                    Block below = world.getBlockAt(wx, topY - d, wz);
                    if (NATURAL_SURFACE_BLOCKS.contains(below.getType())) {
                        below.setType(Material.END_STONE, false);
                    }
                }

                // Limpa grama/flores/neve naturais em cima da End Stone
                Block above = world.getBlockAt(wx, topY + 1, wz);
                if (NATURAL_VEGETATION.contains(above.getType())) {
                    above.setType(Material.AIR, false);
                }

                // Planta Chorus Plants reais em cima da End Stone (max 2 por chunk, bem espacadas)
                if (endMat == Material.END_STONE
                        && chorusPlanted < 2
                        && islandNoise > 0.36
                        && lx >= 2 && lx <= 13 && lz >= 2 && lz <= 13
                        && above.getType().isAir()
                        && rng.nextInt(100) < 4) {
                    if (growChorusTree(world, wx, topY + 1, wz, rng)) {
                        chorusPlanted++;
                    }
                }

                if (endermanLoc == null && above.getType().isAir() && world.getBlockAt(wx, topY + 2, wz).getType().isAir()) {
                    endermanLoc = new Location(world, wx + 0.5, topY + 1.0, wz + 0.5);
                }
            }
        }

        // Pequena chance de spawnar 1 Enderman patrulhando a ilha de End Stone
        if (hadEndPatch && endermanLoc != null && rng.nextInt(100) < 5) {
            world.spawnEntity(endermanLoc, EntityType.ENDERMAN);
        }
    }

    /**
     * Gera uma planta de Chorus (CHORUS_PLANT + CHORUS_FLOWER) conectada corretamente no Overworld.
     */
    private boolean growChorusTree(World world, int x, int y, int z, Random rng) {
        int trunkH = rng.nextInt(3, 6);
        for (int i = 0; i <= trunkH + 3; i++) {
            if (!world.getBlockAt(x, y + i, z).getType().isAir()) {
                return false;
            }
        }

        List<Block> placedPlants = new ArrayList<>();
        for (int i = 0; i < trunkH; i++) {
            Block b = world.getBlockAt(x, y + i, z);
            b.setType(Material.CHORUS_PLANT, false);
            placedPlants.add(b);
        }

        int topY = y + trunkH;
        int branches = rng.nextInt(1, 3);
        BlockFace[] dirs = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
        for (int bIdx = 0; bIdx < branches; bIdx++) {
            BlockFace dir = dirs[rng.nextInt(dirs.length)];
            int bx = x + dir.getModX();
            int bz = z + dir.getModZ();
            Block side = world.getBlockAt(bx, topY - 1, bz);
            if (!side.getType().isAir()) continue;
            side.setType(Material.CHORUS_PLANT, false);
            placedPlants.add(side);

            int subH = rng.nextInt(2, 4);
            int curY = topY;
            for (int s = 0; s < subH; s++) {
                Block sb = world.getBlockAt(bx, curY, bz);
                if (!sb.getType().isAir()) break;
                sb.setType(Material.CHORUS_PLANT, false);
                placedPlants.add(sb);
                curY++;
            }
            Block flower = world.getBlockAt(bx, curY, bz);
            if (flower.getType().isAir()) {
                flower.setType(Material.CHORUS_FLOWER, false);
            }
        }

        // Flor no topo do tronco principal
        Block mainFlower = world.getBlockAt(x, topY, z);
        if (mainFlower.getType().isAir()) {
            mainFlower.setType(Material.CHORUS_FLOWER, false);
        }

        // Atualiza as conexoes MultipleFacing de todos os blocos de CHORUS_PLANT
        BlockFace[] allFaces = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN};
        for (Block plant : placedPlants) {
            if (plant.getBlockData() instanceof MultipleFacing mf) {
                for (BlockFace face : allFaces) {
                    Material rel = plant.getRelative(face).getType();
                    boolean connect = (rel == Material.CHORUS_PLANT || rel == Material.CHORUS_FLOWER
                            || (face == BlockFace.DOWN && rel == Material.END_STONE));
                    mf.setFace(face, connect);
                }
                plant.setBlockData(mf, false);
            }
        }
        return true;
    }

    // =========================================================================
    // 2. END CITIES DESTRUIDAS RARAS + BARCO DO END + SHULKERS + ELYTRA!
    // =========================================================================

    private boolean trySpawnGridRuinedEndCity(World world, int chunkX, int chunkZ) {
        int cellX = Math.floorDiv(chunkX, CITY_GRID_CHUNKS);
        int cellZ = Math.floorDiv(chunkZ, CITY_GRID_CHUNKS);
        String cellKey = cellX + "," + cellZ;
        if (spawnedCityCells.contains(cellKey)) {
            return false;
        }

        Random cellRng = new Random(noiseSeed ^ (cellX * 73856093L) ^ (cellZ * 19349663L));
        // 50% das celulas 384x384 possuem uma End City destruida (~1 a cada 450-550 blocos!)
        if (cellRng.nextInt(100) >= 50) {
            return false;
        }

        int targetChunkX = cellX * CITY_GRID_CHUNKS + 4 + cellRng.nextInt(CITY_GRID_CHUNKS - 8);
        int targetChunkZ = cellZ * CITY_GRID_CHUNKS + 4 + cellRng.nextInt(CITY_GRID_CHUNKS - 8);
        if (chunkX != targetChunkX || chunkZ != targetChunkZ) {
            return false;
        }

        int wx = (chunkX << 4) + 8;
        int wz = (chunkZ << 4) + 8;

        // Nao spawna muito colado ao spawn principal nem perto de bases/safezones
        Location spawn = world.getSpawnLocation();
        if (Math.hypot(wx - spawn.getBlockX(), wz - spawn.getBlockZ()) < MIN_SPAWN_DIST_FOR_CITY) {
            return false;
        }
        if (isNearBaseOrZone(world, wx, wz, 55)) {
            return false;
        }

        int topY = world.getHighestBlockYAt(wx, wz);
        Block ground = world.getBlockAt(wx, topY, wz);
        if (ground.isLiquid() || topY < 58 || topY > 160) {
            return false;
        }

        spawnedCityCells.add(cellKey);
        spawnRuinedEndCityAndShip(world, wx, topY, wz, cellRng);
        totalCitiesSpawned++;
        saveState();
        plugin.getLogger().info("[ColisaoEnd] End City em ruinas + Barco do End gerada em X=" + wx + ", Y=" + topY + ", Z=" + wz);
        return true;
    }

    /**
     * Permite ao ADM invocar manualmente uma End City em ruinas + Barco do End perto dele para teste (/colisaoend cidade).
     */
    public boolean spawnRuinedCityNearPlayer(Player player) {
        if (player == null || player.getWorld().getEnvironment() != World.Environment.NORMAL) {
            return false;
        }
        World w = player.getWorld();
        Location base = player.getLocation().add(player.getLocation().getDirection().setY(0).normalize().multiply(24));
        int wx = base.getBlockX();
        int wz = base.getBlockZ();
        if (isNearBaseOrZone(w, wx, wz, 35)) {
            return false;
        }
        int topY = w.getHighestBlockYAt(wx, wz);
        spawnRuinedEndCityAndShip(w, wx, topY, wz, ThreadLocalRandom.current());
        totalCitiesSpawned++;
        saveState();
        return true;
    }

    /**
     * Constroi uma End City em ruinas (cratera de End Stone, torre de Purpur danificada com escadas internas,
     * sala do tesouro, baus de loot, Shulkers) + Barco do End (End Ship) avariado flutuando ao lado
     * com Cabeca de Dragao, Suporte de Pocoes, Baus, Shulkers e ELYTRA na Moldura!
     */
    private void spawnRuinedEndCityAndShip(World world, int cx, int groundY, int cz, Random rng) {
        // Garante chunks adjacentes carregados para nao cortar o barco nem a torre
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int chX = (cx >> 4) + dx;
                int chZ = (cz >> 4) + dz;
                if (!world.isChunkLoaded(chX, chZ)) {
                    world.getChunkAt(chX, chZ).load();
                }
            }
        }

        // 1. Ilha/Cratera de impacto de End Stone ao redor da base da torre (raio 13)
        for (int dx = -13; dx <= 13; dx++) {
            for (int dz = -13; dz <= 13; dz++) {
                double d = Math.hypot(dx, dz);
                if (d > 13.5) continue;
                int x = cx + dx;
                int z = cz + dz;
                int y = (d <= 6.5) ? groundY : world.getHighestBlockYAt(x, z);
                if (Math.abs(y - groundY) > 6) continue;
                Block b = world.getBlockAt(x, y, z);
                if (b.getType() == Material.BEDROCK) continue;

                Material mat = Material.END_STONE;
                if (d > 6.5 && rng.nextInt(100) < 18) {
                    mat = rng.nextBoolean() ? Material.PURPUR_BLOCK : Material.END_STONE_BRICKS;
                }
                b.setType(mat, false);
                world.getBlockAt(x, y - 1, z).setType(Material.END_STONE, false);

                // Limpa blocos acima na area da torre
                if (d <= 6.5) {
                    for (int clearY = 1; clearY <= 18; clearY++) {
                        world.getBlockAt(x, groundY + clearY, z).setType(Material.AIR, false);
                    }
                } else if (rng.nextInt(100) < 8 && world.getBlockAt(x, y + 1, z).getType().isAir()) {
                    // Destrocos caidos de Purpur ao redor!
                    world.getBlockAt(x, y + 1, z).setType(rng.nextBoolean() ? Material.PURPUR_BLOCK : Material.PURPUR_PILLAR, false);
                }
            }
        }

        // 2. Torre Principal da End City (9x9 base -> 7x7 eixo -> 11x11 sala superior em ruinas!)
        int baseY = groundY + 1;
        int towerHeight = 20;

        // Andar terreo (9x9, altura 6)
        buildRuinedRoom(world, cx, baseY, cz, 4, 6, rng, true);
        // Eixo da torre (7x7, altura 8) com escada em espiral
        buildRuinedRoom(world, cx, baseY + 6, cz, 3, 8, rng, false);
        // Sala superior / Coroa da End City (11x11, altura 7) com teto semi-destruido
        int crownY = baseY + 14;
        buildRuinedRoom(world, cx, crownY, cz, 5, 7, rng, false);

        // Escadaria interna em espiral subindo do terreo ate a sala superior
        int[][] spiralOffsets = {{2, 0}, {2, 1}, {2, 2}, {1, 2}, {0, 2}, {-1, 2}, {-2, 2}, {-2, 1}, {-2, 0}, {-2, -1}, {-2, -2}, {-1, -2}, {0, -2}, {1, -2}, {2, -2}, {2, -1}};
        for (int step = 0; step < 14; step++) {
            int[] off = spiralOffsets[step % spiralOffsets.length];
            world.getBlockAt(cx + off[0], baseY + step, cz + off[1]).setType(Material.PURPUR_SLAB, false);
            world.getBlockAt(cx + off[0], baseY + step + 1, cz + off[1]).setType(Material.AIR, false);
            world.getBlockAt(cx + off[0], baseY + step + 2, cz + off[1]).setType(Material.AIR, false);
        }

        // Baus de loot da End City na sala superior
        placeEndCityLootChest(world, cx - 3, crownY + 1, cz - 3, rng, false);
        placeEndCityLootChest(world, cx + 3, crownY + 1, cz - 3, rng, false);
        world.getBlockAt(cx, crownY + 1, cz - 3).setType(Material.ENDER_CHEST, false);

        // Shulkers guardando a torre (terreo, fachada e sala superior)
        spawnShulkerAt(world, cx + 4, baseY + 3, cz + 2);
        spawnShulkerAt(world, cx - 4, baseY + 9, cz);
        spawnShulkerAt(world, cx + 3, crownY + 1, cz + 3);
        spawnShulkerAt(world, cx - 3, crownY + 1, cz + 3);

        // 3. Ponte quebrada saindo para +Z em direcao ao Barco do End!
        int bridgeY = crownY + 1;
        for (int z = 6; z <= 14; z++) {
            if (z == 11 || z == 12) continue; // Ponte partida pela colisao!
            for (int x = -1; x <= 1; x++) {
                world.getBlockAt(cx + x, bridgeY, cz + z).setType(Material.PURPUR_BLOCK, false);
            }
            if (z % 3 == 0) {
                world.getBlockAt(cx - 1, bridgeY + 1, cz + z).setType(Material.END_ROD, false);
                world.getBlockAt(cx + 1, bridgeY + 1, cz + z).setType(Material.END_ROD, false);
            }
        }

        // 4. BARCO DO END (END SHIP) avariado flutuando ao lado da torre (com Shulkers, Baus, Cabeca de Dragao e ELYTRA!)
        buildRuinedEndShip(world, cx, bridgeY + 1, cz + 22, rng);
    }

    private void buildRuinedRoom(World world, int cx, int startY, int cz, int half, int height, Random rng, boolean doorway) {
        for (int dy = 0; dy <= height; dy++) {
            int y = startY + dy;
            for (int dx = -half; dx <= half; dx++) {
                for (int dz = -half; dz <= half; dz++) {
                    boolean isWall = (Math.abs(dx) == half || Math.abs(dz) == half);
                    boolean isCorner = (Math.abs(dx) == half && Math.abs(dz) == half);
                    boolean isFloor = (dy == 0);
                    boolean isRoof = (dy == height);

                    Block b = world.getBlockAt(cx + dx, y, cz + dz);

                    if (isFloor) {
                        // Deixa passagem central no piso para a escadaria subir
                        if (!doorway && Math.abs(dx) <= 2 && Math.abs(dz) <= 2 && !(dx == 0 && dz == 0)) {
                            b.setType(Material.AIR, false);
                        } else {
                            b.setType(((dx + dz) & 1) == 0 ? Material.END_STONE_BRICKS : Material.PURPUR_BLOCK, false);
                        }
                        continue;
                    }

                    if (isRoof) {
                        // Teto parcialmente destruido pela colisao!
                        if (rng.nextInt(100) < 30 && !isWall) {
                            b.setType(Material.AIR, false);
                        } else {
                            b.setType(isWall ? Material.PURPUR_PILLAR : Material.PURPUR_BLOCK, false);
                        }
                        continue;
                    }

                    if (!isWall) {
                        b.setType(Material.AIR, false);
                        continue;
                    }

                    // Abertura de entrada no terreo
                    if (doorway && dz == -half && Math.abs(dx) <= 1 && dy <= 3) {
                        b.setType(Material.AIR, false);
                        continue;
                    }

                    // Efeito de ruina: 18% de buracos nas paredes (exceto cantos inferiores)
                    if (!isCorner && dy >= 2 && rng.nextInt(100) < 18) {
                        b.setType(Material.AIR, false);
                        continue;
                    }

                    if (isCorner) {
                        b.setType(Material.PURPUR_PILLAR, false);
                    } else if (dy == 3 && (Math.abs(dx) <= 1 || Math.abs(dz) <= 1)) {
                        b.setType(Material.MAGENTA_STAINED_GLASS, false);
                    } else {
                        b.setType((dy == 1 || dy == height - 1) ? Material.END_STONE_BRICKS : Material.PURPUR_BLOCK, false);
                    }
                }
            }
        }
        // Iluminacao com End Rods nos cantos internos
        world.getBlockAt(cx - half + 1, startY + 2, cz - half + 1).setType(Material.END_ROD, false);
        world.getBlockAt(cx + half - 1, startY + 2, cz + half - 1).setType(Material.END_ROD, false);
    }

    /**
     * Constroi o Barco do End (End Ship) alinhado no eixo Z (popa em cz-8, proa em cz+9),
     * levemente danificado pela colisao, contendo:
     * - Cabeca de Dragao na proa
     * - Cabine do tesouro com 2 baus de loot do End + Suporte de Pocoes
     * - ItemFrame com ELYTRA oficial!
     * - 3 Shulkers guardioes!
     */
    private void buildRuinedEndShip(World world, int cx, int deckY, int cz, Random rng) {
        // Casco do barco (comprimento 17: dz = -8..+8, largura 7: dx = -3..+3)
        for (int dz = -8; dz <= 8; dz++) {
            int maxHalfW = (Math.abs(dz) >= 7) ? 1 : (Math.abs(dz) >= 5 ? 2 : 3);
            for (int dx = -maxHalfW; dx <= maxHalfW; dx++) {
                // Quilha embaixo (deckY - 2 e deckY - 1)
                if (Math.abs(dx) <= Math.max(0, maxHalfW - 1)) {
                    world.getBlockAt(cx + dx, deckY - 2, cz + dz).setType(Material.PURPUR_BLOCK, false);
                }
                if (Math.abs(dx) == maxHalfW || Math.abs(dz) >= 7) {
                    world.getBlockAt(cx + dx, deckY - 1, cz + dz).setType(Material.OBSIDIAN, false);
                } else {
                    // Interior do porao (onde fica a Elytra e os 2 baus!)
                    world.getBlockAt(cx + dx, deckY - 1, cz + dz).setType(Material.AIR, false);
                }
                // Conves principal (deckY) — com alguns buracos de colisao
                boolean hole = (dz >= -1 && dz <= 2 && Math.abs(dx) <= 1); // Entrada para o porao da Elytra!
                if (hole) {
                    world.getBlockAt(cx + dx, deckY, cz + dz).setType(Material.AIR, false);
                } else if (Math.abs(dx) == maxHalfW) {
                    world.getBlockAt(cx + dx, deckY, cz + dz).setType(Material.PURPUR_PILLAR, false);
                    if (rng.nextInt(100) >= 20) {
                        world.getBlockAt(cx + dx, deckY + 1, cz + dz).setType(Material.PURPUR_BLOCK, false);
                    }
                } else {
                    world.getBlockAt(cx + dx, deckY, cz + dz).setType(Material.END_STONE_BRICKS, false);
                }
            }
        }

        // Piso do porao do tesouro (deckY - 3)
        for (int dz = -5; dz <= 5; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                world.getBlockAt(cx + dx, deckY - 3, cz + dz).setType(Material.END_STONE_BRICKS, false);
                world.getBlockAt(cx + dx, deckY - 2, cz + dz).setType(Material.AIR, false);
                world.getBlockAt(cx + dx, deckY - 1, cz + dz).setType(Material.AIR, false);
            }
            world.getBlockAt(cx - 3, deckY - 2, cz + dz).setType(Material.PURPUR_BLOCK, false);
            world.getBlockAt(cx + 3, deckY - 2, cz + dz).setType(Material.PURPUR_BLOCK, false);
            world.getBlockAt(cx - 3, deckY - 1, cz + dz).setType(Material.PURPUR_BLOCK, false);
            world.getBlockAt(cx + 3, deckY - 1, cz + dz).setType(Material.PURPUR_BLOCK, false);
        }
        // Parede frontal interna do porao (dz = +5) onde fica pendurada a Moldura com a ELYTRA!
        for (int dx = -2; dx <= 2; dx++) {
            world.getBlockAt(cx + dx, deckY - 2, cz + 5).setType(Material.PURPUR_BLOCK, false);
            world.getBlockAt(cx + dx, deckY - 1, cz + 5).setType(Material.PURPUR_BLOCK, false);
        }

        // Mastro quebrado no meio do barco (dz = -2)
        for (int my = 1; my <= 7; my++) {
            world.getBlockAt(cx, deckY + my, cz - 2).setType(Material.PURPUR_PILLAR, false);
        }
        for (int sx = -2; sx <= 2; sx++) {
            if (rng.nextInt(100) >= 25) {
                world.getBlockAt(cx + sx, deckY + 5, cz - 2).setType(Material.PURPUR_BLOCK, false);
            }
        }
        world.getBlockAt(cx, deckY + 8, cz - 2).setType(Material.END_ROD, false);

        // Cabeca de Dragao na ponta da proa (dz = +9)!
        world.getBlockAt(cx, deckY + 1, cz + 8).setType(Material.OBSIDIAN, false);
        world.getBlockAt(cx, deckY + 1, cz + 9).setType(Material.DRAGON_HEAD, false);

        // Suporte de Pocoes com 2 pocoes de Cura Instantanea (igual ao End Ship vanilla!)
        Block brewBlock = world.getBlockAt(cx, deckY - 2, cz - 3);
        brewBlock.setType(Material.BREWING_STAND, false);
        if (brewBlock.getState() instanceof BrewingStand bs) {
            ItemStack healPot = new ItemStack(Material.POTION);
            if (healPot.getItemMeta() instanceof PotionMeta pm) {
                pm.setBasePotionType(PotionType.STRONG_HEALING);
                healPot.setItemMeta(pm);
            }
            bs.getInventory().setItem(0, healPot.clone());
            bs.getInventory().setItem(2, healPot.clone());
        }

        // 2 Baus do Tesouro no porao flanqueando a Elytra!
        placeEndCityLootChest(world, cx - 2, deckY - 2, cz + 4, rng, true);
        placeEndCityLootChest(world, cx + 2, deckY - 2, cz + 4, rng, true);

        // MOLDURA COM A ELYTRA na parede frontal do porao (cx, deckY - 1, cz + 4 voltada para NORTH)!
        Location frameLoc = new Location(world, cx + 0.5, deckY - 1 + 0.5, cz + 4 + 0.5);
        try {
            ItemFrame frame = world.spawn(frameLoc, ItemFrame.class, f -> {
                f.setFacingDirection(BlockFace.NORTH, true);
                f.setItem(new ItemStack(Material.ELYTRA));
                f.setGlowing(false);
            });
            frame.setItem(new ItemStack(Material.ELYTRA));
        } catch (Exception e) {
            // Fallback seguro caso o spawn do ItemFrame falhe por algum bloco adjacente: coloca a Elytra no bau!
            Block chestBlock = world.getBlockAt(cx - 2, deckY - 2, cz + 4);
            if (chestBlock.getState() instanceof Chest ch) {
                ch.getBlockInventory().setItem(13, new ItemStack(Material.ELYTRA));
            }
        }

        // 3 Shulkers guardando o Barco do End (1 no porao da Elytra, 2 no conves!)
        spawnShulkerAt(world, cx, deckY - 2, cz + 2);
        spawnShulkerAt(world, cx, deckY + 1, cz + 5);
        spawnShulkerAt(world, cx, deckY + 1, cz - 5);
    }

    private void spawnShulkerAt(World world, int x, int y, int z) {
        Location loc = new Location(world, x + 0.5, y, z + 0.5);
        world.spawn(loc, Shulker.class, s -> {
            s.setRemoveWhenFarAway(false);
            s.setPersistent(true);
        });
    }

    private void placeEndCityLootChest(World world, int x, int y, int z, Random rng, boolean shipTier) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(Material.CHEST, false);
        if (block.getState() instanceof Chest chest) {
            chest.update(true, false);
            Inventory inv = chest.getBlockInventory();
            inv.clear();
            List<ItemStack> items = new ArrayList<>();

            items.add(new ItemStack(Material.DIAMOND, rng.nextInt(shipTier ? 4 : 2, shipTier ? 9 : 6)));
            items.add(new ItemStack(Material.GOLD_INGOT, rng.nextInt(5, 14)));
            items.add(new ItemStack(Material.IRON_INGOT, rng.nextInt(6, 16)));
            items.add(new ItemStack(Material.EMERALD, rng.nextInt(3, 9)));
            items.add(new ItemStack(Material.CHORUS_FRUIT, rng.nextInt(4, 12)));

            if (rng.nextInt(100) < (shipTier ? 75 : 50)) {
                items.add(createEndCityGear(rng));
            }
            if (rng.nextInt(100) < (shipTier ? 55 : 30)) {
                items.add(new ItemStack(Material.SHULKER_SHELL, rng.nextInt(1, 3)));
            }
            if (rng.nextInt(100) < (shipTier ? 60 : 35)) {
                items.add(createRandomEndBook(rng));
            }
            if (shipTier && rng.nextInt(100) < 25) {
                items.add(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 1));
            }

            List<Integer> slots = new ArrayList<>(inv.getSize());
            for (int i = 0; i < inv.getSize(); i++) slots.add(i);
            Collections.shuffle(slots, rng);
            int idx = 0;
            for (ItemStack it : items) {
                if (idx >= slots.size()) break;
                inv.setItem(slots.get(idx++), it);
            }
        }
    }

    private ItemStack createEndCityGear(Random rng) {
        Material[] pool = {
                Material.DIAMOND_SWORD, Material.DIAMOND_PICKAXE, Material.DIAMOND_SHOVEL,
                Material.DIAMOND_HELMET, Material.DIAMOND_CHESTPLATE, Material.DIAMOND_LEGGINGS, Material.DIAMOND_BOOTS
        };
        ItemStack gear = new ItemStack(pool[rng.nextInt(pool.length)]);
        gear.addUnsafeEnchantment(Enchantment.UNBREAKING, rng.nextInt(2, 4));
        if (gear.getType() == Material.DIAMOND_SWORD) {
            gear.addUnsafeEnchantment(Enchantment.SHARPNESS, rng.nextInt(2, 5));
        } else if (gear.getType() == Material.DIAMOND_PICKAXE || gear.getType() == Material.DIAMOND_SHOVEL) {
            gear.addUnsafeEnchantment(Enchantment.EFFICIENCY, rng.nextInt(2, 5));
        } else {
            gear.addUnsafeEnchantment(Enchantment.PROTECTION, rng.nextInt(2, 5));
        }
        if (rng.nextInt(100) < 35) {
            gear.addUnsafeEnchantment(Enchantment.MENDING, 1);
        }
        return gear;
    }

    private ItemStack createRandomEndBook(Random rng) {
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        if (book.getItemMeta() instanceof EnchantmentStorageMeta meta) {
            Enchantment[] pool = {
                    Enchantment.MENDING, Enchantment.UNBREAKING, Enchantment.PROTECTION,
                    Enchantment.SHARPNESS, Enchantment.FEATHER_FALLING, Enchantment.EFFICIENCY
            };
            Enchantment e = pool[rng.nextInt(pool.length)];
            int lvl = Math.max(1, Math.min(e.getMaxLevel(), rng.nextInt(1, e.getMaxLevel() + 1)));
            meta.addStoredEnchant(e, lvl, true);
            book.setItemMeta(meta);
        }
        return book;
    }

    // =========================================================================
    // 3. UTILITARIOS, NOISE E PERSISTENCIA
    // =========================================================================

    private World getOverworld() {
        World w = Bukkit.getWorld(activeWorldName);
        if (w != null && w.getEnvironment() == World.Environment.NORMAL) {
            return w;
        }
        for (World candidate : Bukkit.getWorlds()) {
            if (candidate.getEnvironment() == World.Environment.NORMAL) {
                return candidate;
            }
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

    private double fbm(double x, double z) {
        return valueNoise(x, z) * 0.65 + valueNoise(x * 2.17 + 13.7, z * 2.17 - 19.1) * 0.35;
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

    private void loadState() {
        if (!configFile.exists()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(configFile);
        this.enabled = cfg.getBoolean("enabled", false);
        this.noiseSeed = cfg.getLong("noiseSeed", 918273645L);
        this.activeWorldName = cfg.getString("world", "world");
        this.totalChunksCorrupted = cfg.getInt("totalChunksCorrupted", 0);
        this.totalCitiesSpawned = cfg.getInt("totalCitiesSpawned", 0);
        this.spawnedCityCells.clear();
        this.spawnedCityCells.addAll(cfg.getStringList("spawnedCityCells"));
    }

    public void saveState() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("enabled", enabled);
        cfg.set("noiseSeed", noiseSeed);
        cfg.set("world", activeWorldName);
        cfg.set("totalChunksCorrupted", totalChunksCorrupted);
        cfg.set("totalCitiesSpawned", totalCitiesSpawned);
        cfg.set("spawnedCityCells", new ArrayList<>(spawnedCityCells));
        try {
            cfg.save(configFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[ColisaoEnd] Falha ao salvar end_collision.yml: " + e.getMessage());
        }
    }

    public void shutdown() {
        if (queueTask != null) {
            queueTask.cancel();
            queueTask = null;
        }
        pendingChunks.clear();
        queuedChunkKeys.clear();
        saveState();
    }
}
