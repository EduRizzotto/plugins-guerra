package com.eduardo.teams.relic;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.util.EventItemProtectionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Listener do evento Portador da Reliquia: controla coleta, queda na morte/quit e protecoes anti-exploit.
 */
public class RelicListener implements Listener {

    private final TeamsPlugin plugin;
    private final RelicManager relicManager;

    public RelicListener(TeamsPlugin plugin, RelicManager relicManager) {
        this.plugin = plugin;
        this.relicManager = relicManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickupRelic(EntityPickupItemEvent event) {
        ItemStack stack = event.getItem().getItemStack();
        if (EventItemProtectionUtil.isBundle(stack)
                && EventItemProtectionUtil.stripMatchingFromBundleStack(stack, relicManager::isRelicItem)) {
            event.getItem().setItemStack(stack);
            return;
        }
        if (!relicManager.isRelicItem(stack)) {
            return;
        }

        // Impede que mobs (Zumbis,Raposas,Golfinhos,Allays) peguem a Reliquia
        if (!(event.getEntity() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }

        // Bloqueia reuso de reliquias antigas/duplicadas que nao sejam a entidade oficial do evento atual
        if (!relicManager.isActiveDroppedRelicEntity(event.getItem().getUniqueId())) {
            event.setCancelled(true);
            event.getItem().remove();
            player.sendActionBar(Component.text("👑 Esta Relíquia expirou e foi removida!", NamedTextColor.RED));
            return;
        }

        // Exige time para participar da Reliquia
        if (!relicManager.hasValidTeam(player)) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("👑 Você precisa pertencer a um time (/team) para pegar a Relíquia!", NamedTextColor.RED));
            return;
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> relicManager.handleCarrierPickup(player), 1L);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHopperPickup(InventoryPickupItemEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItem().getItemStack(), relicManager::isRelicItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRelicItemDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Item item && relicManager.isRelicItem(item.getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRelicDespawn(ItemDespawnEvent event) {
        if (relicManager.isRelicItem(event.getEntity().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCarrierDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        boolean removed = EventItemProtectionUtil.stripMatchingFromDrops(event.getDrops(), relicManager::isRelicItem);
        if (removed || relicManager.isCarrier(victim.getUniqueId())) {
            relicManager.handleCarrierLostRelic(victim, victim.getKiller(), false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCarrierQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (relicManager.isCarrier(player.getUniqueId())) {
            relicManager.handleCarrierLostRelic(player, null, true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDropRelic(PlayerDropItemEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItemDrop().getItemStack(), relicManager::isRelicItem)) {
            event.setCancelled(true);
            Player player = event.getPlayer();
            player.sendActionBar(
                    Component.text("👑 Você não pode largar a Relíquia manualmente! Segure-a até o fim!", NamedTextColor.RED)
            );
            Bukkit.getScheduler().runTask(plugin, player::updateInventory);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwapHandWithRelic(PlayerSwapHandItemsEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getMainHandItem(), relicManager::isRelicItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(event.getOffHandItem(), relicManager::isRelicItem)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(
                    Component.text("👑 Você não pode trocar a Relíquia de mão com a tecla F!", NamedTextColor.RED)
            );
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepareCraftWithRelic(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (EventItemProtectionUtil.matchesOrContainedInBundle(item, relicManager::isRelicItem)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClickWithRelic(InventoryClickEvent event) {
        if (EventItemProtectionUtil.isOffhandSwapInvolvingEventItem(event, relicManager::isRelicItem)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendActionBar(Component.text("👑 Você não pode mover a Relíquia com a tecla F!", NamedTextColor.RED));
            }
            return;
        }
        if (EventItemProtectionUtil.isBundleInteractionWithEventItem(event, relicManager::isRelicItem)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendActionBar(Component.text("👑 A Relíquia não pode ser colocada em Trouxas (Bundles)!", NamedTextColor.RED));
            }
            return;
        }

        Inventory top = event.getView().getTopInventory();
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        ItemStack hotbar = (event.getClick().isKeyboardClick() && event.getHotbarButton() >= 0 && event.getWhoClicked() instanceof Player p)
                ? p.getInventory().getItem(event.getHotbarButton())
                : null;

        boolean involvesRelic = EventItemProtectionUtil.matchesOrContainedInBundle(current, relicManager::isRelicItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(cursor, relicManager::isRelicItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(hotbar, relicManager::isRelicItem);

        if (!involvesRelic) {
            return;
        }

        if (top.getType() == InventoryType.CRAFTING) {
            InventoryAction action = event.getAction();
            if (action == InventoryAction.DROP_ALL_SLOT
                    || action == InventoryAction.DROP_ONE_SLOT
                    || action == InventoryAction.DROP_ALL_CURSOR
                    || action == InventoryAction.DROP_ONE_CURSOR) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player p) {
                    p.sendActionBar(Component.text("👑 Você não pode largar a Relíquia manualmente! Segure-a até o fim!", NamedTextColor.RED));
                    Bukkit.getScheduler().runTask(plugin, p::updateInventory);
                }
                return;
            }
            if (event.getSlotType() == InventoryType.SlotType.CRAFTING || event.getSlotType() == InventoryType.SlotType.RESULT) {
                event.setCancelled(true);
            }
            return; // Inventario proprio do jogador
        }

        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player p) {
            p.sendActionBar(Component.text("👑 A Relíquia da Guerra não pode ser guardada em baús ou blocos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryDragWithRelic(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getType() != InventoryType.CRAFTING
                && EventItemProtectionUtil.matchesOrContainedInBundle(event.getOldCursor(), relicManager::isRelicItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntityWithRelic(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItem(event.getHand());
        if (EventItemProtectionUtil.matchesOrContainedInBundle(item, relicManager::isRelicItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStandManipulateWithRelic(PlayerArmorStandManipulateEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getPlayerItem(), relicManager::isRelicItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(event.getArmorStandItem(), relicManager::isRelicItem)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("👑 A Relíquia não pode ser colocada em Suportes de Armadura!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractDirectInsertBlockWithRelic(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (EventItemProtectionUtil.isDirectInsertBlock(event.getClickedBlock())
                && EventItemProtectionUtil.matchesOrContainedInBundle(event.getItem(), relicManager::isRelicItem)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("👑 A Relíquia não pode ser guardada em Vasos Decorados!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrinkMilk(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        if (event.getItem().getType() == Material.MILK_BUCKET && relicManager.isCarrier(player.getUniqueId())) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> relicManager.applyCarrierGlow(player), 2L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        relicManager.onChunkEntitiesLoaded(event.getChunk());
    }
}
