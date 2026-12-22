package dev.daniel730.rpgserver.world;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class WorldEventHintTest {

    private final Location chest = new Location(mock(World.class), 137, 71, -205);

    @Test
    public void aVagueHintIsTrackedOnlyToWhereTheTextSays() {
        Location hinted = WorldEventService.hinted(chest, 40);

        assertEquals("perto de X 120, Z -200", WorldEventService.hint(chest, 40));
        assertEquals(120, hinted.getX(), 0);
        assertEquals(-200, hinted.getZ(), 0);
        assertTrue(Double.isNaN(hinted.getY()));
    }

    @Test
    public void anExactHintIsTrackedExactly() {
        assertEquals("em X 137, Y 71, Z -205", WorldEventService.hint(chest, 0));
        assertEquals(chest, WorldEventService.hinted(chest, 0));
    }
}
