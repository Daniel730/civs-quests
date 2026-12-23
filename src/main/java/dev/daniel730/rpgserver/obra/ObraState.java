package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** What every town chose to build, how far it got and what its people did (plugins/RPGServer/obras-state.yml). */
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
        boolean terraform;    // optionally level ground and return excavated blocks
        boolean autoPath;     // optionally connect entrance with automatic road
        UUID terraformBy;     // player who requested terraforming, to receive excavated blocks
        int done;             // finished stages
        boolean building;     // stage {@code done} is paid and being placed
        /** Set while the master takes it down to raise it again, here or elsewhere: the batch that does it. */
        String away;
        /** Walls only: gates in the places chosen for this terrain, "north:12:2;..."; null for the old middle ones. */
        String gates;
        String repainting;    // palette the blocks had, while they are being swapped for the new one
        final Map<String, Integer> paid = new LinkedHashMap<>();
        final Map<String, Double> helpers = new LinkedHashMap<>();
        /** Walls only: where their people, armed towers and signs are, as in {@link ObraWalls.Wall}. */
        final List<String> posts = new ArrayList<>();

        Work(String town, String id) {
            this.town = town;
            this.id = id;
        }

        /** Nothing delivered yet, so place, look and blocks can still change. */
        boolean untouched() {
            return done == 0 && !building && paid.isEmpty() && away == null;
        }

        /** Its blocks are being placed or swapped right now. */
        boolean busy() {
            return building || repainting != null || away != null;
        }

        /** Name of its files and tags. */
        String key() {
            return town.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_") + "-"
                    + Integer.toHexString(town.hashCode()) + "-" + id;
        }
    }

    /** What the people of a town did together. */
    static final class Book {
        /** Totals for the historian: hunts, orders, favours... */
        final Map<String, Integer> counts = new LinkedHashMap<>();
        /** Last day of each thing that happens once a day. */
        final Map<String, String> days = new LinkedHashMap<>();
        final List<String> claimed = new ArrayList<>();
        /** Stages' worth of deliveries by player. */
        final Map<String, Double> helped = new LinkedHashMap<>();
        /** The feast goes on until then (epoch millis). */
        long feast;
    }

    private final File file;
    private final Map<String, Map<String, Work>> towns = new LinkedHashMap<>();
    private final Map<String, Book> books = new LinkedHashMap<>();
    /** Where each town's master builder stands: "x,y,z,yaw". */
    final Map<String, String> masters = new LinkedHashMap<>();
    /** Skill xp waiting for players who were offline: uuid -> skill -> xp. */
    final Map<String, Map<String, Double>> pendingXp = new LinkedHashMap<>();
    /** Shenlong already granted the wish. */
    boolean endOpen;
    /** Last auto-path id per town so /obra caminhos desfazer survives restarts. */
    final Map<String, String> lastPath = new LinkedHashMap<>();
    /** Ground kept for great buildings: town -> kind -> lot. */
    final Map<String, Map<String, ObraLots.Lot>> lots = new LinkedHashMap<>();
    /** Kinds whose lot the owner let go, by town. */
    final Map<String, Set<String>> released = new LinkedHashMap<>();
    /** Functional district terraces planned for each town (used for future build suggestions). */
    final Map<String, List<ObraMasterPlan.Terrace>> districts = new LinkedHashMap<>();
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
            if (t.isConfigurationSection("book")) {
                books.put(town, book(t.getConfigurationSection("book")));
            }
            for (String kind : keys(t, "lots")) {
                lots.computeIfAbsent(town, k -> new LinkedHashMap<>())
                        .put(kind, lot(kind, t.getConfigurationSection("lots/" + kind)));
            }
            if (t.isList("released-lots")) {
                released.put(town, new HashSet<>(t.getStringList("released-lots")));
            }
            for (String did : keys(t, "districts")) {
                ObraMasterPlan.Terrace terrace = readDistrict(did, t.getConfigurationSection("districts/" + did));
                if (terrace != null) {
                    districts.computeIfAbsent(town, k -> new ArrayList<>()).add(terrace);
                }
            }
        }
        endOpen = y.getBoolean("end-open");
        for (String town : keys(y, "last-path")) {
            lastPath.put(town, y.getString("last-path/" + town));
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
        w.terraform = s.getBoolean("terraform");
        w.autoPath = s.getBoolean("auto-path");
        String tfBy = s.getString("terraform-by");
        w.terraformBy = tfBy == null || tfBy.isBlank() ? null : UUID.fromString(tfBy);
        w.done = s.getInt("done");
        w.building = s.getBoolean("building");
        w.repainting = s.getString("repainting");
        w.away = s.getString("away");
        w.gates = s.getString("gates");
        values(s, "paid").forEach((k, v) -> w.paid.put(k, v.intValue()));
        w.helpers.putAll(values(s, "helpers"));
        w.posts.addAll(s.getStringList("posts"));
        return w;
    }

    private static ObraLots.Lot lot(String kind, ConfigurationSection s) {
        return new ObraLots.Lot(kind, s.getString("obra"),
                new ObraShape.Spot(s.getInt("x"), s.getInt("y"), s.getInt("z"), s.getInt("turns")),
                new ObraShape.Rect(s.getInt("min-x"), s.getInt("min-z"), s.getInt("max-x"), s.getInt("max-z")),
                s.getBoolean("planned"));
    }

    private static ObraMasterPlan.Terrace readDistrict(String idKey, ConfigurationSection s) {
        if (s == null) {
            return null;
        }
        try {
            int id = Integer.parseInt(idKey);
            ObraMasterPlan.DistrictKind kind = ObraMasterPlan.DistrictKind.valueOf(s.getString("kind", ""));
            return new ObraMasterPlan.Terrace(id, kind,
                    new ObraShape.Rect(s.getInt("min-x"), s.getInt("min-z"), s.getInt("max-x"), s.getInt("max-z")),
                    s.getInt("target-y"), s.getInt("apron", 4),
                    s.getBoolean("carved"), s.getBoolean("filled"));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Book book(ConfigurationSection s) {
        Book b = new Book();
        values(s, "counts").forEach((k, v) -> b.counts.put(k, v.intValue()));
        keys(s, "days").forEach(k -> b.days.put(k, s.getString("days/" + k)));
        b.claimed.addAll(s.getStringList("claimed"));
        b.helped.putAll(values(s, "helped"));
        b.feast = s.getLong("feast");
        return b;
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

    Book book(String town) {
        return books.computeIfAbsent(town, k -> new Book());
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
            y.set(path + "terraform", w.terraform ? true : null);
            y.set(path + "auto-path", w.autoPath ? true : null);
            y.set(path + "terraform-by", w.terraformBy == null ? null : w.terraformBy.toString());
            y.set(path + "done", w.done);
            y.set(path + "building", w.building);
            y.set(path + "repainting", w.repainting);
            y.set(path + "away", w.away);
            y.set(path + "gates", w.gates);
            w.paid.forEach((k, v) -> y.set(path + "paid/" + k, v));
            w.helpers.forEach((k, v) -> y.set(path + "helpers/" + k, v));
            y.set(path + "posts", w.posts.isEmpty() ? null : List.copyOf(w.posts));
        }
        books.forEach((town, b) -> {
            String path = "towns/" + town + "/book/";
            b.counts.forEach((k, v) -> y.set(path + "counts/" + k, v));
            b.days.forEach((k, v) -> y.set(path + "days/" + k, v));
            b.helped.forEach((k, v) -> y.set(path + "helped/" + k, v));
            y.set(path + "claimed", b.claimed.isEmpty() ? null : List.copyOf(b.claimed));
            y.set(path + "feast", b.feast == 0 ? null : b.feast);
        });
        lots.forEach((town, kinds) -> kinds.forEach((kind, lot) -> {
            String path = "towns/" + town + "/lots/" + kind + "/";
            y.set(path + "obra", lot.obra());
            y.set(path + "x", lot.at().x());
            y.set(path + "y", lot.at().y());
            y.set(path + "z", lot.at().z());
            y.set(path + "turns", lot.at().turns());
            y.set(path + "min-x", lot.rect().minX());
            y.set(path + "min-z", lot.rect().minZ());
            y.set(path + "max-x", lot.rect().maxX());
            y.set(path + "max-z", lot.rect().maxZ());
            y.set(path + "planned", lot.planned() ? true : null);
        }));
        released.forEach((town, kinds) -> y.set("towns/" + town + "/released-lots",
                kinds.isEmpty() ? null : kinds.stream().sorted().toList()));
        districts.forEach((town, list) -> {
            for (ObraMasterPlan.Terrace t : list) {
                String path = "towns/" + town + "/districts/" + t.id() + "/";
                y.set(path + "kind", t.kind().name());
                y.set(path + "min-x", t.area().minX());
                y.set(path + "min-z", t.area().minZ());
                y.set(path + "max-x", t.area().maxX());
                y.set(path + "max-z", t.area().maxZ());
                y.set(path + "target-y", t.targetY());
                y.set(path + "apron", t.apron());
                y.set(path + "carved", t.carvedMountain() ? true : null);
                y.set(path + "filled", t.raisedFill() ? true : null);
            }
        });
        pendingXp.forEach((id, xp) -> xp.forEach((k, v) -> y.set("pending-xp/" + id + "/" + k, v)));
        lastPath.forEach((town, id) -> y.set("last-path/" + town, id));
        y.set("end-open", endOpen ? true : null);
        y.save(file);
        dirty = false;
    }
}
