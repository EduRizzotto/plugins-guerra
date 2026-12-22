package com.eduardo.teams.compass;

import com.eduardo.teams.TeamsPlugin;
import com.eduardo.teams.util.EventItemProtectionUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.Objects;

/**
 * Gerencia as Bussolas Encantadas Temporarias de Eventos (AirDrop, Portador da Reliquia, Cacada e Dominio):
 * - Aparecem automaticamente no inventario dos jogadores quando o evento comeca.
 * - Apontam 100% do tempo em tempo real para o alvo do evento (via CompassMeta Lodestone).
 * - Nunca duplicam ao mover pelo inventario (checa cursor, grid de craft 2x2 e remove duplicatas).
 * - Somem automaticamente do inventario de todos os jogadores assim que o evento termina.
 */
public class EventCompassManager {

    public enum CompassEventType {
        AIRDROP("airdrop", "🧭 Bússola: AirDrop", NamedTextColor.GOLD),
        RELIC("relic", "🧭 Bússola: Portador da Relíquia", NamedTextColor.YELLOW),
        HUNT("hunt", "🧭 Bússola: Caçada", NamedTextColor.RED),
        KOTH("koth", "🧭 Bússola: Torre de Domínio", NamedTextColor.AQUA),
        DOOM("doom", "🧭 Bússola: Fortaleza DOOM", NamedTextColor.DARK_RED),
        END_STORM("end_storm", "🧭 Bússola: Tempestade do End", NamedTextColor.LIGHT_PURPLE),
        NETHER_STORM("nether_storm", "🧭 Bússola: Tempestade do Nether", NamedTextColor.RED),
        CTF("ctf", "🧭 Bússola: Capture The Flag", NamedTextColor.GOLD),
        CONVOY("convoy", "🧭 Bússola: Comboio de Suprimentos", NamedTextColor.GOLD),
        METEOR_SHOWER("meteor_shower", "🧭 Bússola: Chuva de Meteoros", NamedTextColor.RED),
        SABOTAGE("sabotage", "🧭 Bússola: Sabotagem", NamedTextColor.RED),
        BLOOD_MOON("blood_moon", "🧭 Bússola: Lua de Sangue", NamedTextColor.DARK_RED),
        HORSE_RACE("horse_race", "🧭 Bússola: Corrida de Cavalos", NamedTextColor.GOLD),
        BOAT_RACE("boat_race", "🧭 Bússola: Corrida de Barcos no Gelo", NamedTextColor.AQUA),
        BANK_HEIST("bank_heist", "🧭 Bússola: Roubo ao Banco", NamedTextColor.GOLD),
        SPIDER_NEST("spider_nest", "🧭 Bússola: Ninho da Aranha Rainha", NamedTextColor.DARK_PURPLE),
        SKY_HUNT("sky_hunt", "🧭 Bússola: Caça aos Alvos Aéreos", NamedTextColor.YELLOW),
        INCURSION("incursion", "🧭 Bússola: Incursão do Multiverso", NamedTextColor.LIGHT_PURPLE),
        BATTLE_ROYALE("battle_royale", "🧭 Bússola: Zona Segura (Battle Royale)", NamedTextColor.RED);

        private final String id;
        private final String displayTitle;
        private final NamedTextColor color;

        CompassEventType(String id, String displayTitle, NamedTextColor color) {
            this.id = id;
            this.displayTitle = displayTitle;
            this.color = color;
        }

        public String getId() {
            return id;
        }

        public String getDisplayTitle() {
            return displayTitle;
        }

        public NamedTextColor getColor() {
            return color;
        }

        public static CompassEventType fromId(String id) {
            if (id == null) return null;
            for (CompassEventType type : values()) {
                if (type.id.equalsIgnoreCase(id)) {
                    return type;
                }
            }
            return null;
        }
    }

    private final NamespacedKey compassEventKey;
    private final NamespacedKey compassLabelKey;

    public EventCompassManager(TeamsPlugin plugin) {
        this.compassEventKey = new NamespacedKey(plugin, "event_compass_type");
        this.compassLabelKey = new NamespacedKey(plugin, "event_compass_label");
    }

    public boolean isEventCompass(ItemStack item) {
        return getCompassType(item) != null;
    }

