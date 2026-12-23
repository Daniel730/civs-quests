package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPlanner.Lot;
import dev.daniel730.rpgserver.obra.ObraPlanner.Plan;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraRotationAndTerrainTest {

    private static ObraTerrain flat(int half, int y) {
        ObraTerrain t = new ObraTerrain(-half, -half, half * 2 + 1);
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                t.set(x, z, y, y, false);
            }
        }
        return t;
    }

    @Test
    public void bigWorkRotatesTowardAdjacentStreet() {
        ObraTerrain t = flat(35, 64);
        // Avenue running north-south right at x=12..14, plus a flat area to the west of it.
        Set<Long> streets = new HashSet<>();
        for (int z = -30; z <= 30; z++) {
            for (int x = 12; x <= 14; x++) {
                streets.add(ObraTerraform.columnKey(x, z));
            }
        }
        // Center town is west (0,0), so a naive facing() would look west (turns=3), NOT east (turns=1) toward the avenue.
        // Block the western region so the big work sits just west of the avenue and can choose to face EAST (turns=1).
        t.take(-35, -35, -5, 35);
        t.take(15, -35, 35, 35);

        Lot shop = new Lot("loja", 11, 11, 0);
        Plan plan = new ObraPlanner(t, 0, 0, 35, List.of()).streets(streets).plan(List.of(shop), false);
        assertTrue("Expected shop lot to be placed", plan.lots().containsKey("loja"));
        Spot spot = plan.lots().get("loja");
        assertEquals("Expected building at x=" + spot.x() + ",z=" + spot.z() + " to face EAST (turns=1) toward avenue",
                1, spot.turns());
    }

    @Test
    public void suggestRotatesTowardRoadAndAwayFromCliff() {
        ObraTerrain t = flat(30, 64);
        // Add a tall cliff on the south side (z >= 10) and a road on the north side (z = -2).
        for (int x = -30; x <= 30; x++) {
            for (int z = 10; z <= 30; z++) {
                t.set(x, z, 75, 75, false);
            }
            t.setRoad(x, -2, true);
        }
        ObraModel dummy = ObraGrid.model(List.of(Map.of(new Pos(0, 0, 0), "stone_bricks")));
        ObraShape shape = new ObraShape(dummy, 0, 0, -2, 2, 0, 3, -2, 2);

        List<Spot> spots = shape.suggest(t, 0, 0, 20, 0, 4, 3);
        assertFalse(spots.isEmpty());
        // A spot south of the road (z=3) must face NORTH (turns=0) toward the road, not toward the cliff.
        Spot nearRoad = spots.stream().filter(s -> s.z() >= 0 && s.z() <= 6).findFirst().orElse(spots.get(0));
        assertEquals("Expected suggested spot near road to face NORTH (0), got " + nearRoad, 0, nearRoad.turns());
    }

    @Test
    public void terraformUsesRoundedApronAndRetainingBlocksOnDeepCuts() {
        ObraTerrain t = flat(20, 64);
        // Steep 9-block hill starting right outside footprint (x >= 5) so d=1 is deeply cut (> SOIL=3).
        for (int x = 5; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                t.set(x, z, 73, 73, false);
            }
        }
        Rect footprint = new Rect(-4, -4, 4, 4);
        ObraTerraform.Plan plan = ObraTerraform.plan(footprint, 64, t, 4, 5);

        // Far square outer corner (dx=4, dz=4 -> hypot=5.66 > 4.5) must be skipped for rounded organic shape.
        assertFalse("Far square margin corner should be skipped for organic rounded apron",
                plan.targetHeights().containsKey(ObraTerraform.columnKey(8, 8)));

        // Deep cut margin column (x=5, z=0, natSurface=73 vs targetY <= 68 -> cut >= 5 > SOIL=3) must use retaining blocks.
        Integer target = plan.targetHeights().get(ObraTerraform.columnKey(5, 0));
        assertTrue("Expected cut at margin (5,0)", target != null);
        String cap = plan.blocks().get(new Pos(5, target, 0));
        assertTrue("Expected textured retaining block on deep cut (targetY=" + target + "), got " + cap,
                Set.of("cobblestone", "mossy_cobblestone", "andesite").contains(cap));
    }
}
