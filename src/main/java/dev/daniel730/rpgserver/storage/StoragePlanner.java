package dev.daniel730.rpgserver.storage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Decides what each chest of a storage ends up with. Knows nothing about the world, so that the rule that matters
 * most, never making or losing an item, can be tested on its own.
 *
 * <p>Chests keep their category between runs: a chest changes subject only when it is no longer needed for it.
 */
final class StoragePlanner {

    /** Some of one kind of item. {@code kind} must compare equal exactly for items that stack together. */
    record Pile<K>(K kind, int amount, int max, StorageCategory category, String order) {
        Pile<K> with(int newAmount) {
            return new Pile<>(kind, newAmount, max, category, order);
        }
    }

    enum Role {
        /** Kept in order. */
        SHELF,
        /** Only gives; what does not fit on the shelves stays. */
        SOURCE
    }

    /**
     * @param slots  slots that may be used, without the ones holding something that must not move
     * @param sign   category the players chose, or null
     * @param before category it had the last time, or null
     */
    record Unit<K>(Role role, int slots, StorageCategory sign, StorageCategory before, List<Pile<K>> piles) { }

    /** New contents of a unit, and the category of a shelf. */
    record Result<K>(StorageCategory category, List<Pile<K>> piles) { }

    private StoragePlanner() {
    }

    /** One result per unit, in the same order. */
    static <K> List<Result<K>> plan(List<Unit<K>> units) {
        Stock<K> stock = new Stock<>(units);
        List<List<Pile<K>>> out = new ArrayList<>();
        for (Unit<K> unit : units) {
            out.add(new ArrayList<>());
            if (unit.role() == Role.SHELF) {
                unit.piles().forEach(stock::add);
            }
        }
        for (int i = 0; i < units.size(); i++) {
            if (units.get(i).role() == Role.SOURCE) {
                for (Pile<K> pile : units.get(i).piles()) {
                    if (!stock.accept(pile)) {
                        out.get(i).add(pile);
                    }
                }
            }
        }

        StorageCategory[] owner = assign(units, stock);
        List<Pile<K>> homeless = new ArrayList<>();
        for (StorageCategory category : StorageCategory.values()) {
            List<Pile<K>> stacks = stock.stacks(category);
            int next = 0;
            for (boolean signed : new boolean[]{true, false}) {
                for (int i = 0; i < units.size(); i++) {
                    if (owner[i] == category && (units.get(i).sign() != null) == signed) {
                        while (next < stacks.size() && out.get(i).size() < units.get(i).slots()) {
                            out.get(i).add(stacks.get(next++));
                        }
                    }
                }
            }
            homeless.addAll(stacks.subList(next, stacks.size()));
        }
        for (Pile<K> pile : homeless) {
            out.get(roomiest(units, owner, out)).add(pile);
        }

        List<Result<K>> results = new ArrayList<>();
        for (int i = 0; i < units.size(); i++) {
            results.add(new Result<>(owner[i], List.copyOf(out.get(i))));
        }
        return results;
    }

    private static <K> StorageCategory[] assign(List<Unit<K>> units, Stock<K> stock) {
        StorageCategory[] owner = new StorageCategory[units.size()];
        TreeSet<Integer> free = new TreeSet<>();
        Map<StorageCategory, List<Integer>> had = new EnumMap<>(StorageCategory.class);
        for (int i = 0; i < units.size(); i++) {
            Unit<K> unit = units.get(i);
            if (unit.role() != Role.SHELF) {
                continue;
            }
            if (unit.sign() != null) {
                owner[i] = unit.sign();
                continue;
            }
            free.add(i);
            StorageCategory before = unit.before() != null ? unit.before() : mostly(unit.piles());
            if (before != null) {
                had.computeIfAbsent(before, c -> new ArrayList<>()).add(i);
            }
        }
        Map<StorageCategory, Integer> missing = new EnumMap<>(StorageCategory.class);
        for (StorageCategory category : StorageCategory.values()) {
            int need = stock.unsigned(category);
            List<Integer> mine = new ArrayList<>(had.getOrDefault(category, List.of()));
            // let go of the chests that are not needed, those with the least to move first
            mine.sort(Comparator.comparingInt((Integer i) -> count(units.get(i).piles(), category))
                    .thenComparingInt(i -> -i));
            int room = mine.stream().mapToInt(i -> units.get(i).slots()).sum();
            for (int i : mine) {
                if (room - units.get(i).slots() >= need) {
                    room -= units.get(i).slots();
                } else {
                    owner[i] = category;
                    free.remove(i);
                }
            }
            need -= room;
            if (need > 0) {
                missing.put(category, need);
            }
        }
        List<StorageCategory> hungry = new ArrayList<>(missing.keySet());
        hungry.sort(Comparator.comparingInt((StorageCategory c) -> -missing.get(c)).thenComparing(c -> c));
        // one chest for each category first, so that a big one does not take them all
        for (boolean first : new boolean[]{true, false}) {
            for (StorageCategory category : hungry) {
                int need = missing.get(category);
                boolean has = Arrays.asList(owner).contains(category);
                while (need > 0 && !free.isEmpty() && !(first && has)) {
                    int pick = nearest(free, owner, category);
                    free.remove(pick);
                    owner[pick] = category;
                    need -= units.get(pick).slots();
                    has = true;
                }
                missing.put(category, need);
            }
        }
        return owner;
    }

