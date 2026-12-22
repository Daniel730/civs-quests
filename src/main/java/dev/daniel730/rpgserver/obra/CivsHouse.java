package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsCanvas.Cell;
import dev.daniel730.rpgserver.obra.CivsCanvas.Opening;
import dev.daniel730.rpgserver.obra.CivsCanvas.Spot;
import dev.daniel730.rpgserver.obra.CivsStyle.Roof;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** Draws houses, workshops, towers and halls: a few volumes joined together, then openings and details. */
final class CivsHouse {

    private static final int NORTH = 0;

    /** A window or the door of a front: first cell and width along the wall. */
    private record Slot(int at, int width) {
    }

    private final CivsCanvas c;
    private final CivsStyle style;
    private final Random random;
    private final int r;
    private final int overhang;
    private final Roof roof;
    private final int accent;
    private final List<CivsWing> wings = new ArrayList<>();
    private final Map<Pos, CivsWing> owner = new HashMap<>();
    private final Set<Pos> solid = new HashSet<>();   // walls that must stay closed
    private final Map<CivsWing, List<Pos>> dots = new HashMap<>();   // spots on the mushroom caps
    private CivsWing entrance;
    private Cell door;

    CivsHouse(CivsCanvas canvas) {
        this.c = canvas;
        this.style = canvas.style;
        this.random = canvas.random;
        this.r = canvas.r;
        this.overhang = r < 5 ? Math.min(1, style.overhang) : style.overhang;
        this.roof = canvas.pick(style.roofs);
        this.accent = canvas.between(0, 3);
    }

    void build() {
        c.centerY = 1;
        compose();
        dormers();
        shell();
        entrance();
        floors();
        fronts();
        roofDetails();
        way();
        climbs();
        porches();
        mark();
        lights();
        new CivsRelief(c, wings, owner, door).build();
        surroundings();
        furnish();
    }

    /** Place of the region's block: on a plinth where the ceiling is high, always with two free blocks above. */
    private void mark() {
        boolean bed = c.spec.icon().endsWith("_bed");
        boolean high = !bed && wings.stream().filter(w -> w.base == 0 && w.has(0, 0, 0))
                .allMatch(w -> w.ceiling(0) > 3);
        c.centerY = high ? 1 : 0;
        if (high) {
            c.set(0, 0, 0, "@base");
        }
        for (int y = c.centerY; y <= c.centerY + 2; y++) {
            c.set(0, y, 0, ObraGrid.AIR);
            c.keep(0, y, 0);
        }
        if (bed) {
            c.set(0, 0, 1, c.spec.icon() + "[facing=south,part=head]");
            c.keep(0, 0, 1);
        }
    }

    // ---- volumes ------------------------------------------------------------

    private CivsWing wing(int x0, int x1, int z0, int z1, int storeys) {
        return wing(x0, x1, z0, z1, 0, storeys, storeys == 1 && r > 3 && c.chance(.6) ? 4 : 3);
    }

    private CivsWing wing(int x0, int x1, int z0, int z1, int base, int storeys, int rows) {
        CivsWing w = new CivsWing(Math.min(x0, x1), Math.max(x0, x1), z0, z1, base, storeys, rows, style.round);
        w.roof = roof;
        w.overhang = overhang;
        if (x1 - x0 == z1 - z0) {
            w.alongX = c.chance(.5);
        }
        wings.add(w);
        return w;
    }

    private void compose() {
        int reach = Math.min(r - Math.max(overhang, r < 4 ? 0 : 1), 11); // room for what stands out of the walls
        switch (c.spec.key()) {
            case "mill" -> tower(reach, false);
            case "bell_tower" -> tower(reach, true);
            case "church" -> church(reach);
            case "town_hall", "city_hall", "capitol", "council_room", "embassy" -> hall(reach);
            default -> {
                if (style.round) {
                    discs(reach);
                } else {
                    boxes(reach);
                }
            }
        }
        if (c.chance(.5)) { // mirrored
            List<CivsWing> old = List.copyOf(wings);
            wings.clear();
            for (CivsWing w : old) {
                CivsWing m = wing(-w.x1, -w.x0, w.z0, w.z1, w.base, w.storeys, w.rows);
                m.roof = w.roof;
                m.alongX = w.alongX;
                m.overhang = w.overhang;
                m.porch = w.porch;
                m.jetty = w.jetty;
                m.belfry = w.belfry;
            }
        }
    }

    private int storeys(int reach) {
        double two = reach < 4 ? .35 : reach < 6 ? .55 : .8;
        if (style == CivsStyle.NORDICO || style == CivsStyle.INDUSTRIAL || style == CivsStyle.CAPSULA) {
            two *= .5;
        }
        return c.chance(two) ? 2 : 1;
    }

    private void boxes(int reach) {
        int storeys = storeys(reach);
        int b = reach <= 3 ? 2 : reach <= 5 ? 3 : reach <= 8 ? 4 : 5;     // half depth of the main volume
        int s = c.between(0, Math.max(0, Math.min(b - 2, reach - b)));   // how far back it stands
        int w = reach <= 3 ? 2 : c.between(2, b);
        int front = -Math.min(reach, b - s + c.between(3, 5));
        String kind = reach <= 2 ? "block" : reach == 3 ? c.pick("block", "block", "annex", "corner", "tee")
                : reach <= 5 ? c.pick("block", "annex", "corner", "tee", "cross", "tower", "twin")
                : c.pick("corner", "tee", "cross", "tower", "twin", "court", "annex");
        if (style == CivsStyle.MODERNO && reach >= 3) {
            kind = c.pick("stacked", "stacked", "corner", "twin", "annex");
        } else if (style == CivsStyle.CASTELO && reach >= 4) {
            kind = c.pick("turrets", "turrets", "tower", "court");
        } else if (style == CivsStyle.INDUSTRIAL && roof == Roof.SAW) {
            kind = c.pick("block", "annex");
        }
        switch (kind) {
            case "annex" -> {
                int d = Math.min(reach, b + c.between(0, 1));
                wing(-reach, reach - 2, -d, d, Math.max(storeys, 2));
                CivsWing side = wing(reach - 3, reach, 1 - d, d - 1, 0, 1, 3);
                side.alongX = true;
            }
            case "corner" -> {
                wing(-reach, reach, s - b, s + b, storeys);
                wing(-reach, 2 * w - reach, front, s - b + 1, c.chance(.3) && storeys > 1 ? 1 : storeys).alongX = false;
            }
            case "tee" -> {
                wing(-reach, reach, s - b, s + b, storeys);
                wing(-w, w, front, s - b + 1, c.chance(.3) && storeys > 1 ? 1 : storeys).alongX = false;
            }
            case "cross" -> {
                wing(-reach, reach, -w, w, storeys).alongX = true;
                wing(-w, w, -reach, reach, storeys).alongX = false;
            }
            case "court" -> {
                wing(-reach, reach, s - b, s + b, storeys);
                wing(-reach, 2 * w - reach, front, s - b + 1, storeys).alongX = false;
                wing(reach - 2 * w, reach, front, s - b + 1, storeys).alongX = false;
            }
            case "tower" -> {
                int d = Math.min(s + b, reach);
                wing(-reach, reach - 1, s - b, d, storeys);
                CivsWing t = wing(reach - 4, reach, Math.max(-reach, s - b - 1), Math.max(-reach, s - b - 1) + 4,
                        storeys + c.between(1, reach > 5 ? 2 : 1));
                t.roof = roof == Roof.GABLE || roof == Roof.STEEP ? c.pick(Roof.SPIRE, Roof.HIP) : roof;
            }
            case "twin" -> {
                wing(-reach, 1, 1 - b, Math.min(reach, b + 1), 2).alongX = false;
                wing(0, reach, -Math.min(reach, b + 1), b - 2, 1).alongX = true;
            }
            case "stacked" -> {
                CivsWing below = wing(-reach, reach, 1 - b, b, 0, 1, 3);
                below.roof = Roof.SLAB;
                int from = c.chance(.5) ? -reach : c.between(1 - reach, 0);
                CivsWing above = wing(from, Math.min(reach, from + reach + c.between(1, 3)), -Math.min(reach, b + 1),
                        b - c.between(1, 2), 4, 1, 3);
                above.alongX = true;
            }
            case "turrets" -> {
                int d = Math.min(reach - 1, b + 1);
                int x = c.chance(.5) ? reach - 1 : Math.max(3, reach - 2);
                wing(-x, x, -d, d, storeys);
                boolean four = c.chance(.6);
                for (int cx : new int[]{-x, x}) {
                    for (int cz : four ? new int[]{-d, d} : new int[]{-d}) {
                        wing(cx - 1, cx + 1, cz - 1, cz + 1, storeys + 1);
                    }
                }
            }
            default -> {
                int hx = reach <= 2 ? reach : c.between(reach - 1, reach);
                int hz = reach <= 2 ? reach : c.between(2, Math.min(reach, b + 1));
                boolean deep = c.chance(.4);
                CivsWing only = wing(deep ? -hz : -hx, deep ? hz : hx, deep ? -hx : -hz, deep ? hx : hz, storeys);
                if (hx - hz < 2 && c.chance(.4)) {
                    only.alongX = !only.alongX;
                }
            }
        }
        CivsWing first = wings.get(0);
        int depth = first.z1 - first.z0;
        if (kind.equals("block") || kind.equals("annex")) {
            boolean veranda = style == CivsStyle.JAPONES || style == CivsStyle.NORDICO || style == CivsStyle.PORTUGUES;
            if (depth >= 6 && c.chance(veranda ? .7 : .35)) {
                first.porch = depth >= 8 ? 2 : 1;
            } else if (style == CivsStyle.MEDIEVAL && first.storeys > 1 && depth >= 6 && kind.equals("block")) {
                first.jetty = 1;
            }
        }
    }

