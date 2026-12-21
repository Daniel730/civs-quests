package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;

/** Small YAML file (plugins/RPGServer/world-life-state.yml) with the world's state across restarts. */
public final class WorldLifeStore {

    private final RpgServerPlugin plugin;
    private final File file;
    private YamlConfiguration data;
    private boolean dirty;

    public WorldLifeStore(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "world-life-state.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    public YamlConfiguration data() {
        return data;
    }

    public void markDirty() {
        dirty = true;
    }

    public void saveIfDirty() {
        if (dirty) {
            save();
        }
    }

    public void save() {
        try {
            data.save(file);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().warning("Não foi possível salvar world-life-state.yml: " + e.getMessage());
        }
    }
}
