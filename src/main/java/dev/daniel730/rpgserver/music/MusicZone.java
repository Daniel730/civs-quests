package dev.daniel730.rpgserver.music;

import java.util.List;

public record MusicZone(
        String id,
        String world,
        double x,
        double y,
        double z,
        double radius,
        float volume,
        int gapSeconds,
        List<MusicTrack> tracks) {

    public MusicZone {
        tracks = tracks == null ? List.of() : List.copyOf(tracks);
        radius = Math.max(1.0, radius);
        volume = Math.max(0.05f, Math.min(4.0f, volume));
        gapSeconds = Math.max(0, gapSeconds);
    }

    public boolean contains(String worldName, double px, double py, double pz) {
        if (worldName == null || !worldName.equalsIgnoreCase(world)) {
            return false;
        }
        double dx = px - x;
        double dy = py - y;
        double dz = pz - z;
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    public double distanceSquared(double px, double py, double pz) {
        double dx = px - x;
        double dy = py - y;
        double dz = pz - z;
        return dx * dx + dy * dy + dz * dz;
    }

    public MusicZone withOrigin(String newWorld, double newX, double newY, double newZ) {
        return new MusicZone(id, newWorld, newX, newY, newZ, radius, volume, gapSeconds, tracks);
    }
}
