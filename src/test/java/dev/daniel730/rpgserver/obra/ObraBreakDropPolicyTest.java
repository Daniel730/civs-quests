package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraBreakDropPolicyTest {

    @Test
    public void utilityBedsAndLeavesDropNormally() {
        for (Material m : new Material[]{
                Material.CHEST, Material.BARREL, Material.FURNACE, Material.CRAFTING_TABLE,
                Material.HAY_BLOCK, Material.LANTERN, Material.TORCH, Material.RED_BED,
                Material.OAK_LEAVES, Material.BEEHIVE, Material.BEE_NEST, Material.COMPOSTER
        }) {
            assertTrue("Expected utility drop: " + m, ObraItems.isUtilityDrop(m));
            assertTrue("Expected droppable: " + m, ObraItems.droppable(m));
        }
    }

    @Test
    public void valuableAndStructuralBlocksAreNotUtilityDrops() {
        for (Material m : new Material[]{
                Material.DIAMOND_BLOCK, Material.GOLD_BLOCK, Material.OBSIDIAN, Material.TNT,
                Material.STONE_BRICKS, Material.OAK_PLANKS, Material.OAK_LOG, Material.IRON_BARS,
                Material.WATER, Material.LAVA
        }) {
            assertFalse("Expected non-utility drop: " + m, ObraItems.isUtilityDrop(m));
        }
    }
}