    private static int nearest(TreeSet<Integer> free, StorageCategory[] owner, StorageCategory category) {
        int best = free.first();
        int distance = Integer.MAX_VALUE;
        for (int candidate : free) {
            for (int i = 0; i < owner.length; i++) {
                if (owner[i] == category && Math.abs(i - candidate) < distance) {
                    distance = Math.abs(i - candidate);
                    best = candidate;
                }
            }
        }
        return best;
    }

    private static <K> StorageCategory mostly(List<Pile<K>> piles) {
        StorageCategory best = null;
        for (StorageCategory category : StorageCategory.values()) {
            if (count(piles, category) > (best == null ? 0 : count(piles, best))) {
                best = category;
            }
        }
        return best;
    }

    private static <K> int count(List<Pile<K>> piles, StorageCategory category) {
        return (int) piles.stream().filter(p -> p.category() == category).count();
    }

    /** Shelf for something without a place of its own: the one for other things, or else the emptiest. */
    private static <K> int roomiest(List<Unit<K>> units, StorageCategory[] owner, List<List<Pile<K>>> out) {
        int best = -1;
        int bestRoom = 0;
        for (int i = 0; i < units.size(); i++) {
            int room = units.get(i).role() == Role.SHELF ? units.get(i).slots() - out.get(i).size() : 0;
            if (room <= 0) {
                continue;
            }
            if (owner[i] == StorageCategory.OTHER) {
                return i;
            }
            if (units.get(i).sign() == null) {
                room += 1000; // the players' own signs come last
            }
            if (room > bestRoom) {
                best = i;
                bestRoom = room;
            }
        }
        if (best < 0) {
            throw new IllegalStateException("no slot left for an item that came from these chests");
        }
        return best;
    }

    /** Everything that goes on the shelves, merged by kind, and whether there is room for more. */
    private static final class Stock<K> {
        private final Map<K, Pile<K>> kinds = new LinkedHashMap<>();
        private final int[] signed = new int[StorageCategory.values().length];
        private final int[] used = new int[StorageCategory.values().length];
        private int unsignedSlots;

        Stock(Collection<Unit<K>> units) {
            for (Unit<K> unit : units) {
                if (unit.role() == Role.SHELF) {
                    if (unit.sign() == null) {
                        unsignedSlots += unit.slots();
                    } else {
                        signed[unit.sign().ordinal()] += unit.slots();
                    }
                }
            }
        }

        void add(Pile<K> pile) {
            Pile<K> now = kinds.get(pile.kind());
            int had = now == null ? 0 : now.amount();
            used[pile.category().ordinal()] += stacks(had + pile.amount(), pile.max()) - stacks(had, pile.max());
            kinds.put(pile.kind(), pile.with(had + pile.amount()));
        }

        boolean accept(Pile<K> pile) {
            Pile<K> now = kinds.get(pile.kind());
            int had = now == null ? 0 : now.amount();
            int more = stacks(had + pile.amount(), pile.max()) - stacks(had, pile.max());
            used[pile.category().ordinal()] += more;
            boolean fits = more == 0 || fits();
            used[pile.category().ordinal()] -= more;
            if (fits) {
                add(pile);
            }
            return fits;
        }

        /** True when everything has room in a chest of its category, one without a sign, or one for other things. */
        private boolean fits() {
            int over = 0;
            for (StorageCategory category : StorageCategory.values()) {
                if (category != StorageCategory.OTHER) {
                    over += unsigned(category);
                }
            }
            int other = StorageCategory.OTHER.ordinal();
            return over + used[other] <= unsignedSlots + signed[other];
        }

        int unsigned(StorageCategory category) {
            return Math.max(0, used[category.ordinal()] - signed[category.ordinal()]);
        }

        List<Pile<K>> stacks(StorageCategory category) {
            List<Pile<K>> out = new ArrayList<>();
            kinds.values().stream().filter(p -> p.category() == category)
                    .sorted(Comparator.comparing(Pile::order)).forEach(p -> {
                        for (int left = p.amount(); left > 0; left -= p.max()) {
                            out.add(p.with(Math.min(left, p.max())));
                        }
                    });
            return out;
        }

        private static int stacks(int amount, int max) {
            return (amount + max - 1) / max;
        }
    }
}
