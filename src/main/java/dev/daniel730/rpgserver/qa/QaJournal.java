package dev.daniel730.rpgserver.qa;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One JSON object per line, one file per UTC day. Lines wait in memory and are written together, because
 * the server's disk does not cope with many small writes.
 */
final class QaJournal {

    private static final int MAX_WAITING = 20_000;

    private final Path folder;
    private final int keepDays;
    private final long maxBytesPerDay;
    private final ConcurrentLinkedQueue<JsonObject> waiting = new ConcurrentLinkedQueue<>();
    private final AtomicInteger size = new AtomicInteger();

    QaJournal(Path folder, int keepDays, long maxBytesPerDay) {
        this.folder = folder;
        this.keepDays = keepDays;
        this.maxBytesPerDay = maxBytesPerDay;
    }

    /** Any thread. */
    void add(JsonObject line) {
        if (size.incrementAndGet() > MAX_WAITING) {
            size.decrementAndGet();
            return;
        }
        waiting.add(line);
    }

    static JsonObject line(Instant when, String player, String kind) {
        JsonObject line = new JsonObject();
        line.addProperty("t", when.toString());
        if (player != null) {
            line.addProperty("p", player);
        }
        line.addProperty("k", kind);
        return line;
    }

    synchronized void flush() throws IOException {
        Map<String, StringBuilder> days = new TreeMap<>();
        for (JsonObject line; (line = waiting.poll()) != null; ) {
            size.decrementAndGet();
            days.computeIfAbsent(line.get("t").getAsString().substring(0, 10), d -> new StringBuilder())
                    .append(line).append('\n');
        }
        if (days.isEmpty()) {
            return;
        }
        Files.createDirectories(folder);
        for (Map.Entry<String, StringBuilder> day : days.entrySet()) {
            Path file = folder.resolve(day.getKey() + ".jsonl");
            if (Files.exists(file) && Files.size(file) > maxBytesPerDay) {
                continue;
            }
            Files.writeString(file, day.getValue(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    /** Deletes only this journal's own day files that are older than the limit. */
    synchronized void dropOld(LocalDate today) throws IOException {
        if (!Files.isDirectory(folder)) {
            return;
        }
        List<Path> old = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.jsonl")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                try {
                    if (LocalDate.parse(name.substring(0, name.length() - 6)).isBefore(today.minusDays(keepDays))) {
                        old.add(file);
                    }
                } catch (DateTimeParseException notOurs) {
                    // Someone else's file.
                }
            }
        }
        for (Path file : old) {
            Files.delete(file);
        }
    }

    static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }
}
