package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.world.PortalService.Area;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.Lantern;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Automatically extends the portal gallery east of the lobby tavern (x >= 2161) and builds a
 * physical arch matching the Kingdomshow/Benders style for every Civs town without a manual arch.
 */
public final class LobbyPortalGallery {

    static final String WORLD_NAME = "world";
    static final int DOOR_X = 2160;
    static final int START_X = 2161;
    static final int MODULE_WIDTH = 4;
    static final int FLOOR_Y = 63;
    static final int ROOF_Y = 68;
    static final int NORTH_BACK_Z = -1860;
    static final int NORTH_FRAME_Z = -1859;
    static final int NORTH_PAD_Z = -1858;
    static final int SOUTH_PAD_Z = -1850;
    static final int SOUTH_FRAME_Z = -1849;
    static final int SOUTH_BACK_Z = -1848;
    static final int CORRIDOR_MID_Z = -1854;
    private static final int MAX_FOUNDATION_DEPTH = 12;

    record Palette(String id, Material glass, Material carpet, Material backGlow, DyeColor dye) { }

    static final List<Palette> PALETTES = List.of(
            new Palette("lime", Material.LIME_STAINED_GLASS, Material.LIME_CARPET, Material.SEA_LANTERN, DyeColor.LIME),
            new Palette("purple", Material.PURPLE_STAINED_GLASS, Material.PURPLE_CARPET, Material.SHROOMLIGHT, DyeColor.PURPLE),
            new Palette("cyan", Material.CYAN_STAINED_GLASS, Material.CYAN_CARPET, Material.SEA_LANTERN, DyeColor.CYAN),
            new Palette("red", Material.RED_STAINED_GLASS, Material.RED_CARPET, Material.SHROOMLIGHT, DyeColor.RED),
            new Palette("yellow", Material.YELLOW_STAINED_GLASS, Material.YELLOW_CARPET, Material.SHROOMLIGHT, DyeColor.YELLOW),
            new Palette("magenta", Material.MAGENTA_STAINED_GLASS, Material.MAGENTA_CARPET, Material.SEA_LANTERN, DyeColor.MAGENTA),
            new Palette("green", Material.GREEN_STAINED_GLASS, Material.GREEN_CARPET, Material.SEA_LANTERN, DyeColor.GREEN),
            new Palette("blue", Material.BLUE_STAINED_GLASS, Material.BLUE_CARPET, Material.SEA_LANTERN, DyeColor.BLUE)
    );

    public record Entry(int slot, String town, String color, String from, String to, boolean built) {
        Entry asBuilt() {
            return new Entry(slot, town, color, from, to, true);
        }

        Entry withTarget(String newTo) {
            return new Entry(slot, town, color, from, newTo, built);
        }
    }

    private final RpgServerPlugin plugin;
    private final File file;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private int builtModules;
    private boolean doorwayBuilt;
    private boolean syncing;

