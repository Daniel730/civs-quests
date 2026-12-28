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

    @Test
    public void backupSurvivesRestartAndRestoresBaselineAndPlayerEdits() throws IOException {
        File dir = Files.createTempDirectory("obra-terrain-bak-").toFile();
        dir.deleteOnExit();

        ObraTerrain initial = new ObraTerrain(-2, -2, 5);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                initial.set(x, z, 64, 64, false);
            }
        }

        ObraTerrainHistory beforeRestart = new ObraTerrainHistory(dir);
        beforeRestart.seedBaseline("Kingdomshow", initial, Map.of(ObraTerraform.columnKey(0, 0), 62));
        beforeRestart.recordPlayerEdit("Kingdomshow", 1, -1);
        beforeRestart.save("Kingdomshow");
        beforeRestart.saveBackup("Kingdomshow", "batch-42");

        // Mutate town history during batch
        ObraTerrain mutated = new ObraTerrain(-2, -2, 5);
        mutated.set(2, 2, 72, 72, false);
        beforeRestart.seedBaseline("Kingdomshow", mutated, Map.of(ObraTerraform.columnKey(2, 2), 72));
        beforeRestart.recordPlayerEdit("Kingdomshow", -2, 2);
        beforeRestart.clearPlayerEdit("Kingdomshow", 1, -1);
        beforeRestart.save("Kingdomshow");

        // Simulate full server restart with a brand new instance
        ObraTerrainHistory afterRestart = new ObraTerrainHistory(dir);
        assertTrue(afterRestart.restoreBackup("Kingdomshow", "batch-42"));
        assertFalse(afterRestart.restoreBackup("Kingdomshow", "batch-42"));

        ObraTerrain verify = new ObraTerrain(-2, -2, 5);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                verify.set(x, z, 64, 64, false);
            }
        }
        new ObraTerrainHistory(dir).applyTo("Kingdomshow", verify);
        assertEquals(62, verify.baseline(0, 0));
        assertTrue(verify.playerEdited(1, -1));
        assertFalse(verify.playerEdited(-2, 2));
    }
}
