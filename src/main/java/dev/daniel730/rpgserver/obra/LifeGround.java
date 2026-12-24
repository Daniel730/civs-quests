package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

import java.util.HashMap;
import java.util.Map;

/** The loaded part of a world for one {@link LifePath}. Remembers each block, so it is only good for one search. */
final class LifeGround implements LifePath.Ground {

    private final World world;
    private final Map<Long, Double> known = new HashMap<>();

    LifeGround(World world) {
        this.world = world;
    }

    @Override
    public double height(int x, int y, int z) {
        return known.computeIfAbsent(Block.getBlockKey(x, y, z), key -> read(x, y, z));
    }

    @Override
    public double toll(int x, int y, int z) {
        Block at = world.getBlockAt(x, y, z);
        return at.getType() == Material.FARMLAND || Tag.CROPS.isTagged(at.getType()) ? 6
                : Tag.FLOWERS.isTagged(at.getType()) ? 2 : 0;
    }

    private double read(int x, int y, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) {
            return LifePath.WALL;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir() || door(type)) {
            return 0;
        }
        if (block.isLiquid() || Tag.FIRE.isTagged(type) || Tag.CAMPFIRES.isTagged(type) || Tag.CLIMBABLE.isTagged(type)
                || Tag.TRAPDOORS.isTagged(type) || Tag.PRESSURE_PLATES.isTagged(type)) {
            return LifePath.WALL;
        }
        if (!safe(type)) {
            return LifePath.WALL;
        }
        if (type.isOccluding()) {
            return 1;
        }
        double top = 0;
        for (BoundingBox box : block.getCollisionShape().getBoundingBoxes()) {
            top = Math.max(top, box.getMaxY());
        }
        return top;
    }

    /** Neither hurts nor holds nor takes away whoever goes through it. */
    static boolean safe(Material type) {
        return switch (type) {
            case COBWEB, POWDER_SNOW, SWEET_BERRY_BUSH, WITHER_ROSE, CACTUS, MAGMA_BLOCK, TRIPWIRE, NETHER_PORTAL,
                    END_PORTAL -> false;
            default -> !Tag.FIRE.isTagged(type) && !Tag.CAMPFIRES.isTagged(type);
        };
    }

    /** What people open on their way. */
    static boolean door(Material type) {
        return Tag.WOODEN_DOORS.isTagged(type) || Tag.FENCE_GATES.isTagged(type);
    }
}
