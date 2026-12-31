package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraLoose.Kind;
import org.junit.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** What the master leaves in the air goes; what stands, or what somebody made, stays. */
public class ObraLooseTest {

    private final Map<Pos, Kind> world = new HashMap<>();

    private void put(Kind kind, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    world.put(new Pos(x, y, z), kind);
                }
            }
        }
    }

    private Set<Pos> swept() {
        put(Kind.EARTH, 0, 0, 0, 40, 1, 40);
        Set<Pos> out = new HashSet<>();
        ObraLoose.floating(new Pos(0, 0, 0), new Pos(40, 40, 40),
                (x, y, z) -> world.getOrDefault(new Pos(x, y, z), Kind.AIR)).forEach(out::addAll);
        return out;
    }

    @Test
    public void crownWithoutTrunkGoesAndTreeStays() {
        put(Kind.WOOD, 5, 10, 5, 8, 12, 8);
        put(Kind.WOOD, 20, 2, 20, 20, 8, 20);
        put(Kind.WOOD, 21, 9, 21, 23, 11, 23); // held by a corner only
        Set<Pos> out = swept();
        assertEquals(48, out.size());
        assertTrue(out.stream().allMatch(p -> p.x() <= 8));
    }

    @Test
    public void crumbsOfHillGoWithTheirGrass() {
        put(Kind.EARTH, 5, 10, 5, 6, 11, 5);
        put(Kind.SPROUT, 5, 12, 5, 5, 13, 5);
        assertEquals(6, swept().size());
    }

    @Test
    public void grassWithoutGroundGoesUpToItsTop() {
        put(Kind.SPROUT, 5, 4, 5, 5, 5, 5);
        put(Kind.SPROUT, 7, 2, 7, 7, 3, 7);
        assertEquals(Set.of(new Pos(5, 4, 5), new Pos(5, 5, 5)), swept());
    }

    @Test
    public void whatPeopleMadeStays() {
        put(Kind.EARTH, 5, 10, 5, 9, 10, 9);   // a floor of dirt
        put(Kind.KEPT, 20, 10, 20, 20, 10, 20); // a lamp in the air, with earth on it
        put(Kind.EARTH, 20, 11, 20, 20, 11, 20);
        put(Kind.PAVING, 30, 10, 30, 30, 12, 32); // a wall of planks
        assertEquals(Set.of(), swept());
    }

    @Test
    public void pieceOfAnOldBridgeGoes() {
        put(Kind.PAVING, 30, 10, 30, 31, 10, 30);
        assertEquals(2, swept().size());
    }

    @Test
    public void layerOfRockWithVeinsIsNoFloor() {
        put(Kind.EARTH, 5, 10, 5, 9, 10, 9);
        put(Kind.STREAK, 5, 10, 5, 9, 10, 6);
        assertEquals(25, swept().size());
    }

    @Test
    public void walkwayOnStiltsThatLeadsNowhereGoes() {
        put(Kind.PAVING, 5, 12, 5, 14, 12, 6);
        put(Kind.PAVING, 9, 2, 5, 9, 11, 5); // its only post
        assertEquals(30, swept().size());
    }

    @Test
    public void walkwayThatReachesTheHillStays() {
        put(Kind.EARTH, 15, 2, 5, 18, 12, 8);
        put(Kind.PAVING, 5, 12, 5, 14, 12, 6);
        put(Kind.PAVING, 9, 2, 5, 9, 11, 5);
        assertEquals(Set.of(), swept());
    }

    @Test
    public void floatingLightningRodAndStoneWallPillarGoWhileAttachedStays() {
        // Isolated lightning rod + 2-block stone pillar in mid-air
        put(Kind.PAVING, 6, 15, 6, 6, 15, 6);
        put(Kind.PAVING, 12, 14, 12, 12, 15, 12);
        // Lightning rod sitting on top of a KEPT roof block
        put(Kind.KEPT, 25, 12, 25, 25, 12, 25);
        put(Kind.PAVING, 25, 13, 25, 25, 13, 25);
        Set<Pos> out = swept();
        assertEquals(Set.of(new Pos(6, 15, 6), new Pos(12, 14, 12), new Pos(12, 15, 12)), out);
    }

    @Test
    public void floatingNarrowCatwalkAndFencesGoWhileWallAndPlatformStay() {
        // 11 floating fences in a line
        put(Kind.PAVING, 5, 15, 5, 15, 15, 5);
        // Narrow 27-piece catwalk fragment (2 wide, max column vertical thickness 2, y climbs along x)
        for (int x = 5; x <= 13; x++) {
            int y = 20 + (x - 5) / 2;
            put(Kind.PAVING, x, y, 10, x, y, 11);
            if (x % 2 == 0 || x == 13) {
                put(Kind.PAVING, x, y + 1, 10, x, y + 1, 10);
            }
        }
        // Vertical 3x3 wall of planks (col span = 3) must stay
        put(Kind.PAVING, 30, 10, 30, 30, 12, 32);
        // Flat 3x3 platform of planks must stay
        put(Kind.PAVING, 20, 15, 20, 22, 15, 22);

        Set<Pos> out = swept();
        assertTrue("11 floating fences should be swept", out.contains(new Pos(5, 15, 5)));
        assertTrue("narrow floating catwalk should be swept", out.contains(new Pos(5, 20, 10)));
        assertTrue("vertical 3x3 wall must stay", out.stream().noneMatch(p -> p.x() == 30));
        assertTrue("flat 3x3 platform must stay", out.stream().noneMatch(p -> p.x() >= 20 && p.x() <= 22 && p.z() >= 20 && p.z() <= 22));
    }

    @Test
    public void isolatedOreInSmallFloatingClusterGoesWhileLargeMassOrKeptStays() {
        // Small floating dirt cluster (5 blocks) with 1 isolated ore -> swept
        put(Kind.EARTH, 5, 12, 5, 6, 12, 6);
        put(Kind.ORE, 5, 13, 5, 5, 13, 5);

        // Large floating stone/earth cluster (16 solid blocks) with 1 ore -> kept
        put(Kind.EARTH, 15, 12, 15, 18, 12, 18); // 4x4 = 16
        put(Kind.ORE, 16, 12, 16, 16, 12, 16);

        // Small floating cluster with 1 ore AND 1 KEPT block (e.g. chest) -> kept
        put(Kind.EARTH, 25, 12, 25, 26, 12, 25);
        put(Kind.ORE, 25, 13, 25, 25, 13, 25);
        put(Kind.KEPT, 26, 13, 25, 26, 13, 25);

        Set<Pos> out = swept();
        assertTrue("isolated ore in 5-block floating cluster should be swept", out.contains(new Pos(5, 13, 5)));
        assertEquals(5, out.size());
        assertTrue("16-block mass with ore must stay", out.stream().noneMatch(p -> p.x() >= 15 && p.x() <= 18));
        assertTrue("cluster with KEPT block must stay", out.stream().noneMatch(p -> p.x() >= 25 && p.x() <= 26));
    }

    @Test
    public void aFlightOfStairsInTheAirGoes() {
        for (int i = 0; i < 6; i++) { // planks, step and a railing beside them, all the way up
            put(Kind.PAVING, 10 + i, 14 + i, 10, 10 + i, 16 + i, 10);
            put(Kind.PAVING, 10 + i, 15 + i, 11, 10 + i, 16 + i, 11);
        }
        assertEquals(30, swept().size());
    }

    @Test
    public void aLumpOfHillThatRestsOnNothingGoes() {
        put(Kind.EARTH, 10, 15, 10, 14, 21, 14);
        assertEquals(175, swept().size());
    }
}
