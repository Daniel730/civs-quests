package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.DistrictKind;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.Terrace;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Level ground made ready for the buildings that are still to come, in the sizes that Civs asks for. A plot opens to
 * ground that people already walk on, so it may be a niche in the hillside or lie under an upper floor. Pure.
 */
final class ObraPlots {

    /** Side of a plot and how many of them a town gets at most; Civs buildings are as wide as twice their radius + 1. */
    private static final int[][] WANTED = {{15, 2}, {13, 4}, {11, 3}, {9, 7}, {7, 3}};
    /** Height over the ground that has to be free under an upper floor. */
    static final int HEADROOM = 11;
    private static final int TALL = 20;
    static final int BANK = 3;                 // columns around a plot where the ground leans to it
    private static final int ALLEY = 2;        // columns between a plot and anything else
    private static final int CUT = 5;
    /** Where the hill is higher than that, it is dug into and its top stays. */
    private static final int HALL = 13;
    private static final int ROOF = 5;
    private static final int DUG = 8;          // what a column of such a hall counts for
    private static final int FILL = 3;
    private static final int STREET = 40;      // columns of a road that is not just a patch of gravel
    private static final int CLIMB = 8;        // a street to a plot does not go up or down more than this
    private static final int WALK = 70;        // no further from the streets than this
    private static final double DEAREST = 6.0;
    private static final int TREE = 12;

    record Plan(List<Terrace> plots, ObraModel model) {
    }

    /**
     * The way in: the column in front of the middle of a side, the quarter turns of a building that looks there, and
     * the street that is {@code steps} away.
     */
    record Front(Point at, int turns, int steps, Point street) {
    }

    /** How far every column is on foot, and from which street. */
    record Walks(int[] steps, int[] street) {
    }

    private record Candidate(Rect area, int y, Front front, double score, boolean hung) {
    }

    private ObraPlots() {
    }

    /**
     * Steps on foot from {@code from} or the closest street to every column; -1 where nobody gets without a climb. The
     * town has its one way up the hill already.
     */
    static Walks walks(ObraTerrain land, Collection<Point> from) {
        int n = land.size;
        int[] steps = new int[n * n];
        Arrays.fill(steps, -1);
        int[] street = new int[n * n]; // index of its column
        Deque<Integer> queue = new ArrayDeque<>();
        for (int i : streets(land)) {
            steps[i] = 0;
            street[i] = i;
            queue.add(i);
        }
        boolean alone = queue.isEmpty(); // a town without streets starts at its middle
        for (Point p : from) {
            int i = (p.x() - land.x0) * n + p.z() - land.z0;
            if (alone && land.inside(p.x(), p.z())) {
                steps[i] = 0;
                street[i] = i;
                queue.add(i);
            }
        }
        while (!queue.isEmpty()) {
            int i = queue.poll();
            int x = land.x0 + i / n;
            int z = land.z0 + i % n;
            for (int[] step : ObraGrid.STEP) {
                int nx = x + step[0];
                int nz = z + step[1];
                int next = (nx - land.x0) * n + nz - land.z0;
                if (land.open(nx, nz) && !land.water(nx, nz) && steps[next] < 0
                        && Math.abs(land.surface(nx, nz) - land.surface(x, z)) <= 1
                        && Math.abs(land.surface(nx, nz) - land.surface(land.x0 + street[i] / n, land.z0
                        + street[i] % n)) <= CLIMB) {
                    street[next] = street[i];
                    steps[next] = steps[i] + 1;
                    queue.add(next);
                }
            }
        }
        return new Walks(steps, street);
    }

    /** Forgets the patches of gravel that look like a road and lead nowhere. */
    static void clearPatches(ObraTerrain land) {
        Set<Integer> streets = new HashSet<>(streets(land));
        for (int i = 0; i < land.size * land.size; i++) {
            if (!streets.contains(i)) {
                land.setRoad(land.x0 + i / land.size, land.z0 + i % land.size, false);
            }
        }
    }

