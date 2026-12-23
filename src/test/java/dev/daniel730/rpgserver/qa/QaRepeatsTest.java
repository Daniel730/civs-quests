package dev.daniel730.rpgserver.qa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class QaRepeatsTest {

    @Test
    public void lateRepeatsAreLeftOutAndCounted() {
        QaRepeats repeats = new QaRepeats(1000, 2);
        assertEquals(0, repeats.admit("a", 0));
        assertEquals(0, repeats.admit("a", 1));
        assertEquals(-1, repeats.admit("a", 2));
        assertEquals(-1, repeats.admit("a", 3));
        assertEquals(0, repeats.admit("b", 3));
        assertEquals("two were left out", 2, repeats.admit("a", 1500));
        assertEquals(0, repeats.admit("a", 3000));
    }
}
