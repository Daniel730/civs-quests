package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraModel.Entry;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** A floor that somebody made over the town is ground of its own. */
public class ObraUpperFloorTest {

    private static ObraTerrain town() {
        ObraTerrain t = new ObraTerrain(-20, -20, 41);
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                boolean deck = x >= 0;
                t.set(x, z, deck ? 90 : 64, deck ? 90 : 64, false);
                t.setCrust(x, z, deck ? 1 : ObraTerrain.THICK);
            }
        }
        return t;
    }

    @Test
    public void housesUnderTheFloorDoNotTakeIt() {
        ObraTerrain t = town().tiered();
        t.take(-10, -5, 10, 5, 75);
        assertTrue(t.taken(-5, 0));
        assertFalse(t.taken(5, 0));
        t.take(2, 2, 6, 6, 95); // one that reaches through it does
        assertTrue(t.taken(4, 4));
    }

    @Test
    public void withoutUpperFloorsTheWholeColumnIsTaken() {
        ObraTerrain t = town();
        t.take(-10, -5, 10, 5, 75);
        assertTrue(t.taken(5, 0));
    }

    @Test
    public void thinFloorIsADeckWithAGapUnderIt() {
        ObraTerrain t = town();
        assertTrue(t.deck(new Rect(2, 2, 10, 10)));
        assertFalse(t.deck(new Rect(-15, 2, -5, 10)));
        assertTrue(t.gapUnder(5, 5, 90));
        assertFalse(t.gapUnder(-5, 5, 64));
        assertEquals(3, ObraTerrain.crust(y -> y >= 88, 90));
    }

    @Test
    public void hallUnderTheBuildingGoesDownIntoTheRock() {
        List<Entry> hall = new ArrayList<>();
        for (int y = 80; y <= 85; y++) {
            hall.add(new Entry(0, y, 0, 0));
        }
        hall.add(new Entry(0, 91, 0, 0));
        ObraModel model = new ObraModel(List.of("minecraft:stone"), List.of(List.of(new Entry(0, 84, 0, 0)), hall));
        ObraModel sunk = ObraCellar.sink(model, 1, 86, 0, (x, y, z) -> y <= 64);
        assertEquals(model.stages().get(0), sunk.stages().get(0));
        assertTrue(sunk.stages().get(1).stream().filter(e -> e.y() != 91).allMatch(e -> e.y() < 64));
        assertTrue(sunk.stages().get(1).contains(new Entry(0, 91, 0, 0)));
        assertSame(model, ObraCellar.sink(model, 2, 86, 0, (x, y, z) -> false));
    }

    @Test
    public void workWithTheFloorRoundItStandsUpstairs() {
        Set<Long> deck = new HashSet<>();
        for (int x = 0; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                deck.add(ObraTerraform.columnKey(x, z));
            }
        }
        assertTrue(CivsTown.onDeck(new Rect(1, 1, 10, 10), deck));
        assertFalse(CivsTown.onDeck(new Rect(-12, 1, -2, 10), deck));
    }
}
