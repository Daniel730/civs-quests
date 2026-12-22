package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.Test;

import java.util.List;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ObraStorageTest {

    private static ItemStack plainStack(Material material, int amount) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenReturn(amount);
        when(stack.isEmpty()).thenReturn(amount <= 0);
        when(stack.hasItemMeta()).thenReturn(false);
        return stack;
    }

    private static ItemStack metaStack(Material material, int amount) {
        ItemStack stack = plainStack(material, amount);
        when(stack.hasItemMeta()).thenReturn(true);
        return stack;
    }

    @Test
    public void countsAndTakesAcrossInventoryAndChestsSkippingMetaItems() {
        ItemStack[] playerInv = new ItemStack[]{
                plainStack(Material.OAK_LOG, 10),
                metaStack(Material.OAK_LOG, 64)
        };
        ItemStack[] chest1 = new ItemStack[]{
                plainStack(Material.OAK_LOG, 20),
                plainStack(Material.STONE, 15)
        };
        ItemStack[] chest2 = new ItemStack[]{
                plainStack(Material.OAK_LOG, 30)
        };

        Predicate<ItemStack> matcher = s -> !s.hasItemMeta() && s.getType() == Material.OAK_LOG;
        assertEquals(60, ObraStorage.countInArrays(List.of(playerInv, chest1, chest2), matcher));

        int taken = ObraStorage.takeFromArrays(List.of(playerInv, chest1, chest2), matcher, 25);
        assertEquals(25, taken);
        // playerInv[0] (10) fully consumed -> null; meta item untouched
        assertNull(playerInv[0]);
        // chest1[0] had 20, 15 taken -> setAmount(5) called
        org.mockito.Mockito.verify(chest1[0]).setAmount(5);
    }

    @Test
    public void takeStopsWhenAmountExceedsAvailable() {
        ItemStack[] chest = new ItemStack[]{plainStack(Material.COBBLESTONE, 12)};
        Predicate<ItemStack> matcher = s -> !s.hasItemMeta() && s.getType() == Material.COBBLESTONE;

        int taken = ObraStorage.takeFromArrays(List.<ItemStack[]>of(chest), matcher, 50);
        assertEquals(12, taken);
        assertNull(chest[0]);
    }
}
