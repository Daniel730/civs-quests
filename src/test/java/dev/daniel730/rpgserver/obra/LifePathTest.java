package dev.daniel730.rpgserver.obra;

import org.bukkit.util.Vector;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LifePathTest {

    /** Flat ground with its top at y 64, plus whatever a test puts on it. */
    private final Map<String, Double> blocks = new HashMap<>();

    private void put(int x, int y, int z, double height) {
        blocks.put(x + "," + y + "," + z, height);
    }

    private double height(int x, int y, int z) {
        return blocks.getOrDefault(x + "," + y + "," + z, y < 64 ? 1.0 : 0.0);
    }

    private LifePath path(double x, double z, double y, double near) {
        return new LifePath(this::height, new Vector(0.5, 64, 0.5), new Vector(x, y, z), near, 4000);
    }

    private List<Vector> walk(double x, double y, double z) {
        return path(x, z, y, 0).search(10_000);
    }

    /** Wall along x = 3 with an opening at z = 0. */
    private void wall(double opening) {
        for (int z = -30; z <= 30; z++) {
            for (int y = 64; y < 68; y++) {
                put(3, y, z, z == 0 ? y < 66 ? opening : 1 : 1);
            }
        }
    }

    @Test
    public void walksOnFlatGroundToTheExactBlock() {
        List<Vector> route = walk(6.5, 64, 4.5);
        assertEquals(new Vector(6.5, 64, 4.5), route.getLast());
        assertEquals(7, route.size());
    }

    @Test
    public void goesThroughTheDoorAndNotThroughTheWall() {
        wall(0);
        assertTrue(walk(6.5, 64, 5.5).contains(new Vector(3.5, 64, 0.5)));
    }

    @Test
    public void closedInPeopleStayWhereTheyAre() {
        wall(1);
        for (int x = -10; x <= 3; x++) {
            for (int y = 64; y < 67; y++) {
                put(x, y, 10, 1);
                put(x, y, -10, 1);
            }
        }
        for (int z = -10; z <= 10; z++) {
            for (int y = 64; y < 67; y++) {
                put(-10, y, z, 1);
            }
        }
        assertTrue(walk(6.5, 64, 0.5).isEmpty());
    }

    @Test
    public void climbsStairsAndFeetFollowTheSlabs() {
        for (int z = -30; z <= 30; z++) {
            put(1, 64, z, 0.5);
            for (int x = 2; x < 9; x++) {
                put(x, 64, z, 1);
            }
        }
        List<Vector> route = walk(5.5, 65, 0.5);
        assertEquals(64.5, route.get(1).getY(), 0.001);
        assertEquals(65, route.getLast().getY(), 0.001);
    }

    @Test
    public void neverJumpsDownWhereThereIsNoWayBack() {
        for (int x = 3; x < 40; x++) {
            for (int z = -60; z <= 60; z++) {
                put(x, 63, z, 0);
                put(x, 62, z, 0);
            }
        }
        assertTrue(walk(6.5, 62, 0.5).isEmpty());
    }

    @Test
    public void fencesAndWaterAreGoneAround() {
        for (int z = -3; z <= 30; z++) {
            put(3, 64, z, 1.5);
            put(4, 63, z, LifePath.WALL);
        }
        List<Vector> route = walk(6.5, 64, 0.5);
        assertFalse(route.isEmpty());
        assertTrue(route.stream().noneMatch(p -> p.getBlockX() == 3 && p.getBlockZ() >= -3));
    }

    @Test
    public void stopsCloseToSomebodyAndWorksInParts() {
        LifePath path = path(20.5, 0.5, 64, 2);
        assertNull(path.search(1));
        List<Vector> route = null;
        for (int i = 0; i < 500 && route == null; i++) {
            route = path.search(5);
        }
        assertEquals(18.5, route.getLast().getX(), 0.001);
    }

    @Test
    public void aFountainInTheMiddleOfTheSquareIsStillASquare() {
        for (int x = 19; x <= 21; x++) {
            for (int z = -1; z <= 1; z++) {
                put(x, 64, z, LifePath.WALL);
            }
        }
        assertTrue(walk(20.5, 64, 0.5).isEmpty());
        assertFalse(path(20.5, 0.5, 64, 4).search(10_000).isEmpty());
    }

    /** Small ridges all the way, as between the low and the high part of a town. */
    @Test
    public void farAwayPlacesAreFoundWithoutLookingAtTheWholeTown() {
        LifePath.Ground hills = (x, y, z) -> y < 64 + (Math.floorMod(x, 6) < 3 ? 0 : 1)
                + (Math.floorMod(z, 8) < 4 ? 0 : 1) ? 1 : 0;
        Vector from = new Vector(0.5, 64, 0.5);
        Vector to = new Vector(150.5, 64, 60.5);
        assertTrue(new LifePath(hills, from, to, 2, 5000, 1).search(100_000).isEmpty());
        List<Vector> route = new LifePath(hills, from, to, 2, 5000, 3).search(100_000);
        assertTrue(route.size() > 140 && route.size() < 200);
        for (int i = 1; i < route.size(); i++) {
            assertTrue(route.get(i).distance(route.get(i - 1)) < 1.8);
        }
    }
}
