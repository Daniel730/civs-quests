package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.CivsJobs.Batch;
import dev.daniel730.rpgserver.obra.CivsJobs.Trip;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import dev.daniel730.rpgserver.obra.ObraState.Work;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.structure.Structure;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Takes great works and walls down stage by stage and raises them again: a castle somewhere else, a wall in the same
 * place but whole. What people kept or added inside waits in a file and goes back to the same corner of the work.
 * Every step can be done again, so a restart in the middle only repeats the last one.
 */
final class ObraRefit {

    private static final int OVERHEAD = 3; // blocks over the roof where somebody may have put a flag

    private final RpgServerPlugin plugin;
    private final CivsDesigner designer;
    private final ObraService obras;
    private final ObraBuilder builder;

    ObraRefit(RpgServerPlugin plugin, CivsDesigner designer, ObraService obras, ObraBuilder builder) {
        this.plugin = plugin;
        this.designer = designer;
        this.obras = obras;
        this.builder = builder;
    }

    /** Copy of the drawing it had before the batch, or of the one the batch made ({@code after}). */
    static String archive(Work work, String batch, boolean after) {
        return work.key() + "~" + batch + (after ? "~depois" : "");
    }

    private static String levelled(Work work, String batch) {
        return work.key() + "~" + batch + CivsMover.LEVELLED;
    }

    private File cargo(Work work, String batch) {
        return new File(plugin.getDataFolder(), "obras-carga/" + work.key() + "~" + batch + ".nbt");
    }

    private int pace() {
        return designer.config().getInt("move-blocks-per-tick", 150);
    }

    private Work work(Batch batch, Trip trip) {
        ObraDefinition obra = obras.obra(trip.work);
        return obra == null ? null : obras.work(batch.town, obra);
    }

    // ---- taking down --------------------------------------------------------

    /** Takes down everything the batch is going to raise again; {@code back} when it is being undone. */
    void take(Batch batch, boolean back, Runnable then) {
        each(batch, batch.trips, (trip, next) -> take(batch, trip, back, next), then);
    }

    private interface Step {
        void run(Trip trip, Runnable next) throws IOException;
    }

    private void each(Batch batch, List<Trip> trips, Step step, Runnable then) {
        if (trips.isEmpty()) {
            obras.save();
            obras.indexBuiltBlocks();
            obras.ensureNpcs();
            then.run();
            return;
        }
        Runnable next = () -> each(batch, trips.subList(1, trips.size()), step, then);
        try {
            step.run(trips.get(0), next);
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Obra " + trips.get(0).work + " de " + batch.town, e);
            next.run();
        }
    }

    private void take(Batch batch, Trip trip, boolean back, Runnable next) throws IOException {
        Work work = work(batch, trip);
        if (work == null || trip.done == 0) {
            if (work != null) {
                stand(work, trip, back);
                obras.save();
            }
            next.run();
            return;
        }
        ObraDefinition obra = obras.obra(trip.work);
        work.away = batch.id;
        obras.save();
        ObraModel now = builder.instance(work.key());
        if (now != null && work.done == trip.done && !trip.packed) {
            builder.saveInstance(archive(work, batch.id, back), now);
            if (trip.to != null) {
                World world = obras.world();
                Set<Pos> all = now.blocks().keySet();
                builder.hold(world, all, release -> {
                    try {
                        pack(batch, trip, work, now);
                    } catch (IOException | RuntimeException e) { // it stays, with everything in it
                        plugin.getLogger().log(java.util.logging.Level.WARNING, "Obra " + work.key() + " não saiu", e);
                        work.away = null;
                        obras.save();
                        release.run();
                        next.run();
                        return;
                    }
                    release.run();
                    down(work, obra, () -> gone(batch, trip, work, back, next));
                });
                return;
            }
        }
        down(work, obra, () -> gone(batch, trip, work, back, next));
    }

