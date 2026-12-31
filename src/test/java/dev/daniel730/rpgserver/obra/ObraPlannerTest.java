package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraPlanner.Lot;
import dev.daniel730.rpgserver.obra.ObraPlanner.Piece;
import dev.daniel730.rpgserver.obra.ObraPlanner.Plan;
import dev.daniel730.rpgserver.obra.ObraPlanner.Step;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The town drawn anew: nothing overlaps, nobody moves onto a place in use, and the big works get room. */
public class ObraPlannerTest {

    private static final int RADIUS = 40;

    private static ObraTerrain flat() {
        ObraTerrain t = new ObraTerrain(-60, -60, 121);
        for (int x = -60; x <= 60; x++) {
            for (int z = -60; z <= 60; z++) {
                t.setGround(x, z, 63);
            }
        }
        return t;
    }

    /** Houses scattered so that no big work fits between them. */
    private static List<Piece> scattered() {
        List<Piece> out = new ArrayList<>();
        for (int x = -30; x <= 30; x += 20) {
            for (int z = -30; z <= 30; z += 20) {
                String group = (x + z) % 40 == 0 ? "casas" : "campo";
                out.add(new Piece(group + x + "," + z, 4, group, new Spot(x, 64, z, 0)));
            }
        }
        return out;
    }

    /** Follows the plan step by step and gives where every building ends up. */
    private static Map<Piece, Spot> follow(List<Piece> pieces, Plan plan) {
        Map<Piece, Spot> now = new LinkedHashMap<>();
        pieces.forEach(p -> now.put(p, p.at()));
        for (Step step : plan.steps()) {
            Rect to = step.piece().rect(step.to());
            now.forEach((p, at) -> assertFalse(step.piece().id() + " em cima de " + p.id(),
                    ObraPlanner.touch(to, p.rect(at))));
            assertTrue(to.minX() >= -RADIUS && to.maxX() <= RADIUS && to.minZ() >= -RADIUS && to.maxZ() <= RADIUS);
            now.put(step.piece(), step.to());
        }
        return now;
    }

    private static void assertFree(Map<Piece, Spot> now, Lot lot, Plan plan) {
        Rect room = lot.rect(plan.lots().get(lot.category()));
        now.forEach((p, at) -> assertFalse(p.id() + " no lugar da obra", ObraPlanner.touch(room, p.rect(at))));
    }

    @Test
    public void whatGotItsPlaceStaysUnlessAGreatWorkNeedsIt() {
        List<Piece> pieces = scattered();
        Set<String> all = new HashSet<>();
        pieces.forEach(p -> all.add(p.id()));
        Set<Long> street = new HashSet<>();
        for (int z = -30; z <= 30; z++) {
            street.add(ObraTerraform.columnKey(10, z));
        }
        assertFalse(new ObraPlanner(flat(), 0, 0, RADIUS, pieces).streets(street).plan(List.of(), false).steps()
                .isEmpty());
        assertTrue(new ObraPlanner(flat(), 0, 0, RADIUS, pieces).staying(all).streets(street).plan(List.of(), false)
                .steps().isEmpty());
        Lot castle = new Lot("castelo", 31, 31, 0);
        Plan plan = new ObraPlanner(flat(), 0, 0, RADIUS, pieces).staying(all).plan(List.of(castle), false);
        assertFalse(plan.steps().isEmpty());
        assertFree(follow(pieces, plan), castle, plan);
    }

    @Test
    public void makesRoomForTheBigWorksAndMovesLittle() {
        List<Piece> pieces = scattered();
        Lot castle = new Lot("castelo", 31, 25, 0);
        Lot shop = new Lot("loja", 15, 13, 0);
        Plan plan = new ObraPlanner(flat(), 0, 0, RADIUS, pieces).plan(List.of(shop, castle), false);
        assertEquals(2, plan.lots().size());
        assertTrue(plan.without().isEmpty());
        Map<Piece, Spot> now = follow(pieces, plan);
        assertFree(now, castle, plan);
        assertFree(now, shop, plan);
        assertTrue(plan.steps().size() < pieces.size());
    }

