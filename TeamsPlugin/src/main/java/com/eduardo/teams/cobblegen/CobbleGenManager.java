package com.eduardo.teams.cobblegen;

import com.eduardo.teams.TeamsPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Hopper;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Gerencia os Blocos Geradores Automaticos de Pedregulho (5s) e Ardosia/Deepslate (15s):
 * - Craft Pedregulho: 7 Cobblestones + 1 Balde de Agua + 1 Balde de Lava -> gera 1 Cobblestone a cada 5s.
 * - Craft Deepslate: 7 Cobbled Deepslate (ou Deepslate) + 1 Balde de Agua + 1 Balde de Lava -> gera 1 Cobbled Deepslate a cada 15s.
 * - Injeta direto no Funil abaixo (zero lag, so processa chunks carregados) e persiste em cobblegens.yml.
 */
public class CobbleGenManager {

    public enum GeneratorType {
        COBBLE("cobble", Material.COBBLESTONE, Material.COBBLESTONE, 5, "⚙ Gerador Automático de Pedregulho", NamedTextColor.GOLD),
        DEEPSLATE("deepslate", Material.COBBLED_DEEPSLATE, Material.COBBLED_DEEPSLATE, 15, "⚙ Gerador Automático de Deepslate", NamedTextColor.DARK_AQUA);

        private final String id;
        private final Material blockMaterial;
        private final Material outputMaterial;
        private final int intervalSeconds;
        private final String displayName;
        private final NamedTextColor color;

        GeneratorType(String id, Material blockMaterial, Material outputMaterial, int intervalSeconds, String displayName, NamedTextColor color) {
            this.id = id;
            this.blockMaterial = blockMaterial;
            this.outputMaterial = outputMaterial;
            this.intervalSeconds = intervalSeconds;
            this.displayName = displayName;
            this.color = color;
        }

        public String getId() { return id; }
        public Material getBlockMaterial() { return blockMaterial; }
        public Material getOutputMaterial() { return outputMaterial; }
        public int getIntervalSeconds() { return intervalSeconds; }
        public String getDisplayName() { return displayName; }
        public NamedTextColor getColor() { return color; }

        public static GeneratorType fromId(String id) {
            if (id == null) return null;
            for (GeneratorType t : values()) {
                if (t.id.equalsIgnoreCase(id)) return t;
            }
            return null;
        }
    }

    private final TeamsPlugin plugin;
    private final NamespacedKey generatorTypeKey;
    private final NamespacedKey legacyGeneratorKey;
    private final NamespacedKey cobbleRecipeKey;
    private final NamespacedKey deepslateRecipeKey;
    private final Map<Location, GeneratorType> generatorLocations = new HashMap<>();

    private File storageFile;
    private BukkitTask tickTask;
    private long elapsedSeconds = 0;

