package com.eduardo.teams.silent;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.base.BaseManager;
import com.eduardo.teams.manager.TeamManager;
import com.eduardo.teams.model.Team;
import com.eduardo.teams.zone.ZoneManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Gerencia Eventos Silenciosos solo que aparecem perto de um jogador aleatorio
 * sem nenhum anuncio no chat global — apenas jogadores proximos (<= 90 blocos)
 * recebem uma mensagem discreta no chat.
 */
public class SilentEventManager {

    public enum SilentType {
        AIRDROP,
        METEORO,
        TESOURO
    }

    public static final int MIN_INTERVAL_SECONDS = 20 * 60; // 20 min
    public static final int MAX_INTERVAL_SECONDS = 30 * 60; // 30 min
    public static final double LOCAL_NOTIFY_RADIUS = 90.0;
    public static final double MIN_SPAWN_DIST = 26.0;
    public static final double MAX_SPAWN_DIST = 54.0;
    public static final int MAX_LIFETIME_SECONDS = 5 * 60; // 5 min
    public static final int POINTS_AIRDROP = 10;
    public static final int POINTS_METEOR = 10;
    public static final int POINTS_TREASURE = 15;

    public static class ActiveSilentEvent {
        final SilentType type;
        final Location center;
        final Set<UUID> guardianIds = new HashSet<>();
        UUID hologramId;
        int remainingSeconds = MAX_LIFETIME_SECONDS;
        boolean claimed = false;
        boolean unlocked = true;

        ActiveSilentEvent(SilentType type, Location center) {
            this.type = type;
            this.center = center;
        }
    }

    private final TeamsPlugin plugin;
    private final TeamManager teamManager;
    private final BaseManager baseManager;
    private final ZoneManager zoneManager;
    private final List<ActiveSilentEvent> activeEvents = new ArrayList<>();
    private BukkitTask scheduleTask;
    private BukkitTask tickTask;

