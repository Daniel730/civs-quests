package dev.daniel730.rpgserver.world;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** An arch never puts anyone inside the ground. */
public class PortalLandingTest {

    private interface Height {
        int at(int x, int z);
    }

    private static World world(Height top) {
        World world = mock(World.class);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(i ->
                block(world, i.getArgument(0), i.getArgument(1), i.getArgument(2), top));
        when(world.getHighestBlockYAt(anyInt(), anyInt(), any(HeightMap.class))).thenAnswer(i ->
                top.at(i.getArgument(0), i.getArgument(1)));
        return world;
    }

    private static Block block(World world, int x, int y, int z, Height top) {
        Block block = mock(Block.class);
        when(block.isPassable()).thenReturn(y > top.at(x, z));
        when(block.getRelative(any(BlockFace.class))).thenAnswer(i -> {
            BlockFace face = i.getArgument(0);
            return block(world, x + face.getModX(), y + face.getModY(), z + face.getModZ(), top);
        });
        return block;
    }

    @Test
    public void openPlaceIsKept() {
        Location target = new Location(world((x, z) -> 67), 28.5, 68, -9.5, -90, 0);
        assertSame(target, PortalService.landing(target));
    }

    @Test
    public void buriedPlaceMovesOnTopOfTheGround() {
        Location target = new Location(world((x, z) -> 76), 28.5, 68, -9.5, -90, 0);
        Location at = PortalService.landing(target);
        assertEquals(77, at.getBlockY());
        assertEquals(28, at.getBlockX());
        assertEquals(-90, at.getYaw(), 0);
    }

    @Test
    public void placeUnderATowerMovesBesideIt() {
        Location target = new Location(world((x, z) -> x < 30 ? 120 : 67), 28.5, 68, -9.5);
        Location at = PortalService.landing(target);
        assertEquals(68, at.getBlockY());
        assertEquals(30, at.getBlockX());
    }
}
