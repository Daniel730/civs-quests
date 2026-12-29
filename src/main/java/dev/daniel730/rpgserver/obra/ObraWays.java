package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraPather.Style;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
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
 * The streets of a town. Every one is three blocks wide all the way: it climbs straight ahead only, turns on a level
 * landing of 3x3, and has a handrail on both sides of its steps. Where that does not fit it goes another way, on
 * pillars if need be; it never gets narrower.
 */
final class ObraWays {

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final String[] SIDES = {"east", "west", "south", "north"};
    /** Ground that may be cut away over a street, and earth heaped up under one; higher ones stand on pillars. */
    private static final int CUT = 5;
    private static final int FILL = 3;
    private static final int HIGHEST = 48;
    private static final int HEAD = 4;
    /** A street this much higher goes over another one; its tiles count in layers of their own. */
    private static final int OVER = HEAD + 2;
    private static final int BRIDGE = 2;
    /** Around a door the sides of the street may be missing. */
    private static final int DOORSTEP = 3;
    /** Steps in a row that get blocks of stairs. */
    private static final int FLIGHT = 2;
    private static final int POSTS = 6;
    private static final int DROP = 3;
    private static final int MOST = 2_000_000;
    /** More than 1 finds a way much sooner, though not always the very best one. */
    private static final double EAGER = 1.7;
    private static final int BACK = 90;
    /** Doors this close in height get their streets in one go, the gates first. */
    private static final int BAND = 6;
    /** How far people walk over the yard of a building until its street begins. */
    private static final int YARD = 16;
    private static final double CLIMB = 1.6;
    private static final double STARTS = 2;
    private static final double TURN = 3;
    private static final double BLOCKED = Double.POSITIVE_INFINITY;

    /** What a move may follow the one before it, so that every landing is whole. */
    private static final int FREE = 0;
    private static final int UP = 1;
    private static final int DOWN = 2;
    private static final int LANDED = 3; // one level row after steps down
    private static final int TURNED = 4; // the first row after a corner

    /** What the streets of a town are made of where they are not earth. */
    record Trim(String stairs, String block, String wall) {
        static final Trim STONE = new Trim("stone_brick_stairs", "stone_bricks", "stone_brick_wall");
        private static final Trim SAND = new Trim("sandstone_stairs", "cut_sandstone", "sandstone_wall");
        private static final Trim DARK = new Trim("polished_blackstone_brick_stairs", "polished_blackstone_bricks",
                "polished_blackstone_brick_wall");
        private static final Trim SLATE = new Trim("deepslate_brick_stairs", "deepslate_bricks",
                "deepslate_brick_wall");
        private static final Trim WHITE = new Trim("diorite_stairs", "polished_diorite", "diorite_wall");
        private static final Trim RED = new Trim("brick_stairs", "bricks", "brick_wall");
        private static final Trim MOSS = new Trim("mossy_stone_brick_stairs", "mossy_stone_bricks",
                "mossy_stone_brick_wall");
        static final List<Trim> ALL = List.of(STONE, SAND, DARK, SLATE, WHITE, RED, MOSS);

        /** By the material that a palette puts in place of stone bricks. */
        static Trim like(String state) {
            String name = ObraGrid.name(state);
            if (name.contains("sandstone")) {
                return SAND;
            }
            if (name.contains("blackstone") || name.contains("nether")) {
                return DARK;
            }
            if (name.contains("deepslate") || name.contains("tuff")) {
                return SLATE;
            }
            if (name.contains("diorite") || name.contains("quartz") || name.contains("calcite")
                    || name.contains("white")) {
                return WHITE;
            }
            if (name.equals("bricks") || name.contains("mud_brick") || name.contains("terracotta")
                    || name.contains("granite")) {
                return RED;
            }
            return name.contains("mossy") ? MOSS : STONE;
        }
    }

    private record Node(int x, int z, int y, int dir, int phase, Node from, boolean jump, double g, double f) {
        long key() {
            return (((long) (x + 0x200000)) << 42) ^ ((long) (z + 0x200000) << 20) ^ (long) (y + 128) << 8
                    ^ (dir << 4) ^ phase;
        }
    }

    /** What a block column offers a street at some height: its ground there and whether it is free. */
    private record Spot(int ground, boolean free, boolean water, int layer, int lid) {
    }

    /** One paved column. {@code climbs}: the way its steps go up, or -1. */
    private static final class Tile {
        final int y;
        int climbs = -1;
        boolean flight;
        final Style style;

