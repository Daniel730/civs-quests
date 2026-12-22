package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Levels the ground under a building with a smooth apron around it, and computes the natural blocks
 * excavated during terraforming so they can be returned to the player without creating dupes.
 */
final class ObraTerraform {

    static final int MARGIN = 4;
    static final int MAX_SPREAD = 14;
    static final int MAX_FILL_DEPTH = 14;

    record Drop(Material material, int amount) {
    }

    record Plan(Map<Pos, String> blocks, int filledDirt, Map<Long, Integer> targetHeights) {
        boolean isEmpty() {
            return blocks.isEmpty();
        }

        ObraModel toModel() {
            return ObraGrid.model(List.of(blocks));
        }
    }

    private ObraTerraform() {
    }

    static long columnKey(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    static int columnX(long key) {
        return (int) (key >> 32);
    }

    static int columnZ(long key) {
        return (int) key;
    }

    /**
     * Plans cuts and fills across {@code footprint} grown by {@code margin}.
     * Inside the footprint every free column is leveled to {@code groundY}; outside it blends at a 1:1 slope.
     */
    static Plan plan(Rect footprint, int groundY, ObraTerrain terrain, int margin, int clearAbove) {
        return plan(footprint, groundY, terrain, margin, clearAbove, false);
    }

    /**
     * Plans cuts and fills across {@code footprint}. When {@code preserveCeiling} is true (mountain, ravine,
     * or cave), only {@code [groundY + 1 .. groundY + clearAbove]} is excavated so the natural roof remains intact.
     */
    static Plan plan(Rect footprint, int groundY, ObraTerrain terrain, int margin, int clearAbove,
                     boolean preserveCeiling) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        Map<Long, Integer> targetHeights = new LinkedHashMap<>();
        int filledDirt = 0;

        int span = Math.max(footprint.maxX() - footprint.minX(), footprint.maxZ() - footprint.minZ());
        int effMargin = preserveCeiling
                ? Math.min(2, margin)
                : Math.min(margin, Math.max(1, span / 2 + 1));

        for (int x = footprint.minX() - effMargin; x <= footprint.maxX() + effMargin; x++) {
            for (int z = footprint.minZ() - effMargin; z <= footprint.maxZ() + effMargin; z++) {
                if (!terrain.inside(x, z) || terrain.taken(x, z)) {
                    continue;
                }
                int dx = Math.max(0, Math.max(footprint.minX() - x, x - footprint.maxX()));
                int dz = Math.max(0, Math.max(footprint.minZ() - z, z - footprint.maxZ()));
                int d = Math.max(dx, dz);

                int natSurface = terrain.surface(x, z);
                int natFloor = terrain.floor(x, z);
                boolean changed = false;

                if (preserveCeiling) {
                    int cutTop = groundY + (d == 0 ? clearAbove : Math.min(4, clearAbove));
                    for (int y = groundY + 1; y <= cutTop; y++) {
                        blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                    }
                    changed = true;
                    if (natFloor < groundY) {
                        int bottom = Math.max(natFloor + 1, groundY - MAX_FILL_DEPTH);
                        for (int y = bottom; y <= groundY; y++) {
                            blocks.put(new Pos(x, y, z), d > 0 ? "stone" : "dirt");
                            if (d == 0) {
                                filledDirt++;
                            }
                        }
                    }
                    targetHeights.put(columnKey(x, z), groundY);
                    continue;
                }

                int targetY = (d == 0) ? groundY : Math.clamp(natSurface, groundY - d, groundY + d);
                if (natSurface > targetY) {
                    int top = Math.max(natSurface + 4, d == 0 ? groundY + clearAbove : natSurface + 4);
                    for (int y = targetY + 1; y <= top; y++) {
                        blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                    }
                    if (d > 0) {
                        blocks.put(new Pos(x, targetY, z), "grass_block");
                    }
                    changed = true;
                }

                if (natFloor < targetY) {
                    int bottom = Math.max(natFloor + 1, targetY - MAX_FILL_DEPTH);
                    for (int y = bottom; y <= targetY; y++) {
                        blocks.put(new Pos(x, y, z), (d > 0 && y == targetY) ? "grass_block" : "dirt");
                        filledDirt++;
                    }
                    changed = true;
                }

                if (changed) {
                    targetHeights.put(columnKey(x, z), targetY);
                }
            }
        }
        return new Plan(blocks, filledDirt, targetHeights);
    }

    /**
     * When {@code preserveCeiling} is true, inspects 3D world blocks directly inside
     * {@code [groundY - MAX_FILL_DEPTH .. groundY + clearAbove]} so natural roofs above mountains/ravines
     * are preserved untouched and only solid natural blocks inside the building volume are excavated.
     */
    static Plan planInWorld(Rect footprint, int groundY, World world, ObraTerrain terrain, int margin,
                            int clearAbove, boolean preserveCeiling, Predicate<Block> replaceable) {
        if (!preserveCeiling || world == null) {
            return plan(footprint, groundY, terrain, margin, clearAbove, preserveCeiling);
        }
        Map<Pos, String> blocks = new LinkedHashMap<>();
        Map<Long, Integer> targetHeights = new LinkedHashMap<>();
        int filledDirt = 0;
        int effMargin = Math.min(2, margin);

        for (int x = footprint.minX() - effMargin; x <= footprint.maxX() + effMargin; x++) {
            for (int z = footprint.minZ() - effMargin; z <= footprint.maxZ() + effMargin; z++) {
                if (!terrain.inside(x, z) || terrain.taken(x, z)) {
                    continue;
                }
                int dx = Math.max(0, Math.max(footprint.minX() - x, x - footprint.maxX()));
                int dz = Math.max(0, Math.max(footprint.minZ() - z, z - footprint.maxZ()));
                int d = Math.max(dx, dz);
                boolean changed = false;

                int cutTop = groundY + (d == 0 ? clearAbove : Math.min(4, clearAbove));
                for (int y = groundY + 1; y <= cutTop; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (!b.getType().isAir() && replaceable.test(b)) {
                        blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                        changed = true;
                    }
                }

                for (int y = groundY; y >= groundY - MAX_FILL_DEPTH; y--) {
                    Block b = world.getBlockAt(x, y, z);
                    if (!b.getType().isAir() && !b.isLiquid()) {
                        break;
                    }
                    if (replaceable.test(b)) {
                        blocks.put(new Pos(x, y, z), d > 0 ? "stone" : "dirt");
                        if (d == 0) {
                            filledDirt++;
                        }
                        changed = true;
                    }
                }

                if (changed) {
                    targetHeights.put(columnKey(x, z), groundY);
                }
            }
        }
        return new Plan(blocks, filledDirt, targetHeights);
    }

