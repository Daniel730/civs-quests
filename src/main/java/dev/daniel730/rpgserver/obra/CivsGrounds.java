package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsCanvas.Spot;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Draws what is not a house: farms, pens, orchards, market stalls, quarries, graveyards and monuments. */
final class CivsGrounds {

    /** Kitchen garden of a town: a bit of everything and a shed at the back. */
    private static final String KITCHEN_GARDEN = "@horta";
    /** Mob farms whose mobs jump high, fly, or are hostile, requiring a fully enclosed roof. */
    private static final Set<String> ENCLOSED_ROOF_MOBS = Set.of(
            "goat_farm", "apiary", "allay_gathering", "magma_cube_farm",
            "blaze_farm", "creeper_farm", "drowned_farm", "gold_piglin_farm",
            "guardian_farm", "iron_golem_farm", "phantom_farm", "skeleton_farm",
            "spider_farm", "witch_farm", "wither_skeleton_farm", "zombie_farm");
    /** Mob farms whose mobs jump over a 1-block fence, or step on it from a bale, and need 2-block-high walls. */
    private static final Set<String> HIGH_FENCE_MOBS = Set.of("slime_farm", "stables", "donkey_farm", "mule_farm");
    /** Standard land animal pens where mobs must not have climbable blocks next to 1-high fences. */
    private static final Set<String> PEN_MOBS = Set.of("ranch", "sheep_farm", "pig_pen", "chicken_coop",
            "rabbit_hutch", "stables", "donkey_farm", "mule_farm");

    static boolean isEnclosedMobFarm(String key) {
        return ENCLOSED_ROOF_MOBS.contains(key);
    }

    /** Free ground between the fence and anything to climb on; horses are wide and step up a whole block. */
    private int clearance() {
        return !isMobFarm() ? 1 : HIGH_FENCE_MOBS.contains(spec.key()) ? 3 : 2;
    }

    private boolean isMobFarm() {
        String key = spec.key();
        return ENCLOSED_ROOF_MOBS.contains(key) || HIGH_FENCE_MOBS.contains(key) || PEN_MOBS.contains(key);
    }

    private final CivsCanvas c;
    private final CivsStyle style;
    private final CivsSpec spec;
    private final int r;

    CivsGrounds(CivsCanvas canvas) {
        this.c = canvas;
        this.style = canvas.style;
        this.spec = canvas.spec;
        this.r = canvas.r;
    }

    void build() {
        String key = spec.key();
        if (r <= 3 && spec.amount("white_wool") >= 10 && spec.amount("oak_fence") > 0) {
            stall();
        } else if (ENCLOSED_ROOF_MOBS.contains(key) && !spec.asks("oak_fence_gate")) {
            mobFarm();
        } else if (spec.asks("oak_fence_gate") || key.equals(KITCHEN_GARDEN)) {
            field();
        } else if (spec.amount("iron_bars") >= 20 && spec.asks("cobblestone_wall")) {
            graves();
        } else if (spec.amount("water") >= 10) {
            pond();
        } else if (key.equals("obelisk")) {
            obelisk();
        } else if (key.endsWith("camp")) {
            camp();
        } else if (r <= 2 && (spec.asks("gold_block") || spec.asks("diamond_block")) && !spec.asks("furnace")) {
            monument();
        } else {
            yard();
        }
    }

