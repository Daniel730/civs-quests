package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ObraModelTest {

    private static List<ObraDefinition> shipped() {
        return ObraDefinition.parse(YamlConfiguration
                .loadConfiguration(new File("src/main/resources/obras.yml")).getConfigurationSection("obras"));
    }

    @Test
    public void everyShippedBuildingHasAModelWithTheSameStages() throws Exception {
        List<ObraDefinition> obras = shipped();
        assertEquals(7, obras.size());
        for (ObraDefinition obra : obras) {
            if (obra.wall()) {
                assertEquals(4, obra.stages().size());
                continue;
            }
            try (InputStream in = getClass().getResourceAsStream("/obras/" + obra.model() + ".obra.gz")) {
                assertNotNull(obra.id(), in);
                ObraModel model = ObraModel.read(in);
                assertEquals(obra.id(), obra.stages().size(), model.stages().size());
                model.stages().forEach(stage -> assertFalse(obra.id(), stage.isEmpty()));
            }
        }
    }

    @Test
    public void buildingTurnsAroundItsMiddleWithItsBlocks() {
        ObraShape shape = ObraShape.of(new ObraModel(List.of("minecraft:stone", "minecraft:oak_stairs[facing=north]"),
                List.of(List.of(new ObraModel.Entry(0, 0, 0, 1), new ObraModel.Entry(4, 0, 2, 0)))));
        Map<ObraGrid.Pos, String> east = shape.placed(new ObraShape.Spot(100, 70, 50, 1), s -> s).get(0);
        assertEquals("minecraft:oak_stairs[facing=east]", east.get(new ObraGrid.Pos(101, 70, 48)));
        assertEquals("minecraft:stone", east.get(new ObraGrid.Pos(99, 70, 52)));
        assertEquals(new ObraShape.Rect(99, 48, 101, 52), shape.rect(new ObraShape.Spot(100, 70, 50, 1)));
        double[] npc = shape.point("0.5,0,0.5,180", new ObraShape.Spot(100, 70, 50, 1));
        assertEquals(101.5, npc[0], 1e-9);
        assertEquals(48.5, npc[2], 1e-9);
        assertEquals("east", 270, npc[3], 1e-9);
    }

    @Test
    public void rotationMovesConnectionsAndAxis() {
        assertEquals("oak_fence[east=true]", ObraGrid.rotate("oak_fence[north=true]", 1));
        assertEquals("oak_log[axis=z]", ObraGrid.rotate("oak_log[axis=x]", 3));
        assertEquals("oak_log[axis=y]", ObraGrid.rotate("oak_log[axis=y]", 1));
        assertEquals("stone", ObraGrid.rotate("stone", 2));
    }

    @Test
    public void paletteSwapsTheBlockAndKeepsItsState() {
        Map<String, Palette> all = Palette.parse(YamlConfiguration
                .loadConfiguration(new File("src/main/resources/obras.yml")).getConfigurationSection("palettes"));
        assertEquals(4, all.size());
        assertEquals("minecraft:sandstone_stairs[facing=east]",
                all.get("deserto").apply("minecraft:stone_brick_stairs[facing=east]"));
        assertEquals("minecraft:stone_bricks", all.get("cinza").apply("minecraft:stone_bricks"));
        assertEquals("minecraft:lantern", all.get("sombria").apply("minecraft:lantern"));
    }

    @Test
    public void wallClosesAroundTheTownAndSkipsWhatIsTaken() {
        ObraTerrain flat = new ObraTerrain(-60, -60, 121);
        for (int x = -60; x <= 60; x++) {
            for (int z = -60; z <= 60; z++) {
                flat.set(x, z, 64, 64, x > 40 && z > 10 && z < 20);
            }
        }
        for (String shape : List.of(ObraWalls.ROUND, ObraWalls.SQUARE)) {
            ObraModel wall = ObraWalls.generate(flat, 0, 0, 48, shape, Map.of());
            assertEquals(4, wall.stages().size());
            wall.stages().forEach(stage -> assertTrue(shape, stage.size() > 2000));
            assertTrue(wall.merged().keySet().stream().noneMatch(e -> e.x() > 40 && e.z() > 10 && e.z() < 20));
        }
    }

    @Test
    public void suggestionsAreFlatFreeAndApart() {
        ObraTerrain land = new ObraTerrain(-64, -64, 129);
        for (int x = -64; x <= 64; x++) {
            for (int z = -64; z <= 64; z++) {
                land.set(x, z, x < 0 ? 64 - x : 64, x < 0 ? 64 - x : 64, z > 0);
            }
        }
        ObraShape shape = ObraShape.of(new ObraModel(List.of("minecraft:stone"),
                List.of(List.of(new ObraModel.Entry(0, 0, 0, 0), new ObraModel.Entry(12, 5, 10, 0)))));
        List<ObraShape.Spot> spots = shape.suggest(land, 0, 0, 60, 3, 3);
        assertFalse(spots.isEmpty());
        for (ObraShape.Spot s : spots) {
            ObraShape.Rect r = shape.rect(s);
            assertEquals(0, land.takenIn(r.minX(), r.minZ(), r.maxX(), r.maxZ()));
            assertEquals(65, s.y());
        }
    }

    @Test
    public void writtenModelReadsBackTheSame() throws Exception {
        ObraModel model = new ObraModel(List.of("minecraft:air", "minecraft:oak_stairs[facing=east]"),
                List.of(List.of(new ObraModel.Entry(-2035, -60, 2005, 1)),
                        List.of(new ObraModel.Entry(-2035, -60, 2005, 0))));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        model.write(out);
        ObraModel read = ObraModel.read(new ByteArrayInputStream(out.toByteArray()));
        assertEquals(model, read);
        assertEquals("a última etapa vence", Map.of(new ObraModel.Entry(-2035, -60, 2005, 0), 0), read.merged());
    }

    @Test
    public void stageCompletesOnlyWhenEveryNeedIsPaid() {
        ObraDefinition.Stage stage = new ObraDefinition.Stage("s", Map.of("LOGS", 10, "coins", 100), Map.of());
        assertFalse(stage.complete(Map.of("LOGS", 10)));
        assertEquals(100, stage.missing("coins", Map.of("LOGS", 10)));
        assertTrue(stage.complete(Map.of("LOGS", 10, "coins", 100)));
        assertEquals(0.25, stage.weight("LOGS", 5), 1e-9);
    }

    @Test
    public void everyStageAsksForSomething() {
        shipped().forEach(o -> o.stages().forEach(s -> assertFalse(o.id(), s.needs().isEmpty())));
    }
}
