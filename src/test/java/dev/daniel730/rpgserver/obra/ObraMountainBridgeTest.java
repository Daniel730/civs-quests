package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
        assertTrue("Expected spruce_planks deck over ravine at y=70, got path=" + path + " blocks@0,0=" + at0,
                "spruce_planks".equals(blocks.get(new Pos(0, 70, 0))));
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
    public void buildsElevatedOverpassAboveRoofWhenNoGroundRouteExists() {
        ObraTerrain terrain = flat(16, 64);
        // Wall of buildings completely blocking access across x=0 with roof surface at y=68.
        for (int x = -1; x <= 1; x++) {
            for (int z = -16; z <= 16; z++) {
                terrain.set(x, z, 68, 68, true);
            }
        }

        // Ground-only pathfinder cannot cross.
        assertTrue(ObraPather.findPath(terrain, new Point(-6, 0), List.of(new Point(6, 0)), 30).isEmpty());

        // network() falls back to an elevated skybridge strictly above the blocking roof (y >= 70).
        List<Point> unreached = new ArrayList<>();
        ObraModel net = ObraPather.network(terrain, List.of(new Point(-6, 0)),
                Map.of(new Point(6, 0), ObraPather.Style.VILLAGE), 30, true, unreached);
        assertTrue("Overpass should connect door instead of leaving it unreached: " + unreached, unreached.isEmpty());

        Map<Pos, String> blocks = net.blocks();
        boolean hasElevatedDeck = blocks.entrySet().stream()
                .anyMatch(e -> e.getKey().x() == 0 && e.getKey().y() >= 70
                        && "oak_planks".equals(e.getValue()));
        assertTrue("Expected elevated oak_planks skybridge above roof (y>=70)", hasElevatedDeck);

        // Must never place or clear blocks on or inside the occupied building (y <= 69).
        boolean touchedBuilding = blocks.keySet().stream()
                .anyMatch(p -> p.x() >= -1 && p.x() <= 1 && p.y() <= 69);
        assertFalse("Overpass must never touch occupied building below y=70", touchedBuilding);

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
                "dirt_path", "coarse_dirt", "gravel", "andesite", "tuff", "sandstone", "sand",
                "oak_planks", "spruce_planks", "smooth_sandstone");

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
}
