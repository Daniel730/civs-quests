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

    record Route(List<Point> points, int[] heights, boolean[] bridge) {
        static final Route EMPTY = new Route(List.of(), new int[0], new boolean[0]);

        boolean isEmpty() {
            return points.isEmpty();
        }
    }

    record Result(List<Point> center, ObraModel model) {
    }

    private record State(int x, int z, int y) {
    }

    private record Node(State state, int dir, int waterRun, int airRun, int overpassRun, double g, double f) {
    }

    static final int DEFAULT_MAX_DISTANCE = 64;
    static final int MAX_EXPANDED_NODES = 12_000;
    static final int MAX_WATER_SPAN = 12;
    static final int MAX_BRIDGE_SPAN = 10;
    private static final int MAX_OVERPASS_RUN = 18;
    private static final int MAX_OVERPASS_HEIGHT = 6;
    private static final double BRIDGE_STEP = 16.0;
    private static final double BRIDGE_ENTRY = 6.0;
    private static final double OVERPASS_STEP = 18.0;
    private static final Set<String> RAIL_OR_PILLAR = Set.of("oak_fence", "stone_brick_wall", "sandstone_wall");
    private static final Set<String> DECKS = Set.of("oak_planks", "spruce_planks", "smooth_sandstone");
    private static final double OPENS = 30;     // a way round a railing is better than a hole in it
    private static final int EVEN = 4;         // bumps and dips shorter than this are levelled
    private static final int BANK = 2;         // more than this next to a road is a hillside or a drop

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
        return findRoute(terrain, start, goals, maxDistance, false).points();
    }

    /** Fallback pathfinder allowed to cross over occupied building columns to form an elevated skybridge. */
    static List<Point> findElevatedPath(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance) {
        return findRoute(terrain, start, goals, maxDistance, true).points();
    }

    /**
     * Finds a strictly 1:1 walkable route (|Δy| <= 1 at every step, terminating landed at the target height).
     */
    static Route findRoute(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance,
                           boolean allowOverpass) {
        return findRoute(terrain, start, goals, maxDistance, allowOverpass, null);
    }

    static Route findRoute(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance,
                           boolean allowOverpass, Map<Point, Integer> existingLevel) {
        if (terrain == null || start == null || goals == null || goals.isEmpty() || !terrain.inside(start.x, start.z)) {
            return Route.EMPTY;
        }

        Map<State, Double> bestG = new HashMap<>();
        Map<State, State> parent = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Set<State> closed = new HashSet<>();

        int startY = terrain.surface(start.x, start.z);
        State startState = new State(start.x, start.z, startY);
        bestG.put(startState, 0.0);
        open.add(new Node(startState, -1, terrain.water(start.x, start.z) ? 1 : 0, 0, 0, 0.0,
                heuristic(start, goals)));

        boolean startedOnRoad = nearRoad(terrain, start, 3);
        int expanded = 0;
        int most = maxDistance > DEFAULT_MAX_DISTANCE
                ? Math.min(terrain.size * terrain.size * 2, 48_000)
                : MAX_EXPANDED_NODES * 2;
        State end = null;
        while (!open.isEmpty() && expanded < most) {
            Node current = open.poll();
            State cur = current.state;
            if (!closed.add(cur)) {
                continue;
            }
            expanded++;

            Point curPt = new Point(cur.x, cur.z);
            int curY = cur.y;
            int curSurf = terrain.surface(cur.x, cur.z);
            int distFromStart = manhattan(curPt, start);
            boolean landed = !terrain.taken(cur.x, cur.z)
                    && current.airRun == 0
                    && current.overpassRun == 0
                    && Math.abs(curY - curSurf) <= 1;
            if (landed && (nearAnyGoalAtHeight(curPt, curY, goals, terrain, existingLevel)
                    || (!startedOnRoad && distFromStart >= 6 && terrain.road(cur.x, cur.z)))) {
                end = cur;
                break;
            }

            for (int d = 0; d < DIRS.length; d++) {
                int nx = cur.x + DIRS[d][0];
                int nz = cur.z + DIRS[d][1];
                if (!terrain.inside(nx, nz)) {
                    continue;
                }
                if (Math.hypot(nx - start.x, nz - start.z) > maxDistance) {
                    continue;
                }
                Point nextPt = new Point(nx, nz);
                boolean nearEndpoint = manhattan(nextPt, start) <= 1 || nearWithin(nextPt, goals, 1);
                boolean rail = terrain.rail(nx, nz);
                boolean isTaken = !terrain.open(nx, nz) && !rail && !nearEndpoint;
                int nextY = terrain.surface(nx, nz);
                boolean isWater = terrain.water(nx, nz);
                double baseStep = terrain.road(nx, nz) ? 0.3 : terrain.paved(nx, nz) ? 0.6 : 1.0;
                if (rail) {
                    baseStep += OPENS;
                }
                if (current.dir >= 0 && current.dir != d) {
                    baseStep += 0.35;
                }

                if ((current.airRun > 0 || current.overpassRun > 0) && visitedColumnRecently(cur, nx, nz, parent)) {
                    continue;
                }

                if (isTaken) {
                    if (!allowOverpass) {
                        continue;
                    }
                    int nextOverpassRun = current.overpassRun + 1;
                    if (nextOverpassRun > MAX_OVERPASS_RUN) {
                        continue;
                    }
                    if (curY + 1 < nextY + 2) {
                        continue;
                    }
                    int nextPathY = Math.max(nextY + 2, curY);
                    if (Math.abs(nextPathY - curY) > 1 || nextPathY - nextY > MAX_OVERPASS_HEIGHT) {
                        continue;
                    }
                    double sep = roadSeparationPenalty(nextPt, nextPathY, existingLevel);
                    if (Double.isInfinite(sep)) {
                        continue;
                    }
                    enqueue(open, bestG, parent, closed, cur, new State(nx, nz, nextPathY), d,
                            0, 0, nextOverpassRun, current.g + baseStep + OVERPASS_STEP + sep, nextPt, goals);
                } else if (isWater) {
                    if (current.airRun > 0 || current.overpassRun > 0) {
                        continue;
                    }
                    int nextWaterRun = current.waterRun + 1;
                    if (nextWaterRun > MAX_WATER_SPAN) {
                        continue;
                    }
                    if (curY < nextY - 1 || curY > nextY + 2) {
                        continue;
                    }
                    int nextPathY = Math.min(curY + 1, Math.max(curY, nextY));
                    double sep = roadSeparationPenalty(nextPt, nextPathY, existingLevel);
                    if (Double.isInfinite(sep)) {
                        continue;
                    }
                    enqueue(open, bestG, parent, closed, cur, new State(nx, nz, nextPathY), d,
                            nextWaterRun, 0, 0, current.g + baseStep + 8.0 + sep, nextPt, goals);
                } else {
                    if (allowOverpass && current.overpassRun > 0) {
                        for (int dy = -1; dy <= 1; dy++) {
                            int candY = curY + dy;
                            if (candY < nextY || candY - nextY > MAX_OVERPASS_HEIGHT) {
                                continue;
                            }
                            double sep = roadSeparationPenalty(nextPt, candY, existingLevel);
                            if (Double.isInfinite(sep)) {
                                continue;
                            }
                            if (candY <= nextY + 1) {
                                double extra = (candY == nextY ? 0.0 : 7.0) + sep;
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                        0, 0, 0, current.g + baseStep + extra, nextPt, goals);
                            } else {
                                int nextOverpassRun = current.overpassRun + 1;
                                if (nextOverpassRun <= MAX_OVERPASS_RUN) {
                                    enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                            0, 0, nextOverpassRun, current.g + baseStep + OVERPASS_STEP * 0.75 + sep,
                                            nextPt, goals);
                                }
                            }
                        }
                        continue;
                    }
                    if (current.airRun > 0) {
                        if (Math.abs(nextY - curY) <= 1) {
                            double sep = roadSeparationPenalty(nextPt, nextY, existingLevel);
                            if (!Double.isInfinite(sep)) {
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, nextY), d,
                                        0, 0, 0, current.g + baseStep + (nextY == curY ? 0.0 : 2.5) + sep,
                                        nextPt, goals);
                            }
                        } else if (nextY < curY - 1 && current.airRun + 1 <= MAX_BRIDGE_SPAN) {
                            double sep = roadSeparationPenalty(nextPt, curY, existingLevel);
                            if (!Double.isInfinite(sep)) {
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, curY), d,
                                        0, current.airRun + 1, 0, current.g + baseStep + BRIDGE_STEP + sep,
                                        nextPt, goals);
                            }
                        }
                        continue;
                    }
                    // Normal ground transition: clamp vertical change to 1:1 with bounded cut/fill.
                    int stepY = Math.max(curY - 1, Math.min(curY + 1, nextY));
                    int cutFill = Math.abs(nextY - stepY);
                    if (cutFill <= 2 && (!terrain.road(nx, nz) || cutFill <= 1)) {
                        double sep = roadSeparationPenalty(nextPt, stepY, existingLevel);
                        if (!Double.isInfinite(sep)) {
                            double extra = (stepY != curY ? 2.5 : 0.0)
                                    + (cutFill == 1 ? 7.0 : cutFill == 2 ? 18.0 : 0.0) + sep;
                            enqueue(open, bestG, parent, closed, cur, new State(nx, nz, stepY), d,
                                    0, 0, 0, current.g + baseStep + extra, nextPt, goals);
                        }
                    }
                    // Ravine bridge entry when facing a sheer drop >= 3 blocks.
                    if (!allowOverpass && nextY < curY - 2) {
                        double sep = roadSeparationPenalty(nextPt, curY, existingLevel);
                        if (!Double.isInfinite(sep)) {
                            enqueue(open, bestG, parent, closed, cur, new State(nx, nz, curY), d,
                                    0, 1, 0, current.g + baseStep + BRIDGE_STEP + BRIDGE_ENTRY + sep, nextPt, goals);
                        }
                    }
                    // Upward overpass ramp entry when skybridges are allowed.
                    if (allowOverpass) {
                        int candY = curY + 1;
                        if (candY >= nextY + 1 && candY - nextY <= MAX_OVERPASS_HEIGHT) {
                            double sep = roadSeparationPenalty(nextPt, candY, existingLevel);
                            if (!Double.isInfinite(sep)) {
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                        0, 0, 1, current.g + baseStep + OVERPASS_STEP * 0.75 + sep, nextPt, goals);
                            }
                        }
                    }
                }
            }
        }

        if (end == null) {
            return Route.EMPTY;
        }
        List<State> states = new ArrayList<>();
        for (State s = end; s != null; s = parent.get(s)) {
            states.add(s);
        }
        Collections.reverse(states);
        int n = states.size();
        List<Point> points = new ArrayList<>(n);
        int[] heights = new int[n];
        boolean[] bridge = new boolean[n];
        for (int i = 0; i < n; i++) {
            State s = states.get(i);
            points.add(new Point(s.x, s.z));
            heights[i] = s.y;
            int surf = terrain.surface(s.x, s.z);
            bridge[i] = terrain.water(s.x, s.z)
                    || s.y - surf >= 3
                    || (allowOverpass && (terrain.taken(s.x, s.z) || s.y > surf + 1));
        }
        return new Route(points, heights, bridge);
    }

    private static void enqueue(PriorityQueue<Node> open, Map<State, Double> bestG, Map<State, State> parent,
                                Set<State> closed, State from, State next, int dir, int waterRun, int airRun,
                                int overpassRun, double tentativeG, Point nextPt, Collection<Point> goals) {
        if (closed.contains(next)) {
            return;
        }
        if (tentativeG < bestG.getOrDefault(next, Double.POSITIVE_INFINITY)) {
            bestG.put(next, tentativeG);
            parent.put(next, from);
            open.add(new Node(next, dir, waterRun, airRun, overpassRun, tentativeG,
                    tentativeG + heuristic(nextPt, goals)));
        }
    }

    private static boolean visitedColumnRecently(State cur, int nx, int nz, Map<State, State> parent) {
        State s = cur;
        for (int steps = 0; steps < 20 && s != null; steps++) {
            if (s.x == nx && s.z == nz) {
                return true;
            }
            s = parent.get(s);
        }
        return false;
    }

    /**
     * Roads that join every door to the roots, each one as short as the roads before it allow. {@code fresh}: the
     * roads that are there do not count.
     */
    static ObraModel network(ObraTerrain terrain, List<Point> roots, Map<Point, Style> doors, int maxDistance,
                             boolean fresh, List<Point> unreached) {
        return network(terrain, roots, List.of(), doors, maxDistance, fresh, unreached);
    }

    /** {@code gates}: the ones whose roads are the wide main streets, drawn before any other. */
    static ObraModel network(ObraTerrain terrain, List<Point> roots, List<Point> gates, Map<Point, Style> doors,
                             int maxDistance, boolean fresh, List<Point> unreached) {
        if (fresh) {
            terrain.forgetRoads();
        }
        Map<Pos, String> all = new LinkedHashMap<>();
        Map<Point, Integer> level = new LinkedHashMap<>(); // how high the roads are so far
        Map<Point, Style> styles = new HashMap<>();
        Set<Point> net = new HashSet<>();
        Point middle = roots.get(0);
        List<Point> ends = new ArrayList<>(roots);
        for (Point door : doors.keySet().stream().sorted(Comparator.comparing((Point p) -> !gates.contains(p))
                .thenComparingInt(p -> manhattan(p, middle)).thenComparingInt(Point::x).thenComparingInt(Point::z)).toList()) {
            List<Point> near = net.stream().filter(p -> manhattan(p, door) <= 4).toList();
            if (near.stream().anyMatch(p -> manhattan(p, door) <= 1)) {
                continue;
            }
            List<Point> targets = near.isEmpty() ? ends.stream().filter(r -> !r.equals(door)).toList() : near;
            boolean overpass = false;
            Route route = findRoute(terrain, door, targets, maxDistance, false, level);
            if (route.isEmpty()) {
                route = findRoute(terrain, door, targets, maxDistance, true, level);
                overpass = !route.isEmpty();
            }
            if (route.isEmpty()) {
                unreached.add(door);
                ends.add(door); // its neighbours may still get to it
                continue;
            }
            int hw = gates.contains(door) ? 2 : 1;
            Map<Pos, String> road = new LinkedHashMap<>(paveRoute(route, terrain, doors.get(door), hw, level, overpass)
                    .blocks());
            road.keySet().removeIf(p -> level.containsKey(new Point(p.x(), p.z()))); // that one is paved already
            Set<Point> railCols = new HashSet<>();
            road.forEach((p, state) -> {
                if (RAIL_OR_PILLAR.contains(ObraGrid.name(state))) {
                    railCols.add(new Point(p.x(), p.z()));
                }
            });
            boolean isOverpass = overpass;
            road.forEach((p, state) -> { // the roads after it meet it at its height (never at a railing curb)
                Point col = new Point(p.x(), p.z());
                if (!state.equals(ObraGrid.AIR) && !RAIL_OR_PILLAR.contains(ObraGrid.name(state))
                        && !railCols.contains(col)) {
                    if (!isOverpass || !terrain.taken(p.x(), p.z())) {
                        terrain.setGround(p.x(), p.z(), p.y());
                    }
                    level.put(col, p.y());
                    styles.put(col, doors.get(door));
                }
            });
            all.putAll(road);
            for (Point p : route.points()) {
                net.add(p);
                if (!isOverpass || !terrain.taken(p.x, p.z)) {
                    terrain.setRoad(p.x, p.z, true);
                }
            }
        }
        steps(all, level, styles, terrain);
        return ObraGrid.model(List.of(all));
    }

    /** Same as {@link #pave(List, ObraTerrain, Style, int)}, with stairs wherever it goes up. */
    static ObraModel stepped(List<Point> center, ObraTerrain terrain, Style style, int halfWidth) {
        Map<Pos, String> road = new LinkedHashMap<>(pave(center, terrain, style, halfWidth).blocks());
        Set<Point> railCols = new HashSet<>();
        road.forEach((p, state) -> {
            if (RAIL_OR_PILLAR.contains(ObraGrid.name(state))) {
                railCols.add(new Point(p.x(), p.z()));
            }
        });
        Map<Point, Integer> level = new LinkedHashMap<>();
        Map<Point, Style> styles = new HashMap<>();
        road.forEach((p, state) -> {
            Point col = new Point(p.x(), p.z());
            if (!state.equals(ObraGrid.AIR) && !RAIL_OR_PILLAR.contains(ObraGrid.name(state))
                    && !railCols.contains(col)) {
                level.put(col, p.y());
                styles.put(col, style);
            }
        });
        steps(road, level, styles, terrain);
        return ObraGrid.model(List.of(road));
    }

    private static final Map<Style, String> STEPS = Map.of(Style.VILLAGE, "spruce_stairs", Style.STONE,
            "stone_brick_stairs", Style.DESERT, "sandstone_stairs");

    static boolean step(String state) {
        return STEPS.containsValue(ObraGrid.name(state));
    }

    static boolean step(org.bukkit.Material m) {
        return m == org.bukkit.Material.SPRUCE_STAIRS || m == org.bukkit.Material.STONE_BRICK_STAIRS
                || m == org.bukkit.Material.SANDSTONE_STAIRS;
    }

    /** Fills the holes of a road and puts stairs wherever it goes up a block, so that nobody has to jump. */
    static void steps(Map<Pos, String> road, Map<Point, Integer> level, Map<Point, Style> styles,
                      ObraTerrain terrain) {
        for (Point p : List.copyOf(level.keySet())) {
            int y = level.get(p);
            boolean across = higher(level, terrain, p, 0, y) && higher(level, terrain, p, 1, y);
            boolean along = higher(level, terrain, p, 2, y) && higher(level, terrain, p, 3, y);
            if ((across || along) && ObraGrid.AIR.equals(road.get(new Pos(p.x, y + 1, p.z)))) {
                String under = road.get(new Pos(p.x, y, p.z));
                road.put(new Pos(p.x, y + 1, p.z), under);
                road.put(new Pos(p.x, y, p.z), under != null && DECKS.contains(ObraGrid.name(under)) ? under : "dirt");
                road.put(new Pos(p.x, y + 4, p.z), ObraGrid.AIR);
                level.put(p, y + 1);
                terrain.setGround(p.x, p.z, y + 1);
            }
        }
        String[] sides = {"east", "west", "south", "north"}; // as in DIRS
        level.forEach((p, y) -> {
            List<Integer> up = new ArrayList<>();
            for (int d = 0; d < 4; d++) {
                if (higher(level, terrain, p, d, y)) {
                    up.add(d);
                }
            }
            Pos at = new Pos(p.x, y + 1, p.z);
            if (up.isEmpty() || !ObraGrid.AIR.equals(road.get(at))) {
                return;
            }
            String shape = "straight";
            if (up.size() == 2 && up.get(0) / 2 != up.get(1) / 2) {
                int[] a = DIRS[up.get(0)];
                int[] b = DIRS[up.get(1)];
                shape = a[0] * b[1] - a[1] * b[0] > 0 ? "inner_right" : "inner_left";
            }
            road.put(at, STEPS.get(styles.getOrDefault(p, Style.VILLAGE)) + "[facing=" + sides[up.get(0)] + ",half=bottom,shape=" + shape + ",waterlogged=false]");
            if ("dirt_path".equals(road.get(new Pos(p.x, y, p.z)))) {
                road.put(new Pos(p.x, y, p.z), "coarse_dirt"); // it would turn into dirt under them
            }
        });
    }

    private static boolean higher(Map<Point, Integer> level, ObraTerrain terrain, Point p, int d, int y) {
        Point n = new Point(p.x + DIRS[d][0], p.z + DIRS[d][1]);
        Integer other = level.get(n);
        return other != null ? other == y + 1 : terrain.road(n.x, n.z) && terrain.surface(n.x, n.z) == y + 1;
    }

    /**
     * Paves a path of width {@code 2 * halfWidth + 1} along {@code center}, placing plank bridges over water
     * and exterior railings/pillars on elevated spans so the full walkable deck remains unobstructed.
     */
    static ObraModel pave(List<Point> center, ObraTerrain terrain, Style style, int halfWidth) {
        if (center == null || center.isEmpty()) {
            return ObraGrid.model(List.of(Map.of()));
        }
        int[] heights = heights(center, terrain, Set.of());
        boolean[] isBridge = computeCenterlineBridges(center, heights, terrain);
        return paveInternal(center, heights, isBridge, terrain, style, halfWidth, null, false);
    }

    /** Paves a pre-computed {@link Route} preserving its exact 1:1 heights and bridge classification. */
    static ObraModel paveRoute(Route route, ObraTerrain terrain, Style style, int halfWidth,
                               Map<Point, Integer> existingLevel, boolean overpassMode) {
        if (route == null || route.isEmpty()) {
            return ObraGrid.model(List.of(Map.of()));
        }
        return paveInternal(route.points(), route.heights(), route.bridge(), terrain, style, halfWidth,
                existingLevel, overpassMode);
    }

    /** Builds an elevated skybridge strictly over occupied building roofs (never modifying buildings below). */
    static ObraModel paveOverpass(List<Point> center, ObraTerrain terrain, Style style, int halfWidth) {
        if (center == null || center.isEmpty()) {
            return ObraGrid.model(List.of(Map.of()));
        }
        int n = center.size();
        int[] heights = new int[n];
        boolean[] isBridge = new boolean[n];
        for (int i = 0; i < n; i++) {
            Point p = center.get(i);
            int ground = terrain.surface(p.x, p.z);
            heights[i] = terrain.taken(p.x, p.z) ? ground + 2 : ground;
        }
        for (int i = 1; i < n; i++) {
            heights[i] = Math.max(heights[i], heights[i - 1] - 1);
        }
        for (int i = n - 2; i >= 0; i--) {
            heights[i] = Math.max(heights[i], heights[i + 1] - 1);
        }
        for (int i = 0; i < n; i++) {
            Point p = center.get(i);
            int ground = terrain.surface(p.x, p.z);
            isBridge[i] = terrain.water(p.x, p.z) || terrain.taken(p.x, p.z) || heights[i] > ground + 1;
        }
        return paveInternal(center, heights, isBridge, terrain, style, halfWidth, null, true);
    }

    /** Classifies centerline bridge spans strictly on the centerline (never per side pixel). */
    private static boolean[] computeCenterlineBridges(List<Point> center, int[] heights, ObraTerrain terrain) {
        int n = center.size();
        boolean[] isBridge = new boolean[n];
        int i = 0;
        while (i < n) {
            Point p = center.get(i);
            if (terrain.water(p.x, p.z)) {
                isBridge[i] = true;
                i++;
            } else if (heights[i] - terrain.surface(p.x, p.z) >= 3) {
                int start = i;
                while (i < n && !terrain.water(center.get(i).x, center.get(i).z)
                        && heights[i] - terrain.surface(center.get(i).x, center.get(i).z) >= 3) {
                    i++;
                }
                if (i - start >= 2) {
                    for (int k = start; k < i; k++) {
                        isBridge[k] = true;
                    }
                }
            } else {
                i++;
            }
        }
        return isBridge;
    }

    private static ObraModel paveInternal(List<Point> center, int[] heights, boolean[] isBridge,
                                          ObraTerrain terrain, Style style, int halfWidth,
                                          Map<Point, Integer> existingLevel, boolean overpassMode) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        String deck = style == Style.STONE ? "spruce_planks" : style == Style.DESERT ? "smooth_sandstone" : "oak_planks";
        String railBlock = style == Style.STONE ? "stone_brick_wall" : style == Style.DESERT ? "sandstone_wall" : "oak_fence";
        Set<Point> centerSet = new HashSet<>(center);

        Map<Point, Integer> nearest = new LinkedHashMap<>();
        for (int far = 0; far <= halfWidth; far++) { // across its width the road is as high as in the middle
            for (int i = 0; i < center.size(); i++) {
                for (int dx = -far; dx <= far; dx++) {
                    for (int dz = -far; dz <= far; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) == far) {
                            nearest.putIfAbsent(new Point(center.get(i).x + dx, center.get(i).z + dz), i);
                        }
                    }
                }
            }
        }

        Set<Point> pavedColumns = new HashSet<>();
        Set<Point> groundRoadCols = new HashSet<>();
        Map<Point, Integer> bridgeCols = new LinkedHashMap<>();

        nearest.forEach((at, i) -> {
            int x = at.x;
            int z = at.z;
            if (!terrain.inside(x, z)) {
                return;
            }
            int y = heights[i];
            int ground = terrain.surface(x, z);
            boolean middle = centerSet.contains(at);
            boolean taken = terrain.taken(x, z);
            boolean bridge = isBridge[i];

            if (overpassMode) {
                if (taken && y < ground + 2) {
                    return; // never touch a building roof
                }
            } else {
                if (taken && !(middle && terrain.rail(x, z))) {
                    return;
                }
                if (!bridge && !middle && (ground > y + BANK || ground < y - BANK)) {
                    return; // the side of a hill stays
                }
            }
            if (!middle && existingLevel != null) {
                for (int[] d : DIRS) {
                    Integer adjY = existingLevel.get(new Point(x + d[0], z + d[1]));
                    if (adjY != null && Math.abs(adjY - y) >= 2) {
                        return; // don't create a sheer side step against an existing road (including bridge shoulders)
                    }
                }
            }

            if (!bridge && !overpassMode && !taken) {
                for (int fill = ground + 1; fill < y; fill++) {
                    blocks.put(new Pos(x, fill, z), "dirt");
                }
            }

            boolean elevated = bridge || (overpassMode && (taken || y > ground));
            blocks.put(new Pos(x, y, z), elevated ? deck
                    : style == Style.VILLAGE && inner(at, center.get(i), halfWidth) ? "dirt_path"
                    : pickBlock(x, z, style));
            int clearTop = overpassMode ? y + 3 : Math.max(y, ground) + 3;
            for (int up = y + 1; up <= clearTop; up++) {
                blocks.put(new Pos(x, up, z), ObraGrid.AIR);
            }
            pavedColumns.add(at);
            if (elevated) {
                bridgeCols.put(at, y);
            } else {
                groundRoadCols.add(at);
            }
        });

        // Exterior railings & pillars placed OUTSIDE the walkable deck so bridges keep their full width.
        if (halfWidth > 0 && !bridgeCols.isEmpty()) {
            Map<Point, Integer> curbs = new LinkedHashMap<>();
            bridgeCols.forEach((bp, by) -> {
                for (int[] d : DIRS) {
                    Point nb = new Point(bp.x + d[0], bp.z + d[1]);
                    if (!terrain.inside(nb.x, nb.z)
                            || pavedColumns.contains(nb)
                            || (existingLevel != null && existingLevel.containsKey(nb))
                            || terrain.taken(nb.x, nb.z)) {
                        continue;
                    }
                    boolean nbWater = terrain.water(nb.x, nb.z);
                    int nbGround = terrain.surface(nb.x, nb.z);
                    if (!nbWater && by - nbGround < 2) {
                        continue;
                    }
                    boolean nearEntrance = false;
                    for (int[] d2 : DIRS) {
                        Point n2 = new Point(nb.x + d2[0], nb.z + d2[1]);
                        if (groundRoadCols.contains(n2)
                                || (existingLevel != null && existingLevel.containsKey(n2))) {
                            nearEntrance = true;
                            break;
                        }
                    }
                    if (!nearEntrance) {
                        curbs.putIfAbsent(nb, by);
                    }
                }
            });
            curbs.forEach((nb, by) -> {
                boolean nbWater = terrain.water(nb.x, nb.z);
                blocks.put(new Pos(nb.x, by, nb.z), deck);
                if (!nbWater || Math.floorMod(nb.x + nb.z, 2) == 0) {
                    blocks.put(new Pos(nb.x, by + 1, nb.z), railBlock);
                }
                blocks.put(new Pos(nb.x, by + 2, nb.z), ObraGrid.AIR);
                blocks.put(new Pos(nb.x, by + 3, nb.z), ObraGrid.AIR);
                if (!nbWater && Math.floorMod(nb.x + nb.z, 4) == 0) {
                    int ground = terrain.surface(nb.x, nb.z);
                    if (by - ground >= 3 && by - ground <= 16) {
                        for (int py = ground + 1; py < by; py++) {
                            blocks.put(new Pos(nb.x, py, nb.z), railBlock);
                        }
                    }
                }
            });
        }
        return ObraGrid.model(List.of(blocks));
    }

    /** Not at the rim of the road. */
    private static boolean inner(Point at, Point middle, int halfWidth) {
        return Math.max(Math.abs(at.x - middle.x), Math.abs(at.z - middle.z)) < Math.max(1, halfWidth);
    }

    /** Heights along the road, halfway between digging and filling, so that it never jumps more than one block. */
    private static int[] heights(List<Point> center, ObraTerrain terrain, Set<Point> pinned) {
        int n = center.size();
        int[] high = new int[n];
        int[] low = new int[n];
        for (int i = 0; i < n; i++) {
            int y = terrain.surface(center.get(i).x, center.get(i).z);
            high[i] = i == 0 ? y : Math.max(y, high[i - 1] - 1);
            low[i] = i == 0 ? y : Math.min(y, low[i - 1] + 1);
        }
        int[] out = new int[n];
        for (int i = n - 1; i >= 0; i--) {
            high[i] = i == n - 1 ? high[i] : Math.max(high[i], high[i + 1] - 1);
            low[i] = i == n - 1 ? low[i] : Math.min(low[i], low[i + 1] + 1);
            int y = Math.floorDiv(high[i] + low[i], 2);
            Point pt = center.get(i);
            boolean span = terrain.water(pt.x, pt.z) || high[i] - terrain.surface(pt.x, pt.z) >= 3;
            out[i] = span ? high[i] : y;
        }
        // Keep ravine/valley bridge spans flat at the real bank height instead of dipping in a V.
        int i = 0;
        while (i < n) {
            int surf = terrain.surface(center.get(i).x, center.get(i).z);
            int leftBank = i > 0 ? terrain.surface(center.get(i - 1).x, center.get(i - 1).z) : surf;
            if (i > 0 && !terrain.water(center.get(i).x, center.get(i).z)
                    && high[i] - surf >= 3 && surf < leftBank - 2) {
                int start = i;
                while (i < n && !terrain.water(center.get(i).x, center.get(i).z)
                        && terrain.surface(center.get(i).x, center.get(i).z) < leftBank - 2) {
                    i++;
                }
                if (i < n && !terrain.water(center.get(i).x, center.get(i).z)) {
                    int rightBank = terrain.surface(center.get(i).x, center.get(i).z);
                    int diff = Math.abs(leftBank - rightBank);
                    int deckY = diff <= 1 ? Math.max(leftBank, rightBank)
                            : diff == 2 ? (leftBank + rightBank) / 2
                            : Math.min(leftBank, rightBank);
                    out[start - 1] = leftBank;
                    if (Math.abs(rightBank - deckY) <= 1) {
                        out[i] = rightBank;
                    }
                    for (int k = start; k < i; k++) {
                        out[k] = deckY;
                    }
                }
            } else {
                i++;
            }
        }
        return even(out, idx -> idx == 0 || idx == n - 1 || pinned.contains(center.get(idx))
                || terrain.water(center.get(idx).x, center.get(idx).z)
                || out[idx] - terrain.surface(center.get(idx).x, center.get(idx).z) >= 3
                || (idx + 1 < n && out[idx + 1] - terrain.surface(center.get(idx + 1).x, center.get(idx + 1).z) >= 3)
                || (idx - 1 >= 0 && out[idx - 1] - terrain.surface(center.get(idx - 1).x, center.get(idx - 1).z) >= 3));
    }

    /** Takes short bumps and dips out of the heights of a road; {@code fixed} ones stay. */
    static int[] even(int[] heights, java.util.function.IntPredicate fixed) {
        int n = heights.length;
        int[] out = heights.clone();
        for (int i = 0; i < n; i++) {
            int reach = 0;
            while (reach < EVEN && !fixed.test(i - reach) && !fixed.test(i + reach)) {
                reach++;
            }
            int[] near = java.util.Arrays.copyOfRange(heights, i - reach, i + reach + 1);
            java.util.Arrays.sort(near);
            out[i] = near[reach];
        }
        for (int i = 1; i < n; i++) {
            out[i] = fixed.test(i) ? out[i] : Math.max(out[i - 1] - 1, Math.min(out[i - 1] + 1, out[i]));
        }
        for (int i = n - 2; i >= 0; i--) {
            out[i] = fixed.test(i) ? out[i] : Math.max(out[i + 1] - 1, Math.min(out[i + 1] + 1, out[i]));
        }
        return out;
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

    private static double roadSeparationPenalty(Point pt, int y, Map<Point, Integer> existingLevel) {
        if (existingLevel == null || existingLevel.isEmpty()) {
            return 0.0;
        }
        Integer same = existingLevel.get(pt);
        if (same != null && Math.abs(y - same) > 1) {
            return Double.POSITIVE_INFINITY;
        }
        for (int[] d : DIRS) {
            Integer adj = existingLevel.get(new Point(pt.x + d[0], pt.z + d[1]));
            if (adj != null && Math.abs(y - adj) >= 2) {
                return 40.0;
            }
        }
        return 0.0;
    }

    private static boolean nearAnyGoalAtHeight(Point p, int y, Collection<Point> goals, ObraTerrain terrain,
                                                 Map<Point, Integer> existingLevel) {
        for (Point g : goals) {
            boolean roadGoal = existingLevel != null && existingLevel.containsKey(g);
            int maxDist = roadGoal ? 1 : 2;
            int maxDy = roadGoal ? 1 : 2;
            if (manhattan(p, g) <= maxDist && (!terrain.inside(g.x, g.z) || Math.abs(y - terrain.surface(g.x, g.z)) <= maxDy)) {
                return true;
            }
        }
        return false;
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
