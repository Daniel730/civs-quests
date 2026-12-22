package dev.daniel730.rpgserver.obra;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The town's wall as the one around the Soul Society's court: tall white panels between dark grooves, eaves of
 * tiles along the walkway, the numbers of the thirteen squads, two-storey towers and a gate with its own name and
 * colour on each side.
 */
final class SeireiteiWalls extends ObraWalls {

    private static final String WHITE = "calcite";
    /** By side, north first: the Black Ridge, Blue Stream, Red Hollow and White Way gates. */
    private static final String[] NAMES = {"§7黒隆門", "§9青流門", "§c朱洼門", "§f白道門"};
    private static final String[] COLOURS = {"black_concrete", "blue_concrete", "red_concrete", "white_concrete"};
    private static final String[] SQUADS = {"一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二", "十三"};

    /** A block of the wall's face, {@code k} blocks into its panel, with room for a cloth from {@code low} to {@code high}. */
    private record Cell(Column at, int k, int low, int high) {
    }

    /** Where the number of a squad hangs. */
    private record Cloth(List<Column> blocks, Column middle, int low, int high) {
    }

    /** Panels with room for a cloth, by their position along the wall: the town's face and then the outer one. */
    private final List<Map<Integer, List<Cell>>> panels = List.of(new TreeMap<>(), new TreeMap<>());
    private final List<List<Cloth>> cloths = List.of(new ArrayList<>(), new ArrayList<>());

    SeireiteiWalls(ObraTerrain terrain, int cx, int cz, int r, String shape) {
        super(terrain, cx, cz, r, shape);
    }

    @Override
    String masonry(int i, int y, int ground) {
        if (y <= ground + 3) {
            return random.nextDouble() < .15 ? "cracked_deepslate_bricks" : "deepslate_bricks";
        }
        return i % 8 == 0 ? "stone_bricks" : WHITE;
    }

    @Override
    String[] colours() {
        return new String[]{"black_wool", "white_wool"};
    }

    /** A paved way for the patrols at the foot, and the eaves above it. */
    @Override
    void foot(int x, int z, boolean outside, int g, int t, boolean clear) {
        if (!water(x, z)) {
            set(x, g, z, random.nextDouble() < .3 ? "andesite" : "stone_bricks");
        }
        if (t > g + 3) {
            set(x, t, z, stairs("deepslate_tile_stairs", inward(x, z), "bottom"));
        }
        if (outside) {
            set(x, t + 2, z, "deepslate_tile_slab[type=top]");
        }
    }

    @Override
    void skin(int x, int z, boolean outside, int g, int i, int t, int k, boolean plain, boolean clear) {
        boolean groove = k == 0 && plain;
        for (int y = g + 1; y < t - 1; y++) {
            if (y <= g + 3) {
                set(x, y, z, "deepslate_bricks");
            } else if (!groove) {
                set(x, y, z, WHITE);
            }
        }
        set(x, t - 1, z, "dark_oak_planks");
        if (groove && t - 3 > g + 4) {
            set(x, t - 2, z, "lantern");
        }
        set(x, t, z, "polished_andesite");
        if (outside) {
            set(x, t + 1, z, k == 0 ? "dark_oak_log" : WHITE);
            set(x, t + 2, z, k == 0 ? "dark_oak_log" : k == 1 || k == 7 ? WHITE : "dark_oak_fence");
            set(x, t + 3, z, "deepslate_tile_slab[type=bottom]");
        } else {
            set(x, t + 1, z, k == 0 ? "dark_oak_log" : "dark_oak_fence");
            if (k == 0) {
                set(x, t + 2, z, i / 8 % 2 == 0 ? "lantern" : "dark_oak_slab[type=bottom]");
            }
        }
        if (clear && k >= 3 && k <= 5 && t - 4 >= g + 4) {
            panels.get(outside ? 1 : 0).computeIfAbsent(i / 8, p -> new ArrayList<>())
                    .add(new Cell(new Column(x, z), k, g + 4, t - 2));
        }
    }

    @Override
    void window(Column c, boolean plain) {
        // the panels have none: the lanterns in the grooves light the wall
    }

    @Override
    void body() {
        super.body();
        for (int face = 0; face < panels.size(); face++) {
            List<Cloth> all = panels.get(face).values().stream().map(SeireiteiWalls::cloth)
                    .filter(Objects::nonNull).toList();
            int used = Math.min(SQUADS.length, all.size());
            for (int squad = 0; squad < used; squad++) {
                Cloth cloth = all.get(squad * all.size() / used);
                cloths.get(face).add(cloth);
                hang(cloth, face == 0 ? -1 : 1);
            }
        }
    }

