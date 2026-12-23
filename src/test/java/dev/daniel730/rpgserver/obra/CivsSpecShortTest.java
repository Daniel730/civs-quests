package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsSpec.Need;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** Only the blocks that a building needs to work are given to whoever breaks them; the rest was never paid for. */
public class CivsSpecShortTest {

    private static final CivsSpec SPEC = new CivsSpec("sheep_farm", "chest", 3, 3, List.of(
            new Need(Set.of("oak_log", "birch_log"), 2), new Need(Set.of("white_wool"), 1)));
    private static final Pos A = new Pos(1, 0, 0);
    private static final Pos B = new Pos(2, 0, 0);
    private static final Pos SPARE = new Pos(3, 0, 0);
    private static final Pos WOOL = new Pos(0, -1, 0);

    private static Map<Pos, String> farm() {
        return new HashMap<>(Map.of(A, "birch_log", B, "birch_log", WOOL, "white_wool", new Pos(0, 2, 0), "stone"));
    }

    @Test
    public void theLastNeededOnesCount() {
        Need need = SPEC.shortWithout(farm(), 0, A);
        assertEquals(1, need.amount());
        assertEquals(Set.of("oak_log", "birch_log"), need.any());
    }

    @Test
    public void whatIsLeftOverDoesNot() {
        Map<Pos, String> farm = farm();
        farm.put(SPARE, "oak_log");
        assertNull(SPEC.shortWithout(farm, 0, A));
        assertNull(SPEC.shortWithout(farm, 0, new Pos(0, 2, 0)));
        assertNull(SPEC.shortWithout(farm, 0, new Pos(-3, 0, 0)));
    }

    @Test
    public void aFarmThatAlreadyStoppedFallsShorter() {
        Map<Pos, String> farm = farm();
        farm.remove(A);
        assertEquals(2, SPEC.shortWithout(farm, 0, B).amount());
    }
}
