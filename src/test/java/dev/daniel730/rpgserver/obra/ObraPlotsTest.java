package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.Terrace;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ObraPlotsTest {

    private static final int HALF = 45;
    private static final List<Point> MIDDLE = List.of(new Point(0, 0));

    /** Level ground with a street from west to east. */
    private static ObraTerrain town() {
        ObraTerrain t = new ObraTerrain(-HALF, -HALF, HALF * 2 + 1);
        for (int x = -HALF; x <= HALF; x++) {
            for (int z = -HALF; z <= HALF; z++) {
                t.set(x, z, 64, 64, false);
            }
        }
        for (int x = -30; x <= 30; x++) {
            t.setRoad(x, 0, true);
            t.setRoad(x, 1, true);
        }
        return t;
    }

    private static ObraPlots.Plan plan(ObraTerrain land, List<Terrace> kept) {
        return ObraPlots.plan(land, land.under(), 0, 0, 40, MIDDLE, kept, 1, List.of(), Set.of(), true);
    }

    @Test
    public void plotsKeepOffStreetsBuildingsAndEachOther() {
        ObraTerrain land = town();
        land.take(5, 5, 15, 15);
        List<Terrace> plots = plan(land, List.of()).plots();
        assertFalse(plots.isEmpty());
        for (Terrace t : plots) {
            assertEquals(0, land.takenIn(t.area().minX(), t.area().minZ(), t.area().maxX(), t.area().maxZ()));
            for (int x = t.area().minX(); x <= t.area().maxX(); x++) {
                assertFalse(t.area() + " lies on the street", t.area().minZ() <= 1 && t.area().maxZ() >= 0
                        && land.road(x, 0));
            }
            plots.stream().filter(o -> o != t).forEach(o -> assertFalse(ObraPlanner.touch(t.area(), o.area())));
        }
    }

    @Test
    public void theModelLevelsThePlotAndMarksItsRim() {
        ObraTerrain land = town();
        for (int x = -HALF; x <= HALF; x++) { // a slope behind the street
            for (int z = 6; z <= HALF; z++) {
                land.set(x, z, 64 + Math.min(4, z / 6), 64 + Math.min(4, z / 6), false);
            }
        }
        ObraPlots.Plan plan = plan(land, List.of());
        for (Terrace t : plan.plots()) {
            ObraPlots.rim(t).forEach(p -> assertEquals("coarse_dirt", plan.model().blocks().get(p)));
            Pos above = new Pos(t.area().minX() + 2, t.targetY() + 1, t.area().minZ() + 2);
            assertEquals(ObraGrid.AIR, plan.model().blocks().get(above));
        }
    }

    @Test
    public void plotsThatWaitCountAndStayFree() {
        ObraTerrain land = town();
        List<Terrace> first = plan(land, List.of()).plots();
        first.forEach(t -> ObraPlots.take(land, t));
        List<Terrace> more = plan(land, first).plots();
        Map<Integer, Long> sides = java.util.stream.Stream.concat(first.stream(), more.stream())
                .collect(Collectors.groupingBy(ObraPlots::side, Collectors.counting()));
        assertTrue(sides.toString(), sides.getOrDefault(9, 0L) <= 7);
        more.forEach(t -> first.forEach(o -> assertFalse(ObraPlanner.touch(t.area(), o.area()))));
    }

    private static final List<ObraNeeds.Need> NEEDS = List.of(need(9, 7), need(9, 7), need(7, 7));

    private static ObraNeeds.Need need(int side, int least) {
        return new ObraNeeds.Need("farm", "Fazenda", side, least, Set.of());
    }

    @Test
    public void aSmallerPlotIsBetterThanNone() {
        ObraTerrain land = town();
        land.take(-HALF, -HALF, HALF, -10); // between the street and the buildings there is room for nine columns only
        land.take(-HALF, 11, HALF, HALF);
        List<Terrace> plots = ObraPlots.plan(land, land.under(), 0, 0, 40, MIDDLE, List.of(), 1, List.of(need(15, 5)),
                Set.of(), false).plots();
        assertEquals(1, plots.size());
        assertTrue(ObraPlots.side(plots.get(0)) >= 5 && ObraPlots.side(plots.get(0)) <= 9);
        assertTrue(ObraPlots.plan(land, land.under(), 0, 0, 40, MIDDLE, List.of(), 1, List.of(need(15, 15)), Set.of(),
                false).plots().isEmpty());
    }

    @Test
    public void whatTheTownNeedsChoosesFirst() {
        ObraTerrain land = town();
        List<Terrace> only = ObraPlots.plan(land, land.under(), 0, 0, 40, MIDDLE, List.of(), 5, NEEDS,
                Set.of(), false).plots();
        assertEquals(List.of(9, 9, 7), only.stream().map(ObraPlots::side).toList());
        List<Terrace> all = ObraPlots.plan(land, land.under(), 0, 0, 40, MIDDLE, List.of(), 5, NEEDS,
                Set.of(), true).plots();
        assertEquals("the others take what is left", only, all.subList(0, 3));
        assertTrue(all.size() > 3);
        List<Terrace> none = ObraPlots.plan(land, land.under(), 0, 0, 40, MIDDLE, List.of(), 5, List.of(), Set.of(),
                false).plots();
        assertTrue(none.isEmpty());
    }

    @Test
    public void theRimOfAPlotIsNoStreet() {
        ObraTerrain land = town();
        Terrace t = new Terrace(1, ObraMasterPlan.DistrictKind.LOTE, new ObraShape.Rect(10, 10, 20, 20), 64, 3, false,
                false);
        ObraPlots.rim(t).forEach(p -> land.setRoad(p.x(), p.z(), true)); // coarse dirt reads as a road
        ObraPlots.take(land, t);
        ObraPlots.Front front = ObraPlots.front(land, ObraPlots.walks(land, MIDDLE), t.area(), 64);
        assertNotNull(front);
        assertEquals("leads to the real street", 1, front.street().z());
        assertNotNull(ObraPlots.street(land, front, ObraWays.Trim.STONE, 100));
    }

    @Test
    public void gravelInTheGrassIsNoStreet() {
        ObraTerrain land = town();
        land.setRoad(-20, 20, true);
        land.setRoad(-20, 21, true);
        ObraPlots.clearPatches(land);
        assertFalse(land.road(-20, 20));
        assertTrue(land.road(0, 0));
    }

    @Test
    public void nothingBehindACliff() {
        ObraTerrain land = town();
        for (int x = -HALF; x <= HALF; x++) {
            for (int z = 8; z <= HALF; z++) {
                land.set(x, z, 90, 90, false);
            }
        }
        plan(land, List.of()).plots().forEach(t -> assertTrue(t.toString(), t.targetY() < 80));
    }

    @Test
    public void findsTheRoomUnderAnUpperFloor() {
        Set<Integer> rock = Set.of(60, 61, 62, 80, 81, 82); // ground, 17 free, a floor
        assertEquals(Integer.valueOf(79), ObraTerrain.hall(rock::contains, 40, 100));
        Set<Integer> low = Set.of(60, 61, 62, 70, 71); // too low for a house
        assertNull(ObraTerrain.hall(y -> y < 60 || low.contains(y), 40, 100));
    }

    @Test
    public void plotsDoNotCarveDeepMountainShaftsOrTouchHeldSpawn() {
        ObraTerrain land = town();
        // Steep cliff starting at z = 6 rising 20 blocks above the street
        for (int x = -HALF; x <= HALF; x++) {
            for (int z = 6; z <= HALF; z++) {
                int y = Math.min(84, 64 + (z - 5) * 3);
                land.set(x, z, y, y, false);
            }
        }
        ObraShape.Rect spawn = new ObraShape.Rect(-5, -5, 5, 5);
        land.hold(spawn);
        ObraPlots.Plan plan = plan(land, List.of());
        for (Terrace t : plan.plots()) {
            for (int x = t.area().minX(); x <= t.area().maxX(); x++) {
                for (int z = t.area().minZ(); z <= t.area().maxZ(); z++) {
                    int cut = land.surface(x, z) - t.targetY();
                    assertTrue("plot must not carve deep cliff shaft (" + cut + " blocks) at " + t, cut <= 5);
                }
            }
        }
        plan.model().blocks().keySet().forEach(p ->
                assertFalse("plot model must not modify held spawn column at " + p,
                        p.x() >= spawn.minX() && p.x() <= spawn.maxX()
                                && p.z() >= spawn.minZ() && p.z() <= spawn.maxZ()));
    }
}