    /** Maps a natural excavated block to its survival drop, or null when nothing should be returned. */
    static Drop excavatedDrop(Material m) {
        if (m == null) {
            return null;
        }
        return switch (m) {
            case GRASS_BLOCK, DIRT, COARSE_DIRT, ROOTED_DIRT, PODZOL, MYCELIUM, DIRT_PATH ->
                    new Drop(Material.DIRT, 1);
            case MUD -> new Drop(Material.MUD, 1);
            case STONE -> new Drop(Material.COBBLESTONE, 1);
            case DEEPSLATE -> new Drop(Material.COBBLED_DEEPSLATE, 1);
            case CLAY -> new Drop(Material.CLAY_BALL, 4);
            case COAL_ORE, DEEPSLATE_COAL_ORE -> new Drop(Material.COAL, 1);
            case IRON_ORE, DEEPSLATE_IRON_ORE -> new Drop(Material.RAW_IRON, 1);
            case COPPER_ORE, DEEPSLATE_COPPER_ORE -> new Drop(Material.RAW_COPPER, 1);
            case GOLD_ORE, DEEPSLATE_GOLD_ORE -> new Drop(Material.RAW_GOLD, 1);
            case LAPIS_ORE, DEEPSLATE_LAPIS_ORE -> new Drop(Material.LAPIS_LAZULI, 1);
            case REDSTONE_ORE, DEEPSLATE_REDSTONE_ORE -> new Drop(Material.REDSTONE, 1);
            case DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE -> new Drop(Material.DIAMOND, 1);
            case EMERALD_ORE, DEEPSLATE_EMERALD_ORE -> new Drop(Material.EMERALD, 1);
            case ANDESITE, DIORITE, GRANITE, TUFF, CALCITE,
                 SAND, RED_SAND, GRAVEL, SANDSTONE, RED_SANDSTONE,
                 SNOW_BLOCK, MOSS_BLOCK -> new Drop(m, 1);
            default -> {
                String n = m.name();
                boolean isLog = (Tag.LOGS != null && Tag.LOGS.isTagged(m))
                        || n.endsWith("_LOG") || n.endsWith("_WOOD") || n.endsWith("_STEM") || n.endsWith("_HYPHAE");
                boolean isTerracotta = (Tag.TERRACOTTA != null && Tag.TERRACOTTA.isTagged(m))
                        || n.equals("TERRACOTTA") || n.endsWith("_TERRACOTTA");
                yield (isLog || isTerracotta) ? new Drop(m, 1) : null;
            }
        };
    }

    /** Offsets filled dirt against excavated dirt so terraforming never creates extra dirt. */
    static Map<Material, Integer> netExcavatedAmounts(Map<Material, Integer> rawExcavated, int filledDirt) {
        Map<Material, Integer> net = new LinkedHashMap<>();
        rawExcavated.forEach((mat, count) -> {
            if (count == null || count <= 0) {
                return;
            }
            if (mat == Material.DIRT) {
                int remaining = Math.max(0, count - Math.max(0, filledDirt));
                if (remaining > 0) {
                    net.put(mat, remaining);
                }
            } else {
                net.put(mat, count);
            }
        });
        return net;
    }

    /**
     * Collects drops for blocks that will actually be excavated or replaced in {@code world},
     * subtracting {@code filledDirt} from dirt drops.
     */
    static List<ItemStack> collectExcavatedDrops(World world, Map<Pos, String> changes, int filledDirt,
                                                 Predicate<Block> allowed) {
        Map<Material, Integer> raw = new LinkedHashMap<>();
        for (Map.Entry<Pos, String> entry : changes.entrySet()) {
            Pos p = entry.getKey();
            Block b = world.getBlockAt(p.x(), p.y(), p.z());
            if (b.getType().isAir() || b.isLiquid() || !allowed.test(b)) {
                continue;
            }
            String nextName = baseMaterialName(entry.getValue());
            String currentName = b.getType().name().toLowerCase(Locale.ROOT);
            if (!nextName.equals("air") && nextName.equals(currentName)) {
                continue;
            }
            Drop drop = excavatedDrop(b.getType());
            if (drop != null) {
                raw.merge(drop.material(), drop.amount(), Integer::sum);
            }
        }
        List<ItemStack> out = new ArrayList<>();
        netExcavatedAmounts(raw, filledDirt).forEach((mat, count) -> CivsSalvage.add(out, new ItemStack(mat, count)));
        return out;
    }

    private static String baseMaterialName(String state) {
        String s = state.startsWith("minecraft:") ? state.substring("minecraft:".length()) : state;
        int bracket = s.indexOf('[');
        return (bracket < 0 ? s : s.substring(0, bracket)).toLowerCase(Locale.ROOT);
    }
}