        Tile(int y, Style style) {
            this.y = y;
            this.style = style;
        }
    }

    private record Key(int x, int z, int layer) {
    }

    private final ObraTerrain terrain;
    private final ObraTerrain upper;
    private final Trim trim;
    private final int reach;
    private final Map<Key, Tile> tiles = new LinkedHashMap<>();
    /** Beside steps, where the handrail goes: how high it stands. */
    private final Map<Key, Integer> rails = new LinkedHashMap<>();
    private final Map<Long, Set<Integer>> goals = new HashMap<>();
    private final Map<Pos, List<ObraStairs.End>> jumps = new HashMap<>();
    private int[] far;
    private int lowest = Integer.MAX_VALUE; // of the streets so far
    private int highest = Integer.MIN_VALUE;

    private ObraWays(ObraTerrain terrain, ObraTerrain upper, Trim trim, int reach) {
        this.terrain = terrain;
        this.upper = upper;
        this.trim = trim;
        this.reach = reach;
    }

    /**
     * Joins every door to the {@code roots}. {@code upper}: the same land with the upper floors on it, or null;
     * {@code gates} get their streets first; {@code heights}: of the ground at a door; {@code stairs}: made by people,
     * to be used as they are; {@code fresh}: the roads that are there do not count.
     */
    static ObraModel network(ObraTerrain terrain, ObraTerrain upper, List<Point> roots, List<Point> gates,
                             Map<Point, Style> doors, Map<Point, Integer> heights, List<ObraStairs.Stairs> stairs,
                             Trim trim, int reach, boolean fresh, List<Point> unreached) {
        if (fresh) {
            terrain.forgetRoads();
            if (upper != null) {
                upper.forgetRoads();
            }
        }
        return new ObraWays(terrain, upper, trim, reach).join(roots, gates, doors, heights, stairs, unreached);
    }

    private ObraModel join(List<Point> roots, List<Point> gates, Map<Point, Style> doors, Map<Point, Integer> heights,
                           List<ObraStairs.Stairs> stairs, List<Point> unreached) {
        for (ObraStairs.Stairs s : stairs) {
            if (!s.low().isEmpty() && !s.high().isEmpty()) {
                s.low().stream().limit(8).forEach(e -> jump(e, s.high().getFirst()));
                s.high().stream().limit(8).forEach(e -> jump(e, s.low().getFirst()));
            }
        }
        for (int x = terrain.x0; x < terrain.x0 + terrain.size; x++) {
            for (int z = terrain.z0; z < terrain.z0 + terrain.size; z++) {
                if (terrain.road(x, z)) {
                    goal(x, z, terrain.surface(x, z));
                }
                if (upper != null && terrain.lid(x, z) != null && upper.road(x, z)) {
                    goal(x, z, upper.surface(x, z));
                }
            }
        }
        for (Point r : roots) {
            goal(r.x(), r.z(), heights.getOrDefault(r, terrain.surface(r.x(), r.z())));
        }
        Point middle = roots.getFirst();
        int level = terrain.surface(middle.x(), middle.z());
        // from the bottom up, so that the way to the top goes on from the floor below it
        List<Point> order = doors.keySet().stream().sorted(Comparator
                .comparingInt((Point p) -> Math.abs(height(p, heights) - level) / BAND)
                .thenComparing(p -> !gates.contains(p))
                .thenComparingInt(p -> Math.abs(p.x() - middle.x()) + Math.abs(p.z() - middle.z()))
                .thenComparingInt(Point::x).thenComparingInt(Point::z)).toList();
        List<Point> late = new ArrayList<>();
        order.stream().filter(p -> !street(p, height(p, heights), doors.get(p))).forEach(late::add);
        late.stream().filter(p -> !street(p, height(p, heights), doors.get(p))).forEach(unreached::add); // over the rest
        return model();
    }

    private int height(Point p, Map<Point, Integer> heights) {
        Integer y = heights.get(p);
        return y != null ? y : terrain.surface(p.x(), p.z());
    }

    private void jump(ObraStairs.End from, ObraStairs.End to) {
        jumps.computeIfAbsent(new Pos(from.at().x(), from.y(), from.at().z()), k -> new ArrayList<>()).add(to);
    }

    private void goal(int x, int z, int y) {
        if (goals.computeIfAbsent(ObraTerraform.columnKey(x, z), k -> new HashSet<>()).add(y)) {
            far = null;
            lowest = Math.min(lowest, y);
            highest = Math.max(highest, y);
        }
    }

