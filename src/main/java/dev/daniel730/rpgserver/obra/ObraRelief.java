package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraInspect.Ground;
import dev.daniel730.rpgserver.obra.ObraInspect.Kind;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Gives the land of a town back the shape it was generated with, wherever nobody built: holes and cuts are filled with
 * the rock that was there, heaps of earth go. Around what stands the ground stays at its height and rises or falls
 * from there, so nothing gets buried and nothing is left hanging.
 */
final class ObraRelief {

    /** Ground beside a building that stays level, and what one column further may rise at least. */
    private static final int FLAT = 2;
    private static final double RISE = 1.4;
    private static final double WILD = 1.6;
    /** The same beside something small, and beside the shape that a player gave the ground. */
    private static final double SHARP = 3;
    private static final int REACH = 26;
    private static final int SMALL = 12;
    private static final int THICKEST = 14;
    private static final int GAP = 5;
    private static final int SOIL = 5;
    private static final int HOLE = 3;
    private static final int PILLAR = 6;

    /** What is there now. */
    interface Land extends Ground {
        /** Highest block that is not air. */
        int highest(int x, int z);
    }

    /** {@code heights}: how high the ground will be in the columns that change. */
    record Result(Map<Pos, String> blocks, Map<Long, Integer> heights) {
    }

    /** A column that stays: its ground, and the top of a floor that hangs over it. */
    private record Stays(int level, Integer deck, boolean soft) {
    }

    private final ObraOriginal original;
    private final Land land;
    private final LongPredicate within;
    private final int x0;
    private final int z0;
    private final int x1;
    private final int z1;
    private final Map<Long, Stays> stays = new HashMap<>();
    private final Map<Long, Integer> now = new HashMap<>();
    private final Map<Pos, String> out = new LinkedHashMap<>();
    private final Map<Long, Integer> heights = new LinkedHashMap<>();

    private ObraRelief(ObraOriginal original, Land land, int x0, int z0, int x1, int z1, LongPredicate within) {
        this.original = original;
        this.land = land;
        this.within = within;
        this.x0 = x0;
        this.z0 = z0;
        this.x1 = x1;
        this.z1 = z1;
    }

    /** {@code within}: the columns that may change; the others count as standing. */
    static Result heal(ObraOriginal original, Land land, int x0, int z0, int x1, int z1, LongPredicate within) {
        return new ObraRelief(original, land, x0, z0, x1, z1, within).run();
    }

