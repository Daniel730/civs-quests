package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Raises buildings in the villages of the seed with the drawings players use, on free ground only. */
public final class WildHouses {

    private static final int UNEVEN = 5;
    private static final int ROAD = 48;

    /** In the order a village raises them. {@code key} gives the shape. */
    enum Kind {
        HOME("house", 5, 6, "red_bed", Map.of("_bed", 2, "crafting_table", 1, "chest", 1)),
        FORGE("smithy", 4, 5, "smithing_table", Map.of("blast_furnace", 1, "grindstone", 1, "_bed", 1)),
        FAMILY("house", 6, 7, "red_bed", Map.of("_bed", 3, "barrel", 1, "loom", 1)),
        MILL("mill", 5, 8, "composter", Map.of("barrel", 2, "_bed", 1)),
        LIBRARY("house", 5, 7, "lectern", Map.of("bookshelf", 6, "cartography_table", 1, "_bed", 1)),
        TOWER("bell_tower", 3, 10, "fletching_table", Map.of("barrel", 1)),
        INN("house", 6, 7, "smoker", Map.of("_bed", 4, "barrel", 3)),
        CHAPEL("church", 7, 10, "brewing_stand", Map.of("_bed", 1)),
        HALL("town_hall", 7, 11, "cartography_table", Map.of("bookshelf", 4, "lectern", 1));

        final CivsSpec spec;

        Kind(String key, int radius, int height, String mark, Map<String, Integer> holds) {
            List<CivsSpec.Need> needs = new java.util.ArrayList<>();
            needs.add(new CivsSpec.Need(named("_door"), 1));
            needs.add(new CivsSpec.Need(Set.of("lantern", "torch", "wall_torch"), 2));
            holds.forEach((name, amount) -> needs.add(new CivsSpec.Need(
                    name.startsWith("_") ? named(name) : Set.of(name), amount)));
            spec = new CivsSpec(key, mark, radius, height, List.copyOf(needs));
        }

        static Kind of(int index) {
            return values()[Math.floorMod(index, values().length)];
        }

        private static Set<String> named(String end) {
            return Arrays.stream(Material.values()).filter(m -> !m.isLegacy())
                    .map(m -> m.name().toLowerCase(Locale.ROOT)).filter(n -> n.endsWith(end))
                    .collect(Collectors.toSet());
        }
    }

    /** Which house to raise ({@code index}) and how; {@code id} names the copy of the ground under it. */
    public record Order(String id, int index, String style, String look, String color, long plan) {
    }

    /** Where the house ended up: its front, and the ground it takes as {minX, minZ, maxX, maxZ}. */
    public record Raised(Location front, int[] ground) {
    }

    private final RpgServerPlugin plugin;
    private final ObraBuilder builder;

    public WildHouses(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.builder = new ObraBuilder(plugin);
    }

    /** Calls {@code then} on the main thread when the house stands, or with null when there is no room for it. */
    public void raise(Order order, Location middle, int radius, List<int[]> keep, int perTick,
                      Consumer<Raised> then) {
        World world = middle.getWorld();
        CivsHook civs = plugin.getCivsHook();
        CivsArchitect.Design design = civs == null ? null : design(order, plugin.getCivsDesigner().looks());
        if (design == null) {
            then.accept(null);
            return;
        }
        CivsLook look = look(order, plugin.getCivsDesigner().looks());
        ObraShape shape = CivsArchitect.shape(design, Kind.of(order.index()).spec);
        ObraTerrain.scan(plugin, world, middle.getBlockX(), middle.getBlockZ(), radius, terrain -> {
            if (terrain == null) {
                then.accept(null);
                return;
            }
            keep.forEach(r -> terrain.take(r[0], r[1], r[2], r[3]));
            civs.regionRects(world).forEach(r -> terrain.take(r[0], r[1], r[2], r[3]));
            List<ObraShape.Spot> spots = shape.suggest(terrain, middle.getBlockX(), middle.getBlockZ(), radius, 0,
                    UNEVEN, 1);
            if (spots.isEmpty()) {
                then.accept(null);
                return;
            }
            ObraShape.Spot at = spots.get(0);
            ObraShape.Rect r = shape.rect(at);
            ObraPather.Point door = ObraPather.entrance(at.x(), at.z(), Kind.of(order.index()).spec.radius(),
                    at.turns());
            Location front = new Location(world, door.x() + 0.5, terrain.surface(door.x(), door.z()) + 1,
                    door.z() + 0.5);
            ObraModel model = shape.settled(at, s -> s, terrain, 1, look.block("@base"));
            String site = "semente-" + order.id() + "-" + order.index();
            Raised raised = new Raised(front, new int[]{r.minX(), r.minZ(), r.maxX(), r.maxZ()});
            builder.build(site, model, 0, world, perTick, front, () -> {
                then.accept(raised);
                road(site + "-rua", door, middle, ObraPather.Style.forStyle(style(order.style())), perTick);
            });
        });
    }

    /** From the door to the closest street of the village, or as far as its middle. */
    private void road(String id, ObraPather.Point door, Location middle, ObraPather.Style style, int perTick) {
        World world = middle.getWorld();
        ObraTerrain.scan(plugin, world, door.x(), door.z(), ROAD, terrain -> {
            if (terrain == null) {
                return;
            }
            List<ObraPather.Point> path = ObraPather.findPath(terrain, door,
                    List.of(new ObraPather.Point(middle.getBlockX(), middle.getBlockZ())), ROAD);
            if (!path.isEmpty()) {
                builder.buildPath(id, ObraPather.pave(path, terrain, style, 1), world, perTick, null, builder::free,
                        changed -> { });
            }
        });
    }

    static CivsArchitect.Design design(Order order, Map<String, CivsLook> looks) {
        return looks.isEmpty() ? null : CivsArchitect.draw(Kind.of(order.index()).spec, style(order.style()),
                look(order, looks), order.plan());
    }

    private static CivsLook look(Order order, Map<String, CivsLook> looks) {
        return looks.getOrDefault(order.look(), looks.values().iterator().next()).withColor(order.color());
    }

    private static CivsStyle style(String name) {
        try {
            return CivsStyle.valueOf(name);
        } catch (IllegalArgumentException e) {
            return CivsStyle.MEDIEVAL;
        }
    }

    public static List<String> colors() {
        return CivsLook.COLORS;
    }
}
