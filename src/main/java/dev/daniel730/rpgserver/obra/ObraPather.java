package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Optional automatic road builder connecting a building's entrance to nearby buildings or existing roads.
 * Pathfinding operates solely on {@link ObraTerrain} so it can safely run asynchronously off the main thread.
 */
final class ObraPather {

    enum Style {
        VILLAGE,
        STONE,
        DESERT;

        static Style forStyle(CivsStyle style) {
            if (style == null) {
                return VILLAGE;
            }
            return switch (style) {
                case CASTELO, GOTICO, MODERNO, CAPSULA, INDUSTRIAL -> STONE;
                case DESERTO -> DESERT;
                default -> VILLAGE;
            };
        }

        static Style forPalette(String palette) {
            if (palette == null) {
                return VILLAGE;
            }
            String p = palette.toLowerCase(Locale.ROOT);
            if (p.contains("deserto") || p.contains("areia")) {
                return DESERT;
            }
            if (p.contains("cinza") || p.contains("pedra") || p.contains("branca") || p.contains("sombria")
                    || p.contains("marmore")) {
                return STONE;
            }
            return VILLAGE;
        }
    }

    record Point(int x, int z) {
    }

    record Result(List<Point> center, ObraModel model) {
    }

    static final int DEFAULT_MAX_DISTANCE = 64;
    static final int MAX_EXPANDED_NODES = 12_000;
    static final int MAX_WATER_SPAN = 12;

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private ObraPather() {
    }

    static Point entrance(int x, int z, int radius, int turns) {
        int[] front = ObraGrid.STEP[Math.floorMod(turns, 4)];
        return new Point(x + front[0] * (radius + 2), z + front[1] * (radius + 2));
    }

    /**
     * Finds a walkable 4-directional path from {@code start} to the nearest goal or existing {@code DIRT_PATH} road.
     */
    static List<Point> findPath(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance) {
        if (terrain == null || start == null || goals == null || goals.isEmpty() || !terrain.inside(start.x, start.z)) {
            return List.of();
        }
        record Node(Point pt, int dir, int waterRun, double g, double f) {
        }

        Map<Point, Double> bestG = new HashMap<>();
        Map<Point, Point> parent = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Set<Point> closed = new HashSet<>();

        bestG.put(start, 0.0);
        open.add(new Node(start, -1, terrain.water(start.x, start.z) ? 1 : 0, 0.0, heuristic(start, goals)));

        boolean startedOnRoad = nearRoad(terrain, start, 3);
        int expanded = 0;
        Point end = null;
        while (!open.isEmpty() && expanded < MAX_EXPANDED_NODES) {
            Node current = open.poll();
            if (!closed.add(current.pt)) {
                continue;
            }
            expanded++;

            int distFromStart = manhattan(current.pt, start);
            if (nearAnyGoal(current.pt, goals)
                    || (!startedOnRoad && distFromStart >= 6 && terrain.road(current.pt.x, current.pt.z))) {
                end = current.pt;
                break;
            }

            int curY = terrain.surface(current.pt.x, current.pt.z);
            for (int d = 0; d < DIRS.length; d++) {
                int nx = current.pt.x + DIRS[d][0];
                int nz = current.pt.z + DIRS[d][1];
                if (!terrain.inside(nx, nz)) {
                    continue;
                }
                Point next = new Point(nx, nz);
                if (closed.contains(next)) {
                    continue;
                }
                if (Math.hypot(nx - start.x, nz - start.z) > maxDistance) {
                    continue;
                }
                boolean nearEndpoint = manhattan(next, start) <= 1 || nearWithin(next, goals, 1);
                if (terrain.taken(nx, nz) && !nearEndpoint) {
                    continue;
                }
                int nextY = terrain.surface(nx, nz);
                int dy = Math.abs(nextY - curY);
                if (dy > 2) {
                    continue;
                }
                boolean isWater = terrain.water(nx, nz);
                int nextWaterRun = isWater ? current.waterRun + 1 : 0;
                if (nextWaterRun > MAX_WATER_SPAN) {
                    continue;
                }

                double step = terrain.road(nx, nz) ? 0.3 : 1.0;
                if (dy == 1) {
                    step += 2.5;
                } else if (dy == 2) {
                    step += 6.0;
                }
                if (isWater) {
                    step += 8.0;
                }
                if (current.dir >= 0 && current.dir != d) {
                    step += 0.35;
                }

                double tentativeG = current.g + step;
                if (tentativeG < bestG.getOrDefault(next, Double.POSITIVE_INFINITY)) {
                    bestG.put(next, tentativeG);
                    parent.put(next, current.pt);
                    open.add(new Node(next, d, nextWaterRun, tentativeG, tentativeG + heuristic(next, goals)));
                }
            }
        }

        if (end == null) {
            return List.of();
        }
        List<Point> path = new ArrayList<>();
        for (Point p = end; p != null; p = parent.get(p)) {
            path.add(p);
        }
        Collections.reverse(path);
        return path;
    }

