package dev.daniel730.rpgserver.obra;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Buildings being made for players and what is owed to them (plugins/RPGServer/construcoes-state.yml). */
final class CivsJobs {

    /** One building ordered by a player. */
    static final class Job {
        final String id;
        final UUID player;
        final String type;
        String name;
        String world;
        int x;                 // the block that marks the region
        int y;
        int z;
        int radius;
        int turns;
        /** Block that marks the region, set at the end when it takes the place of another building. */
        String icon;
        boolean replaces;
        boolean reform;        // same Civs building with another look: nothing to register
        boolean terraform;
        boolean autoPath;
        /** Built by hand and only on record so that the master can carry it: nothing in it was paid for here. */
        boolean hand;
        String style;
        String look;
        String color;
        long plan;
        /** Job of the ready-made building that stood there. */
        String old;
        /** Little buildings only: the town it belongs to, who lives there and where they stand ("x,y,z,yaw"). */
        String town;
        String who;
        String post;
        String stage = WORK;
        double coins;
        /** Part of the price that came out of the town's bank, and goes back there. */
        double help;
        /** Name of its files (blocks and the ground under it); another one at each place it moves to. */
        String site;
        final List<ItemStack> paid = new ArrayList<>();       // the blueprint and the blocks delivered
        final List<ItemStack> reused = new ArrayList<>();     // went from the building that stood there into this one
        final List<ItemStack> salvaged = new ArrayList<>();   // left over from it
        final List<ItemStack> contents = new ArrayList<>();   // what its chests held

        Job(String id, UUID player, String type) {
            this.id = id;
            this.player = player;
            this.type = type;
            this.site = id;
        }

        Place place() {
            return new Place(site, x, y, z, turns, post);
        }

        void place(Place to) {
            site = to.site;
            x = to.x;
            y = to.y;
            z = to.z;
            turns = to.turns;
            post = to.post;
        }

        boolean at(Location block) {
            return block.getWorld().getName().equals(world) && block.getBlockX() == x && block.getBlockY() == y
                    && block.getBlockZ() == z;
        }

        boolean active() {
            return !stage.equals(READY);
        }
    }

    /** Where a building stands: its files, the block that marks it, its turns and where its resident waits. */
    record Place(String site, int x, int y, int z, int turns, String post) {
        private String text() {
            return String.join(";", site, "" + x, "" + y, "" + z, "" + turns, post == null ? "" : post);
        }

        private static Place parse(String text) {
            String[] p = text.split(";", -1);
            return new Place(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                    Integer.parseInt(p[4]), p[5].isEmpty() ? null : p[5]);
        }
    }

    /** A finished building that went somewhere else. */
    static final class Move {
        /** The new place is being prepared; the building still stands in the old one. */
        static final String PREPARING = "preparar";
        /** The building is in the new place; the old one is being given back to nature. */
        static final String CLEANING = "limpar";

        final String batch;
        final String job;
        final Place from;
        Place to;
        String phase;
        /** Beds by position "x,y,z", for the players who sleep there and are away. */
        final Map<String, String> beds = new LinkedHashMap<>();

        Move(String batch, String job, Place from, Place to) {
            this.batch = batch;
            this.job = job;
            this.from = from;
            this.to = to;
        }
    }

    /** One building of a plan that still has to go to {@code x}, {@code z}. */
    record Next(String job, int x, int y, int z, int turns) {
        /** At the height of the ground there. */
        Next(String job, int x, int z, int turns) {
            this(job, x, CivsMover.ANY, z, turns);
        }

        private static Next parse(String text) {
            String[] p = text.split(";");
            return new Next(p[0], Integer.parseInt(p[1]), p.length < 5 ? CivsMover.ANY : Integer.parseInt(p[4]),
                    Integer.parseInt(p[2]), Integer.parseInt(p[3]));
        }

        private String text() {
            return String.join(";", job, "" + x, "" + z, "" + turns) + (y == CivsMover.ANY ? "" : ";" + y);
        }
    }

    /** A great work that is taken down and raised again, somewhere else or, a wall, in the same place without holes. */
    static final class Trip {
        final String work;
        final ObraShape.Spot from;
        /** Null for walls. */
        ObraShape.Spot to;
        final int done;             // stages it had
        final String gates;         // walls only: the gates it gets
        String oldGates;
        final List<String> oldPosts = new ArrayList<>();
        /** What people kept or built in it is in a file, waiting for it to stand again. */
        boolean packed;

