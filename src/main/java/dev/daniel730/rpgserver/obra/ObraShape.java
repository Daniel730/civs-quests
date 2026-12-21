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

    private static final int DEEPEST_FOUNDATION = 14;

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

    private static int[] turn(int x, int z, int turns) {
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
    ObraModel settled(Spot at, UnaryOperator<String> palette, ObraTerrain terrain) {
        return settled(at, palette, terrain, palette.apply("minecraft:stone_bricks"));
    }

    /** {@code edge} is the block that shows on the sides of the foundation. */
    ObraModel settled(Spot at, UnaryOperator<String> palette, ObraTerrain terrain, String edge) {
        List<Map<Pos, String>> stages = placed(at, palette);
        Map<Pos, String> all = new HashMap<>();
        stages.forEach(all::putAll);
        Map<Long, int[]> columns = new HashMap<>();
        all.forEach((p, state) -> {
            int[] span = columns.computeIfAbsent(((long) p.x() << 32) ^ p.z() & 0xffffffffL,
                    k -> new int[]{Integer.MAX_VALUE, p.x(), p.z()});
            if (!state.endsWith(":air")) {
                span[0] = Math.min(span[0], p.y());
            }
        });
        Map<Pos, String> first = new HashMap<>(stages.get(0));
        Set<Pos> filled = new HashSet<>();
        for (int[] c : columns.values()) {
            for (int y = at.y; y <= at.y + maxY + 3; y++) {
                Pos p = new Pos(c[1], y, c[2]);
                if (!all.containsKey(p)) {
                    first.putIfAbsent(p, "minecraft:air");
                }
            }
            if (c[0] > at.y) {
                continue; // only a roof hangs over this column
            }
            boolean inner = true;
            for (int[] step : ObraGrid.STEP) {
                inner &= columns.containsKey(((long) (c[1] + step[0]) << 32) ^ (c[2] + step[1]) & 0xffffffffL);
            }
            int bottom = Math.max(terrain.floor(c[1], c[2]), c[0] - DEEPEST_FOUNDATION);
            for (int y = c[0] - 1; y > bottom; y--) {
                filled.add(new Pos(c[1], y, c[2]));
                first.putIfAbsent(new Pos(c[1], y, c[2]), inner ? "minecraft:dirt" : edge);
            }
        }
        all.forEach((p, state) -> { // a pond must not leak where the ground falls away
            if (state.startsWith("minecraft:water") && p.y() < at.y) {
                for (int[] step : ObraGrid.STEP) {
                    Pos n = new Pos(p.x() + step[0], p.y(), p.z() + step[1]);
                    if (!all.containsKey(n) && !filled.contains(n) && terrain.floor(n.x(), n.z()) < n.y()) {
                        first.put(n, "minecraft:dirt");
                    }
                }
            }
        });
        List<Map<Pos, String>> out = new ArrayList<>(stages);
        out.set(0, first);
        return ObraGrid.model(out.stream().map(ObraShape::plain).toList());
    }

    private static Map<Pos, String> plain(Map<Pos, String> stage) {
        Map<Pos, String> out = new HashMap<>();
        stage.forEach((p, s) -> out.put(p, s.replace("minecraft:", "")));
        return out;
    }

    /** Best places around a town's middle, front turned to it, apart from each other. */
    List<Spot> suggest(ObraTerrain terrain, int cx, int cz, int radius, int tolerance, int count) {
        record Candidate(Spot spot, double score) {
        }
        List<Candidate> found = new ArrayList<>();
        for (int x = cx - radius; x <= cx + radius; x += 3) {
            for (int z = cz - radius; z <= cz + radius; z += 3) {
                int dx = cx - x;
                int dz = cz - z;
                int turns = Math.abs(dx) > Math.abs(dz) ? dx > 0 ? 1 : 3 : dz > 0 ? 2 : 0;
                Rect r = rect(new Spot(x, 0, z, turns)).grow(1);
                int far = Math.max(Math.max(cx - r.minX, r.maxX - cx), Math.max(cz - r.minZ, r.maxZ - cz));
                if (far > radius || terrain.takenIn(r.minX, r.minZ, r.maxX, r.maxZ) > 0) {
                    continue;
                }
                ObraTerrain.Fit fit = terrain.fit(r.minX, r.minZ, r.maxX, r.maxZ);
                if (fit.spread() <= tolerance) {
                    found.add(new Candidate(new Spot(x, fit.level() + 1, z, turns),
                            fit.spread() * 4 + fit.water() * 0.3 + Math.hypot(dx, dz) * 0.15
                                    + (Math.hypot(dx, dz) + (maxX - minX) / 2.0 > radius - 6 ? 8 : 0)));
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
