package com.eduardo.teams.meteor;

import com.eduardo.teams.compass.EventCompassManager;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Listener da Chuva de Meteoros: contabiliza mineracao de nucleos, evita farm de blocos decorativos,
 * bloqueia pistoes e explosoes sobre nucleos e sincroniza hologramas/bossbar.
 */
public class MeteorShowerListener implements Listener {

    private final MeteorShowerManager meteorManager;

    public MeteorShowerListener(MeteorShowerManager meteorManager) {
        this.meteorManager = meteorManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakMeteorBlock(BlockBreakEvent event) {
        if (!meteorManager.isActive()) {
            return;
        }
        Block block = event.getBlock();
        if (meteorManager.isCoreBlock(block)) {
            boolean allowed = meteorManager.handleCoreBlockBroken(event.getPlayer(), block);
            if (!allowed) {
                event.setCancelled(true);
            }
            return;
        }
        if (meteorManager.isDecorativeBlock(block)) {
            // Permite quebrar pedras vulcanicas da cratera para lutar, mas sem dropar obsidiana/magma infinito
            event.setDropItems(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!meteorManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (meteorManager.isProtectedStructureBlock(b)
                    || meteorManager.isProtectedStructureBlock(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!meteorManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (meteorManager.isProtectedStructureBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (!meteorManager.isActive()) {
            return;
        }
        event.blockList().removeIf(meteorManager::isProtectedStructureBlock);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (!meteorManager.isActive()) {
            return;
        }
        event.blockList().removeIf(meteorManager::isProtectedStructureBlock);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCompassCycleInteract(PlayerInteractEvent event) {
        if (!meteorManager.isActive() || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack handItem = event.getItem();
        if (handItem != null
                && meteorManager.getCompassManager() != null
                && meteorManager.getCompassManager().getCompassType(handItem) == EventCompassManager.CompassEventType.METEOR_SHOWER) {
            event.setCancelled(true);
            meteorManager.cyclePlayerCompassTarget(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        meteorManager.onChunkEntitiesLoaded(event.getChunk());
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        meteorManager.handlePlayerJoin(event.getPlayer());
    }
}
