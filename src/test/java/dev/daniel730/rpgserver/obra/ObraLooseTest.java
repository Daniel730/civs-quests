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
}
