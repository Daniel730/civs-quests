package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One building from the catalogue in obras.yml. Its model faces north with y 0 right above the ground,
 * except {@code fixedTown} ones, which only exist in that town and are already in world coordinates.
 * Walls have no model: they are generated around the town.
 */
public record ObraDefinition(String id, String name, String category, int ring, Material icon, String description,
                             boolean sphere, String model, boolean wall, String fixedTown, int tolerance,
                             boolean steps, Npc npc, Label label, List<Stage> stages) {

    static final String COINS = "coins";
    static final String HUNT = "hunt";

    /** {@code at} is "x,y,z,yaw" in model coordinates. */
    public record Npc(String role, String name, String profession, String at) {
    }

    /** Text floating on the finished building's sign board. */
    public record Label(String text, String at, float scale) {
    }

    /** {@code needs} holds item keys (material or group) plus {@link #COINS} and {@link #HUNT}. */
    public record Stage(String name, Map<String, Integer> needs, Map<String, Double> skillXp) {

        boolean complete(Map<String, Integer> paid) {
            return needs.entrySet().stream().allMatch(e -> paid.getOrDefault(e.getKey(), 0) >= e.getValue());
        }

        int missing(String key, Map<String, Integer> paid) {
            return Math.max(0, needs.getOrDefault(key, 0) - paid.getOrDefault(key, 0));
        }

        /** Share of the whole stage that an amount of one need represents (every need weighs the same). */
        double weight(String key, int amount) {
            return needs.containsKey(key) ? (double) amount / needs.get(key) / needs.size() : 0;
        }
    }

    boolean availableIn(String town) {
        return fixedTown == null || fixedTown.equalsIgnoreCase(town);
    }

    static List<ObraDefinition> parse(ConfigurationSection root) {
        List<ObraDefinition> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            ConfigurationSection n = s.getConfigurationSection("npc");
            Npc npc = n == null ? null : new Npc(n.getString("role", id), n.getString("name", id),
                    n.getString("profession", "none"), n.getString("at", ""));
            ConfigurationSection l = s.getConfigurationSection("label");
            Label label = l == null ? null : new Label(l.getString("text", ""), l.getString("at", ""),
                    (float) l.getDouble("scale", 1));
            List<Stage> stages = new ArrayList<>();
            for (Map<?, ?> raw : s.getMapList("stages")) {
                stages.add(stage(new MemoryConfiguration().createSection("s", raw), stages.size() + 1));
            }
            Material icon = Material.matchMaterial(s.getString("icon", "BRICKS"));
            out.add(new ObraDefinition(id, s.getString("name", id), s.getString("category", "outros"),
                    s.getInt("ring", 1), icon == null ? Material.BRICKS : icon, s.getString("description", ""),
                    s.getBoolean("sphere"), s.getString("model", id), s.getBoolean("wall"),
                    s.getString("fixed-town"), s.getInt("tolerance", 6), s.getBoolean("steps"),
                    npc, label, stages));
        }
        return out;
    }

    private static Stage stage(ConfigurationSection c, int number) {
        Map<String, Integer> needs = new LinkedHashMap<>();
        ConfigurationSection items = section(c, "items");
        items.getKeys(false).forEach(k -> needs.put(k.toUpperCase(Locale.ROOT), items.getInt(k)));
        needs.put(COINS, c.getInt(COINS));
        needs.put(HUNT, c.getInt(HUNT));
        needs.values().removeIf(v -> v <= 0);
        Map<String, Double> xp = new LinkedHashMap<>();
        ConfigurationSection x = section(c, "skill-xp");
        x.getKeys(false).forEach(k -> xp.put(k, x.getDouble(k)));
        return new Stage(c.getString("name", "Etapa " + number), needs, xp);
    }

    private static ConfigurationSection section(ConfigurationSection parent, String key) {
        ConfigurationSection s = parent.getConfigurationSection(key);
        return s != null ? s : new MemoryConfiguration();
    }
}