    public CompassEventType getCompassType(ItemStack item) {
        if (item == null || item.getType() != Material.COMPASS || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        String id = meta.getPersistentDataContainer().get(compassEventKey, PersistentDataType.STRING);
        return CompassEventType.fromId(id);
    }

    /**
     * Cria ou atualiza a Bussola Encantada do evento no inventario de um jogador,
     * apontando em tempo real para targetLocation.
     * Verifica cursor e inventario aberto para NUNCA duplicar enquanto o jogador arrasta o item.
     */
    public void giveOrUpdatePlayerCompass(Player player, CompassEventType type, Location targetLocation, String targetLabel) {
        if (player == null || !player.isOnline() || player.isDead() || targetLocation == null) {
            return;
        }
        com.eduardo.teams.TeamsPlugin plugin = com.eduardo.teams.TeamsPlugin.instance();
        if (plugin != null && plugin.getTeamManager() != null
                && plugin.getTeamManager().getPlayerTeam(player.getUniqueId()) == null) {
            removeCompassFromPlayer(player, type);
            return;
        }

        Location blockTarget = targetLocation.toBlockLocation();
        PlayerInventory inv = player.getInventory();

        // 1. Se o jogador esta segurando esta bussola no cursor do mouse, nao cria outra!
        ItemStack cursor = player.getItemOnCursor();
        if (getCompassType(cursor) == type) {
            if (!isPointingAtSameBlockAndLabel(cursor, blockTarget, targetLabel)) {
                player.setItemOnCursor(buildCompassStack(player, type, blockTarget, targetLabel));
            }
            // Garante que nao haja nenhuma copia extra perdida no inventario
            removeCompassFromInventoryOnly(inv, type);
            return;
        }

        // 2. Se o jogador colocou temporariamente no grid de craft 2x2 ou outro inventario aberto, nao cria outra!
        Inventory top = player.getOpenInventory().getTopInventory();
        if (top.getType() == InventoryType.CRAFTING) {
            for (int i = 0; i < top.getSize(); i++) {
                ItemStack topItem = top.getItem(i);
                if (getCompassType(topItem) == type) {
                    if (!isPointingAtSameBlockAndLabel(topItem, blockTarget, targetLabel)) {
                        top.setItem(i, buildCompassStack(player, type, blockTarget, targetLabel));
                    }
                    removeCompassFromInventoryOnly(inv, type);
                    return;
                }
            }
        }

        // 3. Procura a bussola no inventario e remove eventuais duplicatas antigas
        int firstSlot = -1;
        for (int i = 0; i < inv.getSize(); i++) {
            if (getCompassType(inv.getItem(i)) == type) {
                if (firstSlot < 0) {
                    firstSlot = i;
                } else {
                    inv.setItem(i, null); // Remove copia duplicada
                }
            }
        }

        if (firstSlot >= 0) {
            ItemStack existing = inv.getItem(firstSlot);
            if (existing != null && existing.getAmount() > 1) {
                existing.setAmount(1);
            }
            if (isPointingAtSameBlockAndLabel(existing, blockTarget, targetLabel)) {
                return; // Ja esta apontando exatamente para este bloco e alvo
            }
            inv.setItem(firstSlot, buildCompassStack(player, type, blockTarget, targetLabel));
        } else {
            inv.addItem(buildCompassStack(player, type, blockTarget, targetLabel));
        }
    }

    private boolean isPointingAtSameBlockAndLabel(ItemStack item, Location blockTarget, String targetLabel) {
        if (item != null && item.getItemMeta() instanceof CompassMeta cm) {
            Location prev = cm.getLodestone();
            String prevLabel = cm.getPersistentDataContainer().get(compassLabelKey, PersistentDataType.STRING);
            String normLabel = targetLabel != null ? targetLabel : "";
            return prev != null
                    && Objects.equals(prevLabel, normLabel)
                    && Objects.equals(prev.getWorld(), blockTarget.getWorld())
                    && prev.getBlockX() == blockTarget.getBlockX()
                    && prev.getBlockY() == blockTarget.getBlockY()
                    && prev.getBlockZ() == blockTarget.getBlockZ();
        }
        return false;
    }

    private void removeCompassFromInventoryOnly(PlayerInventory inv, CompassEventType type) {
        for (int i = 0; i < inv.getSize(); i++) {
            if (getCompassType(inv.getItem(i)) == type) {
                inv.setItem(i, null);
            }
        }
    }

    /**
     * Entrega ou atualiza a bussola de um evento para todos os jogadores online apontando para o mesmo local.
     */
    public void giveOrUpdateAllPlayers(CompassEventType type, Location targetLocation, String targetLabel) {
        if (targetLocation == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            giveOrUpdatePlayerCompass(player, type, targetLocation, targetLabel);
        }
    }

    /**
     * Remove a bussola de um tipo especifico de evento do inventario, cursor e grid 2x2 de um jogador.
     */
    public void removeCompassFromPlayer(Player player, CompassEventType type) {
        if (player == null) {
            return;
        }
        removeCompassFromInventoryOnly(player.getInventory(), type);
        EventItemProtectionUtil.stripMatchingFromBundlesInInventory(player.getInventory(), item -> getCompassType(item) == type);
        ItemStack cursor = player.getItemOnCursor();
        if (getCompassType(cursor) == type) {
            player.setItemOnCursor(null);
        } else if (EventItemProtectionUtil.stripMatchingFromBundleStack(cursor, item -> getCompassType(item) == type)) {
            player.setItemOnCursor(cursor);
        }
        Inventory top = player.getOpenInventory().getTopInventory();
        for (int i = 0; i < top.getSize(); i++) {
            if (getCompassType(top.getItem(i)) == type) {
                top.setItem(i, null);
            }
        }
        EventItemProtectionUtil.stripMatchingFromBundlesInInventory(top, item -> getCompassType(item) == type);
    }

    /**
     * Remove todas as bussolas de um tipo especifico de evento de todos os jogadores online.
     */
    public void removeCompassFromAllPlayers(CompassEventType type) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            removeCompassFromPlayer(player, type);
        }
    }

    /**
     * Remove todas as bussolas de eventos de todos os jogadores online (no shutdown do plugin).
     */
    public void removeAllEventCompassesFromOnlinePlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            for (CompassEventType type : CompassEventType.values()) {
                removeCompassFromPlayer(player, type);
            }
        }
    }

    private ItemStack buildCompassStack(Player holder, CompassEventType type, Location targetLoc, String targetLabel) {
        ItemStack stack = new ItemStack(Material.COMPASS, 1);
        if (stack.getItemMeta() instanceof CompassMeta meta) {
            meta.setLodestone(targetLoc);
            meta.setLodestoneTracked(false);
            meta.setEnchantmentGlintOverride(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            meta.getPersistentDataContainer().set(compassEventKey, PersistentDataType.STRING, type.getId());
            meta.getPersistentDataContainer().set(compassLabelKey, PersistentDataType.STRING, targetLabel != null ? targetLabel : "");

            String subtitle = (targetLabel != null && !targetLabel.isBlank()) ? " (" + targetLabel + ")" : "";
            meta.displayName(
                    Component.text(type.getDisplayTitle(), type.getColor(), TextDecoration.BOLD)
                            .append(Component.text(subtitle, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                            .decoration(TextDecoration.ITALIC, false)
            );

            String coords = "X: " + targetLoc.getBlockX() + ", Y: " + targetLoc.getBlockY() + ", Z: " + targetLoc.getBlockZ();
            String distStr = (holder.getWorld().equals(targetLoc.getWorld()))
                    ? ((int) Math.round(holder.getLocation().distance(targetLoc)) + " blocos")
                    : "Outra dimensão";

            meta.lore(List.of(
                    Component.text("Aponta em tempo real para o evento ativo!", NamedTextColor.GRAY)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.empty(),
                    Component.text("• Alvo: ", NamedTextColor.GRAY)
                            .append(Component.text(targetLabel != null ? targetLabel : type.getDisplayTitle(), NamedTextColor.YELLOW))
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("• Coordenadas: ", NamedTextColor.GRAY)
                            .append(Component.text(coords, NamedTextColor.AQUA))
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("• Distância: ", NamedTextColor.GRAY)
                            .append(Component.text(distStr, NamedTextColor.GREEN))
                            .decoration(TextDecoration.ITALIC, false),
                    Component.empty(),
                    type == CompassEventType.CTF
                            ? Component.text("🖱 Clique Direito: Trocar alvo (Bases / Portadores)", NamedTextColor.GOLD)
                                    .decoration(TextDecoration.ITALIC, false)
                            : (type == CompassEventType.METEOR_SHOWER
                                    ? Component.text("🖱 Clique Direito: Trocar alvo (Meteoros)", NamedTextColor.GOLD)
                                            .decoration(TextDecoration.ITALIC, false)
                                    : (type == CompassEventType.BLOOD_MOON
                                            ? Component.text("🖱 Clique Direito: Trocar alvo (Altar #1 / #2)", NamedTextColor.GOLD)
                                                    .decoration(TextDecoration.ITALIC, false)
                                            : Component.text("Desaparece quando o evento terminar.", NamedTextColor.DARK_GRAY)
                                                    .decoration(TextDecoration.ITALIC, false)))
            ));

            stack.setItemMeta(meta);
        }
        return stack;
    }
}
