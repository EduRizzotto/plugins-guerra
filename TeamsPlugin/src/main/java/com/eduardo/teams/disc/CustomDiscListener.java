package com.eduardo.teams.disc;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.voice.TeamVoicechatIntegration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Listener para reproduzir discos customizados em Jukeboxes via Simple Voice Chat.
 */
public class CustomDiscListener implements Listener {

    private final TeamsPlugin plugin;
    private final CustomDiscManager discManager;
    private final Map<String, BukkitTask> particleTasks = new ConcurrentHashMap<>();

    public CustomDiscListener(TeamsPlugin plugin, CustomDiscManager discManager) {
        this.plugin = plugin;
        this.discManager = discManager;
    }

    private String locKey(Location loc) {
        return loc.getWorld().getName() + ":" + loc.getBlockX() + ":" + loc.getBlockY() + ":" + loc.getBlockZ();
    }

    private void stopParticles(Location loc) {
        BukkitTask task = particleTasks.remove(locKey(loc));
        if (task != null) {
            task.cancel();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onJukeboxInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || block.getType() != Material.JUKEBOX) {
            return;
        }
        if (!(block.getState() instanceof Jukebox jukebox)) {
            return;
        }

        Player player = event.getPlayer();
        TeamVoicechatIntegration vc = plugin.getVoicechatIntegration();

        // Se a jukebox ja tem disco dentro, o clique vai ejetar -> para a musica customizada se estiver tocando
        if (jukebox.hasRecord()) {
            if (vc != null && vc.isJukeboxPlayingAt(block.getLocation())) {
                vc.stopJukeboxAt(block.getLocation());
            }
            stopParticles(block.getLocation());
            return;
        }

        // Se esta vazia e o jogador segura um disco customizado (sem agachar)
        if (player.isSneaking()) {
            return;
        }
        ItemStack handItem = player.getInventory().getItemInMainHand();
        String discId = discManager.getDiscId(handItem);
        if (discId == null) {
            return;
        }

        event.setCancelled(true);

        if (vc == null || !vc.isCustomDiscReady(discId)) {
            player.sendMessage(Component.text("♫ O áudio deste disco ainda está carregando ou o Simple Voice Chat não está ativo no servidor.", NamedTextColor.RED));
            return;
        }

        // Insere o disco na jukebox sem tocar o som vanilla
        ItemStack singleDisc = handItem.clone();
        singleDisc.setAmount(1);
        jukebox.setRecord(singleDisc);
        jukebox.stopPlaying();
        jukebox.update(true, false);

        if (player.getGameMode() != GameMode.CREATIVE) {
            handItem.setAmount(handItem.getAmount() - 1);
        }

        Location loc = block.getLocation();
        CustomDiscManager.CustomDiscInfo info = discManager.getDiscInfo(discId);
        String title = info != null ? info.displayName() : discId;

        // Inicia particulas musicais enquanto toca
        stopParticles(loc);
        BukkitTask pTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (loc.getBlock().getType() != Material.JUKEBOX || !vc.isJukeboxPlayingAt(loc)) {
                stopParticles(loc);
                return;
            }
            loc.getWorld().spawnParticle(
                    Particle.NOTE,
                    loc.getBlockX() + 0.5,
                    loc.getBlockY() + 1.2,
                    loc.getBlockZ() + 0.5,
                    1,
                    0.25, 0.1, 0.25,
                    1.0
            );
        }, 10L, 15L);
        particleTasks.put(locKey(loc), pTask);

        vc.playJukeboxTrack(discId, loc, () -> stopParticles(loc));

        // Avisa jogadores proximos na action bar
        Component nowPlaying = Component.text("♫ Tocando agora: " + title, NamedTextColor.LIGHT_PURPLE);
        for (Player nearby : loc.getWorld().getPlayers()) {
            if (nearby.getLocation().distanceSquared(loc) <= 65.0 * 65.0) {
                nearby.sendActionBar(nowPlaying);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onJukeboxBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.JUKEBOX) {
            return;
        }
        TeamVoicechatIntegration vc = plugin.getVoicechatIntegration();
        if (vc != null) {
            vc.stopJukeboxAt(block.getLocation());
        }
        stopParticles(block.getLocation());
    }
}
