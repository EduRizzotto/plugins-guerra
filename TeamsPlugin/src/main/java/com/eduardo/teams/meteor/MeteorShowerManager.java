package com.eduardo.teams.meteor;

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
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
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
 * Evento Chuva de Meteoros (/meteoros):
 * - Durante 8 minutos, caem 4 meteoros em sequencia (1 a cada 2 minutos) pelo Overworld.
 * - Cada meteoro forma uma cratera controlada (salvando originalBlocks e evitando bases, safezones e baus)
 *   com 14 blocos de Nucleo mineraveis (Diamante, Ouro, Detritos Ancestrais e Nucleo Central de Esmeralda).
 * - Minerar nucleos concede pontos diretos para o time (+3 pts cada, +5 pts o nucleo central) alem dos minerios.
 * - Ao encerrar, todas as crateras sao restauradas com seguranca elevando jogadores presos para a superficie.
 */
public class MeteorShowerManager {

    public static final int EVENT_DURATION_SECONDS = 8 * 60; // 8 minutos
    public static final int TOTAL_METEORS = 4;
    public static final int METEOR_INTERVAL_SECONDS = 120; // 1 meteoro a cada 2 minutos
    public static final int CRATER_RADIUS = 5;
    public static final int MIN_SPAWN_RADIUS = 150;
    public static final int MAX_SPAWN_RADIUS = 900;

    public static final class MeteorSite {
        final int index;
        final Location center;
        final int totalCores;
        int remainingCores;
        UUID hologramId;
        boolean impacted;

        MeteorSite(int index, Location center, int totalCores) {
            this.index = index;
            this.center = center;
            this.totalCores = totalCores;
            this.remainingCores = totalCores;
        }
    }

    public record CoreNode(MeteorSite site, int points, String displayName) {}

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey meteorHoloKey;

    private boolean active = false;
    private World world;
    private int secondsRemaining = 0;
    private int secondsUntilNextMeteor = 0;
    private int spawnedCount = 0;
    private int compassTickCounter = 0;

    private BossBar bossBar;
    private BukkitTask tickTask;
    private final List<BukkitTask> activeFallTasks = new ArrayList<>();

    private final List<MeteorSite> meteorSites = new ArrayList<>();
    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final Map<Location, CoreNode> activeCoreBlocks = new HashMap<>();
    private final Set<Location> decorativeBlocks = new HashSet<>();
    private final Map<String, Integer> pointsByTeam = new HashMap<>();

    public MeteorShowerManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.meteorHoloKey = new NamespacedKey(plugin, "meteor_hologram");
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

    public boolean isProtectedStructureBlock(Block block) {
        if (!active || block == null) {
            return false;
        }
        Location loc = block.getLocation();
        return activeCoreBlocks.containsKey(loc) || decorativeBlocks.contains(loc);
    }

    public boolean isCoreBlock(Block block) {
        return active && block != null && activeCoreBlocks.containsKey(block.getLocation());
    }

    public boolean isDecorativeBlock(Block block) {
        return active && block != null && decorativeBlocks.contains(block.getLocation());
    }

    public String getStatusSummary() {
        if (!active) {
            return "Nenhuma Chuva de Meteoros ativa no momento.";
        }
        return "Meteoros caídos: " + spawnedCount + "/" + TOTAL_METEORS
                + " | Núcleos restantes: " + activeCoreBlocks.size()
                + " | Tempo restante: " + formatTime(secondsRemaining);
    }

