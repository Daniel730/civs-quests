package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.block.structure.StructureRotation;

/** A building going from one place to another: the block that marks it before and after, and clockwise turns. */
record ObraTurn(Pos from, Pos to, int turns) {

    static ObraTurn of(CivsJobs.Place from, CivsJobs.Place to) {
        return new ObraTurn(new Pos(from.x(), from.y(), from.z()), new Pos(to.x(), to.y(), to.z()),
                Math.floorMod(to.turns() - from.turns(), 4));
    }

    Pos map(Pos p) {
        int[] d = ObraShape.turn(p.x() - from.x(), p.z() - from.z(), turns);
        return new Pos(to.x() + d[0], to.y() + p.y() - from.y(), to.z() + d[1]);
    }

    /** Same for any point, with the way it looks. */
    Location map(Location at) {
        double x = at.getX() - from.x() - 0.5;
        double z = at.getZ() - from.z() - 0.5;
        for (int i = turns; i > 0; i--) {
            double old = x;
            x = -z;
            z = old;
        }
        return new Location(at.getWorld(), to.x() + 0.5 + x, at.getY() + to.y() - from.y(), to.z() + 0.5 + z,
                at.getYaw() + 90 * turns, at.getPitch());
    }

    /** Same for the corner of a block. */
    Location block(Location at) {
        Pos p = map(new Pos(at.getBlockX(), at.getBlockY(), at.getBlockZ()));
        return new Location(at.getWorld(), p.x(), p.y(), p.z());
    }

    BlockFace map(BlockFace face) {
        BlockFace out = face;
        for (int i = turns; i > 0; i--) {
            out = switch (out) {
                case NORTH -> BlockFace.EAST;
                case EAST -> BlockFace.SOUTH;
                case SOUTH -> BlockFace.WEST;
                case WEST -> BlockFace.NORTH;
                default -> out;
            };
        }
        return out;
    }

    StructureRotation rotation() {
        return switch (turns) {
            case 1 -> StructureRotation.CLOCKWISE_90;
            case 2 -> StructureRotation.CLOCKWISE_180;
            case 3 -> StructureRotation.COUNTERCLOCKWISE_90;
            default -> StructureRotation.NONE;
        };
    }
}
