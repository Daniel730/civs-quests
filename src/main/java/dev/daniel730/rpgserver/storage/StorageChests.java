package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.ChestPlace;
import dev.daniel730.rpgserver.hook.CivsHook.ChestSpot;
import dev.daniel730.rpgserver.hook.CivsHook.StorageTown;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Sign;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.block.sign.Side;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** Finds the chests of a town that may be tidied, and what each one is for. */
final class StorageChests {

    private static final List<BlockFace> AROUND = List.of(BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH,
            BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);

    /** A single or double chest. {@code sign}: category written on it, or null. {@code sends}: see {@link #SENDS}. */
    record Found(List<Block> blocks, ChestSpot spot, StorageCategory sign, StorageCategory before, boolean isPrivate,
                 boolean sends) {
        Block first() {
            return blocks.getFirst();
        }

        boolean isShelf() {
            return !isPrivate && (spot.place() == ChestPlace.WAREHOUSE
                    || sign != null && (spot.place() == ChestPlace.LOOSE || spot.place() == ChestPlace.HALL));
        }
    }

    private final RpgServerPlugin plugin;
    /** Nothing goes in or out of the chest by itself. */
    static final String PRIVATE = "storage_private";
    /** The home where the chest is sends its things to the storage. Kept in the chests, so that it moves with them. */
    static final String SENDS = "storage_sends";

    private final NamespacedKey categoryKey;

    StorageChests(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.categoryKey = new NamespacedKey(plugin, "storage_category");
    }

    NamespacedKey categoryKey() {
        return categoryKey;
    }

    /** Chests in the loaded chunks of the town, in an order that goes around the room. */
    List<Found> in(StorageTown town) {
        World world = town.center().getWorld();
        List<Found> out = new ArrayList<>();
        int r = town.radius();
        for (int cx = town.center().getBlockX() - r >> 4; cx <= town.center().getBlockX() + r >> 4; cx++) {
            for (int cz = town.center().getBlockZ() - r >> 4; cz <= town.center().getBlockZ() + r >> 4; cz++) {
                if (!world.isChunkLoaded(cx, cz)) {
                    continue;
                }
                for (BlockState tile : world.getChunkAt(cx, cz)
                        .getTileEntities(b -> b.getType() == Material.CHEST, false)) {
                    Found found = at(tile.getBlock(), town);
                    if (found != null && found.first().equals(tile.getBlock())) {
                        out.add(found);
                    }
                }
            }
        }
        double x = out.stream().filter(Found::isShelf).mapToInt(f -> f.first().getX()).average().orElse(0);
        double z = out.stream().filter(Found::isShelf).mapToInt(f -> f.first().getZ()).average().orElse(0);
        out.sort(Comparator.comparingInt((Found f) -> f.first().getY())
                .thenComparingDouble(f -> Math.atan2(f.first().getZ() - z, f.first().getX() - x))
                .thenComparingInt(f -> f.first().getX()).thenComparingInt(f -> f.first().getZ()));
        return out;
    }

    /** The chest this block is part of, or null when it must be left alone. */
    Found at(Block block, StorageTown town) {
        List<Block> blocks = parts(block);
        if (blocks == null) {
            return null;
        }
        ChestSpot spot = null;
        StorageCategory sign = null;
        boolean isPrivate = false;
        boolean sends = false;
        for (Block part : blocks) {
            ChestSpot here = plugin.getCivsHook().chestSpot(part, town);
            if (here == null || here.place() == ChestPlace.WORK || spot != null && !here.equals(spot)
                    && here.place() != ChestPlace.WAREHOUSE_DOOR && spot.place() != ChestPlace.WAREHOUSE_DOOR) {
                return null;
            }
            spot = spot == null || here.place() == ChestPlace.WAREHOUSE_DOOR ? here : spot;
            Chest chest = (Chest) part.getState(false);
            if (chest.isLocked() || chest.hasLootTable()
                    || part.getRelative(BlockFace.DOWN).getType() == Material.HOPPER) {
                return null;
            }
            isPrivate |= chest.getPersistentDataContainer().has(key(PRIVATE));
            sends |= chest.getPersistentDataContainer().has(key(SENDS));
            for (BlockFace face : AROUND) {
                Block beside = part.getRelative(face);
                if (!(beside.getState(false) instanceof Sign written)) {
                    continue;
                }
                String text = text(written);
                StorageCategory category = StorageCategory.fromSign(text);
                if (category == null && !text.isBlank()) {
                    return null; // a shop, or a name someone gave the chest
                }
                if (category != null && isAbout(beside, face)) {
                    sign = category;
                }
            }
        }
        StorageCategory before = StorageCategory.byName(((Chest) blocks.getFirst().getState(false))
                .getPersistentDataContainer().getOrDefault(categoryKey, PersistentDataType.STRING, ""));
        return new Found(blocks, spot, sign, before, isPrivate, sends);
    }

    /** A sign on top of the chest, or hanging on its side; not the one of the chest next door. */
    private static boolean isAbout(Block sign, BlockFace fromChest) {
        return fromChest == BlockFace.UP
                || sign.getBlockData() instanceof WallSign wall && wall.getFacing() == fromChest;
    }

    private static String text(Sign sign) {
        return sign.getSide(Side.FRONT).lines().stream().map(StorageChests::plain).collect(Collectors.joining(" "));
    }

    private static String plain(Component line) {
        return PlainTextComponentSerializer.plainText().serialize(line);
    }

    /** Both halves, top rows first; null when it is not a chest or a half is not loaded. */
    static List<Block> parts(Block block) {
        if (!(block.getBlockData() instanceof org.bukkit.block.data.type.Chest data)
                || block.getType() != Material.CHEST) {
            return null;
        }
        if (data.getType() == org.bukkit.block.data.type.Chest.Type.SINGLE) {
            return List.of(block);
        }
        boolean isLeft = data.getType() == org.bukkit.block.data.type.Chest.Type.LEFT;
        Location at = block.getLocation().add(other(((Directional) data).getFacing(), isLeft).getDirection());
        if (!block.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                || at.getBlock().getType() != Material.CHEST) {
            return null;
        }
        return isLeft ? List.of(at.getBlock(), block) : List.of(block, at.getBlock());
    }

    /** Side of the other half: to the right of a left half, seen from the back of the chest. */
    static BlockFace other(BlockFace facing, boolean isLeft) {
        List<BlockFace> clockwise = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);
        return clockwise.get((clockwise.indexOf(facing) + (isLeft ? 1 : 3)) % 4);
    }

    NamespacedKey key(String mark) {
        return new NamespacedKey(plugin, mark);
    }

    void mark(Found found, String mark, boolean on) {
        mark(found.blocks(), mark, on);
    }

    void mark(List<Block> blocks, String mark, boolean on) {
        for (Block block : blocks) {
            Chest chest = (Chest) block.getState();
            if (on) {
                chest.getPersistentDataContainer().set(key(mark), PersistentDataType.BYTE, (byte) 1);
            } else {
                chest.getPersistentDataContainer().remove(key(mark));
            }
            chest.update();
        }
    }
}
