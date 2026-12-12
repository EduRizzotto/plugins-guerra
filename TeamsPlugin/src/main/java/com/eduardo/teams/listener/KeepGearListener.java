package com.eduardo.teams.listener;

import com.eduardo.teams.TeamsPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * KeepInventory parcial: ao morrer, protege automaticamente apenas equipamentos
 * (armaduras, elytra, espadas, machados, arcos, bestas, tridentes, clavas, escudos,
 * picaretas, pas, enxadas, tesouras, isqueiro, vara de pesca, pincel, luneta, varinhas e Bifrost),
 * devolvendo-os nos mesmos slots ao renascer, enquanto o resto do inventario dropa normalmente.
 */
public class KeepGearListener implements Listener {

    private final TeamsPlugin plugin;
    private final Map<UUID, Map<Integer, ItemStack>> savedGearByPlayer = new HashMap<>();

    public KeepGearListener(TeamsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (event.getKeepInventory()) {
            return;
        }

        Player player = event.getEntity();
        List<ItemStack> drops = event.getDrops();
        if (drops.isEmpty()) {
            return;
        }

        PlayerInventory inv = player.getInventory();
        Map<Integer, ItemStack> keptBySlot = new HashMap<>();

        // Percorre todos os 41 slots do inventario (0-8 hotbar, 9-35 mochila, 36-39 armadura, 40 mao secundaria)
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack item = inv.getItem(slot);
            if (!isProtectedEquipment(item)) {
                continue;
            }

            // Remove exatamente 1 instancia correspondente da lista de drops para garantir zero duplicacao
            if (removeMatchingFromDrops(drops, item)) {
                keptBySlot.put(slot, item.clone());
            }
        }

        if (!keptBySlot.isEmpty()) {
            savedGearByPlayer.put(player.getUniqueId(), keptBySlot);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Map<Integer, ItemStack> saved = savedGearByPlayer.remove(player.getUniqueId());
        if (saved == null || saved.isEmpty()) {
            return;
        }

        // Restaura 1 tick apos o respawn para garantir que o inventario ja foi limpo pelo Minecraft
        Bukkit.getScheduler().runTaskLater(plugin, () -> restoreSavedGear(player, saved), 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!player.isDead() && savedGearByPlayer.containsKey(player.getUniqueId())) {
            Map<Integer, ItemStack> saved = savedGearByPlayer.remove(player.getUniqueId());
            if (saved != null && !saved.isEmpty()) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> restoreSavedGear(player, saved), 5L);
            }
        }
    }

    private void restoreSavedGear(Player player, Map<Integer, ItemStack> saved) {
        if (player == null || !player.isOnline()) {
            return;
        }
        PlayerInventory inv = player.getInventory();
        for (Map.Entry<Integer, ItemStack> entry : saved.entrySet()) {
            int slot = entry.getKey();
            ItemStack item = entry.getValue();
            if (item == null || item.getType().isAir()) {
                continue;
            }
            if (slot >= 0 && slot < inv.getSize() && isEmpty(inv.getItem(slot))) {
                inv.setItem(slot, item);
            } else {
                Map<Integer, ItemStack> leftover = inv.addItem(item);
                for (ItemStack extra : leftover.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), extra);
                }
            }
        }
        player.sendMessage(Component.text("🛡 Seus equipamentos (armaduras, armas e ferramentas) foram protegidos e devolvidos!", NamedTextColor.GREEN));
    }

    private boolean removeMatchingFromDrops(List<ItemStack> drops, ItemStack target) {
        Iterator<ItemStack> it = drops.iterator();
        while (it.hasNext()) {
            ItemStack drop = it.next();
            if (drop != null && drop.equals(target)) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    private boolean isEmpty(ItemStack item) {
        return item == null || item.getType().isAir();
    }

    /**
     * Define quais itens sao considerados equipamentos protegidos:
     * - Armaduras (capacete, peitoral, calca, bota, capacete de tartaruga) e Elytra
     * - Armas/combate (espadas, machados, lancas, arco, besta, tridente, clava/mace, escudo)
     * - Ferramentas (picaretas, pas, enxadas, tesoura, isqueiro, vara de pesca, pincel, luneta)
     * - Respeita Maldicao do Desaparecimento (Vanishing Curse)
     */
    public boolean isProtectedEquipment(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        if (item.containsEnchantment(Enchantment.VANISHING_CURSE)) {
            return false;
        }
        if (plugin.getBifrostManager() != null && plugin.getBifrostManager().isBifrost(item)) {
            return false;
        }

        Material type = item.getType();
        String name = type.name();

        // 1. Armaduras e Elytra
        if (name.endsWith("_HELMET")
                || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS")
                || name.endsWith("_BOOTS")
                || type == Material.ELYTRA) {
            return true;
        }

        // 2. Itens de combate
        if (name.endsWith("_SWORD")
                || name.endsWith("_AXE")
                || name.endsWith("_SPEAR")
                || type == Material.BOW
                || type == Material.CROSSBOW
                || type == Material.TRIDENT
                || type == Material.MACE
                || type == Material.SHIELD) {
            return true;
        }

        // 3. Ferramentas
        if (name.endsWith("_PICKAXE")
                || name.endsWith("_SHOVEL")
                || name.endsWith("_HOE")
                || type == Material.SHEARS
                || type == Material.FLINT_AND_STEEL
                || type == Material.FISHING_ROD
                || type == Material.BRUSH
                || type == Material.SPYGLASS
                || type == Material.CARROT_ON_A_STICK
                || type == Material.WARPED_FUNGUS_ON_A_STICK) {
            return true;
        }

        return false;
    }
}