    /** Columns of the roads that lead somewhere; gravel in the grass does not. */
    private static List<Integer> streets(ObraTerrain land) {
        int n = land.size;
        List<Integer> out = new ArrayList<>();
        boolean[] seen = new boolean[n * n];
        for (int start = 0; start < n * n; start++) {
            if (seen[start] || !land.road(land.x0 + start / n, land.z0 + start % n)) {
                continue;
            }
            seen[start] = true;
            List<Integer> part = new ArrayList<>(List.of(start));
            for (int i = 0; i < part.size(); i++) {
                int x = land.x0 + part.get(i) / n;
                int z = land.z0 + part.get(i) % n;
                for (int[] step : ObraGrid.STEP) {
                    int nx = x + step[0];
                    int nz = z + step[1];
                    int next = (nx - land.x0) * n + nz - land.z0;
                    if (land.road(nx, nz) && !seen[next] && Math.abs(land.surface(nx, nz) - land.surface(x, z)) <= 1) {
                        seen[next] = true;
                        part.add(next);
                    }
                }
            }
            if (part.size() >= STREET) {
                out.addAll(part);
            }
        }
        return out;
    }

    /** The side of the plot that is the closest to the streets, or null when none can be walked to. */
    static Front front(ObraTerrain land, Walks walks, Rect a, int y) {
        Front best = null;
        for (int turns = 0; turns < 4; turns++) {
            Point at = before(a, turns, 0, 1);
            boolean flat = true;
            for (int side = -1; side <= 1; side++) {
                for (int far = 1; far <= ALLEY; far++) {
                    Point p = before(a, turns, side, far);
                    flat &= land.open(p.x(), p.z()) && !land.water(p.x(), p.z())
                            && Math.abs(land.surface(p.x(), p.z()) - y) <= far;
                }
            }
            if (!flat) {
                continue;
            }
            int i = (at.x() - land.x0) * land.size + at.z() - land.z0;
            int steps = walks.steps[i];
            if (steps >= 0 && (best == null || steps < best.steps)) {
                best = new Front(at, turns, steps, new Point(land.x0 + walks.street[i] / land.size,
                        land.z0 + walks.street[i] % land.size));
            }
        }
        return best;
    }

    /** {@code far} columns in front of a side, {@code side} columns from its middle. */
    private static Point before(Rect a, int turns, int side, int far) {
        int[] out = ObraGrid.STEP[turns];
        int half = (a.maxX() - a.minX()) / 2;
        return new Point((a.minX() + a.maxX()) / 2 + out[0] * (half + far) + (out[0] == 0 ? side : 0),
                (a.minZ() + a.maxZ()) / 2 + out[1] * (half + far) + (out[0] == 0 ? 0 : side));
    }

    /**
     * New plots besides those in {@code kept}. {@code land}: the town from above, with everything marked that has to
     * stay; {@code under}: the same from under its upper floors, for the plots down there. {@code first}:
     * buildings that already wait for a plot, which choose before all others and lie in the open, because nobody knows
     * how high they get; {@code reserved}: ids of the kept ones that wait for such a building. Without
     * {@code more} there are no others.
     */
    static Plan plan(ObraTerrain land, ObraTerrain under, int cx, int cz, int radius, Collection<Point> from,
                     List<Terrace> kept, int firstId, List<ObraNeeds.Need> first, Set<Integer> reserved, boolean more) {
        List<Terrace> plots = new ArrayList<>();
        List<Rect> busy = new ArrayList<>();
        kept.forEach(t -> busy.add(t.area().grow(ALLEY)));
        Walks above = walks(land, from);
        Walks below = walks(under, from);
        int id = firstId;
        List<int[]> wanted = new ArrayList<>();
        first.forEach(n -> wanted.add(new int[]{n.side(), 1, n.least()}));
        for (int[] want : more ? WANTED : new int[0][]) {
            wanted.add(new int[]{want[0], want[1] - (int) kept.stream().filter(t -> side(t) == want[0]
                    && !reserved.contains(t.id())).count(), 0});
        }
        Map<Integer, List<Candidate>> open = new HashMap<>();
        for (int at = 0; at < wanted.size(); at++) {
            int[] want = wanted.get(at);
            int side = want[0];
            int left = want[1];
            if (left <= 0) {
                continue;
            }
            List<Candidate> found = new ArrayList<>(open.computeIfAbsent(side, s -> candidates(land, above, cx, cz,
                    radius, s, false)));
            if (want[2] == 0) {
                found.addAll(candidates(under, below, cx, cz, radius, side, true));
            }
            found.sort(Comparator.comparingDouble(Candidate::score)); // stable, so ties go to the first one
            for (Candidate c : found) {
                Rect door = doorstep(c);
                if (left == 0) {
                    break;
                }
                if (busy.stream().anyMatch(r -> ObraPlanner.touch(r, c.area) || ObraPlanner.touch(r, door))) {
                    continue;
                }
                busy.add(c.area.grow(ALLEY));
                busy.add(door);
                int[] range = heights(c.hung ? under : land, c.area);
                plots.add(new Terrace(id++, DistrictKind.LOTE, c.area, c.y, BANK, range[1] - c.y >= 4,
                        c.y - range[0] >= 4));
                left--;
            }
            if (left > 0 && side - 2 >= want[2] && want[2] > 0) { // a smaller one of its kind is better than none
                wanted.add(at + 1, new int[]{side - 2, left, want[2]});
            }
        }
        reachable(land, under, from, plots, kept);
        Map<Pos, String> blocks = new LinkedHashMap<>(model(land, plots.stream().filter(t -> !hung(under, t)).toList()));
        blocks.putAll(model(under, plots.stream().filter(t -> hung(under, t)).toList()));
        return new Plan(plots, ObraGrid.model(List.of(blocks)));
    }

