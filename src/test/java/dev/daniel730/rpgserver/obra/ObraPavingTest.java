package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import org.bukkit.Material;
import org.junit.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Old paving leaves the ground, and the roads that replace it are walked without jumping. */
public class ObraPavingTest {

    private final ObraTerrain land = new ObraTerrain(-20, -20, 41);
    private final Map<Pos, Material> world = new HashMap<>();

    public ObraPavingTest() {
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                land.set(x, z, 64, 64, false);
            }
        }
    }

    private Material at(int x, int y, int z) {
        return world.getOrDefault(new Pos(x, y, z), y > 64 ? Material.AIR : y == 64 ? Material.GRASS_BLOCK
                : Material.DIRT);
    }

    private void lay(int x, int y, int z, Material m) {
        world.put(new Pos(x, y, z), m);
        land.set(x, z, y, y, true);
        land.setPaved(x, z);
    }

    private Map<Pos, String> lift(Set<Long> roads) {
        return ObraPaving.blocks(ObraPaving.lift(land, this::at), roads, true);
    }

    @Test
    public void slabsAndLooseStonesGoAndTheGrassIsWhole() {
        lay(0, 65, 0, Material.COBBLESTONE_SLAB);  // on the grass
        lay(3, 65, 0, Material.COBBLESTONE);       // a block to trip over
        lay(6, 64, 0, Material.COBBLESTONE);       // level with the ground
        Map<Pos, String> gone = lift(Set.of());
        assertEquals(ObraGrid.AIR, gone.get(new Pos(0, 65, 0)));
        assertEquals(ObraGrid.AIR, gone.get(new Pos(3, 65, 0)));
        assertEquals("grass_block", gone.get(new Pos(6, 64, 0)));
        for (int x : new int[]{0, 3, 6}) {
            assertEquals(64, land.surface(x, 0));
            assertFalse(land.taken(x, 0));
        }
    }

    @Test
    public void gravelBetweenTheStonesGoesButNotTheOneFarAway() {
        lay(0, 64, 0, Material.COBBLESTONE);
        world.put(new Pos(1, 64, 0), Material.GRAVEL);
        world.put(new Pos(12, 64, 0), Material.GRAVEL);
        Map<Pos, String> gone = lift(Set.of());
        assertEquals("grass_block", gone.get(new Pos(1, 64, 0)));
        assertFalse(gone.containsKey(new Pos(12, 64, 0)));
    }

    @Test
    public void wallsOtherFloorsAndBuildingsStay() {
        for (int y = 65; y <= 67; y++) {
            lay(0, y, 0, Material.COBBLESTONE);
        }
        lay(5, 65, 0, Material.WHITE_WOOL);
        lay(9, 64, 0, Material.COBBLESTONE);
        land.take(9, 0, 9, 0);
        assertTrue(lift(Set.of()).isEmpty());
        assertTrue(land.taken(0, 0) && land.taken(5, 0) && land.taken(9, 0));
    }

    @Test
    public void stepsUpASlopeStayForSingleRoadButAreReplacedWhenRedoingAll() {
        for (int z = -20; z <= 20; z++) {
            land.set(1, z, 65, 65, false);
            world.put(new Pos(1, 65, z), Material.GRASS_BLOCK);
        }
        lay(0, 65, 0, Material.COBBLESTONE_STAIRS);
        List<ObraPaving.Piece> pieces = ObraPaving.lift(land, this::at);
        assertTrue(ObraPaving.blocks(pieces, Set.of(), false).isEmpty());
        assertEquals(ObraGrid.AIR, ObraPaving.blocks(pieces, Set.of(), true).get(new Pos(0, 65, 0)));
        assertEquals(ObraGrid.AIR, ObraPaving.blocks(pieces, Set.of(ObraTerraform.columnKey(0, 3)), false)
                .get(new Pos(0, 65, 0)));
    }

    @Test
    public void replacesPlayerPlacedStoneBricksDeepslateSlabsAndStairsWhenRedoingAllRoads() {
        lay(0, 64, 0, Material.STONE_BRICKS);
        lay(5, 64, 0, Material.COBBLED_DEEPSLATE);
        lay(8, 65, 0, Material.COBBLESTONE_SLAB);
        lay(11, 65, 0, Material.OAK_SLAB);
        lay(14, 65, 0, Material.COBBLESTONE_STAIRS);
        List<ObraPaving.Piece> pieces = ObraPaving.lift(land, this::at);

        Map<Pos, String> nearOnly = ObraPaving.blocks(pieces, Set.of(ObraTerraform.columnKey(0, 1)), false);
        assertEquals(Set.of(new Pos(0, 64, 0)), nearOnly.keySet());

        Map<Pos, String> all = ObraPaving.blocks(pieces, Set.of(), true);
        assertEquals("grass_block", all.get(new Pos(0, 64, 0)));
        assertEquals("grass_block", all.get(new Pos(5, 64, 0)));
        assertEquals(ObraGrid.AIR, all.get(new Pos(8, 65, 0)));
        assertEquals(ObraGrid.AIR, all.get(new Pos(11, 65, 0)));
        assertEquals(ObraGrid.AIR, all.get(new Pos(14, 65, 0)));
    }

    @Test
    public void aSingleNewRoadLeavesPavingElsewhere() {
        lay(0, 65, 0, Material.COBBLESTONE_SLAB);
        lay(12, 65, 0, Material.COBBLESTONE_SLAB);
        Map<Pos, String> gone = ObraPaving.blocks(ObraPaving.lift(land, this::at),
                Set.of(ObraTerraform.columnKey(1, 0)), false);
        assertEquals(Set.of(new Pos(0, 65, 0)), gone.keySet());
    }

    @Test
    public void bumpsAndDipsOfARoadAreLevelled() {
        assertArrayEquals(new int[]{64, 64, 64, 64, 64, 64, 64, 64, 64, 64}, ObraPather.even(
                new int[]{64, 64, 65, 65, 64, 64, 63, 64, 64, 64}, i -> i == 0 || i == 9));
        int[] slope = {64, 65, 66, 67, 68, 69};
        assertArrayEquals(slope, ObraPather.even(slope, i -> i == 0 || i == 5));
    }

    @Test
    public void gentleHillHasNoScatteredStairs() {
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int y = 64 + Math.max(0, Math.min(3, x / 4));
                land.set(x, z, y, y, false);
            }
        }
        Map<Pos, String> road = ObraPather.network(land, List.of(new Point(18, 0)), Map.of(new Point(-15, 0),
                ObraPather.Style.VILLAGE), 60, true, new java.util.ArrayList<>()).blocks();
        long stairs = road.values().stream().filter(ObraPather::step).count();
        assertEquals("isolated 1-block rises on a gentle hill must not spawn stairs", 0, stairs);
    }

    @Test
    public void steepSustainedClimbPlacesAlignedStraightStairs() {
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int y = 64 + Math.max(0, Math.min(5, x));
                land.set(x, z, y, y, false);
            }
        }
        Map<Pos, String> road = ObraPather.network(land, List.of(new Point(10, 0)), Map.of(new Point(-6, 0),
                ObraPather.Style.VILLAGE), 60, true, new java.util.ArrayList<>()).blocks();
        int stairs = 0;
        Map<Integer, Integer> top = new LinkedHashMap<>();
        for (Map.Entry<Pos, String> e : road.entrySet()) {
            if (ObraPather.step(e.getValue())) {
                stairs++;
                Pos p = e.getKey();
                assertEquals("east", ObraGrid.properties(e.getValue()).get("facing"));
                assertEquals("straight", ObraGrid.properties(e.getValue()).get("shape"));
                assertFalse("it would turn into dirt", road.get(new Pos(p.x(), p.y() - 1, p.z())).equals("dirt_path"));
                String next = road.get(new Pos(p.x() + 1, p.y(), p.z()));
                assertTrue("the road goes on at the top", next != null && !next.equals(ObraGrid.AIR));
            }
            if (e.getKey().z() == 0 && !e.getValue().equals(ObraGrid.AIR)) {
                top.merge(e.getKey().x(), e.getKey().y(), Math::max);
            }
        }
        assertTrue("sustained steep climb should place straight stairs across both blocks of the alley, got " + stairs,
                stairs >= 8);
        assertTrue(top.size() > 14);
    }

    @Test
    public void orphanSlabOnDeepCobblestoneBaseIsLiftedWithoutTouchingThreeTallWall() {
        // Orphan slab at y=68 resting on 3+ cobblestone blocks (y=65..67, base=65)
        for (int y = 65; y <= 67; y++) {
            world.put(new Pos(0, y, 0), Material.COBBLESTONE);
        }
        lay(0, 68, 0, Material.COBBLESTONE_SLAB);

        // Separate 3-tall cobblestone wall with no slab/stair top stays untouched
        for (int y = 65; y <= 67; y++) {
            lay(6, y, 0, Material.COBBLESTONE);
        }

        Map<Pos, String> gone = lift(Set.of());
        assertEquals(ObraGrid.AIR, gone.get(new Pos(0, 68, 0)));
        assertFalse("cobblestone base below orphan slab must stay intact", gone.containsKey(new Pos(0, 67, 0)));
        assertFalse("cobblestone base below orphan slab must stay intact", gone.containsKey(new Pos(0, 66, 0)));
        assertFalse("3-tall cobblestone wall must stay untouched", gone.containsKey(new Pos(6, 67, 0)));
        assertTrue(land.taken(6, 0));
    }

    @Test
    public void floatingSlabUpToTenBlocksAboveGroundIsLifted() {
        lay(0, 71, 0, Material.COBBLESTONE_SLAB); // 7 blocks above ground y=64
        lay(4, 74, 0, Material.COBBLESTONE_SLAB); // 10 blocks above ground y=64
        lay(8, 76, 0, Material.COBBLESTONE_SLAB); // 12 blocks above ground y=64 (beyond probe)
        Map<Pos, String> gone = lift(Set.of());
        assertEquals(ObraGrid.AIR, gone.get(new Pos(0, 71, 0)));
        assertEquals(ObraGrid.AIR, gone.get(new Pos(4, 74, 0)));
        assertFalse("slab 12 blocks above ground should not be probed", gone.containsKey(new Pos(8, 76, 0)));
    }
}