    public SilentEventManager(TeamsPlugin plugin, TeamManager teamManager, BaseManager baseManager, ZoneManager zoneManager) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.baseManager = baseManager;
        this.zoneManager = zoneManager;
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickEvents, 20L, 20L);
        scheduleNextRandomEvent();
    }

    private void scheduleNextRandomEvent() {
        int delaySec = ThreadLocalRandom.current().nextInt(MIN_INTERVAL_SECONDS, MAX_INTERVAL_SECONDS + 1);
        this.scheduleTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            trySpawnRandomSilentEvent();
            scheduleNextRandomEvent();
        }, delaySec * 20L);
    }

    public boolean trySpawnRandomSilentEvent() {
        if (plugin.isBattleRoyaleActive()) {
            return false;
        }
        List<Player> candidates = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            if (p.getWorld().getEnvironment() != World.Environment.NORMAL) {
                continue;
            }
            if (plugin.getHorseRaceManager() != null && plugin.getHorseRaceManager().isParticipant(p.getUniqueId())) {
                continue;
            }
            if (plugin.getBoatRaceManager() != null && plugin.getBoatRaceManager().isParticipant(p.getUniqueId())) {
                continue;
            }
            candidates.add(p);
        }
        if (candidates.isEmpty()) {
            return false;
        }
        Player target = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        SilentType[] types = SilentType.values();
        SilentType chosen = types[ThreadLocalRandom.current().nextInt(types.length)];
        return spawnNearPlayer(target, chosen);
    }

    public boolean spawnNearPlayer(Player target, SilentType type) {
        if (target == null || !target.isOnline() || target.getWorld().getEnvironment() != World.Environment.NORMAL) {
            return false;
        }
        if (type == null) {
            SilentType[] types = SilentType.values();
            type = types[ThreadLocalRandom.current().nextInt(types.length)];
        }
        Location loc = findSafeLocationNear(target);
        if (loc == null) {
            return false;
        }

        switch (type) {
            case AIRDROP -> spawnSilentAirdrop(loc);
            case METEORO -> spawnSilentMeteor(loc);
            case TESOURO -> spawnSilentTreasure(loc);
        }
        return true;
    }

    private void spawnSilentAirdrop(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        Block block = loc.getBlock();
        block.setType(Material.CHEST, false);
        if (block.getState() instanceof Chest chest) {
            chest.customName(Component.text("📦 Caixa Clandestina", NamedTextColor.GOLD, TextDecoration.BOLD));
            chest.update(true, false);
            fillLootInventory(chest.getBlockInventory(), false);
        }

        ActiveSilentEvent ev = new ActiveSilentEvent(SilentType.AIRDROP, block.getLocation());
        ev.unlocked = true;
        ev.hologramId = spawnHologram(block.getLocation().clone().add(0.5, 1.5, 0.5),
                Component.text("📦 CAIXA CLANDESTINA", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Clique para saquear!", NamedTextColor.YELLOW)));
        activeEvents.add(ev);

        notifyNearbyPlayers(block.getLocation(),
                Component.text("📦 [Evento Silencioso] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.text("Uma Caixa Clandestina caiu por perto! ", NamedTextColor.YELLOW)),
                Sound.BLOCK_CHEST_LOCKED, 0.8f, 1.2f);
    }

    private void spawnSilentMeteor(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int cx = loc.getBlockX();
        int cy = loc.getBlockY();
        int cz = loc.getBlockZ();

        // Pequena cratera segura (raio 3) sem tocar em bases/zonas/baus/bedrock
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double dist2D = Math.hypot(dx, dz);
                if (dist2D > 3.4) {
                    continue;
                }
                int bx = cx + dx;
                int bz = cz + dz;
                int topY = world.getHighestBlockYAt(bx, bz);
                if (Math.abs(topY - cy) > 4) {
                    continue;
                }
                Block surface = world.getBlockAt(bx, topY, bz);
                if (!isSafeToModify(surface)) {
                    continue;
                }
                if (dist2D <= 1.6) {
                    surface.setType(rng.nextBoolean() ? Material.MAGMA_BLOCK : Material.BLACKSTONE, false);
                } else {
                    int roll = rng.nextInt(100);
                    if (roll < 35) {
                        surface.setType(Material.BASALT, false);
                    } else if (roll < 55) {
                        surface.setType(Material.COBBLED_DEEPSLATE, false);
                    } else if (roll < 70) {
                        surface.setType(Material.GOLD_ORE, false);
                    } else if (roll < 82) {
                        surface.setType(Material.DIAMOND_ORE, false);
                    } else if (roll < 90) {
                        surface.setType(Material.EMERALD_ORE, false);
                    }
                }
            }
        }

        // Nucleo central do fragmento
        Location coreLoc = new Location(world, cx, cy, cz);
        Block coreBlock = coreLoc.getBlock();
        Material coreMat = rng.nextInt(100) < 40 ? Material.ANCIENT_DEBRIS : Material.DIAMOND_BLOCK;
        if (isSafeToModify(coreBlock)) {
            coreBlock.setType(coreMat, false);
        }

        ActiveSilentEvent ev = new ActiveSilentEvent(SilentType.METEORO, coreBlock.getLocation());
        ev.unlocked = true;
        ev.hologramId = spawnHologram(coreBlock.getLocation().clone().add(0.5, 1.7, 0.5),
                Component.text("☄ FRAGMENTO DE METEORO", NamedTextColor.RED, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Minere o núcleo valioso!", NamedTextColor.GOLD)));
        activeEvents.add(ev);

        world.spawnParticle(Particle.EXPLOSION_EMITTER, coreLoc.clone().add(0.5, 1.0, 0.5), 1);
        world.spawnParticle(Particle.FLAME, coreLoc.clone().add(0.5, 1.0, 0.5), 25, 1.2, 0.8, 1.2, 0.05);

        notifyNearbyPlayers(coreBlock.getLocation(),
                Component.text("☄ [Evento Silencioso] ", NamedTextColor.RED, TextDecoration.BOLD)
                        .append(Component.text("Um Fragmento de Meteoro caiu nas proximidades! ", NamedTextColor.GOLD)),
                Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 0.9f);
    }

    private void spawnSilentTreasure(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        Block block = loc.getBlock();
        block.setType(Material.CHEST, false);
        if (block.getState() instanceof Chest chest) {
            chest.customName(Component.text("⚔ Baú do Guardião", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
            chest.update(true, false);
            fillLootInventory(chest.getBlockInventory(), true);
        }

        ActiveSilentEvent ev = new ActiveSilentEvent(SilentType.TESOURO, block.getLocation());
        ev.unlocked = false;

        // Spawna 3 guardioes faceis de solar
        double[][] offsets = {{2.2, 0}, {-2.2, 0}, {0, 2.2}};
        EntityType[] mobTypes = {EntityType.SKELETON, EntityType.ZOMBIE, EntityType.SKELETON};
        for (int i = 0; i < offsets.length; i++) {
            Location mobLoc = block.getLocation().clone().add(0.5 + offsets[i][0], 0.2, 0.5 + offsets[i][1]);
            int safeY = world.getHighestBlockYAt(mobLoc.getBlockX(), mobLoc.getBlockZ()) + 1;
            mobLoc.setY(safeY);
            Entity spawned = world.spawnEntity(mobLoc, mobTypes[i]);
            if (spawned instanceof LivingEntity mob) {
                mob.customName(Component.text("⚔ Guardião Solitário", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
                mob.setCustomNameVisible(true);
                mob.setPersistent(false);
                EntityEquipment eq = mob.getEquipment();
                if (eq != null) {
                    eq.setHelmet(new ItemStack(Material.IRON_HELMET));
                    eq.setChestplate(new ItemStack(Material.CHAINMAIL_CHESTPLATE));
                    eq.setHelmetDropChance(0.0f);
                    eq.setChestplateDropChance(0.0f);
                }
                ev.guardianIds.add(mob.getUniqueId());
            }
        }

        ev.hologramId = spawnHologram(block.getLocation().clone().add(0.5, 1.6, 0.5),
                Component.text("⚔ BAÚ DO GUARDIÃO", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Derrote os guardiões (" + ev.guardianIds.size() + ") para abrir!", NamedTextColor.YELLOW)));
        activeEvents.add(ev);

        notifyNearbyPlayers(block.getLocation(),
                Component.text("⚔ [Evento Silencioso] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.text("Um Baú Guardado surgiu por perto! Derrote os guardiões! ", NamedTextColor.YELLOW)),
                Sound.ENTITY_VEX_AMBIENT, 0.9f, 0.8f);
    }

    private void notifyNearbyPlayers(Location eventLoc, Component prefix, Sound sound, float volume, float pitch) {
        World world = eventLoc.getWorld();
        if (world == null) {
            return;
        }
        double radiusSq = LOCAL_NOTIFY_RADIUS * LOCAL_NOTIFY_RADIUS;
        for (Player p : world.getPlayers()) {
            if (!p.isOnline() || p.isDead()) {
                continue;
            }
            double distSq = p.getLocation().distanceSquared(eventLoc);
            if (distSq > radiusSq) {
                continue;
            }
            int dist = (int) Math.round(Math.sqrt(distSq));
            String dir = getCardinalDirection(p.getLocation(), eventLoc);
            p.sendMessage(prefix
                    .append(Component.text("(" + dist + "m a " + dir + " • X: " + eventLoc.getBlockX()
                            + ", Y: " + eventLoc.getBlockY() + ", Z: " + eventLoc.getBlockZ() + ")", NamedTextColor.GRAY)));
            p.playSound(p.getLocation(), sound, volume, pitch);
        }
    }

    private String getCardinalDirection(Location from, Location to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double angle = Math.toDegrees(Math.atan2(dz, dx));
        if (angle < 0) angle += 360.0;
        if (angle >= 337.5 || angle < 22.5) return "Leste";
        if (angle < 67.5) return "Sudeste";
        if (angle < 112.5) return "Sul";
        if (angle < 157.5) return "Sudoeste";
        if (angle < 202.5) return "Oeste";
        if (angle < 247.5) return "Noroeste";
        if (angle < 292.5) return "Norte";
        return "Nordeste";
    }

    private UUID spawnHologram(Location loc, Component text) {
        World world = loc.getWorld();
        if (world == null) {
            return null;
        }
        TextDisplay td = world.spawn(loc, TextDisplay.class, display -> {
            display.text(text);
            display.setBillboard(Display.Billboard.CENTER);
            display.setSeeThrough(true);
            display.setShadowed(true);
            display.setPersistent(false);
        });
        return td.getUniqueId();
    }

    private void updateHologram(ActiveSilentEvent ev, Component text) {
        if (ev.hologramId == null) {
            return;
        }
        Entity ent = Bukkit.getEntity(ev.hologramId);
        if (ent instanceof TextDisplay td && td.isValid()) {
            td.text(text);
        }
    }

    private void fillLootInventory(Inventory inv, boolean highTier) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        inv.clear();
        List<ItemStack> loot = new ArrayList<>();

        loot.add(new ItemStack(Material.DIAMOND, rng.nextInt(highTier ? 5 : 3, highTier ? 12 : 8)));
        loot.add(new ItemStack(Material.GOLD_INGOT, rng.nextInt(8, 18)));
        loot.add(new ItemStack(Material.IRON_INGOT, rng.nextInt(12, 26)));
        loot.add(new ItemStack(Material.GOLDEN_APPLE, rng.nextInt(highTier ? 3 : 2, highTier ? 7 : 5)));
        loot.add(new ItemStack(Material.ENDER_PEARL, rng.nextInt(3, 8)));
        loot.add(new ItemStack(Material.EXPERIENCE_BOTTLE, rng.nextInt(12, 28)));
        loot.add(new ItemStack(Material.COOKED_BEEF, rng.nextInt(10, 20)));

        if (rng.nextInt(100) < (highTier ? 70 : 45)) {
            loot.add(createRandomEnchantBook());
        }
        if (rng.nextInt(100) < (highTier ? 25 : 12)) {
            loot.add(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 1));
        }
        if (highTier && rng.nextInt(100) < 35) {
            loot.add(new ItemStack(Material.TOTEM_OF_UNDYING, 1));
        }
        if (rng.nextInt(100) < (highTier ? 30 : 15)) {
            loot.add(new ItemStack(Material.NETHERITE_SCRAP, 1));
        }

        List<Integer> slots = new ArrayList<>(inv.getSize());
        for (int i = 0; i < inv.getSize(); i++) {
            slots.add(i);
        }
        java.util.Collections.shuffle(slots, rng);
        int idx = 0;
        for (ItemStack item : loot) {
            if (idx >= slots.size()) {
                break;
            }
            inv.setItem(slots.get(idx++), item);
        }
    }

    private ItemStack createRandomEnchantBook() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        if (book.getItemMeta() instanceof EnchantmentStorageMeta meta) {
            Enchantment[] pool = {
                    Enchantment.PROTECTION, Enchantment.SHARPNESS, Enchantment.UNBREAKING,
                    Enchantment.EFFICIENCY, Enchantment.FORTUNE, Enchantment.MENDING,
                    Enchantment.POWER, Enchantment.FEATHER_FALLING
            };
            Enchantment ench = pool[rng.nextInt(pool.length)];
            int level = Math.max(1, Math.min(ench.getMaxLevel(), rng.nextInt(1, ench.getMaxLevel() + 1)));
            meta.addStoredEnchant(ench, level, true);
            book.setItemMeta(meta);
        }
        return book;
    }

    private Location findSafeLocationNear(Player target) {
        World world = target.getWorld();
        Location pLoc = target.getLocation();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        for (int attempt = 0; attempt < 25; attempt++) {
            double dist = rng.nextDouble(MIN_SPAWN_DIST, MAX_SPAWN_DIST);
            double angle = rng.nextDouble(0, Math.PI * 2);
            int x = pLoc.getBlockX() + (int) Math.round(Math.cos(angle) * dist);
            int z = pLoc.getBlockZ() + (int) Math.round(Math.sin(angle) * dist);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            int topY = world.getHighestBlockYAt(x, z);
            if (topY <= world.getMinHeight() + 5 || topY >= world.getMaxHeight() - 10) {
                continue;
            }
            Block ground = world.getBlockAt(x, topY, z);
            Block above = world.getBlockAt(x, topY + 1, z);
            if (!ground.getType().isSolid() || ground.isLiquid() || !above.isPassable()) {
                continue;
            }
            Location candidate = new Location(world, x, topY + 1, z);
            if (isNearBaseOrProtectedZone(candidate, 12)) {
                continue;
            }
            return candidate;
        }
        return null;
    }

    private boolean isNearBaseOrProtectedZone(Location loc, int margin) {
        World world = loc.getWorld();
        if (world == null) {
            return true;
        }
        int x = loc.getBlockX();
        int z = loc.getBlockZ();
        if (baseManager != null) {
            for (BaseManager.TeamBase base : baseManager.getAllBases()) {
                if (base.getWorldName().equalsIgnoreCase(world.getName())
                        && Math.abs(x - base.getCenterX()) <= BaseManager.BASE_RADIUS + margin
                        && Math.abs(z - base.getCenterZ()) <= BaseManager.BASE_RADIUS + margin) {
                    return true;
                }
            }
        }
        if (zoneManager != null) {
            for (ZoneManager.ProtectedZone zone : zoneManager.getZones()) {
                if (zone.getWorldName().equalsIgnoreCase(world.getName())
                        && x >= zone.getMinX() - margin && x <= zone.getMaxX() + margin
                        && z >= zone.getMinZ() - margin && z <= zone.getMaxZ() + margin) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isSafeToModify(Block block) {
        if (block == null) {
            return false;
        }
        Material m = block.getType();
        if (m == Material.BEDROCK || m == Material.CHEST || m == Material.TRAPPED_CHEST
                || m == Material.ENDER_CHEST || m == Material.SPAWNER || m == Material.END_PORTAL_FRAME) {
            return false;
        }
        return !isNearBaseOrProtectedZone(block.getLocation(), 4);
    }

    public ActiveSilentEvent getEventAtBlock(Block block) {
        if (block == null) {
            return null;
        }
        for (ActiveSilentEvent ev : activeEvents) {
            Location c = ev.center;
            if (c.getWorld() != null && c.getWorld().equals(block.getWorld())
                    && c.getBlockX() == block.getX()
                    && c.getBlockY() == block.getY()
                    && c.getBlockZ() == block.getZ()) {
                return ev;
            }
        }
        return null;
    }

    public boolean handleChestInteract(Player player, Block block) {
        ActiveSilentEvent ev = getEventAtBlock(block);
        if (ev == null || (ev.type != SilentType.AIRDROP && ev.type != SilentType.TESOURO)) {
            return false;
        }
        if (!ev.unlocked) {
            int alive = countAliveGuardians(ev);
            if (alive > 0) {
                player.sendActionBar(Component.text("🔒 Derrote os " + alive + " guardião(ões) restantes para abrir este baú!", NamedTextColor.RED, TextDecoration.BOLD));
                player.playSound(player.getLocation(), Sound.BLOCK_CHEST_LOCKED, 0.8f, 0.7f);
                return true; // cancela abertura
            }
            ev.unlocked = true;
        }

        if (!ev.claimed) {
            ev.claimed = true;
            ev.remainingSeconds = Math.min(ev.remainingSeconds, 60);
            int pts = (ev.type == SilentType.TESOURO) ? POINTS_TREASURE : POINTS_AIRDROP;
            awardSilentPoints(player, pts, ev.type == SilentType.TESOURO ? "Saquear Baú do Guardião (Evento Silencioso)" : "Saquear Caixa Clandestina (Evento Silencioso)");
            updateHologram(ev, Component.text("✔ SAQUEADO!", NamedTextColor.GREEN, TextDecoration.BOLD));
        }
        return false; // permite abrir o bau normalmente
    }

    public void handleChestBreak(Player player, Block block) {
        ActiveSilentEvent ev = getEventAtBlock(block);
        if (ev == null || (ev.type != SilentType.AIRDROP && ev.type != SilentType.TESOURO)) {
            return;
        }
        if (!ev.claimed) {
            ev.claimed = true;
            int pts = (ev.type == SilentType.TESOURO) ? POINTS_TREASURE : POINTS_AIRDROP;
            awardSilentPoints(player, pts, ev.type == SilentType.TESOURO ? "Saquear Baú do Guardião (Evento Silencioso)" : "Saquear Caixa Clandestina (Evento Silencioso)");
        }
        removeHologram(ev);
        ev.remainingSeconds = 0;
    }

    public boolean isLockedSilentChest(Block block) {
        ActiveSilentEvent ev = getEventAtBlock(block);
        if (ev == null || (ev.type != SilentType.AIRDROP && ev.type != SilentType.TESOURO)) {
            return false;
        }
        if (ev.unlocked) {
            return false;
        }
        if (countAliveGuardians(ev) <= 0) {
            ev.unlocked = true;
            return false;
        }
        return true;
    }

    public void handleMeteorCoreBreak(Player player, Block block) {
        ActiveSilentEvent ev = getEventAtBlock(block);
        if (ev == null || ev.type != SilentType.METEORO || ev.claimed) {
            return;
        }
        ev.claimed = true;
        ev.remainingSeconds = 5;
        awardSilentPoints(player, POINTS_METEOR, "Minerar núcleo de Fragmento de Meteoro (Evento Silencioso)");
        removeHologram(ev);
    }

    public void handleGuardianDeath(Entity entity, Player killer) {
        if (entity == null) {
            return;
        }
        UUID id = entity.getUniqueId();
        for (ActiveSilentEvent ev : activeEvents) {
            if (ev.type != SilentType.TESOURO || !ev.guardianIds.remove(id)) {
                continue;
            }
            int alive = countAliveGuardians(ev);
            if (alive <= 0) {
                ev.unlocked = true;
                updateHologram(ev, Component.text("🔓 BAÚ DESTRANCADO!", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Clique para saquear!", NamedTextColor.YELLOW)));
                if (killer != null && killer.isOnline()) {
                    killer.sendMessage(Component.text("🔓 [Evento Silencioso] ", NamedTextColor.GREEN, TextDecoration.BOLD)
                            .append(Component.text("Todos os guardiões foram derrotados! O Baú do Guardião está aberto!", NamedTextColor.YELLOW)));
                    killer.playSound(killer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.2f);
                }
            } else {
                updateHologram(ev, Component.text("⚔ BAÚ DO GUARDIÃO", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Derrote os guardiões (" + alive + ") para abrir!", NamedTextColor.YELLOW)));
            }
            break;
        }
    }

    private void awardSilentPoints(Player player, int pts, String reason) {
        if (player == null) {
            return;
        }
        Team team = teamManager.getPlayerTeam(player.getUniqueId());
        if (team != null) {
            teamManager.awardTeamPoints(team, pts, reason + " por " + player.getName());
            player.sendMessage(Component.text("✨ [Evento Silencioso] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("Você concluiu o evento e ganhou ", NamedTextColor.WHITE))
                    .append(Component.text("+" + pts + " pontos", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .append(Component.text(" para o time " + team.getName() + "!", NamedTextColor.WHITE)));
        } else {
            player.sendMessage(Component.text("✨ [Evento Silencioso] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                    .append(Component.text("Você saqueou o evento silencioso!", NamedTextColor.GREEN)));
        }
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.3f);
    }

    private int countAliveGuardians(ActiveSilentEvent ev) {
        ev.guardianIds.removeIf(uid -> {
            Entity e = Bukkit.getEntity(uid);
            return e == null || !e.isValid() || e.isDead();
        });
        return ev.guardianIds.size();
    }

    private void tickEvents() {
        if (activeEvents.isEmpty()) {
            return;
        }
        Iterator<ActiveSilentEvent> it = activeEvents.iterator();
        while (it.hasNext()) {
            ActiveSilentEvent ev = it.next();
            ev.remainingSeconds--;

            World w = ev.center.getWorld();
            if (w != null && w.isChunkLoaded(ev.center.getBlockX() >> 4, ev.center.getBlockZ() >> 4)) {
                Block centerBlock = ev.center.getBlock();
                if ((ev.type == SilentType.AIRDROP || ev.type == SilentType.TESOURO) && centerBlock.getType() != Material.CHEST) {
                    cleanupSingleEvent(ev);
                    it.remove();
                    continue;
                }
                if (ev.type == SilentType.METEORO && centerBlock.getType().isAir()) {
                    cleanupSingleEvent(ev);
                    it.remove();
                    continue;
                }
                Particle p = switch (ev.type) {
                    case AIRDROP -> Particle.CAMPFIRE_COSY_SMOKE;
                    case METEORO -> Particle.FLAME;
                    case TESOURO -> Particle.WITCH;
                };
                w.spawnParticle(p, ev.center.clone().add(0.5, 1.1, 0.5), 3, 0.25, 0.3, 0.25, 0.01);
            }

            if (ev.remainingSeconds <= 0) {
                cleanupSingleEvent(ev);
                it.remove();
            }
        }
    }

    private void removeHologram(ActiveSilentEvent ev) {
        if (ev.hologramId != null) {
            Entity ent = Bukkit.getEntity(ev.hologramId);
            if (ent != null) {
                ent.remove();
            }
            ev.hologramId = null;
        }
    }

    private void cleanupSingleEvent(ActiveSilentEvent ev) {
        removeHologram(ev);
        for (UUID uid : ev.guardianIds) {
            Entity e = Bukkit.getEntity(uid);
            if (e != null) {
                e.remove();
            }
        }
        ev.guardianIds.clear();
        if (ev.type == SilentType.AIRDROP || ev.type == SilentType.TESOURO) {
            Block b = ev.center.getBlock();
            if (b.getType() == Material.CHEST) {
                if (b.getState() instanceof Chest chest) {
                    chest.getBlockInventory().clear();
                }
                b.setType(Material.AIR, false);
            }
        }
    }

    public static SilentType parseType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "airdrop", "caixa" -> SilentType.AIRDROP;
            case "meteoro", "meteor" -> SilentType.METEORO;
            case "tesouro", "bau", "guardiao" -> SilentType.TESOURO;
            default -> null;
        };
    }

    public void shutdown() {
        if (scheduleTask != null) {
            scheduleTask.cancel();
            scheduleTask = null;
        }
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        for (ActiveSilentEvent ev : activeEvents) {
            cleanupSingleEvent(ev);
        }
        activeEvents.clear();
    }
}
