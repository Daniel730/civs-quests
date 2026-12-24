package dev.daniel730.rpgserver.world;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EventStrengthTest {

    @Test
    public void hordesNeverAppearInsideTheSquareOfTheTown() {
        for (int degrees = 0; degrees < 360; degrees++) {
            double[] at = WorldEventService.aroundSquare(Math.toRadians(degrees), 86);
            assertEquals(86, Math.max(Math.abs(at[0]), Math.abs(at[1])), 1e-6);
        }
    }

    @Test
    public void theBossComesBackStrongerUpToALimit() {
        assertEquals(1.0, WorldEventService.growth(0, 0.15, 2.5), 1e-9);
        assertEquals(1.45, WorldEventService.growth(3, 0.15, 2.5), 1e-9);
        assertEquals(2.5, WorldEventService.growth(50, 0.15, 2.5), 1e-9);
        assertEquals(1.0, WorldEventService.growth(-1, 0.15, 2.5), 1e-9);
    }
}