        Trip(String work, ObraShape.Spot from, ObraShape.Spot to, int done, String gates) {
            this.work = work;
            this.from = from;
            this.to = to;
            this.done = done;
            this.gates = gates;
        }

        private static String text(ObraShape.Spot at) {
            return at == null ? null : String.join(";", "" + at.x(), "" + at.y(), "" + at.z(), "" + at.turns());
        }

        private static ObraShape.Spot spot(Object text) {
            if (text == null) {
                return null;
            }
            String[] p = text.toString().split(";");
            return new ObraShape.Spot(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                    Integer.parseInt(p[3]));
        }

        private Map<String, Object> map() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("work", work);
            m.put("from", text(from));
            m.put("to", text(to));
            m.put("done", done);
            m.put("gates", gates);
            m.put("old-gates", oldGates);
            m.put("old-posts", List.copyOf(oldPosts));
            m.put("packed", packed);
            m.values().removeIf(java.util.Objects::isNull);
            return m;
        }

        private static Trip read(Map<?, ?> m) {
            Trip trip = new Trip((String) m.get("work"), spot(m.get("from")), spot(m.get("to")),
                    ((Number) m.get("done")).intValue(), (String) m.get("gates"));
            trip.oldGates = (String) m.get("old-gates");
            if (m.get("old-posts") instanceof List<?> posts) {
                posts.forEach(p -> trip.oldPosts.add(p.toString()));
            }
            trip.packed = Boolean.TRUE.equals(m.get("packed"));
            return trip;
        }
    }

    /** Moves made together, which are undone together, and the roads taken away and made for them. */
    static final class Batch {
        /** What it is doing, in this order; null when it is over. */
        static final String CLEARING = "tirar-caminhos";
        static final String TAKING = "desmontar";
        static final String TERRAFORMING = "terraplanar";
        static final String MOVING = "mudar";
        static final String RAISING = "remontar";
        static final String INSPECTING = "vistoria";
        static final String PAVING = "caminhos";
        /** The same the other way round. */
        static final String UNDOING = "desfazer";
        static final String BURYING = "desfazer-vistoria";
        static final String LOWERING = "desfazer-desmontar";
        static final String RETURNING = "desfazer-mudar";
        static final String UNTERRAFORMING = "desfazer-terraplanar";
        static final String RESTORING = "desfazer-remontar";

        final String id;
        final String town;
        final UUID player;
        final long when;
        String stage;
        /** Instance/backup key for the 6-phase terrace terraforming applied before moving buildings. */
        String terraceSite;
        /** Functional district terraces applied by this batch, and the previous ones for undo. */
        final List<String> plannedDistricts = new ArrayList<>();
        final List<String> previousDistricts = new ArrayList<>();
        final List<Next> todo = new ArrayList<>();
        /** Great works and walls, in the order they are taken down. */
        final List<Trip> trips = new ArrayList<>();
        /** Kinds of great building that got room in it. */
        final List<String> lots = new ArrayList<>();
        final List<String> oldRoads = new ArrayList<>();
        final List<String> newRoads = new ArrayList<>();
        /** What the inspections dug away, oldest first. */
        final List<String> inspections = new ArrayList<>();
        /** How many of them came before the new roads; -1 when that is not known. */
        int looked = -1;
        /** The buildings stay; only the roads are drawn again. */
        boolean roadsOnly;
        boolean whole; // the town was drawn anew, and the land of all of it comes back
        /** The buildings and the streets stay; only plots are made ready and joined to the streets. */
        boolean plotsOnly;
        /** Everything stays; only the last touch is done again, see {@link ObraFinish}. */
        boolean finishOnly;
        /** Blocks dug away by the first inspection, to tell at the end; a restart forgets it. */
        int dug;

        Batch(String id, String town, UUID player, long when) {
            this.id = id;
            this.town = town;
            this.player = player;
            this.when = when;
        }

        /** The whole town was drawn anew, and that is done. */
        boolean drew() {
            return whole && stage == null;
        }

        boolean undoing() {
            return stage != null && stage.startsWith(UNDOING);
        }
    }

    static final String WORK = "obra";       // blocks being placed
    static final String BUILT = "pronta";    // waiting for the player, to be registered in Civs
    static final String READY = "entregue";  // registered; taking it down gives everything back
    static final String UNDO = "desfazer";   // blocks being taken back

    private final File file;
    /** Oldest first. */
    final List<Move> moves = new ArrayList<>();
    final Map<String, Batch> batches = new LinkedHashMap<>();
    final Map<String, Job> jobs = new LinkedHashMap<>();
    /** When each town was last drawn anew by a batch that cannot be undone any more. */
    final Map<String, Long> drawn = new LinkedHashMap<>();
    /** Things that did not fit in somebody's inventory. */
    final Map<UUID, List<ItemStack>> crates = new LinkedHashMap<>();

    /** When this town was last drawn anew, or {@link Long#MIN_VALUE}. */
    long drawn(String town) {
        long known = drawn.getOrDefault(town, Long.MIN_VALUE);
        return batches.values().stream().filter(b -> b.drew() && b.town.equalsIgnoreCase(town)).mapToLong(b -> b.when)
                .reduce(known, Math::max);
    }

    /** Whether a building with this id, which tells when it was begun, was there at that time. */
    static boolean before(String id, long when) {
        String[] parts = id.isEmpty() ? new String[0] : id.substring(1).split("x");
        try {
            return parts.length > 0 && Long.parseLong(parts[0], 36) <= when;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    CivsJobs(File file) {
        this.file = file;
        YamlConfiguration y = new YamlConfiguration();
        if (file.isFile()) {
            try {
                y.load(file);
            } catch (IOException | InvalidConfigurationException e) {
                throw new IllegalStateException(file.getName() + " ilegível", e);
            }
        }
        ConfigurationSection all = y.getConfigurationSection("jobs");
        if (all != null) {
            all.getKeys(false).forEach(id -> jobs.put(id, read(id, all.getConfigurationSection(id))));
        }
        ConfigurationSection boxes = y.getConfigurationSection("crates");
        if (boxes != null) {
            boxes.getKeys(false).forEach(id -> crates.put(UUID.fromString(id), items(boxes, id)));
        }
        ConfigurationSection towns = y.getConfigurationSection("drawn");
        if (towns != null) {
            towns.getKeys(false).forEach(town -> drawn.put(town, towns.getLong(town)));
        }
        ConfigurationSection groups = y.getConfigurationSection("batches");
        if (groups != null) {
            for (String id : groups.getKeys(false)) {
                ConfigurationSection s = groups.getConfigurationSection(id);
                Batch batch = new Batch(id, s.getString("town"), UUID.fromString(s.getString("player")),
                        s.getLong("when"));
                batch.stage = s.getString("stage");
                batch.terraceSite = s.getString("terrace-site");
                batch.plannedDistricts.addAll(s.getStringList("planned-districts"));
                batch.previousDistricts.addAll(s.getStringList("previous-districts"));
                s.getStringList("todo").forEach(t -> batch.todo.add(Next.parse(t)));
                s.getMapList("trips").forEach(m -> batch.trips.add(Trip.read(m)));
                batch.lots.addAll(s.getStringList("lots"));
                batch.oldRoads.addAll(s.getStringList("old-roads"));
                batch.newRoads.addAll(s.getStringList("new-roads"));
                batch.inspections.addAll(s.getStringList("inspections"));
                batch.looked = s.getInt("looked", -1);
                batch.roadsOnly = s.getBoolean("roads-only");
                batch.whole = s.getBoolean("whole");
                batch.plotsOnly = s.getBoolean("plots-only");
                batch.finishOnly = s.getBoolean("finish-only");
                batches.put(id, batch);
            }
        }
        for (Map<?, ?> m : y.getMapList("moves")) {
            Move move = new Move((String) m.get("batch"), (String) m.get("job"), Place.parse((String) m.get("from")),
                    Place.parse((String) m.get("to")));
            move.phase = (String) m.get("phase");
            if (m.get("beds") instanceof Map<?, ?> beds) {
                beds.forEach((a, b) -> move.beds.put((String) a, (String) b));
            }
            moves.add(move);
        }
    }

    private static Job read(String id, ConfigurationSection s) {
        Job job = new Job(id, UUID.fromString(s.getString("player")), s.getString("type"));
        job.name = s.getString("name", job.type);
        job.world = s.getString("world", "world");
        job.x = s.getInt("x");
        job.y = s.getInt("y");
        job.z = s.getInt("z");
        job.radius = s.getInt("radius");
        job.turns = s.getInt("turns");
        job.icon = s.getString("icon", "air");
        job.old = s.getString("old");
        job.replaces = s.getBoolean("replaces");
        job.reform = s.getBoolean("reform");
        job.terraform = s.getBoolean("terraform");
        job.autoPath = s.getBoolean("auto-path");
        job.hand = s.getBoolean("hand");
        job.style = s.getString("style");
        job.look = s.getString("look");
        job.color = s.getString("color");
        job.plan = s.getLong("plan");
        job.town = s.getString("town");
        job.who = s.getString("who");
        job.post = s.getString("post");
        job.site = s.getString("site", id);
        job.stage = s.getString("stage", WORK);
        job.coins = s.getDouble("coins");
        job.help = s.getDouble("help");
        job.paid.addAll(items(s, "paid"));
        job.reused.addAll(items(s, "reused"));
        job.salvaged.addAll(items(s, "salvaged"));
        job.contents.addAll(items(s, "contents"));
        return job;
    }

    private static List<ItemStack> items(ConfigurationSection s, String key) {
        List<ItemStack> out = new ArrayList<>();
        for (Object o : s.getList(key, List.of())) {
            if (o instanceof ItemStack stack) {
                out.add(stack);
            }
        }
        return out;
    }

    void save() throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        for (Job job : jobs.values()) {
            ConfigurationSection s = y.createSection("jobs." + job.id);
            s.set("player", job.player.toString());
            s.set("type", job.type);
            s.set("name", job.name);
            s.set("world", job.world);
            s.set("x", job.x);
            s.set("y", job.y);
            s.set("z", job.z);
            s.set("radius", job.radius);
            s.set("turns", job.turns);
            s.set("icon", job.icon);
            s.set("old", job.old);
            s.set("replaces", job.replaces);
            s.set("reform", job.reform);
            s.set("terraform", job.terraform ? true : null);
            s.set("auto-path", job.autoPath ? true : null);
            s.set("hand", job.hand ? true : null);
            s.set("style", job.style);
            s.set("look", job.look);
            s.set("color", job.color);
            s.set("plan", job.plan == 0 ? null : job.plan);
            s.set("town", job.town);
            s.set("who", job.who);
            s.set("post", job.post);
            s.set("site", job.site.equals(job.id) ? null : job.site);
            s.set("stage", job.stage);
            s.set("coins", job.coins);
            s.set("help", job.help);
            s.set("paid", List.copyOf(job.paid));
            s.set("reused", List.copyOf(job.reused));
            s.set("salvaged", List.copyOf(job.salvaged));
            s.set("contents", List.copyOf(job.contents));
        }
        crates.forEach((id, items) -> y.set("crates." + id, items.isEmpty() ? null : List.copyOf(items)));
        drawn.forEach((town, when) -> y.set("drawn." + town, when));
        for (Batch batch : batches.values()) {
            ConfigurationSection s = y.createSection("batches." + batch.id);
            s.set("town", batch.town);
            s.set("player", batch.player.toString());
            s.set("when", batch.when);
            s.set("stage", batch.stage);
            s.set("terrace-site", batch.terraceSite);
            s.set("planned-districts", batch.plannedDistricts.isEmpty() ? null : List.copyOf(batch.plannedDistricts));
            s.set("previous-districts", batch.previousDistricts.isEmpty() ? null : List.copyOf(batch.previousDistricts));
            s.set("todo", batch.todo.stream().map(Next::text).toList());
            s.set("trips", batch.trips.isEmpty() ? null : batch.trips.stream().map(Trip::map).toList());
            s.set("lots", List.copyOf(batch.lots));
            s.set("old-roads", List.copyOf(batch.oldRoads));
            s.set("new-roads", List.copyOf(batch.newRoads));
            s.set("inspections", batch.inspections.isEmpty() ? null : List.copyOf(batch.inspections));
            s.set("looked", batch.looked < 0 ? null : batch.looked);
            s.set("roads-only", batch.roadsOnly ? true : null);
            s.set("whole", batch.whole ? true : null);
            s.set("plots-only", batch.plotsOnly ? true : null);
            s.set("finish-only", batch.finishOnly ? true : null);
        }
        List<Map<String, Object>> all = new ArrayList<>();
        for (Move move : moves) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("batch", move.batch);
            m.put("job", move.job);
            m.put("from", move.from.text());
            m.put("to", move.to.text());
            if (move.phase != null) {
                m.put("phase", move.phase);
            }
            if (!move.beds.isEmpty()) {
                m.put("beds", new LinkedHashMap<>(move.beds));
            }
            all.add(m);
        }
        y.set("moves", all.isEmpty() ? null : all);
        y.save(file);
    }
}
