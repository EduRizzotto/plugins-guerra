package com.eduardo.teams.util;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Utilitario compartilhado para proteger itens exclusivos de eventos
 * (Reliquia, Bandeira CTF, Coracao DOOM e Bussolas de Evento) contra:
 * - Tecla F (SWAP_OFFHAND) em inventarios/containers/Ender Chests (onde getHotbarButton() == -1)
 * - Insercao/ocultacao dentro de Trouxas (Material.BUNDLE / BundleMeta)
 * - Varredura e remocao de itens ocultos dentro de Trouxas no inventario ou drops
 */
public final class EventItemProtectionUtil {

    private EventItemProtectionUtil() {
    }

    /**
     * Retorna true se o bloco for um recipiente de insercao direta sem GUI (ex.: Vaso Decorado ou Estante Cinzelada).
     */
    public static boolean isDirectInsertBlock(org.bukkit.block.Block block) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        return type == Material.DECORATED_POT || type == Material.CHISELED_BOOKSHELF;
    }

    /**
     * Retorna true se o proprio ItemStack corresponder ao predicado OU se for um Bundle
     * contendo (mesmo recursivamente) um item que corresponda ao predicado.
     */
    public static boolean matchesOrContainedInBundle(ItemStack stack, Predicate<ItemStack> matcher) {
        if (stack == null || stack.getType() == Material.AIR) {
            return false;
        }
        if (matcher.test(stack)) {
            return true;
        }
        if (isBundle(stack)) {
            ItemMeta meta = stack.getItemMeta();
            if (meta instanceof BundleMeta bundleMeta && bundleMeta.hasItems()) {
                for (ItemStack inner : bundleMeta.getItems()) {
                    if (matchesOrContainedInBundle(inner, matcher)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Retorna true se o item for uma Trouxa (Bundle, incluindo todas as variantes coloridas 1.21.2+).
     */
    public static boolean isBundle(ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR) {
            return false;
        }
        Material type = stack.getType();
        if (type == Material.BUNDLE || type.name().endsWith("_BUNDLE")) {
            return true;
        }
        return stack.hasItemMeta() && stack.getItemMeta() instanceof BundleMeta;
    }

    /**
     * Retorna true se o clique envolve a tecla F (SWAP_OFFHAND) movendo ou trocando um item de evento
     * (incluindo quando o item esta na offhand, no slot clicado ou no cursor).
     */
    public static boolean isOffhandSwapInvolvingEventItem(InventoryClickEvent event, Predicate<ItemStack> matcher) {
        if (event.getClick() != ClickType.SWAP_OFFHAND) {
            return false;
        }
        ItemStack offhand = (event.getWhoClicked() instanceof Player p)
                ? p.getInventory().getItemInOffHand()
                : null;
        return matchesOrContainedInBundle(offhand, matcher)
                || matchesOrContainedInBundle(event.getCurrentItem(), matcher)
                || matchesOrContainedInBundle(event.getCursor(), matcher);
    }

    /**
     * Retorna true se o clique tentar inserir/combinar um item de evento dentro de uma Trouxa (Bundle),
     * ou interagir com uma Trouxa contendo um item de evento em qualquer tela de inventario (inclusive CRAFTING).
     */
    public static boolean isBundleInteractionWithEventItem(InventoryClickEvent event, Predicate<ItemStack> matcher) {
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        InventoryAction action = event.getAction();

        boolean currentIsEvent = matchesOrContainedInBundle(current, matcher);
        boolean cursorIsEvent = matchesOrContainedInBundle(cursor, matcher);
        boolean currentIsBundle = isBundle(current);
        boolean cursorIsBundle = isBundle(cursor);

        // Qualquer acao nativa de Bundle envolvendo item de evento
        String actionName = action.name();
        if (actionName.contains("BUNDLE") && (currentIsEvent || cursorIsEvent)) {
            return true;
        }

        // Clicar com Bundle em cima do item de evento, ou com item de evento em cima de um Bundle
        if ((currentIsBundle && cursorIsEvent) || (cursorIsBundle && currentIsEvent)) {
            return true;
        }

        // Se algum Bundle ja contem um item de evento (ex: contrabando antigo), bloqueia qualquer clique nele
        if ((currentIsBundle && currentIsEvent) || (cursorIsBundle && cursorIsEvent)) {
            return true;
        }

        return false;
    }

    /**
     * Remove quaisquer itens correspondentes ao predicado que estejam dentro de Trouxas (Bundles)
     * em todo o inventario informado (ou no proprio ItemStack). Retorna true se algo foi removido.
     */
    public static boolean stripMatchingFromBundlesInInventory(Inventory inventory, Predicate<ItemStack> matcher) {
        if (inventory == null) {
            return false;
        }
        boolean removedAny = false;
        for (int i = 0; i < inventory.getSize(); i++) {
            ItemStack item = inventory.getItem(i);
            if (stripMatchingFromBundleStack(item, matcher)) {
                inventory.setItem(i, item);
                removedAny = true;
            }
        }
        return removedAny;
    }

    /**
     * Remove itens correspondentes ao predicado de dentro de um unico ItemStack Bundle (mutando o stack).
     */
    public static boolean stripMatchingFromBundleStack(ItemStack stack, Predicate<ItemStack> matcher) {
        if (!isBundle(stack) || !stack.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        if (!(meta instanceof BundleMeta bundleMeta) || !bundleMeta.hasItems()) {
            return false;
        }
        boolean changed = false;
        List<ItemStack> kept = new ArrayList<>();
        for (ItemStack inner : bundleMeta.getItems()) {
            if (inner == null || inner.getType() == Material.AIR) {
                continue;
            }
            if (matcher.test(inner)) {
                changed = true;
                continue;
            }
            if (stripMatchingFromBundleStack(inner, matcher)) {
                changed = true;
            }
            kept.add(inner);
        }
        if (changed) {
            bundleMeta.setItems(kept);
            stack.setItemMeta(bundleMeta);
        }
        return changed;
    }

    /**
     * Remove itens correspondentes tanto diretamente na lista de drops quanto escondidos dentro de Bundles nos drops.
     */
    public static boolean stripMatchingFromDrops(List<ItemStack> drops, Predicate<ItemStack> matcher) {
        if (drops == null || drops.isEmpty()) {
            return false;
        }
        boolean removed = drops.removeIf(matcher);
        for (ItemStack drop : drops) {
            if (stripMatchingFromBundleStack(drop, matcher)) {
                removed = true;
            }
        }
        return removed;
    }
}
