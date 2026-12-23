package com.eduardo.teams.ctf;

import com.eduardo.teams.ctf.CtfManager.FlagStatus;
import com.eduardo.teams.ctf.CtfManager.TeamFlag;
import com.eduardo.teams.util.EventItemProtectionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Listener para todas as mecanicas do evento Capture The Flag (/capturetheflag).
 */
public class CtfListener implements Listener {

    private final CtfManager ctfManager;

    public CtfListener(CtfManager ctfManager) {
        this.ctfManager = ctfManager;
    }

    // =========================================================================
    // 1. ROUBAR BANDEIRA NA BASE INIMIGA & PROTECAO DO ESTANDARTE / SUPORTE
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        Block block = event.getBlock();
        TeamFlag flag = ctfManager.getFlagAtBlock(block);
        if (flag != null) {
            event.setCancelled(true);
            if (flag.getStatus() == FlagStatus.AT_BASE) {
                ctfManager.tryStealFlagFromBase(event.getPlayer(), flag);
            }
            return;
        }

        if (ctfManager.isSupportBlockOfActiveFlag(block)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚩 Você não pode quebrar o bloco de suporte de uma bandeira do Capture The Flag!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteractFlagBlock(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack handItem = event.getItem();

        // Impede inserir a bandeira CTF em Vasos Decorados (mesmo fora de eventos ou durante)
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK
                && EventItemProtectionUtil.isDirectInsertBlock(event.getClickedBlock())
                && EventItemProtectionUtil.matchesOrContainedInBundle(handItem, ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("🚩 A bandeira não pode ser guardada em Vasos Decorados!", NamedTextColor.RED));
            return;
        }

        if (!ctfManager.isActive()) {
            return;
        }

        // Bloqueia foguetes de impulso com Elytra para TODOS os jogadores durante o CTF
        if (handItem != null && handItem.getType() == Material.FIREWORK_ROCKET
                && player.getGameMode() != GameMode.CREATIVE
                && player.getGameMode() != GameMode.SPECTATOR) {
            ItemStack chest = player.getInventory().getChestplate();
            if (player.isGliding() || (chest != null && chest.getType() == Material.ELYTRA)) {
                event.setCancelled(true);
                player.setGliding(false);
                player.sendActionBar(Component.text("🚩 O uso de Elytra e Foguetes está bloqueado durante o Capture The Flag!", NamedTextColor.RED));
                return;
            }
        }

        // Bloqueia itens de mobilidade/teleporte para quem esta carregando a bandeira
        if (handItem != null && ctfManager.isCarryingFlag(player.getUniqueId())) {
            Material mat = handItem.getType();
            boolean isRiptideTrident = mat == Material.TRIDENT
                    && handItem.getEnchantmentLevel(Enchantment.RIPTIDE) > 0;
            if (mat == Material.ENDER_PEARL
                    || mat == Material.CHORUS_FRUIT
                    || mat == Material.FIREWORK_ROCKET
                    || mat == Material.WIND_CHARGE
                    || isRiptideTrident) {
                event.setCancelled(true);
                player.sendMessage(Component.text("🚩 Você não pode usar Ender Pearl, Chorus Fruit, Foguetes, Wind Charge ou Tridente com Riptide enquanto carrega a bandeira! Vá a pé!", NamedTextColor.RED));
                return;
            }
        }

        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }

        Block clicked = event.getClickedBlock();
        if (clicked != null && (event.getAction() == Action.RIGHT_CLICK_BLOCK || event.getAction() == Action.LEFT_CLICK_BLOCK)) {
            TeamFlag flag = ctfManager.getFlagAtBlock(clicked);
            if (flag != null && flag.getStatus() == FlagStatus.AT_BASE) {
                event.setCancelled(true);
                ctfManager.tryStealFlagFromBase(player, flag);
                return;
            }
        }