    /** A straight cloth, also where the walkway goes up; null if the panel is too low for it. */
    private static Cloth cloth(List<Cell> panel) {
        int high = panel.stream().mapToInt(Cell::high).min().orElseThrow();
        int low = Math.max(high - 3, panel.stream().mapToInt(Cell::low).max().orElseThrow());
        boolean whole = panel.stream().mapToInt(Cell::k).distinct().count() == 3;
        return !whole || high - low < 2 ? null : new Cloth(panel.stream().map(Cell::at).toList(),
                panel.stream().filter(c -> c.k == 4).findFirst().orElseThrow().at, low, high);
    }

    private void hang(Cloth cloth, int out) {
        for (Column c : cloth.blocks) {
            for (int y = cloth.low; y <= cloth.high; y++) {
                set(c.x(), y, c.z(), "black_wool");
            }
            double[] to = away(c);
            for (int d = 1; d <= 4; d++) {
                open((int) Math.round(c.x() + to[0] * out * d), (int) Math.round(c.z() + to[1] * out * d),
                        cloth.low, cloth.high);
            }
        }
    }

    /** Direction from the town's middle that goes straight through the wall here, and how far this block is. */
    private double[] away(Column c) {
        double far = round ? Math.hypot(c.x(), c.z()) : Math.max(Math.abs(c.x()), Math.abs(c.z()));
        double dx = round ? c.x() / far : Math.abs(c.x()) == far ? Math.signum(c.x()) : 0;
        return new double[]{dx, round ? c.z() / far : dx == 0 ? Math.signum(c.z()) : 0, far};
    }

    /** A small storey between two roofs, around the pillar that holds them. */
    @Override
    int towerRoof(int px, int pz, int y) {
        int floor = roof(px, pz, 5, 5, y, 2);
        for (int h = floor; h < floor + 4; h++) {
            for (int a = -2; a <= 2; a++) {
                for (int b = -2; b <= 2; b++) {
                    int far = Math.max(Math.abs(a), Math.abs(b));
                    if (far == 0 || Math.abs(a) == 2 && Math.abs(b) == 2) {
                        set(px + a, h, pz + b, "dark_oak_log");
                    } else if (far == 2) {
                        set(px + a, h, pz + b, h == floor || h == floor + 3 ? "dark_oak_planks" : WHITE);
                    }
                }
            }
        }
        for (int[] step : ObraGrid.STEP) { // paper windows in front of the light
            for (int h = floor + 1; h < floor + 3; h++) {
                set(px + step[0] * 2, h, pz + step[1] * 2, "white_stained_glass");
                set(px + step[0], h, pz + step[1], "shroomlight");
            }
        }
        return roof(px, pz, 4, 4, floor + 4, 99);
    }

    @Override
    String[] gateColours(Opening o) {
        String colour = COLOURS[side(o.x(), o.z())];
        return new String[]{colour, colour.startsWith("white") ? "black_concrete" : "white_concrete"};
    }

    /** The great doors stand open against the passage, and the gate's name hangs over the road on both faces. */
    @Override
    void gateFront(Opening o) {
        int g = o.ground();
        String colour = gateColours(o)[0];
        for (int side : new int[]{-1, 1}) {
            for (int b = -3; b <= 3; b++) {
                Column c = o.at(side * (o.half() + 1), b);
                for (int y = g + 1; b != 0 && y < g + 8; y++) {
                    set(c.x(), y, c.z(), y == g + 2 || y == g + 6 ? colour
                            : Math.abs(b) == 2 && y == g + 4 ? "polished_andesite" : "dark_oak_planks");
                }
            }
            for (int a = -o.half(); a <= o.half(); a++) {
                Column c = o.at(a, 4 * side);
                for (int y = g + 9; y <= g + 10; y++) {
                    set(c.x(), y, c.z(), Math.abs(a) == o.half() ? colour : "dark_oak_planks");
                }
            }
        }
    }

    @Override
    void signs() {
        for (Opening o : openings) {
            for (int face : new int[]{-1, 1}) {
                Column c = o.at(0, 4 * face);
                int dx = Math.abs(o.dx()) * face;
                int dz = Math.abs(o.dz()) * face;
                sign(c, 4.5, NAMES[side(o.x(), o.z())], c.x() + dx * .56, o.ground() + 9.4, c.z() + dz * .56, dx, dz);
            }
        }
        for (int face = 0; face < cloths.size(); face++) {
            int out = face == 0 ? -1 : 1;
            int squad = 0;
            for (Cloth cloth : cloths.get(face)) {
                Column c = cloth.middle;
                String number = SQUADS[squad++];
                double scale = number.length() > 1 ? 4.5 : 7;
                double y = (cloth.low + cloth.high + 1) / 2.0 - scale / 8;
                double[] to = away(c);
                double off = r + out * (round ? 3.25 : 2.56) - to[2];
                sign(c, scale, "§f" + number, c.x() + to[0] * off, y, c.z() + to[1] * off, to[0] * out, to[1] * out);
            }
        }
    }
}
