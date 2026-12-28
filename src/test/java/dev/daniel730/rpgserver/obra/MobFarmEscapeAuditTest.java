package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MobFarmEscapeAuditTest {

    private static final Set<String> SAFE_ENCLOSED_FARMS = Set.of(
            "blaze_farm", "creeper_farm", "drowned_farm", "gold_piglin_farm",
            "guardian_farm", "iron_golem_farm", "phantom_farm", "skeleton_farm",
            "spider_farm", "witch_farm", "wither_skeleton_farm", "zombie_farm"
    );
    private static final Set<String> ENCLOSED_ROOF = Set.of(
            "goat_farm", "apiary", "allay_gathering", "magma_cube_farm",
            "blaze_farm", "creeper_farm", "drowned_farm", "gold_piglin_farm",
            "guardian_farm", "iron_golem_farm", "phantom_farm", "skeleton_farm",
            "spider_farm", "witch_farm", "wither_skeleton_farm", "zombie_farm"
    );
    private static final Set<String> HIGH_FENCE = Set.of("slime_farm");
    private static final Set<String> ALL_MOB_FARMS = Set.of(
            "ranch", "sheep_farm", "pig_pen", "chicken_coop", "rabbit_hutch",
            "stables", "donkey_farm", "mule_farm",
            "goat_farm", "slime_farm", "magma_cube_farm", "apiary", "allay_gathering",
            "blaze_farm", "creeper_farm", "drowned_farm", "gold_piglin_farm",
            "guardian_farm", "iron_golem_farm", "phantom_farm", "skeleton_farm",
            "spider_farm", "witch_farm", "wither_skeleton_farm", "zombie_farm"
    );
    private static final Set<String> WIDE = Set.of("stables", "donkey_farm", "mule_farm");
    private static final int PLANS = 4;

    @Test
    public void allMobFarmsPreventEscapesAndMeetRequirements() throws Exception {
        List<CivsLook> looks = List.copyOf(CivsArchitectTest.looks().values());
        List<CivsSpec> mobSpecs = CivsArchitectTest.types().stream()
                .filter(s -> ALL_MOB_FARMS.contains(s.key()))
                .toList();
        assertTrue("Expected all 25 mob farms in civs-types.txt, found " + mobSpecs.size(), mobSpecs.size() == 25);

        for (CivsSpec spec : mobSpecs) {
            for (CivsStyle style : CivsStyle.values()) {
                for (int plan = 0; plan < PLANS; plan++) {
                    CivsArchitect.Design design = CivsArchitect.draw(spec, style, looks.get(plan), plan);
                    String ctx = spec.key() + " (" + style + ":" + plan + ")";
                    assertTrue(ctx + " missing requirements: " + design.missing(), design.missing().isEmpty());

                    Map<Pos, String> blocks = modelBlocks(design.model());
                    int half = detectHalf(blocks, spec.radius());

                    if (ENCLOSED_ROOF.contains(spec.key())) {
                        assertTrue(ctx + " expected fully enclosed roof", hasClosedRoof(blocks, half));
                        if (SAFE_ENCLOSED_FARMS.contains(spec.key())) {
                            assertFalse(ctx + " must not be drafted as a house", CivsArchitect.isHouse(spec));
                            assertSealedWalls(ctx, blocks, half);
                            if (spec.asks("lantern")) {
                                assertUncoveredLanterns(ctx, blocks);
                            }
                        }
                        continue;
                    }
                    boolean tall = HIGH_FENCE.contains(spec.key()) || WIDE.contains(spec.key());
                    assertFence(ctx, blocks, half, tall);
                    if (!HIGH_FENCE.contains(spec.key())) {
                        assertNothingToClimb(ctx, blocks, half, WIDE.contains(spec.key()) ? 2 : 1);
                    }
                }
            }
        }
    }

    /** Bars are one block high and any animal hops over them; a wooden fence counts as one and a half. */
    private static void assertFence(String ctx, Map<Pos, String> blocks, int half, boolean tall) {
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) != half || x == 0 && z == -half) {
                    continue; // the gate is one and a half high and keeps its way in free
                }
                String low = blocks.get(new Pos(x, 0, z));
                assertFalse(ctx + " open at " + x + "," + z, ObraGrid.empty(low));
                boolean fence = ObraGrid.name(low).endsWith("_fence") || ObraGrid.name(low).endsWith("_wall");
                if (tall || !fence) {
                    assertFalse(ctx + " only one block high at " + x + "," + z + ": " + low,
                            ObraGrid.empty(blocks.get(new Pos(x, 1, z))));
                }
            }
        }
    }

    /** {@code free} blocks inside the fence hold nothing that an animal could step on, unless a wall stands there. */
    private static void assertNothingToClimb(String ctx, Map<Pos, String> blocks, int half, int free) {
        for (Pos p : blocks.keySet()) {
            int m = Math.max(Math.abs(p.x()), Math.abs(p.z()));
            if (p.y() != 0 || m >= half || m < half - free) {
                continue;
            }
            for (int dx = -free; dx <= free; dx++) {
                for (int dz = -free; dz <= free; dz++) {
                    int x = p.x() + dx;
                    int z = p.z() + dz;
                    boolean closed = !ObraGrid.empty(blocks.get(new Pos(x, 1, z)))
                            && !ObraGrid.empty(blocks.get(new Pos(x, 2, z)));
                    assertFalse(ctx + " " + blocks.get(p) + " at " + p + " is a step over the fence at " + x + ","
                            + z, Math.max(Math.abs(x), Math.abs(z)) == half && !closed);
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

    private static void assertSealedWalls(String ctx, Map<Pos, String> blocks, int half) {
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                if (Math.max(Math.abs(x), Math.abs(z)) != half) {
                    continue;
                }
                for (int y = 0; y <= 2; y++) {
                    assertFalse(ctx + " open wall at " + x + "," + y + "," + z,
                            ObraGrid.empty(blocks.get(new Pos(x, y, z))));
                }
            }
        }
    }

    private static void assertUncoveredLanterns(String ctx, Map<Pos, String> blocks) {
        for (Map.Entry<Pos, String> entry : blocks.entrySet()) {
            if (ObraGrid.name(entry.getValue()).equals("lantern")) {
                Pos p = entry.getKey();
                assertTrue(ctx + " lantern covered at " + p,
                        ObraGrid.empty(blocks.get(new Pos(p.x(), p.y() + 1, p.z()))));
            }
        }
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
