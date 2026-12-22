package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsCanvas.Cell;
import dev.daniel730.rpgserver.obra.CivsStyle.Roof;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gives depth to the walls and roofs of a house: columns, footings, bands and brackets one block in front of the
 * walls, and ribs and raised edges on the slopes. It only uses cells that nothing else took.
 */
final class CivsRelief {

    private final CivsCanvas c;
    private final CivsStyle style;
    private final List<CivsWing> wings;
    private final Map<Pos, CivsWing> owner;
    private final Cell door;
    private final Map<Cell, Cell> feet = new HashMap<>();   // where columns stand and the wall cell behind each

    CivsRelief(CivsCanvas canvas, List<CivsWing> wings, Map<Pos, CivsWing> owner, Cell door) {
        this.c = canvas;
        this.style = canvas.style;
        this.wings = wings;
        this.owner = owner;
        this.door = door;
    }

    void build() {
        for (CivsWing w : wings) {
            if (w.dormer) {
                continue;
            }
            if (w.round) {
                rings(w);
            } else {
                for (int s = 0; s < w.storeys - (w.belfry ? 1 : 0); s++) {
                    for (int d = 0; d < 4; d++) {
                        face(w, s, d);
                    }
                }
            }
            if (w.roof == Roof.GABLE || w.roof == Roof.STEEP) {
                edges(w);
            }
            if (w.pitched() && w.roof != Roof.PAGODA) {
                courses(w);
            }
        }
    }

    // ---- walls --------------------------------------------------------------

    /** One side of one storey, from corner to corner. */
    private void face(CivsWing w, int s, int d) {
        int y0 = w.floor(s);
        int top = w.ceiling(s);
        boolean last = s == w.storeys - 1;
        List<Cell> cells = corners(w, d, y0);
        if (cells.size() < 3) {
            return;
        }
        boolean eaves = last && w.overhang > 0;
        int to = last && !eaves ? top - 1 : top - 1 + (last ? 0 : 1);
        List<Integer> columns = columns(w, cells, d, y0, top);
        for (int i : columns) {
            column(cells.get(i), d, y0, to, last, i == 0 || i == cells.size() - 1);
        }
        for (int i = 0; i < cells.size(); i++) {
            Cell wall = cells.get(i);
            Cell o = wall.to(d);
            boolean column = columns.contains(i);
            if (y0 == 0 && !column && ours(w, wall, 0) && closed(wall, 0)) {
                put(o, 0, "@step_stairs[facing=" + CivsCanvas.side(d + 2) + ",half=bottom]");
            }
            if (!last && ours(w, wall, top)) {
                put(o, top, band());
            }
            if (last && eaves && top - y0 > 3 && !column && ours(w, wall, top - 1) && closed(wall, top - 1)
                    && Math.floorMod(i - cells.size() / 2, 2) == 0) { // rafters under the eaves
                put(o, top - 1, bracket(d));
            }
            if (last && !eaves && ours(w, wall, top)) {
                boolean beam = style == CivsStyle.DESERTO;
                if (!beam) {
                    put(o, top, "@step_stairs[facing=" + CivsCanvas.side(d + 2) + ",half=top]");
                } else if (Math.floorMod(i - cells.size() / 2, 2) == 0) {
                    put(o, top - 1, "@frame[axis=" + (d % 2 == 0 ? "z" : "x") + "]");
                }
            }
            if (pierced(wall, y0 + 1) && closed(wall, y0) && (y0 > 0 || style != CivsStyle.JAPONES)) {
                put(o, y0, "@wood_trapdoor[facing=" + CivsCanvas.side(d) + ",half=top,open=false]"); // sill
            }
        }
    }

    /** Wall cells of a side with its two corners. */
    private static List<Cell> corners(CivsWing w, int d, int y) {
        List<Cell> line = w.line(d, y);
        if (line.isEmpty()) {
            return line;
        }
        int turn = d % 2 == 0 ? 1 : 2;
        List<Cell> out = new ArrayList<>(line);
        out.add(0, line.get(0).to((turn + 2) % 4));
        out.add(line.get(line.size() - 1).to(turn));
        return out;
    }

