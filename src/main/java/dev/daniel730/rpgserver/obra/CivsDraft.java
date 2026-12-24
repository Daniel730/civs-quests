package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.hook.CivsHook.Blueprint;
import dev.daniel730.rpgserver.hook.CivsHook.Building;
import dev.daniel730.rpgserver.obra.CivsArchitect.Design;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/** What a player is choosing for one Civs building or little building, and the drawing that comes out of it. */
final class CivsDraft {

    private static final int TRIES = 40;

    final Blueprint blueprint;
    final CivsSpec spec;
    /** Set for the little buildings of a town, which are none of Civs' business. */
    final ObraSmall small;
    final String town;
    /** Building whose place it takes, or null on free ground. */
    final Building old;
    /** Height right above the ground around the old building. */
    final int ground;
    /** Blocks of the old building, without the one that marks it. */
    final Set<Pos> standing;
    private final Map<String, CivsLook> looks;
    CivsStyle style;
    String look;
    String color;
    private long plan;
    private int step = 1;
    private Design design;
    /** Where it goes, once chosen. */
    Spot spot;
    /** Plots there that wait for buildings of the next type of the town, which this one is not. */
    Map<ObraMasterPlan.Terrace, ObraNeeds.Need> reserved = Map.of();
    /** Optional terraforming with block return before construction. */
    boolean terraform;
    /** Optional automatic path connecting the entrance to nearby buildings/roads. */
    boolean autoPath;

    CivsDraft(Blueprint blueprint, Map<String, CivsLook> looks) {
        this(blueprint, looks, null, 0, Set.of());
    }

    CivsDraft(ObraSmall small, String town, Map<String, CivsLook> looks) {
        this(small.blueprint(), small.spec(), small, town, looks, null, 0, Set.of());
    }

    CivsDraft(Blueprint blueprint, Map<String, CivsLook> looks, Building old, int ground, Set<Pos> standing) {
        this(blueprint, spec(blueprint), null, null, looks, old, ground, standing);
    }

    private CivsDraft(Blueprint blueprint, CivsSpec spec, ObraSmall small, String town, Map<String, CivsLook> looks,
                      Building old, int ground, Set<Pos> standing) {
        this.blueprint = blueprint;
        this.spec = spec;
        this.small = small;
        this.town = town;
        this.looks = looks;
        this.old = old;
        this.ground = ground;
        this.standing = standing;
    }

    private static CivsSpec spec(Blueprint b) {
        List<CivsSpec.Need> needs = new ArrayList<>();
        b.needs().forEach(n -> needs.add(new CivsSpec.Need(n.getKey().stream().map(CivsDraft::name)
                .collect(Collectors.toSet()), n.getValue())));
        return new CivsSpec(b.key(), name(b.icon()), b.radius(), b.radiusY(), needs);
    }

    private static String name(Material m) {
        return m.name().toLowerCase(Locale.ROOT);
    }

    /** Same building with another look, so there is nothing to register. */
    boolean reform() {
        return old != null && old.key().equals(blueprint.key());
    }

    void surprise(Random random) {
        choose(CivsStyle.values()[random.nextInt(CivsStyle.values().length)],
                List.copyOf(looks.keySet()).get(random.nextInt(looks.size())),
                CivsLook.COLORS.get(random.nextInt(CivsLook.COLORS.size())));
        plan = random.nextInt(1000);
    }

    void choose(CivsStyle style, String look, String color) {
        this.style = style;
        this.look = look;
        this.color = color;
        design = null;
    }

    /** Next or previous plan of the same style. */
    void turnPage(int by) {
        design();
        plan += by;
        step = by;
        design = null;
    }

    long plan() {
        design();
        return plan;
    }

    CivsLook palette() {
        return looks.get(look).withColor(color);
    }

    /** Drawing of the current choice, skipping the plans that do not suit the building or its place. */
    Design design() {
        if (design == null) {
            long best = plan;
            for (int i = 0; i < TRIES; i++) {
                Design d = CivsArchitect.draw(spec, style, palette(), plan + (long) i * step);
                if (design == null || misfit(d) < misfit(design)) {
                    design = d;
                    best = plan + (long) i * step;
                }
                if (misfit(design) == 0) {
                    break;
                }
            }
            plan = best;
        }
        return design;
    }

    /** Things Civs would miss, and how far the marking block is from the one of the old building. */
    private int misfit(Design d) {
        return d.missing().size() * 100 + (old == null ? 0 : Math.abs(old.at().getBlockY() - ground - d.centerY()));
    }

    ObraShape shape() {
        return CivsArchitect.shape(design(), spec);
    }

    /** The only place it can stand on when it takes over from another building. */
    Spot place() {
        return old == null ? null : new Spot(old.at().getBlockX(), old.at().getBlockY() - design().centerY(),
                old.at().getBlockZ(), 0);
    }

    /** Ground it covers when it stands there. */
    Rect box(Spot at) {
        return new Rect(at.x(), at.z(), at.x(), at.z()).grow(spec.radius());
    }

    /** Block that marks the building in Civs. */
    Location mark(World world, Spot at) {
        return new Location(world, at.x(), at.y() + design().centerY(), at.z());
    }

    int blocks() {
        List<String> palette = design().model().palette();
        return (int) design().model().stages().get(0).stream()
                .filter(e -> !palette.get(e.state()).equals("minecraft:air")).count();
    }

    int side() {
        return spec.radius() * 2 + 1;
    }
}
