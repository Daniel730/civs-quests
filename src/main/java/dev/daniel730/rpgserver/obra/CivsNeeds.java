package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsCanvas.Cell;
import dev.daniel730.rpgserver.obra.CivsCanvas.Opening;
import dev.daniel730.rpgserver.obra.CivsCanvas.Spot;
import dev.daniel730.rpgserver.obra.CivsSpec.Need;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Adds to a drawing whatever Civs still asks for: furniture inside, goods on show, the rest underground. */
final class CivsNeeds {

    private static final Set<String> SHOWN = Set.of("clay", "dirt", "gravel", "red_sand", "sand", "netherrack",
            "end_stone", "farmland", "grass_block", "crimson_nylium", "warped_nylium");
    private static final Set<String> BULKY = Set.of("obsidian", "crying_obsidian", "bookshelf", "hay_block", "tnt",
            "melon", "pumpkin", "snow_block", "bone_block", "honey_block", "slime_block", "glowstone", "sea_lantern",
            "sculk", "magma_block", "composter", "gravel", "sand");

    private final CivsCanvas c;

    CivsNeeds(CivsCanvas canvas) {
        this.c = canvas;
    }

    private Map<Pos, String> resolved() {
        Map<Pos, String> out = new HashMap<>();
        c.grid.blocks.forEach((p, s) -> out.put(p, c.look.block(s)));
        out.put(new Pos(0, c.centerY, 0), c.spec.icon());
        return out;
    }

    private List<Need> missing() {
        return c.spec.missing(resolved(), c.centerY);
    }

    void fulfil() {
        for (int round = 0; round < 25; round++) {
            boolean changed = false;
            List<Need> left = new ArrayList<>(missing());
            left.sort(Comparator.comparingInt(Need::amount)); // single pieces choose their place first
            for (Need need : left) {
                changed |= add(need);
            }
            if (!changed) {
                return;
            }
        }
    }

    /** Best block for a need: one the look already uses, or a plain one. */
    private String choose(Set<String> any) {
        for (String role : List.of("@wall", "@frame", "@base", "@wall2", "@wood_door", "@wood_fence", "@wood_fence_gate",
                "@color_bed", "@color_wool", "@roof_stairs", "@roof_slab", "@wood_planks", "@wood_log", "@leaf")) {
            if (any.contains(ObraGrid.name(c.look.block(role)))) {
                return role;
            }
        }
        for (String known : List.of("chest", "glass_pane", "campfire", "poppy", "sandstone", "stone_bricks",
                "red_concrete", "red_wool", "white_wool", "birch_stairs", "dark_oak_stairs", "anvil", "grass_block")) {
            if (any.contains(known)) {
                return known;
            }
        }
        return any.stream().sorted().findFirst().orElse("stone");
    }

    private boolean add(Need need) {
        String block = choose(need.any());
        String name = ObraGrid.name(c.look.block(block));
        int left = need.amount();
        if (name.endsWith("_door")) {
            return doors(name, (left + 1) / 2);
        }
        if (name.endsWith("_bed")) {
            return beds(name, (left + 1) / 2);
        }
        if (name.endsWith("fence_gate")) {
            return furniture(block + "[facing=south,open=false]", left);
        }
        if (name.equals("water") || name.equals("lava")) {
            return fluid(name, left);
        }
        if (name.endsWith("glass_pane")) {
            return windows(left) || furniture("glass_pane", left) || below("glass", left);
        }
        if (name.endsWith("_stairs") || name.endsWith("_slab")) {
            String slab = need.any().stream().filter(b -> b.equals(ObraGrid.name(c.look.block("@roof_slab")))
                    || b.equals("dark_oak_slab") || b.equals("birch_slab")).sorted().findFirst().orElse(null);
            return below(slab != null ? slab + "[type=double]" : name, left);
        }
        if (name.endsWith("_fence") || name.equals("iron_bars") || name.endsWith("_wall")) {
            return fences(block, left);
        }
        boolean show = SHOWN.contains(name) || name.endsWith("_wool") && c.panes.isEmpty();
        if (show && floor(name.endsWith("_wool") ? block : name, left)) {
            return true;
        }
        if (left > 9 && ObraGrid.full(name) && !BULKY.contains(name)) {
            return below(block, left) || convert(block, left);
        }
        return furniture(block.startsWith("@") ? block : dressed(name), left) || below(block, left)
                || convert(block, left) || sunk(name, left);
    }

