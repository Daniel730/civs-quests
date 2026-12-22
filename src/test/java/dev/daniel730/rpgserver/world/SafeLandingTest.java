package dev.daniel730.rpgserver.world;

import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.assertEquals;

public class SafeLandingTest {

    private static int floor(int from, Integer... solid) {
        Set<Integer> blocks = Set.of(solid);
        return SafeLanding.floor(from, 318, y -> !blocks.contains(y), blocks::contains);
    }

    @Test
    public void staysWhereThereIsRoomAndAFloor() {
        assertEquals(69, floor(69, 68, 75));
    }

    @Test
    public void standsOnTheBlockThatMarksTheTownInsteadOfTheRoof() {
        assertEquals(70, floor(69, 68, 69, 75, 76));
    }

    @Test
    public void skipsGapsThatAreTooLow() {
        assertEquals(73, floor(69, 68, 70, 72));
    }

    @Test
    public void neverPicksAPlaceInTheAir() {
        assertEquals(Integer.MIN_VALUE, floor(69, 40));
    }

    @Test
    public void stopsBelowTheTopOfTheWorld() {
        assertEquals(Integer.MIN_VALUE, SafeLanding.floor(318, 317, y -> true, y -> true));
    }
}
