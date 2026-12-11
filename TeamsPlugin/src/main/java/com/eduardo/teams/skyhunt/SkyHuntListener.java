package com.eduardo.teams.skyhunt;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;

/**
 * Listener do evento Caca aos Alvos Aereos:
 * - Contabiliza abates dos Phantoms Dourados e do Phantom Imperador.
 * - Protege a Arena e as 4 Torres de Arqueiro contra quebra/explosoes/pistoes.
 */
public class SkyHuntListener implements Listener {

    private final SkyHuntManager skyManager;

    public SkyHuntListener(SkyHuntManager skyManager) {
        this.skyManager = skyManager;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPhantomDeath(EntityDeathEvent event) {
        if (!skyManager.isActive()) return;
        if (skyManager.isNormalTarget(event.getEntity()) || skyManager.isBossTarget(event.getEntity())) {
            skyManager.handleTargetKilled(event.getEntity(), event.getEntity().getKiller(), event.getDrops());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (skyManager.isProtectedStructureBlock(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🎯 As torres da Arena de Alvos Aéreos são protegidas!", NamedTextColor.YELLOW));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (skyManager.isActive()) {
            event.blockList().removeIf(skyManager::isProtectedStructureBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (skyManager.isActive()) {
            event.blockList().removeIf(skyManager::isProtectedStructureBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!skyManager.isActive()) return;
        for (Block b : event.getBlocks()) {
            if (skyManager.isProtectedStructureBlock(b) || skyManager.isProtectedStructureBlock(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!skyManager.isActive()) return;
        for (Block b : event.getBlocks()) {
            if (skyManager.isProtectedStructureBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        skyManager.handleEntitiesLoad(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        skyManager.handlePlayerJoin(event.getPlayer());
    }
}
