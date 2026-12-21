package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Drawing board of a generated building: it faces north, x and z are 0 in the middle and y is 0 right above
 * the ground. Blocks are written as roles ("@wall") that {@link CivsLook} turns into real ones at the end.
 */
final class CivsCanvas {

    private static final List<String> FLOWERS = List.of("poppy", "dandelion", "cornflower", "azure_bluet",
            "oxeye_daisy", "allium", "blue_orchid", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip");

    record Cell(int x, int z) {
        Cell to(int side) {
            return new Cell(x + ObraGrid.STEP[side][0], z + ObraGrid.STEP[side][1]);
        }

        Pos at(int y) {
            return new Pos(x, y, z);
        }
    }

    /** Place for furniture and the side it should look at. */
    record Spot(Pos at, int facing) {
    }

    /** Wall cell where another door fits, seen from outside through {@code side}. */
    record Opening(Cell at, int side) {
    }

    final CivsSpec spec;
    final CivsStyle style;
    final CivsLook look;
    final Random random;
    final int r;
    final ObraGrid grid = new ObraGrid();
    final Set<Pos> keep = new HashSet<>();            // ways in, stairs and what must stay free
    final List<Spot> spots = new ArrayList<>();       // best first
    final List<Opening> doorways = new ArrayList<>();
    final List<Pos> panes = new ArrayList<>();        // wall blocks that may turn into glass
    final List<Pos> walls = new ArrayList<>();        // every wall block, from the ground up
    int centerY;                                      // height of the block that marks the region

    CivsCanvas(CivsSpec spec, CivsStyle style, CivsLook look, long plan) {
        this.spec = spec;
        this.style = style;
        this.look = look;
        this.random = new Random(plan * 7919 + spec.key().hashCode());
        this.r = spec.radius();
        random.nextInt(); // close seeds start alike
    }

    boolean chance(double p) {
        return random.nextDouble() < p;
    }

    int between(int from, int to) {
        return from >= to ? to : from + random.nextInt(to - from + 1);
    }

    @SafeVarargs
    final <T> T pick(T... options) {
        return options[random.nextInt(options.length)];
    }

    String flower() {
        return FLOWERS.get(random.nextInt(FLOWERS.size()));
    }

    static boolean isFlower(String name) {
        return FLOWERS.contains(name);
    }

    void set(int x, int y, int z, String state) {
        grid.set(x, y, z, state);
    }

    String get(int x, int y, int z) {
        return grid.get(x, y, z);
    }

    boolean in(int x, int z) {
        return Math.max(Math.abs(x), Math.abs(z)) <= r;
    }

    /** Nothing drawn there yet, indoors or outdoors. */
    boolean untouched(int x, int y, int z) {
        return grid.get(x, y, z) == null;
    }

    /** Decoration: only where nothing stands, inside the plot and off the paths. */
    boolean decorate(int x, int y, int z, String state) {
        if (!in(x, z) || !ObraGrid.empty(grid.get(x, y, z)) || keep.contains(new Pos(x, y, z))) {
            return false;
        }
        set(x, y, z, state);
        return true;
    }

    /** Plant on its own piece of earth. */
    void plant(int x, int z, String state) {
        if (in(x, z) && untouched(x, 0, z) && !keep.contains(new Pos(x, 0, z)) && untouched(x, -1, z)) {
            set(x, -1, z, "grass_block");
            set(x, 0, z, state);
        }
    }

    void clear(int x, int y, int z) {
        if (grid.get(x, y, z) != null) {
            grid.set(x, y, z, ObraGrid.AIR);
        }
    }

    void keep(int x, int y, int z) {
        keep.add(new Pos(x, y, z));
    }

    /** Inside the box where Civs looks for blocks. */
    boolean counted(int x, int y, int z) {
        return in(x, z) && Math.abs(y - centerY) <= spec.radiusY();
    }

    int highest() {
        return centerY + spec.radiusY();
    }

    /** Free for something Civs asks for. */
    boolean usable(Pos p) {
        return counted(p.x(), p.y(), p.z()) && !keep.contains(p)
                && !(p.x() == 0 && p.z() == 0 && p.y() == centerY) && ObraGrid.empty(grid.get(p.x(), p.y(), p.z()));
    }

    static String side(int d) {
        return ObraGrid.SIDES[Math.floorMod(d, 4)];
    }
}