    @Test
    public void tidyTownStandsInRows() {
        List<Piece> pieces = scattered();
        Lot castle = new Lot("castelo", 31, 25, 0);
        Plan plan = new ObraPlanner(flat(), 0, 0, RADIUS, pieces).plan(List.of(castle), true);
        Map<Piece, Spot> now = follow(pieces, plan);
        assertFree(now, castle, plan);
        assertTrue(plan.without().isEmpty());
        assertTrue(now.values().stream().map(Spot::z).distinct().count() <= 6);
    }

    @Test
    public void sayWhenABigWorkFitsNowhere() {
        Plan plan = new ObraPlanner(flat(), 0, 0, RADIUS, List.of()).plan(List.of(new Lot("castelo", 99, 99, 0)),
                false);
        assertTrue(plan.lots().isEmpty());
        assertEquals(List.of("castelo"), plan.without());
    }

    @Test
    public void keepsAwayFromWhatMustStay() {
        ObraTerrain land = flat();
        Rect council = new Rect(-8, -8, 8, 8);
        land.take(council.minX(), council.minZ(), council.maxX(), council.maxZ());
        List<Piece> pieces = scattered().stream().filter(p -> !ObraPlanner.touch(council, p.rect(p.at()))).toList();
        Lot castle = new Lot("castelo", 31, 25, 0);
        Plan plan = new ObraPlanner(land, 0, 0, RADIUS, pieces).plan(List.of(castle), true);
        assertFree(follow(pieces, plan), castle, plan);
        assertFalse(ObraPlanner.touch(council, castle.rect(plan.lots().get("castelo"))));
        plan.steps().forEach(s -> assertFalse(ObraPlanner.touch(council, s.piece().rect(s.to()))));
    }

    @Test
    public void roadsJoinEveryDoor() {
        ObraTerrain land = flat();
        land.take(10, -4, 18, 4);
        Point near = new Point(14, 6);
        Point far = new Point(30, 20);
        List<Point> unreached = new ArrayList<>();
        ObraModel roads = ObraPather.network(land, List.of(new Point(0, 0)), Map.of(near, ObraPather.Style.VILLAGE,
                far, ObraPather.Style.STONE), 100, true, unreached);
        assertTrue(unreached.isEmpty());
        assertTrue(land.road(near.x(), near.z()));
        assertTrue(land.road(far.x(), far.z()));
        roads.blocks().keySet().forEach(p -> assertFalse(land.taken(p.x(), p.z())));
    }

    @Test
    public void whatStandsOnAWallMoves() {
        List<Piece> pieces = scattered();
        String on = pieces.get(0).id();
        ObraTerrain land = flat();
        land.take(-30, -RADIUS, -30, RADIUS); // the wall goes through it
        Plan plan = new ObraPlanner(land, 0, 0, RADIUS, pieces).evict(java.util.Set.of(on)).plan(List.of(), false);
        assertTrue(plan.steps().stream().anyMatch(s -> s.piece().id().equals(on)));
        assertTrue(plan.without().isEmpty());
        follow(pieces, plan);
    }

    @Test
    public void aStandingWorkGetsRoomBeforeANewOneAndAwayFromTheWall() {
        List<Piece> pieces = scattered();
        ObraTerrain land = flat();
        java.util.Set<Long> wall = new java.util.HashSet<>();
        for (int i = -RADIUS; i <= RADIUS; i++) {
            land.take(RADIUS - 3, i, RADIUS, i);
            for (int x = RADIUS - 3; x <= RADIUS; x++) {
                wall.add(ObraTerraform.columnKey(x, i));
            }
        }
        Lot castle = new Lot(Lot.STANDING + "castelo", 35, 35, 0);
        Lot shop = new Lot("loja", 37, 37, 0);
        Plan plan = new ObraPlanner(land, 0, 0, RADIUS, pieces).yielding(java.util.Set.of(), wall)
                .plan(List.of(shop, castle), false);
        assertTrue(plan.lots().containsKey(castle.category()));
        assertTrue(castle.rect(plan.lots().get(castle.category())).maxX() < RADIUS - 4);
        assertFree(follow(pieces, plan), castle, plan);
    }

    @Test
    public void nobodyWaitsWhereAWorkGoes() {
        List<Piece> pieces = scattered();
        Lot castle = new Lot(Lot.STANDING + "castelo", 35, 35, 0);
        Plan plan = new ObraPlanner(flat(), 0, 0, RADIUS, pieces).plan(List.of(castle), false);
        Rect room = castle.rect(plan.lots().get(castle.category()));
        plan.steps().forEach(s -> assertFalse(ObraPlanner.touch(room, s.piece().rect(s.to()))));
    }

