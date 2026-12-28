package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraPatherTest {

    private static ObraTerrain flat(int half, int y) {
        ObraTerrain t = new ObraTerrain(-half, -half, half * 2 + 1);
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                t.set(x, z, y, y, false);
            }
        }
        return t;
    }

    @Test
    public void routesAroundTakenObstacle() {
        ObraTerrain terrain = flat(15, 64);
        terrain.take(-1, -4, 1, 4);

        List<Point> path = ObraPather.findPath(terrain, new Point(-6, 0), List.of(new Point(6, 0)), 40);
        assertFalse("path should exist around obstacle", path.isEmpty());
        for (Point p : path) {
            assertFalse("path must not cut through obstacle at " + p, terrain.taken(p.x(), p.z()));
        }
        Point last = path.getLast();
        assertTrue(Math.abs(last.x() - 6) + Math.abs(last.z()) <= 2);
    }

    @Test
    public void avoidsSteepCliffAndRoutesThroughPass() {
        ObraTerrain terrain = flat(15, 64);
        for (int z = -15; z <= 15; z++) {
            if (z != 6) {
                terrain.set(0, z, 68, 68, false); // cliff of +4 blocks
            }
        }
        List<Point> path = ObraPather.findPath(terrain, new Point(-5, 0), List.of(new Point(5, 0)), 40);
        assertFalse(path.isEmpty());
        assertTrue("path must go through flat pass at z=6", path.contains(new Point(0, 6)));
    }

    @Test
    public void stopsEarlyWhenMeetingExistingRoad() {
        ObraTerrain terrain = flat(20, 64);
        for (int z = -15; z <= 15; z++) {
            terrain.setRoad(2, z, true);
        }
        List<Point> path = ObraPather.findPath(terrain, new Point(-8, 0), List.of(new Point(15, 0)), 40);
        assertFalse(path.isEmpty());
        Point last = path.getLast();
        assertTrue("path should join road at x=2 instead of duplicating to x=15", last.x() == 2);
    }

    @Test
    public void pavesBridgeOverNarrowWaterAndRespectsTakenColumns() {
        ObraTerrain terrain = flat(10, 64);
        for (int z = -10; z <= 10; z++) {
            terrain.set(0, z, 60, 64, false); // water channel at x=0
        }
        terrain.take(-2, 1, -2, 1);

        List<Point> path = ObraPather.findPath(terrain, new Point(-5, 0), List.of(new Point(5, 0)), 30);
        assertFalse(path.isEmpty());
        ObraModel model = ObraPather.pave(path, terrain, ObraPather.Style.VILLAGE, 1);
        Map<Pos, String> blocks = model.blocks();

        assertEquals("oak_planks", blocks.get(new Pos(0, 64, 0)));
        assertEquals(ObraGrid.AIR, blocks.get(new Pos(0, 65, 0)));
        assertFalse("taken column must never be paved", blocks.containsKey(new Pos(-2, 64, 1)));
    }

    /** Flat ground split by a wall from one side to the other, with a railing in it. */
    private static ObraTerrain fenced() {
        ObraTerrain t = new ObraTerrain(-20, -20, 41);
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                t.set(x, z, 64, 64, x == 0);
            }
        }
        t.setRail(0, 5, true);
        return t;
    }

    @Test
    public void opensARailingWhenThereIsNoWayRound() {
        ObraTerrain t = fenced();
        assertTrue(t.taken(0, 5) && t.rail(0, 5) && !t.rail(0, 4));
        List<Point> path = ObraPather.findPath(t, new Point(-10, 0), List.of(new Point(10, 0)), 40);
        assertTrue(path.contains(new Point(0, 5)));
        ObraModel road = ObraPather.pave(path, t, ObraPather.Style.VILLAGE, 1);
        assertEquals(ObraGrid.AIR, road.blocks().get(new ObraGrid.Pos(0, 65, 5)));
        assertFalse(road.blocks().containsKey(new ObraGrid.Pos(0, 65, 4)));
    }

    @Test
    public void roadsClimbOneBlockAtATimeAndLeaveTheHillside() {
        ObraTerrain t = new ObraTerrain(-20, -20, 41);
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int h = z > 0 ? 90 : 64 + (x > 0 ? x / 4 * 3 : 0);
                t.set(x, z, h, h, false);
            }
        }
        List<Point> path = ObraPather.findPath(t, new Point(-10, 0), List.of(new Point(18, 0)), 40);
        assertFalse(path.isEmpty());
        ObraModel road = ObraPather.pave(path, t, ObraPather.Style.VILLAGE, 1);
        int last = 64;
        for (Point p : path) {
            int y = last + 1;
            while (ObraGrid.AIR.equals(road.blocks().getOrDefault(new ObraGrid.Pos(p.x(), y, p.z()), ObraGrid.AIR))) {
                y--;
            }
            assertTrue(Math.abs(y - last) <= 1);
            last = y;
        }
        assertTrue(road.blocks().keySet().stream().noneMatch(p -> p.z() > 0));
    }

    @Test
    public void avenuesJoinEveryGateAndGoRoundHouses() {
        ObraTerrain t = new ObraTerrain(-30, -30, 61);
        for (int x = -30; x <= 30; x++) {
            for (int z = -30; z <= 30; z++) {
                t.set(x, z, 64, 64, Math.abs(x) <= 3 && Math.abs(z) <= 3);
            }
        }
        dev.daniel730.rpgserver.obra.ObraShape.Rect house = new dev.daniel730.rpgserver.obra.ObraShape.Rect(-4, 10, 4, 18);
        java.util.Set<Long> streets = ObraAvenues.plan(t, List.of(new ObraAvenues.Gate(new Point(0, 28), 0, -1),
                new ObraAvenues.Gate(new Point(28, 0), -1, 0)), new Point(0, 0), List.of(house));
        assertTrue(streets.contains(ObraTerraform.columnKey(0, 27)) && streets.contains(ObraTerraform.columnKey(10, 0)));
        for (int x = -4; x <= 4; x++) {
            for (int z = 10; z <= 18; z++) {
                assertFalse(streets.contains(ObraTerraform.columnKey(x, z)));
            }
        }
        assertFalse(streets.contains(ObraTerraform.columnKey(0, 0)));
    }

    @Test
    public void pickBlockIsDeterministicAcrossStyles() {
        for (ObraPather.Style style : ObraPather.Style.values()) {
            String first = ObraPather.pickBlock(12, -34, style);
            String second = ObraPather.pickBlock(12, -34, style);
            assertEquals(first, second);
        }
        assertEquals(ObraPather.Style.STONE, ObraPather.Style.forStyle(CivsStyle.CASTELO));
        assertEquals(ObraPather.Style.DESERT, ObraPather.Style.forStyle(CivsStyle.DESERTO));
        assertEquals(ObraPather.Style.VILLAGE, ObraPather.Style.forStyle(CivsStyle.MEDIEVAL));
        assertEquals(ObraPather.Style.DESERT, ObraPather.Style.forPalette("deserto"));
        assertEquals(ObraPather.Style.STONE, ObraPather.Style.forPalette("pedra"));
    }

    @Test
    public void continuesPastAdjacentRoadWhenStartingOnOne() {
        ObraTerrain terrain = flat(20, 64);
        for (int x = -10; x <= 10; x++) {
            terrain.setRoad(x, 0, true);
        }
        List<Point> path = ObraPather.findPath(terrain, new Point(-8, 0), List.of(new Point(8, 0)), 40);
        assertFalse(path.isEmpty());
        Point last = path.getLast();
        assertTrue("starting on a road must still reach the target building instead of stopping early",
                Math.abs(last.x() - 8) + Math.abs(last.z()) <= 2);
    }

    @Test
    public void routesUpTwoBlockStepAndPlacesSteppingBlock() {
        ObraTerrain terrain = flat(12, 64);
        for (int x = 0; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                terrain.set(x, z, 66, 66, false); // +2 step across the whole width
            }
        }
        List<Point> path = ObraPather.findPath(terrain, new Point(-5, 0), List.of(new Point(5, 0)), 30);
        assertFalse("dy == 2 should be traversable", path.isEmpty());
        ObraModel model = ObraPather.pave(path, terrain, ObraPather.Style.VILLAGE, 0);
        assertTrue("should place intermediate step block at y=65",
                model.blocks().containsKey(new Pos(-1, 65, 0)));
    }

    @Test
    public void lowAndHighPartShareOneClimbOfStone() {
        ObraTerrain terrain = new ObraTerrain(-40, -40, 81);
        for (int x = -40; x <= 40; x++) {
            for (int z = -40; z <= 40; z++) {
                int y = 64 + Math.max(0, Math.min(16, x));
                terrain.set(x, z, y, y, false);
            }
        }
        java.util.Map<Point, ObraPather.Style> doors = new java.util.LinkedHashMap<>();
        for (int z : new int[]{-24, 0, 24}) {
            doors.put(new Point(-12, z), ObraPather.Style.VILLAGE);
            doors.put(new Point(28, z), ObraPather.Style.VILLAGE);
        }
        List<Point> unreached = new java.util.ArrayList<>();
        ObraModel net = ObraPather.network(terrain, List.of(new Point(-30, 0)), doors, 120, true, unreached);
        assertEquals(List.of(), unreached);
        assertTrue(net.blocks().values().stream().noneMatch(b -> b.contains("oak_stairs") || b.contains("spruce_stairs")));
        List<Integer> across = net.blocks().entrySet().stream()
                .filter(e -> e.getKey().x() == 8 && !e.getValue().equals(ObraGrid.AIR) && !e.getValue().equals("dirt"))
                .map(e -> e.getKey().z()).distinct().sorted().toList();
        assertTrue("climbs at " + across, !across.isEmpty() && across.getLast() - across.getFirst() <= 6);
    }

    @Test
    public void theClimbKeepsClearOfTheHouses() {
        ObraTerrain terrain = new ObraTerrain(-40, -40, 81);
        for (int x = -40; x <= 40; x++) {
            for (int z = -40; z <= 40; z++) {
                int y = 64 + Math.max(0, Math.min(16, x));
                terrain.set(x, z, y, y, false);
            }
        }
        terrain.take(2, -14, 12, -2); // houses on the slope, with a lane between them
        terrain.take(2, 2, 12, 14);
        java.util.Map<Point, ObraPather.Style> doors = new java.util.LinkedHashMap<>();
        for (int z : new int[]{-6, 0, 6}) {
            doors.put(new Point(-12, z), ObraPather.Style.VILLAGE);
            doors.put(new Point(24, z), ObraPather.Style.VILLAGE);
        }
        List<Point> unreached = new java.util.ArrayList<>();
        ObraModel net = ObraPather.network(terrain, List.of(new Point(-20, 0)), doors, 120, true, unreached);
        assertEquals(List.of(), unreached);
        List<Integer> across = net.blocks().entrySet().stream()
                .filter(e -> e.getKey().x() == 8 && !e.getValue().equals(ObraGrid.AIR) && !e.getValue().equals("dirt"))
                .map(e -> e.getKey().z()).distinct().sorted().toList();
        assertTrue("climbs at " + across, !across.isEmpty()
                && (across.getFirst() > 15 || across.getLast() < -15) && across.getLast() - across.getFirst() <= 6);
    }

    @Test
    public void villageSplitsOnlyAtARealStep() {
        assertEquals(Integer.valueOf(72), ObraPather.split(List.of(64, 65, 64, 80, 81, 82)));
        assertEquals(null, ObraPather.split(List.of(64, 66, 68, 70, 72, 74)));
        assertEquals(null, ObraPather.split(List.of(64, 65, 64, 65, 80)));
    }

    @Test
    public void stoneAndDesertPickBlockUseCohesiveMaterials() {
        java.util.Set<String> stoneAllowed = java.util.Set.of("stone_bricks", "andesite");
        java.util.Set<String> desertAllowed = java.util.Set.of("smooth_sandstone", "sandstone", "cut_sandstone");
        for (int x = -10; x < 10; x++) {
            for (int z = -5; z < 5; z++) {
                String s = ObraPather.pickBlock(x * 7, z * 11, ObraPather.Style.STONE);
                assertTrue("Unexpected STONE block: " + s, stoneAllowed.contains(s));
                String d = ObraPather.pickBlock(x * 7, z * 11, ObraPather.Style.DESERT);
                assertTrue("Unexpected DESERT block: " + d, desertAllowed.contains(d));
            }
        }
    }

    @Test
    public void desertTownClimbAndRoadsStaySandstone() {
        ObraTerrain terrain = new ObraTerrain(-35, -35, 71);
        for (int x = -35; x <= 35; x++) {
            for (int z = -35; z <= 35; z++) {
                int y = 64 + Math.max(0, Math.min(12, x));
                terrain.set(x, z, y, y, false);
            }
        }
        java.util.Map<Point, ObraPather.Style> doors = new java.util.LinkedHashMap<>();
        for (int z : new int[]{-16, 0, 16}) {
            doors.put(new Point(-12, z), ObraPather.Style.DESERT);
            doors.put(new Point(22, z), ObraPather.Style.DESERT);
        }
        List<Point> unreached = new java.util.ArrayList<>();
        Map<Pos, String> blocks = ObraPather.network(terrain, List.of(new Point(-25, 0)), doors, 100, true, unreached).blocks();
        assertEquals(List.of(), unreached);
        assertFalse("DESERT town must not place dirt_path", blocks.containsValue("dirt_path"));
        assertTrue("DESERT town climb should place sandstone_stairs",
                blocks.values().stream().anyMatch(b -> b.startsWith("sandstone_stairs")));
        assertTrue("DESERT town climb must not place stone_brick_stairs",
                blocks.values().stream().noneMatch(b -> b.startsWith("stone_brick_stairs")));
    }

    @Test
    public void waterBridgeCurbsAreContinuous() {
        ObraTerrain terrain = flat(14, 64);
        for (int x = -4; x <= 4; x++) {
            for (int z = -14; z <= 14; z++) {
                terrain.set(x, z, 60, 64, false);
            }
        }
        List<Point> path = new java.util.ArrayList<>();
        for (int x = -7; x <= 7; x++) {
            path.add(new Point(x, 0));
        }
        Map<Pos, String> blocks = ObraPather.pave(path, terrain, ObraPather.Style.STONE, 1).blocks();
        for (int x = -2; x <= 2; x++) {
            assertEquals("Expected continuous curb rail at (" + x + ",65,-2)",
                    "stone_brick_wall", blocks.get(new Pos(x, 65, -2)));
            assertEquals("Expected continuous curb rail at (" + x + ",65,2)",
                    "stone_brick_wall", blocks.get(new Pos(x, 65, 2)));
        }
    }

    @Test
    public void flatCliffRoadGetsHandrailsAndSkipsDoors() {
        ObraTerrain terrain = flat(12, 64);
        for (int x = -12; x <= 12; x++) {
            terrain.set(x, -1, 60, 60, false); // 4-block sheer cliff right beside z=0
            terrain.set(x, -2, 60, 60, false);
        }
        Map<Pos, String> road = new java.util.LinkedHashMap<>();
        Map<Point, Integer> level = new java.util.LinkedHashMap<>();
        Map<Point, ObraPather.Style> styles = new java.util.HashMap<>();
        for (int x = -5; x <= 5; x++) {
            Point p = new Point(x, 0);
            level.put(p, 64);
            styles.put(p, ObraPather.Style.STONE);
            road.put(new Pos(x, 64, 0), "stone_bricks");
        }
        ObraPather.cliffRails(road, level, styles, terrain, java.util.Set.of(new Point(0, 0)));
        assertEquals("stone_brick_wall", road.get(new Pos(-3, 65, -1)));
        assertEquals("stone_bricks", road.get(new Pos(-3, 64, -1)));
        assertFalse("Door edge must stay open", road.containsKey(new Pos(0, 65, -1)));
    }

    @Test
    public void findRouteWithSmallTargetSetAndExistingLevelReachesGoal() {
        ObraTerrain terrain = flat(20, 64);
        Map<Point, Integer> existing = Map.of(new Point(-10, 0), 64, new Point(-9, 0), 64);
        ObraPather.Route route = ObraPather.findRoute(terrain, new Point(-8, 0), List.of(new Point(8, 0)), 40,
                false, existing);
        assertFalse("route should reach goal", route.isEmpty());
        Point last = route.points().getLast();
        assertTrue(Math.abs(last.x() - 8) + Math.abs(last.z()) <= 1);
    }
}
