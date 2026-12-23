package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.world.ReforestationService.Offset;
import org.bukkit.Material;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ReforestationServiceTest {

    @Test
    public void triesWhereTheSaplingFellFirstAndThenOutwards() {
        List<Offset> offsets = ReforestationService.offsets(4);
        assertEquals(81, offsets.size());
        assertEquals(new Offset(0, 0), offsets.get(0));
        int last = 0;
        for (Offset o : offsets) {
            int distance = Math.max(Math.abs(o.dx()), Math.abs(o.dz()));
            assertTrue(distance >= last);
            last = distance;
        }
        assertEquals(List.of(new Offset(0, 0)), ReforestationService.offsets(0));
    }

    @Test
    public void firstFourSpotsFormTheSquareDarkOaksNeed() {
        assertEquals(Set.of(new Offset(0, 0), new Offset(0, 1), new Offset(1, 0), new Offset(1, 1)),
                Set.copyOf(ReforestationService.offsets(4).subList(0, 4)));
        assertTrue(ReforestationService.growsInSquares(Material.DARK_OAK_SAPLING));
        assertFalse(ReforestationService.growsInSquares(Material.CHERRY_SAPLING));
    }

    @Test
    public void petalsGiveTheirPlaceButOtherFlowersDoNot() {
        assertTrue(ReforestationService.isPetals(Material.PINK_PETALS));
        assertTrue(ReforestationService.isPetals(Material.WILDFLOWERS));
        assertFalse(ReforestationService.isPetals(Material.POPPY));
    }
}
