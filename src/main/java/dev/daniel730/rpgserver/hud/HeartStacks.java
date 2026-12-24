package dev.daniel730.rpgserver.hud;

/**
 * Splits any amount of health into layers of 10 hearts, like absorption drawn on top of itself:
 * the top layer covers the one below and a counter says how many layers are left.
 * Glyphs live in font {@code rpg:coracoes}, built by scripts/build_heart_pack.py.
 */
public final class HeartStacks {

    public static final double LAYER_HEALTH = 20.0;
    static final int HEARTS = 10;
    static final int COLORS = 8;

    static final char FULL = '\uE100';
    static final char HALF = '\uE110';
    static final char EMPTY = '\uE120';
    static final char DIGIT = '\uE130';
    static final char TIMES = '\uE13A';

    /** Advance of the pack's glyphs, in GUI pixels. */
    private static final int HEART_ADVANCE = 10;
    private static final int HALF_ADVANCE = 6;
    private static final int COUNTER_ADVANCE = 7;
    private static final int HEART_STEP = 8;
    /** The vanilla heart row starts this far left of the screen centre. */
    private static final int ROW_LEFT = 91;

    /** Text colors of the layers, same order as the pack's hearts. */
    private static final String[] HEX = {
            "#FF1313", "#FFC21A", "#4FD337", "#2FD0E0", "#3E6BFF", "#A64DFF", "#FF6FC8", "#F2F2F2"};

    private HeartStacks() {
    }

    /** Layers still holding health; 1 for a normal player, 0 when dead. */
    public static int layers(double health) {
        return (int) Math.ceil(halfHearts(health) / LAYER_HEALTH);
    }

    public static String hex(int layer) {
        return HEX[colorIndex(layer)];
    }

    private static int halfHearts(double health) {
        return (int) Math.ceil(Math.max(0, health));
    }

    private static int colorIndex(int layer) {
        return Math.max(1, Math.min(COLORS, layer)) - 1;
    }

    /**
     * Heart row plus counter, to be appended to a centred text {@code textWidth} pixels wide.
     * The total advance is zero, so the text stays centred.
     */
    public static String overlay(double health, int textWidth) {
        int half = halfHearts(health);
        int layer = Math.max(1, layers(health));
        int top = half - (layer - 1) * (int) LAYER_HEALTH;
        char below = layer == 1 ? EMPTY : (char) (FULL + colorIndex(layer - 1));
        char color = (char) colorIndex(layer);

        int start = -(textWidth / 2 + ROW_LEFT);
        StringBuilder out = new StringBuilder(96);
        String counter = layer > 1 ? String.valueOf(layer) : "";
        int counterWidth = counter.isEmpty() ? 0 : (counter.length() + 1) * COUNTER_ADVANCE;
        out.append(HeartsSlotHudComposer.encodeSpace(start - counterWidth - (counterWidth > 0 ? 1 : 0)));
        if (counterWidth > 0) {
            out.append(TIMES);
            counter.chars().forEach(c -> out.append((char) (DIGIT + c - '0')));
            out.append(HeartsSlotHudComposer.encodeSpace(1));
        }
        for (int i = 0; i < HEARTS; i++) {
            int inHeart = Math.max(0, Math.min(2, top - i * 2));
            out.append(inHeart == 2 ? (char) (FULL + color) : below);
            int advance = HEART_ADVANCE;
            if (inHeart == 1) {
                out.append(HeartsSlotHudComposer.encodeSpace(-HEART_ADVANCE)).append((char) (HALF + color));
                advance = HALF_ADVANCE;
            }
            out.append(HeartsSlotHudComposer.encodeSpace(HEART_STEP - advance));
        }
        out.append(HeartsSlotHudComposer.encodeSpace(-start - HEARTS * HEART_STEP));
        return out.toString();
    }

    /** Width in the vanilla font. Most characters take 6 pixels. */
    static int textWidth(String text) {
        return text.chars().map(c -> switch (c) {
            case 'i', '.', ',', '!', ':' -> 2;
            case 'l', 'í' -> 3;
            case ' ', 't', 'I' -> 4;
            case 'f', 'k' -> 5;
            default -> 6;
        }).sum();
    }

    /** Both rounded up: half a heart is still alive, and full health never reads as more than the maximum. */
    static String numbers(double health, double max) {
        return (int) Math.ceil(health) + "/" + (int) Math.ceil(max);
    }
}
