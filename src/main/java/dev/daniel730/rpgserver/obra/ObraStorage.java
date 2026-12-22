package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.RegionBounds;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Finds chests and barrels inside regions/buildings owned by a player (only in loaded chunks) so deliveries
 * and ready-made construction payments can pull directly from storage without filling the player's inventory.
 */
final class ObraStorage {

    private static final int MAX_DISTANCE = 160;

    record Count(int inInventory, int inChests) {
        int total() {
            return inInventory + inChests;
        }
    }

    record TakeResult(int fromInventory, int fromChests) {
        int total() {
            return fromInventory + fromChests;
        }
    }

    private ObraStorage() {
    }

    /** Returns unique inventories of chests, trapped chests and barrels inside player-owned loaded regions. */
    static List<Inventory> ownedInventories(RpgServerPlugin plugin, Player player,
                                            Collection<RegionBounds> extraBounds) {
        World world = player.getWorld();
        List<RegionBounds> bounds = new ArrayList<>(plugin.getCivsHook().ownedRegionBounds(player, world, MAX_DISTANCE));
        if (extraBounds != null) {
            bounds.addAll(extraBounds);
        }
        if (bounds.isEmpty()) {
            return List.of();
        }
        Set<Long> visitedChunks = new HashSet<>();
        Set<Long> visitedBlocks = new HashSet<>();
        List<Inventory> out = new ArrayList<>();
        for (RegionBounds b : bounds) {
            for (int cx = b.minX() >> 4; cx <= b.maxX() >> 4; cx++) {
                for (int cz = b.minZ() >> 4; cz <= b.maxZ() >> 4; cz++) {
                    if (!visitedChunks.add(Chunk.getChunkKey(cx, cz)) || !world.isChunkLoaded(cx, cz)) {
                        continue;
                    }
                    Chunk chunk = world.getChunkAt(cx, cz);
                    for (BlockState tile : chunk.getTileEntities()) {
                        Material type = tile.getType();
                        if (type != Material.CHEST && type != Material.TRAPPED_CHEST && type != Material.BARREL) {
                            continue;
                        }
                        int x = tile.getX();
                        int y = tile.getY();
                        int z = tile.getZ();
                        if (!insideAny(bounds, x, y, z) || !visitedBlocks.add(ObraBuilder.key(x, y, z))) {
                            continue;
                        }
                        if (tile instanceof Chest chest) {
                            out.add(chest.getBlockInventory());
                        } else if (tile instanceof Container container) {
                            out.add(container.getInventory());
                        }
                    }
                }
            }
        }
        return out;
    }

    private static boolean insideAny(List<RegionBounds> bounds, int x, int y, int z) {
        for (RegionBounds b : bounds) {
            if (b.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    static Count count(Player player, List<Inventory> chests, String key) {
        Predicate<ItemStack> matcher = stack -> ObraItems.deliverable(key, stack);
        int inInv = countInArray(player.getInventory().getStorageContents(), matcher);
        List<ItemStack[]> arrays = new ArrayList<>(chests.size());
        for (Inventory inv : chests) {
            arrays.add(inv.getContents());
        }
        return new Count(inInv, countInArrays(arrays, matcher));
    }

    static TakeResult take(Player player, List<Inventory> chests, String key, int amount) {
        if (amount <= 0) {
            return new TakeResult(0, 0);
        }
        Predicate<ItemStack> matcher = stack -> ObraItems.deliverable(key, stack);
        ItemStack[] playerContents = player.getInventory().getStorageContents();
        int fromInv = takeFromArray(playerContents, matcher, amount);
        if (fromInv > 0) {
            player.getInventory().setStorageContents(playerContents);
        }
        int remaining = amount - fromInv;
        int fromChests = 0;
        if (remaining > 0) {
            for (Inventory inv : chests) {
                if (remaining <= 0) {
                    break;
                }
                ItemStack[] contents = inv.getContents();
                int taken = takeFromArray(contents, matcher, remaining);
                if (taken > 0) {
                    inv.setContents(contents);
                    fromChests += taken;
                    remaining -= taken;
                }
            }
        }
        return new TakeResult(fromInv, fromChests);
    }

    /** Takes plain items (no metadata) from player inventory first, then from owned chests. */
    static int takePlainFromInventories(Player player, List<Inventory> chests, Map<Material, Integer> amounts) {
        Map<Material, Integer> left = new HashMap<>(amounts);
        ItemStack[] playerContents = player.getInventory().getStorageContents();
        if (deductPlain(playerContents, left) > 0) {
            player.getInventory().setStorageContents(playerContents);
        }
        int fromChests = 0;
        for (Inventory inv : chests) {
            if (left.values().stream().noneMatch(n -> n > 0)) {
                break;
            }
            ItemStack[] contents = inv.getContents();
            int taken = deductPlain(contents, left);
            if (taken > 0) {
                inv.setContents(contents);
                fromChests += taken;
            }
        }
        return fromChests;
    }

    private static int deductPlain(ItemStack[] contents, Map<Material, Integer> left) {
        int taken = 0;
        for (ItemStack stack : contents) {
            if (stack == null || stack.isEmpty() || stack.hasItemMeta()) {
                continue;
            }
            int needed = left.getOrDefault(stack.getType(), 0);
            if (needed > 0) {
                int n = Math.min(stack.getAmount(), needed);
                stack.setAmount(stack.getAmount() - n);
                left.merge(stack.getType(), -n, Integer::sum);
                taken += n;
            }
        }
        return taken;
    }

    /** Cloned plain (no-meta) items from owned chests for cost calculation. */
    static List<ItemStack> plainItems(List<Inventory> chests) {
        List<ItemStack> out = new ArrayList<>();
        for (Inventory inv : chests) {
            for (ItemStack stack : inv.getContents()) {
                if (stack != null && !stack.isEmpty() && !stack.hasItemMeta()) {
                    out.add(stack.clone());
                }
            }
        }
        return out;
    }

    static int countInArrays(List<ItemStack[]> inventories, Predicate<ItemStack> matcher) {
        int total = 0;
        for (ItemStack[] arr : inventories) {
            total += countInArray(arr, matcher);
        }
        return total;
    }

    static int countInArray(ItemStack[] contents, Predicate<ItemStack> matcher) {
        int sum = 0;
        for (ItemStack stack : contents) {
            if (stack != null && !stack.isEmpty() && matcher.test(stack)) {
                sum += stack.getAmount();
            }
        }
        return sum;
    }

    static int takeFromArrays(List<ItemStack[]> inventories, Predicate<ItemStack> matcher, int amount) {
        int taken = 0;
        for (ItemStack[] arr : inventories) {
            if (taken >= amount) {
                break;
            }
            taken += takeFromArray(arr, matcher, amount - taken);
        }
        return taken;
    }

    static int takeFromArray(ItemStack[] contents, Predicate<ItemStack> matcher, int amount) {
        int taken = 0;
        for (int i = 0; i < contents.length && taken < amount; i++) {
            ItemStack stack = contents[i];
            if (stack != null && !stack.isEmpty() && matcher.test(stack)) {
                int n = Math.min(stack.getAmount(), amount - taken);
                int next = stack.getAmount() - n;
                if (next <= 0) {
                    contents[i] = null;
                } else {
                    stack.setAmount(next);
                }
                taken += n;
            }
        }
        return taken;
    }
}
