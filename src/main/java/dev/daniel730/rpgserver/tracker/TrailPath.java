package dev.daniel730.rpgserver.tracker;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * One search for the way to a place, over ground that can be walked from where it starts. It is done in
 * parts, a few cells per tick. Heights are never taken from the surface, so it works the same in caves.
 */
final class TrailPath {

    /** How far one search goes. A slope or a wall this long can be gone around. */
    static final double REACH = 64;

    private static final double SAMPLE = 0.5;
    /** Falls: one that does not hurt, and one that hurts a little, for when there is no other way out. */
    static final int SAFE_DROP = 3;
    static final int LAST_RESORT_DROP = 7;

    private static final int LOOK_UP = 2;
    private static final int LOOK_DOWN = 6;
    private static final int MAX_CELLS = 20_000;
    /** Cells ahead that are tried for a straight line. */
    private static final int STRAIGHTEN = 16;
    /** The target itself may be solid or walled in by its own blocks. */
    private static final double BESIDE = 2.5;
    /** Where the body still touches ground when its middle is already over the edge of a block. */
    private static final double[] BODY = {0, 0.3, -0.3, 1, -1};
    /** Above 1 the search prefers going ahead over comparing equal ways. */
    private static final double HASTE = 1.5;
    /** Steps worth walking to stay off the edge of a hole, where one that runs falls in. */
    private static final double EDGE = 3;

    /** The blocks of the world, as somebody walking sees them. */
    interface Ground {
        /** There is room for a body here. */
        boolean open(int x, int y, int z);

        /** One can stand on top of this block. */
        boolean floor(int x, int y, int z);

        /** Whether these blocks can be read at all. */
        default boolean loaded(int x, int z) {
            return true;
        }
    }

    private record Cell(int x, int y, int z) {
        Vector middle() {
            return new Vector(x + 0.5, y, z + 0.5);
        }
    }

    private record Step(Cell cell, double cost, double rank) { }

    private final Ground ground;
    private final Vector from;
    private final Vector to;
    private final int drop;
    private final PriorityQueue<Step> open = new PriorityQueue<>(Comparator.comparingDouble(Step::rank));
    private final Map<Cell, Cell> cameFrom = new HashMap<>();
    private final Map<Cell, Double> costs = new HashMap<>();
    private final Map<Cell, Boolean> edges = new HashMap<>();
    /** Cells after a drop too high to climb back. They may be in a pit or a cave with no other way out. */
    private final Set<Cell> noReturn = new HashSet<>();
    private final Cell start;
    private Cell best;
    /** The first place far enough ahead, but after a drop: only for when there is no other. */
    private Cell leap;
    private int seen;
    private List<Vector> route;

    TrailPath(Ground ground, Vector from, Vector to, int drop) {
        this.ground = ground;
        this.from = from;
        this.to = to;
        this.drop = drop;
        this.start = standing();
        this.best = start;
        if (start == null) {
            route = List.of();
            return;
        }
        route = walk(start, from, ahead());
        open.add(new Step(start, 0, 0));
        costs.put(start, 0.0);
    }

    Vector from() {
        return from;
    }

    /**
     * The way found, as points at foot height every half block, or null when it needs more cells than
     * these. Empty when there is no ground close to the feet.
     */
    List<Vector> search(int cells) {
        for (int i = 0; i < cells && route == null; i++) {
            if (open.isEmpty() || seen++ >= MAX_CELLS) {
                best = leap != null ? leap : best;
                route = around();
            } else if (visit(open.poll())) {
                route = around();
            }
        }
        return route;
    }

    static boolean beside(Vector at, Vector to) {
        double flat = Math.hypot(at.getX() - to.getX(), at.getZ() - to.getZ());
        return (Double.isNaN(to.getY()) ? flat : Math.hypot(flat, at.getY() - to.getY())) <= BESIDE;
    }

    private Cell standing() {
        for (double dx : BODY) {
            for (double dz : BODY) {
                Cell cell = standing((int) Math.floor(from.getX() + dx), from.getBlockY(),
                        (int) Math.floor(from.getZ() + dz), dx == 0 && dz == 0 ? LOOK_DOWN : 1);
                if (cell != null) {
                    return cell;
                }
            }
        }
        return null;
    }

    private Cell standing(int x, int y, int z, int down) {
        for (int off = 0; off <= Math.max(down, LOOK_UP); off++) {
            if (off <= down && stands(x, y - off, z)) {
                return new Cell(x, y - off, z);
            }
            if (off <= LOOK_UP && stands(x, y + off, z)) {
                return new Cell(x, y + off, z);
            }
        }
        return null;
    }

    private boolean fits(int x, int y, int z) {
        return ground.open(x, y, z) && ground.open(x, y + 1, z);
    }

    private boolean stands(int x, int y, int z) {
        return fits(x, y, z) && ground.floor(x, y - 1, z);
    }

