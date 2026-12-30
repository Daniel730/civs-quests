package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The last steps from a road to a door, on the blocks that are really there. The roads are drawn from the heights of
 * whole columns, where the ground beside a wall counts as part of the building, so they may end behind a heap of earth.
 */
final class ObraDoorway {

    /** What is in a place. {@code EARTH} may be dug away, {@code SOLID} belongs to somebody and stays. */
    enum Kind { OPEN, PLANT, EARTH, WATER, SOLID }

    interface Ground {
        Kind at(int x, int y, int z);

        /** Whether the block there is the top of a road. */
        boolean road(int x, int y, int z);
    }

    private record Step(int x, int y, int z) {
    }

    private record Way(Step at, double cost) {
    }

    /** No door is joined over more steps than about these. */
    static final int MOST = 6_000;
    /** Earth over the way that is dug from above; under more than this it goes through. */
    private static final int CUT = 8;
    private static final int FILL = 5;
    /** Along a cliff the way goes over planks. */
    private static final String DECK = "spruce_planks";
    private static final double PLANK = 14;
    /** Steps straight out of the door. */
    private static final int FRONT = 3;
    private static final double NEVER = 1e6;
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final String[] SIDES = {"east", "west", "south", "north"}; // as in DIRS

    private ObraDoorway() {
    }

    /**
     * What to change so that one can walk from the door to a road. When no road is near, only the earth right in
     * front of the door goes. {@code door}: its lower half; {@code dx}, {@code dz}: the way out of the building.
     */
    static Map<Pos, String> join(Pos door, int dx, int dz, String stairs, Ground ground) {
        return join(door, dx, dz, stairs, ground, new HashSet<>());
    }

    /** {@code cutOff} gets the door when there is no way from it to a road. */
    static Map<Pos, String> join(Pos door, int dx, int dz, String stairs, Ground ground, Set<Pos> cutOff) {
        Step start = new Step(door.x() + dx, door.y() - 1, door.z() + dz);
        Map<Pos, String> out = new LinkedHashMap<>();
        double first = cost(ground, start, false);
        if (first >= NEVER) {
            cutOff.add(door);
            return out;
        }
        List<Step> front = new ArrayList<>(List.of(start)); // straight ahead first, not along the wall behind the heap
        while (front.size() < FRONT) {
            Step last = front.getLast();
            Step next = new Step(last.x + dx, last.y, last.z + dz);
            Kind floor = ground.at(next.x, next.y, next.z);
            if (ground.road(last.x, last.y, last.z) || floor != Kind.EARTH && floor != Kind.SOLID
                    || cost(ground, next, false) >= NEVER) {
                break;
            }
            front.add(next);
        }
        List<Step> way = new ArrayList<>(front);
        Step last = front.getLast();
        Step before = front.size() > 1 ? front.get(front.size() - 2) : new Step(door.x(), door.y() - 1, door.z());
        List<Step> rest = way(last, 0, before, front.size() == 1, ground);
        if (!rest.isEmpty()) {
            way.addAll(rest.subList(1, rest.size()));
        } else {
            cutOff.add(door);
        }
        String deck = deckFor(stairs);
        String rail = railFor(stairs);
        for (int i = 0; i < way.size(); i++) {
            Step at = way.get(i);
            if (ground.road(at.x, at.y, at.z)) {
                continue;
            }
            open(out, ground, at, true, deck);
            if (i > 0) { // wide enough for two, where only earth is in the way
                Step from = way.get(i - 1);
                int sx = at.z - from.z;
                int sz = at.x - from.x;
                for (int side : new int[]{1, -1}) {
                    Step beside = new Step(at.x + sx * side, at.y, at.z + sz * side);
                    if (way.stream().noneMatch(s -> s.x == beside.x && s.z == beside.z) && gives(ground, beside)) {
                        open(out, ground, beside, false, deck);
                    }
                }
            }
        }
        stairs(out, ground, way, stairs, deck);
        rails(out, ground, way, deck, rail);
        return out;
    }

    private static String deckFor(String stairs) {
        return switch (stairs == null ? "" : ObraGrid.name(stairs)) {
            case "stone_brick_stairs" -> "stone_bricks";
            case "sandstone_stairs" -> "smooth_sandstone";
            case "oak_stairs" -> "oak_planks";
            case "dark_oak_stairs" -> "dark_oak_planks";
            default -> DECK;
        };
    }

