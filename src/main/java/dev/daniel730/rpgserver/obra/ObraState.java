package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Progress of every building (plugins/RPGServer/obras-state.yml). */
final class ObraState {

    static final class Progress {
        String variant;
        int done;             // finished stages
        boolean building;     // stage {@code done} is paid and being placed
        final Map<String, Integer> paid = new LinkedHashMap<>();
        final Map<String, Double> helpers = new LinkedHashMap<>();
    }

    private final File file;
    private final Map<String, Progress> obras = new LinkedHashMap<>();
    /** Skill xp waiting for players who were offline: uuid -> skill -> xp. */
    final Map<String, Map<String, Double>> pendingXp = new LinkedHashMap<>();
    private boolean dirty;

    ObraState(File file) {
        this.file = file;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = y.getConfigurationSection("obras");
        if (root != null) {
            for (String id : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(id);
                Progress p = of(id);
                p.variant = s.getString("variant");
                p.done = s.getInt("done");
                p.building = s.getBoolean("building");
                values(s, "paid").forEach((k, v) -> p.paid.put(k, v.intValue()));
                p.helpers.putAll(values(s, "helpers"));
            }
        }
        ConfigurationSection pending = y.getConfigurationSection("pending-xp");
        if (pending != null) {
            pending.getKeys(false).forEach(id -> pendingXp.put(id, values(pending, id)));
        }
    }

    private static Map<String, Double> values(ConfigurationSection parent, String key) {
        Map<String, Double> out = new LinkedHashMap<>();
        ConfigurationSection s = parent.getConfigurationSection(key);
        if (s != null) {
            s.getKeys(false).forEach(k -> out.put(k, s.getDouble(k)));
        }
        return out;
    }

    Progress of(String id) {
        return obras.computeIfAbsent(id, k -> new Progress());
    }

    void markDirty() {
        dirty = true;
    }

    void saveIfDirty() throws IOException {
        if (dirty) {
            save();
        }
    }

    void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        obras.forEach((id, p) -> {
            String path = "obras." + id + ".";
            y.set(path + "variant", p.variant);
            y.set(path + "done", p.done);
            y.set(path + "building", p.building);
            p.paid.forEach((k, v) -> y.set(path + "paid." + k, v));
            p.helpers.forEach((k, v) -> y.set(path + "helpers." + k, v));
        });
        pendingXp.forEach((id, xp) -> xp.forEach((k, v) -> y.set("pending-xp." + id + "." + k, v)));
        y.save(file);
        dirty = false;
    }
}
