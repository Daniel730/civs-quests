package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import org.bukkit.Material;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Flights of stairs that people built up a slope, with their landings, handrails and whatever carries them. The master
 * keeps them as they are and leads the streets to them.
 */
final class ObraStairs {

    private static final int RISE = 4;      // a flight climbs this much at least; fewer steps are part of a path
    private static final int LANDING = 4;   // a floor this far from a step still belongs to the stairs
    private static final int BEARERS = 8;   // blocks under a step that carry it

    /** What a block is to somebody on foot. LOOSE: made by people and no obstacle, such as a torch. */
    enum Kind {
        OPEN, EARTH, ROCK, FLOOR, RAIL, LOOSE;

        static Kind of(Material m) {
            if (trodden(m) || ObraItems.natural(m)) {
                return !m.isSolid() ? OPEN : trodden(m) || ObraItems.earth(m) && !m.name().endsWith("_LEAVES")
                        ? EARTH : ROCK;
            }
            return !m.isSolid() ? LOOSE : ObraTerrain.rail(m) || m.name().endsWith("_WALL") ? RAIL : FLOOR;
        }

        private static boolean trodden(Material m) {
            return m == Material.DIRT_PATH || m == Material.GRAVEL || m == Material.COARSE_DIRT;
        }

        boolean solid() {
            return this != OPEN && this != LOOSE;
        }

        boolean made() {
            return this == FLOOR || this == RAIL || this == LOOSE;
        }
    }

    /** The world as it stands. */
    interface Blocks {
        Kind at(int x, int y, int z);

        /** A step of the roads that the master laid. */
        boolean ours(int x, int y, int z);

        /** Part of a building. */
        boolean closed(int x, int y, int z);
    }

    /** Free ground beside the stairs, at {@code y}. */
    record End(Point at, int y) {
    }

    /** {@code low}, {@code high}: ends on the ground, the best ones first. */
    record Stairs(Set<Pos> blocks, List<End> low, List<End> high) {
        /** Joins ground on both sides of that height. */
        boolean over(int split) {
            return !low.isEmpty() && !high.isEmpty() && low.getFirst().y <= split && high.getFirst().y > split;
        }
    }

    private ObraStairs() {
    }

    /** More than a piece of stairs, so it is part of something that somebody built. */
    private static final int PIECE = 80;

    /** Whether anything carries the flight: what was left of one in the air is nobody's stairs any more. */
    static boolean stands(Set<Pos> flight, Blocks world) {
        Deque<Pos> queue = new ArrayDeque<>(flight);
        Set<Pos> all = new HashSet<>(flight);
        while (!queue.isEmpty() && all.size() <= PIECE) {
            Pos p = queue.poll();
            for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                Pos n = new Pos(p.x() + d[0], p.y() + d[1], p.z() + d[2]);
                Kind kind = world.at(n.x(), n.y(), n.z());
                if (kind == Kind.EARTH || kind == Kind.ROCK) {
                    return true;
                }
                if (kind.solid() && all.add(n)) {
                    queue.add(n);
                }
            }
        }
        return all.size() > PIECE;
    }

    /** {@code steps}: every block of stairs there is in the area, of whoever. */
    static List<Stairs> find(Collection<Pos> steps, Blocks world) {
        Set<Pos> all = new HashSet<>();
        steps.stream().filter(p -> !world.closed(p.x(), p.y(), p.z()) && room(world, p)).forEach(all::add);
        Set<Pos> seen = new HashSet<>();
        List<Stairs> out = new ArrayList<>();
        for (Pos start : all.stream().sorted(Comparator.comparingInt(Pos::y).thenComparingInt(Pos::x)
                .thenComparingInt(Pos::z)).toList()) {
            if (seen.contains(start)) {
                continue;
            }
            Map<Pos, Integer> far = walk(start, all, world);
            seen.addAll(far.keySet());
            List<Pos> flight = far.keySet().stream().filter(all::contains).toList();
            int low = flight.stream().mapToInt(Pos::y).min().orElse(0);
            int high = flight.stream().mapToInt(Pos::y).max().orElse(0);
            long ours = flight.stream().filter(p -> world.ours(p.x(), p.y(), p.z())).count();
            if (high - low + 1 >= RISE && ours * 2 < flight.size()) {
                out.add(stairs(far.keySet(), world));
            }
        }
        return out;
    }

    /** Everywhere one gets from that step without leaving the stairs, with how far the closest step is. */
    private static Map<Pos, Integer> walk(Pos start, Set<Pos> steps, Blocks world) {
        Map<Pos, Integer> far = new HashMap<>(Map.of(start, 0));
        Deque<Pos> queue = new ArrayDeque<>(List.of(start));
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            for (int[] d : ObraGrid.STEP) {
                for (int dy = -1; dy <= 1; dy++) {
                    Pos n = new Pos(p.x() + d[0], p.y() + dy, p.z() + d[1]);
                    boolean step = steps.contains(n);
                    int next = step ? 0 : far.get(p) + 1;
                    if (next <= LANDING && next < far.getOrDefault(n, LANDING + 1)
                            && (step || world.at(n.x(), n.y(), n.z()) == Kind.FLOOR && !world.closed(n.x(), n.y(), n.z())
                            && room(world, n))) {
                        far.put(n, next);
                        queue.add(n);
                    }
                }
            }
        }
        return far;
    }

    private static Stairs stairs(Set<Pos> walk, Blocks world) {
        Set<Pos> blocks = new HashSet<>();
        Set<Long> columns = new HashSet<>();
        walk.forEach(p -> columns.add(ObraTerraform.columnKey(p.x(), p.z())));
        List<End> ends = new ArrayList<>();
        for (Pos p : walk) {
            blocks.add(p);
            for (int y = p.y() - 1; y > p.y() - BEARERS && made(world, p.x(), y, p.z()); y--) {
                blocks.add(new Pos(p.x(), y, p.z()));
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int x = p.x() + dx;
                    int z = p.z() + dz;
                    if (columns.contains(ObraTerraform.columnKey(x, z))) {
                        continue;
                    }
                    for (int y = p.y() - 1; y <= p.y() + 2; y++) {
                        if (made(world, x, y, z)) {
                            blocks.add(new Pos(x, y, z));
                        }
                    }
                    if (dx == 0 || dz == 0) {
                        for (int y = p.y() + 1; y >= p.y() - 1; y--) {
                            if (world.at(x, y, z) == Kind.EARTH && room(world, new Pos(x, y, z))) {
                                ends.add(new End(new Point(x, z), y));
                                break;
                            }
                        }
                    }
                }
            }
        }
        Comparator<End> order = Comparator.comparingInt((End e) -> e.y).thenComparingInt(e -> e.at.x())
                .thenComparingInt(e -> e.at.z());
        List<End> low = ends.stream().distinct().sorted(order).toList();
        List<End> high = ends.stream().distinct().sorted(order.reversed()).toList();
        return new Stairs(blocks, low, high);
    }

    /** Somebody put it there, and it belongs to no building and no street, such as a railing beside their steps. */
    private static boolean made(Blocks world, int x, int y, int z) {
        return world.at(x, y, z).made() && !world.closed(x, y, z) && !world.ours(x, y, z);
    }

    /** Somebody can stand on it. */
    private static boolean room(Blocks world, Pos p) {
        return !world.at(p.x(), p.y() + 1, p.z()).solid() && !world.at(p.x(), p.y() + 2, p.z()).solid();
    }
}