    private static String railFor(String stairs) {
        return switch (stairs == null ? "" : ObraGrid.name(stairs)) {
            case "stone_brick_stairs" -> "stone_brick_wall";
            case "sandstone_stairs" -> "sandstone_wall";
            case "oak_stairs" -> "oak_fence";
            case "dark_oak_stairs" -> "dark_oak_fence";
            default -> "spruce_fence";
        };
    }

    /** Stairs only where it keeps climbing. One never stands above a bare step, that would be too high to walk up. */
    private static void stairs(Map<Pos, String> out, Ground ground, List<Step> way, String stairs, String deck) {
        Map<Integer, Integer> climbs = new HashMap<>(); // the lower one of two steps, and the higher one
        for (int i = 1; i + 1 < way.size(); i++) {
            Step a = way.get(i - 1);
            Step b = way.get(i);
            Step c = way.get(i + 1);
            boolean straight = b.x - a.x == c.x - b.x && b.z - a.z == c.z - b.z;
            if (straight && c.y - a.y == 2) {
                climbs.put(i - 1, i);
                climbs.put(i, i + 1);
            } else if (straight && a.y - c.y == 2) {
                climbs.put(i + 1, i);
                climbs.put(i, i - 1);
            }
        }
        Set<Integer> set = new HashSet<>();
        climbs.entrySet().stream().sorted(Comparator.comparingInt(e -> way.get(e.getKey()).y)).forEach(e -> {
            int i = e.getKey();
            Step low = way.get(i);
            Step high = way.get(e.getValue());
            int below = 2 * i - e.getValue();
            boolean even = below < 0 || below >= way.size() || way.get(below).y >= low.y || set.contains(below);
            Pos floor = new Pos(low.x, low.y, low.z);
            if (!even || ground.road(low.x, low.y, low.z) || !out.containsKey(floor) || deck(out, floor, deck)) {
                return;
            }
            for (int d = 0; d < 4; d++) {
                if (high.x - low.x == DIRS[d][0] && high.z - low.z == DIRS[d][1]) {
                    out.put(new Pos(low.x, low.y + 1, low.z),
                            stairs + "[facing=" + SIDES[d] + ",half=bottom,shape=straight,waterlogged=false]");
                    out.put(floor, "coarse_dirt"); // a path would turn into dirt under it
                    set.add(i);
                }
            }
        });
    }

    private static boolean deck(Map<Pos, String> out, Pos floor, String deck) {
        return deck.equals(out.get(floor));
    }

    /** A railing beside the planks over a drop. */
    private static void rails(Map<Pos, String> out, Ground ground, List<Step> way, String deck, String rail) {
        for (Step s : way) {
            if (!deck(out, new Pos(s.x, s.y, s.z), deck)) {
                continue;
            }
            for (int[] d : DIRS) {
                Step beside = new Step(s.x + d[0], s.y, s.z + d[1]);
                boolean drop = true;
                for (int y = s.y - 1; y <= s.y + 1; y++) {
                    drop &= ground.at(beside.x, y, beside.z) == Kind.OPEN && !ground.road(beside.x, y, beside.z)
                            && !out.containsKey(new Pos(beside.x, y, beside.z));
                }
                if (drop && way.stream().noneMatch(w -> w.x == beside.x && w.z == beside.z)) {
                    out.put(new Pos(beside.x, s.y, beside.z), deck);
                    out.put(new Pos(beside.x, s.y + 1, beside.z), rail);
                }
            }
        }
    }

    /** {@code level}: the first step has to be even, to stand on when the door opens. */
    private static List<Step> way(Step start, double first, Step inside, boolean level, Ground ground) {
        Map<Step, Double> best = new HashMap<>();
        Map<Step, Step> from = new HashMap<>();
        Set<Step> done = new HashSet<>();
        PriorityQueue<Way> open = new PriorityQueue<>(Comparator.comparingDouble(Way::cost));
        best.put(start, first);
        open.add(new Way(start, first));
        while (!open.isEmpty() && done.size() < MOST) {
            Way now = open.poll();
            Step at = now.at;
            if (!done.add(at)) {
                continue;
            }
            if (ground.road(at.x, at.y, at.z)) {
                List<Step> out = new ArrayList<>();
                for (Step s = at; s != null; s = from.get(s)) {
                    out.add(0, s);
                }
                return out;
            }
            for (int[] d : DIRS) {
                int x = at.x + d[0];
                int z = at.z + d[1];
                if (x == inside.x && z == inside.z || crosses(from, at, x, z)) {
                    continue;
                }
                for (int up = -1; up <= 1; up++) {
                    if (level && up != 0 && at.equals(start)) {
                        continue;
                    }
                    if (up == 1 && ground.at(at.x, at.y + 3, at.z) == Kind.SOLID) {
                        continue;
                    }
                    Step next = new Step(x, at.y + up, z);
                    double cost = now.cost + 1 + Math.abs(up) * 0.6 + cost(ground, next, up == -1);
                    if (cost < NEVER && cost < best.getOrDefault(next, NEVER)) {
                        best.put(next, cost);
                        from.put(next, at);
                        open.add(new Way(next, cost));
                    }
                }
            }
        }
        return List.of();
    }

