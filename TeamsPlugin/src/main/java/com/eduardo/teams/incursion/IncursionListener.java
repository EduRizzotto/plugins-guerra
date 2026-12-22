package com.eduardo.teams.incursion;

import com.eduardo.teams.incursion.IncursionManager.RealityPillar;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class IncursionListener implements Listener {

    private final IncursionManager incursionManager;
    private final Map<UUID, Long> hitCooldownMs = new HashMap<>();

    public IncursionListener(IncursionManager incursionManager) {
        this.incursionManager = incursionManager;
    }

    /**
     * Bloqueia formacao de neve ou gelo sobre o planeta / ilha invertida no ceu,
     * impedindo neve flutuante apos o planeta desaparecer!
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSnowFormOnPlanet(BlockFormEvent event) {
        Material next = event.getNewState().getType();
        if (next != Material.SNOW && next != Material.ICE) {
            return;
        }
        if (incursionManager.isInPlanetSkyBounds(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!incursionManager.isActive()) {
            return;
        }
        Block block = event.getBlock();
        RealityPillar pillar = incursionManager.getPillarAtBlock(block);
        if (pillar != null) {
            event.setCancelled(true);
            tryHitPillar(event.getPlayer(), pillar, 15);
            return;
        }
        if (incursionManager.isProtectedArenaBlock(block)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractPillar(PlayerInteractEvent event) {
        if (!incursionManager.isActive() || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (event.getAction() != Action.LEFT_CLICK_BLOCK && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        RealityPillar pillar = incursionManager.getPillarAtBlock(clicked);
        if (pillar != null) {
            event.setCancelled(true);
            tryHitPillar(event.getPlayer(), pillar, 10);
        }
    }

    private void tryHitPillar(Player player, RealityPillar pillar, int damage) {
        long now = System.currentTimeMillis();
        Long last = hitCooldownMs.get(player.getUniqueId());
        if (last != null && now - last < 300L) {
            return;
        }
        hitCooldownMs.put(player.getUniqueId(), now);
        incursionManager.damagePillar(player, pillar, damage);
    }

    /**
     * Garante que o Dragao da Incursao NUNCA quebre blocos do mundo original nem da ilha!
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDragonChangeBlock(EntityChangeBlockEvent event) {
        if (incursionManager.isIncursionDragon(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        Entity ent = event.getEntity();
        if (incursionManager.isIncursionDragon(ent)) {
            event.blockList().clear();
            event.setCancelled(true);
            return;
        }
        if (incursionManager.isIncursionCrystal(ent)) {
            event.blockList().clear();
            return;
        }
        if (!incursionManager.isActive()) {
            return;
        }
        event.blockList().removeIf(incursionManager::isProtectedArenaBlock);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (!incursionManager.isActive()) {
            return;
        }
        event.blockList().removeIf(incursionManager::isProtectedArenaBlock);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageDragonOrCrystal(EntityDamageByEntityEvent event) {
        if (!incursionManager.isActive()) {
            return;
        }
        Player attacker = resolvePlayerAttacker(event.getDamager());
        Entity victim = event.getEntity();

        if (victim instanceof EnderCrystal crystal && incursionManager.isIncursionCrystal(crystal)) {
            incursionManager.handleCrystalDestroyed(crystal, attacker);
            return;
        }

        if (incursionManager.isIncursionDragon(victim)) {
            incursionManager.handleDragonDamaged(attacker, event.getFinalDamage());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDragonDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof EnderDragon dragon && incursionManager.isIncursionDragon(dragon)) {
            event.setDroppedExp(2000);
            incursionManager.handleDragonDeath(dragon.getKiller());
        }
    }

    private Player resolvePlayerAttacker(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        incursionManager.handlePlayerJoin(event.getPlayer());
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        incursionManager.handlePlayerRespawn(event.getPlayer());
    }
}
