package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Draws a town anew: first room for the big works that are missing, then the other buildings in rows along streets,
 * neighbours by trade. Houses on steep ground stay, because rows do not climb hills, unless they cut into it. It only reads the terrain, so it
 * can run away from the main thread.
 */
final class ObraPlanner {

    /** Free columns between two buildings in a row and across a street. */
    static final int STREET = 3;
    private static final int GENTLE = 5;       // height difference that a building in a row may have under it
    private static final int STEEP = 8;        // the same for a wide building
    private static final int AROUND = 6;       // ground that the hill needs to come down to the house
    private static final int SCAR = 9;          // how much higher or lower the ground may be there
    private static final int HALF = 4;         // most buildings are nine wide
    private static final int ACROSS = 2 * HALF + 1 + STREET;
    private static final int BLOCK = ACROSS + 2 * HALF + 2;   // two rows back to back share one free column
    private static final int[] TRIES = {8, 4, 4};             // places compared for each big work, largest first
    private static final double HOMELESS = 60;
    private static final double NEVER = 1e6;   // a great work on top of a building that has nowhere to go
    private static final double CUT_OFF = 25;  // nobody walks up there from the middle of the town
    private static final double OPENING = 2;   // its road goes through a railing
    private static final int MOST_YIELDING = 60; // more than two towers and what lies around
    private static final int CORNER = 4;       // columns of a wall that a great work may have right next to it
    private static final int STEP = 2;         // height that a road climbs from one block to the next
    private static final int SLOPE = 9;        // height difference under a building that stands alone
    private static final int DOORSTEP = 3;     // height between the road and the floor
    private static final int HIGH = 8;         // blocks that most buildings reach over the ground
    private static final double LEVEL = 1.6;   // blocks to dig or fill in each column of a place in a row
    /** More digging or filling than this under a building is a wound in the hill, which heals when it leaves. */
    static final double WOUND = 3.2;
    private static final int COVER = 4;        // height of the hill over the floor of a building inside it
    private static final int PORCH = 3;
    private static final double UPHILL = 0.2;  // for each block above or below the middle of the town
    private static final double SHELTER = 1;   // a hollow leaves the plain free for the big works
    private static final int BELOW = 5;        // from here on down a place lies in a hollow
    private static final double CARVED = 5.5;  // WOUND for the walls of a hollow, which are cut into anyway
    private static final int GUESTS = 3;       // buildings from crowded places that move into a hollow
    private static final int HOLLOW = 12;
    private static final int FAR_UP = 16;      // from here on each one is a real detour
    private static final int UNEVEN = 4;       // ground before a cave that can still be made level
    private static final int PARK_SPREAD = 4;
    private static final int PARK_CLIMB = 8;
    private static final int SPAWN_KEEP = 4;
    private static final int PLAIN = 220;      // columns of level ground that are worth a stair
    private static final double APART = 0.35;  // for each block between a building and the middle of its district
    private static final int DISTRICT = 45;    // further apart two districts need not be
    private static final Set<String> OUTDOORS = Set.of("campo", "luzes");

    /**
     * A finished building: half its width with everything that sticks out of it, the same without that ({@code core}),
     * its trade, where it stands.
     */
    record Piece(String id, int radius, int core, String group, Spot at) {
        Piece(String id, int radius, String group, Spot at) {
            this(id, radius, radius, group, at);
        }

        Rect walls() {
            return square(at, core);
        }

        Rect rect(Spot spot) {
            return new Rect(spot.x() - radius, spot.z() - radius, spot.x() + radius, spot.z() + radius);
        }
    }

    /**
     * Room to leave for a big work, wide enough for every design of its kind when its front faces north. It may
     * reach {@code out} blocks beyond the town.
     */
    record Lot(String category, int width, int depth, int out) {
        /** Starts the name of the lots for works that already stand and need another place. */
        static final String STANDING = "=";

        static Lot of(String category, ObraLots.Design design) {
            ObraShape s = design.shape();
            return new Lot(category, s.maxX() - s.minX() + 1, s.maxZ() - s.minZ() + 1, design.reach());
        }

        boolean standing() {
            return category.startsWith(STANDING);
        }

        Rect rect(Spot spot) {
            boolean side = Math.floorMod(spot.turns(), 2) == 1;
            int w = side ? depth : width;
            int d = side ? width : depth;
            int x = spot.x() - w / 2;
            int z = spot.z() - d / 2;
            return new Rect(x, z, x + w - 1, z + d - 1);
        }
    }

    /** {@code inside}: it goes into the hill, at the height of the spot, with its front in the open. */
    record Step(Piece piece, Spot to, boolean inside) {
    }

    /** {@code steps} in the order they can be made: every place is free when its turn comes. */
    record Plan(Map<String, Spot> lots, List<Step> steps, List<String> without) {
        /** Where a building is after all the steps. */
        Spot end(Piece piece) {
            return steps.stream().filter(s -> s.piece == piece).map(Step::to).reduce((a, b) -> b).orElse(piece.at);
        }
    }

    private record Cell(Spot spot, int spread) {
    }

    private final ObraTerrain land;
    private final int cx;
    private final int cz;
    private final int radius;
    private final int height;
    private final List<Piece> pieces;
    private final Set<Long> walked;
    private final Set<Long> closed;          // the same through the railings
    private List<Rect> kept = new ArrayList<>();
    private Set<String> evicted = Set.of();
    private Set<String> under = Set.of();      // buildings where a great work goes; they need a home most
    private Map<String, Spot> settled = Map.of();
    private Set<Long> yielding = Set.of();
    private Set<Long> fence = Set.of();
    private Set<Long> streetColumns = Set.of();
    private final Map<String, List<Site>> sites = new HashMap<>();
    private final Set<Spot> inside = new HashSet<>();
    private int origin;
    private boolean whole;
    private Set<String> staying = Set.of();