    /** Where columns stand: both corners, between the windows and along blank walls. */
    private List<Integer> columns(CivsWing w, List<Cell> cells, int d, int y0, int top) {
        List<Integer> out = new ArrayList<>();
        int end = cells.size() - 1;
        if (end < 3) {
            return out; // a turret would disappear behind them
        }
        for (int i = 0; i <= end; i++) {
            boolean corner = i == 0 || i == end;
            Cell cell = cells.get(i);
            Cell o = cell.to(d);
            boolean free = true;
            for (int y = y0; y < top; y++) {
                free &= ours(w, cell, y) && closed(cell, y) && c.in(o.x(), o.z()) && c.untouched(o.x(), y, o.z())
                        && !c.keep.contains(o.at(y));
            }
            free &= y0 == 0 || !c.untouched(o.x(), y0 - 1, o.z()); // never hanging in the air
            int before = out.isEmpty() ? -9 : out.get(out.size() - 1);
            boolean between = !corner && style != CivsStyle.PORTUGUES && i - before >= 3 && end - i >= 3 && lateral(cells, i, y0);
            if (free && (corner || between) && !crowded(o, cell) && !(y0 == 0 && Math.abs(o.x() - door.x()) < 2 && o.z() < door.z() + 1
                    && d == 0 && !corner)) {
                out.add(i);
                feet.put(o, cell);
            }
        }
        return out;
    }

