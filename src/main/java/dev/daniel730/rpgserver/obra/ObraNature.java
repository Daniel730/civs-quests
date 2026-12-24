package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.bukkit.Material;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Makes straight cuts in the ground look like a hillside again: rock and earth lean against the foot of a cliff and its
 * edge crumbles. Only bare natural ground changes, and only where the edge runs in a straight line.
 */
final class ObraNature {

    private static final int CLIFF = 3;
    private static final int LINE = 5;         // columns in a straight line that no hill has by chance
    private static final int STEP_LINE = 7;    // the same for the low steps of a terrace
    private static final int ROOM = 6;
    private static final int NEAR = 5;         // hills further from everything are as nature made them
    private static final int PASSAGE = 3;      // columns that stay free to walk before a slope
    private static final int ROOF = 3;
    private static final int CRUMBLE = 8;       // the edge loses no more than this
    private static final double MAX_PILE = 3.0; // gentle talus only; never build tall artificial mounds

    /** What is at a place in the world. */
    interface Blocks {
        Material at(int x, int y, int z);
    }

    private ObraNature() {
    }

    /** Smooth noise between 0 and 1, always the same for the same column. */
    static double noise(int x, int z, int scale, int salt) {
        int gx = Math.floorDiv(x, scale);
        int gz = Math.floorDiv(z, scale);
        double u = smooth((double) Math.floorMod(x, scale) / scale);
        double v = smooth((double) Math.floorMod(z, scale) / scale);
        double a = grain(gx, gz, salt) * (1 - u) + grain(gx + 1, gz, salt) * u;
        double b = grain(gx, gz + 1, salt) * (1 - u) + grain(gx + 1, gz + 1, salt) * u;
        return a * (1 - v) + b * v;
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    private static double grain(int x, int z, int salt) {
        int h = x * 374761393 + z * 668265263 + salt * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        return ((h ^ (h >>> 16)) & 0xffff) / 65535.0;
    }

    /**
     * New heights by column, close to whatever somebody built or marked as taken in {@code land}. {@code built}: columns
     * that have more than natural ground; {@code fixed}: others that stay as they are, such as roads.
     */
    static Map<Long, Integer> heights(ObraTerrain land, Set<Long> built, Set<Long> fixed, int cx, int cz, int radius) {
        int n = land.size;
        boolean[] bare = new boolean[n * n];
        for (int i = 0; i < n * n; i++) {
            int x = land.x0 + i / n;
            int z = land.z0 + i % n;
            long column = ObraTerraform.columnKey(x, z);
            bare[i] = !built.contains(column) && !fixed.contains(column) && !land.water(x, z) && !land.road(x, z)
                    && Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= radius
                    && land.takenIn(Math.max(land.x0, x - NEAR), Math.max(land.z0, z - NEAR),
                            Math.min(land.x0 + n - 1, x + NEAR), Math.min(land.z0 + n - 1, z + NEAR)) > 0;
        }
        Map<Long, Integer> up = new LinkedHashMap<>();
        Map<Long, Integer> down = new LinkedHashMap<>();
        for (int side = 0; side < 4; side++) {
            int[] out = ObraGrid.STEP[side];
            for (int line = 0; line < n; line++) {
                int from = 0;
                for (int k = 0; k <= n; k++) {
                    int drop = k == n ? 0 : drop(land, bare, out, line, k);
                    boolean on = drop >= 1;
                    boolean before = k > from;
                    if (on && before && drop >= CLIFF != drop(land, bare, out, line, k - 1) >= CLIFF) {
                        wear(land, bare, out, line, from, k, built, up, down);
                        from = k;
                    } else if (!on) {
                        if (before) {
                            wear(land, bare, out, line, from, k, built, up, down);
                        }
                        from = k + 1;
                    }
                }
            }
        }
        Map<Long, Integer> all = new LinkedHashMap<>(down);
        all.putAll(up);
        return all;
    }

    private static int x(ObraTerrain land, int[] out, int line, int k) {
        return land.x0 + (out[0] != 0 ? line : k);
    }

    private static int z(ObraTerrain land, int[] out, int line, int k) {
        return land.z0 + (out[0] != 0 ? k : line);
    }

    private static boolean bare(ObraTerrain land, boolean[] bare, int x, int z) {
        return land.inside(x, z) && bare[(x - land.x0) * land.size + z - land.z0];
    }

    /** How far the ground falls from this column to the next one outwards, or to the building there. */
    private static int drop(ObraTerrain land, boolean[] bare, int[] out, int line, int k) {
        int x = x(land, out, line, k);
        int z = z(land, out, line, k);
        return bare(land, bare, x, z) && land.inside(x + out[0], z + out[1])
                ? land.surface(x, z) - land.surface(x + out[0], z + out[1]) : 0;
    }

    /** Bare columns that one can walk from here on in one direction. */
    private static int room(ObraTerrain land, boolean[] bare, int x, int z, int dx, int dz) {
        int y = land.surface(x, z);
        int room = 0;
        while (room < ROOM && bare(land, bare, x + dx * room, z + dz * room)
                && Math.abs(land.surface(x + dx * room, z + dz * room) - y) <= 1) {
            y = land.surface(x + dx * room, z + dz * room);
            room++;
        }
        return room;
    }

    private static boolean alone(Set<Long> built, int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (built.contains(ObraTerraform.columnKey(x + dx, z + dz))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Bare columns behind the edge of a cliff, up to where the hill falls away on the other side. */
    private static int behind(ObraTerrain land, boolean[] bare, int x, int z, int dx, int dz) {
        int y = land.surface(x, z);
        int room = 0;
        while (room < ROOM && bare(land, bare, x + dx * room, z + dz * room)
                && land.surface(x + dx * room, z + dz * room) >= y - 1) {
            room++;
        }
        return room;
    }

    private static void wear(ObraTerrain land, boolean[] bare, int[] out, int line, int from, int to,
                             Set<Long> built, Map<Long, Integer> up, Map<Long, Integer> down) {
        boolean cliff = drop(land, bare, out, line, from) >= CLIFF;
        if (to - from < (cliff ? LINE : STEP_LINE)) {
            return;
        }
        for (int k = from; k < to; k++) {
            int x = x(land, out, line, k);
            int z = z(land, out, line, k);
            int drop = drop(land, bare, out, line, k);
            int foot = land.surface(x + out[0], z + out[1]);
            int low = room(land, bare, x + out[0], z + out[1], out[0], out[1]);
            double pile = Math.min(MAX_PILE, drop * 0.5 * (0.6 * noise(x, z, 4, 1) + 0.4 * noise(x, z, 2, 2)));
            for (int far = 0; low - far > PASSAGE && Math.round(pile) > 0; far++) {
                int px = x + out[0] * (far + 1);
                int pz = z + out[1] * (far + 1);
                if (alone(built, px, pz)) {
                    up.merge(ObraTerraform.columnKey(px, pz), foot + (int) Math.min(drop, Math.round(pile)), Math::max);
                }
                pile *= 0.3 + 0.5 * noise(px, pz, 3, 3);
            }
            int high = behind(land, bare, x, z, -out[0], -out[1]);
            double gone = cliff ? Math.min(CRUMBLE, drop * (0.1 + 0.75 * noise(x, z, 3, 4)))
                    : drop * (0.9 * noise(x, z, 3, 4) - 0.15);
            for (int far = 0; high - far > PASSAGE - 1 && Math.round(gone) > 0; far++) {
                int px = x - out[0] * far;
                int pz = z - out[1] * far;
                down.merge(ObraTerraform.columnKey(px, pz), land.surface(px, pz) - (int) Math.round(gone), Math::min);
                gone *= 0.45 + 0.4 * noise(px, pz, 3, 8);
            }
        }
    }

    /** The blocks that change for these heights, made of what the ground around each column is made of. */
    static ObraModel model(ObraTerrain land, Map<Long, Integer> heights, Blocks world) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        heights.forEach((column, to) -> {
            int x = ObraTerraform.columnX(column);
            int z = ObraTerraform.columnZ(column);
            int now = land.surface(x, z);
            Material top = world.at(x, now, z);
            Material over = world.at(x, now + 1, z);
            if (!air(over) && !soft(over)) {
                return; // a tree
            }
            if (to < now) {
                int low = lowest(world, x, to, now, z);
                for (int y = low + 1; y <= now + 1 && low < now; y++) {
                    blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                }
                if (low < now && top == Material.GRASS_BLOCK && world.at(x, low, z) == Material.DIRT) {
                    blocks.put(new Pos(x, low, z), "grass_block");
                }
                return;
            }
            for (int y = now + 2; y <= to + 1; y++) {
                if (!air(world.at(x, y, z)) && !soft(world.at(x, y, z))) {
                    return;
                }
            }
            if (!plain(top)) {
                return;
            }
            if (top == Material.GRASS_BLOCK) {
                blocks.put(new Pos(x, now, z), "dirt");
            }
            for (int y = now + 1; y <= to; y++) {
                blocks.put(new Pos(x, y, z), y == to && top == Material.GRASS_BLOCK ? "grass_block"
                        : rock(beside(world, x, y, z), x, y, z));
            }
        });
        return ObraGrid.model(List.of(blocks));
    }

    /** Down to where the column may be cut: no thin roof stays over a hollow. {@code now} when it may not at all. */
    private static int lowest(Blocks world, int x, int to, int now, int z) {
        int thick = 0;
        for (int y = now; y > to - ROOF - ObraTerraform.MAX_SPREAD; y--) {
            Material m = world.at(x, y, z);
            if (air(m)) {
                while (air(world.at(x, y, z)) && y > to - ROOF - ObraTerraform.MAX_SPREAD) {
                    y--;
                }
                return plain(world.at(x, y, z)) ? y : now;
            }
            if (!plain(m) && !m.name().endsWith("_ORE")) {
                return now;
            }
            thick += y <= to ? 1 : 0;
            if (thick >= ROOF) {
                return to;
            }
        }
        return to;
    }

    /** The ground that the pile leans on. */
    private static Material beside(Blocks world, int x, int y, int z) {
        for (int far = 1; far <= 3; far++) {
            for (int[] step : ObraGrid.STEP) {
                Material m = world.at(x + step[0] * far, y, z + step[1] * far);
                if (plain(m)) {
                    return m;
                }
            }
        }
        return Material.DIRT;
    }

    private static String rock(Material m, int x, int y, int z) {
        double grain = grain(x * 7 + y, z, 5);
        if (m == Material.GRASS_BLOCK || m == Material.DIRT) {
            return grain < 0.15 ? "coarse_dirt" : "dirt";
        }
        return m == Material.STONE && grain < 0.15 ? "andesite"
                : m.getKey().getKey();
    }

    private static boolean plain(Material m) {
        return switch (m) {
            case GRASS_BLOCK, DIRT, COARSE_DIRT, ROOTED_DIRT, PODZOL, STONE, ANDESITE, DIORITE, GRANITE, TUFF, GRAVEL,
                 DEEPSLATE, COBBLESTONE, MOSSY_COBBLESTONE -> true;
            default -> false;
        };
    }

    private static boolean air(Material m) {
        return m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR;
    }

    private static boolean soft(Material m) {
        return switch (m) {
            case SHORT_GRASS, TALL_GRASS, FERN, LARGE_FERN, BUSH, FIREFLY_BUSH, DEAD_BUSH, LEAF_LITTER, WILDFLOWERS,
                 PINK_PETALS, DANDELION, POPPY, BLUE_ORCHID, ALLIUM, AZURE_BLUET, RED_TULIP, ORANGE_TULIP, WHITE_TULIP,
                 PINK_TULIP, OXEYE_DAISY, CORNFLOWER, LILY_OF_THE_VALLEY, SUNFLOWER, LILAC, ROSE_BUSH, PEONY -> true;
            default -> false;
        };
    }
}
