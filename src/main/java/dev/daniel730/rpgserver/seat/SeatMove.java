package dev.daniel730.rpgserver.seat;

import java.util.Locale;
import java.util.Optional;

/**
 * What a seated player is doing, as a loop of frames. The clock is the server's own, so everybody doing
 * the same move is in step: a table dances, eats and toasts together.
 */
public enum SeatMove {

    IDLE("parado", "Parado", 240) {
        @Override
        Frame at(int t) {
            float yaw = 25 * hump(t, 40, 90) - 25 * hump(t, 120, 170);
            float pitch = 14 * hump(t, 184, 196) + 14 * hump(t, 198, 210);
            return new Frame(Arms.REST, yaw, pitch, 0, Swing.NONE, Cue.NONE);
        }
    },
    DANCE("dancar", "Dançando", 160) {
        @Override
        Frame at(int t) {
            int beat = t / BEAT;
            boolean even = beat % 2 == 0;
            float sway = (float) Math.sin(Math.PI * t / BEAT);
            double lift = 0.12 * Math.abs(sway);
            Cue cue = t % BEAT == 0 ? Cue.NOTE : Cue.NONE;
            if (beat < 8) { // one arm up at a time
                return new Frame(even ? Arms.MAIN_UP : Arms.OFF_UP, 18 * sway, 0, lift, Swing.NONE, cue);
            }
            if (beat < 12) { // both arms ahead, following the head from side to side
                return new Frame(Arms.FORWARD, 38 * sway, 0, lift, Swing.NONE, cue);
            }
            Swing swing = t % BEAT != 0 ? Swing.NONE : even ? Swing.MAIN : Swing.OFF;
            return new Frame(Arms.REST, 18 * sway, 12 * Math.abs(sway), lift, swing, cue);
        }
    },
    EAT("comer", "Comendo", 60) {
        @Override
        Frame at(int t) {
            float up = hump(t, 16, 58);
            float chew = t >= 28 && t < 46 ? 5 * (float) Math.sin(Math.PI * t / 4) : 0;
            Cue cue = t == 28 || t == 34 || t == 40 ? Cue.BITE : Cue.NONE;
            return new Frame(Arms.MOUTH, 0, 38 - 42 * up + chew, 0, Swing.NONE, cue);
        }
    },
    DRINK("beber", "Bebendo", 80) {
        @Override
        Frame at(int t) {
            Cue cue = t == 44 || t == 52 || t == 60 ? Cue.GULP : Cue.NONE;
            return new Frame(Arms.MOUTH, 0, 35 - 62 * hump(t, 26, 78), 0, Swing.NONE, cue);
        }
    },
    TOAST("brindar", "Brindando", 120) {
        @Override
        Frame at(int t) {
            if (t < 56) { // mug up high, bouncing
                float sway = (float) Math.sin(Math.PI * t / BEAT);
                Cue cue = t == 16 ? Cue.CLINK : t % BEAT == 0 ? Cue.NOTE : Cue.NONE;
                return new Frame(Arms.MAIN_UP, 12 * sway, -12, 0.12 * Math.abs(sway), Swing.NONE, cue);
            }
            if (t < 100) {
                Cue cue = t == 72 || t == 80 || t == 88 ? Cue.GULP : Cue.NONE;
                return new Frame(Arms.MOUTH, 0, 10 - 40 * hump(t, 54, 104), 0, Swing.NONE, cue);
            }
            return new Frame(Arms.REST, 0, 8, 0, t == 104 ? Swing.MAIN : Swing.NONE, Cue.NONE);
        }
    };

    /** Ticks between two animation steps. Every cue and swing above falls on a multiple of it. */
    static final int STEP = 2;
    private static final int BEAT = 10;

    enum Arms { REST, MOUTH, MAIN_UP, OFF_UP, FORWARD }

    enum Swing { NONE, MAIN, OFF }

    enum Cue { NONE, NOTE, BITE, GULP, CLINK }

    /**
     * Head angles in degrees (positive pitch looks down) and how far the seat rises, in blocks. The arm at
     * the mouth follows the head pitch in the game's own model, so nodding is what lifts the food.
     */
    record Frame(Arms arms, float yaw, float pitch, double lift, Swing swing, Cue cue) {

        /** The simpler version of the arms that the player's own screen can show: up or down. */
        boolean raised() {
            return switch (arms) {
                case MAIN_UP, FORWARD -> true;
                case MOUTH -> pitch < 10;
                case REST, OFF_UP -> false;
            };
        }
    }

    private final String id;
    private final String label;
    private final int length;

    SeatMove(String id, String label, int length) {
        this.id = id;
        this.label = label;
        this.length = length;
    }

    abstract Frame at(int t);

    Frame frame(long tick) {
        int t = (int) Math.floorMod(tick, (long) length);
        return at(t - t % STEP);
    }

    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    int length() {
        return length;
    }

    /** Food or drink in hand. The head then follows the move instead of where the player looks. */
    boolean hasProp() {
        return this == EAT || this == DRINK || this == TOAST;
    }

    SeatMove next() {
        return values()[(ordinal() + 1) % values().length];
    }

    static Optional<SeatMove> byId(String text) {
        String wanted = text.toLowerCase(Locale.ROOT).replace('ç', 'c');
        for (SeatMove move : values()) {
            if (move.id.equals(wanted)) {
                return Optional.of(move);
            }
        }
        return Optional.empty();
    }

    /** 0 outside the interval, 1 in the middle, with a soft climb and descent of up to 10 ticks. */
    private static float hump(int t, int from, int to) {
        if (t <= from || t >= to) {
            return 0;
        }
        float ramp = Math.min(10f, (to - from) / 2f);
        float x = Math.min(1f, Math.min(t - from, to - t) / ramp);
        return x * x * (3 - 2 * x);
    }
}
