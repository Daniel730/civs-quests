package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraInspect.Building;
import dev.daniel730.rpgserver.obra.ObraInspect.Kind;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** After a job the master digs out what got buried, and nothing else. */
public class ObraInspectTest {

    private static final int FLOOR = 11;
    private final Map<Pos, Kind> world = new HashMap<>();

    @Before
    public void meadow() {
        put(Kind.EARTH, 0, 0, 0, 40, FLOOR - 1, 40);
    }

    private void put(Kind kind, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    world.put(new Pos(x, y, z), kind);
                }
            }
        }
    }

    /** Walls from {@code floor} on, four high, under a flat roof. */
    private Building house(String name, int x0, int z0, int floor) {
        Set<Pos> drawn = new HashSet<>();
        Set<Pos> rooms = new HashSet<>();
        for (int x = x0; x <= x0 + 6; x++) {
            for (int z = z0; z <= z0 + 6; z++) {
                for (int y = floor - 1; y <= floor + 8; y++) {
                    boolean wall = x == x0 || x == x0 + 6 || z == z0 || z == z0 + 6;
                    boolean solid = y == floor - 1 || y == floor + 4 || wall && y < floor + 4;
                    (solid ? drawn : rooms).add(new Pos(x, y, z));
                    world.put(new Pos(x, y, z), solid ? Kind.KEPT : Kind.AIR);
                }
            }
        }
        return new Building(name, floor, drawn, rooms, true, true);
    }

    private ObraInspect.Result look(Building... all) {
        return ObraInspect.look(List.of(all), ground());
    }

    private ObraInspect.Ground ground() {
        return new ObraInspect.Ground() {
            @Override
            public Kind at(int x, int y, int z) {
                return world.getOrDefault(new Pos(x, y, z), Kind.AIR);
            }

            @Override
            public boolean soil(int x, int y, int z) {
                return at(x, y, z) == Kind.EARTH;
            }
        };
    }

    private void apply(ObraInspect.Result r) {
        r.blocks().forEach((p, s) -> world.put(p, s.equals(ObraGrid.AIR) ? Kind.AIR : Kind.EARTH));
    }

    @Test
    public void nothingToDoOnLevelGround() {
        assertTrue(look(house("casa", 15, 15, FLOOR)).blocks().isEmpty());
    }

    @Test
    public void earthAndTrunksInsideGoAndTheWallsStay() {
        Building casa = house("casa", 15, 15, FLOOR);
        world.put(new Pos(17, FLOOR, 17), Kind.EARTH);
        world.put(new Pos(18, FLOOR, 17), Kind.WOOD);
        world.put(new Pos(17, FLOOR + 1, 18), Kind.KEPT); // furniture
        ObraInspect.Result r = look(casa);
        assertEquals(Set.of(new Pos(17, FLOOR, 17), new Pos(18, FLOOR, 17)), r.blocks().keySet());
        assertEquals(Map.of("casa", 2), r.inside());
    }

    @Test
    public void trunksThatMayBeSomebodysStay() {
        Building casa = house("casa", 15, 15, FLOOR);
        world.put(new Pos(18, FLOOR, 17), Kind.WOOD);
        assertTrue(look(new Building("loja", FLOOR, casa.drawn(), casa.rooms(), false, true)).blocks().isEmpty());
    }

    @Test
    public void heapOnTheRoofGoesButAHillStays() {
        Building casa = house("casa", 15, 15, FLOOR);
        put(Kind.EARTH, 17, FLOOR + 5, 17, 18, FLOOR + 7, 18);
        assertEquals(12, look(casa).blocks().size());
        put(Kind.EARTH, 15, FLOOR + 5, 15, 21, FLOOR + 25, 21);
        assertTrue(look(casa).blocks().isEmpty());
    }

    @Test
    public void buriedWallsComeOutAndTheHillRisesFromThere() {
        Building casa = house("casa", 15, 15, FLOOR);
        put(Kind.EARTH, 0, FLOOR, 0, 14, FLOOR + 5, 40);
        apply(look(casa));
        for (int z = 15; z <= 21; z++) {
            for (int x = 13; x <= 14; x++) {
                assertEquals(Kind.AIR, world.get(new Pos(x, FLOOR, z)));
                assertEquals(Kind.EARTH, world.get(new Pos(x, FLOOR - 1, z)));
            }
            assertEquals(Kind.EARTH, world.get(new Pos(5, FLOOR + 5, z)));
        }
        assertTrue("a second look finds nothing", look(casa).blocks().isEmpty());
    }

    @Test
    public void onlyDigsWithinTheGroundThatMayChange() {
        Building casa = house("casa", 15, 15, FLOOR);
        put(Kind.EARTH, 0, FLOOR, 0, 14, FLOOR + 5, 40);
        world.put(new Pos(17, FLOOR, 17), Kind.EARTH);
        ObraInspect.Result all = look(casa);
        ObraInspect.Result near = ObraInspect.look(List.of(casa), ground(),
                c -> ObraTerraform.columnZ(c) >= 18);
        assertFalse(near.blocks().isEmpty());
        assertTrue(near.blocks().keySet().stream().allMatch(p -> p.z() >= 18 && all.blocks().containsKey(p)));
        assertTrue(near.dug() < all.dug());
    }

    @Test
    public void aTallHillOnlyOpensBesideTheWalls() {
        Building casa = house("casa", 15, 15, FLOOR);
        put(Kind.EARTH, 0, FLOOR, 0, 14, FLOOR + 20, 40);
        apply(look(casa));
        assertEquals(Kind.AIR, world.get(new Pos(14, FLOOR + 3, 18)));
        assertEquals(Kind.EARTH, world.get(new Pos(14, FLOOR + 4, 18)));
        assertEquals(Kind.EARTH, world.get(new Pos(11, FLOOR + 1, 18)));
    }

    @Test
    public void doesNotDigUnderAHigherNeighbour() {
        put(Kind.EARTH, 0, FLOOR, 0, 21, FLOOR + 4, 40);
        Building low = house("baixa", 24, 15, FLOOR);
        Building high = house("alta", 15, 15, FLOOR + 5);
        ObraInspect.Result r = look(low, high);
        assertFalse(r.blocks().keySet().stream().anyMatch(p -> p.x() <= 22 && p.y() < FLOOR + 5));
    }

    @Test
    public void whatSomebodyPutOnTheHillKeepsItsGround() {
        Building casa = house("casa", 15, 15, FLOOR);
        put(Kind.EARTH, 13, FLOOR, 18, 13, FLOOR + 1, 18);
        world.put(new Pos(13, FLOOR + 2, 18), Kind.KEPT);
        assertTrue(look(casa).blocks().isEmpty());
    }

    @Test
    public void waterStaysInItsBed() {
        Building casa = house("casa", 15, 15, FLOOR);
        put(Kind.EARTH, 13, FLOOR, 18, 13, FLOOR + 1, 18);
        world.put(new Pos(12, FLOOR + 1, 18), Kind.WATER);
        assertTrue(look(casa).blocks().isEmpty());
    }

    @Test
    public void whatIsLeftOfAHillGoesAsAWhole() {
        Building casa = house("casa", 15, 15, FLOOR);
        put(Kind.EARTH, 14, FLOOR, 14, 14, FLOOR + 20, 14);
        assertEquals(21, look(casa).blocks().values().stream().filter(ObraGrid.AIR::equals).count());
    }

    @Test
    public void columnsAndHolesInTheOpenAreLevelled() {
        put(Kind.EARTH, 10, FLOOR, 10, 10, FLOOR + 5, 10);
        put(Kind.AIR, 20, FLOOR - 3, 20, 20, FLOOR - 1, 20);
        put(Kind.EARTH, 30, FLOOR, 30, 33, FLOOR + 5, 33); // wide enough for a hill
        Map<Pos, String> out = new HashMap<>();
        ObraInspect.smooth(0, 0, 40, 40, (x, z) -> {
            int y = 40;
            while (world.getOrDefault(new Pos(x, y, z), Kind.AIR) != Kind.EARTH) {
                y--;
            }
            return y;
        }, new ObraInspect.Ground() {
            @Override
            public Kind at(int x, int y, int z) {
                return world.getOrDefault(new Pos(x, y, z), Kind.AIR);
            }

            @Override
            public boolean soil(int x, int y, int z) {
                return at(x, y, z) == Kind.EARTH;
            }
        }, out);
        assertEquals(6, out.values().stream().filter(ObraGrid.AIR::equals).count());
        assertEquals("grass_block", out.get(new Pos(20, FLOOR - 1, 20)));
        assertTrue(out.keySet().stream().noneMatch(p -> p.x() >= 30));
    }

    private Map<Pos, String> evened() {
        Map<Pos, String> out = new HashMap<>();
        ObraInspect.even(2, 2, 38, 38, (x, z) -> {
            for (int y = 40; y >= 0; y--) {
                if (world.getOrDefault(new Pos(x, y, z), Kind.AIR) != Kind.AIR) {
                    return y;
                }
            }
            return null;
        }, ground(), out);
        return out;
    }

    @Test
    public void bumpsAndHolesAreEvenedOut() {
        put(Kind.EARTH, 10, FLOOR, 10, 10, FLOOR + 1, 11);
        put(Kind.AIR, 20, FLOOR - 2, 20, 20, FLOOR - 1, 21);
        Map<Pos, String> out = evened();
        assertEquals(ObraGrid.AIR, out.get(new Pos(10, FLOOR, 10)));
        assertEquals(ObraGrid.AIR, out.get(new Pos(10, FLOOR + 1, 11)));
        assertTrue(out.containsKey(new Pos(20, FLOOR - 1, 20)));
        assertFalse(ObraGrid.AIR.equals(out.get(new Pos(20, FLOOR - 1, 21))));
    }

    @Test
    public void cliffStaysAsItIs() {
        put(Kind.EARTH, 20, FLOOR, 0, 40, FLOOR + 11, 40);
        assertTrue(evened().values().stream().noneMatch(ObraGrid.AIR::equals));
        assertTrue(evened().keySet().stream().noneMatch(p -> p.x() < 20 && p.y() >= FLOOR));
    }
}