    /** The cell reached by walking one block that way: level, one up or a few down. Null when blocked. */
    private Cell step(Cell at, int dx, int dz) {
        if (dx != 0 && dz != 0 && !(fits(at.x + dx, at.y, at.z) && fits(at.x, at.y, at.z + dz))) {
            return null; // would cut a corner
        }
        int x = at.x + dx;
        int z = at.z + dz;
        if (!fits(x, at.y, z)) {
            return ground.open(at.x, at.y + 2, at.z) && stands(x, at.y + 1, z) ? new Cell(x, at.y + 1, z) : null;
        }
        for (int y = at.y; y >= at.y - drop && ground.open(x, y, z); y--) {
            if (ground.floor(x, y - 1, z)) {
                return new Cell(x, y, z);
            }
        }
        return null;
    }

    /** One more step may be a fall that hurts. */
    private boolean edge(Cell at) {
        return edges.computeIfAbsent(at,
                cell -> drops(cell, 1, 0) || drops(cell, -1, 0) || drops(cell, 0, 1) || drops(cell, 0, -1));
    }

    private boolean drops(Cell at, int dx, int dz) {
        return fits(at.x + dx, at.y, at.z + dz) && step(at, dx, dz) == null;
    }

    /** The target, or the point in its direction where the search ends. */
    private Vector ahead() {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double far = Math.hypot(dx, dz);
        double part = far <= REACH ? 1 : REACH / far;
        return new Vector(from.getX() + dx * part, 0, from.getZ() + dz * part);
    }

    /** Straight from a point of this cell to the other point, or null if something is in the way or too close to an edge. */
    private List<Vector> walk(Cell start, Vector a, Vector b) {
        double dx = b.getX() - a.getX();
        double dz = b.getZ() - a.getZ();
        int samples = (int) Math.ceil(Math.hypot(dx, dz) / SAMPLE);
        List<Vector> out = new ArrayList<>();
        out.add(new Vector(a.getX(), start.y, a.getZ()));
        Cell at = start;
        for (int i = 1; i <= samples; i++) {
            Vector next = new Vector(a.getX() + dx * i / samples, 0, a.getZ() + dz * i / samples);
            int x = next.getBlockX();
            int z = next.getBlockZ();
            if (x != at.x || z != at.z) {
                at = step(at, x - at.x, z - at.z);
                if (at == null || edge(at)) {
                    return null;
                }
            }
            out.add(next.setY(at.y));
        }
        return out;
    }

    /** Goes around what is in the way, ending where it gets closest to the target. */
    private List<Vector> around() {
        List<Cell> cells = new ArrayList<>();
        for (Cell at = best; at != null; at = cameFrom.get(at)) {
            cells.add(at);
        }
        Collections.reverse(cells);
        List<Vector> out = new ArrayList<>();
        out.add(new Vector(from.getX(), start.y, from.getZ()));
        int i = 0;
        while (i < cells.size() - 1) {
            int next = i + 1;
            List<Vector> straight = List.of(cells.get(next).middle());
            for (int j = Math.min(cells.size() - 1, i + STRAIGHTEN); j > i + 1; j--) {
                List<Vector> way = walk(cells.get(i), cells.get(i).middle(), cells.get(j).middle());
                if (way != null && way.getLast().getY() == cells.get(j).y) {
                    next = j;
                    straight = way;
                    break;
                }
            }
            out.addAll(straight);
            i = next;
        }
        return out;
    }

    /** Looks at the cells next to this one. True when the search can end here. */
    private boolean visit(Step now) {
        Cell cell = now.cell;
        if (now.cost > costs.get(cell)) {
            return false;
        }
        if (left(cell) < left(best) && !noReturn.contains(cell)) {
            best = cell;
        }
        if (beside(cell.middle(), to)) {
            best = cell;
            return true;
        }
        boolean closer = left(cell) < left(start);
        if (closer && Math.hypot(cell.x - start.x, cell.z - start.z) >= REACH) {
            return end(cell);
        }
        double edge = edge(cell) ? EDGE : 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                if (closer && !ground.loaded(cell.x + dx, cell.z + dz)) {
                    return end(cell); // the rest is found when the player gets closer
                }
                Cell next = step(cell, dx, dz);
                double cost = now.cost + Math.hypot(dx, dz) + edge;
                if (next != null && cost < costs.getOrDefault(next, Double.MAX_VALUE)) {
                    costs.put(next, cost);
                    cameFrom.put(next, cell);
                    if (cell.y - next.y > 1 || noReturn.contains(cell)) {
                        noReturn.add(next);
                    } else {
                        noReturn.remove(next);
                    }
                    open.add(new Step(next, cost, cost + HASTE * left(next)));
                }
            }
        }
        return false;
    }

    private boolean end(Cell cell) {
        if (noReturn.contains(cell)) {
            leap = leap == null ? cell : leap;
            return false;
        }
        best = cell;
        return true;
    }

    /** Height counts in full, or caves that pass under the target would look like the best way. */
    private double left(Cell cell) {
        double flat = Math.hypot(cell.x + 0.5 - to.getX(), cell.z + 0.5 - to.getZ());
        return Double.isNaN(to.getY()) ? flat : flat + Math.abs(cell.y - to.getY());
    }
}
