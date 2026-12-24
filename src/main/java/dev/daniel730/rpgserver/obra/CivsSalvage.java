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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** Takes a standing building apart without losing anything: its blocks, what its chests hold, its pictures. */
final class CivsSalvage {

    /** How far above its Civs box a building is followed. */
    private static final int TALLEST = 48;

    private CivsSalvage() {
    }

    /**
     * Blocks and pools of the building in {@code box}, and what belongs to it around the box: whatever stands on
     * it, its cellar down to {@code bottom}, and a roof or porch that reaches further out up to {@code limit}.
     * {@code level} is the ground around it. Trees and hills next to the building stay.
     */
    static Set<Pos> blocks(World world, Rect box, int bottom, int top, int level, Rect limit, Predicate<Block> keep) {
        Set<Pos> out = new LinkedHashSet<>();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int z = box.minZ(); z <= box.maxZ(); z++) {
                for (int y = level; y <= top; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if ((b.isLiquid() || y > level && solid(b)) && !keep.test(b)) {
                        out.add(new Pos(x, y, z));
                    }
                }
            }
        }
        int highest = Math.min(top + TALLEST, world.getMaxHeight() - 1);
        Set<Pos> beside = new LinkedHashSet<>(); // could be a beam of the building or somebody's tree
        Deque<Pos> queue = new ArrayDeque<>(out);
        while (true) {
            while (!queue.isEmpty()) {
                Pos p = queue.poll();
                for (Pos n : around(p)) {
                    boolean foot = n.y() == level && n.x() == p.x() && n.z() == p.z(); // of a wall outside the box
                    Rect reach = n.y() > level || foot ? limit : box;
                    if (n.y() < bottom || n.y() > highest || !inside(reach, n) || out.contains(n)) {
                        continue;
                    }
                    Block b = world.getBlockAt(n.x(), n.y(), n.z());
                    boolean over = n.y() > level && inside(box, n);
                    if (!solid(b) && !(over && b.isLiquid()) || keep.test(b)) {
                        continue;
                    }
                    if (over || !(n.y() < level ? ObraItems.earth(b.getType()) : ObraItems.natural(b.getType()))) {
                        out.add(n);
                        queue.add(n);
                    } else if (n.y() > level) {
                        beside.add(n);
                    }
                }
            }
            beside.removeAll(out);
            while (!beside.isEmpty() && queue.isEmpty()) {
                Set<Pos> piece = hanging(world, beside.iterator().next(), level, limit, out);
                beside.removeAll(piece);
                if (piece.stream().allMatch(p -> p.y() > level + 1 && inside(limit, p))) {
                    out.addAll(piece);
                    queue.addAll(piece);
                }
            }
            if (queue.isEmpty()) {
                return out;
            }
        }
    }

    /** Logs, leaves, sandstone and the like that hold together, followed one block past {@code limit}. */
    private static Set<Pos> hanging(World world, Pos from, int level, Rect limit, Set<Pos> known) {
        Set<Pos> out = new LinkedHashSet<>(Set.of(from));
        Deque<Pos> queue = new ArrayDeque<>(out);
        while (!queue.isEmpty()) {
            for (Pos n : around(queue.poll())) {
                Block b = world.getBlockAt(n.x(), n.y(), n.z());
                if (n.y() > level && inside(limit.grow(1), n) && !known.contains(n) && solid(b)
                        && ObraItems.natural(b.getType()) && out.add(n)) {
                    queue.add(n);
                }
            }
        }
        return out;
    }

    /** Corners too: a stepped roof often holds together by its edges only. */
    static List<Pos> around(Pos p) {
        List<Pos> out = new ArrayList<>(26);
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (x != 0 || y != 0 || z != 0) {
                        out.add(new Pos(p.x() + x, p.y() + y, p.z() + z));
                    }
                }
            }
        }
        return out;
    }

    private static boolean inside(Rect r, Pos p) {
        return p.x() >= r.minX() && p.x() <= r.maxX() && p.z() >= r.minZ() && p.z() <= r.maxZ();
    }

    private static final Set<String> SOIL = Set.of("dirt", "grass_block", "coarse_dirt", "rooted_dirt", "farmland",
            "dirt_path", "podzol", "mycelium");
    private static final Set<String> WILD = Set.of("air", "cave_air", "short_grass", "tall_grass", "fern",
            "large_fern", "snow", "vine", "water", "leaf_litter", "brown_mushroom", "red_mushroom");

    /**
     * Whether somebody changed the building since it was built. Grass that spread, snow and copper that got old do
     * not count, nor does the block that marks it in Civs.
     */
    static boolean altered(Map<Pos, String> model, Pos mark, Function<Pos, String> now) {
        return model.entrySet().stream().anyMatch(e -> !e.getKey().equals(mark)
                && !same(ObraGrid.name(e.getValue()), now.apply(e.getKey())));
    }

    /** Items of the utility blocks in {@code model} that are gone from the world; those drop when broken. */
    static Map<Material, Integer> kept(Map<Pos, String> model, Pos mark, Function<Pos, Material> now) {
        Map<Material, Integer> out = new HashMap<>();
        model.forEach((pos, state) -> {
            Material was = Material.matchMaterial(ObraGrid.name(state));
            if (was == null || pos.equals(mark) || !ObraItems.isUtilityDrop(was) || was.name().endsWith("_LEAVES")
                    || state.contains("part=foot") || stands(was, now.apply(pos))) {
                return;
            }
            out.merge(switch (was) {
                case WALL_TORCH -> Material.TORCH;
                case SOUL_WALL_TORCH -> Material.SOUL_TORCH;
                default -> was;
            }, 1, Integer::sum);
        });
        return out;
    }

    private static boolean stands(Material was, Material is) {
        return was == is || was == Material.CAULDRON && is.name().endsWith("_CAULDRON"); // somebody filled it
    }

    private static boolean same(String was, String is) {
        return was.equals(is) || SOIL.contains(was) && SOIL.contains(is) || WILD.contains(was) && WILD.contains(is)
                || (was.contains("copper") || was.endsWith("lightning_rod")) && aged(was).equals(aged(is));
    }

    private static String aged(String copper) {
        return copper.replaceFirst("^(waxed_)?(exposed_|weathered_|oxidized_)?", "").replace("copper_block", "copper");
    }

    private static boolean solid(Block b) {
        Material m = b.getType();
        return m == Material.VINE || !m.isAir() && !b.isLiquid() && !Tag.REPLACEABLE.isTagged(m)
                && m != Material.SPAWNER && m.getHardness() >= 0;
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
