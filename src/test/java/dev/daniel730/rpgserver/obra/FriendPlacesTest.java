package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.FriendPlaces.Spot;
import org.junit.Test;

import java.util.Random;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FriendPlacesTest {

    private final Random random = new Random(7);

    @Test
    public void anyLandWillDoButNeverTheSea() {
        for (int i = 0; i < 50; i++) {
            Spot spot = FriendPlaces.find(1000, -500, 400, 1100, Set.of(),
                    (x, z) -> x > 1000 ? "deep_ocean" : "plains", s -> true, random);
            double far = Math.hypot(spot.x() - 1000, spot.z() + 500);
            assertTrue(spot.x() <= 1000);
            assertTrue("" + far, far >= 400 && far <= 1100);
        }
    }

    @Test
    public void theClosestRingWithTheBiomeWins() {
        Spot spot = FriendPlaces.find(0, 0, 400, 2600, Set.of("cherry_grove"),
                (x, z) -> Math.hypot(x, z) > 1300 ? "cherry_grove" : "forest", s -> true, random);
        assertNotNull(spot);
        assertEquals(1450, Math.hypot(spot.x(), spot.z()), 160);
    }

    @Test
    public void nothingWhenThereIsNoSuchBiomeOrItIsNotAllowed() {
        assertNull(FriendPlaces.find(0, 0, 400, 1100, Set.of("desert"), (x, z) -> "plains", s -> true, random));
        assertNull(FriendPlaces.find(0, 0, 400, 1100, Set.of(), (x, z) -> "plains", s -> false, random));
    }
}
