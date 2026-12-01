package com.eduardo.teams.pvp;

import com.eduardo.teams.TeamsPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;

/**
 * Gerencia o estado global de PvP do servidor (/pvp on e /pvp off),
 * persistindo a configuracao em pvp.yml para sobreviver a reinicios.
 */
public class PvpManager {

    private final TeamsPlugin plugin;
    private final File configFile;
    private boolean pvpEnabled = true;

    public PvpManager(TeamsPlugin plugin) {
        this.plugin = plugin;
        this.configFile = new File(plugin.getDataFolder(), "pvp.yml");
        loadState();
    }

    public boolean isPvpEnabled() {
        return pvpEnabled;
    }

    public void setPvpEnabled(boolean enabled) {
        this.pvpEnabled = enabled;
        saveState();
    }

    public void loadState() {
        if (!configFile.exists()) {
            this.pvpEnabled = true;
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);
        this.pvpEnabled = yaml.getBoolean("pvp-enabled", true);
    }

    public void saveState() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("pvp-enabled", this.pvpEnabled);
        try {
            yaml.save(configFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[PvP] Nao foi possivel salvar pvp.yml: " + e.getMessage());
        }
    }
}
