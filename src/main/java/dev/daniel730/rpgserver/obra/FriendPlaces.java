package dev.daniel730.rpgserver.obra;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/** Where an adventure happens: some place in the wild, found by its biome without loading any of it. */
final class FriendPlaces {

    /** Blocks between two places that are looked at. */
    private static final int STRIDE = 96;
    /** How much of the way is looked at before settling for what was found. */
    private static final int RING = 400;

    record Spot(int x, int z) {
    }

    interface Biomes {
        /** Name of the biome there, like "cherry_grove". */
        String at(int x, int z);
    }

    private FriendPlaces() {
    }

    /**
     * A place between {@code near} and {@code far} blocks from the middle, in one of the {@code wanted} biomes, or on
     * any land when that is empty. The closest ones come first, a ring at a time. Null when there is none.
     */
    static Spot find(int x, int z, int near, int far, Set<String> wanted, Biomes biomes, Predicate<Spot> allowed,
                     Random random) {
        for (int from = near; from < far; from += RING) {
            List<Spot> ring = ring(x, z, from, Math.min(far, from + RING));
            Collections.shuffle(ring, random);
            for (Spot spot : ring) {
                if (fits(biomes.at(spot.x, spot.z), wanted) && allowed.test(spot)) {
                    return spot;
                }
            }
        }
        return null;
    }

    static boolean fits(String biome, Set<String> wanted) {
        return wanted.isEmpty() ? !biome.contains("ocean") && !biome.contains("river") : wanted.contains(biome);
    }

    private static List<Spot> ring(int x, int z, int from, int to) {
        List<Spot> out = new ArrayList<>();
        for (int dx = -to; dx <= to; dx += STRIDE) {
            for (int dz = -to; dz <= to; dz += STRIDE) {
                double distance = Math.hypot(dx, dz);
                if (distance >= from && distance <= to) {
                    out.add(new Spot(x + dx, z + dz));
                }
            }
        }
        return out;
    }
}
