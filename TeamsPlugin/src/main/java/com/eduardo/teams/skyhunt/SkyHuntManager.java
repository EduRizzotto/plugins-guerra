package com.eduardo.teams.skyhunt;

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
import org.bukkit.Color;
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
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Evento Caca aos Alvos Aereos (/alvos):
 * - Gera uma grande Arena / Observatorio de Arqueiros (25x16x25) com 4 Torres de Tiro elevadas com escadas,
 *   farol central iluminado e 2 baus de municao gratuita (arcos e flechas).
 * - Durante 8 minutos, Phantoms Dourados Gigantes (nao queimam no sol e orbitam acima da arena!) voam pelo ceu.
 * - Phantom Dourado comum: +4 pts + minerios 3x.
 * - Phantom Imperador Dourado (a cada 2 min): +18 pts + Diamantes 3x + Arco encantado.
 * - Ao terminar, mostra o ranking dos times, remove os Phantoms e restaura 100% da Arena.
 */
public class SkyHuntManager {

    public static final int EVENT_DURATION_SECONDS = 8 * 60; // 8 minutos
    public static final int ARENA_RADIUS = 12;
    public static final int DESIRED_ACTIVE_PHANTOMS = 8;
    public static final int BOSS_SPAWN_INTERVAL_SECONDS = 120; // A cada 2 minutos
    public static final int MIN_SPAWN_RADIUS = 180;
    public static final int MAX_SPAWN_RADIUS = 850;

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private EventCompassManager compassManager;
    private ZoneManager zoneManager;
    private BaseManager baseManager;

    private final NamespacedKey normalPhantomKey;
    private final NamespacedKey bossPhantomKey;
    private final NamespacedKey skyHoloKey;

    private boolean active = false;
    private boolean startingAsync = false;
    private World world;
    private Location arenaCenter;
    private int secondsRemaining = 0;
    private int secondsUntilBoss = BOSS_SPAWN_INTERVAL_SECONDS;
    private int totalKilled = 0;
    private int compassTickCounter = 0;

    private UUID hologramId;
    private final Set<UUID> activePhantomIds = new HashSet<>();
    private final Set<Location> ammoChestLocations = new HashSet<>();
    private final Map<String, Integer> pointsByTeam = new HashMap<>();

    private final Map<Location, BlockData> originalBlocks = new LinkedHashMap<>();
    private final Set<Location> protectedBlocks = new HashSet<>();

    private BossBar bossBar;
    private BukkitTask tickTask;

