package dev.daniel730.rpgserver.obra;

import java.util.Set;

/** What somebody of the town does with the day, and who they are when things go wrong. */
final class LifePlan {

    enum Act { WORK, LUNCH, STROLL, SLEEP }

    enum Temper {
        /** Runs at the monsters. */
        FIGHT,
        /** Runs from the monsters. */
        FLEE,
        /** Shoots from the post and never leaves it. */
        GUARD
    }

    private static final long DAY = 24_000;
    /** Not everybody closes the shop at the same minute. */
    private static final int LATE = 900;
    private static final Set<String> BRAVE = Set.of("treinador", "veterano", "arena", "capitao");

    private LifePlan() {
    }

    /** {@code time} is the world's; {@code seed} belongs to the person and moves their hours a little. */
    static Act act(long time, boolean rain, Temper temper, int seed) {
        if (temper == Temper.GUARD) {
            return Act.WORK;
        }
        long hour = Math.floorMod(time - Math.floorMod(seed, LATE), DAY);
        if (hour >= 12_600 && hour < 23_000) {
            return Act.SLEEP;
        }
        if (rain) {
            return Act.WORK;
        }
        if (hour >= 5_500 && hour < 7_000) {
            return Act.LUNCH;
        }
        // a break in the morning and the end of the day
        return hour >= 2_500 && hour < 3_700 || hour >= 9_800 && hour < 12_600 ? Act.STROLL : Act.WORK;
    }

    /** {@code own} is what life.yml says about this person, or null. */
    static Temper temper(String role, String own) {
        if (role.equals(ObraWalls.GUARD)) {
            return Temper.GUARD;
        }
        if (own != null) {
            return own.equals("luta") ? Temper.FIGHT : Temper.FLEE;
        }
        return BRAVE.contains(role) ? Temper.FIGHT : Temper.FLEE;
    }

    /** How good a place is to run to: far from the monster, close to the one who runs, and never through it. */
    static double refuge(double fromMonster, double fromSelf, double monsterToSelf) {
        return fromMonster <= monsterToSelf ? -1 : fromMonster - fromSelf * 0.5;
    }
}
