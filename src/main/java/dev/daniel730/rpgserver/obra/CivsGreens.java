package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Draws the open places of a town: squares, gardens, bridges over their own stream and lamp posts. The plan number
 * walks through the centrepieces and layouts of the style, so that turning the page always shows something else.
 */
final class CivsGreens {

    private static final Set<String> KINDS = Set.of("@praca", "@jardim", "@ponte", "@poste");

    private enum Piece { FOUNTAIN, SPOUTS, WELL, PAVILION, COLUMN, TREE, SPHERE, MUSHROOM, FIRE, POND }

    private enum Garden { CROSS, ROUND, ZEN, POND, DRY, FAIRY }

    private final CivsCanvas c;
    private final CivsStyle style;
    private final int r;
    private final int plan;
    /** Paving, the stone that breaks it up, and the name of the stairs, slabs and walls that go with it. */
    private final String stone;
    private final String accent;
    private final String cut;
    private final String leaf;
    private final String log;

    CivsGreens(CivsCanvas canvas, long plan) {
        this.c = canvas;
        this.style = canvas.style;
        this.r = canvas.r;
        this.plan = (int) Math.floorMod(plan, 1 << 20);
        this.stone = canvas.look.block("@base");
        String post = canvas.look.block("@post").replace("_wall", "");
        this.accent = List.of("@wall", "@roof", "@wall2").stream().map(canvas.look::block)
                .filter(b -> !b.equals(stone) && paves(b)).findFirst().orElse("stone_bricks");
        this.cut = family(stone, family(post, "stone_brick"));
        this.leaf = canvas.look.blocks().get("leaf");
        this.log = switch (leaf) {
            case "nether_wart_block" -> "crimson_stem";
            case "warped_wart_block" -> "warped_stem";
            case "azalea_leaves", "flowering_azalea_leaves" -> "oak_log";
            default -> leaf.replace("_leaves", "_log");
        };
    }

    static boolean draws(CivsSpec spec) {
        return KINDS.contains(spec.key());
    }

    void build() {
        c.centerY = 0;
        switch (c.spec.key()) {
            case "@praca" -> square();
            case "@jardim" -> garden();
            case "@ponte" -> bridge();
            default -> {
                c.set(0, -1, 0, stone);
                lamp(0, 0, plan % 4, 0);
            }
        }
    }

    private static boolean paves(String block) {
        return List.of("planks", "wool", "wood", "log", "stem", "ice", "hyphae").stream().noneMatch(block::contains);
    }

    /** Name that takes "_stairs" and "_slab": "mud_bricks" gives "mud_brick". */
    private static String family(String block, String otherwise) {
        for (String name : List.of(block, block.replace("bricks", "brick"), block.replace("_block", ""))) {
            if (Material.getMaterial((name + "_stairs").toUpperCase(Locale.ROOT)) != null) {
                return name;
            }
        }
        return otherwise;
    }

    // ---- brushes ------------------------------------------------------------

    private void put(int x, int y, int z, String state) {
        if (c.in(x, z)) {
            c.set(x, y, z, state);
        }
    }

    /** Only where nothing stands yet. */
    private boolean add(int x, int y, int z, String state) {
        if (!c.in(x, z) || !ObraGrid.empty(c.get(x, y, z))) {
            return false;
        }
        c.set(x, y, z, state);
        return true;
    }

    private void ground(int x, int z, String state) {
        put(x, -1, z, state);
        for (int y = 0; y < 3; y++) {
            add(x, y, z, ObraGrid.AIR);
        }
    }

    private void pile(int x, int z, int from, int to, String state) {
        for (int y = from; y <= to; y++) {
            put(x, y, z, state);
        }
    }

    private String stairs(int facing, boolean top) {
        return cut + "_stairs[facing=" + CivsCanvas.side(facing) + ",half=" + (top ? "top" : "bottom") + "]";
    }

    private String slab(boolean top) {
        return cut + "_slab[type=" + (top ? "top" : "bottom") + "]";
    }

    private static int ring(int x, int z) {
        return Math.max(Math.abs(x), Math.abs(z));
    }

    /** Distance from the middle in an octagon. */
    private static int oct(int x, int z) {
        return Math.max(ring(x, z), (int) Math.ceil((Math.abs(x) + Math.abs(z)) * .7));
    }

    /** Flowers in the colour the player chose, with some of the others. */
    private String flower() {
        String[] own = switch (c.look.blocks().get("color")) {
            case "red" -> new String[]{"poppy", "red_tulip"};
            case "orange", "brown" -> new String[]{"orange_tulip"};
            case "yellow", "lime" -> new String[]{"dandelion"};
            case "blue", "cyan" -> new String[]{"cornflower", "blue_orchid"};
            case "light_blue" -> new String[]{"blue_orchid", "azure_bluet"};
            case "purple", "magenta" -> new String[]{"allium"};
            case "pink" -> new String[]{"pink_tulip", "allium"};
            case "green", "gray", "light_gray" -> new String[]{"azure_bluet", "oxeye_daisy"};
            default -> new String[]{"white_tulip", "lily_of_the_valley", "oxeye_daisy"};
        };
        return c.chance(.75) ? c.pick(own) : c.flower();
    }

    /** Bed cell with a flower on it now and then. */
    private void bed(int x, int z, double flowers) {
        ground(x, z, "grass_block");
        if (c.chance(flowers)) {
            add(x, 0, z, flower());
        } else if (c.chance(.3)) {
            add(x, 0, z, "short_grass");
        }
    }

    /** Seat of {@code length} blocks looking to {@code d}, with arms where there is room. */
    private void bench(int x, int z, int d, int length) {
        int[] along = ObraGrid.STEP[(d + 1) % 4];
        for (int i = 0; i < length; i++) {
            put(x + along[0] * i, 0, z + along[1] * i, "@wood_stairs[facing=" + CivsCanvas.side(d + 2)
                    + ",half=bottom]");
        }
        add(x - along[0], 0, z - along[1], "@wood_trapdoor[facing=" + CivsCanvas.side(d + 3)
                + ",half=bottom,open=true]");
        add(x + along[0] * length, 0, z + along[1] * length, "@wood_trapdoor[facing=" + CivsCanvas.side(d + 1)
                + ",half=bottom,open=true]");
    }

