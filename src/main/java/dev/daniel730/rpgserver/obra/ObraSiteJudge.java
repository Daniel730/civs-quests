package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import org.bukkit.Bukkit;
import org.bukkit.Material;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Evaluates non-natural blocks inside a candidate building site outside protected Civs/Obra regions so the
 * Master Builder can remove loose scrap, paving, nerd poles, and unfinished rubble while preserving real,
 * finished player structures and anything containing containers, beds, workstations, or valuables.
 */
final class ObraSiteJudge {

    static final int MAX_SCAN = 80;
    static final int MIN_REAL_STRUCTURAL = 24;
    static final int MIN_COZY_STRUCTURAL = 12;
    /** Fences that, together with a gate, somebody put there to keep animals in. */
    static final int MIN_PEN = 6;

    private static final int[][] SIX = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    interface BlockLookup {
        Material at(int x, int y, int z);

        boolean protectedAt(int x, int y, int z);
    }

    enum Verdict {
        CLEAR,
        CLEAR_SCRAP,
        PROTECTED,
        KEEP_VALUABLE,
        KEEP_BUILD
    }

    record Report(Verdict verdict, Set<Pos> scrap, String reason) {
        boolean canBuild() {
            return verdict == Verdict.CLEAR || verdict == Verdict.CLEAR_SCRAP;
        }
    }

    private ObraSiteJudge() {
    }

    static boolean isValuable(Material m) {
        if (m == null) {
            return false;
        }
        String name = m.name();
        if (name.endsWith("_SHULKER_BOX") || name.endsWith("_BED") || name.endsWith("_SIGN")
                || name.endsWith("_HANGING_SIGN") || name.endsWith("_BANNER")) {
            return true;
        }
        return switch (m) {
            case CHEST, TRAPPED_CHEST, BARREL, ENDER_CHEST, HOPPER, DROPPER, DISPENSER,
                 FURNACE, BLAST_FURNACE, SMOKER, BREWING_STAND, DECORATED_POT, CHISELED_BOOKSHELF,
                 JUKEBOX, LECTERN, COMPOSTER, BEEHIVE, RESPAWN_ANCHOR, ENCHANTING_TABLE,
                 ANVIL, CHIPPED_ANVIL, DAMAGED_ANVIL, SMITHING_TABLE, GRINDSTONE, STONECUTTER,
                 LOOM, CARTOGRAPHY_TABLE, BEACON, BELL, CONDUIT, SPAWNER, END_PORTAL_FRAME,
                 DIAMOND_BLOCK, EMERALD_BLOCK, GOLD_BLOCK, IRON_BLOCK, NETHERITE_BLOCK,
                 ANCIENT_DEBRIS, OBSIDIAN, CRYING_OBSIDIAN -> true;
            default -> false;
        };
    }

    static boolean isArchitecturalDetail(Material m) {
        if (m == null) {
            return false;
        }
        String name = m.name();
        return name.endsWith("_DOOR") || name.endsWith("_TRAPDOOR") || name.endsWith("_GLASS_PANE")
                || name.endsWith("_STAINED_GLASS") || name.endsWith("_CARPET") || name.endsWith("_WOOL")
                || m == Material.GLASS || m == Material.LANTERN || m == Material.SOUL_LANTERN
                || m == Material.BOOKSHELF || m == Material.FLOWER_POT;
    }

    private static boolean isAir(Material m) {
        return m == null || m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR;
    }

    private static boolean hasRealServer() {
        try {
            if (Bukkit.getServer() == null) {
                return false;
            }
            io.papermc.paper.registry.RegistryAccess.registryAccess();
            return true;
        } catch (IllegalStateException | NoClassDefFoundError e) {
            return false;
        }
    }

    /** Safe in both live Paper runtime and pure JUnit tests (even when a test installed a mock Server). */
    static boolean isNatural(Material m) {
        return isNatural(m, hasRealServer());
    }

