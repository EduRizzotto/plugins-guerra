package com.eduardo.teams.easteregg;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.eduardo.teams.TeamsPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Easter Egg silencioso:
 * De tempos em tempos, spawna uma figura do Doutor Destino (skin "Teba")
 * longe e escondida de um jogador aleatorio. Assim que algum jogador olhar
 * diretamente para ela, ela desaparece silenciosamente sem nenhuma mensagem.
 */
public class DoomWatcherManager {

    private static final UUID DOOM_PROFILE_UUID = UUID.fromString("a6f92a3c-4e11-4b88-9c7d-10952400d00f");
    private static final String DOOM_PROFILE_NAME = "DoctorDoom";
    private static final String DOOM_HEAD_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYWU4YmZkM2I3ZDQ1MzZjZDFkNzlkNzYyMWNhNzU1NWQ1MjdmNzI2ZTc3MmVhYWE5YjE3YjMwOTE4ZWQ0MDYzYSJ9fX0=";
    private static final int MIN_SPAWN_INTERVAL_SECONDS = 12 * 60; // 12 min
    private static final int MAX_SPAWN_INTERVAL_SECONDS = 25 * 60; // 25 min
    private static final int MAX_LIFETIME_TICKS = 60 * 20; // 60s se ninguem olhar
    private static final double MIN_DISTANCE = 38.0;
    private static final double MAX_DISTANCE = 58.0;
    private static final double LOOK_DOT_THRESHOLD = 0.94; // ~20 graus

    private static class ActiveWatcher {
        final UUID entityId;
        final long spawnTick;
        long spottedAtTick = -1L;

        ActiveWatcher(UUID entityId, long spawnTick) {
            this.entityId = entityId;
            this.spawnTick = spawnTick;
        }
    }

    private final TeamsPlugin plugin;
    private final List<ActiveWatcher> activeWatchers = new ArrayList<>();
    private PlayerProfile cachedProfile;
    private BukkitTask checkTask;
    private BukkitTask spawnTask;
    private long currentTick = 0L;

