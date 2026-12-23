package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Chest;
import org.bukkit.block.data.type.Chest.Type;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ObraDoubleChestTest {

    @Test
    public void pairsAdjacentChestsForAllFourFacings() {
        int[][] cwStep = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
        for (int f = 0; f < 4; f++) {
            String facing = ObraGrid.SIDES[f];
            ObraGrid grid = new ObraGrid();
            Pos p = new Pos(0, 0, 0);
            Pos q = new Pos(cwStep[f][0], 0, cwStep[f][1]);
            grid.set(p.x(), p.y(), p.z(), "chest[facing=" + facing + "]");
            grid.set(q.x(), q.y(), q.z(), "chest[facing=" + facing + "]");
            grid.connect();

            String sp = grid.get(p.x(), p.y(), p.z());
            String sq = grid.get(q.x(), q.y(), q.z());
            assertEquals("facing=" + facing, "left", ObraGrid.properties(sp).get("type"));
            assertEquals("facing=" + facing, "right", ObraGrid.properties(sq).get("type"));
        }
    }

    @Test
    public void rotatePreservesDoubleChestPairGeometry() {
        ObraGrid grid = new ObraGrid();
        grid.set(0, 0, 0, "chest[facing=north]");
        grid.set(1, 0, 0, "chest[facing=north]");
        grid.connect();

        String s0 = ObraGrid.rotate(grid.get(0, 0, 0), 1);
        String s1 = ObraGrid.rotate(grid.get(1, 0, 0), 1);
        assertEquals("east", ObraGrid.properties(s0).get("facing"));
        assertEquals("left", ObraGrid.properties(s0).get("type"));
        assertEquals("east", ObraGrid.properties(s1).get("facing"));
        assertEquals("right", ObraGrid.properties(s1).get("type"));
    }

    @Test
    public void threeChestsInRowPairTwoAndLeaveOneSingle() {
        ObraGrid grid = new ObraGrid();
        grid.set(0, 0, 0, "chest[facing=north]");
        grid.set(1, 0, 0, "chest[facing=north]");
        grid.set(2, 0, 0, "chest[facing=north]");
        grid.connect();

        assertEquals("left", ObraGrid.properties(grid.get(0, 0, 0)).get("type"));
        assertEquals("right", ObraGrid.properties(grid.get(1, 0, 0)).get("type"));
        assertTrue(ObraGrid.properties(grid.get(2, 0, 0)).getOrDefault("type", "single").equals("single"));
    }

    @Test
    public void differentFacingsDoNotPair() {
        ObraGrid grid = new ObraGrid();
        grid.set(0, 0, 0, "chest[facing=north]");
        grid.set(1, 0, 0, "chest[facing=south]");
        grid.connect();

        assertEquals("single", ObraGrid.properties(grid.get(0, 0, 0)).getOrDefault("type", "single"));
        assertEquals("single", ObraGrid.properties(grid.get(1, 0, 0)).getOrDefault("type", "single"));
    }

    private static org.bukkit.block.Block chest(Type type, org.bukkit.block.BlockFace facing) {
        org.bukkit.block.Block block = mock(org.bukkit.block.Block.class);
        Chest data = mock(Chest.class);
        when(data.getType()).thenReturn(type);
        when(data.getFacing()).thenReturn(facing);
        when(block.getType()).thenReturn(org.bukkit.Material.CHEST);
        when(block.getBlockData()).thenReturn(data);
        return block;
    }

    @Test
    public void aHalfWithoutItsOtherHalfBecomesAWholeChest() {
        org.bukkit.block.Block left = chest(Type.LEFT, BlockFace.NORTH);
        org.bukkit.block.Block right = chest(Type.RIGHT, BlockFace.NORTH);
        when(left.getRelative(BlockFace.EAST)).thenReturn(right);
        when(right.getRelative(BlockFace.WEST)).thenReturn(left);
        assertEquals("a true pair stays", 0, ObraBuilder.mendHalfChests(List.of(left, right)));

        org.bukkit.block.Block grass = mock(org.bukkit.block.Block.class);
        when(grass.getType()).thenReturn(org.bukkit.Material.AIR);
        when(left.getRelative(BlockFace.EAST)).thenReturn(grass);
        assertEquals(1, ObraBuilder.mendHalfChests(List.of(left)));
        Chest data = (Chest) left.getBlockData();
        verify(data).setType(Type.SINGLE);
        verify(left).setBlockData(data, false);
    }
}
