package dev.daniel730.rpgserver.obra;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What goes along when a great work is taken down and raised somewhere else. */
public class ObraRefitTest {

    @Test
    public void playersBlocksAndFullChestsGoAlong() {
        assertTrue(ObraRefit.theirs(null, "purpur_block", false, false));
        assertTrue(ObraRefit.theirs("spruce_planks", "gold_block", false, false));
        assertTrue(ObraRefit.theirs("barrel[facing=up]", "barrel", false, true));
    }

    @Test
    public void theDrawingAndTheGroundStay() {
        assertFalse(ObraRefit.theirs("barrel[facing=up]", "barrel", false, false));
        assertFalse(ObraRefit.theirs("spruce_planks", "air", false, false));
        assertFalse(ObraRefit.theirs(null, "grass_block", true, false));
        assertFalse(ObraRefit.theirs("lightning_rod[facing=up]", "exposed_lightning_rod", false, false));
    }
}
