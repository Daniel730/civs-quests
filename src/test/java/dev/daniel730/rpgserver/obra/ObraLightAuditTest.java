package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertTrue;

/**
 * Ensures light-emitting blocks across all lamp posts, town greens and Civs buildings are never
 * completely sealed by opaque solid blocks (or trapdoors wrapping all horizontal faces).
 */
public class ObraLightAuditTest {

    private static final Set<String> LIGHTS = Set.of(
            "lantern", "soul_lantern", "shroomlight", "ochre_froglight",
            "sea_lantern", "glowstone", "waxed_copper_bulb", "campfire", "end_rod"
    );

    private static boolean blocksLight(String state) {
        if (state == null) {
            return false;
        }
        String n = ObraGrid.name(state);
        if (n.equals(ObraGrid.AIR) || n.contains("glass") || n.contains("fence") || n.contains("bars")
                || n.endsWith("_wall") || n.endsWith("_slab") || n.endsWith("_stairs") || n.endsWith("_carpet")
                || n.contains("door") && !n.contains("trapdoor") || n.contains("leaves") || LIGHTS.contains(n)
                || n.equals("water") || n.equals("lily_pad") || n.equals("short_grass") || n.equals("chain")
                || n.equals("iron_chain") || n.endsWith("_rod") || n.contains("sign") || n.contains("banner")
                || n.contains("button") || n.contains("petals") || n.equals("ladder") || n.equals("cactus")
                || n.equals("sugar_cane") || n.equals("wheat") || n.equals("carrots") || n.equals("potatoes")
                || n.equals("beetroots") || n.equals("dead_bush") || n.contains("mushroom_block") == false && n.contains("mushroom")
                || n.equals("poppy") || n.equals("dandelion") || n.equals("allium") || n.equals("blue_orchid")
                || n.equals("azure_bluet") || n.equals("oxeye_daisy") || n.equals("cornflower")
                || n.endsWith("_tulip") || n.equals("lily_of_the_valley")) {
            return false;
        }
        if (n.contains("trapdoor")) {
            // Open vertical trapdoors placed against a light block visually block it
            return state.contains("open=true");
        }
        return ObraGrid.full(n);
    }

    private static int openHorizontalSides(Map<Pos, String> blocks, Pos p) {
        int open = 0;
        for (int[] s : ObraGrid.STEP) {
            if (!blocksLight(blocks.get(new Pos(p.x() + s[0], p.y(), p.z() + s[1])))) {
                open++;
            }
        }
        return open;
    }

    private static int openAllSides(Map<Pos, String> blocks, Pos p) {
        int open = openHorizontalSides(blocks, p);
        if (!blocksLight(blocks.get(new Pos(p.x(), p.y() + 1, p.z())))) {
            open++;
        }
        if (!blocksLight(blocks.get(new Pos(p.x(), p.y() - 1, p.z())))) {
            open++;
        }
        return open;
    }

    @Test
    public void everyLampPostExposesLightClearly() throws Exception {
        CivsSpec poste = CivsArchitectTest.types().stream()
                .filter(s -> s.key().equals("@poste"))
                .findFirst().orElseThrow();
        CivsLook look = CivsArchitectTest.looks().values().iterator().next();
        List<String> problems = new ArrayList<>();
        for (CivsStyle style : CivsStyle.values()) {
            for (int plan = 0; plan < 4; plan++) {
                CivsArchitect.Design d = CivsArchitect.draw(poste, style, look, plan);
                Map<Pos, String> blocks = d.model().blocks();
                int goodLights = 0;
                for (Map.Entry<Pos, String> e : blocks.entrySet()) {
                    String n = ObraGrid.name(e.getValue());
                    if (!LIGHTS.contains(n)) {
                        continue;
                    }
                    int horiz = openHorizontalSides(blocks, e.getKey());
                    if (horiz < 3) {
                        problems.add(style + " plan=" + plan + " " + n + " at " + e.getKey()
                                + " has only " + horiz + " open horizontal sides");
                    } else {
                        goodLights++;
                    }
                }
                if (goodLights == 0) {
                    problems.add(style + " plan=" + plan + " has NO exposed light block");
                }
            }
        }
        assertTrue("Lamp post light problems: " + problems, problems.isEmpty());
    }

    @Test
    public void noLightBlockIsSealedInTownGreensOrSampleBuildings() throws Exception {
        CivsLook look = CivsArchitectTest.looks().values().iterator().next();
        Set<String> sample = Set.of("@praca", "@jardim", "@ponte", "@casa", "@horta",
                "hovel", "shack", "house", "inn", "tavern", "bakery", "blacksmith", "farm", "mill", "church");
        List<String> problems = new ArrayList<>();
        for (CivsSpec spec : CivsArchitectTest.types()) {
            if (!sample.contains(spec.key())) {
                continue;
            }
            for (CivsStyle style : CivsStyle.values()) {
                for (int plan = 0; plan < 4; plan++) {
                    CivsArchitect.Design d = CivsArchitect.draw(spec, style, look, plan);
                    Map<Pos, String> blocks = d.model().blocks();
                    for (Map.Entry<Pos, String> e : blocks.entrySet()) {
                        String n = ObraGrid.name(e.getValue());
                        if (!LIGHTS.contains(n)) {
                            continue;
                        }
                        if (openAllSides(blocks, e.getKey()) == 0) {
                            problems.add(spec.key() + " " + style + " plan=" + plan + " " + n + " at " + e.getKey()
                                    + " is completely sealed");
                        } else if (openHorizontalSides(blocks, e.getKey()) == 0
                                && !(n.equals("sea_lantern") || n.equals("glowstone"))) {
                            problems.add(spec.key() + " " + style + " plan=" + plan + " " + n + " at " + e.getKey()
                                    + " has 0 open horizontal sides");
                        }
                    }
                }
            }
        }
        assertTrue("Sealed light blocks found: " + problems, problems.isEmpty());
    }
}