    private Result run() {
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                read(x, z);
            }
        }
        pillars();
        Map<Long, Integer> size = sizes();
        int wide = x1 - x0 + 1;
        int deep = z1 - z0 + 1;
        double[] least = new double[wide * deep]; // of the ground in every column that changes, and the most
        double[] most = new double[wide * deep];
        double[] rise = new double[wide * deep]; // 0 where nothing changes
        java.util.Arrays.fill(least, -1e9);
        java.util.Arrays.fill(most, 1e9);
        now.keySet().forEach(c -> rise[index(c)] = RISE + WILD * ObraNature.noise(ObraTerraform.columnX(c),
                ObraTerraform.columnZ(c), 5, 51));
        double[] far = new double[(REACH + 1) * (REACH + 1)];
        for (int i = 0; i < far.length; i++) {
            far[i] = Math.hypot(i / (REACH + 1), i % (REACH + 1));
        }
        stays.forEach((c, s) -> {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            if (inner(x, z)) {
                return; // those around it say the same
            }
            int off = original.inside(x, z) ? s.level - original.ground(x, z) : 0;
            boolean sunk = off < -1 || s.deck != null || !original.inside(x, z);
            boolean raised = off > 1;
            if (!sunk && !raised) {
                return; // it stands on the land as it was
            }
            boolean small = s.soft || size.get(c) < SMALL;
            int under = s.deck == null ? s.level : Math.min(s.deck, s.level + 2);
            for (int nx = Math.max(x0, x - REACH); nx <= Math.min(x1, x + REACH); nx++) {
                for (int nz = Math.max(z0, z - REACH); nz <= Math.min(z1, z + REACH); nz++) {
                    int n = (nx - x0) * deep + nz - z0;
                    if (rise[n] > 0) {
                        double d = far[Math.abs(nx - x) * (REACH + 1) + Math.abs(nz - z)];
                        double by = small ? Math.max(0, d - 1) * SHARP : Math.max(0, d - FLAT - 0.5) * rise[n];
                        least[n] = raised ? Math.max(least[n], s.level - by) : least[n];
                        most[n] = sunk ? Math.min(most[n], under + by) : most[n];
                    }
                }
            }
        });
        now.forEach((c, y) -> shape(c, y, least[index(c)], most[index(c)]));
        trees();
        return new Result(out, heights);
    }

    private int index(long c) {
        return (ObraTerraform.columnX(c) - x0) * (z1 - z0 + 1) + ObraTerraform.columnZ(c) - z0;
    }

    /** Columns of rock that carry a floor in the air belong to it. */
    private void pillars() {
        Deque<Long> queue = new ArrayDeque<>();
        stays.forEach((c, s) -> {
            if (s.deck != null) {
                queue.add(c);
            }
        });
        while (!queue.isEmpty()) {
            long c = queue.poll();
            for (int[] step : ObraGrid.STEP) {
                int x = ObraTerraform.columnX(c) + step[0];
                int z = ObraTerraform.columnZ(c) + step[1];
                long n = ObraTerraform.columnKey(x, z);
                Integer y = now.get(n);
                if (y != null && y - original.ground(x, z) >= PILLAR && Math.abs(y - stays.get(c).deck) <= 2) {
                    now.remove(n);
                    stays.put(n, new Stays(original.ground(x, z), y, false));
                    queue.add(n);
                }
            }
        }
    }

    private boolean inner(int x, int z) {
        for (int[] step : ObraGrid.STEP) {
            if (!stays.containsKey(ObraTerraform.columnKey(x + step[0], z + step[1]))) {
                return false;
            }
        }
        return true;
    }

    private void read(int x, int z) {
        long c = ObraTerraform.columnKey(x, z);
        int y = land.highest(x, z);
        boolean kept = false;
        Kind k = Kind.AIR;
        for (; y > original.bottom(); y--) {
            k = land.at(x, y, z);
            if (k == Kind.EARTH || k == Kind.WATER) {
                break;
            }
            kept |= k == Kind.KEPT;
        }
        if (k == Kind.WATER) {
            stays.put(c, new Stays(y, null, true));
            return;
        }
        Integer under = kept ? null : under(x, z, y);
        if (under != null) {
            stays.put(c, new Stays(under, y, false));
        } else if (kept) {
            stays.put(c, new Stays(y, null, false));
        } else if (!original.inside(x, z) || original.water(x, z) || own(x, z, y) || !within.test(c)
                || land.at(x, y + 1, z) == Kind.WOOD && y >= original.ground(x, z) - HOLE) {
            stays.put(c, new Stays(y, null, true));
        } else {
            now.put(c, y);
        }
    }

    /** A player shaped it, and not only the bottom of a hole that was dug there. */
    private boolean own(int x, int z, int y) {
        return original.own(x, z) && y >= original.ground(x, z) - HOLE;
    }

    /** The ground under a floor that somebody made in the air, or null where the hill goes down. */
    private Integer under(int x, int z, int top) {
        int y = top;
        int rock = 0;
        while (top - y < THICKEST && land.at(x, y, z) != Kind.AIR) {
            rock += original.earth(x, y, z) ? 1 : 0;
            y--;
        }
        if (rock * 2 > top - y) {
            return null; // the hill hangs over like that
        }
        for (int i = 0; i < GAP; i++) {
            if (land.at(x, y - i, z) != Kind.AIR) {
                return null;
            }
        }
        while (y > original.bottom() && land.at(x, y, z) != Kind.EARTH) {
            y--;
        }
        return y;
    }

    /** How many columns that stay hang together, by column. */
    private Map<Long, Integer> sizes() {
        Map<Long, Integer> out = new HashMap<>();
        for (long start : stays.keySet()) {
            if (out.containsKey(start)) {
                continue;
            }
            boolean soft = stays.get(start).soft;
            Set<Long> part = new HashSet<>(Set.of(start));
            Deque<Long> queue = new ArrayDeque<>(part);
            while (!queue.isEmpty()) {
                long c = queue.poll();
                for (int[] step : ObraGrid.STEP) {
                    long n = ObraTerraform.columnKey(ObraTerraform.columnX(c) + step[0],
                            ObraTerraform.columnZ(c) + step[1]);
                    if (stays.containsKey(n) && stays.get(n).soft == soft && part.add(n)) {
                        queue.add(n);
                    }
                }
            }
            part.forEach(c -> out.put(c, part.size()));
        }
        return out;
    }

    private void shape(long c, int is, double least, double most) {
        int x = ObraTerraform.columnX(c);
        int z = ObraTerraform.columnZ(c);
        int was = original.ground(x, z);
        int to = was >= is ? Math.max(is, (int) Math.min(was, most)) : Math.max(was, (int) Math.min(is, least));
        if (to > is) {
            if (land.soil(x, is, z) || original.earth(x, is, z)) {
                out.put(new Pos(x, is, z), rock(x, is, z));
            }
            for (int y = is + 1; y <= to; y++) {
                String before = to - y < SOIL ? original.at(x, was - (to - y), z) : rock(x, y, z);
                out.put(new Pos(x, y, z), original.earth(x, was - (to - y), z) || to - y >= SOIL ? before
                        : rock(x, y, z));
            }
            clear(x, to + 1, z);
        } else if (to < is) {
            for (int y = is; y > to; y--) {
                if (land.at(x, y, z) != Kind.EARTH) {
                    return; // something of somebody is in there
                }
            }
            for (int y = is; y > to; y--) {
                out.put(new Pos(x, y, z), ObraGrid.AIR);
            }
            clear(x, is + 1, z);
            if (land.at(x, to, z) == Kind.EARTH) {
                out.put(new Pos(x, to, z), original.at(x, was, z));
            }
        }
        if (to == is) {
            return;
        }
        heights.put(c, to);
        for (int y = to + 1; to == was && y <= original.highest(x, z); y++) {
            String plant = original.at(x, y, z);
            if (plant.equals(ObraGrid.AIR) || wood(plant)) {
                break;
            }
            out.put(new Pos(x, y, z), plant);
        }
    }

    private String rock(int x, int y, int z) {
        return original.earth(x, y, z) ? original.at(x, y, z).replace("grass_block", "dirt") : "stone";
    }

    private void clear(int x, int y, int z) {
        for (int up = y; land.at(x, up, z) == Kind.SOFT; up++) {
            out.put(new Pos(x, up, z), ObraGrid.AIR);
        }
    }

    private static boolean wood(String state) {
        String name = ObraGrid.name(state);
        return name.endsWith("_log") || name.endsWith("_leaves") || name.equals("bee_nest") || name.equals("vine");
    }

    /** Trees come back whole, or not at all. */
    private void trees() {
        Set<Pos> seen = new HashSet<>();
        for (long c : List.copyOf(heights.keySet())) {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            Pos foot = new Pos(x, original.ground(x, z) + 1, z);
            if (!ObraGrid.name(original.at(x, foot.y(), z)).endsWith("_log") || !seen.add(foot)) {
                continue;
            }
            List<Pos> tree = new ArrayList<>(List.of(foot));
            boolean free = true;
            for (int i = 0; i < tree.size(); i++) {
                Pos p = tree.get(i);
                free &= grows(p);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            Pos n = new Pos(p.x() + dx, p.y() + dy, p.z() + dz);
                            if (wood(original.at(n.x(), n.y(), n.z())) && seen.add(n)) {
                                tree.add(n);
                            }
                        }
                    }
                }
            }
            if (free) {
                tree.forEach(p -> out.put(p, original.at(p.x(), p.y(), p.z())));
            }
        }
    }

    private boolean grows(Pos p) {
        long c = ObraTerraform.columnKey(p.x(), p.z());
        if (original.earth(p.x(), p.y() - 1, p.z())
                && heights.getOrDefault(c, now.getOrDefault(c, -1)) != p.y() - 1) {
            return false; // no ground under its trunk
        }
        for (int dx = -FLAT; dx <= FLAT; dx++) {
            for (int dz = -FLAT; dz <= FLAT; dz++) {
                Stays s = stays.get(ObraTerraform.columnKey(p.x() + dx, p.z() + dz));
                if (s != null && !s.soft) {
                    return false;
                }
            }
        }
        Kind k = land.at(p.x(), p.y(), p.z());
        String soon = out.get(p);
        return k == Kind.AIR || k == Kind.SOFT || soon != null && soon.equals(ObraGrid.AIR);
    }
}