    private void ground(int half, String state) {
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                c.set(x, -1, z, state);
                for (int y = 0; y < 3; y++) {
                    c.set(x, y, z, ObraGrid.AIR);
                }
            }
        }
    }

    private void path(int from, int to) {
        for (int z = from; z <= to; z++) {
            c.set(0, -1, z, style == CivsStyle.MODERNO || style == CivsStyle.CAPSULA || style == CivsStyle.CASTELO
                    || style == CivsStyle.GOTICO ? "@base" : "dirt_path");
            c.keep(0, 0, z);
            c.keep(0, 1, z);
        }
    }

    /** Free places from the middle outwards or the other way round, without the way in. */
    private void spots(int from, int to, int floors) {
        int step = from <= to ? 1 : -1;
        for (int y = 0; y < floors; y++) {
            for (int m = from; m != to + step; m += step) {
                for (int x = -m; x <= m; x++) {
                    for (int z = -m; z <= m; z++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) == m) {
                            c.spots.add(new Spot(new Pos(x, y, z), z > 0 || z == 0 && x == 0 ? 0 : z < 0 && x > 0 ? 3
                                    : z < 0 ? 1 : 0));
                        }
                    }
                }
            }
        }
    }

    // ---- farms --------------------------------------------------------------

    private void field() {
        c.centerY = 0;
        String key = spec.key();
        boolean enclosed = ENCLOSED_ROOF_MOBS.contains(key);
        boolean highFence = HIGH_FENCE_MOBS.contains(key);
        boolean mobFarm = isMobFarm();
        boolean metal = style == CivsStyle.GOTICO || style == CivsStyle.CASTELO || style == CivsStyle.INDUSTRIAL;
        int fences = spec.amount("oak_fence");
        int half = r <= 4 ? r : c.between(r - 1, r);
        int rows = Math.max(1, (fences + 8 * half - 2) / (8 * half - 1));
        if (enclosed) {
            rows = Math.max(rows, 3);
        } else if (highFence || metal && mobFarm) { // bars are only one block high, any animal hops over them
            rows = Math.max(rows, 2);
        }
        ground(half, "grass_block");
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) == half) {
                    for (int y = 0; y < rows; y++) {
                        c.set(x, y, z, metal ? "iron_bars" : "@wood_fence");
                    }
                }
            }
        }
        path(-r, 0);
        cornerPosts(half, rows);
        gate(half, rows);
        String crop = crop();
        String log = asked("_log", "_stem");
        if (crop != null) {
            sow(half, half, List.of(crop));
        } else if (key.equals(KITCHEN_GARDEN)) {
            List<String> crops = new ArrayList<>(List.of("wheat[age=7]", "carrots[age=7]", "potatoes[age=7]",
                    "beetroots[age=3]"));
            Collections.shuffle(crops, c.random);
            shelter(half);
            sow(half, half - (half > 4 ? 3 : 2), crops);
        } else if (key.equals("greenhouse")) {
            glasshouse(half);
        } else if (log != null) {
            trees(half, log, asked("_leaves", "_wart_block"));
        } else if (spec.asks("pumpkin") || spec.asks("melon")) {
            patch(half);
        } else if (enclosed) {
            enclosureRoof(half, rows);
        } else if (half >= 3 && (rows == 1 || PEN_MOBS.contains(key))) {
            shelter(half);
        } else if (rows > 1) {
            pergola(half, rows);
        }
        if (mobFarm) {
            // Keep any extra chest right beside the center chest so it forms a double chest away from fences.
            c.spots.add(new Spot(new Pos(1, 0, 0), 0));
            c.spots.add(new Spot(new Pos(-1, 0, 0), 0));
            int inner = Math.max(1, half - clearance());
            spots(inner, 1, 1);
            spots(inner, 1, 3);
        } else {
            spots(half - 1, 1, 1);
            spots(half - 1, 1, 3);
        }
    }

    private String crop() {
        for (String[] pair : new String[][]{{"wheat", "wheat[age=7]"}, {"carrot", "carrots[age=7]"},
            {"potato", "potatoes[age=7]"}, {"beetroot", "beetroots[age=3]"}}) {
            if (spec.key().contains(pair[0])) {
                return pair[1];
            }
        }
        return null;
    }

    /** The one block of a kind that Civs wants and nothing else will do, such as birch logs. */
    private String asked(String... endings) {
        for (CivsSpec.Need n : spec.needs()) {
            String only = n.any().size() == 1 ? n.any().iterator().next() : "";
            for (String e : endings) {
                if (only.endsWith(e)) {
                    return only;
                }
            }
        }
        return null;
    }

    private void cornerPosts(int half, int rows) {
        String post = switch (style) {
            case MEDIEVAL, NORDICO, JAPONES -> "@frame[axis=y]";
            case PORTUGUES, DESERTO, COGUMELO -> "@wall";
            case CAPSULA -> "@color_concrete";
            case INDUSTRIAL -> "waxed_cut_copper";
            default -> "@base";
        };
        for (int x : new int[]{-half, half}) {
            for (int z : new int[]{-half, half}) {
                for (int y = 0; y <= rows; y++) {
                    c.set(x, y, z, y == 0 || y < rows ? post : "@post");
                }
                c.set(x, rows + 1, z, style == CivsStyle.COGUMELO ? "@color_wool" : style == CivsStyle.ELFICO
                        ? "@leaf" : "lantern");
            }
        }
    }

    private void gate(int half, int rows) {
        int z = -half;
        boolean mobFarm = isMobFarm();
        boolean metal = style == CivsStyle.GOTICO || style == CivsStyle.CASTELO || style == CivsStyle.INDUSTRIAL;
        for (int y = 0; y < rows; y++) {
            c.clear(0, y, z);
        }
        c.set(0, 0, z, "@wood_fence_gate[facing=south,open=false]");
        if (mobFarm && rows >= 2) {
            c.set(0, 1, z, "@wood_fence_gate[facing=south,open=false]");
            for (int y = 2; y < rows; y++) {
                c.set(0, y, z, metal ? "iron_bars" : "@wood_fence");
            }
        }
        if (half < 3) {
            return;
        }
        String post = switch (style) {
            case JAPONES -> "@color_concrete";
            case MEDIEVAL, NORDICO -> "@frame[axis=y]";
            case PORTUGUES, COGUMELO -> "@wall";
            case CAPSULA, MODERNO -> "@color_concrete";
            case INDUSTRIAL -> "waxed_cut_copper";
            case DESERTO, ELFICO -> "@wood_fence";
            default -> "@base";
        };
        for (int x : new int[]{-1, 1}) {
            for (int y = 0; y < 3; y++) {
                c.set(x, y, z, post);
            }
        }
        switch (style) {
            case JAPONES -> { // torii
                for (int x = -2; x <= 2; x++) {
                    c.set(x, 3, z, "@color_concrete");
                    c.set(x, 4, z, "@roof_slab[type=bottom]");
                }
                c.set(0, 2, z, "@color_concrete");
            }
            case MEDIEVAL, NORDICO, PORTUGUES -> {
                for (int dz = -1; dz <= 1; dz++) {
                    if (c.in(0, z + dz)) {
                        c.set(-2, 3, z + dz, "@roof_stairs[facing=east,half=bottom]");
                        c.set(2, 3, z + dz, "@roof_stairs[facing=west,half=bottom]");
                        c.set(-1, 4, z + dz, "@roof_stairs[facing=east,half=bottom]");
                        c.set(1, 4, z + dz, "@roof_stairs[facing=west,half=bottom]");
                        c.set(0, 4, z + dz, "@trim");
                        c.set(0, 5, z + dz, "@wood_slab[type=bottom]");
                    }
                }
                for (int x = -1; x <= 1; x++) {
                    c.set(x, 3, z, "@frame[axis=x]");
                }
                c.set(0, 2, z, mobFarm && rows >= 3 ? (metal ? "iron_bars" : "@wood_fence") : "lantern[hanging=true]");
            }
            case ELFICO -> {
                for (int x = -2; x <= 2; x++) {
                    c.set(x, 3, z, "@leaf");
                }
                c.set(-1, 4, z, "@leaf");
                c.set(0, 4, z, "@leaf");
                c.set(1, 4, z, "@leaf");
                c.set(0, 2, z, mobFarm && rows >= 3 ? (metal ? "iron_bars" : "@wood_fence") : "lantern[hanging=true]");
            }
            case COGUMELO -> {
                for (int x : new int[]{-1, 1}) {
                    for (int dx = -1; dx <= 1; dx++) {
                        c.set(x + dx, 3, z, Math.abs(x + dx) == 1 ? "white_wool" : "@color_wool");
                    }
                    c.set(x, 4, z, "@color_wool");
                }
            }
            case GOTICO, CASTELO -> {
                c.set(-1, 2, z, "@base");
                c.set(1, 2, z, "@base");
                for (int x = -1; x <= 1; x++) {
                    c.set(x, 3, z, "@base");
                    c.set(x, 4, z, x == 0 ? "@post" : "@roof_slab[type=bottom]");
                }
                c.set(0, 2, z, "iron_bars");
            }
            case DESERTO -> {
                for (int x = -1; x <= 1; x++) {
                    for (int dz = 0; dz <= 1; dz++) {
                        c.set(x, 3, z + dz, x == 0 ? "white_wool" : "@color_wool");
                    }
                }
            }
            default -> {
                for (int x = -1; x <= 1; x++) {
                    c.set(x, 3, z, post);
                }
                c.set(0, 4, z, "lantern");
            }
        }
    }

    /** Beds with their water up to row {@code to}; each corner of the field gets its own crop when there are many. */
    private void sow(int half, int to, List<String> crops) {
        boolean cross = c.chance(.5);
        for (int x = 1 - half; x < half; x++) {
            for (int z = 1 - half; z < to; z++) {
                if (x == 0 && z <= 0) {
                    continue;
                }
                boolean canal = cross ? z == 0 : Math.abs(x) == 2 && Math.floorMod(z, 3) == 1;
                String crop = crops.get(((x > 0 ? 1 : 0) + (z > -half / 2 ? 2 : 0)) % crops.size());
                if (canal) {
                    c.set(x, -1, z, "water");
                    if (Math.floorMod(x + z, 3) == 0) {
                        c.set(x, 0, z, "lily_pad");
                    }
                    c.keep(x, 0, z);
                } else {
                    c.set(x, -1, z, "farmland[moisture=7]");
                    c.set(x, 0, z, crop);
                }
            }
        }
        if (half >= 4) {
            scarecrow(c.chance(.5) ? half - 1 : 1 - half, to - 1);
        }
    }

    private void scarecrow(int x, int z) {
        int side = x > 0 ? -1 : 1;
        c.set(x, -1, z, "dirt");
        c.set(x, 0, z, "@wood_fence");
        c.set(x, 1, z, "@color_wool");
        c.set(x + side, 1, z, "@wood_fence");
        c.set(x, 2, z, "carved_pumpkin[facing=north]");
    }

    private void patch(int half) {
        for (int x = 1 - half; x < half; x++) {
            for (int z = 1 - half; z < half; z++) {
                if (x != 0 && Math.floorMod(z, 3) == 0) {
                    c.set(x, -1, z, x == 2 || x == -2 ? "water" : "farmland[moisture=7]");
                    if (Math.abs(x) == 2) {
                        c.keep(x, 0, z);
                    }
                }
            }
        }
        if (half >= 4) {
            scarecrow(c.chance(.5) ? half - 1 : 1 - half, half - 2);
        }
    }

    /** Trees in the wood the type asks for, with piles of logs between them. */
    private void trees(int half, String log, String leaves) {
        int at = Math.max(2, half - 1);
        int tall = Math.min(4, c.highest());
        boolean nether = log.endsWith("_stem");
        List<int[]> where = new ArrayList<>(List.of(new int[]{at, at}, new int[]{-at, at}, new int[]{at, -at},
                new int[]{-at, -at}));
        if (leaves == null || spec.asks("cocoa")) {
            where = new ArrayList<>(List.of(new int[]{2, 2}, new int[]{-2, 2}, new int[]{2, -2}, new int[]{-2, -2}));
        } else if (c.chance(.5)) {
            where.set(0, new int[]{at, 0});
            where.set(1, new int[]{-at, 0});
            where.add(new int[]{0, at});
        }
        for (int[] w : where) {
            int x = w[0];
            int z = w[1];
            for (int y = 0; y < tall; y++) {
                c.set(x, y, z, log + "[axis=y]");
            }
            c.set(x, -1, z, nether ? log.replace("_stem", "_nylium") : "dirt");
            for (int dx = -1; leaves != null && dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    String state = leaves + (nether ? "" : "[persistent=true]");
                    boolean edge = dx != 0 && dz != 0;
                    if (dx != 0 || dz != 0) {
                        c.decorate(x + dx, tall - 1, z + dz, state);
                        if (!edge || c.chance(.6)) {
                            c.decorate(x + dx, tall - 2, z + dz, state);
                        }
                    }
                    if (!edge || c.chance(.3)) {
                        c.decorate(x + dx, tall, z + dz, state);
                    }
                }
            }
            if (nether) {
                c.decorate(x, tall - 2, z - 1, "shroomlight");
            }
            if (spec.asks("cocoa")) {
                for (int d = 0; d < 4; d++) {
                    for (int y = 0; y < tall; y++) {
                        c.set(x + ObraGrid.STEP[d][0], y, z + ObraGrid.STEP[d][1], "cocoa[age=2,facing="
                                + CivsCanvas.side(d + 2) + "]");
                    }
                }
            }
        }
        if (spec.key().endsWith("yard") && half >= 4) { // pile of logs
            int z = half - 1;
            for (int x = -1; x <= 1; x++) {
                if (where.size() < 5) {
                    c.decorate(x, 0, z, log + "[axis=z]");
                    c.decorate(x, 0, z - 1, log + "[axis=z]");
                }
            }
            if (where.size() < 5) {
                c.decorate(0, 1, z, log + "[axis=z]");
                c.decorate(0, 1, z - 1, log + "[axis=z]");
            }
        }
    }

    private void glasshouse(int half) {
        int eave = 3;
        for (int x = 1 - half; x < half; x++) {
            for (int z = 1 - half; z < half; z++) {
                int m = Math.max(Math.abs(x), Math.abs(z));
                boolean corner = Math.abs(x) == half - 1 && Math.abs(z) == half - 1;
                int roof = switch (style.roofs[0]) {
                    case TERRACE, SLAB, KEEP -> eave;
                    case CONE, CAP, DOME, HIP, PAGODA -> eave + half - 1 - m;
                    default -> eave + half - 1 - Math.abs(x);
                };
                if (m == half - 1) {
                    for (int y = 0; y < roof; y++) {
                        boolean door = x == 0 && z < 0 && y < 2;
                        if (!door) {
                            c.set(x, y, z, corner && y < eave ? "@frame[axis=y]" : y == 0 ? "@base" : "glass_pane");
                        }
                    }
                }
                c.set(x, roof, z, x == 0 || corner ? "@trim" : "glass");
                if (roof > eave && style.roofs[0] != CivsStyle.Roof.TERRACE) {
                    int next = roof - 1;
                    if (m == half - 1 && ObraGrid.empty(c.get(x, next, z))) {
                        c.set(x, next, z, "glass_pane");
                    }
                }
            }
        }
        for (int z = 2 - half; z < half - 1; z++) {
            for (int x = 2 - half; x < half - 1; x++) {
                if (x != 0) {
                    c.set(x, -1, z, "grass_block");
                }
            }
        }
        int ridge = eave;
        while (ObraGrid.empty(c.get(0, ridge, 1))) {
            ridge++;
        }
        c.set(0, ridge - 1, 1, "lantern[hanging=true]");
    }

    /** Safe enclosed mob farm: solid walls, iron bar slits, spawn-proof closed roof, double chest and req extras. */
    private void mobFarm() {
        c.centerY = 0;
        String key = spec.key();
        int half = r;
        int height = 3;
        boolean nether = spec.asks("nether_bricks");
        boolean prismarine = spec.asks("prismarine");
        boolean wood = spec.asks("oak_log");
        String wall = nether ? "nether_bricks" : prismarine ? "prismarine_bricks" : wood ? "@wood_planks" : "stone_bricks";
        String pillar = nether ? "nether_bricks" : prismarine ? "dark_prismarine"
                : wood ? ("witch_farm".equals(key) ? "dark_oak_log[axis=y]" : "spruce_log[axis=y]") : "stone_bricks";
        String roof = nether ? "nether_brick_slab[type=bottom]" : prismarine ? "prismarine_brick_slab[type=bottom]"
                : wood ? "@wood_slab[type=bottom]" : "stone_brick_slab[type=bottom]";

        ground(half, wall);
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                boolean edge = Math.max(Math.abs(x), Math.abs(z)) == half;
                boolean corner = Math.abs(x) == half && Math.abs(z) == half;
                if (edge) {
                    for (int y = 0; y < height; y++) {
                        c.set(x, y, z, corner ? pillar : wall);
                    }
                }
                c.set(x, height, z, roof);
            }
        }
        // Ten iron bar viewing slits on front/sides, leaving back wall free for portals or storage.
        for (int x : new int[]{-2, -1, 1, 2}) {
            c.set(x, 1, -half, "iron_bars");
        }
        for (int z = -1; z <= 1; z++) {
            c.set(-half, 1, z, "iron_bars");
            c.set(half, 1, z, "iron_bars");
        }
        // Every farm has a way in, whether Civs asks for a door or not: somebody has to empty the chests.
        c.set(0, 0, -half, "@wood_door[facing=south,half=lower,hinge=left,open=false]");
        c.set(0, 1, -half, "@wood_door[facing=south,half=upper,hinge=left,open=false]");
        for (int z = 1 - half; z < 0; z++) {
            c.keep(0, 0, z);
            c.keep(0, 1, z);
        }
        // Paired with the icon chest at (0, 0, 0) into a double chest.
        c.set(1, 0, 0, "chest[facing=north]");
        c.keep(0, 1, 0);
        c.keep(1, 1, 0);

        mobFarmExtras(key, half, height, wall);
    }

    private void mobFarmExtras(String key, int half, int height, String wall) {
        switch (key) {
            case "blaze_farm" -> {
                c.set(-1, -1, 2, "magma_block");
                c.set(1, -1, 2, "magma_block");
            }
            case "creeper_farm" -> {
                for (int x = -1; x <= 1; x++) {
                    c.set(x, height - 1, 1, "@wood_trapdoor[facing=north,half=top,open=false]");
                }
                c.set(0, height - 1, 2, "@wood_trapdoor[facing=north,half=top,open=false]");
            }
            case "drowned_farm" -> {
                for (int x = -1; x <= 1; x++) {
                    for (int z = 1; z <= 2; z++) {
                        poolBlock(x, z, "water", wall);
                    }
                }
            }
            case "gold_piglin_farm" -> {
                for (int y = 0; y < height; y++) {
                    c.set(-2, y, half, "obsidian");
                    c.set(1, y, half, "obsidian");
                }
                for (int x = -1; x <= 0; x++) {
                    c.set(x, -1, half, "obsidian");
                    c.set(x, height, half, "obsidian");
                }
            }
            case "guardian_farm" -> {
                for (int x : new int[]{-2, -1, 1, 2}) {
                    for (int z = 1; z <= 2; z++) {
                        poolBlock(x, z, "water", wall);
                    }
                }
            }
            case "iron_golem_farm" -> {
                for (int x : new int[]{-2, -1, 1, 2}) {
                    poolBlock(x, -2, "water", wall);
                }
                for (int x : new int[]{-2, 0, 2}) {
                    c.set(x, 0, 2, "@color_bed[facing=south,part=foot]");
                    c.set(x, 0, 3, "@color_bed[facing=south,part=head]");
                }
            }
            case "phantom_farm" -> {
                c.set(-2, 0, 2, "lantern");
                c.set(2, 0, 2, "lantern");
            }
            case "witch_farm" -> c.set(-2, 0, 2, "cauldron");
            case "wither_skeleton_farm" -> {
                for (int x : new int[]{-2, -1, 1, 2}) {
                    c.set(x, -1, 2, "soul_sand");
                }
            }
            default -> {
            }
        }
    }

    private void poolBlock(int x, int z, String fluid, String base) {
        c.set(x, -1, z, fluid);
        c.set(x, -2, z, base);
        c.keep(x, 0, z);
    }

    /** Fully closed roof with zero gaps for flying or high-jumping mobs (bees, allays, goats, magma cubes). */
    private void enclosureRoof(int half, int rows) {
        boolean glass = spec.key().equals("apiary") || spec.key().equals("allay_gathering");
        boolean metal = style == CivsStyle.GOTICO || style == CivsStyle.CASTELO || style == CivsStyle.INDUSTRIAL;
        String tile = glass ? "glass" : "@wood_slab[type=bottom]";
        String rim = metal ? "iron_bars" : "@wood_fence";
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                boolean edge = Math.max(Math.abs(x), Math.abs(z)) == half;
                c.set(x, rows, z, glass && edge ? rim : tile);
            }
        }
    }

    /** Beams with leaves over a high fence: apiaries and the like. */
    private void pergola(int half, int rows) {
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                boolean edge = Math.max(Math.abs(x), Math.abs(z)) == half;
                if (edge && Math.abs(x) + Math.abs(z) < 2 * half && !(z == -half && Math.abs(x) < 2)) {
                    c.set(x, rows, z, "@wood_slab[type=bottom]");
                } else if (!edge && Math.floorMod(x, 2) == 0 && z > 0) {
                    c.set(x, rows, z, c.chance(.4) ? "@leaf" : "@wood_slab[type=bottom]");
                }
            }
        }
    }

    /** Roof on posts at the back of a pen, in the shape of the style. */
    private void shelter(int half) {
        int depth = half > 4 ? 4 : 3;
        int top = 2;
        int zb = half;
        int zf = half - depth + 1;
        for (int x = -half; x <= half; x++) {
            boolean post = Math.abs(x) == half || half > 4 && x == 0;
            for (int z : new int[]{zf, zb}) {
                for (int y = 0; y < top + 1 && post; y++) {
                    if (z != zf || Math.abs(x) == half || half > 4) {
                        c.set(x, y, z, style == CivsStyle.PORTUGUES || style.flat() || style.round ? "@wall"
                                : "@frame[axis=y]");
                    }
                }
            }
            if (!post) {
                for (int y = 1; y < top + 1; y++) {
                    c.set(x, y, zb, y == 1 ? "@wall" : "@wall2");
                }
                c.set(x, 0, zb, "@wall");
            }
            for (int z = zf; z <= zb; z++) {
                int up = switch (style.roofs[0]) {
                    case TERRACE, SLAB, KEEP -> 0;
                    case GABLE, HIP, STEEP, PAGODA -> Math.min(z - zf, zb - z);
                    case DOME, CAP, CONE, CANOPY -> z == zf || z == zb || Math.abs(x) == half ? 0 : 1;
                    default -> z - zf;
                };
                String tile = switch (style) {
                    case COGUMELO -> Math.floorMod(x * 3 + z, 5) == 0 ? "white_wool" : "@color_wool";
                    case DESERTO -> Math.floorMod(x, 2) == 0 ? "@color_wool" : "white_wool";
                    case CAPSULA -> "@wall";
                    default -> "@roof";
                };
                c.set(x, top + 1 + up, z, tile);
                if (up > 0 && Math.abs(x) == half) {
                    for (int y = top + 1; y < top + 1 + up; y++) {
                        c.set(x, y, z, "@wall");
                    }
                }
            }
        }
        c.set(0, top, half - 1, "lantern[hanging=true]");
        int side = half - clearance();
        for (int x = -side; x <= side; x++) {
            if (x != 0 && c.chance(.3)) {
                c.decorate(x, 0, half - 1, "hay_block");
            }
        }
    }

    // ---- market stalls ------------------------------------------------------

    private void stall() {
        c.centerY = 1;
        int pattern = c.between(0, 3);
        int eave = 3;
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                int m = Math.max(Math.abs(x), Math.abs(z));
                c.set(x, -1, z, m == r ? "@base" : "@floor");
                for (int y = 0; y < eave; y++) {
                    c.set(x, y, z, ObraGrid.AIR);
                }
                boolean stripe = switch (pattern) {
                    case 0 -> Math.floorMod(x, 2) == 0;
                    case 1 -> Math.floorMod(z, 2) == 0;
                    case 2 -> Math.floorMod(x + z, 2) == 0;
                    default -> m % 2 == 0;
                };
                int up = switch (style.roofs[0]) {
                    case TERRACE, SLAB, SHED -> 0;
                    case GABLE, SAW -> r - Math.abs(x);
                    case STEEP -> 2 * (r - Math.abs(x));
                    case CAP, DOME, CANOPY -> m == r ? Math.abs(x) + Math.abs(z) == 2 * r ? -9 : 0 : 1;
                    default -> r - m;
                };
                if (up < 0) {
                    continue;
                }
                String cloth = stripe ? "@color_wool" : "white_wool";
                for (int y = eave; y <= eave + up; y++) {
                    boolean face = y < eave + up;
                    if (!face || style.roofs[0] == CivsStyle.Roof.STEEP && Math.abs(z) == r
                            || style.roofs[0] == CivsStyle.Roof.GABLE && Math.abs(z) == r
                            || style.roofs[0] == CivsStyle.Roof.STEEP) {
                        c.set(x, y, z, cloth);
                    }
                }
            }
        }
        for (int x : new int[]{-r, r}) {
            for (int z : new int[]{-r, r}) {
                boolean timber = style.timber() || style == CivsStyle.CASTELO || style == CivsStyle.GOTICO;
                for (int y = 0; y < eave; y++) {
                    c.set(x, y, z, timber && y == 0 ? "@base" : "@wood_fence");
                }
                if (ObraGrid.empty(c.get(x, eave, z))) {
                    c.set(x, eave, z, "@wood_fence");
                }
            }
        }
        if (style == CivsStyle.CASTELO || style == CivsStyle.GOTICO || style == CivsStyle.JAPONES) {
            int y = eave;
            while (!ObraGrid.empty(c.get(0, y, 0))) {
                y++;
            }
            c.set(0, y, 0, "@wood_fence");
            c.set(0, y + 1, 0, style == CivsStyle.JAPONES ? "lantern" : "@color_wool");
        }
        for (int x = 1 - r; x < r; x++) { // counter, open at one end
            String front = switch (Math.floorMod(x + pattern, 3)) {
                case 0 -> "barrel[facing=up]";
                case 1 -> "@wood_planks";
                default -> "@base";
            };
            c.set(x, 0, -r, front);
        }
        for (int z = 1 - r; z < 1; z++) {
            c.set(r, 0, z, "@wood_planks");
        }
        c.set(0, 0, 0, "@base");
        c.set(1 - r, eave - 1, 1 - r, "lantern[hanging=true]");
        c.set(r - 1, 1, -r - 1 + 1, ObraGrid.AIR);
        for (int x = 1 - r; x < r; x++) {
            c.spots.add(new Spot(new Pos(x, 1, -r), 0));
        }
        for (int z = 1 - r; z < 1; z++) {
            c.spots.add(new Spot(new Pos(r, 1, z), 3));
        }
        c.keep(-r, 0, 0);
        c.keep(-r, 1, 0);
        c.keep(1 - r, 0, 0);
        c.keep(1 - r, 1, 0);
        for (int y = 0; y < 2; y++) {
            for (int x = -r; x <= r; x++) {
                c.spots.add(new Spot(new Pos(x, y, r), 0));
            }
        }
        for (int y = 0; y < eave; y++) {
            for (int x = -r; x <= r; x++) {
                for (int z = 1 - r; z <= r; z++) {
                    c.spots.add(new Spot(new Pos(x, y, z), 0));
                }
            }
        }
        if (c.in(0, -r) && style != CivsStyle.CAPSULA) {
            c.set(0, 0, -r, "@wood_planks");
        }
    }

    // ---- quarries and yards -------------------------------------------------

    private void yard() {
        c.centerY = 0;
        String bulk = null;
        for (String s : List.of("clay", "gravel", "red_sand", "sand", "dirt", "netherrack", "end_stone")) {
            boolean wanted = spec.needs().stream().anyMatch(n -> n.accepts(s) && n.any().size() <= 4
                    && n.amount() >= 9);
            bulk = bulk == null && wanted ? s : bulk;
        }
        if (spec.key().equals("mushroom_farm")) {
            bulk = "mycelium";
        }
        boolean big = r >= 3;
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                int m = Math.max(Math.abs(x), Math.abs(z));
                if (style.round && big && Math.hypot(x, z) > r + .5) {
                    continue;
                }
                c.set(x, -1, z, m == r ? "@base" : bulk != null ? bulk : "@floor");
                for (int y = 0; y < 3; y++) {
                    c.set(x, y, z, ObraGrid.AIR);
                }
            }
        }
        if (big) {
            path(-r, 0);
        }
        if (bulk != null && big && !spec.asks("cactus") && spec.asks("furnace")) { // heaps of what is dug
            for (int[] at : new int[][]{{r - 1, -1}, {-r + 1, -1}, {r - 1, r - 1}}) {
                heap(at[0], at[1], bulk);
            }
        }
        if (spec.asks("furnace") && big) {
            crane(bulk);
            for (int x = -1; x <= 1; x++) { // shed over the furnaces
                c.set(x, 2, r, "@roof_slab[type=top]");
                c.set(x, 2, r - 1, "@roof_stairs[facing=south,half=bottom]");
            }
            for (int x : new int[]{-1, 1}) {
                c.set(x, 0, r, "@wall");
                c.set(x, 1, r, "@wall");
            }
        }
        if (spec.key().equals("mushroom_farm")) {
            mushroom(r - 2, r - 2);
            mushroom(2 - r, r - 3);
        }
        if (spec.asks("cactus")) {
            for (int x = 1 - r; x < r; x += 2) {
                for (int z = 1 - r; z < r; z += 2) {
                    if (Math.abs(x) + Math.abs(z) > 1) {
                        c.set(x, 0, z, "cactus");
                        if (c.chance(.4)) {
                            c.set(x, 1, z, "cactus");
                        }
                    }
                }
            }
        }
        for (int x : new int[]{-r, r}) {
            if (c.get(x, 0, -r) != null && r > 1) {
                c.set(x, 0, -r, "@post");
                c.set(x, 1, -r, "lantern");
            }
        }
        spots(r > 1 ? r - 1 : 1, 1, 1);
        spots(r, 1, 3);
    }

    private void heap(int x, int z, String block) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (Math.abs(dx) + Math.abs(dz) < 2 && Math.max(Math.abs(x + dx), Math.abs(z + dz)) < r
                        && c.get(x + dx, -1, z + dz) != null) {
                    c.decorate(x + dx, 0, z + dz, block);
                }
            }
        }
        if (ObraGrid.full(c.get(x, 0, z))) {
            c.decorate(x, 1, z, block);
        }
    }

    private void crane(String load) {
        int side = c.chance(.5) ? r : -r;
        int step = Integer.signum(side);
        String post = style == CivsStyle.INDUSTRIAL ? "waxed_cut_copper" : style.flat() || style.round ? "@base"
                : "@frame[axis=y]";
        c.set(side, -1, r, "@base");
        for (int y = 0; y < 5; y++) {
            c.set(side, y, r, post);
        }
        for (int i = 1; i < 4; i++) {
            c.set(side - step * i, 4, r, "@frame[axis=x]");
        }
        c.set(side - step, 3, r, "@wood_stairs[facing=" + (step > 0 ? "east" : "west") + ",half=top]");
        c.set(side - step * 3, 3, r, "iron_chain[axis=y]");
        c.set(side - step * 3, 2, r, load == null ? "barrel[facing=up]" : load.contains("sand")
                || load.equals("gravel") ? "barrel[facing=up]" : load);
    }

    private void mushroom(int x, int z) {
        boolean red = c.chance(.5);
        c.set(x, -1, z, "mycelium");
        for (int y = 0; y < 4; y++) {
            c.set(x, y, z, "mushroom_stem");
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int m = Math.abs(dx) + Math.abs(dz);
                if (m < 4 && c.in(x + dx, z + dz)) {
                    c.set(x + dx, red && m > 1 ? 3 : 4, z + dz, red ? "red_mushroom_block" : "brown_mushroom_block");
                }
            }
        }
    }

    /** Pond with a wooden deck and a jetty: fishing huts. */
    private void pond() {
        c.centerY = 0;
        ground(r, "grass_block");
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                double e = Math.hypot(x / (r + .3), (z + 1) / (r - .2));
                boolean deck = Math.abs(x) <= 2 && z >= 0 || Math.abs(x) <= 1 && z >= 1 - r;
                if (deck) {
                    c.set(x, -1, z, "@wood_planks");
                    c.set(x, -2, z, z < 1 ? "water" : "dirt");
                } else if (e < .95 && c.in(Math.abs(x) + 1, Math.abs(z) + 1)) {
                    c.set(x, -1, z, "water");
                    c.set(x, -2, z, "sand");
                    c.keep(x, 0, z);
                    if (c.chance(.15)) {
                        c.set(x, 0, z, "lily_pad");
                    }
                }
            }
        }
        for (int x : new int[]{-1, 1}) {
            for (int z = 1 - r; z < 0; z++) {
                c.set(x, 0, z, "@wood_fence");
            }
            c.set(x, 1, 1 - r, "lantern");
            c.set(2 * x, 0, 0, "@wood_fence");
        }
        c.set(0, 0, 1 - r, "@wood_fence");
        int back = Math.min(r, 3);
        for (int x : new int[]{-2, 2}) {
            for (int z : new int[]{1, back}) {
                for (int y = 0; y < 3; y++) {
                    c.set(x, y, z, "@frame[axis=y]");
                }
            }
        }
        for (int x = -3; x <= 3; x++) {
            for (int z = 0; z <= back + 1; z++) {
                if (c.in(x, z)) {
                    int up = switch (style.roofs[0]) {
                        case TERRACE, SLAB, KEEP -> 0;
                        default -> 3 - Math.abs(x);
                    };
                    c.set(x, 3 + Math.min(up, 2), z, style == CivsStyle.COGUMELO ? "@color_wool" : "@roof");
                    if (z == 1 || z == back) {
                        for (int y = 3; y < 3 + Math.min(up, 2); y++) {
                            c.set(x, y, z, "@wall");
                        }
                    }
                }
            }
        }
        for (int x = -1; x <= 1; x++) {
            for (int y = 0; y < 3; y++) {
                c.set(x, y, back, y == 1 && x == 0 ? "glass_pane" : "@wall");
            }
        }
        c.set(0, 3, 1, "@frame[axis=x]");
        c.set(0, 2, 1, "lantern[hanging=true]");
        c.keep(0, 0, -1);
        spots(r - 1, 1, 2);
    }

    // ---- graveyards, monuments and camps -------------------------------------

    private void graves() {
        c.centerY = 0;
        ground(r, "grass_block");
        path(-r, 0);
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) == r && !(x == 0 && z < 0)) {
                    boolean post = Math.floorMod(x + z, 5) == 0;
                    c.set(x, 0, z, post ? "@base" : "iron_bars");
                    c.set(x, 1, z, post ? "@post" : ObraGrid.AIR);
                }
            }
        }
        for (int x : new int[]{-1, 1}) {
            for (int y = 0; y < 3; y++) {
                c.set(x, y, -r, "@base");
            }
            c.set(x, 3, -r, "lantern");
        }
        for (int x : new int[]{-4, -2, 2, 4}) {
            for (int z : new int[]{-3, 1}) {
                if (Math.abs(x) < r) {
                    c.set(x, 0, z + 1, Math.floorMod(x + z, 4) == 1 ? "cobblestone_wall" : "@wall");
                    c.set(x, 1, z + 1, Math.floorMod(x + z, 4) == 1 ? "cobblestone_wall" : "@roof_slab[type=bottom]");
                    c.set(x, 0, z, "chest[facing=north]");
                    c.set(x, -1, z, "podzol");
                    c.decorate(x, 0, z - 1, c.chance(.5) ? c.flower() : ObraGrid.AIR);
                }
            }
        }
        if (r >= 4) { // small chapel at the back
            for (int x = -2; x <= 2; x++) {
                for (int y = 0; y < 5 - Math.abs(x) / 2; y++) {
                    c.set(x, y, r, Math.abs(x) == 2 ? "@base" : x == 0 && y > 0 && y < 4 ? "@color_stained_glass_pane"
                            : "@wall");
                }
                c.set(x, 5 - (Math.abs(x) + 1) / 2, r, "@roof_slab[type=bottom]");
            }
        }
        spots(r - 1, 1, 2);
    }

    private void obelisk() {
        c.centerY = 0;
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                int m = Math.max(Math.abs(x), Math.abs(z));
                c.set(x, -1, z, m == 3 ? "@base" : "@wall2");
            }
        }
        for (int y = 0; y < 8; y++) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    boolean core = x == 0 && z == 0;
                    if (y < 5 && !(core && y == 0) && !(x == 0 && z == -1 && y < 2) || y >= 5 && core) {
                        c.set(x, y, z, y == 4 && Math.abs(x) + Math.abs(z) == 1 || y == 5 || y == 6 ? "crying_obsidian"
                                : "obsidian");
                    }
                }
            }
        }
        c.keep(0, 0, -1);
        c.keep(0, 1, -1);
        for (int x : new int[]{-3, 3}) {
            for (int z : new int[]{-3, 3}) {
                c.set(x, 0, z, "@post");
                c.set(x, 1, z, "@post");
                c.set(x, 2, z, "lantern");
            }
        }
        spots(2, 2, 1);
        spots(3, 3, 1);
    }

    private void monument() {
        c.centerY = 1;
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                int m = Math.max(Math.abs(x), Math.abs(z));
                c.set(x, -1, z, m == r ? "@base" : "@wall2");
                for (int y = 0; y < 3; y++) {
                    c.set(x, y, z, ObraGrid.AIR);
                }
                if (m == 1 && r > 1) {
                    String side = x == 0 ? z < 0 ? "south" : "north" : z == 0 ? x < 0 ? "east" : "west" : null;
                    c.set(x, 0, z, side == null ? "@roof_slab[type=bottom]"
                            : "@roof_stairs[facing=" + side + ",half=bottom]");
                }
            }
        }
        for (int x = -1; x <= 1; x++) {
            c.set(x, 0, 0, "@wall");
        }
        for (int x : new int[]{-r, r}) {
            for (int z : new int[]{-r, r}) {
                if (r > 1) {
                    c.set(x, 0, z, "@post");
                    c.set(x, 1, z, "lantern");
                }
            }
        }
        for (int y = 2; y <= c.highest(); y++) { // totem over the block that marks the place
            c.spots.add(new Spot(new Pos(0, y, 0), 0));
        }
        for (int y = 1; y < 3; y++) {
            c.spots.add(new Spot(new Pos(-1, y, 0), 0));
            c.spots.add(new Spot(new Pos(1, y, 0), 0));
        }
        spots(1, r, 3);
    }

    private void camp() {
        c.centerY = 0;
        ground(r, "coarse_dirt");
        path(-r, -1);
        for (int side : new int[]{-1, 1}) { // two small tents
            for (int z = 0; z <= r; z++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int x = side * (r - 1) + dx;
                    int up = 1 - Math.abs(dx);
                    c.set(x, up, z, Math.floorMod(z, 2) == 0 ? "@color_wool" : "white_wool");
                }
            }
        }
        for (Pos p : Set.of(new Pos(-1, 0, -1), new Pos(1, 0, -1))) {
            c.set(p.x(), 0, p.z(), "@frame[axis=z]");
        }
        spots(r, 1, 2);
    }
}
