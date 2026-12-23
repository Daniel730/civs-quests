package dev.daniel730.rpgserver.storage;

import java.util.HashMap;
import java.util.Map;

/**
 * How much of what is on a crafting table still belongs to the chests of the town. Whatever leaves the table counts
 * as theirs first, so that a player never loses an item of their own to a chest.
 */
final class CraftLoan<K> {

    private final Map<K, Integer> owed = new HashMap<>();
    private Map<K, Integer> last = Map.of();

    /** {@code fromChests} is part of {@code table}, what is on it now. */
    void lay(Map<K, Integer> fromChests, Map<K, Integer> table) {
        owed.clear();
        owed.putAll(fromChests);
        last = Map.copyOf(table);
    }

    /** To be called between any two changes to the table. */
    Map<K, Integer> owed(Map<K, Integer> table) {
        owed.replaceAll((kind, amount) -> {
            int gone = last.getOrDefault(kind, 0) - table.getOrDefault(kind, 0);
            return gone > 0 ? Math.max(0, amount - gone) : amount;
        });
        owed.values().removeIf(amount -> amount <= 0);
        last = Map.copyOf(table);
        return Map.copyOf(owed);
    }

    void clear() {
        owed.clear();
    }
}
