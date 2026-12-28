package dev.daniel730.rpgserver.obra;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Persists per-town pre-alteration terrain heights ({@code baseline}) and player-edited columns
 * ({@code playerEdited}) so the Master Builder can reason over current terrain, original terrain
 * before its own alterations, and terrain sculpted by players.
 */
final class ObraTerrainHistory {

    private static final int MAGIC = 0x4F544831; // "OTH1"
    private static final int VERSION = 1;

    record Snapshot(Map<Long, Integer> baseline, Set<Long> playerEdited) {
    }

    private static final class TownHistory {
        final Map<Long, Integer> baseline = new HashMap<>();
        final Set<Long> playerEdited = new HashSet<>();
        boolean dirty;
    }

    synchronized Snapshot snapshot(String town) {
        if (town == null || town.isBlank()) {
            return null;
        }
        TownHistory h = get(town);
        return new Snapshot(new HashMap<>(h.baseline), new HashSet<>(h.playerEdited));
    }

    synchronized void restore(String town, Snapshot snapshot) {
        if (town == null || town.isBlank() || snapshot == null) {
            return;
        }
        TownHistory h = get(town);
        h.baseline.clear();
        h.baseline.putAll(snapshot.baseline());
        h.playerEdited.clear();
        h.playerEdited.addAll(snapshot.playerEdited());
        h.dirty = true;
        save(town);
    }

    private File backupDir() {
        return new File(dir, "batches");
    }

    private File backupFile(String batchId) {
        return new File(backupDir(), key(batchId) + ".gz");
    }

    /** Persists a pre-batch terrain history snapshot so undo survives server restarts. */
    synchronized void saveBackup(String town, String batchId) {
        if (town == null || town.isBlank() || batchId == null || batchId.isBlank()) {
            return;
        }
        File target = backupFile(batchId);
        if (target.isFile()) {
            return;
        }
        File bDir = backupDir();
        if (!bDir.isDirectory() && !bDir.mkdirs()) {
            logger.warning("Não foi possível criar diretório " + bDir);
            return;
        }
        writeTo(target, get(town));
    }

    /** Restores a persisted pre-batch terrain history snapshot and deletes the backup file. */
    synchronized boolean restoreBackup(String town, String batchId) {
        if (town == null || town.isBlank() || batchId == null || batchId.isBlank()) {
            return false;
        }
        File target = backupFile(batchId);
        if (!target.isFile()) {
            return false;
        }
        TownHistory loaded = readFrom(target);
        if (loaded == null) {
            return false;
        }
        TownHistory h = get(town);
        h.baseline.clear();
        h.baseline.putAll(loaded.baseline);
        h.playerEdited.clear();
        h.playerEdited.addAll(loaded.playerEdited);
        h.dirty = true;
        save(town);
        target.delete();
        return true;
    }

    synchronized void dropBackup(String batchId) {
        if (batchId == null || batchId.isBlank()) {
            return;
        }
        File target = backupFile(batchId);
        if (target.isFile()) {
            target.delete();
        }
    }

    private final File dir;
    private final Logger logger;
    private final Map<String, TownHistory> towns = new HashMap<>();

    ObraTerrainHistory(File dir) {
        this(dir, Logger.getLogger(ObraTerrainHistory.class.getName()));
    }

    ObraTerrainHistory(File dir, Logger logger) {
        this.dir = dir;
        this.logger = logger == null ? Logger.getLogger(ObraTerrainHistory.class.getName()) : logger;
    }

    private static String key(String town) {
        return town.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_");
    }

    private File fileFor(String key) {
        return new File(dir, key + ".gz");
    }

    private TownHistory get(String town) {
        String k = key(town);
        TownHistory existing = towns.get(k);
        if (existing != null) {
            return existing;
        }
        File file = fileFor(k);
        TownHistory loaded = file.isFile() ? readFrom(file) : null;
        if (loaded == null) {
            loaded = new TownHistory();
        }
        towns.put(k, loaded);
        return loaded;
    }

