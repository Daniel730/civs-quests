package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps forests alive without players: dropped saplings plant themselves, and new saplings
 * sprout now and then under natural tree canopies.
 */
public final class ReforestationService {

    /** How far below a canopy (or a fallen sapling) the ground is searched for. */
    private static final int MAX_DROP = 24;
    /** Pickup delay that marks an item as a display (shops, holograms), never to be picked up. */
    private static final int NEVER_PICKUP = 32767;

    private final RpgServerPlugin plugin;
    private BukkitTask spreadTask;
    private BukkitTask replantTask;

    private boolean replantEnabled;
    private long replantDelayTicks;
    private List<Offset> replantOffsets = List.of();
    private boolean skipInTowns;
    private boolean spreadEnabled;
    private long spreadIntervalTicks;
    private int chunksPerRun;
    private double spreadChance;
    private int spreadRadius;
    private int maxSaplingsNearby;
    private Set<String> worlds = new HashSet<>();

    public ReforestationService(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stop();
        ConfigurationSection root = plugin.getConfig().getConfigurationSection("world-life.reforestation");
        boolean enabled = plugin.getConfig().getBoolean("world-life.enabled", true)
                && root != null && root.getBoolean("enabled", true);
        if (!enabled) {
            replantEnabled = false;
            spreadEnabled = false;
            return;
        }
        replantEnabled = root.getBoolean("replant-dropped.enabled", true);
        replantDelayTicks = Math.max(20L, root.getLong("replant-dropped.delay-seconds", 5L) * 20L);
        replantOffsets = offsets(Math.clamp(root.getInt("replant-dropped.radius", 4), 0, 8));
        skipInTowns = root.getBoolean("skip-in-towns", true);
        spreadEnabled = root.getBoolean("natural-spread.enabled", true);
        spreadIntervalTicks = Math.max(20L, root.getLong("natural-spread.interval-seconds", 60L) * 20L);
        chunksPerRun = Math.max(1, root.getInt("natural-spread.chunks-per-run", 20));
        spreadChance = clamp01(root.getDouble("natural-spread.chance", 0.15));
        spreadRadius = Math.max(1, root.getInt("natural-spread.radius", 5));
        maxSaplingsNearby = Math.max(0, root.getInt("natural-spread.max-saplings-nearby", 2));
        List<String> worldList = root.getStringList("worlds");
        worlds = new HashSet<>(worldList);
        if (replantEnabled) {
            replantTask = Bukkit.getScheduler().runTaskTimer(plugin, this::replantTick,
                    replantDelayTicks, replantDelayTicks);
        }
        if (spreadEnabled) {
            spreadTask = Bukkit.getScheduler().runTaskTimer(plugin, this::spreadTick,
                    spreadIntervalTicks, spreadIntervalTicks);
        }
    }

    public void stop() {
        if (replantTask != null) {
            replantTask.cancel();
            replantTask = null;
        }
        if (spreadTask != null) {
            spreadTask.cancel();
            spreadTask = null;
        }
    }

    // ---- dropped saplings -------------------------------------------------

    /**
     * Looks at every sapling lying around, again and again until it is planted or despawns. A single
     * try after the drop is not enough: it often still sits on leaves that decay later, and stacks
     * need several turns.
     */
    private void replantTick() {
        for (World world : Bukkit.getWorlds()) {
            if (!worldAllowed(world)) {
                continue;
            }
            for (Item item : world.getEntitiesByClass(Item.class)) {
                if (Tag.SAPLINGS.isTagged(item.getItemStack().getType())
                        && item.getTicksLived() >= replantDelayTicks
                        && item.getPickupDelay() < NEVER_PICKUP && !item.isUnlimitedLifetime()) {
                    tryReplant(item);
                }
            }
        }
    }

    private void tryReplant(Item item) {
        if (!item.isValid() || !item.isOnGround() || inTown(item.getLocation().getBlock())) {
            return;
        }
        ItemStack stack = item.getItemStack();
        Material type = stack.getType();
        Block spot = findReplantSpot(item.getLocation().getBlock(), type);
        if (spot == null) {
            return;
        }
        spot.setType(type, true);
        if (stack.getAmount() <= 1) {
            item.remove();
        } else {
            stack.setAmount(stack.getAmount() - 1);
            item.setItemStack(stack);
        }
    }

    /** The closest free ground around the item, or null when there is none for now. */
    private Block findReplantSpot(Block origin, Material type) {
        World world = origin.getWorld();
        for (Offset offset : replantOffsets) {
            int x = origin.getX() + offset.dx();
            int z = origin.getZ() + offset.dz();
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            // One block up, because items sink into farmland and slopes rise next to them.
            Block spot = groundSpot(world.getBlockAt(x, origin.getY() + 1, z));
            if (canPlant(spot, type) && (growsInSquares(type) || countSaplingsNear(spot, 1, 1) == 0)) {
                return spot;
            }
        }
        return null;
    }

