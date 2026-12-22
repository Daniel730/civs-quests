package dev.daniel730.rpgserver.storage;

import org.bukkit.inventory.ItemStack;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;

/**
 * Last known contents of the chests that were tidied, written before the chests themselves change.
 *
 * <p>Chunks are saved each at its own time. If the server dies between two of them, an item moved from one to the
 * other would exist twice or not at all. Every chest carries the number of the last tidying that changed it, saved
 * together with its contents, so after a crash the ones left behind can be told apart and brought up to date.
 */
final class StorageJournal {

    /** By then Paper has saved every chunk several times. */
    static final long KEEP_MS = 30 * 60_000L;
    private static final int VERSION = 1;

    record Position(int x, int y, int z) { }

    record Entry(long number, long time, byte[] contents) {
        static Entry of(long number, long time, ItemStack[] contents) {
            return new Entry(number, time, ItemStack.serializeItemsAsBytes(contents));
        }

        ItemStack[] items() {
            return ItemStack.deserializeItemsFromBytes(contents);
        }
    }

    private final Path file;
    private final Map<Position, Entry> entries = new HashMap<>();

    /** In the world's own folder, so that a restored backup never meets the journal of another time. */
    StorageJournal(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) {
            return;
        }
        try (DataInputStream in = new DataInputStream(Files.newInputStream(file))) {
            if (in.readInt() != VERSION) {
                throw new IOException("unknown version of " + file);
            }
            for (int n = in.readInt(); n > 0; n--) {
                Position at = new Position(in.readInt(), in.readInt(), in.readInt());
                long number = in.readLong();
                long time = in.readLong();
                entries.put(at, new Entry(number, time, in.readNBytes(in.readInt())));
            }
        }
    }

    Map<Position, Entry> entries() {
        return Map.copyOf(entries);
    }

    /** On disk when this returns. */
    void write(Map<Position, Entry> changes, long now) throws IOException {
        Map<Position, Entry> next = new HashMap<>(entries);
        next.values().removeIf(e -> now - e.time() > KEEP_MS);
        next.putAll(changes);
        save(next);
    }

    /** The chest is not the same any more: it was broken, or a new one was placed there. */
    void forget(Position at) throws IOException {
        if (entries.containsKey(at)) {
            Map<Position, Entry> next = new HashMap<>(entries);
            next.remove(at);
            save(next);
        }
    }

    void prune(long now) throws IOException {
        if (entries.values().stream().anyMatch(e -> now - e.time() > KEEP_MS)) {
            write(Map.of(), now);
        }
    }


    private void save(Map<Position, Entry> next) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(VERSION);
        out.writeInt(next.size());
        for (Map.Entry<Position, Entry> e : next.entrySet()) {
            out.writeInt(e.getKey().x());
            out.writeInt(e.getKey().y());
            out.writeInt(e.getKey().z());
            out.writeLong(e.getValue().number());
            out.writeLong(e.getValue().time());
            out.writeInt(e.getValue().contents().length);
            out.write(e.getValue().contents());
        }
        Path part = file.resolveSibling(file.getFileName() + ".part");
        Files.write(part, bytes.toByteArray());
        try (FileChannel channel = FileChannel.open(part, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
        Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        entries.clear();
        entries.putAll(next);
    }
}
