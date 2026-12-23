package dev.daniel730.rpgserver.storage;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** Which item goes in each cell of a recipe when several would do. Knows nothing about the world. */
final class CraftPlanner {

    /** Some of one kind of item, from everywhere it may be taken. */
    record Stock(int amount, int max) { }

    private CraftPlanner() {
    }

    /**
     * Fills every cell with {@code times} of a single kind.
     *
     * @param cells kinds that each cell takes, as positions in {@code stock}; earlier kinds are preferred
     * @return kind for each cell, or null when there is not enough
     */
    static int[] fill(List<? extends Set<Integer>> cells, List<Stock> stock, int times) {
        int[] room = stock.stream().mapToInt(s -> s.max() < times ? 0 : s.amount() / times).toArray();
        int[] picked = new int[cells.size()];
        Arrays.fill(picked, -1);
        for (int cell = 0; cell < picked.length; cell++) {
            if (!place(cell, cells, room, picked, new boolean[room.length])) {
                return null;
            }
        }
        return picked;
    }

    /** Most times the recipe can be laid out at once; 0 when there is not enough for one. */
    static int most(List<? extends Set<Integer>> cells, List<Stock> stock) {
        int times = stock.stream().mapToInt(Stock::max).max().orElse(0);
        while (times > 0 && fill(cells, stock, times) == null) {
            times--;
        }
        return times;
    }

    /** Takes a kind with room, or one whose cell can change to another kind. */
    private static boolean place(int cell, List<? extends Set<Integer>> cells, int[] room, int[] picked,
                                 boolean[] seen) {
        for (int kind = 0; kind < room.length; kind++) {
            if (room[kind] > 0 && cells.get(cell).contains(kind)) {
                room[kind]--;
                picked[cell] = kind;
                return true;
            }
        }
        for (int kind = 0; kind < room.length; kind++) {
            if (seen[kind] || !cells.get(cell).contains(kind)) {
                continue;
            }
            seen[kind] = true;
            for (int other = 0; other < picked.length; other++) {
                if (other != cell && picked[other] == kind && place(other, cells, room, picked, seen)) {
                    picked[cell] = kind;
                    return true;
                }
            }
        }
        return false;
    }
}
