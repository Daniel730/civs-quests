package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * One building from the catalogue in obras.yml. Its model faces north with y 0 right above the ground,
 * except {@code fixedTown} ones, which only exist in that town and are already in world coordinates.
 * Walls have no model: they are generated around the town, in their {@code wallStyle}.
 * The first {@code base} stages make the building; each one after them is an upgrade that adds a part to it.
 * {@code arena} is the middle of the floor where tournaments happen, for the buildings that have one.
 */
public record ObraDefinition(String id, String name, String category, int ring, Material icon, String description,
                             boolean sphere, String model, String wallStyle, String fixedTown, int tolerance, int beyond,
                             NavigableMap<Integer, Npc> npcs, Label label, String arena, List<Stage> stages, int base) {

    static final String COINS = "coins";
    static final String HUNT = "hunt";

    /** Who arrives with a level. {@code at} is "x,y,z,yaw" in model coordinates; walls find the place themselves. */
    public record Npc(String name, String profession, String at, String says, Outfit outfit) {
        static Npc parse(ConfigurationSection n) {
            return new Npc(n.getString("name", ""), n.getString("profession", "none"), n.getString("at", ""),
                    n.getString("says", ""), Outfit.parse(n.getConfigurationSection("look")));
        }
    }

    /**
     * Skin (from skins.yml or the game's own) and clothes of somebody with a player's shape:
     * "#rrggbb" is dyed leather, anything else an item.
     */
    public record Outfit(String skin, String head, String body, String legs, String feet, String hand) {
        static Outfit parse(ConfigurationSection c) {
            return c == null ? null : new Outfit(c.getString("skin", "steve"), c.getString("head", ""),
                    c.getString("body", ""), c.getString("legs", ""), c.getString("feet", ""),
                    c.getString("hand", ""));
        }
    }

    /** Text floating on a sign board, of the whole building or of the part a stage added. */
    public record Label(String text, String at, float scale) {
        static Label parse(ConfigurationSection l) {
            return l == null ? null : new Label(l.getString("text", ""), l.getString("at", ""),
                    (float) l.getDouble("scale", 1));
        }
    }

    /** {@code needs} holds item keys (material or group) plus {@link #COINS} and {@link #HUNT}. */
    public record Stage(String name, Map<String, Integer> needs, Map<String, Double> skillXp, Label label) {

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

    boolean wall() {
        return wallStyle != null;
    }

    boolean availableIn(String town) {
        return fixedTown == null || fixedTown.equalsIgnoreCase(town);
    }

    /** 0 until the building stands, then 1 plus its upgrades. */
    int level(int done) {
        return done < base ? 0 : 1 + done - base;
    }

    int levels() {
        return 1 + stages.size() - base;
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
            NavigableMap<Integer, Npc> npcs = new TreeMap<>();
            ConfigurationSection people = section(s, "npcs");
            for (String level : people.getKeys(false)) {
                npcs.put(Integer.parseInt(level), Npc.parse(people.getConfigurationSection(level)));
            }
            List<Stage> stages = new ArrayList<>(stages(s, "stages"));
            int base = stages.size();
            stages.addAll(stages(s, "upgrades"));
            Material icon = Material.matchMaterial(s.getString("icon", "BRICKS"));
            out.add(new ObraDefinition(id, s.getString("name", id), s.getString("category", "outros"),
                    s.getInt("ring", 1), icon == null ? Material.BRICKS : icon, s.getString("description", ""),
                    s.getBoolean("sphere"), s.getString("model", id), s.getString("wall"),
                    s.getString("fixed-town"), s.getInt("tolerance", 6), s.getInt("beyond"),
                    npcs, Label.parse(s.getConfigurationSection("label")), s.getString("arena"), stages, base));
        }
        return out;
    }

    private static List<Stage> stages(ConfigurationSection s, String key) {
        List<Stage> out = new ArrayList<>();
        for (Map<?, ?> raw : s.getMapList(key)) {
            out.add(stage(new MemoryConfiguration().createSection("s", raw), out.size() + 1));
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
        return new Stage(c.getString("name", "Etapa " + number), needs, xp,
                Label.parse(c.getConfigurationSection("label")));
    }

    static ConfigurationSection section(ConfigurationSection parent, String key) {
        ConfigurationSection s = parent.getConfigurationSection(key);
        return s != null ? s : new MemoryConfiguration();
    }
}
