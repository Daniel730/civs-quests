package dev.daniel730.rpgserver.hud;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class HeartStacksTest {

    /** Sums the pack's glyph advances; the row must not move the text it is attached to. */
    private static int advance(String glyphs) {
        int[] widths = {1, 2, 3, 4, 5, 6, 7, 8, 16, 32, 64, 128};
        int sum = 0;
        for (char c : glyphs.toCharArray()) {
            if (c >= '\uF821') {
                sum += widths[c - '\uF821'];
            } else if (c >= '\uF801') {
                sum -= widths[c - '\uF801'];
            } else if (c >= HeartStacks.DIGIT) {
                sum += 7;
            } else {
                sum += c >= HeartStacks.HALF && c < HeartStacks.EMPTY ? 6 : 10;
            }
        }
        return sum;
    }

    private static long count(String glyphs, char glyph) {
        return glyphs.chars().filter(c -> c == glyph).count();
    }

    @Test
    public void layersCountRowsOfTenHearts() {
        assertEquals(1, HeartStacks.layers(20));
        assertEquals(2, HeartStacks.layers(20.5));
        assertEquals(3, HeartStacks.layers(44));
        assertEquals(1, HeartStacks.layers(0.5));
        assertEquals(0, HeartStacks.layers(0));
    }

    @Test
    public void rowNeverMovesTheText() {
        for (double health = 0; health < 230; health += 0.5) {
            assertEquals(0, advance(HeartStacks.overlay(health, 58)));
        }
    }

    @Test
    public void topLayerCoversTheOneBelow() {
        String row = HeartStacks.overlay(45, 0); // third layer with two and a half hearts
        char green = HeartStacks.FULL + 2;
        char yellow = HeartStacks.FULL + 1;
        assertEquals(2, count(row, green));
        assertEquals(1, count(row, (char) (HeartStacks.HALF + 2)));
        assertEquals(8, count(row, yellow));
        assertEquals(1, count(row, (char) (HeartStacks.DIGIT + 3)));
    }

    @Test
    public void lastLayerShowsEmptyHeartsAndNoCounter() {
        String row = HeartStacks.overlay(12, 0);
        assertEquals(6, count(row, HeartStacks.FULL));
        assertEquals(4, count(row, HeartStacks.EMPTY));
        assertEquals(0, count(row, HeartStacks.TIMES));
    }

    @Test
    public void moreLayersThanColorsKeepTheLastColor() {
        assertEquals(10, count(HeartStacks.overlay(400, 0), (char) (HeartStacks.FULL + 7)));
    }

    @Test
    public void fullHealthIsNeverMoreThanTheMaximum() {
        assertEquals("26/26", HeartStacks.numbers(25.2, 25.2));
        assertEquals("1/20", HeartStacks.numbers(0.3, 20));
    }

    @Test
    public void textWidthFollowsTheVanillaFont() {
        assertEquals(64, HeartStacks.textWidth("20/20 24/24"));
        assertEquals(2 + 3 + 4 + 5 + 6, HeartStacks.textWidth("iltfa"));
    }
}
