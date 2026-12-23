package dev.daniel730.rpgserver.weapon;

import org.bukkit.Material;

/** Where a weapon goes when it is put away and where it is when it is drawn. Slots 0-8 are the hotbar. */
final class WeaponSlots {

    static final int HOTBAR = 9;
    static final int NONE = -1;

    private WeaponSlots() {
    }

    static boolean isWeapon(Material type) {
        String name = type.name();
        return name.endsWith("_SWORD") || name.endsWith("_AXE") || name.endsWith("_SPEAR")
                || type == Material.MACE || type == Material.TRIDENT
                || type == Material.BOW || type == Material.CROSSBOW;
    }

    /** The free hotbar slot closest to the held one, or {@link #NONE}. */
    static int freeHotbar(Material[] storage, int held) {
        int best = NONE;
        for (int i = 0; i < HOTBAR; i++) {
            if (i != held && storage[i] == null
                    && (best == NONE || Math.abs(i - held) < Math.abs(best - held))) {
                best = i;
            }
        }
        return best;
    }

    /** A free slot of the backpack, or {@link #NONE}. */
    static int freeBackpack(Material[] storage) {
        for (int i = HOTBAR; i < storage.length; i++) {
            if (storage[i] == null) {
                return i;
            }
        }
        return NONE;
    }

    /**
     * The weapon to draw: the one put away, where it was left or wherever the player moved it to, and
     * otherwise the first weapon of the hotbar.
     */
    static int find(Material[] storage, int lastSlot, Material lastType) {
        if (lastType != null) {
            if (storage[lastSlot] == lastType) {
                return lastSlot;
            }
            for (int i = 0; i < storage.length; i++) {
                if (storage[i] == lastType) {
                    return i;
                }
            }
        }
        for (int i = 0; i < HOTBAR; i++) {
            if (storage[i] != null && isWeapon(storage[i])) {
                return i;
            }
        }
        return NONE;
    }
}
