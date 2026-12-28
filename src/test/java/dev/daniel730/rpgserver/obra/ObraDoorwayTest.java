package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraDoorway.Kind;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.IntBinaryOperator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraDoorwayTest {

    /** Earth up to the given heights, a wall at x = 0 with the door at 0, 65, 0 and a road from x = {@code road}. */
    private static final class Yard implements ObraDoorway.Ground {
        private final IntBinaryOperator top;
        private final int road;
        private final Map<Pos, Kind> set = new HashMap<>();

        private Yard(IntBinaryOperator top, int road) {
            this.top = top;
            this.road = road;
        }

        @Override
        public Kind at(int x, int y, int z) {
            Kind k = set.get(new Pos(x, y, z));
            return k != null ? k : x <= 0 ? Kind.SOLID : y <= top.applyAsInt(x, z) ? Kind.EARTH : Kind.OPEN;
        }

        @Override
        public boolean road(int x, int y, int z) {
            return x >= road && y == top.applyAsInt(x, z);
        }
    }

    private static final Pos DOOR = new Pos(0, 65, 0);

    private static boolean free(Yard yard, Map<Pos, String> out, int x, int y, int z) {
        String s = out.get(new Pos(x, y, z));
        return s != null ? s.equals(ObraGrid.AIR) : yard.at(x, y, z) == Kind.OPEN || yard.at(x, y, z) == Kind.PLANT;
    }

    /** Walks from the door, one block up or down at a time, to the road. */
    private static boolean walks(Yard yard, Map<Pos, String> out) {
        Deque<Pos> open = new ArrayDeque<>(Set.of(new Pos(1, 65, 0)));
        Set<Pos> seen = new HashSet<>(open);
        while (!open.isEmpty()) {
            Pos p = open.poll();
            if (!free(yard, out, p.x(), p.y(), p.z()) || !free(yard, out, p.x(), p.y() + 1, p.z())
                    || free(yard, out, p.x(), p.y() - 1, p.z())) {
                continue;
            }
            if (p.x() >= yard.road) {
                return true;
            }
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                for (int up = -1; up <= 1; up++) {
                    Pos n = new Pos(p.x() + d[0], p.y() + up, p.z() + d[1]);
                    if (Math.abs(n.x()) < 40 && Math.abs(n.z()) < 40 && seen.add(n)) {
                        open.add(n);
                    }
                }
            }
        }
        return false;
    }

    private static Map<Pos, String> join(Yard yard) {
        return ObraDoorway.join(DOOR, 1, 0, "spruce_stairs", yard);
    }

    @Test
    public void anEvenYardOnlyGetsAPath() {
        Yard yard = new Yard((x, z) -> 64, 5);
        Map<Pos, String> out = join(yard);
        assertEquals("dirt_path", out.get(new Pos(1, 64, 0)));
        assertTrue(out.values().stream().allMatch("dirt_path"::equals));
        assertTrue(walks(yard, out));
    }

    @Test
    public void earthInFrontOfTheDoorIsDugAwayUpToTheRoad() {
        Yard yard = new Yard((x, z) -> x >= 2 && x <= 5 ? 68 : 64, 8);
        assertFalse(walks(yard, Map.of()));
        Map<Pos, String> out = join(yard);
        assertTrue(walks(yard, out));
        for (int x = 1; x <= 3; x++) { // one looks out over the way, not at a heap
            assertTrue("x " + x, free(yard, out, x, 65, 0) && free(yard, out, x, 66, 0));
        }
        assertTrue("wide enough for two", free(yard, out, 3, 65, 1) || free(yard, out, 3, 65, -1));
    }

    @Test
    public void nothingOfABuildingIsTouched() {
        Yard yard = new Yard((x, z) -> 64, 8);
        for (int z = -6; z <= 6; z++) {
            for (int y = 60; y < 72; y++) {
                yard.set.put(new Pos(4, y, z), Kind.SOLID);
            }
        }
        Map<Pos, String> out = join(yard);
        assertTrue("round the wall", walks(yard, out));
        assertTrue(yard.set.keySet().stream().noneMatch(out::containsKey));
    }

    @Test
    public void withoutARoadTheDoorstepIsStillCleared() {
        Yard yard = new Yard((x, z) -> x >= 1 && x <= 3 ? 67 : 64, 1000);
        Map<Pos, String> out = join(yard);
        assertTrue(free(yard, out, 1, 65, 0) && free(yard, out, 1, 66, 0));
        assertTrue(free(yard, out, 2, 65, 0) && free(yard, out, 2, 66, 0));
    }

    @Test
    public void aDoorOverACliffGetsPlanksWithARailing() {
        Yard yard = new Yard((x, z) -> x < 5 && z < 6 ? 40 : 64, 5);
        Map<Pos, String> out = join(yard);
        assertTrue(walks(yard, out));
        assertEquals("spruce_planks", out.get(new Pos(2, 64, 0)));
        assertTrue(out.containsValue("spruce_fence"));
        assertTrue(out.keySet().stream().allMatch(p -> p.y() > 60));
    }

    @Test
    public void aCliffDoorMatchesStoneAndSandstoneStairsMaterials() {
        Yard yard = new Yard((x, z) -> x < 5 && z < 6 ? 40 : 64, 5);

        Map<Pos, String> stone = ObraDoorway.join(DOOR, 1, 0, "stone_brick_stairs", yard);
        assertTrue(walks(yard, stone));
        assertEquals("stone_bricks", stone.get(new Pos(2, 64, 0)));
        assertTrue(stone.containsValue("stone_brick_wall"));
        assertFalse(stone.containsValue("spruce_fence"));

        Map<Pos, String> desert = ObraDoorway.join(DOOR, 1, 0, "sandstone_stairs", yard);
        assertTrue(walks(yard, desert));
        assertEquals("smooth_sandstone", desert.get(new Pos(2, 64, 0)));
        assertTrue(desert.containsValue("sandstone_wall"));
        assertFalse(desert.containsValue("spruce_fence"));
    }

    @Test
    public void stairsNeverStandAboveABareStep() {
        for (int rise = -8; rise <= 8; rise++) {
            for (int start = 2; start < 5; start++) {
                int to = rise;
                int from = start;
                Yard yard = new Yard((x, z) -> 64 + Integer.signum(to) * Math.max(0,
                        Math.min(Math.abs(to), x - from)), start + 10);
                Map<Pos, String> out = join(yard);
                out.forEach((p, state) -> {
                    if (!state.startsWith("spruce_stairs")) {
                        return;
                    }
                    int back = state.contains("facing=east") ? -1 : 1;
                    assertTrue(state, state.contains("facing=east") || state.contains("facing=west"));
                    String before = out.get(new Pos(p.x() + back, p.y() - 1, p.z()));
                    boolean firm = !free(yard, out, p.x() + back, p.y() - 1, p.z());
                    assertTrue("rise " + to + " at " + p + " after " + before, firm);
                });
            }
        }
    }
}
