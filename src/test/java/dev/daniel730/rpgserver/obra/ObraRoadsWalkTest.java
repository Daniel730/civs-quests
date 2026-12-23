package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Walks over whole road networks: every door joined, no wall between neighbours, nothing on top of a building. */
public class ObraRoadsWalkTest {

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    @Test
    public void roadsOfAHillTownAreOneWalkableNetwork() {
        List<String> wrong = new ArrayList<>();
        for (int seed = 0; seed < 40; seed++) {
            Random random = new Random(seed);
            ObraTerrain land = new ObraTerrain(-60, -60, 121);
            double steep = 0.15 + random.nextDouble() * 0.5;
            double turn = random.nextDouble() * Math.PI;
            for (int x = -60; x <= 60; x++) {
                for (int z = -60; z <= 60; z++) {
                    int y = 70 + (int) Math.round(steep * (x * Math.cos(turn) + z * Math.sin(turn))
                            + 3 * Math.sin(x / 9.0) + 3 * Math.cos(z / 7.0));
                    land.set(x, z, y, y, false);
                }
            }
            Map<Point, ObraPather.Style> doors = new LinkedHashMap<>();
            for (int i = 0; i < 14; i++) {
                int x = random.nextInt(80) - 40;
                int z = random.nextInt(80) - 40;
                if (Math.abs(x) < 9 && Math.abs(z) < 12 || land.takenIn(x - 8, z - 8, x + 8, z + 8) > 0) {
                    continue;
                }
                land.take(x - 4, z - 4, x + 4, z + 4);
                doors.put(new Point(x, z - 6), ObraPather.Style.VILLAGE);
            }
            try {
                check("seed " + seed, land, doors);
            } catch (AssertionError e) {
                wrong.add(e.getMessage());
            }
        }
        assertTrue(wrong.size() + " of 40 towns: " + String.join("; ", wrong), wrong.isEmpty());
    }

    private static void check(String name, ObraTerrain land, Map<Point, ObraPather.Style> doors) {
        ObraTerrain before = land.copy();
        List<Point> unreached = new ArrayList<>();
        Map<Pos, String> blocks = ObraPather.network(land, List.of(new Point(0, 0)), doors, 180, true, unreached).blocks();
        assertTrue(name + " unreached " + unreached, unreached.isEmpty());
        Map<Point, Integer> top = new HashMap<>();
        Set<Point> rails = new HashSet<>();
        blocks.forEach((p, state) -> {
            String block = ObraGrid.name(state);
            Point at = new Point(p.x(), p.z());
            if (block.endsWith("_fence") || block.endsWith("_wall")) {
                rails.add(at);
            } else if (!state.equals(ObraGrid.AIR) && !ObraPather.step(state)) {
                top.merge(at, p.y(), Math::max);
            }
        });
        top.keySet().removeAll(rails);
        top.keySet().forEach(p -> assertTrue(name + " over a building at " + p, !before.taken(p.x(), p.z())));
        Point first = top.keySet().iterator().next();
        List<Point> walk = new ArrayList<>(List.of(first));
        Set<Point> seen = new HashSet<>(walk);
        for (int i = 0; i < walk.size(); i++) {
            for (int[] d : DIRS) {
                Point n = new Point(walk.get(i).x() + d[0], walk.get(i).z() + d[1]);
                if (top.containsKey(n) && Math.abs(top.get(n) - top.get(walk.get(i))) <= 1 && seen.add(n)) {
                    walk.add(n);
                }
            }
        }
        assertEquals(name + " roads that do not join", top.size(), walk.size());
    }
}
