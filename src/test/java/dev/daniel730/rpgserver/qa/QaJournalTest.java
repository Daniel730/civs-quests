package dev.daniel730.rpgserver.qa;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class QaJournalTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static JsonObject said(String when, String text) {
        JsonObject line = QaJournal.line(Instant.parse(when), "bruna", "chat");
        line.addProperty("text", text);
        return line;
    }

    @Test
    public void eachDayHasItsFileWithOneObjectPerLine() throws Exception {
        QaJournal journal = new QaJournal(folder.getRoot().toPath(), 45, 1000);
        journal.add(said("2026-12-23T23:59:59Z", "duas\nlinhas \"aqui\""));
        journal.add(said("2026-12-24T00:00:01Z", "depois"));
        journal.flush();
        journal.add(said("2026-12-24T00:00:02Z", "mais"));
        journal.flush();
        List<String> first = Files.readAllLines(folder.getRoot().toPath().resolve("2026-12-23.jsonl"));
        assertEquals(1, first.size());
        assertEquals("duas\nlinhas \"aqui\"",
                JsonParser.parseString(first.get(0)).getAsJsonObject().get("text").getAsString());
        assertEquals(2, Files.readAllLines(folder.getRoot().toPath().resolve("2026-12-24.jsonl")).size());
    }

    @Test
    public void aFullDayStopsGrowing() throws Exception {
        QaJournal journal = new QaJournal(folder.getRoot().toPath(), 45, 10);
        for (int i = 0; i < 3; i++) {
            journal.add(said("2026-12-23T10:00:00Z", "oi"));
            journal.flush();
        }
        assertEquals(1, Files.readAllLines(folder.getRoot().toPath().resolve("2026-12-23.jsonl")).size());
    }

    @Test
    public void onlyItsOwnOldFilesAreDeleted() throws Exception {
        Path root = folder.getRoot().toPath();
        for (String name : List.of("2026-11-01.jsonl", "2026-12-20.jsonl", "notas.jsonl", "2026-11-01.txt")) {
            Files.writeString(root.resolve(name), "x");
        }
        new QaJournal(root, 30, 10).dropOld(LocalDate.parse("2026-12-23"));
        assertFalse(Files.exists(root.resolve("2026-11-01.jsonl")));
        assertTrue(Files.exists(root.resolve("2026-12-20.jsonl")));
        assertTrue(Files.exists(root.resolve("notas.jsonl")));
        assertTrue(Files.exists(root.resolve("2026-11-01.txt")));
    }
}
