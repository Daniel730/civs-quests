package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Cobblestone, slabs and stairs that people left on the ground in the open: old paths, which new ones replace. */
final class ObraPaving {

    private static final int AROUND = 3;  // columns that tell how high the ground is there
    private static final int MIXED = 4;   // how far from a stone the rest of the path is followed
    private static final int NEAR = 3;    // steps this close to a road are in its way

    /** One column; {@code step}: it helps people up a slope. */
    record Piece(int x, int z, boolean step, Map<Pos, String> blocks) {
    }

    private record Column(int x, int z, int base, int top, boolean full, boolean flat) {
    }

    private ObraPaving() {
    }

    /** Finds all of it in {@code land}, where the ground shows bare from now on. */
    static List<Piece> lift(ObraTerrain land, ObraNature.Blocks world) {
        Map<Long, Column> found = new LinkedHashMap<>();
        List<Piece> floatingPieces = new ArrayList<>();
        for (int x = land.x0; x < land.x0 + land.size; x++) {
            for (int z = land.z0; z < land.z0 + land.size; z++) {
                if (!land.paved(x, z)) {
                    continue;
                }
                int top = land.surface(x, z);
                int base = top;
                boolean topFlat = ObraItems.slabOrStair(world.at(x, top, z));
                while (top - base < AROUND && ObraItems.paving(world.at(x, base, z))) {
                    base--;
                }
                if (base < top && ground(world.at(x, base, z))) {
                    found.put(ObraTerraform.columnKey(x, z), new Column(x, z, base, top,
                            full(world.at(x, base + 1, z)), !full(world.at(x, top, z))));
                } else if (base < top && topFlat && stoneBase(world.at(x, base, z))) {
                    // Lift only the orphan slab/stair resting on top of stone masonry; keep the wall below intact.
                    floatingPieces.add(new Piece(x, z, false, Map.of(new Pos(x, top, z), ObraGrid.AIR)));
                    land.setGround(x, z, top - 1);
                } else if (base < top && isAir(world.at(x, base, z))) {
                    // Floating leftover paving/slab/stair right above bare ground (not a roof/taken building).
                    for (int probe = base - 1; probe >= base - 10; probe--) {
                        if (ground(world.at(x, probe, z))) {
                            Map<Pos, String> air = new LinkedHashMap<>();
                            for (int y = base + 1; y <= top; y++) {
                                air.put(new Pos(x, y, z), ObraGrid.AIR);
                            }
                            floatingPieces.add(new Piece(x, z, false, air));
                            break;
                        }
                    }
                }
            }
        }
        List<Piece> out = new ArrayList<>(floatingPieces);
        Map<Column, Integer> ground = new LinkedHashMap<>();
        for (Column c : found.values()) {
            int to = c.full && c.base + 1 <= level(land, found, c) ? c.base + 1 : c.base;
            if (c.top - to > 1 && !c.flat) {
                continue; // a wall
            }
            Map<Pos, String> blocks = new LinkedHashMap<>();
            for (int y = c.top; y > to; y--) {
                blocks.put(new Pos(c.x, y, c.z), ObraGrid.AIR);
            }
            if (to > c.base || world.at(c.x, to, c.z) == Material.DIRT) {
                blocks.put(new Pos(c.x, to, c.z), "grass_block");
            }
            boolean step = false;
            for (int[] d : ObraGrid.STEP) {
                Column beside = found.get(ObraTerraform.columnKey(c.x + d[0], c.z + d[1]));
                int height = beside != null ? beside.base + (beside.full ? 1 : 0) : land.surface(c.x + d[0], c.z + d[1]);
                step |= c.flat && land.open(c.x + d[0], c.z + d[1]) && height == to + 1;
            }
            out.add(new Piece(c.x, c.z, step, blocks));
            ground.put(c, to);
        }
        ground.forEach((c, y) -> land.setGround(c.x, c.z, y));
        out.addAll(mixed(land, ground.keySet(), world));
        return out;
    }

    /** The gravel and trodden earth between the stones of a path go with them. */
    private static List<Piece> mixed(ObraTerrain land, Set<Column> stones, ObraNature.Blocks world) {
        Set<Long> seen = new HashSet<>();
        stones.forEach(c -> seen.add(ObraTerraform.columnKey(c.x, c.z)));
        List<Piece> out = new ArrayList<>();
        List<Long> edge = new ArrayList<>(seen);
        for (int far = 0; far < MIXED; far++) {
            List<Long> next = new ArrayList<>();
            for (long column : edge) {
                for (int[] d : ObraGrid.STEP) {
                    int x = ObraTerraform.columnX(column) + d[0];
                    int z = ObraTerraform.columnZ(column) + d[1];
                    if (land.taken(x, z) || land.water(x, z) || !trodden(world.at(x, land.surface(x, z), z))
                            || !seen.add(ObraTerraform.columnKey(x, z))) {
                        continue;
                    }
                    next.add(ObraTerraform.columnKey(x, z));
                    out.add(new Piece(x, z, false, Map.of(new Pos(x, land.surface(x, z), z), "grass_block")));
                }
            }
            edge = next;
        }
        return out;
    }

    private static boolean trodden(Material m) {
        return m == Material.GRAVEL || m == Material.COARSE_DIRT || m == Material.DIRT_PATH;
    }

    /** What goes away with the new roads: near them everything; further out only what is no step, and {@code all}. */
    static Map<Pos, String> blocks(List<Piece> pieces, Set<Long> roads, boolean all) {
        Map<Pos, String> out = new LinkedHashMap<>();
        for (Piece p : pieces) {
            boolean near = false;
            for (int dx = -NEAR; dx <= NEAR; dx++) {
                for (int dz = -NEAR; dz <= NEAR; dz++) {
                    near |= roads.contains(ObraTerraform.columnKey(p.x + dx, p.z + dz));
                }
            }
            if (near || all) {
                out.putAll(p.blocks);
            }
        }
        return out;
    }

    /** Median height of the bare ground around, or of the paving when there is nothing else. */
    private static int level(ObraTerrain land, Map<Long, Column> found, Column c) {
        List<Integer> bare = new ArrayList<>();
        List<Integer> paved = new ArrayList<>();
        for (int x = c.x - AROUND; x <= c.x + AROUND; x++) {
            for (int z = c.z - AROUND; z <= c.z + AROUND; z++) {
                Column other = found.get(ObraTerraform.columnKey(x, z));
                if (other != null) {
                    paved.add(other.base + (other.full ? 1 : 0));
                } else if (land.open(x, z)) {
                    bare.add(land.surface(x, z));
                }
            }
        }
        List<Integer> heights = bare.size() < 3 ? paved : bare;
        heights.sort(null);
        return heights.get(heights.size() / 2);
    }

    private static boolean isAir(Material m) {
        return m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR;
    }

    private static boolean full(Material m) {
        return ObraItems.paving(m) && !ObraItems.slabOrStair(m);
    }

    private static boolean stoneBase(Material m) {
        return m == Material.COBBLESTONE || m == Material.MOSSY_COBBLESTONE;
    }

    private static boolean ground(Material m) {
        return switch (m) {
            case GRASS_BLOCK, DIRT, COARSE_DIRT, ROOTED_DIRT, PODZOL, MYCELIUM, DIRT_PATH, MUD, CLAY, SAND, GRAVEL,
                 STONE, ANDESITE, DIORITE, GRANITE, TUFF, DEEPSLATE -> true;
            default -> false;
        };
    }
}
