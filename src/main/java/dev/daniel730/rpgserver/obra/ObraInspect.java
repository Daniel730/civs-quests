package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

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
 * The master walks around the town after a job and looks at every building: earth and trunks inside it, a heap on its
 * roof, a hill that buries its walls. What is wrong gets dug away; what players built and every drawn block stays.
 */
final class ObraInspect {

    /** {@code KEPT}: somebody's work, or a road; {@code SOFT}: grass and flowers. */
    enum Kind { AIR, SOFT, EARTH, WOOD, WATER, KEPT }

    interface Ground {
        Kind at(int x, int y, int z);

        /** Whether grass grows on it once it is the top. */
        boolean soil(int x, int y, int z);
    }

    /**
     * {@code drawn}: its blocks; {@code rooms}: where its drawing has air. {@code trunks}: a trunk inside belongs to
     * nobody. {@code yard}: the ground around it has to stay below its floor.
     */
    record Building(String name, int floor, Set<Pos> drawn, Set<Pos> rooms, boolean trunks, boolean yard) {
    }

    /** {@code inside}, {@code around}: blocks to dig away, by building. */
    record Result(Map<Pos, String> blocks, Map<String, Integer> inside, Map<String, Integer> around) {
        int dug() {
            return inside.values().stream().mapToInt(i -> i).sum() + around.values().stream().mapToInt(i -> i).sum();
        }
    }

    /** Ground around a building that gets looked at. */
    static final int REACH = 5;
    /** Level ground right beside the walls. */
    private static final int FLAT = 2;
    /** A heap up to this thick goes away as a whole; of a hill only what is against the walls. */
    static final int HEAP = 9;
    private static final int HILL = 40;
    private static final int GALLERY = 4;
    /** A column that sticks out of the ground, or a hole, of at least this many blocks. */
    private static final int STICKS_OUT = 3;
    private static final int PIT = 5;
    /** Columns to each side that tell how high rough ground should be, and heights that make it a cliff. */
    private static final int ROUGH = 2;
    private static final int CLIFF = 7;
    /** Columns from a street in which a pit gets closed, and how thick the ground over it is. */
    private static final int BESIDE = 10;
    private static final int LID = 5;
    /** Layers of the building whose sides are walls that one walks along. */
    private static final int WALL = 4;

    private ObraInspect() {
    }

    static Building building(String name, ObraModel model, int floor, boolean trunks, boolean yard) {
        Set<Pos> drawn = new HashSet<>();
        Set<Pos> rooms = new HashSet<>();
        model.blocks().forEach((p, s) -> (s.equals(ObraGrid.AIR) ? rooms : drawn).add(p));
        return new Building(name, floor, drawn, rooms, trunks, yard);
    }

