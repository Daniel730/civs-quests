package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Entrance;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraPather.Style;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ObraDoorAndNpcPoiTest {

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
    public void entranceOfFindsGroundFloorDoorSideAndHeightIgnoringUpperHalfAndBalcony() {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        // House footprint: x=[-3..3], z=[-3..3], floor at 69 (ground 68)
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                blocks.put(new Pos(x, 68, z), "spruce_planks");
                if (Math.abs(x) == 3 || Math.abs(z) == 3) {
                    blocks.put(new Pos(x, 69, z), "oak_planks");
                    blocks.put(new Pos(x, 70, z), "oak_planks");
                }
            }
        }
        // Offset real front door on east side (x=3, z=-1) at ground floor y=69
        blocks.put(new Pos(3, 69, -1), "spruce_door[facing=east,half=lower,hinge=left,open=false]");
        blocks.put(new Pos(3, 70, -1), "spruce_door[facing=east,half=upper,hinge=left,open=false]");
        // Second-floor balcony door on west side (x=-3, z=1) at y=73 must be ignored
        blocks.put(new Pos(-3, 73, 1), "spruce_door[facing=west,half=lower,hinge=left,open=false]");
        blocks.put(new Pos(-3, 74, 1), "spruce_door[facing=west,half=upper,hinge=left,open=false]");

        ObraModel model = ObraGrid.model(List.of(blocks));
        ObraTerrain terrain = flat(15, 64);
        // Even with wrong stored turns=0 (north), entranceOf must detect east side at z=-1 and groundY=68.
        Entrance e = ObraPather.entranceOf(model, 0, 0, 3, 0, 69, terrain);
        assertEquals(new Point(4, -1), e.at());
        assertEquals(68, e.groundY());
        assertEquals(1, e.dirX());
        assertEquals(0, e.dirZ());
    }

    @Test
    public void entranceOfDetectsFenceGateAndStepsPastTakenPorch() {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                blocks.put(new Pos(x, 63, z), "dirt");
            }
        }
        blocks.put(new Pos(0, 64, 3), "spruce_fence_gate[facing=south,open=false]");
        ObraModel model = ObraGrid.model(List.of(blocks));

        ObraTerrain terrain = flat(15, 63);
        terrain.take(0, 4, 0, 4); // column right outside gate is occupied

        Entrance e = ObraPather.entranceOf(model, 0, 0, 3, 2, 64, terrain);
        assertEquals(new Point(0, 5), e.at());
        assertEquals(63, e.groundY());
        assertEquals(0, e.dirX());
        assertEquals(1, e.dirZ());
    }

    @Test
    public void entranceOfWithoutDoorUsesActualModelEdgeAndFallbackFloor() {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        // Small open shop occupying x=[-2..2], z=[-1..1]
        for (int x = -2; x <= 2; x++) {
            for (int z = -1; z <= 1; z++) {
                blocks.put(new Pos(x, 67, z), "stone_bricks");
            }
        }
        ObraModel model = ObraGrid.model(List.of(blocks));
        ObraTerrain terrain = flat(15, 67);

        Entrance north = ObraPather.entranceOf(model, 0, 0, 4, 0, 68, terrain);
        assertEquals(new Point(0, -2), north.at());
        assertEquals(67, north.groundY());
        assertEquals(0, north.dirX());
        assertEquals(-1, north.dirZ());
    }

    @Test
    public void networkWithDoorHeightsStartsAtAndPinsRaisedDoorstep() {
        ObraTerrain terrain = flat(20, 64);
        Point root = new Point(0, 0);
        Point raisedDoor = new Point(10, 0); // door threshold is 2 blocks above surrounding flat ground
        Map<Point, Style> doors = new LinkedHashMap<>();
        doors.put(raisedDoor, Style.VILLAGE);
        Map<Point, Integer> doorHeights = Map.of(raisedDoor, 66);

        List<Point> unreached = new ArrayList<>();
        ObraModel roads = ObraPather.network(terrain, List.of(root), List.of(), doors, doorHeights, 40, true, unreached);
        assertTrue("raised door must be reached: " + unreached, unreached.isEmpty());

        Integer roadYAtDoor = null;
        for (Map.Entry<Pos, String> e : roads.blocks().entrySet()) {
            Pos p = e.getKey();
            if (p.x() == raisedDoor.x() && p.z() == raisedDoor.z() && !ObraGrid.AIR.equals(e.getValue())) {
                roadYAtDoor = roadYAtDoor == null ? p.y() : Math.max(roadYAtDoor, p.y());
            }
        }
        assertNotNull("road must pave the raised doorstep column", roadYAtDoor);
        assertEquals("settle must pin road height to exact doorstep groundY=66", Integer.valueOf(66), roadYAtDoor);
    }

    @Test
    public void networkDoesNotSkipDoorNextToRoadAtDifferentElevation() {
        ObraTerrain terrain = flat(20, 64);
        Point root = new Point(0, 0);
        Point lowDoor = new Point(10, 0);
        Point highNeighborDoor = new Point(11, 0); // adjacent horizontally, but 3 blocks higher!
        Map<Point, Style> doors = new LinkedHashMap<>();
        doors.put(lowDoor, Style.VILLAGE);
        doors.put(highNeighborDoor, Style.VILLAGE);
        Map<Point, Integer> doorHeights = Map.of(lowDoor, 64, highNeighborDoor, 67);

        List<Point> unreached = new ArrayList<>();
        ObraModel roads = ObraPather.network(terrain, List.of(root), List.of(), doors, doorHeights, 40, true, unreached);
        assertFalse("roads should be generated", roads.blocks().isEmpty());
        assertTrue("both doors must be reached: " + unreached, unreached.isEmpty());
        // Low door base remains pinned at y=64 (ignoring any connecting stair resting on top),
        // and the high neighbor must NOT be skipped at y=64.
        assertEquals(Integer.valueOf(64), highestBaseAt(roads, lowDoor.x(), lowDoor.z()));
        assertTrue("high neighbor door must climb above low door y=64",
                highestBaseAt(roads, highNeighborDoor.x(), highNeighborDoor.z()) >= 65);
    }

    @Test
    public void npcPlazaCreatesLevel3x3PedestalWithHeadroomAndDiagonalLanterns() {
        ObraTerrain terrain = flat(10, 66);
        // Leave one corner blocked by a building to verify plaza respects taken columns
        terrain.take(2, 2, 2, 2);

        Map<Pos, String> plaza = ObraPather.npcPlaza(terrain, 0, 0, 68);
        assertEquals("chiseled_stone_bricks", plaza.get(new Pos(0, 68, 0)));
        assertEquals("polished_andesite", plaza.get(new Pos(1, 68, 0)));
        assertEquals("stone_bricks", plaza.get(new Pos(1, 68, 1)));
        assertEquals("stone_bricks", plaza.get(new Pos(0, 67, 0))); // support fill above surf=66
        assertEquals(ObraGrid.AIR, plaza.get(new Pos(0, 69, 0)));
        assertEquals(ObraGrid.AIR, plaza.get(new Pos(0, 70, 0)));
        assertEquals(ObraGrid.AIR, plaza.get(new Pos(0, 71, 0)));
        // Free diagonal corner (-2,-2) gets lantern post
        plaza.values().stream().filter(b -> !b.equals(ObraGrid.AIR)).forEach(b -> org.junit.Assert.assertNotNull(
                b + " is no block", org.bukkit.Material.matchMaterial(ObraGrid.name(b))));
        assertEquals("andesite_wall", plaza.get(new Pos(-2, 69, -2)));
        assertTrue(String.valueOf(plaza.get(new Pos(-2, 70, -2))).startsWith("lantern"));
        // Taken diagonal corner (2,2) stays untouched
        assertFalse(plaza.containsKey(new Pos(2, 69, 2)));
        // Cardinal approaches stay clear (no lanterns blocking roads)
        assertFalse(plaza.containsKey(new Pos(2, 69, 0)));
        assertFalse(plaza.containsKey(new Pos(0, 69, 2)));
    }

    @Test
    public void clearDoorstepOpensBlockedHillsideAndFillsDrop() {
        ObraTerrain hill = flat(10, 68);
        // Step 0 buried by dirt up to y=68, step 1 rises to y=69
        hill.set(0, 0, 68, 68, false);
        hill.set(1, 0, 69, 69, false);
        Map<Pos, String> cut = ObraPather.clearDoorstep(hill, new Entrance(new Point(0, 0), 64, 1, 0));
        assertEquals("dirt_path", cut.get(new Pos(0, 64, 0)));
        assertEquals(ObraGrid.AIR, cut.get(new Pos(0, 65, 0)));
        assertEquals(ObraGrid.AIR, cut.get(new Pos(0, 68, 0)));
        // Step 1 sloped to groundY+1 = 65 with clear headroom above
        assertEquals("dirt_path", cut.get(new Pos(1, 65, 0)));
        assertEquals(ObraGrid.AIR, cut.get(new Pos(1, 66, 0)));
        assertEquals(ObraGrid.AIR, cut.get(new Pos(1, 69, 0)));

        ObraTerrain drop = flat(10, 62);
        Map<Pos, String> fill = ObraPather.clearDoorstep(drop, new Entrance(new Point(0, 0), 65, 0, 1));
        assertEquals("dirt", fill.get(new Pos(0, 63, 0)));
        assertEquals("dirt", fill.get(new Pos(0, 64, 0)));
        assertEquals("dirt_path", fill.get(new Pos(0, 65, 0)));
        assertEquals(ObraGrid.AIR, fill.get(new Pos(0, 66, 0)));
    }

    private static Integer highestBaseAt(ObraModel model, int x, int z) {
        Integer best = null;
        for (Map.Entry<Pos, String> e : model.blocks().entrySet()) {
            Pos p = e.getKey();
            if (p.x() == x && p.z() == z && !ObraGrid.AIR.equals(e.getValue()) && !ObraPather.step(e.getValue())) {
                best = best == null ? p.y() : Math.max(best, p.y());
            }
        }
        return best;
    }
}
