package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.junit.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraNatureTest {

    private static final int HIGH = 80;
    private static final int LOW = 70;

    /** A straight cliff at x = 0 with a house close to its foot. */
    private static ObraTerrain cliff() {
        ObraTerrain land = new ObraTerrain(-30, -30, 61);
        for (int x = -30; x <= 30; x++) {
            for (int z = -30; z <= 30; z++) {
                int y = x <= 0 ? HIGH : LOW;
                land.set(x, z, y, y, false);
            }
        }
        land.take(3, -5, 12, 5);
        return land;
    }

    private static Material block(int x, int y) {
        int top = x <= 0 ? HIGH : LOW;
        return y > top ? Material.AIR : y == top ? Material.GRASS_BLOCK : Material.STONE;
    }

    @Test
    public void aStraightCliffNearAHouseGetsUneven() {
        Map<Long, Integer> heights = ObraNature.heights(cliff(), Set.of(), Set.of(), 0, 0, 25);

        Set<Integer> edge = new HashSet<>();
        for (int z = -4; z <= 4; z++) {
            edge.add(heights.getOrDefault(ObraTerraform.columnKey(0, z), HIGH));
        }
        assertTrue("still straight: " + edge, edge.size() >= 3);
        heights.values().forEach(y -> assertTrue("out of the cliff: " + y, y >= LOW && y <= HIGH));
    }

    @Test
    public void whatIsFarOrBuiltOrARoadStays() {
        ObraTerrain land = cliff();
        Set<Long> fixed = new HashSet<>();
        for (int z = -30; z <= 30; z++) {
            fixed.add(ObraTerraform.columnKey(1, z));
        }
        Set<Long> built = Set.of(ObraTerraform.columnKey(0, 0));

        Map<Long, Integer> heights = ObraNature.heights(land, built, fixed, 0, 0, 25);

        assertFalse(heights.containsKey(ObraTerraform.columnKey(0, 0)));
        fixed.forEach(c -> assertFalse(heights.containsKey(c)));
        heights.keySet().forEach(c -> assertTrue("too far", Math.abs(ObraTerraform.columnZ(c)) <= 10));
        assertTrue(ObraNature.heights(land, Set.of(), Set.of(), 100, 100, 5).isEmpty());
    }

    @Test
    public void noThinRoofStaysOverAHollow() {
        ObraTerrain land = cliff();
        ObraModel model = ObraNature.model(land, Map.of(ObraTerraform.columnKey(0, 0), 77),
                (x, y, z) -> y >= 72 && y <= 75 ? Material.AIR : block(x, y));

        for (int y = 76; y <= HIGH; y++) {
            assertEquals(ObraGrid.AIR, model.blocks().get(new ObraGrid.Pos(0, y, 0)));
        }
    }

    @Test
    public void treesAndBuildingsInTheWayKeepTheirColumn() {
        ObraTerrain land = cliff();
        Map<Long, Integer> down = Map.of(ObraTerraform.columnKey(0, 0), 75);

        assertTrue(ObraNature.model(land, down, (x, y, z) -> y == HIGH + 1 ? Material.OAK_LOG : block(x, y))
                .blocks().isEmpty());
        assertTrue(ObraNature.model(land, down, (x, y, z) -> y == 78 ? Material.OAK_PLANKS : block(x, y))
                .blocks().isEmpty());
        assertTrue(ObraNature.model(land, Map.of(ObraTerraform.columnKey(1, 0), 74),
                (x, y, z) -> y == 73 ? Material.OAK_PLANKS : block(x, y)).blocks().isEmpty());
    }

    @Test
    public void wearDoesNotBuildTallArtificialMounds() {
        Map<Long, Integer> heights = ObraNature.heights(cliff(), Set.of(), Set.of(), 0, 0, 25);
        heights.forEach((col, y) -> {
            int x = ObraTerraform.columnX(col);
            if (x > 0) {
                assertTrue("talus mound at x=" + x + " rose too high: " + y + " (base " + LOW + ")",
                        y <= LOW + 3);
            }
        });
    }
}
