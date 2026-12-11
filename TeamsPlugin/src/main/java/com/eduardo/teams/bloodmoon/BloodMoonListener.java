package com.eduardo.teams.bloodmoon;

import com.eduardo.teams.compass.EventCompassManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Listener da Lua de Sangue:
 * - Marca mobs vindos de Spawners para impedir farm AFK de Essencias.
 * - Dropa Essencias de Sangue ao matar mobs hostis.
 * - Entrega Essencias com clique direito em qualquer um dos 2 Altares.
 * - Alterna alvo da bussola (Altar #1 / Altar #2) com clique direito.
 * - Protege os 2 Altares contra quebra, explosoes e pistoes.
 */
public class BloodMoonListener implements Listener {

    private final BloodMoonManager bloodMoonManager;

    public BloodMoonListener(BloodMoonManager bloodMoonManager) {
        this.bloodMoonManager = bloodMoonManager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        CreatureSpawnEvent.SpawnReason reason = event.getSpawnReason();
        if (reason == CreatureSpawnEvent.SpawnReason.SPAWNER
                || reason == CreatureSpawnEvent.SpawnReason.SPAWNER_EGG
                || reason == CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER) {
            bloodMoonManager.markMobNoDrop(event.getEntity());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDeath(EntityDeathEvent event) {
        if (!bloodMoonManager.isActive()) {
            return;
        }
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            bloodMoonManager.handleHostileMobKilled(event.getEntity(), killer, event.getDrops());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickupExpiredEssence(EntityPickupItemEvent event) {
        ItemStack stack = event.getItem().getItemStack();
        if (bloodMoonManager.isEssenceItem(stack) && !bloodMoonManager.isCurrentEventEssence(stack)) {
            event.setCancelled(true);
            event.getItem().remove();
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraftWithEssence(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (bloodMoonManager.isEssenceItem(item)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (!bloodMoonManager.isActive() || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack handItem = event.getItem();

        // Clique direito na bussola alterna entre Altar #1 e Altar #2
        if (handItem != null
                && bloodMoonManager.getCompassManager() != null
                && bloodMoonManager.getCompassManager().getCompassType(handItem) == EventCompassManager.CompassEventType.BLOOD_MOON) {
            event.setCancelled(true);
            bloodMoonManager.cyclePlayerCompassTarget(player);
            return;
        }

        // Clique direito em um dos 2 Altares de Sangue entrega Essencias
        if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
            BloodMoonManager.BloodAltar altar = bloodMoonManager.getAltarForBlock(event.getClickedBlock());
            if (altar == null) {
                altar = bloodMoonManager.findNearAltar(event.getClickedBlock().getLocation());
            }
            if (altar != null) {
                event.setCancelled(true);
                bloodMoonManager.handleAltarDelivery(player, altar);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (bloodMoonManager.isProtectedStructureBlock(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🩸 Os Altares da Lua de Sangue são protegidos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (bloodMoonManager.isActive()) {
            event.blockList().removeIf(bloodMoonManager::isProtectedStructureBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (bloodMoonManager.isActive()) {
            event.blockList().removeIf(bloodMoonManager::isProtectedStructureBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!bloodMoonManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (bloodMoonManager.isProtectedStructureBlock(b)
                    || bloodMoonManager.isProtectedStructureBlock(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!bloodMoonManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (bloodMoonManager.isProtectedStructureBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        bloodMoonManager.handlePlayerJoin(event.getPlayer());
    }
}
