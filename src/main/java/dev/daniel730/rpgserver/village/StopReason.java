package dev.daniel730.rpgserver.village;

/** Why a building that uses up items is not working. */
public enum StopReason {
    BLOCKS,
    NO_CHEST,
    SUPPLIES,
    OUTPUT_FULL,
    POWER,
    /** Stopped the last time Civs ran it, but its chests are not loaded now to tell why. */
    UNSEEN;

    /**
     * Most farms have one recipe per tool and need only one of them, so a building only counts as stopped when
     * none of its recipes can run.
     *
     * @param recipes  recipes that ask for items
     * @param others   whether it also has recipes that ask for nothing, which keep it working
     * @param failing  recipes that failed the last time Civs ran the building
     * @param stocked  whether the chest has everything for at least one recipe
     * @param full     whether there is no room for what the stocked recipe makes
     * @param powered  whether the town has the power the stocked recipe asks for
     * @return null when it works
     */
    public static StopReason of(int recipes, boolean others, int failing, boolean loaded, boolean chest,
                                boolean stocked, boolean full, boolean powered) {
        if (recipes == 0 || others) {
            return null;
        }
        boolean stopped = failing >= recipes;
        if (!loaded) {
            return stopped ? UNSEEN : null;
        }
        if (!chest) {
            return NO_CHEST;
        }
        if (!stocked) {
            return SUPPLIES;
        }
        if (!stopped) {
            return null;
        }
        return full ? OUTPUT_FULL : powered ? null : POWER; // null: refilled, and Civs has not run it since
    }
}