    /** No room left underground: walls of one material turn into the other. */
    private boolean convert(String block, int amount) {
        String from = block.equals("@wall") ? "@base" : block.equals("@base") ? "@wall" : null;
        int left = amount;
        for (Pos p : c.walls) {
            if (left > 0 && c.counted(p.x(), p.y(), p.z()) && c.get(p.x(), p.y(), p.z()).equals(from)) {
                c.set(p.x(), p.y(), p.z(), block);
                left--;
            }
        }
        return left < amount;
    }

    /** Blocks with the state that makes them look right when standing alone. */
    static String dressed(String name) {
        return switch (name) {
            case "furnace", "chest", "anvil", "carved_pumpkin", "lectern", "dispenser" -> name + "[facing=north]";
            case "bell" -> "bell[attachment=floor,facing=north]";
            case "wheat" -> "wheat[age=7]";
            case "beetroots" -> "beetroots[age=3]";
            case "potatoes", "carrots" -> name + "[age=7]";
            default -> name.endsWith("_leaves") ? name + "[persistent=true]"
                    : name.endsWith("_bed") ? name + "[facing=south,part=foot]" : name;
        };
    }

    private static String soil(String name) {
        return switch (name) {
            case "wheat", "beetroots", "potatoes", "carrots" -> "farmland[moisture=7]";
            case "brown_mushroom", "red_mushroom" -> "mycelium";
            case "sugar_cane", "cactus" -> "sand";
            default -> CivsCanvas.isFlower(name) ? "grass_block" : null;
        };
    }

    private boolean furniture(String state, int amount) {
        int left = amount;
        String name = ObraGrid.name(c.look.block(state));
        String soil = soil(name);
        for (Spot s : List.copyOf(c.spots)) {
            Pos p = s.at();
            if (left <= 0) {
                break;
            }
            if (!c.usable(p) || name.equals("cactus") && !lonely(p) || name.equals("sugar_cane") && !byWater(p)) {
                continue;
            }
            boolean onMark = p.x() == 0 && p.z() == 0 && p.y() == c.centerY + 1;
            String below = onMark ? c.spec.icon() : c.get(p.x(), p.y() - 1, p.z());
            if (soil != null) {
                boolean stacked = (name.equals("sugar_cane") || name.equals("cactus")) && name.equals(below);
                if (!stacked && (p.y() != 0 || below == null || below.contains("water"))) {
                    continue;
                }
                if (!stacked) {
                    c.set(p.x(), -1, p.z(), soil);
                }
            } else if (!carries(below, name)) {
                continue;
            }
            c.set(p.x(), p.y(), p.z(), state.replace("facing=north", "facing=" + CivsCanvas.side(s.facing())));
            left--;
        }
        return left < amount;
    }

    /** Chests must open, so only another chest goes on top of one. */
    private static boolean carries(String below, String name) {
        if (below == null || below.equals("water") || below.equals("lava")) {
            return false;
        }
        if (below.startsWith("chest")) {
            return name.equals("chest") || !ObraGrid.full(name);
        }
        return ObraGrid.full(below) || below.contains("leaves") || below.startsWith("cauldron")
                && name.equals("cauldron");
    }

    private boolean lonely(Pos p) {
        for (int[] s : ObraGrid.STEP) {
            if (!ObraGrid.empty(c.get(p.x() + s[0], p.y(), p.z() + s[1]))) {
                return false;
            }
        }
        return Math.abs(p.x()) + Math.abs(p.z()) > 1;
    }

    private boolean byWater(Pos p) {
        for (int[] s : ObraGrid.STEP) {
            if ("water".equals(c.get(p.x() + s[0], -1, p.z() + s[1]))) {
                return true;
            }
        }
        return "sugar_cane".equals(c.get(p.x(), p.y() - 1, p.z()));
    }

