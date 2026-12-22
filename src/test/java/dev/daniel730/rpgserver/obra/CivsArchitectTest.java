package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class CivsArchitectTest {

    private static final Map<String, List<String>> GROUPS = new HashMap<>();
    private static final int PLANS = Integer.getInteger("civs.plans", 4);

    static List<CivsSpec> types() throws Exception {
        List<CivsSpec> out = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of("src/test/resources/civs-types.txt"))) {
            if (line.startsWith("@")) {
                GROUPS.put(line.substring(1, line.indexOf('=')), List.of(line.substring(line.indexOf('=') + 1)
                        .split(",")));
            } else if (!line.startsWith("#")) {
                String[] p = line.split(";");
                List<CivsSpec.Need> needs = new ArrayList<>();
                for (String raw : p[4].split(" ")) {
                    Set<String> any = new LinkedHashSet<>();
                    int amount = 1;
                    for (String part : raw.split(",")) {
                        String[] q = part.split("\\*");
                        amount = q.length > 1 ? Integer.parseInt(q[1]) : 1;
                        expand(q[0], any);
                    }
                    needs.add(new CivsSpec.Need(any, amount));
                }
                out.add(new CivsSpec(p[0], p[3], Integer.parseInt(p[1]), Integer.parseInt(p[2]), needs));
            }
        }
        ConfigurationSection small = YamlConfiguration.loadConfiguration(new File("src/main/resources/obras.yml"))
                .getConfigurationSection("small");
        small.getKeys(false).forEach(id -> out.add(ObraSmall.spec(id, small.getConfigurationSection(id))));
        return out;
    }

    private static void expand(String name, Set<String> into) {
        if (name.startsWith("g:")) {
            GROUPS.get(name.substring(2)).forEach(n -> expand(n, into));
        } else {
            into.add(name);
        }
    }

    static Map<String, CivsLook> looks() {
        return CivsLook.parse(YamlConfiguration.loadConfiguration(new File("src/main/resources/construcoes.yml"))
                .getConfigurationSection("palettes"));
    }

    @Test
    public void everyTypeInEveryStyleHasWhatCivsAsksFor() throws Exception {
        List<CivsLook> looks = List.copyOf(looks().values());
        Map<String, Set<String>> failures = new TreeMap<>();
        int drawn = 0;
        int from = Integer.getInteger("civs.plan", 0);
        for (CivsSpec spec : types()) {
            for (CivsStyle style : CivsStyle.values()) {
                for (int plan = from; plan < from + PLANS; plan++) {
                    CivsArchitect.Design d;
                    try {
                        d = CivsArchitect.draw(spec, style, looks.get(plan % looks.size()), plan);
                    } catch (RuntimeException e) {
                        failures.computeIfAbsent(spec.key(), k -> new HashSet<>()).add(style + ":" + plan + " " + e);
                        continue;
                    }
                    drawn++;
                    int p = plan;
                    d.missing().forEach(n -> failures.computeIfAbsent(spec.key(), k -> new HashSet<>())
                            .add(n.any().iterator().next() + "*" + n.amount() + " " + style + ":" + p));
                    ObraShape s = ObraShape.of(d.model());
                    if (s.minX() < -spec.radius() || s.maxX() > spec.radius() || s.minZ() < -spec.radius()
                            || s.maxZ() > spec.radius()) {
                        failures.computeIfAbsent(spec.key(), k -> new HashSet<>()).add("fora da caixa " + style);
                    }
                    if (CivsArchitect.isHouse(spec) && !freeAboveTheMark(d)) { // Civs refuses villagers otherwise
                        failures.computeIfAbsent(spec.key(), k -> new HashSet<>()).add("sem espaço " + style);
                    }
                }
            }
        }
        failures.replaceAll((k, v) -> new HashSet<>(v.stream().limit(4).toList()));
        assertEquals(failures.size() + " de " + drawn + ": " + failures, 0, failures.size());
    }

    private static boolean freeAboveTheMark(CivsArchitect.Design d) {
        return d.model().stages().get(0).stream().filter(e -> e.x() == 0 && e.z() == 0 && e.y() > d.centerY()
                && e.y() < d.centerY() + 3).allMatch(e -> d.model().palette().get(e.state()).equals("minecraft:air"));
    }

    @Test
    public void nothingHangsInTheAir() throws Exception {
        CivsLook look = looks().values().iterator().next();
        for (CivsSpec spec : types()) {
            for (CivsStyle style : CivsStyle.values()) {
                Set<ObraGrid.Pos> left = new HashSet<>();
                CivsArchitect.draw(spec, style, look, 7).model().blocks().forEach((p, state) -> {
                    if (!state.equals(ObraGrid.AIR)) {
                        left.add(p);
                    }
                });
                java.util.Deque<ObraGrid.Pos> next = new java.util.ArrayDeque<>(left.stream()
                        .filter(p -> p.y() <= 0).toList());
                next.forEach(left::remove);
                while (!next.isEmpty()) {
                    ObraGrid.Pos p = next.poll();
                    for (int i = 0; i < 27; i++) {
                        ObraGrid.Pos n = new ObraGrid.Pos(p.x() + i % 3 - 1, p.y() + i / 3 % 3 - 1, p.z() + i / 9 - 1);
                        if (left.remove(n)) {
                            next.add(n);
                        }
                    }
                }
                assertEquals(spec.key() + " " + style, Set.of(), left);
            }
        }
    }

    /** Still water next to an opening would run over the whole square. */
    @Test
    public void waterOfTheSmallWorksStaysWhereItIs() throws Exception {
        CivsLook look = looks().values().iterator().next();
        for (CivsSpec spec : types()) {
            if (!ObraSmall.is(spec.key())) {
                continue;
            }
            for (CivsStyle style : CivsStyle.values()) {
                for (int plan = 0; plan < PLANS * 5; plan++) {
                    Map<ObraGrid.Pos, String> blocks = CivsArchitect.draw(spec, style, look, plan).model().blocks();
                    String where = spec.key() + " " + style + ":" + plan + " ";
                    blocks.forEach((p, state) -> {
                        boolean falls = state.contains("water[level=");
                        if (!state.startsWith("minecraft:water") && !state.contains("waterlogged=true")) {
                            return;
                        }
                        for (int[] d : falls ? new int[][]{{0, -1, 0}} : new int[][]{{0, -1, 0}, {1, 0, 0}, {-1, 0, 0},
                                {0, 0, 1}, {0, 0, -1}}) {
                            ObraGrid.Pos next = new ObraGrid.Pos(p.x() + d[0], p.y() + d[1], p.z() + d[2]);
                            String there = blocks.getOrDefault(next, next.y() < 0 ? "terra" : ObraGrid.AIR);
                            assertNotEquals(where + p + " " + state, ObraGrid.AIR, there);
                        }
                    });
                }
            }
        }
    }

    @Test
    public void plansStylesAndLooksChangeTheBuilding() throws Exception {
        CivsSpec house = types().stream().filter(t -> t.key().equals("house")).findFirst().orElseThrow();
        CivsLook look = looks().get("carvalho");
        Set<ObraModel> seen = new HashSet<>();
        for (CivsStyle style : CivsStyle.values()) {
            for (int plan = 0; plan < 6; plan++) {
                seen.add(CivsArchitect.draw(house, style, look, plan).model());
            }
        }
        assertEquals(6 * CivsStyle.values().length, seen.size());
        assertEquals(CivsArchitect.draw(house, CivsStyle.MEDIEVAL, look, 3).model(),
                CivsArchitect.draw(house, CivsStyle.MEDIEVAL, look, 3).model());
        assertNotEquals(CivsArchitect.draw(house, CivsStyle.MEDIEVAL, look, 3).model(),
                CivsArchitect.draw(house, CivsStyle.MEDIEVAL, look.withColor("blue"), 3).model());
    }

    @Test
    public void looksUseBlocksThatCivsAccepts() throws Exception {
        types();
        Map<String, Set<String>> group = new HashMap<>();
        for (String g : Arrays.asList("primary", "secondary", "roof", "door", "fence")) {
            Set<String> all = new HashSet<>();
            expand("g:" + g, all);
            group.put(g, all);
        }
        for (CivsLook look : looks().values()) {
            assertTrue(look.id(), group.get("primary").contains(look.block("@wall")));
            assertTrue(look.id(), group.get("secondary").contains(look.block("@frame"))
                    || group.get("secondary").contains(look.block("@base")));
            assertTrue(look.id(), group.get("roof").contains(look.block("@roof_stairs")));
            assertTrue(look.id(), group.get("door").contains(look.block("@wood_door")));
            assertTrue(look.id(), group.get("fence").contains(look.block("@wood_fence")));
        }
    }
}