    static Result look(List<Building> buildings, Ground ground) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        Map<String, Integer> inside = new LinkedHashMap<>();
        Map<String, Integer> around = new LinkedHashMap<>();
        Set<Pos> drawn = new HashSet<>();
        buildings.forEach(b -> drawn.addAll(b.drawn()));
        for (Building b : buildings) {
            int dug = rooms(b, drawn, ground, blocks);
            if (dug > 0) {
                inside.merge(b.name(), dug, Integer::sum);
            }
        }
        yards(buildings, drawn, ground, blocks, around);
        return new Result(blocks, inside, around);
    }

    /** Columns around the buildings that the inspection levels, so that nobody else heaps up earth there. */
    static Set<Long> yard(List<Building> buildings) {
        return closest(buildings).keySet();
    }

    /** The same columns with how high their ground will be. */
    static Map<Long, Integer> levels(List<Building> buildings) {
        Map<Long, Integer> out = new HashMap<>();
        closest(buildings).forEach((c, near) -> out.put(c, level(near, ObraTerraform.columnX(c),
                ObraTerraform.columnZ(c))));
        return out;
    }

    private static int rooms(Building b, Set<Pos> drawn, Ground ground, Map<Pos, String> out) {
        Map<Long, Integer> tops = new HashMap<>();
        b.drawn().forEach(p -> tops.merge(column(p), p.y(), Math::max));
        int before = out.size();
        for (Pos p : b.rooms()) {
            if (drawn.contains(p) || !lump(b, ground, p.x(), p.y(), p.z())) {
                continue;
            }
            if (p.y() < tops.getOrDefault(column(p), b.floor())) {
                out.put(p, ObraGrid.AIR);
            } else {
                heap(b, drawn, ground, p, out);
            }
        }
        tops.forEach((c, top) -> {
            Pos over = new Pos(ObraTerraform.columnX(c), top + 1, ObraTerraform.columnZ(c));
            if (top >= b.floor() && !drawn.contains(over) && lump(b, ground, over.x(), over.y(), over.z())) {
                heap(b, drawn, ground, over, out);
            }
        });
        return out.size() - before;
    }

    private static boolean lump(Building b, Ground ground, int x, int y, int z) {
        Kind k = ground.at(x, y, z);
        return k == Kind.EARTH || k == Kind.WOOD && b.trunks();
    }

    /** Earth over the building, unless a whole hill is on it. */
    private static void heap(Building b, Set<Pos> drawn, Ground ground, Pos p, Map<Pos, String> out) {
        if (out.containsKey(p)) {
            return;
        }
        int low = p.y();
        int high = p.y();
        while (p.y() - low <= HILL && !drawn.contains(new Pos(p.x(), low - 1, p.z())) && low > b.floor()
                && lump(b, ground, p.x(), low - 1, p.z())) {
            low--;
        }
        while (high - low <= HILL && !drawn.contains(new Pos(p.x(), high + 1, p.z()))
                && lump(b, ground, p.x(), high + 1, p.z())) {
            high++;
        }
        if (high - low + 1 > HEAP && !needle(ground, p.x(), low, high, p.z()) || drawn.contains(new Pos(p.x(), high + 1, p.z()))
                || ground.at(p.x(), high + 1, p.z()) == Kind.KEPT) {
            return;
        }
        for (int y = low; y <= high; y++) {
            out.put(new Pos(p.x(), y, p.z()), ObraGrid.AIR);
        }
        soft(ground, p.x(), high + 1, p.z(), out);
    }

    /** The plants on a block that goes away. */
    private static void soft(Ground ground, int x, int y, int z, Map<Pos, String> out) {
        for (int up = y; up < y + 3 && ground.at(x, up, z) == Kind.SOFT; up++) {
            out.put(new Pos(x, up, z), ObraGrid.AIR);
        }
    }

    private record Near(Building building, int far) {
    }

    /** The closest building of each column around them; of two just as close the higher one, which needs its ground. */
    private static Map<Long, Near> closest(List<Building> buildings) {
        Set<Long> under = new HashSet<>();
        Map<Long, Near> out = new HashMap<>();
        for (Building b : buildings) {
            Map<Long, Integer> far = new HashMap<>();
            Deque<Long> queue = new ArrayDeque<>();
            for (Pos p : b.drawn()) {
                if (p.y() >= b.floor() - 1 && p.y() < b.floor() + WALL) {
                    under.add(column(p));
                    if (b.yard() && p.y() >= b.floor() && far.putIfAbsent(column(p), 0) == null) {
                        queue.add(column(p));
                    }
                }
            }
            while (!queue.isEmpty()) {
                long c = queue.poll();
                int next = far.get(c) + 1;
                for (int dx = -1; dx <= 1 && next <= REACH; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        long n = ObraTerraform.columnKey(ObraTerraform.columnX(c) + dx, ObraTerraform.columnZ(c) + dz);
                        if (far.putIfAbsent(n, next) == null) {
                            queue.add(n);
                        }
                    }
                }
            }
            far.forEach((c, d) -> {
                if (d > 0) {
                    out.merge(c, new Near(b, d), (a, n) -> n.far < a.far
                            || n.far == a.far && n.building.floor() > a.building.floor() ? n : a);
                }
            });
        }
        // what stands lower down does not dig under a building over it, nor inside of any
        out.keySet().removeAll(under);
        return out;
    }

    private static void yards(List<Building> buildings, Set<Pos> drawn, Ground ground, Map<Pos, String> out,
                              Map<String, Integer> around) {
        closest(buildings).forEach((c, near) -> {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            int level = level(near, x, z);
            int dug = cut(near, x, level, z, drawn, ground, out);
            if (dug > 0) {
                around.merge(near.building.name(), dug, Integer::sum);
            }
        });
    }

    /** How high the ground may be there: level beside the walls, then rising with the hill. */
    private static int level(Near near, int x, int z) {
        int over = near.far - FLAT;
        return near.building.floor() - 1 + (over <= 0 ? 0
                : (int) Math.round(over * (0.7 + 0.9 * ObraNature.noise(x, z, 3, 9))));
    }

    private static int cut(Near near, int x, int level, int z, Set<Pos> drawn, Ground ground, Map<Pos, String> out) {
        int top = level;
        while (digs(ground.at(x, top + 1, z)) && !drawn.contains(new Pos(x, top + 1, z)) && top - level <= HILL) {
            top++;
        }
        if (top == level) {
            return 0;
        }
        boolean carried = near.building.drawn().contains(new Pos(x, top + 1, z)); // its own eaves
        if (!carried && (drawn.contains(new Pos(x, top + 1, z)) || ground.at(x, top + 1, z) == Kind.KEPT)) {
            return 0; // somebody stands on it
        }
        if (top - level > HEAP && !carried && !needle(ground, x, level + 1, top, z)) {
            if (near.far > FLAT) {
                return 0;
            }
            top = level + GALLERY;
        }
        for (int y = level; y <= top + 1; y++) {
            for (int[] step : new int[][]{{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                if (ground.at(x + step[0], y, z + step[1]) == Kind.WATER) {
                    return 0; // it would run out
                }
            }
        }
        for (int y = level + 1; y <= top; y++) {
            out.put(new Pos(x, y, z), ObraGrid.AIR);
        }
        soft(ground, x, top + 1, z, out);
        if (ground.soil(x, level, z) && !drawn.contains(new Pos(x, level, z))) {
            out.put(new Pos(x, level, z), "grass_block");
        }
        return top - level;
    }

    /** A single column that was left of a hill, with nothing beside it. */
    private static boolean needle(Ground ground, int x, int low, int high, int z) {
        int open = 0;
        for (int[] step : ObraGrid.STEP) {
            int beside = 0;
            for (int y = low; y <= high; y++) {
                beside += digs(ground.at(x + step[0], y, z + step[1])) ? 1 : 0;
            }
            open += beside * 3 <= high - low + 1 ? 1 : 0;
        }
        return open >= 3;
    }

    /** Height of the bare ground of a column, or null where something else is. */
    interface Surface {
        Integer at(int x, int z);
    }

    /**
     * Levels what digging and filling column by column left in the open: earth columns that stick out on their own and
     * holes one block wide. Adds to {@code out}, which is what changes already.
     */
    static void smooth(int x0, int z0, int x1, int z1, Surface surface, Ground ground, Map<Pos, String> out) {
        Map<Long, Integer> heights = new HashMap<>();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                Integer y = surface.at(x, z);
                while (y != null && ObraGrid.AIR.equals(out.get(new Pos(x, y, z)))) {
                    y--;
                }
                if (y != null) {
                    heights.put(ObraTerraform.columnKey(x, z), y);
                }
            }
        }
        for (int round = 0; round < 2; round++) { // two of them may stand side by side
            for (int x = x0 + 1; x < x1; x++) {
                for (int z = z0 + 1; z < z1; z++) {
                    Integer here = heights.get(ObraTerraform.columnKey(x, z));
                    List<Integer> beside = new ArrayList<>();
                    for (int[] step : ObraGrid.STEP) {
                        beside.add(heights.get(ObraTerraform.columnKey(x + step[0], z + step[1])));
                    }
                    if (here == null || beside.contains(null)) {
                        continue;
                    }
                    beside.sort(null);
                    if (here - beside.get(2) >= STICKS_OUT) {
                        int to = shave(x, here, Math.max(beside.get(2), Math.min(beside.get(3), here - 1)), z, ground,
                                out);
                        heights.put(ObraTerraform.columnKey(x, z), to);
                    } else if (beside.get(0) - here >= 2 && beside.get(0) - here <= PIT
                            && ground.at(x, here, z) == Kind.EARTH) {
                        fill(x, here, beside.get(0), z, ground, out);
                        heights.put(ObraTerraform.columnKey(x, z), beside.get(0));
                    }
                }
            }
        }
    }

    /**
     * Evens out rough ground in the open: every column goes to the middle height of those around it, which leaves
     * slopes and cliffs as they are, and bare earth gets grass. Adds to {@code out} like {@link #smooth}.
     */
    static void even(int x0, int z0, int x1, int z1, Surface surface, Ground ground, Map<Pos, String> out) {
        Map<Long, Integer> heights = new HashMap<>();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                Integer y = surface.at(x, z);
                while (y != null && ObraGrid.AIR.equals(out.get(new Pos(x, y, z)))) {
                    y--;
                }
                if (y != null && ground.at(x, y, z) == Kind.EARTH) {
                    heights.put(ObraTerraform.columnKey(x, z), y);
                }
            }
        }
        Map<Long, Integer> now = heights;
        for (int round = 0; round < 3; round++) {
            Map<Long, Integer> was = now;
            Map<Long, Integer> next = new HashMap<>(was);
            was.forEach((c, y) -> {
                List<Integer> near = new ArrayList<>();
                for (int dx = -ROUGH; dx <= ROUGH; dx++) {
                    for (int dz = -ROUGH; dz <= ROUGH; dz++) {
                        Integer h = was.get(ObraTerraform.columnKey(ObraTerraform.columnX(c) + dx,
                                ObraTerraform.columnZ(c) + dz));
                        if (h != null) {
                            near.add(h);
                        }
                    }
                }
                near.sort(null);
                if (near.size() * 2 > (2 * ROUGH + 1) * (2 * ROUGH + 1) && near.getLast() - near.getFirst() <= CLIFF) {
                    next.put(c, near.get(near.size() / 2));
                }
            });
            now = next;
        }
        now.forEach((c, to) -> {
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            int y = heights.get(c);
            if (to < y && y - to <= CLIFF) {
                shave(x, y, to, z, ground, out);
            } else if (to > y && to - y <= CLIFF) {
                fill(x, y, to, z, ground, out);
            } else if (to == y && !out.containsKey(new Pos(x, y, z)) && ground.soil(x, y, z)
                    && ground.at(x, y + 1, z) == Kind.AIR) {
                out.put(new Pos(x, y, z), "grass_block");
            }
        });
    }

    /**
     * Closes pits beside the streets: open ground that lies deep below a street close by comes up to a gentle slope
     * down from it, when it is ringed by higher ground. Cliffs, wide valleys and shafts with something in them stay.
     * {@code streets}: column to height; {@code open}: natural ground or water, null elsewhere; {@code most}: how
     * high earth may lie beside the buildings.
     */
    static void cover(Map<Long, Integer> streets, Surface open, Map<Long, Integer> most, Ground ground,
                      Map<Pos, String> out) {
        Map<Long, Integer> wanted = new HashMap<>();
        streets.forEach((c, y) -> {
            for (int dx = -BESIDE; dx <= BESIDE; dx++) {
                for (int dz = -BESIDE; dz <= BESIDE; dz++) {
                    int far = (int) Math.round(Math.hypot(dx, dz));
                    if (far <= BESIDE) {
                        wanted.merge(ObraTerraform.columnKey(ObraTerraform.columnX(c) + dx,
                                ObraTerraform.columnZ(c) + dz), y - far / 2, Math::max);
                    }
                }
            }
        });
        most.forEach((c, y) -> wanted.computeIfPresent(c, (k, w) -> Math.min(w, y)));
        Map<Long, Integer> now = new HashMap<>();
        Map<Long, Integer> pits = new HashMap<>();
        wanted.forEach((c, to) -> {
            Integer y = height(c, open, out);
            if (y != null && !streets.containsKey(c)) {
                now.put(c, y);
                if (to - y >= STICKS_OUT) {
                    pits.put(c, to);
                }
            }
        });
        Set<Long> seen = new HashSet<>();
        for (long start : pits.keySet()) {
            if (!seen.add(start)) {
                continue;
            }
            List<Long> pit = new ArrayList<>(List.of(start));
            int deepest = 0;
            boolean ringed = true;
            for (int i = 0; i < pit.size(); i++) {
                long c = pit.get(i);
                int x = ObraTerraform.columnX(c);
                int z = ObraTerraform.columnZ(c);
                int to = pits.get(c);
                deepest = Math.max(deepest, to - now.get(c));
                for (int[] step : ObraGrid.STEP) {
                    long n = ObraTerraform.columnKey(x + step[0], z + step[1]);
                    if (pits.containsKey(n)) {
                        if (seen.add(n)) {
                            pit.add(n);
                        }
                        continue;
                    }
                    Integer beside = height(n, open, out);
                    ringed &= beside == null || to - beside <= STICKS_OUT;
                }
                for (int y = now.get(c) + 1; y <= to && ringed; y++) {
                    ringed = ground.at(x, y, z) != Kind.KEPT;
                }
            }
            if (!ringed || deepest < CLIFF) {
                continue;
            }
            for (long c : pit) {
                int x = ObraTerraform.columnX(c);
                int z = ObraTerraform.columnZ(c);
                int to = pits.get(c);
                for (int y = Math.max(now.get(c) + 1, to - LID); y <= to; y++) { // what lies far below stays a cave
                    out.put(new Pos(x, y, z), y == to ? "grass_block" : y >= to - 2 ? "dirt" : "stone");
                }
            }
        }
    }

    private static Integer height(long c, Surface open, Map<Pos, String> out) {
        int x = ObraTerraform.columnX(c);
        int z = ObraTerraform.columnZ(c);
        Integer y = open.at(x, z);
        if (y == null) {
            return null;
        }
        while (ObraGrid.AIR.equals(out.get(new Pos(x, y, z)))) {
            y--;
        }
        for (String over = out.get(new Pos(x, y + 1, z)); over != null && !over.equals(ObraGrid.AIR);
                over = out.get(new Pos(x, y + 1, z))) {
            y++;
        }
        return y;
    }

    private static int shave(int x, int from, int to, int z, Ground ground, Map<Pos, String> out) {
        Kind over = ground.at(x, from + 1, z);
        if (over != Kind.AIR && over != Kind.SOFT && !out.containsKey(new Pos(x, from + 1, z))) {
            return from;
        }
        for (int y = from; y >= to; y--) {
            if (ground.at(x, y, z) != Kind.EARTH) {
                return from;
            }
        }
        boolean soil = ground.soil(x, to, z) || ground.soil(x, from, z);
        for (int y = to + 1; y <= from; y++) {
            out.put(new Pos(x, y, z), ObraGrid.AIR);
        }
        soft(ground, x, from + 1, z, out);
        if (soil) {
            out.put(new Pos(x, to, z), "grass_block");
        }
        return to;
    }

    private static void fill(int x, int from, int to, int z, Ground ground, Map<Pos, String> out) {
        for (int y = from + 1; y <= to; y++) {
            Kind k = ground.at(x, y, z);
            if (k != Kind.AIR && k != Kind.SOFT && !out.containsKey(new Pos(x, y, z))) {
                return;
            }
        }
        for (int y = from + 1; y <= to; y++) {
            out.put(new Pos(x, y, z), y == to ? "grass_block" : "dirt");
        }
    }

    private static boolean digs(Kind k) {
        return k == Kind.EARTH || k == Kind.WOOD;
    }

    private static long column(Pos p) {
        return ObraTerraform.columnKey(p.x(), p.z());
    }
}
