package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraPather.Style;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntBinaryOperator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraWaysTest {

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final List<String> SIDES = List.of("east", "west", "south", "north");

    private static ObraTerrain land(IntBinaryOperator height) {
        ObraTerrain t = new ObraTerrain(-60, -60, 121);
        for (int x = -60; x <= 60; x++) {
            for (int z = -60; z <= 60; z++) {
                int y = height.applyAsInt(x, z);
                t.set(x, z, y, y, false);
            }
        }
        return t;
    }

    private static Map<Pos, String> join(ObraTerrain t, List<Point> unreached, Point... doors) {
        Map<Point, Style> all = new java.util.LinkedHashMap<>();
        for (Point p : doors) {
            all.put(p, Style.VILLAGE);
        }
        return ObraWays.network(t, null, List.of(new Point(0, 0)), List.of(), all, Map.of(), List.of(),
                ObraWays.Trim.STONE, 120, true, unreached).blocks();
    }

    /** Heights that feet reach from {@code from} over the ground and the roads; steps of a block count as no jump. */
    private static Set<Pos> walk(ObraTerrain natural, Map<Pos, String> road, Pos from) {
        Set<Pos> seen = new HashSet<>(Set.of(from));
        Deque<Pos> queue = new ArrayDeque<>(seen);
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            for (int[] d : DIRS) {
                for (int y = p.y() - 1; y <= p.y() + 1; y++) {
                    Pos n = new Pos(p.x() + d[0], y, p.z() + d[1]);
                    if (natural.inside(n.x(), n.z()) && solid(natural, road, n) && !solid(natural, road, up(n, 1))
                            && !solid(natural, road, up(n, 2)) && (y <= p.y() || !solid(natural, road, up(p, 3)))
                            && !wall(road, n) && seen.add(n)) {
                        queue.add(n);
                    }
                }
            }
        }
        return seen;
    }

    private static Pos up(Pos p, int by) {
        return new Pos(p.x(), p.y() + by, p.z());
    }

    private static boolean wall(Map<Pos, String> road, Pos p) {
        return road.getOrDefault(p, "").endsWith("_wall");
    }

    private static boolean solid(ObraTerrain natural, Map<Pos, String> road, Pos p) {
        String s = road.get(p);
        return s != null ? !s.equals(ObraGrid.AIR) : p.y() <= natural.surface(p.x(), p.z());
    }

    private static int side(String state) {
        for (int d = 0; d < 4; d++) {
            if (state.contains("facing=" + SIDES.get(d))) {
                return d;
            }
        }
        throw new AssertionError(state);
    }

    /** Every step is part of a row of three with a rail on both sides or the hill in its place. */
    private static int rows(ObraTerrain natural, Map<Pos, String> road) {
        int rows = 0;
        for (Map.Entry<Pos, String> e : road.entrySet()) {
            if (!e.getValue().contains("_stairs")) {
                continue;
            }
            Pos p = e.getKey();
            int px = side(e.getValue()) < 2 ? 0 : 1;
            int pz = 1 - px;
            int low = 0;
            while (e.getValue().equals(road.get(new Pos(p.x() - (low + 1) * px, p.y(), p.z() - (low + 1) * pz)))) {
                low++;
            }
            int high = 0;
            while (e.getValue().equals(road.get(new Pos(p.x() + (high + 1) * px, p.y(), p.z() + (high + 1) * pz)))) {
                high++;
            }
            assertEquals("fileira em " + p, 3, low + high + 1);
            for (int side : new int[]{-low - 1, high + 1}) {
                Pos rail = new Pos(p.x() + side * px, p.y(), p.z() + side * pz);
                assertTrue("sem corrimão em " + p, solid(natural, road, rail));
            }
            rows++;
        }
        return rows / 3;
    }

    /** Steps going different ways never touch: there is a whole landing of 3x3 between them. */
    private static void landings(Map<Pos, String> road) {
        List<Map.Entry<Pos, String>> steps = road.entrySet().stream().filter(e -> e.getValue().contains("_stairs"))
                .toList();
        for (Map.Entry<Pos, String> a : steps) {
            for (Map.Entry<Pos, String> b : steps) {
                if (side(a.getValue()) / 2 != side(b.getValue()) / 2
                        && Math.abs(a.getKey().y() - b.getKey().y()) <= 1) {
                    assertTrue(a + " " + b, Math.max(Math.abs(a.getKey().x() - b.getKey().x()),
                            Math.abs(a.getKey().z() - b.getKey().z())) > 1);
                }
            }
        }
    }

    @Test
    public void aStreetOnLevelGroundIsThreeWideAndLeavesTheGroundAlone() {
        ObraTerrain t = land((x, z) -> 64);
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> road = join(t, unreached, new Point(30, 12));
        assertTrue(unreached.isEmpty());
        assertTrue(road.entrySet().stream().noneMatch(e -> e.getKey().y() != 64 && !e.getValue().equals("air")));
        assertTrue(road.values().stream().noneMatch(s -> s.contains("stairs") || s.contains("wall")));
        assertTrue(walk(land((x, z) -> 64), road, new Pos(0, 64, 0)).contains(new Pos(30, 64, 12)));
    }

    @Test
    public void aCliffIsClimbedOnWideFlightsWithRailsAndLandings() {
        IntBinaryOperator cliff = (x, z) -> x < 20 ? 64 : 64 + Math.min(26, (x - 19) * 4);
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> road = join(land(cliff), unreached, new Point(40, 0));
        assertTrue(unreached.isEmpty());
        assertTrue(rows(land(cliff), road) >= 20);
        landings(road);
        assertTrue(walk(land(cliff), road, new Pos(0, 64, 0)).contains(new Pos(40, 90, 0)));
    }

    @Test
    public void noNarrowStairsWhereTheyDoNotFit() {
        IntBinaryOperator hill = (x, z) -> x < 10 ? 64 : 64 + Math.min(10, x - 9);
        ObraTerrain t = land(hill);
        t.take(8, -60, 24, -3); // houses leave four blocks between them, too few for three and the rails
        t.take(8, 2, 24, 40);
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> road = join(t, unreached, new Point(40, 0));
        assertTrue(unreached.isEmpty());
        assertTrue(road.keySet().stream().noneMatch(p -> p.x() >= 9 && p.x() <= 20 && p.z() > -3 && p.z() < 2));
        rows(land(hill), road);
        assertTrue(road.keySet().stream().anyMatch(p -> p.z() > 40));
    }

    @Test
    public void whoLivesUpThereSharesTheWayUp() {
        IntBinaryOperator hill = (x, z) -> x < 15 ? 64 : 64 + Math.min(16, (x - 14) * 2);
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> road = join(land(hill), unreached, new Point(40, -20), new Point(40, 0), new Point(40, 25));
        assertTrue(unreached.isEmpty());
        assertTrue("fileiras " + rows(land(hill), road), rows(land(hill), road) <= 16);
        Set<Pos> feet = walk(land(hill), road, new Pos(0, 64, 0));
        for (int z : new int[]{-20, 0, 25}) {
            assertTrue(feet.contains(new Pos(40, 80, z)));
        }
    }

    @Test
    public void aRavineIsCrossedOnADeckWithRails() {
        IntBinaryOperator ravine = (x, z) -> x > 10 && x < 20 ? 50 : 70;
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> road = join(land(ravine), unreached, new Point(35, 0));
        assertTrue(unreached.isEmpty());
        for (int z = -1; z <= 1; z++) {
            assertEquals("stone_bricks", road.get(new Pos(15, 70, z)));
        }
        assertEquals("stone_brick_wall", road.get(new Pos(15, 71, 2)));
        assertEquals("stone_brick_wall", road.get(new Pos(15, 71, -2)));
        assertTrue(road.keySet().stream().anyMatch(p -> p.y() == 51)); // pillars down to the ground
    }

    @Test
    public void aDoorShutInIsToldAbout() {
        ObraTerrain t = land((x, z) -> x >= 20 && x <= 40 && Math.abs(z) <= 10
                && (x < 23 || x > 37 || Math.abs(z) > 7) ? 70 : 64);
        t.take(20, -10, 40, -8);
        t.take(20, 8, 40, 10);
        t.take(20, -10, 22, 10);
        t.take(38, -10, 40, 10);
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> road = join(t, unreached, new Point(30, 0));
        assertEquals(List.of(new Point(30, 0)), unreached);
        assertTrue(road.isEmpty());
    }

    @Test
    public void everyTownHasItsOwnMaterial() {
        assertEquals("sandstone_stairs", ObraWays.Trim.like("cut_sandstone").stairs());
        assertEquals("polished_blackstone_brick_wall", ObraWays.Trim.like("polished_blackstone_bricks").wall());
        assertEquals("diorite_wall", ObraWays.Trim.like("quartz_bricks").wall());
        assertEquals(ObraWays.Trim.STONE, ObraWays.Trim.like("stone_bricks"));
        assertFalse(ObraWays.Trim.ALL.isEmpty());
    }

    @Test
    public void aWayUpGoesOverTheStreetBelow() {
        IntBinaryOperator cliff = (x, z) -> z > 25 ? 88 : 64; // the street to the east door lies right before it
        ObraTerrain t = land(cliff);
        t.take(-60, 14, -2, 25);
        t.take(6, 14, 60, 25);
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> road = join(t, unreached, new Point(40, 10), new Point(-40, 10), new Point(2, 40));
        assertTrue(unreached.isEmpty());
        assertTrue(walk(land(cliff), road, new Pos(0, 64, 0)).contains(new Pos(2, 88, 40)));
    }

    @Test
    public void theFloorAroundAHouseIsPartOfTheStreet() {
        ObraTerrain t = land((x, z) -> 64);
        t.take(10, -60, 20, -1); // only two columns are free between the houses, but their yards are as level
        t.take(10, 2, 20, 60);
        List<Point> unreached = new ArrayList<>();
        join(t, unreached, new Point(40, 0));
        assertTrue(unreached.isEmpty());
    }

    @Test
    public void aDoorInsideItsYardGetsAStreetFromTheEdgeOfTheYard() {
        ObraTerrain t = land((x, z) -> 64);
        t.take(24, -8, 40, 8);
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> road = join(t, unreached, new Point(30, 0));
        assertTrue(unreached.isEmpty());
        assertTrue(road.keySet().stream().anyMatch(p -> p.x() == 23));
        assertTrue(road.keySet().stream().noneMatch(p -> p.x() > 24 && Math.abs(p.z()) < 8));
    }

    @Test
    public void onlyWhatPeopleWalkIntoCountsAsGroundUnderAFloor() {
        ObraTerrain land = land((x, z) -> Math.abs(x) <= 5 && Math.abs(z) <= 5 ? 90 : 64);
        ObraTerrain hall = land((x, z) -> 64);
        ObraTerrain cave = land((x, z) -> Math.abs(x) <= 5 && Math.abs(z) <= 5 ? 20 : 64);
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                hall.setLid(x, z, 80);
                cave.setLid(x, z, 30);
            }
        }
        assertEquals(121, land.walkIns(hall).size());
        assertTrue(land.walkIns(cave).isEmpty());
    }
}
