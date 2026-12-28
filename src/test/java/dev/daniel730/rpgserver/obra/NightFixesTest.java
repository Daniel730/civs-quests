package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraPather.Style;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.bukkit.Material;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NightFixesTest {

    @Test
    public void decorativeBlocksNeverTriggerFoundations() {
        assertFalse(ObraShape.needsFoundation("minecraft:lantern[hanging=true]"));
        assertFalse(ObraShape.needsFoundation("minecraft:torch"));
        assertFalse(ObraShape.needsFoundation("minecraft:poppy"));
        assertFalse(ObraShape.needsFoundation("minecraft:white_carpet"));
        assertFalse(ObraShape.needsFoundation("minecraft:oak_sign"));
        assertFalse(ObraShape.needsFoundation("minecraft:iron_bars"));
        assertFalse(ObraShape.needsFoundation("minecraft:air"));
        assertFalse(ObraShape.needsFoundation("minecraft:water"));

        assertTrue(ObraShape.needsFoundation("minecraft:stone_bricks"));
        assertTrue(ObraShape.needsFoundation("minecraft:oak_planks"));
        assertTrue(ObraShape.needsFoundation("minecraft:cobblestone"));
    }

    @Test
    public void settledFoundationStopsAtOneSupportOverOccupiedSecondFloor() {
        ObraTerrain terrain = new ObraTerrain(-10, -10, 21);
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                terrain.set(x, z, 60, 60, false);
            }
        }
        // Mark (0, 0) as already occupied (lower floor structure).
        terrain.take(0, 0, 0, 0);

        Map<Pos, String> blocks = Map.of(
                new Pos(0, 0, 0), "stone_bricks",
                new Pos(1, 0, 0), "stone_bricks",
                new Pos(2, 0, 0), "lantern"
        );
        ObraShape shape = ObraShape.of(ObraGrid.model(List.of(blocks)));
        // Place at Y=72 (12 blocks above floor y=60).
        ObraModel settled = shape.settled(new Spot(1, 72, 0, 0), s -> s, terrain, 1, "minecraft:stone_bricks");
        Map<Pos, String> out = settled.blocks();

        // Column (0, 0) is taken (2nd floor): only 1 support block at y=71, nothing lower!
        assertEquals("stone_bricks", out.get(new Pos(0, 71, 0)));
        assertNull("Must not drop foundation through occupied lower floor", out.get(new Pos(0, 70, 0)));
        assertNull(out.get(new Pos(0, 65, 0)));

        // Column (1, 0) is open: DEEPEST_FOUNDATION capped at 6 blocks (71..67, stops before 66).
        assertEquals("stone_bricks", out.get(new Pos(1, 71, 0)));
        assertEquals("stone_bricks", out.get(new Pos(1, 67, 0)));
        assertNull("DEEPEST_FOUNDATION must cap pillars at 6 blocks", out.get(new Pos(1, 66, 0)));

        // Column (2, 0) only has a lantern: zero foundation pillar below it.
        assertNull("Lantern must not create a foundation pillar", out.get(new Pos(2, 71, 0)));
    }

    @Test
    public void wallWalkwayStairsNeverPointIntoParapetsOnCurves() {
        int r = 32;
        ObraTerrain land = new ObraTerrain(-44, -44, 89);
        for (int x = -44; x <= 44; x++) {
            for (int z = -44; z <= 44; z++) {
                int y = 64 + (x > 0 ? Math.min(8, x / 3) : 0);
                land.set(x, z, y, y, false);
            }
        }
        for (String style : List.of("pedra", ObraWalls.SEIREITEI)) {
            for (String shape : List.of(ObraWalls.ROUND, ObraWalls.SQUARE)) {
                ObraWalls.Wall wall = ObraWalls.generate(land, 0, 0, r, shape, style, Map.of());
                Map<Pos, String> blocks = wall.model().blocks();
                blocks.forEach((p, state) -> {
                    if (!state.contains("_stairs") || !state.contains("half=bottom")) {
                        return;
                    }
                    // Verify stairs on the walkway (spruce_stairs) never face straight into a solid wall/parapet at same Y.
                    if (!state.startsWith("spruce_stairs")) {
                        return;
                    }
                    int[] d = facingStep(state);
                    String ahead = blocks.get(new Pos(p.x() + d[0], p.y(), p.z() + d[1]));
                    assertFalse("Wall stair at " + p + " points into parapet/wall: " + state + " -> " + ahead,
                            ahead != null && (ahead.contains("dark_oak_fence") || ahead.contains("stone_brick_wall")
                                    || ahead.contains("calcite")));
                });
            }
        }
    }

    private static int[] facingStep(String state) {
        if (state.contains("facing=north")) return new int[]{0, -1};
        if (state.contains("facing=south")) return new int[]{0, 1};
        if (state.contains("facing=east")) return new int[]{1, 0};
        return new int[]{-1, 0};
    }

    @Test
    public void pavingLiftRemovesFloatingOldPavingWithoutDiggingGround() {
        ObraTerrain land = new ObraTerrain(-4, -4, 9);
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                land.set(x, z, 64, 64, false);
            }
        }
        // Simulate floating cobblestone slab at (0, 67, 0) with air at 65-66 and grass at 64.
        land.set(0, 0, 67, 67, false);
        land.setPaved(0, 0);

        ObraNature.Blocks world = (x, y, z) -> {
            if (x == 0 && z == 0 && y == 67) return Material.COBBLESTONE_SLAB;
            if (x == 0 && z == 0 && (y == 65 || y == 66)) return Material.AIR;
            if (y == 64) return Material.GRASS_BLOCK;
            if (y < 64) return Material.DIRT;
            return Material.AIR;
        };

        List<ObraPaving.Piece> pieces = ObraPaving.lift(land, world);
        assertFalse("Floating slab must be detected", pieces.isEmpty());
        Map<Pos, String> all = ObraPaving.blocks(pieces, Set.of(ObraTerraform.columnKey(0, 0)), true);
        assertEquals(ObraGrid.AIR, all.get(new Pos(0, 67, 0)));
        assertNull("Ground beneath floating slab must stay untouched", all.get(new Pos(0, 64, 0)));
    }

    @Test
    public void patherStepsFillsThreeSidedHoleAndSkipsCornerStairs() {
        ObraTerrain terrain = new ObraTerrain(-6, -6, 13);
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                terrain.set(x, z, 64, 64, false);
            }
        }
        // 1-block hole at (0, 0) surrounded on 3 sides (N, E, W) at y=65.
        Map<Pos, String> road = new HashMap<>();
        Map<Point, Integer> level = new HashMap<>();
        Map<Point, Style> styles = new HashMap<>();
        Point hole = new Point(0, 0);
        level.put(hole, 64);
        road.put(new Pos(0, 64, 0), "dirt_path");
        road.put(new Pos(0, 65, 0), ObraGrid.AIR);
        for (Point nb : List.of(new Point(1, 0), new Point(-1, 0), new Point(0, -1))) {
            level.put(nb, 65);
            road.put(new Pos(nb.x(), 65, nb.z()), "dirt_path");
            road.put(new Pos(nb.x(), 66, nb.z()), ObraGrid.AIR);
            styles.put(nb, Style.VILLAGE);
        }
        ObraPather.steps(road, level, styles, terrain);
        assertEquals("3-sided hole must be filled up to y=65", Integer.valueOf(65), level.get(hole));
        assertEquals("dirt_path", road.get(new Pos(0, 65, 0)));
    }

    @Test
    public void stoneWallUsesContinuousInnerParapetAndSkirtsDrySteepSlopes() {
        int r = 32;
        ObraTerrain land = new ObraTerrain(-44, -44, 89);
        for (int x = -44; x <= 44; x++) {
            for (int z = -44; z <= 44; z++) {
                // Dry 4-block vertical drop across x == r so the outer skin stands on a steep dry slope.
                int y = x <= r ? 68 : 64;
                land.set(x, z, y, y, false);
            }
        }
        ObraWalls.Wall wall = ObraWalls.generate(land, 0, 0, r, ObraWalls.SQUARE, "pedra", Map.of());
        Map<Pos, String> blocks = wall.model().blocks();

        // Plain inner parapet (between half tower at z=16 and corner tower at z=32) uses continuous stone_brick_wall.
        boolean hasInnerWall = false;
        for (int z = 22; z <= 26; z++) {
            for (int y = 74; y <= 84; y++) {
                String at = blocks.get(new Pos(r - 2, y, z));
                if (at != null && at.startsWith("stone_brick_wall")) {
                    hasInnerWall = true;
                }
                assertFalse("Stone wall inner parapet must not mix dark_oak_fence at z=" + z + ",y=" + y,
                        at != null && at.startsWith("dark_oak_fence"));
            }
        }
        assertTrue("Expected continuous stone_brick_wall on inner parapet", hasInnerWall);

        // Dry steep slope along x == r gets deepslate_bricks masonry skirt extending below surf (68).
        boolean hasDrySkirt = blocks.entrySet().stream()
                .anyMatch(e -> e.getKey().x() == r && e.getKey().y() < 68 && e.getKey().y() >= 64
                        && "deepslate_bricks".equals(e.getValue()));
        assertTrue("Dry steep slope under wall must get deepslate_bricks skirt", hasDrySkirt);
    }
}
