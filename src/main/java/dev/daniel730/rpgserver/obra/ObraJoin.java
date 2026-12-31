package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Gate;
import org.bukkit.block.data.type.Wall;
import org.bukkit.util.BoundingBox;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Joins walls, fences and panes to what really stands beside them, as the game does when a player puts one down. The
 * master places blocks without waking up their neighbours, so without this every piece keeps the shape that it was
 * drawn with, whatever is next to it.
 */
final class ObraJoin {

    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};
    private static final double FROM = 7 / 16.0;
    private static final double TO = 9 / 16.0;

    private ObraJoin() {
    }

    /** What changes its shape with its neighbours. */
    static boolean joins(Material m) {
        String name = m.name();
        return name.endsWith("_WALL") || name.endsWith("_FENCE") || pane(name);
    }

    private static boolean pane(String name) {
        return name.endsWith("GLASS_PANE") || name.endsWith("_BARS");
    }

    /** Gives the pieces at and beside {@code changed} their right shape. Returns how many were wrong. */
    static int mend(Collection<Block> changed) {
        // a wall looks at the one above, so the highest goes first
        PriorityQueue<Block> queue = new PriorityQueue<>(Comparator.comparingInt(Block::getY).reversed());
        Set<Block> seen = new HashSet<>();
        for (Block b : changed) {
            add(b, queue, seen);
            add(b.getRelative(BlockFace.DOWN), queue, seen);
            for (BlockFace side : SIDES) {
                add(b.getRelative(side), queue, seen);
            }
        }
        int mended = 0;
        while (!queue.isEmpty()) {
            Block b = queue.poll();
            BlockData now = b.getBlockData();
            BlockData right = shape(b, now);
            if (!right.equals(now)) {
                b.setBlockData(right, false);
                mended++;
                add(b.getRelative(BlockFace.DOWN), queue, seen);
            }
        }
        return mended;
    }

    private static void add(Block b, Collection<Block> queue, Set<Block> seen) {
        if (b.getY() >= b.getWorld().getMinHeight() && b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4)
                && joins(b.getType()) && seen.add(b)) {
            queue.add(b);
        }
    }

    private static BlockData shape(Block b, BlockData now) {
        BlockData out = now.clone();
        if (out instanceof Wall wall) {
            Block above = b.getRelative(BlockFace.UP);
            Collection<BoundingBox> over = above.getBlockData().getCollisionShape(above.getLocation()).getBoundingBoxes();
            for (BlockFace side : SIDES) {
                wall.setHeight(side, !held(b, side) ? Wall.Height.NONE
                        : covers(over, side) ? Wall.Height.TALL : Wall.Height.LOW);
            }
            wall.setUp(post(wall, above, over));
        } else if (out instanceof MultipleFacing piece) {
            for (BlockFace side : SIDES) {
                piece.setFace(side, held(b, side));
            }
        }
        return out;
    }

    private static boolean post(Wall wall, Block above, Collection<BoundingBox> over) {
        if (above.getBlockData() instanceof Wall upper && upper.isUp()) {
            return true;
        }
        Wall.Height north = wall.getHeight(BlockFace.NORTH);
        Wall.Height south = wall.getHeight(BlockFace.SOUTH);
        Wall.Height east = wall.getHeight(BlockFace.EAST);
        Wall.Height west = wall.getHeight(BlockFace.WEST);
        Wall.Height none = Wall.Height.NONE;
        if (north == none && south == none && east == none && west == none
                || (north == none) != (south == none) || (east == none) != (west == none)) {
            return true;
        }
        if (north == Wall.Height.TALL && south == Wall.Height.TALL
                || east == Wall.Height.TALL && west == Wall.Height.TALL) {
            return false;
        }
        String name = above.getType().name();
        return name.endsWith("TORCH") || name.endsWith("_SIGN") || name.endsWith("_BANNER")
                || name.endsWith("_PRESSURE_PLATE") || name.equals("TRIPWIRE") || name.equals("CACTUS_FLOWER")
                || covered(over, FROM, FROM, TO, TO);
    }

    /** Whether the block above reaches down along this whole arm of a wall. */
    private static boolean covers(Collection<BoundingBox> over, BlockFace side) {
        return switch (side) {
            case NORTH -> covered(over, FROM, 0, TO, TO);
            case SOUTH -> covered(over, FROM, FROM, TO, 1);
            case WEST -> covered(over, 0, FROM, TO, TO);
            default -> covered(over, FROM, FROM, 1, TO);
        };
    }

    static boolean covered(Collection<BoundingBox> over, double x0, double z0, double x1, double z1) {
        double step = 1 / 16.0;
        for (double x = x0 + step / 2; x < x1; x += step) {
            for (double z = z0 + step / 2; z < z1; z += step) {
                double px = x;
                double pz = z;
                if (over.stream().noneMatch(o -> o.getMinY() <= 1e-6 && o.getMinX() <= px && o.getMaxX() >= px
                        && o.getMinZ() <= pz && o.getMaxZ() >= pz)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean held(Block b, BlockFace side) {
        Block to = b.getRelative(side);
        if (!to.getWorld().isChunkLoaded(to.getX() >> 4, to.getZ() >> 4)) {
            return false;
        }
        String name = b.getType().name();
        String other = to.getType().name();
        BlockData data = to.getBlockData();
        if (!lets(other) && data.isFaceSturdy(side.getOppositeFace(), BlockSupport.FULL)) {
            return true;
        }
        if (pane(name)) {
            return pane(other) || other.endsWith("_WALL") && data instanceof Wall;
        }
        if (data instanceof Gate gate) {
            return (gate.getFacing().getModX() == 0) == (side.getModX() != 0);
        }
        return name.endsWith("_WALL") ? data instanceof Wall || pane(other)
                : other.endsWith("_FENCE") && name.startsWith("NETHER") == other.startsWith("NETHER");
    }

    /** Full blocks that nothing joins to. */
    private static boolean lets(String name) {
        return name.endsWith("_LEAVES") || name.equals("BARRIER") || name.endsWith("PUMPKIN") || name.equals("MELON")
                || name.equals("JACK_O_LANTERN") || name.endsWith("SHULKER_BOX");
    }
}
