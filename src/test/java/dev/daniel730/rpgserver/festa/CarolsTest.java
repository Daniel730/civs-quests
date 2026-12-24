package dev.daniel730.rpgserver.festa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CarolsTest {

    @Test
    public void everyNoteFitsANoteBlock() {
        assertEquals(3, Carols.ALL.size());
        for (Carols.Song song : Carols.ALL) {
            for (Carols.Note n : song.notes()) {
                assertTrue(song.name() + " " + n, n.key() >= 0 && n.key() <= 24 && n.at() < song.length());
            }
        }
    }

    @Test
    public void readsNotesByName() {
        assertEquals(0, Carols.key("F#3"));
        assertEquals(6, Carols.key("C4"));
        assertEquals(15, Carols.key("A4"));
        assertEquals(24, Carols.key("F#5"));
        assertEquals(1f, Carols.pitch(Carols.key("F#4")), 0.001f);
    }
}
