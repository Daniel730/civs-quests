package dev.daniel730.rpgserver.obra;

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

/** One search for a way that somebody of the town can walk there and back. Done in parts, a few cells per tick. */
final class LifePath {

    /** Height of what nobody can stand on or go through. */
    static final double WALL = 9;
    private static final double CLIMB = 1.05;
    /** Thicker than this in the feet's own block, and the head needs the block above it too. */
    private static final double THIN = 0.2;
    private static final int LOOK = 3;
    private static final int[][] WAYS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    interface Ground {
        /** How high the solid part of this block is: 0 for air and doors, 0.5 for a slab, {@link #WALL} for danger. */
        double height(int x, int y, int z);

        /** Extra cost of walking here, for crops and the like. */
        default double toll(int x, int y, int z) {
            return 0;
        }
    }

    record Cell(int x, int y, int z) {
        double far(Cell other) {
            int dx = Math.abs(x - other.x);
            int dz = Math.abs(z - other.z);
            return Math.max(dx, dz) + 0.41 * Math.min(dx, dz) + 0.5 * Math.abs(y - other.y);
        }
    }

    private record Step(Cell cell, double rank) {
    }

    private final Ground ground;
    private final Cell start;
    private final Cell goal;
    private final double near;
    private final int most;
    private final double eager;
    private final PriorityQueue<Step> open = new PriorityQueue<>(Comparator.comparingDouble(Step::rank));
    private final Map<Cell, Cell> cameFrom = new HashMap<>();
    private final Map<Cell, Double> costs = new HashMap<>();
    private final Set<Cell> closed = new HashSet<>();
    private int seen;
    private List<Vector> route;

    LifePath(Ground ground, Vector from, Vector to, double near, int most) {
        this(ground, from, to, near, most, 1);
    }

    /**
     * {@code near}: how close to the goal is good enough; {@code most}: cells to try before giving up;
     * {@code eager}: 1 finds the shortest way, more tries fewer cells and may go a bit round.
     */
    LifePath(Ground ground, Vector from, Vector to, double near, int most, double eager) {
        this.eager = eager;
        this.ground = ground;
        this.near = near;
        this.most = most;
        this.start = standing(from);
        this.goal = beside(to);
        if (start == null || goal == null) {
            route = List.of();
            return;
        }
        open.add(new Step(start, 0));
        costs.put(start, 0.0);
    }

    /** Points at foot height, one for each block; empty when there is no way, null while still looking. */
    List<Vector> search(int cells) {
        for (int i = 0; i < cells && route == null; i++) {
            Step next = open.poll();
            if (next != null && !closed.add(next.cell)) {
                continue; // a shorter way to it was tried first
            }
            if (next == null || seen++ >= most) {
                route = List.of();
            } else if (next.cell.far(goal) <= near) {
                route = back(next.cell);
            } else {
                spread(next.cell);
            }
        }
        return route;
    }

    private void spread(Cell at) {
        double cost = costs.get(at);
        for (int[] way : WAYS) {
            Cell to = step(at, way[0], way[1]);
            if (to == null || closed.contains(to)) {
                continue;
            }
            double total = cost + at.far(to) + ground.toll(to.x, to.y, to.z);
            if (total < costs.getOrDefault(to, Double.MAX_VALUE)) {
                costs.put(to, total);
                cameFrom.put(to, at);
                open.add(new Step(to, total + eager * to.far(goal)));
            }
        }
    }

    private Cell step(Cell at, int dx, int dz) {
        double feet = feet(at.x, at.y, at.z);
        if (dx != 0 && dz != 0) { // no cutting corners, and no climbing across them
            double side = feet(at.x + dx, at.y, at.z);
            double other = feet(at.x, at.y, at.z + dz);
            double end = feet(at.x + dx, at.y, at.z + dz);
            return Double.isNaN(side) || Double.isNaN(other) || Double.isNaN(end) || Math.abs(end - feet) > 0.6 ? null
                    : new Cell(at.x + dx, at.y, at.z + dz);
        }
        for (int dy = 1; dy >= -1; dy--) {
            double there = feet(at.x + dx, at.y + dy, at.z + dz);
            if (!Double.isNaN(there) && Math.abs(there - feet) <= CLIMB
                    && (dy <= 0 || ground.height(at.x, at.y + 2, at.z) == 0)
                    && (dy >= 0 || ground.height(at.x + dx, at.y + 1, at.z + dz) == 0)) {
                return new Cell(at.x + dx, at.y + dy, at.z + dz);
            }
        }
        return null;
    }

    /** Height of the feet of who stands in this block, or NaN when nobody can. */
    private double feet(int x, int y, int z) {
        double own = ground.height(x, y, z);
        if (own > 0.55 || ground.height(x, y + 1, z) != 0 || own > THIN && ground.height(x, y + 2, z) != 0) {
            return Double.NaN;
        }
        if (own > 0) {
            return y + own;
        }
        double below = ground.height(x, y - 1, z);
        return below > 0.55 && below <= 1 ? y - 1 + below : Double.NaN;
    }

    /** The goal, or the closest ground around it when somebody may stop before getting there. */
    private Cell beside(Vector to) {
        Cell best = standing(to);
        for (int far = 1; best == null && far <= near; far++) {
            for (int[] way : WAYS) {
                Cell one = standing(to.clone().add(new Vector(way[0] * far, 0, way[1] * far)));
                best = best == null ? one : best;
            }
        }
        return best;
    }

    private Cell standing(Vector at) {
        int y = (int) Math.floor(at.getY() + 0.01);
        for (int off = 0; off <= LOOK; off++) {
            for (int sign = -1; sign <= 1; sign += 2) {
                if (!Double.isNaN(feet(at.getBlockX(), y + off * sign, at.getBlockZ()))) {
                    return new Cell(at.getBlockX(), y + off * sign, at.getBlockZ());
                }
            }
        }
        return null;
    }

    private List<Vector> back(Cell end) {
        List<Vector> out = new ArrayList<>();
        for (Cell at = end; at != null; at = cameFrom.get(at)) {
            out.add(new Vector(at.x + 0.5, feet(at.x, at.y, at.z), at.z + 0.5));
        }
        Collections.reverse(out);
        return out;
    }
}
