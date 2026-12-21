package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.GlowItemFrame;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Painting;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/** Takes a standing building apart without losing anything: its blocks, what its chests hold, its pictures. */
final class CivsSalvage {

    private CivsSalvage() {
    }

    /**
     * Blocks of the building in {@code box}, and of its roof or porch that reach further out up to {@code limit}.
     * {@code level} is the ground around it; under that only what somebody placed counts.
     */
    static Set<Pos> blocks(World world, Rect box, int bottom, int top, int level, Rect limit, Predicate<Block> keep) {
        Set<Pos> out = new LinkedHashSet<>();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int z = box.minZ(); z <= box.maxZ(); z++) {
                for (int y = bottom; y <= top; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (built(b, level) && !keep.test(b)) {
                        out.add(new Pos(x, y, z));
                    }
                }
            }
        }
        Deque<Pos> queue = new ArrayDeque<>(out);
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                Pos n = new Pos(p.x() + d[0], p.y() + d[1], p.z() + d[2]);
                if (n.y() <= level || n.y() > top + 6 || n.x() < limit.minX() || n.x() > limit.maxX()
                        || n.z() < limit.minZ() || n.z() > limit.maxZ() || out.contains(n)) {
                    continue;
                }
                Block b = world.getBlockAt(n.x(), n.y(), n.z());
                if (built(b, level) && !ObraItems.natural(b.getType()) && !keep.test(b)) {
                    out.add(n);
                    queue.add(n);
                }
            }
        }
        return out;
    }

    private static boolean built(Block b, int level) {
        Material m = b.getType();
        if (m.isAir() || b.isLiquid() || Tag.REPLACEABLE.isTagged(m)) {
            return false;
        }
        return b.getY() > level || !ObraItems.natural(m);
    }

    /** What the blocks are worth as items, without what is stored in them. */
    static List<ItemStack> drops(World world, Collection<Pos> blocks) {
        ItemStack tool = new ItemStack(Material.NETHERITE_PICKAXE);
        tool.addUnsafeEnchantment(Enchantment.SILK_TOUCH, 1);
        List<ItemStack> out = new ArrayList<>();
        for (Pos p : blocks) {
            for (ItemStack drop : world.getBlockAt(p.x(), p.y(), p.z()).getDrops(tool)) {
                add(out, drop);
            }
        }
        return out;
    }

    /** Empties the chests, furnaces and the like. */
    static List<ItemStack> contents(World world, Collection<Pos> blocks) {
        List<ItemStack> out = new ArrayList<>();
        for (Pos p : blocks) {
            Block b = world.getBlockAt(p.x(), p.y(), p.z());
            if (b.getState(false) instanceof InventoryHolder holder && !Tag.SHULKER_BOXES.isTagged(b.getType())) {
                Inventory inventory = holder instanceof Chest chest ? chest.getBlockInventory() // not the other half
                        : holder.getInventory();
                Arrays.stream(inventory.getContents()).filter(Objects::nonNull).filter(i -> !i.isEmpty())
                        .map(ItemStack::clone).forEach(i -> add(out, i));
                inventory.clear();
            }
        }
        return out;
    }

    /** Pictures, frames and armour stands hanging around in the building; they are removed. */
    static List<ItemStack> ornaments(World world, Rect box, int bottom, int top) {
        List<ItemStack> out = new ArrayList<>();
        for (Entity e : world.getNearbyEntities(new BoundingBox(box.minX(), bottom, box.minZ(), box.maxX() + 1,
                top + 1, box.maxZ() + 1))) {
            if (e instanceof ItemFrame frame) {
                add(out, frame.getItem());
                add(out, new ItemStack(frame instanceof GlowItemFrame ? Material.GLOW_ITEM_FRAME
                        : Material.ITEM_FRAME));
            } else if (e instanceof Painting) {
                add(out, new ItemStack(Material.PAINTING));
            } else if (e instanceof ArmorStand stand && stand.isVisible() && !stand.isMarker()) {
                Arrays.stream(stand.getEquipment().getArmorContents()).filter(Objects::nonNull)
                        .forEach(i -> add(out, i));
                add(out, stand.getEquipment().getItemInMainHand());
                add(out, stand.getEquipment().getItemInOffHand());
                add(out, new ItemStack(Material.ARMOR_STAND));
            } else {
                continue;
            }
            e.remove();
        }
        return out;
    }

    /** Piles equal things together, never past a full stack. */
    static void add(List<ItemStack> piles, ItemStack more) {
        if (more == null || more.isEmpty()) {
            return;
        }
        int left = more.getAmount();
        for (ItemStack pile : piles) {
            int room = pile.isSimilar(more) ? pile.getMaxStackSize() - pile.getAmount() : 0;
            int n = Math.min(room, left);
            if (n > 0) {
                pile.setAmount(pile.getAmount() + n);
                left -= n;
            }
        }
        while (left > 0) {
            int n = Math.min(left, more.getMaxStackSize());
            piles.add(more.asQuantity(n));
            left -= n;
        }
    }

    /** Median height of the free ground right outside the building. */
    static int groundAround(ObraTerrain terrain, Rect box, Location middle) {
        List<Integer> heights = new ArrayList<>();
        Rect ring = box.grow(1);
        for (int x = ring.minX(); x <= ring.maxX(); x++) {
            for (int z = ring.minZ(); z <= ring.maxZ(); z++) {
                boolean edge = x == ring.minX() || x == ring.maxX() || z == ring.minZ() || z == ring.maxZ();
                if (edge && !terrain.taken(x, z)) {
                    heights.add(terrain.surface(x, z));
                }
            }
        }
        heights.sort(null);
        return heights.isEmpty() ? middle.getBlockY() - 1 : heights.get(heights.size() / 2);
    }
}
