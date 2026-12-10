package com.eduardo.teams.bifrost;

import com.eduardo.teams.manager.TeamManager;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Listener do Machado Bifrost:
 * - Shift + Botao Direito: salva a posicao atual no machado.
 * - Botao Direito (sem Shift): inicia a canalizacao de 10 segundos para teleporte.
 * - Cancela instantaneamente se entrar em combate PvP, trocar de slot ou sair do servidor.
 * - Impede consumo real do item ao final da animacao e impede desencantar na pedra de amolar.
 */
public class BifrostListener implements Listener {

    private final BifrostManager bifrostManager;
    private final TeamManager teamManager;

    public BifrostListener(BifrostManager bifrostManager, TeamManager teamManager) {
        this.bifrostManager = bifrostManager;
        this.teamManager = teamManager;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        EquipmentSlot hand = event.getHand();
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItem(hand);
        if (!bifrostManager.isBifrost(item)) {
            return;
        }

        // Shift + Botao Direito: salva a posicao atual do jogador no machado
        if (player.isSneaking()) {
            event.setCancelled(true);
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
            bifrostManager.saveLocationToBifrost(player, item, player.getLocation());
            return;
        }

        // Botao Direito (sem Shift): inicia canalizacao de 10 segundos!
        // Impede que o machado descasque troncos ou abra blocos ao segurar botao direito olhando para um bloco
        if (action == Action.RIGHT_CLICK_BLOCK) {
            event.setUseInteractedBlock(Event.Result.DENY);
        }

        boolean started = bifrostManager.startChanneling(player, hand, item);
        if (!started) {
            event.setUseItemInHand(Event.Result.DENY);
        } else {
            event.setUseItemInHand(Event.Result.ALLOW);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onItemConsume(PlayerItemConsumeEvent event) {
        // Rede de seguranca: a Bifrost NUNCA pode ser consumida/destruida ao completar o uso
        if (bifrostManager.isBifrost(event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPvpDamageDuringChannel(EntityDamageByEntityEvent event) {
        Player attacker = resolvePlayerAttacker(event.getDamager());
        if (attacker == null) {
            return;
        }

        if (event.getEntity() instanceof Player victim) {
            if (attacker.equals(victim) || teamManager.isSameTeam(attacker.getUniqueId(), victim.getUniqueId())) {
                return;
            }
            if (bifrostManager.isChanneling(victim.getUniqueId())) {
                bifrostManager.cancelChanneling(victim, "Canalização cancelada! Você entrou em combate PvP!", true);
            }
            if (bifrostManager.isChanneling(attacker.getUniqueId())) {
                bifrostManager.cancelChanneling(attacker, "Canalização cancelada! Você entrou em combate PvP!", true);
            }
        }
    }

    @EventHandler
    public void onItemSlotChange(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        if (bifrostManager.isChanneling(player.getUniqueId())) {
            bifrostManager.cancelChanneling(player, "Canalização cancelada (você trocou de item).", false);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (bifrostManager.isChanneling(event.getPlayer().getUniqueId())) {
            bifrostManager.cancelChanneling(event.getPlayer(), null, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onGrindstone(PrepareGrindstoneEvent event) {
        for (ItemStack item : event.getInventory().getContents()) {
            if (bifrostManager.isBifrost(item)) {
                event.setResult(null);
                return;
            }
        }
    }

    private Player resolvePlayerAttacker(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }
}
