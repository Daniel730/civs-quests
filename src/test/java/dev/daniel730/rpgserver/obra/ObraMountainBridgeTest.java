package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraMountainBridgeTest {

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
    public void spansMountainRavineWithBridgeDeckRailingsAndPillars() {
        ObraTerrain terrain = flat(20, 70);
        // Carve a 6-block-deep, 5-block-wide ravine running all the way across z so there is no ground detour.
        for (int x = -2; x <= 2; x++) {
            for (int z = -20; z <= 20; z++) {
                terrain.set(x, z, 64, 64, false);
            }
        }

        List<Point> path = ObraPather.findPath(terrain, new Point(-8, 0), List.of(new Point(8, 0)), 40);
        assertFalse("findPath should bridge across the ravine", path.isEmpty());
        assertTrue(path.stream().anyMatch(p -> p.x() == 0));

        ObraModel model = ObraPather.pave(path, terrain, ObraPather.Style.STONE, 1);
        Map<Pos, String> blocks = model.blocks();

        // Deck stays elevated over the ravine at y=70 (NOT solid dirt fill from 65..69)
        String at0 = String.valueOf(blocks.entrySet().stream()
                .filter(e -> e.getKey().x() == 0 && e.getKey().z() == 0).toList());
        assertTrue("Expected stone_bricks deck over ravine at y=70, got path=" + path + " blocks@0,0=" + at0,
                "stone_bricks".equals(blocks.get(new Pos(0, 70, 0))));
        assertFalse("Ravine bridge must NOT fill solid dirt underneath",
                "dirt".equals(blocks.get(new Pos(0, 67, 0))));

        // Railings appear on outer edges above the deck
        boolean hasRailing = blocks.entrySet().stream()
                .anyMatch(e -> e.getKey().x() >= -2 && e.getKey().x() <= 2
                        && e.getKey().y() == 71
                        && "stone_brick_wall".equals(e.getValue()));
        assertTrue("Expected stone_brick_wall railings on stone ravine bridge", hasRailing);

        // Support pillars drop below the deck onto the ravine floor
        boolean hasPillar = blocks.entrySet().stream()
                .anyMatch(e -> e.getKey().x() >= -2 && e.getKey().x() <= 2
                        && e.getKey().y() < 70 && e.getKey().y() > 64
                        && "stone_brick_wall".equals(e.getValue()));
        assertTrue("Expected support pillars beneath ravine bridge", hasPillar);
    }

    @Test
    public void networkLeavesADoorBehindBuildingsInsteadOfCrossingTheirRoofs() {
        ObraTerrain terrain = flat(16, 64);
        // Wall of buildings completely blocking access across x=0 with roof surface at y=68.
        for (int x = -1; x <= 1; x++) {
            for (int z = -16; z <= 16; z++) {
                terrain.set(x, z, 68, 68, true);
            }
        }

        // Ground-only pathfinder cannot cross.
        assertTrue(ObraPather.findPath(terrain, new Point(-6, 0), List.of(new Point(6, 0)), 30).isEmpty());

        // network() never goes over somebody's roof: it leaves the door for later and touches nothing there.
        List<Point> unreached = new ArrayList<>();
        ObraModel net = ObraPather.network(terrain, List.of(new Point(-6, 0)),
                Map.of(new Point(6, 0), ObraPather.Style.VILLAGE), 30, true, unreached);
        assertEquals(List.of(new Point(6, 0)), unreached);
        assertTrue(net.blocks().keySet().stream().noneMatch(p -> p.x() >= -1 && p.x() <= 1));

        // Tall 10-block roof (y=74 -> deck y=76, +12 above y=64 street) must be rejected instead of floating skybridge.
        ObraTerrain tall = flat(16, 64);
        for (int x = -1; x <= 1; x++) {
            for (int z = -16; z <= 16; z++) {
                tall.set(x, z, 74, 74, true);
            }
        }
        assertTrue("Overpass must reject roofs taller than MAX_OVERPASS_HEIGHT",
                ObraPather.findElevatedPath(tall, new Point(-6, 0), List.of(new Point(6, 0)), 30).isEmpty());
    }

    @Test(timeout = 2000)
    public void heightsTerminatesOnRisingSlopeAndOneSidedDrop() {
        // Case 1: flat path approaching a steep rising slope (high[i] - surf >= 3 while surf >= leftBank - 2).
        ObraTerrain slope = flat(10, 70);
        int[] ys = {70, 70, 70, 74, 77, 80};
        List<Point> slopePath = new ArrayList<>();
        for (int i = 0; i < ys.length; i++) {
            slope.set(i, 0, ys[i], ys[i], false);
            slopePath.add(new Point(i, 0));
        }
        ObraModel slopeModel = ObraPather.pave(slopePath, slope, ObraPather.Style.VILLAGE, 1);
        assertFalse("Expected non-empty model on steep rising slope", slopeModel.blocks().isEmpty());

        // Case 2: one-sided drop from y=76 down to y=64 staying low until the end (no right bank).
        ObraTerrain drop = flat(10, 64);
        int[] dropYs = {76, 76, 64, 64, 64, 64};
        List<Point> dropPath = new ArrayList<>();
        for (int i = 0; i < dropYs.length; i++) {
            drop.set(i, 0, dropYs[i], dropYs[i], false);
            dropPath.add(new Point(i, 0));
        }
        ObraModel dropModel = ObraPather.pave(dropPath, drop, ObraPather.Style.STONE, 1);
        assertFalse("Expected non-empty model on one-sided drop", dropModel.blocks().isEmpty());
    }

    @Test(timeout = 5000)
    public void mountainVillageNetworkIsStrictlyWalkableWithNoFencesOnDeckOrCliffDrops() {
        // 61x61 mountainous terrain inspired by Kingdomshow: plaza at y=64, ridge rising to y=96 with
        // sheer cliffs on the direct line and gentler switchback flanks, plus a 6-block ravine.
        ObraTerrain terrain = new ObraTerrain(-30, -30, 61);
        for (int x = -30; x <= 30; x++) {
            for (int z = -30; z <= 30; z++) {
                int y = 64;
                if (x < -2) {
                    // Steep ridge along z in [-6..6], gentle climb along the flanks.
                    int dist = -2 - x;
                    if (Math.abs(z) <= 6) {
                        y = Math.min(96, 64 + dist * 3);
                    } else {
                        y = Math.min(96, 64 + dist + Math.max(0, 6 - (Math.abs(z) - 6)));
                    }
                } else if (x >= 8 && x <= 12) {
                    y = 58; // 6-block-deep ravine east of the plaza
                }
                terrain.set(x, z, y, y, false);
            }
        }
        // Place building footprints (taken) away from the doors.
        terrain.take(-16, -2, -13, 2);
        terrain.take(15, -3, 19, 3);

        Point plaza = new Point(0, 0);
        Map<Point, ObraPather.Style> doors = Map.of(
                new Point(14, 0), ObraPather.Style.VILLAGE,  // across the ravine (y=64)
                new Point(4, 10), ObraPather.Style.STONE,    // flat plaza south-east (y=64)
                new Point(-8, 12), ObraPather.Style.VILLAGE, // lower slope (y=70)
                new Point(-12, 10), ObraPather.Style.STONE,  // mid slope (y=78)
                new Point(-18, 10), ObraPather.Style.VILLAGE,// upper slope (y=86)
                new Point(-24, 10), ObraPather.Style.STONE   // high ridge (y=92)
        );
        List<Point> unreached = new ArrayList<>();
        ObraModel net = ObraPather.network(terrain, List.of(plaza), doors, 90, true, unreached);
        assertTrue("Expected all mountain village doors to connect: " + unreached, unreached.isEmpty());

        Map<Pos, String> blocks = net.blocks();
        java.util.Set<String> deckMats = java.util.Set.of("oak_planks", "spruce_planks", "smooth_sandstone");
        java.util.Set<String> railMats = java.util.Set.of("oak_fence", "stone_brick_wall", "sandstone_wall");
        java.util.Set<String> roadMats = java.util.Set.of(
                "dirt_path", "coarse_dirt", "gravel", "andesite", "tuff", "stone_bricks",
                "sandstone", "cut_sandstone", "sand", "oak_planks", "spruce_planks", "smooth_sandstone");

        // Classify columns: walkable road/deck vs exterior rail curbs.
        java.util.Map<Point, Integer> walkable = new java.util.HashMap<>();
        java.util.Set<Point> railCols = new java.util.HashSet<>();
        java.util.Map<Point, List<Pos>> byCol = new java.util.HashMap<>();
        blocks.forEach((p, st) -> {
            if (!ObraGrid.AIR.equals(st)) {
                byCol.computeIfAbsent(new Point(p.x(), p.z()), k -> new ArrayList<>()).add(p);
            }
        });
        byCol.forEach((col, ps) -> {
            boolean hasRail = ps.stream().anyMatch(p -> railMats.contains(ObraGrid.name(blocks.get(p))));
            if (hasRail) {
                railCols.add(col);
                return;
            }
            int topRoad = Integer.MIN_VALUE;
            for (Pos p : ps) {
                if (roadMats.contains(ObraGrid.name(blocks.get(p)))) {
                    topRoad = Math.max(topRoad, p.y());
                }
            }
            if (topRoad != Integer.MIN_VALUE) {
                walkable.put(col, topRoad);
            }
        });

        // 1) No fence/wall sits on top of a bridge deck tile that lies between two bridge decks (exterior curb only).
        for (Point rc : railCols) {
            int walkableAdj = 0;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                if (walkable.containsKey(new Point(rc.x() + d[0], rc.z() + d[1]))) {
                    walkableAdj++;
                }
            }
            assertTrue("Railing at " + rc + " must sit on an exterior curb, not cut across a road",
                    walkableAdj <= 1);
        }

        // 2) Verify ravine bridge deck across x=8..12 is unobstructed and connected.
        assertTrue("Ravine bridge should use deck planks",
                blocks.entrySet().stream().anyMatch(e -> e.getKey().x() == 10
                        && deckMats.contains(ObraGrid.name(e.getValue()))));

        // 3) Verify findPath refuses to drop off a 20-block cliff onto a lower road in midair.
        ObraTerrain cliff = new ObraTerrain(-20, -20, 41);
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int y = x <= 0 ? 84 : 64; // sheer 20-block cliff at x=0 -> x=1
                cliff.set(x, z, y, y, false);
            }
        }
        cliff.setRoad(6, 0, true);
        List<Point> cliffPath = ObraPather.findPath(cliff, new Point(-4, 0), List.of(new Point(6, 0)), 30);
        assertTrue("findPath must refuse to drop off a 20-block cliff onto a lower road, got: " + cliffPath,
                cliffPath.isEmpty());
    }

    @Test(timeout = 5000)
    public void mountainSideRoadKeepsMinimumThreeBlockWidth() {
        ObraTerrain terrain = new ObraTerrain(-20, -20, 41);
        for (int x = -20; x <= 20; x++) {
            for (int z = -20; z <= 20; z++) {
                int y = z > 0 ? 68 : z < 0 ? 58 : 64;
                terrain.set(x, z, y, y, false);
            }
        }
        List<Point> path = new ArrayList<>();
        for (int x = -10; x <= 10; x++) {
            path.add(new Point(x, 0));
        }
        ObraModel model = ObraPather.pave(path, terrain, ObraPather.Style.VILLAGE, 1);
        Map<Pos, String> blocks = model.blocks();
        java.util.Set<String> railMats = java.util.Set.of("oak_fence", "stone_brick_wall", "sandstone_wall");
        for (int x = -9; x <= 9; x++) {
            int walkable = 0;
            for (int z = -2; z <= 2; z++) {
                String mat = blocks.get(new Pos(x, 64, z));
                if (mat != null && !ObraGrid.AIR.equals(mat) && !railMats.contains(ObraGrid.name(mat))
                        && !railMats.contains(ObraGrid.name(blocks.getOrDefault(new Pos(x, 65, z), ObraGrid.AIR)))) {
                    walkable++;
                }
            }
            assertTrue("Expected at least 3 walkable blocks wide at x=" + x + ", got " + walkable, walkable >= 3);
        }
    }

    @Test(timeout = 8000)
    public void connectsHighElevationCliffBuildingWithSupportedRampAndStairs() {
        ObraTerrain terrain = new ObraTerrain(-30, -30, 61);
        for (int x = -30; x <= 30; x++) {
            for (int z = -30; z <= 30; z++) {
                // Flat plaza at y=64; sheer +12 plateau at x <= -12 (y=76) with no gentle ramp anywhere.
                int y = x <= -12 ? 76 : 64;
                terrain.set(x, z, y, y, false);
            }
        }
        Point plaza = new Point(10, 0);
        Point highHouse = new Point(-18, 0);
        List<Point> unreached = new ArrayList<>();
        ObraModel net = ObraPather.network(terrain, List.of(plaza),
                Map.of(highHouse, ObraPather.Style.STONE), 80, true, unreached);
        assertTrue("High-elevation cliff house must connect via supported mountain ramp: " + unreached,
                unreached.isEmpty());

        Map<Pos, String> blocks = net.blocks();
        boolean hasStairs = blocks.values().stream().anyMatch(ObraPather::step);
        assertTrue("Sustained climb to +12 cliff plateau should include aligned straight stairs", hasStairs);
        assertTrue("All stairs on mountain ramp must be straight",
                blocks.values().stream().filter(ObraPather::step)
                        .allMatch(s -> "straight".equals(ObraGrid.properties(s).get("shape"))));

        // Verify adjacent walkable tiles never jump by >= 2 blocks vertically.
        java.util.Set<String> railMats = java.util.Set.of("oak_fence", "stone_brick_wall", "sandstone_wall");
        java.util.Set<String> roadMats = java.util.Set.of(
                "dirt_path", "coarse_dirt", "gravel", "andesite", "tuff", "stone_bricks",
                "sandstone", "cut_sandstone", "sand", "oak_planks", "spruce_planks", "smooth_sandstone");
        java.util.Set<Point> railCols = new java.util.HashSet<>();
        blocks.forEach((p, st) -> {
            if (railMats.contains(ObraGrid.name(st))) {
                railCols.add(new Point(p.x(), p.z()));
            }
        });
        java.util.Map<Point, Integer> top = new java.util.HashMap<>();
        blocks.forEach((p, st) -> {
            String n = ObraGrid.name(st);
            Point col = new Point(p.x(), p.z());
            if (!ObraGrid.AIR.equals(st) && roadMats.contains(n) && !railCols.contains(col)) {
                top.merge(col, p.y(), Math::max);
            }
        });
        top.forEach((pt, y) -> {
            for (int[] d : new int[][]{{1, 0}, {0, 1}}) {
                Integer ny = top.get(new Point(pt.x() + d[0], pt.z() + d[1]));
                if (ny != null) {
                    assertTrue("Adjacent road jump >= 2 at " + pt + " (" + y + " -> " + ny + ")",
                            Math.abs(y - ny) <= 1);
                }
            }
        });
    }

    @Test
    public void asymmetricRavineUsesRampInsteadOfFlatDeckAgainstCliff() {
        // leftBank=70, ravine=64 (width 5), rightBank=66 (|leftBank - rightBank| = 4 > 1):
        // heights() must NOT flatten the whole span at min(70, 66)=66 with a sheer drop from 70 -> 66.
        ObraTerrain terrain = flat(15, 70);
        for (int x = -2; x <= 2; x++) {
            for (int z = -15; z <= 15; z++) {
                terrain.set(x, z, 64, 64, false);
            }
        }
        for (int x = 3; x <= 15; x++) {
            for (int z = -15; z <= 15; z++) {
                terrain.set(x, z, 66, 66, false);
            }
        }
        List<Point> path = new ArrayList<>();
        for (int x = -6; x <= 6; x++) {
            path.add(new Point(x, 0));
        }
        Map<Pos, String> blocks = ObraPather.pave(path, terrain, ObraPather.Style.VILLAGE, 1).blocks();
        int prevY = -1;
        for (int x = -6; x <= 6; x++) {
            int topY = Integer.MIN_VALUE;
            for (Map.Entry<Pos, String> e : blocks.entrySet()) {
                Pos p = e.getKey();
                if (p.x() == x && p.z() == 0 && !ObraGrid.AIR.equals(e.getValue())) {
                    topY = Math.max(topY, p.y());
                }
            }
            if (prevY >= 0) {
                assertTrue("Asymmetric crossing jumped by >= 2 at x=" + x + " (" + prevY + " -> " + topY + ")",
                        Math.abs(topY - prevY) <= 1);
            }
            prevY = topY;
        }
    }

    @Test
    public void bridgePillarsSkipColumnsAdjacentToTakenFarm() {
        ObraTerrain terrain = flat(12, 70);
        for (int x = -2; x <= 2; x++) {
            for (int z = -12; z <= 12; z++) {
                terrain.set(x, z, 64, 64, false);
            }
        }
        // Farm/building footprint right beside the south rail edge at (0, 3).
        terrain.set(0, 3, 64, 64, true);

        List<Point> path = new ArrayList<>();
        for (int x = -6; x <= 6; x++) {
            path.add(new Point(x, 0));
        }
        Map<Pos, String> blocks = ObraPather.pave(path, terrain, ObraPather.Style.VILLAGE, 1).blocks();
        for (int y = 65; y < 70; y++) {
            assertFalse("Must not drop oak_fence pillar adjacent to taken tile at (0," + y + ",2)",
                    "oak_fence".equals(blocks.get(new Pos(0, y, 2))));
        }
    }

    @Test
    public void steepClimbDetectsContinuousAscentAndIgnoresSmallBump() {
        ObraPather.Route bump = new ObraPather.Route(
                List.of(new Point(0, 0), new Point(1, 0), new Point(2, 0)),
                new int[]{64, 65, 64}, new boolean[3]);
        assertFalse(ObraPather.steepClimb(bump));

        ObraPather.Route climb = new ObraPather.Route(
                List.of(new Point(0, 0), new Point(1, 0), new Point(2, 0), new Point(3, 0)),
                new int[]{64, 65, 66, 67}, new boolean[4]);
        assertTrue(ObraPather.steepClimb(climb));
    }

    @Test
    public void deepRavineDeckHasStructuralBeamAndWaterBridgeGetsCurbPillars() {
        // 8-block-deep ravine (> 6): structural beam must still sit directly at y - 1 under the deck.
        ObraTerrain deep = flat(14, 72);
        for (int x = -2; x <= 2; x++) {
            for (int z = -14; z <= 14; z++) {
                deep.set(x, z, 64, 64, false);
            }
        }
        List<Point> deepPath = new ArrayList<>();
        for (int x = -6; x <= 6; x++) {
            deepPath.add(new Point(x, 0));
        }
        Map<Pos, String> deepBlocks = ObraPather.pave(deepPath, deep, ObraPather.Style.STONE, 1).blocks();
        assertEquals("stone_bricks", deepBlocks.get(new Pos(0, 72, 0)));
        assertEquals("Deep ravine deck must still place structural beam at y-1",
                "stone_bricks", deepBlocks.get(new Pos(0, 71, 0)));

        // Water channel with floor=60, surface=64: curb pillar with (x+z) % 4 == 0 drops down to floor+1..by-1.
        ObraTerrain river = flat(12, 64);
        for (int x = -3; x <= 3; x++) {
            for (int z = -12; z <= 12; z++) {
                river.set(x, z, 60, 64, false);
            }
        }
        List<Point> riverPath = new ArrayList<>();
        for (int x = -6; x <= 6; x++) {
            riverPath.add(new Point(x, 0));
        }
        Map<Pos, String> riverBlocks = ObraPather.pave(riverPath, river, ObraPather.Style.STONE, 1).blocks();
        boolean hasWaterPillar = riverBlocks.entrySet().stream()
                .anyMatch(e -> e.getKey().x() >= -3 && e.getKey().x() <= 3
                        && e.getKey().y() >= 61 && e.getKey().y() < 64
                        && "stone_brick_wall[waterlogged=true]".equals(e.getValue()));
        assertTrue("Water bridge must drop support pillars down to riverbed when depth <= TALLEST_POST", hasWaterPillar);
    }

    @Test
    public void stoneAndDesertEmbankmentsUseStyleFillWithoutDirt() {
        ObraTerrain hill = flat(12, 64);
        for (int x = -12; x <= -2; x++) {
            for (int z = -12; z <= 12; z++) {
                hill.set(x, z, 67, 67, false);
            }
        }
        List<Point> path = new ArrayList<>();
        for (int x = -5; x <= 5; x++) {
            path.add(new Point(x, 0));
        }
        Map<Pos, String> stone = ObraPather.pave(path, hill, ObraPather.Style.STONE, 1).blocks();
        assertFalse("STONE embankment must not use dirt fill", stone.containsValue("dirt"));
        Map<Pos, String> desert = ObraPather.pave(path, hill, ObraPather.Style.DESERT, 1).blocks();
        assertFalse("DESERT embankment must not use dirt fill", desert.containsValue("dirt"));
        assertFalse("DESERT embankment must not use dirt_path", desert.containsValue("dirt_path"));
    }
}