    private void discs(int reach) {
        int storeys = storeys(reach);
        String kind = reach <= 3 ? "one" : reach == 4 ? c.pick("one", "pair", "tower")
                : reach <= 6 ? c.pick("one", "pair", "pair", "tower") : c.pick("pair", "tower", "trio", "trio");
        int a = (int) Math.round(reach * .62);
        int b = Math.max(2, reach - a);
        switch (kind) {
            case "pair", "tower" -> {
                int turn = c.between(-1, 1);
                disc(a - reach, 0, a, kind.equals("tower") ? 1 : storeys);
                disc(a - 1, turn, b, kind.equals("tower") ? 2 + (reach > 5 ? 1 : 0) : 1);
            }
            case "trio" -> {
                int side = reach > 9 ? 3 : 2;
                int main = reach - 2 * side + 1;
                disc(0, 0, main, storeys);
                disc(-main - side + 1, c.between(-1, 1), side, c.between(1, 2));
                disc(main + side - 1, c.between(-1, 1), side, c.between(1, 2));
            }
            default -> {
                CivsWing only = disc(0, 0, reach <= 4 ? reach : c.between(4, 5), storeys);
                if (only.storeys > 1 && reach > 3 && style != CivsStyle.CAPSULA && c.chance(.6)) {
                    only.jetty = 1;
                }
            }
        }
    }

    private CivsWing disc(int x, int z, int radius, int storeys) {
        return wing(x - radius, x + radius, z - radius, z + radius, storeys);
    }

    /** Windmill or bell tower. */
    private void tower(int reach, boolean bells) {
        int half = Math.min(reach, bells ? 2 : 3);
        CivsWing t = wing(-half, half, -half, half, bells ? 3 : 2 + (half > 2 ? 0 : 1));
        t.belfry = bells;
        t.roof = switch (roof) {
            case GABLE, STEEP, SHED, SAW -> Roof.SPIRE;
            default -> roof;
        };
        if (reach > half && bells && c.chance(.6)) {
            wing(half - 1, reach, 1 - half, half - 1, 0, 1, 3).alongX = true;
        }
    }

    private void church(int reach) {
        int half = Math.min(4, reach - 2);
        CivsWing nave = wing(-half, half, 3 - reach, reach, 0, style.round ? 1 : 2, 4);
        nave.alongX = false;
        CivsWing tower = wing(-2, 2, -reach, 4 - reach, 3);
        tower.belfry = c.chance(.6);
        tower.roof = style.flat() || style.round || roof == Roof.PAGODA ? roof : Roof.SPIRE;
        if (roof == Roof.SAW) {
            nave.roof = Roof.STEEP;
        }
        if (reach > half + 1) {
            CivsWing cross = wing(-reach, reach, 1, 5, 0, 1, 4);
            cross.alongX = true;
            cross.roof = nave.roof;
        }
    }

    private void hall(int reach) {
        int high = Math.max(2, (c.centerY + c.spec.radiusY()) / 4);
        int depth = Math.min(reach, 4);
        CivsWing body = wing(-reach, reach, 1 - depth, depth, 2);
        body.alongX = true;
        CivsWing tower = wing(-2, 2, -depth - (reach > depth ? 1 : 0), 4 - depth - (reach > depth ? 1 : 0), high + 1);
        tower.roof = style.flat() || style.round || roof == Roof.PAGODA || roof == Roof.HIP ? roof : Roof.SPIRE;
        if (roof == Roof.SAW) {
            body.roof = Roof.HIP;
        }
        if (high > 3 && reach >= 4) { // the capitol gets a tower at each end
            wing(-reach, 4 - reach, 0, 4, 3).roof = tower.roof;
            wing(reach - 4, reach, 0, 4, 3).roof = tower.roof;
        }
    }

    private void dormers() {
        if (style != CivsStyle.MEDIEVAL && style != CivsStyle.GOTICO && style != CivsStyle.NORDICO
                && style != CivsStyle.PORTUGUES) {
            return;
        }
        for (CivsWing w : List.copyOf(wings)) {
            int half = (w.z1 - w.z0) / 2;
            boolean gable = w.roof == Roof.GABLE && half >= 3 || w.roof == Roof.STEEP && half >= 2;
            if (!w.alongX || !gable || w.x1 - w.x0 < 6 || c.chance(.25)) {
                continue;
            }
            int middle = w.middleX();
            int[] places = w.x1 - w.x0 >= 10 ? new int[]{middle - 3, middle + 3} : new int[]{middle};
            for (int x : places) {
                boolean hidden = wings.stream().anyMatch(o -> o != w && !o.dormer && o.z0 < w.z0 + 1
                        && o.x1 >= x - 2 && o.x0 <= x + 2);
                if (!hidden) {
                    CivsWing d = wing(x - 1, x + 1, w.z0, w.middleZ(), w.eave() + 1, 1, 2);
                    d.dormer = true;
                    d.alongX = false;
                    d.roof = Roof.GABLE;
                    d.overhang = w.z0 > -r ? 1 : 0;
                }
            }
        }
    }

    // ---- walls and roofs ----------------------------------------------------

    private boolean inOther(CivsWing own, Pos p) {
        for (CivsWing w : wings) {
            if (w != own && w.room.contains(p)) {
                return true;
            }
        }
        return false;
    }

    private void shell() {
        wings.forEach(CivsWing::raise);
        for (CivsWing w : wings) {
            w.top.forEach((cell, t) -> {
                for (int y = w.low.get(cell); y <= t; y++) {
                    Pos p = cell.at(y);
                    if (!inOther(w, p)) {
                        c.grid.blocks.put(p, tile(w, cell, y, t));
                    }
                }
            });
        }
        for (CivsWing w : wings) {
            w.low.forEach((cell, l) -> {
                for (int y = w.base; y < l; y++) {
                    Pos p = cell.at(y);
                    if (w.wall(cell.x(), cell.z(), y) && !inOther(w, p)) {
                        c.grid.blocks.put(p, wall(w, cell, y));
                        owner.put(p, w);
                    }
                }
            });
        }
        for (CivsWing w : wings) {
            for (Pos p : w.room) {
                c.grid.blocks.put(p, ObraGrid.AIR);
            }
        }
    }

