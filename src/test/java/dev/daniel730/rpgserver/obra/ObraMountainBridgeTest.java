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
    }
}