    record Offset(int dx, int dz) {
    }

    /** Columns to try, closest first; the first four form the 2x2 square that dark oaks need. */
    static List<Offset> offsets(int radius) {
        List<Offset> result = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                result.add(new Offset(dx, dz));
            }
        }
        result.sort(Comparator.<Offset>comparingInt(o -> Math.max(Math.abs(o.dx()), Math.abs(o.dz())))
                .thenComparing(o -> o.dx() < 0 || o.dz() < 0));
        return List.copyOf(result);
    }

    /** These only grow from four saplings side by side; the others get room between them. */
    static boolean growsInSquares(Material sapling) {
        return sapling == Material.DARK_OAK_SAPLING || sapling == Material.PALE_OAK_SAPLING;
    }

    // ---- natural spread ---------------------------------------------------

    private void spreadTick() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (World world : Bukkit.getWorlds()) {
            if (world.getEnvironment() != World.Environment.NORMAL || !worldAllowed(world)) {
                continue;
            }
            Chunk[] loaded = world.getLoadedChunks();
            if (loaded.length == 0) {
                continue;
            }
            int runs = Math.min(chunksPerRun, loaded.length);
            for (int i = 0; i < runs; i++) {
                if (random.nextDouble() >= spreadChance) {
                    continue;
                }
                Chunk chunk = loaded[random.nextInt(loaded.length)];
                trySpreadIn(world, chunk, random);
            }
        }
    }

    private void trySpreadIn(World world, Chunk chunk, ThreadLocalRandom random) {
        int x = (chunk.getX() << 4) + random.nextInt(16);
        int z = (chunk.getZ() << 4) + random.nextInt(16);
        Block top = world.getHighestBlockAt(x, z);
        if (!(top.getBlockData() instanceof Leaves leaves) || leaves.isPersistent()) {
            return; // only under natural canopies, never player-placed leaves
        }
        Material sapling = saplingFor(top.getType());
        if (sapling == null) {
            return;
        }
        int gx = x + random.nextInt(-spreadRadius, spreadRadius + 1);
        int gz = z + random.nextInt(-spreadRadius, spreadRadius + 1);
        Block spot = groundSpot(world.getBlockAt(gx, top.getY(), gz));
        if (!canPlant(spot, sapling) || countSaplingsNear(spot, 3, 2) >= maxSaplingsNearby) {
            return;
        }
        spot.setType(sapling, true);
    }

    static Material saplingFor(Material leaves) {
        String name = leaves.name();
        if (!name.endsWith("_LEAVES")) {
            return null;
        }
        Material match = Material.matchMaterial(name.replace("_LEAVES", "_SAPLING"));
        return match != null && Tag.SAPLINGS.isTagged(match) ? match : null;
    }

    private int countSaplingsNear(Block center, int radius, int height) {
        int count = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -height; dy <= height; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Tag.SAPLINGS.isTagged(center.getRelative(dx, dy, dz).getType())) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    // ---- shared -----------------------------------------------------------

    /** Walks down through air, natural leaves and ground cover; returns the block above the ground. */
    private static Block groundSpot(Block from) {
        Block cursor = from;
        int minY = Math.max(from.getWorld().getMinHeight(), from.getY() - MAX_DROP);
        while (cursor.getY() > minY && (isFree(cursor)
                || (cursor.getBlockData() instanceof Leaves leaves && !leaves.isPersistent()))) {
            cursor = cursor.getRelative(BlockFace.DOWN);
        }
        return cursor.getRelative(BlockFace.UP);
    }

    /** Air, or ground cover (short grass, petals, leaf litter) that gives its place to the sapling. */
    private static boolean isFree(Block block) {
        Material type = block.getType();
        return type.isAir() || isPetals(type)
                || (block.isReplaceable() && !block.isLiquid() && !isWaterPlant(type));
    }

    /** Petals carpet the ground under cherry trees, but the game does not count them as replaceable. */
    static boolean isPetals(Material type) {
        return type == Material.PINK_PETALS || type == Material.WILDFLOWERS;
    }

    private static boolean isWaterPlant(Material type) {
        return type == Material.SEAGRASS || type == Material.TALL_SEAGRASS;
    }

    private boolean canPlant(Block spot, Material sapling) {
        return isFree(spot) && sapling.createBlockData().isSupported(spot) && !inTown(spot);
    }

    private boolean inTown(Block block) {
        CivsHook civs = skipInTowns ? plugin.getCivsHook() : null;
        return civs != null && civs.isInTownOrRegion(block.getLocation());
    }

    private boolean worldAllowed(World world) {
        return worlds.isEmpty() || worlds.contains(world.getName());
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
