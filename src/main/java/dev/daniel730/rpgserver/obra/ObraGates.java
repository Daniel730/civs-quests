package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraWalls.Gate;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where the gates of a wall open: on each side, the place whose ground needs the least digging for a road that goes
 * from the gate down (or up) to the ground on both sides. The wall draws that same road.
 */
final class ObraGates {

    /** How far from the middle of the wall a gate's road may go before it has to meet the ground. */
    static final int ROAD = 26;
    /** The gatehouse ends here and the road begins. */
    static final int DOOR = 5;
    static final int WIDTH = 2;
    private static final int CORNER = 16;      // room for the corner towers next to the gatehouse
    private static final int CLIMB = 2;        // height that people get over from one block to the next
    private static final int LEDGE = 4;        // ground to look at after the end of a road
    private static final int WILD = 250;       // open ground outside that is worth going to
    private static final double DEAD_END = 400;

    /** Height of a road {@code far} blocks from the wall, from {@link #DOOR} on. */
    record Road(int[] heights, boolean arrives, double work) {
        int end() {
            return DOOR + heights.length - 1;
        }
    }

    private final ObraTerrain land;
    private final int cx;
    private final int cz;
    private final int r;
    private final Collection<Rect> movable;
    private final Map<Long, Integer> parts = new HashMap<>();
    private final List<Integer> sizes = new ArrayList<>();
    private final int town;

    private ObraGates(ObraTerrain land, int cx, int cz, int r, Collection<Rect> movable) {
        this.land = land;
        this.cx = cx;
        this.cz = cz;
        this.r = r;
        this.movable = movable;
        label();
        this.town = middle();
    }

    /**
     * The best gate for each side; the ones in {@code fixed} stay as they are. {@code movable}: buildings that would
     * make way for a gate.
     */
    static Map<String, Gate> choose(ObraTerrain land, int cx, int cz, int r, boolean round, Map<String, Gate> fixed,
                                    Collection<Rect> movable) {
        ObraGates gates = new ObraGates(land, cx, cz, r, movable);
        Map<String, Gate> out = new HashMap<>();
        // a round wall bends away from a gate that goes far along it
        int reach = round ? (int) Math.sqrt(2 * r) : r - CORNER;
        for (int d = 0; d < 4; d++) {
            String side = ObraGrid.SIDES[d];
            if (fixed.containsKey(side)) {
                out.put(side, fixed.get(side));
                continue;
            }
            double least = Double.MAX_VALUE;
            int best = 0;
            for (int i = 0; i <= 2 * reach; i++) {
                int shift = i % 2 == 0 ? i / 2 : -(i / 2 + 1);
                if (Math.abs(shift) > reach) {
                    continue;
                }
                double cost = gates.cost(ObraGrid.STEP[d][0], ObraGrid.STEP[d][1], shift);
                if (cost < least) {
                    least = cost;
                    best = shift;
                }
            }
            out.put(side, new Gate(best, WIDTH));
        }
        return out;
    }

