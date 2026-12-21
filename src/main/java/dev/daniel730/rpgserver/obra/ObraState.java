package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** What every town chose to build and how far it got (plugins/RPGServer/obras-state.yml). */
final class ObraState {

    /** A building of the catalogue that a town placed. */
    static final class Work {
        final String town;
        final String id;      // building in the catalogue
        String palette = Palette.DEFAULT;
        String shape;         // walls only: redonda or quadrada
        int x;                // world position of the model's origin; y is the ground level
        int y;
        int z;
        int turns;            // clockwise quarter turns
        boolean placed;       // has a place; before that it is only a choice of look
        int done;             // finished stages
        boolean building;     // stage {@code done} is paid and being placed
        final Map<String, Integer> paid = new LinkedHashMap<>();
        final Map<String, Double> helpers = new LinkedHashMap<>();

        Work(String town, String id) {
            this.town = town;
            this.id = id;
        }

        /** Nothing delivered yet, so place, look and blocks can still change. */
        boolean untouched() {
            return done == 0 && !building && paid.isEmpty();
        }

        /** Name of its files and tags. */
        String key() {
            return town.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_") + "-"
                    + Integer.toHexString(town.hashCode()) + "-" + id;
        }
    }

    private final File file;
    private final Map<String, Map<String, Work>> towns = new LinkedHashMap<>();
    /** Where each town's master builder stands: "x,y,z,yaw". */
    final Map<String, String> masters = new LinkedHashMap<>();
    /** Skill xp waiting for players who were offline: uuid -> skill -> xp. */
    final Map<String, Map<String, Double>> pendingXp = new LinkedHashMap<>();
    private boolean dirty;

    ObraState(File file) {
        this.file = file;
        YamlConfiguration y = yaml(); // town names may contain dots
        if (file.isFile()) {
            try {
                y.load(file);
            } catch (IOException | org.bukkit.configuration.InvalidConfigurationException e) {
                throw new IllegalStateException("obras-state.yml ilegível", e);
            }
        }
        for (String town : keys(y, "towns")) {
            ConfigurationSection t = y.getConfigurationSection("towns/" + town);
            if (t.isString("master")) {
                masters.put(town, t.getString("master"));
            }
            for (String id : keys(t, "works")) {
                add(read(town, id, t.getConfigurationSection("works/" + id)));
            }
        }
        for (String id : keys(y, "pending-xp")) {
            pendingXp.put(id, values(y.getConfigurationSection("pending-xp"), id));
        }
    }

    private static YamlConfiguration yaml() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().pathSeparator('/');
        return y;
    }

    private static Work read(String town, String id, ConfigurationSection s) {
        Work w = new Work(town, id);
        w.palette = s.getString("palette", Palette.DEFAULT);
        w.shape = s.getString("shape");
        w.x = s.getInt("x");
        w.y = s.getInt("y");
        w.z = s.getInt("z");
        w.turns = s.getInt("turns");
        w.placed = s.getBoolean("placed");
        w.done = s.getInt("done");
        w.building = s.getBoolean("building");
        values(s, "paid").forEach((k, v) -> w.paid.put(k, v.intValue()));
        w.helpers.putAll(values(s, "helpers"));
        return w;
    }

    private static Collection<String> keys(ConfigurationSection parent, String key) {
        ConfigurationSection s = parent.getConfigurationSection(key);
        return s == null ? List.of() : s.getKeys(false);
    }

    private static Map<String, Double> values(ConfigurationSection parent, String key) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (String k : keys(parent, key)) {
            out.put(k, parent.getDouble(key + "/" + k));
        }
        return out;
    }

    Collection<Work> works(String town) {
        return towns.getOrDefault(town, Map.of()).values();
    }

    List<Work> all() {
        return towns.values().stream().flatMap(m -> m.values().stream()).toList();
    }

    Work work(String town, String id) {
        return towns.getOrDefault(town, Map.of()).get(id);
    }

    void add(Work work) {
        towns.computeIfAbsent(work.town, k -> new LinkedHashMap<>()).put(work.id, work);
        dirty = true;
    }

    void remove(Work work) {
        towns.getOrDefault(work.town, new LinkedHashMap<>()).remove(work.id);
        dirty = true;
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
        YamlConfiguration y = yaml();
        masters.forEach((town, at) -> y.set("towns/" + town + "/master", at));
        for (Work w : all()) {
            if (!w.placed && w.palette.equals(Palette.DEFAULT)) {
                continue; // somebody only opened the menu
            }
            String path = "towns/" + w.town + "/works/" + w.id + "/";
            y.set(path + "palette", w.palette);
            y.set(path + "shape", w.shape);
            y.set(path + "x", w.x);
            y.set(path + "y", w.y);
            y.set(path + "z", w.z);
            y.set(path + "turns", w.turns);
            y.set(path + "placed", w.placed);
            y.set(path + "done", w.done);
            y.set(path + "building", w.building);
            w.paid.forEach((k, v) -> y.set(path + "paid/" + k, v));
            w.helpers.forEach((k, v) -> y.set(path + "helpers/" + k, v));
        }
        pendingXp.forEach((id, xp) -> xp.forEach((k, v) -> y.set("pending-xp/" + id + "/" + k, v)));
        y.save(file);
        dirty = false;
    }
}