    /** Takes the last stage away until there is none left. */
    private void down(Work work, ObraDefinition obra, Runnable then) {
        if (work.done == 0) {
            then.run();
            return;
        }
        Runnable one = () -> {
            work.done--;
            obras.save();
            down(work, obra, then);
        };
        try {
            ObraModel model = obras.standing(work, obra);
            if (model == null || !builder.undo(work.key(), model, obras.looks(work, obra), work.done - 1, obras.world(),
                    pace(), obras.evacuationPoint(work.town), one)) {
                one.run(); // its copy was used right before a restart
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Obra " + work.key() + ": " + e.getMessage());
            one.run();
        }
    }

    /** Grass grows back where a work stood. */
    private void green(Work work) {
        try {
            ObraModel was = builder.instance(work.key());
            World world = obras.world();
            Set<Long> seen = new HashSet<>();
            if (was != null) {
                was.blocks().keySet().stream().filter(p -> seen.add(ObraTerraform.columnKey(p.x(), p.z()))).forEach(p -> {
                    Block top = world.getHighestBlockAt(p.x(), p.z());
                    if (top.getType() == Material.DIRT) {
                        top.setType(Material.GRASS_BLOCK, false);
                    }
                });
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Terreno de " + work.key() + ": " + e.getMessage());
        }
    }

    private void gone(Batch batch, Trip trip, Work work, boolean back, Runnable next) {
        if (!back && trip.to != null) {
            green(work);
        }
        builder.dropInstance(work.key());
        work.posts.clear();
        stand(work, trip, back);
        obras.save();
        obras.indexBuiltBlocks();
        if (back && trip.to != null) {
            unlevel(levelled(work, batch.id), next);
        } else {
            next.run();
        }
    }

    private static void stand(Work work, Trip trip, boolean back) {
        Spot at = back ? trip.from : trip.to;
        if (trip.to != null) {
            work.x = at.x();
            work.y = at.y();
            work.z = at.z();
            work.turns = at.turns();
        } else {
            work.gates = back ? trip.oldGates : trip.gates;
        }
    }

    private void unlevel(String site, Runnable then) {
        try {
            ObraModel ground = builder.instance(site);
            builder.forget(site);
            if (ground != null && builder.hasBackup(site) && builder.undo(site, ground, List.of(), 0, obras.world(),
                    pace(), null, then)) {
                return;
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Terreno de " + site + ": " + e.getMessage());
        }
        then.run();
    }

    // ---- raising ------------------------------------------------------------

    /** Raises everything again: the works first, so that the walls close around them. */
    void raise(Batch batch, boolean back, Runnable then) {
        each(batch, batch.trips.reversed(), (trip, next) -> raise(batch, trip, back, next), then);
    }

    private void raise(Batch batch, Trip trip, boolean back, Runnable next) throws IOException {
        Work work = work(batch, trip);
        if (work == null || work.away == null) {
            next.run();
            return;
        }
        ObraDefinition obra = obras.obra(trip.work);
        ObraModel old = builder.instance(archive(work, batch.id, false));
        ObraModel known = builder.instance(work.key()); // a restart interrupted it
        Consumer<ObraModel> then = model -> {
            ObraModel drawn = model == null ? old : model;
            try {
                if (drawn == null) {
                    throw new IOException("o desenho se perdeu");
                }
                builder.saveInstance(work.key(), drawn);
                obras.save();
                up(work, trip, drawn, () -> settled(batch, trip, work, back, next));
            } catch (IOException e) {
                plugin.getLogger().warning("Obra " + work.key() + ": " + e.getMessage());
                next.run();
            }
        };
        if (known != null) {
            then.accept(known);
        } else if (back) {
            work.posts.addAll(trip.oldPosts);
            then.accept(old);
        } else if (trip.to == null) {
            TownSnapshot town = obras.town(work.town);
            if (town == null) {
                then.accept(null);
            } else {
                obras.drawWall(work, obra, town, then);
            }
        } else {
            settle(batch, trip, work, obra, then);
        }
    }

    /** Levels the new place, keeping what was there, and draws the work on it. */
    private void settle(Batch batch, Trip trip, Work work, ObraDefinition obra, Consumer<ObraModel> then)
            throws IOException {
        ObraShape shape = ObraShape.of(builder.model(obra.model()));
        int reach = Math.max(shape.maxX() - shape.minX(), shape.maxZ() - shape.minZ()) / 2 + 3 + ObraTerraform.MARGIN;
        World world = obras.world();
        String site = levelled(work, batch.id);
        pickUp(batch, world, shape, trip.to);
        ObraTerrain.scan(plugin, world, work.x, work.z, reach, terrain -> {
            if (terrain == null) {
                then.accept(null);
                return;
            }
            try {
                ObraModel done = builder.instance(site); // half of it may be there since before a restart
                ObraModel ground;
                if (done == null) {
                    ObraTerraform.Plan plan = ObraTerraform.planInWorld(shape.rect(trip.to), trip.to.y() - 1, world,
                            terrain, ObraTerraform.MARGIN, shape.maxY() + 4, false, trip.to.turns(), builder::free);
                    plan.targetHeights().forEach((k, y) ->
                            terrain.setGround(ObraTerraform.columnX(k), ObraTerraform.columnZ(k), y));
                    ground = plan.isEmpty() ? null : plan.toModel();
                } else {
                    ground = done;
                }
                ObraModel model = shape.settled(trip.to, s -> s, terrain, obra.base());
                if (ground == null) {
                    then.accept(model);
                    return;
                }
                builder.saveInstance(site, ground);
                builder.build(site, ground, 0, world, pace(), obras.evacuationPoint(work.town), () ->
                        then.accept(model));
            } catch (IOException e) {
                plugin.getLogger().warning("Terreno de " + work.key() + ": " + e.getMessage());
                then.accept(null);
            }
        });
    }

    /** Crafting tables and torches left where the work goes return to whoever ordered it. */
    private void pickUp(Batch batch, World world, ObraShape shape, Spot to) {
        ObraShape.Rect r = shape.rect(to);
        List<ItemStack> found = new ArrayList<>();
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                for (int y = world.getHighestBlockYAt(x, z); y >= to.y() - ObraTerraform.MAX_SPREAD; y--) {
                    Block block = world.getBlockAt(x, y, z);
                    if (ObraItems.loose(block.getType())) {
                        found.add(new ItemStack(block.getType()));
                        block.setType(Material.AIR, false);
                    } else if (block.getType().isOccluding()) {
                        break;
                    }
                }
            }
        }
        if (!found.isEmpty()) {
            designer.give(batch.player, found);
        }
    }

    private void up(Work work, Trip trip, ObraModel model, Runnable then) {
        int stage = work.done;
        if (stage >= Math.min(trip.done, model.stages().size())) {
            then.run();
            return;
        }
        ObraModel painted = model.painted(s -> obras.paint(work.palette, s));
        builder.build(work.key(), painted, stage, obras.world(), pace(), obras.evacuationPoint(work.town), () -> {
            obras.index(painted, stage);
            work.done++;
            obras.save();
            up(work, trip, model, then);
        });
    }

    private void settled(Batch batch, Trip trip, Work work, boolean back, Runnable next) {
        Runnable end = () -> {
            work.away = null;
            obras.save();
            next.run();
        };
        if (!trip.packed) {
            end.run();
            return;
        }
        try {
            ObraModel was = builder.instance(archive(work, batch.id, back));
            ObraModel now = builder.instance(work.key());
            Set<Pos> all = new HashSet<>(now.blocks().keySet());
            builder.hold(obras.world(), all, release -> {
                try {
                    unpack(batch, trip, work, was, now, back);
                } catch (IOException | RuntimeException e) {
                    plugin.getLogger().log(java.util.logging.Level.SEVERE, "O que havia em " + work.key()
                            + " ficou em " + cargo(work, batch.id), e);
                }
                release.run();
                end.run();
            });
        } catch (IOException e) {
            plugin.getLogger().warning("Obra " + work.key() + ": " + e.getMessage());
            end.run();
        }
    }

    // ---- what people have in it ---------------------------------------------

    private record Box(Pos low, Pos high) {
        static Box of(ObraModel model) {
            int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                Integer.MIN_VALUE};
            model.blocks().forEach((p, s) -> {
                b[0] = Math.min(b[0], p.x());
                b[1] = Math.min(b[1], p.y());
                b[2] = Math.min(b[2], p.z());
                b[3] = Math.max(b[3], p.x());
                b[4] = Math.max(b[4], p.y());
                b[5] = Math.max(b[5], p.z());
            });
            return new Box(new Pos(b[0], b[1], b[2]), new Pos(b[3], b[4] + OVERHEAD, b[5]));
        }
    }

