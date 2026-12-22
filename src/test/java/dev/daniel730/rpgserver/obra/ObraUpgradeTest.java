package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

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
    public void inferLookMatchesDominantPaletteBlocks() {
        Map<String, CivsLook> looks = new LinkedHashMap<>();
        looks.put("carvalho", new CivsLook("carvalho", "Carvalho", "oak_planks", Map.of(
                "wall", "oak_planks", "wall2", "stripped_oak_wood", "base", "cobblestone", "floor", "spruce_planks")));
        looks.put("pedra", new CivsLook("pedra", "Pedra", "stone_bricks", Map.of(
                "wall", "stone_bricks", "wall2", "polished_andesite", "base", "cobbled_deepslate", "floor", "spruce_planks")));

        Map<Pos, String> blocks = new LinkedHashMap<>();
        for (int i = 0; i < 6; i++) {
            blocks.put(new Pos(i, 64, 0), "minecraft:stone_bricks");
        }
        blocks.put(new Pos(0, 63, 0), "minecraft:cobbled_deepslate");
        blocks.put(new Pos(1, 63, 0), "minecraft:polished_andesite");
        ObraModel model = ObraGrid.model(List.of(blocks));

        assertEquals("pedra", CivsDesigner.inferLook(model, looks));
    }
}
