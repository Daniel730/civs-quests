package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.ConfigurationSection;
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
        boolean replaces;      // takes the place of a building that stood there
        boolean reform;        // same Civs building with another look: nothing to register
        String stage = WORK;
        long since;            // when it became ready
        double coins;
        final List<ItemStack> paid = new ArrayList<>();       // the blueprint and the blocks delivered
        final List<ItemStack> salvaged = new ArrayList<>();   // left over from the building that stood there
        final List<ItemStack> contents = new ArrayList<>();   // what its chests held

        Job(String id, UUID player, String type) {
            this.id = id;
            this.player = player;
            this.type = type;
        }
    }

    static final String WORK = "obra";       // blocks being placed
    static final String BUILT = "pronta";    // waiting for the player, to be registered in Civs
    static final String READY = "entregue";  // registered; may still be undone for a while
    static final String UNDO = "desfazer";   // blocks being taken back

    private final File file;
    final Map<String, Job> jobs = new LinkedHashMap<>();
    /** Things that did not fit in somebody's inventory. */
    final Map<UUID, List<ItemStack>> crates = new LinkedHashMap<>();

    CivsJobs(File file) {
        this.file = file;
        YamlConfiguration y = new YamlConfiguration();
        if (file.isFile()) {
            try {
                y.load(file);
            } catch (IOException | org.bukkit.configuration.InvalidConfigurationException e) {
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
    }

    private static Job read(String id, ConfigurationSection s) {
        Job job = new Job(id, UUID.fromString(s.getString("player")), s.getString("type"));
        job.name = s.getString("name", job.type);
        job.world = s.getString("world", "world");
        job.x = s.getInt("x");
        job.y = s.getInt("y");
        job.z = s.getInt("z");
        job.replaces = s.getBoolean("replaces");
        job.reform = s.getBoolean("reform");
        job.stage = s.getString("stage", WORK);
        job.since = s.getLong("since");
        job.coins = s.getDouble("coins");
        job.paid.addAll(items(s, "paid"));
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
            s.set("replaces", job.replaces);
            s.set("reform", job.reform);
            s.set("stage", job.stage);
            s.set("since", job.since);
            s.set("coins", job.coins);
            s.set("paid", List.copyOf(job.paid));
            s.set("salvaged", List.copyOf(job.salvaged));
            s.set("contents", List.copyOf(job.contents));
        }
        crates.forEach((id, items) -> y.set("crates." + id, items.isEmpty() ? null : List.copyOf(items)));
        y.save(file);
    }
}
