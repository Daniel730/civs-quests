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
}