    /** The plot lies under an upper floor. */
    static boolean hung(ObraTerrain under, Terrace t) {
        return covered(under, t, Integer.MAX_VALUE);
    }

    /** What is over the plot, be it a floor or a stray block, leaves no room for a building with a high roof. */
    static boolean low(ObraTerrain under, Terrace t) {
        return covered(under, t, TALL);
    }

    private static boolean covered(ObraTerrain under, Terrace t, int height) {
        Rect a = t.area();
        for (int x = a.minX(); x <= a.maxX(); x++) {
            for (int z = a.minZ(); z <= a.maxZ(); z++) {
                Integer lid = under.lid(x, z);
                if (lid != null && lid > t.targetY() && lid - t.targetY() < height) {
                    return true;
                }
            }
        }
        return false;
    }

    static int side(Terrace t) {
        return t.area().maxX() - t.area().minX() + 1;
    }

    private static Rect doorstep(Candidate c) {
        Point a = before(c.area, c.front.turns, -1, 1);
        Point b = before(c.area, c.front.turns, 1, ALLEY);
        return new Rect(Math.min(a.x(), b.x()), Math.min(a.z(), b.z()), Math.max(a.x(), b.x()),
                Math.max(a.z(), b.z()));
    }

    /** One plot may close the way to another. */
    private static void reachable(ObraTerrain land, ObraTerrain under, Collection<Point> from, List<Terrace> plots,
                                  List<Terrace> kept) {
        boolean lost = true;
        while (lost) {
            List<Terrace> all = new ArrayList<>(kept);
            all.addAll(plots);
            ObraTerrain up = land.copy();
            ObraTerrain down = under.copy();
            all.forEach(t -> take(hung(under, t) ? down : up, t));
            Walks above = walks(up, from);
            Walks below = walks(down, from);
            Terrace shut = plots.stream().filter(t -> hung(under, t) ? front(down, below, t.area(), t.targetY()) == null
                    : front(up, above, t.area(), t.targetY()) == null).reduce((a, b) -> b).orElse(null);
            lost = shut != null && plots.remove(shut);
        }
    }

    static void take(ObraTerrain land, Terrace t) {
        land.take(t.area().minX(), t.area().minZ(), t.area().maxX(), t.area().maxZ());
        rim(t).forEach(p -> { // looks like a road and is none
            if (land.inside(p.x(), p.z())) {
                land.setRoad(p.x(), p.z(), false);
            }
        });
    }

    /** Where the ground shows how far the plot goes. */
    static List<Pos> rim(Terrace t) {
        List<Pos> out = new ArrayList<>();
        Rect a = t.area();
        for (int x = a.minX(); x <= a.maxX(); x++) {
            for (int z = a.minZ(); z <= a.maxZ(); z++) {
                if (x == a.minX() || x == a.maxX() || z == a.minZ() || z == a.maxZ()) {
                    out.add(new Pos(x, t.targetY(), z));
                }
            }
        }
        return out;
    }