    private String tile(CivsWing w, Cell cell, int y, int t) {
        boolean ring = !w.has(cell.x(), cell.z(), w.eave());
        return switch (w.roof) {
            case CAP -> dots.computeIfAbsent(w, this::dots).stream().anyMatch(d -> Math.abs(d.x() - cell.x())
                    + Math.abs(d.y() - y) + Math.abs(d.z() - cell.z()) <= (d.x() + d.z() & 1)) ? "white_wool"
                    : "@color_wool";
            case DOME -> {
                int dx = Math.abs(cell.x() - w.middleX());
                int dz = Math.abs(cell.z() - w.middleZ());
                boolean rib = accent == 1 && (dx == 0 || dz == 0) || accent == 2 && y == t && t >= w.highest() - 1;
                yield y == w.eave() || rib ? "@color_concrete" : "@wall";
            }
            case CANOPY -> "@leaf";
            case SAW -> y < t ? "glass" : "@roof";
            case TERRACE -> "@wall";
            case SLAB -> ring ? "@roof_slab[type=top]" : "@roof";
            case SHED -> y == t && w.rise(cell.x(), cell.z()) % 2 == 0 ? "@roof_slab[type=bottom]" : "@roof";
            case KEEP -> ring ? "@base" : "@floor";
            case GABLE, STEEP -> {
                boolean verge = w.alongX ? cell.x() == w.x0 - w.overhang || cell.x() == w.x1 + w.overhang
                        : cell.z() == w.z0 - w.overhang || cell.z() == w.z1 + w.overhang;
                yield verge ? "@trim" : "@roof";
            }
            case PAGODA -> {
                int end = w.alongX ? Math.min(cell.x() - w.x0, w.x1 - cell.x()) + w.overhang
                        : Math.min(cell.z() - w.z0, w.z1 - cell.z()) + w.overhang;
                boolean wide = (w.alongX ? w.x1 - w.x0 : w.z1 - w.z0) >= 8;
                yield end == 2 && y < t ? "@wall" : end == 2 && wide ? "@trim" : "@roof";
            }
            default -> "@roof";
        };
    }

