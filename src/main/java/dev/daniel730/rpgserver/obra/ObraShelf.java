package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraInspect.Ground;
import dev.daniel730.rpgserver.obra.ObraInspect.Kind;
import dev.daniel730.rpgserver.obra.ObraInspect.Surface;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gives an upper floor the shape of a ledge of the mountain. People lay it as a flat sheet of earth in the air: its
 * outline gets round, rock grows under it, thicker towards the middle and the mountain, and natural columns carry it.
 * What stands on it or under it stays.
 */
final class ObraShelf {

    /** Air under a floor that hangs, layers of one that is still a bare sheet, and columns it has at least. */
    private static final int GAP = 6;
    private static final int SHEET = 3;
    private static final int THICKEST = 14;
    private static final int LEAST = 80;
    /** Height that one can walk under it, also above roofs. */
    private static final int HEAD = 5;
    private static final int ROUND = 4;
    private static final int APART = 13;
    private static final int CLOSE = 8;
    private static final int DEEPEST = 60;
    private static final int LAMPS = 6;
    private static final int LEAN = 8;
    /** How far a thin wall of earth sticks out at least. */
    private static final int THIN = 4;

    /** A column of the floor: its top and lowest block; {@code loaded} when somebody built on it. */
    private record Slab(int top, int bottom, boolean loaded) {
    }

    private ObraShelf() {
    }

