package com.eduardo.teams.cobblegen;

import com.eduardo.teams.cobblegen.CobbleGenManager.GeneratorType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Iterator;

/**
 * Listener dos Blocos Geradores de Pedregulho e Deepslate.
 */
public class CobbleGenListener implements Listener {

    private final CobbleGenManager manager;

    public CobbleGenListener(CobbleGenManager manager) {
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlaceGenerator(BlockPlaceEvent event) {
        GeneratorType type = manager.getGeneratorItemType(event.getItemInHand());
        if (type == null) {
            return;
        }
        Block placed = event.getBlockPlaced();
        manager.registerGenerator(placed.getLocation(), type);

        Block below = placed.getRelative(0, -1, 0);
        if (below.getType() == Material.HOPPER) {
            event.getPlayer().sendActionBar(Component.text(
                    "⚙ " + type.getDisplayName() + " ativado sobre o Funil (1 a cada " + type.getIntervalSeconds() + "s)!",
                    NamedTextColor.GREEN));
            placed.getWorld().playSound(placed.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.BLOCKS, 0.7f, 1.4f);
        } else {
            event.getPlayer().sendActionBar(Component.text("⚙ Coloque um Funil diretamente embaixo para iniciar a geração!", NamedTextColor.YELLOW));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreakGenerator(BlockBreakEvent event) {
        Block block = event.getBlock();
        GeneratorType type = manager.getGeneratorBlockType(block);
        if (type == null) {
            return;
        }
        manager.unregisterGenerator(block.getLocation());
        event.setDropItems(false);
        if (event.getPlayer().getGameMode() != GameMode.CREATIVE) {
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.3, 0.5), manager.createGeneratorItem(type));
        }
        event.getPlayer().sendActionBar(Component.text("⚙ " + type.getDisplayName() + " recolhido!", type.getColor()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        handleExplosionBlocks(event.blockList().iterator());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        handleExplosionBlocks(event.blockList().iterator());
    }

    private void handleExplosionBlocks(Iterator<Block> it) {
        while (it.hasNext()) {
            Block b = it.next();
            GeneratorType type = manager.getGeneratorBlockType(b);
            if (type != null) {
                it.remove();
                manager.unregisterGenerator(b.getLocation());
                b.setType(Material.AIR);
                b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.3, 0.5), manager.createGeneratorItem(type));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block b : event.getBlocks()) {
            if (manager.isGeneratorBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block b : event.getBlocks()) {
            if (manager.isGeneratorBlock(b)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraftWithGenerator(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (manager.isGeneratorItem(item)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }
}
