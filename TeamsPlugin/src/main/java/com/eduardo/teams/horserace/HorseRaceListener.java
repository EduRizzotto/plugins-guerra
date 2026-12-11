package com.eduardo.teams.horserace;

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
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.HorseInventory;

/**
 * Listener da Corrida de Cavalos:
 * - Garante KeepInventory ligado durante toda a corrida.
 * - Bloqueia PvP na fase de Preparacao (largada), liberando assim que a corrida comeca.
 * - Impede Elytra, foguetes, Ender Pearls, Chorus Fruit e Portais para participantes.
 * - Protege sela/armadura dos cavalos de corrida contra roubo e remove drops ao morrerem.
 * - Protege os blocos do Arco de Chegada.
 */
public class HorseRaceListener implements Listener {

    private final HorseRaceManager raceManager;

    public HorseRaceListener(HorseRaceManager raceManager) {
        this.raceManager = raceManager;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (!raceManager.isActive()) {
            return;
        }
        // Dupla garantia de KeepInventory ligado durante toda a Corrida de Cavalos
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setKeepLevel(true);
        event.setDroppedExp(0);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        raceManager.handlePlayerRespawn(event.getPlayer(), event.getRespawnLocation());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPvpDuringPrep(EntityDamageByEntityEvent event) {
        if (!raceManager.isActive() || raceManager.getPhase() != HorseRaceManager.Phase.PREP) {
            return;
        }
        Player attacker = resolvePlayer(event.getDamager());
        if (attacker == null) {
            return;
        }
        if ((event.getEntity() instanceof Player victim && raceManager.isParticipant(victim.getUniqueId()))
                || raceManager.isParticipant(attacker.getUniqueId())
                || raceManager.isRaceHorse(event.getEntity())) {
            event.setCancelled(true);
            attacker.sendActionBar(Component.text("⏳ PvP bloqueado até a largada da Corrida!", NamedTextColor.YELLOW));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRaceHorseFallDamage(EntityDamageEvent event) {
        if (raceManager.isRaceHorse(event.getEntity()) && event.getCause() == EntityDamageEvent.DamageCause.FALL) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRaceHorseDeath(EntityDeathEvent event) {
        if (raceManager.isRaceHorse(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRaceHorseInventoryClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory() instanceof HorseInventory horseInv
                && horseInv.getHolder() instanceof Entity holder
                && raceManager.isRaceHorse(holder)) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendActionBar(Component.text("🐴 Os equipamentos do Cavalo de Corrida são bloqueados!", NamedTextColor.RED));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onParticipantTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        if (!raceManager.isParticipant(player.getUniqueId()) || raceManager.getPhase() != HorseRaceManager.Phase.RACING) {
            return;
        }
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT
                || cause == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_PORTAL
                || cause == PlayerTeleportEvent.TeleportCause.END_GATEWAY) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("🐴 Ender Pearls e Portais são proibidos na Corrida de Cavalos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onParticipantPortal(PlayerPortalEvent event) {
        if (raceManager.isParticipant(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🐴 Portais são proibidos durante a Corrida de Cavalos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onParticipantGlide(EntityToggleGlideEvent event) {
        if (event.isGliding() && event.getEntity() instanceof Player player && raceManager.isParticipant(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("🐴 Elytra é proibida durante a Corrida de Cavalos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onParticipantFirework(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (raceManager.isParticipant(player.getUniqueId())
                && event.getItem() != null
                && event.getItem().getType() == Material.FIREWORK_ROCKET
                && player.isGliding()) {
            event.setCancelled(true);
            player.sendActionBar(Component.text("🐴 Foguetes de Elytra são proibidos na Corrida de Cavalos!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (raceManager.isProtectedStructureBlock(event.getBlock())) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(Component.text("🏁 O Arco de Chegada é protegido!", NamedTextColor.RED));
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
    public void onPlayerJoin(PlayerJoinEvent event) {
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
