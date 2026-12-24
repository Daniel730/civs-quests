package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.hook.CivsHook.GrowthHome;
import dev.daniel730.rpgserver.hook.CivsHook.GrowthNeed;
import dev.daniel730.rpgserver.hook.CivsHook.GrowthNeeds;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.Terrace;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Ground that a town keeps for the Civs buildings it has to get before it becomes the next type. Nothing of it is
 * written down: which ready plot waits for which building follows from what the town still misses. Pure.
 */
final class ObraNeeds {

    /** Goes before the names of these in the list of the lots that the owner let go. */
    static final String MARK = "civs:";
    static final String HOMES = "casas";
    private static final int MOST_HOMES = 4; // at a time; the rest of the town stays free for other things
    private static final int WIDEST_HOME = 15;

    /**
     * One building, on one plot. {@code types}: every type that will do; {@code least}: side of the smallest of them,
     * for when there is no plot of the {@code side} that suits most.
     */
    record Need(String key, String name, int side, int least, Set<String> types) {
    }

    /** Which plot, by its id, waits for which building, and the buildings that have none. */
    record Kept(Map<Integer, Need> plots, List<Need> open) {
        static final Kept NONE = new Kept(Map.of(), List.of());

        boolean holds(Terrace t) {
            return plots.containsKey(t.id());
        }

        /** The plot waits for something else than a building of this type. */
        boolean refuses(Terrace t, String type) {
            return holds(t) && !plots.get(t.id()).types().contains(type);
        }
    }

    private ObraNeeds() {
    }

    /**
     * Buildings that need ground, in the order in which they get it: what Civs asks for, the widest first, and then
     * homes for the residents that are missing. {@code coming}: types of the buildings being made right now.
     */
    static List<Need> of(GrowthNeeds town, Collection<String> coming, Predicate<String> released) {
        if (town == null) {
            return List.of();
        }
        List<Need> out = new ArrayList<>();
        List<String> left = new ArrayList<>(coming);
        for (GrowthNeed n : town.buildings()) {
            int count = n.count();
            for (String type : List.copyOf(left)) {
                if (count > 0 && n.types().contains(type)) {
                    left.remove(type);
                    count--;
                }
            }
            if (n.replaces() == null && !n.sizes().isEmpty() && !released.test(MARK + n.key())) {
                out.addAll(Collections.nCopies(count, new Need(n.key(), n.name(), side(n.sizes()),
                        Collections.min(n.sizes()), n.types())));
            }
        }
        out.sort(Comparator.comparingInt(n -> -n.side()));
        Map<String, Integer> beds = town.homes().stream().collect(Collectors.toMap(GrowthHome::key, GrowthHome::beds,
                Math::max));
        int residents = town.residents() - coming.stream().mapToInt(t -> beds.getOrDefault(t, 0)).sum();
        GrowthHome home = town.homes().stream().filter(h -> h.side() <= WIDEST_HOME)
                .max(Comparator.comparingDouble(h -> (double) h.beds() / (h.side() * h.side()))).orElse(null);
        if (home != null && residents > 0 && !released.test(MARK + HOMES)) {
            int homes = Math.min(MOST_HOMES, Math.ceilDiv(residents, home.beds()));
            out.addAll(Collections.nCopies(homes, new Need(HOMES, home.name(), home.side(), town.homes().stream()
                    .mapToInt(GrowthHome::side).min().orElse(home.side()), town.homes().stream()
                    .filter(h -> h.side() <= home.side()).map(GrowthHome::key).collect(Collectors.toSet()))));
        }
        return out;
    }

    /** Wide enough for two thirds of what the town could choose. */
    static int side(List<Integer> sizes) {
        return sizes.stream().sorted().toList().get((sizes.size() * 2 + 2) / 3 - 1);
    }

    /** Each building gets the tightest plot that is left, or else the widest of those where a smaller one fits. */
    static Kept keep(List<Need> needs, List<Terrace> plots) {
        Map<Integer, Need> out = new LinkedHashMap<>();
        List<Need> open = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (Need need : needs) {
            plots.stream().filter(t -> !used.contains(t.id()) && ObraPlots.side(t) >= need.least())
                    .min(Comparator.comparingInt((Terrace t) -> ObraPlots.side(t) >= need.side() ? ObraPlots.side(t)
                            : 1000 - ObraPlots.side(t)).thenComparingInt(Terrace::id))
                    .ifPresentOrElse(t -> {
                        used.add(t.id());
                        out.put(t.id(), need);
                    }, () -> open.add(need));
        }
        return new Kept(out, open);
    }

    /** How many of each there are, by name. */
    static Map<String, Integer> count(Collection<Need> needs) {
        Map<String, Integer> out = new LinkedHashMap<>();
        needs.forEach(n -> out.merge(n.name(), 1, Integer::sum));
        return out;
    }
}
