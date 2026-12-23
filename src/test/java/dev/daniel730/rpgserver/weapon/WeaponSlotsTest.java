package dev.daniel730.rpgserver.weapon;

import org.bukkit.Material;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WeaponSlotsTest {

    private final Material[] storage = new Material[36];

    @Test
    public void toolsAreNotWeapons() {
        assertTrue(WeaponSlots.isWeapon(Material.IRON_SWORD));
        assertTrue(WeaponSlots.isWeapon(Material.DIAMOND_AXE));
        assertTrue(WeaponSlots.isWeapon(Material.BOW));
        assertFalse(WeaponSlots.isWeapon(Material.DIAMOND_PICKAXE));
        assertFalse(WeaponSlots.isWeapon(Material.TORCH));
        assertFalse(WeaponSlots.isWeapon(Material.AIR));
    }

    @Test
    public void returnsToTheSlotItCameFrom() {
        assertEquals(3, WeaponSlots.drawInto(storage, 3, 0));
    }

    @Test
    public void takesAnotherSlotWhenItsOwnIsTaken() {
        storage[3] = Material.BREAD;
        assertEquals(5, WeaponSlots.drawInto(storage, 3, 5));
        storage[5] = Material.TORCH;
        assertEquals(0, WeaponSlots.drawInto(storage, 3, 5));
    }

    @Test
    public void fullHotbarNeedsTheBackpack() {
        java.util.Arrays.fill(storage, 0, 10, Material.DIRT);
        assertEquals(WeaponSlots.NONE, WeaponSlots.drawInto(storage, 0, 0));
        assertEquals(10, WeaponSlots.freeBackpack(storage));
        java.util.Arrays.fill(storage, Material.DIRT);
        assertEquals(WeaponSlots.NONE, WeaponSlots.freeBackpack(storage));
    }
}