    static String text(Map<String, Gate> gates) {
        return gates.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e -> e.getKey() + ":"
                + e.getValue().shift() + ":" + e.getValue().halfWidth()).collect(java.util.stream.Collectors
                .joining(";"));
    }

    static Map<String, Gate> parse(String text) {
        Map<String, Gate> out = new HashMap<>();
        for (String one : text.split(";")) {
            String[] p = one.split(":");
            out.put(p[0], new Gate(Integer.parseInt(p[1]), Integer.parseInt(p[2])));
        }
        return out;
    }

    private double cost(int dx, int dz, int shift) {
        int x = cx + dx * r + (dx != 0 ? 0 : shift);
        int z = cz + dz * r + (dx != 0 ? shift : 0);
        double cost = Math.abs(shift) * 0.4;
        int g = land.surface(x, z);
        for (int a = -WIDTH - 5; a <= WIDTH + 5; a++) {
            for (int b = -4; b <= 4; b++) {
                int px = x + (dx != 0 ? b : a);
                int pz = z + (dx != 0 ? a : b);
                cost += land.taken(px, pz) ? 60 : Math.max(0, Math.abs(land.surface(px, pz) - g) - 1) * 0.5;
            }
        }
        cost += land.water(x, z) ? 80 : 0;
        for (int face : new int[]{-1, 1}) {
            Road road = road(land, x, z, dx * face, dz * face, WIDTH, g);
            cost += road.work;
            Rect strip = strip(x, z, dx * face, dz * face, road.end());
            cost += movable.stream().filter(m -> ObraPlanner.touch(m, strip)).count() * 12;
            int part = part(x + dx * face * (road.end() + 1), z + dz * face * (road.end() + 1));
            boolean inside = face < 0;
            boolean useful = part >= 0 && (inside ? part == town : sizes.get(part) >= WILD);
            cost += road.arrives && useful ? 0 : DEAD_END;
        }
        return cost;
    }

    /** Ground that the gatehouse and the road on one side of it need. */
    static Rect strip(int x, int z, int dx, int dz, int end) {
        int side = WIDTH + 2;
        return new Rect(Math.min(x, x + dx * end) - (dx == 0 ? side : 0), Math.min(z, z + dz * end) - (dz == 0 ? side : 0),
                Math.max(x, x + dx * end) + (dx == 0 ? side : 0), Math.max(z, z + dz * end) + (dz == 0 ? side : 0));
    }

    /**
     * The road that leaves the gate at ({@code x}, {@code z}) towards ({@code dx}, {@code dz}) at height {@code g}:
     * one step up or down at a time until it lies on the ground. Its work counts the blocks to dig and to fill.
     */
    static Road road(ObraTerrain land, int x, int z, int dx, int dz, int half, int g) {
        List<Integer> heights = new ArrayList<>();
        double work = 0;
        int h = g;
        boolean arrives = false;
        for (int far = DOOR; far <= ROAD && !arrives; far++) {
            int ground = ground(land, x + dx * far, z + dz * far, dx, half);
            int next = ground(land, x + dx * (far + 1), z + dz * (far + 1), dx, half);
            // starts to climb or to go down in time when the ground ahead is already on the other side
            h += Integer.signum(ground - h) == Integer.signum(next - h) || ground == h ? Integer.signum(ground - h) : 0;
            heights.add(h);
            for (int a = -half - 1; a <= half + 1; a++) {
                int px = x + dx * far + (dx != 0 ? 0 : a);
                int pz = z + dz * far + (dx != 0 ? a : 0);
                work += land.taken(px, pz) ? 60 : Math.abs(land.surface(px, pz) - h) * 0.6;
                work += land.water(px, pz) ? 2 : 0;
            }
            arrives = far >= DOOR + 2 && Math.abs(ground - h) <= 1 && Math.abs(next - h) <= 1
                    && goesOn(land, x + dx * far, z + dz * far, dx, dz, half);
        }
        work += heights.size() * 0.5;
        return new Road(heights.stream().mapToInt(Integer::intValue).toArray(), arrives, work);
    }

    /** No cliff right after the road. */
    private static boolean goesOn(ObraTerrain land, int x, int z, int dx, int dz, int half) {
        int last = ground(land, x, z, dx, half);
        for (int far = 1; far <= LEDGE; far++) {
            int next = ground(land, x + dx * far, z + dz * far, dx, half);
            if (Math.abs(next - last) > CLIMB + 1) {
                return false;
            }
            last = next;
        }
        return true;
    }

    /** Usual height across the road. */
    private static int ground(ObraTerrain land, int x, int z, int dx, int half) {
        int[] all = new int[2 * half + 1];
        for (int a = -half; a <= half; a++) {
            all[a + half] = land.surface(x + (dx != 0 ? 0 : a), z + (dx != 0 ? a : 0));
        }
        java.util.Arrays.sort(all);
        return all[half];
    }

    // ---- where people can walk ----------------------------------------------

    private static final int[][] STEP = ObraGrid.STEP;

    /** Splits the ground on each side of the wall in parts that people can cross without climbing. */
    private void label() {
        Set<Long> seen = new HashSet<>();
        for (int x = land.x0; x < land.x0 + land.size; x++) {
            for (int z = land.z0; z < land.z0 + land.size; z++) {
                if (!walkable(x, z) || !seen.add(ObraTerraform.columnKey(x, z))) {
                    continue;
                }
                int size = 0;
                Deque<int[]> queue = new ArrayDeque<>(List.of(new int[]{x, z}));
                while (!queue.isEmpty()) {
                    int[] at = queue.poll();
                    parts.put(ObraTerraform.columnKey(at[0], at[1]), sizes.size());
                    size++;
                    for (int[] step : STEP) {
                        int nx = at[0] + step[0];
                        int nz = at[1] + step[1];
                        if (walkable(nx, nz) && Math.abs(land.surface(nx, nz) - land.surface(at[0], at[1])) <= CLIMB
                                && seen.add(ObraTerraform.columnKey(nx, nz))) {
                            queue.add(new int[]{nx, nz});
                        }
                    }
                }
                sizes.add(size);
            }
        }
    }

    private boolean walkable(int x, int z) {
        double far = Math.max(Math.abs(x - cx), Math.abs(z - cz));
        return land.inside(x, z) && !land.taken(x, z) && !land.water(x, z) && Math.abs(far - r) > 3;
    }

    private int part(int x, int z) {
        Map<Integer, Integer> near = new HashMap<>();
        for (int a = -2; a <= 2; a++) {
            for (int b = -2; b <= 2; b++) {
                Integer part = parts.get(ObraTerraform.columnKey(x + a, z + b));
                if (part != null) {
                    near.merge(part, 1, Integer::sum);
                }
            }
        }
        return near.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(-1);
    }

    /** The part where most of the middle of the town is. */
    private int middle() {
        Map<Integer, Integer> count = new HashMap<>();
        for (int x = cx - r / 2; x <= cx + r / 2; x++) {
            for (int z = cz - r / 2; z <= cz + r / 2; z++) {
                Integer part = parts.get(ObraTerraform.columnKey(x, z));
                if (part != null) {
                    count.merge(part, 1, Integer::sum);
                }
            }
        }
        return count.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(-1);
    }
}
