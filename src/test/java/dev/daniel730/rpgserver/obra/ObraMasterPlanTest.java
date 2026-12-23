package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraMasterPlan.DistrictKind;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.DistrictReport;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.Terrace;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraPlanner.Lot;
import dev.daniel730.rpgserver.obra.ObraPlanner.Piece;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ObraMasterPlanTest {

    @Test
    public void groupsFarmsAndHousingIntoCorrectDistricts() {
        assertEquals("campo", CivsTown.group("wheat_farm"));
        assertEquals("campo", CivsTown.group("sheep_farm"));
        assertEquals("campo", CivsTown.group("mill"));
        assertEquals("campo", CivsTown.group("greenhouse"));
        assertEquals("campo", CivsTown.group("apiary"));
        assertEquals("campo", CivsTown.group("@horta"));

        assertEquals("casas", CivsTown.group("shelter"));
        assertEquals("casas", CivsTown.group("shack"));
        assertEquals("casas", CivsTown.group("npc_hovel"));
        assertEquals("casas", CivsTown.group("@casa"));

        assertEquals("comercio", CivsTown.group("jade_shop"));
        assertEquals("comercio", CivsTown.group("warehouse"));
        assertEquals("luzes", CivsTown.group("@poste"));
        assertEquals("oficinas", CivsTown.group("arrow_factory"));
    }

    @Test(timeout = 5000)
    public void buildsSixPhaseTerracedMasterPlanWithClusteredFarmsAndScalableSpace() {
        // 81x81 mountainous terrain: central plaza at y=64, ridge rising to y=86, ravine down to y=56.
        int radius = 40;
        ObraTerrain terrain = new ObraTerrain(-radius, -radius, radius * 2 + 1);
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                int y = 64;
                if (z < -18) {
                    y = Math.min(86, 64 + (-18 - z));
                } else if (x > 26 && z > 10) {
                    y = Math.max(56, 64 - (x - 26));
                }
                terrain.set(x, z, y, y, false);
            }
        }
        int originalRidgeY = terrain.surface(0, -35);

        List<Piece> pieces = new ArrayList<>(List.of(
                // 6 agricultural buildings scattered originally across the map
                new Piece("farm1", 3, "campo", new Spot(-30, 65, -20, 0)),
                new Piece("farm2", 3, "campo", new Spot(25, 65, -15, 0)),
                new Piece("farm3", 3, "campo", new Spot(-25, 65, 25, 0)),
                new Piece("farm4", 3, "campo", new Spot(10, 65, 30, 0)),
                new Piece("farm5", 3, "campo", new Spot(30, 65, 5, 0)),
                new Piece("mill1", 3, "campo", new Spot(-15, 65, -5, 0)),
                // 4 workshops
                new Piece("work1", 3, "oficinas", new Spot(-10, 65, 10, 0)),
                new Piece("work2", 3, "oficinas", new Spot(12, 65, -10, 0)),
                new Piece("work3", 3, "oficinas", new Spot(-20, 65, 5, 0)),
                new Piece("work4", 3, "oficinas", new Spot(18, 65, 20, 0)),
                // 3 commerce
                new Piece("shop1", 3, "comercio", new Spot(0, 65, 12, 0)),
                new Piece("shop2", 3, "comercio", new Spot(8, 65, 8, 0)),
                new Piece("shop3", 3, "comercio", new Spot(-8, 65, -8, 0)),
                // 4 residential (including shelter)
                new Piece("house1", 3, "casas", new Spot(20, 65, -25, 0)),
                new Piece("house2", 3, "casas", new Spot(-18, 65, -22, 0)),
                new Piece("house3", 3, "casas", new Spot(5, 65, 22, 0)),
                new Piece("shelter1", 3, "casas", new Spot(-5, 65, 28, 0))
        ));
        List<Lot> bigLots = List.of(new Lot("castelo", 15, 15, 0));
        List<ObraAvenues.Gate> gates = List.of(
                new ObraAvenues.Gate(new Point(0, radius - 1), 0, -1),
                new ObraAvenues.Gate(new Point(radius - 1, 0), -1, 0)
        );

        ObraMasterPlan.Result result = ObraMasterPlan.build(terrain, 0, 0, radius, pieces, bigLots, gates,
                Set.of(), Set.of(), Set.of());

        // 7) Original clean terrain must never be mutated.
        assertEquals("cleanTerrain must remain unmodified", originalRidgeY, terrain.surface(0, -35));

        // 1) Big work lot placed with its own terrace.
        Spot castleSpot = result.plan().lots().get("castelo");
        assertNotNull("Castle lot should be placed", castleSpot);
        assertTrue(result.terraces().stream().anyMatch(t -> t.kind() == DistrictKind.OBRAS_MAIORES));

        // Build final destination map for all pieces.
        Map<String, Spot> finalSpots = new LinkedHashMap<>();
        pieces.forEach(p -> finalSpots.put(p.id(), p.at()));
        result.plan().steps().forEach(s -> finalSpots.put(s.piece().id(), s.to()));

        // 2) All 6 agricultural buildings are assigned inside the AGRICOLA terrace.
        DistrictReport agri = result.districts().stream()
                .filter(d -> d.kind() == DistrictKind.AGRICOLA).findFirst().orElse(null);
        assertNotNull("AGRICOLA district report should exist", agri);
        Terrace agriTerrace = agri.terrace();
        for (String farmId : List.of("farm1", "farm2", "farm3", "farm4", "farm5", "mill1")) {
            Spot sp = finalSpots.get(farmId);
            assertNotNull("Expected final spot for " + farmId, sp);
            assertTrue(farmId + " at " + sp + " must lie inside AGRICOLA terrace " + agriTerrace.area(),
                    sp.x() >= agriTerrace.area().minX() && sp.x() <= agriTerrace.area().maxX()
                            && sp.z() >= agriTerrace.area().minZ() && sp.z() <= agriTerrace.area().maxZ());
        }

        // 3) Every district reports valid usable space and capacity; AGRICOLA reserves scalable free slots.
        for (DistrictReport d : result.districts()) {
            assertTrue(d.capacity() >= d.buildings());
            assertTrue(d.freeSlots() >= 0);
            assertTrue(d.usableArea() > 0);
        }
        assertTrue("AGRICOLA should reserve scalable free slots for future farms", agri.freeSlots() >= 1);

        // 4) Roads non-empty.
        assertFalse("Expected non-empty road network connecting terraces", result.roads().isEmpty());

        // 5) Terraforming model non-empty and uses strictly natural ground blocks (no cobblestone blocking builds).
        assertFalse("Expected non-empty terraforming model", result.terraformingModel().blocks().isEmpty());
        result.terraformingModel().blocks().forEach((pos, block) -> {
            assertFalse("Terrace terraform must never place cobblestone at " + pos + ": " + block,
                    block.contains("cobblestone"));
            assertTrue("Terrace terraform block must be natural ground/air at " + pos + ": " + block,
                    block.equals(ObraGrid.AIR) || block.equals("grass_block") || block.equals("dirt")
                            || block.equals("stone") || block.equals("andesite") || block.equals("tuff"));
        });
        for (Terrace t : result.terraces()) {
            Rect a = t.area();
            for (int x = a.minX(); x <= a.maxX(); x++) {
                for (int z = a.minZ(); z <= a.maxZ(); z++) {
                    String top = result.terraformingModel().blocks().get(new ObraGrid.Pos(x, t.targetY(), z));
                    if (top != null) {
                        assertEquals("Terrace buildable floor (d==0) must be grass_block at " + x + "," + z,
                                "grass_block", top);
                    }
                }
            }
        }

        // 6) No two final building footprints overlap each other or the castle lot.
        Rect castleRect = bigLots.getFirst().rect(castleSpot);
        for (int i = 0; i < pieces.size(); i++) {
            Piece a = pieces.get(i);
            Rect ra = a.rect(finalSpots.get(a.id()));
            assertFalse(a.id() + " overlaps castle lot", ObraPlanner.touch(ra, castleRect));
            for (int j = i + 1; j < pieces.size(); j++) {
                Piece b = pieces.get(j);
                Rect rb = b.rect(finalSpots.get(b.id()));
                assertFalse(a.id() + " overlaps " + b.id() + " (" + ra + " vs " + rb + ")",
                        ObraPlanner.touch(ra, rb));
            }
        }
    }

    @Test
    public void shelterDrawsAsRealMultiLayerHouseNotFlatPlatform() {
        CivsSpec spec = new CivsSpec("shelter", "chest", 5, 5, List.of());
        assertTrue("shelter must be recognized as a real house blueprint", CivsArchitect.isHouse(spec));
        CivsLook look = new CivsLook("mangue", "Mangue", "mangrove_planks", Map.of(
                "wall", "mud_bricks", "wall2", "packed_mud", "frame", "mangrove_log",
                "base", "cobblestone", "roof", "mangrove_stairs", "floor", "mangrove_planks",
                "wood", "mangrove", "color", "gray", "leaf", "mangrove_leaves", "post", "mangrove_fence"));
        CivsArchitect.Design design = CivsArchitect.draw(spec, CivsStyle.CAPSULA, look, 101L);
        long distinctYs = design.model().blocks().entrySet().stream()
                .filter(e -> !ObraGrid.AIR.equals(e.getValue()))
                .map(e -> e.getKey().y())
                .distinct()
                .count();
        assertTrue("shelter must build multi-layer walls and roof (>= 5 Y levels), got " + distinctYs,
                distinctYs >= 5);
    }

    @Test(timeout = 8000)
    public void crowdedMountainTownProducesNonEmptyActionablePlan() {
        int radius = 50;
        ObraTerrain terrain = new ObraTerrain(-radius, -radius, radius * 2 + 1);
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                int y = 64;
                if (x < -8) {
                    y = Math.min(110, 64 + (-8 - x));
                } else if (z < -18) {
                    y = Math.max(55, 64 - (-18 - z) / 2);
                }
                boolean wall = Math.abs(Math.hypot(x, z) - 46) <= 1.2;
                boolean townHall = Math.abs(x) <= 5 && Math.abs(z) <= 5;
                terrain.set(x, z, y, y, wall || townHall);
            }
        }
        List<Piece> pieces = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            pieces.add(new Piece("farm" + i, 3, "campo", new Spot(-20 + i * 5, 65, 25, 0)));
            pieces.add(new Piece("work" + i, 3, "oficinas", new Spot(-20 + i * 5, 65, -15, 0)));
            pieces.add(new Piece("house" + i, 3, "casas", new Spot(-20 + i * 5, 65, 10, 0)));
        }
        for (int i = 0; i < 8; i++) {
            pieces.add(new Piece("shop" + i, 3, "comercio", new Spot(15 + (i % 4) * 5, 65, -5 + (i / 4) * 8, 0)));
        }
        ObraMasterPlan.Result result = ObraMasterPlan.build(terrain, 0, 0, radius, pieces, List.of(), List.of(),
                Set.of(), Set.of(), Set.of());
        assertFalse("Crowded mountain town must produce districts", result.districts().isEmpty());
        assertTrue("Crowded mountain town must produce >= 15 actionable move steps (got "
                + result.plan().steps().size() + ")", result.plan().steps().size() >= 15);
    }

    @Test
    public void batchPersistsTerraceSiteAndPhasedStagesAcrossReload() throws IOException {
        File file = Files.createTempFile("civs-jobs-terrace-", ".yml").toFile();
        file.deleteOnExit();
        UUID owner = UUID.randomUUID();
        CivsJobs jobs = new CivsJobs(file);
        CivsJobs.Batch batch = new CivsJobs.Batch("b1", "Kingdomshow", owner, 123456L);
        batch.stage = CivsJobs.Batch.TERRAFORMING;
        batch.terraceSite = "terrace-kingdomshow-b1";
        jobs.batches.put(batch.id, batch);
        jobs.save();

        CivsJobs reloaded = new CivsJobs(file);
        CivsJobs.Batch rb = reloaded.batches.get("b1");
        assertNotNull(rb);
        assertEquals(CivsJobs.Batch.TERRAFORMING, rb.stage);
        assertEquals("terrace-kingdomshow-b1", rb.terraceSite);
        assertFalse(rb.undoing());

        rb.stage = CivsJobs.Batch.UNTERRAFORMING;
        reloaded.save();

        CivsJobs reloaded2 = new CivsJobs(file);
        CivsJobs.Batch rb2 = reloaded2.batches.get("b1");
        assertNotNull(rb2);
        assertEquals(CivsJobs.Batch.UNTERRAFORMING, rb2.stage);
        assertEquals("terrace-kingdomshow-b1", rb2.terraceSite);
        assertTrue(rb2.undoing());
    }

    @Test
    public void fitUsesLowerMedianAndTerraceStaysFlushWithFlatGround() {
        ObraTerrain even = new ObraTerrain(0, 0, 10);
        for (int x = 0; x < 10; x++) {
            for (int z = 0; z < 10; z++) {
                int y = x < 5 ? 66 : 67; // exact 50/50 split
                even.set(x, z, y, y, false);
            }
        }
        assertEquals("lower median must avoid +1 upward bias", 66, even.fit(0, 0, 9, 9).level());

        // Town ground at Y=67 with a small rise behind it must NOT create a Y=68 terrace
        int radius = 32;
        ObraTerrain terrain = new ObraTerrain(-radius, -radius, radius * 2 + 1);
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                int y = z < -14 ? 68 : 67;
                terrain.set(x, z, y, y, false);
            }
        }
        List<Piece> pieces = List.of(
                new Piece("farm1", 3, "campo", new Spot(-10, 68, 10, 0)),
                new Piece("farm2", 3, "campo", new Spot(10, 68, 10, 0))
        );
        ObraMasterPlan.Result res = ObraMasterPlan.build(terrain, 0, 0, radius, pieces, List.of(), List.of(),
                Set.of(), Set.of(), Set.of());
        assertFalse(res.terraces().isEmpty());
        for (Terrace t : res.terraces()) {
            assertEquals("terrace on flat Y=67 ground must stay at Y=67", 67, t.targetY());
        }
    }

    @Test
    public void masterPlanProtectsNpcPoisFromTerraceAndTerraforming() {
        int radius = 36;
        ObraTerrain terrain = new ObraTerrain(-radius, -radius, radius * 2 + 1);
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                int y = z < -10 ? Math.min(80, 67 + (-10 - z)) : 67;
                terrain.set(x, z, y, y, false);
            }
        }
        Point npc = new Point(6, -6);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                terrain.take(npc.x() + dx, npc.z() + dz, npc.x() + dx, npc.z() + dz);
            }
        }
        List<Piece> pieces = List.of(
                new Piece("shop1", 3, "comercio", new Spot(-12, 68, 8, 0)),
                new Piece("shop2", 3, "comercio", new Spot(12, 68, 12, 0)),
                new Piece("house1", 3, "casas", new Spot(-8, 68, -14, 0)),
                new Piece("house2", 3, "casas", new Spot(8, 68, -14, 0))
        );
        ObraMasterPlan.Result res = ObraMasterPlan.build(terrain, 0, 0, radius, pieces, List.of(), List.of(),
                Set.of(), Set.of(), Set.of(), List.of(npc));
        Rect npcBox = new Rect(npc.x() - 2, npc.z() - 2, npc.x() + 2, npc.z() + 2);
        for (Terrace t : res.terraces()) {
            assertFalse("terrace " + t.area() + " must not overlap NPC POI " + npcBox,
                    ObraPlanner.touch(t.area(), npcBox));
        }
        res.terraformingModel().blocks().keySet().forEach(p ->
                assertFalse("terraforming must not touch NPC POI column at " + p,
                        p.x() >= npcBox.minX() && p.x() <= npcBox.maxX()
                                && p.z() >= npcBox.minZ() && p.z() <= npcBox.maxZ()));
    }
}
