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
 * neighbours by trade. Houses on steep ground stay, because rows do not climb hills. It only reads the terrain, so it
 * can run away from the main thread.
 */
final class ObraPlanner {

    /** Free columns between two buildings in a row and across a street. */
    static final int STREET = 3;
    private static final int GENTLE = 8;       // height difference that a building in a row may have under it
    private static final int STEEP = 14;       // the same for a wide building
    private static final int AROUND = 6;       // ground that the hill needs to come down to the house
    private static final int SCAR = 9;          // how much higher or lower the ground may be there
    private static final int HALF = 4;         // most buildings are nine wide
    private static final int ACROSS = 2 * HALF + 1 + STREET;
    private static final int BLOCK = ACROSS + 2 * HALF + 2;   // two rows back to back share one free column
    private static final int[] TRIES = {8, 4, 4};             // places compared for each big work, largest first
    private static final double HOMELESS = 60;
    private static final double CUT_OFF = 25;  // nobody walks up there from the middle of the town
    private static final int MOST_YIELDING = 60; // more than two towers and what lies around
    private static final int CORNER = 4;       // columns of a wall that a great work may have right next to it
    private static final int STEP = 2;         // height that a road climbs from one block to the next

    /** A finished building: half its width, its trade, where it stands. */
    record Piece(String id, int radius, String group, Spot at) {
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

    record Step(Piece piece, Spot to) {
    }

    /** {@code steps} in the order they can be made: every place is free when its turn comes. */
    record Plan(Map<String, Spot> lots, List<Step> steps, List<String> without) {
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
    private List<Rect> kept = new ArrayList<>();
    private Set<String> evicted = Set.of();
    private Set<Long> yielding = Set.of();
    private Set<Long> fence = Set.of();
    private int origin;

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
        this.walked = walk();
    }

