package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Wall around a town that follows its terrain: a walkway that never climbs more than one block per step,
 * open towers and four gatehouses. It goes round whatever is already occupied.
 * Stages are the north, east, south and west sides, then the sentry boxes at the gates and the armed towers.
 * Other looks of the same wall, such as {@link SeireiteiWalls}, change what is drawn on that frame.
 */
class ObraWalls {

    static final String ROUND = "redonda";
    static final String SQUARE = "quadrada";
    private static final int REACH = 4;
    /** Width of the slope on each side of a road that cuts into a hill. */
    private static final int BANK = 4;
    /** Half of the widest building there may be on the way. */
    private static final int WIDEST = 24;

    static final String CAPTAIN = "capitao";
    static final String GUARD = "guarda";
    static final String TOWER = "torre";
    /** Post that is not a person: the name on a gate, "letreiro stage|scale|text|x,y,z,yaw". */
    static final String SIGN = "letreiro";
    /** Where the road of a gate meets the ground on the town side: "estrada x,y,z,yaw". */
    static final String ROAD = "estrada";
    /** A gatehouse this close to a tower takes its place. */
    private static final int CROWDED = 13;
    private static final int BULGE = 5;        // half the width of a tower with its roof
    /** Style of {@link SeireiteiWalls}. */
    static final String SEIREITEI = "seireitei";

    /** Moves the gate of one side along the wall and widens it: half width 2 is five blocks. */
    record Gate(int shift, int halfWidth) {
    }

    /** {@code posts}: "capitao|guarda|torre x,y,z,yaw" for whoever works on the wall, and its signs. */
    /** {@code yielding}: columns where a tower sticks out, which it gives up for something that stands. */
    record Wall(ObraModel model, List<String> posts, Set<Long> yielding) {
    }

    record Column(int x, int z) {
    }

    record Opening(int dx, int dz, int x, int z, int half, int ground, int index) {
        /** Block {@code a} along the wall and {@code b} through it. */
        Column at(int a, int b) {
            return dx != 0 ? new Column(x + b, z + a) : new Column(x + a, z + b);
        }
    }

    private final int cx;
    private final int cz;
    final int r;
    final boolean round;
    final ObraTerrain terrain;
    private final ObraGrid grid = new ObraGrid();
    final Random random;
    private final Map<Column, Double> cells = new HashMap<>();
    private final Map<Column, Integer> hidden = new HashMap<>();
    private final Map<Long, Double> patches = new HashMap<>();
    private final int length;
    private final int[] top;
    private final List<Column> towers = new ArrayList<>();
    final List<Opening> openings = new ArrayList<>();
    private final List<String> posts = new ArrayList<>();

    ObraWalls(ObraTerrain terrain, int cx, int cz, int r, String shape) {
        this.terrain = terrain;
        this.cx = cx;
        this.cz = cz;
        this.r = r;
        this.round = ROUND.equals(shape);
        this.random = new Random(r * 7L + shape.length());
        this.length = (int) Math.round(round ? 2 * Math.PI * r : 8 * r);
        this.top = new int[length];
    }

    /** Radius of terrain that has to be known around the centre. */
    static int reach(int r) {
        return r + ObraGates.ROAD + 4;
    }

    static Wall generate(ObraTerrain terrain, int cx, int cz, int r, String shape, String style,
                         Map<String, Gate> gates) {
        ObraWalls w = SEIREITEI.equals(style) ? new SeireiteiWalls(terrain, cx, cz, r, shape)
                : new ObraWalls(terrain, cx, cz, r, shape);
        w.build(gates);
        List<Map<Pos, String>> stages = new ArrayList<>(w.finish());
        w.captain();
        w.signs();
        stages.add(w.added(() -> w.openings.forEach(w::sentries)));
        stages.add(w.added(() -> w.towers.forEach(w::arm)));
        return new Wall(ObraGrid.model(stages), w.posts, w.yielding());
    }

    /** Blocks that a drawing step puts on the finished wall. */
    private Map<Pos, String> added(Runnable step) {
        Map<Pos, String> before = new HashMap<>(grid.blocks);
        step.run();
        grid.blocks.keySet().removeIf(p -> !before.containsKey(p) && terrain.taken(p.x(), p.z()));
        grid.connect();
        Map<Pos, String> out = new HashMap<>(grid.blocks);
        out.entrySet().removeIf(e -> e.getValue().equals(before.get(e.getKey())));
        return out;
    }

    /** Height of the ground; under a building, that of the closest place without any. */
    final int ground(int x, int z) {
        return terrain.taken(x + cx, z + cz) ? hidden.computeIfAbsent(new Column(x, z), this::closestGround)
                : terrain.surface(x + cx, z + cz);
    }

    private int closestGround(Column c) {
        for (int far = 1; far <= WIDEST; far++) {
            for (int i = -far; i <= far; i++) {
                for (int[] step : new int[][]{{i, -far}, {i, far}, {-far, i}, {far, i}}) {
                    int x = c.x + cx + step[0];
                    int z = c.z + cz + step[1];
                    if (!terrain.taken(x, z)) {
                        return terrain.surface(x, z);
                    }
                }
            }
        }
        return terrain.surface(c.x + cx, c.z + cz);
    }

    final void set(int x, int y, int z, String state) {
        grid.set(x + cx, y, z + cz, state);
    }

    private void clear(int x, int y, int z) {
        grid.remove(x + cx, y, z + cz);
    }

    /** Trees give way from one height to another, where the wall has something to show. */
    final void open(int x, int z, int from, int to) {
        for (int y = Math.max(from, ground(x, z) + 1); y <= to; y++) {
            if (grid.get(x + cx, y, z + cz) == null) {
                set(x, y, z, ObraGrid.AIR);
            }
        }
    }

    private double norm(int x, int z) {
        return round ? Math.hypot(x, z) : Math.max(Math.abs(x), Math.abs(z));
    }

    /** Position along the wall. */
    private int index(int x, int z) {
        double at;
        if (round) {
            double angle = Math.atan2(z, x);
            at = (angle < 0 ? angle + 2 * Math.PI : angle) * r;
        } else if (x >= Math.abs(z) && x > 0) {
            at = Math.floorMod(z, 8 * r);
        } else if (z >= Math.abs(x)) {
            at = 2 * r - x;
        } else if (-x >= Math.abs(z)) {
            at = 4 * r - z;
        } else {
            at = 6 * r + x;
        }
        return Math.floorMod((int) Math.floor(at + 1e-3), length);
    }

    private int signedDelta(int from, int to) {
        int d = Math.floorMod(to - from, length);
        return d > length / 2 ? d - length : d;
    }

    private int distance(int a, int b) {
        int d = Math.abs(a - b);
        return Math.min(d, length - d);
    }

