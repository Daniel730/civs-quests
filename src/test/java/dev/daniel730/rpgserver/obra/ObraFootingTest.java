package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ObraFootingTest {

    @Test
    public void stepsOntoTheEarthThatRoseUnderThem() {
        assertEquals(new Pos(0, 66, 0), ObraFooting.closest(new Pos(0, 64, 0), p -> p.y() == 66));
    }

    @Test
    public void walksOutRatherThanClimbOntoARoof() {
        Pos found = ObraFooting.closest(new Pos(0, 64, 0), p -> p.x() == 3 ? p.y() == 64 : p.y() == 72);
        assertEquals(new Pos(3, 64, 0), found);
    }

    @Test
    public void findsNothingInsideAMountain() {
        assertNull(ObraFooting.closest(new Pos(0, 64, 0), p -> p.y() > 90));
    }
}
