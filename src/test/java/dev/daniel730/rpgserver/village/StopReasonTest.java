package dev.daniel730.rpgserver.village;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class StopReasonTest {

    @Test
    public void aFarmWithOnlyTheSimplestToolIsWorking() {
        // four recipes, one per hoe: the three better ones fail, the stone one runs
        assertNull(StopReason.of(4, false, 3, true, true, true, false, true));
        assertNull(StopReason.of(4, false, 3, false, false, false, false, true));
    }

    @Test
    public void tellsWhyAFarmStopped() {
        assertEquals(StopReason.SUPPLIES, StopReason.of(4, false, 4, true, true, false, false, true));
        assertEquals(StopReason.NO_CHEST, StopReason.of(4, false, 4, true, false, false, false, true));
        assertEquals(StopReason.OUTPUT_FULL, StopReason.of(4, false, 4, true, true, true, true, true));
        assertEquals(StopReason.POWER, StopReason.of(1, false, 1, true, true, true, false, false));
        assertEquals(StopReason.UNSEEN, StopReason.of(4, false, 4, false, false, false, false, true));
    }

    @Test
    public void leavesTheListAsSoonAsItIsRefilled() {
        assertNull(StopReason.of(4, false, 4, true, true, true, false, true));
    }

    @Test
    public void buildingsThatRunWithoutItemsNeverStop() {
        assertNull(StopReason.of(2, true, 2, true, true, false, false, true));
        assertNull(StopReason.of(0, false, 0, true, false, false, false, true));
    }
}
