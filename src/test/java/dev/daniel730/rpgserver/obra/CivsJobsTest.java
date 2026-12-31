package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsJobs.Batch;
import dev.daniel730.rpgserver.obra.CivsJobs.Job;
import dev.daniel730.rpgserver.obra.CivsJobs.Move;
import dev.daniel730.rpgserver.obra.CivsJobs.Next;
import dev.daniel730.rpgserver.obra.CivsJobs.Place;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Buildings that change place, and what the server has to remember about it. */
public class CivsJobsTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private static final Place OLD = new Place("casa", 10, 64, -20, 1, "11,64,-20,90.0");
    private static final Place NEW = new Place("casa~2", 50, 70, 5, 2, null);

    @Test
    public void knowsWhichBuildingsATownWasDrawnWith() throws IOException {
        File file = new File(folder.getRoot(), "desenhada.yml");
        CivsJobs jobs = new CivsJobs(file);
        assertEquals(Long.MIN_VALUE, jobs.drawn("Vila"));
        jobs.drawn.put("Vila", 500L);
        Batch batch = new Batch("b1", "Vila", UUID.randomUUID(), 1000);
        batch.whole = true;
        batch.stage = Batch.MOVING;
        jobs.batches.put(batch.id, batch);
        assertEquals(500, jobs.drawn("Vila")); // it is not done yet
        batch.stage = null;
        jobs.save();
        CivsJobs again = new CivsJobs(file);
        assertEquals(1000, again.drawn("Vila"));
        again.batches.clear();
        assertEquals(500, again.drawn("Vila"));
        assertTrue(CivsJobs.before("c" + Long.toString(900, 36), 1000));
        assertTrue(CivsJobs.before("m" + Long.toString(900, 36) + "x10z-4", 1000));
        assertTrue(!CivsJobs.before("c" + Long.toString(1100, 36), 1000));
        assertTrue(!CivsJobs.before("casa*", 1000));
    }

    @Test
    public void remembersMovesAndPlans() throws IOException {
        File file = new File(folder.getRoot(), "construcoes-state.yml");
        CivsJobs jobs = new CivsJobs(file);
        UUID owner = UUID.randomUUID();
        Job job = new Job("casa", owner, "@casa");
        job.name = "Casa";
        job.hand = true;
        job.world = "world";
        job.place(NEW);
        jobs.jobs.put(job.id, job);
        Move move = new Move("lote", job.id, OLD, NEW);
        move.phase = Move.CLEANING;
        move.beds.put("1,2,3", "4,5,6");
        jobs.moves.add(move);
        Batch batch = new Batch("lote", "Vila", owner, 7);
        batch.stage = Batch.MOVING;
        batch.todo.add(new Next("casa", 3, -4, 1));
        batch.todo.add(new Next("casa", 3, 61, -4, 2));
        batch.lots.add("castelo");
        batch.oldRoads.add("path-vila-1");
        batch.plotsOnly = true;
        batch.inspections.addAll(List.of("vistoria-0", "vistoria-1"));
        batch.looked = 1;
        CivsJobs.Trip castle = new CivsJobs.Trip("castelo", new ObraShape.Spot(1, 64, 2, 3),
                new ObraShape.Spot(-5, 66, 7, 0), 7, null);
        castle.packed = true;
        CivsJobs.Trip wall = new CivsJobs.Trip("muralha", new ObraShape.Spot(0, 0, 0, 0), null, 4, "north:3:2");
        wall.oldPosts.add("guarda 1,2,3,90");
        batch.trips.addAll(List.of(wall, castle));
        jobs.batches.put(batch.id, batch);
        jobs.save();

        CivsJobs again = new CivsJobs(file);
        assertEquals(NEW, again.jobs.get("casa").place());
        Move read = again.moves.get(0);
        assertEquals(OLD, read.from);
        assertEquals(NEW, read.to);
        assertEquals(Move.CLEANING, read.phase);
        assertEquals(move.beds, read.beds);
        Batch plan = again.batches.get("lote");
        assertEquals(Batch.MOVING, plan.stage);
        assertEquals(batch.todo, plan.todo);
        assertEquals(List.of("castelo"), plan.lots);
        assertEquals(List.of("path-vila-1"), plan.oldRoads);
        assertTrue(plan.plotsOnly);
        assertEquals(batch.inspections, plan.inspections);
        assertEquals(1, plan.looked);
        assertNull(plan.trips.get(0).to);
        assertEquals("north:3:2", plan.trips.get(0).gates);
        assertEquals(wall.oldPosts, plan.trips.get(0).oldPosts);
        assertEquals(castle.from, plan.trips.get(1).from);
        assertEquals(castle.to, plan.trips.get(1).to);
        assertEquals(7, plan.trips.get(1).done);
        assertTrue(plan.trips.get(1).packed);
    }

    @Test
    public void buildingsFromBeforeKeepTheirFiles() throws IOException {
        File file = new File(folder.getRoot(), "construcoes-state.yml");
        CivsJobs jobs = new CivsJobs(file);
        jobs.jobs.put("antiga", new Job("antiga", UUID.randomUUID(), "mill"));
        jobs.save();
        CivsJobs again = new CivsJobs(file);
        assertEquals("antiga", again.jobs.get("antiga").site);
        assertNull(again.jobs.get("antiga").post);
    }

    @Test
    public void turningThereAndBackEndsWhereItStarted() {
        ObraTurn there = ObraTurn.of(OLD, NEW);
        ObraTurn back = ObraTurn.of(NEW, OLD);
        Pos p = new Pos(13, 66, -25);
        assertEquals(p, back.map(there.map(p)));
        assertEquals(BlockFace.EAST, there.map(BlockFace.NORTH));
        Location at = new Location(null, 13.25, 66, -24.75, 30, 10);
        Location home = back.map(there.map(at));
        assertEquals(at.getX(), home.getX(), 1e-9);
        assertEquals(at.getZ(), home.getZ(), 1e-9);
        Pos under = there.map(new Pos(13, 66, -25));
        assertEquals(under, new Pos(there.map(at).getBlockX(), 72, there.map(at).getBlockZ()));
    }
}
