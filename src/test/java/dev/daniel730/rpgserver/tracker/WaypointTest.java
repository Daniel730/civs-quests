package dev.daniel730.rpgserver.tracker;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class WaypointTest {

    private static final float SOUTH = 0f;
    private static final float WEST = 90f;

    private final World world = mock(World.class);

    private Waypoint at(double x, double y, double z) {
        return new Waypoint("Meteoro", world, x, y, z, Color.ORANGE, 1000L);
    }

    private Location player(double x, double y, double z) {
        return new Location(world, x, y, z);
    }

    @Test
    public void arrivesOnlyCloserThanSixBlocks() {
        assertTrue(at(5.9, 64, 0).reachedFrom(player(0, 64, 0)));
        assertFalse(at(6, 64, 0).reachedFrom(player(0, 64, 0)));
    }

    @Test
    public void standingInACaveUnderTheTargetIsNotArriving() {
        assertFalse(at(0, 64, 0).reachedFrom(player(0, 20, 0)));
        assertTrue(at(0, Double.NaN, 0).reachedFrom(player(0, 20, 0)));
    }

    @Test
    public void theArrowTurnsWithThePlayer() {
        assertEquals("↑", at(0, 64, 100).arrow(player(0, 64, 0), SOUTH));
        assertEquals("→", at(-100, 64, 0).arrow(player(0, 64, 0), SOUTH));
        assertEquals("←", at(100, 64, 0).arrow(player(0, 64, 0), SOUTH));
        assertEquals("↓", at(0, 64, -100).arrow(player(0, 64, 0), SOUTH));
        assertEquals("↑", at(-100, 64, 0).arrow(player(0, 64, 0), WEST));
        assertEquals("↗", at(-100, 64, 100).arrow(player(0, 64, 0), 360f));
    }

    @Test
    public void theHudShowsDistanceDirectionAndHeight() {
        assertEquals("§b➤ §fMeteoro §7· §e30 m ↑", at(0, 64, 30).hud(player(0, 64, 0), SOUTH));
        assertEquals("§b➤ §fMeteoro §7· §e50 m ↑ §7(40 acima)", at(0, 60, 30).hud(player(0, 20, 0), SOUTH));
        assertEquals("§b➤ §fMeteoro §7· §e50 m ↑ §7(40 abaixo)", at(0, 20, 30).hud(player(0, 60, 0), SOUTH));
        assertEquals("§b➤ §fMeteoro §7· §e30 m ↑", at(0, Double.NaN, 30).hud(player(0, 20, 0), SOUTH));
    }

    @Test
    public void expiresAtItsTime() {
        assertFalse(at(0, 0, 0).expired(999));
        assertTrue(at(0, 0, 0).expired(1000));
    }
}
