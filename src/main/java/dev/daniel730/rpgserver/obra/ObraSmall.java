package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.hook.CivsHook.Blueprint;
import dev.daniel730.rpgserver.obra.ObraDefinition.Npc;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A little building of a town (obras.yml, "small"): one drawing in any style, one price and no levels. It uses the
 * same designer as the Civs buildings, but Civs knows nothing about it.
 *
 * @param role   what its {@code people} do there, or empty; each building gets one of them
 * @param calm   blocks around it where monsters do not appear
 * @param heals  blocks around it where players recover faster
 * @param counts whether it helps to open the next ring
 */
record ObraSmall(String id, String name, Material icon, String about, int radius, String role, String title,
                 List<Npc> people, int calm, int heals, int max, boolean counts, int coins,
                 List<Map.Entry<Set<Material>, Integer>> price, CivsSpec spec) {

    /** Starts the type of its jobs, so that they are not taken for Civs buildings. */
    static final String MARK = "@";

    String type() {
        return MARK + id;
    }

    int side() {
        return radius * 2 + 1;
    }

    static boolean is(String type) {
        return type.startsWith(MARK);
    }

    /** The designer's view of it; nothing in it comes from Civs. */
    Blueprint blueprint() {
        return new Blueprint(type(), name, icon, radius, spec.radiusY(), price, Set.of(), List.of(), false);
    }

    static Map<String, ObraSmall> parse(ConfigurationSection root) {
        Map<String, ObraSmall> out = new LinkedHashMap<>();
        for (String id : root == null ? Set.<String>of() : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            List<Map.Entry<Set<Material>, Integer>> price = new ArrayList<>();
            ConfigurationSection items = ObraDefinition.section(s, "items");
            items.getKeys(false).forEach(k -> price.add(Map.entry(Arrays.stream(Material.values())
                    .filter(m -> !m.isLegacy() && m.isItem() && ObraItems.matches(k.toUpperCase(Locale.ROOT), m))
                    .collect(Collectors.toCollection(LinkedHashSet::new)), items.getInt(k))));
            List<Npc> people = s.getMapList("people").stream()
                    .map(raw -> Npc.parse(new MemoryConfiguration().createSection("p", raw))).toList();
            Material icon = Material.matchMaterial(s.getString("icon", "BRICKS"));
            out.put(id, new ObraSmall(id, s.getString("name", id), icon == null ? Material.BRICKS : icon,
                    s.getString("about", ""), s.getInt("radius", 4), s.getString("role", ""), s.getString("title", ""),
                    people, s.getInt("calm"), s.getInt("heals"), s.getInt("max", 8), s.getBoolean("counts", true),
                    s.getInt("coins"), price, spec(id, s)));
        }
        return out;
    }

    /** Size and furniture; a name such as "_door" stands for every block that ends like it. */
    static CivsSpec spec(String id, ConfigurationSection s) {
        List<CivsSpec.Need> holds = new ArrayList<>();
        ConfigurationSection h = ObraDefinition.section(s, "holds");
        h.getKeys(false).forEach(k -> holds.add(new CivsSpec.Need(!k.startsWith("_") ? Set.of(k)
                : Arrays.stream(Material.values()).filter(m -> !m.isLegacy()).map(m -> m.name().toLowerCase(Locale.ROOT))
                        .filter(n -> n.endsWith(k)).collect(Collectors.toSet()), h.getInt(k))));
        int radius = s.getInt("radius", 4);
        return new CivsSpec(MARK + id, s.getString("mark", "barrel"), radius, s.getInt("height", radius + 2), holds);
    }
}
