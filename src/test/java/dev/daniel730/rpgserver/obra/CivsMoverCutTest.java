package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import org.bukkit.Material;
import org.junit.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What goes along when a building made by hand is carried away. */
public class CivsMoverCutTest {

    private static final Rect BOX = new Rect(-3, -3, 3, 3);

    /** A house that fills the box, with eaves one block out all around it. */
    private static Set<Pos> house() {
        Set<Pos> out = new HashSet<>();
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                out.add(new Pos(x, 70, z));
            }
        }
        return out;
    }

    @Test
    public void eavesThatTouchTheRoofNextDoorGoAlong() {
        Set<Pos> all = house();
        Set<Pos> next = Set.of(new Pos(5, 70, 0), new Pos(6, 70, 0), new Pos(7, 70, 0), new Pos(5, 70, 1),
                new Pos(6, 70, 1), new Pos(7, 70, 1));
        all.addAll(next);
        assertEquals(next.size(), CivsMover.cut(all, BOX, CivsMover.FOLLOWED, p -> false));
        assertEquals(house(), all);
    }

    @Test
    public void aFenceAlongTheHouseStays() {
        Set<Pos> all = house();
        Set<Pos> fence = new HashSet<>();
        for (int z = -7; z <= 7; z++) {
            fence.add(new Pos(4, 69, z));
        }
        all.addAll(fence);
        CivsMover.cut(all, BOX, CivsMover.FOLLOWED, fence::contains);
        assertEquals(house(), all);
    }

    @Test
    public void aPathThatLeadsAwayStays() {
        Set<Pos> all = new HashSet<>(Set.of(new Pos(0, 65, 3)));
        for (int z = 4; z <= 7; z++) {
            all.add(new Pos(0, 65, z));
        }
        assertEquals(4, CivsMover.cut(all, BOX, CivsMover.FOLLOWED, p -> false));
        assertEquals(Set.of(new Pos(0, 65, 3)), all);
    }

    @Test
    public void workedWoodIsNoTree() {
        assertTrue(ObraItems.worked(Material.WARPED_HYPHAE));
        assertTrue(ObraItems.worked(Material.STRIPPED_OAK_LOG));
        assertTrue(ObraItems.worked(Material.SPRUCE_WOOD));
        assertFalse(ObraItems.worked(Material.SPRUCE_LOG));
    }

    @Test
    public void theGroundIsNotedAsItIsToday() {
        Pos slope = new Pos(0, 70, 0);
        Pos wall = new Pos(1, 70, 0);
        Pos built = new Pos(2, 70, 0);
        Map<Pos, String> now = CivsMover.today(Map.of(slope, "air", wall, "air", built, "air"), Set.of(wall),
                p -> p.equals(built) ? null : "dirt");
        assertEquals(Map.of(slope, "dirt", wall, "air", built, "air"), now);
    }
}
