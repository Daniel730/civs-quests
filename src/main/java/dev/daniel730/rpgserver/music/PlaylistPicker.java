package dev.daniel730.rpgserver.music;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Picks the next track for a zone while alternating genres (e.g. taverna <-> rock) when both exist
 * and never playing the same track twice in a row.
 */
final class PlaylistPicker {

    private final Random random;

    PlaylistPicker(Random random) {
        this.random = random;
    }

    MusicTrack next(List<MusicTrack> tracks, MusicTrack previous) {
        if (tracks == null || tracks.isEmpty()) {
            return null;
        }
        if (tracks.size() == 1) {
            return tracks.get(0);
        }
        List<MusicTrack> differentGenre = new ArrayList<>();
        List<MusicTrack> notPrevious = new ArrayList<>();
        for (MusicTrack t : tracks) {
            if (previous != null && t.sound().equals(previous.sound())) {
                continue;
            }
            notPrevious.add(t);
            if (previous != null && !t.genre().equalsIgnoreCase(previous.genre())) {
                differentGenre.add(t);
            }
        }
        List<MusicTrack> pool = !differentGenre.isEmpty() ? differentGenre : notPrevious;
        return pool.get(random.nextInt(pool.size()));
    }
}
