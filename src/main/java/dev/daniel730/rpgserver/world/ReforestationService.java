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
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps forests alive without players: dropped saplings plant themselves, and new saplings
 * sprout now and then under natural tree canopies.
 */
public final class ReforestationService implements Listener {

    private final RpgServerPlugin plugin;
    private BukkitTask spreadTask;

    private boolean replantEnabled;
    private long replantDelayTicks;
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
        replantDelayTicks = Math.max(20L, root.getLong("replant-dropped.delay-seconds", 30L) * 20L);
        skipInTowns = root.getBoolean("skip-in-towns", true);
        spreadEnabled = root.getBoolean("natural-spread.enabled", true);
        spreadIntervalTicks = Math.max(20L, root.getLong("natural-spread.interval-seconds", 60L) * 20L);
        chunksPerRun = Math.max(1, root.getInt("natural-spread.chunks-per-run", 20));
        spreadChance = clamp01(root.getDouble("natural-spread.chance", 0.15));
        spreadRadius = Math.max(1, root.getInt("natural-spread.radius", 5));
        maxSaplingsNearby = Math.max(0, root.getInt("natural-spread.max-saplings-nearby", 2));
        List<String> worldList = root.getStringList("worlds");
        worlds = new HashSet<>(worldList);
        if (spreadEnabled) {
            spreadTask = Bukkit.getScheduler().runTaskTimer(plugin, this::spreadTick,
                    spreadIntervalTicks, spreadIntervalTicks);
        }
    }

    public void stop() {
        if (spreadTask != null) {
            spreadTask.cancel();
            spreadTask = null;
        }
    }

    // ---- dropped saplings -------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent event) {
        if (!replantEnabled) {
            return;
        }
        Item item = event.getEntity();
        if (!Tag.SAPLINGS.isTagged(item.getItemStack().getType()) || !worldAllowed(item.getWorld())) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> tryReplant(item), replantDelayTicks);
    }

    private void tryReplant(Item item) {
        if (!item.isValid() || !item.isOnGround()) {
            return;
        }
        ItemStack stack = item.getItemStack();
        Material type = stack.getType();
        if (!Tag.SAPLINGS.isTagged(type)) {
            return;
        }
        Block spot = item.getLocation().getBlock();
        if (!spot.getType().isAir() && !spot.isReplaceable()) {
            spot = spot.getRelative(BlockFace.UP);
        }
        if (!canPlant(spot, type)) {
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
        // Walk down from the canopy to the first solid ground in that column.
        Block cursor = world.getBlockAt(gx, top.getY(), gz);
        int minY = Math.max(world.getMinHeight(), top.getY() - 24);
        while (cursor.getY() > minY && (cursor.getType().isAir() || Tag.LEAVES.isTagged(cursor.getType())
                || cursor.isReplaceable())) {
            cursor = cursor.getRelative(BlockFace.DOWN);
        }
        Block spot = cursor.getRelative(BlockFace.UP);
        if (!canPlant(spot, sapling) || countSaplingsNear(spot) >= maxSaplingsNearby) {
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

    private int countSaplingsNear(Block center) {
        int count = 0;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (Tag.SAPLINGS.isTagged(center.getRelative(dx, dy, dz).getType())) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    // ---- shared -----------------------------------------------------------

    private boolean canPlant(Block spot, Material sapling) {
        // air, or a plant you can walk through (short grass, flowers): the sapling takes its place
        boolean free = spot.getType().isAir()
                || (spot.isReplaceable() && !spot.isLiquid() && !Tag.SAPLINGS.isTagged(spot.getType()));
        if (!free) {
            return false;
        }
        if (!sapling.createBlockData().isSupported(spot)) {
            return false;
        }
        if (skipInTowns) {
            CivsHook civs = plugin.getCivsHook();
            if (civs != null && civs.isInTownOrRegion(spot.getLocation())) {
                return false;
            }
        }
        return true;
    }

    private boolean worldAllowed(World world) {
        return worlds.isEmpty() || worlds.contains(world.getName());
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
