package com.eduardo.teams.bankheist;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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

/**
 * Listener do evento Roubo ao Banco:
 * - Quebrar as 4 Travas de Redstone destranca o Cofre Blindado (+5 pts cada).
 * - Clicar direito ou quebrar o Tesouro Principal apos o cofre abrir concede +45 pts.
 * - Impede abrir baus do cofre antes das 4 travas serem quebradas e protege toda a estrutura do Banco.
 */
public class BankHeistListener implements Listener {

    private final BankHeistManager bankManager;

    public BankHeistListener(BankHeistManager bankManager) {
        this.bankManager = bankManager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!bankManager.isActive()) {
            return;
        }
        Block block = event.getBlock();
        if (bankManager.isLockBlock(block)) {
            event.setCancelled(true);
            bankManager.handleLockBroken(event.getPlayer(), block);
            return;
        }
        if (bankManager.isMainTreasureBlock(block)) {
            event.setCancelled(true);
            bankManager.handleMainTreasureClaim(event.getPlayer());
            return;
        }
        if (bankManager.isProtectedStructureBlock(block)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🏦 A estrutura do Banco Central é blindada! Quebre as 4 Travas de Redstone!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (!bankManager.isActive() || event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        if (bankManager.isMainTreasureBlock(clicked)) {
            event.setCancelled(true);
            bankManager.handleMainTreasureClaim(event.getPlayer());
            return;
        }
        if (bankManager.isVaultChest(clicked) && !bankManager.isVaultOpened()) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🔒 Os baús do cofre só destrancam após quebrar as 4 Travas de Segurança!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (bankManager.isActive()) {
            event.blockList().removeIf(b -> bankManager.isProtectedStructureBlock(b) || bankManager.isLockBlock(b));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (bankManager.isActive()) {
            event.blockList().removeIf(b -> bankManager.isProtectedStructureBlock(b) || bankManager.isLockBlock(b));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!bankManager.isActive()) return;
        for (Block b : event.getBlocks()) {
            if (bankManager.isProtectedStructureBlock(b) || bankManager.isLockBlock(b)
                    || bankManager.isProtectedStructureBlock(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!bankManager.isActive()) return;
        for (Block b : event.getBlocks()) {
            if (bankManager.isProtectedStructureBlock(b) || bankManager.isLockBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        bankManager.handlePlayerJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        bankManager.cleanupOrphansInChunk(event.getChunk());
    }
}
