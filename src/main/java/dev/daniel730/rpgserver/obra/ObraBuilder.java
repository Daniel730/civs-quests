package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.inventory.ItemStack;

/** Places the blocks of a stage a few per tick, keeping what was there so it can be undone. */
final class ObraBuilder {

    private final RpgServerPlugin plugin;
    private final Map<String, ObraModel> models = new LinkedHashMap<>();

    ObraBuilder(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    private World keptIn;
    private Set<Long> kept = Set.of();
    private Set<Long> steps; // of all roads, read when somebody asks

    void clearCache() {
        models.clear();
    }

    /** Model from plugins/RPGServer/obras/, falling back to the one inside the jar. */
    ObraModel model(String name) throws IOException {
        ObraModel cached = models.get(name);
        if (cached == null) {
            File file = new File(plugin.getDataFolder(), "obras/" + name + ".obra.gz");
            InputStream in = file.isFile() ? new FileInputStream(file)
                    : plugin.getResource("obras/" + name + ".obra.gz");
            if (in == null) {
                throw new IOException("modelo " + name + " não encontrado");
            }
            cached = ObraModel.read(in);
            models.put(name, cached);
        }
        return cached;
    }

    private File instanceFile(String work) {
        return new File(plugin.getDataFolder(), "obras-modelos/" + work + ".obra.gz");
    }

    /** Blocks of a placed building in world coordinates, or null when it was not settled yet. */
    ObraModel instance(String work) throws IOException {
        ObraModel cached = models.get("#" + work);
        if (cached == null && instanceFile(work).isFile()) {
            cached = ObraModel.read(new FileInputStream(instanceFile(work)));
            models.put("#" + work, cached);
        }
        return cached;
    }

    void saveInstance(String work, ObraModel model) throws IOException {
        File file = instanceFile(work);
        if (!file.getParentFile().isDirectory() && !file.getParentFile().mkdirs()) {
            throw new IOException("pasta " + file.getParentFile());
        }
        model.write(new FileOutputStream(file));
        models.put("#" + work, model);
        steps = work.startsWith(ObraService.ROAD) ? null : steps;
    }

    void dropInstance(String work) {
        steps = work.startsWith(ObraService.ROAD) ? null : steps;
        models.remove("#" + work);
        if (instanceFile(work).isFile() && !instanceFile(work).delete()) {
            plugin.getLogger().warning("Não foi possível apagar " + instanceFile(work));
        }
    }

    /** Block keys of the stairs and handrails in the roads that the master made; they give way like the rest of the road. */
    Set<Long> steps() {
        if (steps == null) {
            Set<Long> all = new HashSet<>();
            for (String road : saved(ObraService.ROAD)) {
                try {
                    ObraModel model = instance(road);
                    model.blocks().forEach((p, s) -> {
                        if (ObraPather.step(s) || ObraWays.made(s)) {
                            all.add(key(p.x(), p.y(), p.z()));
                        }
                    });
                    ObraPather.rails(model.blocks(), p -> all.add(key(p.x(), p.y(), p.z())));
                } catch (IOException e) {
                    plugin.getLogger().warning("Caminho " + road + ": " + e.getMessage());
                }
                forget(road);
            }
            steps = Set.copyOf(all);
        }
        return steps;
    }

    boolean step(Block block) {
        return ObraPather.flight(block.getType()) && steps().contains(block.getBlockKey());
    }

    /** Blocks that people put there and that no plan of a town may take, such as their stairs. */
    void keep(World world, Set<Long> blocks) {
        keptIn = world;
        kept = Set.copyOf(blocks);
    }

    boolean kept(Block block) {
        return kept.contains(block.getBlockKey()) && block.getWorld().equals(keptIn);
    }

    /** Lets go of the cached copy; the file stays. */
    void forget(String work) {
        models.remove("#" + work);
    }

    /** What stood where a stage was built, or null when there is no copy. */
    ObraModel before(String work, int stage) throws IOException {
        File file = backupFile(work, stage);
        return file.isFile() ? ObraModel.read(new FileInputStream(file)) : null;
    }

    /** Changes part of that memory, so that undoing the stage leaves {@code ground} there instead. */
    void remember(String work, int stage, ObraModel ground) throws IOException {
        Map<Pos, String> all = new LinkedHashMap<>();
        ObraModel before = before(work, stage);
        if (before != null) {
            all.putAll(before.blocks());
        }
        all.putAll(ground.blocks());
        ObraGrid.model(List.of(all)).write(new FileOutputStream(backupFile(work, stage)));
    }

    void dropBackup(String work, int stage) {
        File file = backupFile(work, stage);
        if (file.isFile() && !file.delete()) {
            plugin.getLogger().warning("Não foi possível apagar " + file);
        }
    }

    static long key(int x, int y, int z) {
        return Block.getBlockKey(x, y, z);
    }

    /** Block keys where the first {@code stages} of a building have air. */
    static Set<Long> rooms(ObraModel model, int stages) {
        Set<Long> out = new HashSet<>();
        for (int i = 0; i < Math.min(stages, model.stages().size()); i++) {
            for (ObraModel.Entry e : model.stages().get(i)) {
                if (model.palette().get(e.state()).equals("minecraft:air")) {
                    out.add(key(e.x(), e.y(), e.z()));
                } else {
                    out.remove(key(e.x(), e.y(), e.z()));
                }
            }
        }
        return out;
    }

    /** Whether the ground would come up inside of a building that stands there. */
    private boolean buries(Block block, BlockData data) {
        ObraService obras = plugin.getObraService();
        return obras != null && data.getMaterial().isSolid() && ObraItems.natural(data.getMaterial())
                && obras.room(block);
    }

    static List<BlockData> states(ObraModel model) {
        return model.palette().stream().map(Bukkit::createBlockData).toList();
    }

    private File backupFile(String obra, int stage) {
        return new File(plugin.getDataFolder(), "obras-backup/" + obra + "-" + stage + ".gz");
    }

    /** Builds one stage. {@code evacuation} is where whoever stands in the way is moved to. */
    void build(String obra, ObraModel model, int stage, World world, int perTick, Location evacuation,
               Runnable whenDone) {
        build(obra, model, stage, world, perTick, evacuation, false, whenDone);
    }

    /**
     * Places an automatic road using a custom replacement predicate and reports how many blocks actually changed.
     */
    void buildPath(String obra, ObraModel model, World world, int perTick, Location evacuation,
                   Predicate<Block> allowed, Consumer<Integer> whenDone) {
        List<ObraModel.Entry> entries = model.stages().get(0);
        if (entries.isEmpty()) {
            whenDone.accept(0);
            return;
        }
        withChunks(world, entries, release -> {
            File backup = backupFile(obra, 0);
            if (!backup.isFile()) {
                saveBackup(backup, world, entries);
            }
            placeCounting(world, entries, states(model), perTick, evacuation, allowed, Set.of(), changed -> {
                release.run();
                whenDone.accept(changed);
            });
        });
    }

    /**
     * Applies terraforming edits without writing a backup file so dismantling the building later leaves
     * the leveled ground intact and cannot dupe excavated blocks. Returns net excavated drops via {@code onDrops}.
     */
    void terraform(ObraModel model, World world, int perTick, Location evacuation, int filledDirt,
                   Consumer<List<ItemStack>> onDrops, Runnable whenDone) {
        List<ObraModel.Entry> entries = model.stages().get(0);
        if (entries.isEmpty()) {
            onDrops.accept(List.of());
            whenDone.run();
            return;
        }
        withChunks(world, entries, release -> {
            List<ItemStack> drops = ObraTerraform.collectExcavatedDrops(world, model.blocks(), filledDirt,
                    this::replaceable);
            placeCounting(world, entries, states(model), perTick, evacuation, this::replaceable, Set.of(), n -> {
                release.run();
                onDrops.accept(drops);
                whenDone.run();
            });
        });
    }

    /** {@code over}: the place was cleared for it, so whatever stands there gives way (except foreign TileState). */
    void build(String obra, ObraModel model, int stage, World world, int perTick, Location evacuation, boolean over,
               Runnable whenDone) {
        build(obra, model, stage, world, perTick, evacuation,
                block -> over ? !(block.getState() instanceof org.bukkit.block.TileState) : replaceable(block),
                whenDone);
    }

    void build(String obra, ObraModel model, int stage, World world, int perTick, Location evacuation,
               Predicate<Block> allowed, Runnable whenDone) {
        List<ObraModel.Entry> entries = model.stages().get(stage);
        Set<Long> ours = new HashSet<>();
        for (int i = 0; i < stage; i++) {
            model.stages().get(i).stream().filter(e -> !model.palette().get(e.state()).equals("minecraft:air"))
                    .forEach(e -> ours.add(key(e.x(), e.y(), e.z())));
        }
        withChunks(world, entries, release -> {
            File backup = backupFile(obra, stage);
            if (!backup.isFile()) { // present when a restart interrupted this same stage
                saveBackup(backup, world, entries);
            }
            ObraService obras = plugin.getObraService();
            Predicate<Block> safeAllowed = block -> {
                if (ours.contains(block.getBlockKey())) {
                    return true;
                }
                if (block.getState() instanceof org.bukkit.block.TileState) {
                    return false;
                }
                if (obras != null && obras.built(block) != null && !allowed.test(block)) {
                    return false;
                }
                return allowed.test(block);
            };
            placeCounting(world, entries, states(model), perTick, evacuation, safeAllowed,
                    obra.endsWith(CivsMover.LEVELLED) ? Set.of() : null, n -> {
                        release.run();
                        whenDone.run();
                    });
        });
    }

    /**
     * Gets a place ready for a building that comes from elsewhere: everything of {@code model} but the blocks in
     * {@code later}. What stands there now is kept for {@link #undo}, also at {@code beyond}.
     */
    void prepare(String site, ObraModel model, Set<Pos> later, Set<Pos> beyond, World world, int perTick,
                 Location evacuation, Runnable whenDone) {
        prepare(site, model, later, beyond, world, perTick, evacuation, this::replaceable, whenDone);
    }

    void prepare(String site, ObraModel model, Set<Pos> later, Set<Pos> beyond, World world, int perTick,
                 Location evacuation, Predicate<Block> allowed, Runnable whenDone) {
        List<ObraModel.Entry> all = new ArrayList<>(model.stages().get(0));
        beyond.forEach(p -> all.add(new ObraModel.Entry(p.x(), p.y(), p.z(), 0)));
        String air = "minecraft:air";
        List<ObraModel.Entry> now = model.stages().get(0).stream().filter(e -> model.palette().get(e.state())
                .equals(air) || !later.contains(new Pos(e.x(), e.y(), e.z()))).toList();
        withChunks(world, all, release -> {
            File backup = backupFile(site, 0);
            if (!backup.isFile()) {
                saveBackup(backup, world, all);
            }
            place(world, now, states(model), perTick, evacuation, allowed, () -> {
                release.run();
                whenDone.run();
            });
        });
    }

    boolean hasBackup(String site) {
        return hasBackup(site, 0);
    }

    boolean hasBackup(String site, int stage) {
        return backupFile(site, stage).isFile();
    }

    /** Works of this kind that can still be undone, oldest first; their names end with the time they were made. */
    List<String> saved(String prefix) {
        String[] files = new File(plugin.getDataFolder(), "obras-backup").list((dir, name) ->
                name.startsWith(prefix) && name.endsWith("-0.gz"));
        return files == null ? List.of() : Arrays.stream(files).map(n -> n.substring(0, n.length() - 5))
                .filter(id -> instanceFile(id).isFile())
                .sorted(Comparator.comparing(CivsTown::laid, Comparator.comparingInt(String::length)
                        .thenComparing(Comparator.naturalOrder()))).toList();
    }

    /**
     * Takes a road away where it still shows; where somebody dug, filled or built since, the ground stays as it is.
     * The drawing of the road becomes what was there of it, to put it back like that. {@code settled} gets a column and
     * whether the road paved it, and tells whether its ground was shaped since and stays.
     */
    void unpave(String road, World world, int perTick, Predicate<Block> allowed, BiPredicate<Long, Boolean> settled,
                Runnable whenDone)
            throws IOException {
        unpave(road, world, perTick, allowed, settled, Set.of(), whenDone);
    }

    /**
     * Same as {@link #unpave(String, World, int, Predicate, BiPredicate, Runnable)}, but blocks listed in
     * {@code inspected} (touched by the Master's own Vistoria) are skipped individually instead of discarding the
     * whole column. Road backups are kept so {@code drop()} can clean them up when the batch expires.
     */
    void unpave(String road, World world, int perTick, Predicate<Block> allowed, BiPredicate<Long, Boolean> settled,
                Set<Pos> inspected, Runnable whenDone)
            throws IOException {
        ObraModel model = instance(road);
        ObraModel before = before(road, 0);
        forget(road);
        if (model == null || before == null) {
            whenDone.run();
            return;
        }
        Map<Pos, String> paved = new HashMap<>();
        model.blocks().forEach((p, s) -> {
            if (!s.equals(ObraGrid.AIR)) {
                paved.put(p, ObraGrid.name(s));
            }
        });
        withChunks(world, before.stages().get(0), release -> {
            Set<Long> gone = new HashSet<>();
            Set<Pos> skipped = new HashSet<>();
            Set<Long> columns = new HashSet<>();
            paved.keySet().forEach(p -> columns.add(ObraTerraform.columnKey(p.x(), p.z())));
            before.blocks().keySet().stream().map(p -> ObraTerraform.columnKey(p.x(), p.z())).distinct()
                    .filter(c -> settled.test(c, columns.contains(c))).forEach(gone::add);
            paved.forEach((p, s) -> {
                if (!world.getType(p.x(), p.y(), p.z()).getKey().getKey().equals(s)) {
                    if (inspected.contains(p)) {
                        skipped.add(p);
                    } else {
                        gone.add(ObraTerraform.columnKey(p.x(), p.z()));
                    }
                }
            });
            List<ObraModel.Entry> entries = before.stages().get(0).reversed().stream()
                    .filter(e -> !gone.contains(ObraTerraform.columnKey(e.x(), e.z()))
                            && !skipped.contains(new Pos(e.x(), e.y(), e.z()))).toList();
            Map<Pos, String> now = new LinkedHashMap<>(); // without "minecraft:"
            entries.forEach(e -> now.put(new Pos(e.x(), e.y(), e.z()),
                    world.getBlockAt(e.x(), e.y(), e.z()).getBlockData().getAsString().substring(10)));
            try {
                saveInstance(road, ObraGrid.model(List.of(now)));
                forget(road);
            } catch (IOException e) {
                plugin.getLogger().warning("Caminho " + road + ": " + e.getMessage());
            }
            placeCounting(world, entries, states(before), perTick, null, block -> !kept(block) && (allowed.test(block)
                    || ObraGrid.name(block.getType().getKey().getKey()).equals(paved.get(new Pos(block.getX(),
                    block.getY(), block.getZ())))), Set.of(), n -> {
                        release.run();
                        whenDone.run();
                    });
        });
    }

    /** Keeps the area loaded while {@code action} runs; it gets what lets go of it. */
    void hold(World world, Set<Pos> places, Consumer<Runnable> action) {
        withChunks(world, places.stream().map(p -> new ObraModel.Entry(p.x(), p.y(), p.z(), 0)).toList(), action);
    }

    /** Whether a building may take this block away. */
    boolean free(Block block) {
        return replaceable(block);
    }

    /**
     * Puts back what the stage replaced, except where players changed the building since. {@code looks} is the
     * building in every palette it may have had.
     */
    boolean undo(String obra, ObraModel model, List<ObraModel> looks, int stage, World world, int perTick,
                 Location evacuation, Runnable whenDone) throws IOException {
        File backup = backupFile(obra, stage);
        if (!backup.isFile()) {
            return false;
        }
        ObraModel before = asItIsNow(ObraModel.read(new FileInputStream(backup)), stage, model, looks);
        List<BlockData> built = states(model);
        Map<Long, Material> expected = new LinkedHashMap<>();
        model.stages().get(stage).forEach(e -> expected.put(key(e.x(), e.y(), e.z()),
                built.get(e.state()).getMaterial()));
        List<ObraModel.Entry> entries = before.stages().get(0).reversed();
        Set<Long> own = rooms(new ObraModel(model.palette(), List.of(model.stages().get(stage))), 1);
        withChunks(world, entries, release -> placeCounting(world, entries, states(before), perTick, evacuation,
                block -> sameOrAged(expected.get(block.getBlockKey()), block.getType()) || replaceable(block), own, n -> {
                    release.run();
                    if (!backup.delete()) {
                        plugin.getLogger().warning("Não foi possível apagar " + backup);
                    }
                    whenDone.run();
                }));
        return true;
    }

    /** Puts back everything that was there before {@code site}, wherever {@code allowed} still holds. */
    void putBack(String site, World world, int perTick, Predicate<Block> allowed, Runnable whenDone)
            throws IOException {
        ObraModel before = before(site, 0);
        dropInstance(site);
        if (before == null) {
            whenDone.run();
            return;
        }
        List<ObraModel.Entry> entries = before.stages().get(0).reversed();
        withChunks(world, entries, release -> placeCounting(world, entries, states(before), perTick, null, allowed,
                Set.of(), n -> {
                    release.run();
                    dropBackup(site, 0);
                    whenDone.run();
                }));
    }

    /** What stood there before the stage, with the building's own blocks in the palette it has now. */
    static ObraModel asItIsNow(ObraModel before, int stage, ObraModel model, List<ObraModel> looks) {
        Map<Long, Integer> earlier = new HashMap<>();
        for (int i = 0; i < stage; i++) {
            model.stages().get(i).forEach(e -> earlier.put(key(e.x(), e.y(), e.z()), e.state()));
        }
        List<String> palette = new ArrayList<>(before.palette());
        Map<String, Integer> added = new HashMap<>();
        List<ObraModel.Entry> entries = before.stages().get(0).stream().map(e -> {
            Integer ours = earlier.get(key(e.x(), e.y(), e.z()));
            String was = name(before.palette().get(e.state()));
            if (ours == null || was.equals(name(model.palette().get(ours)))
                    || looks.stream().noneMatch(l -> was.equals(name(l.palette().get(ours))))) {
                return e;
            }
            return new ObraModel.Entry(e.x(), e.y(), e.z(), added.computeIfAbsent(model.palette().get(ours), state -> {
                palette.add(state);
                return palette.size() - 1;
            }));
        }).toList();
        return new ObraModel(palette, List.of(entries));
    }

    private static String name(String state) {
        int bracket = state.indexOf('[');
        return bracket < 0 ? state : state.substring(0, bracket);
    }

    /** Swaps the blocks of a building that stands, except where players put something else since. */
    void repaint(ObraModel old, ObraModel now, World world, int perTick, Runnable whenDone) {
        List<BlockData> before = states(old);
        Map<Long, Material> expected = new LinkedHashMap<>();
        List<ObraModel.Entry> entries = new ArrayList<>();
        old.merged().forEach((e, state) -> {
            if (!old.palette().get(state).equals(now.palette().get(state))) {
                entries.add(new ObraModel.Entry(e.x(), e.y(), e.z(), state));
                expected.put(key(e.x(), e.y(), e.z()), before.get(state).getMaterial());
            }
        });
        entries.sort(Comparator.comparingInt(ObraModel.Entry::y));
        withChunks(world, entries, release -> place(world, entries, states(now), perTick, null,
                block -> sameOrAged(expected.get(block.getBlockKey()), block.getType()), () -> {
                    release.run();
                    whenDone.run();
                }));
    }

    /** Matches identical materials or oxidized/waxed variants of expected copper and lightning rods. */
    static boolean sameOrAged(Material expected, Material actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return expected == actual || sameOrAgedKey(expected.getKey().getKey(), actual.getKey().getKey());
    }

    static boolean sameOrAgedKey(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        if (expected.equals(actual)) {
            return true;
        }
        boolean ageable = expected.contains("copper") || expected.endsWith("lightning_rod");
        return ageable && agedKey(expected).equals(agedKey(actual));
    }

    private static String agedKey(String key) {
        return key.replaceFirst("^(waxed_)?(exposed_|weathered_|oxidized_)?", "").replace("copper_block", "copper");
    }

    private boolean replaceable(Block block) {
        return (ObraItems.natural(block.getType()) || step(block))
                && !(plugin.getCivsHook() != null && plugin.getCivsHook().isInRegion(block.getLocation()));
    }

    private void withChunks(World world, List<ObraModel.Entry> entries, Consumer<Runnable> action) {
        Set<Long> keys = new HashSet<>();
        entries.forEach(e -> keys.add(Chunk.getChunkKey(e.x() >> 4, e.z() >> 4)));
        List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        keys.forEach(k -> loads.add(world.getChunkAtAsync((int) k.longValue(), (int) (k >> 32), true)));
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new)).thenRun(() ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    List<Chunk> chunks = loads.stream().map(CompletableFuture::join).toList();
                    chunks.forEach(c -> c.addPluginChunkTicket(plugin));
                    action.accept(() -> chunks.forEach(c -> c.removePluginChunkTicket(plugin)));
                }));
    }

    private void saveBackup(File file, World world, List<ObraModel.Entry> entries) {
        Map<String, Integer> palette = new LinkedHashMap<>();
        Map<Long, ObraModel.Entry> before = new LinkedHashMap<>();
        for (ObraModel.Entry e : entries) {
            String state = world.getBlockAt(e.x(), e.y(), e.z()).getBlockData().getAsString();
            int index = palette.computeIfAbsent(state, k -> palette.size());
            before.putIfAbsent(key(e.x(), e.y(), e.z()), new ObraModel.Entry(e.x(), e.y(), e.z(), index));
        }
        try {
            File dir = file.getParentFile();
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("pasta " + dir);
            }
            new ObraModel(new ArrayList<>(palette.keySet()), List.of(new ArrayList<>(before.values())))
                    .write(new FileOutputStream(file));
        } catch (IOException e) {
            plugin.getLogger().warning("Obra sem cópia para desfazer: " + e.getMessage());
        }
    }

    /** {@code evacuation} is null when nobody can be in the way, because only the material changes. */
    private void place(World world, List<ObraModel.Entry> entries, List<BlockData> states, int perTick,
                       Location evacuation, Predicate<Block> allowed, Runnable whenDone) {
        placeCounting(world, entries, states, perTick, evacuation, allowed, null, ignored -> whenDone.run());
    }

    /**
     * {@code ownRooms}: null for a building, which knows what goes into it. Otherwise it is ground, which stays out of
     * the rooms of every building but the one that leaves these.
     */
    private void placeCounting(World world, List<ObraModel.Entry> entries, List<BlockData> states, int perTick,
                               Location evacuation, Predicate<Block> allowed, Set<Long> ownRooms,
                               Consumer<Integer> whenDone) {
        List<Block> water = new ArrayList<>();
        List<Block> placedChests = new ArrayList<>();
        List<Block> changed = new ArrayList<>();
        int[] next = {0};
        int[] totalPlaced = {0};
        Bukkit.getScheduler().runTaskTimer(plugin, timer -> {
            int placed = 0;
            // unchanged blocks are cheap, so they do not count towards the visible pace
            for (int seen = 0; next[0] < entries.size() && placed < perTick && seen < perTick * 40; seen++) {
                ObraModel.Entry e = entries.get(next[0]++);
                Block block = world.getBlockAt(e.x(), e.y(), e.z());
                BlockData data = states.get(e.state());
                if (block.getBlockData().equals(data) || !allowed.test(block)
                        || ownRooms != null && !ownRooms.contains(block.getBlockKey()) && buries(block, data)) {
                    continue;
                }
                if (evacuation != null && data.getMaterial().isSolid()) {
                    evacuate(world, block, evacuation);
                }
                block.setBlockData(data, false);
                changed.add(block);
                if (evacuation == null && data.getMaterial().isSolid()) {
                    ObraFooting.lift(block);
                }
                totalPlaced[0]++;
                if (data.getMaterial() == Material.WATER) {
                    water.add(block);
                } else if (data instanceof org.bukkit.block.data.type.Chest) {
                    placedChests.add(block);
                }
                if (placed++ == 0) {
                    world.playEffect(block.getLocation(), Effect.STEP_SOUND,
                            data.getMaterial().isAir() ? Material.DIRT : data.getMaterial());
                }
            }
            if (next[0] >= entries.size()) {
                timer.cancel();
                water.forEach(Block::fluidTick);
                mendHalfChests(placedChests);
                pairSingleChests(placedChests);
                join(changed, () -> whenDone.accept(totalPlaced[0]));
            }
        }, 1L, 1L);
    }

    private static final int JOINED = 2000;

    void join(World world, List<Pos> places, Runnable then) {
        withChunks(world, places.stream().map(p -> new ObraModel.Entry(p.x(), p.y(), p.z(), 0)).toList(), release ->
                join(places.stream().map(p -> world.getBlockAt(p.x(), p.y(), p.z())).toList(), () -> {
                    release.run();
                    then.run();
                }));
    }

    /** Walls, fences and panes at and beside {@code changed} get the shape that fits, a slice every tick. */
    void join(List<Block> changed, Runnable then) {
        ObraJoin.mend(changed.subList(0, Math.min(JOINED, changed.size())));
        if (changed.size() <= JOINED) {
            then.run();
            return;
        }
        List<Block> rest = changed.subList(JOINED, changed.size());
        Bukkit.getScheduler().runTask(plugin, () -> join(rest, then));
    }

    /**
     * Loads chunks for {@code positions} asynchronously (without modifying any chest inventories) and pairs
     * adjacent single chests with matching material and facing into double chests.
     */
    void pairChestsInArea(World world, java.util.Collection<ObraGrid.Pos> positions, Consumer<Integer> done) {
        if (world == null || positions == null || positions.isEmpty()) {
            done.accept(0);
            return;
        }
        List<ObraModel.Entry> entries = new ArrayList<>(positions.size());
        for (ObraGrid.Pos p : positions) {
            entries.add(new ObraModel.Entry(p.x(), p.y(), p.z(), 0));
        }
        withChunks(world, entries, release -> {
            List<Block> chests = new ArrayList<>();
            for (ObraGrid.Pos p : positions) {
                Block block = world.getBlockAt(p.x(), p.y(), p.z());
                if (block.getType() == Material.CHEST || block.getType() == Material.TRAPPED_CHEST) {
                    chests.add(block);
                }
            }
            mendHalfChests(chests);
            int paired = pairSingleChests(chests);
            release.run();
            done.accept(paired);
        });
    }

    void mendChests(World world, List<Pos> places, Consumer<Integer> done) {
        withChunks(world, places.stream().map(p -> new ObraModel.Entry(p.x(), p.y(), p.z(), 0)).toList(), release -> {
            int mended = mendHalfChests(places.stream().map(p -> world.getBlockAt(p.x(), p.y(), p.z())).toList());
            release.run();
            done.accept(mended);
        });
    }

    /** Half of a double chest without its other half shows cut; it becomes a chest of its own. Keeps what it holds. */
    static int mendHalfChests(Iterable<Block> chests) {
        int mended = 0;
        for (Block block : chests) {
            if (!(block.getBlockData() instanceof org.bukkit.block.data.type.Chest chest)
                    || chest.getType() == org.bukkit.block.data.type.Chest.Type.SINGLE) {
                continue;
            }
            boolean left = chest.getType() == org.bukkit.block.data.type.Chest.Type.LEFT;
            org.bukkit.block.BlockFace side = clockwise(chest.getFacing());
            Block neighbor = block.getRelative(left ? side : side.getOppositeFace());
            if (neighbor.getType() == block.getType()
                    && neighbor.getBlockData() instanceof org.bukkit.block.data.type.Chest other
                    && other.getFacing() == chest.getFacing()
                    && other.getType() == (left ? org.bukkit.block.data.type.Chest.Type.RIGHT
                    : org.bukkit.block.data.type.Chest.Type.LEFT)) {
                continue;
            }
            chest.setType(org.bukkit.block.data.type.Chest.Type.SINGLE);
            block.setBlockData(chest, false);
            mended++;
        }
        return mended;
    }

    /** Pairs adjacent single chests with matching material and facing into double chests. Returns pairs created. */
    static int pairSingleChests(List<Block> chests) {
        int pairs = 0;
        for (Block block : chests) {
            if (!(block.getBlockData() instanceof org.bukkit.block.data.type.Chest chest)
                    || chest.getType() != org.bukkit.block.data.type.Chest.Type.SINGLE) {
                continue;
            }
            org.bukkit.block.BlockFace cw = clockwise(chest.getFacing());
            if (cw == null) {
                continue;
            }
            Block neighbor = block.getRelative(cw);
            if (neighbor.getType() != block.getType()
                    || !(neighbor.getBlockData() instanceof org.bukkit.block.data.type.Chest other)
                    || other.getType() != org.bukkit.block.data.type.Chest.Type.SINGLE
                    || other.getFacing() != chest.getFacing()) {
                continue;
            }
            chest.setType(org.bukkit.block.data.type.Chest.Type.LEFT);
            other.setType(org.bukkit.block.data.type.Chest.Type.RIGHT);
            block.setBlockData(chest, false);
            neighbor.setBlockData(other, false);
            pairs++;
        }
        return pairs;
    }

    private static org.bukkit.block.BlockFace clockwise(org.bukkit.block.BlockFace face) {
        return switch (face) {
            case NORTH -> org.bukkit.block.BlockFace.EAST;
            case EAST -> org.bukkit.block.BlockFace.SOUTH;
            case SOUTH -> org.bukkit.block.BlockFace.WEST;
            case WEST -> org.bukkit.block.BlockFace.NORTH;
            default -> null;
        };
    }

    private static void evacuate(World world, Block block, Location to) {
        for (LivingEntity one : world.getNearbyLivingEntities(block.getLocation().add(0.5, 0.5, 0.5), 0.49)) {
            one.teleport(to);
            if (one instanceof Player) {
                one.sendMessage("§eVocê estava no meio da obra e foi levado para fora.");
            }
        }
    }
}