    /** Side of the town where this is, as in {@link ObraGrid#SIDES}; each one is a stage. */
    static int side(int x, int z) {
        return Math.abs(z) >= Math.abs(x) ? z < 0 ? 0 : 2 : x > 0 ? 1 : 3;
    }

    private double cell(int x, int z) {
        return cells.getOrDefault(new Column(x, z), 99.0);
    }

    final boolean water(int x, int z) {
        return terrain.water(x + cx, z + cz);
    }

    /** Side of the neighbour closest to the middle of the wall. */
    final int inward(int x, int z) {
        int best = 0;
        for (int d = 1; d < 4; d++) {
            if (Math.abs(cell(x + ObraGrid.STEP[d][0], z + ObraGrid.STEP[d][1]))
                    < Math.abs(cell(x + ObraGrid.STEP[best][0], z + ObraGrid.STEP[best][1]))) {
                best = d;
            }
        }
        return best;
    }

    private double patch(int a, int b) {
        return patches.computeIfAbsent(((long) Math.floorDiv(a, 4) << 32) ^ Math.floorDiv(b, 3) & 0xffffffffL,
                k -> random.nextDouble());
    }

    /** Block of the wall's faces: {@code i} is the position along it. */
    String masonry(int i, int y, int ground) {
        if (y <= ground + 3) {
            return random.nextDouble() < .15 ? "cracked_deepslate_bricks" : "deepslate_bricks";
        }
        double q = patch(i, y);
        double f = random.nextDouble();
        if (y < ground + 7 && q > .55) {
            return f < .7 ? "mossy_stone_bricks" : "stone_bricks";
        }
        if (q < .25) {
            return f < .5 ? "andesite" : "stone_bricks";
        }
        return f < .1 ? "cracked_stone_bricks" : "stone_bricks";
    }

    /** Colours of the banners and flags: the field and the band across it. */
    String[] colours() {
        return new String[]{"blue_wool", "yellow_wool"};
    }

    static String stairs(String name, int facing, String half) {
        return name + "[facing=" + ObraGrid.SIDES[facing] + ",half=" + half + "]";
    }

    private void build(Map<String, Gate> gates) {
        for (int x = -r - REACH; x <= r + REACH; x++) {
            for (int z = -r - REACH; z <= r + REACH; z++) {
                double e = norm(x, z) - r;
                if (Math.abs(e) <= 3.5) {
                    cells.put(new Column(x, z), e);
                }
            }
        }
        if (round) {
            for (int i = 0; i < 8; i++) {
                double a = Math.PI / 8 + i * Math.PI / 4;
                towers.add(new Column((int) Math.round(r * Math.cos(a)), (int) Math.round(r * Math.sin(a))));
            }
        } else {
            int half = Math.round(r / 2f);
            for (int a : new int[]{-1, 1}) {
                for (int b : new int[]{-1, 1}) {
                    towers.add(new Column(a * r, b * r));
                    towers.add(new Column(a * r, b * half));
                    towers.add(new Column(b * half, a * r));
                }
            }
        }
        for (int d = 0; d < 4; d++) {
            int dx = ObraGrid.STEP[d][0];
            int dz = ObraGrid.STEP[d][1];
            Gate g = gates.getOrDefault(ObraGrid.SIDES[d], new Gate(0, 2));
            int x = dx * r + (dx != 0 ? 0 : g.shift);
            int z = dz * r + (dx != 0 ? g.shift : 0);
            openings.add(new Opening(dx, dz, x, z, g.halfWidth, ground(x, z), index(x, z)));
        }
        towers.removeIf(t -> crowded(t, r, round, c -> terrain.taken(c.x + cx, c.z + cz)));
        towers.removeIf(t -> openings.stream().anyMatch(o -> distance(index(t.x, t.z), o.index) < CROWDED));
        walkway();
        body();
        anchorRoundParapets();
        towers.forEach(t -> tower(t.x, t.z));
        openings.forEach(this::gatehouse);
        for (Opening o : openings) {
            road(o, -1);
            road(o, 1);
        }
    }

    /** Height of the walkway: above the ground everywhere, level at towers and gates, one step at a time. */
    private void walkway() {
        java.util.Arrays.fill(top, Integer.MIN_VALUE / 2);
        cells.forEach((c, e) -> {
            if (Math.abs(e) <= 1.5) {
                int i = index(c.x, c.z);
                top[i] = Math.max(top[i], ground(c.x, c.z) + 8);
            }
        });
        for (Opening o : openings) {
            for (int i = 0; i < length; i++) {
                if (distance(i, o.index) <= o.half + 6) {
                    top[i] = Math.max(top[i], o.ground + 11);
                }
            }
        }
        for (int round = 0; round < 4; round++) {
            openings.forEach(o -> level(o.index, o.half + 6));
            towers.forEach(t -> level(index(t.x, t.z), 6));
            for (int i = 0; i < length * 2; i++) {
                int at = i % length;
                top[at] = Math.max(top[at], top[Math.floorMod(at - 1, length)] - 1);
            }
            for (int i = length * 2 - 1; i >= 0; i--) {
                int at = i % length;
                top[at] = Math.max(top[at], top[(at + 1) % length] - 1);
            }
        }
    }

    private void level(int at, int reach) {
        int max = Integer.MIN_VALUE;
        for (int d = -reach; d <= reach; d++) {
            max = Math.max(max, top[Math.floorMod(at + d, length)]);
        }
        for (int d = -reach; d <= reach; d++) {
            top[Math.floorMod(at + d, length)] = max;
        }
    }

    /** Everything between the towers and the gates. */
    void body() {
        java.util.function.BiPredicate<Integer, Integer> plain = (i, margin) ->
                towers.stream().allMatch(t -> distance(i, index(t.x, t.z)) > 5 + margin)
                        && openings.stream().allMatch(o -> distance(i, o.index) > o.half + 6 + margin);
        List<Column> ordered = new ArrayList<>(cells.keySet());
        ordered.sort(java.util.Comparator.<Column>comparingInt(c -> c.x).thenComparingInt(c -> c.z));
        for (Column c : ordered) {
            int x = c.x;
            int z = c.z;
            double e = cells.get(c);
            int g = ground(x, z);
            int i = index(x, z);
            int t = top[i];
            int k = i % 8;
            if (Math.abs(e) <= 1.5) {
                for (int y = g + 1; y < t; y++) {
                    set(x, y, z, masonry(i, y, g));
                }
                boolean middle = Math.abs(e) <= .5;
                set(x, t, z, middle ? "spruce_planks" : "polished_andesite");
                int stairDir = walkwayStairDir(x, z, e, t);
                if (stairDir >= 0) {
                    set(x, t + 1, z, stairs(middle ? "spruce_stairs" : "stone_brick_stairs", stairDir, "bottom"));
                }
            } else if (Math.abs(e) <= 2.5) {
                skin(x, z, e > 0, g, i, t, k, plain.test(i, 0), plain.test(i, 1));
            } else {
                foot(x, z, e > 0, g, t, plain.test(i, 1));
            }
        }
        for (Column c : ordered) {
            window(c, plain.test(index(c.x, c.z), 2));
        }
    }

