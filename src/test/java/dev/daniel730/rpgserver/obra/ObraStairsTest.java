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
    private static final class Hill implements ObraStairs.Blocks {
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
}