    // ---- the way of one street ----------------------------------------------

    private boolean street(Point door, int y, Style style) {
        Node end = search(door, y);
        if (end == null) {
            return false;
        }
        lay(end, door, style);
        return true;
    }

    private Node search(Point door, int y) {
        if (!terrain.inside(door.x(), door.z())) {
            return null;
        }
        measure();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<Long, Double> best = new HashMap<>();
        for (Map.Entry<Pos, Integer> start : starts(door, y).entrySet()) {
            for (int d = 0; d < 4; d++) {
                Pos at = start.getKey();
                push(open, best, door, new Node(at.x(), at.z(), at.y(), d, TURNED, null, false, start.getValue(), 0));
            }
        }
        int seen = 0;
        while (!open.isEmpty() && seen++ < MOST) {
            Node n = open.poll();
            if (n.g > best.getOrDefault(n.key(), BLOCKED)) {
                continue;
            }
            if (arrived(n, door)) {
                return n;
            }
            for (ObraStairs.End e : jumps.getOrDefault(new Pos(n.x, n.y, n.z), List.of())) {
                for (int d = 0; d < 4 && !n.jump; d++) {
                    push(open, best, door, new Node(e.at().x(), e.at().z(), e.y(), d, TURNED, n, true,
                            n.g + 4 + Math.abs(e.y() - n.y) * 0.5, 0));
                }
            }
            for (int d = 0; d < 4; d++) {
                if (d == (n.dir ^ 1) && n.from != null && !n.jump) {
                    continue;
                }
                boolean turns = d != n.dir;
                if (turns && (n.phase != FREE && n.phase != TURNED || !landing(n, door))) {
                    continue;
                }
                for (int dy = turns ? 0 : -1; dy <= (turns ? 0 : 1); dy++) {
                    int phase = next(n.phase, turns, dy);
                    if (phase < 0) {
                        continue;
                    }
                    int x = n.x + DIRS[d][0];
                    int z = n.z + DIRS[d][1];
                    double cost = row(x, z, n.y + dy, d, dy != 0, door);
                    if (dy != 0 && cost < BLOCKED) { // the rail stands beside both ends of the step
                        cost = Math.max(cost, sides(n.x, n.z, n.y, d) ? cost : BLOCKED);
                    }
                    if (cost == BLOCKED || crosses(n, x, z, n.y + dy, d)) {
                        continue;
                    }
                    cost += 1 + (turns ? TURN : 0) + (dy == 0 ? 0 : CLIMB + (n.phase == UP || n.phase == DOWN ? 0
                            : STARTS));
                    push(open, best, door, new Node(x, z, n.y + dy, d, phase, n, false, n.g + cost, 0));
                }
            }
        }
        return null;
    }

