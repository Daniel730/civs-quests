package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

/** Ground of a square around a town: height, water, and columns somebody already built on. */
final class ObraTerrain {

    /** Civs hangs its rings of light 80 blocks over the middle of the town, never lower than this. */
    private static final int SKY = 144;
    private static final int ROOF = 3;         // blocks of rock overhead that make a mountain, not a roof
    private static final int CAVE_REACH = 12;  // how far up or down a cave floor may be
    private static final int CLEARANCE = 24;   // houses this close over a cave keep the ground under them
    private static final int RAIL = 3;         // blocks of a fence, one on the other
    static final int THICK = 8;                // ground this deep holds anything
    private static final int DECK = 64;        // columns of a floor in the air that count as an upper floor of the town
    private static final int HEADROOM = 4;
    private static final int THIN = 3;         // ground no thicker than this, with a gap under it, is somebody's floor
    private static final int WALL = 6;         // solid rock stands this much higher than the cave floor

    final int x0;
    final int z0;
    final int size;
    private final int[] surface;   // highest ground or water block
    private final int[] floor;     // highest ground block, under the water
    private final int[] baseline;  // ground height before Master Builder alterations (MIN_VALUE = unset)
    private final boolean[] taken;
    private final boolean[] road;
    private final boolean[] paved;  // a floor in the open, such as a road made by hand
    private final boolean[] rail;   // taken, but only by a railing that a road may open
    private final boolean[] overhead;
    private final boolean[] playerEdited; // columns edited/sculpted by players
    private final byte[] crust;     // blocks of ground from the floor down to the first gap, up to THICK
    /** Buildings may go on an upper floor, over what stands under it. */
    private boolean tiered;
    /** Every block of stairs over the ground, whoever put it there. */
    private final Set<ObraGrid.Pos> stairs = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** What is under a thin floor, by column. */
    private final Map<Long, Below> below = new HashMap<>();
    /** What is under a gap as high as a house, by column. */
    private final Map<Long, Below> halls = new HashMap<>();
    /** Heights from which columns are read once {@link #lowerDecks} left out the floor over them. */
    private final Map<Long, Integer> lids = new HashMap<>();
    private int[] takenSum;
    private final List<ObraShape.Rect> held = new ArrayList<>();

    ObraTerrain(int x0, int z0, int size) {
        this.x0 = x0;
        this.z0 = z0;
        this.size = size;
        this.surface = new int[size * size];
        this.floor = new int[size * size];
        this.baseline = new int[size * size];
        Arrays.fill(this.baseline, Integer.MIN_VALUE);
        this.taken = new boolean[size * size];
        this.road = new boolean[size * size];
        this.paved = new boolean[size * size];
        this.rail = new boolean[size * size];
        this.overhead = new boolean[size * size];
        this.playerEdited = new boolean[size * size];
        this.crust = new byte[size * size];
        Arrays.fill(crust, (byte) THICK);
    }

    /** Reads the world without blocking the server and hands the result over on the main thread. */
    static void scan(RpgServerPlugin plugin, World world, int centerX, int centerZ, int radius,
                     Consumer<ObraTerrain> then) {
        scan(plugin, world, centerX, centerZ, radius, null, then);
    }

