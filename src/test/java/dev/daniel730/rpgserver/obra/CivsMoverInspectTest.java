package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsJobs.Next;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPlanner.Piece;
import dev.daniel730.rpgserver.obra.ObraPlanner.Step;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.bukkit.Material;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CivsMoverInspectTest {

    private static ObraTerrain flat(int half, int groundY) {
        ObraTerrain t = new ObraTerrain(-half, -half, half * 2 + 1);
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                t.set(x, z, groundY, groundY, false);
            }
        }
        return t;
    }

    private static ObraSiteJudge.BlockLookup lookup(Map<Pos, Material> blocks, Set<Pos> protectedPos) {
        return new ObraSiteJudge.BlockLookup() {
            @Override
            public Material at(int x, int y, int z) {
                return blocks.getOrDefault(new Pos(x, y, z), Material.AIR);
            }

            @Override
            public boolean protectedAt(int x, int y, int z) {
                return protectedPos.contains(new Pos(x, y, z));
            }
        };
    }

    @Test
    public void inspectDestinationApprovesBuriedDeadBlocksIntoScrap() {
        ObraTerrain terrain = flat(20, 64);
        Pos buriedDead = new Pos(2, 62, 2);
        Rect rect = new Rect(0, 0, 4, 4);
        ObraSiteJudge.Report report = CivsMover.inspectDestination(
                Set.of(buriedDead), rect, 60, 72, terrain, Set.of(),
                lookup(Map.of(buriedDead, Material.COBBLESTONE), Set.of()));
        assertTrue("buried non-valuable dead block must be allowed as scrap", report.canBuild());
        assertEquals(ObraSiteJudge.Verdict.CLEAR_SCRAP, report.verdict());
        assertTrue("buried dead block must be added to scrap", report.scrap().contains(buriedDead));
    }

    @Test
    public void inspectDestinationRejectsProtectedAndValuableBlocksEvenBuried() {
        ObraTerrain terrain = flat(20, 64);
        Pos buriedProtected = new Pos(2, 62, 2);
        Rect rect = new Rect(0, 0, 4, 4);
        ObraSiteJudge.Report protectedReport = CivsMover.inspectDestination(
                Set.of(buriedProtected), rect, 60, 72, terrain, Set.of(),
                lookup(Map.of(buriedProtected, Material.COBBLESTONE), Set.of(buriedProtected)));
        assertFalse(protectedReport.canBuild());
        assertEquals(ObraSiteJudge.Verdict.PROTECTED, protectedReport.verdict());

        Pos buriedChest = new Pos(3, 62, 3);
        ObraSiteJudge.Report valuableReport = CivsMover.inspectDestination(
                Set.of(buriedChest), rect, 60, 72, terrain, Set.of(),
                lookup(Map.of(buriedChest, Material.CHEST), Set.of()));
        assertFalse(valuableReport.canBuild());
        assertEquals(ObraSiteJudge.Verdict.KEEP_VALUABLE, valuableReport.verdict());

        // Also catches protected block outside footprint rect in an addition/overhang position
        Pos overhang = new Pos(7, 65, 2);
        ObraSiteJudge.Report overhangReport = CivsMover.inspectDestination(
                Set.of(overhang), rect, 60, 72, terrain, Set.of(),
                lookup(Map.of(overhang, Material.OAK_PLANKS), Set.of(overhang)));
        assertFalse(overhangReport.canBuild());
        assertEquals(ObraSiteJudge.Verdict.PROTECTED, overhangReport.verdict());
    }

    @Test
    public void dropFollowingStepsRemovesOnlyTargetJob() {
        List<Next> todo = new ArrayList<>(List.of(
                new Next("jobA", 10, 64, 10, 0),
                new Next("jobB", 20, 64, 20, 1),
                new Next("jobA", 30, 64, 30, 2)
        ));
        CivsTown.dropFollowingSteps(todo, "jobA");
        assertEquals(1, todo.size());
        assertEquals("jobB", todo.getFirst().job());
    }

    @Test
    public void orderStepsNeverParksOnCliffOrSpawnPoint() {
        ObraTerrain terrain = new ObraTerrain(-30, -30, 61);
        for (int x = -30; x <= 30; x++) {
            for (int z = -30; z <= 30; z++) {
                // Only spawn area (-4..4, -4..4) and a flat shelf at x in [-26..-14] are gentle;
                // everywhere else has steep alternating ridges so parking must avoid them.
                int y = (x >= -26 && x <= -14 && z >= -10 && z <= 10) || (Math.abs(x) <= 4 && Math.abs(z) <= 4)
                        ? 64
                        : 64 + ((x + z) & 1) * 12;
                terrain.set(x, z, y, y, false);
            }
        }
        // Put a and b side-by-side swapping positions to force a park step
        Piece a = new Piece("a", 3, "casas", new Spot(-20, 65, -2, 0));
        Piece b = new Piece("b", 3, "casas", new Spot(-20, 65, 5, 0));
        List<Step> steps = ObraPlanner.orderSteps(List.of(a, b),
                Map.of(a, b.at(), b, a.at()), List.of(), Set.of(), terrain, 0, 0, 26);
        Rect spawn = new Rect(-4, -4, 4, 4);
        for (Step s : steps) {
            Rect r = s.piece().rect(s.to());
            assertFalse("step must never park on town spawn: " + s, ObraPlanner.touch(r, spawn));
            ObraTerrain.Fit fit = terrain.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
            assertTrue("step must not park on steep cliff (spread=" + fit.spread() + "): " + s,
                    fit.spread() <= 4);
        }
    }
}
