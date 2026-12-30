package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPlanner.Piece;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.function.IntBinaryOperator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ObraLedgeTest {

    /** A steep mountain in the west with a shelf at 90, the plain at 64. */
    private static final IntBinaryOperator MOUNTAIN = (x, z) -> x < -30 ? 90 : x < -10 ? 90 - (x + 30) * 26 / 20 : 64;
    private static final Piece HOUSE = new Piece("casa", 4, "casas", new Spot(20, 65, 0, 0));

    private static ObraTerrain land() {
        ObraTerrain t = new ObraTerrain(-60, -60, 121);
        for (int x = -60; x <= 60; x++) {
            for (int z = -60; z <= 60; z++) {
                int y = MOUNTAIN.applyAsInt(x, z);
                t.set(x, z, y, y, x >= -8); // the plain is full
            }
        }
        return t;
    }

    @Test
    public void aHouseWithoutRoomGetsALedgeOverTheRoofsBelow() {
        ObraTerrain land = land();
        Map<Piece, ObraLedge.Place> found = ObraLedge.find(land, (x, z) -> x >= -8 ? 70 : 0, 0, 0, 50,
                c -> ObraTerraform.columnX(c) < -31, List.of(HOUSE)); // the shelf itself is somebody else's
        ObraLedge.Place at = found.get(HOUSE);
        assertNotNull(at);
        assertTrue(at.ledge().level() >= 79); // nine over the roofs
        assertEquals(at.ledge().level() + 1, at.spot().y());
        assertTrue(at.ledge().area().minX() >= -31);
        assertTrue("ground there now", land.taken(at.spot().x(), at.spot().z()));
    }

    @Test
    public void nothingIsBuiltOverARoofThatIsTooHigh() {
        for (int roof : new int[]{66, 88}) {
            assertEquals(roof > 80, ObraLedge.find(land(), (x, z) -> x >= -8 ? roof : 0, 0, 0, 50,
                    c -> ObraTerraform.columnX(c) < -20, List.of(HOUSE)).isEmpty());
        }
    }

    @Test
    public void columnsThatKeepTheSkyStayFree() {
        assertTrue(ObraLedge.find(land(), (x, z) -> 0, 0, 0, 50, c -> true, List.of(HOUSE)).isEmpty());
    }

    @Test
    public void theLedgeIsRockWithGrassOnTopAndTheGroundBelowStays() {
        ObraLedge ledge = new ObraLedge(new ObraShape.Rect(-28, -8, -14, 8), 90);
        Map<Pos, String> blocks = ObraShelf.grow(ledge.columns(), 90, (x, z) -> MOUNTAIN.applyAsInt(x, z),
                ObraReliefTest.ground(MOUNTAIN));
        ledge.columns().forEach(c -> assertEquals("grass_block",
                blocks.get(new Pos(ObraTerraform.columnX(c), 90, ObraTerraform.columnZ(c)))));
        blocks.forEach((p, state) -> assertTrue(p + " " + state, p.y() > MOUNTAIN.applyAsInt(p.x(), p.z())
                || !state.equals("air")));
        assertTrue(blocks.values().stream().anyMatch(s -> s.startsWith("stone")));
    }
}
