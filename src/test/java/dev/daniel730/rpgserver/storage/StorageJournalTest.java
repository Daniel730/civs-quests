package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.storage.StorageJournal.Entry;
import dev.daniel730.rpgserver.storage.StorageJournal.Position;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class StorageJournalTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void survivesARestartAndForgetsOldOrBrokenChests() throws Exception {
        Path file = folder.getRoot().toPath().resolve("journal.dat");
        Position a = new Position(1, -2, 3);
        Position b = new Position(4, 5, 6);
        StorageJournal journal = new StorageJournal(file);
        journal.write(Map.of(a, new Entry(1, 1000, new byte[]{7}), b, new Entry(1, 1000, new byte[]{8, 9})), 1000);

        StorageJournal again = new StorageJournal(file);
        assertEquals(Set.of(a, b), again.entries().keySet());
        assertArrayEquals(new byte[]{8, 9}, again.entries().get(b).contents());

        again.forget(a);
        assertEquals(Set.of(b), new StorageJournal(file).entries().keySet());

        again.prune(1000 + StorageJournal.KEEP_MS + 1);
        assertEquals(Map.of(), new StorageJournal(file).entries());
    }
}
