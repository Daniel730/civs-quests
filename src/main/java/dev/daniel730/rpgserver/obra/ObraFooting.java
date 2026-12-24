package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Animals;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.util.function.Predicate;

/** Keeps people out of the ground that the master raises, and out of what was built where they left. */
final class ObraFooting {

    private static final int REACH = 6;
    private static final int UP = 14;
    private static final int DOWN = 4;
    private static final double HALF = 0.25;   // a little less than a player, who may lean on a wall
    private static final double TALL = 1.7;

    private ObraFooting() {
    }

    /** The place itself while somebody fits there, or the closest one where they can stand. */
    static Location free(Location at) {
        World world = at.getWorld();
        if (fits(at)) {
            return at;
        }
        Pos best = closest(new Pos(at.getBlockX(), at.getBlockY(), at.getBlockZ()),
                p -> stands(world.getBlockAt(p.x(), p.y(), p.z())));
        Location out = best == null ? world.getHighestBlockAt(at).getLocation().add(0.5, 1, 0.5)
                : new Location(world, best.x() + 0.5, best.y(), best.z() + 0.5);
        out.setYaw(at.getYaw());
        out.setPitch(at.getPitch());
        return out;
    }

    /** The cheapest place to go to; climbing out counts as much as walking away. */
    static Pos closest(Pos from, Predicate<Pos> stands) {
        Pos best = null;
        double least = Double.MAX_VALUE;
        for (int dx = -REACH; dx <= REACH; dx++) {
            for (int dz = -REACH; dz <= REACH; dz++) {
                for (int dy = -DOWN; dy <= UP; dy++) {
                    double far = Math.hypot(dx, dz) + Math.abs(dy);
                    Pos p = new Pos(from.x() + dx, from.y() + dy, from.z() + dz);
                    if (far < least && stands.test(p)) {
                        least = far;
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    /** Whoever the ground just rose into steps out of it. */
    static void lift(Block risen) {
        for (LivingEntity one : risen.getWorld().getNearbyLivingEntities(risen.getLocation().add(0.5, 0.5, 0.5), 0.49)) {
            boolean walks = one instanceof Player player ? player.getGameMode() != GameMode.SPECTATOR
                    : one instanceof Animals;
            if (walks && !one.isInsideVehicle() && !fits(one.getLocation())) {
                one.teleport(free(one.getLocation()));
            }
        }
    }

    private static boolean fits(Location at) {
        return !at.getWorld().hasCollisionsIn(new BoundingBox(at.getX() - HALF, at.getY() + 0.05, at.getZ() - HALF,
                at.getX() + HALF, at.getY() + TALL, at.getZ() + HALF));
    }

    private static boolean stands(Block feet) {
        return feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable()
                && !feet.getRelative(0, 1, 0).isLiquid() && feet.getRelative(0, -1, 0).isSolid();
    }
}
