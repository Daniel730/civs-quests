package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ObraStairsTest {

    private static final int RISE = 8;

    /** A flight of stone stairs, 3 wide, from low ground at 64 (x < 0) to a plateau at 72 (x >= 8). */
    private static class Hill implements ObraStairs.Blocks {
        final Map<Pos, ObraStairs.Kind> made = new HashMap<>();
        final List<Pos> steps = new ArrayList<>();
        boolean ours;

        Hill() {
            for (int x = 0; x < RISE; x++) {
                for (int z = -1; z <= 1; z++) {
                    Pos step = new Pos(x, 65 + x, z);
                    steps.add(step);
                    made.put(step, ObraStairs.Kind.FLOOR);
                    made.put(new Pos(x, 64 + x, z), ObraStairs.Kind.FLOOR);
                }
                made.put(new Pos(x, 66 + x, 2), ObraStairs.Kind.RAIL);
            }
        }

        @Override
        public ObraStairs.Kind at(int x, int y, int z) {
            ObraStairs.Kind m = made.get(new Pos(x, y, z));
            int ground = x >= RISE ? 64 + RISE : 64;
            return m != null ? m : y <= ground ? ObraStairs.Kind.EARTH : ObraStairs.Kind.OPEN;
        }

        @Override
        public boolean ours(int x, int y, int z) {
            return ours;
        }

        @Override
        public boolean closed(int x, int y, int z) {
            return false;
        }
    }

    @Test
    public void aRailingOfTheMasterBesideThemIsNotTheirs() {
        Pos rail = new Pos(3, 69, 2);
        Hill hill = new Hill() {
            @Override
            public boolean ours(int x, int y, int z) {
                return rail.equals(new Pos(x, y, z));
            }
        };
        Set<Pos> blocks = ObraStairs.find(hill.steps, hill).getFirst().blocks();
        assertFalse(blocks.contains(rail));
        assertTrue(blocks.contains(new Pos(4, 70, 2)));
    }

    @Test
    public void findsAFlightWithItsBearersRailAndEnds() {
        Hill hill = new Hill();
        List<ObraStairs.Stairs> found = ObraStairs.find(hill.steps, hill);
        assertEquals(1, found.size());
        ObraStairs.Stairs stairs = found.getFirst();
        assertTrue(stairs.blocks().containsAll(hill.steps));
        assertTrue("bearers", stairs.blocks().contains(new Pos(3, 67, 0)));
        assertTrue("handrail", stairs.blocks().contains(new Pos(3, 69, 2)));
        assertEquals(64, stairs.low().getFirst().y());
        assertEquals(72, stairs.high().getFirst().y());
        assertTrue(stairs.over(68));
        assertFalse(stairs.over(80));
    }

    @Test
    public void theMastersOwnStepsAndShortOnesAreNotKept() {
        Hill hill = new Hill();
        hill.ours = true;
        assertTrue(ObraStairs.find(hill.steps, hill).isEmpty());
        hill.ours = false;
        assertTrue(ObraStairs.find(hill.steps.stream().filter(p -> p.y() < 68).toList(), hill).isEmpty());
    }

    // ---- the flights that the master builds ---------------------------------

    /** Steps of a road climbing east from 64; {@code beside}: how far below the steps the ground at their sides lies. */
    private static Map<Pos, String> flight(int length, int beside, Set<Point> doors) {
        ObraTerrain land = new ObraTerrain(-20, -20, 41);
        Map<Pos, String> road = new LinkedHashMap<>();
        Map<Point, Integer> level = new LinkedHashMap<>();
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int y = 64 + Math.max(0, Math.min(length, x));
                land.set(x, z, y - (z == 0 ? 0 : beside), y - (z == 0 ? 0 : beside), false);
            }
        }
        for (int x = 0; x < length; x++) {
            level.put(new Point(x, 0), 64 + x);
            road.put(new Pos(x, 64 + x, 0), "coarse_dirt");
            road.put(new Pos(x, 65 + x, 0),
                    "stone_brick_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]");
        }
        ObraPather.handrails(road, level, land, doors);
        return road;
    }

    @Test
    public void longFlightsGetARailOnBothOpenSides() {
        Map<Pos, String> road = flight(6, 3, Set.of());
        for (int x = 0; x < 6; x++) {
            for (int z : new int[]{-1, 1}) {
                assertEquals("stone_brick_wall", road.get(new Pos(x, 66 + x, z)));
                assertEquals("stone_bricks", road.get(new Pos(x, 65 + x, z)));
                assertEquals("stone_bricks", road.get(new Pos(x, 64 + x, z)));
            }
        }
        Set<Pos> rails = new HashSet<>();
        ObraPather.rails(road, rails::add);
        assertTrue("the next road takes them away", rails.contains(new Pos(2, 68, 1)));
        assertTrue(rails.contains(new Pos(2, 67, 1)));
    }

    @Test
    public void noRailOnTheSlopeItselfOrOnAFewSteps() {
        assertFalse(flight(6, 0, Set.of()).containsValue("stone_brick_wall"));
        assertFalse(flight(3, 3, Set.of()).containsValue("stone_brick_wall"));
    }

    @Test
    public void railsLeaveDoorsOpen() {
        assertNull(flight(6, 3, Set.of(new Point(2, 2))).get(new Pos(2, 68, 1)));
    }

    @Test
    public void threeWideClimbAlignsAllThreeRowsAndStairs() {
        ObraTerrain land = new ObraTerrain(-10, -10, 30);
        List<Point> center = new ArrayList<>();
        int[] heights = new int[10];
        boolean[] bridge = new boolean[10];
        for (int x = 0; x < 10; x++) {
            int y = x < 2 ? 64 : x < 8 ? 64 + (x - 1) : 70;
            for (int z = -10; z <= 10; z++) {
                land.set(x, z, y, y, false);
            }
            center.add(new Point(x, 0));
            heights[x] = y;
        }
        ObraPather.Route route = new ObraPather.Route(center, heights, bridge);
        Map<Pos, String> blocks = new LinkedHashMap<>(
                ObraPather.paveRoute(route, land, ObraPather.Style.STONE, 1, null, false).blocks());
        Map<Point, Integer> level = new LinkedHashMap<>();
        Map<Point, ObraPather.Style> styles = new LinkedHashMap<>();
        blocks.forEach((p, state) -> {
            if (!state.equals(ObraGrid.AIR) && !ObraPather.railing(state)) {
                level.put(new Point(p.x(), p.z()), p.y());
                styles.put(new Point(p.x(), p.z()), ObraPather.Style.STONE);
            }
        });
        for (int x = 2; x < 8; x++) {
            int mid = level.get(new Point(x, 0));
            assertEquals("row z=-1 must match center at x=" + x, mid, (int) level.get(new Point(x, -1)));
            assertEquals("row z=+1 must match center at x=" + x, mid, (int) level.get(new Point(x, 1)));
        }
        ObraPather.steps(blocks, level, styles, land);
        for (int x = 3; x < 7; x++) {
            int y = heights[x];
            for (int z = -1; z <= 1; z++) {
                assertTrue("aligned stairs expected at (" + x + "," + (y + 1) + "," + z + ")",
                        ObraPather.step(blocks.getOrDefault(new Pos(x, y + 1, z), "")));
            }
        }
    }

    @Test
    public void alleyClimbAlignsBothRowsInAllDirections() {
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : dirs) {
            ObraTerrain land = new ObraTerrain(-15, -15, 31);
            List<Point> center = new ArrayList<>();
            int[] heights = new int[8];
            boolean[] bridge = new boolean[8];
            for (int x = -15; x <= 15; x++) {
                for (int z = -15; z <= 15; z++) {
                    int along = x * d[0] + z * d[1];
                    int y = 64 + Math.max(0, Math.min(6, along - 1));
                    land.set(x, z, y, y, false);
                }
            }
            for (int i = 0; i < 8; i++) {
                center.add(new Point(d[0] * i, d[1] * i));
                heights[i] = 64 + Math.max(0, Math.min(6, i - 1));
            }
            Map<Pos, String> blocks = ObraPather.paveRoute(
                    new ObraPather.Route(center, heights, bridge), land, ObraPather.Style.STONE,
                    ObraPather.ALLEY, null, false).blocks();
            Map<Point, Integer> top = new LinkedHashMap<>();
            blocks.forEach((p, state) -> {
                if (!state.equals(ObraGrid.AIR) && !ObraPather.railing(state)) {
                    top.merge(new Point(p.x(), p.z()), p.y(), Math::max);
                }
            });
            for (int i = 2; i < 6; i++) {
                Point c = center.get(i);
                int mid = top.get(c);
                Point side = d[0] != 0 ? new Point(c.x(), c.z() + 1) : new Point(c.x() + 1, c.z());
                assertEquals("alley side must match center along (" + d[0] + "," + d[1] + ") step " + i,
                        mid, (int) top.get(side));
            }
        }
    }

    @Test
    public void mountainRampNearHillsideHasSolidFoundation() {
        ObraTerrain land = new ObraTerrain(-5, -5, 15);
        for (int x = -5; x < 10; x++) {
            for (int z = -5; z < 10; z++) {
                land.set(x, z, 64, 64, false);
            }
        }
        List<Point> center = List.of(new Point(0, 0), new Point(1, 0), new Point(2, 0));
        int[] heights = {66, 67, 68};
        boolean[] bridge = {true, true, true}; // MOUNTAIN_RAMP flags bridge at s.y - surf >= 2
        Map<Pos, String> blocks = ObraPather.paveRoute(
                new ObraPather.Route(center, heights, bridge), land, ObraPather.Style.STONE, 0, null, false).blocks();
        for (int i = 0; i < center.size(); i++) {
            Point c = center.get(i);
            for (int y = 65; y < heights[i]; y++) {
                String fill = blocks.get(new Pos(c.x(), y, c.z()));
                assertTrue("missing solid foundation at (" + c.x() + "," + y + "," + c.z() + ")",
                        fill != null && !fill.equals(ObraGrid.AIR));
            }
        }
    }

    /** Rough ground that climbs from 64 to 78 along x; the rows of the slope lag behind each other. */
    private static ObraTerrain slope() {
        ObraTerrain land = new ObraTerrain(-30, -30, 60);
        for (int x = -30; x < 30; x++) {
            for (int z = -30; z < 30; z++) {
                int y = 64 + Math.max(0, Math.min(14, x + Math.floorMod(z, 2)));
                land.set(x, z, y, y, false);
            }
        }
        return land;
    }

    private static Map<Point, Pos> steps(Map<Point, ObraPather.Style> doors) {
        List<Point> unreached = new ArrayList<>();
        Map<Point, Pos> out = new HashMap<>();
        ObraPather.network(slope(), List.of(new Point(-20, 0)), doors, 90, true, unreached).blocks().forEach((p, s) -> {
            if (ObraPather.step(s)) {
                out.put(new Point(p.x(), p.z()), p);
            }
        });
        assertEquals(List.of(), unreached);
        assertFalse(out.isEmpty());
        return out;
    }

    @Test
    public void stepsBesideEachOtherAreEquallyHigh() {
        Map<Point, Pos> steps = steps(Map.of(new Point(22, 0), ObraPather.Style.STONE));
        steps.forEach((at, step) -> {
            Pos beside = steps.get(new Point(at.x(), at.z() + 1));
            assertTrue(step + " beside " + beside, beside == null || beside.y() == step.y());
        });
    }

    @Test
    public void neighboursShareOneFlight() {
        Map<Point, ObraPather.Style> doors = new LinkedHashMap<>();
        doors.put(new Point(22, 0), ObraPather.Style.STONE);
        doors.put(new Point(22, 6), ObraPather.Style.STONE);
        Map<Point, Pos> steps = steps(doors);
        for (int x = -30; x < 30; x++) {
            int at = x;
            List<Point> across = steps.keySet().stream().filter(p -> p.x() == at).toList();
            assertTrue(across.toString(), across.size() <= 3);
        }
    }

    @Test
    public void desertHandrailsUseSandstoneAndRailsCollectsThem() {
        ObraTerrain land = new ObraTerrain(-20, -20, 41);
        Map<Pos, String> road = new LinkedHashMap<>();
        Map<Point, Integer> level = new LinkedHashMap<>();
        Map<Point, ObraPather.Style> styles = new HashMap<>();
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int y = 64 + Math.max(0, Math.min(5, x));
                land.set(x, z, y - (z == 0 ? 0 : 3), y - (z == 0 ? 0 : 3), false);
            }
        }
        for (int x = 0; x < 5; x++) {
            Point p = new Point(x, 0);
            level.put(p, 64 + x);
            styles.put(p, ObraPather.Style.DESERT);
            road.put(new Pos(x, 64 + x, 0), "sandstone");
            road.put(new Pos(x, 65 + x, 0),
                    "sandstone_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]");
        }
        ObraPather.handrails(road, level, styles, land, Set.of());
        assertEquals("sandstone_wall", road.get(new Pos(2, 68, 1)));
        assertEquals("sandstone", road.get(new Pos(2, 67, 1)));
        Set<Pos> rails = new HashSet<>();
        ObraPather.rails(road, rails::add);
        assertTrue(rails.contains(new Pos(2, 68, 1)));
        assertTrue(rails.contains(new Pos(2, 67, 1)));
    }

    @Test
    public void cliffRailsProtectShortFlightsOverDrop() {
        ObraTerrain land = new ObraTerrain(-20, -20, 41);
        Map<Pos, String> road = new LinkedHashMap<>();
        Map<Point, Integer> level = new LinkedHashMap<>();
        Map<Point, ObraPather.Style> styles = new HashMap<>();
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int y = 64 + Math.max(0, Math.min(2, x));
                land.set(x, z, y - (z == 0 ? 0 : 4), y - (z == 0 ? 0 : 4), false);
            }
        }
        for (int x = 0; x < 2; x++) {
            Point p = new Point(x, 0);
            level.put(p, 64 + x);
            styles.put(p, ObraPather.Style.STONE);
            road.put(new Pos(x, 64 + x, 0), "stone_bricks");
            road.put(new Pos(x, 65 + x, 0),
                    "stone_brick_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]");
        }
        ObraPather.cliffRails(road, level, styles, land, Set.of());
        assertEquals("stone_brick_wall", road.get(new Pos(0, 66, 1)));
        assertEquals("stone_bricks", road.get(new Pos(0, 65, 1)));
        assertEquals("stone_brick_wall", road.get(new Pos(1, 67, -1)));
    }

    @Test
    public void aFlightThatHangsInTheAirIsNobodysStairs() {
        Hill hill = new Hill();
        assertTrue(ObraStairs.stands(new java.util.HashSet<>(hill.steps), hill));
        ObraStairs.Blocks sky = new ObraStairs.Blocks() {
            @Override
            public ObraStairs.Kind at(int x, int y, int z) {
                return hill.made.getOrDefault(new Pos(x, y, z), ObraStairs.Kind.OPEN);
            }

            @Override
            public boolean ours(int x, int y, int z) {
                return false;
            }

            @Override
            public boolean closed(int x, int y, int z) {
                return false;
            }
        };
        assertTrue(!ObraStairs.stands(new java.util.HashSet<>(hill.steps), sky));
    }
}
