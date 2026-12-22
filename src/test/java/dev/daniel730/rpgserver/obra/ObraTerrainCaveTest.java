package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraTerrain.Cave;
import dev.daniel730.rpgserver.obra.ObraTerrain.Kind;
import org.junit.Test;

import java.util.function.IntFunction;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Only the inside of a mountain is read as a cave; everything else is read from the sky. */
public class ObraTerrainCaveTest {

    /** Rock up to 64 and, above it, the given blocks: r rock, t tree, b built, anything else air. */
    private static IntFunction<Kind> column(String above) {
        return y -> y <= 64 ? Kind.ROCK : y - 65 >= above.length() ? Kind.OPEN : switch (above.charAt(y - 65)) {
            case 'r' -> Kind.ROCK;
            case 't' -> Kind.PLANT;
            case 'b' -> Kind.BUILT;
            default -> Kind.OPEN;
        };
    }

    private static Cave cave(String above, int refY) {
        return ObraTerrain.cave(column(above), 0, 64 + above.length(), refY);
    }

    private static boolean underground(String above, int groundY) {
        return ObraTerrain.underground(column(above), groundY, 64 + above.length());
    }

    @Test
    public void treesRoofsAndTheRingOfLightAreNotCaves() {
        for (String above : new String[]{"....ttttt", "....bbbbbb", "....rr", "....b.....................b"}) {
            assertNull(above, cave(above, 64));
            assertFalse(above, underground(above, 64));
        }
    }

    @Test
    public void higherGroundSeenFromTheValleyIsOpen() {
        assertNull(cave("", 60));
        assertFalse(underground("", 58));
    }

    @Test
    public void caveGivesItsFloorAndKeepsWhatWasBuiltInside() {
        assertEquals(new Cave(64, 64, false), cave("....rrrrr", 66));
        assertEquals(new Cave(64, 64, true), cave("...bb.rrrr", 64));
        assertTrue(underground("....rrrrr", 64));
    }

    @Test
    public void houseRightOverTheCaveKeepsItsGround() {
        assertEquals(new Cave(64, 64, true), cave("....rrrrrbbbb", 64));
        assertEquals(new Cave(64, 64, false), cave("...." + "r".repeat(30) + "bbbb", 64));
    }

    @Test
    public void solidRockIsAWallToDigInto() {
        String mountain = "r".repeat(40);
        assertEquals(new Cave(70, 76, false), cave(mountain, 70));
        assertTrue(underground(mountain, 70));
        assertTrue(cave("r".repeat(8) + "b" + "r".repeat(30), 70).built());
    }

    @Test
    public void bumpOnASlopeIsCutOpenInsteadOfHollowed() {
        assertFalse(underground("r".repeat(10), 64));
    }
}
