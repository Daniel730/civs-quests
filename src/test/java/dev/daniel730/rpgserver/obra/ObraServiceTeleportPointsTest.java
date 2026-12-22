package dev.daniel730.rpgserver.obra;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraServiceTeleportPointsTest {

    @Test
    public void isPlacedAtSkipsUnplacedAndOriginPlaceholders() {
        ObraState.Work unplaced = new ObraState.Work("Kingdomshow", "ichiraku");
        unplaced.x = 2083;
        unplaced.y = 68;
        unplaced.z = -1964;
        unplaced.placed = false;
        assertFalse(ObraService.isPlacedAt(unplaced));

        ObraState.Work hokage = new ObraState.Work("Kingdomshow", "hokage");
        hokage.x = 0;
        hokage.y = 0;
        hokage.z = 0;
        hokage.placed = true;
        assertFalse(ObraService.isPlacedAt(hokage));

        ObraState.Work ichiraku = new ObraState.Work("Kingdomshow", "ichiraku");
        ichiraku.x = 2083;
        ichiraku.y = 68;
        ichiraku.z = -1964;
        ichiraku.placed = true;
        assertTrue(ObraService.isPlacedAt(ichiraku));

        assertFalse(ObraService.isPlacedAt(null));
    }
}