    /**
     * {@code land} has everything that must stay marked as taken; under the {@code pieces} it is the bare ground.
     */
    ObraPlanner(ObraTerrain land, int cx, int cz, int radius, List<Piece> pieces) {
        this.land = land;
        this.cx = cx;
        this.cz = cz;
        this.radius = radius;
        this.pieces = pieces;
        this.height = land.fit(cx - 8, cz - 8, cx + 8, cz + 8).level() + 1;
        this.walked = walk(false);
        this.closed = walk(true);
    }

    /**
     * The whole land of the town counts, high or low: each trade gets a district of its own, on the openest ground that
     * there is for it, and heights are no reason to stay away as long as there is room to walk up there.
     */
    ObraPlanner whole() {
        whole = true;
        for (Set<Long> plain : plains()) {
            walked.addAll(plain);
            closed.addAll(plain);
        }
        return this;
    }

    /** Free ground that one can walk around on without a climb, where it is wide enough for a part of the town. */
    private List<Set<Long>> plains() {
        List<Set<Long>> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                if (!land.open(x, z) || land.water(x, z) || !seen.add(ObraTerraform.columnKey(x, z))) {
                    continue;
                }
                Set<Long> plain = new HashSet<>();
                Deque<Long> queue = new ArrayDeque<>(List.of(ObraTerraform.columnKey(x, z)));
                while (!queue.isEmpty()) {
                    long c = queue.poll();
                    plain.add(c);
                    int y = land.surface(ObraTerraform.columnX(c), ObraTerraform.columnZ(c));
                    for (int[] step : ObraGrid.STEP) {
                        int nx = ObraTerraform.columnX(c) + step[0];
                        int nz = ObraTerraform.columnZ(c) + step[1];
                        if (land.open(nx, nz) && !land.water(nx, nz) && Math.abs(land.surface(nx, nz) - y) <= 1
                                && seen.add(ObraTerraform.columnKey(nx, nz))) {
                            queue.add(ObraTerraform.columnKey(nx, nz));
                        }
                    }
                }
                if (plain.size() >= PLAIN) {
                    out.add(plain);
                }
            }
        }
        return out;
    }

    /** The great works have their places already; the rest still finds its own. */
    ObraPlanner settled(Map<String, Spot> places) {
        settled = Map.copyOf(places);
        return this;
    }

    /** These buildings stand where they must not, such as on the way of a wall, and always move. */
    ObraPlanner evict(Set<String> ids) {
        evicted = Set.copyOf(ids);
        return this;
    }

    /** They got their place when the town was last drawn anew: only a great work moves them. */
    ObraPlanner staying(Set<String> ids) {
        staying = Set.copyOf(ids);
        return this;
    }

    /**
     * Taken columns that make way for a great work that needs another place, such as towers of a wall, and the walls,
     * which it does not lean on.
     */
    ObraPlanner yielding(Set<Long> columns, Set<Long> walls) {
        yielding = Set.copyOf(columns);
        fence = Set.copyOf(walls);
        return this;
    }

    /** Streets that stay free; whatever stands on them moves. */
    ObraPlanner streets(Set<Long> columns) {
        Set<String> away = new HashSet<>(evicted);
        for (Piece p : pieces) {
            Rect r = p.walls();
            for (int x = r.minX(); x <= r.maxX(); x++) {
                for (int z = r.minZ(); z <= r.maxZ(); z++) {
                    if (columns.contains(ObraTerraform.columnKey(x, z))) {
                        away.add(p.id);
                    }
                }
            }
        }
        away.removeAll(staying);
        evicted = Set.copyOf(away);
        streetColumns = Set.copyOf(columns);
        columns.forEach(c -> land.take(ObraTerraform.columnX(c), ObraTerraform.columnZ(c), ObraTerraform.columnX(c),
                ObraTerraform.columnZ(c)));
        return this;
    }

    /** The lot has a column that it cannot have. */
    private boolean blocked(Lot lot, Rect r) {
        int n = land.takenIn(r.minX(), r.minZ(), r.maxX(), r.maxZ());
        if (!lot.standing() || n > MOST_YIELDING) {
            return n > 0;
        }
        for (int x = r.minX(); n > 0 && x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if (land.taken(x, z) && !yielding.contains(ObraTerraform.columnKey(x, z))) {
                    return true;
                }
            }
        }
        int side = 0;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            side += fence(x, r.minZ() - 1) + fence(x, r.maxZ() + 1);
        }
        for (int z = r.minZ(); z <= r.maxZ(); z++) {
            side += fence(r.minX() - 1, z) + fence(r.maxX() + 1, z);
        }
        return side > CORNER;
    }

    private int fence(int x, int z) {
        return fence.contains(ObraTerraform.columnKey(x, z)) ? 1 : 0;
    }

    /** Everywhere a road from the middle of the town can go, or could if it opened {@code rails}. */
    private Set<Long> walk(boolean rails) {
        Set<Long> seen = new HashSet<>();
        Deque<int[]> queue = new ArrayDeque<>();
        for (int d = 0; d <= radius / 2 && queue.isEmpty(); d++) {
            for (int x = cx - d; x <= cx + d; x++) {
                for (int z = cz - d; z <= cz + d; z++) {
                    if (land.open(x, z) && seen.add(ObraTerraform.columnKey(x, z))) {
                        queue.add(new int[]{x, z});
                    }
                }
            }
        }
        while (!queue.isEmpty()) {
            int[] at = queue.poll();
            for (int[] step : ObraGrid.STEP) {
                int x = at[0] + step[0];
                int z = at[1] + step[1];
                if ((land.open(x, z) || rails && land.rail(x, z)) && Math.abs(land.surface(x, z) - land.surface(at[0], at[1])) <= STEP
                        && seen.add(ObraTerraform.columnKey(x, z))) {
                    queue.add(new int[]{x, z});
                }
            }
        }
        return seen;
    }

    private double earth(Rect r, int level) {
        return ObraTerraform.earth(r, level, land, HIGH);
    }

    /** It was cut into a slope that would be better off without it. */
    private boolean wound(Piece p) {
        if (whole && p.radius > 1 && buried(p)) {
            return true;
        }
        return p.radius > 1 && earth(p.rect(p.at), p.at.y() - 1) > (hollow(p.at.y()) ? CARVED : WOUND);
    }

    /** The hill was dug away for it, and it does not even have an opening to the side. */
    private boolean buried(Piece p) {
        Rect r = p.rect(p.at);
        return land.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ()).level() - p.at.y() >= COVER
                && porch(r, Math.floorMod(p.at.turns(), 4)) == null;
    }

    private boolean hollow(int y) {
        return !whole && y < height - BELOW;
    }

    /** A road gets to the front of the rectangle, at the height of its door. */
    private boolean reached(Rect r, int turns, int level) {
        return reached(r, turns, level, walked);
    }

    private boolean reached(Rect r, int turns, int level, Set<Long> walked) {
        int[] front = ObraGrid.STEP[Math.floorMod(turns, 4)];
        int x = (r.minX() + r.maxX()) / 2 + front[0] * ((r.maxX() - r.minX()) / 2 + 3);
        int z = (r.minZ() + r.maxZ()) / 2 + front[1] * ((r.maxZ() - r.minZ()) / 2 + 3);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(land.surface(x + dx, z + dz) - level) <= DOORSTEP
                        && walked.contains(ObraTerraform.columnKey(x + dx, z + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    private record Draft(Map<String, Spot> lots, Map<Piece, Spot> to, List<String> without, double cost) {
    }

    /** {@code tidy}: line everything up; otherwise only what stands in the way of the lots moves. */
    Plan plan(List<Lot> lots, boolean tidy) {
        List<Lot> largest = lots.stream().sorted(Comparator.comparing((Lot l) -> !l.standing())
                .thenComparingInt(l -> -l.width * l.depth)).toList();
        Draft first = draft(largest, 0, new LinkedHashMap<>(), 0, tidy);
        List<Lot> bySize = lots.stream().sorted(Comparator.comparingInt(l -> -l.width * l.depth)).toList();
        Draft second = first.lots.size() == lots.size() || bySize.equals(largest) ? first
                : draft(bySize, 0, new LinkedHashMap<>(), 0, tidy);
        Draft best = second.cost < first.cost ? second : first;
        List<String> without = new ArrayList<>(best.without);
        List<Rect> works = lots.stream().filter(l -> best.lots.containsKey(l.category))
                .map(l -> l.rect(best.lots.get(l.category)).grow(1)).toList();
        List<Step> steps = order(best.to, works);
        best.to.forEach((p, spot) -> {
            Spot last = steps.stream().filter(s -> s.piece == p).map(Step::to).reduce((a, b) -> b).orElse(p.at);
            if (spot != null && (last.x() != spot.x() || last.z() != spot.z())) {
                without.add(p.id);
            }
        });
        return new Plan(best.lots, steps, without);
    }

    private Draft draft(List<Lot> lots, int next, Map<String, Spot> places, double cost, boolean tidy) {
        if (next == lots.size()) {
            return rest(places, cost, tidy);
        }
        Lot lot = lots.get(next);
        List<Rect> before = kept;
        Draft best = null;
        for (Candidate c : room(lot, next < TRIES.length ? TRIES[next] : 1)) {
            kept = new ArrayList<>(before);
            kept.add(lot.rect(c.spot).grow(STREET));
            Map<String, Spot> with = new LinkedHashMap<>(places);
            with.put(lot.category, c.spot);
            Draft one = draft(lots, next + 1, with, cost + c.score, tidy);
            if (best == null || one.cost < best.cost) {
                best = one;
            }
        }
        kept = before;
        if (best != null && best.cost < NEVER) {
            return best;
        }
        Draft one = draft(lots, next + 1, places, cost + (lot.standing() ? 10 : 2) * HOMELESS, tidy);
        List<String> without = new ArrayList<>(one.without);
        without.add(lot.category);
        return new Draft(one.lots, one.to, without, one.cost);
    }

    private Draft rest(Map<String, Spot> places, double cost, boolean tidy) {
        List<Rect> before = kept;
        kept = new ArrayList<>(before);
        List<Piece> going = new ArrayList<>();
        for (Piece p : pieces) {
            if (evicted.contains(p.id) || before.stream().anyMatch(r -> touch(r, p.rect(p.at)))
                    || !staying.contains(p.id) && (tidy && !steep(p) || wound(p))) {
                going.add(p);
            } else {
                kept.add(p.rect(p.at).grow(1));
            }
        }
        under = new HashSet<>();
        going.stream().filter(p -> before.stream().anyMatch(r -> touch(r.grow(1 - STREET), p.rect(p.at))))
                .forEach(p -> under.add(p.id));
        Map<Piece, Spot> to = tidy ? rows(going) : whole ? districts(going) : closest(going);
        if (!whole) {
            guests(going, to);
        }
        List<String> without = new ArrayList<>();
        double total = cost;
        for (Piece p : going) {
            Spot spot = to.get(p);
            if (spot == null) {
                without.add(p.id);
                total += under.contains(p.id) ? NEVER : HOMELESS;
            } else {
                total += (reached(p.rect(spot), spot.turns(), spot.y() - 1, closed) ? 0 : CUT_OFF / 2)
                        + (inside.contains(spot) ? 0 : earth(p.rect(spot), spot.y() - 1) * 3)
                        + Math.max(0, Math.abs(spot.y() - height) - 10) * 0.4 + (spot.x() == p.at.x() && spot.z() == p.at.z() ? 0 : 1.5);
            }
        }
        kept = before;
        return new Draft(places, to, without, total);
    }

    // ---- big works ----------------------------------------------------------

    private record Candidate(Spot spot, double score) {
    }

    private double directionScore(Rect r, int x, int z, int level, int turns) {
        int[] front = ObraGrid.STEP[Math.floorMod(turns, 4)];
        int fxBase = (r.minX() + r.maxX()) / 2 + front[0] * ((r.maxX() - r.minX()) / 2);
        int fzBase = (r.minZ() + r.maxZ()) / 2 + front[1] * ((r.maxZ() - r.minZ()) / 2);
        double score = turns == facing(x, z) ? 0.0 : 1.5;
        boolean facesStreet = false;
        for (int d = 1; d <= 4; d++) {
            int fx = fxBase + front[0] * d;
            int fz = fzBase + front[1] * d;
            if (streetColumns.contains(ObraTerraform.columnKey(fx, fz)) || land.road(fx, fz)) {
                facesStreet = true;
                break;
            }
        }
        if (facesStreet) {
            score -= 6.0;
        }
        int frontY = Math.max(land.surface(fxBase + front[0] * 2, fzBase + front[1] * 2),
                land.surface(fxBase + front[0] * 3, fzBase + front[1] * 3));
        if (frontY > level + 2) {
            score += (frontY - level - 2) * 3.5;
        }
        return score;
    }

    private List<Candidate> room(Lot lot, int count) {
        if (settled.containsKey(lot.category)) {
            return List.of(new Candidate(settled.get(lot.category), 0));
        }
        List<Candidate> rough = lot.standing() ? List.of() : room(lot, count, 2);
        return rough.isEmpty() ? room(lot, count, 1) : rough; // what stands already gets every chance
    }

    private List<Candidate> room(Lot lot, int count, int step) {
        List<Candidate> found = new ArrayList<>();
        for (int x = cx - radius; x <= cx + radius; x += step) {
            for (int z = cz - radius; z <= cz + radius; z += step) {
                Candidate bestAt = null;
                for (int turns = 0; turns < 4; turns++) {
                    Rect r = lot.rect(new Spot(x, 0, z, turns)).grow(lot.standing() ? 0 : 1);
                    int out = Math.max(Math.max(cx - r.minX(), r.maxX() - cx), Math.max(cz - r.minZ(), r.maxZ() - cz))
                            - radius;
                    if (out > lot.out || kept.stream().anyMatch(k -> touch(k, r)) || blocked(lot, r)) {
                        continue;
                    }
                    ObraTerrain.Fit fit = land.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                    if (fit.spread() > ObraTerraform.MAX_SPREAD) { 
                        continue;
                    }
                    long moved = pieces.stream().filter(p -> touch(r, p.rect(p.at))).count();
                    double score = fit.spread() * 2 + fit.water() * 0.6
                            + earth(r, fit.level()) * 3 + moved * 1.5
                            + (reached(r, turns, fit.level()) ? 0 : CUT_OFF)
                            + Math.max(0, out) * 0.35 + Math.abs(fit.level() + 1 - height) * 0.7
                            + Math.hypot(cx - x, cz - z) * 0.1
                            + directionScore(r, x, z, fit.level(), turns);
                    if (bestAt == null || score < bestAt.score) {
                        bestAt = new Candidate(new Spot(x, fit.level() + 1, z, turns), score);
                    }
                }
                if (bestAt != null) {
                    found.add(bestAt);
                }
            }
        }
        found.sort(Comparator.comparingDouble(Candidate::score));
        List<Candidate> best = new ArrayList<>();
        for (Candidate c : found) {
            if (best.size() < count && best.stream().allMatch(b ->
                    Math.hypot(b.spot.x() - c.spot.x(), b.spot.z() - c.spot.z()) >= 8)) {
                best.add(c);
            }
        }
        return best;
    }

    // ---- the other buildings ------------------------------------------------

    /** A row would need a wall there. */
    private boolean steep(Piece p) {
        return steep(p.rect(p.at));
    }

    /** Levelling the ground there would leave a scar on the hill next to it. */
    private boolean steep(Rect place) {
        Rect r = place.grow(AROUND);
        int level = land.fit(place.minX(), place.minZ(), place.maxX(), place.maxZ()).level();
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if ((x == r.minX() || x == r.maxX() || z == r.minZ() || z == r.maxZ())
                        && Math.abs(land.surface(x, z) - level) > SCAR) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean fits(Rect r) {
        return r.minX() >= cx - radius && r.maxX() <= cx + radius && r.minZ() >= cz - radius
                && r.maxZ() <= cz + radius && kept.stream().noneMatch(k -> touch(k, r))
                && land.takenIn(r.minX() - 1, r.minZ() - 1, r.maxX() + 1, r.maxZ() + 1) == 0;
    }

    private Map<Piece, Spot> closest(List<Piece> going) {
        Map<Piece, Spot> out = new LinkedHashMap<>();
        for (Piece p : going.stream().sorted(Comparator.comparing((Piece q) -> !under.contains(q.id))
                .thenComparingInt(q -> -q.radius)).toList()) {
            out.put(p, near(p));
        }
        return out;
    }

    /** Each trade together, around what stays of it or else on the best open ground away from the other trades. */
    private Map<Piece, Spot> districts(List<Piece> going) {
        Map<Piece, Spot> out = new LinkedHashMap<>();
        Map<String, List<Piece>> trades = new LinkedHashMap<>();
        going.stream().filter(p -> p.radius > 1).sorted(Comparator.comparing((Piece p) -> !under.contains(p.id))
                .thenComparingInt(p -> -p.radius)).forEach(p -> trades.computeIfAbsent(p.group, g -> new ArrayList<>())
                .add(p));
        Map<String, double[]> middle = new HashMap<>();
        Map<String, List<Spot>> staying = new HashMap<>();
        pieces.stream().filter(p -> p.radius > 1 && !going.contains(p)).forEach(p -> staying.computeIfAbsent(p.group,
                g -> new ArrayList<>()).add(p.at));
        List<String> order = trades.keySet().stream().sorted(Comparator.comparingInt(g -> -trades.get(g).stream()
                .mapToInt(p -> (2 * p.radius + STREET) * (2 * p.radius + STREET)).sum())).toList();
        for (String trade : order) {
            List<Spot> there = staying.getOrDefault(trade, List.of());
            Spot seed = there.size() > 1 ? null : seed(trades.get(trade).getFirst(), middle.values());
            if (there.size() > 1 || seed != null) {
                middle.put(trade, middle(there.size() > 1 ? there : List.of(seed)));
            }
        }
        List<Piece> all = order.stream().flatMap(g -> trades.get(g).stream()).sorted(Comparator.comparing((Piece p) ->
                !under.contains(p.id)).thenComparingInt(p -> -p.radius)).toList();
        all.forEach(p -> out.put(p, around(p, middle.get(p.group))));
        for (int round = 0; round < 3; round++) { // the middle is where they ended up
            for (String trade : order) {
                List<Spot> now = new ArrayList<>(staying.getOrDefault(trade, List.of()));
                trades.get(trade).stream().map(out::get).filter(s -> s != null).forEach(now::add);
                if (!now.isEmpty()) {
                    middle.put(trade, middle(now));
                }
            }
            for (Piece p : all) {
                Spot now = out.get(p);
                if (now != null) {
                    kept.remove(p.rect(now).grow(1));
                }
                out.put(p, around(p, middle.get(p.group)));
            }
        }
        going.stream().filter(p -> p.radius <= 1).forEach(p -> out.put(p, near(p)));
        return out;
    }

    private static double[] middle(List<Spot> spots) {
        return new double[]{spots.stream().mapToInt(Spot::x).average().orElse(0),
                spots.stream().mapToInt(Spot::z).average().orElse(0)};
    }

    private Spot seed(Piece first, java.util.Collection<double[]> others) {
        Site best = null;
        for (Site site : sites(first, false)) {
            Rect r = first.rect(site.spot);
            double apart = others.stream().mapToDouble(m -> Math.hypot(m[0] - site.spot.x(), m[1] - site.spot.z()))
                    .min().orElse(DISTRICT);
            double score = site.score - Math.min(DISTRICT, apart) * APART;
            if ((best == null || score < best.score) && kept.stream().noneMatch(k -> touch(k, r))) {
                best = new Site(site.spot, score);
            }
        }
        return best == null ? null : best.spot;
    }

    private Spot around(Piece p, double[] middle) {
        Spot best = null;
        double least = Double.MAX_VALUE;
        for (Site site : sites(p, false)) {
            if (site.score >= least) {
                break;
            }
            Rect r = p.rect(site.spot);
            double score = site.score + (middle == null ? 0 : Math.hypot(site.spot.x() - middle[0],
                    site.spot.z() - middle[1]) * APART);
            if (score < least && kept.stream().noneMatch(k -> touch(k, r))) {
                least = score;
                best = site.spot;
            }
        }
        if (best != null) {
            kept.add(p.rect(best).grow(1));
        }
        return best;
    }

    /** The best free place anywhere, for one building. */
    private Spot near(Piece p) {
        if (p.radius <= 1 && !evicted.contains(p.id) && kept.stream().noneMatch(k -> touch(k.grow(-1), p.rect(p.at)))) {
            return p.at; // a lamp may lean on its neighbours
        }
        Spot best = null;
        double least = Double.MAX_VALUE;
        for (Site site : sites(p, false)) {
            if (site.score >= least) {
                break;
            }
            Rect r = p.rect(site.spot);
            boolean selfOverlap = !(site.spot.x() == p.at.x() && site.spot.z() == p.at.z())
                    && touch(r, p.rect(p.at));
            double score = site.score + Math.hypot(site.spot.x() - p.at.x(), site.spot.z() - p.at.z()) * 0.25
                    + (selfOverlap ? 12.0 : 0.0);
            if (score < least && kept.stream().noneMatch(k -> touch(k, r))) {
                least = score;
                best = site.spot;
            }
        }
        if (best != null) {
            kept.add(p.rect(best).grow(1));
        }
        return best;
    }

    /** Buildings that stand too close to their neighbours fill the hollows of the town, most crowded first. */
    private void guests(List<Piece> going, Map<Piece, Spot> to) {
        for (int n = 0; n < GUESTS; n++) {
            Piece most = null;
            Spot place = null;
            long least = 1; // one neighbour is no crowd
            for (Piece p : pieces) {
                if (p.radius <= 1 || p.radius > HALF || going.contains(p) || hollow(p.at.y())) {
                    continue;
                }
                Rect around = p.rect(p.at).grow(STREET);
                long near = pieces.stream().filter(q -> q != p && q.radius > 1 && !going.contains(q)
                        && touch(around, q.rect(q.at))).count();
                if (near > least) {
                    Spot spot = sites(p, true).stream().filter(s -> kept.stream().noneMatch(k ->
                            touch(k, p.rect(s.spot)))).map(Site::spot).findFirst().orElse(null);
                    if (spot != null) {
                        most = p;
                        place = spot;
                        least = near;
                    }
                }
            }
            if (most == null) {
                return;
            }
            going.add(most);
            to.put(most, place);
            kept.add(most.rect(place).grow(1));
        }
    }

    private double climb(int y) {
        if (whole) {
            return 0;
        }
        int far = Math.abs(y - height);
        return (y < height ? -Math.min(far, HOLLOW) * SHELTER : far * UPHILL) + Math.max(0, far - FAR_UP);
    }

    /** A place for buildings of one size, whatever else moves. */
    private record Site(Spot spot, double score) {
    }

    /** {@code hollows}: only the good ones down there. */
    private List<Site> sites(Piece p, boolean hollows) {
        String kind = p.radius + (OUTDOORS.contains(p.group) ? "o" : "");
        List<Site> all = sites.computeIfAbsent(kind, k -> sites(p));
        return hollows ? sites.computeIfAbsent(kind + "h", k -> all.stream().filter(s -> hollow(s.spot.y())
                && s.score < CUT_OFF / 2).toList()) : all;
    }

    /** Every place that the ground allows, best first: level ones, gentle slopes and the sides of hills. */
    private List<Site> sites(Piece p) {
        List<Site> out = new ArrayList<>();
        for (int x = cx - radius + p.radius; x <= cx + radius - p.radius; x++) {
            for (int z = cz - radius + p.radius; z <= cz + radius - p.radius; z++) {
                Rect r = square(new Spot(x, 0, z, 0), p.radius);
                if (land.takenIn(r.minX(), r.minZ(), r.maxX(), r.maxZ()) > 0) {
                    continue;
                }
                boolean free = clear(r);
                ObraTerrain.Fit fit = land.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                double earth = earth(r, fit.level());
                Site best = null;
                for (int turns = 0; turns < 4; turns++) {
                    double turned = directionScore(r, x, z, fit.level(), turns);
                    boolean low = hollow(fit.level() + 1);
                    if (free && fit.spread() <= (low ? ObraTerraform.MAX_SPREAD : SLOPE) && earth <= (low ? CARVED : WOUND)) {
                        best = better(best, new Spot(x, fit.level() + 1, z, turns), turned
                                + (low ? fit.spread() * 0.3 + earth * 2 : fit.spread() + earth * 5)
                                + fit.water() * 0.5 + (p.radius <= 1 || reached(r, turns, fit.level()) ? 0
                                : reached(r, turns, fit.level(), closed) ? OPENING : CUT_OFF)
                                + climb(fit.level() + 1));
                    }
                    Integer floor = OUTDOORS.contains(p.group) ? null : porch(r, turns);
                    if (floor != null) {
                        Spot spot = new Spot(x, floor + 1, z, turns);
                        Site before = best;
                        best = better(best, spot, 3 + directionScore(r, x, z, floor, turns)
                                + (reached(r, turns, floor) ? 0 : OPENING) + climb(floor + 1));
                        if (best != before) {
                            inside.add(spot);
                        }
                    }
                }
                if (best != null) {
                    out.add(best);
                }
            }
        }
        out.sort(Comparator.comparingDouble(Site::score));
        return out;
    }

    /** Nothing stands right next to it but a railing. */
    private boolean clear(Rect r) {
        if (land.takenIn(r.minX() - 1, r.minZ() - 1, r.maxX() + 1, r.maxZ() + 1) == 0) {
            return true;
        }
        for (int x = r.minX() - 1; x <= r.maxX() + 1; x++) {
            for (int z = r.minZ() - 1; z <= r.maxZ() + 1; z++) {
                if (land.taken(x, z) && !land.rail(x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Site better(Site best, Spot spot, double score) {
        return best == null || score < best.score ? new Site(spot, score) : best;
    }

    /** Height of the open ground before a place in the side of a hill, or null when it is not one. */
    private Integer porch(Rect r, int turns) {
        int[] out = ObraGrid.STEP[turns];
        int[] heights = new int[PORCH * (r.maxX() - r.minX() + 1)];
        int n = 0;
        for (int far = 1; far <= PORCH; far++) {
            for (int side = 0; side <= r.maxX() - r.minX(); side++) {
                int x = out[0] == 0 ? r.minX() + side : out[0] > 0 ? r.maxX() + far : r.minX() - far;
                int z = out[1] == 0 ? r.minZ() + side : out[1] > 0 ? r.maxZ() + far : r.minZ() - far;
                if (land.water(x, z)) {
                    return null;
                }
                heights[n++] = land.surface(x, z);
            }
        }
        java.util.Arrays.sort(heights);
        int floor = heights[n / 2];
        if (heights[n - 1 - n / 6] - heights[n / 6] > UNEVEN || !reached(r, turns, floor, closed)) {
            return null;
        }
        int covered = 0;
        int hanging = 0;
        int opened = 0;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                int over = land.surface(x, z) - floor;
                covered += over >= COVER ? 1 : 0;
                hanging += over < -2 ? 1 : 0;
                opened += over > 1 && over <= HIGH + ObraTerraform.ROOF ? 1 : 0;
            }
        }
        int all = (r.maxX() - r.minX() + 1) * (r.maxZ() - r.minZ() + 1);
        return covered * 2 >= all && hanging * 10 <= all && opened * 2 <= all ? floor : null;
    }

    private int facing(int x, int z) {
        int dx = cx - x;
        int dz = cz - z;
        return Math.abs(dx) > Math.abs(dz) ? dx > 0 ? 1 : 3 : dz > 0 ? 2 : 0;
    }

    /** Wide ones first, then the common size along the streets, then lamps wherever there is room for them. */
    private Map<Piece, Spot> rows(List<Piece> going) {
        Map<Piece, Spot> out = new LinkedHashMap<>();
        List<Piece> common = going.stream().filter(p -> p.radius <= HALF && p.radius > 1).toList();
        double most = -Double.MAX_VALUE;
        int chosen = 0;
        for (origin = 0; origin < BLOCK; origin++) {
            double worth = net().stream().mapToDouble(c -> 10 - c.spread - Math.abs(c.spot.y() - height) * 0.5).sum();
            if (worth > most) {
                most = worth;
                chosen = origin;
            }
        }
        origin = chosen;
        for (Piece p : going.stream().filter(p -> p.radius > HALF).toList()) {
            List<Cell> net = net();
            Cell best = wide(p).stream().min(Comparator.comparingDouble(c -> c.spread * 2
                    + Math.hypot(c.spot.x() - p.at.x(), c.spot.z() - p.at.z()) * 0.2
                    + Math.abs(c.spot.y() - height) * 0.5 + net.stream().filter(n -> touch(p.rect(c.spot).grow(1),
                    square(n.spot, HALF))).count() * 3)).orElse(null);
            out.put(p, best == null ? null : best.spot);
            if (best != null) {
                kept.add(p.rect(best.spot).grow(1));
            }
        }
        assign(common, net(), out);
        for (Piece p : going) {
            if (p.radius <= 1 || out.get(p) == null) {
                out.put(p, near(p));
            }
        }
        return out;
    }

    private static Rect square(Spot at, int radius) {
        return new Rect(at.x() - radius, at.z() - radius, at.x() + radius, at.z() + radius);
    }

    /** Middle of a row; even rows look south and odd ones north, over the street between them. */
    private int row(int number) {
        return cz - radius - BLOCK + origin + Math.floorDiv(number, 2) * BLOCK + Math.floorMod(number, 2) * ACROSS;
    }

    /** Places side by side in every row. */
    private List<Cell> net() {
        List<Cell> cells = new ArrayList<>();
        for (int n = 0; row(n) <= cz + radius; n++) {
            for (int x = cx - radius + HALF; x <= cx + radius - HALF; x++) {
                Spot spot = new Spot(x, 0, row(n), n % 2 == 0 ? 2 : 0);
                Cell cell = cell(square(spot, HALF), spot, GENTLE, 30);
                if (cell != null) {
                    cells.add(cell);
                    x += 2 * HALF + 1; // one free column between neighbours
                }
            }
        }
        return cells;
    }

    private Cell cell(Rect r, Spot spot, int gentle, int water) {
        if (!fits(r)) {
            return null;
        }
        ObraTerrain.Fit fit = land.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
        return fit.spread() > gentle || fit.water() > water || !reached(r, spot.turns(), fit.level())
                || earth(r, fit.level()) > LEVEL || steep(r) ? null
                : new Cell(new Spot(spot.x(), fit.level() + 1, spot.z(), spot.turns()), fit.spread());
    }

    /** Places for something wider, with its front in line with its row. */
    private List<Cell> wide(Piece p) {
        List<Cell> out = new ArrayList<>();
        int over = p.radius - HALF;
        for (int n = 0; row(n) <= cz + radius; n++) {
            for (int x = cx - radius + p.radius; x <= cx + radius - p.radius; x++) {
                Spot spot = n % 2 == 0 ? new Spot(x, 0, row(n) - over, 2) : new Spot(x, 0, row(n) + over, 0);
                Cell cell = cell(p.rect(spot), spot, STEEP, 40);
                if (cell != null) {
                    out.add(cell);
                }
            }
        }
        return out;
    }

    /** Same trade together, close to where they are, on the most level places. */
    private void assign(List<Piece> common, List<Cell> net, Map<Piece, Spot> out) {
        Map<Piece, Cell> at = new LinkedHashMap<>();
        Set<Cell> free = new LinkedHashSet<>(net);
        for (Piece p : common.stream().sorted(Comparator.comparing(Piece::group).thenComparing(Piece::id)).toList()) {
            Cell c = free.stream().min(Comparator.comparingDouble(o -> cost(p, o, null))).orElse(null);
            if (c == null) {
                out.put(p, null);
            } else {
                free.remove(c);
                at.put(p, c);
            }
        }
        List<Piece> placed = new ArrayList<>(at.keySet());
        boolean changed = true;
        for (int round = 0; round < 12 && changed; round++) {
            changed = false;
            Map<String, double[]> middle = new HashMap<>();
            at.forEach((p, c) -> {
                double[] m = middle.computeIfAbsent(p.group, k -> new double[3]);
                m[0] += c.spot.x();
                m[1] += c.spot.z();
                m[2]++;
            });
            for (int i = 0; i < placed.size(); i++) {
                Piece p = placed.get(i);
                for (int j = i + 1; j < placed.size(); j++) {
                    Piece q = placed.get(j);
                    Cell a = at.get(p);
                    Cell b = at.get(q);
                    if (cost(p, b, middle) + cost(q, a, middle) < cost(p, a, middle) + cost(q, b, middle) - 0.01) {
                        at.put(p, b);
                        at.put(q, a);
                        changed = true;
                    }
                }
                for (Cell c : List.copyOf(free)) {
                    if (cost(p, c, middle) < cost(p, at.get(p), middle) - 0.01) {
                        free.remove(c);
                        free.add(at.put(p, c));
                        changed = true;
                    }
                }
            }
        }
        at.forEach((p, c) -> { // smaller ones come forward to the street
            int back = c.spot.turns() == 2 ? HALF - p.radius : p.radius - HALF;
            int turns = c.spot.turns();
            int sx = c.spot.x();
            int sz = c.spot.z() + back;
            if (!streetColumns.isEmpty()) {
                Rect r = square(new Spot(sx, c.spot.y(), sz, turns), p.radius);
                if (!facesStreet(r, turns)) {
                    if (facesStreet(r, 1)) {
                        turns = 1;
                    } else if (facesStreet(r, 3)) {
                        turns = 3;
                    }
                }
            }
            Spot spot = new Spot(sx, c.spot.y(), sz, turns);
            out.put(p, spot);
            kept.add(p.rect(spot).grow(1));
        });
    }

    private boolean facesStreet(Rect r, int turns) {
        int[] front = ObraGrid.STEP[Math.floorMod(turns, 4)];
        int fxBase = (r.minX() + r.maxX()) / 2 + front[0] * ((r.maxX() - r.minX()) / 2);
        int fzBase = (r.minZ() + r.maxZ()) / 2 + front[1] * ((r.maxZ() - r.minZ()) / 2);
        for (int d = 1; d <= 4; d++) {
            if (streetColumns.contains(ObraTerraform.columnKey(fxBase + front[0] * d, fzBase + front[1] * d))) {
                return true;
            }
        }
        return false;
    }

    private double cost(Piece p, Cell c, Map<String, double[]> middle) {
        double[] m = middle == null ? null : middle.get(p.group);
        return c.spread * 1.5 + Math.hypot(c.spot.x() - p.at.x(), c.spot.z() - p.at.z()) * 0.2
                + (m == null ? 0 : Math.hypot(c.spot.x() - m[0] / m[2], c.spot.z() - m[1] / m[2]) * 0.6)
                + Math.max(0, Math.abs(c.spot.y() - height) - 6) * 1.2 + Math.hypot(c.spot.x() - cx, c.spot.z() - cz) * 0.05;
    }

    // ---- in which order -----------------------------------------------------

    /**
     * Nobody moves onto a place that is still in use. When buildings wait for each other in a circle, one of them
     * spends the meantime on a free spot.
     */
    private List<Step> order(Map<Piece, Spot> to, List<Rect> works) {
        Map<Piece, Spot> now = new LinkedHashMap<>();
        pieces.forEach(p -> now.put(p, p.at));
        Map<Piece, Spot> left = new LinkedHashMap<>();
        to.forEach((p, spot) -> {
            if (spot != null && !(spot.x() == p.at.x() && spot.z() == p.at.z())) {
                left.put(p, spot);
            }
        });
        List<Step> steps = new ArrayList<>();
        Set<Piece> parked = new HashSet<>();
        while (!left.isEmpty()) {
            Piece ready = left.keySet().stream().filter(p -> clear(p, left.get(p), now)).findFirst().orElse(null);
            if (ready != null) {
                Spot spot = left.remove(ready);
                steps.add(new Step(ready, spot, inside.contains(spot)));
                now.put(ready, spot);
                continue;
            }
            Step aside = left.keySet().stream().filter(p -> !parked.contains(p)).sorted(Comparator.comparingInt(
                    p -> p.radius)).map(p -> new Step(p, park(p, now, left, works), false)).filter(s -> s.to != null).findFirst()
                    .orElse(null);
            if (aside == null) {
                break;
            }
            parked.add(aside.piece);
            steps.add(aside);
            now.put(aside.piece, aside.to);
        }
        return steps;
    }

    private boolean clear(Piece p, Spot spot, Map<Piece, Spot> now) {
        Rect self = p.rect(spot);
        Rect r = self.grow(1);
        return now.entrySet().stream().noneMatch(e -> touch(e.getKey() == p ? self : r, e.getKey().rect(e.getValue())));
    }

    private Spot park(Piece p, Map<Piece, Spot> now, Map<Piece, Spot> left, List<Rect> works) {
        Rect spawn = new Rect(cx - SPAWN_KEEP, cz - SPAWN_KEEP, cx + SPAWN_KEEP, cz + SPAWN_KEEP);
        Spot best = null;
        double least = Double.MAX_VALUE;
        for (int x = cx - radius; x <= cx + radius; x += 2) {
            for (int z = cz - radius; z <= cz + radius; z += 2) {
                Spot spot = new Spot(x, 0, z, p.at.turns());
                Rect r = p.rect(spot);
                if (r.minX() < cx - radius || r.maxX() > cx + radius || r.minZ() < cz - radius
                        || r.maxZ() > cz + radius || touch(r, spawn)
                        || land.takenIn(r.minX() - 1, r.minZ() - 1, r.maxX() + 1, r.maxZ() + 1) > 0 || !clear(p, spot, now)
                        || works.stream().anyMatch(w -> touch(r, w))
                        || left.entrySet().stream().anyMatch(e -> e.getKey() != p
                        && touch(r, e.getKey().rect(e.getValue()).grow(1)))) {
                    continue;
                }
                ObraTerrain.Fit fit = land.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                int climb = Math.abs(fit.level() - (p.at.y() - 1));
                if (fit.spread() > PARK_SPREAD || climb > PARK_CLIMB) {
                    continue;
                }
                double score = fit.spread() * 3 + fit.water() * 0.3 + Math.abs(fit.level() + 1 - height) * 0.5
                        + climb * 0.4;
                if (score < least) {
                    least = score;
                    best = new Spot(x, fit.level() + 1, z, p.at.turns());
                }
            }
        }
        return best;
    }

    /** Reuses the deadlock-free ordering/parking logic for external planners such as {@link ObraMasterPlan}. */
    static List<Step> orderSteps(List<Piece> pieces, Map<Piece, Spot> to, List<Rect> works, Set<Spot> insideSpots,
                                 ObraTerrain land, int cx, int cz, int radius) {
        ObraPlanner planner = new ObraPlanner(land, cx, cz, radius, pieces);
        if (insideSpots != null) {
            planner.inside.addAll(insideSpots);
        }
        return planner.order(to, works);
    }

    static boolean touch(Rect a, Rect b) {
        return a.minX() <= b.maxX() && b.minX() <= a.maxX() && a.minZ() <= b.maxZ() && b.minZ() <= a.maxZ();
    }
}
