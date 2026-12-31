package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraFinish.Box;
import dev.daniel730.rpgserver.obra.ObraFinish.Kind;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The last touch on a town: it dresses the ground, and leaves what people built and walk on alone. */
public class ObraFinishTest {

    private static final int GROUND = 60;
    private static final int DECK = 90;

    private final Map<Pos, Kind> world = new HashMap<>();

    private Kind at(int x, int y, int z) {
        Kind own = world.get(new Pos(x, y, z));
        return own != null ? own : y < GROUND ? Kind.ROCK : y == GROUND ? Kind.GRASS : Kind.AIR;
    }

    /** A flat sheet of earth in the air. */
    private void deck(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                world.put(new Pos(x, DECK, z), Kind.GRASS);
                world.put(new Pos(x, DECK - 1, z), Kind.DIRT);
                world.put(new Pos(x, DECK - 2, z), Kind.DIRT);
            }
        }
    }

    private Map<Pos, String> plan(Set<Long> quiet) {
        return ObraFinish.plan(new Box(-30, 50, -30, 30, 110, 30, c -> true, quiet::contains), this::at,
                ObraWays.Trim.STONE);
    }

    private static boolean solid(String state) {
        return state != null && !state.equals(ObraGrid.AIR);
    }

    @Test
    public void nobodyFallsOffATerrace() {
        deck(-10, -10, 10, 10);
        Map<Pos, String> out = plan(Set.of());
        for (int x = -29; x < 30; x++) {
            for (int z = -29; z < 30; z++) {
                if (!ground(out, x, z)) {
                    continue;
                }
                for (int[] step : ObraGrid.STEP) {
                    if (!ground(out, x + step[0], z + step[1])) {
                        assertTrue("sem parapeito em " + x + "," + z, solid(out.get(new Pos(x, DECK + 1, z))));
                    }
                }
            }
        }
    }

    private boolean ground(Map<Pos, String> out, int x, int z) {
        Pos p = new Pos(x, DECK, z);
        return solid(out.get(p)) || world.containsKey(p);
    }

    @Test
    public void aNarrowCutBetweenTwoTerracesCloses() {
        deck(-20, -8, -3, 8);
        deck(2, -8, 20, 8);
        Map<Pos, String> out = plan(Set.of());
        for (int x = -2; x <= 1; x++) {
            assertTrue(ground(out, x, 0));
        }
    }

    @Test
    public void cropsBelowKeepTheSun() {
        deck(-20, -8, -3, 8);
        deck(2, -8, 20, 8);
        for (int x = -2; x <= 1; x++) {
            for (int z = -30; z <= 30; z++) {
                world.put(new Pos(x, GROUND, z), Kind.FARM);
            }
        }
        Map<Pos, String> out = plan(Set.of());
        for (int x = -2; x <= 1; x++) {
            assertFalse(ground(out, x, 0));
        }
    }

    @Test
    public void whatPeopleBuiltAndTheStreetsStay() {
        deck(-10, -10, 10, 10);
        for (int x = -10; x <= 10; x++) {
            world.put(new Pos(x, DECK, 0), Kind.ROAD);
            world.put(new Pos(x, GROUND, 5), Kind.ROAD);
        }
        for (int y = 1; y <= 5; y++) {
            world.put(new Pos(5, DECK + y, 5), Kind.BUILT);
        }
        Map<Pos, String> out = plan(Set.of());
        world.forEach((p, k) -> {
            if (k == Kind.ROAD || k == Kind.BUILT) {
                assertNull(p.toString(), out.get(p));
            }
            if (k == Kind.ROAD) {
                assertNull("rua livre", out.get(new Pos(p.x(), p.y() + 1, p.z())));
                assertNull("rua livre", out.get(new Pos(p.x(), p.y() + 2, p.z())));
            }
        });
    }

    @Test
    public void nothingIsPlantedWhereAPlotWaits() {
        Set<Long> quiet = new java.util.HashSet<>();
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                quiet.add(ObraTerraform.columnKey(x, z));
            }
        }
        Map<Pos, String> out = plan(quiet);
        assertFalse(out.isEmpty()); // around it there are flowers
        assertTrue(out.keySet().stream().noneMatch(p -> p.y() == GROUND + 1
                && quiet.contains(ObraTerraform.columnKey(p.x(), p.z()))));
    }

    @Test
    public void anOldFootprintGetsLevel() {
        for (int x = 0; x < 6; x++) {
            for (int z = 0; z < 6; z++) {
                world.put(new Pos(x, GROUND, z), Kind.AIR);
                world.put(new Pos(x, GROUND - 1, z), Kind.DIRT);
            }
        }
        Map<Pos, String> out = plan(Set.of());
        for (int x = 0; x < 6; x++) {
            assertTrue(solid(out.get(new Pos(x, GROUND, 3))));
        }
    }

    @Test
    public void earthOnACliffTurnsToRock() {
        deck(-10, -10, 10, 10);
        Map<Pos, String> out = plan(Set.of());
        world.forEach((p, k) -> {
            boolean side = p.x() == 10 && Math.abs(p.z()) < 10 && p.y() == DECK - 2;
            if (side && !solid(out.get(new Pos(11, p.y(), p.z())))) {
                assertTrue(p.toString(), out.get(p) != null && !out.get(p).equals("dirt"));
            }
        });
    }

    @Test
    public void itIsTheSameEveryTime() {
        deck(-10, -10, 10, 10);
        assertEquals(plan(Set.of()), plan(Set.of()));
    }

    @Test
    public void theLastTouchComesRightAfterItsRoads() {
        String road = "caminho-x-abc";
        assertTrue(CivsTown.finish(road + "-acabamento"));
        assertFalse(CivsTown.finish(road));
        assertEquals(road, CivsTown.laid(road + "-acabamento"));
    }

    @Test
    public void aLoneCubeGoesAndASmallHoleFills() {
        world.put(new Pos(5, GROUND + 1, 5), Kind.GRASS);
        world.put(new Pos(-5, GROUND, -5), Kind.AIR);
        world.put(new Pos(-5, GROUND - 1, -5), Kind.AIR);
        Map<Pos, String> out = plan(Set.of());
        assertFalse("grass_block".equals(out.getOrDefault(new Pos(5, GROUND + 1, 5), "grass_block")));
        assertTrue(solid(out.get(new Pos(-5, GROUND - 1, -5))));
        assertTrue(solid(out.get(new Pos(-5, GROUND, -5))));
    }

    @Test
    public void bareRockBetweenTheGreenGrowsOverAndSandStays() {
        for (int x = 0; x < 5; x++) {
            for (int z = 0; z < 5; z++) {
                world.put(new Pos(x, GROUND, z), Kind.ROCK);
                world.put(new Pos(x - 12, GROUND, z), Kind.SAND);
            }
        }
        Map<Pos, String> out = plan(Set.of());
        assertTrue(solid(out.get(new Pos(2, GROUND, 2))));
        assertNull(out.get(new Pos(-10, GROUND, 2)));
    }

    @Test
    public void aBayInATerraceCloses() {
        deck(-20, -20, 20, 20);
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                for (int y = DECK - 2; y <= DECK; y++) {
                    world.remove(new Pos(x, y, z));
                }
            }
        }
        assertTrue(ground(plan(Set.of()), 0, 0));
    }

    @Test
    public void everyParapetIsJoinedOnASlantedEdge() {
        for (int z = -20; z <= 20; z++) {
            deck(-20, z, z / 2, z);
        }
        Map<Pos, String> out = plan(Set.of());
        long alone = out.entrySet().stream().filter(e -> e.getValue().equals("stone_brick_wall")
                && e.getKey().y() == DECK + 1).count();
        assertEquals(0, alone);
    }

    @Test
    public void nothingOfTheLastTouchHangsInTheAir() {
        deck(-10, -10, 10, 10);
        Map<Pos, String> out = plan(Set.of());
        out.forEach((p, state) -> {
            if (state.startsWith("lantern")) {
                Pos below = new Pos(p.x(), p.y() - 1, p.z());
                assertTrue("lanterna solta em " + p, solid(out.get(below)) || at(p.x(), p.y() - 1, p.z()) != Kind.AIR);
            }
        });
    }
}
