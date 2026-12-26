package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * A building that can stand anywhere: its model faces north with y 0 right above the ground and turns
 * around the middle of its footprint.
 */
record ObraShape(ObraModel model, int middleX, int middleZ, int minX, int maxX, int minY, int maxY, int minZ,
                 int maxZ) {

    private static final int DEEPEST_FOUNDATION = 6;
    /** Free blocks over the roof. */
    static final int AIR_OVER = 3;

    /** Where a building stands: its middle, the height right above the ground and its clockwise turns. */
    record Spot(int x, int y, int z, int turns) {
    }

    record Rect(int minX, int minZ, int maxX, int maxZ) {
        Rect grow(int by) {
            return new Rect(minX - by, minZ - by, maxX + by, maxZ + by);
        }
    }

    static ObraShape of(ObraModel model) {
        int[] b = {Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE,
            Integer.MIN_VALUE};
        for (List<ObraModel.Entry> stage : model.stages()) {
            for (ObraModel.Entry e : stage) {
                b[0] = Math.min(b[0], e.x());
                b[1] = Math.max(b[1], e.x());
                b[2] = Math.min(b[2], e.y());
                b[3] = Math.max(b[3], e.y());
                b[4] = Math.min(b[4], e.z());
                b[5] = Math.max(b[5], e.z());
            }
        }
        return new ObraShape(model, Math.floorDiv(b[0] + b[1], 2), Math.floorDiv(b[4] + b[5], 2), b[0], b[1], b[2],
                b[3], b[4], b[5]);
    }

    Rect rect(Spot at) {
        int[] a = turn(minX - middleX, minZ - middleZ, at.turns);
        int[] b = turn(maxX - middleX, maxZ - middleZ, at.turns);
        return new Rect(at.x + Math.min(a[0], b[0]), at.z + Math.min(a[1], b[1]), at.x + Math.max(a[0], b[0]),
                at.z + Math.max(a[1], b[1]));
    }

    static int[] turn(int x, int z, int turns) {
        return switch (Math.floorMod(turns, 4)) {
            case 1 -> new int[]{-z, x};
            case 2 -> new int[]{-x, -z};
            case 3 -> new int[]{z, -x};
            default -> new int[]{x, z};
        };
    }

    /** World position of a point of the model ("x,y,z,yaw"), as {x, y, z, yaw}; null when malformed. */
    double[] point(String raw, Spot at) {
        String[] p = raw.split(",");
        try {
            double x = Double.parseDouble(p[0].trim()) - middleX - 0.5;
            double z = Double.parseDouble(p[2].trim()) - middleZ - 0.5;
            for (int i = Math.floorMod(at.turns, 4); i > 0; i--) {
                double old = x;
                x = -z;
                z = old;
            }
            double yaw = p.length > 3 ? Double.parseDouble(p[3].trim()) : 0;
            return new double[]{at.x + 0.5 + x, at.y + Double.parseDouble(p[1].trim()), at.z + 0.5 + z,
                (yaw + 90 * at.turns) % 360};
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    /** Blocks in world coordinates, still by stage. */
    List<Map<Pos, String>> placed(Spot at, UnaryOperator<String> palette) {
        List<String> states = model.palette().stream()
                .map(s -> ObraGrid.rotate(palette.apply(s), at.turns)).toList();
        List<Map<Pos, String>> out = new ArrayList<>();
        for (List<ObraModel.Entry> stage : model.stages()) {
            Map<Pos, String> blocks = new LinkedHashMap<>();
            for (ObraModel.Entry e : stage) {
                int[] p = turn(e.x() - middleX, e.z() - middleZ, at.turns);
                blocks.put(new Pos(at.x + p[0], at.y + e.y(), at.z + p[1]), states.get(e.state()));
            }
            out.add(blocks);
        }
        return out;
    }

    /** Same, settled on the terrain: trees and slopes go away and a foundation reaches the ground. */
    ObraModel settled(Spot at, UnaryOperator<String> palette, ObraTerrain terrain, int base) {
        return settled(at, palette, terrain, base, palette.apply("minecraft:stone_bricks"));
    }

    /**
     * The first {@code base} stages prepare their ground together, and each upgrade only the ground it adds, so
     * nothing is touched before it is needed. {@code edge} is the block that shows on the sides of the foundation.
     */
    ObraModel settled(Spot at, UnaryOperator<String> palette, ObraTerrain terrain, int base, String edge) {
        List<Map<Pos, String>> stages = placed(at, palette);
        Set<Long> known = new HashSet<>();
        for (int from = 0; from < stages.size(); from = Math.max(base, from + 1)) {
            Map<Pos, String> part = new HashMap<>();
            stages.subList(from, Math.max(base, from + 1)).forEach(part::putAll);
            Map<Pos, String> first = new HashMap<>(stages.get(from));
            settle(at, terrain, edge, part, first, known);
            stages.set(from, first);
        }
        return ObraGrid.model(stages.stream().map(ObraShape::plain).toList());
    }

    private static long column(int x, int z) {
        return (long) x << 32 ^ z & 0xffffffffL;
    }

    static boolean needsFoundation(String state) {
        if (state == null) {
            return false;
        }
        String base = ObraGrid.name(state).toLowerCase(java.util.Locale.ROOT);
        if (base.startsWith("minecraft:")) {
            base = base.substring("minecraft:".length());
        }
        if (base.isEmpty() || base.equals("air") || base.equals("water") || base.equals("lava")
                || base.endsWith("torch") || base.endsWith("lantern") || base.endsWith("banner")
                || base.endsWith("sign") || base.endsWith("flower") || base.endsWith("sapling")
                || base.endsWith("carpet") || base.endsWith("pressure_plate") || base.endsWith("button")
                || base.endsWith("lever") || base.endsWith("vine") || base.endsWith("leaves")
                || base.endsWith("trapdoor") || base.endsWith("bars") || base.endsWith("chain")
                || base.endsWith("tripwire") || base.endsWith("rail") || base.endsWith("pane")
                || base.equals("tall_grass") || base.equals("short_grass") || base.equals("fern")
                || base.equals("large_fern") || base.equals("dead_bush") || base.equals("poppy")
                || base.equals("dandelion") || base.equals("cornflower") || base.equals("allium")
                || base.equals("pink_petals") || base.equals("moss_carpet")) {
            return false;
        }
        return true;
    }

    /** Adds to {@code first} the air and the foundations that {@code part} needs in columns nobody used yet. */
    private void settle(Spot at, ObraTerrain terrain, String edge, Map<Pos, String> part, Map<Pos, String> first,
                        Set<Long> known) {
        Map<Long, int[]> columns = new HashMap<>();
        Map<Long, String> bottomStates = new HashMap<>();
        part.forEach((p, state) -> {
            long col = column(p.x(), p.z());
            if (!known.contains(col)) {
                int[] span = columns.computeIfAbsent(col,
                        k -> new int[]{Integer.MAX_VALUE, Integer.MIN_VALUE, p.x(), p.z()});
                if (!state.endsWith(":air")) {
                    if (p.y() < span[0]) {
                        span[0] = p.y();
                        bottomStates.put(col, state);
                    }
                    span[1] = Math.max(span[1], p.y());
                }
            }
        });
        known.addAll(columns.keySet());
        Set<Pos> filled = new HashSet<>();
        for (int[] c : columns.values()) {
            if (c[1] < at.y - 2 && c[1] != Integer.MIN_VALUE) {
                continue; // a cellar leaves the surface as it is
            }
            for (int y = at.y; y <= at.y + maxY + AIR_OVER; y++) {
                Pos p = new Pos(c[2], y, c[3]);
                if (!part.containsKey(p)) {
                    first.putIfAbsent(p, "minecraft:air");
                }
            }
            if (c[0] > at.y) {
                continue; // only a roof hangs over this column
            }
            String bottomState = bottomStates.get(column(c[2], c[3]));
            if (!needsFoundation(bottomState)) {
                continue; // decorations hanging at floor level never trigger foundation pillars
            }
            boolean inner = true;
            for (int[] step : ObraGrid.STEP) {
                inner &= known.contains(column(c[2] + step[0], c[3] + step[1]));
            }
            int terrainFloor = terrain.floor(c[2], c[3]);
            boolean overSecondFloorGap = terrain.gapUnder(c[2], c[3], c[0]) && c[0] - terrainFloor > 2;
            if (terrain.taken(c[2], c[3]) || overSecondFloorGap) {
                // Keep at most 1 support block under a second-floor / occupied column so lower decorations stay intact.
                first.putIfAbsent(new Pos(c[2], c[0] - 1, c[3]), edge);
                continue;
            }
            if (terrain.gapUnder(c[2], c[3], c[0])) { // or the gravel falls and the water runs through the floor
                first.putIfAbsent(new Pos(c[2], c[0] - 1, c[3]), edge);
            }
            int bottom = Math.max(terrainFloor, c[0] - DEEPEST_FOUNDATION);
            for (int y = c[0] - 1; y > bottom; y--) {
                filled.add(new Pos(c[2], y, c[3]));
                first.putIfAbsent(new Pos(c[2], y, c[3]), inner ? "minecraft:dirt" : edge);
            }
        }
        part.forEach((p, state) -> { // a pond must not leak where the ground falls away
            if (state.startsWith("minecraft:water") && p.y() < at.y) {
                for (int[] step : ObraGrid.STEP) {
                    Pos n = new Pos(p.x() + step[0], p.y(), p.z() + step[1]);
                    if (!part.containsKey(n) && !filled.contains(n) && terrain.floor(n.x(), n.z()) < n.y()) {
                        first.put(n, "minecraft:dirt");
                    }
                }
            }
        });
    }

    private static Map<Pos, String> plain(Map<Pos, String> stage) {
        Map<Pos, String> out = new HashMap<>();
        stage.forEach((p, s) -> out.put(p, s.replace("minecraft:", "")));
        return out;
    }

    /** How much of the way of the town's wall a building here takes. */
    private static double onBorder(Rect r, int cx, int cz, int border) {
        double far = Math.hypot(Math.max(cx - r.minX, r.maxX - cx), Math.max(cz - r.minZ, r.maxZ - cz));
        double near = Math.hypot(Math.max(0, Math.max(r.minX - cx, cx - r.maxX)),
                Math.max(0, Math.max(r.minZ - cz, cz - r.maxZ)));
        return near > border + 4 ? 8 : Math.clamp((far - border + 7) * 1.5, 0, 16);
    }

    /**
     * Best places around a town's middle, front turned to it, apart from each other. The border of the town, where
     * its wall goes, is only for buildings that fit nowhere else; {@code border} 0 means there is none.
     */
    List<Spot> suggest(ObraTerrain terrain, int cx, int cz, int radius, int border, int tolerance, int count) {
        record Candidate(Spot spot, double score) {
        }
        List<Candidate> found = new ArrayList<>();
        for (int x = cx - radius; x <= cx + radius; x += 3) {
            for (int z = cz - radius; z <= cz + radius; z += 3) {
                int dx = cx - x;
                int dz = cz - z;
                int centerTurns = Math.abs(dx) > Math.abs(dz) ? dx > 0 ? 1 : 3 : dz > 0 ? 2 : 0;
                Candidate bestAt = null;
                for (int turns = 0; turns < 4; turns++) {
                    Rect r = rect(new Spot(x, 0, z, turns)).grow(1);
                    int far = Math.max(Math.max(cx - r.minX, r.maxX - cx), Math.max(cz - r.minZ, r.maxZ - cz));
                    if (far > radius || terrain.takenIn(r.minX, r.minZ, r.maxX, r.maxZ) > 0 || terrain.heldIn(r)) {
                        continue;
                    }
                    ObraTerrain.Fit fit = terrain.fit(r.minX, r.minZ, r.maxX, r.maxZ);
                    if (fit.spread() > tolerance) {
                        continue;
                    }
                    int[] front = ObraGrid.STEP[turns];
                    int fxBase = (r.minX + r.maxX) / 2 + front[0] * ((r.maxX - r.minX) / 2);
                    int fzBase = (r.minZ + r.maxZ) / 2 + front[1] * ((r.maxZ - r.minZ) / 2);
                    double turnPenalty = turns == centerTurns ? 0.0 : 1.0;
                    for (int d = 1; d <= 5; d++) {
                        if (terrain.road(fxBase + front[0] * d, fzBase + front[1] * d)) {
                            turnPenalty -= 5.0;
                            break;
                        }
                    }
                    int frontY = Math.max(terrain.surface(fxBase + front[0] * 2, fzBase + front[1] * 2),
                            terrain.surface(fxBase + front[0] * 3, fzBase + front[1] * 3));
                    if (frontY > fit.level() + 2) {
                        turnPenalty += (frontY - fit.level() - 2) * 3.0;
                    }
                    double score = fit.spread() * 4 + fit.water() * 0.3 + Math.hypot(dx, dz) * 0.15
                            + (border == 0 ? 0 : onBorder(r, cx, cz, border)) + turnPenalty;
                    if (bestAt == null || score < bestAt.score) {
                        bestAt = new Candidate(new Spot(x, fit.level() + 1, z, turns), score);
                    }
                }
                if (bestAt != null) {
                    found.add(bestAt);
                }
            }
        }
        found.sort(java.util.Comparator.comparingDouble(Candidate::score));
        int apart = Math.max(12, Math.max(maxX - minX, maxZ - minZ) / 2);
        List<Spot> out = new ArrayList<>();
        for (Candidate c : found) {
            if (out.size() < count && out.stream().allMatch(s ->
                    Math.hypot(s.x - c.spot.x, s.z - c.spot.z) >= apart)) {
                out.add(c.spot);
            }
        }
        return out;
    }
}
