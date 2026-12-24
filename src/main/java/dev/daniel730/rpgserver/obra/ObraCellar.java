package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraModel.Entry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Halls far under a building, which people reach by magic, so they may lie as deep as it takes. */
final class ObraCellar {

    /** Blocks this far under the floor of a building belong to its hall. */
    static final int DEEP = 5;
    private static final int FARTHEST = 60;

    interface Rock {
        boolean at(int x, int y, int z);
    }

    private ObraCellar() {
    }

    /**
     * Lowers what lies at {@code top} or under it to the first depth where it is all in the rock, with a block of
     * rock over and under it, or else where the fewest blocks are in the open; never under {@code bottom}. The first
     * {@code base} stages have foundations there, not a hall.
     */
    static ObraModel sink(ObraModel model, int base, int top, int bottom, Rock rock) {
        List<Entry> hall = model.stages().stream().skip(base).flatMap(List::stream).filter(e -> e.y() <= top)
                .toList();
        if (hall.isEmpty()) {
            return model;
        }
        int lowest = hall.stream().mapToInt(Entry::y).min().orElseThrow();
        Set<Entry> columns = new HashSet<>();
        hall.forEach(e -> columns.add(new Entry(e.x(), 0, e.z(), 0)));
        int height = top - lowest + 3;
        int most = Math.min(FARTHEST, lowest - 1 - bottom);
        if (most <= 0) {
            return model;
        }
        int[] open = new int[most + height]; // by depth of the layer, from one over the hall
        for (int i = 0; i < open.length; i++) {
            for (Entry c : columns) {
                open[i] += rock.at(c.x(), top + 1 - i, c.z()) ? 0 : 1;
            }
        }
        int best = 0;
        int least = Integer.MAX_VALUE;
        for (int down = 0; down < most && least > 0; down++) {
            int sum = 0;
            for (int i = 0; i < height; i++) {
                sum += open[down + i];
            }
            if (sum < least) {
                least = sum;
                best = down;
            }
        }
        int by = best;
        List<List<Entry>> stages = new ArrayList<>(model.stages());
        for (int i = base; i < stages.size(); i++) {
            stages.set(i, stages.get(i).stream()
                    .map(e -> e.y() <= top ? new Entry(e.x(), e.y() - by, e.z(), e.state()) : e).toList());
        }
        return new ObraModel(model.palette(), stages);
    }

    /** How much deeper the hall of a building on height {@code y} is than in its drawing. */
    static int depth(ObraModel built, ObraModel drawing, int y) {
        int lowest = lowest(drawing);
        return lowest > -DEEP ? 0 : Math.max(0, y + lowest - lowest(built));
    }

    private static int lowest(ObraModel model) {
        return model.stages().stream().flatMap(List::stream).mapToInt(Entry::y).min().orElse(0);
    }
}
