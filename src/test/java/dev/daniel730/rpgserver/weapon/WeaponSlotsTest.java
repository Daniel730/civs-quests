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
    public void picksTheClosestFreeHotbarSlot() {
        storage[4] = Material.IRON_SWORD;
        storage[3] = Material.BREAD;
        assertEquals(5, WeaponSlots.freeHotbar(storage, 4));
    }

    @Test
    public void fullHotbarUsesTheBackpack() {
        for (int i = 0; i < 10; i++) {
            storage[i] = Material.DIRT;
        }
        assertEquals(WeaponSlots.NONE, WeaponSlots.freeHotbar(storage, 0));
        assertEquals(10, WeaponSlots.freeBackpack(storage));
        java.util.Arrays.fill(storage, Material.DIRT);
        assertEquals(WeaponSlots.NONE, WeaponSlots.freeBackpack(storage));
    }

    @Test
    public void findsTheWeaponEvenIfItWasMoved() {
        storage[0] = Material.STONE_SWORD;
        storage[12] = Material.IRON_SWORD;
        assertEquals(12, WeaponSlots.find(storage, 12, Material.IRON_SWORD));
        assertEquals(12, WeaponSlots.find(storage, 3, Material.IRON_SWORD));
    }

    @Test
    public void fallsBackToTheHotbarOnly() {
        storage[20] = Material.IRON_SWORD;
        assertEquals(WeaponSlots.NONE, WeaponSlots.find(storage, 0, null));
        storage[7] = Material.STONE_AXE;
        assertEquals(7, WeaponSlots.find(storage, 0, null));
        assertEquals(7, WeaponSlots.find(storage, 2, Material.TRIDENT));
    }
}