    /**
     * Reads the world asynchronously. {@code referenceY} is for somebody inside a mountain (see
     * {@link #reference}): columns under thick rock give the cave floor closest to it, or the rock itself,
     * instead of the mountaintop. Every other column is read from the sky.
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
        Set<Long> steps = plugin.getObraService() == null ? Set.of() : plugin.getObraService().builder().steps();
        CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new))
                .thenRunAsync(() -> parts.forEach(p -> t.read(p.join(), bottom, ring, referenceY, steps)))
                .whenComplete((ok, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        plugin.getLogger().warning("Terreno não pôde ser lido: " + error.getMessage());
                    }
                    then.accept(error == null ? t : null);
                }));
    }

    /** {@code steps}: stairs of the master's roads, which are part of the ground. */
    private void read(ChunkSnapshot chunk, int bottom, Material ring, Integer refY, Set<Long> steps) {
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                int x = chunk.getX() * 16 + i;
                int z = chunk.getZ() * 16 + j;
                if (!inside(x, z)) {
                    continue;
                }
                int highest = chunk.getHighestBlockYAt(i, j);
                int column = i;
                int row = j;
                if (refY != null) {
                    Cave cave = cave(h -> kind(chunk.getBlockType(column, h, row)), bottom, highest, refY);
                    if (cave != null) {
                        set(x, z, cave.floor(), cave.surface(), cave.built());
                        setOverhead(x, z, true);
                        setRoad(x, z, !cave.built() && cave.floor() == cave.surface()
                                && isRoadBlock(chunk.getBlockType(i, cave.floor(), j)));
                        continue;
                    }
                }
                Seen seen = look(h -> {
                    Material m = chunk.getBlockType(column, h, row);
                    return ObraPather.flight(m) && steps.contains(ObraBuilder.key(x, h, z)) ? Material.AIR : m;
                }, bottom, highest, ring);
                set(x, z, seen.floor, seen.surface, seen.built);
                setCrust(x, z, crust(h -> h > bottom && chunk.getBlockType(column, h, row).isSolid(), seen.floor));
                paved[at(x, z)] = seen.paved;
                setRail(x, z, seen.rail);
                int gap = seen.floor - crust[at(x, z)];
                if (!seen.built && crust[at(x, z)] <= THIN && gap - HEADROOM > bottom
                        && IntStream.range(0, HEADROOM).noneMatch(h -> chunk.getBlockType(column, gap - h, row).isSolid())) {
                    Seen lower = look(h -> {
                        Material m = chunk.getBlockType(column, h, row);
                        return ObraPather.flight(m) && steps.contains(ObraBuilder.key(x, h, z)) ? Material.AIR : m;
                    }, bottom, gap, ring);
                    below.put(ObraTerraform.columnKey(x, z), new Below(lower, !lower.built && lower.floor > bottom
                            && isRoadBlock(chunk.getBlockType(i, lower.floor, j)), gap));
                }
                Integer hall = hall(h -> chunk.getBlockType(column, h, row).isSolid(), bottom, highest);
                if (hall != null) {
                    Seen lower = look(h -> {
                        Material m = chunk.getBlockType(column, h, row);
                        return ObraPather.flight(m) && steps.contains(ObraBuilder.key(x, h, z)) ? Material.AIR : m;
                    }, bottom, hall, ring);
                    halls.put(ObraTerraform.columnKey(x, z), new Below(lower, !lower.built && lower.floor > bottom
                            && isRoadBlock(chunk.getBlockType(i, lower.floor, j)), hall));
                }
                setRoad(x, z, !seen.built && seen.floor > bottom && isRoadBlock(chunk.getBlockType(i, seen.floor, j)));
                Below lower = below.get(ObraTerraform.columnKey(x, z));
                for (int y = lower == null ? seen.floor : lower.seen.floor; y <= highest; y++) {
                    if (Tag.STAIRS.isTagged(chunk.getBlockType(i, y, j))) {
                        stairs.add(new ObraGrid.Pos(x, y, z));
                    }
                }
            }
        }
    }

    /**
     * A column seen from the sky. {@code paved}: all that is built there is the ground itself; {@code rail}: only a
     * fence with its lamp.
     */
    record Seen(int floor, int surface, boolean built, boolean paved, boolean rail) {
    }

    static Seen look(IntFunction<Material> column, int bottom, int highest, Material ring) {
        int y = highest;
        boolean built = false;
        int rails = 0;
        int water = Integer.MIN_VALUE;
        while (y > bottom) {
            Material m = column.apply(y);
            if (m == Material.WATER || m == Material.KELP_PLANT || m == Material.KELP
                    || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS || Tag.ICE.isTagged(m)) {
                water = Math.max(water, y);
            } else if (m == ring && y >= SKY && column.apply(y - 1).isAir()) {
                y--; // nobody builds up there, and nothing here reaches it
                continue;
            } else if (!built && water == Integer.MIN_VALUE && ObraItems.light(m) && ground(column.apply(y - 1))) {
                break; // one light in the grass does not keep a whole square from being built on
            } else if (!ObraItems.natural(m)) {
                if (!built && water == Integer.MIN_VALUE && floor(m) && column.apply(y - 1).isOccluding()) {
                    return new Seen(y, y, true, true, false);
                }
                built = true;
                rails += rail(m) ? 1 : RAIL + 1;
                if (m.isOccluding()) {
                    break;
                }
            } else if (ground(m)) {
                break;
            }
            y--;
        }
        return new Seen(y, Math.max(y, water), built, false, rails > 0 && rails <= RAIL && water == Integer.MIN_VALUE);
    }

    static boolean rail(Material m) {
        String name = m.name();
        return name.endsWith("_FENCE") || name.endsWith("_FENCE_GATE") || name.endsWith("TORCH")
                || name.endsWith("LANTERN") && m != Material.SEA_LANTERN;
    }

    /** People walk over it. */
    private static boolean floor(Material m) {
        String name = m.name();
        return m.isOccluding() || m == Material.GLOWSTONE || m == Material.SEA_LANTERN || name.endsWith("_SLAB")
                || name.endsWith("_STAIRS") || name.endsWith("_CARPET");
    }

    /** What a block means to somebody looking for room inside a mountain. */
    enum Kind { OPEN, ROCK, PLANT, BUILT }

    /** A column seen from inside the mountain: where one stands, or the rock to dig into. */
    record Cave(int floor, int surface, boolean built) {
    }

    private static Kind kind(Material m) {
        if (walkableAir(m)) {
            return Kind.OPEN;
        }
        if (!ObraItems.natural(m)) {
            return Kind.BUILT;
        }
        return ground(m) ? Kind.ROCK : Kind.PLANT;
    }

    /**
     * Reads the column at the height of {@code refY}, or returns null when it is open to the sky there. Only a
     * thick natural roof makes a cave: trees, houses and the Civs ring of light do not.
     */
    static Cave cave(IntFunction<Kind> column, int bottom, int highest, int refY) {
        if (!thickRock(column, refY + 3, highest)) {
            return null;
        }
        for (int d = 0; d <= CAVE_REACH; d++) {
            for (int y : d == 0 ? new int[]{refY} : new int[]{refY - d, refY + d}) {
                if (y <= bottom || column.apply(y) != Kind.ROCK && column.apply(y) != Kind.BUILT
                        || column.apply(y + 1) != Kind.OPEN || column.apply(y + 2) != Kind.OPEN) {
                    continue;
                }
                if (!thickRock(column, y + 3, highest)) {
                    return null;
                }
                return new Cave(y, y, builtOver(column, y, highest));
            }
        }
        return new Cave(refY, Math.min(highest, refY + WALL),
                builtOver(column, Math.max(bottom + 1, refY - 1), highest));
    }

    /** Somebody lives in the cave, or right over it, and does not want to be dug out. */
    private static boolean builtOver(IntFunction<Kind> column, int from, int highest) {
        for (int y = from; y <= Math.min(highest, from + CLEARANCE); y++) {
            if (column.apply(y) == Kind.BUILT) {
                return true;
            }
        }
        return false;
    }

    private static boolean thickRock(IntFunction<Kind> column, int from, int highest) {
        int rock = 0;
        for (int y = from; y <= highest && rock < ROOF; y++) {
            rock += column.apply(y) == Kind.ROCK ? 1 : 0;
        }
        return rock >= ROOF;
    }

    /**
     * Whether a building on {@code groundY} goes under the mountain, which then stays on top: in a cave, or so
     * deep in the rock that the hill cannot be cut open. A bump on a slope is not a roof.
     */
    static boolean underground(IntFunction<Kind> column, int groundY, int highest) {
        if (!thickRock(column, groundY + 3, highest)) {
            return false;
        }
        return column.apply(groundY + 1) == Kind.OPEN && column.apply(groundY + 2) == Kind.OPEN
                || thickRock(column, groundY + ObraTerraform.MAX_SPREAD + 1, highest);
    }

    static boolean underground(World world, int x, int groundY, int z) {
        return underground(y -> kind(world.getType(x, y, z)), groundY, world.getHighestBlockYAt(x, z));
    }

    /** The height to read the terrain at, or null to read it from the sky as usual. */
    static Integer reference(World world, int x, int groundY, int z) {
        return underground(world, x, groundY, z) ? groundY : null;
    }

    static Integer reference(Location feet) {
        return reference(feet.getWorld(), feet.getBlockX(), feet.getBlockY() - 1, feet.getBlockZ());
    }

    private static boolean walkableAir(Material m) {
        return m.isAir() || m == Material.TORCH || m == Material.WALL_TORCH || m == Material.LANTERN
                || m == Material.SOUL_LANTERN || m == Material.SNOW || m != Material.WATER && m != Material.LAVA
                && (Tag.FLOWERS.isTagged(m) || Tag.REPLACEABLE.isTagged(m));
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
        paved[at(x, z)] = false;
        rail[at(x, z)] = false;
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

    void setBaseline(int x, int z, int y) {
        if (inside(x, z)) {
            baseline[at(x, z)] = y;
        }
    }

    boolean hasBaseline(int x, int z) {
        return inside(x, z) && baseline[at(x, z)] != Integer.MIN_VALUE;
    }

    /** Pre-alteration ground height before Master Builder terraforming, falling back to current surface. */
    int baseline(int x, int z) {
        return hasBaseline(x, z) ? baseline[at(x, z)] : surface(x, z);
    }

    /** Positive = prior Master Builder mound/fill; negative = prior Master Builder cut. */
    int masterDelta(int x, int z) {
        return surface(x, z) - baseline(x, z);
    }

    void setPlayerEdited(int x, int z, boolean edited) {
        if (inside(x, z)) {
            playerEdited[at(x, z)] = edited;
        }
    }

    boolean playerEdited(int x, int z) {
        return inside(x, z) && playerEdited[at(x, z)];
    }

    int playerEditedIn(int minX, int minZ, int maxX, int maxZ) {
        int count = 0;
        for (int x = Math.max(minX, x0); x <= Math.min(maxX, x0 + size - 1); x++) {
            for (int z = Math.max(minZ, z0); z <= Math.min(maxZ, z0 + size - 1); z++) {
                if (playerEdited[at(x, z)]) {
                    count++;
                }
            }
        }
        return count;
    }

    Fit baselineFit(int minX, int minZ, int maxX, int maxZ) {
        int step = Math.max(1, Math.min(maxX - minX, maxZ - minZ) / 8);
        List<Integer> heights = new ArrayList<>();
        int wet = 0;
        for (int x = minX; x <= maxX; x += step) {
            for (int z = minZ; z <= maxZ; z += step) {
                heights.add(baseline(x, z));
                wet += water(x, z) ? 1 : 0;
            }
        }
        int[] sorted = heights.stream().mapToInt(Integer::intValue).toArray();
        Arrays.sort(sorted);
        int n = sorted.length;
        return new Fit(sorted[(n - 1) / 2], sorted[n - 1 - n / 20] - sorted[n / 20], wet * 100 / n,
                takenIn(minX, minZ, maxX, maxZ));
    }

    private int clamp(int v, int from) {
        return Math.max(from, Math.min(from + size - 1, v));
    }

    boolean water(int x, int z) {
        return surface(x, z) > floor(x, z) && !overhead(x, z);
    }

    void setPaved(int x, int z) {
        if (inside(x, z)) {
            paved[at(x, z)] = true;
        }
    }

    void setRoad(int x, int z, boolean isRoad) {
        if (inside(x, z)) {
            road[at(x, z)] = isRoad;
        }
    }

    void setRail(int x, int z, boolean onlyRail) {
        if (inside(x, z)) {
            rail[at(x, z)] = onlyRail;
        }
    }

    void forgetRoads() {
        Arrays.fill(road, false);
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
            paved[idx] = false;
            rail[idx] = false;
            takenSum = null;
        }
    }

    boolean taken(int x, int z) {
        return !inside(x, z) || taken[at(x, z)];
    }

    /** Somebody can walk there: free ground, or a floor that players laid in the open. */
    boolean open(int x, int z) {
        return inside(x, z) && (!taken[at(x, z)] || paved[at(x, z)]);
    }

    /** Players laid a floor there. */
    boolean paved(int x, int z) {
        return inside(x, z) && paved[at(x, z)];
    }

    /** Only a railing keeps people from walking there. */
    boolean rail(int x, int z) {
        return inside(x, z) && rail[at(x, z)];
    }

    /** Marks a rectangle as occupied (another building, a Civs region). */
    void take(int minX, int minZ, int maxX, int maxZ) {
        for (int x = Math.max(minX, x0); x <= Math.min(maxX, x0 + size - 1); x++) {
            for (int z = Math.max(minZ, z0); z <= Math.min(maxZ, z0 + size - 1); z++) {
                taken[at(x, z)] = true;
                paved[at(x, z)] = false;
                rail[at(x, z)] = false;
            }
        }
        takenSum = null;
    }

    /** Same for something that reaches up to {@code top}, which an upper floor over it leaves free, see {@link #tiered}. */
    void take(int minX, int minZ, int maxX, int maxZ, int top) {
        if (!tiered) {
            take(minX, minZ, maxX, maxZ);
            return;
        }
        for (int x = Math.max(minX, x0); x <= Math.min(maxX, x0 + size - 1); x++) {
            for (int z = Math.max(minZ, z0); z <= Math.min(maxZ, z0 + size - 1); z++) {
                if (floor[at(x, z)] <= top) {
                    take(x, z, x, z);
                }
            }
        }
    }

    /** From now on what stands under a floor does not take the ground over it. */
    ObraTerrain tiered() {
        tiered = true;
        return this;
    }

    static int crust(java.util.function.IntPredicate solid, int floor) {
        int blocks = 0;
        while (blocks < THICK && solid.test(floor - blocks)) {
            blocks++;
        }
        return blocks;
    }

    void setCrust(int x, int z, int blocks) {
        if (inside(x, z)) {
            crust[at(x, z)] = (byte) blocks;
        }
    }

    void setLid(int x, int z, int y) {
        lids.put(ObraTerraform.columnKey(x, z), y);
    }

    /** Height over which that column is a floor in the air, or null. */
    Integer lid(int x, int z) {
        return lids.get(ObraTerraform.columnKey(x, z));
    }

    /** Nothing but a gap is right under {@code y}, though the ground of the column is there or higher. */
    boolean gapUnder(int x, int z, int y) {
        int blocks = inside(x, z) ? crust[at(x, z)] : THICK;
        return blocks < THICK && y - 1 <= floor(x, z) - blocks;
    }

    /** A good part of the rectangle is a floor in the air that somebody made, such as the upper floor of a town. */
    boolean deck(ObraShape.Rect r) {
        int thin = 0;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                thin += inside(x, z) && crust[at(x, z)] <= THIN ? 1 : 0;
            }
        }
        return thin * 4 >= (r.maxX() - r.minX() + 1) * (r.maxZ() - r.minZ() + 1);
    }

    Set<ObraGrid.Pos> stairs() {
        return stairs;
    }

    private record Below(Seen seen, boolean road, int lid) {
    }

    /**
     * Looks under the upper floors that people made over the town, where its streets and houses are. Returns their
     * columns; what stands on such a floor stays as it was read.
     */
    Set<Long> lowerDecks() {
        Set<Long> out = new HashSet<>();
        Set<Long> seen = new HashSet<>();
        for (Long start : below.keySet()) {
            if (!seen.add(start)) {
                continue;
            }
            List<Long> part = new ArrayList<>(List.of(start));
            for (int i = 0; i < part.size(); i++) {
                int x = ObraTerraform.columnX(part.get(i));
                int z = ObraTerraform.columnZ(part.get(i));
                for (int[] step : ObraGrid.STEP) {
                    long next = ObraTerraform.columnKey(x + step[0], z + step[1]);
                    if (below.containsKey(next) && Math.abs(floor(x + step[0], z + step[1]) - floor(x, z)) <= 1
                            && seen.add(next)) {
                        part.add(next);
                    }
                }
            }
            if (part.size() >= DECK) {
                out.addAll(part);
            }
        }
        out.forEach(c -> lower(c, below.remove(c)));
        takenSum = null;
        return out;
    }

    /**
     * The same land as seen from under everything that has a gap as high as a house beneath it, be it an upper floor
     * of the town with its rock and buildings, or a cave.
     */
    ObraTerrain under() {
        ObraTerrain out = copy();
        halls.forEach(out::lower);
        out.takenSum = null;
        return out;
    }

    /** Takes over what another reading of the same land says of these columns. */
    void adopt(ObraTerrain from, java.util.function.BiPredicate<Integer, Integer> which) {
        for (int x = x0; x < x0 + size; x++) {
            for (int z = z0; z < z0 + size; z++) {
                if (!which.test(x, z)) {
                    continue;
                }
                int i = at(x, z);
                int o = from.at(x, z);
                surface[i] = from.surface[o];
                floor[i] = from.floor[o];
                baseline[i] = from.baseline[o];
                taken[i] = from.taken[o];
                road[i] = from.road[o];
                paved[i] = from.paved[o];
                rail[i] = from.rail[o];
                overhead[i] = from.overhead[o];
                playerEdited[i] = from.playerEdited[o];
                crust[i] = from.crust[o];
                long c = ObraTerraform.columnKey(x, z);
                if (from.lids.containsKey(c)) {
                    lids.put(c, from.lids.get(c));
                } else {
                    lids.remove(c);
                }
            }
        }
        takenSum = null;
    }

    /**
     * Columns where people walk in from outside under what {@code under} took away; closed caves are none of them.
     */
    Set<Long> walkIns(ObraTerrain under) {
        Set<Long> out = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        for (int x = x0; x < x0 + size; x++) {
            for (int z = z0; z < z0 + size; z++) {
                if (lid(x, z) == null && under.lid(x, z) == null || lid(x, z) != null) {
                    queue.add(ObraTerraform.columnKey(x, z));
                }
            }
        }
        while (!queue.isEmpty()) {
            long c = queue.poll();
            int x = ObraTerraform.columnX(c);
            int z = ObraTerraform.columnZ(c);
            int y = out.contains(c) ? under.surface(x, z) : surface(x, z);
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = x + d[0];
                int nz = z + d[1];
                long n = ObraTerraform.columnKey(nx, nz);
                if (inside(nx, nz) && lid(nx, nz) == null && under.lid(nx, nz) != null
                        && Math.abs(under.surface(nx, nz) - y) <= WALK_IN && out.add(n)) {
                    queue.add(n);
                }
            }
        }
        return out;
    }

    private static final int WALK_IN = 3;

    /** There is a gap as high as a house somewhere under the column. */
    boolean hollow(int x, int z) {
        return halls.containsKey(ObraTerraform.columnKey(x, z));
    }

    private void lower(long column, Below b) {
        int x = ObraTerraform.columnX(column);
        int z = ObraTerraform.columnZ(column);
        lids.put(column, b.lid);
        set(x, z, b.seen.floor, b.seen.surface, b.seen.built);
        setCrust(x, z, THICK);
        paved[at(x, z)] = b.seen.paved;
        setRail(x, z, b.seen.rail);
        setRoad(x, z, b.road);
    }

    /** The highest free block of a gap as high as a house under something solid, or null. */
    static Integer hall(java.util.function.IntPredicate solid, int bottom, int highest) {
        int y = highest;
        while (y > bottom && !solid.test(y)) {
            y--;
        }
        int free = 0;
        for (; y > bottom; y--) {
            free = solid.test(y) ? 0 : free + 1;
            if (free == ObraPlots.HEADROOM) {
                return y + free - 1;
            }
        }
        return null;
    }

    /** Reads a column again, as {@code column} says it will be. */
    void reread(int x, int z, IntFunction<Material> column, int bottom, int highest, Material ring) {
        if (inside(x, z)) {
            Integer lid = lids.get(ObraTerraform.columnKey(x, z));
            Seen seen = look(column, bottom, lid == null ? highest : Math.min(lid, highest), ring);
            set(x, z, seen.floor, seen.surface, seen.built);
            setCrust(x, z, crust(h -> h > bottom && column.apply(h).isSolid(), seen.floor));
            paved[at(x, z)] = seen.paved;
            setRail(x, z, seen.rail);
            takenSum = null;
        }
    }

    /** Keeps the rectangle out of the suggestions, though it may still be built on. */
    void hold(ObraShape.Rect r) {
        held.add(r);
    }

    boolean heldIn(ObraShape.Rect r) {
        return held.stream().anyMatch(h -> ObraLots.overlap(h, r));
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

    /** Elevation distribution across open, non-water columns inside a circular scan region. */
    record Relief(int minY, int maxY, int medianY, int p10, int p90, int samples) {
    }

    Relief relief(int cx, int cz, int radius) {
        if (radius < 0) {
            return new Relief(64, 64, 64, 64, 64, 0);
        }
        int xMin = Math.max(x0, cx - radius);
        int xMax = Math.min(x0 + size - 1, cx + radius);
        int zMin = Math.max(z0, cz - radius);
        int zMax = Math.min(z0 + size - 1, cz + radius);
        if (xMin > xMax || zMin > zMax) {
            return new Relief(64, 64, 64, 64, 64, 0);
        }
        int[] heights = new int[(xMax - xMin + 1) * (zMax - zMin + 1)];
        long r2 = (long) radius * radius;
        int n = 0;
        for (int x = xMin; x <= xMax; x++) {
            long dx = x - cx;
            for (int z = zMin; z <= zMax; z++) {
                long dz = z - cz;
                if (dx * dx + dz * dz > r2 || !open(x, z) || water(x, z)) {
                    continue;
                }
                heights[n++] = surface(x, z);
            }
        }
        if (n == 0) {
            return new Relief(64, 64, 64, 64, 64, 0);
        }
        Arrays.sort(heights, 0, n);
        int minY = heights[0];
        int maxY = heights[n - 1];
        int medianY = heights[(n - 1) / 2];
        int p10 = heights[n / 10];
        int p90 = heights[n - 1 - n / 10];
        return new Relief(minY, maxY, medianY, p10, p90, n);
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
        // a few odd columns (a hole, a boulder) do not make the place uneven; lower median avoids +1 bias
        return new Fit(sorted[(n - 1) / 2], sorted[n - 1 - n / 20] - sorted[n / 20], wet * 100 / n,
                takenIn(minX, minZ, maxX, maxZ));
    }

    /** Deep copy so planning passes can simulate terraforming without mutating the scanned terrain. */
    ObraTerrain copy() {
        ObraTerrain copy = new ObraTerrain(x0, z0, size);
        System.arraycopy(surface, 0, copy.surface, 0, surface.length);
        System.arraycopy(floor, 0, copy.floor, 0, floor.length);
        System.arraycopy(baseline, 0, copy.baseline, 0, baseline.length);
        System.arraycopy(taken, 0, copy.taken, 0, taken.length);
        System.arraycopy(road, 0, copy.road, 0, road.length);
        System.arraycopy(paved, 0, copy.paved, 0, paved.length);
        System.arraycopy(rail, 0, copy.rail, 0, rail.length);
        System.arraycopy(overhead, 0, copy.overhead, 0, overhead.length);
        System.arraycopy(playerEdited, 0, copy.playerEdited, 0, playerEdited.length);
        System.arraycopy(crust, 0, copy.crust, 0, crust.length);
        copy.tiered = tiered;
        copy.below.putAll(below);
        copy.halls.putAll(halls);
        copy.lids.putAll(lids);
        copy.held.addAll(held);
        return copy;
    }
}
