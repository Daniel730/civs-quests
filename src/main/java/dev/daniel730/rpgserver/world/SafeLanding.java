package dev.daniel730.rpgserver.world;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.concurrent.CompletableFuture;
import java.util.function.IntPredicate;

/** Finds where a player can stand near a point, without holding the server while the chunk loads. */
public final class SafeLanding {

    /** How far above the point a floor is looked for before going to the surface. */
    static final int REACH = 12;

    private SafeLanding() {
    }

    /** Completes on the main thread, once the chunk is there. */
    public static CompletableFuture<Location> near(Location point) {
        World world = point.getWorld();
        int x = point.getBlockX();
        int z = point.getBlockZ();
        return world.getChunkAtAsync(point).thenApply(chunk -> {
            int y = floor(point.getBlockY(), world.getMaxHeight() - 2,
                    at -> free(world.getBlockAt(x, at, z)), at -> world.getBlockAt(x, at, z).isCollidable());
            return new Location(world, x + 0.5, y >= world.getMinHeight() ? y : world.getHighestBlockYAt(x, z) + 1,
                    z + 0.5, point.getYaw(), point.getPitch());
        });
    }

    /** Lowest height from {@code from} up with room for a player and something to stand on, or MIN_VALUE. */
    static int floor(int from, int max, IntPredicate free, IntPredicate holds) {
        for (int y = from; y <= Math.min(from + REACH, max); y++) {
            if (free.test(y) && free.test(y + 1) && holds.test(y - 1)) {
                return y;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static boolean free(Block block) {
        return block.isPassable() && !block.isLiquid();
    }
}