    private static boolean isNatural(Material m, boolean realServer) {
        if (isAir(m)) {
            return true;
        }
        if (realServer) {
            return ObraItems.natural(m);
        }
        String name = m.name();
        return m == Material.WATER || m == Material.LAVA || m == Material.GRASS_BLOCK || m == Material.DIRT
                || m == Material.COARSE_DIRT || m == Material.ROOTED_DIRT || m == Material.PODZOL
                || m == Material.MYCELIUM || m == Material.DIRT_PATH || m == Material.GRAVEL
                || m == Material.SAND || m == Material.RED_SAND || m == Material.STONE
                || m == Material.ANDESITE || m == Material.DIORITE || m == Material.GRANITE
                || m == Material.TUFF || m == Material.DEEPSLATE || m == Material.CLAY
                || m == Material.SNOW || m == Material.SNOW_BLOCK || m == Material.ICE
                || m == Material.SHORT_GRASS || m == Material.TALL_GRASS || m == Material.FERN
                || m == Material.DANDELION || m == Material.POPPY || m == Material.TORCH
                || m == Material.WALL_TORCH || m == Material.MUD || m == Material.MOSS_BLOCK
                || name.endsWith("_ORE") || name.endsWith("_LEAVES")
                || (name.endsWith("_LOG") && !ObraItems.worked(m));
    }

    static Report judge(Rect rect, int minY, int maxY, BlockLookup world) {
        boolean realServer = hasRealServer();
        Set<Pos> visited = new HashSet<>();
        Set<Pos> scrap = new LinkedHashSet<>();

        for (int x = rect.minX(); x <= rect.maxX(); x++) {
            for (int z = rect.minZ(); z <= rect.maxZ(); z++) {
                for (int y = minY; y <= maxY; y++) {
                    Material m = world.at(x, y, z);
                    if (isAir(m) || isNatural(m, realServer)) {
                        continue;
                    }
                    if (world.protectedAt(x, y, z)) {
                        return new Report(Verdict.PROTECTED, Set.of(),
                                "há outra construção/obra em " + x + ", " + y + ", " + z);
                    }
                    if (isValuable(m)) {
                        return new Report(Verdict.KEEP_VALUABLE, Set.of(),
                                "há " + friendlyName(m) + " de jogador em " + x + ", " + y + ", " + z);
                    }
                    Pos start = new Pos(x, y, z);
                    if (visited.contains(start)) {
                        continue;
                    }
                    Report comp = inspectComponent(start, rect, minY, maxY, world, visited, realServer);
                    if (!comp.canBuild()) {
                        return comp;
                    }
                    scrap.addAll(comp.scrap());
                }
            }
        }
        return scrap.isEmpty()
                ? new Report(Verdict.CLEAR, Set.of(), null)
                : new Report(Verdict.CLEAR_SCRAP, scrap, null);
    }

    /** Paving on the bare ground with nothing on it. */
    private static boolean laid(Pos p, BlockLookup world, boolean realServer) {
        Material below = world.at(p.x(), p.y() - 1, p.z());
        return ObraItems.paving(world.at(p.x(), p.y(), p.z())) && isAir(world.at(p.x(), p.y() + 1, p.z()))
                && !isAir(below) && isNatural(below, realServer);
    }

