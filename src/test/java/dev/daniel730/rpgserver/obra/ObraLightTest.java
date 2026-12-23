package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Two glowstones in the grass once kept the training ground out of a whole square. */
public class ObraLightTest {

    @Test
    public void onlyBlocksForLightCount() {
        assertTrue(ObraItems.light(Material.GLOWSTONE));
        assertTrue(ObraItems.light(Material.SEA_LANTERN));
        assertFalse(ObraItems.light(Material.STONE_BRICKS));
        assertFalse(ObraItems.light(Material.CHEST));
    }
}
