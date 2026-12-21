package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsCanvas.Cell;
import dev.daniel730.rpgserver.obra.CivsStyle.Roof;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One volume of a house: outline, storeys and roof. Volumes that overlap share the room between them. */
final class CivsWing {

    /** Free rows of a storey with another one above. */
    static final int ROOM = 3;

    final int x0;
    final int x1;
    final int z0;
    final int z1;
    final int base;       // first row; above 0 for dormers and upper boxes
    final int storeys;
    final int rows;       // of the only storey
    final boolean round;
    Roof roof;
    boolean alongX;       // the ridge runs east to west
    int overhang;
    int porch;            // how far the front steps back below
    int jetty;            // how far every side does
    boolean belfry;       // the last storey is open
    boolean dormer;
    final Map<Cell, Integer> top = new HashMap<>();
    final Map<Cell, Integer> low = new HashMap<>();
    final Set<Pos> room = new HashSet<>();

    CivsWing(int x0, int x1, int z0, int z1, int base, int storeys, int rows, boolean round) {
        this.x0 = x0;
        this.x1 = x1;
        this.z0 = z0;
        this.z1 = z1;
        this.base = base;
        this.storeys = storeys;
        this.rows = rows;
        this.round = round;
        this.alongX = x1 - x0 >= z1 - z0;
    }

    int middleX() {
        return Math.floorDiv(x0 + x1, 2);
    }

    int middleZ() {
        return Math.floorDiv(z0 + z1, 2);
    }

    /** Row of beams on top of the walls. */
    int eave() {
        return base + (storeys == 1 ? rows : storeys * (ROOM + 1) - 1);
    }

    int ceiling(int storey) {
        return storeys == 1 ? eave() : base + (storey + 1) * (ROOM + 1) - 1;
    }

    int floor(int storey) {
        return storey == 0 ? base : ceiling(storey - 1) + 1;
    }

    int storeyAt(int y) {
        int s = 0;
        while (s < storeys - 1 && y > ceiling(s)) {
            s++;
        }
        return s;
    }

    private boolean stepped(int y) {
        return (porch > 0 || jetty > 0) && y < ceiling(0);
    }

    /** Part of the outline at that height, walls included. */
    boolean has(int x, int z, int y) {
        int in = stepped(y) ? jetty : 0;
        int front = stepped(y) ? Math.max(porch, jetty) : 0;
        if (round) {
            double rx = (x1 - x0) / 2.0 - in + .4;
            double rz = (z1 - z0) / 2.0 - in + .4;
            return Math.hypot((x - (x0 + x1) / 2.0) / rx, (z - (z0 + z1) / 2.0) / rz) <= 1;
        }
        return x >= x0 + in && x <= x1 - in && z >= z0 + front && z <= z1 - in;
    }

    boolean wall(int x, int z, int y) {
        if (!has(x, z, y)) {
            return false;
        }
        for (int[] s : ObraGrid.STEP) {
            if (!has(x + s[0], z + s[1], y)) {
                return true;
            }
        }
        return false;
    }

    /** Wall cells of one side without the corners, in order; for round ones the part that looks that way. */
    List<Cell> line(int side, int y) {
        List<Cell> out = new ArrayList<>();
        boolean ns = side % 2 == 0;
        int from = ns ? x0 : z0;
        int to = ns ? x1 : z1;
        for (int a = from; a <= to; a++) {
            boolean forward = side == 1 || side == 2;
            int b = forward ? (ns ? z1 : x1) : ns ? z0 : x0;
            int step = forward ? -1 : 1;
            for (int i = 0; i <= (ns ? z1 - z0 : x1 - x0); i++, b += step) {
                Cell c = ns ? new Cell(a, b) : new Cell(b, a);
                if (has(c.x(), c.z(), y)) {
                    boolean corner = !has(c.to((side + 1) % 4).x(), c.to((side + 1) % 4).z(), y)
                            || !has(c.to((side + 3) % 4).x(), c.to((side + 3) % 4).z(), y);
                    if (!corner) {
                        out.add(c);
                    }
                    break;
                }
            }
        }
        return out;
    }

    /** Works out the roof surface and the free space under it. */
    void raise() {
        for (int x = x0 - overhang; x <= x1 + overhang; x++) {
            for (int z = z0 - overhang; z <= z1 + overhang; z++) {
                Integer t = roofAt(x, z);
                if (t != null) {
                    top.put(new Cell(x, z), t);
                }
            }
        }
        top.forEach((c, t) -> {
            int l = t;
            for (int d = 0; d < 4; d++) {
                l = Math.min(l, top.getOrDefault(c.to(d), t) + 1);
            }
            low.put(c, l);
            for (int y = base; y < l; y++) {
                if (has(c.x(), c.z(), y) && !wall(c.x(), c.z(), y)) {
                    room.add(new Pos(c.x(), y, c.z()));
                }
            }
        });
    }

    private Integer roofAt(int x, int z) {
        int eave = eave();
        if (round) {
            double rx = (x1 - x0) / 2.0 + overhang + .4;
            double rz = (z1 - z0) / 2.0 + overhang + .4;
            double e = Math.hypot((x - (x0 + x1) / 2.0) / rx, (z - (z0 + z1) / 2.0) / rz);
            if (e > 1) {
                return null;
            }
            double size = Math.min(rx, rz);
            double d = (1 - e) * size;
            double bulge = Math.sqrt(1 - e * e);
            return switch (roof) {
                case CONE -> eave + (int) Math.round(d < 2 ? d * .9 : 1.8 + (d - 2) * 2);
                case CAP -> eave - 1 + (int) Math.round((size * .75 + 1.4) * bulge);
                case CANOPY -> eave + (int) Math.round((size * .9 + 1) * bulge);
                case DOME -> eave + (int) Math.round((size + .3) * bulge);
                default -> eave;
            };
        }
        int dx = Math.min(x - x0, x1 - x) + overhang;
        int dz = Math.min(z - z0, z1 - z) + overhang;
        int across = alongX ? dz : dx;
        int start = eave + (overhang == 0 ? 1 : 0);
        return switch (roof) {
            case GABLE -> start + across;
            case STEEP -> start + Math.min(across * 2, 11 + across / 2);
            case HIP -> start + Math.min(dx, dz);
            case SPIRE -> start + 2 * Math.min(dx, dz);
            case PAGODA -> start + (Math.min(dx, dz) < 2 ? Math.min(dx, dz) : across + 1);
            case SHED -> eave + 1 + rise(x, z) / 2;
            case SAW -> eave + 1 + 3 - Math.floorMod(x - x0, 4);
            default -> eave;
        };
    }

    /** Half steps up a roof with a single slope. */
    int rise(int x, int z) {
        return alongX ? z1 + overhang - z : x1 + overhang - x;
    }

    boolean pitched() {
        return switch (roof) {
            case GABLE, HIP, STEEP, PAGODA, SPIRE -> true;
            default -> false;
        };
    }

    int highest() {
        return top.values().stream().mapToInt(Integer::intValue).max().orElse(eave());
    }
}
