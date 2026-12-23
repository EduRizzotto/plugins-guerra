package com.eduardo.teams.disc;

import com.eduardo.teams.TeamsPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Gerenciador de discos de musica customizados (reproduzidos via Simple Voice Chat em Jukeboxes).
 */
public class CustomDiscManager {

    public record CustomDiscInfo(String id, String displayName, String artist, Material baseMaterial) {}

    private final NamespacedKey discKey;
    private final Map<String, CustomDiscInfo> discs = new LinkedHashMap<>();

    public CustomDiscManager(TeamsPlugin plugin) {
        this.discKey = new NamespacedKey(plugin, "custom_disc_id");
        registerDefaults();
    }

    private void registerDefaults() {
        register(new CustomDiscInfo(
                "paradisus",
                "Paradisus-Paradoxum",
                "MYTH & ROID (Re:ZERO OP 2)",
                Material.MUSIC_DISC_5
        ));
        register(new CustomDiscInfo(
                "styx",
                "STYX HELIX",
                "MYTH & ROID (Re:ZERO ED 1)",
                Material.MUSIC_DISC_OTHERSIDE
        ));
        register(new CustomDiscInfo(
                "doomsday",
                "Avengers: Doomsday",
                "Jeremy Brauns Music (Final Trailer)",
                Material.MUSIC_DISC_PIGSTEP
        ));
    }

    public void register(CustomDiscInfo info) {
        discs.put(info.id().toLowerCase(Locale.ROOT), info);
    }

    public CustomDiscInfo getDiscInfo(String id) {
        if (id == null) return null;
        return discs.get(id.toLowerCase(Locale.ROOT));
    }

    public Set<String> getRegisteredIds() {
        return Collections.unmodifiableSet(discs.keySet());
    }

    public ItemStack createDiscItem(String id) {
        CustomDiscInfo info = getDiscInfo(id);
        if (info == null) return null;

        ItemStack item = new ItemStack(info.baseMaterial(), 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text("♫ Disco de Música — " + info.displayName(), NamedTextColor.LIGHT_PURPLE)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    Component.text(info.artist(), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.empty(),
                    Component.text("Coloque em uma Jukebox para tocar!", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                    Component.text("Requer Simple Voice Chat ativo para ouvir.", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
            ));
            meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            meta.getPersistentDataContainer().set(discKey, PersistentDataType.STRING, info.id().toLowerCase(Locale.ROOT));
            item.setItemMeta(meta);
        }
        return item;
    }

    public String getDiscId(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        return meta.getPersistentDataContainer().get(discKey, PersistentDataType.STRING);
    }

    public boolean isCustomDisc(ItemStack item) {
        return getDiscId(item) != null;
    }
}
