package com.eduardo.teams.battleroyale;

import com.eduardo.teams.TeamsPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Listener do evento Battle Royale:
 * - Controla eliminacao na morte (coloca em Espectador ate o fim do evento)
 * - Controla desconexao durante a partida
 * - Impede fugir para o Nether/End ou jogar perola para fora da barreira da WorldBorder
 */
public class BattleRoyaleListener implements Listener {

    private final TeamsPlugin plugin;
    private final BattleRoyaleManager brManager;

    public BattleRoyaleListener(TeamsPlugin plugin, BattleRoyaleManager brManager) {
        this.plugin = plugin;
        this.brManager = brManager;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (!brManager.isActive()) {
            return;
        }
        Player victim = event.getEntity();
        if (brManager.isAliveParticipant(victim.getUniqueId())) {
            brManager.handlePlayerEliminated(victim, victim.getKiller(), false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        if (!brManager.isActive()) {
            return;
        }
        Player player = event.getPlayer();
        Location specLoc = brManager.getPendingSpectatorRespawn(player.getUniqueId());
        if (specLoc != null) {
            event.setRespawnLocation(specLoc);
            brManager.markPutIntoSpectator(player.getUniqueId());
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (brManager.isActive() && player.isOnline()) {
                    player.setGameMode(GameMode.SPECTATOR);
                    player.teleportAsync(specLoc);
                    player.sendMessage(Component.text("💀 Você foi eliminado do Battle Royale! Agora você está assistindo a Grande Final como Espectador.", NamedTextColor.YELLOW));
                }
            }, 1L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (!brManager.isActive()) {
            return;
        }
        Player player = event.getPlayer();
        if (brManager.isAliveParticipant(player.getUniqueId())) {
            brManager.handlePlayerEliminated(player, null, true);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (brManager.isActive()) {
            brManager.handlePlayerJoin(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortalUse(PlayerPortalEvent event) {
        if (!brManager.isActive()) {
            return;
        }
        event.setCancelled(true);
        event.getPlayer().sendMessage(Component.text("⚔ Os portais dimensionais estão bloqueados durante o Battle Royale Final!", NamedTextColor.RED));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPearlOutsideBorder(PlayerTeleportEvent event) {
        if (!brManager.isActive()) {
            return;
        }
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.PLUGIN
                || cause == PlayerTeleportEvent.TeleportCause.COMMAND
                || cause == PlayerTeleportEvent.TeleportCause.SPECTATE) {
            return;
        }
        Location to = event.getTo();
        World arenaWorld = brManager.getArenaWorld();
        if (to == null || arenaWorld == null || !arenaWorld.equals(to.getWorld())) {
            return;
        }
        if (!arenaWorld.getWorldBorder().isInside(to)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("⚔ Você não pode se teleportar para fora da barreira do Battle Royale!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onToggleGlide(EntityToggleGlideEvent event) {
        if (!brManager.isActive() || !event.isGliding()) {
            return;
        }
        if (event.getEntity() instanceof Player player
                && player.getGameMode() != GameMode.CREATIVE
                && player.getGameMode() != GameMode.SPECTATOR) {
            event.setCancelled(true);
            player.setGliding(false);
            player.sendActionBar(Component.text("⚔ O uso de Elytra está bloqueado durante o Battle Royale!", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFireworkBoost(PlayerInteractEvent event) {
        if (!brManager.isActive()) {
            return;
        }
        ItemStack handItem = event.getItem();
        if (handItem == null || handItem.getType() != Material.FIREWORK_ROCKET) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        ItemStack chest = player.getInventory().getChestplate();
        if (player.isGliding() || (chest != null && chest.getType() == Material.ELYTRA)) {
            event.setCancelled(true);
            player.setGliding(false);
            player.sendActionBar(Component.text("⚔ O uso de Elytra e Foguetes está bloqueado durante o Battle Royale!", NamedTextColor.RED));
        }
    }
}