    /** The street to the plot from the closest one, or null when there is no easy way. */
    static ObraModel street(ObraTerrain land, Front front, ObraWays.Trim trim, int maxDistance) {
        List<Point> unreached = new ArrayList<>();
        ObraModel out = ObraWays.network(land, null, List.of(front.street), List.of(), Map.of(front.at,
                ObraPather.Style.VILLAGE), Map.of(front.at, land.surface(front.at.x(), front.at.z())), List.of(), trim,
                maxDistance, false, unreached);
        return unreached.isEmpty() ? out : null;
    }

    private static List<Candidate> candidates(ObraTerrain land, Walks walks, int cx, int cz, int radius, int side,
                                              boolean hung) {
        List<Candidate> out = new ArrayList<>();
        int half = side / 2;
        for (int x = cx - radius + half; x <= cx + radius - half; x++) {
            for (int z = cz - radius + half; z <= cz + radius - half; z++) {
                Rect a = new Rect(x - half, z - half, x + half, z + half);
                Rect wide = a.grow(ALLEY);
                if (land.takenIn(wide.minX(), wide.minZ(), wide.maxX(), wide.maxZ()) > 0 || land.heldIn(wide)) {
                    continue;
                }
                Candidate best = null;
                Set<Integer> tried = new HashSet<>();
                for (int turns = 0; turns < 4; turns++) {
                    Point door = before(a, turns, 0, 1);
                    int y = land.surface(door.x(), door.z());
                    if (!tried.add(y)) {
                        continue;
                    }
                    Front front = front(land, walks, a, y);
                    double cost = front == null || front.steps > WALK ? DEAREST : cost(land, walks, a, y, hung);
                    if (cost >= DEAREST) {
                        continue;
                    }
                    double score = cost + front.steps * 0.12 + Math.abs(y - land.surface(front.street.x(),
                            front.street.z())) * 0.8 + Math.hypot(x - cx, z - cz) * 0.08;
                    if (best == null || score < best.score) {
                        best = new Candidate(a, y, front, score, hung);
                    }
                }
                if (best != null) {
                    out.add(best);
                }
            }
        }
        return out;
    }

    /** How much earth has to move, or {@link #DEAREST} when the ground does not allow it. */
    private static double cost(ObraTerrain land, Walks walks, Rect a, int y, boolean hung) {
        int covered = 0;
        boolean dug = false;
        int cut = 0;
        int fill = 0;
        int levelCols = 0;
        int playerDisturbed = 0;
        int playerFlat = 0;
        for (int x = a.minX(); x <= a.maxX(); x++) {
            for (int z = a.minZ(); z <= a.maxZ(); z++) {
                int now = land.surface(x, z);
                int base = land.baseline(x, z);
                Integer lid = land.lid(x, z);
                covered += lid != null ? 1 : 0;
                if (walks.steps[(x - land.x0) * land.size + z - land.z0] == 0 || land.water(x, z)
                        || y - now > FILL || now - y > CUT
                        || y - base > FILL || base - y > CUT
                        || lid != null && lid - y < HEADROOM) {
                    return DEAREST;
                }
                if (Math.abs(now - y) <= 2) {
                    levelCols++;
                }
                if (land.playerEdited(x, z)) {
                    if (Math.abs(now - y) > 1) {
                        playerDisturbed++;
                    } else {
                        playerFlat++;
                    }
                }
                dug |= now - y > CUT;
                cut += now - y > CUT ? DUG : Math.max(0, now - y);
                fill += Math.max(0, y - now);
            }
        }
        int totalCols = (a.maxX() - a.minX() + 1) * (a.maxZ() - a.minZ() + 1);
        if (levelCols * 5 < totalCols * 2 || playerDisturbed * 4 > totalCols) { // respect natural level and player terrain
            return DEAREST;
        }
        for (int x = a.minX() - BANK - 1; !hung && x <= a.maxX() + BANK + 1; x++) { // nobody's walls lose their footing
            for (int z = a.minZ() - BANK - 1; z <= a.maxZ() + BANK + 1; z++) {
                if (land.inside(x, z) && !land.hollow(x, z) && (land.taken(x, z)
                        || walks.steps[(x - land.x0) * land.size + z - land.z0] == 0) && land.surface(x, z) > y + 3) {
                    return DEAREST;
                }
            }
        }
        for (int x = a.minX() - BANK; dug && x <= a.maxX() + BANK; x++) { // the pillars of an upper floor stay
            for (int z = a.minZ() - BANK; z <= a.maxZ() + BANK; z++) {
                if (land.hollow(x, z)) {
                    return DEAREST;
                }
            }
        }
        if (hung != covered > 0) { // it belongs to the other way of looking
            return DEAREST;
        }
        double columns = (a.maxX() - a.minX() + 1) * (a.maxZ() - a.minZ() + 1);
        return cut / columns * 1.2 + fill / columns * 2.5
                + (playerDisturbed * 1.5 - playerFlat * 0.25) / columns;
    }

