package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MobFarmEscapeAuditTest {

    private static final Set<String> ENCLOSED_ROOF = Set.of("goat_farm", "apiary", "allay_gathering",
            "magma_cube_farm");
    private static final Set<String> HIGH_FENCE = Set.of("slime_farm");
    private static final Set<String> ALL_MOB_FARMS = Set.of(
            "ranch", "sheep_farm", "pig_pen", "chicken_coop", "rabbit_hutch",
            "stables", "donkey_farm", "mule_farm",
            "goat_farm", "slime_farm", "magma_cube_farm", "apiary", "allay_gathering"
    );
    private static final Set<String> CLIMBABLE = Set.of("chest", "trapped_chest", "hay_block", "slime_block",
            "honey_block", "magma_block");
    private static final List<CivsStyle> STYLES = List.of(
            CivsStyle.MEDIEVAL, CivsStyle.NORDICO, CivsStyle.GOTICO, CivsStyle.JAPONES, CivsStyle.CASTELO
    );

    @Test
    public void allMobFarmsPreventEscapesAndMeetRequirements() throws Exception {
        List<CivsLook> looks = List.copyOf(CivsArchitectTest.looks().values());
        List<CivsSpec> mobSpecs = CivsArchitectTest.types().stream()
                .filter(s -> ALL_MOB_FARMS.contains(s.key()))
                .toList();
        assertTrue("Expected all 13 mob farms in civs-types.txt, found " + mobSpecs.size(), mobSpecs.size() == 13);

        for (CivsSpec spec : mobSpecs) {
            for (CivsStyle style : STYLES) {
                CivsArchitect.Design design = CivsArchitect.draw(spec, style, looks.get(0), 1);
                String ctx = spec.key() + " (" + style + ")";
                assertTrue(ctx + " missing requirements: " + design.missing(), design.missing().isEmpty());

                Map<Pos, String> blocks = modelBlocks(design.model());
                int half = detectHalf(blocks, spec.radius());

                if (ENCLOSED_ROOF.contains(spec.key())) {
                    assertTrue(ctx + " expected fully enclosed roof", hasClosedRoof(blocks, half));
                } else if (HIGH_FENCE.contains(spec.key())) {
                    assertTrue(ctx + " expected perimeter height >= 2", hasMinPerimeterHeight(blocks, half, 2));
                } else {
                    for (int x = 1 - half; x <= half - 1; x++) {
                        for (int z = 1 - half; z <= half - 1; z++) {
                            if (Math.max(Math.abs(x), Math.abs(z)) != half - 1) {
                                continue;
                            }
                            String state = blocks.get(new Pos(x, 0, z));
                            if (state != null && CLIMBABLE.contains(ObraGrid.name(state))) {
                                boolean adjacentLowFence = isLowFence(blocks, x + 1, z, half)
                                        || isLowFence(blocks, x - 1, z, half)
                                        || isLowFence(blocks, x, z + 1, half)
                                        || isLowFence(blocks, x, z - 1, half);
                                assertFalse(ctx + " has climbable " + state + " next to 1-high fence at "
                                        + x + ",0," + z, adjacentLowFence);
                            }
                        }
                    }
                }
            }
        }
    }

    private static Map<Pos, String> modelBlocks(ObraModel model) {
        java.util.HashMap<Pos, String> map = new java.util.HashMap<>();
        List<String> palette = model.palette();
        for (ObraModel.Entry e : model.stages().get(0)) {
            String state = palette.get(e.state());
            if (!ObraGrid.empty(state)) {
                map.put(new Pos(e.x(), e.y(), e.z()), state);
            }
        }
        return map;
    }

    private static int detectHalf(Map<Pos, String> blocks, int maxR) {
        int half = 0;
        for (Pos p : blocks.keySet()) {
            if (p.y() == 0 && Math.max(Math.abs(p.x()), Math.abs(p.z())) <= maxR) {
                half = Math.max(half, Math.max(Math.abs(p.x()), Math.abs(p.z())));
            }
        }
        return half;
    }

    private static boolean isLowFence(Map<Pos, String> blocks, int x, int z, int half) {
        if (Math.max(Math.abs(x), Math.abs(z)) != half) {
            return false;
        }
        String y0 = blocks.get(new Pos(x, 0, z));
        String y1 = blocks.get(new Pos(x, 1, z));
        return y0 != null && (y0.contains("fence") || y0.contains("bars")) && ObraGrid.empty(y1);
    }

    private static boolean hasMinPerimeterHeight(Map<Pos, String> blocks, int half, int minHeight) {
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) != half) {
                    continue;
                }
                for (int y = 0; y < minHeight; y++) {
                    if (ObraGrid.empty(blocks.get(new Pos(x, y, z)))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean hasClosedRoof(Map<Pos, String> blocks, int half) {
        for (int x = 1 - half; x <= half - 1; x++) {
            for (int z = 1 - half; z <= half - 1; z++) {
                boolean covered = false;
                for (int y = 2; y <= 6; y++) {
                    if (!ObraGrid.empty(blocks.get(new Pos(x, y, z)))) {
                        covered = true;
                        break;
                    }
                }
                if (!covered) {
                    return false;
                }
            }
        }
        return true;
    }
}
