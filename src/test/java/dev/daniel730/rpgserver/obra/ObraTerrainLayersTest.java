package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.Terrace;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraPlanner.Piece;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraTerrainLayersTest {

    private static ObraTerrain flat(int half, int y) {
        ObraTerrain t = new ObraTerrain(-half, -half, half * 2 + 1);
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                t.set(x, z, y, y, false);
            }
        }
        return t;
    }

    @Test
    public void terrainHistoryPersistsBaselineAndPlayerEditsAcrossReload() throws IOException {
        File dir = Files.createTempDirectory("obra-terrain-history-").toFile();
        dir.deleteOnExit();

        ObraTerrain first = flat(6, 64);
        first.set(2, 2, 70, 70, false); // mound built later
        first.setPaved(4, 4);

        Map<Long, Integer> reconstructed = Map.of(ObraTerraform.columnKey(2, 2), 64);
        ObraTerrainHistory history = new ObraTerrainHistory(dir);
        history.seedBaseline("Kingdomshow", first, reconstructed);
        history.recordPlayerEdit("Kingdomshow", -3, 1);
        history.saveAll();

        ObraTerrainHistory reloaded = new ObraTerrainHistory(dir);
        ObraTerrain second = flat(6, 64);
        second.set(2, 2, 70, 70, false);
        second.setPaved(4, 4);
        reloaded.applyTo("Kingdomshow", second);

        assertEquals(64, second.baseline(2, 2));
        assertEquals(6, second.masterDelta(2, 2));
        assertTrue(second.playerEdited(-3, 1));
        assertTrue("paved columns count as player-edited", second.playerEdited(4, 4));
        assertFalse(second.playerEdited(0, 0));

        ObraTerrain copy = second.copy();
        assertEquals(64, copy.baseline(2, 2));
        assertEquals(6, copy.masterDelta(2, 2));
        assertTrue(copy.playerEdited(-3, 1));
        assertEquals(2, copy.playerEditedIn(-6, -6, 6, 6));
    }

    @Test
    public void reconstructBeforeUsesOldestBackupPerColumn() {
        Map<Pos, String> oldestMap = new LinkedHashMap<>();
        oldestMap.put(new Pos(10, 64, 10), "grass_block");
        oldestMap.put(new Pos(10, 65, 10), ObraGrid.AIR);
        oldestMap.put(new Pos(11, 63, 10), "dirt");
        ObraModel oldest = ObraGrid.model(List.of(oldestMap));

        Map<Pos, String> newerMap = new LinkedHashMap<>();
        newerMap.put(new Pos(10, 64, 10), "dirt");
        newerMap.put(new Pos(10, 72, 10), "grass_block");
        newerMap.put(new Pos(12, 68, 10), "grass_block");
        ObraModel newer = ObraGrid.model(List.of(newerMap));

        Map<Long, Integer> before = ObraTerrainHistory.reconstructBefore(List.of(oldest, newer));
        assertEquals(Integer.valueOf(64), before.get(ObraTerraform.columnKey(10, 10)));
        assertEquals(Integer.valueOf(63), before.get(ObraTerraform.columnKey(11, 10)));
        assertEquals(Integer.valueOf(68), before.get(ObraTerraform.columnKey(12, 10)));
    }

    @Test
    public void masterPlanAvoidsCompoundingPriorMasterMoundAndRespectsPlayerTerrain() {
        int radius = 32;
        ObraTerrain terrain = flat(radius, 64);
        // Prior Master Builder mound: baseline=64, surface=70 on west side
        for (int x = -28; x <= -12; x++) {
            for (int z = -12; z <= 12; z++) {
                terrain.set(x, z, 70, 70, false);
                terrain.setBaseline(x, z, 64);
            }
        }
        // Player-sculpted area on east side
        for (int x = 10; x <= 28; x++) {
            for (int z = -12; z <= 12; z++) {
                terrain.setPlayerEdited(x, z, true);
                if (x >= 18) {
                    terrain.set(x, z, 67, 67, false);
                }
            }
        }
        List<Piece> pieces = List.of(
                new Piece("w1", 3, "oficinas", new Spot(-20, 71, 0, 0)),
                new Piece("w2", 3, "oficinas", new Spot(-20, 71, 10, 0))
        );
        ObraMasterPlan.Result res = ObraMasterPlan.build(terrain, 0, 0, radius, pieces, List.of(), List.of(),
                Set.of(), Set.of(), Set.of());

        for (Terrace t : res.terraces()) {
            for (int x = t.area().minX(); x <= t.area().maxX(); x++) {
                for (int z = t.area().minZ(); z <= t.area().maxZ(); z++) {
                    assertTrue("terrace must not stack higher than MAX_FILL_HEIGHT above baseline",
                            t.targetY() - terrain.baseline(x, z) <= ObraMasterPlan.MAX_FILL_HEIGHT);
                }
            }
        }
        res.terraformingModel().blocks().keySet().forEach(p -> {
            if (terrain.playerEdited(p.x(), p.z())) {
                boolean insideAnyTerrace = res.terraces().stream().anyMatch(t ->
                        p.x() >= t.area().minX() && p.x() <= t.area().maxX()
                                && p.z() >= t.area().minZ() && p.z() <= t.area().maxZ());
                assertTrue("terrace apron must not overwrite player-edited column at " + p, insideAnyTerrace);
            }
        });
    }

    @Test
    public void plotsPreferPlayerFlattenedGroundAndNeverOverwritePlayerBanks() {
        int half = 35;
        ObraTerrain land = flat(half, 64);
        for (int x = -25; x <= 25; x++) {
            land.setRoad(x, 0, true);
            land.setRoad(x, 1, true);
        }
        // Uneven player-edited slope north of the street (must NOT be bulldozed)
        for (int x = -20; x <= -4; x++) {
            for (int z = -20; z <= -3; z++) {
                land.set(x, z, 64 + ((x + z) & 1) * 3, 64 + ((x + z) & 1) * 3, false);
                land.setPlayerEdited(x, z, true);
            }
        }
        // Flat player-prepared pad south of the street (great spot, must not get bank edits on other edited cols)
        for (int x = 4; x <= 18; x++) {
            for (int z = 4; z <= 18; z++) {
                land.setPlayerEdited(x, z, true);
            }
        }
        ObraPlots.Plan plan = ObraPlots.plan(land, land.under(), 0, 0, 30, List.of(new Point(0, 0)),
                List.of(), 1, List.of(), Set.of(), true);
        for (Terrace t : plan.plots()) {
            Rect a = t.area();
            int disturbed = 0;
            for (int x = a.minX(); x <= a.maxX(); x++) {
                for (int z = a.minZ(); z <= a.maxZ(); z++) {
                    if (land.playerEdited(x, z) && Math.abs(land.surface(x, z) - t.targetY()) > 1) {
                        disturbed++;
                    }
                }
            }
            int cols = (a.maxX() - a.minX() + 1) * (a.maxZ() - a.minZ() + 1);
            assertTrue("plot must not bulldoze uneven player-edited ground: " + t, disturbed * 4 <= cols);
        }
        // Verify bank model never edits playerEdited columns outside plot interiors
        plan.model().blocks().keySet().forEach(p -> {
            if (land.playerEdited(p.x(), p.z())) {
                boolean insidePlot = plan.plots().stream().anyMatch(t ->
                        p.x() >= t.area().minX() && p.x() <= t.area().maxX()
                                && p.z() >= t.area().minZ() && p.z() <= t.area().maxZ());
                assertTrue("plot bank must not overwrite player-edited column at " + p, insidePlot);
            }
        });
    }
}
