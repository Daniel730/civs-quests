package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.testutil.BukkitTestSupport;
import org.bukkit.Material;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ObraTerraformTest {

    /** Block tags ask the server for their contents, so the test must not rely on another one having set it. */
    @BeforeClass
    public static void server() {
        BukkitTestSupport.install();
    }

    @Test
    public void flatGroundProducesEmptyPlan() {
        ObraTerrain terrain = new ObraTerrain(-10, -10, 21);
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                terrain.set(x, z, 64, 64, false);
            }
        }
        ObraTerraform.Plan plan = ObraTerraform.plan(new Rect(-2, -2, 2, 2), 64, terrain, ObraTerraform.MARGIN, 6);
        assertTrue(plan.isEmpty());
        assertEquals(0, plan.filledDirt());
        assertTrue(plan.targetHeights().isEmpty());
    }

    @Test
    public void slopedHillLevelsFootprintAndBlendsApron() {
        ObraTerrain terrain = new ObraTerrain(-12, -12, 25);
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                int h = 64 + x; // steep hill rising west -> east
                terrain.set(x, z, h, h, false);
            }
        }
        // Mark one column as already taken by another building
        terrain.set(0, 0, 64, 64, true);

        Rect footprint = new Rect(-2, -2, 2, 2);
        ObraTerraform.Plan plan = ObraTerraform.plan(footprint, 64, terrain, 4, 5);
        assertFalse(plan.isEmpty());
        assertTrue(plan.filledDirt() > 0);

        // Taken column (0,0) must not be touched
        assertFalse(plan.targetHeights().containsKey(ObraTerraform.columnKey(0, 0)));

        // Inside footprint, non-taken columns are leveled to 64
        assertEquals(Integer.valueOf(64), plan.targetHeights().get(ObraTerraform.columnKey(2, 0)));
        assertEquals(Integer.valueOf(64), plan.targetHeights().get(ObraTerraform.columnKey(-2, 0)));

        // The apron climbs at most two blocks for each step, and never above the hill
        for (Map.Entry<Long, Integer> e : plan.targetHeights().entrySet()) {
            int x = ObraTerraform.columnX(e.getKey());
            int z = ObraTerraform.columnZ(e.getKey());
            int dx = Math.max(0, Math.max(footprint.minX() - x, x - footprint.maxX()));
            int dz = Math.max(0, Math.max(footprint.minZ() - z, z - footprint.maxZ()));
            int d = Math.max(dx, dz);
            assertTrue("apron too steep at " + x + "," + z + ": " + e.getValue(),
                    Math.abs(e.getValue() - 64) <= 2 * d);
        }

        // High east side must have air cut above groundY
        assertEquals(ObraGrid.AIR, plan.blocks().get(new Pos(2, 65, 0)));
        // Low west side stands on a stone foundation
        assertTrue(java.util.Set.of("cobblestone", "mossy_cobblestone", "andesite")
                .contains(plan.blocks().get(new Pos(-2, 64, 0))));
    }

    @Test
    public void aTallHillNextToTheHouseStaysAsItIs() {
        ObraTerrain terrain = new ObraTerrain(-20, -20, 41);
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int h = x > 3 ? 94 : 64;
                terrain.set(x, z, h, h, false);
            }
        }
        ObraTerraform.Plan plan = ObraTerraform.plan(new Rect(-2, -2, 2, 2), 64, terrain, 4, 5);
        plan.targetHeights().forEach((at, y) -> assertTrue("hill cut at " + ObraTerraform.columnX(at),
                ObraTerraform.columnX(at) <= 3));
    }

    @Test
    public void excavatedDropMappingCoversNaturalBlocksAndIgnoresPlants() {
        assertEquals(new ObraTerraform.Drop(Material.DIRT, 1), ObraTerraform.excavatedDrop(Material.GRASS_BLOCK));
        assertEquals(new ObraTerraform.Drop(Material.DIRT, 1), ObraTerraform.excavatedDrop(Material.PODZOL));
        assertEquals(new ObraTerraform.Drop(Material.DIRT, 1), ObraTerraform.excavatedDrop(Material.DIRT_PATH));
        assertEquals(new ObraTerraform.Drop(Material.MUD, 1), ObraTerraform.excavatedDrop(Material.MUD));
        assertEquals(new ObraTerraform.Drop(Material.COBBLESTONE, 1), ObraTerraform.excavatedDrop(Material.STONE));
        assertEquals(new ObraTerraform.Drop(Material.COBBLED_DEEPSLATE, 1),
                ObraTerraform.excavatedDrop(Material.DEEPSLATE));
        assertEquals(new ObraTerraform.Drop(Material.CLAY_BALL, 4), ObraTerraform.excavatedDrop(Material.CLAY));
        assertEquals(new ObraTerraform.Drop(Material.RAW_IRON, 1), ObraTerraform.excavatedDrop(Material.IRON_ORE));
        assertEquals(new ObraTerraform.Drop(Material.COAL, 1),
                ObraTerraform.excavatedDrop(Material.DEEPSLATE_COAL_ORE));
        assertEquals(new ObraTerraform.Drop(Material.DIAMOND, 1), ObraTerraform.excavatedDrop(Material.DIAMOND_ORE));
        assertEquals(new ObraTerraform.Drop(Material.EMERALD, 1), ObraTerraform.excavatedDrop(Material.EMERALD_ORE));
        assertNotNull(ObraTerraform.excavatedDrop(Material.OAK_LOG));
        assertNull(ObraTerraform.excavatedDrop(Material.OAK_LEAVES));
        assertNull(ObraTerraform.excavatedDrop(Material.SHORT_GRASS));
        assertNull(ObraTerraform.excavatedDrop(Material.POPPY));
        assertNull(ObraTerraform.excavatedDrop(Material.AIR));
        assertNull(ObraTerraform.excavatedDrop(Material.WATER));
        assertNull(ObraTerraform.excavatedDrop(Material.LAVA));
    }

    @Test
    public void netExcavatedAmountsOffsetsFilledDirtWithoutDupes() {
        Map<Material, Integer> raw = new LinkedHashMap<>();
        raw.put(Material.DIRT, 10);
        raw.put(Material.COBBLESTONE, 7);
        raw.put(Material.RAW_IRON, 2);

        Map<Material, Integer> net = ObraTerraform.netExcavatedAmounts(raw, 6);
        assertEquals(Integer.valueOf(4), net.get(Material.DIRT));
        assertEquals(Integer.valueOf(7), net.get(Material.COBBLESTONE));
        assertEquals(Integer.valueOf(2), net.get(Material.RAW_IRON));

        Map<Material, Integer> netZero = ObraTerraform.netExcavatedAmounts(raw, 50);
        assertFalse("filledDirt >= excavatedDirt must yield no dirt", netZero.containsKey(Material.DIRT));
        assertEquals(Integer.valueOf(7), netZero.get(Material.COBBLESTONE));
        assertEquals(Integer.valueOf(2), netZero.get(Material.RAW_IRON));
    }

    @Test
    public void mountainPreserveCeilingCutsOnlyVolumeAndFillsFloor() {
        ObraTerrain terrain = new ObraTerrain(-8, -8, 17);
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                terrain.set(x, z, x < 0 ? 60 : 64, 80, false); // deep gap on west, roof at 80
                terrain.setOverhead(x, z, true);
            }
        }
        ObraTerraform.Plan plan = ObraTerraform.plan(new Rect(-2, -2, 2, 2), 64, terrain, 4, 6, true);
        assertFalse(plan.isEmpty());
        // Cuts strictly up to groundY + clearAbove (70) and never removes mountain roof at 71..80
        assertEquals(ObraGrid.AIR, plan.blocks().get(new Pos(0, 70, 0)));
        assertFalse(plan.blocks().containsKey(new Pos(0, 71, 0)));
        assertFalse(plan.blocks().containsKey(new Pos(0, 80, 0)));
        // Margin capped to 2 inside mountains
        assertFalse(plan.targetHeights().containsKey(ObraTerraform.columnKey(5, 0)));
        // Gap below floor filled with dirt inside footprint and stone on margin
        assertEquals("dirt", plan.blocks().get(new Pos(-1, 64, 0)));
        assertEquals("stone", plan.blocks().get(new Pos(-3, 64, 0)));
        // Sharp outer apron corners (dx=2, dz=2 -> hypot=2.83 > 2.5) are softened
        assertFalse(plan.targetHeights().containsKey(ObraTerraform.columnKey(-4, -4)));
        assertFalse(plan.targetHeights().containsKey(ObraTerraform.columnKey(4, 4)));
    }

    @Test
    public void apronCladsExposedCutAndFillFacesWithRetainingWall() {
        ObraTerrain terrain = new ObraTerrain(-10, -10, 21);
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                // Steep enough slope (rise = 6 on east/west inside margin=3) to leave exposed cut and fill faces.
                int h = 64 + Math.max(-4, Math.min(5, x));
                terrain.set(x, z, h, h, false);
            }
        }
        Rect footprint = new Rect(-2, -2, 2, 2);
        ObraTerraform.Plan plan = ObraTerraform.plan(footprint, 64, terrain, 3, 5);
        java.util.Set<String> wallMats = java.util.Set.of("cobblestone", "mossy_cobblestone", "andesite");

        // Any cut column on d > 0 adjacent to a neighbor >= 2 blocks higher gets retaining wall cladding above groundY,
        // and targetHeights reflects the raised wall top so pathing won't route through solid masonry.
        boolean foundCutCladding = plan.blocks().entrySet().stream().anyMatch(e -> {
            Pos p = e.getKey();
            Integer ty = plan.targetHeights().get(ObraTerraform.columnKey(p.x(), p.z()));
            return p.x() > 2 && ty != null && p.y() > 64 && p.y() <= ty && wallMats.contains(e.getValue());
        });
        assertTrue("Expected retaining wall cladding on exposed east cut face", foundCutCladding);

        // Exposed vertical fill sides on d > 0 use retaining wall instead of raw dirt.
        boolean foundRawExposedDirtOnApron = plan.blocks().entrySet().stream().anyMatch(e -> {
            if (!"dirt".equals(e.getValue())) {
                return false;
            }
            Pos p = e.getKey();
            int dx = Math.max(0, Math.max(footprint.minX() - p.x(), p.x() - footprint.maxX()));
            int dz = Math.max(0, Math.max(footprint.minZ() - p.z(), p.z() - footprint.maxZ()));
            if (Math.max(dx, dz) == 0) {
                return false;
            }
            for (int[] s : ObraGrid.STEP) {
                int nx = p.x() + s[0];
                int nz = p.z() + s[1];
                Integer nh = plan.targetHeights().getOrDefault(ObraTerraform.columnKey(nx, nz),
                        terrain.inside(nx, nz) ? terrain.surface(nx, nz) : p.y());
                if (nh < p.y()) {
                    return true;
                }
            }
            return false;
        });
        assertFalse("Exposed apron fill sides must use retaining wall instead of raw dirt", foundRawExposedDirtOnApron);
    }
}