    private TownHistory readFrom(File file) {
        TownHistory loaded = new TownHistory();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(new FileInputStream(file))))) {
            int magic = in.readInt();
            int version = in.readInt();
            if (magic == MAGIC && version == VERSION) {
                int baseCount = in.readInt();
                for (int i = 0; i < baseCount; i++) {
                    long col = in.readLong();
                    int y = in.readInt();
                    loaded.baseline.put(col, y);
                }
                int editCount = in.readInt();
                for (int i = 0; i < editCount; i++) {
                    loaded.playerEdited.add(in.readLong());
                }
                return loaded;
            }
            logger.warning("Formato desconhecido em " + file.getName() + "; ignorando.");
            return null;
        } catch (IOException e) {
            logger.warning("Não foi possível ler " + file.getName() + ": " + e.getMessage());
            return null;
        }
    }

    synchronized void recordPlayerEdit(String town, int x, int z) {
        if (town == null || town.isBlank()) {
            return;
        }
        TownHistory h = get(town);
        if (h.playerEdited.add(ObraTerraform.columnKey(x, z))) {
            h.dirty = true;
        }
    }

    synchronized void clearPlayerEdit(String town, int x, int z) {
        if (town == null || town.isBlank()) {
            return;
        }
        TownHistory h = get(town);
        if (h.playerEdited.remove(ObraTerraform.columnKey(x, z))) {
            h.dirty = true;
        }
    }

    synchronized void seedBaseline(String town, ObraTerrain terrain, Map<Long, Integer> reconstructedBefore) {
        if (town == null || town.isBlank() || terrain == null) {
            return;
        }
        TownHistory h = get(town);
        for (int x = terrain.x0; x < terrain.x0 + terrain.size; x++) {
            for (int z = terrain.z0; z < terrain.z0 + terrain.size; z++) {
                if (terrain.taken(x, z) || terrain.water(x, z)) {
                    continue;
                }
                long col = ObraTerraform.columnKey(x, z);
                if (!h.baseline.containsKey(col)) {
                    Integer beforeY = reconstructedBefore == null ? null : reconstructedBefore.get(col);
                    h.baseline.put(col, beforeY != null ? beforeY : terrain.surface(x, z));
                    h.dirty = true;
                }
            }
        }
    }

    synchronized void applyTo(String town, ObraTerrain terrain) {
        if (town == null || town.isBlank() || terrain == null) {
            return;
        }
        TownHistory h = get(town);
        h.baseline.forEach((col, y) -> {
            int x = ObraTerraform.columnX(col);
            int z = ObraTerraform.columnZ(col);
            if (terrain.inside(x, z)) {
                terrain.setBaseline(x, z, y);
            }
        });
        for (long col : h.playerEdited) {
            int x = ObraTerraform.columnX(col);
            int z = ObraTerraform.columnZ(col);
            if (terrain.inside(x, z)) {
                terrain.setPlayerEdited(x, z, true);
            }
        }
        for (int x = terrain.x0; x < terrain.x0 + terrain.size; x++) {
            for (int z = terrain.z0; z < terrain.z0 + terrain.size; z++) {
                if (terrain.paved(x, z)) {
                    terrain.setPlayerEdited(x, z, true);
                }
            }
        }
    }

    /**
     * Reconstructs the pre-alteration surface Y per column from chronological {@code before} snapshots
     * (oldest first). For each column, the oldest backup that recorded a non-air solid block wins so
     * newer mounds never leak into historical baselines.
     */
    static Map<Long, Integer> reconstructBefore(Collection<ObraModel> backupsInChronologicalOrder) {
        if (backupsInChronologicalOrder == null || backupsInChronologicalOrder.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> result = new HashMap<>();
        for (ObraModel model : backupsInChronologicalOrder) {
            if (model == null || model.stages().isEmpty()) {
                continue;
            }
            Map<Long, Integer> modelTop = new HashMap<>();
            for (ObraModel.Entry e : model.stages().getFirst()) {
                String name = ObraGrid.name(model.palette().get(e.state()));
                if (name.startsWith("minecraft:")) {
                    name = name.substring("minecraft:".length());
                }
                if (name.isEmpty() || "air".equals(name) || "cave_air".equals(name)
                        || "void_air".equals(name) || "water".equals(name) || "lava".equals(name)) {
                    continue;
                }
                long col = ObraTerraform.columnKey(e.x(), e.z());
                modelTop.merge(col, e.y(), Math::max);
            }
            modelTop.forEach(result::putIfAbsent);
        }
        return result;
    }

    synchronized void save(String town) {
        if (town == null || town.isBlank()) {
            return;
        }
        String k = key(town);
        TownHistory h = towns.get(k);
        if (h != null && h.dirty) {
            write(k, h);
        }
    }

    synchronized void saveAll() {
        towns.forEach((k, h) -> {
            if (h.dirty) {
                write(k, h);
            }
        });
    }

    private void write(String k, TownHistory h) {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            logger.warning("Não foi possível criar diretório " + dir);
            return;
        }
        if (writeTo(fileFor(k), h)) {
            h.dirty = false;
        }
    }

    private boolean writeTo(File target, TownHistory h) {
        File parent = target.getParentFile();
        File tmp = new File(parent, target.getName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                new GZIPOutputStream(new FileOutputStream(tmp))))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(h.baseline.size());
            for (Map.Entry<Long, Integer> e : h.baseline.entrySet()) {
                out.writeLong(e.getKey());
                out.writeInt(e.getValue());
            }
            out.writeInt(h.playerEdited.size());
            for (long col : h.playerEdited) {
                out.writeLong(col);
            }
        } catch (IOException e) {
            logger.warning("Não foi possível salvar histórico de terreno " + target.getName() + ": " + e.getMessage());
            tmp.delete();
            return false;
        }
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ex) {
                logger.warning("Não foi possível mover " + tmp.getName() + ": " + ex.getMessage());
                tmp.delete();
                return false;
            }
        } catch (IOException e) {
            logger.warning("Não foi possível mover " + tmp.getName() + ": " + e.getMessage());
            tmp.delete();
            return false;
        }
        return true;
    }
}