    public boolean startEvent(Location optionalFirstImpactLocation) {
        World overworld = (optionalFirstImpactLocation != null
                && optionalFirstImpactLocation.getWorld() != null
                && optionalFirstImpactLocation.getWorld().getEnvironment() == World.Environment.NORMAL)
                ? optionalFirstImpactLocation.getWorld()
                : getDefaultOverworld();

        if (overworld == null) {
            return false;
        }

        if (active) {
            stopEvent(false);
        }

        this.world = overworld;
        this.secondsRemaining = EVENT_DURATION_SECONDS;
        this.secondsUntilNextMeteor = METEOR_INTERVAL_SECONDS;
        this.spawnedCount = 0;
        this.compassTickCounter = 0;
        this.meteorSites.clear();
        this.originalBlocks.clear();
        this.activeCoreBlocks.clear();
        this.decorativeBlocks.clear();
        this.pointsByTeam.clear();
        this.active = true;

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.RED,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" ☄ CHUVA DE METEOROS INICIADA!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 💎 Serão " + TOTAL_METEORS + " meteoros ao longo de 8 minutos!", NamedTextColor.YELLOW));
        Bukkit.broadcast(Component.text(" ⛏ Minere os núcleos de Diamante, Ouro, Detritos e Esmeralda!", NamedTextColor.WHITE));
        Bukkit.broadcast(Component.text(" ⭐ Cada núcleo dá +" + TeamManager.POINTS_METEOR_CORE + " pts (Núcleo Central: +" + TeamManager.POINTS_METEOR_CENTRAL_CORE + " pts)!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.RECORDS, 0.7f, 0.9f);
        }

        // Lança imediatamente o 1º meteoro
        if (optionalFirstImpactLocation != null) {
            spawnMeteorAt(optionalFirstImpactLocation);
        } else {
            spawnNextRandomMeteor();
        }

        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
        return true;
    }

    public boolean forceNextMeteor() {
        if (!active || spawnedCount >= TOTAL_METEORS) {
            return false;
        }
        this.secondsUntilNextMeteor = METEOR_INTERVAL_SECONDS;
        return spawnNextRandomMeteor();
    }

    private boolean spawnNextRandomMeteor() {
        if (!active || world == null || spawnedCount >= TOTAL_METEORS) {
            return false;
        }
        findSafeImpactLocationAsync(world, 0, target -> {
            if (active && target != null && spawnedCount < TOTAL_METEORS) {
                spawnMeteorAt(target);
            }
        });
        return true;
    }

    private void spawnMeteorAt(Location impactCenter) {
        if (!active || impactCenter == null || impactCenter.getWorld() == null) {
            return;
        }
        World w = impactCenter.getWorld();
        int bx = impactCenter.getBlockX();
        int bz = impactCenter.getBlockZ();
        int by = findSafeSurfaceY(w, bx, bz);
        Location exactCenter = new Location(w, bx, by, bz);

        // Pre-carrega assincronamente todos os 1-4 chunks da cratera durante a animacao de queda (zero lag!)
        for (int chunkX = (bx - CRATER_RADIUS - 1) >> 4; chunkX <= (bx + CRATER_RADIUS + 1) >> 4; chunkX++) {
            for (int chunkZ = (bz - CRATER_RADIUS - 1) >> 4; chunkZ <= (bz + CRATER_RADIUS + 1) >> 4; chunkZ++) {
                if (!w.isChunkLoaded(chunkX, chunkZ)) {
                    w.getChunkAtAsync(chunkX, chunkZ);
                }
            }
        }

        spawnedCount++;
        int idx = spawnedCount;
        MeteorSite site = new MeteorSite(idx, exactCenter, 14);
        meteorSites.add(site);

        Bukkit.broadcast(Component.text("☄ [METEORO #" + idx + "/" + TOTAL_METEORS + "] ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("Um meteoro está caindo em ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                .append(Component.text(formatCoords(exactCenter), NamedTextColor.AQUA, TextDecoration.BOLD))
                .append(Component.text("! Corra para minerar os núcleos!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));

        XaeroWaypointUtil.broadcastWaypoint("Meteoro-" + idx, "M" + idx, exactCenter, XaeroWaypointUtil.COLOR_RED);

        // Animacao curta de queda (1.6s = 16 passos de 2 ticks) antes do impacto real
        final int totalSteps = 16;
        final int[] step = {0};
        BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!active) {
                if (holder[0] != null) holder[0].cancel();
                return;
            }
            int s = step[0]++;
            if (s < totalSteps) {
                if (isChunkEntitiesReady(w, bx, bz)) {
                    double frac = 1.0 - ((double) s / totalSteps);
                    double py = by + 1.0 + (frac * 38.0);
                    double px = bx + 0.5 + (frac * 12.0);
                    double pz = bz + 0.5 + (frac * 8.0);
                    w.spawnParticle(Particle.FLAME, px, py, pz, 16, 0.7, 0.7, 0.7, 0.04);
                    w.spawnParticle(Particle.LAVA, px, py, pz, 6, 0.5, 0.5, 0.5, 0.02);
                    w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, px, py + 1.0, pz, 5, 0.4, 0.4, 0.4, 0.01);
                }
                return;
            }
            if (holder[0] != null) {
                holder[0].cancel();
                activeFallTasks.remove(holder[0]);
            }
            buildMeteorCraterAndCores(site);
            updateAllCompasses();
        }, 1L, 2L);
        activeFallTasks.add(holder[0]);
    }

    private void buildMeteorCraterAndCores(MeteorSite site) {
        if (!active || site.impacted) {
            return;
        }
        site.impacted = true;
        Location c = site.center;
        World w = c.getWorld();
        if (w == null) {
            return;
        }
        int cx = c.getBlockX();
        int cy = c.getBlockY();
        int cz = c.getBlockZ();

        // Garante chunks da cratera carregados
        for (int chunkX = (cx - CRATER_RADIUS - 1) >> 4; chunkX <= (cx + CRATER_RADIUS + 1) >> 4; chunkX++) {
            for (int chunkZ = (cz - CRATER_RADIUS - 1) >> 4; chunkZ <= (cz + CRATER_RADIUS + 1) >> 4; chunkZ++) {
                if (!w.isChunkLoaded(chunkX, chunkZ)) {
                    w.getChunkAt(chunkX, chunkZ).load();
                }
            }
        }

        // Efeitos de impacto (sem dano de blocos vanilla)
        w.strikeLightningEffect(c.clone().add(0.5, 0.5, 0.5));
        w.spawnParticle(Particle.EXPLOSION_EMITTER, cx + 0.5, cy + 1.0, cz + 0.5, 2, 1.2, 0.6, 1.2, 0.0);
        w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.BLOCKS, 2.0f, 0.75f);

        ThreadLocalRandom rng = ThreadLocalRandom.current();

        // 1. Esculpe cratera rasa (raio 5, profundidade max 3) preservando qualquer TileEntity por seguranca
        for (int dx = -CRATER_RADIUS; dx <= CRATER_RADIUS; dx++) {
            for (int dz = -CRATER_RADIUS; dz <= CRATER_RADIUS; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist > CRATER_RADIUS + 0.3) {
                    continue;
                }
                int depth = (dist <= 2.2) ? 2 : (dist <= 3.8 ? 1 : 0);

                // Limpa blocos acima ate +4 para abrir a cratera
                for (int dy = 1; dy <= 4; dy++) {
                    Block b = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (!b.getType().isAir() && canModifyBlock(b)) {
                        setMeteorBlock(b, Material.AIR, false);
                    }
                }
                // Escava o interior
                for (int dy = 0; dy > -depth; dy--) {
                    Block b = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (canModifyBlock(b)) {
                        setMeteorBlock(b, Material.AIR, false);
                    }
                }
                // Reveste o piso da cratera com pedra vulcanica decorativa
                Block floor = w.getBlockAt(cx + dx, cy - depth, cz + dz);
                if (canModifyBlock(floor)) {
                    Material craterMat;
                    double r = rng.nextDouble();
                    if (r < 0.45) craterMat = Material.BLACKSTONE;
                    else if (r < 0.70) craterMat = Material.BASALT;
                    else if (r < 0.88) craterMat = Material.MAGMA_BLOCK;
                    else craterMat = Material.CRYING_OBSIDIAN;
                    setMeteorBlock(floor, craterMat, true);
                }
            }
        }

        // 2. Coloca os 14 blocos de Nucleo mineraveis no centro da cratera
        int[][] coreOffsets = {
                {0, 0, 0},   // 0: Nucleo Central (EMERALD_BLOCK, +5 pts)
                {1, -1, 0}, {-1, -1, 0}, // 1..2: ANCIENT_DEBRIS (+3 pts)
                {0, -1, 1}, {0, -1, -1}, {1, -1, 1}, {-1, -1, -1}, {1, -1, -1}, {-1, -1, 1}, // 3..8: DEEPSLATE_DIAMOND_ORE (+3 pts)
                {0, -1, 0}, {2, -1, 0}, {-2, -1, 0}, {0, -1, 2}, {0, -1, -2} // 9..13: GOLD_BLOCK / DEEPSLATE_GOLD_ORE (+3 pts)
        };

        int actualCores = 0;
        for (int i = 0; i < coreOffsets.length; i++) {
            int[] off = coreOffsets[i];
            Block b = w.getBlockAt(cx + off[0], cy + off[1], cz + off[2]);
            if (!canModifyBlock(b)) {
                continue;
            }
            Material coreMat;
            int pts;
            String label;
            if (i == 0) {
                coreMat = Material.EMERALD_BLOCK;
                pts = TeamManager.POINTS_METEOR_CENTRAL_CORE;
                label = "Núcleo Central do Meteoro";
            } else if (i <= 2) {
                coreMat = Material.ANCIENT_DEBRIS;
                pts = TeamManager.POINTS_METEOR_CORE;
                label = "Núcleo de Detritos Ancestrais";
            } else if (i <= 8) {
                coreMat = Material.DEEPSLATE_DIAMOND_ORE;
                pts = TeamManager.POINTS_METEOR_CORE;
                label = "Núcleo de Diamante";
            } else {
                coreMat = (i % 2 == 0) ? Material.GOLD_BLOCK : Material.DEEPSLATE_GOLD_ORE;
                pts = TeamManager.POINTS_METEOR_CORE;
                label = "Núcleo de Ouro";
            }

            setMeteorBlock(b, coreMat, false);
            Location bLoc = b.getLocation();
            decorativeBlocks.remove(bLoc);
            activeCoreBlocks.put(bLoc, new CoreNode(site, pts, label));
            actualCores++;
        }

        site.remainingCores = actualCores;
        spawnOrUpdateHologram(site);
    }

    public boolean handleCoreBlockBroken(Player player, Block block) {
        if (!active || player == null || block == null) {
            return false;
        }
        Location loc = block.getLocation();
        CoreNode node = activeCoreBlocks.get(loc);
        if (node == null) {
            return false;
        }

        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team == null) {
            player.sendActionBar(Component.text("☄ Você precisa pertencer a um time (/team) para minerar núcleos de meteoro!", NamedTextColor.RED));
            return false; // Chamador cancela o evento
        }

        activeCoreBlocks.remove(loc);
        MeteorSite site = node.site();
        site.remainingCores = Math.max(0, site.remainingCores - 1);

        teamManager.awardTeamPoints(team, node.points(), node.displayName() + " (Meteoro #" + site.index + ")");
        String teamKey = team.getName().toLowerCase(Locale.ROOT);
        pointsByTeam.merge(teamKey, node.points(), Integer::sum);

        player.sendActionBar(Component.text("☄ [+" + node.points() + " pts] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(node.displayName() + " minerado! ", NamedTextColor.YELLOW))
                .append(Component.text("(" + site.remainingCores + "/" + site.totalCores + " restantes)", NamedTextColor.GRAY)));
        player.playSound(block.getLocation(), Sound.BLOCK_AMETHYST_CLUSTER_BREAK, SoundCategory.BLOCKS, 1.0f, 1.25f);
        if (block.getWorld() != null) {
            block.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING,
                    block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5,
                    12, 0.3, 0.3, 0.3, 0.08);
        }

        spawnOrUpdateHologram(site);

        if (site.remainingCores == 0) {
            Bukkit.broadcast(Component.text("☄ [Meteoros] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text("Todos os núcleos do ", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("Meteoro #" + site.index, NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(" foram minerados!", NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false)));
            updateAllCompasses();
        }
        return true;
    }

    private void tickSecond() {
        if (!active) {
            return;
        }
        secondsRemaining--;

        if (spawnedCount < TOTAL_METEORS) {
            secondsUntilNextMeteor--;
            if (secondsUntilNextMeteor <= 0) {
                secondsUntilNextMeteor = METEOR_INTERVAL_SECONDS;
                spawnNextRandomMeteor();
            }
        }

        if (bossBar != null) {
            bossBar.name(buildBossBarTitle());
            bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) secondsRemaining / EVENT_DURATION_SECONDS)));
        }

        // Particulas leves e holograma nos meteoros com chunks carregados
        for (MeteorSite site : meteorSites) {
            if (!site.impacted || site.remainingCores <= 0) {
                continue;
            }
            Location c = site.center;
            if (isChunkEntitiesReady(c.getWorld(), c.getBlockX(), c.getBlockZ())) {
                c.getWorld().spawnParticle(Particle.FLAME, c.getX() + 0.5, c.getY() + 0.8, c.getZ() + 0.5, 5, 1.4, 0.5, 1.4, 0.02);
                spawnOrUpdateHologram(site);
            }
        }

        compassTickCounter++;
        if (compassTickCounter >= 3) {
            compassTickCounter = 0;
            updateAllCompasses();
        }

        // Encerra mais cedo se todos os 4 meteoros cairam e todos os nucleos ja foram minerados
        if (spawnedCount >= TOTAL_METEORS && allImpacted() && activeCoreBlocks.isEmpty()) {
            finishEventWithSummary();
            return;
        }

        if (secondsRemaining <= 0) {
            finishEventWithSummary();
        }
    }

    private boolean allImpacted() {
        for (MeteorSite site : meteorSites) {
            if (!site.impacted) {
                return false;
            }
        }
        return true;
    }

    private void finishEventWithSummary() {
        Map<String, Integer> snapshotPoints = new HashMap<>(pointsByTeam);
        stopEvent(false);

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" ☄ CHUVA DE METEOROS ENCERRADA!", NamedTextColor.GOLD, TextDecoration.BOLD));
        if (snapshotPoints.isEmpty()) {
            Bukkit.broadcast(Component.text(" Nenhum núcleo foi minerado durante o evento.", NamedTextColor.GRAY));
        } else {
            Bukkit.broadcast(Component.text(" 🏆 Pontos conquistados pelos times:", NamedTextColor.YELLOW));
            snapshotPoints.entrySet().stream()
                    .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                    .limit(5)
                    .forEach(entry -> {
                        Team t = teamManager.getTeamByName(entry.getKey());
                        Component tag = t != null ? t.getFormattedTag() : Component.text("[" + entry.getKey() + "]", NamedTextColor.WHITE);
                        String name = t != null ? t.getName() : entry.getKey();
                        Bukkit.broadcast(Component.text("  • ", NamedTextColor.GRAY)
                                .append(tag)
                                .append(Component.text(" " + name + ": ", NamedTextColor.WHITE, TextDecoration.BOLD))
                                .append(Component.text("+" + entry.getValue() + " pts", NamedTextColor.GOLD, TextDecoration.BOLD)));
                    });
        }
        Bukkit.broadcast(Component.text(" ♻ Todas as crateras foram restauradas ao terreno original.", NamedTextColor.GREEN));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.RED, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());
    }

    public void stopEvent(boolean broadcastCancel) {
        this.active = false;
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        for (BukkitTask t : activeFallTasks) {
            if (t != null) {
                t.cancel();
            }
        }
        activeFallTasks.clear();

        // Remove hologramas
        for (MeteorSite site : meteorSites) {
            if (site.hologramId != null) {
                Entity e = Bukkit.getEntity(site.hologramId);
                if (e != null) {
                    e.remove();
                }
                site.hologramId = null;
            }
        }

        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.METEOR_SHOWER);
        }

        // 1. Coleta jogadores perto de qualquer cratera antes de restaurar
        List<Player> playersNearCraters = new ArrayList<>();
        if (world != null && !meteorSites.isEmpty()) {
            for (Player p : world.getPlayers()) {
                Location pLoc = p.getLocation();
                for (MeteorSite site : meteorSites) {
                    if (Math.abs(pLoc.getBlockX() - site.center.getBlockX()) <= CRATER_RADIUS + 3
                            && Math.abs(pLoc.getBlockZ() - site.center.getBlockZ()) <= CRATER_RADIUS + 3) {
                        playersNearCraters.add(p);
                        break;
                    }
                }
            }
        }

        // 2. Restaura blocos originais (solidos primeiro, depois nao-solidos)
        for (Map.Entry<Location, BlockData> entry : originalBlocks.entrySet()) {
            if (entry.getValue().getMaterial().isSolid()) {
                Location loc = entry.getKey();
                World w = loc.getWorld();
                if (w != null) {
                    if (!w.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
                        w.getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4).load();
                    }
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

        // 3. Eleva jogadores que ficaram presos/soterrados apos a restauracao
        if (world != null) {
            for (Player p : playersNearCraters) {
                if (!p.isOnline() || p.isDead() || !world.equals(p.getWorld())) {
                    continue;
                }
                Location cur = p.getLocation();
                Block feet = cur.getBlock();
                Block head = cur.clone().add(0, 1, 0).getBlock();
                int surfaceY = world.getHighestBlockYAt(cur.getBlockX(), cur.getBlockZ());
                if (!feet.isPassable() || !head.isPassable() || cur.getBlockY() <= surfaceY) {
                    int safeY = Math.max(surfaceY, cur.getBlockY());
                    int maxY = world.getMaxHeight() - 2;
                    while (safeY < maxY) {
                        Block b1 = world.getBlockAt(cur.getBlockX(), safeY + 1, cur.getBlockZ());
                        Block b2 = world.getBlockAt(cur.getBlockX(), safeY + 2, cur.getBlockZ());
                        if (b1.isPassable() && b2.isPassable()
                                && b1.getType() != Material.LAVA && b2.getType() != Material.LAVA) {
                            break;
                        }
                        safeY++;
                    }
                    p.setFallDistance(0f);
                    p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, 4, false, false, false));
                    p.teleport(new Location(world, cur.getX(), safeY + 1.1, cur.getZ(), cur.getYaw(), cur.getPitch()));
                }
            }
        }

        originalBlocks.clear();
        activeCoreBlocks.clear();
        decorativeBlocks.clear();
        meteorSites.clear();
        pointsByTeam.clear();

        if (broadcastCancel) {
            Bukkit.broadcast(Component.text("☄ [Meteoros] ", NamedTextColor.RED, TextDecoration.BOLD)
                    .append(Component.text("A Chuva de Meteoros foi encerrada e todas as crateras foram restauradas!", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.BOLD, false)));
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
        updateCompassForPlayer(player);
    }

    public void onChunkEntitiesLoaded(Chunk chunk) {
        if (!active || chunk == null || world == null || !world.equals(chunk.getWorld())) {
            return;
        }
        Set<UUID> validIds = new HashSet<>();
        for (MeteorSite s : meteorSites) {
            if (s.hologramId != null) {
                validIds.add(s.hologramId);
            }
        }
        for (Entity e : chunk.getEntities()) {
            if (e.getPersistentDataContainer().has(meteorHoloKey, PersistentDataType.BYTE)
                    && !validIds.contains(e.getUniqueId())) {
                e.remove();
            }
        }
        for (MeteorSite s : meteorSites) {
            if (s.impacted
                    && chunk.getX() == (s.center.getBlockX() >> 4)
                    && chunk.getZ() == (s.center.getBlockZ() >> 4)) {
                spawnOrUpdateHologram(s);
            }
        }
    }

    private void updateAllCompasses() {
        if (!active || compassManager == null) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            updateCompassForPlayer(p);
        }
    }

    private void updateCompassForPlayer(Player player) {
        if (!active || compassManager == null || player == null || meteorSites.isEmpty()) {
            return;
        }
        MeteorSite nearest = findNearestActiveSite(player.getLocation());
        if (nearest == null) {
            return;
        }
        String label = "Meteoro #" + nearest.index + " (" + nearest.remainingCores + " núcleos)";
        compassManager.giveOrUpdatePlayerCompass(player, CompassEventType.METEOR_SHOWER, nearest.center, label);
    }

    private MeteorSite findNearestActiveSite(Location from) {
        MeteorSite best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (MeteorSite site : meteorSites) {
            if (site.remainingCores <= 0) {
                continue;
            }
            if (from != null && from.getWorld() != null && from.getWorld().equals(site.center.getWorld())) {
                double dSq = from.distanceSquared(site.center);
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    best = site;
                }
            } else if (best == null) {
                best = site;
            }
        }
        if (best == null && !meteorSites.isEmpty()) {
            best = meteorSites.get(meteorSites.size() - 1);
        }
        return best;
    }

    private void spawnOrUpdateHologram(MeteorSite site) {
        Location c = site.center;
        World w = c.getWorld();
        if (w == null || !isChunkEntitiesReady(w, c.getBlockX(), c.getBlockZ())) {
            return;
        }
        Location holoLoc = new Location(w, c.getBlockX() + 0.5, c.getBlockY() + 2.8, c.getBlockZ() + 0.5);
        TextDisplay holo = null;
        if (site.hologramId != null) {
            Entity e = Bukkit.getEntity(site.hologramId);
            if (e instanceof TextDisplay td && td.isValid()) {
                holo = td;
            }
        }
        if (holo == null) {
            holo = w.spawn(holoLoc, TextDisplay.class, td -> {
                td.setBillboard(Display.Billboard.CENTER);
                td.setShadowed(true);
                td.setSeeThrough(true);
                td.setPersistent(false);
                td.setBackgroundColor(Color.fromARGB(160, 25, 10, 10));
                td.getPersistentDataContainer().set(meteorHoloKey, PersistentDataType.BYTE, (byte) 1);
            });
            site.hologramId = holo.getUniqueId();
        }
        if (site.remainingCores > 0) {
            holo.text(
                    Component.text("☄ METEORO #" + site.index, NamedTextColor.RED, TextDecoration.BOLD)
                            .append(Component.newline())
                            .append(Component.text("⛏ Núcleos restantes: ", NamedTextColor.GRAY))
                            .append(Component.text(site.remainingCores + "/" + site.totalCores, NamedTextColor.GOLD, TextDecoration.BOLD))
            );
        } else {
            holo.text(
                    Component.text("✔ METEORO #" + site.index + " ESGOTADO", NamedTextColor.GREEN, TextDecoration.BOLD)
            );
        }
    }

    private void setMeteorBlock(Block b, Material newMat, boolean decorative) {
        Location loc = b.getLocation();
        originalBlocks.computeIfAbsent(loc, k -> b.getBlockData().clone());
        b.setType(newMat, false);
        if (decorative) {
            decorativeBlocks.add(loc);
        }
    }

    private boolean canModifyBlock(Block b) {
        Material type = b.getType();
        if (type == Material.BEDROCK || type == Material.BARRIER || type == Material.END_PORTAL_FRAME
                || type == Material.END_PORTAL || type == Material.NETHER_PORTAL) {
            return false;
        }
        return !(b.getState() instanceof TileState);
    }

    private void findSafeImpactLocationAsync(World w, int attempt, java.util.function.Consumer<Location> callback) {
        if (!active || !plugin.isEnabled()) {
            return;
        }
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        int x = spawn.getBlockX() + 200 + (spawnedCount * 90);
        int z = spawn.getBlockZ() + 200;

        if (attempt < 25) {
            for (int tries = 0; tries < 25; tries++) {
                double angle = rng.nextDouble(0, Math.PI * 2);
                double dist = rng.nextDouble(MIN_SPAWN_RADIUS, MAX_SPAWN_RADIUS);
                int candX = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
                int candZ = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);

                if (isLocationUnsafeForCrater(w, candX, candZ)) {
                    continue;
                }
                boolean tooClose = false;
                for (MeteorSite s : meteorSites) {
                    if (Math.hypot(candX - s.center.getBlockX(), candZ - s.center.getBlockZ()) < 80.0) {
                        tooClose = true;
                        break;
                    }
                }
                if (!tooClose) {
                    x = candX;
                    z = candZ;
                    break;
                }
            }
        }

        final int fx = x, fz = z;
        w.getChunkAtAsync(fx >> 4, fz >> 4).thenAccept(chunk -> {
            if (!active || !plugin.isEnabled()) {
                return;
            }
            int y = findSafeSurfaceY(w, fx, fz);
            Block ground = w.getBlockAt(fx, y, fz);
            boolean invalid = ground.getType() == Material.LAVA
                    || (attempt < 15 && ground.isLiquid())
                    || hasNearbyTileEntities(w, fx, y, fz);
            if (invalid && attempt < 25) {
                findSafeImpactLocationAsync(w, attempt + 1, callback);
                return;
            }
            callback.accept(new Location(w, fx, y, fz));
        });
    }

    private boolean isLocationUnsafeForCrater(World w, int x, int z) {
        Location probe = new Location(w, x, 64, z);
        if (zoneManager != null && (zoneManager.isBuildProtected(probe) || zoneManager.isPvpBlocked(probe))) {
            return true;
        }
        if (baseManager != null) {
            for (BaseManager.TeamBase base : baseManager.getAllBases()) {
                if (w.getName().equalsIgnoreCase(base.getWorldName())) {
                    if (Math.abs(x - base.getCenterX()) <= BaseManager.BASE_RADIUS + CRATER_RADIUS + 15
                            && Math.abs(z - base.getCenterZ()) <= BaseManager.BASE_RADIUS + CRATER_RADIUS + 15) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasNearbyTileEntities(World w, int cx, int cy, int cz) {
        for (int dx = -CRATER_RADIUS; dx <= CRATER_RADIUS; dx += 2) {
            for (int dz = -CRATER_RADIUS; dz <= CRATER_RADIUS; dz += 2) {
                for (int dy = -2; dy <= 3; dy++) {
                    if (w.getBlockAt(cx + dx, cy + dy, cz + dz).getState() instanceof TileState) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public Location computeLocationInFrontOf(Player player) {
        World w = player.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) {
            return null;
        }
        Vector dir = player.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.001) {
            dir = new Vector(0, 0, 1);
        } else {
            dir.normalize().multiply(14.0);
        }
        int x = player.getLocation().getBlockX() + (int) Math.round(dir.getX());
        int z = player.getLocation().getBlockZ() + (int) Math.round(dir.getZ());
        int y = findSafeSurfaceY(w, x, z);
        return new Location(w, x, y, z);
    }

    private Component buildBossBarTitle() {
        return Component.text("☄ CHUVA DE METEOROS ", NamedTextColor.RED, TextDecoration.BOLD)
                .append(Component.text("[" + spawnedCount + "/" + TOTAL_METEORS + "] ", NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text("| ⛏ " + activeCoreBlocks.size() + " núcleos ", NamedTextColor.YELLOW))
                .append(Component.text("| ⏳ " + formatTime(secondsRemaining), NamedTextColor.WHITE));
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

    private boolean isChunkEntitiesReady(World w, int blockX, int blockZ) {
        int cx = blockX >> 4;
        int cz = blockZ >> 4;
        return w != null && w.isChunkLoaded(cx, cz) && w.getChunkAt(cx, cz).isEntitiesLoaded();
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
