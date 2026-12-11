package com.eduardo.teams.boatrace;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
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
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;

/**
 * Listener da Corrida de Barcos no Gelo:
 * - PvP 100% DESLIGADO para todos os participantes (e protecao contra queda/dano na pista).
 * - Protege os barcos da corrida contra destruicao e impede Elytra/Ender Pearl/Portais.
 * - Protege toda a pista suspensa de Gelo Azul.
 */
public class BoatRaceListener implements Listener {

    private final BoatRaceManager raceManager;

    public BoatRaceListener(BoatRaceManager raceManager) {
        this.raceManager = raceManager;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPvpDamage(EntityDamageByEntityEvent event) {
        if (!raceManager.isActive()) {
            return;
        }
        Player attacker = resolvePlayer(event.getDamager());
        boolean victimIsParticipant = event.getEntity() instanceof Player v && raceManager.isParticipant(v.getUniqueId());
        boolean attackerIsParticipant = attacker != null && raceManager.isParticipant(attacker.getUniqueId());
        if (victimIsParticipant || attackerIsParticipant || raceManager.isRaceBoat(event.getEntity())) {
            event.setCancelled(true);
            if (attacker != null) {
                attacker.sendActionBar(Component.text("🕊 PvP está DESLIGADO na Corrida de Barcos no Gelo!", NamedTextColor.AQUA));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onParticipantEnvironmentalDamage(EntityDamageEvent event) {
        if (!raceManager.isActive()) {
            return;
        }
        if (event.getEntity() instanceof Player p && raceManager.isParticipant(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onParticipantDeath(PlayerDeathEvent event) {
        if (raceManager.isParticipant(event.getPlayer().getUniqueId())) {
            event.setKeepInventory(true);
            event.getDrops().clear();
            event.setKeepLevel(true);
            event.setDroppedExp(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleDamage(VehicleDamageEvent event) {
        if (raceManager.isRaceBoat(event.getVehicle())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        if (raceManager.isRaceBoat(event.getVehicle())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onParticipantTeleport(PlayerTeleportEvent event) {
        if (!raceManager.isParticipant(event.getPlayer().getUniqueId()) || raceManager.getPhase() != BoatRaceManager.Phase.RACING) {
            return;
        }
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT
                || cause == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_GATEWAY) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("⛵ Teleportes são proibidos durante a Corrida de Barcos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onParticipantPortal(PlayerPortalEvent event) {
        if (raceManager.isParticipant(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onParticipantGlide(EntityToggleGlideEvent event) {
        if (event.isGliding() && event.getEntity() instanceof Player p && raceManager.isParticipant(p.getUniqueId())) {
            event.setCancelled(true);
            p.sendActionBar(Component.text("⛵ Elytra é proibida na Corrida de Barcos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onParticipantFirework(PlayerInteractEvent event) {
        Player p = event.getPlayer();
        if (raceManager.isParticipant(p.getUniqueId())
                && event.getItem() != null
                && event.getItem().getType() == Material.FIREWORK_ROCKET
                && p.isGliding()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (raceManager.isProtectedStructureBlock(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("❄ A Pista de Gelo da corrida é protegida!", NamedTextColor.AQUA));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (raceManager.isActive()) {
            event.blockList().removeIf(raceManager::isProtectedStructureBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (raceManager.isActive()) {
            event.blockList().removeIf(raceManager::isProtectedStructureBlock);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!raceManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (raceManager.isProtectedStructureBlock(b)
                    || raceManager.isProtectedStructureBlock(b.getRelative(event.getDirection()))) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!raceManager.isActive()) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (raceManager.isProtectedStructureBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        raceManager.handlePlayerJoin(event.getPlayer());
    }

    private Player resolvePlayer(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }
}
