package dev.daniel730.rpgserver.tracker;

import org.bukkit.util.Vector;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GuideTest {

    /** Solid up to {@code floorY}, open above, plus blocks placed or dug by each test. */
    private static final class Terrain implements TrailPath.Ground {
        private final int floorY;
        private final Set<List<Integer>> placed = new HashSet<>();
        private final Set<List<Integer>> dug = new HashSet<>();

        Terrain(int floorY) {
            this.floorY = floorY;
        }

        private boolean solid(int x, int y, int z) {
            List<Integer> at = List.of(x, y, z);
            return placed.contains(at) || y <= floorY && !dug.contains(at);
        }

        @Override
        public boolean open(int x, int y, int z) {
            return !solid(x, y, z);
        }

        @Override
        public boolean floor(int x, int y, int z) {
            return solid(x, y, z);
        }

        void box(Set<List<Integer>> into, int x1, int y1, int z1, int x2, int y2, int z2) {
            for (int x = x1; x <= x2; x++) {
                for (int y = y1; y <= y2; y++) {
                    for (int z = z1; z <= z2; z++) {
                        into.add(List.of(x, y, z));
                    }
                }
            }
        }
    }

    private static List<Vector> trail(Terrain ground, Vector from, Vector to) {
        return follow(new Guide(() -> ground, to), from);
    }

    /** What a player who stands still sees once the search is over. */
    private static List<Vector> follow(Guide guide, Vector from) {
        List<Vector> trail = List.of();
        for (int i = 0; i < 40; i++) {
            trail = guide.ahead(from, Guide.LENGTH, Guide.SPACING);
        }
        return trail;
    }

    private static Vector last(List<Vector> trail) {
        return trail.get(trail.size() - 1);
    }

    @Test
    public void goesStraightAheadInEvenStepsAndStopsAtItsLength() {
        List<Vector> trail = trail(new Terrain(63), new Vector(0.5, 64, 0.5), new Vector(300.5, 64, 0.5));

        assertEquals(16, trail.size());
        for (int i = 0; i < trail.size(); i++) {
            assertEquals(0.5 + 1.5 * (i + 1), trail.get(i).getX(), 0.01);
            assertEquals(0.5, trail.get(i).getZ(), 0.01);
            assertEquals(64, trail.get(i).getY(), 0.01);
        }
    }

    @Test
    public void pointsAtAnyAngleWithoutZigzag() {
        Vector to = new Vector(200.5, 64, 80.5);
        for (Vector at : trail(new Terrain(63), new Vector(0.5, 64, 0.5), to)) {
            assertEquals((at.getX() - 0.5) * 0.4, at.getZ() - 0.5, 1.0);
        }
    }

    @Test
    public void endsAtACloseTarget() {
        List<Vector> trail = trail(new Terrain(63), new Vector(0.5, 64, 0.5), new Vector(9.5, 64, 0.5));

        assertEquals(6, trail.size());
        assertEquals(9.5, last(trail).getX(), 0.01);
    }

    @Test
    public void climbsStairs() {
        Terrain hill = new Terrain(63);
        for (int step = 0; step < 6; step++) {
            hill.box(hill.placed, 4 + step, 64, -20, 120, 64 + step, 20);
        }

        assertEquals(70, last(trail(hill, new Vector(0.5, 64, 0.5), new Vector(100.5, 70, 0.5))).getY(), 0.01);
    }

    @Test
    public void staysInTheCaveInsteadOfJumpingToTheSurface() {
        Terrain cave = new Terrain(80);
        cave.box(cave.dug, -2, 20, -2, 40, 23, 2);

        List<Vector> trail = trail(cave, new Vector(0.5, 20, 0.5), new Vector(100.5, 81, 0.5));

        assertEquals(16, trail.size());
        trail.forEach(at -> assertEquals(20, at.getY(), 0.01));
    }

    @Test
    public void followsTheBendOfATunnel() {
        Terrain cave = new Terrain(80);
        cave.box(cave.dug, 0, 20, 0, 0, 22, 8);
        cave.box(cave.dug, 0, 20, 8, 30, 22, 8);

        List<Vector> trail = trail(cave, new Vector(0.5, 20, 0.5), new Vector(100.5, 20, 0.5));

        assertTrue(last(trail).getX() > 10);
        trail.forEach(at -> assertTrue("inside rock: " + at,
                cave.open(at.getBlockX(), at.getBlockY(), at.getBlockZ())));
    }

    @Test
    public void goesAroundAWall() {
        Terrain walled = new Terrain(63);
        walled.box(walled.placed, 6, 64, -4, 6, 70, 4);

        List<Vector> trail = trail(walled, new Vector(0.5, 64, 0.5), new Vector(100.5, 64, 0.5));

        assertTrue(last(trail).getX() > 7);
        trail.forEach(at -> assertTrue("inside the wall: " + at,
                walled.open(at.getBlockX(), at.getBlockY(), at.getBlockZ())));
    }

    @Test
    public void doesNotJumpIntoARavine() {
        Terrain ravine = new Terrain(63);
        ravine.box(ravine.dug, 8, 30, -60, 12, 63, 60);

        List<Vector> trail = trail(ravine, new Vector(0.5, 64, 0.5), new Vector(100.5, 64, 0.5));

        assertFalse(trail.isEmpty());
        trail.forEach(at -> assertEquals(64, at.getY(), 0.01));
        trail.forEach(at -> assertTrue(at.getX() < 8));
    }

    @Test
    public void anUnknownHeightDoesNotStopTheTrail() {
        List<Vector> trail = trail(new Terrain(63), new Vector(0.5, 64, 0.5), new Vector(9.5, Double.NaN, 0.5));

        assertEquals(9.5, last(trail).getX(), 0.01);
    }

    @Test
    public void whoIsHighInTheAirHasNoGroundTrail() {
        assertTrue(trail(new Terrain(63), new Vector(0.5, 120, 0.5), new Vector(100.5, 64, 0.5)).isEmpty());
    }

    /** Walks along the trail as it is drawn, and returns where that ends. */
    private static Vector walk(Terrain ground, Vector from, Vector to) {
        Guide guide = new Guide(() -> ground, to);
        Vector at = from;
        for (int i = 0; i < 600 && at.distance(to) >= 6; i++) {
            List<Vector> trail = guide.ahead(at, Guide.LENGTH, Guide.SPACING);
            if (!trail.isEmpty()) {
                at = trail.get(0);
            }
        }
        return at;
    }

    @Test
    public void leadsOutOfADeadEndLongerThanTheTrail() {
        Terrain valley = new Terrain(63);
        valley.box(valley.placed, 40, 64, -40, 40, 80, 40);
        valley.box(valley.placed, 5, 64, -40, 40, 80, -40);
        valley.box(valley.placed, 5, 64, 40, 40, 80, 40);
        Vector to = new Vector(60.5, 64, 0.5);

        assertTrue(walk(valley, new Vector(-30.5, 64, 0.5), to).distance(to) < 6);
    }

    @Test
    public void climbsToALedgeByItsFarSlope() {
        Terrain cliff = new Terrain(63);
        for (int step = 0; step < 20; step++) {
            cliff.box(cliff.placed, 10, 64, step - 20, 30, 64 + step, step - 20);
        }
        cliff.box(cliff.placed, 10, 64, 0, 30, 83, 10);
        Vector to = new Vector(12.5, 84, 5.5);

        assertTrue(walk(cliff, new Vector(0.5, 64, 5.5), to).distance(to) < 6);
    }

    @Test
    public void doesNotEndInAPitThatCannotBeClimbed() {
        Terrain pit = new Terrain(63);
        pit.box(pit.placed, 30, 64, -90, 34, 90, 90);
        pit.box(pit.dug, 26, 61, -2, 29, 63, 2);

        List<Vector> trail = trail(pit, new Vector(10.5, 64, 0.5), new Vector(60.5, 64, 0.5));

        trail.forEach(at -> assertEquals(64, at.getY(), 0.01));
    }

    @Test
    public void getsDownFromATreetop() {
        Terrain tree = new Terrain(63);
        tree.box(tree.placed, -2, 64, -2, 2, 68, 2);
        Vector to = new Vector(40.5, 64, 0.5);

        assertTrue(walk(tree, new Vector(0.5, 69, 0.5), to).distance(to) < 6);
    }

    @Test
    public void aSolidTargetIsReachedFromItsSide() {
        Terrain meteor = new Terrain(63);
        meteor.box(meteor.placed, 29, 64, -1, 31, 66, 1);

        assertTrue(last(trail(meteor, new Vector(10.5, 64, 0.5), new Vector(30.5, 64, 0.5))).getX() > 26);
    }

    @Test
    public void keepsAwayFromTheEdgeOfAHole() {
        Terrain hole = new Terrain(63);
        hole.box(hole.dug, 5, 40, 1, 15, 63, 12);

        List<Vector> trail = trail(hole, new Vector(0.5, 64, 0.5), new Vector(100.5, 64, 0.5));

        assertTrue(last(trail).getX() > 16);
        trail.stream().filter(at -> at.getX() > 5 && at.getX() < 16)
                .forEach(at -> assertTrue("at the edge: " + at, at.getZ() < 0));
    }

    @Test
    public void stillCrossesABridgeOneBlockWide() {
        Terrain bridge = new Terrain(63);
        bridge.box(bridge.dug, 5, 40, -60, 15, 63, -1);
        bridge.box(bridge.dug, 5, 40, 1, 15, 63, 60);

        assertTrue(last(trail(bridge, new Vector(0.5, 64, 0.5), new Vector(100.5, 64, 0.5))).getX() > 16);
    }

    @Test
    public void saysWhenThereIsNoWayOnFoot() {
        Terrain well = new Terrain(80);
        well.box(well.dug, 0, 20, 0, 1, 90, 1);
        Guide inWell = new Guide(() -> well, new Vector(100.5, 81, 0.5));
        Guide outside = new Guide(() -> well, new Vector(100.5, 81, 20.5));

        follow(inWell, new Vector(0.5, 20, 0.5));
        follow(outside, new Vector(0.5, 81, 20.5));

        assertTrue(inWell.noWay());
        assertFalse(outside.noWay());
    }
}
