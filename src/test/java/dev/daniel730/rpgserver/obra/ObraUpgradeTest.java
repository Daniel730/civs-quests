package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraUpgradeTest {

    @Test
    public void pairChestsInModelUpgradesSavedSingleChestsWithoutAlteringOtherBlocks() {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        blocks.put(new Pos(0, 64, 0), "minecraft:stone_bricks");
        blocks.put(new Pos(1, 64, 0), "minecraft:chest[facing=north]");
        blocks.put(new Pos(2, 64, 0), "minecraft:chest[facing=north]");
        blocks.put(new Pos(4, 64, 0), "minecraft:chest[facing=south]");
        blocks.put(new Pos(5, 64, 0), "minecraft:chest[facing=south]");
        ObraModel saved = ObraGrid.model(List.of(blocks));

        ObraModel upgraded = ObraGrid.pairChestsInModel(saved);
        Map<Pos, String> out = upgraded.blocks();

        assertEquals("stone_bricks", out.get(new Pos(0, 64, 0)));
        assertEquals("left", ObraGrid.properties(out.get(new Pos(1, 64, 0))).get("type"));
        assertEquals("right", ObraGrid.properties(out.get(new Pos(2, 64, 0))).get("type"));
        // Facing south: clockwise is west (-X), so x=5 is left and x=4 is right
        assertEquals("right", ObraGrid.properties(out.get(new Pos(4, 64, 0))).get("type"));
        assertEquals("left", ObraGrid.properties(out.get(new Pos(5, 64, 0))).get("type"));
    }

    @Test
    public void onlyBuildingsWithTheirDrawingOnRecordAreRedrawn() {
        CivsJobs.Job job = new CivsJobs.Job("c1", new UUID(0, 1), "shack");
        assertFalse(CivsDesigner.drawingKnown(job)); // built before the drawing was saved
        job.style = CivsStyle.values()[0].name();
        job.look = "carvalho";
        assertFalse(CivsDesigner.drawingKnown(job));
        job.color = "red";
        assertTrue(CivsDesigner.drawingKnown(job));
        job.style = "ESTILO_QUE_SAIU";
        assertFalse(CivsDesigner.drawingKnown(job));
    }

    @Test
    public void buildingChangedByAPlayerIsLeftAlone() {
        Pos mark = new Pos(0, 65, 0);
        Map<Pos, String> model = new LinkedHashMap<>();
        model.put(mark, "air");
        model.put(new Pos(1, 64, 0), "dirt");
        model.put(new Pos(1, 65, 0), "oak_door[half=lower]");
        model.put(new Pos(2, 65, 0), "air");
        model.put(new Pos(3, 65, 0), "cut_copper_stairs[facing=east]");

        Map<Pos, String> now = new LinkedHashMap<>();
        now.put(mark, "chest");
        now.put(new Pos(1, 64, 0), "grass_block");
        now.put(new Pos(1, 65, 0), "oak_door");
        now.put(new Pos(2, 65, 0), "snow");
        now.put(new Pos(3, 65, 0), "exposed_cut_copper_stairs");
        assertFalse(CivsSalvage.altered(model, mark, now::get));

        now.put(new Pos(2, 65, 0), "crafting_table");
        assertTrue(CivsSalvage.altered(model, mark, now::get));
        now.put(new Pos(2, 65, 0), "air");
        now.put(new Pos(1, 65, 0), "air");
        assertTrue(CivsSalvage.altered(model, mark, now::get));
    }

    @Test
    public void oxidizedLightningRodAndCopperAreRecognizedAsTheSameBlock() {
        assertTrue(ObraBuilder.sameOrAgedKey("lightning_rod", "exposed_lightning_rod"));
        assertTrue(ObraBuilder.sameOrAgedKey("lightning_rod", "weathered_lightning_rod"));
        assertTrue(ObraBuilder.sameOrAgedKey("lightning_rod", "oxidized_lightning_rod"));
        assertTrue(ObraBuilder.sameOrAgedKey("copper_block", "oxidized_copper"));
        assertTrue(ObraBuilder.sameOrAgedKey("copper_block", "waxed_weathered_copper"));
        assertFalse(ObraBuilder.sameOrAgedKey("lightning_rod", "oak_fence"));
        assertFalse(ObraBuilder.sameOrAgedKey("stone_bricks", "andesite"));

        Pos mark = new Pos(0, 65, 0);
        Map<Pos, String> model = new LinkedHashMap<>();
        model.put(mark, "air");
        model.put(new Pos(1, 70, 0), "lightning_rod[facing=up]");
        Map<Pos, String> now = new LinkedHashMap<>();
        now.put(mark, "chest");
        now.put(new Pos(1, 70, 0), "oxidized_lightning_rod");
        assertFalse(CivsSalvage.altered(model, mark, now::get));
    }
}