    private static Report inspectComponent(Pos start, Rect rect, int scanMinY, int scanMaxY,
                                           BlockLookup world, Set<Pos> visited, boolean realServer) {
        Deque<Pos> queue = new ArrayDeque<>();
        Set<Pos> component = new LinkedHashSet<>();
        Set<Material> structuralMats = new HashSet<>();
        queue.add(start);
        visited.add(start);
        component.add(start);

        int minX = start.x();
        int maxX = start.x();
        int minY = start.y();
        int maxY = start.y();
        int minZ = start.z();
        int maxZ = start.z();
        int structuralBlocks = 0;
        boolean hasDetail = false;
        boolean hitScanCap = false;
        boolean path = laid(start, world, realServer);

        while (!queue.isEmpty()) {
            Pos cur = queue.poll();
            Material m = world.at(cur.x(), cur.y(), cur.z());
            if (world.protectedAt(cur.x(), cur.y(), cur.z())) {
                return new Report(Verdict.PROTECTED, Set.of(),
                        "há outra construção/obra em " + cur.x() + ", " + cur.y() + ", " + cur.z());
            }
            if (isValuable(m)) {
                return new Report(Verdict.KEEP_VALUABLE, Set.of(),
                        "há " + friendlyName(m) + " de jogador em " + cur.x() + ", " + cur.y() + ", " + cur.z());
            }
            minX = Math.min(minX, cur.x());
            maxX = Math.max(maxX, cur.x());
            minY = Math.min(minY, cur.y());
            maxY = Math.max(maxY, cur.y());
            minZ = Math.min(minZ, cur.z());
            maxZ = Math.max(maxZ, cur.z());

            boolean detail = isArchitecturalDetail(m);
            hasDetail |= detail;
            boolean loose = ObraItems.loose(m);
            boolean paving = ObraItems.paving(m);
            if (!loose && !paving) {
                structuralBlocks++;
                structuralMats.add(m);
            }

            if (component.size() >= MAX_SCAN) {
                hitScanCap = true;
                continue;
            }
            for (int[] d : SIX) {
                int nx = cur.x() + d[0];
                int ny = cur.y() + d[1];
                int nz = cur.z() + d[2];
                Pos np = new Pos(nx, ny, nz);
                if (component.contains(np)) {
                    continue;
                }
                Material nm = world.at(nx, ny, nz);
                if (isAir(nm) || isNatural(nm, realServer)) {
                    continue;
                }
                if (laid(np, world, realServer) != path || path && world.protectedAt(nx, ny, nz)) {
                    continue; // a path is no part of the house that it leads to
                }
                if (world.protectedAt(nx, ny, nz)) {
                    return new Report(Verdict.PROTECTED, Set.of(),
                            "há outra construção/obra em " + nx + ", " + ny + ", " + nz);
                }
                if (isValuable(nm)) {
                    return new Report(Verdict.KEEP_VALUABLE, Set.of(),
                            "há " + friendlyName(nm) + " de jogador em " + nx + ", " + ny + ", " + nz);
                }
                component.add(np);
                visited.add(np);
                queue.add(np);
            }
        }

        if (component.stream().anyMatch(p -> world.at(p.x(), p.y(), p.z()).name().endsWith("_FENCE_GATE"))
                && component.stream().filter(p -> world.at(p.x(), p.y(), p.z()).name().endsWith("_FENCE"))
                .count() >= MIN_PEN) {
            return new Report(Verdict.KEEP_BUILD, Set.of(),
                    "há um cercado de jogador em " + start.x() + ", " + start.y() + ", " + start.z());
        }

        // Paving laid on the ground is a path; two blocks above the lowest one it is a wall. Counted from the lowest
        // block, so that the verdict is the same whichever column of it is looked at first.
        for (Pos p : component) {
            Material m = world.at(p.x(), p.y(), p.z());
            if (p.y() >= minY + 2 && ObraItems.paving(m) && !ObraItems.loose(m)) {
                structuralBlocks++;
                structuralMats.add(m);
            }
        }
        int height = maxY - minY + 1;
        int spanX = maxX - minX + 1;
        int spanZ = maxZ - minZ + 1;
        int baseMinY = minY;
        boolean hasElevatedRoof = component.stream()
                .anyMatch(p -> p.y() >= baseMinY + 2 && ObraItems.slabOrStair(world.at(p.x(), p.y(), p.z())));
        boolean finishedDetail = hasDetail || hasElevatedRoof;

        if (!path && ((hitScanCap && height >= 2 && structuralBlocks >= MIN_COZY_STRUCTURAL)
                || (structuralBlocks >= MIN_REAL_STRUCTURAL && height >= 3
                && (structuralMats.size() >= 2 || finishedDetail))
                || (structuralBlocks >= MIN_COZY_STRUCTURAL && height >= 3
                && spanX >= 3 && spanZ >= 3 && finishedDetail))) {
            return new Report(Verdict.KEEP_BUILD, Set.of(),
                    "há uma construção de jogador em " + start.x() + ", " + start.y() + ", " + start.z());
        }

        Set<Pos> inRect = new LinkedHashSet<>();
        for (Pos p : component) {
            if (p.x() >= rect.minX() && p.x() <= rect.maxX()
                    && p.z() >= rect.minZ() && p.z() <= rect.maxZ()
                    && p.y() >= scanMinY && p.y() <= scanMaxY) {
                inRect.add(p);
            }
        }
        return new Report(Verdict.CLEAR_SCRAP, inRect, null);
    }

    private static String friendlyName(Material m) {
        String name = m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (m == Material.CHEST || m == Material.TRAPPED_CHEST || m == Material.BARREL || m == Material.ENDER_CHEST) {
            return "baú";
        }
        if (name.endsWith("bed")) {
            return "cama";
        }
        if (m == Material.FURNACE || m == Material.BLAST_FURNACE || m == Material.SMOKER) {
            return "fornalha";
        }
        if (name.endsWith("sign")) {
            return "placa";
        }
        if (name.endsWith("shulker box")) {
            return "caixa shulker";
        }
        return name;
    }
}
