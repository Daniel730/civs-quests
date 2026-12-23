package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What Civs asks of one kind of building: the block that marks it and the blocks that have to be found
 * in the box around it. Block names are lower case, without "minecraft:".
 */
record CivsSpec(String key, String icon, int radius, int radiusY, List<Need> needs) {

    /** {@code amount} blocks, any mix of the accepted ones. */
    record Need(Set<String> any, int amount) {
        boolean accepts(String block) {
            return any.contains(block);
        }
    }

    boolean asks(String block) {
        return needs.stream().anyMatch(n -> n.accepts(block));
    }

    int amount(String block) {
        return needs.stream().filter(n -> n.accepts(block)).mapToInt(Need::amount).sum();
    }

    /** The need that falls short, or shorter, once the block at {@code gone} is taken out; null when none does. */
    Need shortWithout(Map<Pos, String> blocks, int centerY, Pos gone) {
        String name = ObraGrid.name(blocks.getOrDefault(gone, ObraGrid.AIR));
        if (!asks(name)) {
            return null;
        }
        Map<Pos, String> rest = new HashMap<>(blocks);
        rest.remove(gone);
        List<Need> before = missing(blocks, centerY);
        List<Need> after = missing(rest, centerY);
        if (total(after) <= total(before)) {
            return null;
        }
        return after.stream().filter(n -> n.accepts(name)).findFirst().orElse(null);
    }

    private static int total(List<Need> needs) {
        return needs.stream().mapToInt(Need::amount).sum();
    }

    /** Needs still missing around {@code centerY} in any of the four directions the building may face. */
    List<Need> missing(Map<Pos, String> blocks, int centerY) {
        List<Need> missing = List.of();
        for (int turns = 0; turns < 4 && missing.isEmpty(); turns++) {
            missing = missing(blocks, centerY, turns);
        }
        return missing;
    }

    /**
     * Counted the way Civs does: blocks are read by x, y and z, and each one goes to the first need that still
     * wants it, so the direction may change the result.
     */
    private List<Need> missing(Map<Pos, String> blocks, int centerY, int turns) {
        List<int[]> left = new ArrayList<>();
        for (int i = 0; i < needs.size(); i++) {
            left.add(new int[]{i, needs.get(i).amount});
        }
        for (int x = -radius; x <= radius && !left.isEmpty(); x++) {
            for (int y = centerY - radiusY; y <= centerY + radiusY; y++) {
                for (int z = -radius; z <= radius; z++) {
                    String state = blocks.get(switch (turns) {
                        case 1 -> new Pos(z, y, -x);
                        case 2 -> new Pos(-x, y, -z);
                        case 3 -> new Pos(-z, y, x);
                        default -> new Pos(x, y, z);
                    });
                    if (state == null) {
                        continue;
                    }
                    String name = ObraGrid.name(state);
                    for (Iterator<int[]> it = left.iterator(); it.hasNext(); ) {
                        int[] need = it.next();
                        if (needs.get(need[0]).accepts(name)) {
                            if (--need[1] <= 0) {
                                it.remove();
                            }
                            break;
                        }
                    }
                }
            }
        }
        return left.stream().map(n -> new Need(needs.get(n[0]).any, n[1])).toList();
    }
}