    /** White spots spread over a cap, away from each other. */
    private List<Pos> dots(CivsWing w) {
        List<Cell> cells = new ArrayList<>(w.top.keySet());
        cells.sort(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z));
        List<Pos> out = new ArrayList<>();
        for (int i = 0; i < 60 && out.size() < 14; i++) {
            Cell cell = cells.get(random.nextInt(cells.size()));
            Pos p = cell.at(w.top.get(cell));
            if (p.y() >= w.eave() && out.stream().allMatch(o -> Math.abs(o.x() - p.x()) + Math.abs(o.y() - p.y())
                    + Math.abs(o.z() - p.z()) > 3)) {
                out.add(p);
            }
        }
        return out;
    }

    /** Sides of a wall cell that look outside, as a bit mask. */
    private static int outside(CivsWing w, Cell cell, int y) {
        int mask = 0;
        for (int d = 0; d < 4; d++) {
            Cell n = cell.to(d);
            mask |= w.has(n.x(), n.z(), y) ? 0 : 1 << d;
        }
        return mask;
    }

    private static boolean corner(int mask) {
        return (mask & 5) != 0 && (mask & 10) != 0;
    }

    private static String axis(int mask) {
        return corner(mask) ? "y" : (mask & 5) != 0 ? "x" : "z";
    }

    private String wall(CivsWing w, Cell cell, int y) {
        int storey = w.storeyAt(y);
        int row = y - w.floor(storey);
        int mask = outside(w, cell, y);
        boolean corner = corner(mask) && !w.round;
        boolean beam = y == w.ceiling(storey) && !w.dormer;
        boolean gable = y > w.eave();
        boolean ground = storey == 0 && w.base == 0;
        int along = (mask & 5) != 0 ? cell.x() : cell.z();
        return switch (style) {
            case MEDIEVAL -> {
                if (gable) {
                    yield accent > 1 && Math.floorMod(along + y, 3) == 0 ? "@wall2" : "@wall";
                }
                if (ground && w.storeys > 1 && accent != 3) {
                    yield beam ? "@frame[axis=" + axis(mask) + "]" : corner && accent == 1 ? "@frame[axis=y]" : "@base";
                }
                yield corner ? "@frame[axis=y]" : beam ? "@frame[axis=" + axis(mask) + "]"
                        : ground && row == 0 ? "@base" : "@wall";
            }
            case JAPONES -> corner && !gable ? "@frame[axis=y]" : beam ? "@frame[axis=" + axis(mask) + "]"
                    : ground && row == 0 ? accent > 1 ? "@base" : "@wood_planks" : "@wall";
            case NORDICO -> gable ? y % 2 == 0 ? "@wall2" : "@wall" : corner ? "@frame[axis=y]"
                    : beam || row == 0 && ground || accent == 2 && row == 2 ? "@frame[axis=" + axis(mask) + "]"
                    : "@wall";
            case PORTUGUES -> ground && row == 0 || corner && accent == 1 && !gable ? "@color_terracotta"
                    : beam && accent != 2 ? "@color_terracotta" : "@wall";
            case DESERTO -> ground && row == 0 && accent > 0 ? "@base" : y == w.eave() - 1 && accent == 2 ? "@wall2"
                    : "@wall";
            case MODERNO -> w.base > 0 || accent == 0 ? "@wall" : corner ? "@base" : "@wall2";
            case ELFICO -> ground && row == 0 || beam ? "@base" : "@wall";
            case GOTICO -> corner && !gable || ground && row < 2 ? "@base" : beam ? "@wall2" : "@wall";
            case INDUSTRIAL -> corner && !gable ? "waxed_cut_copper" : ground && row == 0 || beam ? "@base" : "@wall";
            case CASTELO -> corner && !gable || ground && row == 0 ? "@base"
                    : Math.floorMod(cell.x() * 7 + cell.z() * 3 + y * 5, 11) == 0 ? "@wall2" : "@wall";
            case COGUMELO -> ground && row == 0 && accent > 1 ? "@base" : "@wall";
            case CAPSULA -> ground && row == 0 ? "@color_concrete" : "@wall";
        };
    }

    /** Ceilings between storeys, and the ground floor under everything. */
    private void floors() {
        for (CivsWing w : wings) {
            for (int x = w.x0; x <= w.x1; x++) {
                for (int z = w.z0; z <= w.z1; z++) {
                    if (w.base == 0 && w.has(x, z, w.eave())) {
                        boolean porch = !w.has(x, z, 0);
                        if (!porch || w.porch > 0) {
                            boolean inside = ObraGrid.AIR.equals(c.get(x, 0, z));
                            c.set(x, -1, z, inside ? "@floor" : "@base");
                        }
                        if (w.storeys == 1 && porch && !w.wall(x, z, w.eave())) {
                            c.set(x, w.eave(), z, "@wood_planks"); // ceiling of the porch
                        }
                    }
                    for (int s = 0; s < w.storeys - 1; s++) {
                        Pos p = new Pos(x, w.ceiling(s), z);
                        if (w.room.contains(p)) {
                            c.grid.blocks.put(p, "@floor");
                        }
                    }
                    if (w.base > 0 && !w.dormer && c.untouched(x, w.base - 1, z)) {
                        c.set(x, w.base - 1, z, "@wall2"); // underside of a box that sticks out
                    }
                }
            }
        }
    }

    // ---- openings -----------------------------------------------------------

    /** The wall whose middle gets the door: near the axis, looking north and connected to the middle room. */
    private void entrance() {
        List<Cell> doors = new ArrayList<>();
        Map<Cell, CivsWing> of = new HashMap<>();
        for (CivsWing w : wings) {
            List<Cell> line = w.base == 0 ? w.line(NORTH, 0) : List.of();
            if (line.isEmpty()) {
                continue;
            }
            for (int shift : new int[]{0, 1, -1, 2, -2, 3, -3}) {
                int i = (line.size() - 1) / 2 + shift;
                if (i >= 0 && i < line.size() && of.keySet().stream().noneMatch(o -> of.get(o) == w)) {
                    Cell d = line.get(i);
                    boolean free = true;
                    for (int z = d.z() - 1; z >= -r; z--) {
                        for (int y = 0; y < 2; y++) {
                            free &= !owner.containsKey(new Pos(d.x(), y, z)) && c.untouched(d.x(), y, z);
                        }
                    }
                    if (free && owner.get(d.at(0)) == w && owner.get(d.at(1)) == w && reaches(d.to(2))) {
                        doors.add(d);
                        of.put(d, w);
                    }
                }
            }
        }
        door = doors.stream().min(Comparator.<Cell>comparingInt(d -> 2 * Math.abs(d.x()) + d.z())
                .thenComparingInt(Cell::x)).orElseThrow(() -> new IllegalStateException("sem porta: " + c.spec.key()));
        entrance = of.get(door);
    }

    private List<Cell> route(Cell from) {
        Map<Cell, Cell> before = new HashMap<>(Map.of(from, from));
        Deque<Cell> queue = new ArrayDeque<>(List.of(from));
        while (!queue.isEmpty()) {
            Cell now = queue.poll();
            if (Math.abs(now.x()) + Math.abs(now.z()) == 1) {
                List<Cell> way = new ArrayList<>(List.of(now));
                while (!now.equals(from)) {
                    now = before.get(now);
                    way.add(now);
                }
                return way;
            }
            for (int d = 0; d < 4; d++) {
                Cell n = now.to(d);
                if (!before.containsKey(n) && (n.x() != 0 || n.z() != 0) && ObraGrid.AIR.equals(c.get(n.x(), 0, n.z()))
                        && ObraGrid.AIR.equals(c.get(n.x(), 1, n.z()))) {
                    before.put(n, now);
                    queue.add(n);
                }
            }
        }
        return List.of();
    }

    private boolean reaches(Cell from) {
        return ObraGrid.AIR.equals(c.get(from.x(), 0, from.z())) && !route(from).isEmpty();
    }

    private void way() {
        for (Cell cell : route(door.to(2))) {
            c.keep(cell.x(), 0, cell.z());
            c.keep(cell.x(), 1, cell.z());
        }
        for (int z = door.z() - 1; z >= Math.max(-r, door.z() - 4); z--) {
            c.keep(door.x(), 0, z);
            c.keep(door.x(), 1, z);
            c.set(door.x(), -1, z, "@base");
        }
    }

    /** Windows evenly spread along a wall of {@code n} cells, always symmetrical; the middle one is the door. */
    private List<Slot> slots(int n, boolean doorHere) {
        List<Slot> out = new ArrayList<>();
        if (style == CivsStyle.MODERNO && !doorHere) {
            return n < 3 ? List.of(new Slot(0, n)) : List.of(new Slot(0, n / 2), new Slot(n / 2 + 1, n - n / 2 - 1));
        }
        int pitch = style == CivsStyle.JAPONES || style == CivsStyle.GOTICO || style == CivsStyle.INDUSTRIAL ? 3 : 4;
        int count = Math.max(1, (n + pitch - 2) / pitch);
        if (doorHere) {
            pitch = n >= 11 ? 4 : n >= 8 ? 3 : 2;
            count = n >= 5 ? n >= 13 ? 5 : 3 : 1;
            if (n >= 13) {
                pitch = 3;
            }
        }
        int span = (count - 1) * pitch + 1;
        int width = 1;
        if ((n - span) % 2 != 0) {
            width = 2;
            span++;
        } else if (!doorHere && n - span >= 2 && count == 1 && n >= 5 && style != CivsStyle.DESERTO) {
            width = 3;
            span += 2;
        }
        int start = Math.max(0, (n - span) / 2);
        for (int i = 0; i < count; i++) {
            out.add(new Slot(start + i * pitch, width));
        }
        return out;
    }

    private boolean exposed(CivsWing w, Cell cell, int side, int y) {
        Cell o = cell.to(side);
        return owner.get(cell.at(y)) == w && c.untouched(o.x(), y, o.z());
    }

    private void fronts() {
        for (CivsWing w : wings) {
            for (int s = 0; s < w.storeys; s++) {
                for (int d = 0; d < 4; d++) {
                    front(w, s, d);
                }
            }
            if (!w.dormer && !w.round && (w.roof == Roof.GABLE || w.roof == Roof.STEEP)) {
                attic(w);
            }
            if (w.roof == Roof.SHED) {
                skylight(w);
            }
            if (style == CivsStyle.CAPSULA) {
                ribbon(w);
            }
        }
        doorway();
        if (c.spec.key().endsWith("hospital")) {
            redCross();
        }
    }

    private void front(CivsWing w, int s, int d) {
        int y0 = w.floor(s);
        int rows = w.ceiling(s) - y0;
        List<Cell> line = w.line(d, y0);
        boolean doorSide = w == entrance && d == NORTH;
        boolean doorHere = doorSide && s == 0;
        List<Slot> slots = slots(line.size(), doorSide);
        boolean open = w.belfry && s == w.storeys - 1;
        if (style.timber() || style == CivsStyle.GOTICO || style == CivsStyle.INDUSTRIAL) {
            for (int i = 0; i + 1 < slots.size(); i++) {
                int end = slots.get(i).at + slots.get(i).width;
                int gap = slots.get(i + 1).at - end;
                if (gap % 2 == 1) {
                    post(w, line.get(end + gap / 2), d, s, y0, rows);
                }
            }
        }
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            List<Cell> cells = line.isEmpty() ? List.of() : line.subList(slot.at, Math.min(line.size(),
                    slot.at + slot.width));
            boolean isDoor = doorHere && cells.stream().anyMatch(x -> Math.abs(x.x() - door.x()) < 1);
            if (isDoor || cells.isEmpty() || !cells.stream().allMatch(x -> exposed(w, x, d, y0 + 1)
                    && exposed(w, x, d, y0 + rows - 1))) {
                continue;
            }
            if (open) {
                continue;
            }
            window(w, d, s, y0, rows, cells);
            if (s == 0 && w.base == 0 && cells.size() == 1) {
                c.doorways.add(new Opening(cells.get(0), d));
            }
        }
        for (Cell cell : line) {
            for (int y = y0 + 1; y < y0 + rows; y++) {
                if (exposed(w, cell, d, y)) {
                    c.panes.add(cell.at(y));
                }
            }
        }
        if (open) {
            belfry(w, line, d, y0, rows);
        }
    }

    private void post(CivsWing w, Cell cell, int d, int s, int y0, int rows) {
        String block = style == CivsStyle.GOTICO ? "@base" : style == CivsStyle.INDUSTRIAL ? "@base" : "@frame[axis=y]";
        if (style == CivsStyle.MEDIEVAL && s == 0 && w.storeys > 1 && accent != 3) {
            return;
        }
        for (int y = y0; y < y0 + rows; y++) {
            if (exposed(w, cell, d, y)) {
                c.set(cell.x(), y, cell.z(), block);
            }
        }
        if (style == CivsStyle.GOTICO && s == 0 && w.base == 0) { // buttress
            Cell o = cell.to(d);
            for (int y = 0; y < rows + (w.storeys > 1 ? 2 : 0); y++) {
                c.decorate(o.x(), y, o.z(), "@base");
            }
            c.decorate(o.x(), rows + (w.storeys > 1 ? 2 : 0), o.z(),
                    "@roof_stairs[facing=" + CivsCanvas.side(d + 2) + ",half=bottom]");
        }
    }

    private void window(CivsWing w, int d, int s, int y0, int rows, List<Cell> cells) {
        String pane = switch (style) {
            case GOTICO, ELFICO -> "@color_stained_glass_pane";
            case JAPONES -> "white_stained_glass_pane";
            case CAPSULA -> "light_blue_stained_glass_pane";
            default -> "glass_pane";
        };
        int from = switch (style) {
            case MODERNO -> 0;
            case JAPONES -> s == 0 ? 0 : 1;
            default -> 1;
        };
        int to = switch (style) {
            case DESERTO, COGUMELO, CAPSULA -> w.dormer ? rows - 1 : rows > 3 ? 2 : 1;
            default -> rows - 1;
        };
        if (style == CivsStyle.DESERTO && s > 0) {
            pane = "@wood_fence";
        }
        for (Cell cell : cells) {
            for (int y = y0 + from; y <= y0 + to; y++) {
                if (exposed(w, cell, d, y)) {
                    c.set(cell.x(), y, cell.z(), pane);
                }
            }
        }
        if (w.dormer) {
            return;
        }
        Cell a = cells.get(0);
        Cell b = cells.get(cells.size() - 1);
        String out = CivsCanvas.side(d);
        switch (style) {
            case MEDIEVAL, NORDICO -> {
                boolean shutters = style == CivsStyle.MEDIEVAL ? s > 0 || w.storeys == 1 : accent == 1;
                if (shutters && cells.size() < 3) {
                    int turn = d % 2 == 0 ? 1 : 2;
                    for (Cell side : List.of(a.to((turn + 2) % 4), b.to(turn))) {
                        if (exposed(w, side, d, y0 + 1)) {
                            Cell o = side.to(d);
                            for (int y = y0 + from; y <= y0 + to; y++) {
                                c.decorate(o.x(), y, o.z(), "@wood_trapdoor[facing=" + out
                                        + ",half=bottom,open=true]");
                            }
                        }
                    }
                }
                flowerBox(cells, d, y0);
            }
            case ELFICO, COGUMELO -> flowerBox(cells, d, y0);
            case PORTUGUES -> {
                for (Cell cell : cells) { // coloured frame below, balcony upstairs
                    if (owner.get(cell.at(y0)) == w) {
                        c.set(cell.x(), y0, cell.z(), "@color_terracotta");
                    }
                }
                if (s > 0) {
                    for (Cell cell : cells) {
                        Cell o = cell.to(d);
                        c.decorate(o.x(), y0, o.z(), "iron_bars");
                    }
                } else {
                    flowerBox(cells, d, y0);
                }
            }
            case DESERTO -> {
                if (s == 0 && rows + y0 > 2) {
                    boolean red = Math.floorMod(a.x() + a.z(), 2) == 0;
                    for (Cell cell : cells) {
                        Cell o = cell.to(d);
                        c.decorate(o.x(), y0 + to + 1, o.z(), red ? "@color_carpet" : "white_carpet");
                        if (!ObraGrid.empty(c.get(o.x(), y0 + to + 1, o.z()))) {
                            c.set(o.x(), y0 + to + 1, o.z(), "@wood_trapdoor[facing=" + out
                                    + ",half=bottom,open=false]");
                        }
                    }
                }
            }
            default -> {
            }
        }
    }

    private void flowerBox(List<Cell> cells, int d, int y0) {
        for (Cell cell : cells) {
            Cell o = cell.to(d);
            if (y0 > 0) {
                c.decorate(o.x(), y0, o.z(), "@leaf");
            } else if (accent % 2 == 0) {
                c.plant(o.x(), o.z(), c.chance(.5) ? "@leaf" : c.flower());
            }
        }
    }

    /** Glass under the high side of a sloped roof. */
    private void skylight(CivsWing w) {
        int d = w.alongX ? 0 : 3;
        List<Cell> line = w.line(d, w.eave());
        for (int i = 0; i < line.size(); i++) {
            Cell cell = line.get(i);
            for (int y = w.eave() + 1; y < w.low.getOrDefault(cell, 0) - 1; y++) {
                if (exposed(w, cell, d, y) && Math.floorMod(i - line.size() / 2, 4) != 2) {
                    c.set(cell.x(), y, cell.z(), "glass_pane");
                }
            }
        }
    }

    /** Band of glass around every floor of a capsule. */
    private void ribbon(CivsWing w) {
        for (int s = 0; s < w.storeys; s++) {
            int from = w.floor(s) + 1;
            int to = w.ceiling(s) - from > 2 ? from + 1 : from;
            for (Cell cell : w.top.keySet()) {
                boolean outer = outside(w, cell, from) != 0 && owner.get(cell.at(from)) == w;
                for (int d = 0; d < 4 && outer; d++) {
                    Cell o = cell.to(d);
                    outer = w.has(o.x(), o.z(), from) || c.untouched(o.x(), from, o.z());
                }
                boolean rib = Math.floorMod(cell.x() - w.middleX() + 2 * (cell.z() - w.middleZ()), 5) == 2;
                boolean nearDoor = s == 0 && Math.abs(cell.x() - door.x()) < 2 && cell.z() <= door.z() + 1;
                for (int y = from; y <= to && outer && !rib && !nearDoor; y++) {
                    c.set(cell.x(), y, cell.z(), "light_blue_stained_glass");
                }
            }
        }
    }

    /** Window under the ridge; the Gothic one is a rose. */
    private void attic(CivsWing w) {
        for (int d : w.alongX ? new int[]{1, 3} : new int[]{0, 2}) {
            List<Cell> line = w.line(d, w.eave());
            if (line.size() < 3) {
                continue;
            }
            Cell m = line.get(line.size() / 2);
            int peak = w.low.getOrDefault(m, 0) - 1;
            int y = w.eave() + 2;
            if (peak < y + 1 || !exposed(w, m, d, y)) {
                continue;
            }
            boolean rose = style == CivsStyle.GOTICO && peak >= y + 3 && line.size() >= 5;
            int turn = d % 2 == 0 ? 1 : 2;
            if (rose) {
                y++;
                for (Cell side : List.of(m, m.to(turn), m.to(turn + 2 & 3))) {
                    for (int dy = -1; dy <= 1; dy++) {
                        if (exposed(w, side, d, y + dy)) {
                            c.set(side.x(), y + dy, side.z(), side.equals(m) && dy == 0 ? "@color_stained_glass"
                                    : side.equals(m) || dy == 0 ? "@color_stained_glass_pane" : "@base");
                        }
                    }
                }
            } else {
                String pane = style == CivsStyle.GOTICO ? "@color_stained_glass_pane" : "glass_pane";
                c.set(m.x(), y, m.z(), pane);
                if (peak > y + 1) {
                    c.set(m.x(), y + 1, m.z(), pane);
                }
                if (style == CivsStyle.MEDIEVAL && line.size() >= 5) {
                    for (Cell side : List.of(m.to(turn), m.to(turn + 2 & 3))) {
                        for (int k = w.eave() + 1; k < w.low.getOrDefault(side, 0); k++) {
                            if (exposed(w, side, d, k)) {
                                c.set(side.x(), k, side.z(), "@frame[axis=y]");
                            }
                        }
                    }
                }
            }
        }
    }

    private void doorway() {
        boolean iron = c.spec.amount("iron_door") > 0 && c.spec.amount("oak_door") == 0;
        String block = iron ? "iron_door" : "@wood_door";
        int x = door.x();
        int z = door.z();
        c.set(x, 0, z, block + "[facing=south,half=lower,hinge=left,open=false]");
        c.set(x, 1, z, block + "[facing=south,half=upper,hinge=left,open=false]");
        c.set(x, 2, z, switch (style) {
            case MEDIEVAL, JAPONES, NORDICO -> "@frame[axis=x]";
            case PORTUGUES -> "@color_terracotta";
            case MODERNO -> "glass";
            case CAPSULA -> "@color_concrete";
            case GOTICO -> "@color_stained_glass";
            default -> "@base";
        });
        for (int side : new int[]{-1, 1}) {
            for (int y = 0; y < 2; y++) {
                if (owner.containsKey(new Pos(x + side, y, z)) && style != CivsStyle.JAPONES) {
                    String jamb = switch (style) {
                        case PORTUGUES -> "@color_terracotta";
                        case MEDIEVAL, NORDICO, ELFICO, COGUMELO -> "@frame[axis=y]";
                        case CAPSULA -> "@color_concrete";
                        case MODERNO -> "@wall";
                        default -> "@base";
                    };
                    c.set(x + side, y, z, jamb);
                    solid.add(new Pos(x + side, y, z));
                }
            }
        }
        if (iron) {
            c.decorate(x + 1, 1, z - 1, "stone_button[face=wall,facing=north]");
            c.set(x + 1, 1, z + 1, "stone_button[face=wall,facing=south]");
        }
    }

    private void redCross() {
        CivsWing w = entrance;
        int y = w.storeys > 1 ? w.floor(1) + 1 : w.eave() + 1;
        int z = w.z0 - (w.storeys > 1 && w.roof != Roof.KEEP ? 0 : w.overhang);
        for (int x = -2; x <= 2; x++) {
            for (int dy = -1; dy <= 3; dy++) {
                boolean red = x == 0 && dy >= 0 && dy <= 2 || Math.abs(x) <= 1 && dy == 1;
                if (red || Math.abs(x) <= 1 && dy >= 0 && dy <= 2) {
                    c.set(door.x() + x, y + dy - (w.storeys > 1 ? 1 : 0), z, red ? "red_wool" : "white_wool");
                }
            }
        }
    }

    /** Open top storey with arches on the corners. */
    private void belfry(CivsWing w, List<Cell> line, int d, int y0, int rows) {
        for (int i = 0; i < line.size(); i++) {
            Cell cell = line.get(i);
            boolean arch = i == 0 || i == line.size() - 1;
            for (int y = y0 + 1; y < y0 + rows; y++) {
                if (owner.get(cell.at(y)) == w && !(arch && y == y0 + rows - 1)) {
                    c.set(cell.x(), y, cell.z(), ObraGrid.AIR);
                }
            }
            if (arch && line.size() > 2) {
                int turn = d % 2 == 0 ? 1 : 2;
                c.set(cell.x(), y0 + rows - 1, cell.z(), "@roof_stairs[facing=" + CivsCanvas.side(i == 0 ? turn + 2
                        : turn) + ",half=top]");
            }
        }
    }

    // ---- roofs --------------------------------------------------------------

    private void roofDetails() {
        for (CivsWing w : wings) {
            switch (w.roof) {
                case TERRACE -> parapet(w);
                case KEEP -> battlement(w);
                case SLAB -> garden(w);
                case GABLE, STEEP -> ridge(w);
                default -> {
                }
            }
            if (!w.dormer && !w.pitched() && w.round || w.roof == Roof.SPIRE || w.roof == Roof.PAGODA
                    || w.roof == Roof.HIP && w.storeys > 1) {
                finial(w);
            }
            if (w.roof == Roof.PAGODA || w.roof == Roof.HIP && style == CivsStyle.JAPONES) {
                corners(w);
            }
            if (style == CivsStyle.JAPONES && w.storeys > 1) {
                skirts(w);
            }
        }
        if (style == CivsStyle.MEDIEVAL || style == CivsStyle.INDUSTRIAL || style == CivsStyle.PORTUGUES
                || style == CivsStyle.COGUMELO || style == CivsStyle.NORDICO && accent > 1) {
            chimney();
            if (style == CivsStyle.INDUSTRIAL && r > 3) {
                chimney();
            }
        }
        if (c.spec.key().equals("mill")) {
            sails();
        }
        if (c.spec.key().equals("church")) {
            CivsWing w = wings.get(1);
            int y = w.top.get(new Cell(w.middleX(), w.middleZ())) + 1;
            for (int i = 0; i < 4; i++) {
                c.set(w.middleX(), y + i, w.middleZ(), "@wood_fence");
            }
            c.set(w.middleX() - 1, y + 2, w.middleZ(), "@wood_fence");
            c.set(w.middleX() + 1, y + 2, w.middleZ(), "@wood_fence");
        }
    }

    private boolean onTop(CivsWing w, int x, int z) {
        int y = w.top.get(new Cell(x, z)) + 1;
        return c.untouched(x, y, z) && !inOther(w, new Pos(x, y, z));
    }

    private void ridge(CivsWing w) {
        int peak = w.highest();
        if (style == CivsStyle.GOTICO) { // iron crest along the ridge
            w.top.forEach((cell, t) -> {
                if (t == peak && onTop(w, cell.x(), cell.z()) && !w.dormer) {
                    c.set(cell.x(), t + 1, cell.z(), "iron_bars");
                }
            });
            return;
        }
        w.top.forEach((cell, t) -> {
            if (t == peak && onTop(w, cell.x(), cell.z())) {
                boolean end = w.alongX ? cell.x() == w.x0 - w.overhang || cell.x() == w.x1 + w.overhang
                        : cell.z() == w.z0 - w.overhang || cell.z() == w.z1 + w.overhang;
                c.set(cell.x(), t + 1, cell.z(), style == CivsStyle.NORDICO && end && !w.dormer ? "@wood_fence"
                        : "@wood_slab[type=bottom]");
                if (style == CivsStyle.NORDICO && end && !w.dormer) { // crossed gable boards
                    int side = w.alongX ? 0 : 1;
                    for (int d : new int[]{side, side + 2}) {
                        Cell n = cell.to(d);
                        c.set(n.x(), t + 1, n.z(), "@wood_stairs[facing=" + CivsCanvas.side(d + 2) + ",half=bottom]");
                        c.set(n.x(), t + 2, n.z(), "@wood_fence");
                    }
                    c.set(cell.x(), t + 1, cell.z(), "@trim");
                }
            }
        });
    }

    private void parapet(CivsWing w) {
        int y = w.eave() + 1;
        for (int x = w.x0; x <= w.x1; x++) {
            for (int z = w.z0; z <= w.z1; z++) {
                if (w.wall(x, z, w.eave()) && onTop(w, x, z)) {
                    boolean corner = corner(outside(w, new Cell(x, z), w.eave()));
                    c.set(x, y, z, corner || Math.floorMod(x + z, 2) == 0 ? "@wall" : "@roof_slab[type=bottom]");
                    if (corner) {
                        c.set(x, y + 1, z, "@roof_slab[type=bottom]");
                    }
                }
            }
        }
        boolean dome = w == wings.get(0) == (accent > 1) && w.x1 - w.x0 >= 6 && w.z1 - w.z0 >= 6;
        if (dome) {
            int size = Math.min(w.x1 - w.x0, w.z1 - w.z0) / 2 - 1;
            for (int x = -size; x <= size; x++) {
                for (int z = -size; z <= size; z++) {
                    double e = Math.hypot(x, z) / (size + .35);
                    if (e <= 1) {
                        int up = (int) Math.round(size * .9 * Math.sqrt(1 - e * e));
                        for (int k = Math.max(0, up - 2); k <= up; k++) {
                            c.set(w.middleX() + x, y + k, w.middleZ() + z, "@color_terracotta");
                        }
                    }
                }
            }
            int up = (int) Math.round(size * .9);
            c.set(w.middleX(), y + up + 1, w.middleZ(), "@post");
            c.set(w.middleX(), y + up + 2, w.middleZ(), "lightning_rod[facing=up]");
        } else if (c.chance(.6)) { // awning on the roof
            int x = w.middleX();
            int z = w.middleZ();
            if (w.x1 - w.x0 >= 4 && w.z1 - w.z0 >= 4) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx != 0 && dz != 0) {
                            c.set(x + dx, y, z + dz, "@wood_fence");
                            c.set(x + dx, y + 1, z + dz, "@wood_fence");
                        }
                        c.set(x + dx, y + 2, z + dz, Math.floorMod(dx, 2) == 0 ? "@color_wool" : "white_wool");
                    }
                }
            }
        }
    }

    private void battlement(CivsWing w) {
        int y = w.eave();
        w.top.forEach((cell, t) -> {
            Cell k = cell;
            boolean ring = w.overhang == 0 ? w.wall(k.x(), k.z(), y) : !w.has(k.x(), k.z(), y);
            if (!ring || !onTop(w, k.x(), k.z())) {
                return;
            }
            boolean merlon = Math.floorMod(k.x() - w.x0 + k.z() - w.z0, 2) == 0;
            c.set(k.x(), y + 1, k.z(), merlon ? "@wall" : "@roof_slab[type=bottom]");
            if (merlon) {
                c.set(k.x(), y + 2, k.z(), "@roof_slab[type=bottom]");
            }
            for (int d = 0; d < 4 && w.overhang > 0; d++) { // corbels
                Cell n = k.to(d);
                if (owner.get(n.at(y - 1)) == w && c.untouched(k.x(), y - 1, k.z())) {
                    c.set(k.x(), y - 1, k.z(), "@roof_stairs[facing=" + CivsCanvas.side(d) + ",half=top]");
                }
            }
        });
        if (w.x1 - w.x0 <= 4 && w.storeys > 1) {
            int x = w.middleX();
            int z = w.middleZ();
            c.set(x, y + 1, z, "@wood_fence");
            c.set(x, y + 2, z, "@wood_fence");
            c.set(x, y + 3, z, "@wood_fence");
            int out = x > 0 ? -1 : 1;
            c.decorate(x + out, y + 3, z, "@color_wool");
            c.decorate(x + 2 * out, y + 3, z, "@color_wool");
        }
    }

    private void garden(CivsWing w) {
        int y = w.eave() + 1;
        for (int x = w.x0; x <= w.x1; x++) {
            for (int z = w.z0; z <= w.z1; z++) {
                if (!onTop(w, x, z)) {
                    continue;
                }
                if (w.wall(x, z, w.eave())) {
                    c.set(x, y, z, accent % 2 == 0 ? "@roof_slab[type=bottom]" : "glass_pane");
                } else if (c.chance(.3)) {
                    c.set(x, y, z, "@leaf");
                }
            }
        }
    }

    private void finial(CivsWing w) {
        Cell p = new Cell(w.middleX(), w.middleZ());
        if (!w.top.containsKey(p) || !onTop(w, p.x(), p.z()) || c.spec.key().equals("church")
                && (w.belfry || w == wings.get(1))) {
            return;
        }
        int y = w.top.get(p);
        switch (style) {
            case JAPONES -> {
                c.set(p.x(), y + 1, p.z(), "@wood_fence");
                c.set(p.x(), y + 2, p.z(), "lantern");
            }
            case CAPSULA, INDUSTRIAL -> {
                c.set(p.x(), y + 1, p.z(), "iron_bars");
                c.set(p.x(), y + 2, p.z(), "lightning_rod[facing=up]");
            }
            case COGUMELO -> {
            }
            case CASTELO -> {
                c.set(p.x(), y + 1, p.z(), "@wood_fence");
                c.set(p.x(), y + 2, p.z(), "@wood_fence");
                c.set(p.x() + 1, y + 2, p.z(), "@color_wool");
            }
            default -> {
                if (w.roof != Roof.CANOPY) {
                    c.set(p.x(), y + 1, p.z(), "@post");
                    c.set(p.x(), y + 2, p.z(), "lightning_rod[facing=up]");
                }
            }
        }
    }

    /** Turned-up tips at the corners of the eaves. */
    private void corners(CivsWing w) {
        for (int x : new int[]{w.x0 - w.overhang, w.x1 + w.overhang}) {
            for (int z : new int[]{w.z0 - w.overhang, w.z1 + w.overhang}) {
                if (w.top.containsKey(new Cell(x, z)) && onTop(w, x, z)) {
                    c.set(x, w.top.get(new Cell(x, z)) + 1, z, "@roof_slab[type=bottom]");
                    if (c.untouched(x, w.eave() - 1, z)) {
                        c.set(x, w.eave() - 1, z, "lantern[hanging=true]");
                    }
                }
            }
        }
    }

    /** Narrow roof around each floor of a pagoda. */
    private void skirts(CivsWing w) {
        for (int s = 0; s < w.storeys - 1; s++) {
            int y = w.ceiling(s);
            for (int x = w.x0 - 1; x <= w.x1 + 1; x++) {
                for (int z = w.z0 - 1; z <= w.z1 + 1; z++) {
                    if (w.has(x, z, y) || !c.in(x, z) || !c.untouched(x, y, z)) {
                        continue;
                    }
                    int facing = -1;
                    for (int d = 0; d < 4; d++) {
                        Cell n = new Cell(x, z).to(d);
                        facing = w.has(n.x(), n.z(), y) ? d : facing;
                    }
                    c.set(x, y, z, facing < 0 ? "@roof_slab[type=bottom]"
                            : "@roof_stairs[facing=" + CivsCanvas.side(facing) + ",half=bottom]");
                }
            }
        }
    }

    private void chimney() {
        List<Cell> places = new ArrayList<>();
        for (CivsWing w : wings) {
            for (int d = 1; d < 4 && !w.dormer && w.base == 0; d++) {
                for (Cell cell : w.line(d, w.eave())) {
                    boolean closed = Math.abs(cell.x()) > 1;
                    for (int y = 0; y < w.eave(); y++) {
                        String now = c.get(cell.x(), y, cell.z());
                        closed &= owner.get(cell.at(y)) == w && now != null && !now.contains("pane")
                                && !solid.contains(cell.at(y));
                    }
                    if (closed) {
                        places.add(cell);
                    }
                }
            }
        }
        places.sort(Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z));
        if (places.isEmpty()) {
            return;
        }
        Cell cell = places.get(random.nextInt(places.size()));
        int y = 0;
        while (y < 40 && (y == 0 || !emptyAbove(cell, y))) {
            y++;
        }
        for (int k = 0; k <= y; k++) {
            c.set(cell.x(), k, cell.z(), style == CivsStyle.INDUSTRIAL && k > 4 ? "waxed_cut_copper"
                    : style == CivsStyle.PORTUGUES || style == CivsStyle.COGUMELO ? "@wall" : "@base");
            solid.add(cell.at(k));
        }
        c.set(cell.x(), y + 1, cell.z(), style == CivsStyle.PORTUGUES ? "@roof" : "campfire[lit=true]");
        if (style == CivsStyle.PORTUGUES) {
            c.set(cell.x(), y + 2, cell.z(), "@post");
        }
    }

    private boolean emptyAbove(Cell cell, int y) {
        for (int k = y; k < y + 6; k++) {
            if (!ObraGrid.empty(c.get(cell.x(), k, cell.z()))) {
                return false;
            }
        }
        return true;
    }

    /** Four blades turning in front of the windmill. */
    private void sails() {
        CivsWing w = wings.get(0);
        int y = Math.max(6, w.eave() - 1);
        int z = w.z0 - Math.max(1, w.overhang);
        c.set(w.middleX(), y, w.z0, "@frame[axis=z]");
        if (z < -r) {
            z = -r;
        }
        c.set(w.middleX(), y, z, "@frame[axis=z]");
        int length = Math.min(4, r);
        for (int d = 0; d < 4; d++) {
            int dx = d == 1 ? 1 : d == 3 ? -1 : 0;
            int dy = d == 0 ? 1 : d == 2 ? -1 : 0;
            for (int i = 1; i <= length; i++) {
                c.set(w.middleX() + dx * i, y + dy * i, z, "@wood_fence");
                if (i > 1) {
                    c.set(w.middleX() + dx * i + dy, y + dy * i - dx, z, i % 2 == 0 ? "white_wool" : "@color_wool");
                }
            }
        }
    }

    // ---- stairs, porches and light ------------------------------------------

    /** Ladders to every upper floor, against a closed wall as far from the door as possible. */
    private void climbs() {
        for (CivsWing w : wings) {
            int to = w.floor(w.storeys - 1);
            if (w.dormer || to == 0) {
                continue;
            }
            Cell best = null;
            int bestSide = 0;
            double score = -1;
            for (int x = w.x0 + 1; x < w.x1; x++) {
                for (int z = w.z0 + 1; z < w.z1; z++) {
                    Cell cell = new Cell(x, z);
                    for (int d = 0; d < 4; d++) {
                        double s = Math.hypot(x - door.x(), z - door.z()) + (d == 2 ? 1 : 0);
                        if (s > score && climbable(w, cell, d, to)) {
                            best = cell;
                            bestSide = d;
                            score = s;
                        }
                    }
                }
            }
            if (best == null) {
                continue;
            }
            Cell back = best.to(bestSide);
            Cell exit = best.to((bestSide + 2) % 4);
            for (int y = 0; y < to; y++) {
                c.set(best.x(), y, best.z(), "ladder[facing=" + CivsCanvas.side(bestSide + 2) + "]");
                String behind = c.get(back.x(), y, back.z());
                if (!ObraGrid.full(behind)) {
                    c.set(back.x(), y, back.z(), "@wall");
                }
                solid.add(back.at(y));
            }
            for (int y = 0; y < to + 2; y++) {
                c.keep(best.x(), y, best.z());
                c.keep(exit.x(), y, exit.z());
            }
        }
    }

    private boolean climbable(CivsWing w, Cell cell, int d, int to) {
        if (Math.abs(cell.x()) + Math.abs(cell.z()) < 2 || !w.room.contains(cell.at(to))
                || !w.room.contains(cell.at(to + 1))) {
            return false;
        }
        Cell back = cell.to(d);
        Cell exit = cell.to((d + 2) % 4);
        if (!w.room.contains(exit.at(to)) || c.keep.contains(cell.at(0))) {
            return false;
        }
        for (int y = 0; y < to; y++) {
            Pos p = cell.at(y);
            boolean free = wings.stream().anyMatch(o -> o.room.contains(p)) || y == w.base - 1;
            String behind = c.get(back.x(), y, back.z());
            if (!free || behind == null || behind.contains("door") || !owner.containsKey(back.at(y)) && y != w.base - 1) {
                return false;
            }
        }
        return c.get(exit.x(), 0, exit.z()) != null && ObraGrid.AIR.equals(c.get(exit.x(), 0, exit.z()));
    }

    private void porches() {
        for (CivsWing w : wings) {
            if (w.porch > 0) {
                int eave = w.ceiling(0);
                List<Slot> slots = slots(w.x1 - w.x0 - 1, w == entrance);
                Set<Integer> posts = new HashSet<>(List.of(w.x0, w.x1));
                for (int i = 0; i + 1 < slots.size(); i++) {
                    int end = slots.get(i).at + slots.get(i).width;
                    if ((slots.get(i + 1).at - end) % 2 == 1) {
                        posts.add(w.x0 + 1 + end + (slots.get(i + 1).at - end) / 2);
                    }
                }
                for (int x = w.x0; x <= w.x1; x++) {
                    boolean post = posts.contains(x) && x != door.x();
                    boolean thick = x == w.x0 || x == w.x1;
                    for (int y = 0; y < eave && post; y++) {
                        c.set(x, y, w.z0, style == CivsStyle.PORTUGUES || style.flat() ? "@wall"
                                : thick ? "@frame[axis=y]" : "@wood_fence");
                    }
                    if (!post && x != door.x() && style != CivsStyle.PORTUGUES) {
                        c.decorate(x, 0, w.z0, "@wood_fence");
                    }
                }
                for (int x : new int[]{door.x() - 2, door.x() + 2}) {
                    if (x > w.x0 && x < w.x1) {
                        c.decorate(x, eave - 1, w.z0 + 1, "lantern[hanging=true]");
                    }
                }
            }
        }
        int x = door.x();
        int z = door.z() - 1;
        boolean covered = entrance.porch > 0;
        if (!covered && c.in(x, z)) {
            for (int side : new int[]{-1, 1}) {
                switch (style) {
                    case MEDIEVAL, NORDICO, CASTELO, GOTICO -> {
                        c.decorate(x + side, 0, z, "@post");
                        c.decorate(x + side, 1, z, "lantern");
                    }
                    case PORTUGUES, MODERNO, CAPSULA -> c.plant(x + side, z, "@leaf");
                    case JAPONES -> c.decorate(x + side, 1, z, "@color_wall_banner[facing=north]");
                    case DESERTO -> {
                        c.decorate(x + side, 0, z, "@wood_fence");
                        c.decorate(x + side, 1, z, "@wood_fence");
                        c.decorate(x + side, 2, z, "@color_wool");
                    }
                    case INDUSTRIAL -> {
                        c.decorate(x + side, 0, z, "waxed_cut_copper");
                        c.decorate(x + side, 1, z, "lantern");
                    }
                    case ELFICO, COGUMELO -> {
                        c.decorate(x + side, 0, z, "@wood_fence");
                        c.decorate(x + side, 1, z, "lantern");
                    }
                }
            }
            if (style == CivsStyle.DESERTO) {
                c.decorate(x, 2, z, "white_wool");
            } else if (entrance.storeys > 1 && !style.round && style != CivsStyle.MODERNO
                    && style != CivsStyle.JAPONES) { // little roof over the door
                for (int side = -1; side <= 1; side++) {
                    c.decorate(x + side, 2, z, "@roof_stairs[facing=south,half=bottom]");
                }
            }
        }
        if (style == CivsStyle.CASTELO && entrance.storeys > 1) {
            for (int side : new int[]{-1, 1}) {
                c.decorate(x + side, 5, z, "@color_wall_banner[facing=north]");
            }
        }
        sign(x, z);
    }

    /** Name of the building next to the door; the text is written when it is finished. */
    private void sign(int x, int z) {
        for (int side : new int[]{1, -1}) {
            for (int y : new int[]{2, 1, 0}) {
                String behind = c.get(x + side, y, z + 1);
                if (behind != null && ObraGrid.full(behind) && c.in(x + side, z)
                        && ObraGrid.empty(c.get(x + side, y, z)) && !c.keep.contains(new Pos(x + side, y, z))) {
                    c.set(x + side, y, z, "@wood_wall_sign[facing=north]");
                    return;
                }
            }
        }
        String above = c.get(x, 2, z + 1);
        if (above != null && c.in(x, z) && ObraGrid.empty(c.get(x, 2, z))) {
            c.set(x, 2, z, "@wood_wall_sign[facing=north]");
        }
    }

    private void lights() {
        for (CivsWing w : wings) {
            int x = w.middleX();
            int z = w.middleZ();
            if (w.belfry && beam(x, w.eave(), z)) {
                c.set(x, w.eave() - 1, z, c.spec.asks("bell") ? "bell[attachment=ceiling,facing=north]"
                        : "lantern[hanging=true]");
            }
            for (int s = 0; s < w.storeys - (w.belfry ? 1 : 0) && !w.dormer; s++) {
                if (s > 0 && ObraGrid.empty(c.get(x, w.floor(s) - 1, z))) {
                    continue;
                }
                int y = w.ceiling(s);
                if (s == w.storeys - 1 && (w.pitched() || w.round)) {
                    beam(x, y, z);
                }
                for (Cell at : List.of(new Cell(x, z), new Cell(x + 1, z), new Cell(x - 1, z), new Cell(x, z + 1),
                        new Cell(x, z - 1))) {
                    if (!c.keep.contains(at.at(y - 1)) && ObraGrid.empty(c.get(at.x(), y - 1, at.z()))
                            && !ObraGrid.empty(c.get(at.x(), y, at.z()))) {
                        c.set(at.x(), y - 1, at.z(), "lantern[hanging=true]");
                        c.keep(at.x(), y - 1, at.z());
                        break;
                    }
                }
            }
        }
    }

    /** Beam from wall to wall, the shorter way. False when no two walls can hold it. */
    private boolean beam(int x, int y, int z) {
        if (!ObraGrid.empty(c.get(x, y, z))) {
            return true;
        }
        List<Cell> best = null;
        for (int d = 0; d < 2; d++) {
            List<Cell> cells = new ArrayList<>(List.of(new Cell(x, z)));
            boolean held = true;
            for (int side : new int[]{d, d + 2}) {
                Cell n = new Cell(x, z).to(side);
                while (ObraGrid.AIR.equals(c.get(n.x(), y, n.z()))) {
                    cells.add(n);
                    n = n.to(side);
                }
                held &= c.get(n.x(), y, n.z()) != null;
            }
            if (held && cells.stream().noneMatch(n -> c.keep.contains(n.at(y)))
                    && (best == null || cells.size() < best.size())) {
                best = cells;
            }
        }
        if (best == null) {
            return false;
        }
        String axis = best.size() > 1 && best.get(1).x() == x ? "z" : "x";
        best.forEach(b -> c.set(b.x(), y, b.z(), "@frame[axis=" + axis + "]"));
        return true;
    }

    /** Plants, barrels and lamps at the foot of the walls. */
    private void surroundings() {
        double green = switch (style) {
            case ELFICO, COGUMELO -> .55;
            case MEDIEVAL, PORTUGUES, MODERNO -> .4;
            case DESERTO, INDUSTRIAL -> .12;
            default -> .25;
        };
        for (CivsWing w : wings) {
            if (w.base > 0) {
                continue;
            }
            for (int d = 0; d < 4; d++) {
                for (Cell cell : w.line(d, 0)) {
                    Cell o = cell.to(d);
                    if (owner.get(cell.at(0)) == w && c.chance(green)) {
                        c.plant(o.x(), o.z(), c.chance(.5) ? "@leaf" : c.flower());
                    } else if (owner.get(cell.at(0)) == w && c.chance(.08)) {
                        c.decorate(o.x(), 0, o.z(), c.pick("barrel[facing=up]", "hay_block", "composter"));
                    }
                }
            }
        }
    }

    // ---- inside -------------------------------------------------------------

    private void furnish() {
        List<Spot> along = new ArrayList<>();
        List<Spot> above = new ArrayList<>();
        List<Spot> middle = new ArrayList<>();
        List<Spot> rest = new ArrayList<>();
        Set<Pos> seen = new HashSet<>();
        for (CivsWing w : wings) {
            for (int s = 0; s < w.storeys && !w.dormer; s++) {
                int y = w.floor(s);
                for (int x = w.x0; x <= w.x1; x++) {
                    for (int z = w.z0; z <= w.z1; z++) {
                        Pos p = new Pos(x, y, z);
                        if (!ObraGrid.AIR.equals(c.get(x, y, z)) || !w.room.contains(p) || !seen.add(p)
                                || ObraGrid.empty(c.get(x, y - 1, z)) || w.belfry && s == w.storeys - 1) {
                            continue;
                        }
                        int facing = -1;
                        for (int d = 0; d < 4; d++) {
                            Cell n = new Cell(x, z).to(d);
                            if (owner.containsKey(n.at(y))) {
                                facing = (d + 2) % 4;
                            }
                        }
                        Spot spot = new Spot(p, Math.max(0, facing));
                        (facing >= 0 ? along : (x + z) % 2 == 0 ? middle : rest).add(spot);
                        (facing >= 0 ? above : rest).add(new Spot(new Pos(x, y + 1, z), Math.max(0, facing)));
                        rest.add(new Spot(new Pos(x, y + 2, z), Math.max(0, facing)));
                    }
                }
            }
        }
        Collections.shuffle(along, random);
        along.sort(Comparator.comparingInt(s -> s.at().y() > 0 ? 1 : 0)); // ground floor first
        c.spots.addAll(along);
        c.spots.addAll(above);
        c.spots.addAll(middle);
        c.spots.addAll(rest);
        c.doorways.removeIf(o -> solid.contains(o.at().at(0)) || solid.contains(o.at().at(1))
                || o.at().to((o.side() + 2) % 4).equals(new Cell(0, 0)));
        c.panes.removeIf(solid::contains);
        c.walls.addAll(owner.keySet());
        c.walls.sort(Comparator.comparingInt(Pos::y).thenComparingInt(Pos::x).thenComparingInt(Pos::z));
    }

    /** Rug around the middle, where nothing else was placed. */
    static void rug(CivsCanvas c) {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                String below = c.get(x, -1, z);
                if ((x != 0 || z != 0) && ObraGrid.AIR.equals(c.get(x, 0, z)) && ObraGrid.full(below)) {
                    c.set(x, 0, z, "@color_carpet");
                }
            }
        }
    }
}