    private Map<Pos, String> drawing(ObraModel model, Work work, int done) {
        return new ObraModel(model.palette(), model.stages().subList(0, Math.min(done, model.stages().size())))
                .painted(s -> obras.paint(work.palette, s)).blocks();
    }

    /** Whether this block says something that the drawing does not: a player's block, or a chest with things in it. */
    static boolean theirs(String drawn, String now, boolean natural, boolean full) {
        if (full) {
            return true;
        }
        String was = drawn == null ? "air" : ObraGrid.name(drawn);
        boolean older = (was.contains("copper") || was.equals("lightning_rod")) && now.endsWith(was); // by itself
        return !now.equals("air") && !natural && !now.equals(was) && !older;
    }

    private static boolean full(BlockState state) {
        return state instanceof InventoryHolder holder && !holder.getInventory().isEmpty();
    }

    private static String kind(Material material) {
        return material.isAir() ? "air" : material.getKey().getKey();
    }

    /** Puts everything that is not in the drawing in a file and out of the work, in one go. */
    private void pack(Batch batch, Trip trip, Work work, ObraModel model) throws IOException {
        World world = obras.world();
        Box box = Box.of(model);
        Map<Pos, String> drawn = drawing(model, work, trip.done);
        Structure all = Bukkit.getStructureManager().createStructure();
        for (int x = box.low.x(); x <= box.high.x(); x++) {
            for (int z = box.low.z(); z <= box.high.z(); z++) {
                for (int y = box.low.y(); y <= box.high.y(); y++) {
                    if (world.getBlockState(x, y, z) instanceof InventoryHolder holder) {
                        List.copyOf(holder.getInventory().getViewers()).forEach(v -> v.closeInventory());
                    }
                }
            }
        }
        all.fill(at(world, box.low), new Location(world, box.high.x() + 1, box.high.y() + 1, box.high.z() + 1), true);
        File file = cargo(work, batch.id);
        if (!file.getParentFile().isDirectory() && !file.getParentFile().mkdirs()) {
            throw new IOException("pasta " + file.getParentFile());
        }
        Bukkit.getStructureManager().saveStructure(file, all);
        Map<Pos, BlockState> found = found(all, box, drawn);
        found.keySet().forEach(p -> {
            Block block = world.getBlockAt(p.x(), p.y(), p.z());
            if (block.getState(false) instanceof InventoryHolder holder) {
                holder.getInventory().clear(); // the file has everything
            }
            String was = drawn.get(p);
            block.setBlockData(was == null ? Material.AIR.createBlockData() : Bukkit.createBlockData(was), false);
        });
        for (Entity e : world.getNearbyEntities(org.bukkit.util.BoundingBox.of(at(world, box.low).toVector(),
                at(world, box.high).toVector().add(new org.bukkit.util.Vector(1, 1, 1))), this::carried)) {
            e.remove();
        }
        trip.packed = true;
        designer.save();
        world.save();
        plugin.getLogger().info("Obra " + work.key() + ": " + found.size() + " blocos e baús de jogadores vão junto.");
    }

