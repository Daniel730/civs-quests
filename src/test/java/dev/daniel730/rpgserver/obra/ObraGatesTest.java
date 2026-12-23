package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGates.Road;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraWalls.Gate;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntBinaryOperator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Gates open where people can walk through them. */
public class ObraGatesTest {

    private static final int R = 40;

    private static ObraTerrain land(IntBinaryOperator height) {
        int reach = ObraWalls.reach(R) + 12;
        ObraTerrain t = new ObraTerrain(-reach, -reach, 2 * reach + 1);
        for (int x = -reach; x <= reach; x++) {
            for (int z = -reach; z <= reach; z++) {
                t.set(x, z, height.applyAsInt(x, z), height.applyAsInt(x, z), false);
            }
        }
        return t;
    }

    private static Map<String, Gate> choose(ObraTerrain land, List<Rect> movable) {
        return ObraGates.choose(land, 0, 0, R, false, Map.of(), movable);
    }

    @Test
    public void flatGroundKeepsTheGatesInTheMiddle() {
        choose(land((x, z) -> 64), List.of()).values().forEach(g -> assertEquals(0, g.shift()));
    }

    @Test
    public void aGateLeavesTheCliffForTheFlatPartOfItsSide() {
        // north of the town there is a cliff, except on the east end
        ObraTerrain land = land((x, z) -> z < -R + 6 && x < 12 ? 90 : 64);
        Gate north = choose(land, List.of()).get("north");
        assertTrue("" + north, north.shift() >= 12);
        Road road = ObraGates.road(land, north.shift(), -R, 0, -1, ObraGates.WIDTH, 64);
        assertTrue(road.arrives());
        for (int h : road.heights()) {
            assertEquals(64, h);
        }
    }

    @Test
    public void theRoadGoesOneStepAtATimeUntilTheGround() {
        ObraTerrain land = land((x, z) -> z < -R - 5 ? 56 : 64);
        Road road = ObraGates.road(land, 0, -R, 0, -1, ObraGates.WIDTH, 64);
        assertTrue(road.arrives());
        int last = 64;
        for (int h : road.heights()) {
            assertTrue(Math.abs(h - last) <= 1);
            last = h;
        }
        assertTrue(Math.abs(last - 56) <= 1);
        assertFalse(ObraGates.road(land((x, z) -> z < -R - 5 ? 5 : 64), 0, -R, 0, -1, ObraGates.WIDTH, 64).arrives());
    }

    @Test
    public void aGateRatherOpensBesideAHouse() {
        Gate south = choose(land((x, z) -> 64), List.of(new Rect(-4, R - 12, 4, R - 4))).get("south");
        assertTrue("" + south, Math.abs(south.shift()) > 4);
    }

    @Test
    public void gatesAreWrittenAndReadBack() {
        Map<String, Gate> gates = Map.of("north", new Gate(23, 2), "west", new Gate(-42, 5));
        assertEquals(gates, ObraGates.parse(ObraGates.text(gates)));
    }

    @Test
    public void theWallPavesTheRoadOfAGateOnASlope() {
        ObraTerrain land = land((x, z) -> 64 + Math.floorDiv(Math.max(-30, Math.min(30, z)), 6));
        for (String style : List.of("pedra", ObraWalls.SEIREITEI)) {
            Map<String, Gate> gates = choose(land, List.of());
            ObraWalls.Wall wall = ObraWalls.generate(land, 0, 0, R, ObraWalls.SQUARE, style, gates);
            Map<ObraGrid.Pos, String> blocks = wall.model().blocks();
            Gate east = gates.get("east");
            int g = land.surface(R, east.shift());
            for (int y = g + 1; y <= g + 2; y++) {
                for (int x = R - 8; x <= R + 8; x++) {
                    String s = blocks.getOrDefault(new ObraGrid.Pos(x, y, east.shift()), ObraGrid.AIR);
                    assertTrue(style + " " + x + "," + y + " " + s, s.equals(ObraGrid.AIR) || s.contains("door")
                            || s.contains("gate") || s.contains("stairs") || s.contains("slab"));
                }
            }
        }
    }

    @Test
    public void theWallGivesUpATowerForAWorkBesideIt() {
        ObraTerrain land = land((x, z) -> 64);
        ObraWalls.Wall alone = ObraWalls.generate(land, 0, 0, R, ObraWalls.SQUARE, ObraWalls.SEIREITEI, Map.of());
        assertFalse(alone.yielding().isEmpty());
        land.take(R - 14, 12, R - 4, 28); // on the inside of the tower at half the east side
        ObraWalls.Wall beside = ObraWalls.generate(land, 0, 0, R, ObraWalls.SQUARE, ObraWalls.SEIREITEI, Map.of());
        Set<Long> gone = new HashSet<>(alone.yielding());
        gone.removeAll(beside.yielding());
        assertTrue(gone.contains(ObraTerraform.columnKey(R + 5, R / 2)));
        assertTrue(beside.model().blocks().keySet().stream()
                .noneMatch(p -> p.x() >= R - 14 && p.x() <= R - 4 && p.z() >= 12 && p.z() <= 28));
        for (int z = 12; z <= 28; z++) { // the wall itself goes on
            int row = z;
            assertTrue(beside.model().blocks().entrySet().stream().anyMatch(e -> e.getKey().x() == R
                    && e.getKey().z() == row && e.getKey().y() > 68 && !e.getValue().equals(ObraGrid.AIR)));
        }
    }
}
