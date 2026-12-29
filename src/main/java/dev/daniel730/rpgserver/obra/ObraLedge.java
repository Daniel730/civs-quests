package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraPlanner.Piece;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntBinaryOperator;
import java.util.function.LongPredicate;

/**
 * Room for a building where the mountain has none: a piece of mountain that goes on from the slope at the height of
 * somebody who walks there, on columns of rock. Nothing is dug, and what is below stays. Those side by side share
 * their height, so that they grow into one floor.
 */
record ObraLedge(Rect area, int level) {

    /** Free height between a roof and the ledge, with the rock that hangs under it. */
    private static final int ROOM = 9;
    private static final int HIGHEST = 45;     // over what is below
    private static final int WALK = 60;        // columns that one can walk around on beside it
    private static final int JOIN = 5;         // of them right at its side
    private static final int RIM = 2;          // its edge gets round
    private static final int YARD = 5;         // in front of the door
    private static final double DROP = 0.35;
    private static final double AWAY = 0.12;
    private static final double LONELY = 6;    // the way there does not lead to the middle of the town
    private static final double FAR = 90;

    /** Where a building goes, and the ledge under it. */
    record Place(Spot spot, ObraLedge ledge) {
    }

    /**
     * Places for as many of the {@code pieces} as possible. {@code land}: with everything that
     * stands taken, the ledges are ground in it afterwards; {@code top}: highest block of a column, whoever put it
     * there; {@code barred}: columns that keep the sky.
     */
    static Map<Piece, Place> find(ObraTerrain land, IntBinaryOperator top, int cx, int cz, int radius,
                                  LongPredicate barred, List<Piece> pieces) {
        Map<Piece, Place> out = new LinkedHashMap<>();
        Search search = new Search(land, top, cx, cz, radius, barred);
        // who sits deepest in a pit has the first choice
        pieces.stream().sorted(Comparator.comparingInt((Piece p) -> p.at().y() - land.surface(p.at().x(), p.at().z()))
                .thenComparingInt(p -> -p.radius()).thenComparing(Piece::id)).forEach(p -> {
            Place at = search.best(p);
            if (at != null) {
                out.put(p, at);
                search.build(at, p);
            }
        });
        return out;
    }

    Set<Long> columns() {
        Set<Long> out = new HashSet<>();
        for (int x = area.minX(); x <= area.maxX(); x++) {
            for (int z = area.minZ(); z <= area.maxZ(); z++) {
                out.add(ObraTerraform.columnKey(x, z));
            }
        }
        return out;
    }

    private static final class Search {
        private final ObraTerrain land;
        private final int cx;
        private final int cz;
        private final int x0;
        private final int z0;
        private final int size;
        private final int[][] ground;
        private final int[][] roof;        // of whatever is there, ground included
        private final boolean[][] open;
        private final boolean[][] never;
        private int[][] walk;              // how many columns one can walk around on from there, those of the town more

        Search(ObraTerrain land, IntBinaryOperator top, int cx, int cz, int radius, LongPredicate barred) {
            this.land = land;
            this.cx = cx;
            this.cz = cz;
            this.x0 = cx - radius;
            this.z0 = cz - radius;
            this.size = 2 * radius + 1;
            this.ground = new int[size][size];
            this.roof = new int[size][size];
            this.open = new boolean[size][size];
            this.never = new boolean[size][size];
            for (int i = 0; i < size; i++) {
                for (int j = 0; j < size; j++) {
                    int x = x0 + i;
                    int z = z0 + j;
                    ground[i][j] = land.surface(x, z);
                    roof[i][j] = Math.max(ground[i][j], top.applyAsInt(x, z));
                    open[i][j] = land.open(x, z) && !land.water(x, z);
                    never[i][j] = !land.inside(x, z) || barred.test(ObraTerraform.columnKey(x, z));
                }
            }
            walks();
        }

        private void walks() {
            walk = new int[size][size];
            for (int i = 0; i < size; i++) {
                for (int j = 0; j < size; j++) {
                    if (!open[i][j] || walk[i][j] != 0) {
                        continue;
                    }
                    List<int[]> part = new ArrayList<>();
                    Deque<int[]> queue = new ArrayDeque<>(List.of(new int[]{i, j}));
                    walk[i][j] = -1;
                    boolean town = false;
                    while (!queue.isEmpty()) {
                        int[] c = queue.poll();
                        part.add(c);
                        town |= Math.abs(c[0] + x0 - cx) <= 6 && Math.abs(c[1] + z0 - cz) <= 6;
                        for (int[] s : ObraGrid.STEP) {
                            int a = c[0] + s[0];
                            int b = c[1] + s[1];
                            if (a >= 0 && b >= 0 && a < size && b < size && open[a][b] && walk[a][b] == 0
                                    && Math.abs(ground[a][b] - ground[c[0]][c[1]]) <= 1) {
                                walk[a][b] = -1;
                                queue.add(new int[]{a, b});
                            }
                        }
                    }
                    int worth = town ? Integer.MAX_VALUE : part.size();
                    part.forEach(c -> walk[c[0]][c[1]] = worth);
                }
            }
        }