    /**
     * Picks the sole tangential direction where the walkway rises by 1 block along the same radial lane.
     * Returns {@code -1} on corners or perpendicular steps so players get a flat landing instead of a twisted stair.
     */
    int walkwayStairDir(int x, int z, double e, int t) {
        int i = index(x, z);
        int found = -1;
        for (int d = 0; d < 4; d++) {
            int dx = ObraGrid.STEP[d][0];
            int dz = ObraGrid.STEP[d][1];
            int nx = x + dx;
            int nz = z + dz;
            double nextE = cell(nx, nz);
            if (Math.abs(nextE) > 1.5 || Math.abs(nextE - e) > 0.75) {
                continue;
            }
            int ni = index(nx, nz);
            if (top[ni] != t + 1) {
                continue;
            }
            int tang = signedDelta(i, ni);
            if (tang == 0) {
                continue; // radial step, not along the ring
            }
            int bx = nx + dx;
            int bz = nz + dz;
            if (Math.abs(cell(bx, bz)) > 1.5) {
                continue; // next step runs into a parapet or outer skin
            }
            int bi = index(bx, bz);
            int nextTang = signedDelta(ni, bi);
            if (nextTang == 0 || Integer.signum(nextTang) != Integer.signum(tang) || top[bi] < t + 1) {
                continue; // does not continue in the same tangential direction along the ring
            }
            if (Math.abs(cell(x - dx, z - dz)) > 1.5) {
                continue; // closed against a parapet or corner wall
            }
            if (found >= 0) {
                return -1; // corner landing: keep flat instead of forcing a curved stair
            }
            found = d;
        }
        return found;
    }

    /** One block further out than the outer layer: bushes at the foot of the wall. */
    void foot(int x, int z, boolean outside, int g, int t, boolean clear) {
        int d = inward(x, z);
        if (random.nextDouble() < .16 && clear && !water(x, z)
                && g == ground(x + ObraGrid.STEP[d][0], z + ObraGrid.STEP[d][1])) {
            set(x, g + 1, z, List.of("azalea_leaves", "oak_leaves", "flowering_azalea_leaves")
                    .get(random.nextInt(3)));
        }
    }

    /** Outer layer: plinth, buttresses, parapet, banners and ivy. */
    void skin(int x, int z, boolean outside, int g, int i, int t, int k, boolean plain, boolean clear) {
        int d = inward(x, z);
        boolean pillar = k < 2 && plain;
        for (int y = g + 1; y < Math.min(g + 3, t - 1); y++) {
            set(x, y, z, "deepslate_bricks");
        }
        if (g + 3 < t - 1) {
            int t1 = (d + 1) % 4;
            int t2 = (d + 3) % 4;
            int g1 = ground(x + ObraGrid.STEP[t1][0], z + ObraGrid.STEP[t1][1]);
            int g2 = ground(x + ObraGrid.STEP[t2][0], z + ObraGrid.STEP[t2][1]);
            boolean steep = Math.abs(g1 - g) >= 2 || Math.abs(g2 - g) >= 2 || Math.abs(g1 - g2) >= 2;
            set(x, g + 3, z, steep ? "deepslate_bricks" : stairs("deepslate_brick_stairs", d, "bottom"));
        }
        if (pillar) {
            for (int y = g + 3; y < t - 2; y++) {
                set(x, y, z, y == t - 3 ? "chiseled_stone_bricks" : y > g + 4 ? "polished_andesite"
                        : "deepslate_bricks");
            }
        }
        set(x, t - 1, z, stairs("stone_brick_stairs", d, "top"));
        set(x, t, z, "stone_bricks");
        if (!outside) {
            set(x, t + 1, z, "stone_brick_wall");
        } else {
            set(x, t + 1, z, pillar ? "polished_andesite" : "stone_bricks");
            if (pillar) {
                set(x, t + 2, z, "stone_brick_wall");
                if (k == 0) {
                    set(x, t + 3, z, "lantern");
                }
            } else if (k == 3 || k == 4 || k == 6) {
                set(x, t + 2, z, "stone_bricks");
                set(x, t + 3, z, "stone_brick_slab[type=bottom]");
            } else {
                set(x, t + 2, z, "stone_brick_slab[type=bottom]");
            }
        }
        if ((k == 4 || k == 5) && clear && outside && i / 8 % 2 == 0 && t - 7 > g + 4) {
            for (int y = t - 6; y < t - 1; y++) {
                set(x, y, z, colours()[y == t - 6 || y == t - 4 ? 1 : 0]);
            }
        } else if (!pillar && patch(i, 7) > .82 && t - 6 > g + 3) {
            for (int y = t - 3 - random.nextInt(4); y < t - 1; y++) {
                set(x, y, z, "oak_leaves");
            }
        }
    }

