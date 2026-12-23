package dev.daniel730.rpgserver.weapon;

import org.bukkit.Material;

/** What counts as a weapon and where it returns to when drawn. Slots 0-8 are the hotbar. */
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

    /**
     * The hotbar slot for the drawn weapon: the one it came from, the held one, or the first free one.
     * {@link #NONE} when the hotbar is full.
     */
    static int drawInto(Material[] storage, int home, int held) {
        if (storage[home] == null) {
            return home;
        }
        return storage[held] == null ? held : free(storage, 0, HOTBAR);
    }

    /** A free slot of the backpack, or {@link #NONE}. */
    static int freeBackpack(Material[] storage) {
        return free(storage, HOTBAR, storage.length);
    }

    private static int free(Material[] storage, int from, int to) {
        for (int i = from; i < to; i++) {
            if (storage[i] == null) {
                return i;
            }
        }
        return NONE;
    }
}