    /** Whether the way has been in that column before, higher up or further down. */
    private static boolean crosses(Map<Step, Step> from, Step at, int x, int z) {
        for (Step s = at; s != null; s = from.get(s)) {
            if (s.x == x && s.z == z) {
                return true;
            }
        }
        return false;
    }

    /** What it takes to walk there. {@code down}: one comes from a higher step. */
    private static double cost(Ground ground, Step s, boolean down) {
        double sum = 0;
        for (int y = s.y + 1; y <= s.y + CUT; y++) {
            Kind k = ground.at(s.x, y, s.z);
            boolean head = y <= s.y + (down ? 3 : 2);
            if (head && (k == Kind.SOLID || k == Kind.WATER)) {
                return NEVER;
            }
            if (!head && k != Kind.EARTH) {
                break;
            }
            sum += k == Kind.EARTH ? 1.2 : 0;
        }
        Kind floor = ground.at(s.x, s.y, s.z);
        if (floor == Kind.WATER) {
            return sum + 4;
        }
        if (floor == Kind.OPEN || floor == Kind.PLANT) {
            for (int depth = 1; depth <= FILL; depth++) {
                Kind under = ground.at(s.x, s.y - depth, s.z);
                if (under == Kind.EARTH || under == Kind.SOLID) {
                    return sum + 1.5 * depth;
                }
                if (under == Kind.WATER) {
                    return sum + 6;
                }
            }
            return sum + PLANK;
        }
        return sum;
    }

    /** Nothing to fill up from. */
    private static boolean bottomless(Ground ground, Step s) {
        for (int y = s.y; y >= s.y - FILL; y--) {
            Kind k = ground.at(s.x, y, s.z);
            if (k != Kind.OPEN && k != Kind.PLANT) {
                return false;
            }
        }
        return true;
    }

    /** Only earth and air there, on firm ground. */
    private static boolean gives(Ground ground, Step s) {
        for (int y = s.y + 1; y <= s.y + 3; y++) {
            Kind k = ground.at(s.x, y, s.z);
            if (k == Kind.SOLID || k == Kind.WATER || ground.road(s.x, y, s.z)) {
                return false;
            }
        }
        return ground.at(s.x, s.y, s.z) == Kind.EARTH && !ground.road(s.x, s.y, s.z);
    }

    private static void open(Map<Pos, String> out, Ground ground, Step s, boolean fill, String deck) {
        for (int y = s.y + 1; y <= s.y + CUT; y++) {
            Kind k = ground.at(s.x, y, s.z);
            if (k == Kind.EARTH || k == Kind.PLANT) {
                out.put(new Pos(s.x, y, s.z), ObraGrid.AIR);
            } else if (y > s.y + 3 || k != Kind.OPEN) {
                break;
            }
        }
        Kind floor = ground.at(s.x, s.y, s.z);
        if (floor == Kind.WATER) {
            out.put(new Pos(s.x, s.y, s.z), deck);
        } else if (fill && bottomless(ground, s)) {
            out.put(new Pos(s.x, s.y, s.z), deck);
        } else if (floor != Kind.SOLID && (fill || floor == Kind.EARTH)) {
            out.put(new Pos(s.x, s.y, s.z), "dirt_path");
            for (int y = s.y - 1; y >= s.y - FILL; y--) {
                Kind k = ground.at(s.x, y, s.z);
                if (k == Kind.EARTH || k == Kind.SOLID) {
                    break;
                }
                out.put(new Pos(s.x, y, s.z), k == Kind.WATER ? "cobblestone" : "dirt");
            }
        }
    }
}
