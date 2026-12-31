package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.util.BoundingBox;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Which blocks join their neighbours, and when what stands on a wall reaches down to it. */
public class ObraJoinTest {

    @Test
    public void wallsFencesAndPanesJoin() {
        for (Material m : List.of(Material.STONE_BRICK_WALL, Material.OAK_FENCE, Material.GLASS_PANE,
                Material.WHITE_STAINED_GLASS_PANE, Material.IRON_BARS)) {
            assertTrue(m.name(), ObraJoin.joins(m));
        }
        for (Material m : List.of(Material.OAK_FENCE_GATE, Material.STONE_BRICKS, Material.WALL_TORCH, Material.AIR)) {
            assertFalse(m.name(), ObraJoin.joins(m));
        }
    }

    @Test
    public void onlyWhatTouchesTheWholeArmMakesItTall() {
        double from = 7 / 16.0;
        double to = 9 / 16.0;
        List<BoundingBox> post = List.of(new BoundingBox(0.25, 0, 0.25, 0.75, 1.5, 0.75));
        assertTrue(ObraJoin.covered(post, from, from, to, to));
        assertFalse(ObraJoin.covered(post, from, 0, to, to));
        assertTrue(ObraJoin.covered(List.of(new BoundingBox(0, 0, 0, 1, 1, 1)), from, 0, to, to));
        assertFalse(ObraJoin.covered(List.of(new BoundingBox(0, 0.5, 0, 1, 1, 1)), from, 0, to, to));
    }
}
