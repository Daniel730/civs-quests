package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraFinish.Kind;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The ways people take when they do not follow the streets: straight from one door to the next, over whatever the town
 * has on the way, be it a bridge, a flight or a yard. The ground there gets steps that one can walk up, and where many
 * of these ways run together a trodden trail shows.
 */
final class ObraTrails {

    /** Every door is joined to this many others close by. */
    private static final int NEXT = 5;
    private static final int FAR = 60;
    /** Ground changes by this much at most; more than that is a cliff, which stays one. */
    static final int SHIFT = 3;
    /** A ditch in the open is this wide at most. */
    private static final int DITCH = 3;
    /** Ground on both sides that follows a way. */
    private static final int VERGE = 5;
    private static final int SWEEPS = 80;
    /** People rather walk this far than over ground that has to change. */
    private static final int HIGH_STEP = 8;
    /** A trail shows where this many ways run together. */
    private static final int TRODDEN = 2;
    private static final int[][] STEP = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}, {-1, -1}, {1, -1}, {1, 1}, {-1, 1}};

    private final ObraFinish land;
    private final ObraFinish.Box box;
    private final List<Pos> doors = new ArrayList<>();
    /** Where one stands, by what is under the feet, with how many ways lead over it. */
    private final Map<Pos, Integer> used = new LinkedHashMap<>();

    private static final class Cell {
        final Pos at;
        final int ring;
        /** How far it can go. */
        final int up;
        final int down;
        final List<Cell> beside = new ArrayList<>(4);
        int y;

        Cell(Pos at, int ring, int up, int down) {
            this.at = at;
            this.ring = ring;
            this.up = up;
            this.down = down;
            y = at.y();
        }

        boolean back() {
            int old = y;
            y += Integer.signum(at.y() - y);
            return y != old;
        }

        boolean may(int to) {
            return to <= at.y() + up && to >= at.y() - down;
        }
    }

    ObraTrails(ObraFinish land, ObraFinish.Box box) {
        this.land = land;
        this.box = box;
        ditches();
        land.daylight();
        for (Pos door : box.doors()) {
            Pos on = stand(door);
            if (on != null && !doors.contains(on)) {
                doors.add(on);
            }
        }
    }

    /** The place to stand that is closest to a door. */
    private Pos stand(Pos door) {
        Pos best = null;
        int close = Integer.MAX_VALUE;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -3; dy <= 3; dy++) {
                    int far = 2 * (Math.abs(dx) + Math.abs(dz)) + 3 * Math.abs(dy);
                    if (far < close && free(door.x() + dx, door.y() + dy, door.z() + dz)) {
                        close = far;
                        best = new Pos(door.x() + dx, door.y() + dy, door.z() + dz);
                    }
                }
            }
        }
        return best;
    }

    /** One can stand there, and nothing such as a railing is in the way. */
    private boolean free(int x, int y, int z) {
        return land.inside(x, y, z) && land.floor(x, y, z) && land.at(x, y + 1, z) != Kind.RAIL
                && land.at(x, y + 1, z) != Kind.WATER && land.at(x, y, z) != Kind.FARM;
    }

    /** Tells where the ways lead now. */
    Set<Pos> run() {
        List<Pos> cut = ways();
        if (!cut.isEmpty() && streets(cut)) {
            used.clear();
            ways();
        }
        if (used.isEmpty()) {
            return Set.of();
        }
        Map<Pos, Cell> cells = around();
        level(cells.values());
        smooth(cells.values());
        keep(cells.values());
        cells.values().forEach(c -> c.y = shape(c.at, c.y));
        cells.values().forEach(this::tread);
        Set<Pos> ways = new HashSet<>();
        cells.values().stream().filter(c -> c.ring == 0).forEach(c -> ways.add(new Pos(c.at.x(), c.y, c.at.z())));
        return ways;
    }

    /** A street with proper flights to each door that the ground alone does not lead to. */
    private boolean streets(List<Pos> cut) {
        Map<Pos, String> blocks = land.land().streets(cut, doors.stream().filter(d -> !cut.contains(d)).toList());
        blocks.forEach((p, state) -> {
            String name = ObraGrid.name(state);
            land.set(p.x(), p.y(), p.z(), state, name.equals(ObraGrid.AIR) ? Kind.AIR : name.endsWith("_wall")
                    || name.endsWith("_fence") ? Kind.RAIL : name.endsWith("lantern") ? Kind.LIGHT : Kind.ROAD);
        });
        land.daylight();
        return !blocks.isEmpty();
    }

    /** Narrow ditches between ground that is higher on both sides fill up. */
    private void ditches() {
        for (int go = 0; go < SHIFT; go++) {
            Map<Pos, Integer> fill = new LinkedHashMap<>();
            for (int x = box.x0() + DITCH + 1; x < box.x1() - DITCH; x++) {
                for (int z = box.z0() + DITCH + 1; z < box.z1() - DITCH; z++) {
                    Pos p = new Pos(x, land.top(x, z), z);
                    if (free(x, p.y(), z) && loose(p) && (bank(p, 1) && bank(p, 3) || bank(p, 0) && bank(p, 2))) {
                        fill.put(p, p.y() + 1);
                    }
                }
            }
            fill.forEach((p, y) -> shape(p, y));
        }
    }

    /** Open ground one to three blocks higher on this side, close by. */
    private boolean bank(Pos p, int d) {
        for (int k = 1; k <= DITCH; k++) {
            int x = p.x() + k * STEP[d][0];
            int z = p.z() + k * STEP[d][1];
            int y = land.top(x, z);
            if (y != p.y()) {
                return y > p.y() && y <= p.y() + SHIFT && ObraFinish.earth(land.at(x, y, z));
            }
        }
        return false;
    }

    // ---- where people walk --------------------------------------------------

    /** Tells which doors nobody gets to from most of the others. */
    private List<Pos> ways() {
        Map<Pos, Integer> part = new LinkedHashMap<>();
        doors.forEach(d -> part.put(d, part.size()));
        Set<List<Pos>> done = new HashSet<>();
        for (Pos door : doors) {
            List<Pos> next = doors.stream().filter(d -> !d.equals(door) && far(d, door) <= FAR)
                    .sorted(Comparator.comparingDouble(d -> far(d, door))).limit(NEXT)
                    .filter(d -> done.add(List.of(door, d)) && done.add(List.of(d, door))).toList();
            if (!next.isEmpty()) {
                walk(door, next).forEach(d -> join(part, door, d));
            }
        }
        long main = part.values().stream().max(Comparator.comparingLong(p ->
                part.values().stream().filter(p::equals).count())).orElse(0);
        return doors.stream().filter(d -> part.get(d) != main).toList();
    }

    private static void join(Map<Pos, Integer> part, Pos a, Pos b) {
        int from = part.get(a);
        int to = part.get(b);
        part.replaceAll((p, k) -> k == from ? to : k);
    }

    private static double far(Pos a, Pos b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z()) + 2 * Math.abs(a.y() - b.y());
    }

    private record Reached(Pos at, double cost) {
    }

    /** Joins {@code from} with the others, and tells which ones it got to. */
    private List<Pos> walk(Pos from, List<Pos> to) {
        Map<Pos, Double> cost = new HashMap<>();
        Map<Pos, Pos> back = new HashMap<>();
        Set<Pos> left = new HashSet<>(to);
        PriorityQueue<Reached> queue = new PriorityQueue<>(Comparator.comparingDouble(Reached::cost));
        cost.put(from, 0.0);
        queue.add(new Reached(from, 0));
        while (!queue.isEmpty() && !left.isEmpty()) {
            Reached r = queue.poll();
            Pos p = r.at;
            if (r.cost > cost.get(p) || r.cost > 3 * FAR) {
                continue;
            }
            left.remove(p);
            for (int d = 0; d < 8; d++) {
                Pos n = step(p, d);
                if (n == null || d > 3 && (level(p, d == 4 || d == 7 ? 3 : 1) == null || level(p, d < 6 ? 0 : 2) == null)) {
                    continue;
                }
                double c = r.cost + (d > 3 ? 1.42 : 1) * price(n) + Math.abs(n.y() - p.y()) * 0.4
                        + HIGH_STEP * Math.max(0, Math.abs(n.y() - p.y()) - 1);
                if (c < cost.getOrDefault(n, Double.MAX_VALUE)) {
                    cost.put(n, c);
                    back.put(n, p);
                    queue.add(new Reached(n, c));
                }
            }
        }
        List<Pos> met = to.stream().filter(d -> back.containsKey(d) && !left.contains(d)).toList();
        for (Pos end : met) {
            for (Pos p = back.containsKey(end) ? end : null; p != null; p = back.get(p)) {
                used.merge(p, 1, Integer::sum);
            }
        }
        return met;
    }

    private double price(Pos p) {
        double c = land.at(p.x(), p.y(), p.z()) == Kind.BUILT ? 1.3 : 1;
        if (land.at(p.x(), p.y() + 1, p.z()) == Kind.WOOD || land.at(p.x(), p.y() + 2, p.z()) == Kind.WOOD) {
            c += 5;
        }
        if (land.falls(p.x(), p.y(), p.z())) {
            c += 2;
        }
        return used.containsKey(p) ? 0.7 * c : c; // people follow each other
    }

    /** The next place in this direction; up to a cliff when the ground there may change. */
    private Pos step(Pos p, int d) {
        Pos flat = level(p, d);
        if (flat != null || d > 3 || !loose(p) && !near(p)) {
            return flat;
        }
        int x = p.x() + STEP[d][0];
        int z = p.z() + STEP[d][1];
        for (int dy = 2; dy <= SHIFT; dy++) {
            for (int y : new int[]{p.y() + dy, p.y() - dy}) {
                Pos n = new Pos(x, y, z);
                if (free(x, y, z) && (loose(n) || near(n)) && open(p, n)) {
                    return n;
                }
            }
        }
        return null;
    }

    private Pos level(Pos p, int d) {
        for (int dy : new int[]{0, 1, -1}) {
            Pos n = new Pos(p.x() + STEP[d][0], p.y() + dy, p.z() + STEP[d][1]);
            if (free(n.x(), n.y(), n.z()) && open(p, n)) {
                return n;
            }
        }
        return null;
    }

    /** No ceiling between the two. */
    private boolean open(Pos a, Pos b) {
        Pos low = a.y() < b.y() ? a : b;
        for (int y = low.y() + 1; y <= Math.max(a.y(), b.y()) + 2; y++) {
            if (ObraFinish.firm(land.at(low.x(), y, low.z()))) {
                return false;
            }
        }
        return true;
    }

    /** Earth right beside a building or a lamp: a block or two more on a narrow way do no harm to them. */
    private boolean near(Pos p) {
        Kind k = land.at(p.x(), p.y(), p.z());
        return (ObraFinish.earth(k) || k == Kind.SAND) && !box.quiet().test(ObraTerraform.columnKey(p.x(), p.z()))
                && box.within().test(ObraTerraform.columnKey(p.x(), p.z()))
                && ObraFinish.clear(land.at(p.x(), p.y() + 1, p.z()))
                && !land.near(p.x(), p.y(), p.z(), 1, 1, Set.of(Kind.FARM, Kind.WATER));
    }

    /** Ground that may go up or down. */
    private boolean loose(Pos p) {
        Kind k = land.at(p.x(), p.y(), p.z());
        return (ObraFinish.earth(k) || k == Kind.SAND) && !box.quiet().test(ObraTerraform.columnKey(p.x(), p.z()))
                && box.within().test(ObraTerraform.columnKey(p.x(), p.z()))
                && !(land.at(p.x(), p.y() + 1, p.z()) == Kind.WOOD && land.at(p.x(), p.y() + 2, p.z()) == Kind.WOOD)
                && !land.near(p.x(), p.y(), p.z(), 1, 3, Set.of(Kind.BUILT, Kind.FARM, Kind.RAIL, Kind.LIGHT, Kind.WATER));
    }

    // ---- the ground there ---------------------------------------------------

    /** The ways and the ground beside them, in rings. */
    private Map<Pos, Cell> around() {
        Map<Pos, Cell> cells = new LinkedHashMap<>();
        Deque<Cell> queue = new ArrayDeque<>();
        for (Pos p : used.keySet()) {
            Cell c = cell(p, 0);
            cells.put(p, c);
            queue.add(c);
        }
        while (!queue.isEmpty()) {
            Cell c = queue.poll();
            Kind on = land.at(c.at.x(), c.at.y(), c.at.z());
            boolean ends = c.ring == VERGE || on == Kind.ROAD || on == Kind.BUILT;
            for (int d = 0; d < 4; d++) {
                Pos n = beside(c.at, d);
                if (n == null || ends && !cells.containsKey(n)) {
                    continue;
                }
                Cell other = cells.get(n);
                if (other == null) {
                    other = cell(n, c.ring + 1);
                    cells.put(n, other);
                    queue.add(other);
                }
                if (!c.beside.contains(other)) {
                    c.beside.add(other);
                }
                if (!other.beside.contains(c)) {
                    other.beside.add(c);
                }
            }
        }
        return cells;
    }

    private Cell cell(Pos p, int ring) {
        int most = ring == VERGE ? 0 : loose(p) ? SHIFT : ring < 2 && near(p) ? 2 - ring : 0;
        int up = 0;
        while (up < most && ObraFinish.clear(land.at(p.x(), p.y() + up + 1, p.z()))
                && !ObraFinish.firm(land.at(p.x(), p.y() + up + 2, p.z()))
                && !ObraFinish.firm(land.at(p.x(), p.y() + up + 3, p.z()))) {
            up++;
        }
        int down = 0;
        while (down < most && (ObraFinish.earth(land.at(p.x(), p.y() - down, p.z()))
                || land.at(p.x(), p.y() - down, p.z()) == Kind.SAND)
                && ObraFinish.earth(land.at(p.x(), p.y() - down - 1, p.z()))) {
            down++;
        }
        return new Cell(p, ring, up, down);
    }

    private Pos beside(Pos p, int d) {
        int x = p.x() + STEP[d][0];
        int z = p.z() + STEP[d][1];
        for (int dy = 0; dy <= SHIFT; dy++) {
            for (int y : dy == 0 ? new int[]{p.y()} : new int[]{p.y() + dy, p.y() - dy}) {
                if (free(x, y, z) && open(p, new Pos(x, y, z))) {
                    return new Pos(x, y, z);
                }
            }
        }
        return null;
    }

    /** No step is higher than one can jump; earth goes from the high side to the low one. */
    private static void level(Iterable<Cell> cells) {
        boolean more = true;
        for (int go = 0; go < SWEEPS && more; go++) {
            more = false;
            for (Cell c : cells) {
                for (Cell n : c.beside) {
                    if (c.y - n.y <= 1) {
                        continue;
                    }
                    boolean down = c.may(c.y - 1);
                    boolean up = n.may(n.y + 1);
                    if (down && (!up || c.at.y() - c.y <= n.y - n.at.y())) {
                        c.y--;
                    } else if (up) {
                        n.y++;
                    } else {
                        continue;
                    }
                    more = true;
                }
            }
        }
    }

    /** Lone lumps and dips level out. */
    private static void smooth(Iterable<Cell> cells) {
        for (int go = 0; go < 3; go++) {
            for (Cell c : cells) {
                for (int way = -1; way <= 1; way += 2) {
                    int to = c.y + way;
                    if (c.beside.size() == 4 && c.may(to) && c.beside.stream().filter(n -> n.y == to).count() >= 3
                            && c.beside.stream().allMatch(n -> Math.abs(n.y - to) <= 1)) {
                        c.y = to;
                        break;
                    }
                }
            }
        }
    }

    /** Where one could walk before, one still can: such a step goes back towards what it was. */
    private static void keep(Iterable<Cell> cells) {
        boolean more = true;
        while (more) { // ends, as every column only ever goes back to its old height
            more = false;
            for (Cell c : cells) {
                for (Cell n : c.beside) {
                    if (Math.abs(c.at.y() - n.at.y()) <= 1 && Math.abs(c.y - n.y) > 1) {
                        more |= c.ring >= n.ring && c.back(); // the way itself goes first, its sides give in
                        more |= n.ring >= c.ring && n.back();
                    }
                }
            }
        }
    }

    /** Brings the ground of one column to another height, or leaves it and tells the old one. */
    private int shape(Pos at, int to) {
        int x = at.x();
        int z = at.z();
        int from = at.y();
        if (to == from) {
            return from;
        }
        for (int y = Math.min(from, to + 1); y <= Math.max(from, to); y++) {
            if (y > from ? !ObraFinish.clear(land.at(x, y, z)) : !ObraFinish.earth(land.at(x, y, z))
                    && land.at(x, y, z) != Kind.SAND) {
                return from;
            }
        }
        if (to < from && !ObraFinish.earth(land.at(x, to, z)) || to > from && (ObraFinish.firm(land.at(x, to + 1, z))
                || ObraFinish.firm(land.at(x, to + 2, z)))) {
            return from;
        }
        if (land.at(x, from + 1, z) == Kind.PLANT) {
            land.set(x, from + 1, z, ObraGrid.AIR, Kind.AIR);
            if (land.at(x, from + 2, z) == Kind.PLANT) {
                land.set(x, from + 2, z, ObraGrid.AIR, Kind.AIR);
            }
        }
        for (int y = from; y < to; y++) {
            land.set(x, y, z, "dirt", Kind.DIRT);
        }
        for (int y = from; y > to; y--) {
            land.set(x, y, z, ObraGrid.AIR, Kind.AIR);
        }
        land.set(x, to, z, "grass_block", Kind.GRASS);
        return to;
    }

    /** Bare earth where many feet go, ragged at its sides. */
    private void tread(Cell c) {
        int x = c.at.x();
        int z = c.at.z();
        int often = c.ring == 0 ? used.get(c.at) : c.ring == 1
                ? c.beside.stream().filter(n -> n.ring == 0).mapToInt(n -> used.get(n.at)).max().orElse(0) : 0;
        long column = ObraTerraform.columnKey(x, z);
        Kind k = land.at(x, c.y, z);
        if (often < TRODDEN || !ObraFinish.earth(k) || !ObraFinish.clear(land.at(x, c.y + 1, z))
                || box.quiet().test(column) && doors.stream().noneMatch(d -> Math.abs(d.x() - x) <= 2
                && Math.abs(d.z() - z) <= 2)) {
            return;
        }
        double roll = ObraFinish.chance(x, z, 81);
        if (roll > (c.ring == 0 ? 0.97 : 0.8)) {
            return;
        }
        if (land.at(x, c.y + 1, z) == Kind.PLANT) {
            land.set(x, c.y + 1, z, ObraGrid.AIR, Kind.AIR);
        }
        land.set(x, c.y, z, roll < 0.06 ? "coarse_dirt" : "dirt_path", Kind.ROAD);
    }
}
