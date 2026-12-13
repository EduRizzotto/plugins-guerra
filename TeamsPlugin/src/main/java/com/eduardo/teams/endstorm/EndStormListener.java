package com.eduardo.teams.endstorm;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Shulker;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;

/**
 * Listener para o evento Tempestade do End (/tempestadeend).
 * Jogadores podem colocar e quebrar blocos livremente na estrutura da Fenda em X.
 */
public class EndStormListener implements Listener {

    private final EndStormManager stormManager;

    public EndStormListener(EndStormManager stormManager) {
        this.stormManager = stormManager;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        stormManager.cleanupOrphansInChunk(event.getChunk());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCrystalDamage(EntityDamageEvent event) {
        if (!stormManager.isActive() || !stormManager.isRiftCrystal(event.getEntity())) {
            return;
        }
        // Cancela a explosao vanilla do End Crystal e processa HP customizado
        event.setCancelled(true);
        if (event instanceof EntityDamageByEntityEvent byEntity) {
            Player attacker = resolveAttacker(byEntity.getDamager());
            if (attacker != null) {
                stormManager.handleCrystalHit(attacker, event.getDamage());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGuardianDeath(EntityDeathEvent event) {
        if (!stormManager.isActive()) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (stormManager.isRiftGuardian(entity)) {
            stormManager.handleGuardianKilled(entity, entity.getKiller(), event.getDrops());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGuardianPickUpBlock(EntityChangeBlockEvent event) {
        if (stormManager.isActive() && stormManager.isRiftGuardian(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGuardianTeleportFar(EntityTeleportEvent event) {
        if (!stormManager.isActive() || !stormManager.isRiftGuardian(event.getEntity())) {
            return;
        }
        // Impede que Sentinelas Shulker se teleportem para longe dos pedestais da cratera
        if (event.getEntity() instanceof Shulker) {
            event.setCancelled(true);
            return;
        }
        Location center = stormManager.getBaseCenter();
        Location to = event.getTo();
        if (center == null || to == null || to.getWorld() == null || !to.getWorld().equals(center.getWorld())) {
            event.setCancelled(true);
            return;
        }
        // Mantem os Endermen/Shulkers dentro do raio de 120 blocos da Fenda em X de 200 blocos
        if (to.distanceSquared(center) > 14400.0) {
            event.setCancelled(true);
        }
    }

    // Jogadores podem quebrar e colocar blocos livremente na estrutura;
    // apenas registramos o estado original antes da edicao para restaurar o terreno no final do evento.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBlockBreakRecordOriginal(BlockBreakEvent event) {
        if (stormManager.isActive()) {
            stormManager.recordOriginalBlockBeforePlayerEdit(event.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBlockPlaceRecordOriginal(BlockPlaceEvent event) {
        if (!stormManager.isActive()) {
            return;
        }
        if (event instanceof org.bukkit.event.block.BlockMultiPlaceEvent multi) {
            for (org.bukkit.block.BlockState state : multi.getReplacedBlockStates()) {
                stormManager.recordOriginalBlockDataBeforePlayerEdit(state.getBlock(), state.getBlockData());
            }
            return;
        }
        stormManager.recordOriginalBlockDataBeforePlayerEdit(event.getBlock(), event.getBlockReplacedState().getBlockData());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (stormManager.isActive() && stormManager.isRiftCrystal(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        stormManager.handlePlayerJoin(event.getPlayer());
    }

    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }
}
