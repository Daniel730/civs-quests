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
            for (String name : obra.models().values()) {
                try (InputStream in = getClass().getResourceAsStream("/obras/" + name + ".obra.gz")) {
                    assertNotNull(name, in);
                    ObraModel model = ObraModel.read(in);
                    assertEquals(name, obra.stages().size(), model.stages().size());
                    model.stages().forEach(stage -> assertFalse(name, stage.isEmpty()));
                }
            }
        }
    }

    @Test
    public void buildingThatFollowsAnotherOffersTheSameShapesAndNoChoice() {
        List<ObraDefinition> obras = shipped();
        for (ObraDefinition obra : obras) {
            if (obra.follows() != null) {
                ObraDefinition source = obras.stream().filter(o -> o.id().equals(obra.follows())).findFirst()
                        .orElseThrow();
                assertEquals(source.models().keySet(), obra.models().keySet());
                assertFalse(obra.choosable());
                assertTrue(source.choosable());
            }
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
