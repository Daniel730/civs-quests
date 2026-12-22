package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A kind of building and what it does for its town, one thing for each level (obras.yml, "categories").
 * {@code one} names a single one of them, as in "uma muralha".
 */
record ObraKind(String id, String name, String one, List<Level> levels) {

    /** {@code role} is known to {@link ObraFolk} or {@link ObraWatch}; {@code title} is what players read. */
    record Level(String role, String title, String gives) {
    }

    /** What the n-th level brings, counted from 1. */
    Level level(int n) {
        return n >= 1 && n <= levels.size() ? levels.get(n - 1) : new Level("", name, "");
    }

    static Map<String, ObraKind> parse(ConfigurationSection root) {
        Map<String, ObraKind> out = new LinkedHashMap<>();
        for (String id : root == null ? Set.<String>of() : root.getKeys(false)) {
            ConfigurationSection s = ObraDefinition.section(root, id);
            List<Level> levels = new ArrayList<>();
            for (Map<?, ?> raw : s.getMapList("levels")) {
                ConfigurationSection l = new MemoryConfiguration().createSection("l", raw);
                levels.add(new Level(l.getString("role", ""), l.getString("title", ""), l.getString("gives", "")));
            }
            out.put(id, new ObraKind(id, s.getString("name", id), s.getString("one", id), levels));
        }
        return out;
    }
}