    public CobbleGenManager(TeamsPlugin plugin) {
        this.plugin = plugin;
        this.generatorTypeKey = new NamespacedKey(plugin, "cobble_generator_type");
        this.legacyGeneratorKey = new NamespacedKey(plugin, "cobble_generator_block");
        this.cobbleRecipeKey = new NamespacedKey(plugin, "cobble_generator_recipe");
        this.deepslateRecipeKey = new NamespacedKey(plugin, "deepslate_generator_recipe");
        loadGenerators();
        registerRecipes();
        // Tick leve a cada 5 segundos (100 ticks): Cobble roda a cada 1 tick (5s), Deepslate a cada 3 ticks (15s)
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickGenerators, 100L, 100L);
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        unregisterRecipes();
        saveGenerators();
    }

    public void registerRecipes() {
        unregisterRecipes();

        ShapedRecipe cobbleRecipe = new ShapedRecipe(cobbleRecipeKey, createGeneratorItem(GeneratorType.COBBLE));
        cobbleRecipe.shape("CCC", "WCL", "CCC");
        cobbleRecipe.setIngredient('C', Material.COBBLESTONE);
        cobbleRecipe.setIngredient('W', Material.WATER_BUCKET);
        cobbleRecipe.setIngredient('L', Material.LAVA_BUCKET);
        Bukkit.addRecipe(cobbleRecipe);

        ShapedRecipe deepslateRecipe = new ShapedRecipe(deepslateRecipeKey, createGeneratorItem(GeneratorType.DEEPSLATE));
        deepslateRecipe.shape("DDD", "WDL", "DDD");
        deepslateRecipe.setIngredient('D', new RecipeChoice.MaterialChoice(Material.COBBLED_DEEPSLATE, Material.DEEPSLATE));
        deepslateRecipe.setIngredient('W', Material.WATER_BUCKET);
        deepslateRecipe.setIngredient('L', Material.LAVA_BUCKET);
        Bukkit.addRecipe(deepslateRecipe);
    }

    public void unregisterRecipes() {
        Bukkit.removeRecipe(cobbleRecipeKey);
        Bukkit.removeRecipe(deepslateRecipeKey);
    }

    public ItemStack createGeneratorItem() {
        return createGeneratorItem(GeneratorType.COBBLE);
    }

    public ItemStack createGeneratorItem(GeneratorType type) {
        GeneratorType safeType = type != null ? type : GeneratorType.COBBLE;
        ItemStack stack = new ItemStack(safeType.getBlockMaterial(), 1);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(safeType.getDisplayName(), safeType.getColor(), TextDecoration.BOLD)
                    .decoration(TextDecoration.ITALIC, false));
            String outputLabel = (safeType == GeneratorType.DEEPSLATE) ? "Ardósia (Cobbled Deepslate)" : "Pedregulho (Cobblestone)";
            meta.lore(List.of(
                    Component.text("Coloque este bloco EM CIMA de um Funil!", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.empty(),
                    Component.text("• Gera 1 " + outputLabel + " a cada " + safeType.getIntervalSeconds() + "s", NamedTextColor.GREEN)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("• Injeta direto no Funil abaixo (zero lag)", NamedTextColor.GRAY)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("• Ao quebrar, devolve o Gerador!", NamedTextColor.AQUA)
                            .decoration(TextDecoration.ITALIC, false)
            ));
            meta.setEnchantmentGlintOverride(true);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            meta.getPersistentDataContainer().set(generatorTypeKey, PersistentDataType.STRING, safeType.getId());
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public GeneratorType getGeneratorItemType(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        String id = meta.getPersistentDataContainer().get(generatorTypeKey, PersistentDataType.STRING);
        if (id != null) {
            return GeneratorType.fromId(id);
        }
        if (item.getType() == Material.COBBLESTONE && meta.getPersistentDataContainer().has(legacyGeneratorKey, PersistentDataType.BYTE)) {
            return GeneratorType.COBBLE;
        }
        return null;
    }

    public boolean isGeneratorItem(ItemStack item) {
        return getGeneratorItemType(item) != null;
    }

    public GeneratorType getGeneratorBlockType(Block block) {
        if (block == null) {
            return null;
        }
        GeneratorType type = generatorLocations.get(normalize(block.getLocation()));
        if (type != null && block.getType() == type.getBlockMaterial()) {
            return type;
        }
        return null;
    }

    public boolean isGeneratorBlock(Block block) {
        return getGeneratorBlockType(block) != null;
    }

    public void registerGenerator(Location loc, GeneratorType type) {
        Location norm = normalize(loc);
        if (norm != null && type != null) {
            generatorLocations.put(norm, type);
            saveGenerators();
        }
    }

    public GeneratorType unregisterGenerator(Location loc) {
        Location norm = normalize(loc);
        if (norm != null) {
            GeneratorType removed = generatorLocations.remove(norm);
            if (removed != null) {
                saveGenerators();
            }
            return removed;
        }
        return null;
    }

    private void tickGenerators() {
        elapsedSeconds += 5;
        if (generatorLocations.isEmpty()) {
            return;
        }
        boolean dirty = false;
        Iterator<Map.Entry<Location, GeneratorType>> it = generatorLocations.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Location, GeneratorType> entry = it.next();
            Location loc = entry.getKey();
            GeneratorType type = entry.getValue();

            if (elapsedSeconds % type.getIntervalSeconds() != 0) {
                continue;
            }
            World w = loc.getWorld();
            if (w == null) {
                it.remove();
                dirty = true;
                continue;
            }
            int bx = loc.getBlockX();
            int by = loc.getBlockY();
            int bz = loc.getBlockZ();
            if (!w.isChunkLoaded(bx >> 4, bz >> 4)) {
                continue;
            }
            Block genBlock = w.getBlockAt(bx, by, bz);
            if (genBlock.getType() != type.getBlockMaterial()) {
                it.remove();
                dirty = true;
                continue;
            }
            if (by <= w.getMinHeight()) {
                continue;
            }
            Block below = w.getBlockAt(bx, by - 1, bz);
            if (below.getType() != Material.HOPPER) {
                continue;
            }
            if (below.getState() instanceof Hopper hopper) {
                Inventory inv = hopper.getInventory();
                if (hasSpaceFor(inv, type.getOutputMaterial())) {
                    inv.addItem(new ItemStack(type.getOutputMaterial(), 1));
                    Particle p = (type == GeneratorType.DEEPSLATE) ? Particle.SOUL_FIRE_FLAME : Particle.SMOKE;
                    w.spawnParticle(p, bx + 0.5, by + 1.08, bz + 0.5, 2, 0.18, 0.05, 0.18, 0.005);
                }
            }
        }
        if (dirty) {
            saveGenerators();
        }
    }

    private boolean hasSpaceFor(Inventory inv, Material mat) {
        for (ItemStack slot : inv.getContents()) {
            if (slot == null || slot.getType() == Material.AIR) {
                return true;
            }
            if (slot.getType() == mat && !slot.hasItemMeta() && slot.getAmount() < slot.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    private void loadGenerators() {
        generatorLocations.clear();
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        storageFile = new File(plugin.getDataFolder(), "cobblegens.yml");
        if (!storageFile.exists()) {
            return;
        }
        FileConfiguration cfg = YamlConfiguration.loadConfiguration(storageFile);
        List<String> entries = cfg.getStringList("generators");
        for (String s : entries) {
            String[] parts = s.split(",");
            if (parts.length < 4) continue;
            World w = Bukkit.getWorld(parts[0]);
            if (w == null) continue;
            try {
                int x = Integer.parseInt(parts[1]);
                int y = Integer.parseInt(parts[2]);
                int z = Integer.parseInt(parts[3]);
                GeneratorType type = (parts.length >= 5) ? GeneratorType.fromId(parts[4]) : GeneratorType.COBBLE;
                if (type == null) type = GeneratorType.COBBLE;
                generatorLocations.put(new Location(w, x, y, z), type);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    public void saveGenerators() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        if (storageFile == null) {
            storageFile = new File(plugin.getDataFolder(), "cobblegens.yml");
        }
        FileConfiguration cfg = new YamlConfiguration();
        List<String> entries = new ArrayList<>();
        for (Map.Entry<Location, GeneratorType> entry : generatorLocations.entrySet()) {
            Location loc = entry.getKey();
            if (loc.getWorld() != null) {
                entries.add(loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ()
                        + "," + entry.getValue().getId().toLowerCase(Locale.ROOT));
            }
        }
        cfg.set("generators", entries);
        try {
            cfg.save(storageFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Falha ao salvar cobblegens.yml: " + e.getMessage());
        }
    }

    private static Location normalize(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        return new Location(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }
}
