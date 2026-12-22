package dev.daniel730.rpgserver.tracker;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Leads one player to a place. It keeps the way it found and makes it longer from its end, instead of
 * choosing again at every step: that would lead back and forth below a cliff that has to be gone around.
 */
final class Guide {

    /** Blocks between two points, and how far ahead they go. */
    static final double SPACING = 1.5;
    static final double LENGTH = 24;

    /** Cells searched per call, few enough for the main thread. */
    private static final int CELLS = 500;
    /** With less than this ahead, the way is made longer. */
    private static final double AHEAD = 40;
    /** Somebody this close to a point of the way is on it; farther than the other, lost. */
    private static final double ON_WAY = 1.5;
    private static final double LOST = 6;
    /** Calls to wait after a search that led nowhere. */
    private static final int REST = 10;
    private static final double NOWHERE = 3;

    private final Supplier<TrailPath.Ground> ground;
    private final Vector to;
    private List<Vector> way = List.of();
    private TrailPath search;
    private boolean longer;
    private boolean stuck;
    private int rest;

    /** The ground is asked for again at each search, so that it can remember blocks during one. */
    Guide(Supplier<TrailPath.Ground> ground, Vector to) {
        this.ground = ground;
        this.to = to;
    }

    /** Points on the ground ahead of a player with their feet here, nearest first. */
    List<Vector> ahead(Vector at, double length, double spacing) {
        int here = nearest(at);
        if (here < 0) {
            if (search == null || longer || search.from().distance(at) > LOST) {
                begin(at, false);
            }
        } else {
            way = way.subList(here, way.size());
            if (search == null && !TrailPath.beside(way.getLast(), to) && length(way) < AHEAD && rest-- <= 0) {
                begin(way.getLast(), true);
            }
        }
        List<Vector> found = search == null ? null : search.search(CELLS);
        if (found != null) {
            search = null;
            stuck = length(found) < NOWHERE;
            rest = stuck ? REST : 0;
            if (longer) {
                List<Vector> joined = new ArrayList<>(way);
                joined.addAll(found);
                way = joined;
            } else {
                way = found;
            }
        }
        return spread(way, length, spacing);
    }

    /** Nobody can walk to the target from here, such as from the bottom of a hole. */
    boolean noWay() {
        return stuck && length(way) < NOWHERE;
    }

    private void begin(Vector from, boolean fromEnd) {
        search = new TrailPath(ground.get(), from, to,
                stuck ? TrailPath.LAST_RESORT_DROP : TrailPath.SAFE_DROP);
        longer = fromEnd;
    }

    /** Where on the way the player is, as far along as possible, or -1. */
    private int nearest(Vector at) {
        int best = -1;
        double closest = LOST;
        for (int i = way.size() - 1; i >= 0; i--) {
            double distance = way.get(i).distance(at);
            if (distance < closest) {
                closest = distance;
                best = i;
            } else if (closest <= ON_WAY) {
                return best;
            }
        }
        return best;
    }

    private static double flat(Vector a, Vector b) {
        return Math.hypot(b.getX() - a.getX(), b.getZ() - a.getZ());
    }

    private static double length(List<Vector> way) {
        double sum = 0;
        for (int i = 1; i < way.size(); i++) {
            sum += flat(way.get(i - 1), way.get(i));
        }
        return sum;
    }

    /** Even points along the way, without the one under the player's feet. */
    private static List<Vector> spread(List<Vector> way, double length, double spacing) {
        List<Vector> out = new ArrayList<>();
        double walked = 0;
        double next = spacing;
        for (int i = 1; i < way.size() && next <= length + 1e-6; i++) {
            Vector a = way.get(i - 1);
            Vector b = way.get(i);
            double part = flat(a, b);
            while (part > 0 && next <= walked + part + 1e-6 && next <= length + 1e-6) {
                double t = Math.min(1, (next - walked) / part);
                Vector at = new Vector(a.getX() + (b.getX() - a.getX()) * t, b.getY(),
                        a.getZ() + (b.getZ() - a.getZ()) * t);
                if (at.getBlockX() == a.getBlockX() && at.getBlockZ() == a.getBlockZ()) {
                    at.setY(a.getY());
                }
                out.add(at);
                next += spacing;
            }
            walked += part;
        }
        return out;
    }
}
