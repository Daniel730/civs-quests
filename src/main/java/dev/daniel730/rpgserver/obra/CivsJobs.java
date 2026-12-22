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
        final List<ItemStack> paid = new ArrayList<>();       // the blueprint and the blocks delivered
        final List<ItemStack> reused = new ArrayList<>();     // went from the building that stood there into this one
        final List<ItemStack> salvaged = new ArrayList<>();   // left over from it
        final List<ItemStack> contents = new ArrayList<>();   // what its chests held

        Job(String id, UUID player, String type) {
            this.id = id;
            this.player = player;
            this.type = type;
        }

        boolean at(Location block) {
            return block.getWorld().getName().equals(world) && block.getBlockX() == x && block.getBlockY() == y
                    && block.getBlockZ() == z;
        }

        boolean active() {
            return !stage.equals(READY);
        }
    }

    static final String WORK = "obra";       // blocks being placed
    static final String BUILT = "pronta";    // waiting for the player, to be registered in Civs
    static final String READY = "entregue";  // registered; taking it down gives everything back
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
        job.style = s.getString("style");
        job.look = s.getString("look");
        job.color = s.getString("color");
        job.plan = s.getLong("plan");
        job.town = s.getString("town");
        job.who = s.getString("who");
        job.post = s.getString("post");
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
            s.set("style", job.style);
            s.set("look", job.look);
            s.set("color", job.color);
            s.set("plan", job.plan == 0 ? null : job.plan);
            s.set("town", job.town);
            s.set("who", job.who);
            s.set("post", job.post);
            s.set("stage", job.stage);
            s.set("coins", job.coins);
            s.set("help", job.help);
            s.set("paid", List.copyOf(job.paid));
            s.set("reused", List.copyOf(job.reused));
            s.set("salvaged", List.copyOf(job.salvaged));
            s.set("contents", List.copyOf(job.contents));
        }
        crates.forEach((id, items) -> y.set("crates." + id, items.isEmpty() ? null : List.copyOf(items)));
        y.save(file);
    }
}