    /** More ways in where windows were planned, then doors between the furniture. */
    private boolean doors(String name, int pairs) {
        int left = pairs;
        for (Opening o : List.copyOf(c.doorways)) {
            if (left <= 0) {
                return true;
            }
            Cell at = o.at();
            Cell in = at.to((o.side() + 2) % 4);
            Cell out = at.to(o.side());
            String inside = c.get(in.x(), 0, in.z());
            c.doorways.remove(o);
            if (!c.counted(at.x(), 0, at.z()) || !ObraGrid.empty(inside) || nextToDoor(at)) {
                continue;
            }
            String facing = CivsCanvas.side(o.side() + 2);
            c.set(at.x(), 0, at.z(), name + "[facing=" + facing + ",half=lower,hinge=left,open=false]");
            c.set(at.x(), 1, at.z(), name + "[facing=" + facing + ",half=upper,hinge=left,open=false]");
            for (int y = 0; y < 2; y++) {
                c.keep(in.x(), y, in.z());
                if (c.in(out.x(), out.z()) && !c.keep.contains(out.at(y))) {
                    c.clear(out.x(), y, out.z());
                    c.keep(out.x(), y, out.z());
                }
            }
            if (c.in(out.x(), out.z())) {
                c.set(out.x(), -1, out.z(), "@base");
            }
            left--;
        }
        for (Spot s : List.copyOf(c.spots)) {
            Pos p = s.at();
            Pos up = new Pos(p.x(), p.y() + 1, p.z());
            if (left > 0 && c.usable(p) && c.usable(up) && ObraGrid.full(c.get(p.x(), p.y() - 1, p.z()))) {
                String facing = CivsCanvas.side(s.facing());
                c.set(p.x(), p.y(), p.z(), name + "[facing=" + facing + ",half=lower,hinge=left,open=false]");
                c.set(p.x(), p.y() + 1, p.z(), name + "[facing=" + facing + ",half=upper,hinge=left,open=false]");
                left--;
            }
        }
        return left < pairs;
    }

    private boolean nextToDoor(Cell cell) {
        for (int d = 0; d < 4; d++) {
            Cell n = cell.to(d);
            String s = c.get(n.x(), 0, n.z());
            if (s != null && s.contains("_door")) {
                return true;
            }
        }
        return false;
    }

    private boolean beds(String name, int beds) {
        int left = beds;
        Set<Pos> places = new HashSet<>();
        c.spots.forEach(s -> places.add(s.at()));
        for (Spot s : List.copyOf(c.spots)) {
            Pos p = s.at();
            for (int d = 0; d < 4 && left > 0; d++) {
                Pos head = new Pos(p.x() + ObraGrid.STEP[d][0], p.y(), p.z() + ObraGrid.STEP[d][1]);
                if (c.usable(p) && c.usable(head) && places.contains(head)
                        && ObraGrid.full(c.get(p.x(), p.y() - 1, p.z()))
                        && ObraGrid.full(c.get(head.x(), head.y() - 1, head.z()))) {
                    c.set(p.x(), p.y(), p.z(), name + "[facing=" + CivsCanvas.side(d) + ",part=foot]");
                    c.set(head.x(), head.y(), head.z(), name + "[facing=" + CivsCanvas.side(d) + ",part=head]");
                    left--;
                }
            }
        }
        return left < beds;
    }

    /** Sunk into the floor, closed on every side. */
    private boolean fluid(String fluid, int amount) {
        int left = amount;
        List<Pos> cells = new ArrayList<>();
        for (Spot s : c.spots) {
            if (s.at().y() == 0) {
                cells.add(new Pos(s.at().x(), -1, s.at().z()));
            }
        }
        cells.sort(Comparator.comparingInt((Pos p) -> -p.z()).thenComparingInt(Pos::x));
        for (Pos p : cells) {
            if (left <= 0) {
                break;
            }
            Pos above = new Pos(p.x(), 0, p.z());
            if (!c.usable(above) || fluid.equals(c.get(p.x(), -1, p.z())) || edge(p) || nearOther(p, fluid)) {
                continue;
            }
            c.set(p.x(), -1, p.z(), fluid);
            c.set(p.x(), -2, p.z(), "@base");
            c.keep.add(above);
            left--;
        }
        for (int y = -2; y > -5; y--) { // then a deeper pit
            for (Pos p : cells) {
                if (left > 0 && fluid.equals(c.get(p.x(), y + 1, p.z())) && !fluid.equals(c.get(p.x(), y, p.z()))
                        && c.counted(p.x(), y, p.z())) {
                    pool(fluid, p.x(), y, p.z());
                    left--;
                }
            }
        }
        for (int x = 1 - c.r; x < c.r; x++) { // the rest waits in a tank under the floor
            for (int z = c.r - 1; z > -c.r; z--) {
                if (left > 0 && ObraGrid.full(c.get(x, -1, z)) && c.counted(x, -2, z)
                        && !fluid.equals(c.get(x, -2, z))) {
                    pool(fluid, x, -2, z);
                    left--;
                }
            }
        }
        return left < amount;
    }

    /** One block of fluid below the ground, closed around and under it. */
    private void pool(String fluid, int x, int y, int z) {
        c.set(x, y, z, fluid);
        for (int[] s : ObraGrid.STEP) {
            if (c.get(x + s[0], y, z + s[1]) == null) {
                c.set(x + s[0], y, z + s[1], "@base");
            }
        }
        c.set(x, y - 1, z, "@base");
    }