    /** {@code open}: top of the natural ground seen from the sky, null where somebody built or water is. */
    static Map<Pos, String> shape(int x0, int z0, int x1, int z1, Surface open, Ground ground) {
        Map<Pos, String> out = new LinkedHashMap<>();
        Map<Long, Slab> sheets = new HashMap<>();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                Integer y = open.at(x, z);
                Slab s = y == null ? null : slab(x, z, y, false, ground);
                if (s != null) {
                    sheets.put(ObraTerraform.columnKey(x, z), s);
                }
            }
        }
        Set<Long> seen = new HashSet<>();
        for (long start : sheets.keySet()) {
            if (seen.contains(start)) {
                continue;
            }
            Map<Long, Slab> floor = floor(start, sheets, open, ground);
            seen.addAll(floor.keySet());
            List<Integer> layers = floor.values().stream().filter(s -> !s.loaded).map(s -> s.top - s.bottom + 1)
                    .sorted().toList();
            if (floor.size() >= LEAST && layers.get(layers.size() / 2) <= SHEET) {
                shape(floor, open, ground, APART, out);
            }
        }
        return out;
    }

    /** Blocks of a new floor in these columns, which goes on from the mountain; {@code open} as above. */
    static Map<Pos, String> grow(Set<Long> columns, int level, Surface open, Ground ground) {
        Map<Pos, String> out = new LinkedHashMap<>();
        Map<Long, Slab> floor = new LinkedHashMap<>();
        for (long c : columns) {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            floor.put(c, new Slab(level, level, false));
            out.put(new Pos(x, level, z), "grass_block");
        }
        shape(floor, open, ground, CLOSE, out);
        out.keySet().removeIf(p -> p.y() == level && !floor.containsKey(ObraTerraform.columnKey(p.x(), p.z())));
        floor.forEach((c, s) -> lean(ObraTerraform.columnX(c), ObraTerraform.columnZ(c), s.bottom, ground, out));
        lights(floor, out);
        return out;
    }

    /** Where the hill is right below there is no gap that nobody could walk in, only more hill. */
    private static void lean(int x, int z, int bottom, Ground ground, Map<Pos, String> out) {
        int y = bottom - 1;
        while (bottom - y <= LEAN && ground.at(x, y, z) != Kind.EARTH) {
            if (ground.at(x, y, z) == Kind.KEPT || ground.at(x, y, z) == Kind.WATER) {
                return;
            }
            y--;
        }
        for (int k = y + 1; bottom - y <= LEAN && k < bottom; k++) {
            out.putIfAbsent(new Pos(x, k, z), k >= bottom - 2 ? "dirt" : rock(x, k, z));
        }
    }

    /** It is dark under there; lamps in the rock keep the monsters away. */
    private static void lights(Map<Long, Slab> floor, Map<Pos, String> out) {
        for (long c : floor.keySet()) {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            if (Math.floorMod(x, LAMPS) != 0 || Math.floorMod(z, LAMPS) != 0) {
                continue;
            }
            int y = floor.get(c).bottom;
            while (out.containsKey(new Pos(x, y - 1, z)) && floor.get(c).bottom - y < THICKEST) {
                y--;
            }
            if (floor.get(c).bottom - y < THICKEST) { // else it is a column that goes down to the ground
                out.put(new Pos(x, y, z), "shroomlight");
            }
        }
    }

    private static Slab slab(int x, int z, int top, boolean loaded, Ground ground) {
        int y = top;
        while (top - y < THICKEST && ground.at(x, y - 1, z) != Kind.AIR) {
            y--;
        }
        for (int k = 1; k <= GAP; k++) {
            if (ground.at(x, y - k, z) != Kind.AIR) {
                return null;
            }
        }
        return new Slab(top, y, loaded);
    }

    private static Map<Long, Slab> floor(long start, Map<Long, Slab> sheets, Surface open, Ground ground) {
        Map<Long, Slab> out = new LinkedHashMap<>(Map.of(start, sheets.get(start)));
        Deque<Long> queue = new ArrayDeque<>(List.of(start));
        while (!queue.isEmpty()) {
            long c = queue.poll();
            Slab from = out.get(c);
            for (int[] step : ObraGrid.STEP) {
                int x = ObraTerraform.columnX(c) + step[0];
                int z = ObraTerraform.columnZ(c) + step[1];
                long n = ObraTerraform.columnKey(x, z);
                if (out.containsKey(n)) {
                    continue;
                }
                Slab s = sheets.get(n);
                if (s == null && open.at(x, z) == null) { // the floor of a building that hangs with it
                    for (int y = from.top + 1; y >= from.top - 3 && s == null; y--) {
                        if (ground.at(x, y, z) != Kind.AIR) {
                            s = slab(x, z, y, true, ground);
                            break;
                        }
                    }
                }
                if (s != null && Math.abs(s.top - from.top) <= 2) {
                    out.put(n, s);
                    queue.add(n);
                }
            }
        }
        return out;
    }

    private static void shape(Map<Long, Slab> floor, Surface open, Ground ground, int apart,
                              Map<Pos, String> out) {
        List<Integer> tops = floor.values().stream().map(Slab::top).sorted().toList();
        int level = tops.get(tops.size() / 2);
        outline(floor, level, open, ground, out);
        Set<Long> edge = new HashSet<>();
        Set<Long> mountain = new HashSet<>();
        floor.forEach((c, s) -> {
            for (int[] step : ObraGrid.STEP) {
                int x = ObraTerraform.columnX(c) + step[0];
                int z = ObraTerraform.columnZ(c) + step[1];
                if (!floor.containsKey(ObraTerraform.columnKey(x, z))) {
                    boolean rock = ground.at(x, s.bottom - 1, z) == Kind.EARTH && ground.at(x, s.bottom - 4, z)
                            == Kind.EARTH;
                    (rock ? mountain : edge).add(c);
                }
            }
        });
        edge.removeAll(mountain);
        Map<Long, Integer> in = far(edge, floor.keySet());
        Map<Long, Integer> off = far(mountain, floor.keySet());
        Map<Long, Integer> under = new HashMap<>();
        floor.forEach((c, s) -> {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            int y = s.bottom - 1;
            while (s.bottom - y < DEEPEST && ground.at(x, y, z) == Kind.AIR) {
                y--;
            }
            under.put(c, y);
        });
        List<Long> pillars = pillars(floor, in, off, under, ground, apart);
        floor.forEach((c, s) -> {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            int d = Math.min(8, in.getOrDefault(c, 8));
            int near = Math.max(0, 11 - off.getOrDefault(c, 99));
            double thick = 1 + 0.75 * d + 2.6 * ObraNature.noise(x, z, 4, 31) + 1.5 * ObraNature.noise(x, z, 2, 32)
                    + 0.09 * near * near;
            int low = Math.max(under.get(c) + 1 + HEAD, s.top - (int) Math.round(thick));
            for (int y = s.bottom - 1; y >= low; y--) {
                out.put(new Pos(x, y, z), s.top - y <= 1 && !s.loaded ? "dirt" : rock(x, y, z));
            }
            for (long p : pillars) {
                double dx = x - ObraTerraform.columnX(p) + 1.6 * (ObraNature.noise(x, z, 5, 33) - 0.5);
                double dz = z - ObraTerraform.columnZ(p) + 1.6 * (ObraNature.noise(x, z, 5, 34) - 0.5);
                double r = Math.hypot(dx, dz);
                int foot = under.get(p);
                for (int y = s.bottom - 1; r < 7 && y > under.get(c); y--) {
                    double h = Math.clamp((y - foot) / (double) Math.max(1, s.bottom - foot), 0, 1);
                    double wide = 1.7 + 3.6 * h * h * h + 2.2 * Math.pow(1 - h, 5)
                            + 0.9 * ObraNature.noise(x + z, y, 3, 35);
                    if (r <= wide) {
                        out.putIfAbsent(new Pos(x, y, z), rock(x, y, z));
                    }
                }
            }
        });
    }

    /** Rounds corners and straight sides that nobody uses, and lets the edge sink a little here and there. */
    private static void outline(Map<Long, Slab> floor, int level, Surface open, Ground ground, Map<Pos, String> out) {
        Set<Long> kept = new HashSet<>();
        floor.forEach((c, s) -> {
            if (s.loaded) {
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        kept.add(ObraTerraform.columnKey(ObraTerraform.columnX(c) + dx,
                                ObraTerraform.columnZ(c) + dz));
                    }
                }
            }
        });
        Map<Long, Double> full = new HashMap<>();
        for (long c : floor.keySet()) {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    full.computeIfAbsent(ObraTerraform.columnKey(x + dx, z + dz),
                            k -> filled(ObraTerraform.columnX(k), ObraTerraform.columnZ(k), level, floor, open));
                }
            }
        }
        full.forEach((c, part) -> {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            double least = 0.5 + 0.34 * (ObraNature.noise(x, z, 5, 36) - 0.5);
            Slab s = floor.get(c);
            if (s != null && !s.loaded && part < least && !kept.contains(c) && natural(x, z, s, ground)) {
                for (int y = s.bottom; y <= s.top + 2; y++) {
                    if (ground.at(x, y, z) != Kind.AIR) {
                        out.put(new Pos(x, y, z), ObraGrid.AIR);
                    }
                }
                floor.remove(c);
            } else if (s == null && part >= least && free(x, z, level, ground)) {
                boolean sunk = part < least + 0.12 && !kept.contains(c);
                int top = sunk ? level - 1 : level;
                out.put(new Pos(x, top, z), "grass_block");
                floor.put(c, new Slab(top, top, false));
            }
        });
    }

    /** Part of the columns around that are floor or hill of its height. */
    private static double filled(int x, int z, int level, Map<Long, Slab> floor, Surface open) {
        int all = 0;
        int on = 0;
        for (int dx = -ROUND; dx <= ROUND; dx++) {
            for (int dz = -ROUND; dz <= ROUND; dz++) {
                if (dx * dx + dz * dz > ROUND * ROUND + 1) {
                    continue;
                }
                all++;
                if (floor.containsKey(ObraTerraform.columnKey(x + dx, z + dz))) {
                    on++;
                } else {
                    Integer y = open.at(x + dx, z + dz);
                    on += y != null && y >= level - 1 ? 1 : 0;
                }
            }
        }
        return on / (double) all;
    }

    private static boolean natural(int x, int z, Slab s, Ground ground) {
        for (int y = s.bottom; y <= s.top + 2; y++) {
            Kind k = ground.at(x, y, z);
            if (k != Kind.EARTH && (y <= s.top || k != Kind.AIR && k != Kind.SOFT)) {
                return false;
            }
        }
        return true;
    }

    private static boolean free(int x, int z, int level, Ground ground) {
        for (int y = level - GAP; y <= level + 3; y++) {
            if (ground.at(x, y, z) != Kind.AIR) {
                return false;
            }
        }
        return true;
    }

    private static List<Long> pillars(Map<Long, Slab> floor, Map<Long, Integer> in, Map<Long, Integer> off,
                                      Map<Long, Integer> under, Ground ground, int apart) {
        List<Long> out = new ArrayList<>();
        List<Long> places = floor.keySet().stream().filter(c -> in.getOrDefault(c, 99) >= 3
                        && off.getOrDefault(c, 99) >= apart - 2 && stands(c, floor, under, ground))
                .sorted(java.util.Comparator.comparingInt((Long c) -> Math.abs(in.getOrDefault(c, 99) - 4))
                        .thenComparingLong(c -> c)).toList();
        for (long c : places) {
            if (out.stream().allMatch(p -> Math.hypot(ObraTerraform.columnX(p) - ObraTerraform.columnX(c),
                    ObraTerraform.columnZ(p) - ObraTerraform.columnZ(c)) >= apart)) {
                out.add(c);
            }
        }
        return out;
    }

    /** Free, fairly level natural ground for its foot. */
    private static boolean stands(long c, Map<Long, Slab> floor, Map<Long, Integer> under, Ground ground) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                int x = ObraTerraform.columnX(c) + dx;
                int z = ObraTerraform.columnZ(c) + dz;
                Integer y = under.get(ObraTerraform.columnKey(x, z));
                if (y == null || Math.abs(y - under.get(c)) > 4) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) <= 3) {
                        return false;
                    }
                } else if (ground.at(x, y, z) != Kind.EARTH && ground.at(x, y, z) != Kind.SOFT) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Map<Long, Integer> far(Set<Long> from, Set<Long> within) {
        Map<Long, Integer> out = new HashMap<>();
        Deque<Long> queue = new ArrayDeque<>(from);
        from.forEach(c -> out.put(c, 0));
        while (!queue.isEmpty()) {
            long c = queue.poll();
            for (int[] step : ObraGrid.STEP) {
                long n = ObraTerraform.columnKey(ObraTerraform.columnX(c) + step[0],
                        ObraTerraform.columnZ(c) + step[1]);
                if (within.contains(n) && !out.containsKey(n)) {
                    out.put(n, out.get(c) + 1);
                    queue.add(n);
                }
            }
        }
        return out;
    }

    /**
     * Turns walls of bare earth into rock, since no hill has them: earth that lies open at the side at least
     * {@link #SHEET} layers below its grass. {@code open} as above, {@code out} is what changes already.
     */
    static void rocks(int x0, int z0, int x1, int z1, Surface open, Ground ground, Map<Pos, String> out) {
        Map<Pos, String> walls = new LinkedHashMap<>();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                Integer top = top(x, z, open, ground, out);
                if (top == null || !steep(x, top, z, SHEET, open)) {
                    continue;
                }
                int from = ObraNature.noise(x, z, 3, 37) > 0.6 ? SHEET - 1 : SHEET;
                for (int y = top - from; y > top - DEEPEST && !empty(x, y, z, ground, out); y--) {
                    boolean side = false;
                    for (int[] step : ObraGrid.STEP) {
                        side |= empty(x + step[0], y, z + step[1], ground, out);
                    }
                    Pos p = new Pos(x, y, z);
                    String now = out.get(p);
                    if (side && (now == null ? ground.soil(x, y, z) : now.equals("dirt"))) {
                        walls.put(p, rock(x, y, z));
                    }
                }
            }
        }
        out.putAll(walls);
    }

    /**
     * Cuts down walls of earth one or two blocks thick, which are left of old roads and embankments. Natural rock
     * stays, and so does earth that leans on a road or a building.
     */
    static void slivers(int x0, int z0, int x1, int z1, Surface open, Ground ground, Map<Pos, String> out) {
        Map<Pos, String> cut = new LinkedHashMap<>();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                Integer top = top(x, z, open, ground, out);
                if (top == null || !steep(x, top, z, THIN, open)) {
                    continue;
                }
                int y = top;
                int soil = 0;
                while (top - y < DEEPEST && ground.at(x, y, z) == Kind.EARTH && !thick(x, y, z, ground, out)) {
                    soil += y == top || ground.soil(x, y, z) ? 1 : 0;
                    y--;
                }
                if (top - y < THIN || soil * 4 < (top - y) * 3 || ground.at(x, y, z) != Kind.EARTH) {
                    continue;
                }
                for (int k = y + 1; k <= top + 2; k++) {
                    if (k <= top || ground.at(x, k, z) == Kind.SOFT) {
                        cut.put(new Pos(x, k, z), ObraGrid.AIR);
                    }
                }
                if (ground.soil(x, y, z)) {
                    cut.put(new Pos(x, y, z), "grass_block");
                }
            }
        }
        out.putAll(cut);
    }

    /** Whether it belongs to something at least three blocks wide both ways. */
    private static boolean thick(int x, int y, int z, Ground ground, Map<Pos, String> out) {
        for (int cx = x - 1; cx <= x + 1; cx++) {
            for (int cz = z - 1; cz <= z + 1; cz++) {
                boolean all = true;
                for (int k = 0; k < 9 && all; k++) {
                    all = !empty(cx + k % 3 - 1, y, cz + k / 3 - 1, ground, out);
                }
                if (all) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether the ground beside it is that much lower, or unknown. */
    private static boolean steep(int x, int top, int z, int by, Surface open) {
        for (int[] step : ObraGrid.STEP) {
            Integer beside = open.at(x + step[0], z + step[1]);
            if (beside == null || top - beside >= by) {
                return true;
            }
        }
        return false;
    }

    private static Integer top(int x, int z, Surface open, Ground ground, Map<Pos, String> out) {
        Integer y = open.at(x, z);
        if (y == null) {
            return null;
        }
        while (out.containsKey(new Pos(x, y + 1, z)) && !empty(x, y + 1, z, ground, out)) {
            y++;
        }
        int low = y - DEEPEST;
        while (y > low && empty(x, y, z, ground, out)) {
            y--;
        }
        return y;
    }

    private static boolean empty(int x, int y, int z, Ground ground, Map<Pos, String> out) {
        String to = out.get(new Pos(x, y, z));
        if (to != null) {
            return to.equals(ObraGrid.AIR);
        }
        Kind k = ground.at(x, y, z);
        return k == Kind.AIR || k == Kind.SOFT;
    }

    static String rock(int x, int y, int z) {
        double n = ObraNature.noise(x + y, z - y, 4, 38);
        double fine = ObraNature.noise(x - 2 * y, z + y, 2, 39);
        return n > 0.66 ? "andesite" : fine > 0.86 ? "mossy_cobblestone" : fine < 0.12 ? "cobblestone" : "stone";
    }
}