    public LobbyPortalGallery(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "town-portals.yml");
    }

    // ---- pure geometry helpers ------------------------------------------------

    static int moduleIndex(int slot) {
        return Math.floorDiv(slot, 2);
    }

    static boolean isNorthBay(int slot) {
        return (slot & 1) == 0;
    }

    static int moduleStartX(int module) {
        return START_X + module * MODULE_WIDTH;
    }

    static int archX(int slot) {
        return moduleStartX(moduleIndex(slot)) + 2;
    }

    static int padZ(int slot) {
        return isNorthBay(slot) ? NORTH_PAD_Z : SOUTH_PAD_Z;
    }

    static int frameZ(int slot) {
        return isNorthBay(slot) ? NORTH_FRAME_Z : SOUTH_FRAME_Z;
    }

    static int backZ(int slot) {
        return isNorthBay(slot) ? NORTH_BACK_Z : SOUTH_BACK_Z;
    }

    static String slotFromSpec(int slot) {
        int x = archX(slot);
        int z = padZ(slot);
        return WORLD_NAME + "," + x + "," + (FLOOR_Y + 1) + "," + z + "," + x + "," + (FLOOR_Y + 2) + "," + z;
    }

    static Area slotArea(int slot) {
        return Area.parse(slotFromSpec(slot));
    }

    static Palette paletteFor(int slot) {
        return PALETTES.get(Math.floorMod(slot, PALETTES.size()));
    }

    static Palette paletteById(String id, int slot) {
        for (Palette p : PALETTES) {
            if (p.id().equalsIgnoreCase(id)) {
                return p;
            }
        }
        return paletteFor(slot);
    }

    /** Picks the next free slot and adds entries for any town not covered by manual or existing auto arches. */
    static List<Entry> planNewEntries(List<CivsHook.TownSnapshot> towns, Set<String> manualNames,
                                      Map<String, Entry> existing) {
        int nextSlot = existing.values().stream().mapToInt(Entry::slot).max().orElse(-1) + 1;
        List<Entry> added = new ArrayList<>();
        for (CivsHook.TownSnapshot town : towns) {
            if (town == null || town.name() == null || town.name().isBlank()) {
                continue;
            }
            String key = town.name().toLowerCase(Locale.ROOT);
            if (manualNames.contains(key) || existing.containsKey(key)) {
                continue;
            }
            String target = formatPoint(town.center());
            if (target == null) {
                continue;
            }
            Palette palette = paletteFor(nextSlot);
            Entry entry = new Entry(nextSlot, town.name(), palette.id(), slotFromSpec(nextSlot), target, false);
            existing.put(key, entry);
            added.add(entry);
            nextSlot++;
        }
        return added;
    }

    static String formatPoint(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        return loc.getWorld().getName() + "," + loc.getX() + "," + loc.getY() + "," + loc.getZ() + ",0";
    }

    // ---- persistence ----------------------------------------------------------

    public void load() {
        entries.clear();
        builtModules = 0;
        doorwayBuilt = false;
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        builtModules = yaml.getInt("built-modules", 0);
        doorwayBuilt = yaml.getBoolean("doorway-built", false);
        ConfigurationSection section = yaml.getConfigurationSection("towns");
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(key);
            if (s == null) {
                continue;
            }
            int slot = s.getInt("slot", -1);
            String town = s.getString("town", key);
            String color = s.getString("color", paletteFor(Math.max(0, slot)).id());
            String from = s.getString("from", slot >= 0 ? slotFromSpec(slot) : "");
            String to = s.getString("to", "");
            boolean built = s.getBoolean("built", false);
            if (slot >= 0 && Area.parse(from) != null && !to.isBlank()) {
                entries.put(town.toLowerCase(Locale.ROOT), new Entry(slot, town, color, from, to, built));
            }
        }
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("built-modules", builtModules);
        yaml.set("doorway-built", doorwayBuilt);
        for (Entry entry : entries.values()) {
            String key = safeKey(entry.town());
            String base = "towns." + key + ".";
            yaml.set(base + "slot", entry.slot());
            yaml.set(base + "town", entry.town());
            yaml.set(base + "color", entry.color());
            yaml.set(base + "from", entry.from());
            yaml.set(base + "to", entry.to());
            yaml.set(base + "built", entry.built());
        }
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Falha ao salvar town-portals.yml: " + e.getMessage());
        }
    }

    private static String safeKey(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
    }

    public List<Entry> entries() {
        return List.copyOf(entries.values());
    }

    // ---- sync & physical construction ----------------------------------------

    /**
     * Registers any new Civs towns not covered by manual arches, loads the needed lobby chunks
     * asynchronously, builds the physical corridor/arches on the main thread, and invokes
     * {@code onUpdated} when entries change.
     */
    public void sync(Set<String> manualNames, Runnable onUpdated) {
        if (syncing || plugin.getCivsHook() == null || !plugin.getCivsHook().isEnabled()) {
            return;
        }
        List<CivsHook.TownSnapshot> towns = plugin.getCivsHook().listTowns();
        if (towns.isEmpty()) {
            return;
        }
        boolean dirty = false;
        // Refresh cached target specs if town centers moved.
        for (CivsHook.TownSnapshot town : towns) {
            if (town == null || town.name() == null) {
                continue;
            }
            String key = town.name().toLowerCase(Locale.ROOT);
            Entry cur = entries.get(key);
            String live = formatPoint(town.center());
            if (cur != null && live != null && !live.equals(cur.to())) {
                entries.put(key, cur.withTarget(live));
                dirty = true;
            }
        }
        List<Entry> added = planNewEntries(towns, manualNames, entries);
        if (!added.isEmpty()) {
            dirty = true;
        }
        List<Entry> toBuild = entries.values().stream().filter(e -> !e.built()).toList();
        if (toBuild.isEmpty()) {
            if (dirty) {
                save();
                onUpdated.run();
            }
            return;
        }
        World world = plugin.getServer().getWorld(WORLD_NAME);
        if (world == null) {
            if (dirty) {
                save();
                onUpdated.run();
            }
            return;
        }
        int neededModules = Math.max(builtModules,
                entries.values().stream().mapToInt(e -> moduleIndex(e.slot()) + 1).max().orElse(0));
        int maxX = moduleStartX(neededModules) + 1;
        List<CompletableFuture<?>> loads = new ArrayList<>();
        for (int cx = DOOR_X >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = NORTH_BACK_Z >> 4; cz <= SOUTH_BACK_Z >> 4; cz++) {
                loads.add(world.getChunkAtAsync(cx, cz));
            }
        }
        syncing = true;
        CompletableFuture.allOf(loads.toArray(new CompletableFuture[0])).whenComplete((ok, err) -> {
            if (err != null) {
                syncing = false;
                plugin.getLogger().warning("Falha ao carregar chunks do Lobby para novos portais: " + err.getMessage());
                return;
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                try {
                    if (!doorwayBuilt) {
                        buildDoorway(world);
                        doorwayBuilt = true;
                    }
                    if (neededModules > builtModules) {
                        for (int m = builtModules; m < neededModules; m++) {
                            buildModule(world, m);
                        }
                        buildEndcap(world, moduleStartX(neededModules));
                        builtModules = neededModules;
                    }
                    for (Entry pending : toBuild) {
                        buildArch(world, pending);
                        entries.put(pending.town().toLowerCase(Locale.ROOT), pending.asBuilt());
                        plugin.getLogger().info("Portal automático criado no Lobby para a vila " + pending.town()
                                + " (slot " + pending.slot() + ", x=" + archX(pending.slot()) + ", z=" + padZ(pending.slot()) + ").");
                    }
                    save();
                    onUpdated.run();
                } finally {
                    syncing = false;
                }
            });
        });
    }

    private void buildDoorway(World world) {
        for (int z = -1856; z <= -1852; z++) {
            setFloorWithFoundation(world, DOOR_X, z);
            if (z == -1856 || z == -1852) {
                for (int y = FLOOR_Y + 1; y <= FLOOR_Y + 4; y++) {
                    world.getBlockAt(DOOR_X, y, z).setType(Material.DARK_OAK_LOG, false);
                }
            } else {
                for (int y = FLOOR_Y + 1; y <= FLOOR_Y + 3; y++) {
                    world.getBlockAt(DOOR_X, y, z).setType(Material.AIR, false);
                }
                world.getBlockAt(DOOR_X, FLOOR_Y + 4, z).setType(Material.SPRUCE_PLANKS, false);
            }
            world.getBlockAt(DOOR_X, ROOF_Y, z).setType(Material.SPRUCE_PLANKS, false);
        }
    }

    private void buildModule(World world, int module) {
        int x0 = moduleStartX(module);
        int x1 = x0 + MODULE_WIDTH - 1;
        int xMid = x0 + 2;
        for (int x = x0; x <= x1; x++) {
            for (int z = NORTH_BACK_Z; z <= SOUTH_BACK_Z; z++) {
                setFloorWithFoundation(world, x, z);
                boolean outerWall = (z == NORTH_BACK_Z || z == SOUTH_BACK_Z);
                if (outerWall) {
                    boolean pillar = (x == x0);
                    for (int y = FLOOR_Y + 1; y <= ROOF_Y; y++) {
                        Material mat = pillar ? Material.DARK_OAK_LOG
                                : (y <= FLOOR_Y + 2 ? Material.STONE_BRICKS : Material.SPRUCE_PLANKS);
                        world.getBlockAt(x, y, z).setType(mat, false);
                    }
                } else {
                    for (int y = FLOOR_Y + 1; y < ROOF_Y; y++) {
                        world.getBlockAt(x, y, z).setType(Material.AIR, false);
                    }
                    world.getBlockAt(x, ROOF_Y, z).setType(Material.SPRUCE_PLANKS, false);
                }
            }
        }
        // Hanging lantern down the middle of the corridor.
        Block lamp = world.getBlockAt(xMid, ROOF_Y - 1, CORRIDOR_MID_Z);
        lamp.setType(Material.LANTERN, false);
        if (lamp.getBlockData() instanceof Lantern lantern) {
            lantern.setHanging(true);
            lamp.setBlockData(lantern, false);
        }
    }

    private void buildEndcap(World world, int xEnd) {
        for (int z = NORTH_BACK_Z; z <= SOUTH_BACK_Z; z++) {
            setFloorWithFoundation(world, xEnd, z);
            boolean corner = (z == NORTH_BACK_Z || z == SOUTH_BACK_Z);
            for (int y = FLOOR_Y + 1; y <= ROOF_Y; y++) {
                Material mat = corner ? Material.DARK_OAK_LOG
                        : (y <= FLOOR_Y + 2 ? Material.STONE_BRICKS : Material.SPRUCE_PLANKS);
                world.getBlockAt(xEnd, y, z).setType(mat, false);
            }
        }
    }

    private void buildArch(World world, Entry entry) {
        int slot = entry.slot();
        int x = archX(slot);
        int bz = backZ(slot);
        int fz = frameZ(slot);
        int pz = padZ(slot);
        boolean north = isNorthBay(slot);
        Palette palette = paletteById(entry.color(), slot);

        // Back wall glow
        for (int y = FLOOR_Y + 1; y <= FLOOR_Y + 3; y++) {
            world.getBlockAt(x, y, bz).setType(palette.backGlow(), false);
        }
        // Frame pillars & crown
        for (int y = FLOOR_Y + 1; y <= FLOOR_Y + 4; y++) {
            world.getBlockAt(x - 1, y, fz).setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
            world.getBlockAt(x + 1, y, fz).setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
        }
        for (int y = FLOOR_Y + 1; y <= FLOOR_Y + 3; y++) {
            world.getBlockAt(x, y, fz).setType(palette.glass(), false);
        }
        world.getBlockAt(x, FLOOR_Y + 4, fz).setType(Material.CHISELED_POLISHED_BLACKSTONE, false);
        world.getBlockAt(x, ROOF_Y, fz).setType(Material.GOLD_BLOCK, false);
        placeArchStair(world, x - 1, ROOF_Y, fz, BlockFace.EAST);
        placeArchStair(world, x + 1, ROOF_Y, fz, BlockFace.WEST);

        // Walk-in pad
        world.getBlockAt(x, FLOOR_Y, pz).setType(Material.GOLD_BLOCK, false);
        world.getBlockAt(x, FLOOR_Y + 1, pz).setType(palette.carpet(), false);
        world.getBlockAt(x, FLOOR_Y + 2, pz).setType(Material.AIR, false);
        world.getBlockAt(x - 1, FLOOR_Y + 1, pz).setType(Material.POLISHED_BLACKSTONE_BRICK_WALL, false);
        world.getBlockAt(x + 1, FLOOR_Y + 1, pz).setType(Material.POLISHED_BLACKSTONE_BRICK_WALL, false);
        world.getBlockAt(x - 1, FLOOR_Y + 2, pz).setType(Material.LANTERN, false);
        world.getBlockAt(x + 1, FLOOR_Y + 2, pz).setType(Material.LANTERN, false);

        // Glowing sign on crown facing the corridor
        Block signBlock = world.getBlockAt(x, FLOOR_Y + 4, pz);
        signBlock.setType(Material.OAK_WALL_SIGN, false);
        if (signBlock.getBlockData() instanceof WallSign wallSign) {
            wallSign.setFacing(north ? BlockFace.SOUTH : BlockFace.NORTH);
            signBlock.setBlockData(wallSign, false);
        }
        if (signBlock.getState() instanceof Sign sign) {
            var front = sign.getSide(Side.FRONT);
            front.setGlowingText(true);
            front.setColor(palette.dye());
            front.line(0, Component.text("Portal", NamedTextColor.GOLD));
            String label = entry.town().length() > 15 ? entry.town().substring(0, 15) : entry.town();
            front.line(1, Component.text(label, NamedTextColor.WHITE));
            sign.update(true, false);
        }
    }

    private void placeArchStair(World world, int x, int y, int z, BlockFace facing) {
        Block block = world.getBlockAt(x, y, z);
        block.setType(Material.POLISHED_BLACKSTONE_BRICK_STAIRS, false);
        if (block.getBlockData() instanceof Stairs stairs) {
            stairs.setFacing(facing);
            block.setBlockData(stairs, false);
        }
    }

    private void setFloorWithFoundation(World world, int x, int z) {
        Material floor = ((x + z) & 1) == 0 ? Material.STONE_BRICKS : Material.POLISHED_ANDESITE;
        world.getBlockAt(x, FLOOR_Y, z).setType(floor, false);
        for (int y = FLOOR_Y - 1; y >= FLOOR_Y - MAX_FOUNDATION_DEPTH; y--) {
            Block below = world.getBlockAt(x, y, z);
            if (!below.isPassable() && !below.isLiquid()) {
                break;
            }
            below.setType(Material.COBBLESTONE, false);
        }
    }
}
