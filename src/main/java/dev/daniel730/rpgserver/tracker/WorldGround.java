package dev.daniel730.rpgserver.tracker;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.HashMap;
import java.util.Map;

/** The loaded part of a world. Remembers each block, so it is only good for one search. */
final class WorldGround implements TrailPath.Ground {

    private enum Kind { OPEN, FLOOR, BLOCKED }

    private final World world;
    private final Map<Long, Kind> known = new HashMap<>();

    WorldGround(World world) {
        this.world = world;
    }

    @Override
    public boolean open(int x, int y, int z) {
        return kind(x, y, z) == Kind.OPEN;
    }

    @Override
    public boolean floor(int x, int y, int z) {
        return kind(x, y, z) == Kind.FLOOR;
    }

    @Override
    public boolean loaded(int x, int z) {
        return world.isChunkLoaded(x >> 4, z >> 4);
    }

    private Kind kind(int x, int y, int z) {
        return known.computeIfAbsent(Block.getBlockKey(x, y, z), key -> read(x, y, z));
    }

    private Kind read(int x, int y, int z) {
        if (!loaded(x, z)) {
            return Kind.BLOCKED;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type == Material.LAVA || type == Material.FIRE || type == Material.SOUL_FIRE) {
            return Kind.BLOCKED;
        }
        if (block.isLiquid()) {
            return Kind.FLOOR; // swimming or by boat, over the water
        }
        if (block.isPassable() || Tag.WOODEN_DOORS.isTagged(type) || Tag.FENCE_GATES.isTagged(type)) {
            return Kind.OPEN;
        }
        // Too tall to step on.
        return Tag.FENCES.isTagged(type) || Tag.WALLS.isTagged(type) ? Kind.BLOCKED : Kind.FLOOR;
    }
}
