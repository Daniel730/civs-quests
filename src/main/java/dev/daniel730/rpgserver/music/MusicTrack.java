package dev.daniel730.rpgserver.music;

public record MusicTrack(String sound, String title, String genre, int durationSeconds) {
    public MusicTrack {
        if (sound == null || sound.isBlank()) {
            throw new IllegalArgumentException("track sound is required");
        }
        title = title == null || title.isBlank() ? sound : title.trim();
        genre = genre == null || genre.isBlank() ? "taverna" : genre.trim().toLowerCase(java.util.Locale.ROOT);
        durationSeconds = Math.max(1, durationSeconds);
    }
}