    public SkyHuntManager(TeamsPlugin plugin, TeamManager teamManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.normalPhantomKey = new NamespacedKey(plugin, "skyhunt_phantom");
        this.bossPhantomKey = new NamespacedKey(plugin, "skyhunt_boss_phantom");
        this.skyHoloKey = new NamespacedKey(plugin, "skyhunt_hologram");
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

    public boolean isNormalTarget(Entity e) {
        return e != null && e.getPersistentDataContainer().has(normalPhantomKey, PersistentDataType.BYTE);
    }

    public boolean isBossTarget(Entity e) {
        return e != null && e.getPersistentDataContainer().has(bossPhantomKey, PersistentDataType.BYTE);
    }

    public boolean isProtectedStructureBlock(Block b) {
        return active && b != null && protectedBlocks.contains(normalizeBlockLocation(b.getLocation()));
    }

    public String getStatusSummary() {
        if (startingAsync) {
            return "Construindo o Observatório de Caça Aérea...";
        }
        if (!active) {
            return "Nenhum evento Caça aos Alvos Aéreos ativo no momento.";
        }
        return "Alvos abatidos: " + totalKilled + " | Local: " + formatCoords(arenaCenter) + " | Tempo: " + formatTime(secondsRemaining);
    }

    public boolean startEvent(Location optionalCenter) {
        World overworld = (optionalCenter != null
                && optionalCenter.getWorld() != null
                && optionalCenter.getWorld().getEnvironment() == World.Environment.NORMAL)
                ? optionalCenter.getWorld()
                : getDefaultOverworld();

        if (overworld == null) return false;
        if (active) stopEvent(false);
        if (startingAsync) return false;

        this.startingAsync = true;
        this.world = overworld;

        if (optionalCenter != null) {
            Location fixed = new Location(overworld,
                    optionalCenter.getBlockX(),
                    findSafeSurfaceY(overworld, optionalCenter.getBlockX(), optionalCenter.getBlockZ()),
                    optionalCenter.getBlockZ());
            preloadAndActivateArena(overworld, fixed);
        } else {
            findSafeLocationAsync(overworld, 0, chosen -> {
                if (!plugin.isEnabled()) {
                    this.startingAsync = false;
                    return;
                }
                preloadAndActivateArena(overworld, chosen);
            });
        }
        return true;
    }

    private void preloadAndActivateArena(World w, Location center) {
        List<CompletableFuture<?>> futures = new ArrayList<>();
        int cx = center.getBlockX();
        int cz = center.getBlockZ();
        for (int chunkX = (cx - ARENA_RADIUS - 2) >> 4; chunkX <= (cx + ARENA_RADIUS + 2) >> 4; chunkX++) {
            for (int chunkZ = (cz - ARENA_RADIUS - 2) >> 4; chunkZ <= (cz + ARENA_RADIUS + 2) >> 4; chunkZ++) {
                futures.add(w.getChunkAtAsync(chunkX, chunkZ));
            }
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).thenRun(() ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    this.startingAsync = false;
                    if (!plugin.isEnabled()) return;
                    activateArenaAt(w, center);
                })
        );
    }

    private void activateArenaAt(World w, Location center) {
        this.world = w;
        this.arenaCenter = normalizeBlockLocation(center);
        this.secondsRemaining = EVENT_DURATION_SECONDS;
        this.secondsUntilBoss = BOSS_SPAWN_INTERVAL_SECONDS;
        this.totalKilled = 0;
        this.compassTickCounter = 0;

        this.activePhantomIds.clear();
        this.ammoChestLocations.clear();
        this.pointsByTeam.clear();
        this.originalBlocks.clear();
        this.protectedBlocks.clear();
        this.active = true;

        buildGrandArcherObservatory();
        spawnArenaHologram();
        ensureMinimumPhantoms();

        this.bossBar = BossBar.bossBar(
                buildBossBarTitle(),
                1.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.NOTCHED_10
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(this.bossBar);
        }

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🎯 CAÇA AOS ALVOS AÉREOS INICIADA!", NamedTextColor.YELLOW, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 📍 Arena dos Arqueiros: ", NamedTextColor.GRAY)
                .append(Component.text(formatCoords(this.arenaCenter), NamedTextColor.AQUA, TextDecoration.BOLD)));
        Bukkit.broadcast(Component.text(" 🏹 Suba nas 4 Torres de Tiro (baús de flechas grátis no pátio) e abata os Phantoms Dourados!", NamedTextColor.WHITE));
        Bukkit.broadcast(Component.text(" ⭐ Phantom Dourado: +" + TeamManager.POINTS_SKY_TARGET_NORMAL + " pts | Phantom Imperador: +" + TeamManager.POINTS_SKY_TARGET_BOSS + " pts!", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());

        XaeroWaypointUtil.broadcastWaypoint("Arena-Alvos-Aereos", "AA", this.arenaCenter, XaeroWaypointUtil.COLOR_YELLOW);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.RECORDS, 0.85f, 1.25f);
        }

        if (compassManager != null) {
            compassManager.giveOrUpdateAllPlayers(CompassEventType.SKY_HUNT, this.arenaCenter, "Arena de Alvos Aéreos");
        }
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
    }

    private void ensureMinimumPhantoms() {
        if (!active || world == null || arenaCenter == null) return;
        // CRITICO: nunca checa/spawna Phantoms enquanto o chunk da arena estiver descarregado,
        // senao Bukkit.getEntity(id) retorna null e spawna 10 Phantoms novos por segundo infinitamente!
        if (!isChunkLoaded(arenaCenter) || !arenaCenter.getChunk().isEntitiesLoaded()) {
            return;
        }

        // Sincroniza IDs vivos reais na area para evitar qualquer duplicacao ou acumulo
        int liveNormals = 0;
        for (Entity nearby : world.getNearbyEntities(arenaCenter, 50.0, 64.0, 50.0)) {
            if (nearby instanceof Phantom ph && ph.isValid() && !ph.isDead()) {
                if (isNormalTarget(ph)) {
                    activePhantomIds.add(ph.getUniqueId());
                    liveNormals++;
                } else if (isBossTarget(ph)) {
                    activePhantomIds.add(ph.getUniqueId());
                }
            }
        }

        activePhantomIds.removeIf(id -> {
            Entity e = Bukkit.getEntity(id);
            return e == null || !e.isValid() || e.isDead();
        });

        int missing = DESIRED_ACTIVE_PHANTOMS - liveNormals;
        for (int i = 0; i < missing; i++) {
            spawnTargetPhantom(false);
        }
    }

    private void spawnTargetPhantom(boolean boss) {
        if (world == null || arenaCenter == null) return;
        if (!isChunkLoaded(arenaCenter) || !arenaCenter.getChunk().isEntitiesLoaded()) {
            return;
        }
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double angle = rng.nextDouble(0, Math.PI * 2);
        double dist = rng.nextDouble(8.0, 22.0);
        double height = boss ? 22.0 : rng.nextDouble(14.0, 25.0);
        Location spawnLoc = arenaCenter.clone().add(0.5 + Math.cos(angle) * dist, height, 0.5 + Math.sin(angle) * dist);
        Location anchorLoc = arenaCenter.clone().add(0.5, boss ? 21.0 : 17.0, 0.5);

        Phantom phantom = world.spawn(spawnLoc, Phantom.class, p -> {
            p.setShouldBurnInDay(false);
            p.setGlowing(true);
            p.setPersistent(false);
            p.setRemoveWhenFarAway(false);
            p.setAnchorLocation(anchorLoc);
            p.setSize(boss ? 6 : 2);
            p.getPersistentDataContainer().set(boss ? bossPhantomKey : normalPhantomKey, PersistentDataType.BYTE, (byte) 1);

            AttributeInstance scale = p.getAttribute(Attribute.SCALE);
            if (scale != null) {
                scale.setBaseValue(boss ? 3.2 : 1.9);
            }
            AttributeInstance maxHp = p.getAttribute(Attribute.MAX_HEALTH);
            if (maxHp != null) {
                double hp = boss ? 60.0 : 18.0;
                maxHp.setBaseValue(hp);
                p.setHealth(hp);
            }
            if (boss) {
                p.customName(Component.text("👑 PHANTOM IMPERADOR DOURADO (+" + TeamManager.POINTS_SKY_TARGET_BOSS + " pts)", NamedTextColor.GOLD, TextDecoration.BOLD));
            } else {
                p.customName(Component.text("🦅 Phantom Dourado (+" + TeamManager.POINTS_SKY_TARGET_NORMAL + " pts)", NamedTextColor.YELLOW, TextDecoration.BOLD));
            }
            p.setCustomNameVisible(true);
        });
        activePhantomIds.add(phantom.getUniqueId());

        if (boss) {
            Bukkit.broadcast(Component.text("👑 [Alvos Aéreos] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("Um PHANTOM IMPERADOR DOURADO gigante apareceu nos céus da Arena (+", NamedTextColor.YELLOW))
                    .append(Component.text(TeamManager.POINTS_SKY_TARGET_BOSS + " pts", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(")!", NamedTextColor.YELLOW)));
            world.playSound(arenaCenter, Sound.ENTITY_ENDER_DRAGON_FLAP, SoundCategory.HOSTILE, 3.0f, 0.8f);
        }
    }

    public void handleTargetKilled(Entity entity, Player killer, List<ItemStack> drops) {
        if (!active || entity == null) return;
        boolean isBoss = isBossTarget(entity);
        boolean isNormal = isNormalTarget(entity);
        if (!isBoss && !isNormal) return;

        activePhantomIds.remove(entity.getUniqueId());
        totalKilled++;
        drops.clear();

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (isBoss) {
            // Loot do Phantom Imperador (minerios 3x!)
            drops.add(new ItemStack(Material.DIAMOND, 12));             // 3x
            drops.add(new ItemStack(Material.GOLD_INGOT, 24));          // 3x
            drops.add(new ItemStack(Material.GOLDEN_APPLE, 3));
            drops.add(new ItemStack(Material.EXPERIENCE_BOTTLE, 16));
            ItemStack bow = new ItemStack(Material.BOW, 1);
            ItemMeta bm = bow.getItemMeta();
            if (bm != null) {
                bm.displayName(Component.text("🏹 Arco do Imperador Dourado", NamedTextColor.GOLD, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
                bm.addEnchant(Enchantment.POWER, 3, true);
                bm.addEnchant(Enchantment.UNBREAKING, 3, true);
                bow.setItemMeta(bm);
            }
            drops.add(bow);
        } else {
            // Loot do Phantom comum (minerios 3x!)
            drops.add(new ItemStack(Material.GOLD_INGOT, rng.nextInt(6, 13))); // 6-12 Ouros (3x)
            drops.add(new ItemStack(Material.IRON_INGOT, rng.nextInt(6, 13))); // 6-12 Ferros (3x)
            drops.add(new ItemStack(Material.ARROW, rng.nextInt(8, 17)));
        }

        if (killer == null) return;
        Team team = teamManager.getPlayerTeam(killer.getUniqueId());
        if (team == null) return;

        int pts = isBoss ? TeamManager.POINTS_SKY_TARGET_BOSS : TeamManager.POINTS_SKY_TARGET_NORMAL;
        String label = isBoss ? "Abateu Phantom Imperador Dourado (" + killer.getName() + ")" : "Abateu Phantom Dourado (" + killer.getName() + ")";
        teamManager.awardTeamPoints(team, pts, label);
        pointsByTeam.merge(team.getName().toLowerCase(Locale.ROOT), pts, Integer::sum);

        killer.playSound(killer.getLocation(), isBoss ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_ARROW_HIT_PLAYER, SoundCategory.PLAYERS, 1.0f, 1.3f);
        killer.sendActionBar(Component.text("🎯 [+" + pts + " pts] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(isBoss ? "Phantom Imperador abatido!" : "Alvo aéreo abatido!", NamedTextColor.YELLOW)));

        if (isBoss) {
            Bukkit.broadcast(Component.text("🎯 [Alvos Aéreos] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(team.getFormattedTag())
                    .append(Component.text(" " + killer.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .append(Component.text(" derrubou o Phantom Imperador Dourado (+", NamedTextColor.WHITE))
                    .append(Component.text(TeamManager.POINTS_SKY_TARGET_BOSS + " pts", NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(")!", NamedTextColor.WHITE)));
        }
    }

    private void tickSecond() {
        if (!active) return;
        secondsRemaining--;

        ensureMinimumPhantoms();

        secondsUntilBoss--;
        if (secondsUntilBoss <= 0 && secondsRemaining > 30) {
            if (isChunkLoaded(arenaCenter) && arenaCenter.getChunk().isEntitiesLoaded()) {
                // Limita a no maximo 2 Phantoms Imperadores vivos ao mesmo tempo
                int liveBosses = 0;
                for (Entity nearby : world.getNearbyEntities(arenaCenter, 55.0, 64.0, 55.0)) {
                    if (nearby instanceof Phantom ph && ph.isValid() && !ph.isDead() && isBossTarget(ph)) {
                        liveBosses++;
                    }
                }
                if (liveBosses < 2) {
                    secondsUntilBoss = BOSS_SPAWN_INTERVAL_SECONDS;
                    spawnTargetPhantom(true);
                } else {
                    secondsUntilBoss = 15;
                }
            } else {
                secondsUntilBoss = 10;
            }
        }

        // Mantem todos os Phantoms orbitando perto da Arena e com rastro dourado!
        Location orbitCenter = arenaCenter.clone().add(0.5, 18.0, 0.5);
        for (UUID id : new ArrayList<>(activePhantomIds)) {
            Entity e = Bukkit.getEntity(id);
            if (!(e instanceof Phantom ph) || !ph.isValid() || ph.isDead()) {
                activePhantomIds.remove(id);
                continue;
            }
            ph.setAnchorLocation(orbitCenter);
            Location pLoc = ph.getLocation();
            if (pLoc.getWorld().equals(world)) {
                double distHoriz = Math.hypot(pLoc.getX() - orbitCenter.getX(), pLoc.getZ() - orbitCenter.getZ());
                if (distHoriz > 34.0 || pLoc.getY() < arenaCenter.getY() + 8.0 || pLoc.getY() > arenaCenter.getY() + 34.0) {
                    Vector pull = orbitCenter.toVector().subtract(pLoc.toVector()).normalize().multiply(0.75);
                    ph.setVelocity(pull);
                }
                world.spawnParticle(Particle.END_ROD, pLoc, 2, 0.3, 0.2, 0.3, 0.01);
            }
        }

        // Feixe dourado subindo do farol central
        if (isChunkLoaded(arenaCenter)) {
            world.spawnParticle(Particle.FLAME, arenaCenter.clone().add(0.5, 11.5, 0.5), 6, 0.3, 2.5, 0.3, 0.02);
        }

        updateBossBar();

        compassTickCounter++;
        if (compassTickCounter >= 3) {
            compassTickCounter = 0;
            if (compassManager != null) {
                compassManager.giveOrUpdateAllPlayers(CompassEventType.SKY_HUNT, arenaCenter, "Alvos Aéreos (" + totalKilled + " abatidos)");
            }
        }

        if (secondsRemaining <= 0) {
            finishEventWithSummary();
        }
    }

    private void finishEventWithSummary() {
        Map<String, Integer> snapshot = new HashMap<>(pointsByTeam);
        int kills = totalKilled;
        stopEvent(false);

        Bukkit.broadcast(Component.empty());
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🎯 CAÇA AOS ALVOS AÉREOS ENCERRADA!", NamedTextColor.YELLOW, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text(" 🦅 Total de alvos abatidos: " + kills, NamedTextColor.AQUA));
        if (!snapshot.isEmpty()) {
            snapshot.entrySet().stream()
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
        Bukkit.broadcast(Component.text(" ♻ A Arena dos Arqueiros foi removida e restaurada!", NamedTextColor.GREEN));
        Bukkit.broadcast(Component.text("========================================", NamedTextColor.GOLD, TextDecoration.BOLD));
        Bukkit.broadcast(Component.empty());
    }

    public void stopEvent(boolean announceCancel) {
        if (!active && !startingAsync) return;
        this.active = false;
        this.startingAsync = false;

        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        for (UUID id : new ArrayList<>(activePhantomIds)) {
            Entity e = Bukkit.getEntity(id);
            if (e != null && e.isValid()) e.remove();
        }
        activePhantomIds.clear();

        // Carrega os chunks ao redor da arena antes de varrer para garantir remocao de todos os Phantoms
        if (world != null && arenaCenter != null) {
            int cx = arenaCenter.getBlockX() >> 4;
            int cz = arenaCenter.getBlockZ() >> 4;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    org.bukkit.Chunk ch = world.getChunkAt(cx + dx, cz + dz);
                    if (!ch.isLoaded()) {
                        ch.load();
                    }
                    for (Entity ent : ch.getEntities()) {
                        if (ent instanceof Phantom && (isNormalTarget(ent) || isBossTarget(ent))) {
                            ent.remove();
                        }
                    }
                }
            }
        }

        // Varredura garantida em todos os mundos carregados para nao deixar NENHUM Phantom do evento vivo
        for (World w : Bukkit.getWorlds()) {
            for (Phantom ph : w.getEntitiesByClass(Phantom.class)) {
                if (isNormalTarget(ph) || isBossTarget(ph)) {
                    ph.remove();
                }
            }
        }

        if (hologramId != null) {
            Entity h = Bukkit.getEntity(hologramId);
            if (h != null) h.remove();
            hologramId = null;
        }

        for (Location cLoc : ammoChestLocations) {
            if (cLoc.getWorld() != null && cLoc.getBlock().getState() instanceof Chest ch) {
                ch.getBlockInventory().clear();
            }
        }
        ammoChestLocations.clear();

        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }
        if (compassManager != null) {
            compassManager.removeCompassFromAllPlayers(CompassEventType.SKY_HUNT);
        }

        restoreAllBlocksSafely();
        pointsByTeam.clear();

        if (announceCancel) {
            Bukkit.broadcast(Component.text("🎯 [Alvos Aéreos] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("O evento foi encerrado por um administrador.", NamedTextColor.YELLOW)));
        }
    }

    public void shutdown() {
        stopEvent(false);
    }

    public void handleEntitiesLoad(org.bukkit.Chunk chunk) {
        if (chunk == null) {
            return;
        }
        for (Entity e : chunk.getEntities()) {
            if (e instanceof Phantom && (isNormalTarget(e) || isBossTarget(e))) {
                if (!active || !activePhantomIds.contains(e.getUniqueId())) {
                    e.remove();
                }
            }
        }
    }

    public void handlePlayerJoin(Player player) {
        if (active && bossBar != null && player != null) {
            player.showBossBar(bossBar);
        }
    }

    // =========================================================================
    // CONSTRUCAO DA ARENA / OBSERVATORIO COM 4 TORRES DE ARQUEIRO (25x16x25)
    // =========================================================================

    private void buildGrandArcherObservatory() {
        int cx = arenaCenter.getBlockX();
        int cy = arenaCenter.getBlockY();
        int cz = arenaCenter.getBlockZ();

        // 1. Patio circular pavimentado (raio 12) + limpeza ate altura +16
        for (int dx = -ARENA_RADIUS; dx <= ARENA_RADIUS; dx++) {
            for (int dz = -ARENA_RADIUS; dz <= ARENA_RADIUS; dz++) {
                double dist = Math.hypot(dx, dz);
                if (dist > ARENA_RADIUS + 0.5) continue;

                for (int down = -1; down >= -3; down--) {
                    Block below = world.getBlockAt(cx + dx, cy + down, cz + dz);
                    if (below.getType().isAir() || below.isLiquid()) {
                        setArenaBlock(cx + dx, cy + down, cz + dz, Material.STONE_BRICKS);
                    }
                }

                Material floorMat;
                if (dist <= 2.5) floorMat = Material.GOLD_BLOCK;
                else if (Math.abs(dx) <= 1 || Math.abs(dz) <= 1) floorMat = Material.SMOOTH_QUARTZ;
                else if (dist >= 10.8) floorMat = Material.POLISHED_DEEPSLATE;
                else floorMat = ((dx + dz) % 2 == 0) ? Material.STONE_BRICKS : Material.DEEPSLATE_TILES;
                setArenaBlock(cx + dx, cy, cz + dz, floorMat);

                for (int dy = 1; dy <= 16; dy++) {
                    Block b = world.getBlockAt(cx + dx, cy + dy, cz + dz);
                    if (!b.getType().isAir()) {
                        setArenaBlock(cx + dx, cy + dy, cz + dz, Material.AIR);
                    }
                }

                // Mureta decorativa no perimetro com 4 entradas largas
                boolean isEntrance = Math.abs(dx) <= 2 || Math.abs(dz) <= 2;
                if (dist >= 11.2 && !isEntrance) {
                    setArenaBlock(cx + dx, cy + 1, cz + dz, Material.STONE_BRICK_WALL);
                }
            }
        }

        // 2. Farol / Obelisco Central Dourado (altura 11)
        for (int dy = 1; dy <= 10; dy++) {
            Material m = (dy == 1 || dy == 10) ? Material.GOLD_BLOCK : ((dy % 3 == 0) ? Material.SEA_LANTERN : Material.QUARTZ_PILLAR);
            setArenaBlock(cx, cy + dy, cz, m);
            if (dy <= 2) {
                setArenaBlock(cx + 1, cy + dy, cz, Material.POLISHED_DEEPSLATE);
                setArenaBlock(cx - 1, cy + dy, cz, Material.POLISHED_DEEPSLATE);
                setArenaBlock(cx, cy + dy, cz + 1, Material.POLISHED_DEEPSLATE);
                setArenaBlock(cx, cy + dy, cz - 1, Material.POLISHED_DEEPSLATE);
            }
        }
        setArenaBlock(cx, cy + 11, cz, Material.SEA_LANTERN);

        // 3. 4 Torres de Arqueiro imponentes nos 4 cantos (altura 10 + plataforma 5x5 + escadas!)
        int[][] towers = {{-7, -7}, {7, -7}, {-7, 7}, {7, 7}};
        for (int[] t : towers) {
            buildArcherTower(cx + t[0], cy, cz + t[1], t[0] < 0 ? BlockFace.EAST : BlockFace.WEST);
        }

        // 4. 2 Baus de Municao gratuita (arcos e flechas) ao lado do farol central
        int[][] chests = {{-3, 0}, {3, 0}};
        for (int[] cc : chests) {
            Location cLoc = setArenaBlock(cx + cc[0], cy + 1, cz + cc[1], Material.CHEST);
            if (cLoc != null) {
                ammoChestLocations.add(cLoc);
                if (cLoc.getBlock().getState() instanceof Chest ch) {
                    ch.customName(Component.text("🏹 Munição da Arena Aérea", NamedTextColor.YELLOW, TextDecoration.BOLD));
                    ch.update();
                    Inventory inv = ch.getBlockInventory();
                    inv.clear();
                    for (int i = 0; i < 6; i++) inv.setItem(i, new ItemStack(Material.BOW, 1));
                    for (int i = 9; i < 27; i++) inv.setItem(i, new ItemStack(Material.ARROW, 64));
                }
            }
        }
    }

    private void buildArcherTower(int tx, int baseY, int tz, BlockFace ladderFace) {
        // Coluna estrutural 3x3 oca ate altura 9
        for (int dy = 1; dy <= 9; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    boolean isCorner = Math.abs(dx) == 1 && Math.abs(dz) == 1;
                    boolean isEdge = Math.abs(dx) == 1 || Math.abs(dz) == 1;
                    if (isCorner) {
                        setArenaBlock(tx + dx, baseY + dy, tz + dz, Material.SPRUCE_LOG);
                    } else if (isEdge && dy <= 8) {
                        setArenaBlock(tx + dx, baseY + dy, tz + dz, (dy % 3 == 0) ? Material.GOLD_BLOCK : Material.STONE_BRICKS);
                    }
                }
            }
        }

        // Plataforma de tiro 5x5 no topo (dy = 9) com ameias (dy = 10) e lanternas
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                boolean isBorder = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                boolean isCorner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
                setArenaBlock(tx + dx, baseY + 9, tz + dz, isBorder ? Material.POLISHED_DEEPSLATE : Material.SPRUCE_PLANKS);
                if (isCorner) {
                    setArenaBlock(tx + dx, baseY + 10, tz + dz, Material.GOLD_BLOCK);
                    setArenaBlock(tx + dx, baseY + 11, tz + dz, Material.SEA_LANTERN);
                } else if (isBorder && (dx + dz) % 2 == 0) {
                    setArenaBlock(tx + dx, baseY + 10, tz + dz, Material.STONE_BRICK_WALL);
                }
            }
        }

        // Escada de mao externa virada para o centro do patio (para subir facilmente!)
        int ladX = tx + (ladderFace == BlockFace.EAST ? 2 : -2);
        int wallX = tx + (ladderFace == BlockFace.EAST ? 1 : -1);
        // Garante que a parede de suporte atras da escada exista ate o topo e abertura no topo
        setArenaBlock(ladX, baseY + 9, tz, Material.AIR);
        setArenaBlock(ladX, baseY + 10, tz, Material.AIR);
        for (int dy = 1; dy <= 9; dy++) {
            setArenaBlock(wallX, baseY + dy, tz, Material.SPRUCE_PLANKS);
            Location ladLoc = setArenaBlock(ladX, baseY + dy, tz, Material.LADDER);
            if (ladLoc != null && ladLoc.getBlock().getBlockData() instanceof Ladder ladder) {
                ladder.setFacing(ladderFace);
                ladLoc.getBlock().setBlockData(ladder, false);
            }
        }
    }

    private void spawnArenaHologram() {
        TextDisplay td = world.spawn(arenaCenter.clone().add(0.5, 13.0, 0.5), TextDisplay.class, h -> {
            h.setBillboard(Display.Billboard.CENTER);
            h.setShadowed(true);
            h.setSeeThrough(true);
            h.setPersistent(false);
            h.setBackgroundColor(Color.fromARGB(170, 45, 35, 5));
            h.getPersistentDataContainer().set(skyHoloKey, PersistentDataType.BYTE, (byte) 1);
            h.text(Component.text("🎯 OBSERVATÓRIO — CAÇA AOS ALVOS AÉREOS", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("Abata os Phantoms Dourados nos céus (+4 / +18 pts)!", NamedTextColor.YELLOW)));
        });
        this.hologramId = td.getUniqueId();
    }

    private Location setArenaBlock(int x, int y, int z, Material mat) {
        Block b = world.getBlockAt(x, y, z);
        if (!canModifyBlock(b)) return null;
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

    private void restoreAllBlocksSafely() {
        if (originalBlocks.isEmpty()) return;
        List<Player> nearbyPlayers = new ArrayList<>();
        if (world != null && arenaCenter != null) {
            for (Player p : world.getPlayers()) {
                if (p.getLocation().distanceSquared(arenaCenter) <= (ARENA_RADIUS + 4) * (ARENA_RADIUS + 4)) {
                    nearbyPlayers.add(p);
                }
            }
        }
        for (Map.Entry<Location, BlockData> entry : originalBlocks.entrySet()) {
            Location loc = entry.getKey();
            if (loc.getWorld() != null) {
                if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
                    loc.getWorld().getChunkAt(loc.getBlockX() >> 4, loc.getBlockZ() >> 4).load();
                }
                loc.getBlock().setBlockData(entry.getValue(), false);
            }
        }
        for (Player p : nearbyPlayers) {
            if (p.isOnline() && !p.isDead() && world.equals(p.getWorld())) {
                int safeY = world.getHighestBlockYAt(p.getLocation().getBlockX(), p.getLocation().getBlockZ()) + 1;
                p.setFallDistance(0f);
                p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 4, false, false, false));
                p.teleport(new Location(world, p.getLocation().getX(), safeY + 0.5, p.getLocation().getZ(), p.getLocation().getYaw(), p.getLocation().getPitch()));
            }
        }
        originalBlocks.clear();
        protectedBlocks.clear();
    }

    private void updateBossBar() {
        if (bossBar == null) return;
        bossBar.name(buildBossBarTitle());
        bossBar.progress(Math.max(0.0f, Math.min(1.0f, (float) secondsRemaining / EVENT_DURATION_SECONDS)));
    }

    private Component buildBossBarTitle() {
        return Component.text("🎯 ALVOS AÉREOS ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("| 🦅 Abatidos: " + totalKilled + " ", NamedTextColor.YELLOW))
                .append(Component.text("| ⏳ " + formatTime(secondsRemaining), NamedTextColor.WHITE));
    }

    private void findSafeLocationAsync(World w, int attempt, Consumer<Location> callback) {
        if (!plugin.isEnabled()) return;
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int x = spawn.getBlockX() + 240;
        int z = spawn.getBlockZ() + 240;

        if (attempt < 25) {
            for (int tries = 0; tries < 30; tries++) {
                double angle = rng.nextDouble(0, Math.PI * 2);
                double dist = rng.nextDouble(MIN_SPAWN_RADIUS, MAX_SPAWN_RADIUS);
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
            if (!plugin.isEnabled()) return;
            int y = findSafeSurfaceY(w, fx, fz);
            Block ground = w.getBlockAt(fx, y, fz);
            if ((ground.isLiquid() || !ground.getType().isSolid() || hasNearbyTileEntities(w, fx, y, fz)) && attempt < 25) {
                findSafeLocationAsync(w, attempt + 1, callback);
                return;
            }
            callback.accept(new Location(w, fx, y, fz));
        });
    }

    private boolean isLocationUnsafe(World w, int x, int z) {
        Location probe = new Location(w, x, 64, z);
        if (zoneManager != null && (zoneManager.isBuildProtected(probe) || zoneManager.isPvpBlocked(probe))) return true;
        if (baseManager != null) {
            for (BaseManager.TeamBase base : baseManager.getAllBases()) {
                if (w.getName().equalsIgnoreCase(base.getWorldName())) {
                    if (Math.abs(x - base.getCenterX()) <= BaseManager.BASE_RADIUS + ARENA_RADIUS + 18
                            && Math.abs(z - base.getCenterZ()) <= BaseManager.BASE_RADIUS + ARENA_RADIUS + 18) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasNearbyTileEntities(World w, int cx, int cy, int cz) {
        for (int dx = -ARENA_RADIUS; dx <= ARENA_RADIUS; dx += 4) {
            for (int dz = -ARENA_RADIUS; dz <= ARENA_RADIUS; dz += 4) {
                for (int dy = -1; dy <= 4; dy += 2) {
                    if (w.getBlockAt(cx + dx, cy + dy, cz + dz).getState() instanceof TileState) return true;
                }
            }
        }
        return false;
    }

    public Location computeLocationInFrontOf(Player player) {
        World w = player.getWorld();
        if (w.getEnvironment() != World.Environment.NORMAL) return null;
        Vector dir = player.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.001) dir = new Vector(0, 0, 1);
        else dir.normalize().multiply(18.0);
        int x = player.getLocation().getBlockX() + (int) Math.round(dir.getX());
        int z = player.getLocation().getBlockZ() + (int) Math.round(dir.getZ());
        return new Location(w, x, findSafeSurfaceY(w, x, z), z);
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

    private static Location normalizeBlockLocation(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        return new Location(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    private World getDefaultOverworld() {
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) return w;
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    public static String formatCoords(Location loc) {
        return loc == null ? "Desconhecido" : "X: " + loc.getBlockX() + ", Y: " + loc.getBlockY() + ", Z: " + loc.getBlockZ();
    }

    private static String formatTime(int totalSeconds) {
        int safe = Math.max(0, totalSeconds);
        return String.format("%02d:%02d", safe / 60, safe % 60);
    }
}
