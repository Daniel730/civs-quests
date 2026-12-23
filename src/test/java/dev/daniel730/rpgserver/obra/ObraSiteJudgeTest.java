package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraSiteJudge.Report;
import dev.daniel730.rpgserver.obra.ObraSiteJudge.Verdict;
import org.bukkit.Material;
import org.junit.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraSiteJudgeTest {

    private static final class WorldStub implements ObraSiteJudge.BlockLookup {
        private final Map<Pos, Material> blocks = new HashMap<>();
        private final Set<Pos> protectedPos = new HashSet<>();

        void set(int x, int y, int z, Material m) {
            blocks.put(new Pos(x, y, z), m);
        }

        void protect(int x, int y, int z) {
            protectedPos.add(new Pos(x, y, z));
        }

        @Override
        public Material at(int x, int y, int z) {
            return blocks.getOrDefault(new Pos(x, y, z), y <= 63 ? Material.DIRT : Material.AIR);
        }

        @Override
        public boolean protectedAt(int x, int y, int z) {
            return protectedPos.contains(new Pos(x, y, z));
        }
    }

    @Test
    public void clearsCobblestonePavingSlabsStairsAndTorchesAsScrap() {
        WorldStub world = new WorldStub();
        for (int x = -2; x <= 2; x++) {
            world.set(x, 64, 0, Material.COBBLESTONE);
        }
        world.set(0, 65, 1, Material.COBBLESTONE_SLAB);
        world.set(1, 65, 1, Material.OAK_STAIRS);
        world.set(-1, 65, 1, Material.CRAFTING_TABLE);
        world.set(2, 65, 2, Material.GLOWSTONE);

        Report report = ObraSiteJudge.judge(new Rect(-3, -3, 3, 3), 64, 72, world);
        assertEquals(Verdict.CLEAR_SCRAP, report.verdict());
        assertTrue(report.canBuild());
        assertTrue(report.scrap().contains(new Pos(0, 64, 0)));
        assertTrue(report.scrap().contains(new Pos(0, 65, 1)));
        assertTrue(report.scrap().contains(new Pos(-1, 65, 1)));
        assertTrue(report.scrap().contains(new Pos(2, 65, 2)));
    }

    @Test
    public void clearsUglyNerdPoleAndSmallIncompleteRubbleAsScrap() {
        WorldStub world = new WorldStub();
        // 1x5 cobblestone nerd pole
        for (int y = 64; y <= 68; y++) {
            world.set(0, y, 0, Material.COBBLESTONE);
        }
        // Small unfinished 4x2 wall of dirt-adjacent oak planks (8 blocks, no details/roof)
        for (int x = 2; x <= 5; x++) {
            world.set(x, 64, 2, Material.OAK_PLANKS);
            world.set(x, 65, 2, Material.OAK_PLANKS);
        }

        Report report = ObraSiteJudge.judge(new Rect(-2, -2, 6, 4), 64, 75, world);
        assertEquals(Verdict.CLEAR_SCRAP, report.verdict());
        assertTrue(report.canBuild());
        assertEquals(13, report.scrap().size());
    }

    @Test
    public void keepsCohesivePlayerHouseWithWallsDoorGlassAndRoof() {
        WorldStub world = new WorldStub();
        // 5x5x5 player house
        for (int x = 0; x <= 4; x++) {
            for (int z = 0; z <= 4; z++) {
                world.set(x, 64, z, Material.OAK_PLANKS);
                world.set(x, 68, z, Material.SPRUCE_STAIRS);
                boolean wall = x == 0 || x == 4 || z == 0 || z == 4;
                if (wall) {
                    for (int y = 65; y <= 67; y++) {
                        world.set(x, y, z, Material.STONE_BRICKS);
                    }
                }
            }
        }
        world.set(2, 65, 0, Material.OAK_DOOR);
        world.set(2, 66, 0, Material.OAK_DOOR);
        world.set(0, 66, 2, Material.GLASS_PANE);

        Report report = ObraSiteJudge.judge(new Rect(-1, -1, 5, 5), 64, 72, world);
        assertEquals(Verdict.KEEP_BUILD, report.verdict());
        assertFalse(report.canBuild());
    }

    @Test
    public void keepsSmallTidyShrineWithArchitecturalDetail() {
        WorldStub world = new WorldStub();
        // Compact 3x3x3 shrine with stone brick pillars, planks base, and lantern detail (>= 12 structural)
        for (int x = 0; x <= 2; x++) {
            for (int z = 0; z <= 2; z++) {
                world.set(x, 64, z, Material.POLISHED_ANDESITE);
                world.set(x, 67, z, Material.SPRUCE_SLAB);
            }
        }
        world.set(0, 65, 0, Material.DARK_OAK_PLANKS);
        world.set(0, 66, 0, Material.DARK_OAK_PLANKS);
        world.set(2, 65, 0, Material.DARK_OAK_PLANKS);
        world.set(2, 66, 0, Material.DARK_OAK_PLANKS);
        world.set(0, 65, 2, Material.DARK_OAK_PLANKS);
        world.set(0, 66, 2, Material.DARK_OAK_PLANKS);
        world.set(2, 65, 2, Material.DARK_OAK_PLANKS);
        world.set(2, 66, 2, Material.DARK_OAK_PLANKS);
        world.set(1, 66, 1, Material.LANTERN);

        Report report = ObraSiteJudge.judge(new Rect(-1, -1, 3, 3), 64, 72, world);
        assertEquals(Verdict.KEEP_BUILD, report.verdict());
        assertFalse(report.canBuild());
    }

    @Test
    public void keepsAnySiteContainingChestBedFurnaceOrSign() {
        for (Material m : new Material[]{Material.CHEST, Material.RED_BED, Material.FURNACE, Material.OAK_SIGN}) {
            WorldStub world = new WorldStub();
            world.set(0, 64, 0, m);
            Report report = ObraSiteJudge.judge(new Rect(-1, -1, 1, 1), 64, 70, world);
            assertEquals("Expected KEEP_VALUABLE for " + m, Verdict.KEEP_VALUABLE, report.verdict());
            assertFalse(report.canBuild());
        }
    }

    @Test
    public void keepsProtectedCivsOrObraBlocksEvenWhenConnectedOutsideRect() {
        WorldStub world = new WorldStub();
        world.set(0, 64, 0, Material.OAK_PLANKS);
        world.set(1, 64, 0, Material.OAK_PLANKS);
        world.set(2, 64, 0, Material.OAK_PLANKS);
        world.protect(2, 64, 0);

        Report report = ObraSiteJudge.judge(new Rect(-1, -1, 1, 1), 64, 70, world);
        assertEquals(Verdict.PROTECTED, report.verdict());
        assertFalse(report.canBuild());
    }

    @Test
    public void keepsAPenWithItsGateButClearsALineOfFences() {
        WorldStub world = new WorldStub();
        for (int i = 0; i <= 4; i++) {
            world.set(i, 64, 0, Material.SPRUCE_FENCE);
            world.set(i, 64, 4, Material.SPRUCE_FENCE);
            world.set(0, 64, i, Material.SPRUCE_FENCE);
            world.set(4, 64, i, Material.SPRUCE_FENCE);
        }
        assertEquals(Verdict.CLEAR_SCRAP, ObraSiteJudge.judge(new Rect(0, 0, 4, 4), 64, 72, world).verdict());

        world.set(2, 64, 0, Material.SPRUCE_FENCE_GATE);
        Report pen = ObraSiteJudge.judge(new Rect(0, 4, 0, 4), 64, 72, world);
        assertEquals(Verdict.KEEP_BUILD, pen.verdict());
        assertFalse(pen.canBuild());
    }

    @Test
    public void aPathDoesNotBelongToTheHouseItLeadsTo() {
        WorldStub world = new WorldStub();
        for (int y = 64; y <= 68; y++) {
            for (int i = 0; i <= 5; i++) {
                world.set(10 + i, y, 0, Material.OAK_PLANKS);
                world.set(10 + i, y, 5, y == 65 ? Material.GLASS_PANE : Material.OAK_PLANKS);
            }
        }
        for (int x = 0; x <= 9; x++) {
            world.set(x, 64, 0, Material.COBBLESTONE);
        }
        Report path = ObraSiteJudge.judge(new Rect(0, -2, 6, 2), 64, 72, world);
        assertEquals(Verdict.CLEAR_SCRAP, path.verdict());
        assertEquals(7, path.scrap().size());
        world.set(12, 65, 1, Material.BARREL);
        assertTrue(ObraSiteJudge.judge(new Rect(0, -2, 6, 2), 64, 72, world).canBuild());
        assertFalse(ObraSiteJudge.judge(new Rect(8, -2, 12, 2), 64, 72, world).canBuild());
    }
}