    /** Table for two under a parasol. */
    private void parasol(int x, int z) {
        pile(x, z, 0, 2, "@wood_fence");
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                put(x + dx, 3, z + dz, dx == 0 == (dz == 0) ? "@color_wool" : "white_wool");
            }
        }
        put(x, 4, z, "@color_carpet");
        put(x - 1, 0, z, "@wood_stairs[facing=west,half=bottom]");
        put(x + 1, 0, z, "@wood_stairs[facing=east,half=bottom]");
    }

    // ---- plants -------------------------------------------------------------

    private String leaves() {
        return "@leaf";
    }

    private boolean nether() {
        return log.endsWith("_stem");
    }

    /** Tree of the style: palm, pine, cloud-pruned pine, mushroom or a round crown of {@code reach} blocks. */
    private void tree(int x, int z, int tall, int reach) {
        put(x, -1, z, nether() ? log.replace("_stem", "_nylium") : "grass_block");
        switch (style) {
            case DESERTO -> palm(x, z, tall, reach);
            case NORDICO -> pine(x, z, tall, reach);
            case JAPONES -> bonsai(x, z, tall, reach);
            case COGUMELO -> mushroom(x, z, tall, reach, true);
            default -> {
                crown(x, tall, z, reach, leaves());
                pile(x, z, 0, tall, log + "[axis=y]");
                if (nether()) {
                    add(x, tall - 1, z - 1, "shroomlight");
                }
            }
        }
    }

    private void crown(int x, int y, int z, int reach, String state) {
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                for (int dy = -1; dy <= reach; dy++) {
                    double e = Math.hypot(Math.hypot(dx, dz), dy * 1.25);
                    if (e <= reach + .3 && !(e > reach - .4 && c.chance(.2) && ring(dx, dz) > 0)) {
                        add(x + dx, y + dy, z + dz, state);
                    }
                }
            }
        }
    }

    private void palm(int x, int z, int tall, int reach) {
        String trunk = "stripped_jungle_log[axis=y]";
        String fronds = leaf.endsWith("_leaves") ? "jungle_leaves[persistent=true]" : "@leaf";
        pile(x, z, 0, tall + 1, trunk);
        int top = tall + 2;
        put(x, top, z, fronds);
        for (int d = 0; d < 4; d++) {
            int[] s = ObraGrid.STEP[d];
            int[] t = ObraGrid.STEP[(d + 1) % 4];
            for (int i = 1; i <= Math.max(2, reach); i++) {
                put(x + s[0] * i, i < 2 ? top : top - 1, z + s[1] * i, fronds);
            }
            put(x + s[0] * 2, top, z + s[1] * 2, fronds);
            put(x + s[0] + t[0], top - 1 + (reach > 2 ? 1 : 0), z + s[1] + t[1], fronds);
        }
        add(x, tall + 1, z - 1, "cocoa[age=2,facing=south]");
    }

    private void pine(int x, int z, int tall, int reach) {
        int top = tall + 2;
        for (int y = 2; y <= top; y++) {
            int wide = Math.min(reach, (top - y + 1) / 2 + (top - y) % 2);
            for (int dx = -wide; dx <= wide; dx++) {
                for (int dz = -wide; dz <= wide; dz++) {
                    if (Math.abs(dx) + Math.abs(dz) <= wide) {
                        add(x + dx, y, z + dz, leaves());
                    }
                }
            }
        }
        pile(x, z, 0, top - 1, log + "[axis=y]");
        add(x, top + 1, z, leaves());
    }

    /** Trunk that leans one block over, with flat cushions of leaves at different heights. */
    private void bonsai(int x, int z, int tall, int reach) {
        int side = x > 0 ? -1 : 1;
        int bend = Math.max(1, tall / 2);
        pile(x, z, 0, bend, log + "[axis=y]");
        put(x + side, bend, z, log + "[axis=x]");
        pile(x + side, z, bend + 1, tall, log + "[axis=y]");
        cushion(x + side, tall + 1, z, reach);
        cushion(x - side, bend + 1, z, Math.max(1, reach - 1));
        for (int i = 0; i < reach * 3; i++) {
            int px = x + c.between(-reach, reach);
            int pz = z + c.between(-reach, reach);
            String below = c.get(px, -1, pz);
            if (leaf.equals("cherry_leaves") && below != null && ObraGrid.full(below)) {
                add(px, 0, pz, "pink_petals[facing=" + CivsCanvas.side(i) + ",flower_amount=" + c.between(1, 4) + "]");
            }
        }
    }

    private void cushion(int x, int y, int z, int reach) {
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                if (Math.hypot(dx, dz) <= reach + .3) {
                    add(x + dx, y, z + dz, leaves());
                }
                if (reach > 1 && Math.hypot(dx, dz) <= reach - .8) {
                    add(x + dx, y + 1, z + dz, leaves());
                }
            }
        }
    }

    private void mushroom(int x, int z, int tall, int reach, boolean lit) {
        boolean coloured = c.chance(.7);
        int capBase = lit ? tall + 1 : tall;
        pile(x, z, 0, lit ? tall - 1 : tall, "mushroom_stem");
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                double e = Math.hypot(dx, dz);
                if (e > reach + .4) {
                    continue;
                }
                int up = e > reach - .6 ? 0 : 1;
                boolean dot = Math.floorMod(dx * 2 + dz * 3 + reach, 5) == 0;
                String cap = coloured ? dot ? "white_wool" : "@color_wool" : dot ? "mushroom_stem"
                        : "brown_mushroom_block";
                put(x + dx, capBase + up, z + dz, cap);
                if (reach > 1 && up == 0) {
                    add(x + dx, capBase, z + dz, cap);
                }
            }
        }
        if (lit) {
            put(x, tall, z, "shroomlight");
            if (reach > 1) {
                put(x, capBase, z, coloured ? "@color_wool" : "brown_mushroom_block");
            }
        }
        if (reach > 2) {
            put(x, capBase + 2, z, coloured ? "@color_wool" : "brown_mushroom_block");
        }
    }

    // ---- lamp posts ---------------------------------------------------------

    /**
     * Lamp of the style, never wider than one block to each side.
     *
     * @param d side its arm points to, when it has only one
     */
    private void lamp(int x, int z, int kind, int d) {
        boolean first = kind % 2 == 0;
        int tall = 3 + kind / 2 % 2;
        switch (style) {
            case MEDIEVAL -> {
                put(x, 0, z, first ? "@frame[axis=y]" : "@post");
                pile(x, z, 1, tall, "@wood_fence");
                arms(x, tall, z, "@wood_fence", first ? 1 : 2, d);
                put(x, tall + 1, z, "@wood_slab[type=bottom]");
            }
            case JAPONES -> {
                if (first) { // open stone lantern
                    pile(x, z, 0, tall - 2, "@post");
                    put(x, tall - 1, z, "ochre_froglight[axis=y]");
                    for (int s = 0; s < 4; s++) {
                        int[] at = ObraGrid.STEP[s];
                        put(x + at[0], tall, z + at[1], slab(false));
                    }
                    put(x, tall, z, stone);
                    put(x, tall + 1, z, slab(false));
                } else {
                    put(x, 0, z, stone);
                    pile(x, z, 1, tall, "@wood_fence");
                    arms(x, tall, z, "@wood_slab[type=top]", 2, d);
                    put(x, tall + 1, z, "@roof_slab[type=bottom]");
                }
            }
            case NORDICO -> {
                pile(x, z, 0, tall - 1, first ? "@frame[axis=y]" : "@post");
                if (first) {
                    put(x, tall, z, "@frame[axis=x]");
                    arms(x, tall, z, "@wood_fence", 2, d);
                    put(x, tall + 1, z, "@wood_slab[type=bottom]");
                } else {
                    brazier(x, tall, z);
                }
            }
            case PORTUGUES -> { // iron street lamp
                put(x, 0, z, first ? "white_concrete" : "polished_blackstone");
                put(x, 1, z, first ? "@color_glazed_terracotta" : "polished_blackstone_wall");
                pile(x, z, 2, tall, "polished_blackstone_wall");
                arms(x, tall, z, "iron_bars", 2, d);
                put(x, tall + 1, z, "lantern");
            }
            case DESERTO -> {
                pile(x, z, 0, tall - 1, first ? "@wall" : "@wood_fence");
                if (first) {
                    brazier(x, tall, z);
                } else {
                    put(x, tall, z, "@wood_fence");
                    put(x, tall + 1, z, "white_carpet");
                    arms(x, tall, z, "@wood_fence", 2, d);
                    for (int i = 0; i < 2; i++) {
                        int[] at = ObraGrid.STEP[Math.floorMod(d + 1 + 2 * i, 4)];
                        put(x + at[0], tall + 1, z + at[1], "@color_carpet");
                    }
                }
            }
            case MODERNO -> {
                pile(x, z, 0, tall - 1, first ? "diorite_wall" : "polished_blackstone_wall");
                int[] at = ObraGrid.STEP[Math.floorMod(d, 4)];
                put(x, tall, z, first ? "smooth_quartz" : "polished_blackstone");
                put(x + at[0], tall, z + at[1], first ? "smooth_quartz_slab[type=top]" : "sea_lantern");
                if (first) {
                    put(x + at[0], tall - 1, z + at[1], "end_rod[facing=down]");
                }
            }
            case ELFICO -> {
                pile(x, z, 0, tall, first ? log + "[axis=y]" : "@wood_fence");
                for (int s = 0; s < 4; s++) {
                    int[] at = ObraGrid.STEP[s];
                    put(x + at[0], tall, z + at[1], leaves());
                    if (s % 2 == (d + 1) % 2) {
                        put(x + at[0], tall - 1, z + at[1], "lantern[hanging=true]");
                    }
                }
                put(x, tall + 1, z, leaves());
            }
            case GOTICO -> {
                put(x, 0, z, "polished_blackstone_bricks");
                pile(x, z, 1, tall, "polished_blackstone_brick_wall");
                if (first) {
                    put(x, tall + 1, z, "lantern");
                } else {
                    arms(x, tall, z, "polished_blackstone_brick_wall", 2, d);
                    put(x, tall + 1, z, "polished_blackstone_brick_wall");
                }
            }
            case INDUSTRIAL -> {
                put(x, 0, z, "waxed_cut_copper");
                pile(x, z, 1, tall - 1, "iron_bars");
                put(x, tall, z, first ? "waxed_copper_bulb[lit=true]" : "waxed_cut_copper");
                if (first) {
                    put(x, tall + 1, z, "waxed_cut_copper_slab[type=bottom]");
                } else {
                    arms(x, tall, z, "waxed_cut_copper_slab[type=top]", 2, d);
                }
            }
            case CASTELO -> {
                put(x, 0, z, stone);
                pile(x, z, 1, tall - 1, "@post");
                if (first) {
                    put(x, tall, z, stone);
                    arms(x, tall, z, slab(true), 2, d);
                    put(x, tall + 1, z, "@post");
                } else {
                    brazier(x, tall, z);
                }
            }
            case COGUMELO -> mushroom(x, z, tall - 1, 1, true);
            case CAPSULA -> {
                pile(x, z, 0, tall - 1, "quartz_pillar[axis=y]");
                if (first) {
                    put(x, tall, z, "@color_stained_glass");
                    put(x, tall + 1, z, "sea_lantern");
                    put(x, tall + 2, z, "@color_stained_glass");
                } else {
                    put(x, tall, z, "sea_lantern");
                    for (int s = 0; s < 4; s++) {
                        put(x + ObraGrid.STEP[s][0], tall, z + ObraGrid.STEP[s][1], "@color_stained_glass");
                    }
                    put(x, tall + 1, z, "end_rod[facing=up]");
                }
            }
        }
    }

    /** Arms with a lantern under each: one towards {@code d}, or two across it. */
    private void arms(int x, int y, int z, String state, int count, int d) {
        for (int i = 0; i < count; i++) {
            int[] at = ObraGrid.STEP[Math.floorMod(count == 1 ? d : d + 1 + 2 * i, 4)];
            put(x + at[0], y, z + at[1], state);
            put(x + at[0], y - 1, z + at[1], "lantern[hanging=true]");
        }
    }

    private void brazier(int x, int y, int z) {
        put(x, y - 1, z, "@base");
        put(x, y, z, "campfire[lit=true]");
    }

    // ---- squares ------------------------------------------------------------

    private boolean paved(int x, int z, int trim) {
        return style.round ? Math.hypot(x, z) <= r + .35 : ring(x, z) <= r && Math.abs(x) + Math.abs(z) <= 2 * r - trim;
    }

    private void square() {
        List<Piece> pieces = switch (style) {
            case MEDIEVAL -> List.of(Piece.FOUNTAIN, Piece.WELL, Piece.TREE, Piece.PAVILION, Piece.FIRE);
            case JAPONES -> List.of(Piece.POND, Piece.PAVILION, Piece.TREE, Piece.FOUNTAIN);
            case NORDICO -> List.of(Piece.COLUMN, Piece.FIRE, Piece.WELL, Piece.TREE);
            case PORTUGUES -> List.of(Piece.PAVILION, Piece.FOUNTAIN, Piece.COLUMN, Piece.SPOUTS, Piece.TREE);
            case DESERTO -> List.of(Piece.SPOUTS, Piece.TREE, Piece.PAVILION, Piece.COLUMN, Piece.POND);
            case MODERNO -> List.of(Piece.SPHERE, Piece.SPOUTS, Piece.POND, Piece.TREE);
            case ELFICO -> List.of(Piece.TREE, Piece.POND, Piece.PAVILION, Piece.FOUNTAIN);
            case GOTICO -> List.of(Piece.COLUMN, Piece.FOUNTAIN, Piece.PAVILION, Piece.SPOUTS);
            case INDUSTRIAL -> List.of(Piece.COLUMN, Piece.SPHERE, Piece.FOUNTAIN, Piece.SPOUTS);
            case CASTELO -> List.of(Piece.FOUNTAIN, Piece.COLUMN, Piece.WELL, Piece.SPOUTS);
            case COGUMELO -> List.of(Piece.MUSHROOM, Piece.WELL, Piece.POND, Piece.FOUNTAIN);
            case CAPSULA -> List.of(Piece.SPHERE, Piece.FOUNTAIN, Piece.PAVILION, Piece.POND);
        };
        Piece piece = pieces.get(plan % pieces.size());
        int page = plan / pieces.size() + plan;
        int trim = new int[]{0, 2, 4}[page % 3];
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                if (paved(x, z, trim)) {
                    boolean rim = !paved(x + 1, z, trim) || !paved(x - 1, z, trim) || !paved(x, z + 1, trim)
                            || !paved(x, z - 1, trim);
                    ground(x, z, paving(x, z, rim, page % 2 == 0));
                }
            }
        }
        switch (piece) {
            case FOUNTAIN -> fountain(page);
            case SPOUTS -> spouts(page);
            case WELL -> well();
            case PAVILION -> pavilion();
            case COLUMN -> column(page);
            case TREE -> {
                for (int x = -2; x <= 2; x++) {
                    for (int z = -2; z <= 2; z++) {
                        if (oct(x, z) <= 2) {
                            bed(x, z, .5);
                        }
                    }
                }
                put(0, 0, 0, ObraGrid.AIR);
                tree(0, 0, 4, 3);
                roundBench();
            }
            case SPHERE -> sphere();
            case MUSHROOM -> {
                for (int x = -2; x <= 2; x++) {
                    for (int z = -2; z <= 2; z++) {
                        ground(x, z, Math.abs(x) + Math.abs(z) < 4 ? "mycelium" : "grass_block");
                    }
                }
                mushroom(0, 0, 5, 3, true);
                mushroom(2, 1, 2, 1, true);
                mushroom(-2, 2, 1, 1, false);
                add(-1, 0, -2, "red_mushroom");
                add(2, 0, -2, "brown_mushroom");
            }
            case FIRE -> fire();
            case POND -> pond(3, page);
        }
        int k = style.round || trim > 2 ? r - 2 : r - 1;
        for (int i = 0; i < 4; i++) {
            int sx = i % 2 == 0 ? 1 : -1;
            int sz = i < 2 ? -1 : 1;
            corner(sx * k, sz * k, sx, sz, (page + (sz > 0 ? 1 : 0)) % 4);
        }
        for (int s : new int[]{-1, 1}) { // benches on both sides, looking at the middle
            if (page % 3 != 2) {
                bench(s * (r - 1), s, s > 0 ? 3 : 1, 3);
            }
        }
    }

    private String paving(int x, int z, boolean rim, boolean even) {
        int m = ring(x, z);
        return switch (style) {
            case PORTUGUES -> rim ? "calcite" : Math.floorMod(z + (int) Math.round(1.4 * Math.sin(x * 1.05)), 4) < 2
                    ? "calcite" : even ? "polished_blackstone" : "@color_terracotta"; // Lisbon's waves
            case MODERNO -> rim || Math.floorMod(even ? x : z, 4) == 0 ? accent : stone;
            case ELFICO, COGUMELO, CAPSULA -> Math.round(Math.hypot(x, z)) % 3 == 0 ? accent : c.chance(.15)
                    && style != CivsStyle.CAPSULA ? "moss_block" : stone;
            case JAPONES, NORDICO, MEDIEVAL -> rim ? accent : x == 0 || z == 0 ? stone : c.chance(.25) ? accent
                    : c.chance(.2) ? "gravel" : stone;
            case GOTICO, CASTELO -> rim || Math.abs(x) == Math.abs(z) || even && (x == 0 || z == 0) ? accent : stone;
            default -> rim || (even ? m % 3 == 1 : Math.floorMod(Math.floorDiv(x, 2) + Math.floorDiv(z, 2), 2) == 0)
                    ? accent : stone;
        };
    }

    private void corner(int x, int z, int sx, int sz, int kind) {
        if (kind == 0 || kind == 2) {
            lamp(x, z, plan % 4, sx > 0 ? 3 : 1);
        } else if (kind == 1) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (c.get(x + dx, -1, z + dz) != null && c.in(x + dx, z + dz)) {
                        bed(x + dx, z + dz, .6);
                    }
                }
            }
            c.clear(x, 0, z);
            tree(x, z, 3, 1);
        } else {
            parasol(x, z);
        }
        if (kind == 2) { // flowers behind the lamp
            for (int i = -1; i <= 1; i++) {
                for (int[] at : new int[][]{{x + sx, z + i}, {x + i, z + sz}}) {
                    if (c.in(at[0], at[1]) && c.get(at[0], -1, at[1]) != null) {
                        bed(at[0], at[1], .8);
                    }
                }
            }
        }
    }

    /** Pool with a stone rim: stairs with their back to the water, full blocks on the corners. */
    private void pool(int rad, boolean round) {
        for (int x = -rad; x <= rad; x++) {
            for (int z = -rad; z <= rad; z++) {
                if (inPool(x, z, rad, round)) {
                    int open = -1;
                    int sides = 0;
                    boolean edge = false;
                    for (int d = 0; d < 4; d++) {
                        int nx = x + ObraGrid.STEP[d][0];
                        int nz = z + ObraGrid.STEP[d][1];
                        edge |= !inPool(nx, nz, rad, round);
                    }
                    for (int d = 0; d < 4 && edge; d++) {
                        if (inPool(x + ObraGrid.STEP[d][0], z + ObraGrid.STEP[d][1], rad, round)
                                && !inPool(x - ObraGrid.STEP[d][0], z - ObraGrid.STEP[d][1], rad, round)) {
                            open = d;
                            sides++;
                        }
                    }
                    put(x, -1, z, accent);
                    put(x, 0, z, !edge ? "water" : sides == 1 ? stairs(open, false) : stone);
                }
            }
        }
    }

    private static boolean inPool(int x, int z, int rad, boolean round) {
        return round ? Math.hypot(x, z) <= rad + .3 : ring(x, z) <= rad;
    }

    /** Water running over the top of a column on its four sides; every state is the one the game would give it. */
    private void fall(int x, int z, int top) {
        put(x, top, z, "water");
        for (int[] s : ObraGrid.STEP) {
            put(x + s[0], top, z + s[1], "water[level=1]");
            pile(x + s[0], z + s[1], 1, top - 1, "water[level=8]");
        }
    }

    private void fountain(int page) {
        boolean round = style.round || page % 2 == 1;
        pool(3, round);
        int top = 3 + page / 2 % 2;
        pile(0, 0, 0, top - 1, stone);
        fall(0, 0, top);
        for (int x : new int[]{-2, 2}) { // small pillars in the corners of the pool
            for (int z : new int[]{-2, 2}) {
                if (!round) {
                    put(x, 0, z, stone);
                    put(x, 1, z, "@post");
                    put(x, 2, z, light());
                }
            }
        }
    }

    private String light() {
        return switch (style) {
            case GOTICO -> "soul_lantern";
            case MODERNO, CAPSULA -> "end_rod[facing=up]";
            default -> "lantern";
        };
    }

    /** Four spouts around a tiled star, or jets of glass in the modern styles. */
    private void spouts(int page) {
        pool(3, false);
        boolean glass = style == CivsStyle.MODERNO || style == CivsStyle.CAPSULA;
        String tile = style == CivsStyle.DESERTO || style == CivsStyle.PORTUGUES ? "@color_glazed_terracotta" : accent;
        for (int x : new int[]{-3, 3}) {
            for (int z : new int[]{-3, 3}) {
                put(x, 0, z, stone);
                put(x, 1, z, tile);
                put(x, 2, z, light());
            }
        }
        put(0, 0, 0, tile);
        put(0, 1, 0, glass ? "sea_lantern" : tile);
        if (glass) {
            for (int[] at : new int[][]{{0, 0, 4}, {1, 1, 2}, {-1, -1, 2}, {1, -1, 1}, {-1, 1, 1}}) {
                pile(at[0], at[1], at[0] == 0 ? 2 : 0, at[2], "light_blue_stained_glass");
            }
        } else {
            for (int[] s : ObraGrid.STEP) { // low walls that carry the water from the rim to the middle
                put(s[0] * 2, 0, s[1] * 2, page % 2 == 0 ? tile : "water");
                put(s[0], 0, s[1], "water");
            }
            fall(0, 0, 2);
        }
    }

    private void well() {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                boolean middle = x == 0 && z == 0;
                put(x, -1, z, middle ? "water" : stone);
                put(x, 0, z, middle ? "water" : stone);
            }
        }
        put(0, -2, 0, stone);
        for (int s : new int[]{-1, 1}) {
            pile(s, 0, 1, 2, "@wood_fence");
            for (int x = -1; x <= 1; x++) {
                put(x, 3, s, "@roof_stairs[facing=" + (s < 0 ? "south" : "north") + ",half=bottom]");
            }
            put(s, 3, 0, "@trim");
            put(s, 4, 0, "@roof_slab[type=bottom]");
        }
        put(0, 3, 0, "@frame[axis=x]");
        put(0, 4, 0, "@roof_slab[type=bottom]");
        put(0, 2, 0, "iron_chain[axis=y]");
        put(0, 1, 0, "lantern[hanging=true]");
        bench(1, 3, 0, 3);
        put(-3, 0, 0, "water_cauldron[level=3]");
        put(3, 0, 0, "barrel[facing=up]");
    }

    /** Roof of the style over eight posts, from height {@code y} up. */
    private void cover(int half, int y) {
        CivsStyle.Roof roof = style.roofs[0];
        int slope = switch (roof) { // halves of a block for each step inwards
            case TERRACE, SLAB, KEEP, SAW, SHED -> 0;
            case CONE, STEEP -> 3;
            default -> 2;
        };
        boolean dome = roof == CivsStyle.Roof.DOME || roof == CivsStyle.Roof.CAP;
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                int in = half - oct(x, z);
                if (in < 0) {
                    continue;
                }
                int up = dome ? Math.min(in, 2) : slope * in / 2;
                int from = in == 0 ? 0 : Math.min(up, (dome ? Math.min(in - 1, 2) : slope * (in - 1) / 2) + 1);
                String tile = switch (style) {
                    case COGUMELO -> Math.floorMod(x * 2 + z * 3, 5) == 0 ? "white_wool" : "@color_wool";
                    case CAPSULA -> in == 0 ? "@wall" : "@color_stained_glass";
                    case DESERTO -> Math.floorMod(x, 2) == 0 ? "@color_wool" : "white_wool";
                    default -> "@roof";
                };
                pile(x, z, y + from, y + up, tile);
                if (slope == 0 && in == 0 && style == CivsStyle.CASTELO && Math.floorMod(x + z, 2) == 0) {
                    put(x, y + 1, z, stone);
                }
                if (slope == 0 && in == 1 && style == CivsStyle.MODERNO) {
                    put(x, y + 1, z, leaves());
                }
            }
        }
        if (slope > 0 && !dome) {
            put(0, y + slope * half / 2 + 1, 0, style == CivsStyle.GOTICO ? "@post" : "@wood_fence");
        }
    }

    /** Bandstand, tea house or tent: eight posts on a platform of one step. */
    private void pavilion() {
        String post = switch (style) {
            case DESERTO, MEDIEVAL, ELFICO -> "@wood_fence";
            case JAPONES, NORDICO -> "@frame[axis=y]";
            case CAPSULA -> "quartz_pillar[axis=y]";
            case PORTUGUES -> "polished_blackstone_wall";
            default -> "@post";
        };
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                int m = oct(x, z);
                if (m > 3) {
                    continue;
                }
                put(x, 0, z, m == 3 ? stone : "@floor");
                boolean corner = Math.abs(x) == 3 && Math.abs(z) == 1 || Math.abs(x) == 1 && Math.abs(z) == 3;
                if (corner) {
                    pile(x, z, 1, 3, post);
                } else if (m == 3 && !(x == 0 && z == -3)) {
                    put(x, 1, z, style.flat() ? "@post" : "@wood_fence");
                }
            }
        }
        put(0, 0, -4, stairs(2, false));
        cover(style.flat() ? 3 : 4, 4);
        int hang = 4;
        while (ObraGrid.empty(c.get(0, hang, 0))) {
            hang++;
        }
        put(0, hang - 1, 0, "lantern[hanging=true]");
        switch (style) {
            case JAPONES -> {
                put(0, 1, 1, "@wood_slab[type=bottom]");
                put(0, 1, 2, "@color_carpet");
                put(-1, 1, 1, "@color_carpet");
                put(1, 1, 1, "@color_carpet");
            }
            case DESERTO -> {
                for (int x = -2; x <= 2; x++) {
                    put(x, 1, 2, "@color_wool");
                }
                put(0, 1, 0, "@color_carpet");
            }
            case CAPSULA -> {
                put(0, 1, 1, "sea_lantern");
                put(0, 2, 1, "flowering_azalea");
            }
            default -> {
                put(-1, 1, 2, "note_block");
                put(1, 1, 2, "jukebox");
                put(0, 1, 2, "@wood_stairs[facing=south,half=bottom]");
            }
        }
    }

    /** Tall stone of the style on two steps: runes, pillory, clock tower, spire or obelisk. */
    private void column(int page) {
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                int m = ring(x, z);
                if (m == 2) {
                    int d = Math.abs(x) == 2 && Math.abs(z) == 2 ? -1 : z == -2 ? 2 : z == 2 ? 0 : x == -2 ? 1 : 3;
                    put(x, 0, z, d < 0 ? slab(false) : stairs(d, false));
                } else {
                    put(x, 0, z, stone);
                    if (m == 1) {
                        put(x, 1, z, x != 0 && z != 0 ? slab(false) : stairs(z == -1 ? 2 : z == 1 ? 0 : x == -1 ? 1
                                : 3, false));
                    }
                }
            }
        }
        put(0, 1, 0, stone);
        switch (style) {
            case NORDICO -> { // rune stones
                for (int[] at : new int[][]{{0, 0, 6}, {-1, 0, 5}, {1, 0, 4}}) {
                    pile(at[0], at[1], 1, at[2], stone);
                }
                put(0, 3, 0, "chiseled_deepslate");
                put(0, 5, 0, "chiseled_deepslate");
                put(-1, 3, 0, "chiseled_stone_bricks");
                put(1, 2, 0, "chiseled_stone_bricks");
                put(0, 2, -1, "soul_lantern");
                for (int x : new int[]{-3, 3}) {
                    for (int z : new int[]{-3, 3}) {
                        put(x, 0, z, stone);
                        put(x, 1, z, page % 2 == 0 ? "campfire[lit=true]" : "@post");
                    }
                }
            }
            case PORTUGUES -> { // pillory with its sphere
                pile(0, 0, 2, 6, "quartz_pillar[axis=y]");
                put(0, 7, 0, "chiseled_quartz_block");
                put(0, 8, 0, "waxed_copper_grate");
                put(0, 9, 0, "iron_bars");
                for (int[] s : ObraGrid.STEP) {
                    put(s[0], 7, s[1], "iron_bars");
                    put(s[0], 6, s[1], "lantern[hanging=true]");
                }
            }
            case INDUSTRIAL -> { // clock tower
                for (int y = 2; y < 8; y++) {
                    for (int x = -1; x <= 1; x++) {
                        for (int z = -1; z <= 1; z++) {
                            boolean edge = x != 0 && z != 0;
                            put(x, y, z, edge ? "waxed_cut_copper" : y == 6 && (x == 0) != (z == 0)
                                    ? "waxed_copper_bulb[lit=true]" : y == 4 && !(x == 0 && z == 0) ? "iron_bars" : accent);
                        }
                    }
                }
                for (int x = -1; x <= 1; x++) {
                    for (int z = -1; z <= 1; z++) {
                        put(x, 1, z, stone);
                        put(x, 8, z, x == 0 && z == 0 ? "waxed_cut_copper" : "waxed_cut_copper_slab[type=bottom]");
                    }
                }
                put(0, 9, 0, "waxed_cut_copper");
                put(0, 10, 0, "iron_bars");
            }
            case GOTICO -> { // spire
                pile(0, 0, 2, 7, accent);
                for (int[] s : ObraGrid.STEP) {
                    pile(s[0], s[1], 2, 4, "@post");
                    put(s[0], 5, s[1], "soul_lantern");
                    put(s[0], 1, s[1], stone);
                }
                pile(0, 0, 8, 9, "@post");
                put(0, 10, 0, "amethyst_cluster[facing=up]");
            }
            case CASTELO -> {
                pile(0, 0, 2, 5, stone);
                for (int d = 0; d < 4; d++) {
                    int[] s = ObraGrid.STEP[d];
                    put(s[0], 4, s[1], "@color_wall_banner[facing=" + CivsCanvas.side(d) + "]");
                    put(s[0], 6, s[1], stairs(d + 2, true));
                }
                put(0, 6, 0, stone);
                put(0, 7, 0, "campfire[lit=true]");
            }
            default -> { // obelisk
                pile(0, 0, 2, 7, "@wall");
                for (int[] s : ObraGrid.STEP) {
                    pile(s[0], s[1], 1, 3, "@wall");
                }
                put(0, 4, -1, "@color_wall_banner[facing=north]");
                put(0, 8, 0, "ochre_froglight[axis=y]");
                put(0, 9, 0, slab(false));
            }
        }
    }

    /** Benches on the four sides of a tree, looking outwards, with lights between them. */
    private void roundBench() {
        for (int d = 0; d < 4; d++) {
            int[] s = ObraGrid.STEP[d];
            int[] t = ObraGrid.STEP[(d + 1) % 4];
            for (int i = -1; i <= 1; i++) {
                put(s[0] * 3 + t[0] * i, 0, s[1] * 3 + t[1] * i, "@wood_stairs[facing=" + CivsCanvas.side(d + 2)
                        + ",half=bottom]");
            }
            put(s[0] * 2 + t[0] * 2, 0, s[1] * 2 + t[1] * 2, "@post");
            put(s[0] * 2 + t[0] * 2, 1, s[1] * 2 + t[1] * 2, light());
        }
    }

    /** Dragon ball, copper globe or a ball of rings on its pedestal, with water around it. */
    private void sphere() {
        pool(3, true);
        put(0, 0, 0, stone);
        put(0, 1, 0, "quartz_pillar[axis=y]");
        int mid = 4;
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 2; z++) {
                    int d = x * x + y * y + z * z;
                    if (d <= 6) {
                        boolean face = Math.abs(z) == 2 || Math.abs(x) == 2 && style != CivsStyle.CAPSULA;
                        put(x, mid + y, z, switch (style) {
                            case CAPSULA -> face && x == 0 && y == 0 ? "red_concrete" : d <= 2 ? "ochre_froglight[axis=y]"
                                    : face && Math.abs(x) + Math.abs(y) == 2 ? "orange_concrete" : "orange_stained_glass";
                            case INDUSTRIAL -> y == 0 ? "waxed_oxidized_copper" : x == 0 || z == 0 ? "waxed_copper_block"
                                    : "waxed_weathered_copper";
                            default -> y == 0 || x == 0 && z != 0 ? "@color_concrete" : d <= 2 ? "sea_lantern"
                                    : "white_stained_glass";
                        });
                    }
                }
            }
        }
    }

    private void fire() {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                put(x, -1, z, x == 0 && z == 0 ? "hay_block[axis=y]" : "coarse_dirt");
                put(x, 0, z, x == 0 && z == 0 ? "campfire[lit=true,signal_fire=true]" : slab(false));
            }
        }
        for (int d = 0; d < 4; d++) { // logs to sit on, and the spit
            int[] s = ObraGrid.STEP[d];
            int[] t = ObraGrid.STEP[(d + 1) % 4];
            for (int i = -1; i <= 1; i++) {
                put(s[0] * 3 + t[0] * i, 0, s[1] * 3 + t[1] * i, "@frame[axis=" + (d % 2 == 0 ? "x" : "z") + "]");
            }
        }
        for (int x : new int[]{-1, 1}) {
            put(x, 0, 0, stone);
            pile(x, 0, 1, 2, "@wood_fence");
        }
        put(0, 2, 0, "@wood_fence");
        put(0, 1, 0, "iron_chain[axis=y]");
    }

    /** Pond with stones, reeds and lilies; the water lies in the ground, closed on every side. */
    private void pond(int rad, int page) {
        double tilt = page % 2 == 0 ? .8 : 1.25;
        for (int x = -rad; x <= rad; x++) {
            for (int z = -rad; z <= rad; z++) {
                double e = Math.hypot(x * tilt, z / tilt) / rad;
                if (e <= .98 && ring(x, z) < rad) {
                    put(x, -1, z, "water");
                    put(x, -2, z, c.chance(.5) ? "sand" : "gravel");
                    if (c.chance(.22)) {
                        add(x, 0, z, "lily_pad");
                    }
                } else if (oct(x, z) <= rad) {
                    ground(x, z, "grass_block");
                    if (c.chance(.3)) {
                        add(x, 0, z, c.pick(stone, "@post", slab(false)));
                    } else if (c.chance(.5)) {
                        add(x, 0, z, flower());
                    }
                }
            }
        }
        if (style == CivsStyle.MODERNO || style == CivsStyle.CAPSULA) {
            for (int z = -rad; z <= rad; z++) { // stepping slabs
                put(0, -1, z, accent);
                put(0, 0, z, ObraGrid.AIR);
            }
        }
        int x = page % 2 == 0 ? rad : -rad;
        ground(x, 1, "grass_block");
        c.clear(x, 0, 1);
        if (style == CivsStyle.COGUMELO) {
            mushroom(x, 1, 3, 1, true);
        } else {
            tree(x, 1, 3, 2);
        }
        ground(-x, -1, "grass_block");
        c.clear(-x, 0, -1);
        lamp(-x, -1, 0, x > 0 ? 1 : 3);
    }

    // ---- gardens ------------------------------------------------------------

    private void garden() {
        List<Garden> all = switch (style) {
            case JAPONES -> List.of(Garden.ZEN, Garden.POND, Garden.ROUND);
            case MODERNO -> List.of(Garden.ZEN, Garden.CROSS, Garden.POND);
            case DESERTO -> List.of(Garden.DRY, Garden.POND, Garden.CROSS);
            case ELFICO, COGUMELO -> List.of(Garden.FAIRY, Garden.POND, Garden.ROUND);
            default -> List.of(Garden.CROSS, Garden.ROUND, Garden.POND);
        };
        Garden kind = all.get(plan % all.size());
        int page = plan / all.size() + plan;
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                ground(x, z, "grass_block");
            }
        }
        border(page);
        for (int z = -r; z <= 0; z++) {
            path(0, z);
        }
        switch (kind) {
            case CROSS -> {
                for (int i = 1 - r; i < r; i++) {
                    path(i, 0);
                    path(0, i);
                }
                for (int x : new int[]{-1, 1}) {
                    for (int z : new int[]{-1, 1}) {
                        quarter(x, z, page);
                    }
                }
                put(0, 0, 0, stone);
                put(0, 1, 0, "@post");
                put(0, 2, 0, light());
                if (page % 3 == 2) {
                    bench(1, r - 1, 0, 3);
                } else {
                    pergola();
                }
            }
            case ROUND -> {
                for (int x = 1 - r; x < r; x++) {
                    for (int z = 1 - r; z < r; z++) {
                        long d = Math.round(Math.hypot(x, z));
                        if (d == 2) {
                            path(x, z);
                        } else if (z > 0 || x != 0) {
                            bed(x, z, d < 2 ? .9 : .55);
                        }
                    }
                }
                ground(0, 0, "grass_block");
                c.clear(0, 0, 0);
                tree(0, 0, 3, 2);
                lamp(r - 1, r - 1, page, 3);
                lamp(1 - r, r - 1, page, 1);
                bench(1, r - 1, 0, 3);
            }
            case ZEN -> zen(page);
            case POND -> {
                pond(3, page);
                for (int z = -r; z < -2; z++) {
                    path(0, z);
                }
                bench(1, r - 1, 0, 3);
            }
            case DRY -> dry(page);
            case FAIRY -> fairy(page);
        }
    }

    private void path(int x, int z) {
        c.clear(x, 0, z);
        put(x, -1, z, switch (style) {
            case MEDIEVAL, NORDICO, ELFICO, COGUMELO -> "dirt_path";
            case JAPONES -> c.chance(.5) ? stone : "gravel";
            case PORTUGUES -> (x + z & 1) == 0 ? "calcite" : "polished_blackstone";
            default -> stone;
        });
    }

    /** Hedge, fence or low wall around the garden, with an arch over the way in. */
    private void border(int page) {
        String fence = switch (style) {
            case GOTICO, INDUSTRIAL -> "iron_bars";
            case CASTELO, DESERTO -> "@post";
            case MODERNO, CAPSULA, ELFICO -> "@leaf";
            case PORTUGUES -> page % 2 == 0 ? "@leaf" : "@wall";
            default -> page % 2 == 0 ? "@wood_fence" : "@leaf";
        };
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                if (ring(x, z) == r && x != 0) {
                    boolean corner = Math.abs(x) == r && Math.abs(z) == r;
                    put(x, 0, z, corner || Math.abs(x) == 1 && z == -r ? post() : fence);
                    if (corner) {
                        put(x, 1, z, style == CivsStyle.CAPSULA || style == CivsStyle.MODERNO ? "end_rod[facing=up]"
                                : fence.equals("@leaf") ? "@leaf" : slab(false));
                    }
                } else if (x == 0 && z == r) {
                    put(x, 0, z, fence);
                }
            }
        }
        for (int x : new int[]{-1, 1}) {
            pile(x, -r, 1, 2, switch (style) {
                case MEDIEVAL, NORDICO, ELFICO, JAPONES -> "@wood_fence";
                case MODERNO -> "polished_blackstone_wall";
                case CAPSULA -> "diorite_wall";
                case INDUSTRIAL -> "iron_bars";
                default -> "@post";
            });
        }
        for (int x = -1; x <= 1; x++) {
            put(x, 3, -r, switch (style) {
                case ELFICO, COGUMELO -> "@leaf";
                case JAPONES, NORDICO, MEDIEVAL -> "@roof_slab[type=bottom]";
                case DESERTO -> x == 0 ? "white_wool" : "@color_wool";
                case CAPSULA -> "@color_concrete";
                default -> slab(false);
            });
        }
        if (style == CivsStyle.JAPONES) {
            put(-2, 3, -r, "@roof_slab[type=bottom]");
            put(2, 3, -r, "@roof_slab[type=bottom]");
        }
        put(0, 2, -r, style == CivsStyle.CAPSULA || style == CivsStyle.MODERNO ? ObraGrid.AIR
                : "lantern[hanging=true]");
    }

    private String post() {
        return switch (style) {
            case MEDIEVAL, NORDICO -> "@frame[axis=y]";
            case JAPONES -> "@color_terracotta";
            case PORTUGUES, DESERTO, COGUMELO -> "@wall";
            case CAPSULA -> "quartz_pillar[axis=y]";
            case INDUSTRIAL -> "waxed_cut_copper";
            case ELFICO -> log + "[axis=y]";
            default -> stone;
        };
    }

    private void quarter(int sx, int sz, int page) {
        for (int i = 1; i < r; i++) {
            for (int j = 1; j < r; j++) {
                boolean rim = i == 1 || j == 1 || i == r - 1 || j == r - 1;
                if (page % 3 == 0 && rim && i + j > 2) {
                    ground(sx * i, sz * j, "grass_block");
                    put(sx * i, 0, sz * j, (i + j) % 2 == 0 ? flower() : "@leaf");
                } else {
                    bed(sx * i, sz * j, page % 3 == 1 ? .95 : .65);
                }
            }
        }
        c.clear(sx * 2, 0, sz * 2);
        if (page % 3 == 2) {
            tree(sx * 2, sz * 2, 2, 1);
        } else {
            put(sx * 2, 0, sz * 2, "@leaf");
            put(sx * 2, 1, sz * 2, style == CivsStyle.INDUSTRIAL ? "lantern" : "@leaf");
        }
    }

    /** Bench at the back under a trellis. */
    private void pergola() {
        for (int x : new int[]{-2, 2}) {
            ground(x, r - 1, stone);
            c.clear(x, 0, r - 1);
            pile(x, r - 1, 0, 2, "@wood_fence");
        }
        for (int x = -2; x <= 2; x++) {
            put(x, 3, r - 1, c.chance(.6) ? "@leaf" : "@wood_slab[type=bottom]");
            put(x, 3, r - 2, Math.abs(x) == 1 ? "@wood_slab[type=bottom]" : ObraGrid.AIR);
        }
        for (int x = -1; x <= 1; x++) {
            path(x, r - 1);
            path(x, r - 2);
        }
        for (int x = -1; x <= 1; x++) {
            put(x, 0, r - 1, "@wood_stairs[facing=south,half=bottom]");
        }
    }

    /** Raked sand around a few rocks. */
    private void zen(int page) {
        boolean modern = style == CivsStyle.MODERNO;
        for (int x = 1 - r; x < r; x++) {
            for (int z = 1 - r; z < r; z++) {
                if (x == 0 && z < 0) {
                    continue;
                }
                double d = Math.min(Math.hypot(x - 2, z - 1), Math.hypot(x + 2, z + 1));
                boolean line = d < 2.6 ? Math.round(d) % 2 == 0 : Math.floorMod(page % 2 == 0 ? z : x, 2) == 0;
                ground(x, z, modern ? line ? "smooth_quartz" : "light_gray_concrete" : line ? "sandstone" : "smooth_sandstone");
            }
        }
        for (int[] rock : new int[][]{{2, 1, 2}, {-2, -1, 1}, {-1, 2, 1}}) {
            pile(rock[0], rock[1], 0, rock[2] - 1, stone);
            add(rock[0] + 1, 0, rock[1], slab(false));
            add(rock[0], 0, rock[1] + 1, modern ? slab(false) : "moss_carpet");
        }
        ground(-3, 3, "grass_block");
        tree(-3, 3, 3, 2);
        lamp(3, -3, 0, 3);
        bench(2, r - 1, 0, 2);
    }

    private void dry(int page) {
        for (int x = 1 - r; x < r; x++) {
            for (int z = 1 - r; z < r; z++) {
                if (x == 0 && z <= 0) {
                    continue;
                }
                ground(x, z, c.chance(.25) ? "red_sand" : "sand");
                boolean odd = (x & 1) == 1 && (z & 1) == 1;
                if (odd && c.chance(.5)) {
                    pile(x, z, 0, c.between(0, 1), "cactus");
                } else if (!odd && c.chance(.12)) {
                    put(x, 0, z, "dead_bush");
                }
            }
        }
        for (int x = 1; x <= 3; x++) {
            for (int z = 1; z <= 3; z++) {
                c.clear(x, 0, z);
                c.clear(x, 1, z);
            }
        }
        tree(2, 2, 3, 2);
        lamp(1 - r, 1 - r, page, 1);
        bench(1, r - 1, 0, 2);
    }

    private void fairy(int page) {
        for (int x = 1 - r; x < r; x++) {
            for (int z = 1 - r; z < r; z++) {
                int way = (int) Math.round(1.6 * Math.sin((z + r) * .9));
                if (Math.abs(x - way) < 1 && z < 3 || z < 1 - r + 1 && Math.abs(x) <= Math.abs(way)) {
                    path(x, z);
                } else {
                    bed(x, z, .4);
                    if (c.chance(.15)) {
                        put(x, -1, z, "moss_block");
                    }
                }
            }
        }
        for (int[] at : new int[][]{{-3, 2, 3}, {3, 0, 2}, {-3, -2, 1}}) {
            c.clear(at[0], 0, at[1]);
            mushroom(at[0], at[1], at[2], 1, true);
        }
        c.clear(2, 0, 3);
        if (page % 2 == 0) {
            crown(2, 1, 3, 1, "@leaf"); // little door in a bush
            put(2, 0, 2, "@wood_trapdoor[facing=north,half=bottom,open=true]");
        } else {
            tree(2, 3, 2, 1);
        }
    }

    // ---- bridges ------------------------------------------------------------

    /** Stream across the plot, closed at both ends, and a bridge over it. */
    private void bridge() {
        double phase = plan * 1.7;
        for (int x = -r; x <= r; x++) {
            int middle = (int) Math.round(Math.sin(x * .7 + phase));
            for (int z = -r; z <= r; z++) {
                boolean water = Math.abs(x) < r && Math.abs(z - middle) <= (Math.abs(x) == r - 1 ? 1 : 2)
                        || Math.abs(x) <= 2 && Math.abs(z) <= 2;
                ground(x, z, water ? "water" : "grass_block");
                if (water) {
                    put(x, -2, z, c.chance(.4) ? "sand" : c.chance(.5) ? "clay" : "gravel");
                    if (Math.abs(x) > 2 && c.chance(.2)) {
                        add(x, 0, z, "lily_pad");
                    }
                } else if (Math.abs(x) > 2) {
                    bank(x, z);
                }
            }
        }
        span(plan % 2 == 0);
        if (plan % 3 != 0) {
            int x = plan % 3 == 1 ? r - 1 : 1 - r;
            c.clear(x, 0, r - 1);
            tree(x, r - 1, 3, style == CivsStyle.JAPONES ? 2 : 1);
        }
    }

    private void bank(int x, int z) {
        boolean wet = false;
        for (int[] s : ObraGrid.STEP) {
            wet |= "water".equals(c.get(x + s[0], -1, z + s[1]));
        }
        if (wet && c.chance(.3)) {
            put(x, 0, z, c.pick(stone, slab(false), "@post"));
        } else if (c.chance(.35)) {
            put(x, 0, z, c.chance(.5) ? flower() : "short_grass");
        }
    }

    /** Three blocks wide from north to south: steps, a deck two blocks up and rails that follow it. */
    private void span(boolean steep) {
        String way = switch (style) {
            case MEDIEVAL, CASTELO, GOTICO, PORTUGUES, DESERTO -> cut;
            case INDUSTRIAL -> "waxed_cut_copper";
            case MODERNO, CAPSULA -> "smooth_quartz";
            default -> "@wood";
        };
        String solid = way.equals("@wood") ? "@wood_planks" : way.equals(cut) ? stone : way.equals("smooth_quartz")
                ? "smooth_quartz" : way;
        String rail = switch (style) {
            case MEDIEVAL, CASTELO, PORTUGUES, DESERTO -> "@post";
            case GOTICO, INDUSTRIAL -> "iron_bars";
            case MODERNO, CAPSULA -> "@color_stained_glass_pane";
            default -> "@wood_fence";
        };
        boolean arch = way.equals(cut);
        for (int z = -r; z <= r; z++) {
            int a = Math.abs(z);
            int up = z < 0 ? 2 : 0;
            for (int x = -2; x <= 2; x++) {
                boolean side = Math.abs(x) == 2;
                if (a == r) {
                    if (!side) {
                        put(x, -1, z, solid);
                        put(x, 0, z, ObraGrid.AIR);
                    }
                    continue;
                }
                int top; // height of the block people walk on
                String step;
                if (steep) {
                    top = a >= 4 ? 0 : a == 3 ? 1 : 1;
                    step = a >= 3 ? way + "_stairs[facing=" + CivsCanvas.side(up) + ",half=bottom]" : null;
                } else {
                    top = a >= 3 ? 0 : 1;
                    step = way + "_slab[type=" + (a == 4 || a == 2 ? "bottom" : "top") + "]";
                }
                put(x, top, z, step == null || side ? solid : step);
                if (top > 0 && a >= 2 && (arch || a == 3)) {
                    put(x, 0, z, a == 2 ? way + "_stairs[facing=" + CivsCanvas.side(up + 2) + ",half=top]" : solid);
                }
                if (side) {
                    put(x, top + 1, z, rail);
                }
            }
        }
        for (int x : new int[]{-2, 2}) { // lights at both ends
            for (int z : new int[]{1 - r, r - 1}) {
                put(x, 0, z, solid);
                put(x, 1, z, rail.contains("pane") || rail.equals("iron_bars") ? stone : rail);
                put(x, 2, z, light());
            }
        }
        if (style == CivsStyle.JAPONES || style == CivsStyle.NORDICO || style == CivsStyle.ELFICO) {
            for (int x : new int[]{-2, 2}) {
                pile(x, 0, 2, 3, "@wood_fence");
                put(x, 4, 0, style == CivsStyle.ELFICO ? "@leaf" : "lantern");
            }
        }
    }
}