    /** A hill with steep sides west of the town: what must leave goes into its side, with the door in the open. */
    @Test
    public void aBuildingGoesIntoTheSideOfTheHill() {
        ObraTerrain t = flat();
        for (int x = -60; x <= -14; x++) {
            for (int z = -60; z <= 60; z++) {
                t.setGround(x, z, 95);
            }
        }
        t.take(-13, -60, 60, -9); // nothing free on the plain but the street before the hill
        t.take(-13, 9, 60, 60);
        t.take(-3, -8, 60, 8);
        Piece house = new Piece("casa", 4, "casas", new Spot(-8, 64, 0, 0));
        Plan plan = new ObraPlanner(t, -8, 0, RADIUS, List.of(house)).evict(java.util.Set.of("casa"))
                .streets(java.util.Set.of(ObraTerraform.columnKey(-8, 0))).plan(List.of(), false);
        Step step = plan.steps().get(plan.steps().size() - 1); // it may wait somewhere else first
        assertTrue(step.inside());
        assertEquals(64, step.to().y());
        assertEquals(1, step.to().turns());
    }

    @Test
    public void whatStandsOnAStreetMoves() {
        List<Piece> pieces = scattered();
        java.util.Set<Long> street = new java.util.HashSet<>();
        for (int z = -40; z <= 40; z++) {
            street.add(ObraTerraform.columnKey(10, z));
        }
        Plan plan = new ObraPlanner(flat(), 0, 0, RADIUS, pieces).streets(street).plan(List.of(), false);
        Map<Piece, Spot> now = follow(pieces, plan);
        assertEquals(4, plan.steps().stream().map(s -> s.piece().id()).distinct().count());
        now.forEach((p, at) -> assertTrue(p.rect(at).minX() > 10 || p.rect(at).maxX() < 10));
    }

    /** Everything taken but a square around the middle. */
    private static ObraTerrain square(int half) {
        ObraTerrain t = flat();
        t.take(-60, -60, 60, -half - 1);
        t.take(-60, half + 1, 60, 60);
        t.take(-60, -half, -half - 1, half);
        t.take(half + 1, -half, 60, half);
        return t;
    }

    @Test
    public void noBigWorkGoesOverAHouseThatHasNowhereToGo() {
        Piece house = new Piece("casa", 4, "casas", new Spot(0, 64, 0, 0));
        Lot shop = new Lot("loja", 17, 17, 0);
        Plan full = new ObraPlanner(square(10), 0, 0, RADIUS, List.of(house)).plan(List.of(shop), false);
        assertTrue(full.lots().isEmpty());
        assertEquals(List.of("loja"), full.without());
        Plan wide = new ObraPlanner(square(20), 0, 0, RADIUS, List.of(house)).plan(List.of(shop), false);
        assertEquals(1, wide.lots().size());
        assertFree(follow(List.of(house), wide), shop, wide);
    }

    @Test
    public void aWorkWithItsPlaceKeepsIt() {
        Lot shop = new Lot("loja", 17, 17, 0);
        Piece house = new Piece("casa", 4, "casas", new Spot(20, 64, 20, 0));
        Spot there = new Spot(21, 64, 19, 1);
        Plan plan = new ObraPlanner(flat(), 0, 0, RADIUS, List.of(house)).settled(Map.of("loja", there))
                .plan(List.of(shop), false);
        assertEquals(there, plan.lots().get("loja"));
        assertFree(follow(List.of(house), plan), shop, plan);
    }

    @Test
    public void streetsTellWhichGateIsCutOff() {
        ObraAvenues.Gate east = new ObraAvenues.Gate(new Point(38, 0), -1, 0);
        ObraAvenues.Gate west = new ObraAvenues.Gate(new Point(-38, 0), 1, 0);
        ObraTerrain t = flat();
        t.take(20, -60, 24, 60);
        Set<ObraAvenues.Gate> lost = new HashSet<>();
        ObraAvenues.plan(t, List.of(east, west), new Point(0, 0), List.of(), lost);
        assertEquals(Set.of(east), lost);
    }
}