        Place best(Piece p) {
            Place best = null;
            double least = FAR;
            int[] levels = java.util.stream.IntStream.range(0, size * size).filter(k -> open[k / size][k % size]
                    && walk[k / size][k % size] >= WALK).map(k -> ground[k / size][k % size]).distinct().sorted().toArray();
            for (int level : levels) {
                int[][] fits = new int[size + 1][size + 1];
                int[][] deep = new int[size + 1][size + 1];
                int[][] join = new int[size + 1][size + 1];
                int[][] town = new int[size + 1][size + 1];
                for (int i = 0; i < size; i++) {
                    for (int j = 0; j < size; j++) {
                        int fit = 0;
                        int down = level - ground[i][j];
                        if (!never[i][j] && down <= HIGHEST && (open[i][j] ? down >= 0 && (roof[i][j] < level
                                || down == 0) : roof[i][j] <= level - ROOM)) {
                            fit = 1;
                        }
                        int firm = open[i][j] && !never[i][j] && down == 0 && walk[i][j] >= WALK ? 1 : 0;
                        fits[i + 1][j + 1] = fit + fits[i][j + 1] + fits[i + 1][j] - fits[i][j];
                        deep[i + 1][j + 1] = Math.max(0, down) + deep[i][j + 1] + deep[i + 1][j] - deep[i][j];
                        join[i + 1][j + 1] = firm + join[i][j + 1] + join[i + 1][j] - join[i][j];
                        town[i + 1][j + 1] = (firm == 1 && walk[i][j] == Integer.MAX_VALUE ? 1 : 0) + town[i][j + 1]
                                + town[i + 1][j] - town[i][j];
                    }
                }
                for (int x = x0; x < x0 + size; x++) {
                    for (int z = z0; z < z0 + size; z++) {
                        for (int turns = 0; turns < 4; turns++) {
                            Rect r = area(p, x, z, turns);
                            int i = r.minX() - x0;
                            int j = r.minZ() - z0;
                            int k = r.maxX() - x0 + 1;
                            int l = r.maxZ() - z0 + 1;
                            int all = (k - i) * (l - j);
                            if (i < 0 || j < 0 || k > size || l > size || sum(fits, i, j, k, l) < all
                                    || sum(join, i - 1, j - 1, k + 1, l + 1) < JOIN) {
                                continue;
                            }
                            int[] front = ObraGrid.STEP[turns];
                            double cost = DROP * sum(deep, i, j, k, l) / all
                                    + AWAY * Math.hypot(x - p.at().x(), z - p.at().z())
                                    + (sum(town, i - 1, j - 1, k + 1, l + 1) >= JOIN ? 0 : LONELY)
                                    // the door looks at the mountain it hangs from, not into the air
                                    + (sum(join, i + front[0], j + front[1], k + front[0], l + front[1])
                                    > sum(join, i - front[0], j - front[1], k - front[0], l - front[1]) ? 0 : 2);
                            if (cost < least) {
                                least = cost;
                                best = new Place(new Spot(x, level + 1, z, turns), new ObraLedge(r, level));
                            }
                        }
                    }
                }
            }
            return best;
        }

        private static int sum(int[][] s, int i0, int j0, int i1, int j1) {
            int n = s.length - 1;
            int a = Math.clamp(i0, 0, n);
            int b = Math.clamp(j0, 0, n);
            int c = Math.clamp(i1, 0, n);
            int d = Math.clamp(j1, 0, n);
            return s[c][d] - s[a][d] - s[c][b] + s[a][b];
        }

        private static Rect area(Piece p, int x, int z, int turns) {
            int r = p.radius() + RIM;
            int[] front = ObraGrid.STEP[turns];
            int more = YARD - RIM;
            return new Rect(x - r + Math.min(0, front[0] * more), z - r + Math.min(0, front[1] * more),
                    x + r + Math.max(0, front[0] * more), z + r + Math.max(0, front[1] * more));
        }

        /** From now on it is ground, on which the building stands. */
        void build(Place at, Piece p) {
            Rect r = at.ledge.area;
            Rect house = p.rect(at.spot).grow(1);
            for (int x = r.minX(); x <= r.maxX(); x++) {
                for (int z = r.minZ(); z <= r.maxZ(); z++) {
                    int i = x - x0;
                    int j = z - z0;
                    boolean built = x >= house.minX() && x <= house.maxX() && z >= house.minZ() && z <= house.maxZ();
                    ground[i][j] = at.ledge.level;
                    roof[i][j] = at.ledge.level;
                    open[i][j] = !built;
                    never[i][j] |= built;
                    land.setGround(x, z, at.ledge.level);
                    if (built) {
                        land.take(x, z, x, z);
                    }
                }
            }
            Arrays.stream(walk).forEach(w -> Arrays.fill(w, 0));
            walks();
        }
    }
}