    private boolean carried(Entity e) {
        return (e instanceof Hanging || e instanceof ArmorStand) && designer.stranger(e);
    }

    private static Location at(World world, Pos p) {
        return new Location(world, p.x(), p.y(), p.z());
    }

    /** Positions in the world, as they were when the file was made. */
    private Map<Pos, BlockState> found(Structure all, Box box, Map<Pos, String> drawn) {
        Map<Pos, BlockState> out = new HashMap<>();
        for (BlockState state : all.getPalettes().get(0).getBlocks()) {
            Pos p = new Pos(box.low.x() + state.getX(), box.low.y() + state.getY(), box.low.z() + state.getZ());
            if (theirs(drawn.get(p), kind(state.getType()), ObraItems.natural(state.getType()), full(state))) {
                out.put(p, state);
            }
        }
        return out;
    }

    /** Puts it all back in the same corner of the work; what has no room there goes to whoever ordered it. */
    private void unpack(Batch batch, Trip trip, Work work, ObraModel was, ObraModel now, boolean back)
            throws IOException {
        World world = obras.world();
        File file = cargo(work, batch.id);
        Structure all = Bukkit.getStructureManager().loadStructure(file);
        Spot from = back ? trip.to : trip.from;
        Spot to = back ? trip.from : trip.to;
        ObraTurn turn = new ObraTurn(new Pos(from.x(), from.y(), from.z()), new Pos(to.x(), to.y(), to.z()),
                Math.floorMod(to.turns() - from.turns(), 4));
        Box box = Box.of(was);
        Map<Pos, String> before = drawing(was, work, trip.done);
        Map<Pos, String> after = drawing(now, work, trip.done);
        Map<Location, Location> chests = new HashMap<>();
        List<ItemStack> homeless = new ArrayList<>();
        found(all, box, before).forEach((p, state) -> {
            Pos there = turn.map(p);
            Block block = world.getBlockAt(there.x(), there.y(), there.z());
            BlockData data = state.getBlockData().clone();
            data.rotate(turn.rotation());
            boolean same = block.getType() == state.getType();
            String old = before.get(p);
            String drawn = after.get(there);
            boolean instead = old != null && drawn != null && ObraGrid.name(old).equals(ObraGrid.name(drawn));
            if (!same && !instead && !builder.free(block)) {
                if (state instanceof InventoryHolder holder) {
                    Arrays.stream(holder.getInventory().getContents()).filter(Objects::nonNull).forEach(homeless::add);
                }
                if (old == null && state.getType().isItem()) {
                    homeless.add(new ItemStack(state.getType()));
                }
                return;
            }
            BlockState copy = state.copy(block.getLocation());
            copy.setBlockData(same ? block.getBlockData() : data);
            copy.update(true, false);
            if (state instanceof InventoryHolder) {
                chests.put(at(world, p), block.getLocation());
            }
        });
        all.getEntities().stream().filter(this::carried).forEach(e -> hang(world, e, box, turn));
        trip.packed = false;
        designer.save();
        world.save();
        if (!file.delete()) {
            plugin.getLogger().warning("Não foi possível apagar " + file);
        }
        if (!homeless.isEmpty()) {
            designer.give(batch.player, homeless);
        }
        plugin.getVillageStorageService().chestsMoved(chests);
        Bukkit.getPluginManager().callEvent(new BuildingMovedEvent(chests));
    }

    private void hang(World world, Entity e, Box box, ObraTurn turn) {
        Location at = e.getLocation();
        Location there = turn.map(new Location(world, at.getX() + box.low.x(), at.getY() + box.low.y(),
                at.getZ() + box.low.z(), at.getYaw(), at.getPitch()));
        if (e instanceof Hanging hanging) {
            hanging.setFacingDirection(turn.map(hanging.getFacing()), true);
        }
        e.copy(there);
    }

    /** The batch cannot be undone any more. */
    void drop(Batch batch) {
        for (Trip trip : batch.trips) {
            Work work = work(batch, trip);
            if (work != null) {
                builder.dropInstance(archive(work, batch.id, false));
                builder.dropInstance(archive(work, batch.id, true));
                builder.dropInstance(levelled(work, batch.id));
                builder.dropBackup(levelled(work, batch.id), 0);
            }
        }
    }
}
