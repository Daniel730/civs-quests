package dev.daniel730.rpgserver.tracker;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * The first blocks of the way to a place, over ground that can be walked from where the player stands.
 * Heights are never taken from the surface, so it works the same in caves and ravines.
 */
final class TrailPath {

    /** Blocks between two points, and how far ahead they go. */
    static final double SPACING = 1.5;
    static final double LENGTH = 24;

    private static final double SAMPLE = 0.5;
    private static final int MAX_DROP = 3;
    private static final int LOOK_UP = 2;
    private static final int LOOK_DOWN = 6;
    /** Enough to leave a cave room, few enough to search for every player on the main thread. */
    private static final int MAX_CELLS = 800;
    /** Above 1 the search prefers going ahead over comparing equal ways. */
    private static final double HASTE = 1.5;

    /** The blocks of the world, as somebody walking sees them. */
    interface Ground {
        /** There is room for a body here. */
        boolean open(int x, int y, int z);

        /** One can stand on top of this block. */
        boolean floor(int x, int y, int z);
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
    private final double length;

    private TrailPath(Ground ground, Vector from, Vector to, double length) {
        this.ground = ground;
        this.from = from;
        this.to = to;
        this.length = length;
    }

    /** Points at foot height, nearest first. Empty when there is no ground close to the feet. */
    static List<Vector> trail(Ground ground, Vector from, Vector to, double length, double spacing) {
        return new TrailPath(ground, from, to, length).points(spacing);
    }

    private List<Vector> points(double spacing) {
        Cell start = standing();
        if (start == null) {
            return List.of();
        }
        List<Vector> way = walk(start, from, ahead());
        return spread(way != null ? way : around(start), spacing);
    }

    private Cell standing() {
        int x = from.getBlockX();
        int y = from.getBlockY();
        int z = from.getBlockZ();
        for (int off = 0; off <= LOOK_DOWN; off++) {
            if (stands(x, y - off, z)) {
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
        for (int y = at.y; y >= at.y - MAX_DROP && ground.open(x, y, z); y--) {
            if (ground.floor(x, y - 1, z)) {
                return new Cell(x, y, z);
            }
        }
        return null;
    }

    /** The target, or the point in its direction where the trail ends. */
    private Vector ahead() {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double far = Math.hypot(dx, dz);
        double part = far <= length ? 1 : length / far;
        return new Vector(from.getX() + dx * part, 0, from.getZ() + dz * part);
    }

    /** Straight from a point of this cell to the other point, or null if something is in the way. */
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
                if (at == null) {
                    return null;
                }
            }
            out.add(next.setY(at.y));
        }
        return out;
    }

    /** Goes around what is in the way, ending where it gets closest to the target. */
    private List<Vector> around(Cell start) {
        List<Cell> cells = search(start);
        List<Vector> out = new ArrayList<>();
        out.add(new Vector(from.getX(), start.y, from.getZ()));
        int i = 0;
        while (i < cells.size() - 1) {
            int next = i + 1;
            List<Vector> straight = List.of(cells.get(next).middle());
            for (int j = cells.size() - 1; j > i + 1; j--) {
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

    private List<Cell> search(Cell start) {
        PriorityQueue<Step> open = new PriorityQueue<>(Comparator.comparingDouble(Step::rank));
        Map<Cell, Cell> cameFrom = new HashMap<>();
        Map<Cell, Double> costs = new HashMap<>();
        open.add(new Step(start, 0, 0));
        costs.put(start, 0.0);
        Cell best = start;
        for (int seen = 0; seen < MAX_CELLS && !open.isEmpty(); seen++) {
            Step now = open.poll();
            Cell cell = now.cell;
            if (now.cost > costs.get(cell)) {
                continue;
            }
            if (left(cell) < left(best)) {
                best = cell;
            }
            if (left(cell) < 1 || Math.hypot(cell.x - start.x, cell.z - start.z) >= length) {
                best = cell;
                break;
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Cell next = dx == 0 && dz == 0 ? null : step(cell, dx, dz);
                    double cost = now.cost + Math.hypot(dx, dz);
                    if (next != null && cost < costs.getOrDefault(next, Double.MAX_VALUE)) {
                        costs.put(next, cost);
                        cameFrom.put(next, cell);
                        open.add(new Step(next, cost, cost + HASTE * left(next)));
                    }
                }
            }
        }
        List<Cell> path = new ArrayList<>();
        for (Cell at = best; at != null; at = cameFrom.get(at)) {
            path.add(at);
        }
        Collections.reverse(path);
        return path;
    }

    private double left(Cell cell) {
        double flat = Math.hypot(cell.x + 0.5 - to.getX(), cell.z + 0.5 - to.getZ());
        return Double.isNaN(to.getY()) ? flat : Math.hypot(flat, cell.y - to.getY());
    }

    /** Even points along the way, without the one under the player's feet. */
    private List<Vector> spread(List<Vector> way, double spacing) {
        List<Vector> out = new ArrayList<>();
        double walked = 0;
        double next = spacing;
        for (int i = 1; i < way.size(); i++) {
            Vector a = way.get(i - 1);
            Vector b = way.get(i);
            double part = Math.hypot(b.getX() - a.getX(), b.getZ() - a.getZ());
            while (part > 0 && next <= walked + part + 1e-6 && next <= length + 1e-6) {
                double t = Math.min(1, (next - walked) / part);
                Vector at = new Vector(a.getX() + (b.getX() - a.getX()) * t, b.getY(),
                        a.getZ() + (b.getZ() - a.getZ()) * t);
                if (at.getBlockX() == a.getBlockX() && at.getBlockZ() == a.getBlockZ()) {
                    at.setY(a.getY());
                }
                out.add(at);
                next += spacing;
            }
            walked += part;
        }
        return out;
    }
}