    /** Where a street may begin, by the steps from the door: right there, or where the yard around it ends. */
    private Map<Pos, Integer> starts(Point door, int y) {
        Pos from = new Pos(door.x(), y, door.z());
        Map<Pos, Integer> out = new LinkedHashMap<>(Map.of(from, 0));
        for (int[] d : DIRS) {
            if (spot(door.x() + d[0], door.z() + d[1], y).free) {
                return out;
            }
        }
        Map<Pos, Integer> seen = new HashMap<>(out);
        Deque<Pos> queue = new ArrayDeque<>(List.of(from));
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            int steps = seen.get(p) + 1;
            for (int[] d : DIRS) {
                Spot s = spot(p.x() + d[0], p.z() + d[1], p.y());
                Pos n = new Pos(p.x() + d[0], s.ground, p.z() + d[1]);
                if (steps > YARD || !terrain.inside(n.x(), n.z()) || Math.abs(s.ground - p.y()) > 1
                        || seen.putIfAbsent(n, steps) != null) {
                    continue;
                }
                if (s.free) {
                    out.put(n, steps);
                } else {
                    queue.add(n);
                }
            }
        }
        return out;
    }

    private static int next(int phase, boolean turns, int dy) {
        if (turns) {
            return TURNED;
        }
        return switch (dy) {
            case 1 -> phase == FREE || phase == UP || phase == LANDED ? UP : -1;
            case -1 -> phase == FREE || phase == DOWN || phase == TURNED ? DOWN : -1;
            default -> phase == DOWN ? LANDED : FREE;
        };
    }

    private void push(PriorityQueue<Node> open, Map<Long, Double> best, Point door, Node n) {
        if (Math.abs(n.x - door.x()) > reach || Math.abs(n.z - door.z()) > reach || !terrain.inside(n.x, n.z)
                || n.g >= best.getOrDefault(n.key(), BLOCKED)) {
            return;
        }
        best.put(n.key(), n.g);
        double left = far[(n.x - terrain.x0) * terrain.size + n.z - terrain.z0];
        double rise = Math.max(0, Math.max(lowest - n.y, n.y - highest)) * CLIMB;
        open.add(new Node(n.x, n.z, n.y, n.dir, n.phase, n.from, n.jump, n.g, n.g + (left + rise) * EAGER));
    }

    /** On a street, a root or the like, with a whole landing there. */
    private boolean arrived(Node n, Point door) {
        Set<Integer> at = goals.get(ObraTerraform.columnKey(n.x, n.z));
        return at != null && at.contains(n.y) && (n.from == null || (n.phase == FREE || n.phase == TURNED)
                && landing(n, door));
    }

    /** How far every column is from the streets, as the crow walks. */
    private void measure() {
        if (far != null) {
            return;
        }
        far = new int[terrain.size * terrain.size];
        Arrays.fill(far, Integer.MAX_VALUE);
        Deque<Integer> queue = new ArrayDeque<>();
        for (long c : goals.keySet()) {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            if (terrain.inside(x, z)) {
                int i = (x - terrain.x0) * terrain.size + z - terrain.z0;
                far[i] = 0;
                queue.add(i);
            }
        }
        while (!queue.isEmpty()) {
            int i = queue.poll();
            int x = i / terrain.size;
            int z = i % terrain.size;
            for (int[] d : DIRS) {
                int nx = x + d[0];
                int nz = z + d[1];
                if (nx >= 0 && nz >= 0 && nx < terrain.size && nz < terrain.size
                        && far[nx * terrain.size + nz] == Integer.MAX_VALUE) {
                    far[nx * terrain.size + nz] = far[i] + 1;
                    queue.add(nx * terrain.size + nz);
                }
            }
        }
    }

    /** The level 3x3 around a corner is free. */
    private boolean landing(Node n, Point door) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (cell(n.x + dx, n.z + dz, n.y, false) == BLOCKED && !doorstep(n.x + dx, n.z + dz, door)
                        && !(yard(n.x + dx, n.z + dz, n.y) && (dx != 0 || dz != 0))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Cost of a row across the street, or {@link #BLOCKED}. */
    private double row(int x, int z, int y, int dir, boolean steps, Point door) {
        int px = dir < 2 ? 0 : 1;
        int pz = 1 - px;
        double cost = cell(x, z, y, steps);
        for (int side = -1; side <= 1 && cost < BLOCKED; side += 2) {
            double more = cell(x + side * px, z + side * pz, y, steps);
            if (more < BLOCKED || steps || !doorstep(x + side * px, z + side * pz, door)) {
                cost += more == BLOCKED && !steps && yard(x + side * px, z + side * pz, y) ? 1 : more;
            }
        }
        return cost < BLOCKED && steps && !sides(x, z, y, dir) ? BLOCKED : cost / 3;
    }

    /** The floor around a building, level with the street: as good to walk on as the street itself. */
    private boolean yard(int x, int z, int y) {
        Spot s = spot(x, z, y);
        return !s.free && s.layer < BRIDGE && terrain.inside(x, z) && s.ground == y;
    }

    private static boolean doorstep(int x, int z, Point door) {
        return Math.abs(x - door.x()) <= DOORSTEP && Math.abs(z - door.z()) <= DOORSTEP;
    }

    /** Room for the handrails of a row of steps. */
    private boolean sides(int x, int z, int y, int dir) {
        int px = dir < 2 ? 0 : 2;
        int pz = 2 - px;
        for (int side = -1; side <= 1; side += 2) {
            Spot s = spot(x + side * px, z + side * pz, y);
            Key k = new Key(x + side * px, z + side * pz, s.layer);
            if (!s.free || tiles.containsKey(k)) {
                return false;
            }
        }
        return true;
    }

    private double cell(int x, int z, int y, boolean steps) {
        Spot s = spot(x, z, y);
        if (!s.free || y + HEAD >= s.lid) {
            return BLOCKED;
        }
        Key k = new Key(x, z, s.layer);
        Tile there = tiles.get(k);
        if (there != null) {
            return there.y == y && there.climbs < 0 && !there.flight && !steps ? 0 : BLOCKED;
        }
        if (rails.containsKey(k)) {
            return BLOCKED;
        }
        int up = y - s.ground;
        if (s.water) {
            return up < 1 || up > HIGHEST ? BLOCKED : 5;
        }
        if (up < -CUT || up > HIGHEST) {
            return BLOCKED;
        }
        double cost = up == 0 ? 0 : up > FILL ? 5 + up * 0.12 : up > 0 ? up * up * 0.6 : up * up * 1.2;
        return terrain.playerEdited(x, z) && up != 0 ? cost * 2 : cost;
    }

    /** How high the street or the handrail there is. */
    private Integer floor(Key k) {
        Tile t = tiles.get(k);
        Integer rail = rails.get(k);
        return t != null ? Integer.valueOf(t.y) : rail == null ? null : Integer.valueOf(rail + 1);
    }

    /** The floor in that column that {@code y} is closest to. */
    private Spot spot(int x, int z, int y) {
        if (!terrain.inside(x, z)) {
            return new Spot(0, false, false, 0, 0);
        }
        Integer lid = terrain.lid(x, z);
        boolean above = lid != null && upper != null && y > lid - 2;
        int layer = above ? 1 : 0;
        int top = above || lid == null ? Integer.MAX_VALUE : lid;
        Integer street = floor(new Key(x, z, layer));
        if (street != null && y >= street + OVER) { // a bridge over it
            return new Spot(street, true, false, layer + BRIDGE, top);
        }
        return above ? new Spot(upper.surface(x, z), upper.open(x, z), false, layer, top)
                : new Spot(terrain.surface(x, z), terrain.open(x, z), terrain.water(x, z), layer, top);
    }

    /** The street would run into its own steps, or over or under itself. */
    private static boolean crosses(Node n, int x, int z, int y, int dir) {
        int i = 0;
        for (Node p = n; p.from != null && !p.jump && i++ < BACK; p = p.from) {
            if (p.y != y && (meet(p, 1, x, z, dir, 2) || meet(p, 2, x, z, dir, 1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean meet(Node p, int wide, int x, int z, int dir, int width) {
        return Math.abs(p.x - x) <= (p.dir < 2 ? 0 : wide) + (dir < 2 ? 0 : width)
                && Math.abs(p.z - z) <= (p.dir < 2 ? wide : 0) + (dir < 2 ? width : 0);
    }

    // ---- laying it ----------------------------------------------------------

    private void lay(Node end, Point door, Style style) {
        List<Node> way = new ArrayList<>();
        for (Node n = end; n != null; n = n.from) {
            way.addFirst(n);
        }
        for (int i = 0; i < way.size(); i++) {
            Node n = way.get(i);
            Node to = i + 1 < way.size() && !way.get(i + 1).jump ? way.get(i + 1) : null;
            boolean corner = to == null || to.dir != n.dir || n.from == null || n.jump;
            boolean steps = to != null && to.y != n.y || n.from != null && !n.jump && n.from.y != n.y;
            if (corner && !steps && (i > 0 || to == null)) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        tile(n.x + dx, n.z + dz, n.y, style);
                    }
                }
            }
            int dir = to != null ? to.dir : n.dir;
            int px = dir < 2 ? 0 : 1;
            int pz = 1 - px;
            for (int side = -1; side <= 1; side++) {
                tile(n.x + side * px, n.z + side * pz, n.y, style);
            }
            goal(n.x, n.z, n.y);
        }
        for (int i = 1; i < way.size(); i++) {
            Node a = way.get(i - 1);
            Node b = way.get(i);
            if (b.jump || a.y == b.y) {
                continue;
            }
            boolean flight = i > 1 && !a.jump && way.get(i - 2).y != a.y
                    || i + 1 < way.size() && !way.get(i + 1).jump && way.get(i + 1).y != b.y;
            if (!flight) {
                continue; // one step up in a street needs no stairs
            }
            Node low = a.y < b.y ? a : b;
            int climbs = a.y < b.y ? b.dir : b.dir ^ 1;
            int px = b.dir < 2 ? 0 : 1;
            int pz = 1 - px;
            for (int side = -2; side <= 2; side++) {
                for (Node n : List.of(a, b)) {
                    int x = n.x + side * px;
                    int z = n.z + side * pz;
                    Key k = new Key(x, z, spot(x, z, n.y).layer);
                    if (Math.abs(side) == 2) {
                        rails.merge(k, n == low ? n.y + 1 : n.y, Math::max);
                    } else if (tiles.containsKey(k)) {
                        tiles.get(k).flight = true;
                        if (n == low) {
                            tiles.get(k).climbs = climbs;
                        }
                    }
                }
            }
        }
    }

    private void tile(int x, int z, int y, Style style) {
        Spot s = spot(x, z, y);
        Key k = new Key(x, z, s.layer);
        if (s.free && y + HEAD < s.lid && !tiles.containsKey(k) && !rails.containsKey(k)) {
            tiles.put(k, new Tile(y, style));
        }
    }

    // ---- the blocks ---------------------------------------------------------

    private ObraModel model() {
        Map<Pos, String> out = new LinkedHashMap<>();
        Map<Key, Integer> grounds = new HashMap<>();
        tiles.forEach((k, t) -> grounds.put(k, spot(k.x, k.z, t.y).ground));
        tiles.forEach((k, t) -> {
            int ground = grounds.get(k);
            boolean water = k.layer == 0 && terrain.water(k.x, k.z);
            boolean hangs = water || t.y - ground > FILL;
            boolean made = hangs || t.flight;
            String top = made ? trim.block : ObraPather.pickBlock(k.x, k.z, t.style);
            out.put(new Pos(k.x, t.y, k.z), top);
            for (int y = ground + 1; !hangs && y < t.y; y++) {
                out.put(new Pos(k.x, y, k.z), made ? trim.block : "dirt");
            }
            if (!hangs && !made && t.y > ground) {
                out.put(new Pos(k.x, ground, k.z), "dirt"); // no grass under it
            }
            for (int y = t.y + 1; y <= Math.max(t.y + HEAD, ground + 2); y++) {
                out.put(new Pos(k.x, y, k.z), ObraGrid.AIR);
            }
            if (t.climbs >= 0) {
                out.put(new Pos(k.x, t.y + 1, k.z), trim.stairs + "[facing=" + SIDES[t.climbs]
                        + ",half=bottom,shape=straight,waterlogged=false]");
            }
        });
        Map<Key, Integer> sides = new LinkedHashMap<>(rails);
        tiles.forEach((k, t) -> edges(k, t, sides));
        sides.forEach((k, y) -> rail(k, y, out));
        tiles.forEach((k, t) -> {
            if (k.layer == 0) {
                terrain.setGround(k.x, k.z, t.y);
                terrain.setRoad(k.x, k.z, true);
            }
            if (upper != null && k.layer < BRIDGE && (k.layer == 1 || terrain.lid(k.x, k.z) == null)) {
                upper.setGround(k.x, k.z, t.y);
                upper.setRoad(k.x, k.z, true);
            }
        });
        return ObraGrid.model(List.of(out));
    }

    /** A rail along whatever side of a street falls away. */
    private void edges(Key k, Tile t, Map<Key, Integer> sides) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Spot s = spot(k.x + dx, k.z + dz, t.y);
                Key n = new Key(k.x + dx, k.z + dz, s.layer);
                if (s.free && !tiles.containsKey(n) && !rails.containsKey(n)
                        && (s.water ? t.y > s.ground + 1 || !terrain.road(k.x, k.z) : t.y - s.ground >= DROP)) {
                    sides.merge(n, t.y, Math::max);
                }
            }
        }
    }

    private void rail(Key k, int y, Map<Pos, String> out) {
        Spot s = spot(k.x, k.z, y);
        if (s.ground > y) {
            return; // the hill itself is there
        }
        int down = y - s.ground > FILL || s.water ? y - 1 : s.ground + 1;
        for (int h = down; h <= y; h++) {
            out.put(new Pos(k.x, h, k.z), trim.block);
        }
        out.put(new Pos(k.x, y + 1, k.z), trim.wall);
        for (int h = y + 2; h <= y + HEAD - 1; h++) {
            out.put(new Pos(k.x, h, k.z), ObraGrid.AIR);
        }
        if (k.layer < BRIDGE && Math.floorMod(k.x + k.z, POSTS) == 0) {
            for (int h = s.ground + 1; h < down; h++) {
                out.put(new Pos(k.x, h, k.z), trim.block);
            }
        }
    }

    /** What only a street on pillars, a flight or its handrail is made of. */
    static boolean made(String state) {
        String name = ObraGrid.name(state);
        return Trim.ALL.stream().anyMatch(t -> t.block.equals(name) || t.wall.equals(name));
    }
}
