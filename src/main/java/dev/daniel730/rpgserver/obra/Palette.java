package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Swaps the blocks of a model by name: "stone_brick_(stairs|slab)" to "sandstone_$1". First match wins. */
record Palette(String id, String name, Material icon, Map<Pattern, String> rules) {

    static final String DEFAULT = "cinza";

    static Map<String, Palette> parse(ConfigurationSection root) {
        Map<String, Palette> out = new LinkedHashMap<>();
        if (root != null) {
            for (String id : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(id);
                Map<Pattern, String> rules = new LinkedHashMap<>();
                s.getMapList("blocks").forEach(m -> m.forEach((k, v) ->
                        rules.put(Pattern.compile(String.valueOf(k)), String.valueOf(v))));
                Material icon = Material.matchMaterial(s.getString("icon", "STONE_BRICKS"));
                out.put(id, new Palette(id, s.getString("name", id), icon == null ? Material.STONE_BRICKS : icon,
                        rules));
            }
        }
        out.putIfAbsent(DEFAULT, new Palette(DEFAULT, "Pedra cinza", Material.STONE_BRICKS, Map.of()));
        return out;
    }

    /** {@code state} is a block state such as "minecraft:oak_stairs[facing=east]". */
    String apply(String state) {
        int bracket = state.indexOf('[');
        String name = (bracket < 0 ? state : state.substring(0, bracket)).replace("minecraft:", "");
        for (Map.Entry<Pattern, String> rule : rules.entrySet()) {
            Matcher m = rule.getKey().matcher(name);
            if (m.matches()) {
                return "minecraft:" + m.replaceFirst(rule.getValue()) + (bracket < 0 ? "" : state.substring(bracket));
            }
        }
        return state;
    }
}
