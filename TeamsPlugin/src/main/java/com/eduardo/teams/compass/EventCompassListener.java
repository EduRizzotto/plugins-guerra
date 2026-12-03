package com.eduardo.teams.compass;

import com.eduardo.teams.util.EventItemProtectionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Impede que as Bussolas de Evento sejam dropadas no chao, perdidas ao morrer, usadas em craft
 * ou guardadas em baus/slots externos, permitindo move-las livremente dentro do proprio inventario sem duplicar.
 */
public class EventCompassListener implements Listener {

    private final EventCompassManager compassManager;
    private final Runnable syncCompassesCallback;

    public EventCompassListener(EventCompassManager compassManager, Runnable syncCompassesCallback) {
        this.compassManager = compassManager;
        this.syncCompassesCallback = syncCompassesCallback;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDropCompass(PlayerDropItemEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItemDrop().getItemStack(), compassManager::isEventCompass)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(
                    Component.text("🧭 Esta bússola pertence ao evento ativo e some sozinha quando ele acabar!", NamedTextColor.YELLOW)
            );
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwapHandCompass(PlayerSwapHandItemsEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getMainHandItem(), compassManager::isEventCompass)
                || EventItemProtectionUtil.matchesOrContainedInBundle(event.getOffHandItem(), compassManager::isEventCompass)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(
                    Component.text("🧭 Você não pode mover a bússola do evento com a tecla F!", NamedTextColor.YELLOW)
            );
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(PlayerDeathEvent event) {
        EventItemProtectionUtil.stripMatchingFromDrops(event.getDrops(), compassManager::isEventCompass);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (EventItemProtectionUtil.matchesOrContainedInBundle(item, compassManager::isEventCompass)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (EventItemProtectionUtil.isOffhandSwapInvolvingEventItem(event, compassManager::isEventCompass)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendActionBar(Component.text("🧭 Você não pode mover a bússola do evento com a tecla F!", NamedTextColor.YELLOW));
            }
            return;
        }
        if (EventItemProtectionUtil.isBundleInteractionWithEventItem(event, compassManager::isEventCompass)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendActionBar(Component.text("🧭 A bússola do evento não pode ser colocada em Trouxas (Bundles)!", NamedTextColor.YELLOW));
            }
            return;
        }

        Inventory top = event.getView().getTopInventory();
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        ItemStack hotbar = (event.getClick().isKeyboardClick() && event.getHotbarButton() >= 0 && event.getWhoClicked() instanceof Player p)
                ? p.getInventory().getItem(event.getHotbarButton())
                : null;

        boolean involvesCompass = EventItemProtectionUtil.matchesOrContainedInBundle(current, compassManager::isEventCompass)
                || EventItemProtectionUtil.matchesOrContainedInBundle(cursor, compassManager::isEventCompass)
                || EventItemProtectionUtil.matchesOrContainedInBundle(hotbar, compassManager::isEventCompass);

        if (!involvesCompass) {
            return;
        }

        // No proprio inventario (2x2), permite mover livremente, mas bloqueia colocar nos slots de craft 2x2
        if (top.getType() == InventoryType.CRAFTING) {
            if (event.getSlotType() == InventoryType.SlotType.CRAFTING || event.getSlotType() == InventoryType.SlotType.RESULT) {
                event.setCancelled(true);
            }
            return;
        }

        // Em qualquer outro inventario aberto (bau, funil, shulker, fornalha, etc.), bloqueia mover a bussola para fora
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!EventItemProtectionUtil.matchesOrContainedInBundle(event.getOldCursor(), compassManager::isEventCompass)) {
            return;
        }
        Inventory top = event.getView().getTopInventory();
        if (top.getType() != InventoryType.CRAFTING) {
            event.setCancelled(true);
            return;
        }
        // Bloqueia arrastar sobre os slots de craft 2x2 (rawSlots 0..4 na view de Player)
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < top.getSize()) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (EventItemProtectionUtil.matchesOrContainedInBundle(player.getInventory().getItem(event.getHand()), compassManager::isEventCompass)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getPlayerItem(), compassManager::isEventCompass)
                || EventItemProtectionUtil.matchesOrContainedInBundle(event.getArmorStandItem(), compassManager::isEventCompass)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🧭 A bússola do evento não pode ser colocada em Suportes de Armadura!", NamedTextColor.YELLOW));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractDirectInsertBlock(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (EventItemProtectionUtil.isDirectInsertBlock(event.getClickedBlock())
                && EventItemProtectionUtil.matchesOrContainedInBundle(event.getItem(), compassManager::isEventCompass)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🧭 A bússola do evento não pode ser guardada em Vasos Decorados!", NamedTextColor.YELLOW));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        for (EventCompassManager.CompassEventType type : EventCompassManager.CompassEventType.values()) {
            compassManager.removeCompassFromPlayer(event.getPlayer(), type);
        }
        if (syncCompassesCallback != null) {
            syncCompassesCallback.run();
        }
    }
}