    /**
     * Roads that join every door to the roots, each one as short as the roads before it allow. {@code fresh}: the
     * roads that are there do not count.
     */
    static ObraModel network(ObraTerrain terrain, List<Point> roots, Map<Point, Style> doors, int maxDistance,
                             boolean fresh, List<Point> unreached) {
        if (fresh) {
            terrain.forgetRoads();
        }
        Map<Pos, String> all = new LinkedHashMap<>();
        Set<Point> net = new HashSet<>();
        Point middle = roots.get(0);
        List<Point> ends = new ArrayList<>(roots);
        for (Point door : doors.keySet().stream().sorted(Comparator.comparingInt((Point p) -> manhattan(p, middle))
                .thenComparingInt(Point::x).thenComparingInt(Point::z)).toList()) {
            List<Point> near = net.stream().filter(p -> manhattan(p, door) <= 4).toList();
            if (near.stream().anyMatch(p -> manhattan(p, door) <= 1)) {
                continue;
            }
            List<Point> path = findPath(terrain, door, near.isEmpty() ? ends.stream().filter(r -> !r.equals(door))
                    .toList() : near, maxDistance);
            if (path.isEmpty()) {
                unreached.add(door);
                ends.add(door); // its neighbours may still get to it
                continue;
            }
            pave(path, terrain, doors.get(door), 1).blocks().forEach(all::putIfAbsent);
            for (Point p : path) {
                net.add(p);
                terrain.setRoad(p.x, p.z, true);
            }
        }
        return ObraGrid.model(List.of(all));
    }

    /**
     * Paves a path of width {@code 2 * halfWidth + 1} along {@code center}, placing plank bridges over water
     * and clearing air 3 blocks above so players can walk unobstructed.
     */
    static ObraModel pave(List<Point> center, ObraTerrain terrain, Style style, int halfWidth) {
        if (center == null || center.isEmpty()) {
            return ObraGrid.model(List.of(Map.of()));
        }
        Map<Pos, String> blocks = new LinkedHashMap<>();
        String deck = style == Style.STONE ? "spruce_planks" : "oak_planks";
        Set<Point> centerSet = new HashSet<>(center);
        Set<Point> waterEdgeCandidates = new HashSet<>();

        for (int i = 0; i < center.size(); i++) {
            Point p = center.get(i);
            for (int dx = -halfWidth; dx <= halfWidth; dx++) {
                for (int dz = -halfWidth; dz <= halfWidth; dz++) {
                    int x = p.x + dx;
                    int z = p.z + dz;
                    if (!terrain.inside(x, z) || terrain.taken(x, z)) {
                        continue;
                    }
                    int y = terrain.surface(x, z);
                    boolean water = terrain.water(x, z);
                    String surface = water ? deck : pickBlock(x, z, style);
                    blocks.put(new Pos(x, y, z), surface);
                    for (int up = 1; up <= 3; up++) {
                        blocks.put(new Pos(x, y + up, z), ObraGrid.AIR);
                    }
                    if (water && halfWidth > 0 && !centerSet.contains(new Point(x, z))) {
                        waterEdgeCandidates.add(new Point(x, z));
                    }
                }
            }
            if (i + 1 < center.size()) {
                Point next = center.get(i + 1);
                int py = terrain.surface(p.x, p.z);
                int ny = terrain.surface(next.x, next.z);
                if (Math.abs(ny - py) == 2) {
                    Point low = py < ny ? p : next;
                    int stepY = Math.min(py, ny) + 1;
                    if (terrain.inside(low.x, low.z) && !terrain.taken(low.x, low.z)) {
                        blocks.put(new Pos(low.x, stepY, low.z), pickBlock(low.x, low.z, style));
                        for (int up = 1; up <= 3; up++) {
                            blocks.put(new Pos(low.x, stepY + up, low.z), ObraGrid.AIR);
                        }
                    }
                }
            }
        }
        if (!waterEdgeCandidates.isEmpty()) {
            Set<Long> pavedColumns = new HashSet<>();
            for (Pos pos : blocks.keySet()) {
                pavedColumns.add(ObraTerraform.columnKey(pos.x(), pos.z()));
            }
            for (Point wp : waterEdgeCandidates) {
                boolean outerEdge = false;
                for (int[] d : DIRS) {
                    if (!pavedColumns.contains(ObraTerraform.columnKey(wp.x + d[0], wp.z + d[1]))) {
                        outerEdge = true;
                        break;
                    }
                }
                if (outerEdge && Math.floorMod(wp.x + wp.z, 2) == 0) {
                    blocks.put(new Pos(wp.x, terrain.surface(wp.x, wp.z) + 1, wp.z), "oak_fence");
                }
            }
        }
        return ObraGrid.model(List.of(blocks));
    }

    static String pickBlock(int x, int z, Style style) {
        int h = Math.floorMod(x * 73428767 ^ z * 912931, 100);
        return switch (style) {
            case VILLAGE -> h < 70 ? "dirt_path" : h < 88 ? "coarse_dirt" : "gravel";
            case STONE -> h < 50 ? "andesite" : h < 75 ? "tuff" : "gravel";
            case DESERT -> h < 55 ? "sandstone" : h < 80 ? "dirt_path" : "sand";
        };
    }

    private static boolean nearRoad(ObraTerrain terrain, Point start, int range) {
        for (int dx = -range; dx <= range; dx++) {
            for (int dz = -range; dz <= range; dz++) {
                if (Math.abs(dx) + Math.abs(dz) <= range && terrain.road(start.x + dx, start.z + dz)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean nearAnyGoal(Point p, Collection<Point> goals) {
        return nearWithin(p, goals, 2);
    }

    private static boolean nearWithin(Point p, Collection<Point> goals, int range) {
        for (Point g : goals) {
            if (manhattan(p, g) <= range) {
                return true;
            }
        }
        return false;
    }

    private static double heuristic(Point p, Collection<Point> goals) {
        int min = Integer.MAX_VALUE;
        for (Point g : goals) {
            min = Math.min(min, manhattan(p, g));
        }
        return min == Integer.MAX_VALUE ? 0.0 : min;
    }

    private static int manhattan(Point a, Point b) {
        return Math.abs(a.x - b.x) + Math.abs(a.z - b.z);
    }
}
