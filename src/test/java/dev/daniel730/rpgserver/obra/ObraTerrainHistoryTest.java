package dev.daniel730.rpgserver.obra;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraTerrainHistoryTest {

    @Test
    public void snapshotAndRestoreRevertBaselineAndPlayerEditsOnDisk() throws IOException {
        File dir = Files.createTempDirectory("obra-terrain-snap-").toFile();
        dir.deleteOnExit();

        ObraTerrain initial = new ObraTerrain(-2, -2, 5);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                initial.set(x, z, 64, 64, false);
            }
        }

        ObraTerrainHistory history = new ObraTerrainHistory(dir);
        history.seedBaseline("Vila", initial, Map.of(ObraTerraform.columnKey(0, 0), 63));
        history.recordPlayerEdit("Vila", 1, 1);
        history.save("Vila");

        ObraTerrainHistory.Snapshot snap = history.snapshot("Vila");

        // Simulate changes made during a reorganizar batch
        ObraTerrain changed = new ObraTerrain(-2, -2, 5);
        changed.set(2, 2, 70, 70, false);
        history.seedBaseline("Vila", changed, Map.of(ObraTerraform.columnKey(2, 2), 70));
        history.recordPlayerEdit("Vila", -1, -1);
        history.clearPlayerEdit("Vila", 1, 1);
        history.save("Vila");

        history.restore("Vila", snap);

        ObraTerrainHistory reloaded = new ObraTerrainHistory(dir);
        ObraTerrain target = new ObraTerrain(-2, -2, 5);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                target.set(x, z, 64, 64, false);
            }
        }
        reloaded.applyTo("Vila", target);

        assertEquals(63, target.baseline(0, 0));
        assertTrue(target.playerEdited(1, 1));
        assertFalse(target.playerEdited(-1, -1));
    }
}