    /** Last resort in the smallest plots: part of the floor. */
    private boolean sunk(String name, int amount) {
        int left = amount;
        for (int x = 0; x <= c.r; x++) {
            for (int z = 0; z <= c.r; z++) {
                String now = c.get(x, -1, z);
                if (left > 0 && c.counted(x, -1, z) && ObraGrid.full(now) && now.startsWith("@")) {
                    c.set(x, -1, z, name.equals("dispenser") ? "dispenser[facing=up]" : name);
                    left--;
                }
            }
        }
        return left < amount;
    }

    private boolean nearOther(Pos p, String fluid) {
        String other = fluid.equals("water") ? "lava" : "water";
        for (int[] s : ObraGrid.STEP) {
            if (other.equals(c.get(p.x() + s[0], -1, p.z() + s[1]))) {
                return true;
            }
        }
        return false;
    }

    private boolean edge(Pos p) {
        for (int[] s : ObraGrid.STEP) {
            if (ObraGrid.empty(c.get(p.x() + s[0], -1, p.z() + s[1]))) {
                return true;
            }
        }
        return false;
    }

    private boolean windows(int amount) {
        int left = amount;
        for (Pos p : List.copyOf(c.panes)) {
            String now = c.get(p.x(), p.y(), p.z());
            boolean plain = "@wall".equals(now) || "@wall2".equals(now);
            if (left > 0 && plain && c.counted(p.x(), p.y(), p.z())) {
                c.set(p.x(), p.y(), p.z(), "glass_pane");
                left--;
            }
        }
        return left < amount;
    }

    /** Low fence at the edge of the plot, front first, then more rows of it. */
    private boolean fences(String block, int amount) {
        int left = amount;
        for (int y = 0; y < 3 && left > 0; y++) {
            for (int side = 0; side < 4 && left > 0; side++) {
                for (int a = -c.r; a <= c.r && left > 0; a++) {
                    int x = side == 0 || side == 2 ? a : side == 1 ? c.r : -c.r;
                    int z = side == 0 ? -c.r : side == 2 ? c.r : a;
                    String below = c.get(x, y - 1, z);
                    boolean stands = y == 0 || below != null && (below.contains("fence") || below.contains("bars")
                            || ObraGrid.full(below));
                    if (c.usable(new Pos(x, y, z)) && !(x == 0 && z == -c.r) && stands
                            && !"water".equals(c.get(x, -1, z))) {
                        c.set(x, y, z, block);
                        if (y == 0 && ObraGrid.empty(below)) {
                            c.set(x, -1, z, "grass_block");
                        }
                        left--;
                    }
                }
            }
        }
        return left < amount || furniture(block, amount);
    }

    /** Floor of an open place. */
    private boolean floor(String block, int amount) {
        if (!c.panes.isEmpty()) {
            return false;
        }
        int left = amount;
        String state = block.equals("farmland") ? "farmland[moisture=7]" : block;
        for (int m = 0; m <= c.r; m++) {
            for (int x = -m; x <= m; x++) {
                for (int z = -m; z <= m; z++) {
                    String now = c.get(x, -1, z);
                    if (left > 0 && Math.max(Math.abs(x), Math.abs(z)) == m && now != null && c.counted(x, -1, z)
                            && !now.equals("water") && !now.equals("lava") && !now.startsWith("farmland")
                            && !now.equals(state) && soil(ObraGrid.name(String.valueOf(c.get(x, 0, z)))) == null) {
                        c.set(x, -1, z, state);
                        left--;
                    }
                }
            }
        }
        return left < amount;
    }

    /** Foundation: heavy material goes under the building first, then under the rest of the plot. */
    private boolean below(String block, int amount) {
        int left = amount;
        String state = block.equals("@frame") ? "@frame[axis=y]" : block;
        for (int pass = 0; pass < 2; pass++) {
            for (int y = -2; y >= c.centerY - c.spec.radiusY(); y--) {
                for (int m = 0; m <= c.r; m++) {
                    for (int x = -m; x <= m; x++) {
                        for (int z = -m; z <= m; z++) {
                            boolean covered = c.get(x, y + 1, z) != null && !"water".equals(c.get(x, y + 1, z));
                            if (left > 0 && Math.max(Math.abs(x), Math.abs(z)) == m && c.untouched(x, y, z)
                                    && (covered || pass == 1)) {
                                if (!covered && y == -2 && c.untouched(x, -1, z)) {
                                    c.set(x, -1, z, "grass_block");
                                }
                                c.set(x, y, z, state);
                                left--;
                            }
                        }
                    }
                }
            }
        }
        return left < amount;
    }
}
