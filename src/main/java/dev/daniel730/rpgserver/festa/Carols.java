package dev.daniel730.rpgserver.festa;

import java.util.ArrayList;
import java.util.List;

/** Old Christmas songs, all in the public domain, for the game's own note block sounds. */
final class Carols {

    /** One sound: {@code key} counts half steps from the lowest F# of a note block (0 to 24). */
    record Note(int at, Voice voice, int key) {
    }

    enum Voice { MELODY, CHORD, BASS }

    record Song(String name, int ticks, int length, List<Note> notes) {
    }

    private static final String CHORUS = "B4:2 B4:2 B4:4 B4:2 B4:2 B4:4 B4:2 D5:2 G4:2 A4:2 B4:8 "
            + "C5:2 C5:2 C5:3 C5:1 C5:2 B4:2 B4:2 B4:1 B4:1 ";

    static final List<Song> ALL = List.of(
            song("Jingle Bells", 3, 8,
                    "D4:2 B4:2 A4:2 G4:2 D4:6 D4:1 D4:1 D4:2 B4:2 A4:2 G4:2 E4:8 E4:2 C5:2 B4:2 A4:2 F#4:8 "
                            + "D5:2 D5:2 C5:2 A4:2 B4:8 D4:2 B4:2 A4:2 G4:2 D4:8 D4:2 B4:2 A4:2 G4:2 E4:6 E4:2 "
                            + "E4:2 C5:2 B4:2 A4:2 D5:2 D5:2 D5:2 D5:2 E5:2 D5:2 C5:2 A4:2 G4:4 D5:4 "
                            + CHORUS + "B4:2 A4:2 A4:2 B4:2 A4:4 D5:4 "
                            + CHORUS + "D5:2 D5:2 C5:2 A4:2 G4:8",
                    "G G G C Am D D G G G G C Am D D G G G G G C G A D G G G G C G D G"),
            song("Noite Feliz", 5, 6,
                    "G4:3 A4:1 G4:2 E4:6 G4:3 A4:1 G4:2 E4:6 D5:4 D5:2 B4:6 C5:4 C5:2 G4:6 "
                            + "A4:4 A4:2 C5:3 B4:1 A4:2 G4:3 A4:1 G4:2 E4:6 A4:4 A4:2 C5:3 B4:1 A4:2 G4:3 A4:1 G4:2 "
                            + "E4:6 D5:4 D5:2 F5:3 D5:1 B4:2 C5:6 E5:6 C5:2 G4:2 E4:2 G4:3 F4:1 D4:2 C4:12",
                    "C C C C G G C C F F C C F F C C G G C C C G C C"),
            song("Feliz Natal e Boas Festas", 4, 6,
                    "-:4 D4:2 G4:2 G4:1 A4:1 G4:1 F#4:1 E4:2 E4:2 E4:2 A4:2 A4:1 B4:1 A4:1 G4:1 F#4:2 D4:2 D4:2 "
                            + "B4:2 B4:1 C5:1 B4:1 A4:1 G4:2 E4:2 D4:1 D4:1 E4:2 A4:2 F#4:2 G4:4 D4:2 "
                            + "G4:2 G4:2 G4:2 F#4:4 F#4:2 G4:2 F#4:2 E4:2 D4:4 A4:2 B4:2 A4:2 G4:2 D5:2 D4:2 D4:1 "
                            + "D4:1 E4:2 A4:2 F#4:2 G4:6",
                    "- G C A D B Em D G G D A D G D D G"));

    private Carols() {
    }

    /** {@code ticks} is the length of a quaver and {@code bar} how many make a bar; one chord for each bar. */
    static Song song(String name, int ticks, int bar, String melody, String chords) {
        List<Note> notes = new ArrayList<>();
        int at = 0;
        for (String raw : melody.trim().split("\\s+")) {
            int cut = raw.indexOf(':');
            if (raw.charAt(0) != '-') {
                notes.add(new Note(at, Voice.MELODY, key(raw.substring(0, cut))));
            }
            at += Integer.parseInt(raw.substring(cut + 1));
        }
        int length = at;
        at = 0;
        for (String chord : chords.trim().split("\\s+")) {
            if (!chord.equals("-")) {
                boolean minor = chord.endsWith("m");
                int root = Math.floorMod(key(chord.replace("m", "") + "4"), 12);
                notes.add(new Note(at, Voice.BASS, root));
                for (int beat = 2; beat < bar; beat += bar == 8 ? 4 : 2) {
                    for (int step : new int[]{0, minor ? 3 : 4, 7}) {
                        notes.add(new Note(at + beat, Voice.CHORD, root + step));
                    }
                }
            }
            at += bar;
        }
        if (at != length) {
            throw new IllegalArgumentException(name + ": melody " + length + ", chords " + at);
        }
        return new Song(name, ticks, length, List.copyOf(notes));
    }

    /** "F#4" and the like, from F#3 (0) to F#5 (24). */
    static int key(String note) {
        int step = "C D EF G A B".indexOf(note.charAt(0));
        int octave = note.charAt(note.length() - 1) - '0';
        return (octave - 3) * 12 + step + (note.contains("#") ? 1 : 0) - 6;
    }

    static float pitch(int key) {
        return (float) Math.pow(2, (key - 12) / 12.0);
    }
}