    /** On round walls, fills diagonal-only inner parapet gaps on the safe non-walkway corner. */
    private void anchorRoundParapets() {
        if (!round) {
            return;
        }
        Set<Column> inner = new HashSet<>();
        cells.forEach((c, e) -> {
            if (e < -1.5 && e >= -2.5) {
                int py = top[index(c.x, c.z)] + 1;
                if ("stone_brick_wall".equals(grid.get(c.x + cx, py, c.z + cz))) {
                    inner.add(c);
                }
            }
        });
        List<Column> orderedInner = inner.stream()
                .sorted(Comparator.comparingInt((Column c) -> c.x).thenComparingInt(c -> c.z))
                .toList();
        for (Column c : orderedInner) {
            int py = top[index(c.x, c.z)] + 1;
            boolean hasCardinal = false;
            for (int[] s : ObraGrid.STEP) {
                if (hasParapetAt(c.x + s[0], py, c.z + s[1])) {
                    hasCardinal = true;
                    break;
                }
            }
            if (hasCardinal) {
                continue;
            }
            for (int sx : new int[]{-1, 1}) {
                for (int sz : new int[]{-1, 1}) {
                    Column diag = new Column(c.x + sx, c.z + sz);
                    if (!inner.contains(diag)) {
                        continue;
                    }
                    int dy = top[index(diag.x, diag.z)] + 1;
                    if (Math.abs(dy - py) > 1) {
                        continue;
                    }
                    Column a = new Column(c.x + sx, c.z);
                    Column b = new Column(c.x, c.z + sz);
                    if (hasParapetAt(a.x, py, a.z) || hasParapetAt(b.x, py, b.z)) {
                        continue;
                    }
                    Column pick = Math.abs(cell(a.x, a.z)) >= Math.abs(cell(b.x, b.z)) ? a : b;
                    if (!cells.containsKey(pick) || Math.abs(cell(pick.x, pick.z)) <= 1.5
                            || !terrain.inside(pick.x + cx, pick.z + cz) || terrain.taken(pick.x + cx, pick.z + cz)) {
                        pick = pick == a ? b : a;
                    }
                    if (!cells.containsKey(pick) || Math.abs(cell(pick.x, pick.z)) <= 1.5
                            || !terrain.inside(pick.x + cx, pick.z + cz) || terrain.taken(pick.x + cx, pick.z + cz)) {
                        continue;
                    }
                    int anchorY = Math.max(py, dy);
                    if (grid.get(pick.x + cx, anchorY, pick.z + cz) != null) {
                        continue;
                    }
                    int g = ground(pick.x, pick.z);
                    for (int y = g + 1; y < anchorY; y++) {
                        if (grid.get(pick.x + cx, y, pick.z + cz) == null) {
                            set(pick.x, y, pick.z, y <= g + 3 ? "deepslate_bricks" : "stone_bricks");
                        }
                    }
                    set(pick.x, anchorY, pick.z, "stone_brick_wall");
                }
            }
        }
    }

    private boolean hasParapetAt(int x, int y, int z) {
        for (int dy = -1; dy <= 1; dy++) {
            String s = grid.get(x + cx, y + dy, z + cz);
            if (s != null && s.startsWith("stone_brick_wall")) {
                return true;
            }
        }
        return false;
    }

    /** Lit slit in the wall. */
    void window(Column c, boolean plain) {
        double e = Math.abs(cells.get(c));
        int g = ground(c.x, c.z);
        int i = index(c.x, c.z);
        int t = top[i];
        if (i % 16 != 12 || !plain || t - 5 <= g + 4 || e <= .5 || e > 1.5) {
            return;
        }
        int in = inward(c.x, c.z);
        int dx = ObraGrid.STEP[in][0];
        int dz = ObraGrid.STEP[in][1];
        if (Math.abs(cell(c.x + dx, c.z + dz)) >= e
                || grid.get(c.x - dx + cx, t - 4, c.z - dz + cz) != null) {
            return;
        }
        for (int y = t - 5; y <= t - 4; y++) {
            set(c.x, y, c.z, "iron_bars");
            set(c.x + dx, y, c.z + dz, "shroomlight");
        }
        set(c.x, t - 3, c.z, "chiseled_stone_bricks");
        set(c.x, t - 6, c.z, "chiseled_stone_bricks");
    }

