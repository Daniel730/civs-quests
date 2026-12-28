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
    static final int ANY_SIDE = -1;
    /** Rock left over a building in a hill has to be this thick. */
    static final int ROOF = 3;
    private static final int LANE = 2;         // columns on each side of the way to the door
    private static final int SOIL = 3;         // cuts and fills no deeper than this get grass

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
     * Only the footprint is leveled to {@code groundY}. Around it a gentle slope blends in, and where the hill is too
     * high or falls away too deep for that it stays as it is: the building leans on the rock or shows its foundation.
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
        return plan(footprint, groundY, terrain, margin, clearAbove, preserveCeiling, ANY_SIDE);
    }

    /** {@code front}: quarter turns of the side with the door, where the ground is always made walkable. */
    static Plan plan(Rect footprint, int groundY, ObraTerrain terrain, int margin, int clearAbove,
                     boolean preserveCeiling, int front) {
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
                if (!preserveCeiling && d > 0 && Math.hypot(dx, dz) > effMargin + 0.5) {
                    continue; // rounded organic apron instead of sharp rectangular box cuts
                }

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

                int targetY = d == 0 ? groundY : slope(footprint, groundY, terrain, effMargin, front, x, z);
                int recordedY = targetY;
                boolean soil = Math.abs(natSurface - targetY) <= SOIL;
                if (natSurface > targetY) {
                    boolean roof = d == 0 && natSurface > groundY + clearAbove + ROOF;
                    int top = roof ? groundY + Math.min(mouth(0, 0, x, z, clearAbove), natSurface - groundY - ROOF) : Math.max(natSurface + 4, d == 0 ? groundY + clearAbove : 0);
                    for (int y = targetY + 1; y <= top; y++) {
                        blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                    }
                    if (d > 0) {
                        if (soil) {
                            blocks.put(new Pos(x, targetY, z), "grass_block");
                        } else {
                            // Deep cut margin gets textured mossy/stone retaining strata instead of a sterile flat cut.
                            blocks.put(new Pos(x, targetY, z), wall(x, targetY, z));
                        }
                        int maxAdj = targetY;
                        for (int[] step : ObraGrid.STEP) {
                            int nx = x + step[0];
                            int nz = z + step[1];
                            if (terrain.inside(nx, nz) && !terrain.taken(nx, nz)) {
                                maxAdj = Math.max(maxAdj, neighborHeight(footprint, groundY, terrain, effMargin, front, nx, nz));
                            }
                        }
                        if (!inFrontLane(footprint, front, x, z) && maxAdj - targetY >= 2) {
                            int cladTop = Math.min(Math.min(natSurface, maxAdj - 1),
                                    Math.min(targetY + 6, groundY + 2 * d));
                            for (int y = targetY + 1; y <= cladTop; y++) {
                                blocks.put(new Pos(x, y, z), wall(x, y, z));
                            }
                            recordedY = Math.max(recordedY, cladTop);
                        }
                    }
                    changed = true;
                }

                int niche = d > 0 && targetY == natSurface ? mouth(dx, dz, x, z, clearAbove) : 0;
                if (niche > 0 && natSurface > groundY + niche + ROOF) {
                    for (int y = groundY + 1; y <= groundY + niche; y++) {
                        blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                    }
                }

                if (natFloor < targetY) {
                    int open = targetY; // the foundation shows above this height
                    for (int[] step : ObraGrid.STEP) {
                        int nx = x + step[0];
                        int nz = z + step[1];
                        if (!terrain.inside(nx, nz) || terrain.taken(nx, nz) || (d == 0 && inside(footprint, nx, nz))) {
                            continue;
                        }
                        open = Math.min(open, neighborHeight(footprint, groundY, terrain, effMargin, front, nx, nz));
                    }
                    int bottom = Math.max(natFloor + 1, targetY - MAX_FILL_DEPTH);
                    for (int y = bottom; y <= targetY; y++) {
                        boolean shows = y > open;
                        blocks.put(new Pos(x, y, z), d > 0 && y == targetY ? "grass_block" : shows ? wall(x, y, z)
                                : "dirt");
                        filledDirt += shows ? 0 : 1;
                    }
                    changed = true;
                }

                if (changed) {
                    targetHeights.put(columnKey(x, z), recordedY);
                }
            }
        }
        return new Plan(blocks, filledDirt, targetHeights);
    }

    private static boolean inside(Rect r, int x, int z) {
        return x >= r.minX() && x <= r.maxX() && z >= r.minZ() && z <= r.maxZ();
    }

    private static boolean inFrontLane(Rect r, int front, int x, int z) {
        if (front == ANY_SIDE) {
            return false;
        }
        int[] out = ObraGrid.STEP[Math.floorMod(front, 4)];
        int dx = x < r.minX() ? x - r.minX() : Math.max(0, x - r.maxX());
        int dz = z < r.minZ() ? z - r.minZ() : Math.max(0, z - r.maxZ());
        int beside = out[0] == 0 ? 2 * x - r.minX() - r.maxX() : 2 * z - r.minZ() - r.maxZ();
        return out[0] * dx + out[1] * dz > 0 && (out[0] == 0 ? dx : dz) == 0 && Math.abs(beside) <= 2 * LANE;
    }

    private static int neighborHeight(Rect footprint, int groundY, ObraTerrain terrain, int effMargin, int front,
                                      int nx, int nz) {
        if (inside(footprint, nx, nz)) {
            return groundY;
        }
        int ndx = Math.max(0, Math.max(footprint.minX() - nx, nx - footprint.maxX()));
        int ndz = Math.max(0, Math.max(footprint.minZ() - nz, nz - footprint.maxZ()));
        if (Math.hypot(ndx, ndz) > effMargin + 0.5) {
            return terrain.surface(nx, nz);
        }
        return slope(footprint, groundY, terrain, effMargin, front, nx, nz);
    }

    private static String wall(int x, int y, int z) {
        return switch (Math.floorMod(x * 31 + y * 17 + z * 13, 7)) {
            case 0 -> "mossy_cobblestone";
            case 1, 2 -> "andesite";
            default -> "cobblestone";
        };
    }

    /** Height of a column next to the footprint once the building stands. */
    private static int slope(Rect r, int groundY, ObraTerrain terrain, int margin, int front, int x, int z) {
        int here = terrain.surface(x, z);
        int dx = x < r.minX() ? x - r.minX() : Math.max(0, x - r.maxX());
        int dz = z < r.minZ() ? z - r.minZ() : Math.max(0, z - r.maxZ());
        int d = Math.max(Math.abs(dx), Math.abs(dz));
        if (d > margin) {
            return here;
        }
        if (front != ANY_SIDE) {
            int[] out = ObraGrid.STEP[Math.floorMod(front, 4)];
            if (out[0] * dx + out[1] * dz > 0 && (out[0] == 0 ? dx : dz) == 0) {
                int free = Math.max(0, d <= 2 ? 0 : round(d - 2, x, z)); // room to step out of the door
                int beside = out[0] == 0 ? 2 * x - r.minX() - r.maxX() : 2 * z - r.minZ() - r.maxZ();
                int fall = d > 1 && Math.abs(beside) > 2 * LANE ? 2 * round(d - 0.5, x, z) : free; // only a lane is level
                return Math.clamp(here, groundY - Math.max(free, fall), groundY + free);
            }
        }
        int ox = dx == 0 ? x : dx < 0 ? r.minX() - margin - 1 : r.maxX() + margin + 1;
        int oz = dz == 0 ? z : dz < 0 ? r.minZ() - margin - 1 : r.maxZ() + margin + 1;
        int rise = Math.max(Math.abs(terrain.surface(ox, oz) - groundY), Math.abs(here - groundY) - d);
        if (rise > 2 * margin + 1) {
            return here;
        }
        int far = round(Math.hypot(dx, dz), x, z);
        int most = rise > margin + 1 ? Math.max(1, 2 * far) : far;
        return Math.clamp(here, groundY - most, groundY + most);
    }

    /** Height of the room to dig in a hill around a building, lower towards the uneven edge; 0 beyond it. */
    private static int mouth(int dx, int dz, int x, int z, int clearAbove) {
        double wild = ObraNature.noise(x, z, 3, 7);
        if (dx == 0 && dz == 0) {
            return clearAbove + (int) Math.round(4 * wild * wild);
        }
        double far = Math.hypot(dx, dz) + 2 * wild - 1;
        return far > 2.4 || Math.max(dx, dz) > 3 ? 0 : Math.max(3, (int) Math.round(clearAbove * (1 - far * 0.3)));
    }

    /** A distance that wavers, so that slopes have no straight edges. */
    private static int round(double far, int x, int z) {
        return Math.max(0, (int) Math.round(far + 2.4 * ObraNature.noise(x, z, 3, 6) - 1.2));
    }

    /**
     * Blocks of hill that go away or have to be brought for a building there, by column of its footprint: 0 on level
     * ground. A tall hill over it only loses the room for the building.
     */
    static double earth(Rect r, int groundY, ObraTerrain terrain, int clearAbove) {
        long sum = 0;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                int over = terrain.surface(x, z) - groundY;
                sum += over > clearAbove + ROOF ? clearAbove / 3 : Math.min(Math.abs(over), MAX_FILL_DEPTH);
            }
        }
        return (double) sum / ((r.maxX() - r.minX() + 1) * (r.maxZ() - r.minZ() + 1));
    }

    /**
     * When {@code preserveCeiling} is true, inspects 3D world blocks directly inside
     * {@code [groundY - MAX_FILL_DEPTH .. groundY + clearAbove]} so natural roofs above mountains/ravines
     * are preserved untouched and only solid natural blocks inside the building volume are excavated.
     */
    static Plan planInWorld(Rect footprint, int groundY, World world, ObraTerrain terrain, int margin,
                            int clearAbove, boolean preserveCeiling, int front, Predicate<Block> replaceable) {
        if (terrain.deck(footprint)) {
            return new Plan(Map.of(), 0, Map.of()); // an upper floor keeps its shape, and what is under it stays
        }
        if (!preserveCeiling || world == null) {
            return plan(footprint, groundY, terrain, margin, clearAbove, preserveCeiling, front);
        }
        Map<Pos, String> blocks = new LinkedHashMap<>();
        Map<Long, Integer> targetHeights = new LinkedHashMap<>();
        int filledDirt = 0;
        int effMargin = Math.min(3, margin);

        for (int x = footprint.minX() - effMargin; x <= footprint.maxX() + effMargin; x++) {
            for (int z = footprint.minZ() - effMargin; z <= footprint.maxZ() + effMargin; z++) {
                if (!terrain.inside(x, z) || terrain.taken(x, z)) {
                    continue;
                }
                int dx = Math.max(0, Math.max(footprint.minX() - x, x - footprint.maxX()));
                int dz = Math.max(0, Math.max(footprint.minZ() - z, z - footprint.maxZ()));
                int d = Math.max(dx, dz);
                if (!preserveCeiling && d > 0 && Math.hypot(dx, dz) > effMargin + 0.5) {
                    continue; // rounded organic apron instead of sharp rectangular box cuts
                }
                boolean changed = false;

                int open = mouth(dx, dz, x, z, clearAbove);
                if (open == 0) {
                    continue;
                }
                int cutTop = groundY + open;
                for (int y = groundY + 1; y <= cutTop; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    if (!b.getType().isAir() && replaceable.test(b)) {
                        blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                        changed = true;
                    }
                }

                for (int y = groundY; y >= groundY - MAX_FILL_DEPTH && d <= 1; y--) {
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
