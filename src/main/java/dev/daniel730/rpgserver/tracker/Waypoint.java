package dev.daniel730.rpgserver.tracker;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;

/** A place somebody is being guided to. {@code y} is NaN when only the area is known. */
record Waypoint(String label, World world, double x, double y, double z, Color color, long expiresAt) {

    private static final double ARRIVED = 6;
    private static final String ARROWS = "⬆⬈➡⬊⬇⬋⬅⬉";

    boolean vague() {
        return Double.isNaN(y);
    }

    private double height(Location from) {
        return vague() ? 0 : y - from.getY();
    }

    double distance(Location from) {
        return Math.hypot(Math.hypot(x - from.getX(), z - from.getZ()), height(from));
    }

    boolean reachedFrom(Location from) {
        return distance(from) < ARRIVED;
    }

    boolean expired(long now) {
        return now >= expiresAt;
    }

    /** Which way to turn: up is straight ahead of somebody looking with this yaw. */
    String arrow(Location from, float yaw) {
        double bearing = Math.toDegrees(Math.atan2(from.getX() - x, z - from.getZ()));
        int turn = Math.floorMod(Math.round((bearing - yaw) / 45), ARROWS.length());
        return ARROWS.substring(turn, turn + 1);
    }

    String hud(Location from, float yaw) {
        long up = Math.round(height(from));
        return "§b➤ §f" + label + " §7· §e" + Math.round(distance(from)) + " m " + arrow(from, yaw)
                + (Math.abs(up) < ARRIVED ? "" : " §7(" + Math.abs(up) + (up > 0 ? " acima)" : " abaixo)"));
    }
}
