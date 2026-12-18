package com.eduardo.teams.silent;

import com.eduardo.teams.silent.SilentEventManager.ActiveSilentEvent;
import com.eduardo.teams.silent.SilentEventManager.SilentType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;

public class SilentEventListener implements Listener {

    private final SilentEventManager silentEventManager;

    public SilentEventListener(SilentEventManager silentEventManager) {
        this.silentEventManager = silentEventManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractSilentChest(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        if (silentEventManager.handleChestInteract(event.getPlayer(), clicked)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakSilentBlock(BlockBreakEvent event) {
        Block block = event.getBlock();
        ActiveSilentEvent ev = silentEventManager.getEventAtBlock(block);
        if (ev == null) {
            return;
        }
        if (ev.type == SilentType.METEORO) {
            silentEventManager.handleMeteorCoreBreak(event.getPlayer(), block);
        } else if (silentEventManager.isLockedSilentChest(block)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🔒 Derrote todos os guardiões antes de quebrar ou abrir este baú!", NamedTextColor.RED, TextDecoration.BOLD));
        } else {
            silentEventManager.handleChestBreak(event.getPlayer(), block);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHopperMoveLockedSilentChest(InventoryMoveItemEvent event) {
        InventoryHolder holder = event.getSource().getHolder();
        if (holder instanceof Chest chest && silentEventManager.isLockedSilentChest(chest.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplodeLockedSilentChest(EntityExplodeEvent event) {
        event.blockList().removeIf(silentEventManager::isLockedSilentChest);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplodeLockedSilentChest(BlockExplodeEvent event) {
        event.blockList().removeIf(silentEventManager::isLockedSilentChest);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onGuardianDeath(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        silentEventManager.handleGuardianDeath(event.getEntity(), killer);
    }
}
