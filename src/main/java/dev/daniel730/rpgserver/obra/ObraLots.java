package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ground kept for the great buildings a town still needs to grow, one lot for each kind, so that the little ones
 * do not fill the ring first. The owner may let a lot go.
 */
final class ObraLots {

    /** Slopes that only terraforming takes; tried when no level place is left. */
    private static final int STEEP = ObraTerraform.MAX_SPREAD;
    /** How long a kind that fits nowhere waits before the ground is measured again. */
    private static final long RETRY = 10 * 60 * 1000L;

    /**
     * @param obra    design the lot was measured for
     * @param planned chosen by hand or by a plan of the town: it stays where it is until the owner lets it go
     */
    record Lot(String category, String obra, Spot at, Rect rect, boolean planned) {
        int width() {
            return rect.maxX() - rect.minX() + 1;
        }

        int depth() {
            return rect.maxZ() - rect.minZ() + 1;
        }
    }

    /** A design that would do, with how far from the middle of the town it may reach. */
    record Design(String obra, ObraShape shape, int reach, int tolerance) {
        int area() {
            return (shape.maxX() - shape.minX() + 1) * (shape.maxZ() - shape.minZ() + 1);
        }
    }

    private final ObraState state;
    /** When each kind of each town was last found to fit nowhere. */
    private final Map<String, Long> full = new HashMap<>();

    ObraLots(ObraState state) {
        this.state = state;
    }

    private Map<String, Lot> all(String town) {
        return state.lots.computeIfAbsent(town, k -> new LinkedHashMap<>());
    }

    /** Lots of the town for the kinds it still needs. */
    List<Lot> kept(String town, Collection<String> needed) {
        return state.lots.getOrDefault(town, Map.of()).values().stream()
                .filter(l -> needed.contains(l.category()) && !released(town, l.category())).toList();
    }

    /** Writes or replaces the lot of a kind, which counts as wanted again. */
    void keep(String town, Lot lot) {
        all(town).put(lot.category(), lot);
        state.released.getOrDefault(town, new HashSet<>()).remove(lot.category());
        full.remove(key(town, lot.category()));
        state.markDirty();
    }

    /** Lets the lot go; nothing is kept for that kind until {@link #want}. */
    void release(String town, String category) {
        all(town).remove(category);
        state.released.computeIfAbsent(town, k -> new HashSet<>()).add(category);
        state.markDirty();
    }

    void want(String town, String category) {
        state.released.getOrDefault(town, new HashSet<>()).remove(category);
        full.remove(key(town, category));
        state.markDirty();
    }

    boolean released(String town, String category) {
        return state.released.getOrDefault(town, Set.of()).contains(category);
    }

    /** No place was found for it the last time the ground was measured. */
    boolean full(String town, String category) {
        return full.containsKey(key(town, category));
    }

    /** Kinds that want a lot and have none, leaving out the ones that fitted nowhere a moment ago. */
    List<String> pending(String town, Collection<String> needed) {
        long now = System.currentTimeMillis();
        return needed.stream().filter(c -> !released(town, c) && !all(town).containsKey(c)
                && now - full.getOrDefault(key(town, c), 0L) > RETRY).toList();
    }

    /** Takes in what {@link #search} found for these kinds. */
    void found(String town, Collection<String> searched, Map<String, Lot> lots) {
        for (String category : searched) {
            Lot lot = lots.get(category);
            if (released(town, category) || all(town).containsKey(category)) {
                continue; // somebody decided while the ground was being measured
            }
            if (lot == null) {
                full.put(key(town, category), System.currentTimeMillis());
            } else {
                keep(town, lot);
            }
        }
    }

    /** Something great was placed: lots under it are measured again, except the planned ones. */
    void covered(String town, Rect by) {
        if (all(town).values().removeIf(l -> !l.planned() && overlap(l.rect(), by))) {
            state.markDirty();
        }
    }

    private static String key(String town, String category) {
        return town + "/" + category;
    }

    static boolean overlap(Rect a, Rect b) {
        return a.minX() <= b.maxX() && b.minX() <= a.maxX() && a.minZ() <= b.maxZ() && b.minZ() <= a.maxZ();
    }

    /** First lot that the rectangle touches, or null. */
    static Lot hit(Collection<Lot> lots, Rect r) {
        return lots.stream().filter(l -> overlap(l.rect(), r)).findFirst().orElse(null);
    }

    /**
     * Finds ground for each kind so that all of them fit together, the greatest first. The largest design that has
     * a level place wins, so that the smaller ones fit there too. Marks what it finds as taken in the terrain.
     */
    static Map<String, Lot> search(ObraTerrain terrain, int cx, int cz, int border,
                                   Map<String, List<Design>> kinds) {
        Map<String, Lot> out = new LinkedHashMap<>();
        kinds.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<String, List<Design>> e) ->
                -e.getValue().stream().mapToInt(Design::area).max().orElse(0))).forEach(kind -> {
                    Lot lot = place(terrain, cx, cz, border, kind.getKey(), kind.getValue());
                    if (lot != null) {
                        Rect r = lot.rect().grow(1);
                        terrain.take(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                        out.put(kind.getKey(), lot);
                    }
                });
        return out;
    }

    private static Lot place(ObraTerrain terrain, int cx, int cz, int border, String category, List<Design> designs) {
        List<Design> largest = designs.stream().sorted(Comparator.comparingInt(d -> -d.area())).toList();
        for (boolean steep : new boolean[]{false, true}) {
            for (Design d : largest) {
                int tolerance = steep ? Math.max(STEEP, d.tolerance()) : d.tolerance();
                List<Spot> spots = d.shape().suggest(terrain, cx, cz, d.reach(), border, tolerance, 1);
                if (!spots.isEmpty()) {
                    return new Lot(category, d.obra(), spots.getFirst(), d.shape().rect(spots.getFirst()), false);
                }
            }
        }
        return null;
    }
}