    /** Next to the column of another corner: small steps in the outline would end up as a row of columns. */
    private boolean crowded(Cell o, Cell wall) {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                Cell other = feet.get(new Cell(o.x() + x, o.z() + z));
                if (other != null && !other.equals(wall)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Next to windows on both sides, or on neither, so that the columns keep the rhythm of the front. */
    private boolean lateral(List<Cell> cells, int i, int y0) {
        int left = 1;
        int right = 1;
        while (i - left > 0 && !pierced(cells.get(i - left), y0 + 1)) {
            left++;
        }
        while (i + right < cells.size() - 1 && !pierced(cells.get(i + right), y0 + 1)) {
            right++;
        }
        return Math.abs(left - right) <= 1;
    }

    private void column(Cell wall, int d, int y0, int to, boolean last, boolean corner) {
        Cell o = wall.to(d);
        boolean slim = style == CivsStyle.PORTUGUES || style == CivsStyle.MODERNO || style == CivsStyle.ELFICO;
        boolean pole = style == CivsStyle.JAPONES && !corner;
        String block = pole ? "@wood_fence" : style.timber() ? "@frame[axis=y]" : slim ? "@post" : switch (style) {
            case INDUSTRIAL -> "waxed_cut_copper";
            case DESERTO -> "@wall";
            default -> "@base";
        };
        boolean buttress = last && (style == CivsStyle.DESERTO || style == CivsStyle.CASTELO || style == CivsStyle.GOTICO);
        int end = buttress ? Math.min(to, y0 + 2) : to; // stops half way up, so that the wall steps back
        for (int y = y0; y <= end; y++) {
            boolean cap = last && y == end && !slim && !pole;
            boolean foot = y == 0 && (style.timber() || slim);
            put(o, y, foot ? "@base" : cap ? style.timber() ? bracket(d)
                    : "@step_stairs[facing=" + CivsCanvas.side(d + 2) + ",half=bottom]" : block);
        }
    }

    private String band() {
        return style.timber() ? "@wood_slab[type=top]" : style == CivsStyle.MODERNO ? "@roof_slab[type=top]"
                : "@step_slab[type=top]";
    }

    private String bracket(int d) {
        return (style.timber() ? "@wood_stairs" : "@step_stairs") + "[facing=" + CivsCanvas.side(d + 2) + ",half=top]";
    }

    /** Footing, ribs and rings around a tower, a mushroom or a capsule. */
    private void rings(CivsWing w) {
        for (int s = 0; s < w.storeys - (w.belfry ? 1 : 0); s++) {
            int y0 = w.floor(s);
            int top = w.ceiling(s);
            for (Cell wall : w.low.keySet()) {
                for (int d = 0; d < 4; d++) {
                    Cell o = wall.to(d);
                    if (!w.wall(wall.x(), wall.z(), y0) || w.has(o.x(), o.z(), y0)) {
                        continue;
                    }
                    if (y0 == 0 && ours(w, wall, 0) && closed(wall, 0)) {
                        put(o, 0, "@step_stairs[facing=" + CivsCanvas.side(d + 2) + ",half=bottom]");
                    }
                    boolean middle = d % 2 == 0 ? wall.x() == w.middleX() : wall.z() == w.middleZ();
                    boolean rib = !middle && !w.has(wall.to((d + 1) % 4).x(), wall.to((d + 1) % 4).z(), y0);
                    for (int y = y0 + 1; y < top && rib && style != CivsStyle.COGUMELO; y++) {
                        if (ours(w, wall, y) && closed(wall, y)) {
                            put(o, y, style == CivsStyle.CAPSULA ? "@color_concrete" : "@post");
                        }
                    }
                    if (ours(w, wall, top) && (s < w.storeys - 1 || w.overhang == 0)) {
                        put(o, top, "@step_slab[type=top]");
                    } else if (ours(w, wall, top - 1) && closed(wall, top - 1)
                            && Math.floorMod(wall.x() + wall.z(), 2) == 0) {
                        put(o, top - 1, bracket(d));
                    }
                }
            }
        }
    }

    // ---- roofs --------------------------------------------------------------

    /** Raises the boards at both ends of the ridge above the tiles. */
    private void edges(CivsWing w) {
        w.top.forEach((cell, t) -> {
            boolean end = w.alongX ? cell.x() == w.x0 - w.overhang || cell.x() == w.x1 + w.overhang
                    : cell.z() == w.z0 - w.overhang || cell.z() == w.z1 + w.overhang;
            boolean own = "@trim".equals(c.get(cell.x(), t, cell.z()));
            if (end && own && t < w.highest() && ObraGrid.empty(c.get(cell.x(), t + 1, cell.z()))) {
                c.set(cell.x(), t + 1, cell.z(), "@trim");
            }
        });
    }

    /** Every third row of tiles is thicker and throws a shadow on the one below. */
    private void courses(CivsWing w) {
        w.top.forEach((cell, t) -> {
            int dx = Math.min(cell.x() - w.x0, w.x1 - cell.x()) + w.overhang;
            int dz = Math.min(cell.z() - w.z0, w.z1 - cell.z()) + w.overhang;
            int up = w.roof == Roof.HIP || w.roof == Roof.SPIRE ? Math.min(dx, dz) : w.alongX ? dz : dx;
            if (up % 3 == 1 && t < w.highest() - 1 && "@roof".equals(c.get(cell.x(), t, cell.z()))
                    && c.untouched(cell.x(), t + 1, cell.z())) {
                c.set(cell.x(), t + 1, cell.z(), "@roof_slab[type=bottom]");
            }
        });
    }

    // ---- cells --------------------------------------------------------------

    private boolean ours(CivsWing w, Cell wall, int y) {
        return owner.get(wall.at(y)) == w;
    }

    private boolean closed(Cell wall, int y) {
        return ObraGrid.full(c.get(wall.x(), y, wall.z())) && !pierced(wall, y);
    }

    private boolean pierced(Cell wall, int y) {
        String state = c.get(wall.x(), y, wall.z());
        return state != null && (state.contains("glass") || state.contains("fence"));
    }

    private void put(Cell o, int y, String state) {
        if (c.in(o.x(), o.z()) && c.untouched(o.x(), y, o.z()) && !c.keep.contains(o.at(y))) {
            c.set(o.x(), y, o.z(), state);
        }
    }
}