    /** There is enough rock over the column to dig a hall into the hill. */
    private static boolean inside(ObraTerrain land, int x, int z, int y) {
        return land.lid(x, z) == null && land.surface(x, z) - y >= HALL + ROOF && !land.gapUnder(x, z,
                land.surface(x, z) - ROOF);
    }

    private static int[] heights(ObraTerrain land, Rect a) {
        int[] range = {Integer.MAX_VALUE, Integer.MIN_VALUE};
        for (int x = a.minX(); x <= a.maxX(); x++) {
            for (int z = a.minZ(); z <= a.maxZ(); z++) {
                range[0] = Math.min(range[0], land.surface(x, z));
                range[1] = Math.max(range[1], land.surface(x, z));
            }
        }
        return range;
    }

    /** Level ground with an edge of coarse dirt, and banks of earth or rock that lean to it. */
    static Map<Pos, String> model(ObraTerrain land, List<Terrace> plots) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        for (Terrace t : plots) { // first the banks, so that no bank spoils another plot
            Rect a = t.area();
            for (int x = a.minX() - BANK; x <= a.maxX() + BANK; x++) {
                for (int z = a.minZ() - BANK; z <= a.maxZ() + BANK; z++) {
                    int off = Math.max(Math.max(a.minX() - x, x - a.maxX()), Math.max(a.minZ() - z, z - a.maxZ()));
                    if (off <= 0 || !land.inside(x, z) || land.taken(x, z) || land.heldIn(new Rect(x, z, x, z))
                            || land.playerEdited(x, z) || land.road(x, z) || land.water(x, z)
                            || land.lid(x, z) != null) {
                        continue;
                    }
                    int now = land.surface(x, z);
                    int rough = (int) (3 * ObraNature.noise(x, z, 3, 6));
                    int high = t.targetY() + off + (rough > 0 ? 1 : 0);
                    int low = t.targetY() - off - (rough > 1 ? 1 : 0);
                    if (now > high && now - t.targetY() <= CUT + BANK) {
                        dig(blocks, x, z, now, high, now - high > 2 ? rock(x, high, z) : "grass_block");
                    } else if (now < low && low - now <= 2) {
                        fill(blocks, x, z, land.floor(x, z), low, "grass_block");
                    }
                }
            }
        }
        for (Terrace t : plots) {
            Rect a = t.area();
            for (int x = a.minX(); x <= a.maxX(); x++) {
                for (int z = a.minZ(); z <= a.maxZ(); z++) {
                    int now = land.surface(x, z);
                    boolean edge = x == a.minX() || x == a.maxX() || z == a.minZ() || z == a.maxZ();
                    String top = edge ? "coarse_dirt" : land.lid(x, z) != null ? "moss_block"
                            : "grass_block";
                    int y = t.targetY();
                    if (now - y > CUT) {
                        int roof = y + HALL + (int) (3 * ObraNature.noise(x, z, 3, 7));
                        for (int over = y + 1; over <= roof; over++) {
                            blocks.put(new Pos(x, over, z), ObraGrid.AIR);
                        }
                        blocks.put(new Pos(x, y, z), edge ? top : "moss_block");
                        blocks.put(new Pos(x, y - 1, z), "dirt");
                        continue;
                    }
                    if (now >= y) {
                        dig(blocks, x, z, now, y, top);
                        blocks.put(new Pos(x, y - 1, z), "dirt");
                        blocks.put(new Pos(x, y - 2, z), "dirt"); // what was dug may have been over a hollow
                    } else {
                        fill(blocks, x, z, land.floor(x, z), y, top);
                    }
                    Integer lid = land.lid(x, z);
                    for (int over = Math.max(now, y) + 1; over <= Math.max(now, y) + TREE
                            && (lid == null || over < lid); over++) {
                        blocks.put(new Pos(x, over, z), ObraGrid.AIR);
                    }
                }
            }
        }
        return blocks;
    }

    private static void dig(Map<Pos, String> blocks, int x, int z, int now, int to, String top) {
        for (int y = to + 1; y <= now + 2; y++) {
            blocks.put(new Pos(x, y, z), ObraGrid.AIR);
        }
        blocks.put(new Pos(x, to, z), top);
    }

    private static void fill(Map<Pos, String> blocks, int x, int z, int floor, int to, String top) {
        for (int y = floor; y < to; y++) {
            blocks.put(new Pos(x, y, z), "dirt");
        }
        blocks.put(new Pos(x, to, z), top);
    }

    private static String rock(int x, int y, int z) {
        return switch (Math.floorMod(x * 31 + y * 17 + z * 13, 7)) {
            case 0 -> "tuff";
            case 1, 2 -> "andesite";
            default -> "stone";
        };
    }

    /** Posts with a lamp at the corners of the front, and at the back too under an upper floor, on free ground. */
    static Map<Pos, String> posts(ObraTerrain land, Terrace t, Front front, Set<Long> streets) {
        Map<Pos, String> out = new LinkedHashMap<>();
        List<Integer> sides = land.lid(front.at.x(), front.at.z()) != null
                || land.lid((t.area().minX() + t.area().maxX()) / 2, (t.area().minZ() + t.area().maxZ()) / 2) != null
                ? List.of(front.turns, front.turns + 2) : List.of(front.turns);
        for (int turns : sides) {
            for (int end : new int[]{-1, 1}) {
                Point p = before(t.area(), turns % 4, end * (side(t) / 2), 1);
                int y = land.surface(p.x(), p.z());
                if (land.inside(p.x(), p.z()) && !land.taken(p.x(), p.z()) && !land.water(p.x(), p.z())
                        && !streets.contains(ObraTerraform.columnKey(p.x(), p.z())) && Math.abs(y - t.targetY()) <= 1) {
                    out.put(new Pos(p.x(), y + 1, p.z()), "stone_brick_wall");
                    out.put(new Pos(p.x(), y + 2, p.z()), "lantern");
                }
            }
        }
        return out;
    }

    /** Where the building goes on the plots that are free and wide enough, the tightest first. */
    static List<Spot> suggest(ObraShape shape, ObraTerrain land, List<Terrace> plots, Collection<Point> from,
                              int count) {
        Walks walks = walks(land, from);
        int width = Math.max(shape.maxX() - shape.minX(), shape.maxZ() - shape.minZ()) + 1;
        List<Spot> out = new ArrayList<>();
        plots.stream().filter(t -> side(t) >= width).sorted(Comparator.comparingInt(ObraPlots::side)).limit(count)
                .forEach(t -> {
                    Rect a = t.area();
                    Front front = front(land, walks, a, t.targetY());
                    int turns = front == null ? 0 : front.turns;
                    int mx = (a.minX() + a.maxX()) / 2;
                    int mz = (a.minZ() + a.maxZ()) / 2;
                    Rect r = shape.rect(new Spot(mx, 0, mz, turns)); // its middle is not always the middle of the plot
                    out.add(new Spot(mx + shift(r.minX(), r.maxX(), a.minX(), a.maxX()), t.targetY() + 1,
                            mz + shift(r.minZ(), r.maxZ(), a.minZ(), a.maxZ()), turns));
                });
        return out;
    }

    private static int shift(int min, int max, int from, int to) {
        return min < from ? from - min : max > to ? to - max : 0;
    }

    static boolean covers(Terrace t, Rect r) {
        Rect a = t.area();
        return r.minX() >= a.minX() && r.maxX() <= a.maxX() && r.minZ() >= a.minZ() && r.maxZ() <= a.maxZ();
    }
}
