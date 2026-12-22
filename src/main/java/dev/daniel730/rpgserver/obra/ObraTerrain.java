package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Ground of a square around a town: height, water, and columns somebody already built on. */
final class ObraTerrain {

    /** Civs hangs its rings of light 80 blocks over the middle of the town, never lower than this. */
    private static final int SKY = 144;

    final int x0;
    final int z0;
    final int size;
    private final int[] surface;   // highest ground or water block
    private final int[] floor;     // highest ground block, under the water
    private final boolean[] taken;
    private final boolean[] road;
    private final boolean[] overhead;
    private int[] takenSum;

    ObraTerrain(int x0, int z0, int size) {
        this.x0 = x0;
        this.z0 = z0;
        this.size = size;
        this.surface = new int[size * size];
        this.floor = new int[size * size];
        this.taken = new boolean[size * size];
        this.road = new boolean[size * size];
        this.overhead = new boolean[size * size];
    }

    /** Reads the world without blocking the server and hands the result over on the main thread. */
    static void scan(RpgServerPlugin plugin, World world, int centerX, int centerZ, int radius,
                     Consumer<ObraTerrain> then) {
        scan(plugin, world, centerX, centerZ, radius, null, then);
    }

    /**
     * Reads the world asynchronously. When {@code referenceY} is provided, columns inside mountains,
     * caves or ravines pick the walkable floor closest to {@code referenceY} (or natural rock wall at
     * {@code referenceY}) instead of jumping up to the mountaintop.
     */
    static void scan(RpgServerPlugin plugin, World world, int centerX, int centerZ, int radius,
                     Integer referenceY, Consumer<ObraTerrain> then) {
        ObraTerrain t = new ObraTerrain(centerX - radius, centerZ - radius, radius * 2 + 1);
        List<CompletableFuture<ChunkSnapshot>> parts = new ArrayList<>();
        for (int cx = t.x0 >> 4; cx <= t.x0 + t.size - 1 >> 4; cx++) {
            for (int cz = t.z0 >> 4; cz <= t.z0 + t.size - 1 >> 4; cz++) {
                parts.add(world.getChunkAtAsync(cx, cz, true).thenApply(Chunk::getChunkSnapshot));
            }
        }
        int bottom = world.getMinHeight();
        Material ring = plugin.getCivsHook().townRing();
        CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new))
                .thenRunAsync(() -> parts.forEach(p -> t.read(p.join(), bottom, ring, referenceY)))
                .whenComplete((ok, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        plugin.getLogger().warning("Terreno não pôde ser lido: " + error.getMessage());
                    }
                    then.accept(error == null ? t : null);
                }));
    }

    private void read(ChunkSnapshot chunk, int bottom, Material ring, Integer refY) {
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                int x = chunk.getX() * 16 + i;
                int z = chunk.getZ() * 16 + j;
                if (!inside(x, z)) {
                    continue;
                }
                int highest = chunk.getHighestBlockYAt(i, j);
                if (refY != null && refY < highest - 2) {
                    int found = findUndergroundFloor(chunk, i, j, bottom, highest, refY);
                    if (found > bottom) {
                        Material floorMat = chunk.getBlockType(i, found, j);
                        boolean built = !ObraItems.natural(floorMat);
                        set(x, z, found, found, built);
                        setOverhead(x, z, found + 3 <= highest);
                        setRoad(x, z, !built && isRoadBlock(floorMat));
                        continue;
                    }
                    int wallTop = Math.min(highest, refY + 6);
                    int wallBottom = Math.max(bottom + 1, refY - 1);
                    if (allNatural(chunk, i, j, wallBottom, wallTop)) {
                        set(x, z, refY, wallTop, false);
                        setOverhead(x, z, true);
                        setRoad(x, z, false);
                        continue;
                    }
                }
                int y = highest;
                boolean built = false;
                int water = Integer.MIN_VALUE;
                while (y > bottom) {
                    Material m = chunk.getBlockType(i, y, j);
                    if (m == Material.WATER || m == Material.KELP_PLANT || m == Material.KELP
                            || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS || Tag.ICE.isTagged(m)) {
                        water = Math.max(water, y);
                    } else if (m == ring && y >= SKY && chunk.getBlockType(i, y - 1, j).isAir()) {
                        y--; // nobody builds up there, and nothing here reaches it
                        continue;
                    } else if (!ObraItems.natural(m)) {
                        built = true;
                        if (m.isOccluding()) {
                            break;
                        }
                    } else if (ground(m)) {
                        break;
                    }
                    y--;
                }
                set(x, z, y, Math.max(y, water), built);
                setRoad(x, z, !built && y > bottom && isRoadBlock(chunk.getBlockType(i, y, j)));
            }
        }
    }

    private static int findUndergroundFloor(ChunkSnapshot chunk, int i, int j, int bottom, int highest, int refY) {
        for (int d = 0; d <= 12; d++) {
            int[] ys = d == 0 ? new int[]{refY} : new int[]{refY - d, refY + d};
            for (int cy : ys) {
                if (cy <= bottom || cy + 2 > highest) {
                    continue;
                }
                Material base = chunk.getBlockType(i, cy, j);
                if (!ground(base) && !(!ObraItems.natural(base) && base.isOccluding())) {
                    continue;
                }
                if (walkableAir(chunk.getBlockType(i, cy + 1, j))
                        && walkableAir(chunk.getBlockType(i, cy + 2, j))) {
                    return cy;
                }
            }
        }
        return bottom;
    }

    private static boolean allNatural(ChunkSnapshot chunk, int i, int j, int fromY, int toY) {
        if (toY < fromY) {
            return false;
        }
        for (int y = fromY; y <= toY; y++) {
            if (!ObraItems.natural(chunk.getBlockType(i, y, j))) {
                return false;
            }
        }
        return true;
    }

    private static boolean walkableAir(Material m) {
        return m.isAir() || m == Material.SHORT_GRASS || m == Material.TALL_GRASS || m == Material.FERN
                || m == Material.TORCH || m == Material.WALL_TORCH || m == Material.LANTERN
                || m == Material.SOUL_LANTERN || m == Material.SNOW
                || Tag.FLOWERS.isTagged(m) || Tag.REPLACEABLE.isTagged(m);
    }

    private static boolean isRoadBlock(Material m) {
        return m == Material.DIRT_PATH || m == Material.COARSE_DIRT || m == Material.GRAVEL;
    }

    private static boolean ground(Material m) {
        return m.isOccluding() && !Tag.LOGS.isTagged(m) && !Tag.LEAVES.isTagged(m)
                && m != Material.PUMPKIN && m != Material.MELON && m != Material.BEE_NEST
                || m == Material.DIRT_PATH || m == Material.MUD;
    }

    void set(int x, int z, int floorY, int surfaceY, boolean built) {
        floor[at(x, z)] = floorY;
        surface[at(x, z)] = surfaceY;
        taken[at(x, z)] = built;
    }

    boolean inside(int x, int z) {
        return x >= x0 && z >= z0 && x < x0 + size && z < z0 + size;
    }

    private int at(int x, int z) {
        return (x - x0) * size + z - z0;
    }

    int surface(int x, int z) {
        return surface[at(clamp(x, x0), clamp(z, z0))];
    }

    int floor(int x, int z) {
        return floor[at(clamp(x, x0), clamp(z, z0))];
    }

    private int clamp(int v, int from) {
        return Math.max(from, Math.min(from + size - 1, v));
    }

    boolean water(int x, int z) {
        return surface(x, z) > floor(x, z);
    }

    void setRoad(int x, int z, boolean isRoad) {
        if (inside(x, z)) {
            road[at(x, z)] = isRoad;
        }
    }

    boolean road(int x, int z) {
        return inside(x, z) && road[at(x, z)];
    }

    void setOverhead(int x, int z, boolean hasOverhead) {
        if (inside(x, z)) {
            overhead[at(x, z)] = hasOverhead;
        }
    }

    boolean overhead(int x, int z) {
        return inside(x, z) && overhead[at(x, z)];
    }

    void setGround(int x, int z, int y) {
        if (inside(x, z)) {
            int idx = at(x, z);
            floor[idx] = y;
            surface[idx] = y;
            taken[idx] = false;
            takenSum = null;
        }
    }

    boolean taken(int x, int z) {
        return !inside(x, z) || taken[at(x, z)];
    }

    /** Marks a rectangle as occupied (another building, a Civs region). */
    void take(int minX, int minZ, int maxX, int maxZ) {
        for (int x = Math.max(minX, x0); x <= Math.min(maxX, x0 + size - 1); x++) {
            for (int z = Math.max(minZ, z0); z <= Math.min(maxZ, z0 + size - 1); z++) {
                taken[at(x, z)] = true;
            }
        }
        takenSum = null;
    }

    /** Level ground, free to build on: the building that stood there is coming down. */
    void level(ObraShape.Rect r, int y) {
        for (int x = Math.max(r.minX(), x0); x <= Math.min(r.maxX(), x0 + size - 1); x++) {
            for (int z = Math.max(r.minZ(), z0); z <= Math.min(r.maxZ(), z0 + size - 1); z++) {
                set(x, z, y, y, false);
            }
        }
        takenSum = null;
    }

    /** Occupied columns in the rectangle; whatever lies outside the map counts as occupied. */
    int takenIn(int minX, int minZ, int maxX, int maxZ) {
        if (!inside(minX, minZ) || !inside(maxX, maxZ)) {
            return Integer.MAX_VALUE;
        }
        if (takenSum == null) {
            takenSum = new int[(size + 1) * (size + 1)];
            for (int i = 0; i < size; i++) {
                for (int j = 0; j < size; j++) {
                    takenSum[(i + 1) * (size + 1) + j + 1] = (taken[i * size + j] ? 1 : 0)
                            + takenSum[i * (size + 1) + j + 1] + takenSum[(i + 1) * (size + 1) + j]
                            - takenSum[i * (size + 1) + j];
                }
            }
        }
        int a = minX - x0;
        int b = minZ - z0;
        int c = maxX - x0 + 1;
        int d = maxZ - z0 + 1;
        return takenSum[c * (size + 1) + d] - takenSum[a * (size + 1) + d] - takenSum[c * (size + 1) + b]
                + takenSum[a * (size + 1) + b];
    }

    /** How a rectangle would receive a building. {@code level} is the ground height it should stand on. */
    record Fit(int level, int spread, int water, int taken) {
    }

    Fit fit(int minX, int minZ, int maxX, int maxZ) {
        int step = Math.max(1, Math.min(maxX - minX, maxZ - minZ) / 8);
        List<Integer> heights = new ArrayList<>();
        int wet = 0;
        for (int x = minX; x <= maxX; x += step) {
            for (int z = minZ; z <= maxZ; z += step) {
                heights.add(surface(x, z));
                wet += water(x, z) ? 1 : 0;
            }
        }
        int[] sorted = heights.stream().mapToInt(Integer::intValue).toArray();
        Arrays.sort(sorted);
        int n = sorted.length;
        // a few odd columns (a hole, a boulder) do not make the place uneven
        return new Fit(sorted[n / 2], sorted[n - 1 - n / 20] - sorted[n / 20], wet * 100 / n,
                takenIn(minX, minZ, maxX, maxZ));
    }
}
