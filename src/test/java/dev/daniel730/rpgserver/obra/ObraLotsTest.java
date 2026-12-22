package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraLots.Design;
import dev.daniel730.rpgserver.obra.ObraLots.Lot;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Ground kept for the great buildings. */
public class ObraLotsTest {

    private static final int RADIUS = 30;
    private static final List<String> KINDS = List.of("castelo", "treino");

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private File file;
    private ObraState state;
    private ObraLots lots;

    @Before
    public void setUp() {
        file = new File(folder.getRoot(), "obras-state.yml");
        state = new ObraState(file);
        lots = new ObraLots(state);
    }

    private static ObraTerrain flat() {
        ObraTerrain t = new ObraTerrain(-40, -40, 81);
        for (int x = -40; x <= 40; x++) {
            for (int z = -40; z <= 40; z++) {
                t.setGround(x, z, 63);
            }
        }
        return t;
    }

    /** Square slab. */
    private static Design design(String id, int side) {
        Map<Pos, String> blocks = new HashMap<>();
        for (int x = 0; x < side; x++) {
            for (int z = 0; z < side; z++) {
                blocks.put(new Pos(x, 0, z), "stone");
            }
        }
        return new Design(id, ObraShape.of(ObraGrid.model(List.of(blocks))), RADIUS, 4);
    }

    private static Lot lot(String category, int x, boolean planned) {
        return new Lot(category, "obra", new Spot(x, 64, 5, 1), new Rect(x - 5, 0, x + 5, 10), planned);
    }

    private static Map<String, Lot> search(ObraTerrain terrain, Map<String, List<Design>> kinds) {
        return ObraLots.search(terrain, 0, 0, RADIUS, kinds);
    }

    @Test
    public void everyKindGetsItsOwnGround() {
        ObraTerrain terrain = flat();
        terrain.take(-4, -4, 4, 4);
        Map<String, Lot> found = search(terrain, Map.of("castelo", List.of(design("castelo", 21)),
                "treino", List.of(design("kame", 15)), "loja", List.of(design("mercado", 11))));
        assertEquals(3, found.size());
        List<Lot> all = List.copyOf(found.values());
        for (Lot a : all) {
            assertFalse(ObraLots.overlap(a.rect(), new Rect(-4, -4, 4, 4)));
            assertTrue(a.rect().minX() >= -RADIUS && a.rect().maxX() <= RADIUS);
            all.stream().filter(b -> b != a).forEach(b -> assertFalse(ObraLots.overlap(a.rect(), b.rect())));
        }
        assertEquals(21, found.get("castelo").width());
        assertEquals(21, found.get("castelo").depth());
    }

    @Test
    public void theLargestDesignThatFitsWins() {
        List<Design> castles = List.of(design("pequeno", 15), design("grande", 31));
        assertEquals("grande", search(flat(), Map.of("castelo", castles)).get("castelo").obra());
        ObraTerrain full = flat();
        full.take(-40, -8, 40, 40); // only a strip is left
        assertEquals("pequeno", search(full, Map.of("castelo", castles)).get("castelo").obra());
        full.take(-40, -40, 40, 40);
        assertTrue(search(full, Map.of("castelo", castles)).isEmpty());
    }

    @Test
    public void steepGroundIsBetterThanNothing() {
        ObraTerrain hill = flat();
        for (int x = -40; x <= 40; x++) {
            for (int z = -40; z <= 40; z++) {
                hill.setGround(x, z, 63 + Math.floorMod(x, 7));
            }
        }
        assertEquals("castelo", search(hill, Map.of("castelo", List.of(design("castelo", 15)))).get("castelo").obra());
    }

    @Test
    public void suggestionsStayOutOfTheLotsOfOthers() {
        ObraTerrain terrain = flat();
        Rect kept = new Rect(-40, -40, 40, 5);
        terrain.hold(kept);
        List<Spot> spots = design("casa", 9).shape().suggest(terrain, 0, 0, RADIUS, 0, 4, 3);
        assertFalse(spots.isEmpty());
        spots.forEach(s -> assertFalse(ObraLots.overlap(kept, design("casa", 9).shape().rect(s))));
        assertEquals("quem aponta à mão ainda pode, se o dono liberar", 0, terrain.takenIn(-40, -40, 40, 5));
    }

    @Test
    public void aSmallBuildingHitsTheLotOnlyWhereTheyTouch() {
        List<Lot> kept = List.of(lot("castelo", 10, false));
        assertEquals("castelo", ObraLots.hit(kept, new Rect(15, 10, 20, 20)).category());
        assertNull(ObraLots.hit(kept, new Rect(16, 0, 20, 20)));
    }

    @Test
    public void theOwnerLetsGoAndAsksAgain() {
        lots.keep("Vila", lot("castelo", 10, false));
        assertEquals(List.of("treino"), lots.pending("Vila", KINDS));
        lots.release("Vila", "castelo");
        assertTrue(lots.kept("Vila", KINDS).isEmpty());
        assertTrue(lots.released("Vila", "castelo"));
        assertEquals("não volta sozinho", List.of("treino"), lots.pending("Vila", KINDS));
        lots.found("Vila", KINDS, Map.of("castelo", lot("castelo", 10, false)));
        assertTrue("liberado enquanto o mestre media", lots.kept("Vila", KINDS).isEmpty());
        assertTrue(lots.full("Vila", "treino"));
        assertEquals("quem não coube espera", List.of(), lots.pending("Vila", KINDS));
        lots.want("Vila", "castelo");
        lots.want("Vila", "treino");
        assertEquals(KINDS, lots.pending("Vila", KINDS));
    }

    @Test
    public void aLotEndsWhenItsKindIsPlaced() {
        lots.keep("Vila", lot("castelo", 10, false));
        assertEquals(1, lots.kept("Vila", KINDS).size());
        assertTrue(lots.kept("Vila", List.of("treino")).isEmpty());
        assertTrue(lots.kept("Benders", KINDS).isEmpty());
    }

    @Test
    public void onlyPlannedLotsSurviveSomethingGreatOnTop() {
        lots.keep("Vila", lot("castelo", 10, false));
        lots.keep("Vila", lot("treino", 10, true));
        lots.covered("Vila", new Rect(12, 5, 30, 30));
        assertEquals(List.of("treino"), lots.kept("Vila", KINDS).stream().map(Lot::category).toList());
    }

    @Test
    public void lotsSurviveARestart() throws Exception {
        lots.keep("Vila", lot("castelo", 10, true));
        lots.keep("Vila", lot("treino", -20, false));
        lots.release("Vila", "loja");
        state.save();
        ObraLots again = new ObraLots(new ObraState(file));
        assertEquals(List.of(lot("castelo", 10, true), lot("treino", -20, false)), again.kept("Vila", KINDS));
        assertTrue(again.released("Vila", "loja"));

        lots.release("Vila", "castelo");
        lots.want("Vila", "loja");
        state.save();
        again = new ObraLots(new ObraState(file));
        assertEquals(List.of(lot("treino", -20, false)), again.kept("Vila", KINDS));
        assertFalse(again.released("Vila", "loja"));
    }
}
