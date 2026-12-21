package dev.daniel730.rpgserver.world;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NewcomerServiceTest {

    private static final long HOUR = NewcomerService.TICKS_PER_HOUR;

    @Test
    public void onlyLowHourPlayersArriveAndOnlyOnce() {
        assertTrue(NewcomerService.shouldArrive(false, 0, 5));
        assertTrue(NewcomerService.shouldArrive(false, 3 * HOUR, 5));
        assertFalse(NewcomerService.shouldArrive(false, 5 * HOUR, 5));
        assertFalse(NewcomerService.shouldArrive(true, 0, 5));
    }

    @Test
    public void protectionFollowsPlayTime() {
        assertFalse(NewcomerService.protectionActive(null, 0));
        assertTrue(NewcomerService.protectionActive(5 * HOUR, 5 * HOUR - 1));
        assertFalse(NewcomerService.protectionActive(5 * HOUR, 5 * HOUR));
        assertFalse(NewcomerService.protectionActive(0L, 0));
    }
}
