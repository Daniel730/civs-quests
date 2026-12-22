package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.bukkit.Material;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/** Breaking a chest of a ready-made building drops it, so taking the building down must not pay it back again. */
public class CivsSalvageKeptTest {

    private static final Pos MARK = new Pos(0, 0, 0);

    private static Map<Material, Integer> kept(Map<Pos, String> model, Map<Pos, Material> changed) {
        Map<Pos, Material> world = new HashMap<>();
        model.forEach((p, s) -> world.put(p, Material.matchMaterial(ObraGrid.name(s))));
        world.putAll(changed);
        return CivsSalvage.kept(model, MARK, world::get);
    }

    @Test
    public void nothingIsKeptFromAnUntouchedBuilding() {
        assertEquals(Map.of(), kept(Map.of(MARK, "chest", new Pos(1, 0, 0), "furnace[lit=false]"), Map.of()));
    }

    @Test
    public void countsWhatWasBrokenOff() {
        Pos a = new Pos(1, 0, 0);
        Pos b = new Pos(2, 0, 0);
        Pos torch = new Pos(3, 1, 0);
        assertEquals(Map.of(Material.CHEST, 2, Material.TORCH, 1), kept(
                Map.of(a, "chest[facing=north]", b, "chest[facing=north]", torch, "wall_torch[facing=east]"),
                Map.of(a, Material.AIR, b, Material.STONE, torch, Material.AIR)));
    }

    @Test
    public void aBedIsOneItem() {
        Pos head = new Pos(1, 0, 0);
        Pos foot = new Pos(1, 0, 1);
        assertEquals(Map.of(Material.RED_BED, 1), kept(
                Map.of(head, "red_bed[facing=north,part=head]", foot, "red_bed[facing=north,part=foot]"),
                Map.of(head, Material.AIR, foot, Material.AIR)));
    }

    @Test
    public void ignoresTheMarkLeavesWallsAndFilledCauldrons() {
        Pos leaf = new Pos(1, 0, 0);
        Pos wall = new Pos(2, 0, 0);
        Pos cauldron = new Pos(3, 0, 0);
        assertEquals(Map.of(), kept(
                Map.of(MARK, "chest", leaf, "oak_leaves", wall, "stone_bricks", cauldron, "cauldron"),
                Map.of(MARK, Material.AIR, leaf, Material.AIR, wall, Material.AIR,
                        cauldron, Material.WATER_CAULDRON)));
    }
}