    /** Hipped roof with upturned corners; returns the height right above it. */
    final int roof(int x0, int z0, int ax, int az, int y, int layers) {
        int k = 0;
        while (ax - k >= 0 && az - k >= 0 && k < layers) {
            for (int x = k - ax; x <= ax - k; x++) {
                for (int z = k - az; z <= az - k; z++) {
                    boolean edge = Math.max(Math.abs(x) - (ax - k), Math.abs(z) - (az - k)) == 0;
                    if (edge || k == layers - 1 || k == Math.min(ax, az)) {
                        set(x0 + x, y + k, z0 + z, "deepslate_tiles");
                    } else if (k < 2) {
                        set(x0 + x, y + k, z0 + z, k == 0 ? "dark_oak_planks" : "deepslate_tiles");
                    }
                }
            }
            k++;
        }
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                set(x0 + sx * ax, y + 1, z0 + sz * az, "deepslate_tile_slab[type=bottom]");
            }
        }
        return y + k;
    }

    /** Something stands where the tower sticks out of the wall on either side. Corners always have their tower. */
    private static boolean crowded(Column t, int r, boolean round, Predicate<Column> taken) {
        return bulge(t, r, round).stream().anyMatch(taken);
    }

    /** Columns of a tower that the wall alone would not take. */
    private static List<Column> bulge(Column t, int r, boolean round) {
        List<Column> out = new ArrayList<>();
        if (!round && Math.abs(t.x) == Math.abs(t.z)) {
            return out;
        }
        for (int x = t.x - BULGE; x <= t.x + BULGE; x++) {
            for (int z = t.z - BULGE; z <= t.z + BULGE; z++) {
                double far = round ? Math.hypot(x, z) : Math.max(Math.abs(x), Math.abs(z));
                if (Math.abs(far - r) >= 4) {
                    out.add(new Column(x, z));
                }
            }
        }
        return out;
    }

    /** The wall itself, without towers and gatehouses. */
    static void reserve(ObraTerrain terrain, int cx, int cz, int r, String shape) {
        for (int x = -r - 3; x <= r + 3; x++) {
            for (int z = -r - 3; z <= r + 3; z++) {
                double far = ROUND.equals(shape) ? Math.hypot(x, z) : Math.max(Math.abs(x), Math.abs(z));
                if (Math.abs(far - r) <= 3.5) {
                    terrain.take(cx + x, cz + z, cx + x, cz + z);
                }
            }
        }
    }

    /** Where the towers stick out; the wall does without a tower when something else stands there. */
    Set<Long> yielding() {
        Set<Long> out = new HashSet<>();
        towers.forEach(t -> bulge(t, r, round).forEach(c -> out.add(ObraTerraform.columnKey(c.x + cx, c.z + cz))));
        return out;
    }

    private void tower(int px, int pz) {
        int t = top[index(px, pz)];
        int in = 0;
        for (int d = 1; d < 4; d++) {
            if (norm(px + ObraGrid.STEP[d][0], pz + ObraGrid.STEP[d][1])
                    < norm(px + ObraGrid.STEP[in][0], pz + ObraGrid.STEP[in][1])) {
                in = d;
            }
        }
        int ia = ObraGrid.STEP[in][0];
        int ib = ObraGrid.STEP[in][1];
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                int gx = px + x;
                int gz = pz + z;
                int g = ground(gx, gz);
                for (int y = t - 1; y < t + 12; y++) {
                    clear(gx, y, gz);
                }
                if (Math.max(Math.abs(x), Math.abs(z)) <= 3) {
                    boolean corner = Math.abs(x) == 3 && Math.abs(z) == 3;
                    for (int y = g + 1; y < t; y++) {
                        set(gx, y, gz, corner ? y > g + 3 ? "dark_oak_log" : "deepslate_bricks"
                                : masonry(index(gx, gz) + x, y, g));
                    }
                    set(gx, t, gz, Math.max(Math.abs(x), Math.abs(z)) < 3 ? "spruce_planks" : "dark_oak_planks");
                } else {
                    towerSkirt(x, z, gx, gz, g, t);
                }
            }
        }
        for (int d = 0; d < 4; d++) {
            for (int y = t - 6; y <= t - 5; y++) {
                int x = px + ObraGrid.STEP[d][0] * 3;
                int z = pz + ObraGrid.STEP[d][1] * 3;
                if (y > ground(x, z) + 5) {
                    set(x, y, z, "iron_bars");
                    set(px + ObraGrid.STEP[d][0] * 2, y, pz + ObraGrid.STEP[d][1] * 2, "shroomlight");
                }
            }
        }
        for (int y = t - 8; y < t - 3; y++) {
            if (y > ground(px - ia * 4, pz - ib * 4) + 5) {
                set(px - ia * 4, y, pz - ib * 4, colours()[y == t - 8 ? 1 : 0]);
            }
        }
        set(px, towerRoof(px, pz, t + 5), pz, "lightning_rod[facing=up]");
        set(px, t + 4, pz, "dark_oak_planks");
        set(px, t + 3, pz, "lantern");
        ladder(px, pz, in, t);
    }

    /** Roof of a tower from this height up; returns the height right above it. The middle has no holes. */
    int towerRoof(int px, int pz, int y) {
        return roof(px, pz, 5, 5, y, 99);
    }

    private void towerSkirt(int x, int z, int gx, int gz, int g, int t) {
        int facing = Math.abs(x) == 4 ? x > 0 ? 3 : 1 : z > 0 ? 0 : 2;
        int least = Math.min(Math.abs(x), Math.abs(z));
        boolean corner = Math.abs(x) == Math.abs(z);
        for (int y = g + 1; y < t - 1; y++) {
            clear(gx, y, gz);
        }
        for (int y = g + 1; y < Math.min(g + 4, t - 2); y++) {
            set(gx, y, gz, "deepslate_bricks");
        }
        if (g + 4 < t - 2) {
            set(gx, g + 4, gz, stairs("deepslate_brick_stairs", facing, "bottom"));
        }
        if (corner || least % 2 == 1) {
            set(gx, t - 2, gz, stairs("polished_andesite_stairs", facing, "top"));
        }
        set(gx, t - 1, gz, "polished_andesite");
        set(gx, t, gz, "dark_oak_planks");
        if (corner || least == 2) {
            for (int y = t + 1; y < t + 5; y++) {
                set(gx, y, gz, corner || y == t + 4 ? "dark_oak_log" : y > t + 1 ? "dark_oak_fence"
                        : "dark_oak_planks");
            }
        } else {
            set(gx, t + 4, gz, "dark_oak_planks");
        }
        int outX = x == 4 ? 1 : x == -4 ? -1 : 0;
        int outZ = z == 4 ? 1 : z == -4 ? -1 : 0;
        if (least <= 1 && Math.abs(cell(gx + outX, gz + outZ)) > 1.5) {
            set(gx, t + 1, gz, "dark_oak_fence");
        }
    }

    /** Doorway on the town side and a ladder from the ground to the walkway. */
    private void ladder(int px, int pz, int in, int t) {
        int ia = ObraGrid.STEP[in][0];
        int ib = ObraGrid.STEP[in][1];
        int g = Math.min(ground(px + ia * 5, pz + ib * 5), t - 4);
        for (int y = g + 1; y <= t; y++) {
            set(px, y, pz, "ladder[facing=" + ObraGrid.SIDES[in] + "]");
            if (y < t) {
                set(px - ia, y, pz - ib, "stone_bricks");
            }
        }
        for (int k = 1; k < 6; k++) {
            set(px + ia * k, g + 1, pz + ib * k, ObraGrid.AIR);
            set(px + ia * k, g + 2, pz + ib * k, ObraGrid.AIR);
            if (k == 4) {
                set(px + ia * k, g + 3, pz + ib * k, "dark_oak_planks");
            }
            if (k < 5) {
                set(px + ia * k, g, pz + ib * k, "stone_bricks");
            }
        }
    }

    private void gatehouse(Opening o) {
        int t = top[o.index];
        int g = o.ground;
        int m = o.half;
        int w = m + 5;
        boolean alongZ = o.dx != 0;
        java.util.function.IntUnaryOperator depth = b -> alongZ ? b > 0 ? 3 : 1 : b > 0 ? 0 : 2;
        java.util.function.IntUnaryOperator across = a -> alongZ ? a > 0 ? 0 : 2 : a > 0 ? 3 : 1;
        for (int a = -w; a <= w; a++) {
            for (int b = -4; b <= 4; b++) {
                Column c = o.at(a, b);
                int low = Math.min(g, ground(c.x, c.z));
                for (int y = low - 1; y < t + 14; y++) {
                    clear(c.x, y, c.z);
                }
                boolean way = Math.abs(a) <= m;
                for (int y = low; y < t; y++) {
                    String block = gateBlock(a, b, y, g, t, m, w, way, depth.applyAsInt(b));
                    if (block != null) {
                        set(c.x, y, c.z, block);
                    }
                }
                set(c.x, t, c.z, Math.abs(b) <= 1 ? "spruce_planks" : "polished_andesite");
            }
        }
        for (int b = -4; b <= 4; b++) {
            for (int a : new int[]{-m, m}) {
                Column c = o.at(a, b);
                set(c.x, g + 7, c.z, stairs("dark_oak_stairs", (across.applyAsInt(a) + 2) % 4, "top"));
            }
            if (b % 4 == 0) {
                for (int a : new int[]{-m - 1, m + 1}) {
                    Column c = o.at(a, b);
                    for (int y = g + 1; y < g + 9; y++) {
                        set(c.x, y, c.z, "dark_oak_log");
                    }
                }
                for (int a = -m - 1; a <= m + 1; a++) {
                    Column c = o.at(a, b);
                    set(c.x, g + 8, c.z, "dark_oak_log[axis=" + (alongZ ? "z" : "x") + "]");
                }
            }
        }
        for (int a = -m; a <= m; a++) {
            Column c = o.at(a, 0);
            set(c.x, g + 6, c.z, "iron_bars");
            if (Math.abs(a) < m) {
                set(c.x, g + 7, c.z, "iron_bars");
            }
        }
        for (int b : new int[]{-2, 2}) {
            Column c = o.at(0, b);
            set(c.x, g + 7, c.z, "lantern");
            set(c.x, g + 8, c.z, "dark_oak_planks");
        }
        for (int b : new int[]{-4, 4}) {
            for (int a : new int[]{-m - 3, m + 3}) {
                Column c = o.at(a, b);
                for (int y = t - 7; y < t - 1; y++) {
                    set(c.x, y, c.z, gateColours(o)[y == t - 7 || y == t - 4 ? 1 : 0]);
                }
            }
            for (int a = -w; a <= w; a++) {
                Column c = o.at(a, b);
                set(c.x, t + 1, c.z, "stone_brick_wall");
            }
        }
        for (int a = -m - 1; a <= m + 1; a++) {
            for (int b = 5; b <= 8; b++) {
                for (int face : new int[]{-1, 1}) {
                    Column c = o.at(a, b * face);
                    open(c.x, c.z, g + 1, g + 11);
                }
            }
        }
        gateRoom(o, t, m + 3, alongZ, depth);
        gateFront(o);
    }

    // ---- roads through the gates --------------------------------------------

    /**
     * The road from one side of a gate to the ground there: steps down on a causeway, or up through a cutting whose
     * banks lean back. {@code face} is 1 on the outer side.
     */
    private void road(Opening o, int face) {
        int dx = o.dx * face;
        int dz = o.dz * face;
        ObraGates.Road road = ObraGates.road(terrain, o.x + cx, o.z + cz, dx, dz, o.half, o.ground);
        if (!road.arrives()) {
            return;
        }
        int away = ObraGrid.side(dx > 0 ? "east" : dx < 0 ? "west" : dz > 0 ? "south" : "north");
        int last = o.ground;
        for (int i = 0; i < road.heights().length; i++) {
            int far = ObraGates.DOOR + i;
            int h = road.heights()[i];
            for (int a = -o.half - 1; a <= o.half + 1; a++) {
                paving(roadside(o, face, a, far), a, far, h, h - last, Math.abs(a) > o.half, away);
            }
            for (int side : new int[]{-1, 1}) {
                rail(roadside(o, face, side * (o.half + 1), far), roadside(o, face, side * (o.half + 2), far),
                        Math.max(h, last), far);
                for (int j = 1; j <= BANK; j++) {
                    bank(roadside(o, face, side * (o.half + 1 + j), far), h + j);
                }
            }
            last = h;
        }
        if (face < 0) {
            Column end = roadside(o, face, 0, road.end() + 1);
            post(ROAD, end.x, last + 1, end.z, dx, dz);
        }
    }

    private static Column roadside(Opening o, int face, int a, int far) {
        return before(o, a, far * face);
    }

    private void paving(Column c, int a, int far, int h, int climb, boolean edge, int away) {
        int g = ground(c.x, c.z);
        for (int y = g + 1; y < h; y++) {
            set(c.x, y, c.z, edge ? masonry(far + 60, y, g) : "stone_bricks");
        }
        String stone = edge ? "polished_andesite" : Math.floorMod(a + far, 2) == 1 ? "stone_bricks" : "andesite";
        int top = h;
        if (climb > 0) {
            set(c.x, h, c.z, stairs("stone_brick_stairs", away, "bottom"));
        } else {
            set(c.x, h, c.z, stone);
            if (climb < 0) {
                top = h + 1;
                set(c.x, top, c.z, stairs("stone_brick_stairs", (away + 2) % 4, "bottom"));
            }
        }
        for (int y = top + 1; y <= Math.max(h + 7, g + 1); y++) {
            set(c.x, y, c.z, ObraGrid.AIR);
        }
    }

    /** Keeps people from falling off a causeway. */
    private void rail(Column edge, Column beyond, int h, int far) {
        if (h - ground(beyond.x, beyond.z) < 2) {
            return;
        }
        set(edge.x, h, edge.z, "polished_andesite");
        set(edge.x, h + 1, edge.z, "stone_brick_wall");
        if (far % 5 == 0) {
            set(edge.x, h + 2, edge.z, "lantern");
        }
    }

    /** The hill next to a cutting comes down to height {@code h}. */
    private void bank(Column c, int h) {
        int g = ground(c.x, c.z);
        if (g <= h || terrain.taken(c.x + cx, c.z + cz) || grid.get(c.x + cx, h, c.z + cz) != null) {
            return;
        }
        set(c.x, h, c.z, "grass_block");
        for (int y = h + 1; y <= g + 1; y++) {
            set(c.x, y, c.z, ObraGrid.AIR);
        }
    }

    String[] gateColours(Opening o) {
        return colours();
    }

    /** Whatever tells one gate from the others. */
    void gateFront(Opening o) {
    }

    /** Texts on the wall, once it is known what of it stands. */
    void signs() {
    }

    /**
     * Text that faces ({@code dx}, {@code dz}) on what is built at ({@code on.x}, {@code on.z}), if it is there and
     * nothing covers it.
     */
    final void sign(Column on, double scale, String text, double x, double y, double z, double dx, double dz) {
        int at = (int) Math.floor(y);
        if (grid.get(on.x + cx, at, on.z + cz) != null
                && ObraGrid.empty(grid.get((int) Math.round(x) + cx, at, (int) Math.round(z) + cz))) {
            posts.add(SIGN + " " + side(on.x, on.z) + "|" + scale + "|" + text + "|" + place(x, y, z, dx, dz));
        }
    }

    private String gateBlock(int a, int b, int y, int g, int t, int m, int w, boolean way, int facing) {
        int side = Math.abs(a);
        boolean face = Math.abs(b) == 4;
        if (way && g < y && y <= g + 7) {
            return ObraGrid.AIR;
        }
        if (face && (side == w || side == m + 1)) {
            return y > g + 3 ? "polished_andesite" : "deepslate_bricks";
        }
        if (face && y > g + 2 && y != t - 1 && !(way && y == g + 8)) {
            return y == g + 3 ? stairs("deepslate_brick_stairs", facing, "bottom") : null;
        }
        if (y == g && way) {
            return side == m ? "polished_andesite" : Math.floorMod(a + b, 2) == 1 ? "stone_bricks" : "andesite";
        }
        if (face && y == t - 1) {
            return stairs("stone_brick_stairs", facing, "top");
        }
        return masonry(a + 40, y, g);
    }

    /** Guard room over the gate with its double roof. */
    private void gateRoom(Opening o, int t, int cw, boolean alongZ, java.util.function.IntUnaryOperator depth) {
        for (int a = -cw; a <= cw; a++) {
            for (int b = -3; b <= 3; b++) {
                Column c = o.at(a, b);
                boolean end = Math.abs(a) == cw;
                boolean front = Math.abs(b) == 3;
                if (end && front) {
                    for (int y = t + 1; y < t + 5; y++) {
                        set(c.x, y, c.z, "dark_oak_log");
                    }
                }
                if (end || front) {
                    set(c.x, t + 5, c.z, "dark_oak_planks");
                }
                if (front && !end) {
                    set(c.x, t + 4, c.z, a % 2 != 0 ? "dark_oak_fence" : "spruce_trapdoor[facing="
                            + ObraGrid.SIDES[depth.applyAsInt(b)] + ",half=top,open=false]");
                }
            }
        }
        for (int a : new int[]{2 - cw, cw - 2}) {
            Column c = o.at(a, 0);
            set(c.x, t + 6, c.z, "dark_oak_planks");
            set(c.x, t + 5, c.z, "lantern");
        }
        roof(o.x, o.z, alongZ ? 5 : cw + 2, alongZ ? cw + 2 : 5, t + 6, 2);
        for (int a = 1 - cw; a < cw; a++) {
            for (int b = -2; b <= 2; b++) {
                Column c = o.at(a, b);
                boolean lit = Math.abs(b) == 2 && Math.abs(a) <= cw - 2 && Math.floorMod(a + cw, 2) == 0;
                set(c.x, t + 8, c.z, lit ? "shroomlight" : Math.abs(b) == 2 || Math.abs(a) == cw - 1
                        ? "stone_bricks" : "dark_oak_planks");
            }
        }
        int peak = roof(o.x, o.z, alongZ ? 4 : cw + 1, alongZ ? cw + 1 : 4, t + 9, 99);
        for (int a : new int[]{3 - cw, cw - 3}) {
            Column c = o.at(a, 0);
            set(c.x, peak, c.z, "lightning_rod[facing=up]");
        }
    }

    // ---- people and weapons -------------------------------------------------

    /** Block {@code a} along the wall and {@code b} out of the gate, negative towards the town. */
    private static Column before(Opening o, int a, int b) {
        return o.at(a, b * (o.dx + o.dz));
    }

    private void post(String role, double x, double y, double z, int dx, int dz) {
        posts.add(role + " " + place(x, y, z, dx, dz));
    }

    private String place(double x, double y, double z, double dx, double dz) {
        long yaw = Math.floorMod(Math.round(Math.toDegrees(Math.atan2(-dx, dz))), 360L);
        return String.format(Locale.ROOT, "%s,%s,%s,%d", hundredth(x + cx + .5), hundredth(y),
                hundredth(z + cz + .5), yaw);
    }

    private static double hundredth(double value) {
        return Math.round(value * 100) / 100.0;
    }

    /** He waits on the town side of the gate that is easiest to reach. */
    private void captain() {
        List<Opening> near = new ArrayList<>(openings);
        near.sort(java.util.Comparator.comparingInt(o -> Math.abs(o.ground - ground(0, 0))));
        for (Opening o : near) {
            for (int b = -6; b >= -8; b--) {
                for (int a : new int[]{o.half + 2, -o.half - 2, o.half + 3, -o.half - 3}) {
                    Column c = before(o, a, b);
                    if (!terrain.taken(c.x + cx, c.z + cz) && !terrain.water(c.x + cx, c.z + cz)
                            && Math.abs(ground(c.x, c.z) - o.ground) < 4
                            && grid.get(c.x + cx, ground(c.x, c.z) + 1, c.z + cz) == null) {
                        post(CAPTAIN, c.x, ground(c.x, c.z) + 1, c.z, -o.dx, -o.dz);
                        return;
                    }
                }
            }
        }
    }

    /** A roofed post on each side of the road, with a brazier in front. */
    private void sentries(Opening o) {
        int out = ObraGrid.side(o.dx > 0 ? "east" : o.dx < 0 ? "west" : o.dz > 0 ? "south" : "north");
        String inwards = ObraGrid.SIDES[(out + 2) % 4];
        for (int side : new int[]{-1, 1}) {
            int from = o.half + 2;
            boolean free = true;
            for (int a = from - 1; a <= from + 2; a++) {
                for (int b = 5; b <= 8; b++) {
                    Column c = before(o, a * side, b);
                    free &= !terrain.taken(c.x + cx, c.z + cz) && Math.abs(ground(c.x, c.z) - o.ground) < 7;
                }
            }
            if (!free) {
                continue;
            }
            int g = o.ground; // never lower than the ground he looks over
            for (int b = 7; b <= 9; b++) {
                Column c = before(o, (from + 1) * side, b);
                g = Math.clamp(ground(c.x, c.z), g, o.ground + 6);
            }
            for (int a = from - 1; a <= from + 2; a++) {
                for (int b = 5; b <= 8; b++) {
                    Column c = before(o, a * side, b);
                    boolean box = a >= from && b < 7;
                    boolean fire = a == from - 1 && b == 8;
                    if (!box && !fire) {
                        continue;
                    }
                    for (int y = terrain.floor(c.x + cx, c.z + cz) + 1; y < g; y++) {
                        set(c.x, y, c.z, masonry(a + 80, y, g - 3));
                    }
                    set(c.x, g, c.z, fire ? "deepslate_bricks" : "polished_andesite");
                    for (int y = g + 1; y < g + 7; y++) {
                        set(c.x, y, c.z, ObraGrid.AIR);
                    }
                    if (fire) {
                        set(c.x, g + 1, c.z, "deepslate_brick_wall");
                        set(c.x, g + 2, c.z, "polished_andesite");
                        set(c.x, g + 3, c.z, "campfire[lit=true]");
                        continue;
                    }
                    boolean end = a != from + 1;
                    if (end && b == 6) {
                        set(c.x, g + 1, c.z, "dark_oak_fence");
                        set(c.x, g + 2, c.z, "dark_oak_fence");
                        set(c.x, g + 3, c.z, "dark_oak_planks");
                    } else if (b == 6) {
                        set(c.x, g + 3, c.z, "spruce_trapdoor[facing=" + ObraGrid.SIDES[out]
                                + ",half=top,open=true]");
                    } else if (end) {
                        set(c.x, g + 1, c.z, a == from ? "dark_oak_planks" : "barrel[facing=up]");
                        set(c.x, g + 2, c.z, a == from ? "dark_oak_planks" : "potted_fern");
                        set(c.x, g + 3, c.z, "dark_oak_planks");
                    } else {
                        set(c.x, g + 3, c.z, "lantern[hanging=true]");
                    }
                    set(c.x, g + 4, c.z, b == 5 ? "deepslate_tiles"
                            : "deepslate_tile_stairs[facing=" + inwards + ",half=bottom]");
                }
            }
            Column guard = before(o, (from + 1) * side, 6);
            post(GUARD, guard.x, g + 1, guard.z, o.dx, o.dz);
        }
    }

    /** A ballista that looks away from the town, its bolts, and a flag on the roof. */
    private void arm(Column tower) {
        int px = tower.x;
        int pz = tower.z;
        if (grid.get(px + cx, top[index(px, pz)] + 3, pz + cz) == null) {
            return; // something of a player's stands here instead
        }
        int t = top[index(px, pz)];
        int out = 0;
        for (int d = 1; d < 4; d++) {
            if (norm(px + ObraGrid.STEP[d][0], pz + ObraGrid.STEP[d][1])
                    > norm(px + ObraGrid.STEP[out][0], pz + ObraGrid.STEP[out][1])) {
                out = d;
            }
        }
        int ox = ObraGrid.STEP[out][0];
        int oz = ObraGrid.STEP[out][1];
        int sx = -oz;
        int sz = ox;
        String axis = ox != 0 ? "x" : "z";
        set(px + ox * 2, t + 1, pz + oz * 2, "stone_brick_wall");
        set(px + ox * 2, t + 2, pz + oz * 2, "stripped_dark_oak_log[axis=" + axis + "]");
        set(px + ox * 3, t + 2, pz + oz * 3, "stripped_dark_oak_log[axis=" + axis + "]");
        set(px + ox * 4, t + 2, pz + oz * 4, "lightning_rod[facing=" + ObraGrid.SIDES[out] + "]");
        for (int side : new int[]{-1, 1}) {
            set(px + ox * 3 + sx * side, t + 2, pz + oz * 3 + sz * side, "dark_oak_fence");
            set(px + ox * 2 + sx * side * 2, t + 2, pz + oz * 2 + sz * side * 2, "dark_oak_fence");
            set(px + ox * 3 + sx * side * 2, t + 2, pz + oz * 3 + sz * side * 2, "dark_oak_fence");
            set(px + ox * 2 + sx * side, t + 2, pz + oz * 2 + sz * side,
                    "iron_chain[axis=" + (ox != 0 ? "z" : "x") + "]");
        }
        set(px - ox * 2 + sx * 2, t + 1, pz - oz * 2 + sz * 2, "barrel[facing=up]");
        set(px - ox * 2 + sx * 2, t + 2, pz - oz * 2 + sz * 2, "barrel[facing=up]");
        set(px - ox * 2 - sx * 2, t + 1, pz - oz * 2 - sz * 2, "fletching_table");
        int peak = t + 5;
        while (grid.get(px + cx, peak, pz + cz) != null && !grid.get(px + cx, peak, pz + cz).startsWith("lightning_rod")) {
            peak++;
        }
        for (int y = peak; y < peak + 4; y++) {
            set(px, y, pz, "dark_oak_fence");
        }
        for (int i = 1; i <= 3; i++) {
            set(px + sx * i, peak + 3, pz + sz * i, colours()[0]);
            if (i < 3) {
                set(px + sx * i, peak + 2, pz + sz * i, colours()[i == 1 ? 1 : 0]);
            }
        }
        post(TOWER, px + ox * 5, t + 2.5, pz + oz * 5, ox, oz); // in front of the bolt, where nothing is in the way
    }

    private List<Map<Pos, String>> finish() {
        grid.blocks.keySet().removeIf(p -> terrain.taken(p.x(), p.z()));
        dropLoosePieces();
        // on a lake the wall stands on the bottom
        Map<Column, Integer> lowest = new HashMap<>();
        grid.blocks.forEach((p, state) -> {
            if (!state.equals(ObraGrid.AIR) && !state.contains("leaves")) {
                lowest.merge(new Column(p.x(), p.z()), p.y(), Math::min);
            }
        });
        lowest.forEach((c, y) -> {
            int surf = terrain.surface(c.x, c.z);
            if (terrain.water(c.x, c.z) && y <= surf + 2) {
                for (int d = y - 1; d > terrain.floor(c.x, c.z); d--) {
                    grid.set(c.x, d, c.z, (c.x + d + c.z) % 6 != 0 ? "stone_bricks" : "mossy_stone_bricks");
                }
            } else if (!terrain.water(c.x, c.z) && y <= surf + 2) {
                int minNb = surf;
                for (int[] step : ObraGrid.STEP) {
                    int nx = c.x + step[0];
                    int nz = c.z + step[1];
                    if (terrain.inside(nx, nz) && !terrain.taken(nx, nz)) {
                        minNb = Math.min(minNb, terrain.surface(nx, nz));
                    }
                }
                if (minNb <= surf - 2) {
                    int skirtBottom = Math.max(minNb, surf - 6);
                    for (int d = Math.min(y - 1, surf); d >= skirtBottom; d--) {
                        grid.set(c.x, d, c.z, "deepslate_bricks");
                    }
                }
            }
        });
        grid.slopeRoof(Map.of("deepslate_tiles", "deepslate_tile_stairs"));
        grid.connect();
        Map<Column, int[]> spans = new HashMap<>();
        grid.blocks.keySet().forEach(p -> spans.merge(new Column(p.x(), p.z()), new int[]{p.y(), p.y()},
                (a, b) -> new int[]{Math.min(a[0], b[0]), Math.max(a[1], b[1])}));
        spans.forEach((c, span) -> { // trees and slopes in the way
            for (int y = Math.max(span[0], terrain.surface(c.x, c.z) + 1); y <= span[1] + 3; y++) {
                grid.blocks.putIfAbsent(new Pos(c.x, y, c.z), ObraGrid.AIR);
            }
        });
        List<Map<Pos, String>> stages = List.of(new HashMap<>(), new HashMap<>(), new HashMap<>(), new HashMap<>());
        grid.blocks.forEach((p, state) -> {
            int x = p.x() - cx;
            int z = p.z() - cz;
            stages.get(side(x, z)).put(p, state);
        });
        return stages;
    }

    /** Going round other buildings can leave a few columns standing alone. */
    private void dropLoosePieces() {
        Set<Column> left = new HashSet<>();
        grid.blocks.forEach((p, state) -> {
            if (!state.equals(ObraGrid.AIR)) {
                left.add(new Column(p.x(), p.z()));
            }
        });
        Set<Column> drop = new HashSet<>();
        while (!left.isEmpty()) {
            Column first = left.iterator().next();
            left.remove(first);
            Collection<Column> piece = new ArrayList<>(List.of(first));
            Deque<Column> queue = new ArrayDeque<>(piece);
            while (!queue.isEmpty()) {
                Column c = queue.poll();
                for (int i = -1; i <= 1; i++) {
                    for (int j = -1; j <= 1; j++) {
                        Column n = new Column(c.x + i, c.z + j);
                        if (left.remove(n)) {
                            piece.add(n);
                            queue.add(n);
                        }
                    }
                }
            }
            if (piece.size() < 40) {
                drop.addAll(piece);
            }
        }
        grid.blocks.keySet().removeIf(p -> drop.contains(new Column(p.x(), p.z())));
    }
}
