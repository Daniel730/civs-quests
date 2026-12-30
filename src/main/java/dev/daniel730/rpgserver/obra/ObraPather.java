package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.IntStream;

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

    /** Resolved building entrance: free doorstep column, expected ground height under the door, outward unit step, and the door itself or null. */
    record Entrance(Point at, int groundY, int dirX, int dirZ, Pos door) {
        Entrance(Point at, int groundY, int dirX, int dirZ) {
            this(at, groundY, dirX, dirZ, null);
        }

    }

    record Route(List<Point> points, int[] heights, boolean[] bridge) {
        static final Route EMPTY = new Route(List.of(), new int[0], new boolean[0]);

        boolean isEmpty() {
            return points.isEmpty();
        }
    }

    record Result(List<Point> center, ObraModel model) {
    }

    private enum Mode {
        GROUND,
        MOUNTAIN_RAMP,
        OVERPASS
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
    private static final int MAX_RAMP_HEIGHT = 14;
    private static final int MAX_RAMP_RUN = 36;
    private static final int MOUNTAIN_CUT = 6;
    private static final int MAX_CENTER_CUT = 4;
    private static final int MAX_FILL_EMBANKMENT = 4;
    private static final double BRIDGE_STEP = 16.0;
    private static final double BRIDGE_ENTRY = 6.0;
    private static final double OVERPASS_STEP = 18.0;
    /** In place of half a width: two blocks, or one where a wall or a cliff leaves no more. */
    static final int ALLEY = -1;
    private static final Set<String> RAIL_OR_PILLAR = Set.of("oak_fence", "stone_brick_wall", "sandstone_wall");
    private static final Set<String> DECKS = Set.of("oak_planks", "spruce_planks", "stone_bricks", "smooth_sandstone");
    private static final double OPENS = 30;     // a way round a railing is better than a hole in it
    private static final int EVEN = 4;         // bumps and dips shorter than this are levelled
    private static final int SAME_ROAD = 3;    // columns further apart in height are two roads, one over the other
    private static final int SMOOTH = 2;       // bumps and dips up to twice as wide go away where roads meet
    private static final int FAR = 100_000;
    private static final int DOORSTEP = 6;
    private static final int INSIDE = 14;
    /** Edges of the high ground that get tried for the way up: how deep, how far from a door, apart and how many. */
    private static final int STEEP = 3;
    private static final int STROLL = 45;
    private static final int SPREAD = 8;
    private static final int BRINKS = 24;
    private static final int DETOUR = 12;
    /** Places at the foot of stairs that get tried. */
    private static final int FEET = 6;
    /** How far a street may leave the heights of its part of the town when it has to. */
    private static final int ASIDE = 9;
    private static final int STEP = 5;          // this much between two doors, one above the other, parts a town
    private static final int PART = 3;
    private static final double TURN = 6;
    /** Two flights side by side closer than this should be one, and what each step of the second costs. */
    private static final int TWIN = 7;
    private static final double BESIDE = 14;
    private static final double LANDS = 8; // turning in the middle of a flight
    private static final double CRAMPED = 9;
    private static final int CLEAR = 4;
    private static final int MANY = 60;
    /** Longer posts under a deck look like scaffolding. */
    private static final int TALLEST_POST = 10;
    /** Places looked at for a way within one part of the town. */
    private static final int WITHIN_PART = 24_000;

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private ObraPather() {
    }

    static Point entrance(int x, int z, int radius, int turns) {
        int[] front = ObraGrid.STEP[Math.floorMod(turns, 4)];
        return new Point(x + front[0] * (radius + 2), z + front[1] * (radius + 2));
    }

    /**
     * Resolves the real entrance column, doorstep ground height ({@code doorY - 1}), and outward facing direction
     * from a building's placed {@link ObraModel}. Pure and JUnit-safe (no Bukkit API calls).
     */
    static Entrance entranceOf(ObraModel model, int centerX, int centerZ, int fallbackRadius, int turns,
                               int fallbackFloorY, ObraTerrain terrain) {
        int defSide = Math.floorMod(turns, 4);
        int[] defStep = ObraGrid.STEP[defSide];
        if (model == null || model.blocks().isEmpty()) {
            Point pt = new Point(centerX + defStep[0] * (fallbackRadius + 1),
                    centerZ + defStep[1] * (fallbackRadius + 1));
            return new Entrance(pt, fallbackFloorY - 1, defStep[0], defStep[1]);
        }
        Map<Pos, String> blocks = model.blocks();
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        List<Map.Entry<Pos, Integer>> candidates = new ArrayList<>();
        int minDoorY = Integer.MAX_VALUE;
        for (Map.Entry<Pos, String> e : blocks.entrySet()) {
            String raw = e.getValue();
            if (ObraGrid.AIR.equals(raw) || "minecraft:air".equals(raw)) {
                continue;
            }
            Pos p = e.getKey();
            minX = Math.min(minX, p.x());
            maxX = Math.max(maxX, p.x());
            minZ = Math.min(minZ, p.z());
            maxZ = Math.max(maxZ, p.z());
            if (raw.contains("half=upper")) {
                continue;
            }
            String base = ObraGrid.name(raw);
            int kind = base.endsWith("_door") ? 0 : base.endsWith("_fence_gate") ? 1 : -1;
            if (kind >= 0) {
                candidates.add(Map.entry(p, kind));
                minDoorY = Math.min(minDoorY, p.y());
            }
        }
        if (minX == Integer.MAX_VALUE) {
            minX = centerX - fallbackRadius;
            maxX = centerX + fallbackRadius;
            minZ = centerZ - fallbackRadius;
            maxZ = centerZ + fallbackRadius;
        }
        if (!candidates.isEmpty()) {
            int fMinX = minX;
            int fMaxX = maxX;
            int fMinZ = minZ;
            int fMaxZ = maxZ;
            int groundCap = minDoorY + 1;
            List<Map.Entry<Pos, Integer>> groundDoors = candidates.stream()
                    .filter(c -> c.getKey().y() <= groundCap)
                    .toList();
            Map.Entry<Pos, Integer> best = groundDoors.stream()
                    .min(Comparator
                            .<Map.Entry<Pos, Integer>>comparingInt(Map.Entry::getValue)
                            .thenComparingInt(c -> {
                                Pos p = c.getKey();
                                int[] far = {p.z() - fMinZ, fMaxX - p.x(), fMaxZ - p.z(), p.x() - fMinX};
                                return Math.min(Math.min(far[0], far[1]), Math.min(far[2], far[3]));
                            })
                            .thenComparingInt(c -> {
                                int side = closestSide(c.getKey(), fMinX, fMaxX, fMinZ, fMaxZ, defSide);
                                return side == defSide ? 0 : 1;
                            })
                            .thenComparingInt(c -> c.getKey().y()))
                    .orElse(candidates.getFirst());
            Pos door = best.getKey();
            int side = closestSide(door, minX, maxX, minZ, maxZ, defSide);
            int[] step = ObraGrid.STEP[side];
            Point at = new Point(door.x() + step[0], door.z() + step[1]);
            for (int dist = 1; dist <= 3; dist++) {
                int px = door.x() + step[0] * dist;
                int pz = door.z() + step[1] * dist;
                boolean blockedByTerrain = terrain != null && terrain.inside(px, pz) && terrain.taken(px, pz);
                boolean blockedByModel = isSolidInModel(blocks, px, door.y(), pz)
                        || isSolidInModel(blocks, px, door.y() + 1, pz);
                if (!blockedByTerrain && !blockedByModel) {
                    at = new Point(px, pz);
                    break;
                }
            }
            return new Entrance(at, door.y() - 1, step[0], step[1], door);
        }
        int baseX = switch (defSide) {
            case 1 -> maxX + 1;
            case 3 -> minX - 1;
            default -> centerX;
        };
        int baseZ = switch (defSide) {
            case 0 -> minZ - 1;
            case 2 -> maxZ + 1;
            default -> centerZ;
        };
        Point at = new Point(baseX, baseZ);
        for (int dist = 0; dist <= 2; dist++) {
            int px = baseX + defStep[0] * dist;
            int pz = baseZ + defStep[1] * dist;
            if (terrain == null || !terrain.inside(px, pz) || !terrain.taken(px, pz)) {
                at = new Point(px, pz);
                break;
            }
        }
        return new Entrance(at, fallbackFloorY - 1, defStep[0], defStep[1]);
    }

    private static int closestSide(Pos p, int minX, int maxX, int minZ, int maxZ, int defSide) {
        int[] far = {p.z() - minZ, maxX - p.x(), maxZ - p.z(), p.x() - minX};
        int bestSide = defSide;
        int bestDist = far[defSide];
        for (int s = 0; s < 4; s++) {
            if (far[s] < bestDist) {
                bestDist = far[s];
                bestSide = s;
            }
        }
        return bestSide;
    }

    private static boolean isSolidInModel(Map<Pos, String> blocks, int x, int y, int z) {
        String state = blocks.get(new Pos(x, y, z));
        if (state == null || ObraGrid.AIR.equals(state) || "minecraft:air".equals(state)) {
            return false;
        }
        String base = ObraGrid.name(state);
        return !base.endsWith("_door") && !base.endsWith("_fence_gate")
                && !base.endsWith("torch") && !base.endsWith("lantern")
                && !base.endsWith("_carpet") && !base.endsWith("_plate")
                && !base.endsWith("_sign") && !base.equals("water");
    }

    /**
     * Guarantees walkable headroom and level footing right outside a building entrance so nearby terrain,
     * terrace aprons, or hillsides never bury the door. Pure and JUnit-safe.
     */
    static Map<Pos, String> clearDoorstep(ObraTerrain terrain, Entrance e) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        if (terrain == null || e == null || e.at() == null) {
            return blocks;
        }
        int groundY = e.groundY();
        int maxSteps = (e.dirX() != 0 || e.dirZ() != 0) ? 1 : 0;
        for (int step = 0; step <= maxSteps; step++) {
            int px = e.at().x() + e.dirX() * step;
            int pz = e.at().z() + e.dirZ() * step;
            if (!terrain.inside(px, pz) || terrain.taken(px, pz)) {
                continue;
            }
            int surf = terrain.surface(px, pz);
            if (step == 0) {
                if (groundY > surf) {
                    int bottom = Math.max(surf + 1, groundY - 4);
                    for (int y = bottom; y < groundY; y++) {
                        blocks.put(new Pos(px, y, pz), "dirt");
                    }
                }
                blocks.put(new Pos(px, groundY, pz), terrain.water(px, pz) ? "oak_planks" : "dirt_path");
                int clearTop = Math.max(groundY + 3, surf + 2);
                for (int y = groundY + 1; y <= clearTop; y++) {
                    blocks.put(new Pos(px, y, pz), ObraGrid.AIR);
                }
            } else if (surf > groundY + 1) {
                blocks.put(new Pos(px, groundY + 1, pz), "dirt_path");
                int clearTop = Math.max(groundY + 4, surf + 2);
                for (int y = groundY + 2; y <= clearTop; y++) {
                    blocks.put(new Pos(px, y, pz), ObraGrid.AIR);
                }
            }
        }
        return blocks;
    }

    /**
     * Generates a leveled 3x3 stone plaza centered on a village NPC POI at {@code groundY} with clear headroom
     * and two subtle diagonal lantern posts on free outer corners. Pure and JUnit-safe.
     */
    static Map<Pos, String> npcPlaza(ObraTerrain terrain, int cx, int cz, int groundY) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        if (terrain == null) {
            return blocks;
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int x = cx + dx;
                int z = cz + dz;
                boolean center = dx == 0 && dz == 0;
                if (!terrain.inside(x, z) || (!center && terrain.taken(x, z))) {
                    continue;
                }
                int surf = terrain.surface(x, z);
                if (groundY > surf) {
                    int bottom = Math.max(surf + 1, groundY - 4);
                    for (int y = bottom; y < groundY; y++) {
                        blocks.put(new Pos(x, y, z), "stone_bricks");
                    }
                }
                String top = center ? "chiseled_stone_bricks"
                        : (Math.abs(dx) + Math.abs(dz) == 1 ? "polished_andesite" : "stone_bricks");
                blocks.put(new Pos(x, groundY, z), top);
                for (int y = groundY + 1; y <= groundY + 3; y++) {
                    blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                }
            }
        }
        for (int[] off : new int[][]{{-2, -2}, {2, 2}}) {
            int lx = cx + off[0];
            int lz = cz + off[1];
            if (!terrain.inside(lx, lz) || terrain.taken(lx, lz) || terrain.water(lx, lz)) {
                continue;
            }
            int surf = terrain.surface(lx, lz);
            if (groundY > surf) {
                int bottom = Math.max(surf + 1, groundY - 4);
                for (int y = bottom; y < groundY; y++) {
                    blocks.put(new Pos(lx, y, lz), "stone_bricks");
                }
            }
            blocks.put(new Pos(lx, groundY, lz), "stone_bricks");
            blocks.put(new Pos(lx, groundY + 1, lz), "andesite_wall");
            blocks.put(new Pos(lx, groundY + 2, lz), "lantern[hanging=false,waterlogged=false]");
            blocks.put(new Pos(lx, groundY + 3, lz), ObraGrid.AIR);
        }
        return blocks;
    }

    /**
     * Finds a walkable 4-directional path from {@code start} to the nearest goal or existing {@code DIRT_PATH} road.
     */
    static List<Point> findPath(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance) {
        return findRoute(terrain, start, goals, maxDistance, Mode.GROUND, null).points();
    }

    /** Fallback pathfinder allowed to cross over occupied building columns to form an elevated skybridge. */
    static List<Point> findElevatedPath(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance) {
        return findRoute(terrain, start, goals, maxDistance, Mode.OVERPASS, null).points();
    }

    /**
     * Finds a strictly 1:1 walkable route (|Δy| <= 1 at every step, terminating landed at the target height).
     */
    static Route findRoute(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance,
                           boolean allowOverpass) {
        return findRoute(terrain, start, goals, maxDistance, allowOverpass ? Mode.OVERPASS : Mode.GROUND, null);
    }

    static Route findRoute(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance,
                           boolean allowOverpass, Map<Point, Integer> existingLevel) {
        return findRoute(terrain, start, goals, maxDistance, allowOverpass ? Mode.OVERPASS : Mode.GROUND, existingLevel);
    }

    private static Route findRoute(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance,
                                     Mode mode, Map<Point, Integer> existingLevel) {
        return findRoute(terrain, start, goals, maxDistance, mode, existingLevel, null, Map.of());
    }

    private static Route findRoute(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance,
                                     Mode mode, Map<Point, Integer> existingLevel, Integer startHeight,
                                     Map<Point, Integer> goalHeights) {
        return findRoute(terrain, start, goals, maxDistance, mode, existingLevel, startHeight, goalHeights, null);
    }

    /** {@code band}: heights that the route may not leave; null for any. */
    private static Route findRoute(ObraTerrain terrain, Point start, Collection<Point> goals, int maxDistance,
                                     Mode mode, Map<Point, Integer> existingLevel, Integer startHeight,
                                     Map<Point, Integer> goalHeights, Band band) {
        if (terrain == null || start == null || goals == null || goals.isEmpty() || !terrain.inside(start.x, start.z)) {
            return Route.EMPTY;
        }
        boolean allowOverpass = mode == Mode.OVERPASS;
        boolean mountainRamp = mode == Mode.MOUNTAIN_RAMP;
        // On ground network expansion with many targets, any existing road counts so heuristic must not pull past it.
        boolean anyRoad = band != null && !band.climb;
        boolean dropHeuristic = !mountainRamp && existingLevel != null && !existingLevel.isEmpty()
                && (anyRoad || goals.size() > 3);
        Collection<Point> aim = dropHeuristic ? List.of()
                : band != null && goals.size() > MANY
                ? goals.stream().filter(p -> Math.floorMod(p.x + p.z, goals.size() / MANY + 2) == 0).toList() : goals;
        double hWeight = !mountainRamp && existingLevel != null && !existingLevel.isEmpty() ? 0.3 : 1.0;

        Set<Point> ends = new HashSet<>(goals); // looked up for every step

        Map<State, Double> bestG = new HashMap<>();
        Map<State, State> parent = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Set<State> closed = new HashSet<>();

        int startY = startHeight != null ? startHeight : terrain.surface(start.x, start.z);
        boolean elevatedStart = startHeight != null && Math.abs(startY - terrain.surface(start.x, start.z)) > 1;
        State startState = new State(start.x, start.z, startY);
        bestG.put(startState, 0.0);
        open.add(new Node(startState, -1, terrain.water(start.x, start.z) ? 1 : 0, 0, 0, 0.0,
                hWeight * heuristic(start, startY, aim, terrain, existingLevel, goalHeights)));

        boolean startedOnRoad = nearRoad(terrain, start, 3);
        int expanded = 0;
        int most = mountainRamp || maxDistance > DEFAULT_MAX_DISTANCE
                ? Math.min(terrain.size * terrain.size * 6, 64_000)
                : MAX_EXPANDED_NODES * 2;
        if (anyRoad) {
            most = Math.min(most, WITHIN_PART); // if it takes longer, the way leads through the other part anyway
        }
        State end = null;
        while (!open.isEmpty() && expanded < most) {
            Node current = open.poll();
            State cur = current.state;
            if (!closed.add(cur) || band != null && !band.holds(cur.y) && !cur.equals(startState)) {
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
            boolean onExistingRoadGoal = !terrain.taken(cur.x, cur.z)
                    && current.overpassRun == 0
                    && existingLevel != null && existingLevel.containsKey(curPt)
                    && Math.abs(curY - existingLevel.get(curPt)) <= 1
                    && nearAnyGoalAtHeight(curPt, curY, ends, terrain, existingLevel, goalHeights);
            if ((landed || onExistingRoadGoal)
                    && (nearAnyGoalAtHeight(curPt, curY, ends, terrain, existingLevel, goalHeights)
                    || (!startedOnRoad && !(band != null && band.climb) && (distFromStart >= 6 || existingLevel != null)
                            && terrain.road(cur.x, cur.z)))) {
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
                boolean nearEndpoint = manhattan(nextPt, start) <= 1 || nearWithin(nextPt, ends, 1);
                boolean rail = terrain.rail(nx, nz);
                boolean isTaken = !terrain.open(nx, nz) && !rail && !nearEndpoint;
                int nextY = terrain.surface(nx, nz);
                boolean isWater = terrain.water(nx, nz);
                double baseStep = terrain.road(nx, nz) ? 0.3 : terrain.paved(nx, nz) ? 0.6 : 1.0;
                if (rail) {
                    baseStep += OPENS;
                }
                if (current.dir >= 0 && current.dir != d) {
                    boolean reverse = (current.dir ^ 1) == d
                            || (mountainRamp && reversesSoon(cur, d, parent));
                    baseStep += mountainRamp ? (reverse ? TURN * 3 : TURN * 1.5)
                            : band != null && band.climb ? (reverse ? TURN * 3 : TURN) : 0.35;
                    State last = parent.get(cur);
                    if (last != null && last.y != curY || Math.abs(nextY - curY) >= 1) {
                        baseStep += LANDS; // flights turn on a landing
                    }
                }
                if (band != null && band.climb) {
                    baseStep += cramped(terrain, nx, curY, nz);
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
                    if (selfConflict(cur, nx, nz, nextPathY, parent)) {
                        continue;
                    }
                    double sep = roadSeparationPenalty(nextPt, nextPathY, nearEndpoint, existingLevel);
                    if (Double.isInfinite(sep)) {
                        continue;
                    }
                    enqueue(open, bestG, parent, closed, cur, new State(nx, nz, nextPathY), d,
                            0, 0, nextOverpassRun, current.g + baseStep + OVERPASS_STEP + sep, nextPt, aim,
                            terrain, existingLevel, goalHeights, hWeight);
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
                    double sep = roadSeparationPenalty(nextPt, nextPathY, nearEndpoint, existingLevel);
                    if (Double.isInfinite(sep)) {
                        continue;
                    }
                    enqueue(open, bestG, parent, closed, cur, new State(nx, nz, nextPathY), d,
                            nextWaterRun, 0, 0, current.g + baseStep + 8.0 + sep, nextPt, aim,
                            terrain, existingLevel, goalHeights, hWeight);
                } else if (mountainRamp) {
                    for (int dy = -1; dy <= 1; dy++) {
                        int candY = curY + dy;
                        if (!(elevatedStart && cur.equals(startState))
                                && (candY < nextY - 3 || candY > nextY + MAX_RAMP_HEIGHT)) {
                            continue;
                        }
                        if (closed.contains(new State(nx, nz, candY))) {
                            continue; // before the costly checks
                        }
                        if (selfConflict(cur, nx, nz, candY, parent)) {
                            continue;
                        }
                        double sep = roadSeparationPenalty(nextPt, candY, nearEndpoint, existingLevel);
                        if (Double.isInfinite(sep)) {
                            continue;
                        }
                        if (candY <= nextY + 1) {
                            int cut = Math.max(0, nextY - candY);
                            double extra = (dy != 0 ? 2.0 + twin(nextPt, candY, existingLevel)
                                    : besideStair(nextPt, candY, existingLevel))
                                    + (cut == 1 ? 7.0 : cut == 2 ? 18.0 : cut >= 3 ? 36.0 : 0.0)
                                    + corridorPenalty(terrain, nx, nz, candY) + sep;
                            enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                    0, 0, 0, current.g + baseStep + extra, nextPt, aim,
                                    terrain, existingLevel, goalHeights, hWeight);
                        } else {
                            int nextAirRun = current.airRun + 1;
                            if (nextAirRun <= MAX_RAMP_RUN) {
                                boolean towardGround = Math.abs(candY - nextY) < Math.abs(curY - nextY);
                                double shapeCost = towardGround ? 4.5 : (dy == 0 ? 8.5 : 14.0);
                                double extra = shapeCost + (dy != 0 ? twin(nextPt, candY, existingLevel)
                                        : besideStair(nextPt, candY, existingLevel))
                                        + (current.airRun == 0 ? BRIDGE_ENTRY : 0.0) + sep;
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                        0, nextAirRun, 0, current.g + baseStep + extra, nextPt, aim,
                                        terrain, existingLevel, goalHeights, hWeight);
                            }
                        }
                    }
                } else {
                    if (allowOverpass && current.overpassRun > 0) {
                        for (int dy = -1; dy <= 1; dy++) {
                            int candY = curY + dy;
                            if (candY < nextY || candY - nextY > MAX_OVERPASS_HEIGHT) {
                                continue;
                            }
                            if (selfConflict(cur, nx, nz, candY, parent)) {
                                continue;
                            }
                            double sep = roadSeparationPenalty(nextPt, candY, nearEndpoint, existingLevel);
                            if (Double.isInfinite(sep)) {
                                continue;
                            }
                            if (candY <= nextY + 1) {
                                double extra = (candY == nextY ? 0.0 : 7.0) + sep;
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                        0, 0, 0, current.g + baseStep + extra, nextPt, aim,
                                        terrain, existingLevel, goalHeights, hWeight);
                            } else {
                                int nextOverpassRun = current.overpassRun + 1;
                                if (nextOverpassRun <= MAX_OVERPASS_RUN) {
                                    enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                            0, 0, nextOverpassRun, current.g + baseStep + OVERPASS_STEP * 0.75 + sep,
                                            nextPt, aim, terrain, existingLevel, goalHeights, hWeight);
                                }
                            }
                        }
                        continue;
                    }
                    if (elevatedStart && cur.equals(startState)) {
                        for (int dy = -1; dy <= 1; dy++) {
                            int candY = curY + dy;
                            double sep = roadSeparationPenalty(nextPt, candY, nearEndpoint, existingLevel);
                            if (Double.isInfinite(sep)) {
                                continue;
                            }
                            int nextAir = candY > nextY + 1 ? 1 : 0;
                            double extra = (dy != 0 ? 2.5 : 0.0) + sep;
                            enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                    0, nextAir, 0, current.g + baseStep + extra, nextPt, aim,
                                    terrain, existingLevel, goalHeights, hWeight);
                        }
                        continue;
                    }
                    if (current.airRun > 0) {
                        if (Math.abs(nextY - curY) <= 1) {
                            double sep = roadSeparationPenalty(nextPt, nextY, nearEndpoint, existingLevel);
                            if (!Double.isInfinite(sep)) {
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, nextY), d,
                                        0, 0, 0, current.g + baseStep + (nextY == curY ? 0.0 : 2.5) + sep,
                                        nextPt, aim, terrain, existingLevel, goalHeights, hWeight);
                            }
                        } else if (nextY < curY - 1 && current.airRun + 1 <= MAX_BRIDGE_SPAN) {
                            double sep = roadSeparationPenalty(nextPt, curY, nearEndpoint, existingLevel);
                            if (!Double.isInfinite(sep) && !selfConflict(cur, nx, nz, curY, parent)) {
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, curY), d,
                                        0, current.airRun + 1, 0, current.g + baseStep + BRIDGE_STEP + sep,
                                        nextPt, aim, terrain, existingLevel, goalHeights, hWeight);
                            }
                        }
                        continue;
                    }
                    // Normal ground transition: clamp vertical change to 1:1 with bounded cut/fill.
                    int stepY = Math.max(curY - 1, Math.min(curY + 1, nextY));
                    int cutFill = Math.abs(nextY - stepY);
                    if (cutFill <= 3 && (!terrain.road(nx, nz) || cutFill <= 1)) {
                        double sep = roadSeparationPenalty(nextPt, stepY, nearEndpoint, existingLevel);
                        if (!Double.isInfinite(sep) && !selfConflict(cur, nx, nz, stepY, parent)) {
                            double extra = (stepY != curY ? 2.5 + twin(nextPt, stepY, existingLevel) : 0.0)
                                    + (cutFill == 1 ? 7.0 : cutFill == 2 ? 18.0 : cutFill == 3 ? 36.0 : 0.0)
                                    + corridorPenalty(terrain, nx, nz, stepY) + sep;
                            enqueue(open, bestG, parent, closed, cur, new State(nx, nz, stepY), d,
                                    0, 0, 0, current.g + baseStep + extra, nextPt, aim,
                                    terrain, existingLevel, goalHeights, hWeight);
                        }
                    }
                    // Ravine bridge entry when facing a sheer drop >= 3 blocks.
                    if (!allowOverpass && nextY < curY - 2) {
                        double sep = roadSeparationPenalty(nextPt, curY, nearEndpoint, existingLevel);
                        if (!Double.isInfinite(sep) && !selfConflict(cur, nx, nz, curY, parent)) {
                            enqueue(open, bestG, parent, closed, cur, new State(nx, nz, curY), d,
                                    0, 1, 0, current.g + baseStep + BRIDGE_STEP + BRIDGE_ENTRY + sep, nextPt, aim,
                                    terrain, existingLevel, goalHeights, hWeight);
                        }
                    }
                    // Upward overpass ramp entry when skybridges are allowed.
                    if (allowOverpass) {
                        int candY = curY + 1;
                        if (candY >= nextY + 1 && candY - nextY <= MAX_OVERPASS_HEIGHT) {
                            double sep = roadSeparationPenalty(nextPt, candY, nearEndpoint, existingLevel);
                            if (!Double.isInfinite(sep) && !selfConflict(cur, nx, nz, candY, parent)) {
                                enqueue(open, bestG, parent, closed, cur, new State(nx, nz, candY), d,
                                        0, 0, 1, current.g + baseStep + OVERPASS_STEP * 0.75 + sep, nextPt, aim,
                                        terrain, existingLevel, goalHeights, hWeight);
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
                    || (mountainRamp ? s.y - surf >= 2 : s.y - surf >= 3)
                    || (allowOverpass && (terrain.taken(s.x, s.z) || s.y > surf + 1));
        }
        return new Route(points, heights, bridge);
    }

    private static void enqueue(PriorityQueue<Node> open, Map<State, Double> bestG, Map<State, State> parent,
                                Set<State> closed, State from, State next, int dir, int waterRun, int airRun,
                                int overpassRun, double tentativeG, Point nextPt, Collection<Point> goals,
                                ObraTerrain terrain, Map<Point, Integer> existingLevel,
                                Map<Point, Integer> goalHeights, double hWeight) {
        if (closed.contains(next)) {
            return;
        }
        if (tentativeG < bestG.getOrDefault(next, Double.POSITIVE_INFINITY)) {
            bestG.put(next, tentativeG);
            parent.put(next, from);
            open.add(new Node(next, dir, waterRun, airRun, overpassRun, tentativeG,
                    tentativeG + hWeight * heuristic(nextPt, next.y, goals, terrain, existingLevel, goalHeights)));
        }
    }

    private static boolean reversesSoon(State cur, int d, Map<State, State> parent) {
        int oppX = -DIRS[d][0];
        int oppZ = -DIRS[d][1];
        State s = cur;
        for (int i = 0; i < 4; i++) {
            State p = parent.get(s);
            if (p == null) {
                return false;
            }
            if (s.x - p.x == oppX && s.z - p.z == oppZ) {
                return true;
            }
            s = p;
        }
        return false;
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

    private static boolean selfConflict(State cur, int nx, int nz, int candY, Map<State, State> parent) {
        State s = cur;
        for (int steps = 0; steps < 40 && s != null; steps++) {
            if (steps >= 3 && Math.abs(s.x - nx) <= 1 && Math.abs(s.z - nz) <= 1
                    && Math.abs(s.y - candY) >= 2) {
                return true;
            }
            s = parent.get(s);
        }
        return false;
    }

    private static double corridorPenalty(ObraTerrain terrain, int x, int z, int y) {
        boolean blockedE = !terrain.inside(x + 1, z) || terrain.taken(x + 1, z)
                || terrain.surface(x + 1, z) > y + MOUNTAIN_CUT;
        boolean blockedW = !terrain.inside(x - 1, z) || terrain.taken(x - 1, z)
                || terrain.surface(x - 1, z) > y + MOUNTAIN_CUT;
        boolean blockedS = !terrain.inside(x, z + 1) || terrain.taken(x, z + 1)
                || terrain.surface(x, z + 1) > y + MOUNTAIN_CUT;
        boolean blockedN = !terrain.inside(x, z - 1) || terrain.taken(x, z - 1)
                || terrain.surface(x, z - 1) > y + MOUNTAIN_CUT;
        if ((blockedE && blockedW) || (blockedS && blockedN)) {
            return 4.0; // an alley
        }
        if (blockedE || blockedW || blockedS || blockedN) {
            return 2.0;
        }
        return 0.0;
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
        return network(terrain, roots, gates, doors, Map.of(), maxDistance, fresh, unreached);
    }

    /**
     * Same as {@link #network(ObraTerrain, List, List, Map, int, boolean, List)} with explicit doorstep ground heights
     * ({@code doorHeights}) so routes launch at and stay pinned to each building's real door level.
     */
    static ObraModel network(ObraTerrain terrain, List<Point> roots, List<Point> gates, Map<Point, Style> doors,
                             Map<Point, Integer> doorHeights, int maxDistance, boolean fresh, List<Point> unreached) {
        return network(terrain, roots, gates, doors, doorHeights, List.of(), maxDistance, fresh, unreached);
    }

    /** {@code stairs}: made by people, taken in {@code terrain}; one that leads to the high part is the way up. */
    static ObraModel network(ObraTerrain terrain, List<Point> roots, List<Point> gates, Map<Point, Style> doors,
                             Map<Point, Integer> doorHeights, List<ObraStairs.Stairs> stairs, int maxDistance,
                             boolean fresh, List<Point> unreached) {
        if (fresh) {
            terrain.forgetRoads();
        }
        ObraTerrain before = terrain.copy();
        Map<Pos, String> all = new LinkedHashMap<>();
        Map<Point, Integer> level = new LinkedHashMap<>(); // how high the roads are so far
        Map<Point, Style> styles = new HashMap<>();
        Map<Point, Row> rows = new HashMap<>(); // the columns across a road, which rise and fall together
        Set<Point> net = new HashSet<>();
        Map<Point, Integer> pinnedDoors = doorHeights == null ? new HashMap<>() : new HashMap<>(doorHeights);
        Point middle = roots.get(0);
        int centerY = terrain.inside(middle.x, middle.z) ? terrain.surface(middle.x, middle.z) : 64;
        List<Point> ends = new ArrayList<>(roots);
        Integer split = split(doors.keySet().stream().map(p -> pinnedDoors.getOrDefault(p,
                terrain.inside(p.x, p.z) ? terrain.surface(p.x, p.z) : centerY)).toList());
        Map<Point, Integer> doorYs = new HashMap<>();
        doors.keySet().forEach(p -> doorYs.put(p, pinnedDoors.getOrDefault(p,
                terrain.inside(p.x, p.z) ? terrain.surface(p.x, p.z) : centerY)));
        Predicate<Point> up = p -> split != null && doorYs.get(p) > split;
        boolean desertClimb = split != null && doors.entrySet().stream().anyMatch(e -> up.test(e.getKey()))
                && doors.entrySet().stream().filter(e -> up.test(e.getKey()))
                        .allMatch(e -> e.getValue() == Style.DESERT);
        Style climbStyle = desertClimb ? Style.DESERT : Style.STONE;
        boolean climbed = false;
        Set<Point> main = new HashSet<>(); // the wide streets between the gates
        Map<Point, Integer> tried = new HashMap<>(); // no way within its own part of the town
        Deque<Point> queue = new ArrayDeque<>(doors.keySet().stream().sorted(Comparator.comparing((Point p) -> up.test(p)).thenComparing((Point p) -> !gates.contains(p))
                .thenComparingInt(p -> {
                    Integer h = pinnedDoors.get(p);
                    int y = h != null ? h : (terrain.inside(p.x, p.z) ? terrain.surface(p.x, p.z) : centerY);
                    return Math.abs(y - centerY);
                })
                .thenComparingInt(p -> manhattan(p, middle)).thenComparingInt(Point::x).thenComparingInt(Point::z)).toList());
        while (!queue.isEmpty()) {
            Route climb = null;
            boolean foot = false; // it leads to stairs that are there already
            if (!climbed && up.test(queue.peek()) && !net.isEmpty()) {
                climb = toStairs(terrain, stairs.stream().filter(s -> s.over(split)).toList(),
                        main.isEmpty() ? net : main, level, maxDistance);
                foot = climb != null;
            }
            if (foot) {
                climbed = true;
                Point start = climb.points().getFirst();
                ObraStairs.End top = top(terrain, stairs.stream().filter(s -> s.over(split) && s.low().stream()
                        .anyMatch(e -> e.at().equals(start))).findFirst().orElseThrow(), queue.stream().filter(up).toList());
                all.put(new Pos(top.at().x, top.y(), top.at().z), pickBlock(top.at().x, top.at().z, climbStyle));
                level.put(top.at(), top.y());
                styles.put(top.at(), climbStyle);
                pinnedDoors.put(top.at(), top.y());
                net.add(top.at());
                terrain.setRoad(top.at().x, top.at().z, true);
            } else if (!climbed && up.test(queue.peek()) && !net.isEmpty()) {
                climbed = true;
                List<Point> streets = new ArrayList<>(main.isEmpty() ? net : main); // starts where it suits best
                Map<Point, Integer> tops = brinks(terrain, queue.stream().filter(up).map(p ->
                        clear(terrain, p, doorYs.get(p))).toList());
                for (Map.Entry<Point, Integer> top : tops.entrySet()) {
                    Route r = findRoute(terrain, top.getKey(), streets, maxDistance, Mode.MOUNTAIN_RAMP, level,
                            top.getValue(), pinnedDoors, Band.CLIMB);
                    r = slope(r, terrain); // from there on it is a street of the upper part
                    if (!r.isEmpty() && (climb == null || effort(r, terrain) < effort(climb, terrain))) {
                        climb = r;
                    }
                }
            }
            Point door = climb != null ? climb.points().getFirst() : queue.poll();
            int aside = tried.getOrDefault(door, 0) * ASIDE; // first a little beyond its part, then anywhere
            Band band = split == null || climb != null || aside > ASIDE ? null
                    : up.test(door) ? new Band(split + 1 - aside, FAR, false) : new Band(-FAR, split + aside, false);
            Integer wantY = pinnedDoors.get(door);
            int doorY = climb != null ? climb.heights()[0] : wantY != null ? wantY : (terrain.inside(door.x, door.z) ? terrain.surface(door.x, door.z) : centerY);
            List<Point> near = net.stream().filter(p -> manhattan(p, door) <= 4).toList();
            if (climb == null && near.stream().anyMatch(p -> manhattan(p, door) <= 1
                    && Math.abs(level.getOrDefault(p, terrain.surface(p.x, p.z)) - doorY) <= 1)) {
                continue;
            }
            List<Point> above = split == null || climb != null || !up.test(door) ? List.of()
                    : net.stream().filter(p -> level.getOrDefault(p, -FAR) > split).toList();
            List<Point> allEnds = ends.stream().filter(r -> !r.equals(door)).toList();
            List<Point> targets = !near.isEmpty() ? near : !above.isEmpty() ? above : allEnds;
            Route route = climb != null ? climb
                    : findRoute(terrain, door, targets, maxDistance, Mode.GROUND, level, wantY, pinnedDoors, band);
            Point started = door;
            if (route.isEmpty() && !terrain.open(door.x, door.z)) {
                Point start = clear(terrain, door, doorY);
                Integer startY = manhattan(start, door) <= 2 ? wantY : null;
                route = findRoute(terrain, start, targets, maxDistance, Mode.GROUND, level, startY, pinnedDoors, band);
                started = start;
            }
            if (route.isEmpty()) {
                Point start = terrain.open(door.x, door.z) ? door : clear(terrain, door, doorY);
                Integer startY = start.equals(door) || manhattan(start, door) <= 2 ? wantY : null;
                route = findRoute(terrain, start, targets, maxDistance, Mode.MOUNTAIN_RAMP, level, startY, pinnedDoors,
                        band);
                started = start;
            }
            if (route.isEmpty() && band == null && !above.isEmpty() && targets != allEnds) {
                Point start = terrain.open(door.x, door.z) ? door : clear(terrain, door, doorY);
                Integer startY = start.equals(door) || manhattan(start, door) <= 2 ? wantY : null;
                route = findRoute(terrain, start, allEnds, maxDistance, Mode.GROUND, level, startY, pinnedDoors, null);
                if (route.isEmpty()) {
                    route = findRoute(terrain, start, allEnds, maxDistance, Mode.MOUNTAIN_RAMP, level, startY,
                            pinnedDoors, null);
                }
                started = start;
            }
            Point here = started;
            if (climb == null && band != null && route.points().size() > DETOUR + 2 * targets.stream()
                    .mapToInt(p -> manhattan(here, p)).min().orElse(0)) { // over the slope it may be a lot shorter
                Route over = findRoute(terrain, started, targets, maxDistance, Mode.MOUNTAIN_RAMP, level,
                        manhattan(started, door) <= 2 ? wantY : null, pinnedDoors, band);
                if (!over.isEmpty() && effort(over, terrain) < effort(route, terrain)) {
                    route = over;
                }
            }
            if (route.isEmpty() && band != null) {
                tried.merge(door, 1, Integer::sum);
                queue.addLast(door);
                continue;
            }
            if (route.isEmpty()) {
                unreached.add(door);
                ends.add(door); // its neighbours may still get to it
                continue;
            }
            if (!started.equals(door) && manhattan(door, started) <= 3
                    && terrain.inside(door.x, door.z) && !terrain.taken(door.x, door.z)) {
                int surf = terrain.surface(door.x, door.z);
                if (doorY > surf) {
                    int bottom = Math.max(surf + 1, doorY - 4);
                    for (int fy = bottom; fy < doorY; fy++) {
                        all.putIfAbsent(new Pos(door.x, fy, door.z), "dirt");
                    }
                }
                all.putIfAbsent(new Pos(door.x, doorY, door.z), "dirt_path");
                for (int cy = doorY + 1; cy <= Math.max(doorY + 3, surf + 2); cy++) {
                    all.putIfAbsent(new Pos(door.x, cy, door.z), ObraGrid.AIR);
                }
                level.putIfAbsent(door, doorY);
            }
            int hw = gates.contains(door) || climb != null || steepClimb(route) ? 1 : ALLEY;
            Style doorStyle = doors.getOrDefault(door, climbStyle);
            Style style = foot ? Style.VILLAGE
                    : climb != null || band != null && up.test(door)
                            ? (doorStyle == Style.DESERT ? Style.DESERT : climbStyle)
                            : doorStyle;
            Map<Point, Integer> across = new HashMap<>();
            Map<Pos, String> road = new LinkedHashMap<>(paveRoute(route, terrain, style, hw, level, false, across)
                    .blocks());
            List<Row> along = rows(route);
            int[] routeHeights = route.heights();
            road.keySet().removeIf(p -> level.containsKey(new Point(p.x(), p.z()))); // that one is paved already
            Set<Point> railCols = new HashSet<>();
            road.forEach((p, state) -> {
                if (RAIL_OR_PILLAR.contains(ObraGrid.name(state))) {
                    railCols.add(new Point(p.x(), p.z()));
                }
            });
            road.forEach((p, state) -> { // the roads after it meet it at its height (never at a railing curb)
                Point col = new Point(p.x(), p.z());
                if (!state.equals(ObraGrid.AIR) && !RAIL_OR_PILLAR.contains(ObraGrid.name(state))
                        && !railCols.contains(col)) {
                    if (p.y() <= terrain.surface(p.x(), p.z()) + 1) {
                        terrain.setGround(p.x(), p.z(), p.y());
                    }
                    level.put(col, p.y());
                    styles.put(col, style);
                    int idx = across.getOrDefault(col, -1);
                    if (idx >= 0 && p.y() == routeHeights[idx]) {
                        rows.put(col, along.get(idx));
                    }
                }
            });
            all.putAll(road);
            for (int i = 0; i < route.points().size(); i++) {
                Point p = route.points().get(i);
                net.add(p);
                if (gates.contains(door)) {
                    main.add(p);
                }
                if (!route.bridge()[i]) {
                    terrain.setRoad(p.x, p.z, true);
                }
            }
            if (fresh) { // who comes next to the middle of the town meets the road there, not just the place
                ends.replaceAll(e -> roots.contains(e) && !net.contains(e) ? closest(net, e) : e);
            }
        }
        settle(all, level, before, terrain, pinnedDoors, styles, rows);
        level.keySet().stream().filter(p -> !net.contains(p) && ragged(level, p)).toList().forEach(p -> {
            all.keySet().removeIf(at -> at.x() == p.x && at.z() == p.z);
            level.remove(p);
            terrain.setGround(p.x, p.z, before.surface(p.x, p.z));
        });
        steps(all, level, styles, terrain, rows);
        handrails(all, level, styles, terrain, doors.keySet());
        cliffRails(all, level, styles, terrain, doors.keySet());
        return ObraGrid.model(List.of(all));
    }

    /** One place along a road with everything beside it. {@code alongX}: the way the road goes there. */
    private static final class Row {
        final boolean alongX;

        Row(boolean alongX) {
            this.alongX = alongX;
        }
    }

    /** The rows of a road by place; where it turns without climbing they are one, a landing. */
    private static List<Row> rows(Route route) {
        List<Point> points = route.points();
        int[] y = route.heights();
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            Point a = points.get(Math.max(0, i - 1));
            Point b = points.get(Math.min(points.size() - 1, i + 1));
            out.add(new Row(Math.abs(b.x - a.x) >= Math.abs(b.z - a.z)));
        }
        for (int i = 1; i < points.size() - 1; i++) {
            if (corner(points, i) && y[i - 1] == y[i] && y[i] == y[i + 1]) {
                out.set(i, out.get(i - 1));
                out.set(i + 1, out.get(i - 1));
            }
        }
        return out;
    }

    /** The shortest street to the foot of one of the {@code stairs}, starting there; null when none can be reached. */
    private static Route toStairs(ObraTerrain terrain, List<ObraStairs.Stairs> stairs, Set<Point> streets,
                                  Map<Point, Integer> level, int maxDistance) {
        Route best = null;
        for (ObraStairs.Stairs one : stairs) {
            if (top(terrain, one, List.of()) == null) {
                continue;
            }
            int foot = one.low().getFirst().y();
            List<ObraStairs.End> ends = one.low().stream().filter(e -> e.y() <= foot + 1 && free(terrain, e))
                    .sorted(Comparator.comparingInt(e -> streets.stream().mapToInt(p -> manhattan(p, e.at())).min()
                            .orElse(0))).limit(FEET).toList();
            for (ObraStairs.End end : ends) {
                Route r = findRoute(terrain, end.at(), streets, maxDistance, Mode.GROUND, level, end.y(), Map.of());
                if (!r.isEmpty() && (best == null || effort(r, terrain) < effort(best, terrain))) {
                    best = r;
                }
            }
        }
        return best;
    }

    /** Where the {@code stairs} arrive, as close to the {@code doors} up there as they get, or null. */
    private static ObraStairs.End top(ObraTerrain terrain, ObraStairs.Stairs stairs, List<Point> doors) {
        int high = stairs.high().getFirst().y();
        return stairs.high().stream().filter(e -> e.y() >= high - 1 && free(terrain, e))
                .min(Comparator.comparingInt(e -> doors.stream().mapToInt(p -> manhattan(p, e.at())).min().orElse(0)))
                .orElse(null);
    }

    private static boolean free(ObraTerrain terrain, ObraStairs.End end) {
        return terrain.open(end.at().x, end.at().z) && !terrain.water(end.at().x, end.at().z)
                && Math.abs(terrain.surface(end.at().x, end.at().z) - end.y()) <= 1;
    }

    /** Heights that a road keeps to; {@code climb}: the one way up, wide and with few turns. */
    private record Band(int low, int high, boolean climb) {
        static final Band CLIMB = new Band(-FAR, FAR, true);

        boolean holds(int y) {
            return y >= low && y <= high;
        }
    }

    /**
     * Where a town falls into a low and a high part, each with at least {@link #PART} doors: the middle of the widest
     * step between the heights of its doors. Null when it is one.
     */
    static Integer split(List<Integer> heights) {
        List<Integer> sorted = heights.stream().sorted().toList();
        Integer middle = null;
        int widest = STEP - 1;
        for (int i = PART; i <= sorted.size() - PART; i++) {
            int step = sorted.get(i) - sorted.get(i - 1);
            if (step > widest) {
                widest = step;
                middle = sorted.get(i - 1) + step / 2;
            }
        }
        return middle;
    }

    /** The closest point of the roads to a place that they reach, else the place. */
    private static Point closest(Set<Point> net, Point place) {
        return net.stream().filter(p -> manhattan(p, place) <= 5)
                .min(Comparator.comparingInt((Point p) -> manhattan(p, place)).thenComparingInt(Point::x)
                        .thenComparingInt(Point::z)).orElse(place);
    }

    /**
     * Where the way up may arrive: the doors themselves and places by the edge of the ground that one walks on from
     * them, with their heights.
     */
    private static Map<Point, Integer> brinks(ObraTerrain terrain, List<Point> doors) {
        Map<Point, Integer> out = new LinkedHashMap<>();
        Map<Point, Integer> far = new LinkedHashMap<>();
        Deque<Point> queue = new ArrayDeque<>();
        for (Point p : doors) {
            if (terrain.open(p.x, p.z)) {
                out.put(p, terrain.surface(p.x, p.z));
                far.put(p, 0);
                queue.add(p);
            }
        }
        List<Point> edge = new ArrayList<>();
        while (!queue.isEmpty()) {
            Point p = queue.poll();
            boolean brink = false;
            for (int[] d : DIRS) {
                Point n = new Point(p.x + d[0], p.z + d[1]);
                if (!terrain.inside(n.x, n.z) || !terrain.open(n.x, n.z) || terrain.water(n.x, n.z)) {
                    continue;
                }
                int down = terrain.surface(p.x, p.z) - terrain.surface(n.x, n.z);
                brink |= down >= STEEP;
                if (Math.abs(down) <= 1 && far.get(p) < STROLL && far.putIfAbsent(n, far.get(p) + 1) == null) {
                    queue.add(n);
                }
            }
            if (brink) {
                edge.add(p);
            }
        }
        for (Point p : edge) {
            if (out.size() < doors.size() + BRINKS && out.keySet().stream().allMatch(o -> manhattan(o, p) >= SPREAD)) {
                out.put(p, terrain.surface(p.x, p.z));
            }
        }
        return out;
    }

    /** The way without its level part at the top, where it starts. */
    private static Route slope(Route route, ObraTerrain terrain) {
        int from = 0;
        for (int i = 1; i < route.points().size() - 1; i++) {
            Point p = route.points().get(i);
            if (Math.abs(route.heights()[i] - route.heights()[0]) > 1) {
                break;
            }
            if (!route.bridge()[i] && Math.abs(route.heights()[i] - terrain.surface(p.x, p.z)) <= 1) {
                from = i;
            }
        }
        int to = route.points().size();
        return from == 0 ? route : new Route(List.copyOf(route.points().subList(from, to)),
                java.util.Arrays.copyOfRange(route.heights(), from, to),
                java.util.Arrays.copyOfRange(route.bridge(), from, to));
    }

    /** True when the route climbs or descends steeply/continuously enough to require a 3-block width. */
    static boolean steepClimb(Route route) {
        int[] ys = route.heights();
        if (ys.length < 2) {
            return false;
        }
        int minY = ys[0];
        int maxY = ys[0];
        int run = 0;
        int maxRun = 0;
        int lastDir = 0;
        for (int i = 1; i < ys.length; i++) {
            minY = Math.min(minY, ys[i]);
            maxY = Math.max(maxY, ys[i]);
            int dy = Integer.signum(ys[i] - ys[i - 1]);
            if (dy != 0 && dy == lastDir) {
                run++;
            } else if (dy != 0) {
                run = 1;
                lastDir = dy;
            } else {
                run = 0;
                lastDir = 0;
            }
            maxRun = Math.max(maxRun, run);
        }
        return maxY - minY >= 3 || maxRun >= 3;
    }

    /** Long ways, bridges and deep cuts make a bad climb. */
    private static double effort(Route route, ObraTerrain terrain) {
        double sum = 0;
        for (int i = 0; i < route.points().size(); i++) {
            Point p = route.points().get(i);
            sum += 1 + 2.0 * Math.abs(route.heights()[i] - terrain.surface(p.x, p.z));
            if (i > 1) {
                Point a = route.points().get(i - 2);
                sum += a.x != p.x && a.z != p.z ? 2 * TURN : 0;
            }
            sum += cramped(terrain, p.x, route.heights()[i], p.z);
        }
        return sum;
    }

    /** The way up keeps clear of the walls of the buildings, on both sides; what lies below it does not matter. */
    private static double cramped(ObraTerrain terrain, int x, int y, int z) {
        for (int far = 1; far <= CLEAR; far++) {
            for (int along = -far; along <= far; along++) {
                if (wall(terrain, x + far, y, z + along) || wall(terrain, x - far, y, z + along)
                        || wall(terrain, x + along, y, z + far) || wall(terrain, x + along, y, z - far)) {
                    return CRAMPED * (CLEAR + 1 - far) / CLEAR;
                }
            }
        }
        return 0;
    }

    private static boolean wall(ObraTerrain terrain, int x, int y, int z) {
        return !terrain.open(x, z) && (!terrain.inside(x, z) || terrain.surface(x, z) >= y - 1);
    }

    /**
     * Gives all roads together their final heights: neighbours at most one block apart, and no bumps or dips of a few
     * blocks. Each road on its own does that, but where they meet or run side by side they did not agree.
     */
    private static void settle(Map<Pos, String> road, Map<Point, Integer> level, ObraTerrain before,
                               ObraTerrain terrain, Map<Point, Integer> pinnedDoors,
                               Map<Point, Style> styles, Map<Point, Row> rows) {
        Map<Point, Integer> origLevel = new HashMap<>(level);
        Set<Point> fixed = new HashSet<>();
        level.forEach((p, y) -> {
            if (DECKS.contains(ObraGrid.name(road.getOrDefault(new Pos(p.x, y, p.z), ObraGrid.AIR)))
                    || before.taken(p.x, p.z)) {
                fixed.add(p);
            }
        });
        if (pinnedDoors != null) {
            pinnedDoors.forEach((p, py) -> {
                Integer cur = level.get(p);
                if (cur != null && Math.abs(cur - py) <= 2) {
                    level.put(p, py);
                    fixed.add(p);
                }
            });
        }
        Map<Point, Object> rowOf = new HashMap<>();
        Map<Object, Integer> first = new LinkedHashMap<>();
        Map<Object, Integer> pinned = new HashMap<>();
        level.forEach((p, y) -> {
            Object row = rows.get(p);
            row = row == null || fixed.contains(p) && pinned.getOrDefault(row, y) != y ? p : row; // two doors at once
            rowOf.put(p, row);
            first.putIfAbsent(row, y);
            if (fixed.contains(p)) {
                pinned.put(row, y);
            }
        });
        first.putAll(pinned);
        Map<Object, Set<Object>> beside = new HashMap<>();
        first.keySet().forEach(row -> beside.put(row, new LinkedHashSet<>()));
        level.forEach((p, y) -> {
            for (int[] d : DIRS) {
                Point n = new Point(p.x + d[0], p.z + d[1]);
                if (level.containsKey(n) && Math.abs(level.get(n) - y) <= SAME_ROAD && rowOf.get(n) != rowOf.get(p)) {
                    beside.get(rowOf.get(p)).add(rowOf.get(n));
                    beside.get(rowOf.get(n)).add(rowOf.get(p));
                }
            }
        });
        Map<Object, Integer> high = slope(first, beside, 1);
        Map<Object, Integer> low = slope(first, beside, -1);
        Map<Object, Integer> now = new HashMap<>();
        first.keySet().forEach(p -> now.put(p, Math.floorDiv(high.get(p) + low.get(p), 2)));
        for (int sign : new int[]{1, -1, -1, 1}) { // fills dips, then takes bumps away
            for (int i = 0; i < SMOOTH; i++) {
                Map<Object, Integer> was = Map.copyOf(now);
                now.replaceAll((p, y) -> beside.get(p).stream().mapToInt(n -> sign * was.get(n))
                        .reduce(sign * y, Math::max) * sign);
            }
        }
        // Re-project to strictly 1-Lipschitz (|Δy| <= 1) after morphological smoothing, then honor fixed pins.
        Map<Object, Integer> even = slope(now, beside, 1);
        if (!pinned.isEmpty()) {
            Map<Object, Integer> pins = new HashMap<>();
            first.keySet().forEach(row -> pins.put(row, pinned.getOrDefault(row, -FAR)));
            Map<Object, Integer> least = slope(pins, beside, 1);
            pins.replaceAll((row, y) -> pinned.getOrDefault(row, FAR));
            Map<Object, Integer> most = slope(pins, beside, -1);
            even.replaceAll((row, y) -> pinned.getOrDefault(row,
                    Math.max(least.get(row), Math.min(most.get(row), y))));
        }
        Map<Point, Integer> settled = new HashMap<>();
        level.keySet().forEach(p -> settled.put(p, even.get(rowOf.get(p))));
        settled.forEach((p, y) -> {
            int was = origLevel.get(p);
            if (y == was) {
                return;
            }
            String top = road.get(new Pos(p.x, was, p.z));
            int ground = before.surface(p.x, p.z);
            for (int at = Math.min(was, ground) - 1; at <= Math.max(was, ground) + 4; at++) {
                road.remove(new Pos(p.x, at, p.z));
            }
            Style st = styles.getOrDefault(p, Style.VILLAGE);
            if (y - ground > MAX_FILL_EMBANKMENT) { // no pillar of earth out of a ravine
                top = deck(st);
                road.put(new Pos(p.x, y - 1, p.z), support(st));
            } else {
                String fill = fillBlock(st);
                for (int at = ground + 1; at < y; at++) {
                    road.put(new Pos(p.x, at, p.z), fill);
                }
            }
            road.put(new Pos(p.x, y, p.z), top);
            for (int at = y + 1; at <= Math.max(y, ground) + 3; at++) {
                road.put(new Pos(p.x, at, p.z), ObraGrid.AIR);
            }
            level.put(p, y);
            terrain.setGround(p.x, p.z, y);
        });
    }

    /** A column at the rim that ended up as a wall or a hole beside the rest of the road. */
    private static boolean ragged(Map<Point, Integer> level, Point p) {
        int even = 0;
        for (int[] d : DIRS) {
            Integer other = level.get(new Point(p.x + d[0], p.z + d[1]));
            if (other != null && Math.abs(other - level.get(p)) > 1) {
                return true;
            }
            even += other == null ? 0 : 1;
        }
        return even == 0;
    }

    /** The lowest heights not under the given ones ({@code sign} 1), or the highest not over them (-1), one block a step. */
    private static <K> Map<K, Integer> slope(Map<K, Integer> level, Map<K, Set<K>> beside, int sign) {
        Map<K, Integer> out = new HashMap<>(level);
        PriorityQueue<Map.Entry<K, Integer>> open = new PriorityQueue<>(
                Comparator.comparingInt((Map.Entry<K, Integer> e) -> -sign * e.getValue()));
        level.forEach((p, y) -> open.add(Map.entry(p, y)));
        while (!open.isEmpty()) {
            Map.Entry<K, Integer> at = open.poll();
            if (!out.get(at.getKey()).equals(at.getValue())) {
                continue;
            }
            int next = at.getValue() - sign;
            for (K n : beside.get(at.getKey())) {
                if (sign * out.get(n) < sign * next) {
                    out.put(n, next);
                    open.add(Map.entry(n, next));
                }
            }
        }
        return out;
    }

    /** The door itself, or the closest free ground when something stands right in front of it. */
    private static Point clear(ObraTerrain terrain, Point door, int y) {
        Point best = door;
        int least = terrain.open(door.x, door.z) ? 0 : Integer.MAX_VALUE;
        for (int dx = -DOORSTEP; dx <= DOORSTEP; dx++) {
            for (int dz = -DOORSTEP; dz <= DOORSTEP; dz++) {
                int far = Math.abs(dx) + Math.abs(dz);
                if (far < least && terrain.inside(door.x + dx, door.z + dz) && terrain.open(door.x + dx, door.z + dz)
                        && !terrain.water(door.x + dx, door.z + dz)) {
                    least = far;
                    best = new Point(door.x + dx, door.z + dz);
                }
            }
        }
        if (least < Integer.MAX_VALUE) {
            return best;
        }
        // the door is somewhere inside of a big building: the closest place outside where one can stand
        for (int dx = -INSIDE; dx <= INSIDE; dx++) {
            for (int dz = -INSIDE; dz <= INSIDE; dz++) {
                int far = Math.abs(dx) + Math.abs(dz);
                if (far < least && room(terrain, door.x + dx, door.z + dz, y)) {
                    least = far;
                    best = new Point(door.x + dx, door.z + dz);
                }
            }
        }
        return best;
    }

    private static boolean room(ObraTerrain terrain, int x, int z, int y) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!terrain.inside(x + dx, z + dz) || !terrain.open(x + dx, z + dz) || terrain.water(x + dx, z + dz)
                        || Math.abs(terrain.surface(x + dx, z + dz) - y) > 2) {
                    return false;
                }
            }
        }
        return true;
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
        cliffRails(road, level, styles, terrain, Set.of());
        return ObraGrid.model(List.of(road));
    }

    private static final String[] SIDES = {"east", "west", "south", "north"}; // as in DIRS
    private static final Map<Style, String> STEPS = Map.of(Style.VILLAGE, "stone_brick_stairs", Style.STONE,
            "stone_brick_stairs", Style.DESERT, "sandstone_stairs");

    static boolean railing(String state) {
        String name = ObraGrid.name(state);
        return RAIL_OR_PILLAR.contains(name) || ObraWays.Trim.ALL.stream().anyMatch(t -> t.wall().equals(name));
    }

    static boolean step(String state) {
        String name = ObraGrid.name(state);
        return name.equals("spruce_stairs") // older roads
                || ObraWays.Trim.ALL.stream().anyMatch(t -> t.stairs().equals(name));
    }

    static boolean step(org.bukkit.Material m) {
        return step(m.name().toLowerCase(Locale.ROOT));
    }

    /** Steps, or what may stand beside them. */
    static boolean flight(org.bukkit.Material m) {
        String name = m.name().toLowerCase(Locale.ROOT);
        return step(name) || m == org.bukkit.Material.SANDSTONE
                || ObraWays.Trim.ALL.stream().anyMatch(t -> t.block().equals(name) || t.wall().equals(name));
    }

    static void steps(Map<Pos, String> road, Map<Point, Integer> level, Map<Point, Style> styles,
                      ObraTerrain terrain) {
        steps(road, level, styles, terrain, Map.of());
    }

    /** Fills 1-block holes and places straight stairs ONLY on sustained steep climbs (never isolated bumps or corners). */
    private static void steps(Map<Pos, String> road, Map<Point, Integer> level, Map<Point, Style> styles,
                              ObraTerrain terrain, Map<Point, Row> rows) {
        for (Point p : List.copyOf(level.keySet())) {
            int y = level.get(p);
            boolean across = higher(level, terrain, p, 0, y) && higher(level, terrain, p, 1, y);
            boolean along = higher(level, terrain, p, 2, y) && higher(level, terrain, p, 3, y);
            int higherCount = 0;
            boolean hasLower = false;
            for (int d = 0; d < 4; d++) {
                if (higher(level, terrain, p, d, y)) {
                    higherCount++;
                }
                if (lower(level, terrain, p, d, y)) {
                    hasLower = true;
                }
            }
            if (((across || along) && !hasLower || higherCount >= 3)
                    && ObraGrid.AIR.equals(road.get(new Pos(p.x, y + 1, p.z)))) {
                String under = road.get(new Pos(p.x, y, p.z));
                road.put(new Pos(p.x, y + 1, p.z), under);
                road.put(new Pos(p.x, y, p.z), under != null && DECKS.contains(ObraGrid.name(under))
                        ? under : fillBlock(styles.getOrDefault(p, Style.VILLAGE)));
                road.put(new Pos(p.x, y + 4, p.z), ObraGrid.AIR);
                level.put(p, y + 1);
                terrain.setGround(p.x, p.z, y + 1);
            }
        }
        level.forEach((p, y) -> {
            List<Integer> sustained = new ArrayList<>();
            for (int d = 0; d < 4; d++) {
                if (higher(level, terrain, p, d, y)) {
                    Point next = new Point(p.x + DIRS[d][0], p.z + DIRS[d][1]);
                    if (higher(level, terrain, next, d, y + 1) || lower(level, terrain, p, d ^ 1, y)) {
                        sustained.add(d);
                    }
                }
            }
            Row row = rows.get(p);
            if (sustained.size() > 1 && row != null) { // beside another road: the steps follow their own
                sustained.removeIf(d -> d < 2 != row.alongX);
            }
            if (sustained.size() != 1) {
                return; // skip isolated 1-block bumps and ambiguous corners
            }
            int d = sustained.get(0);
            Point next = new Point(p.x + DIRS[d][0], p.z + DIRS[d][1]);
            if (!level.containsKey(next) && !terrain.road(next.x, next.z)) {
                return;
            }
            String nextHead = road.get(new Pos(next.x, y + 2, next.z));
            if (nextHead != null && !ObraGrid.AIR.equals(nextHead)) {
                return;
            }
            // Keep corners flat when a perpendicular road neighbor sits at a different height.
            for (int perp = d < 2 ? 2 : 0, end = perp + 2; perp < end; perp++) {
                Integer perpY = level.get(new Point(p.x + DIRS[perp][0], p.z + DIRS[perp][1]));
                if (perpY != null && Math.abs(perpY - y) >= 1) {
                    return;
                }
            }
            Pos at = new Pos(p.x, y + 1, p.z);
            if (!ObraGrid.AIR.equals(road.get(at))) {
                return;
            }
            String above2 = road.get(new Pos(p.x, y + 2, p.z));
            String above3 = road.get(new Pos(p.x, y + 3, p.z));
            if ((above2 != null && !ObraGrid.AIR.equals(above2))
                    || (above3 != null && !ObraGrid.AIR.equals(above3))) {
                return;
            }
            road.put(at, STEPS.get(styles.getOrDefault(p, Style.VILLAGE))
                    + "[facing=" + SIDES[d] + ",half=bottom,shape=straight,waterlogged=false]");
            road.put(new Pos(p.x, y + 4, p.z), ObraGrid.AIR);
            String under = road.get(new Pos(p.x, y, p.z));
            if ("dirt_path".equals(under)) {
                road.put(new Pos(p.x, y, p.z), "coarse_dirt"); // it would turn into dirt under them
            } else if (under != null && under.endsWith("_planks")) {
                road.put(new Pos(p.x, y, p.z), "stone_bricks"); // no wooden props under stone steps
            }
        });
    }

    private static final int FLIGHT = 4;    // steps in a row that make a flight, which gets handrails
    private static final int STRINGER = 3;  // a side that hangs higher than this is not filled down to the ground

    /** Stringers and handrails along the open sides of long flights, as people here build them. */
    static void handrails(Map<Pos, String> road, Map<Point, Integer> level, ObraTerrain terrain, Set<Point> doors) {
        handrails(road, level, Map.of(), terrain, doors);
    }

    /** Stringers and handrails along the open sides of long flights, respecting each flight's {@link Style}. */
    static void handrails(Map<Pos, String> road, Map<Point, Integer> level, Map<Point, Style> styles,
                          ObraTerrain terrain, Set<Point> doors) {
        Map<Pos, String> rails = new LinkedHashMap<>();
        Set<Point> done = new HashSet<>();
        for (Point first : level.keySet()) {
            Integer d = climbs(road, level, first);
            if (d == null || Objects.equals(climbs(road, level, behind(first, d)), d)
                    && level.get(behind(first, d)) == level.get(first) - 1) {
                continue; // not a step, or not the lowest one
            }
            List<Point> flight = new ArrayList<>();
            for (Point p = first; Objects.equals(climbs(road, level, p), d)
                    && level.get(p) == level.get(first) + flight.size(); p = behind(p, d ^ 1)) {
                flight.add(p);
            }
            if (flight.size() < FLIGHT) {
                continue;
            }
            Style st = styles.getOrDefault(first,
                    "sandstone_stairs".equals(name(road, new Pos(first.x, level.get(first) + 1, first.z)))
                            ? Style.DESERT : Style.STONE);
            String stringer = st == Style.DESERT ? "sandstone" : "stone_bricks";
            String railBlock = st == Style.DESERT ? "sandstone_wall" : "stone_brick_wall";
            for (int side = d < 2 ? 2 : 0, last = side + 2; side < last; side++) {
                List<Point> beside = new ArrayList<>();
                for (Point p : flight) {
                    beside.add(behind(p, side));
                }
                long open = IntStream.range(0, flight.size()).filter(i -> clear(beside.get(i), level, terrain)
                        && terrain.surface(beside.get(i).x, beside.get(i).z) < level.get(flight.get(i)) - 1).count();
                for (int i = 0; open * 2 >= flight.size() && i < flight.size(); i++) {
                    Point at = beside.get(i);
                    int y = level.get(flight.get(i));
                    int ground = terrain.surface(at.x, at.z);
                    if (clear(at, level, terrain) && ground <= y && !crossed(at, flight, level, doors) && done.add(at)) {
                        for (int fill = y - ground > STRINGER ? y : ground + 1; fill <= y + 1; fill++) {
                            rails.put(new Pos(at.x, fill, at.z), stringer);
                        }
                        rails.put(new Pos(at.x, y + 1, at.z), stringer);
                        rails.put(new Pos(at.x, y + 2, at.z), railBlock);
                    }
                }
            }
        }
        road.putAll(rails);
    }

    /** Cohesive cliff handrails along any exposed walkable road edge with a drop of >= 3 blocks. */
    static void cliffRails(Map<Pos, String> road, Map<Point, Integer> level, Map<Point, Style> styles,
                           ObraTerrain terrain, Set<Point> doors) {
        Set<Point> existingRails = new HashSet<>();
        road.forEach((pos, state) -> {
            if (railing(state)) {
                existingRails.add(new Point(pos.x(), pos.z()));
            }
        });
        Map<Pos, String> rails = new LinkedHashMap<>();
        Set<Point> done = new HashSet<>();
        level.forEach((p, y) -> {
            if (doors.contains(p)) {
                return;
            }
            boolean isStep = step(road.getOrDefault(new Pos(p.x, y + 1, p.z), ""));
            Style st = styles.getOrDefault(p, Style.VILLAGE);
            String curbMat = isStep ? (st == Style.DESERT ? "sandstone" : "stone_bricks") : deck(st);
            String railMat = isStep ? (st == Style.DESERT ? "sandstone_wall" : "stone_brick_wall") : rail(st);
            int topY = isStep ? y + 1 : y;
            for (int[] d : DIRS) {
                Point nb = new Point(p.x + d[0], p.z + d[1]);
                if (!clear(nb, level, terrain) || existingRails.contains(nb) || done.contains(nb)
                        || doors.contains(nb)) {
                    continue;
                }
                int ground = terrain.surface(nb.x, nb.z);
                if (y - ground < 3) {
                    continue;
                }
                int walkableAdj = 0;
                boolean nearDoor = false;
                for (int[] d2 : DIRS) {
                    Point n2 = new Point(nb.x + d2[0], nb.z + d2[1]);
                    if (level.containsKey(n2)) {
                        walkableAdj++;
                    }
                    if (doors.contains(n2)) {
                        nearDoor = true;
                    }
                }
                if (nearDoor || walkableAdj > 1) {
                    continue;
                }
                done.add(nb);
                if (isStep) {
                    rails.put(new Pos(nb.x, y, nb.z), curbMat);
                }
                int nbGround = terrain.surface(nb.x, nb.z);
                int bottom = Math.max(nbGround + 1, topY - STRINGER);
                for (int sy = bottom; sy < topY; sy++) {
                    rails.put(new Pos(nb.x, sy, nb.z), curbMat);
                }
                rails.put(new Pos(nb.x, topY, nb.z), curbMat);
                rails.put(new Pos(nb.x, topY + 1, nb.z), railMat);
                rails.put(new Pos(nb.x, topY + 2, nb.z), ObraGrid.AIR);
                rails.put(new Pos(nb.x, topY + 3, nb.z), ObraGrid.AIR);
            }
        });
        road.putAll(rails);
    }

    /** Keys in {@code road} of what {@link #handrails} put beside the steps. */
    static void rails(Map<Pos, String> road, Consumer<Pos> out) {
        road.forEach((p, state) -> {
            if (!step(state)) {
                return;
            }
            for (int[] d : DIRS) {
                Pos top = new Pos(p.x() + d[0], p.y() + 1, p.z() + d[1]);
                String railName = name(road, top);
                String underName = name(road, new Pos(top.x(), p.y(), top.z()));
                if (railName != null && ("sandstone_wall".equals(railName) && "sandstone".equals(underName)
                        || ObraWays.Trim.ALL.stream().anyMatch(t -> t.wall().equals(railName)
                        && t.block().equals(underName)))) {
                    out.accept(top);
                    for (int y = p.y(); underName.equals(name(road, new Pos(top.x(), y, top.z()))); y--) {
                        out.accept(new Pos(top.x(), y, top.z()));
                    }
                }
            }
        });
    }

    private static String name(Map<Pos, String> road, Pos p) {
        String state = road.get(p);
        return state == null ? null : ObraGrid.name(state);
    }

    /** The way (index in {@link #DIRS}) that the step at {@code p} climbs; null when there is none. */
    private static Integer climbs(Map<Pos, String> road, Map<Point, Integer> level, Point p) {
        Integer y = level.get(p);
        String state = y == null ? null : road.get(new Pos(p.x, y + 1, p.z));
        if (state == null || !step(state)) {
            return null;
        }
        for (int d = 0; d < 4; d++) {
            if (state.contains("facing=" + SIDES[d])) {
                return d;
            }
        }
        return null;
    }

    private static Point behind(Point p, int d) {
        return new Point(p.x - DIRS[d][0], p.z - DIRS[d][1]);
    }

    private static boolean clear(Point p, Map<Point, Integer> level, ObraTerrain terrain) {
        return !level.containsKey(p) && terrain.inside(p.x, p.z) && !terrain.taken(p.x, p.z)
                && !terrain.road(p.x, p.z) && !terrain.water(p.x, p.z);
    }

    /** Another street or a door is right there, so a rail would be in the way. */
    private static boolean crossed(Point at, List<Point> flight, Map<Point, Integer> level, Set<Point> doors) {
        for (int[] d : DIRS) {
            Point n = new Point(at.x + d[0], at.z + d[1]);
            if (doors.contains(n) || level.containsKey(n) && !flight.contains(n)) {
                return true;
            }
        }
        return doors.contains(at);
    }

    private static boolean higher(Map<Point, Integer> level, ObraTerrain terrain, Point p, int d, int y) {
        Point n = new Point(p.x + DIRS[d][0], p.z + DIRS[d][1]);
        Integer other = level.get(n);
        return other != null ? other == y + 1 : terrain.road(n.x, n.z) && terrain.surface(n.x, n.z) == y + 1;
    }

    private static boolean lower(Map<Point, Integer> level, ObraTerrain terrain, Point p, int d, int y) {
        Point n = new Point(p.x + DIRS[d][0], p.z + DIRS[d][1]);
        Integer other = level.get(n);
        return other != null ? other == y - 1 : terrain.road(n.x, n.z) && terrain.surface(n.x, n.z) == y - 1;
    }

    /**
     * Paves a path of width {@code 2 * halfWidth + 1}, or an {@link #ALLEY}, along {@code center}, placing plank bridges over water
     * and exterior railings/pillars on elevated spans so the full walkable deck remains unobstructed.
     */
    static ObraModel pave(List<Point> center, ObraTerrain terrain, Style style, int halfWidth) {
        if (center == null || center.isEmpty()) {
            return ObraGrid.model(List.of(Map.of()));
        }
        int[] heights = heights(center, terrain, Set.of());
        boolean[] isBridge = computeCenterlineBridges(center, heights, terrain);
        return paveInternal(center, heights, isBridge, terrain, style, halfWidth, null, false, new HashMap<>());
    }

    /** Paves a pre-computed {@link Route} preserving its exact 1:1 heights and bridge classification. */
    static ObraModel paveRoute(Route route, ObraTerrain terrain, Style style, int halfWidth,
                               Map<Point, Integer> existingLevel, boolean overpassMode) {
        if (route == null || route.isEmpty()) {
            return ObraGrid.model(List.of(Map.of()));
        }
        return paveRoute(route, terrain, style, halfWidth, existingLevel, overpassMode, new HashMap<>());
    }

    /** {@code rows} gets the place along the route that each column lies beside. */
    private static ObraModel paveRoute(Route route, ObraTerrain terrain, Style style, int halfWidth,
                                       Map<Point, Integer> existingLevel, boolean overpassMode,
                                       Map<Point, Integer> rows) {
        return paveInternal(route.points(), route.heights(), route.bridge(), terrain, style, halfWidth,
                existingLevel, overpassMode, rows);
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
        return paveInternal(center, heights, isBridge, terrain, style, halfWidth, null, true, new HashMap<>());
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

    private static String deck(Style style) {
        return style == Style.STONE ? "stone_bricks" : style == Style.DESERT ? "smooth_sandstone" : "oak_planks";
    }

    private static String rail(Style style) {
        return style == Style.STONE ? "stone_brick_wall" : style == Style.DESERT ? "sandstone_wall" : "oak_fence";
    }

    private static String support(Style style) {
        return style == Style.DESERT ? "sandstone" : style == Style.STONE ? "stone_bricks" : "cobblestone";
    }

    private static String fillBlock(Style style) {
        return style == Style.DESERT ? "sandstone" : style == Style.STONE ? "stone_bricks" : "dirt";
    }

    private static ObraModel paveInternal(List<Point> center, int[] heights, boolean[] isBridge,
                                          ObraTerrain terrain, Style style, int halfWidth,
                                          Map<Point, Integer> existingLevel, boolean overpassMode,
                                          Map<Point, Integer> rows) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        String deck = deck(style);
        String railBlock = rail(style);
        Set<Point> centerSet = new HashSet<>(center);

        Map<Point, Integer> nearest = new LinkedHashMap<>();
        if (halfWidth == ALLEY) { // two blocks, where there is room for the second; orthogonal before diagonal
            for (int i = 0; i < center.size(); i++) {
                nearest.put(center.get(i), i);
            }
            for (int i = 0; i < center.size(); i++) { // straight beside first, or the second row lags one step behind
                Point c = center.get(i);
                nearest.putIfAbsent(second(c, center, i, terrain), i);
            }
            for (int i = 0; i < center.size(); i++) {
                Point c = center.get(i);
                for (Point p : List.of(new Point(c.x + 1, c.z), new Point(c.x, c.z + 1),
                        new Point(c.x + 1, c.z + 1))) {
                    if (corner(center, i)) {
                        nearest.putIfAbsent(p, i);
                    }
                }
            }
        }
        if (halfWidth >= 0) { // orthogonal neighbors align across the whole centerline before diagonals fill corners
            List<int[]> offsets = new ArrayList<>();
            for (int dx = -halfWidth; dx <= halfWidth; dx++) {
                for (int dz = -halfWidth; dz <= halfWidth; dz++) {
                    offsets.add(new int[]{dx, dz, dx * dx + dz * dz});
                }
            }
            offsets.sort(Comparator.comparingInt(o -> o[2]));
            for (int start = 0; start < offsets.size(); ) {
                int distSq = offsets.get(start)[2];
                int end = start;
                while (end < offsets.size() && offsets.get(end)[2] == distSq) {
                    end++;
                }
                for (int i = 0; i < center.size(); i++) {
                    Point c = center.get(i);
                    for (int k = start; k < end; k++) {
                        int[] off = offsets.get(k);
                        nearest.putIfAbsent(new Point(c.x + off[0], c.z + off[1]), i);
                    }
                }
                start = end;
            }
        }

        Set<Point> pavedColumns = new HashSet<>();
        Set<Point> groundRoadCols = new HashSet<>();
        Map<Point, Integer> bridgeCols = new LinkedHashMap<>();

        nearest.forEach((at, i) -> placeRoadTile(at, heights[i], isBridge[i], centerSet.contains(at),
                center.get(i), halfWidth, terrain, style, deck, existingLevel, overpassMode, blocks,
                pavedColumns, groundRoadCols, bridgeCols));
        rows.putAll(nearest);

        // Expand to the opposite side when one shoulder is blocked by a building or sheer cliff, keeping >= 3 blocks wide.
        if (halfWidth >= 1 && !overpassMode) {
            int n = center.size();
            for (int i = 0; i < n; i++) {
                Point c = center.get(i);
                Point prev = center.get(Math.max(0, i - 1));
                Point next = center.get(Math.min(n - 1, i + 1));
                int px = Math.abs(next.x - prev.x) >= Math.abs(next.z - prev.z) ? 0 : 1;
                int pz = px == 0 ? 1 : 0;
                Point posSide = new Point(c.x + px, c.z + pz);
                Point negSide = new Point(c.x - px, c.z - pz);
                if (!pavedColumns.contains(posSide)) {
                    Point exp = new Point(c.x - 2 * px, c.z - 2 * pz);
                    if (!pavedColumns.contains(exp) && (existingLevel == null || !existingLevel.containsKey(exp))) {
                        placeRoadTile(exp, heights[i], isBridge[i], false, c, halfWidth, terrain, style, deck,
                                existingLevel, false, blocks, pavedColumns, groundRoadCols, bridgeCols);
                        rows.put(exp, i);
                    }
                }
                if (!pavedColumns.contains(negSide)) {
                    Point exp = new Point(c.x + 2 * px, c.z + 2 * pz);
                    if (!pavedColumns.contains(exp) && (existingLevel == null || !existingLevel.containsKey(exp))) {
                        placeRoadTile(exp, heights[i], isBridge[i], false, c, halfWidth, terrain, style, deck,
                                existingLevel, false, blocks, pavedColumns, groundRoadCols, bridgeCols);
                        rows.put(exp, i);
                    }
                }
            }
        }

        // Exterior railings & pillars placed OUTSIDE the walkable deck so bridges keep their full width.
        if (halfWidth != 0 && !bridgeCols.isEmpty()) {
            Map<Point, Integer> curbs = new LinkedHashMap<>();
            bridgeCols.forEach((bp, by) -> {
                if (sloping(bp, by, bridgeCols)) {
                    return; // steps get their own handrails
                }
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
                    int walkableAdj = 0;
                    for (int[] d2 : DIRS) {
                        Point n2 = new Point(nb.x + d2[0], nb.z + d2[1]);
                        if (pavedColumns.contains(n2) || (existingLevel != null && existingLevel.containsKey(n2))) {
                            walkableAdj++;
                        }
                        if (groundRoadCols.contains(n2)
                                || (existingLevel != null && existingLevel.containsKey(n2))) {
                            nearEntrance = true;
                        }
                    }
                    if (!nearEntrance && walkableAdj <= 1) {
                        curbs.putIfAbsent(nb, by);
                    }
                }
            });
            curbs.forEach((nb, by) -> {
                boolean nbWater = terrain.water(nb.x, nb.z);
                blocks.put(new Pos(nb.x, by, nb.z), deck);
                blocks.put(new Pos(nb.x, by + 1, nb.z), railBlock);
                blocks.put(new Pos(nb.x, by + 2, nb.z), ObraGrid.AIR);
                blocks.put(new Pos(nb.x, by + 3, nb.z), ObraGrid.AIR);
                if (Math.floorMod(nb.x + nb.z, 4) == 0 && !adjacentTaken(nb, terrain)) {
                    int bottom = nbWater ? terrain.floor(nb.x, nb.z) : terrain.surface(nb.x, nb.z);
                    int waterTop = nbWater ? terrain.surface(nb.x, nb.z) : Integer.MIN_VALUE;
                    if (by - bottom >= 2 && by - bottom <= TALLEST_POST) {
                        for (int py = bottom + 1; py < by; py++) {
                            blocks.put(new Pos(nb.x, py, nb.z),
                                    nbWater && py <= waterTop ? railBlock + "[waterlogged=true]" : railBlock);
                        }
                    }
                }
            });
        }
        return ObraGrid.model(List.of(blocks));
    }

    private static boolean adjacentTaken(Point p, ObraTerrain terrain) {
        for (int[] d : DIRS) {
            if (terrain.taken(p.x + d[0], p.z + d[1])) {
                return true;
            }
        }
        return false;
    }

    private static boolean sloping(Point p, int y, Map<Point, Integer> columns) {
        for (int[] d : DIRS) {
            if (columns.getOrDefault(new Point(p.x + d[0], p.z + d[1]), y) != y) {
                return true;
            }
        }
        return false;
    }

    /** The other half of an alley at one place of its middle: the same side all along, unless there is no room. */
    private static Point second(Point c, List<Point> center, int i, ObraTerrain terrain) {
        Point from = center.get(Math.max(0, i - 1));
        Point to = center.get(Math.min(center.size() - 1, i + 1));
        boolean alongX = Math.abs(to.x - from.x) >= Math.abs(to.z - from.z);
        Point one = alongX ? new Point(c.x, c.z + 1) : new Point(c.x + 1, c.z);
        Point other = alongX ? new Point(c.x, c.z - 1) : new Point(c.x - 1, c.z);
        return roomy(one, c, terrain) || !roomy(other, c, terrain) ? one : other;
    }

    private static boolean roomy(Point p, Point c, ObraTerrain terrain) {
        return terrain.inside(p.x, p.z) && !terrain.taken(p.x, p.z)
                && terrain.surface(p.x, p.z) <= terrain.surface(c.x, c.z) + MOUNTAIN_CUT;
    }

    private static boolean corner(List<Point> center, int i) {
        if (i == 0 || i == center.size() - 1) {
            return false;
        }
        Point a = center.get(i - 1);
        Point b = center.get(i + 1);
        return a.x != b.x && a.z != b.z;
    }

    private static void placeRoadTile(Point at, int y, boolean bridge, boolean middle, Point centerPt,
                                      int halfWidth, ObraTerrain terrain, Style style, String deck,
                                      Map<Point, Integer> existingLevel, boolean overpassMode,
                                      Map<Pos, String> blocks, Set<Point> pavedColumns,
                                      Set<Point> groundRoadCols, Map<Point, Integer> bridgeCols) {
        int x = at.x;
        int z = at.z;
        if (!terrain.inside(x, z)) {
            return;
        }
        int ground = terrain.surface(x, z);
        boolean taken = terrain.taken(x, z);

        if (overpassMode) {
            if (taken && y < ground + 2) {
                return; // never touch a building roof
            }
        } else {
            if (taken && !(middle && terrain.rail(x, z))) {
                return;
            }
            if (!bridge && !middle && ground > y + MOUNTAIN_CUT) {
                return; // don't carve sheer cliffs taller than MOUNTAIN_CUT
            }
            if (!bridge && ground > y + MAX_CENTER_CUT) {
                y = ground - MAX_CENTER_CUT; // avoid carving deep dark pits into hillsides
            }
        }
        if (!middle && existingLevel != null) {
            int minAdj = Integer.MAX_VALUE;
            int maxAdj = Integer.MIN_VALUE;
            for (int[] d : DIRS) {
                Integer adjY = existingLevel.get(new Point(x + d[0], z + d[1]));
                if (adjY != null) {
                    minAdj = Math.min(minAdj, adjY);
                    maxAdj = Math.max(maxAdj, adjY);
                }
            }
            if (minAdj != Integer.MAX_VALUE) {
                if (minAdj < y - 2 || maxAdj > y + 2) {
                    return; // sheer wall against an existing road
                }
                if (maxAdj == y + 2 || minAdj == y - 2) {
                    int candY = maxAdj == y + 2 && minAdj == y - 2 ? y : maxAdj == y + 2 ? y + 1 : y - 1;
                    if (maxAdj - candY <= 1 && candY - minAdj <= 1 && Math.abs(candY - y) <= 1
                            && (bridge || ground <= candY + MOUNTAIN_CUT)
                            && (!terrain.water(x, z) || candY >= ground)
                            && !(overpassMode && taken && candY < ground + 2)) {
                        y = candY;
                    } else {
                        return;
                    }
                }
            }
        }

        boolean elevated = bridge || terrain.water(x, z)
                || (overpassMode && (taken || y > ground))
                || (!overpassMode && !taken && y - ground > MAX_FILL_EMBANKMENT);
        String support = support(style);
        if (!overpassMode && !taken && !terrain.water(x, z) && ground < y) {
            if (y - ground <= MAX_FILL_EMBANKMENT) {
                String fill = fillBlock(style);
                for (int fillY = ground + 1; fillY < y; fillY++) {
                    boolean solidBase = y - ground >= 2 && fillY < y - 1;
                    blocks.put(new Pos(x, fillY, z), solidBase ? support : fill);
                }
            } else {
                // Structural beam directly under elevated deck so bridges never look paper-thin.
                blocks.put(new Pos(x, y - 1, z), support);
            }
        }

        blocks.put(new Pos(x, y, z), elevated ? deck
                : pickBlock(x, z, style));
        int clearTop = overpassMode ? y + 3 : Math.max(y + 3, Math.min(ground + 2, y + 6));
        for (int up = y + 1; up <= clearTop; up++) {
            blocks.put(new Pos(x, up, z), ObraGrid.AIR);
        }
        pavedColumns.add(at);
        if (elevated) {
            bridgeCols.put(at, y);
        } else {
            groundRoadCols.add(at);
        }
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
                    int deckY = Math.min(leftBank, rightBank);
                    // Only flatten as a bridge when both abutments sit within |dy| <= 1 of the deck;
                    // otherwise keep the smooth high[k] ramp so the deck never slams into a cliff/bank.
                    if (Math.abs(leftBank - deckY) <= 1 && Math.abs(rightBank - deckY) <= 1) {
                        out[start - 1] = leftBank;
                        out[i] = rightBank;
                        for (int k = start; k < i; k++) {
                            out[k] = deckY;
                        }
                    } else {
                        for (int k = start; k < i; k++) {
                            out[k] = high[k];
                        }
                    }
                }
            } else {
                i++;
            }
        }
        // Ensure bank tiles adjacent to a span/water crossing never leave a >= 2-block step
        // without mutating pinned endpoints, then propagate |dy| <= 1 across the route.
        for (int k = 1; k < n; k++) {
            boolean curSpan = terrain.water(center.get(k).x, center.get(k).z)
                    || out[k] - terrain.surface(center.get(k).x, center.get(k).z) >= 3;
            boolean prevSpan = terrain.water(center.get(k - 1).x, center.get(k - 1).z)
                    || out[k - 1] - terrain.surface(center.get(k - 1).x, center.get(k - 1).z) >= 3;
            boolean prevFixed = (k - 1) == 0 || pinned.contains(center.get(k - 1));
            boolean curFixed = k == n - 1 || pinned.contains(center.get(k));
            if (curSpan && !prevSpan && Math.abs(out[k - 1] - out[k]) > 1) {
                if (prevFixed && !curFixed) {
                    out[k] = Math.max(out[k - 1] - 1, Math.min(out[k - 1] + 1, out[k]));
                } else if (!prevFixed) {
                    out[k - 1] = Math.max(out[k] - 1, Math.min(out[k] + 1, out[k - 1]));
                }
            } else if (!curSpan && prevSpan && Math.abs(out[k] - out[k - 1]) > 1) {
                if (curFixed && !prevFixed) {
                    out[k - 1] = Math.max(out[k] - 1, Math.min(out[k] + 1, out[k - 1]));
                } else if (!curFixed) {
                    out[k] = Math.max(out[k - 1] - 1, Math.min(out[k - 1] + 1, out[k]));
                }
            }
        }
        for (int k = 1; k < n; k++) {
            if (k < n - 1 && !pinned.contains(center.get(k)) && Math.abs(out[k] - out[k - 1]) > 1) {
                out[k] = Math.max(out[k - 1] - 1, Math.min(out[k - 1] + 1, out[k]));
            }
        }
        for (int k = n - 2; k >= 0; k--) {
            if (k > 0 && !pinned.contains(center.get(k)) && Math.abs(out[k] - out[k + 1]) > 1) {
                out[k] = Math.max(out[k + 1] - 1, Math.min(out[k + 1] + 1, out[k]));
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
            case VILLAGE -> "dirt_path"; // bits of earth and gravel between it looked like blocks left behind
            case STONE -> h < 65 ? "stone_bricks" : "andesite";
            case DESERT -> h < 55 ? "smooth_sandstone" : h < 85 ? "sandstone" : "cut_sandstone";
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

    /** What it costs to climb right beside a road that climbs there too, instead of joining it. */
    private static double twin(Point p, int y, Map<Point, Integer> existingLevel) {
        if (existingLevel == null || existingLevel.isEmpty() || existingLevel.containsKey(p)) {
            return 0;
        }
        for (int[] d : DIRS) {
            for (int far = 1; far <= TWIN; far++) {
                Integer other = existingLevel.get(new Point(p.x + d[0] * far, p.z + d[1] * far));
                if (other != null && Math.abs(other - y) <= SAME_ROAD) {
                    return BESIDE;
                }
            }
        }
        return 0;
    }

    /** Smaller penalty when staying level in a climb right beside an existing sloped flight/stair. */
    private static double besideStair(Point p, int y, Map<Point, Integer> existingLevel) {
        if (existingLevel == null || existingLevel.isEmpty() || existingLevel.containsKey(p)) {
            return 0;
        }
        for (int[] d : DIRS) {
            for (int far = 1; far <= TWIN; far++) {
                Point o = new Point(p.x + d[0] * far, p.z + d[1] * far);
                Integer other = existingLevel.get(o);
                if (other != null && Math.abs(other - y) <= SAME_ROAD && sloped(o, other, existingLevel)) {
                    return BESIDE / 2.0;
                }
            }
        }
        return 0;
    }

    private static boolean sloped(Point at, int y, Map<Point, Integer> existingLevel) {
        for (int[] d : DIRS) {
            Integer adj = existingLevel.get(new Point(at.x + d[0], at.z + d[1]));
            if (adj != null && Math.abs(adj - y) == 1) {
                return true;
            }
        }
        return false;
    }

    private static double roadSeparationPenalty(Point pt, int y, boolean nearEndpoint,
                                                Map<Point, Integer> existingLevel) {
        if (existingLevel == null || existingLevel.isEmpty()) {
            return 0.0;
        }
        Integer same = existingLevel.get(pt);
        if (same != null && Math.abs(y - same) > 1) {
            return Double.POSITIVE_INFINITY;
        }
        double penalty = 0.0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                Integer adj = existingLevel.get(new Point(pt.x + dx, pt.z + dz));
                if (adj != null && Math.abs(y - adj) >= 2) {
                    int cheb = Math.max(Math.abs(dx), Math.abs(dz));
                    if (cheb == 1 && !nearEndpoint) {
                        return Double.POSITIVE_INFINITY;
                    }
                    penalty = 50.0;
                }
            }
        }
        return penalty;
    }

    private static boolean nearAnyGoalAtHeight(Point p, int y, Collection<Point> goals, ObraTerrain terrain,
                                                 Map<Point, Integer> existingLevel, Map<Point, Integer> goalHeights) {
        int maxDist = existingLevel != null ? 1 : 2;
        for (Point g : near(p, goals, maxDist)) {
            Integer goalLevel = existingLevel != null ? existingLevel.get(g) : null;
            int maxDy = existingLevel != null ? 1 : 2;
            Integer explicit = goalHeights != null ? goalHeights.get(g) : null;
            int goalY = goalLevel != null ? goalLevel
                    : explicit != null ? explicit
                    : (terrain.inside(g.x, g.z) ? terrain.surface(g.x, g.z) : y);
            if (Math.abs(y - goalY) <= maxDy) {
                return true;
            }
        }
        return false;
    }

    private static boolean nearWithin(Point p, Collection<Point> goals, int range) {
        return !near(p, goals, range).isEmpty();
    }

    private static List<Point> near(Point p, Collection<Point> goals, int range) {
        List<Point> out = new ArrayList<>();
        for (int dx = -range; dx <= range; dx++) {
            for (int dz = Math.abs(dx) - range; dz <= range - Math.abs(dx); dz++) {
                Point g = new Point(p.x + dx, p.z + dz);
                if (goals.contains(g)) {
                    out.add(g);
                }
            }
        }
        return out;
    }

    private static double heuristic(Point p, int y, Collection<Point> goals, ObraTerrain terrain,
                                    Map<Point, Integer> existingLevel, Map<Point, Integer> goalHeights) {
        int min = Integer.MAX_VALUE;
        for (Point g : goals) {
            Integer goalLevel = existingLevel != null ? existingLevel.get(g) : null;
            Integer explicit = goalHeights != null ? goalHeights.get(g) : null;
            int gy = goalLevel != null ? goalLevel
                    : explicit != null ? explicit
                    : (terrain.inside(g.x, g.z) ? terrain.surface(g.x, g.z) : y);
            min = Math.min(min, Math.max(manhattan(p, g), Math.abs(y - gy)));
        }
        return min == Integer.MAX_VALUE ? 0.0 : min;
    }

    private static int manhattan(Point a, Point b) {
        return Math.abs(a.x - b.x) + Math.abs(a.z - b.z);
    }
}
