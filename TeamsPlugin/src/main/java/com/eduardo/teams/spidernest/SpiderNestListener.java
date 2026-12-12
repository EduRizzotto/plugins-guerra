package com.eduardo.teams.spidernest;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkLoadEvent;

/**
 * Listener do evento Ninho da Aranha Rainha:
 * - Registra dano de cada time na Aranha Rainha e premia o golpe final e filhotes.
 * - Permite cortar/queimar as teias do ninho sem dropar teias infinitas e protege a estrutura solida.
 */
public class SpiderNestListener implements Listener {

    private final SpiderNestManager nestManager;

    public SpiderNestListener(SpiderNestManager nestManager) {
        this.nestManager = nestManager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onQueenDamage(EntityDamageByEntityEvent event) {
        if (!nestManager.isActive() || !nestManager.isSpiderQueen(event.getEntity())) {
            return;
        }
        Player attacker = resolvePlayer(event.getDamager());
        if (attacker != null) {
            nestManager.handleQueenDamaged(attacker, event.getFinalDamage());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onSpiderDeath(EntityDeathEvent event) {
        if (!nestManager.isActive()) {
            return;
        }
        if (nestManager.isSpiderQueen(event.getEntity())) {
            event.getDrops().clear();
            nestManager.handleQueenKilled(event.getEntity().getKiller(), event.getEntity().getLocation());
            return;
        }
        if (nestManager.isSpiderMinion(event.getEntity())) {
            event.getDrops().clear();
            nestManager.handleMinionKilled(event.getEntity().getKiller());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (!nestManager.isActive()) {
            return;
        }
        Block b = event.getBlock();
        if (nestManager.isBreakableNestWeb(b)) {
            event.setDropItems(false); // Permite cortar as teias para lutar sem farmar teia infinita
            return;
        }
        if (nestManager.isProtectedSolidBlock(b)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🕷 As paredes do Ninho da Aranha Rainha são protegidas!", NamedTextColor.DARK_PURPLE));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (nestManager.isActive()) {
            event.blockList().removeIf(nestManager::isProtectedSolidBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (nestManager.isActive()) {
            event.blockList().removeIf(nestManager::isProtectedSolidBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!nestManager.isActive()) return;
        for (Block b : event.getBlocks()) {
            if (nestManager.isProtectedSolidBlock(b) || nestManager.isProtectedSolidBlock(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!nestManager.isActive()) return;
        for (Block b : event.getBlocks()) {
            if (nestManager.isProtectedSolidBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        nestManager.handlePlayerJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        nestManager.cleanupOrphansInChunk(event.getChunk());
    }

    private Player resolvePlayer(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player shooter) return shooter;
        return null;
    }
}
