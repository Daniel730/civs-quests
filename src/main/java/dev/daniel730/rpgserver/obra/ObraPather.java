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
    static final int MAX_BRIDGE_SPAN = 14;
    private static final double BRIDGE_STEP = 12.0; // cost per span block over a valley drop
    private static final double OVERPASS_STEP = 18.0; // fallback skybridge over roofs when no ground route exists
    private static final Set<String> RAIL_OR_PILLAR = Set.of("oak_fence", "stone_brick_wall", "sandstone_wall");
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
        return findPath(terrain, start, goals, maxDistance, false);
    }

    /** Fallback pathfinder allowed to cross over occupied building columns to form an elevated skybridge. */
    static List<Point> findElevatedPath(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance) {
        return findPath(terrain, start, goals, maxDistance, true);
    }

    private static List<Point> findPath(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance,
                                        boolean allowOverpass) {
        if (terrain == null || start == null || goals == null || goals.isEmpty() || !terrain.inside(start.x, start.z)) {
            return List.of();
        }
        record Node(Point pt, int dir, int waterRun, int airRun, int overpassRun, int pathY, double g, double f) {
        }

        Map<Point, Double> bestG = new HashMap<>();
        Map<Point, Point> parent = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Set<Point> closed = new HashSet<>();

        int startY = terrain.surface(start.x, start.z);
        bestG.put(start, 0.0);
        open.add(new Node(start, -1, terrain.water(start.x, start.z) ? 1 : 0, 0, 0, startY, 0.0, heuristic(start, goals)));

        boolean startedOnRoad = nearRoad(terrain, start, 3);
        int expanded = 0;
        int most = maxDistance > DEFAULT_MAX_DISTANCE ? terrain.size * terrain.size : MAX_EXPANDED_NODES;
        Point end = null;
        while (!open.isEmpty() && expanded < most) {
            Node current = open.poll();
            if (!closed.add(current.pt)) {
                continue;
            }
            expanded++;

            int distFromStart = manhattan(current.pt, start);
            boolean landed = !terrain.taken(current.pt.x, current.pt.z);
            if (landed && (nearAnyGoal(current.pt, goals)
                    || (!startedOnRoad && distFromStart >= 6 && terrain.road(current.pt.x, current.pt.z)))) {
                end = current.pt;
                break;
            }

            int curY = current.pathY;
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
                boolean rail = terrain.rail(nx, nz);
                boolean isTaken = !terrain.open(nx, nz) && !rail && !nearEndpoint;
                if (isTaken && !allowOverpass) {
                    continue;
                }
                int nextOverpassRun = isTaken ? current.overpassRun + 1 : 0;
                if (nextOverpassRun > MAX_BRIDGE_SPAN) {
                    continue;
                }
                int nextY = terrain.surface(nx, nz);
                boolean isWater = terrain.water(nx, nz);
                int nextWaterRun = isWater ? current.waterRun + 1 : 0;
                if (nextWaterRun > MAX_WATER_SPAN) {
                    continue;
                }

                int dy = Math.abs(nextY - curY);
                int nextPathY = nextY;
                int nextAirRun = 0;
                double extra = 0.0;

                if (isTaken) {
                    nextPathY = Math.max(curY, nextY + 2);
                    extra += OVERPASS_STEP;
                } else if (!isWater && nextY < curY - 3) {
                    // Span across a mountain ravine/drop with a bridge instead of rejecting it.
                    nextAirRun = current.airRun + 1;
                    if (nextAirRun > MAX_BRIDGE_SPAN) {
                        continue;
                    }
                    nextPathY = curY;
                    extra += BRIDGE_STEP;
                } else if (dy > 3) {
                    continue;
                }

                double step = terrain.road(nx, nz) ? 0.3 : terrain.paved(nx, nz) ? 0.6 : 1.0;
                step += extra;
                if (!isTaken && nextAirRun == 0) {
                    if (dy == 1) {
                        step += 2.5;
                    } else if (dy == 2) {
                        step += 6.0;
                    } else if (dy == 3) {
                        step += 14.0; // the road gets cut into the slope
                    }
                }
                if (rail) {
                    step += OPENS;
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
                    open.add(new Node(next, d, nextWaterRun, nextAirRun, nextOverpassRun, nextPathY, tentativeG,
                            tentativeG + heuristic(next, goals)));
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
            List<Point> path = findPath(terrain, door, targets, maxDistance);
            if (path.isEmpty()) {
                path = findElevatedPath(terrain, door, targets, maxDistance);
                overpass = !path.isEmpty();
            }
            if (path.isEmpty()) {
                unreached.add(door);
                ends.add(door); // its neighbours may still get to it
                continue;
            }
            int hw = gates.contains(door) ? 2 : 1;
            Map<Pos, String> road = new LinkedHashMap<>((overpass
                    ? paveOverpass(path, terrain, doors.get(door), hw)
                    : pave(path, terrain, doors.get(door), hw, level.keySet())).blocks());
            road.keySet().removeIf(p -> level.containsKey(new Point(p.x(), p.z()))); // that one is paved already
            boolean isOverpass = overpass;
            road.forEach((p, state) -> { // the roads after it meet it at its height
                if (!state.equals(ObraGrid.AIR) && !RAIL_OR_PILLAR.contains(state)) {
                    if (!isOverpass || !terrain.taken(p.x(), p.z())) {
                        terrain.setGround(p.x(), p.z(), p.y());
                    }
                    level.put(new Point(p.x(), p.z()), p.y());
                    styles.put(new Point(p.x(), p.z()), doors.get(door));
                }
            });
            all.putAll(road);
            for (Point p : path) {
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
        Map<Point, Integer> level = new LinkedHashMap<>();
        Map<Point, Style> styles = new HashMap<>();
        road.forEach((p, state) -> {
            if (!state.equals(ObraGrid.AIR) && !RAIL_OR_PILLAR.contains(state)) {
                level.put(new Point(p.x(), p.z()), p.y());
                styles.put(new Point(p.x(), p.z()), style);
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
                road.put(new Pos(p.x, y + 1, p.z), road.get(new Pos(p.x, y, p.z)));
                road.put(new Pos(p.x, y, p.z), "dirt");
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
     * and clearing air 3 blocks above so players can walk unobstructed.
     */
    static ObraModel pave(List<Point> center, ObraTerrain terrain, Style style, int halfWidth) {
        return pave(center, terrain, style, halfWidth, Set.of());
    }

    /** {@code pinned}: columns of other roads, which this one crosses at their height. */
    private static ObraModel pave(List<Point> center, ObraTerrain terrain, Style style, int halfWidth,
                                  Set<Point> pinned) {
        if (center == null || center.isEmpty()) {
            return ObraGrid.model(List.of(Map.of()));
        }
        Map<Pos, String> blocks = new LinkedHashMap<>();
        String deck = style == Style.STONE ? "spruce_planks" : style == Style.DESERT ? "smooth_sandstone" : "oak_planks";
        String railBlock = style == Style.STONE ? "stone_brick_wall" : style == Style.DESERT ? "sandstone_wall" : "oak_fence";
        Set<Point> centerSet = new HashSet<>(center);
        Set<Point> bridgeEdgeCandidates = new HashSet<>();
        Set<Point> elevatedEdgeCandidates = new HashSet<>();

        int[] heights = heights(center, terrain, pinned);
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
        nearest.forEach((at, i) -> {
            int x = at.x;
            int z = at.z;
            int y = heights[i];
            int ground = terrain.surface(x, z);
            boolean middle = centerSet.contains(at);
            boolean water = terrain.water(x, z);
            boolean dropBridge = !water && (y - ground >= 3);
            boolean bridge = water || dropBridge;
            if (!terrain.inside(x, z) || terrain.taken(x, z) && !(middle && terrain.rail(x, z))
                    || !middle && ground > y + BANK
                    || !middle && !bridge && ground < y - BANK) {
                return; // the side of a hill stays
            }
            for (int fill = ground + 1; fill < y && !bridge; fill++) {
                blocks.put(new Pos(x, fill, z), "dirt");
            }
            blocks.put(new Pos(x, y, z), bridge ? deck
                    : style == Style.VILLAGE && inner(at, center.get(i), halfWidth) ? "dirt_path" // even to walk on
                    : pickBlock(x, z, style));
            for (int up = y + 1; up <= Math.max(y, ground) + 3; up++) {
                blocks.put(new Pos(x, up, z), ObraGrid.AIR);
            }
            if (bridge && halfWidth > 0 && !middle) {
                bridgeEdgeCandidates.add(at);
                if (dropBridge) {
                    elevatedEdgeCandidates.add(at);
                }
            }
        });
        if (!bridgeEdgeCandidates.isEmpty()) {
            Set<Long> pavedColumns = new HashSet<>();
            for (Pos pos : blocks.keySet()) {
                pavedColumns.add(ObraTerraform.columnKey(pos.x(), pos.z()));
            }
            for (Point bp : bridgeEdgeCandidates) {
                boolean outerEdge = false;
                for (int[] d : DIRS) {
                    if (!pavedColumns.contains(ObraTerraform.columnKey(bp.x + d[0], bp.z + d[1]))) {
                        outerEdge = true;
                        break;
                    }
                }
                if (!outerEdge) {
                    continue;
                }
                int by = heights[nearest.get(bp)];
                boolean elevated = elevatedEdgeCandidates.contains(bp);
                if (elevated || Math.floorMod(bp.x + bp.z, 2) == 0) {
                    blocks.put(new Pos(bp.x, by + 1, bp.z), railBlock);
                }
                if (elevated && Math.floorMod(bp.x + bp.z, 4) == 0 && !terrain.taken(bp.x, bp.z)) {
                    int ground = terrain.surface(bp.x, bp.z);
                    if (by - ground <= 16) {
                        for (int py = ground + 1; py < by; py++) {
                            blocks.put(new Pos(bp.x, py, bp.z), railBlock);
                        }
                    }
                }
            }
        }
        return ObraGrid.model(List.of(blocks));
    }

    /** Builds an elevated skybridge strictly over occupied building roofs (never modifying buildings below). */
    static ObraModel paveOverpass(List<Point> center, ObraTerrain terrain, Style style, int halfWidth) {
        if (center == null || center.isEmpty()) {
            return ObraGrid.model(List.of(Map.of()));
        }
        int n = center.size();
        int[] heights = new int[n];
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

        String deck = style == Style.STONE ? "spruce_planks" : style == Style.DESERT ? "smooth_sandstone" : "oak_planks";
        String railBlock = style == Style.STONE ? "stone_brick_wall" : style == Style.DESERT ? "sandstone_wall" : "oak_fence";
        Set<Point> centerSet = new HashSet<>(center);
        Map<Point, Integer> nearest = new LinkedHashMap<>();
        for (int far = 0; far <= halfWidth; far++) {
            for (int i = 0; i < n; i++) {
                for (int dx = -far; dx <= far; dx++) {
                    for (int dz = -far; dz <= far; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) == far) {
                            nearest.putIfAbsent(new Point(center.get(i).x + dx, center.get(i).z + dz), i);
                        }
                    }
                }
            }
        }
        Map<Pos, String> blocks = new LinkedHashMap<>();
        Set<Point> edges = new HashSet<>();
        nearest.forEach((at, i) -> {
            if (!terrain.inside(at.x, at.z)) {
                return;
            }
            int y = heights[i];
            int ground = terrain.surface(at.x, at.z);
            boolean taken = terrain.taken(at.x, at.z);
            if (taken && y < ground + 2) {
                return; // never touch a building roof
            }
            boolean middle = centerSet.contains(at);
            boolean elevated = taken || y > ground;
            blocks.put(new Pos(at.x, y, at.z), elevated ? deck : pickBlock(at.x, at.z, style));
            for (int up = y + 1; up <= y + 3; up++) {
                blocks.put(new Pos(at.x, up, at.z), ObraGrid.AIR);
            }
            if (elevated && halfWidth > 0 && !middle) {
                edges.add(at);
            }
        });
        if (!edges.isEmpty()) {
            Set<Long> pavedColumns = new HashSet<>();
            for (Pos pos : blocks.keySet()) {
                pavedColumns.add(ObraTerraform.columnKey(pos.x(), pos.z()));
            }
            for (Point ep : edges) {
                boolean outerEdge = false;
                for (int[] d : DIRS) {
                    if (!pavedColumns.contains(ObraTerraform.columnKey(ep.x + d[0], ep.z + d[1]))) {
                        outerEdge = true;
                        break;
                    }
                }
                if (!outerEdge) {
                    continue;
                }
                int ey = heights[nearest.get(ep)];
                blocks.put(new Pos(ep.x, ey + 1, ep.z), railBlock);
                if (!terrain.taken(ep.x, ep.z) && Math.floorMod(ep.x + ep.z, 4) == 0) {
                    int ground = terrain.surface(ep.x, ep.z);
                    if (ey - ground <= 20) {
                        for (int py = ground + 1; py < ey; py++) {
                            blocks.put(new Pos(ep.x, py, ep.z), railBlock);
                        }
                    }
                }
            }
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
