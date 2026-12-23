package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The main streets of a town, drawn before anything gets a place: from every gate to the middle, along the ground as
 * it is, with an open square inside each gate. Buildings then keep off them.
 */
final class ObraAvenues {

    static final int HALF = 2;                 // the street and a free column on each side
    private static final int SQUARE = 5;       // half the width of the square inside a gate
    private static final int DEEP = 7;
    private static final int CLIMB = 3;
    private static final int ALL_ROUND = 5;
    private static final double MOVES = 14;    // going round a building is worth this much for each of its columns

    /** A gate from the inside: where its road reaches the ground of the town and the way into the town. */
    record Gate(Point at, int dx, int dz) {
        Rect square() {
            int x = at.x() + dx * DEEP;
            int z = at.z() + dz * DEEP;
            int sx = dx == 0 ? SQUARE : 0;
            int sz = dz == 0 ? SQUARE : 0;
            return new Rect(Math.min(at.x(), x) - sx, Math.min(at.z(), z) - sz, Math.max(at.x(), x) + sx,
                    Math.max(at.z(), z) + sz);
        }
    }

    private ObraAvenues() {
    }

    /** Columns to keep free. {@code soft}: buildings that may make way when there is no good way round them. */
    static Set<Long> plan(ObraTerrain land, Collection<Gate> gates, Point middle, Collection<Rect> soft) {
        return plan(land, gates, middle, soft, new HashSet<>());
    }

    /** {@code lost} gets the gates from which nobody can walk to the middle. */
    static Set<Long> plan(ObraTerrain land, Collection<Gate> gates, Point middle, Collection<Rect> soft,
                          Set<Gate> lost) {
        int n = land.size;
        double[] weight = new double[n * n];
        for (int i = 0; i < n * n; i++) {
            int x = land.x0 + i / n;
            int z = land.z0 + i % n;
            weight[i] = !land.open(x, z) ? -1 : 1 + (land.water(x, z) ? 6 : 0)
                    + (land.takenIn(x - HALF, z - HALF, x + HALF, z + HALF) > 0 ? 3 : 0);
        }
        for (Rect one : soft) {
            if (gates.stream().anyMatch(g -> ObraPlanner.touch(g.square(), one))) {
                continue; // it leaves anyway
            }
            boolean small = one.maxX() - one.minX() <= 2;
            Rect r = one.grow(small ? 0 : HALF);
            for (int x = Math.max(r.minX(), land.x0); x <= Math.min(r.maxX(), land.x0 + n - 1); x++) {
                for (int z = Math.max(r.minZ(), land.z0); z <= Math.min(r.maxZ(), land.z0 + n - 1); z++) {
                    int i = (x - land.x0) * n + z - land.z0;
                    weight[i] += weight[i] > 0 ? small ? 2 : MOVES : 0;
                }
            }
        }
        Set<Long> out = new HashSet<>();
        Set<Integer> net = new HashSet<>(start(land, middle));
        for (Gate gate : gates.stream().sorted(Comparator.comparingInt((Gate g) -> Math.abs(g.at.x() - middle.x())
                + Math.abs(g.at.z() - middle.z()))).toList()) {
            add(land, out, gate.square());
            List<Integer> way = way(land, weight, net, gate);
            if (way.isEmpty()) {
                lost.add(gate);
            }
            for (int i : way) {
                net.add(i);
                int x = land.x0 + i / n;
                int z = land.z0 + i % n;
                add(land, out, new Rect(x - HALF, z - HALF, x + HALF, z + HALF));
            }
        }
        return out;
    }

    private static void add(ObraTerrain land, Set<Long> out, Rect r) {
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if (!land.taken(x, z)) {
                    out.add(ObraTerraform.columnKey(x, z));
                }
            }
        }
    }

    /** The free columns around the middle, which usually has the town hall on it. */
    private static List<Integer> start(ObraTerrain land, Point middle) {
        List<Integer> out = new ArrayList<>();
        int until = land.size / 2 - 1;
        for (int d = 0; d <= until; d++) {
            for (int x = middle.x() - d; x <= middle.x() + d; x++) {
                int step = Math.abs(x - middle.x()) == d ? 1 : 2 * d;
                for (int z = middle.z() - d; z <= middle.z() + d; z += Math.max(1, step)) {
                    if (land.open(x, z)) {
                        out.add((x - land.x0) * land.size + z - land.z0);
                        until = Math.min(until, d + ALL_ROUND); // every side of the town hall
                    }
                }
            }
        }
        return out;
    }

    /** The first ground inside the gate that the wall leaves free. */
    private static Point out(ObraTerrain land, Gate gate) {
        for (int far = 0; far <= DEEP; far++) {
            Point p = new Point(gate.at.x() + gate.dx * far, gate.at.z() + gate.dz * far);
            if (land.open(p.x(), p.z())) {
                return p;
            }
        }
        return gate.at;
    }

    /** From the streets there are to {@code gate}; empty when nobody can walk there. */
    private static List<Integer> way(ObraTerrain land, double[] weight, Set<Integer> net, Gate last) {
        record Node(int at, double far) {
        }
        int n = land.size;
        double[] best = new double[n * n];
        int[] from = new int[n * n];
        java.util.Arrays.fill(best, Double.MAX_VALUE);
        java.util.Arrays.fill(from, -1);
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::far));
        net.forEach(i -> {
            best[i] = 0;
            open.add(new Node(i, 0));
        });
        int end = -1;
        Point gate = out(land, last);
        while (!open.isEmpty() && end < 0) {
            Node node = open.poll();
            int x = land.x0 + node.at / n;
            int z = land.z0 + node.at % n;
            if (node.far > best[node.at]) {
                continue;
            }
            if (Math.abs(x - gate.x()) + Math.abs(z - gate.z()) <= 2) {
                end = node.at;
            }
            for (int[] step : ObraGrid.STEP) {
                int nx = x + step[0];
                int nz = z + step[1];
                int to = (nx - land.x0) * n + nz - land.z0;
                if (!land.inside(nx, nz) || weight[to] < 0) {
                    continue;
                }
                int climb = Math.abs(land.surface(nx, nz) - land.surface(x, z));
                double far = node.far + weight[to] + (climb > 2 ? 12 : climb * 2.5);
                if (climb <= CLIMB && far < best[to]) {
                    best[to] = far;
                    from[to] = node.at;
                    open.add(new Node(to, far));
                }
            }
        }
        List<Integer> out = new ArrayList<>();
        for (int i = end; i >= 0; i = from[i]) {
            out.add(i);
        }
        return out;
    }
}