        if (handItem != null
                && (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)
                && ctfManager.getCompassManager() != null
                && ctfManager.getCompassManager().getCompassType(handItem) == com.eduardo.teams.compass.EventCompassManager.CompassEventType.CTF) {
            event.setCancelled(true);
            ctfManager.cyclePlayerCompassTarget(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (ctfManager.isCtfFlagItem(event.getItemInHand())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚩 Você não pode colocar a bandeira no chão! Atacantes devem levá-la a 200 blocos; defensores devem levá-la ao pedestal!", NamedTextColor.RED));
            return;
        }
        if (ctfManager.isActive() && ctfManager.isProtectedFlagOrSupportBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        event.blockList().removeIf(ctfManager::isProtectedFlagOrSupportBlock);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        event.blockList().removeIf(ctfManager::isProtectedFlagOrSupportBlock);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        if (ctfManager.isActive() && ctfManager.isProtectedFlagOrSupportBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLiquidFlowBreakBanner(BlockFromToEvent event) {
        if (ctfManager.isActive() && ctfManager.isProtectedFlagOrSupportBlock(event.getToBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPhysics(BlockPhysicsEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        TeamFlag flag = ctfManager.getFlagAtBlock(event.getBlock());
        if (flag != null && flag.getStatus() == FlagStatus.AT_BASE) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (ctfManager.isProtectedFlagOrSupportBlock(b)
                    || ctfManager.isProtectedFlagOrSupportBlock(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (ctfManager.isProtectedFlagOrSupportBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    // =========================================================================
    // 2. CORRER PARA A BASE: CAPTURA INSTANTANEA AO ENTRAR NO RAIO DA BASE
    // =========================================================================

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCarrierMove(PlayerMoveEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()) {
            return;
        }
        Player player = event.getPlayer();
        if (ctfManager.isCarryingFlag(player.getUniqueId())) {
            ctfManager.checkCarrierReachedBase(player, to);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCarrierTeleport(PlayerTeleportEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        Player player = event.getPlayer();
        PlayerTeleportEvent.TeleportCause cause = event.getCause();

        // Bloqueia entrada no Nether para TODOS os jogadores durante o Capture The Flag
        if (event.getTo() != null && event.getTo().getWorld() != null
                && event.getTo().getWorld().getEnvironment() == org.bukkit.World.Environment.NETHER
                && (event.getFrom().getWorld() == null || event.getFrom().getWorld().getEnvironment() != org.bukkit.World.Environment.NETHER)) {
            event.setCancelled(true);
            player.sendMessage(Component.text("🚩 O Nether está bloqueado durante o evento Capture The Flag!", NamedTextColor.RED));
            return;
        }

        if (!ctfManager.isCarryingFlag(player.getUniqueId())) {
            return;
        }
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT
                || cause == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_GATEWAY
                || cause == PlayerTeleportEvent.TeleportCause.COMMAND
                || cause == PlayerTeleportEvent.TeleportCause.PLUGIN) {
            event.setCancelled(true);
            player.sendMessage(Component.text("🚩 Você não pode se teleportar ou usar portais enquanto carrega a bandeira! Vá a pé!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCarrierPortal(PlayerPortalEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        Player player = event.getPlayer();
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
                || (event.getTo() != null && event.getTo().getWorld() != null
                && event.getTo().getWorld().getEnvironment() == org.bukkit.World.Environment.NETHER)) {
            event.setCancelled(true);
            player.sendMessage(Component.text("🚩 O Nether está bloqueado durante o evento Capture The Flag!", NamedTextColor.RED));
            return;
        }
        if (ctfManager.isCarryingFlag(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendMessage(Component.text("🚩 Você não pode usar portais do Nether/End enquanto carrega a bandeira!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCarrierToggleGlide(EntityToggleGlideEvent event) {
        if (!ctfManager.isActive() || !event.isGliding()) {
            return;
        }
        if (event.getEntity() instanceof Player player
                && player.getGameMode() != GameMode.CREATIVE
                && player.getGameMode() != GameMode.SPECTATOR) {
            event.setCancelled(true);
            player.setGliding(false);
            player.sendActionBar(Component.text("🚩 O uso de Elytra está bloqueado durante o Capture The Flag!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCarrierMount(EntityMountEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        if (event.getEntity() instanceof Player player && ctfManager.isCarryingFlag(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("🚩 Você não pode usar montarias ou veículos enquanto carrega a bandeira!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCarrierVehicleEnter(VehicleEnterEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        if (event.getEntered() instanceof Player player && ctfManager.isCarryingFlag(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("🚩 Você não pode entrar em barcos, carrinhos ou veículos enquanto carrega a bandeira!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCarrierRiptide(PlayerRiptideEvent event) {
        if (!ctfManager.isActive()) {
            return;
        }
        Player player = event.getPlayer();
        if (ctfManager.isCarryingFlag(player.getUniqueId())) {
            player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
            player.sendActionBar(Component.text("🚩 Riptide bloqueado enquanto carrega a bandeira!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArmorStandManipulateWithFlag(PlayerArmorStandManipulateEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getPlayerItem(), ctfManager::isCtfFlagItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(event.getArmorStandItem(), ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🚩 A bandeira não pode ser colocada em Suportes de Armadura!", NamedTextColor.RED));
        }
    }

    // =========================================================================
    // 3. PROTECAO DO ITEM DA BANDEIRA NO INVENTARIO, MORTE, QUIT E CHAO
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDropFlag(PlayerDropItemEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItemDrop().getItemStack(), ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("🚩 Você não pode largar a bandeira! Leve-a a 200 blocos (atacante) ou de volta ao pedestal (defensor)!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSwapHandWithFlag(PlayerSwapHandItemsEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getMainHandItem(), ctfManager::isCtfFlagItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(event.getOffHandItem(), ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🚩 Você não pode trocar a bandeira de mão com a tecla F!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPrepareCraftWithFlag(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (EventItemProtectionUtil.matchesOrContainedInBundle(item, ctfManager::isCtfFlagItem)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (EventItemProtectionUtil.isOffhandSwapInvolvingEventItem(event, ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("🚩 Você não pode mover a bandeira com a tecla F!", NamedTextColor.RED));
            return;
        }
        if (EventItemProtectionUtil.isBundleInteractionWithEventItem(event, ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("🚩 A bandeira não pode ser colocada em Trouxas (Bundles)!", NamedTextColor.RED));
            return;
        }

        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        ItemStack hotbar = (event.getHotbarButton() >= 0) ? player.getInventory().getItem(event.getHotbarButton()) : null;

        boolean involvesFlag = EventItemProtectionUtil.matchesOrContainedInBundle(current, ctfManager::isCtfFlagItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(cursor, ctfManager::isCtfFlagItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(hotbar, ctfManager::isCtfFlagItem);
        if (!involvesFlag) {
            return;
        }

        Inventory topInv = event.getView().getTopInventory();
        if (topInv.getType() != InventoryType.CRAFTING && topInv.getType() != InventoryType.CREATIVE) {
            event.setCancelled(true);
            player.sendMessage(Component.text("🚩 Você não pode guardar a bandeira em baús ou recipientes!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getOldCursor(), ctfManager::isCtfFlagItem)) {
            Inventory topInv = event.getView().getTopInventory();
            if (topInv.getType() != InventoryType.CRAFTING && topInv.getType() != InventoryType.CREATIVE) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryMoveItem(InventoryMoveItemEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItem(), ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHopperPickupFlag(InventoryPickupItemEvent event) {
        if (EventItemProtectionUtil.matchesOrContainedInBundle(event.getItem().getItemStack(), ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractEntityWithFlag(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        ItemStack main = player.getInventory().getItemInMainHand();
        ItemStack off = player.getInventory().getItemInOffHand();
        if (EventItemProtectionUtil.matchesOrContainedInBundle(main, ctfManager::isCtfFlagItem)
                || EventItemProtectionUtil.matchesOrContainedInBundle(off, ctfManager::isCtfFlagItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickupDroppedFlag(EntityPickupItemEvent event) {
        Item itemEntity = event.getItem();
        ItemStack stack = itemEntity.getItemStack();
        if (EventItemProtectionUtil.isBundle(stack)
                && EventItemProtectionUtil.stripMatchingFromBundleStack(stack, ctfManager::isCtfFlagItem)) {
            itemEntity.setItemStack(stack);
            return;
        }
        if (!ctfManager.isCtfFlagItem(stack)) {
            return;
        }

        event.setCancelled(true);
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }

        String flagTeamKey = ctfManager.getFlagTeamKeyFromItem(stack);
        if (!ctfManager.isActiveDroppedFlagEntity(itemEntity.getUniqueId(), flagTeamKey)) {
            itemEntity.remove();
            return;
        }
        ctfManager.handlePickupDroppedFlag(player, itemEntity, flagTeamKey);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCarrierDeath(PlayerDeathEvent event) {
        Player dead = event.getEntity();
        EventItemProtectionUtil.stripMatchingFromDrops(event.getDrops(), ctfManager::isCtfFlagItem);
        if (ctfManager.isCarryingFlag(dead.getUniqueId())) {
            ctfManager.handleCarrierLostFlag(dead, dead.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCarrierQuit(PlayerQuitEvent event) {
        Player quitter = event.getPlayer();
        if (ctfManager.isCarryingFlag(quitter.getUniqueId())) {
            ctfManager.handleCarrierLostFlag(quitter, quitter.getLocation());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        ctfManager.handlePlayerJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        ctfManager.onChunkEntitiesLoaded(event.getChunk());
    }
}
