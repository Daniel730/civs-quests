package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * The last touch on a town once every building and street is in its place: terraces in the air lose their straight
 * edge and get a parapet, bare earth grows over or turns into rock, and trees, flowers and lamps fill what is empty.
 * It changes nothing that somebody built, and nothing that a street or a door needs.
 */
final class ObraFinish {

    /** {@code SAND}: ground that stays as it is; {@code RAIL}: of a street; {@code FARM}: needs the sky; {@code LIGHT}: shines, whoever put it there. */
    enum Kind { AIR, PLANT, GRASS, DIRT, ROCK, SAND, WOOD, WATER, ROAD, RAIL, FARM, LIGHT, BUILT }

    interface Land {
        Kind at(int x, int y, int z);

        /** Something built that is no floor, such as the edge of a roof. */
        default boolean roof(int x, int y, int z) {
            return false;
        }

        /** Streets that join doors that are cut off with the others. */
        default Map<Pos, String> streets(List<Pos> cut, List<Pos> met) {
            return Map.of();
        }
    }

    /** {@code quiet}: columns where nothing gets put on the ground, such as plots, doors and the plaza; {@code doors}: the ground in front of them. */
    record Box(int x0, int y0, int z0, int x1, int y1, int z1, LongPredicate within, LongPredicate quiet,
               List<Pos> doors) {
    }

