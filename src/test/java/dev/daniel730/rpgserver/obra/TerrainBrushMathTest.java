package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.TerrainBrushMath.BrushPlan;
import dev.daniel730.rpgserver.obra.TerrainBrushMath.Mode;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TerrainBrushMathTest {

    private static Map<Long, Integer> flatGrid(int minX, int maxX, int minZ, int maxZ, int y) {
        Map<Long, Integer> map = new HashMap<>();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                map.put(ObraTerraform.columnKey(x, z), y);
            }
        }
        return map;
    }

    @Test
    public void flattenLevelsDiskAndFeathersEdge() {
        Map<Long, Integer> heights = new HashMap<>();
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                int y = x < 0 ? 60 : (x == 0 ? 64 : 70);
                heights.put(ObraTerraform.columnKey(x, z), y);
            }
        }
        BrushPlan plan = TerrainBrushMath.planDisk(Mode.NIVELAR, 0, 0, 64, 5, heights, Set.of(), c -> true);
        assertFalse(plan.isEmpty());
        // Center and inner disk match exact target level.
        assertEquals(Integer.valueOf(64), plan.targetY().get(ObraTerraform.columnKey(-2, 0)));
        assertEquals(Integer.valueOf(64), plan.targetY().get(ObraTerraform.columnKey(2, 0)));
        // Outer edge (dist == 5) feathers between target 64 and original 70 -> 66.
        assertEquals(Integer.valueOf(66), plan.targetY().get(ObraTerraform.columnKey(5, 0)));
        // Outer edge (dist == 5) feathers between target 64 and original 60 -> 63.
        assertEquals(Integer.valueOf(63), plan.targetY().get(ObraTerraform.columnKey(-5, 0)));
        // Columns already at target Y are omitted.
        assertNull(plan.targetY().get(ObraTerraform.columnKey(0, 0)));
    }

    @Test
    public void smoothReducesSharpCliff() {
        Map<Long, Integer> heights = new HashMap<>();
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                heights.put(ObraTerraform.columnKey(x, z), x < 0 ? 60 : 68);
            }
        }
        int beforeJump = Math.abs(heights.get(ObraTerraform.columnKey(0, 0))
                - heights.get(ObraTerraform.columnKey(-1, 0)));
        assertEquals(8, beforeJump);

        BrushPlan plan = TerrainBrushMath.planDisk(Mode.SUAVIZAR, 0, 0, 64, 5, heights, Set.of(), c -> true);
        assertFalse(plan.isEmpty());

        int leftY = plan.targetY().getOrDefault(ObraTerraform.columnKey(-1, 0), 60);
        int rightY = plan.targetY().getOrDefault(ObraTerraform.columnKey(0, 0), 68);
        assertTrue("Left side should rise toward cliff: " + leftY, leftY > 60);
        assertTrue("Right side should drop toward valley: " + rightY, rightY < 68);
        assertTrue("Cliff jump must decrease: " + (rightY - leftY), Math.abs(rightY - leftY) < beforeJump);
    }

    @Test
    public void raiseAndLowerRespectBoundsAndProtection() {
        Map<Long, Integer> heights = flatGrid(-6, 6, -6, 6, 64);
        long protectedCol = ObraTerraform.columnKey(0, 0);
        BrushPlan raise = TerrainBrushMath.planDisk(Mode.SUBIR, 0, 0, 64, 3, heights,
                Set.of(protectedCol), col -> ObraTerraform.columnX(col) <= 1);
        assertFalse(raise.isEmpty());
        assertFalse("Protected column must never be edited", raise.targetY().containsKey(protectedCol));
        assertTrue("Center ring should rise by +2", raise.targetY().get(ObraTerraform.columnKey(1, 0)) == 66);
        assertFalse("Outside town column must never be edited",
                raise.targetY().containsKey(ObraTerraform.columnKey(2, 0)));

        BrushPlan lower = TerrainBrushMath.planDisk(Mode.CAVAR, 0, 0, 64, 3, heights,
                Set.of(protectedCol), col -> ObraTerraform.columnX(col) >= -2);
        assertFalse(lower.isEmpty());
        assertFalse(lower.targetY().containsKey(protectedCol));
        assertEquals(Integer.valueOf(62), lower.targetY().get(ObraTerraform.columnKey(-1, 0)));
        assertFalse(lower.targetY().containsKey(ObraTerraform.columnKey(-3, 0)));
    }

    @Test
    public void rampCreatesThreeWideWalkableSlopeWithRetainingWalls() {
        Map<Long, Integer> heights = flatGrid(-4, 16, -4, 4, 64);
        BrushPlan plan = TerrainBrushMath.planRamp(0, 64, 0, 12, 70, 0, heights, Set.of(), c -> true);
        assertFalse(plan.isEmpty());

        // Check 3-block width at midpoint x=6.
        for (int z = -1; z <= 1; z++) {
            assertTrue("Missing ramp col at 6," + z, plan.rampCols().contains(ObraTerraform.columnKey(6, z)));
        }
        // Check gentle monotonic climb along center line (step <= 1 per block).
        int prevY = plan.targetY().get(ObraTerraform.columnKey(0, 0));
        assertEquals(64, prevY);
        for (int x = 1; x <= 12; x++) {
            int y = plan.targetY().get(ObraTerraform.columnKey(x, 0));
            assertTrue("Ramp step too steep at x=" + x + ": " + prevY + " -> " + y,
                    y >= prevY && y - prevY <= 1);
            prevY = y;
        }
        assertEquals(70, prevY);
        // Elevated outer edges (z == +-1 where y - 64 >= 2) are marked as retaining walls.
        assertTrue(plan.retainingCols().contains(ObraTerraform.columnKey(10, -1)));
        assertTrue(plan.retainingCols().contains(ObraTerraform.columnKey(10, 1)));
        assertFalse(plan.retainingCols().contains(ObraTerraform.columnKey(10, 0)));

        // Ramp exceeding max length returns empty.
        BrushPlan tooLong = TerrainBrushMath.planRamp(0, 64, 0, 60, 70, 0, heights, Set.of(), c -> true);
        assertTrue(tooLong.isEmpty());
    }

    @Test
    public void naturalTerrainFilterProtectsOresAndBuiltBlocks() {
        assertTrue(TerrainBrushMath.isNaturalTerrainName("GRASS_BLOCK"));
        assertTrue(TerrainBrushMath.isNaturalTerrainName("DIRT"));
        assertTrue(TerrainBrushMath.isNaturalTerrainName("STONE"));
        assertTrue(TerrainBrushMath.isNaturalTerrainName("ANDESITE"));

        assertFalse(TerrainBrushMath.isNaturalTerrainName("DIAMOND_ORE"));
        assertFalse(TerrainBrushMath.isNaturalTerrainName("IRON_ORE"));
        assertFalse(TerrainBrushMath.isNaturalTerrainName("OAK_PLANKS"));
        assertFalse(TerrainBrushMath.isNaturalTerrainName("CHEST"));
        assertFalse(TerrainBrushMath.isNaturalTerrainName("BEDROCK"));
        assertFalse(TerrainBrushMath.isNaturalTerrainName("STONE_BRICKS"));

        assertEquals("DIRT", TerrainBrushMath.excavatedDropName("GRASS_BLOCK"));
        assertEquals("COBBLESTONE", TerrainBrushMath.excavatedDropName("STONE"));
        assertEquals("COBBLED_DEEPSLATE", TerrainBrushMath.excavatedDropName("DEEPSLATE"));
        assertNull(TerrainBrushMath.excavatedDropName("SHORT_GRASS"));
        assertNull(TerrainBrushMath.excavatedDropName("DIAMOND_ORE"));

        assertEquals(Mode.NIVELAR, Mode.fromName("nivelar"));
        assertEquals(Mode.SUAVIZAR, Mode.fromName("SUAVIZAR"));
        assertEquals(Mode.RAMPA, Mode.fromName("rampa"));
        assertNull(Mode.fromName("inexistente"));
    }
}
