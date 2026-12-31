package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;

/** Nobody should have to break a wall to get to the chests of a farm. */
public class CivsFarmEntranceTest {

    private static final int PLANS = 4;
    private static final List<String> OPEN = List.of("_door", "_fence_gate", "_carpet", "torch", "_button",
            "_pressure_plate", "_sign", "_banner", "ladder", "vine", "rail", "wheat", "carrots", "potatoes",
            "beetroots", "_sapling", "_tulip", "poppy", "dandelion", "cornflower", "allium", "azure_bluet",
            "oxeye_daisy", "lily_of_the_valley", "short_grass", "fern", "sugar_cane", "sweet_berry_bush",
            "redstone_wire", "tripwire", "lever", "water", "cobweb", "bush", "petals", "_mushroom", "_fungus",
            "_roots", "nether_wart", "tall_grass", "_stem", "sunflower", "lilac", "peony", "wither_rose", "torchflower",
            "orchid");

    @Test
    public void chestsOfClosedFarmsCanBeReachedOnFoot() throws Exception {
        List<CivsLook> looks = List.copyOf(CivsArchitectTest.looks().values());
        Map<String, List<String>> failures = new TreeMap<>();
        for (CivsSpec spec : CivsArchitectTest.types()) {
            if (!CivsGrounds.isEnclosedMobFarm(spec.key())) {
                continue;
            }
            for (CivsStyle style : CivsStyle.values()) {
                for (int plan = 0; plan < PLANS; plan++) {
                    CivsArchitect.Design d = CivsArchitect.draw(spec, style, looks.get(plan % looks.size()), plan);
                    Map<Pos, String> blocks = d.model().blocks();
                    Set<Pos> walked = walk(blocks, spec.radius() + 2);
                    for (Map.Entry<Pos, String> e : blocks.entrySet()) {
                        if (ObraGrid.name(e.getValue()).equals("chest") && !within(walked, e.getKey())) {
                            failures.computeIfAbsent(spec.key(), k -> new ArrayList<>())
                                    .add(style + ":" + plan + " " + e.getKey());
                        }
                    }
                }
            }
        }
        failures.replaceAll((k, v) -> List.of(v.size() + "x", v.get(0)));
        assertEquals(failures.toString(), 0, failures.size());
    }

    private static boolean within(Set<Pos> walked, Pos chest) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = -3; dy <= 2; dy++) {
                    if (walked.contains(new Pos(chest.x() + dx, chest.y() + dy, chest.z() + dz))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static Set<Pos> walk(Map<Pos, String> blocks, int edge) {
        Set<Pos> seen = new HashSet<>();
        ArrayDeque<Pos> todo = new ArrayDeque<>();
        Pos start = new Pos(-edge, 0, -edge);
        seen.add(start);
        todo.add(start);
        while (!todo.isEmpty()) {
            Pos p = todo.poll();
            for (int[] s : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                for (int dy = -3; dy <= 1; dy++) {
                    Pos to = new Pos(p.x() + s[0], p.y() + dy, p.z() + s[1]);
                    if (Math.abs(to.x()) <= edge && Math.abs(to.z()) <= edge && stands(blocks, to)
                            && passes(blocks, p, to) && seen.add(to)) {
                        todo.add(to);
                    }
                }
            }
            for (int dy : new int[]{-1, 1}) {
                Pos to = new Pos(p.x(), p.y() + dy, p.z());
                if ((climbs(blocks.get(p)) || climbs(blocks.get(to))) && free(blocks, to) && seen.add(to)) {
                    todo.add(to);
                }
            }
        }
        return seen;
    }

    private static boolean passes(Map<Pos, String> blocks, Pos from, Pos to) {
        for (int y = Math.min(from.y(), to.y()); y <= Math.max(from.y(), to.y()) + 1; y++) {
            int x = to.y() > from.y() ? from.x() : to.x();
            int z = to.y() > from.y() ? from.z() : to.z();
            if (y >= (to.y() > from.y() ? from.y() : to.y()) && !open(blocks.get(new Pos(x, y, z)))) {
                return false;
            }
        }
        return true;
    }

    private static boolean stands(Map<Pos, String> blocks, Pos p) {
        String below = blocks.get(new Pos(p.x(), p.y() - 1, p.z()));
        String name = below == null ? "" : ObraGrid.name(below);
        boolean floor = p.y() == 0 && below == null || climbs(blocks.get(p)) || name.equals("water")
                || below != null && !open(below) && !name.endsWith("_fence") && !name.endsWith("_wall");
        return floor && free(blocks, p);
    }

    private static boolean free(Map<Pos, String> blocks, Pos p) {
        return open(blocks.get(p)) && open(blocks.get(new Pos(p.x(), p.y() + 1, p.z())));
    }

    private static boolean climbs(String state) {
        return state != null && ObraGrid.name(state).equals("ladder");
    }

    private static boolean open(String state) {
        if (ObraGrid.empty(state)) {
            return true;
        }
        String name = ObraGrid.name(state);
        return !name.endsWith("trapdoor") && OPEN.stream().anyMatch(name::endsWith);
    }
}