    public DoomWatcherManager(TeamsPlugin plugin) {
        this.plugin = plugin;
        this.cachedProfile = createFixedDoomProfile();
        this.checkTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickWatchers, 5L, 5L);
        scheduleNextSpawn();
    }

    private PlayerProfile createFixedDoomProfile() {
        PlayerProfile profile = Bukkit.createProfile(DOOM_PROFILE_UUID, DOOM_PROFILE_NAME);
        profile.setProperty(new ProfileProperty("textures", DOOM_HEAD_TEXTURE));
        return profile;
    }

    private void scheduleNextSpawn() {
        int delaySec = ThreadLocalRandom.current().nextInt(MIN_SPAWN_INTERVAL_SECONDS, MAX_SPAWN_INTERVAL_SECONDS + 1);
        this.spawnTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            trySpawnRandomWatcher();
            scheduleNextSpawn();
        }, delaySec * 20L);
    }

    public boolean spawnNearPlayer(Player target) {
        if (target == null || !target.isOnline() || target.isDead() || target.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        Location spawnLoc = findHiddenLocationNear(target);
        if (spawnLoc == null) {
            return false;
        }
        spawnWatcherAt(spawnLoc, target);
        return true;
    }

    public boolean trySpawnRandomWatcher() {
        List<Player> candidates = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isOnline() && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR) {
                candidates.add(p);
            }
        }
        if (candidates.isEmpty()) {
            return false;
        }

        Player target = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        Location spawnLoc = findHiddenLocationNear(target);
        if (spawnLoc == null) {
            return false;
        }
        spawnWatcherAt(spawnLoc, target);
        return true;
    }

    private void spawnWatcherAt(Location spawnLoc, Player target) {
        // Faz a entidade olhar na direcao do jogador
        Vector lookDir = target.getLocation().toVector().subtract(spawnLoc.toVector());
        if (lookDir.lengthSquared() > 0.001) {
            spawnLoc.setDirection(lookDir);
        }

        World world = spawnLoc.getWorld();
        if (world == null) {
            return;
        }

        ArmorStand stand = world.spawn(spawnLoc, ArmorStand.class, as -> {
            as.setInvisible(false);
            as.setInvulnerable(true);
            as.setSilent(true);
            as.setGravity(false);
            as.setBasePlate(false);
            as.setArms(true);
            as.setCanPickupItems(false);
            as.setCustomNameVisible(false);
            as.setPersistent(false);
            as.addDisabledSlots(
                    EquipmentSlot.HEAD,
                    EquipmentSlot.CHEST,
                    EquipmentSlot.LEGS,
                    EquipmentSlot.FEET,
                    EquipmentSlot.HAND,
                    EquipmentSlot.OFF_HAND
            );

            EntityEquipment eq = as.getEquipment();
            if (eq != null) {
                eq.setHelmet(createDoomHead());
                eq.setChestplate(createDyedArmor(Material.LEATHER_CHESTPLATE, Color.fromRGB(27, 77, 46)));
                eq.setLeggings(createDyedArmor(Material.LEATHER_LEGGINGS, Color.fromRGB(27, 77, 46)));
                eq.setBoots(createDyedArmor(Material.LEATHER_BOOTS, Color.fromRGB(95, 102, 110)));
            }
        });

        activeWatchers.add(new ActiveWatcher(stand.getUniqueId(), currentTick));
    }

    private ItemStack createDoomHead() {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        if (head.getItemMeta() instanceof SkullMeta meta) {
            PlayerProfile profile = this.cachedProfile != null ? this.cachedProfile : createFixedDoomProfile();
            meta.setPlayerProfile(profile);
            head.setItemMeta(meta);
        }
        return head;
    }

    private ItemStack createDyedArmor(Material material, Color color) {
        ItemStack item = new ItemStack(material);
        if (item.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(color);
            item.setItemMeta(meta);
        }
        return item;
    }

    private Location findHiddenLocationNear(Player target) {
        World world = target.getWorld();
        Location pLoc = target.getLocation();
        Vector forward = pLoc.getDirection().setY(0);
        if (forward.lengthSquared() < 0.001) {
            forward = new Vector(0, 0, 1);
        }
        forward.normalize();

        for (int attempt = 0; attempt < 16; attempt++) {
            double dist = ThreadLocalRandom.current().nextDouble(MIN_DISTANCE, MAX_DISTANCE);
            double angle = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
            double dx = Math.cos(angle) * dist;
            double dz = Math.sin(angle) * dist;

            // Prefere spawnar fora do campo de visao frontal imediato do jogador
            Vector dirToCandidate = new Vector(dx, 0, dz).normalize();
            if (forward.dot(dirToCandidate) > 0.45) {
                continue;
            }

            int x = pLoc.getBlockX() + (int) Math.round(dx);
            int z = pLoc.getBlockZ() + (int) Math.round(dz);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }

            int y = world.getHighestBlockYAt(x, z) + 1;
            if (y <= world.getMinHeight() + 2 || y >= world.getMaxHeight() - 3) {
                continue;
            }

            Block ground = world.getBlockAt(x, y - 1, z);
            Block feet = world.getBlockAt(x, y, z);
            Block head = world.getBlockAt(x, y + 1, z);
            if (!ground.getType().isSolid() || ground.isLiquid()) {
                continue;
            }
            if (!feet.isPassable() || !head.isPassable()) {
                continue;
            }

            return new Location(world, x + 0.5, y, z + 0.5);
        }
        return null;
    }

    private void tickWatchers() {
        currentTick += 5L;
        if (activeWatchers.isEmpty()) {
            return;
        }

        Iterator<ActiveWatcher> it = activeWatchers.iterator();
        while (it.hasNext()) {
            ActiveWatcher watcher = it.next();
            Entity entity = Bukkit.getEntity(watcher.entityId);
            if (entity == null || !entity.isValid()) {
                it.remove();
                continue;
            }

            if (currentTick - watcher.spawnTick >= MAX_LIFETIME_TICKS) {
                entity.remove();
                it.remove();
                continue;
            }

            if (watcher.spottedAtTick >= 0L) {
                if (currentTick - watcher.spottedAtTick >= 5L) {
                    entity.remove();
                    it.remove();
                }
                continue;
            }

            Location entityEyeLoc = entity.getLocation().clone().add(0, 1.5, 0);
            for (Player player : entity.getWorld().getPlayers()) {
                if (!player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
                    continue;
                }
                Location playerEye = player.getEyeLocation();
                double distSq = playerEye.distanceSquared(entityEyeLoc);
                if (distSq > 80.0 * 80.0 || distSq < 4.0) {
                    continue;
                }

                Vector toEntity = entityEyeLoc.toVector().subtract(playerEye.toVector()).normalize();
                double dot = playerEye.getDirection().normalize().dot(toEntity);
                if (dot >= LOOK_DOT_THRESHOLD && player.hasLineOfSight(entity)) {
                    watcher.spottedAtTick = currentTick;
                    break;
                }
            }
        }
    }

    public void shutdown() {
        if (checkTask != null) {
            checkTask.cancel();
            checkTask = null;
        }
        if (spawnTask != null) {
            spawnTask.cancel();
            spawnTask = null;
        }
        for (ActiveWatcher watcher : activeWatchers) {
            Entity entity = Bukkit.getEntity(watcher.entityId);
            if (entity != null) {
                entity.remove();
            }
        }
        activeWatchers.clear();
    }
}
