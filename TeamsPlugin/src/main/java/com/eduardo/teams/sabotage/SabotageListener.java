package com.eduardo.teams.sabotage;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.util.EventItemProtectionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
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
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Listener do evento Sabotagem: coleta da bomba, plantio/desarme no Altar e protecoes anti-exploit completas.
 */
public class SabotageListener implements Listener {

    private final TeamsPlugin plugin;
    private final SabotageManager sabotageManager;

    public SabotageListener(TeamsPlugin plugin, SabotageManager sabotageManager) {
        this.plugin = plugin;
        this.sabotageManager = sabotageManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickupBomb(EntityPickupItemEvent event) {
        ItemStack stack = event.getItem().getItemStack();
        if (EventItemProtectionUtil.isBundle(stack)
                && EventItemProtectionUtil.stripMatchingFromBundleStack(stack, sabotageManager::isBombItem)) {
            event.getItem().setItemStack(stack);
            return;
        }
        if (!sabotageManager.isBombItem(stack)) {
            return;
        }

        if (!(event.getEntity() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }

        if (!sabotageManager.isActiveDroppedBombEntity(event.getItem().getUniqueId())
                || !sabotageManager.isCurrentEventBombItem(stack)) {
            event.setCancelled(true);
            event.getItem().remove();
            player.sendActionBar(Component.text("💣 Esta Bomba expirou e foi removida!", NamedTextColor.RED));
            return;
        }

        if (!sabotageManager.hasValidTeam(player)) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("💣 Você precisa pertencer a um time (/team) para pegar a Bomba!", NamedTextColor.RED));
            return;
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> sabotageManager.handleCarrierPickup(player), 1L);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHopperPickup(InventoryPickupItemEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItem().getItemStack(), sabotageManager::isBombItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBombItemDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Item item && sabotageManager.isBombItem(item.getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDefuserDamaged(EntityDamageEvent event) {
        if (sabotageManager.isActive() && event.getEntity() instanceof Player player && event.getFinalDamage() > 0.0) {
            sabotageManager.handleDefuserDamaged(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBombDespawn(ItemDespawnEvent event) {
        if (sabotageManager.isBombItem(event.getEntity().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCarrierDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        boolean removed = EventItemProtectionUtil.stripMatchingFromDrops(event.getDrops(), sabotageManager::isBombItem);
        if (removed || sabotageManager.isCarrier(victim.getUniqueId())) {
            sabotageManager.handleCarrierLostBomb(victim, victim.getKiller(), false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (sabotageManager.isCarrier(player.getUniqueId())) {
            sabotageManager.handleCarrierLostBomb(player, null, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        sabotageManager.handlePlayerJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlaceBomb(BlockPlaceEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItemInHand(), sabotageManager::isBombItem)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("💣 Você não pode colocar a Bomba no chão! Leve-a até o Altar de Detonação!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteractAltarOrDirectBlock(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.RIGHT_CLICK_AIR) {
            return;
        }
        Player player = event.getPlayer();

        // Bloqueia esconder bomba em Vaso Decorado / Estante Cinzelada
        if (action == Action.RIGHT_CLICK_BLOCK
                && EventItemProtectionUtil.isDirectInsertBlock(event.getClickedBlock())
                && EventItemProtectionUtil.matchesOrContainedInBundle(event.getItem(), sabotageManager::isBombItem)) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("💣 A Bomba não pode ser guardada em Vasos Decorados!", NamedTextColor.RED));
            return;
        }

        // Bloqueia foguetes de Elytra carregando a bomba
        if (sabotageManager.isCarrier(player.getUniqueId())
                && event.getItem() != null
                && event.getItem().getType() == Material.FIREWORK_ROCKET
                && player.isGliding()) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("💣 Você não pode usar foguetes de Elytra carregando a Bomba!", NamedTextColor.RED));
            return;
        }

        if (!sabotageManager.isActive()) {
            return;
        }

        // Interacao com o Altar (clique direito em qualquer bloco do Altar ou proximo ao Altar)
        Block clicked = event.getClickedBlock();
        boolean clickedAltar = clicked != null && sabotageManager.isAltarBlock(clicked);
        if (clickedAltar || (action == Action.RIGHT_CLICK_BLOCK && clicked != null && sabotageManager.isNearAltar(clicked.getLocation()))) {
            event.setCancelled(true);
            sabotageManager.handleAltarRightClick(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDropBomb(PlayerDropItemEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItemDrop().getItemStack(), sabotageManager::isBombItem)) {
            event.setCancelled(true);
            Player player = event.getPlayer();
            player.sendActionBar(Component.text("💣 Você não pode largar a Bomba manualmente! Leve-a até o Altar!", NamedTextColor.RED));
            Bukkit.getScheduler().runTask(plugin, player::updateInventory);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwapHandWithBomb(PlayerSwapHandItemsEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getMainHandItem(), sabotageManager::isBombItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(event.getOffHandItem(), sabotageManager::isBombItem)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("💣 Você não pode mover a Bomba com a tecla F!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPrepareCraftWithBomb(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (EventItemProtectionUtil.matchesOrContainedInBundle(item, sabotageManager::isBombItem)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClickWithBomb(InventoryClickEvent event) {
        if (EventItemProtectionUtil.isOffhandSwapInvolvingEventItem(event, sabotageManager::isBombItem)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendActionBar(Component.text("💣 Você não pode mover a Bomba com a tecla F!", NamedTextColor.RED));
            }
            return;
        }
        if (EventItemProtectionUtil.isBundleInteractionWithEventItem(event, sabotageManager::isBombItem)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendActionBar(Component.text("💣 A Bomba não pode ser colocada em Trouxas (Bundles)!", NamedTextColor.RED));
            }
            return;
        }

        Inventory top = event.getView().getTopInventory();
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        ItemStack hotbar = (event.getClick().isKeyboardClick() && event.getHotbarButton() >= 0 && event.getWhoClicked() instanceof Player p)
                ? p.getInventory().getItem(event.getHotbarButton())
                : null;

        boolean involvesBomb = EventItemProtectionUtil.matchesOrContainedInBundle(current, sabotageManager::isBombItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(cursor, sabotageManager::isBombItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(hotbar, sabotageManager::isBombItem);

        if (!involvesBomb) {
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
                    p.sendActionBar(Component.text("💣 Você não pode largar a Bomba manualmente!", NamedTextColor.RED));
                    Bukkit.getScheduler().runTask(plugin, p::updateInventory);
                }
                return;
            }
            if (event.getSlotType() == InventoryType.SlotType.CRAFTING || event.getSlotType() == InventoryType.SlotType.RESULT) {
                event.setCancelled(true);
            }
            return;
        }

        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player p) {
            p.sendActionBar(Component.text("💣 A Bomba não pode ser guardada em baús ou Ender Chests!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryDragWithBomb(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getType() != InventoryType.CRAFTING
                && EventItemProtectionUtil.matchesOrContainedInBundle(event.getOldCursor(), sabotageManager::isBombItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntityWithBomb(PlayerInteractEntityEvent event) {
        ItemStack item = event.getPlayer().getInventory().getItem(event.getHand());
        if (EventItemProtectionUtil.matchesOrContainedInBundle(item, sabotageManager::isBombItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStandManipulateWithBomb(PlayerArmorStandManipulateEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getPlayerItem(), sabotageManager::isBombItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(event.getArmorStandItem(), sabotageManager::isBombItem)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("💣 A Bomba não pode ser colocada em Suportes de Armadura!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCarrierTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        if (!sabotageManager.isCarrier(player.getUniqueId())) {
            return;
        }
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT
                || cause == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_GATEWAY
                || cause == PlayerTeleportEvent.TeleportCause.COMMAND
                || cause == PlayerTeleportEvent.TeleportCause.PLUGIN) {
            event.setCancelled(true);
            player.sendMessage(Component.text("💣 Você não pode teleportar ou usar portais carregando a Bomba!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCarrierPortal(PlayerPortalEvent event) {
        if (sabotageManager.isCarrier(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("💣 Você não pode entrar em portais carregando a Bomba!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCarrierToggleGlide(EntityToggleGlideEvent event) {
        if (event.isGliding() && event.getEntity() instanceof Player player && sabotageManager.isCarrier(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("💣 Você não pode voar de Elytra carregando a Bomba!", NamedTextColor.RED));
        }
    }

    // Protecao das estruturas do Altar e Pedestal
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (sabotageManager.isProtectedStructureBlock(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("💣 Os blocos do evento Sabotagem são protegidos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (sabotageManager.isActive()) {
            event.blockList().removeIf(sabotageManager::isProtectedStructureBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (sabotageManager.isActive()) {
            event.blockList().removeIf(sabotageManager::isProtectedStructureBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!sabotageManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (sabotageManager.isProtectedStructureBlock(b)
                    || sabotageManager.isProtectedStructureBlock(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!sabotageManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (sabotageManager.isProtectedStructureBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }
}