    /** These buildings stand where they must not, such as on the way of a wall, and always move. */
    ObraPlanner evict(Set<String> ids) {
        evicted = Set.copyOf(ids);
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

    /** Everywhere a road from the middle of the town can go. */
    private Set<Long> walk() {
        Set<Long> seen = new HashSet<>();
        Deque<int[]> queue = new ArrayDeque<>();
        for (int d = 0; d <= radius / 2 && queue.isEmpty(); d++) {
            for (int x = cx - d; x <= cx + d; x++) {
                for (int z = cz - d; z <= cz + d; z++) {
                    if (!land.taken(x, z) && seen.add(ObraTerraform.columnKey(x, z))) {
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
                if (!land.taken(x, z) && Math.abs(land.surface(x, z) - land.surface(at[0], at[1])) <= STEP
                        && seen.add(ObraTerraform.columnKey(x, z))) {
                    queue.add(new int[]{x, z});
                }
            }
        }
        return seen;
    }

    /** A road gets to the front of the rectangle. */
    private boolean reached(Rect r, int turns) {
        int[] front = ObraGrid.STEP[Math.floorMod(turns, 4)];
        int x = (r.minX() + r.maxX()) / 2 + front[0] * ((r.maxX() - r.minX()) / 2 + 3);
        int z = (r.minZ() + r.maxZ()) / 2 + front[1] * ((r.maxZ() - r.minZ()) / 2 + 3);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (walked.contains(ObraTerraform.columnKey(x + dx, z + dz))) {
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
        Draft best = draft(largest, 0, new LinkedHashMap<>(), 0, tidy);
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
            kept.add(lot.rect(c.spot).grow(STREET - 1));
            Map<String, Spot> with = new LinkedHashMap<>(places);
            with.put(lot.category, c.spot);
            Draft one = draft(lots, next + 1, with, cost + c.score, tidy);
            if (best == null || one.cost < best.cost) {
                best = one;
            }
        }
        kept = before;
        if (best != null) {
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
            if (evicted.contains(p.id) || before.stream().anyMatch(r -> touch(r, p.rect(p.at))) || tidy && !steep(p)) {
                going.add(p);
            } else {
                kept.add(p.rect(p.at).grow(1));
            }
        }
        Map<Piece, Spot> to = tidy ? rows(going) : closest(going);
        List<String> without = new ArrayList<>();
        double total = cost;
        for (Piece p : going) {
            Spot spot = to.get(p);
            if (spot == null) {
                without.add(p.id);
                total += HOMELESS;
            } else {
                total += (reached(p.rect(spot), spot.turns()) ? 0 : CUT_OFF / 2) + (steep(p.rect(spot)) ? CUT_OFF / 2 : 0) + Math.max(0, Math.abs(spot.y() - height) - 6) * 0.8 + (spot.x() == p.at.x() && spot.z() == p.at.z() ? 0 : 1.5);
            }
        }
        kept = before;
        return new Draft(places, to, without, total);
    }

    // ---- big works ----------------------------------------------------------

    private record Candidate(Spot spot, double score) {
    }

    private List<Candidate> room(Lot lot, int count) {
        List<Candidate> found = new ArrayList<>();
        int step = lot.standing() ? 1 : 2; // what stands already gets every chance
        for (int x = cx - radius; x <= cx + radius; x += step) {
            for (int z = cz - radius; z <= cz + radius; z += step) {
                int turns = facing(x, z);
                Rect r = lot.rect(new Spot(x, 0, z, turns)).grow(lot.standing() ? 0 : 1);
                int out = Math.max(Math.max(cx - r.minX(), r.maxX() - cx), Math.max(cz - r.minZ(), r.maxZ() - cz))
                        - radius;
                if (out > lot.out || kept.stream().anyMatch(k -> touch(k, r))
                        || blocked(lot, r)) {
                    continue;
                }
                ObraTerrain.Fit fit = land.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                if (fit.spread() > ObraTerraform.MAX_SPREAD) {
                    continue;
                }
                long moved = pieces.stream().filter(p -> touch(r, p.rect(p.at))).count();
                found.add(new Candidate(new Spot(x, fit.level() + 1, z, turns), fit.spread() * 2 + fit.water() * 0.6
                        + moved * 1.5 + (reached(r, turns) ? 0 : CUT_OFF) + Math.max(0, out) * 0.35 + Math.abs(fit.level() + 1 - height) * 0.7
                        + Math.hypot(cx - x, cz - z) * 0.1));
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
        for (Piece p : going.stream().sorted(Comparator.comparingInt(q -> -q.radius)).toList()) {
            out.put(p, near(p));
        }
        return out;
    }

    /** The best free place anywhere, for one building. */
    private Spot near(Piece p) {
        if (p.radius <= 1 && !evicted.contains(p.id) && kept.stream().noneMatch(k -> touch(k.grow(-1), p.rect(p.at)))) {
            return p.at; // a lamp may lean on its neighbours
        }
        Spot best = null;
        double least = Double.MAX_VALUE;
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                double far = Math.hypot(x - p.at.x(), z - p.at.z()) * 0.3;
                int turns = facing(x, z);
                Rect r = p.rect(new Spot(x, 0, z, turns));
                if (far >= least || !fits(r)) {
                    continue;
                }
                ObraTerrain.Fit fit = land.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                double score = far + (reached(r, turns) ? 0 : CUT_OFF) + (steep(r) ? CUT_OFF : 0) + fit.spread() * 2 + fit.water() * 0.5 + Math.abs(fit.level() + 1 - height) * 0.5;
                if (fit.spread() <= ObraTerraform.MAX_SPREAD && score < least) {
                    least = score;
                    best = new Spot(x, fit.level() + 1, z, turns);
                }
            }
        }
        if (best != null) {
            kept.add(p.rect(best).grow(1));
        }
        return best;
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
        return fit.spread() > gentle || fit.water() > water || !reached(r, spot.turns()) || steep(r) ? null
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
            Spot spot = new Spot(c.spot.x(), c.spot.y(), c.spot.z() + back, c.spot.turns());
            out.put(p, spot);
            kept.add(p.rect(spot).grow(1));
        });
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
                steps.add(new Step(ready, spot));
                now.put(ready, spot);
                continue;
            }
            Step aside = left.keySet().stream().filter(p -> !parked.contains(p)).sorted(Comparator.comparingInt(
                    p -> p.radius)).map(p -> new Step(p, park(p, now, left, works))).filter(s -> s.to != null).findFirst()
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
        Rect r = p.rect(spot).grow(1);
        return now.entrySet().stream().noneMatch(e -> touch(r, e.getKey().rect(e.getValue())));
    }

    private Spot park(Piece p, Map<Piece, Spot> now, Map<Piece, Spot> left, List<Rect> works) {
        Spot best = null;
        double least = Double.MAX_VALUE;
        for (int x = cx - radius; x <= cx + radius; x += 2) {
            for (int z = cz - radius; z <= cz + radius; z += 2) {
                Spot spot = new Spot(x, 0, z, p.at.turns());
                Rect r = p.rect(spot);
                if (r.minX() < cx - radius || r.maxX() > cx + radius || r.minZ() < cz - radius
                        || r.maxZ() > cz + radius
                        || land.takenIn(r.minX() - 1, r.minZ() - 1, r.maxX() + 1, r.maxZ() + 1) > 0 || !clear(p, spot, now)
                        || works.stream().anyMatch(w -> touch(r, w))
                        || left.entrySet().stream().anyMatch(e -> e.getKey() != p
                        && touch(r, e.getKey().rect(e.getValue()).grow(1)))) {
                    continue;
                }
                ObraTerrain.Fit fit = land.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                double score = fit.spread() * 3 + fit.water() * 0.3 + Math.abs(fit.level() + 1 - height) * 0.5;
                if (fit.spread() <= GENTLE && score < least) {
                    least = score;
                    best = new Spot(x, fit.level() + 1, z, p.at.turns());
                }
            }
        }
        return best;
    }

    static boolean touch(Rect a, Rect b) {
        return a.minX() <= b.maxX() && b.minX() <= a.maxX() && a.minZ() <= b.maxZ() && b.minZ() <= a.maxZ();
    }
}
