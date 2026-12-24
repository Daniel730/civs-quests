package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraInspect.Ground;
import dev.daniel730.rpgserver.obra.ObraInspect.Kind;
import org.junit.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Upper floors that people lay as flat sheets in the air become ledges, and bare earth walls become rock. */
public class ObraShelfTest {

    private final Map<Pos, Kind> world = new HashMap<>();
    private final Ground ground = new Ground() {
        @Override
        public Kind at(int x, int y, int z) {
            return y <= 0 ? Kind.EARTH : world.getOrDefault(new Pos(x, y, z), Kind.AIR);
        }

        @Override
        public boolean soil(int x, int y, int z) {
            return at(x, y, z) == Kind.EARTH;
        }
    };

    private void put(Kind kind, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    world.put(new Pos(x, y, z), kind);
                }
            }
        }
    }

    private Integer open(int x, int z) {
        int y = 60;
        while (y > 0 && ground.at(x, y, z) == Kind.AIR) {
            y--;
        }
        return ground.at(x, y, z) == Kind.EARTH ? y : null;
    }

    private Map<Pos, String> shape() {
        return ObraShelf.shape(-40, -40, 40, 40, this::open, ground);
    }

    @Test
    public void flatSheetBecomesALedgeWithRockUnderIt() {
        put(Kind.EARTH, 0, 1, -30, 20, 24, 30); // the mountain
        put(Kind.EARTH, -25, 24, -14, -1, 24, 14); // the square floor beside it
        Map<Pos, String> out = shape();
        assertEquals("its corner gets round", ObraGrid.AIR, out.get(new Pos(-25, 24, -14)));
        assertEquals(ObraGrid.AIR, out.get(new Pos(-25, 24, 14)));
        assertFalse("its middle stays", ObraGrid.AIR.equals(out.get(new Pos(-10, 24, 0))));
        assertTrue("rock grows under it", out.containsKey(new Pos(-2, 21, 0)));
        assertTrue("columns carry it", out.keySet().stream().anyMatch(p -> p.y() == 2 && p.x() < 0));
        assertTrue("nothing on top of it", out.entrySet().stream()
                .noneMatch(e -> e.getKey().y() > 24 && !e.getValue().equals(ObraGrid.AIR)));
    }

    @Test
    public void buildingsOnAndUnderTheFloorStay() {
        put(Kind.EARTH, 0, 1, -30, 20, 24, 30);
        put(Kind.EARTH, -25, 24, -14, -1, 24, 14);
        put(Kind.KEPT, -25, 24, -14, -19, 30, -8); // a house on the corner
        put(Kind.KEPT, -12, 1, -4, -4, 12, 4); // one below
        Map<Pos, String> out = shape();
        assertTrue(out.keySet().stream().noneMatch(p -> world.get(p) == Kind.KEPT));
        for (int x = -12; x <= -4; x++) {
            for (int z = -4; z <= 4; z++) {
                for (int y = 13; y < 18; y++) {
                    assertFalse("room over the roof at " + x + " " + y + " " + z, out.containsKey(new Pos(x, y, z)));
                }
            }
        }
    }

    @Test
    public void hillsAndSmallRoofsAreNoFloors() {
        put(Kind.EARTH, 0, 1, -30, 20, 24, 30);
        put(Kind.EARTH, -5, 20, -4, -1, 20, 4); // small
        put(Kind.EARTH, -30, 1, -14, -20, 9, 14); // stands on the ground
        assertEquals(Map.of(), shape());
    }

    @Test
    public void bareEarthWallsBecomeRock() {
        put(Kind.EARTH, 0, 1, -10, 20, 15, 10);
        Map<Pos, String> out = new LinkedHashMap<>();
        ObraShelf.rocks(-20, -20, 30, 30, this::open, ground, out);
        assertTrue(out.containsKey(new Pos(0, 5, 0)));
        assertFalse("grass and the earth right below it", out.containsKey(new Pos(0, 15, 0))
                || out.containsKey(new Pos(0, 14, 0)));
        assertFalse("nobody sees the inside", out.containsKey(new Pos(5, 5, 0)));
        assertFalse(out.containsValue(ObraGrid.AIR) || out.containsValue("dirt"));
    }

    @Test
    public void thinWallsOfEarthGoAndHillsStay() {
        put(Kind.EARTH, 0, 1, 0, 14, 12, 1); // two blocks thick
        put(Kind.EARTH, 0, 1, 10, 14, 12, 20);
        Map<Pos, String> out = new LinkedHashMap<>();
        ObraShelf.slivers(-20, -20, 30, 30, this::open, ground, out);
        assertEquals(ObraGrid.AIR, out.get(new Pos(7, 12, 0)));
        assertEquals(ObraGrid.AIR, out.get(new Pos(7, 1, 1)));
        assertTrue(out.keySet().stream().noneMatch(p -> p.z() >= 10));
    }

    @Test
    public void earthThatLeansOnAWallStays() {
        put(Kind.EARTH, 0, 1, 0, 14, 12, 1);
        put(Kind.KEPT, 0, 1, 2, 14, 12, 4);
        Map<Pos, String> out = new LinkedHashMap<>();
        ObraShelf.slivers(-20, -20, 30, 30, this::open, ground, out);
        assertFalse(out.containsKey(new Pos(7, 6, 1)));
    }
}