    private static final int[][] AROUND = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}, {-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
    /** How far under a roof or a ledge one still is outside. */
    private static final int SHADE = 16;
    /** A sheet of ground with this much air below is a terrace, when it is this large. */
    private static final int THICKEST = 14;
    private static final int GAP = 6;
    private static final int TERRACE = 40;
    /** Room that stays above what is below a wider terrace: ground, and somebody's work. */
    private static final int HEAD = 8;
    private static final int HIGH = 12;
    private static final int REACH = 4;
    private static final int TRENCH = 6;
    /** Falling this deep hurts. */
    private static final int DROP = 4;
    private static final int PIT = 160;
    private static final int WAVE = 10;
    private static final int DENT = 8;
    private static final int DENT_DEEP = 4;
    private static final int NEEDLE = 3;
    private static final int NEEDLE_HIGH = 10;
    /** Flat rock of this size is a floor and no ledge. */
    private static final int BARE = 12;
    /** A rail may send people round this many blocks, no more. */
    private static final int DETOUR = 8;
    /** A bay in the edge of a terrace that is this wide at most both ways gets closed. */
    private static final int BAY = 16;
    /** Room over the ground below a bay or a cut. */
    private static final int LOW = 5;
    /** Shorter pieces of parapet are only posts that lead nowhere. */
    private static final int SHORT = 3;
    private static final int POSTS = 7;
    private static final int LAMP = 9;
    private static final int TREES = 7;
    private static final List<String> FLOWERS = List.of("pink_petals[flower_amount=4]", "azure_bluet", "oxeye_daisy",
            "cornflower", "allium", "pink_petals[flower_amount=3]");

    private final Box box;
    private final Land land;
    private final ObraWays.Trim trim;
    private final int wide;
    private final int deep;
    private final int tall;
    private final Kind[] kinds;
    /** Steps from the sky plus one; 0 where no daylight comes. */
    private final byte[] open;
    private final Map<Pos, String> out = new LinkedHashMap<>();
    /** Where people walk from door to door; nothing may stand there. */
    private Set<Pos> ways = Set.of();
    /** Columns of the terraces with how high they are. */
    private final Map<Long, Integer> terraces = new LinkedHashMap<>();

    private ObraFinish(Box box, Land land, ObraWays.Trim trim) {
        this.box = box;
        this.land = land;
        this.trim = trim;
        wide = box.x1 - box.x0 + 1;
        deep = box.z1 - box.z0 + 1;
        tall = box.y1 - box.y0 + 1;
        kinds = new Kind[wide * deep * tall];
        open = new byte[kinds.length];
        for (int x = box.x0; x <= box.x1; x++) {
            for (int z = box.z0; z <= box.z1; z++) {
                for (int y = box.y0; y <= box.y1; y++) {
                    kinds[index(x, y, z)] = land.at(x, y, z);
                }
            }
        }
    }

    Land land() {
        return land;
    }

    static Map<Pos, String> plan(Box box, Land land, ObraWays.Trim trim) {
        ObraFinish f = new ObraFinish(box, land, trim);
        f.daylight();
        f.pits();
        f.bumps();
        f.dents();
        f.ways = new ObraTrails(f, box).run();
        f.daylight();
        f.dents();
        f.terraces();
        f.widen();
        f.daylight();
        f.crust();
        f.mounds();
        f.faces();
        Set<Pos> walked = f.walked();
        f.parapets(walked);
        f.rails(walked);
        f.lamps();
        f.trees();
        f.meadow();
        f.hold();
        ObraGrid grid = new ObraGrid();
        grid.blocks.putAll(f.out);
        grid.connect();
        return new LinkedHashMap<>(grid.blocks);
    }

    // ---- the grid -----------------------------------------------------------

    private int index(int x, int y, int z) {
        return ((x - box.x0) * deep + z - box.z0) * tall + y - box.y0;
    }

    boolean inside(int x, int y, int z) {
        return x >= box.x0 && x <= box.x1 && z >= box.z0 && z <= box.z1 && y >= box.y0 && y <= box.y1;
    }

    /** Beyond the box there is rock, so that nothing happens at its border. */
    Kind at(int x, int y, int z) {
        return inside(x, y, z) ? kinds[index(x, y, z)] : y > box.y1 ? Kind.AIR : Kind.ROCK;
    }

    void set(int x, int y, int z, String state, Kind kind) {
        if (inside(x, y, z) && box.within.test(ObraTerraform.columnKey(x, z)) && !theirs(at(x, y, z))) {
            kinds[index(x, y, z)] = kind;
            out.put(new Pos(x, y, z), state);
        }
    }

    private static boolean theirs(Kind k) {
        return k == Kind.BUILT || k == Kind.ROAD || k == Kind.FARM || k == Kind.LIGHT;
    }

    static boolean firm(Kind k) {
        return k == Kind.GRASS || k == Kind.DIRT || k == Kind.ROCK || k == Kind.SAND || k == Kind.ROAD
                || k == Kind.BUILT || k == Kind.FARM;
    }

    private static boolean soil(Kind k) {
        return k == Kind.GRASS || k == Kind.DIRT;
    }

    static boolean clear(Kind k) {
        return k == Kind.AIR || k == Kind.PLANT;
    }

    private boolean lit(int x, int y, int z) {
        return y > box.y1 || inside(x, y, z) && open[index(x, y, z)] > 0;
    }

    private boolean sky(int x, int y, int z) {
        return y > box.y1 || inside(x, y, z) && open[index(x, y, z)] == 1;
    }

    /** One stands on it, outside. */
    boolean floor(int x, int y, int z) {
        return firm(at(x, y, z)) && !firm(at(x, y + 1, z)) && !firm(at(x, y + 2, z)) && lit(x, y + 1, z);
    }

    /** Highest ground of the column under the sky, trees aside. */
    int top(int x, int z) {
        for (int y = box.y1; y >= box.y0; y--) {
            if (firm(at(x, y, z)) || at(x, y, z) == Kind.WATER || at(x, y, z) == Kind.RAIL) {
                return y;
            }
        }
        return box.y0;
    }

    /** How deep one falls from {@code y} in this column; 0 when something stands in the way. */
    private int drop(int x, int y, int z) {
        if (!inside(x, y, z) || firm(at(x, y + 1, z)) || at(x, y + 1, z) == Kind.RAIL) {
            return 0;
        }
        int d = 0;
        while (y - d > box.y0 && !firm(at(x, y - d, z)) && at(x, y - d, z) != Kind.WATER) {
            d++;
        }
        return d;
    }

    void daylight() {
        Arrays.fill(open, (byte) 0);
        Deque<int[]> queue = new ArrayDeque<>();
        for (int x = box.x0; x <= box.x1; x++) {
            for (int z = box.z0; z <= box.z1; z++) {
                for (int y = box.y1; y >= box.y0 && !firm(at(x, y, z)); y--) {
                    open[index(x, y, z)] = 1;
                    queue.add(new int[]{x, y, z});
                }
            }
        }
        while (!queue.isEmpty()) {
            int[] c = queue.poll();
            byte next = (byte) (open[index(c[0], c[1], c[2])] + 1);
            for (int d = 0; d < 6 && next <= SHADE; d++) {
                int x = c[0] + (d < 4 ? AROUND[d][0] : 0);
                int y = c[1] + (d == 4 ? 1 : d == 5 ? -1 : 0);
                int z = c[2] + (d < 4 ? AROUND[d][1] : 0);
                if (inside(x, y, z) && open[index(x, y, z)] == 0 && !firm(at(x, y, z))) {
                    open[index(x, y, z)] = next;
                    queue.add(new int[]{x, y, z});
                }
            }
        }
    }

    /** Whether something of these kinds is this close, up to {@code up} blocks over the ground and two below. */
    boolean near(int x, int y, int z, int reach, int up, Set<Kind> what) {
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                for (int dy = -2; dy <= up; dy++) {
                    if (inside(x + dx, y + dy, z + dz) && what.contains(at(x + dx, y + dy, z + dz))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static final Set<Kind> USED = Set.of(Kind.BUILT, Kind.ROAD, Kind.RAIL, Kind.FARM);
    private static final Set<Kind> STREET = Set.of(Kind.ROAD);
    private static final Set<Kind> WORK = Set.of(Kind.BUILT, Kind.FARM);

    /** A number between 0 and 1 that is always the same for the same column. */
    static double chance(int x, int z, int salt) {
        long h = x * 341873128712L + z * 132897987541L + salt * 42317861L;
        h = (h ^ (h >>> 31)) * 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 29)) * 0xBF58476D1CE4E5B9L;
        return ((h ^ (h >>> 32)) & 0xffffff) / (double) 0x1000000;
    }

    // ---- the ground ---------------------------------------------------------

    /** The hollow that a building leaves behind, one block deep, gets level with the ground around it. */
    private void pits() {
        Set<Pos> seen = new java.util.HashSet<>();
        for (int x = box.x0 + 1; x < box.x1; x++) {
            for (int z = box.z0 + 1; z < box.z1; z++) {
                for (int y = box.y0 + 1; y < box.y1 - 2; y++) {
                    if (soil(at(x, y, z)) && floor(x, y, z) && !seen.contains(new Pos(x, y, z))) {
                        pit(x, y, z, seen);
                    }
                }
            }
        }
    }

    private void pit(int x0, int y, int z0, Set<Pos> seen) {
        List<Pos> all = new ArrayList<>(List.of(new Pos(x0, y, z0)));
        seen.add(all.get(0));
        boolean closed = true;
        for (int i = 0; i < all.size(); i++) {
            Pos p = all.get(i);
            closed &= !near(p.x(), y, p.z(), 1, 1, USED);
            for (int d = 0; d < 4; d++) {
                Pos n = new Pos(p.x() + AROUND[d][0], y, p.z() + AROUND[d][1]);
                if (soil(at(n.x(), y, n.z())) && floor(n.x(), y, n.z())) {
                    if (seen.add(n)) {
                        all.add(n);
                    }
                } else {
                    closed &= firm(at(n.x(), y + 1, n.z()));
                }
            }
        }
        if (closed && all.size() <= PIT) {
            all.forEach(p -> {
                set(p.x(), y, p.z(), "dirt", Kind.DIRT);
                set(p.x(), y + 1, p.z(), "grass_block", Kind.GRASS);
            });
        }
    }

    /** A small hole, however deep, that is closed in all around: nobody can use it, and one trips over it. */
    private void dents() {
        for (int go = 0; go < DENT_DEEP; go++) {
            Set<Pos> seen = new java.util.HashSet<>();
            for (int x = box.x0 + 1; x < box.x1; x++) {
                for (int z = box.z0 + 1; z < box.z1; z++) {
                    int y = top(x, z);
                    if (earth(at(x, y, z)) && !seen.contains(new Pos(x, y, z))) {
                        dent(x, y, z, seen);
                    }
                }
            }
        }
    }

    private void dent(int x0, int y, int z0, Set<Pos> seen) {
        List<Pos> all = new ArrayList<>(List.of(new Pos(x0, y, z0)));
        seen.add(all.get(0));
        int land = 0;
        int built = 0;
        for (int i = 0; i < all.size(); i++) {
            Pos p = all.get(i);
            if (all.size() > DENT || !clear(at(p.x(), y + 1, p.z())) || !clear(at(p.x(), y + 2, p.z()))
                    || box.quiet.test(ObraTerraform.columnKey(p.x(), p.z()))) {
                return;
            }
            for (int d = 0; d < 4; d++) {
                Pos n = new Pos(p.x() + AROUND[d][0], y, p.z() + AROUND[d][1]);
                Kind side = at(n.x(), y + 1, n.z());
                if (firm(side) && side != Kind.FARM) {
                    land += side == Kind.BUILT ? 0 : 1;
                    built += side == Kind.BUILT ? 1 : 0;
                } else if (!earth(at(n.x(), y, n.z())) || top(n.x(), n.z()) != y) {
                    return;
                } else if (seen.add(n)) {
                    all.add(n);
                }
            }
        }
        if (land > built) { // else it is the light well or the yard of a building
            all.forEach(p -> {
                set(p.x(), y, p.z(), "dirt", Kind.DIRT);
                set(p.x(), y + 1, p.z(), "grass_block", Kind.GRASS);
            });
        }
    }

    /** Lone cubes and thin needles of ground that stick out of the land go down to it. */
    private void bumps() {
        Set<Pos> seen = new java.util.HashSet<>();
        for (int x = box.x0 + 1; x < box.x1; x++) {
            for (int z = box.z0 + 1; z < box.z1; z++) {
                int y = top(x, z);
                if (!earth(at(x, y, z)) || !seen.add(new Pos(x, y, z))) {
                    continue;
                }
                List<Pos> all = new ArrayList<>(List.of(new Pos(x, y, z)));
                int beside = box.y0;
                boolean alone = true;
                for (int i = 0; i < all.size() && alone; i++) {
                    Pos p = all.get(i);
                    alone = all.size() <= NEEDLE && clear(at(p.x(), y + 1, p.z()))
                            && !box.quiet.test(ObraTerraform.columnKey(p.x(), p.z()));
                    for (int d = 0; d < 4 && alone; d++) {
                        Pos n = new Pos(p.x() + AROUND[d][0], y, p.z() + AROUND[d][1]);
                        Kind side = at(n.x(), y, n.z());
                        int high = top(n.x(), n.z());
                        if (high == y && earth(side)) {
                            if (seen.add(n)) {
                                all.add(n);
                            }
                        } else if (high >= y || !clear(side)) {
                            alone = false;
                        } else {
                            beside = Math.max(beside, high);
                        }
                    }
                }
                if (!alone || y - beside > NEEDLE_HIGH || all.stream().anyMatch(p ->
                        near(p.x(), p.y(), p.z(), 1, 2, Set.of(Kind.BUILT, Kind.RAIL, Kind.FARM)))) {
                    continue;
                }
                for (Pos p : all) {
                    for (int k = y + 1; k > beside; k--) {
                        if (k <= y && !earth(at(p.x(), k, p.z()))) {
                            break;
                        }
                        if (at(p.x(), k, p.z()) != Kind.AIR) {
                            set(p.x(), k, p.z(), ObraGrid.AIR, Kind.AIR);
                        }
                    }
                }
            }
        }
    }

    /** Bare rock that lies flat between the green gets the same earth as the rest, also below an upper floor. */
    private void crust() {
        Set<Pos> seen = new java.util.HashSet<>();
        for (int x = box.x0 + 1; x < box.x1; x++) {
            for (int z = box.z0 + 1; z < box.z1; z++) {
                for (int y = box.y0 + 1; y < box.y1; y++) {
                    if (stone(x, y, z) && seen.add(new Pos(x, y, z))) {
                        crust(new Pos(x, y, z), seen);
                    }
                }
            }
        }
    }

    private boolean stone(int x, int y, int z) {
        return at(x, y, z) == Kind.ROCK && floor(x, y, z) && clear(at(x, y + 1, z)) && !firm(at(x, y + 3, z));
    }

    private void crust(Pos start, Set<Pos> seen) {
        List<Pos> all = new ArrayList<>(List.of(start));
        boolean green = false;
        for (int i = 0; i < all.size(); i++) {
            for (int d = 0; d < 4; d++) {
                Pos n = beside(all.get(i), d);
                for (int dy = -1; dy <= 1; dy++) {
                    green |= soil(at(n.x(), n.y() + dy, n.z())) && floor(n.x(), n.y() + dy, n.z());
                }
                if (stone(n.x(), n.y(), n.z()) && inside(n.x(), n.y(), n.z()) && seen.add(n)) {
                    all.add(n);
                }
            }
        }
        if (green || all.size() >= BARE) {
            all.forEach(p -> set(p.x(), p.y(), p.z(), "grass_block", Kind.GRASS));
        }
    }

    /** What nothing holds any more after all that, such as the foot of a parapet, is left out. */
    private void hold() {
        Deque<Pos> queue = new ArrayDeque<>();
        Set<Pos> held = new java.util.HashSet<>();
        for (Pos p : out.keySet()) {
            for (int d = 0; d < 6; d++) {
                Pos n = beside(p, d);
                if (!out.containsKey(n) && !clear(at(n.x(), n.y(), n.z())) && at(n.x(), n.y(), n.z()) != Kind.WATER) {
                    held.add(p);
                    queue.add(p);
                    break;
                }
            }
        }
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        Pos n = new Pos(p.x() + dx, p.y() + dy, p.z() + dz);
                        // branches grow from corner to corner, ground does not
                        if ((Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 1 || at(n.x(), n.y(), n.z()) == Kind.WOOD)
                                && out.containsKey(n) && !ObraGrid.AIR.equals(out.get(p)) && held.add(n)) {
                            queue.add(n);
                        }
                    }
                }
            }
        }
        out.entrySet().removeIf(e -> !ObraGrid.AIR.equals(e.getValue()) && !held.contains(e.getKey()));
    }

    private static Pos beside(Pos p, int d) {
        return new Pos(p.x() + (d < 4 ? AROUND[d][0] : 0), p.y() + (d == 4 ? 1 : d == 5 ? -1 : 0),
                p.z() + (d < 4 ? AROUND[d][1] : 0));
    }

    static boolean earth(Kind k) {
        return soil(k) || k == Kind.ROCK;
    }

    private void terraces() {
        Set<Long> sheets = new LinkedHashSet<>();
        for (int x = box.x0 + 1; x < box.x1; x++) {
            for (int z = box.z0 + 1; z < box.z1; z++) {
                int y = top(x, z);
                if (soil(at(x, y, z)) && hangs(x, y, z)) {
                    sheets.add(ObraTerraform.columnKey(x, z));
                }
            }
        }
        Set<Long> seen = new java.util.HashSet<>();
        for (long start : sheets) {
            if (!seen.add(start)) {
                continue;
            }
            int level = top(ObraTerraform.columnX(start), ObraTerraform.columnZ(start));
            List<Long> all = new ArrayList<>(List.of(start));
            int hanging = 0;
            for (int i = 0; i < all.size(); i++) {
                hanging += sheets.contains(all.get(i)) ? 1 : 0;
                for (int d = 0; d < 4; d++) {
                    int x = ObraTerraform.columnX(all.get(i)) + AROUND[d][0];
                    int z = ObraTerraform.columnZ(all.get(i)) + AROUND[d][1];
                    if (x > box.x0 && x < box.x1 && z > box.z0 && z < box.z1 && top(x, z) == level
                            && (soil(at(x, level, z)) || at(x, level, z) == Kind.ROAD)
                            && seen.add(ObraTerraform.columnKey(x, z))) {
                        all.add(ObraTerraform.columnKey(x, z));
                    }
                }
            }
            if (hanging >= TERRACE) {
                all.forEach(c -> terraces.put(c, level));
            }
        }
    }

    private boolean hangs(int x, int y, int z) {
        int b = y;
        while (y - b < THICKEST && firm(at(x, b - 1, z))) {
            b--;
        }
        for (int k = 1; k <= GAP; k++) {
            if (firm(at(x, b - k, z))) {
                return false;
            }
        }
        return y - b < THICKEST;
    }

    /** Lets the outline of the terraces swing and closes the narrow cuts between them. */
    private void widen() {
        Map<Long, Integer> more = new LinkedHashMap<>();
        Map<Long, Integer> far = new java.util.HashMap<>();
        terraces.forEach((c, level) -> {
            int cx = ObraTerraform.columnX(c);
            int cz = ObraTerraform.columnZ(c);
            for (int dx = -REACH; dx <= REACH; dx++) {
                for (int dz = -REACH; dz <= REACH; dz++) {
                    long n = ObraTerraform.columnKey(cx + dx, cz + dz);
                    int d = dx * dx + dz * dz;
                    if (!terraces.containsKey(n) && d <= REACH * REACH + 1 && d < far.getOrDefault(n, 99)
                            && room(cx + dx, level, cz + dz)) {
                        far.put(n, d);
                        more.put(n, level);
                    }
                }
            }
        });
        more.keySet().removeIf(c -> Math.sqrt(far.get(c)) > 7.5 * ObraNature.noise(ObraTerraform.columnX(c),
                ObraTerraform.columnZ(c), 7, 61) - 1.6);
        terraces.forEach((c, level) -> {
            for (int d = 0; d < 2; d++) {
                int[] step = AROUND[d + 1];
                for (int k = 2; k <= TRENCH + 1; k++) {
                    int x = ObraTerraform.columnX(c) + k * step[0];
                    int z = ObraTerraform.columnZ(c) + k * step[1];
                    Integer other = terraces.get(ObraTerraform.columnKey(x, z));
                    if (other != null && Math.abs(other - level) <= 1) {
                        for (int i = 1; i < k; i++) {
                            int gx = x - i * step[0];
                            int gz = z - i * step[1];
                            int y = i * 2 <= k ? other : level;
                            if (!terraces.containsKey(ObraTerraform.columnKey(gx, gz)) && room(gx, y, gz)) {
                                more.put(ObraTerraform.columnKey(gx, gz), y);
                            }
                        }
                        break;
                    }
                }
            }
        });
        bays(more);
        // a new column needs a terrace or another new one beside it
        Deque<Long> queue = new ArrayDeque<>(terraces.keySet());
        Set<Long> held = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            long c = queue.poll();
            for (int d = 0; d < 4; d++) {
                long n = ObraTerraform.columnKey(ObraTerraform.columnX(c) + AROUND[d][0],
                        ObraTerraform.columnZ(c) + AROUND[d][1]);
                if (more.containsKey(n) && held.add(n)) {
                    queue.add(n);
                }
            }
        }
        for (long c : held) {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            int y = more.get(c);
            int thick = 2 + (int) (3 * ObraNature.noise(x, z, 3, 62)) + (far.getOrDefault(c, 0) <= 2 ? 1 : 0);
            set(x, y, z, "grass_block", Kind.GRASS);
            for (int k = 1; k <= thick && clear(at(x, y - k, z)); k++) {
                boolean lamp = k == thick && Math.floorMod(x, 6) == 0 && Math.floorMod(z, 6) == 0;
                set(x, y - k, z, lamp ? "shroomlight" : ObraShelf.rock(x, y - k, z), Kind.ROCK);
            }
            if (at(x, y, z) == Kind.GRASS) {
                terraces.put(c, y);
            }
        }
        for (long c : held) { // the railing of a bridge that crosses solid ground now
            for (int[] step : AROUND) {
                int x = ObraTerraform.columnX(c) + step[0];
                int z = ObraTerraform.columnZ(c) + step[1];
                int y = more.get(c);
                if (at(x, y + 1, z) == Kind.RAIL && firm(at(x, y, z)) && level(x, y, z)) {
                    for (int k = 1; k <= 3 && at(x, y + k, z) == Kind.RAIL; k++) {
                        kinds[index(x, y + k, z)] = Kind.AIR;
                        out.put(new Pos(x, y + k, z), ObraGrid.AIR);
                    }
                }
            }
        }
    }

    /** Holes in the terraces and between them and the mountain, closed in from all four sides, however they came about. */
    private void bays(Map<Long, Integer> more) {
        Map<Long, Integer> wideX = new LinkedHashMap<>();
        Map<Long, Integer> wideZ = new LinkedHashMap<>();
        terraces.forEach((c, level) -> {
            for (int d = 0; d < 4; d++) {
                int x = ObraTerraform.columnX(c);
                int z = ObraTerraform.columnZ(c);
                int k = 1;
                while (k <= BAY + 1 && inside(x + k * AROUND[d][0], level, z + k * AROUND[d][1])
                        && clear(at(x + k * AROUND[d][0], level, z + k * AROUND[d][1]))
                        && !beyond(x + k * AROUND[d][0], level, z + k * AROUND[d][1])) {
                    k++;
                }
                if (k == 1 || k > BAY + 1 || !inside(x + k * AROUND[d][0], level, z + k * AROUND[d][1])) {
                    continue;
                }
                for (int i = 1; i < k; i++) {
                    (d % 2 == 0 ? wideZ : wideX).merge(ObraTerraform.columnKey(x + i * AROUND[d][0],
                            z + i * AROUND[d][1]), level, Math::min);
                }
            }
        });
        Set<Long> both = new LinkedHashSet<>(wideX.keySet());
        both.addAll(wideZ.keySet());
        for (long c : both) {
            int level = Math.min(wideX.getOrDefault(c, 999), wideZ.getOrDefault(c, 999));
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            if (!terraces.containsKey(c) && bounded(x, level, z, 0) && bounded(x, level, z, 1) && over(x, level, z)) {
                more.put(c, level);
            }
        }
    }

    /** A terrace at this height or higher, so that the hole ends there. */
    private boolean beyond(int x, int level, int z) {
        Integer other = terraces.get(ObraTerraform.columnKey(x, z));
        return other != null && other >= level - 1;
    }

    private boolean bounded(int x, int level, int z, int d) {
        int far = 0;
        for (int way = d; way < 4; way += 2) {
            int k = 1;
            while (clear(at(x + k * AROUND[way][0], level, z + k * AROUND[way][1]))
                    && !beyond(x + k * AROUND[way][0], level, z + k * AROUND[way][1])) {
                if (++k > BAY || !inside(x + k * AROUND[way][0], level, z + k * AROUND[way][1])) {
                    return false;
                }
            }
            far += k;
        }
        return far <= BAY + 1;
    }

    /** Air for ground at this height, with room for whoever walks below. */
    private boolean over(int x, int level, int z) {
        if (!box.within.test(ObraTerraform.columnKey(x, z)) || !inside(x, level + 4, z)
                || near(x, level, z, 1, 4, Set.of(Kind.FARM))) {
            return false;
        }
        for (int y = level + 3; y > level - LOW; y--) {
            if (!clear(at(x, y, z))) {
                return y < level - 1 && earth(at(x, y, z)); // the ground is right there
            }
        }
        int y = level - LOW;
        while (y > box.y0 && clear(at(x, y, z))) {
            y--;
        }
        return at(x, y, z) != Kind.FARM && (at(x, y, z) != Kind.ROAD || level - y >= HEAD);
    }

    private boolean level(int x, int y, int z) {
        for (int d = 0; d < 4; d++) {
            if (!firm(at(x + AROUND[d][0], y, z + AROUND[d][1]))) {
                return false;
            }
        }
        return true;
    }

    /** Air for more terrace, with room to walk below it, and no crops that would lose the sun. */
    private boolean room(int x, int level, int z) {
        if (!inside(x, level + 4, z) || !inside(x, level - HIGH, z) || !box.within.test(ObraTerraform.columnKey(x, z))
                || near(x, level, z, 1, 4, Set.of(Kind.BUILT, Kind.FARM))) {
            return false;
        }
        for (int y = level - HEAD + 1; y <= level + 4; y++) {
            if (at(x, y, z) != Kind.AIR && at(x, y, z) != Kind.PLANT) {
                return false;
            }
        }
        int y = level - HEAD;
        while (y > box.y0 && clear(at(x, y, z))) {
            y--;
        }
        Kind below = at(x, y, z);
        return below != Kind.FARM && below != Kind.WOOD && (!theirs(below) && below != Kind.RAIL || level - y >= HIGH);
    }

    /** Low waves in the middle of a terrace, away from everything that needs it flat. */
    private void mounds() {
        List<Pos> up = new ArrayList<>();
        terraces.forEach((c, y) -> {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            if (at(x, y, z) != Kind.GRASS || ObraNature.noise(x, z, 8, 63) < 0.56 || box.quiet.test(c)
                    || !clear(at(x, y + 1, z)) || near(x, y, z, 2, 4, USED)) {
                return;
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (!terraces.containsKey(ObraTerraform.columnKey(x + dx, z + dz))) {
                        return;
                    }
                }
            }
            up.add(new Pos(x, y, z));
        });
        Set<Pos> left = new LinkedHashSet<>(up);
        for (Pos start : up) { // a wave is wide, a lone cube of earth is not
            if (!left.contains(start)) {
                continue;
            }
            List<Pos> wave = new ArrayList<>(List.of(start));
            left.remove(start);
            for (int i = 0; i < wave.size(); i++) {
                for (int d = 0; d < 4; d++) {
                    Pos n = beside(wave.get(i), d);
                    if (left.remove(n)) {
                        wave.add(n);
                    }
                }
            }
            if (wave.size() >= WAVE) {
                wave.forEach(this::mound);
            }
        }
    }

    private void mound(Pos p) {
        set(p.x(), p.y(), p.z(), "dirt", Kind.DIRT);
        set(p.x(), p.y() + 1, p.z(), "grass_block", Kind.GRASS);
        if (at(p.x(), p.y() + 2, p.z()) == Kind.PLANT) {
            set(p.x(), p.y() + 2, p.z(), ObraGrid.AIR, Kind.AIR);
        }
    }

    /** Earth in the open: grass where the sky is, moss in the shade, and rock on the side of a cliff. */
    private void faces() {
        for (int x = box.x0 + 1; x < box.x1; x++) {
            for (int z = box.z0 + 1; z < box.z1; z++) {
                for (int y = box.y1 - 1; y > box.y0; y--) {
                    if (at(x, y, z) != Kind.DIRT) {
                        continue;
                    }
                    if (!firm(at(x, y + 1, z)) && lit(x, y + 1, z)) {
                        if (clear(at(x, y + 1, z)) || at(x, y + 1, z) == Kind.WOOD && sky(x, y + 1, z)) {
                            set(x, y, z, sky(x, y + 1, z) ? "grass_block" : "moss_block", Kind.GRASS);
                        }
                        continue;
                    }
                    int over = 1;
                    while (soil(at(x, y + over, z))) {
                        over++;
                    }
                    int cliff = 0;
                    for (int d = 0; d < 4; d++) {
                        int nx = x + AROUND[d][0];
                        int nz = z + AROUND[d][1];
                        if (!firm(at(nx, y, nz)) && lit(nx, y, nz)) {
                            int h = 1;
                            while (h < DROP + 1 && !firm(at(nx, y - h, nz)) && y - h > box.y0) {
                                h++;
                            }
                            cliff = Math.max(cliff, h + over - 1);
                        }
                    }
                    if (cliff > 0 && steep(x, z)) { // one kind of rock all over a slope, not patches of earth
                        set(x, y, z, ObraShelf.rock(x, y, z), Kind.ROCK);
                    } else if (cliff >= DROP && (over > 2 || ObraNature.noise(x + y, z, 3, 64) > 0.3)
                            || cliff == DROP - 1 && over > 2) {
                        set(x, y, z, ObraShelf.rock(x, y, z), Kind.ROCK);
                    }
                }
            }
        }
    }

    /** The land around falls more than one can walk up. */
    private boolean steep(int x, int z) {
        for (int d = 0; d < 2; d++) {
            int dx = 2 * AROUND[d][0];
            int dz = 2 * AROUND[d][1];
            int fall = Math.abs(top(x + dx, z + dz) - top(x - dx, z - dz));
            if (fall >= 2 * DROP - 2 && fall <= 4 * DROP) {
                return true;
            }
        }
        return false;
    }

    // ---- what stands on it --------------------------------------------------

    /** Whether a rail on this block would close the only way between the ground on its two sides. */
    private static boolean shuts(Pos p, Set<Pos> walked, Set<Pos> taken) {
        List<Pos> sides = steps(p, walked, taken);
        if (sides.size() < 2) {
            return false;
        }
        Set<Pos> seen = new java.util.HashSet<>(List.of(p, sides.get(0)));
        Deque<Pos> queue = new ArrayDeque<>(List.of(sides.get(0)));
        while (!queue.isEmpty()) {
            for (Pos n : steps(queue.poll(), walked, taken)) {
                if (Math.abs(n.x() - p.x()) <= DETOUR && Math.abs(n.z() - p.z()) <= DETOUR && seen.add(n)) {
                    queue.add(n);
                }
            }
        }
        return !seen.containsAll(sides);
    }

    private static List<Pos> steps(Pos p, Set<Pos> walked, Set<Pos> taken) {
        List<Pos> out = new ArrayList<>();
        for (int d = 0; d < 4; d++) {
            for (int dy = -1; dy <= 1; dy++) {
                Pos n = new Pos(p.x() + AROUND[d][0], p.y() + dy, p.z() + AROUND[d][1]);
                if (walked.contains(n) && !taken.contains(n)) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    /** Where one could fall off a terrace or beside a street: a wall like the streets have, or a hedge further away. */
    private void parapets(Set<Pos> walked) {
        List<Pos> edge = new ArrayList<>();
        List<Pos> bare = new ArrayList<>();
        for (int x = box.x0 + 1; x < box.x1; x++) {
            for (int z = box.z0 + 1; z < box.z1; z++) {
                for (int y = box.y0 + DROP; y < box.y1 - 3; y++) {
                    Kind k = at(x, y, z);
                    if (k == Kind.BUILT || !floor(x, y, z) || !clear(at(x, y + 1, z))) {
                        continue;
                    }
                    if (k == Kind.ROAD) {
                        for (int d = 0; d < 4; d++) {
                            int nx = x + AROUND[d][0];
                            int nz = z + AROUND[d][1];
                            if (drop(nx, y, nz) >= DROP && at(nx, y, nz) == Kind.AIR && at(nx, y + 1, nz) == Kind.AIR) {
                                bare.add(new Pos(nx, y, nz));
                            }
                        }
                        for (int d = 4; d < 8; d++) { // round the corner
                            int nx = x + AROUND[d][0];
                            int nz = z + AROUND[d][1];
                            if (drop(nx, y, nz) >= DROP && at(nx, y, nz) == Kind.AIR && at(nx, y + 1, nz) == Kind.AIR
                                    && drop(nx, y, z) >= DROP && at(nx, y, z) == Kind.AIR
                                    && drop(x, y, nz) >= DROP && at(x, y, nz) == Kind.AIR) {
                                bare.add(new Pos(nx, y, nz));
                            }
                        }
                        continue;
                    }
                    Integer terrace = terraces.get(ObraTerraform.columnKey(x, z));
                    if ((earth(k) || k == Kind.SAND) && falls(x, y, z)
                            && (terrace != null && Math.abs(terrace - y) <= 1 || near(x, y, z, 2, 1, STREET)
                            || walked.contains(new Pos(x, y, z)))) {
                        edge.add(new Pos(x, y, z));
                    }
                }
            }
        }
        for (Pos p : new LinkedHashSet<>(bare)) {
            set(p.x(), p.y(), p.z(), trim.block(), Kind.ROCK);
            set(p.x(), p.y() + 1, p.z(), trim.wall(), Kind.RAIL);
        }
        Set<Pos> walls = new LinkedHashSet<>();
        Set<Pos> hedge = new LinkedHashSet<>();
        for (Pos p : edge) {
            if (at(p.x(), p.y(), p.z()) == Kind.GRASS && ObraNature.noise(p.x(), p.z(), 4, 74) > 0.25) {
                set(p.x(), p.y(), p.z(), "moss_block", Kind.GRASS); // green on its side too
            }
            if (!clear(at(p.x(), p.y() + 1, p.z())) || ways.contains(p) || box.quiet.test(ObraTerraform.columnKey(p.x(), p.z()))) {
                continue;
            }
            boolean seen = near(p.x(), p.y(), p.z(), 5, 3, STREET) || near(p.x(), p.y(), p.z(), 2, 3, WORK);
            if (seen || ObraNature.noise(p.x(), p.z(), 5, 65) < 0.42) {
                walls.add(p);
            } else {
                hedge.add(p);
            }
        }
        for (Pos p : List.copyOf(walls)) { // walls join side by side only, so a slanted edge needs a piece in the corner
            for (int dx = -1; dx <= 1; dx += 2) {
                Pos far = new Pos(p.x() + dx, p.y(), p.z() + 1);
                Pos one = new Pos(p.x() + dx, p.y(), p.z());
                Pos two = new Pos(p.x(), p.y(), p.z() + 1);
                if (walls.contains(far) && !joined(walls, one) && !joined(walls, two)) {
                    Pos corner = corner(one) ? one : corner(two) ? two : null;
                    if (corner != null) {
                        walls.add(corner);
                        hedge.remove(corner);
                    }
                }
            }
        }
        Set<Pos> taken = new java.util.HashSet<>();
        Set<Pos> seen = new java.util.HashSet<>();
        for (Pos start : walls) {
            if (!seen.add(start)) {
                continue;
            }
            List<Pos> run = new ArrayList<>(List.of(start));
            boolean meets = false;
            for (int i = 0; i < run.size(); i++) {
                for (int d = 0; d < 4; d++) {
                    Pos n = beside(run.get(i), d);
                    Kind next = at(n.x(), n.y() + 1, n.z());
                    meets |= next == Kind.RAIL || next == Kind.BUILT;
                    if (walls.contains(n) && seen.add(n)) {
                        run.add(n);
                    }
                }
            }
            if (run.size() < SHORT && !meets) {
                hedge.addAll(run);
                continue;
            }
            for (Pos p : run) {
                if (shuts(p, walked, taken)) {
                    continue;
                }
                taken.add(p);
                set(p.x(), p.y() + 1, p.z(), trim.wall(), Kind.RAIL);
                if (Math.floorMod(p.x() + p.z(), POSTS) == 0 && at(p.x(), p.y() + 2, p.z()) == Kind.AIR) {
                    set(p.x(), p.y() + 2, p.z(), "lantern", Kind.LIGHT);
                }
            }
        }
        for (Pos p : hedge) {
            if (shuts(p, walked, taken)) {
                continue;
            }
            taken.add(p);
            set(p.x(), p.y() + 1, p.z(), ObraNature.noise(p.x(), p.z(), 5, 65) > 0.66 ? "flowering_azalea_leaves"
                    : "azalea_leaves", Kind.WOOD);
        }
    }

    /** Every floor that one gets to on foot from the streets and the doors. */
    private Set<Pos> walked() {
        Set<Pos> seen = new LinkedHashSet<>();
        Deque<Pos> queue = new ArrayDeque<>();
        for (int x = box.x0; x <= box.x1; x++) {
            for (int z = box.z0; z <= box.z1; z++) {
                for (int y = box.y0; y < box.y1; y++) {
                    if (at(x, y, z) == Kind.ROAD && floor(x, y, z) && seen.add(new Pos(x, y, z))) {
                        queue.add(new Pos(x, y, z));
                    }
                }
            }
        }
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            for (int d = 0; d < 4; d++) {
                for (int y = p.y() + 1; y > p.y() - DROP; y--) {
                    Pos n = new Pos(p.x() + AROUND[d][0], y, p.z() + AROUND[d][1]);
                    if (firm(at(n.x(), y, n.z()))) {
                        if (inside(n.x(), y, n.z()) && floor(n.x(), y, n.z()) && at(n.x(), y + 1, n.z()) != Kind.RAIL
                                && !firm(at(n.x(), p.y() + 2, n.z())) && (y <= p.y() || !firm(at(p.x(), p.y() + 3, p.z())))
                                && seen.add(n)) {
                            queue.add(n);
                        }
                        break;
                    }
                    if (at(n.x(), y, n.z()) == Kind.RAIL || at(n.x(), y, n.z()) == Kind.WATER) {
                        break;
                    }
                }
            }
        }
        return seen;
    }

    /** High floors that people built, such as the walk on a wall, where somebody could step off. */
    private void rails(Set<Pos> walked) {
        Map<Pos, Boolean> found = new LinkedHashMap<>();
        for (Pos p : walked) {
            if (at(p.x(), p.y(), p.z()) != Kind.BUILT || land.roof(p.x(), p.y(), p.z())
                    || !clear(at(p.x(), p.y() + 1, p.z())) || box.quiet.test(ObraTerraform.columnKey(p.x(), p.z()))) {
                continue;
            }
            for (int d = 0; d < 4; d++) {
                int nx = p.x() + AROUND[d][0];
                int nz = p.z() + AROUND[d][1];
                if (drop(nx, p.y(), nz) < DROP || at(nx, p.y(), nz) != Kind.AIR || at(nx, p.y() + 1, nz) != Kind.AIR) {
                    continue;
                }
                boolean wide = true;
                for (int k = 1; k <= 2; k++) {
                    wide &= walked.contains(new Pos(p.x() - k * AROUND[d][0], p.y(), p.z() - k * AROUND[d][1]));
                }
                if (wide && !ways.contains(p)) {
                    found.put(p, true);
                } else {
                    found.putIfAbsent(new Pos(nx, p.y(), nz), false);
                }
            }
        }
        found.forEach((p, on) -> {
            if (!on) {
                set(p.x(), p.y(), p.z(), trim.block(), Kind.ROCK);
            }
            set(p.x(), p.y() + 1, p.z(), trim.wall(), Kind.RAIL);
        });
    }

    private boolean joined(Set<Pos> walls, Pos p) {
        Kind k = at(p.x(), p.y() + 1, p.z());
        return walls.contains(p) || k == Kind.RAIL || k == Kind.BUILT;
    }

    /** Whether a piece of parapet can stand here to join two that touch by their corners. */
    private boolean corner(Pos p) {
        Kind k = at(p.x(), p.y(), p.z());
        return (soil(k) || k == Kind.ROCK || k == Kind.SAND) && floor(p.x(), p.y(), p.z())
                && clear(at(p.x(), p.y() + 1, p.z())) && !ways.contains(p)
                && !box.quiet.test(ObraTerraform.columnKey(p.x(), p.z()));
    }

    boolean falls(int x, int y, int z) {
        for (int[] step : AROUND) {
            if (drop(x + step[0], y, z + step[1]) >= DROP) {
                return true;
            }
        }
        return false;
    }

    /** Lamp posts beside the streets that are dark. */
    private void lamps() {
        List<Pos> lights = new ArrayList<>();
        for (int x = box.x0; x <= box.x1; x++) {
            for (int z = box.z0; z <= box.z1; z++) {
                for (int y = box.y0; y <= box.y1; y++) {
                    if (at(x, y, z) == Kind.LIGHT) {
                        lights.add(new Pos(x, y, z));
                    }
                }
            }
        }
        for (int x = box.x0 + 1; x < box.x1; x++) {
            for (int z = box.z0 + 1; z < box.z1; z++) {
                for (int y = box.y0; y < box.y1 - 4; y++) {
                    Pos p = new Pos(x, y, z);
                    if (at(x, y, z) != Kind.GRASS || !floor(x, y, z) || box.quiet.test(ObraTerraform.columnKey(x, z))
                            || !near(x, y, z, 1, 0, STREET) || near(x, y, z, 1, 3, Set.of(Kind.BUILT, Kind.FARM, Kind.RAIL))
                            || !clear(at(x, y + 1, z)) || at(x, y + 3, z) != Kind.AIR
                            || lights.stream().anyMatch(l -> close(l, p))) {
                        continue;
                    }
                    set(x, y + 1, z, trim.wall(), Kind.RAIL);
                    set(x, y + 2, z, trim.wall(), Kind.RAIL);
                    set(x, y + 3, z, "lantern", Kind.LIGHT);
                    lights.add(p);
                }
            }
        }
    }

    private static boolean close(Pos a, Pos b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) <= LAMP && Math.abs(a.y() - b.y()) <= 6;
    }

    private void trees() {
        for (int gx = Math.floorDiv(box.x0, TREES); gx <= Math.floorDiv(box.x1, TREES); gx++) {
            for (int gz = Math.floorDiv(box.z0, TREES); gz <= Math.floorDiv(box.z1, TREES); gz++) {
                for (int go = 0; go < 12; go++) { // a few tries in every square
                    int x = gx * TREES + (int) (chance(gx, gz, 66 + 2 * go) * (TREES - 2));
                    int z = gz * TREES + (int) (chance(gx, gz, 67 + 2 * go) * (TREES - 2));
                    if (tree(x, z)) {
                        break;
                    }
                }
            }
        }
    }

    private boolean tree(int x, int z) {
        int y = inside(x, box.y0, z) ? top(x, z) : box.y0;
        long column = ObraTerraform.columnKey(x, z);
        if (at(x, y, z) != Kind.GRASS || !inside(x - 4, y + 9, z - 4) || !inside(x + 4, y + 9, z + 4)
                || !box.within.test(column) || near(x, y, z, 2, 8, Set.of(Kind.BUILT, Kind.ROAD, Kind.RAIL))
                || near(x, y, z, 4, 8, Set.of(Kind.FARM)) || near(x, y + 2, z, 3, 6, Set.of(Kind.WOOD))) {
            return false;
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (box.quiet.test(ObraTerraform.columnKey(x + dx, z + dz)) || drop(x + dx, y, z + dz) > 2) {
                    return false;
                }
            }
        }
        double kind = ObraNature.noise(x, z, 20, 68);
        boolean small = near(x, y, z, 4, 8, Set.of(Kind.BUILT, Kind.ROAD));
        String log = kind > 0.45 ? "cherry_log" : "oak_log";
        String leaves = kind > 0.45 ? "cherry_leaves" : small ? "flowering_azalea_leaves" : "oak_leaves";
        int trunk = small ? 3 + (int) (2 * chance(x, z, 69)) : 4 + (int) (2 * chance(x, z, 69));
        double wide = small ? 1.95 : 2.7;
        double flat = small ? 1.2 : 1.9; // a small crown is round, or it looks like an umbrella
        int middle = y + trunk + 1;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    double r = Math.sqrt(dx * dx + dz * dz + flat * dy * dy) + 0.7 * chance(x + dx + 31 * dy, z + dz, 70);
                    if (r <= wide + 0.25 && at(x + dx, middle + dy, z + dz) == Kind.AIR) {
                        set(x + dx, middle + dy, z + dz, leaves, Kind.WOOD);
                    }
                }
            }
        }
        for (int k = 1; k <= trunk + 1; k++) {
            set(x, y + k, z, log, Kind.WOOD);
        }
        set(x, y, z, "dirt", Kind.DIRT);
        return true;
    }

    private void meadow() {
        for (int x = box.x0 + 1; x < box.x1; x++) {
            for (int z = box.z0 + 1; z < box.z1; z++) {
                int y = top(x, z);
                if (at(x, y, z) != Kind.GRASS || at(x, y + 1, z) != Kind.AIR
                        || box.quiet.test(ObraTerraform.columnKey(x, z))) {
                    continue;
                }
                double roll = chance(x, z, 71);
                boolean free = !near(x, y, z, 1, 3, USED);
                if (free && roll < 0.008) {
                    set(x, y + 1, z, roll < 0.004 ? "azalea" : "flowering_azalea",
                            Kind.PLANT);
                } else if (ObraNature.noise(x, z, 6, 72) > 0.6 && roll < 0.42) {
                    int type = (int) (ObraNature.noise(x, z, 17, 73) * FLOWERS.size() * 0.999);
                    set(x, y + 1, z, FLOWERS.get(type), Kind.PLANT);
                } else if (roll > 0.8) {
                    set(x, y + 1, z, roll > 0.97 ? "fern" : "short_grass", Kind.PLANT);
                }
            }
        }
    }
}
