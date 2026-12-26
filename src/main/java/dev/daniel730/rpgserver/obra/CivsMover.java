package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.CivsJobs.Job;
import dev.daniel730.rpgserver.obra.CivsJobs.Move;
import dev.daniel730.rpgserver.obra.CivsJobs.Place;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.LeashHitch;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.util.BoundingBox;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Carries a finished building to another place: the ground there is prepared first, then the building itself, as it
 * stands (chests, signs, what players changed, who is inside), changes place in one tick, and at last the old place
 * gets its ground back. Going back to where it was is the same trip with the ground it had there.
 */
final class CivsMover {

    static final String LEVELLED = "-terreno";
    /** Height of a spot that is only known once the ground there is measured. */
    static final int ANY = Integer.MIN_VALUE;
    /** Fields, ponds and floors reach this far under the floor; deeper there are only foundations. */
    private static final int ROOTS = 4;
    private static final int CELLAR = 3000;
    private static final int[][] SIX = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private final RpgServerPlugin plugin;
    private final Map<String, Set<Pos>> agreed = new HashMap<>();
    private final CivsDesigner designer;
    private final ObraBuilder builder;
    private final CivsJobs state;
    private final Set<String> busy = new HashSet<>();

    CivsMover(RpgServerPlugin plugin, CivsDesigner designer, ObraBuilder builder, CivsJobs state) {
        this.plugin = plugin;
        this.designer = designer;
        this.builder = builder;
        this.state = state;
    }

    /** Faster than building: there is nothing to watch grow, and people wait for the house. */
    private int pace() {
        return designer.config().getInt("move-blocks-per-tick", 150);
    }

    boolean busy(Job job) {
        return busy.contains(job.id);
    }

    // ---- what goes along ----------------------------------------------------

    /** Height right above the ground where the building stands. */
    static int floor(Job job, ObraModel model) {
        int air = model.palette().indexOf("minecraft:air");
        return model.stages().get(0).stream().filter(e -> e.state() == air).mapToInt(ObraModel.Entry::y).min()
                .orElse(job.y);
    }

    /** The building without its foundations, by world position. */
    static Map<Pos, String> body(Job job, ObraModel model, int floor) {
        Map<Pos, String> out = new LinkedHashMap<>();
        model.blocks().forEach((p, s) -> {
            if (p.y() >= floor - 1 || p.y() >= floor - ROOTS && !s.equals("dirt")) {
                out.put(p, s);
            }
        });
        out.putIfAbsent(new Pos(job.x, job.y, job.z), job.icon == null ? ObraGrid.AIR : job.icon);
        return out;
    }

    /** The building as it was drawn, facing north, around the block that marks it. */
    static ObraShape shape(Job job, ObraModel model) {
        int floor = floor(job, model);
        Map<Pos, String> local = new HashMap<>();
        body(job, model, floor).forEach((p, s) -> {
            if (!s.equals(ObraGrid.AIR)) {
                int[] d = ObraShape.turn(p.x() - job.x, p.z() - job.z, 4 - Math.floorMod(job.turns, 4));
                local.put(new Pos(d[0], p.y() - floor, d[1]), ObraGrid.rotate(s, 4 - Math.floorMod(job.turns, 4)));
            }
        });
        ObraShape s = ObraShape.of(ObraGrid.model(List.of(local)));
        return new ObraShape(s.model(), 0, 0, s.minX(), s.maxX(), s.minY(), s.maxY(), s.minZ(), s.maxZ());
    }

    /** The block that shows on the sides of its foundations. */
    private String edge(Job job, ObraModel model, int floor) {
        CivsLook look = job.look == null ? null : designer.looks().get(job.look);
        if (look != null) {
            return (job.color == null ? look : look.withColor(job.color)).block("@base");
        }
        Map<String, Integer> count = new HashMap<>();
        model.blocks().forEach((p, s) -> {
            if (p.y() < floor - 1 && ObraGrid.full(s) && !s.equals("dirt")) {
                count.merge(s, 1, Integer::sum);
            }
        });
        return count.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey)
                .orElse("stone_bricks");
    }

    /** How far around its box a building is followed; what goes on beyond that, such as a fence, is not part of it. */
    static final int FOLLOWED = 4;

    /**
     * Takes out of {@code out} what sticks out of {@code box} and goes on beyond the reach of the building, such as
     * the fence of a road. Gives how many blocks those were. Eaves and walls right around the box stay in even where
     * they touch what goes on; {@code fence} tells the blocks that never count as such.
     */
    static int cut(Set<Pos> out, Rect box, int reach, Predicate<Pos> fence) {
        Rect limit = box.grow(reach);
        Set<Pos> beyond = new LinkedHashSet<>(out);
        beyond.removeIf(p -> p.x() >= box.minX() && p.x() <= box.maxX() && p.z() >= box.minZ() && p.z() <= box.maxZ());
        int gone = 0;
        while (!beyond.isEmpty()) {
            Pos first = beyond.iterator().next();
            beyond.remove(first);
            List<Pos> piece = new ArrayList<>(List.of(first));
            boolean on = false;
            for (int i = 0; i < piece.size(); i++) {
                Pos p = piece.get(i);
                on |= p.x() == limit.minX() || p.x() == limit.maxX() || p.z() == limit.minZ() || p.z() == limit.maxZ();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            Pos n = new Pos(p.x() + dx, p.y() + dy, p.z() + dz);
                            if (beyond.remove(n)) {
                                piece.add(n);
                            }
                        }
                    }
                }
            }
            if (on) {
                piece.removeAll(rim(piece, out, box, reach, fence));
                piece.forEach(out::remove);
                gone += piece.size();
            }
        }
        return gone;
    }

    /** The part of {@code piece} that follows the sides of the box instead of leading away from it. */
    private static Set<Pos> rim(List<Pos> piece, Set<Pos> all, Rect box, int reach, Predicate<Pos> fence) {
        Set<Pos> in = new HashSet<>(piece);
        Set<Pos> ours = new HashSet<>();
        for (int far = 1; far < reach; far++) {
            int before = ours.size();
            for (int side = 0; side < 4; side++) {
                Set<Pos> left = new LinkedHashSet<>();
                for (Pos p : piece) {
                    if (away(p, box) == far && side(p, box) == side && !fence.test(p)) {
                        left.add(p);
                    }
                }
                while (!left.isEmpty()) {
                    List<Pos> run = new ArrayList<>(List.of(left.iterator().next()));
                    left.remove(run.getFirst());
                    boolean held = false;
                    int on = 0;
                    for (int i = 0; i < run.size(); i++) {
                        Pos p = run.get(i);
                        on += in.contains(new Pos(p.x() + ObraGrid.STEP[side][0], p.y(),
                                p.z() + ObraGrid.STEP[side][1])) ? 1 : 0;
                        for (Pos n : CivsSalvage.around(p)) {
                            held |= far == 1 ? away(n, box) == 0 && all.contains(n) : ours.contains(n);
                            if (left.remove(n)) {
                                run.add(n);
                            }
                        }
                    }
                    if (held && on * 2 <= run.size()) {
                        ours.addAll(run);
                    }
                }
            }
            if (ours.size() == before) {
                break;
            }
        }
        return ours;
    }

    private static int away(Pos p, Rect box) {
        return Math.max(0, Math.max(Math.max(box.minX() - p.x(), p.x() - box.maxX()),
                Math.max(box.minZ() - p.z(), p.z() - box.maxZ())));
    }

    /** As in {@link ObraGrid#STEP}. */
    private static int side(Pos p, Rect box) {
        int dx = Math.max(box.minX() - p.x(), p.x() - box.maxX());
        int dz = Math.max(box.minZ() - p.z(), p.z() - box.maxZ());
        return dx >= dz ? p.x() > box.maxX() ? 1 : 3 : p.z() < box.minZ() ? 0 : 2;
    }

    /** Fences and low walls: they lead somewhere. */
    static Predicate<Pos> fences(World world) {
        return p -> {
            Material m = world.getType(p.x(), p.y(), p.z());
            return ObraTerrain.rail(m) || m.name().endsWith("_WALL");
        };
    }

    /** Free columns that the building needs beyond its box for what sticks out of it. */
    int overhang(Job job, ObraModel model) {
        int out = 0;
        for (Pos p : additions(job, model, floor(job, model))) {
            out = Math.max(out, Math.max(Math.abs(p.x() - job.x), Math.abs(p.z() - job.z)) - job.radius);
        }
        ObraShape shape = shape(job, model);
        return Math.max(out, Math.max(Math.max(-shape.minX(), shape.maxX()), Math.max(-shape.minZ(), shape.maxZ()))
                - job.radius);
    }

    /** What players added around the drawing: more floors, a porch, a cellar. */
    Set<Pos> additions(Job job, ObraModel model, int floor) {
        World world = Bukkit.getWorld(job.world);
        Set<Pos> drawn = new HashSet<>(model.blocks().keySet());
        drawn.add(new Pos(job.x, job.y, job.z));
        Set<Long> columns = new HashSet<>();
        drawn.forEach(p -> columns.add(ObraTerraform.columnKey(p.x(), p.z())));
        Rect box = new Rect(job.x - job.radius, job.z - job.radius, job.x + job.radius, job.z + job.radius);
        Set<Pos> out = CivsSalvage.blocks(world, box, floor - 1 - ObraTerraform.MAX_FILL_DEPTH,
                job.y + Math.max(job.radius, 6), floor - 1, box.grow(FOLLOWED), b -> drawn.contains(pos(b))
                        || builder.step(b) || designer.taken(b) || outside(box, b)
                        && plugin.getCivsHook().isInOtherRegion(b.getLocation(), CivsDesigner.mark(job)));
        out.removeIf(p -> !columns.contains(ObraTerraform.columnKey(p.x(), p.z()))
                && ObraItems.natural(world.getType(p.x(), p.y(), p.z())) || drawn.contains(p));
        hill(world, out, drawn, floor);
        cut(out, box, FOLLOWED, fences(world));
        Deque<Pos> queue = new ArrayDeque<>(out.stream().filter(p -> p.y() < floor - 1).toList());
        while (!queue.isEmpty() && out.size() < CELLAR) { // the room between the walls of a cellar
            Pos p = queue.poll();
            for (int[] step : SIX) {
                Pos n = new Pos(p.x() + step[0], p.y() + step[1], p.z() + step[2]);
                if (n.y() < floor - 1 && n.y() >= floor - 1 - ObraTerraform.MAX_FILL_DEPTH && !drawn.contains(n)
                        && n.x() >= box.minX() && n.x() <= box.maxX() && n.z() >= box.minZ() && n.z() <= box.maxZ()
                        && !world.getType(n.x(), n.y(), n.z()).isOccluding() && out.add(n)) {
                    queue.add(n);
                }
            }
        }
        return out;
    }

    private static boolean outside(Rect r, Block b) {
        return b.getX() < r.minX() || b.getX() > r.maxX() || b.getZ() < r.minZ() || b.getZ() > r.maxZ();
    }

    private static Pos pos(Block b) {
        return new Pos(b.getX(), b.getY(), b.getZ());
    }

    // ---- the trip -----------------------------------------------------------

    /** Why the building cannot leave its place, or null. */
    String refusal(Job job) {
        World world = Bukkit.getWorld(job.world);
        if (job.active() || busy(job) || designer.running(job)) {
            return "ela ainda está em obra";
        }
        if (world == null) {
            return "o mundo dela não está carregado";
        }
        if (!ObraSmall.is(job.type) && !job.type.equals(plugin.getCivsHook().buildingAt(CivsDesigner.mark(job)))) {
            return "o Civs já não conta com ela";
        }
        return designer.model(job) == null ? "o desenho dela se perdeu" : null;
    }

    /** Takes the building to {@code at}. {@code done} gets why it stayed, or null when it is there. */
    void move(Job job, Spot spot, String batch, Consumer<String> done) {
        String refusal = refusal(job);
        if (refusal != null) {
            done.accept(refusal);
            return;
        }
        ObraModel old = designer.model(job);
        int floor = floor(job, old);
        ObraShape shape = shape(job, old);
        World world = Bukkit.getWorld(job.world);
        busy.add(job.id);
        int reach = Math.max(shape.maxX() - shape.minX(), shape.maxZ() - shape.minZ()) + ObraTerraform.MARGIN + 6;
        Integer cave = spot.y() == ANY ? null : ObraTerrain.reference(world, spot.x(), spot.y() - 1, spot.z());
        ObraTerrain.scan(plugin, world, spot.x(), spot.z(), reach, cave, terrain -> {
            if (terrain == null) {
                leave(job, "não deu para ler o terreno", done);
                return;
            }
            designer.survey(world, terrain);
            Rect rect = shape.rect(spot);
            Spot at = spot.y() != ANY ? spot : new Spot(spot.x(), terrain.fit(rect.minX(), rect.minZ(), rect.maxX(),
                    rect.maxZ()).level() + 1, spot.z(), spot.turns());
            Place to = new Place(job.id + "~" + Long.toString(System.currentTimeMillis(), 36), at.x(),
                    at.y() + job.y - floor, at.z(), Math.floorMod(at.turns(), 4), null);
            String town = ObraSmall.is(job.type) ? job.town
                    : plugin.getCivsHook().townNameAt(CivsDesigner.mark(job));
            if (town != null && !town.equalsIgnoreCase(plugin.getCivsHook().townNameAt(
                    new Location(world, to.x(), to.y(), to.z())))) {
                leave(job, "o lugar novo fica fora de " + town, done);
                return;
            }
            Set<Pos> going = going(job, old);
            ObraTurn turn = ObraTurn.of(job.place(), to);
            Set<Pos> places = targetPlaces(world, going, turn);
            Rect scanRect = bounds(rect, places);
            int[] yRange = yBounds(world, at.y(), shape.maxY(), places);
            boolean needInspect = terrain.takenIn(scanRect.minX(), scanRect.minZ(), scanRect.maxX(), scanRect.maxZ()) > 0
                    || places.stream().anyMatch(p -> !builder.free(world.getBlockAt(p.x(), p.y(), p.z())));
            Set<Pos> scrap = Set.of();
            if (needInspect) {
                ObraSiteJudge.BlockLookup seen = lookup(world);
                Set<Pos> known = filterAgreed(town, scanRect, yRange[0], yRange[1], seen);
                ObraSiteJudge.Report report = inspectDestination(places, rect, yRange[0], yRange[1],
                        terrain, known, seen);
                if (!report.canBuild()) {
                    leave(job, report.reason() != null ? report.reason() : "já há algo construído no lugar novo", done);
                    return;
                }
                if (report.verdict() == ObraSiteJudge.Verdict.CLEAR_SCRAP || !known.isEmpty()) {
                    scrap = new LinkedHashSet<>(report.scrap());
                    Material ring = plugin.getCivsHook().townRing();
                    Set<Pos> cleared = scrap;
                    for (int x = scanRect.minX(); x <= scanRect.maxX(); x++) {
                        for (int z = scanRect.minZ(); z <= scanRect.maxZ(); z++) {
                            if (!terrain.taken(x, z)) {
                                continue;
                            }
                            int cx = x;
                            int cz = z;
                            int highest = world.getHighestBlockYAt(x, z);
                            terrain.reread(x, z, y -> cleared.contains(new Pos(cx, y, cz))
                                    ? Material.AIR : world.getType(cx, y, cz), world.getMinHeight(), highest, ring);
                        }
                    }
                    if (spot.y() == ANY) {
                        int prevY = at.y();
                        at = new Spot(spot.x(), terrain.fit(rect.minX(), rect.minZ(), rect.maxX(),
                                rect.maxZ()).level() + 1, spot.z(), spot.turns());
                        to = new Place(to.site(), at.x(), at.y() + job.y - floor, at.z(),
                                Math.floorMod(at.turns(), 4), null);
                        if (at.y() != prevY) {
                            turn = ObraTurn.of(job.place(), to);
                            places = targetPlaces(world, going, turn);
                            scanRect = bounds(rect, places);
                            yRange = yBounds(world, at.y(), shape.maxY(), places);
                            known = filterAgreed(town, scanRect, yRange[0], yRange[1], seen);
                            ObraSiteJudge.Report recheck = inspectDestination(places, rect, yRange[0], yRange[1],
                                    terrain, known, seen);
                            if (!recheck.canBuild()) {
                                leave(job, recheck.reason() != null ? recheck.reason()
                                        : "já há algo construído no lugar novo", done);
                                return;
                            }
                            scrap = new LinkedHashSet<>(recheck.scrap());
                        }
                    }
                }
            }
            ObraTerraform.Plan plan = ObraTerraform.planInWorld(rect, at.y() - 1, world, terrain,
                    ObraTerraform.MARGIN, shape.maxY() + 4, cave != null, at.turns(), builder::free);
            plan.targetHeights().forEach((k, y) ->
                    terrain.setGround(ObraTerraform.columnX(k), ObraTerraform.columnZ(k), y));
            ObraModel model = shape.settled(at, s -> s, terrain, 1, edge(job, old, floor));
            go(job, new Move(batch, job.id, job.place(), to), plan.isEmpty() ? null : plan.toModel(), model,
                    scrap, done);
        });
    }

    /** Takes the building back to where it was before {@code move}. */
    void back(Job job, Move move, String batch, Consumer<String> done) {
        String refusal = refusal(job);
        try {
            ObraModel model = builder.instance(move.from.site());
            if (refusal == null && !job.site.equals(move.to.site())) {
                refusal = "ela mudou de lugar depois disso";
            } else if (refusal == null && model == null) {
                refusal = "o registro do lugar antigo se perdeu";
            }
            if (refusal != null) {
                done.accept(refusal);
                return;
            }
            busy.add(job.id);
            go(job, new Move(batch, job.id, job.place(), move.from), builder.instance(move.from.site() + LEVELLED),
                    model, underneath(job, move), done);
        } catch (IOException e) {
            leave(job, e.getMessage(), done);
        }
    }

    /** Old posts and stones under the floor of the place it left, which it stood on before, make way for it again. */
    private Set<Pos> underneath(Job job, Move move) {
        World world = Bukkit.getWorld(job.world);
        ObraModel old = designer.model(job);
        ObraTurn turn = ObraTurn.of(move.to, move.from);
        int floor = floor(job, old) + move.from.y() - move.to.y();
        ObraSiteJudge.BlockLookup seen = lookup(world);
        Set<Pos> out = new HashSet<>();
        for (Pos p : going(job, old)) {
            Pos to = turn.map(p);
            if (to.y() < floor && !builder.free(world.getBlockAt(to.x(), to.y(), to.z())) && ObraSiteJudge.judge(
                    new Rect(to.x(), to.z(), to.x(), to.z()), to.y(), to.y(), seen).canBuild()) {
                out.add(to);
            }
        }
        return out;
    }

    private void leave(Job job, String why, Consumer<String> done) {
        busy.remove(job.id);
        done.accept(why);
    }

    private boolean isProtected(Block b) {
        ObraService obras = plugin.getObraService();
        return (obras != null && !obras.free(b))
                || designer.taken(b)
                || plugin.getCivsHook().isInRegion(b.getLocation());
    }

    /**
     * Inspects the full destination volume (footprint {@code rect} plus every non-air target block in {@code places}),
     * collecting buried non-protected non-valuable dead blocks into {@code scrap} so {@link #blocked} agrees with
     * the planner while keeping protected and valuable blocks untouched.
     */
    static ObraSiteJudge.Report inspectDestination(Set<Pos> places, Rect rect, int minY, int maxY,
                                                   ObraTerrain terrain, Set<Pos> agreedScrap,
                                                   ObraSiteJudge.BlockLookup seen) {
        Rect scanRect = bounds(rect, places);
        int scanMinY = minY;
        int scanMaxY = maxY;
        Set<Pos> buriedScrap = new LinkedHashSet<>();
        for (Pos p : places) {
            scanMinY = Math.min(scanMinY, p.y());
            scanMaxY = Math.max(scanMaxY, p.y());
            Material m = seen.at(p.x(), p.y(), p.z());
            if (m == null || m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR
                    || ObraSiteJudge.isNatural(m)) {
                continue;
            }
            if (seen.protectedAt(p.x(), p.y(), p.z())) {
                return new ObraSiteJudge.Report(ObraSiteJudge.Verdict.PROTECTED, Set.of(),
                        "há outra construção/obra em " + p.x() + ", " + p.y() + ", " + p.z());
            }
            if (!ObraSiteJudge.isValuable(m) && terrain.inside(p.x(), p.z()) && !terrain.taken(p.x(), p.z())
                    && p.y() < terrain.surface(p.x(), p.z())) {
                buriedScrap.add(p);
            }
        }
        Set<Pos> agreed = agreedScrap == null ? Set.of() : agreedScrap;
        ObraSiteJudge.Report report = ObraSiteJudge.judge(scanRect, scanMinY, scanMaxY,
                new ObraSiteJudge.BlockLookup() {
                    @Override
                    public Material at(int x, int y, int z) {
                        Pos pos = new Pos(x, y, z);
                        if (agreed.contains(pos) || buriedScrap.contains(pos)) {
                            return Material.AIR;
                        }
                        Material m = seen.at(x, y, z);
                        boolean buried = terrain.inside(x, z) && !terrain.taken(x, z) && y < terrain.surface(x, z)
                                && !seen.protectedAt(x, y, z) && !ObraSiteJudge.isValuable(m);
                        return buried ? Material.AIR : m; // ruins under the grass are in nobody's way
                    }

                    @Override
                    public boolean protectedAt(int x, int y, int z) {
                        return seen.protectedAt(x, y, z);
                    }
                });
        if (!report.canBuild()) {
            return report;
        }
        Set<Pos> allScrap = new LinkedHashSet<>(agreed);
        allScrap.addAll(buriedScrap);
        allScrap.addAll(report.scrap());
        return allScrap.isEmpty()
                ? new ObraSiteJudge.Report(ObraSiteJudge.Verdict.CLEAR, Set.of(), null)
                : new ObraSiteJudge.Report(ObraSiteJudge.Verdict.CLEAR_SCRAP, allScrap, null);
    }

    private Set<Pos> filterAgreed(String town, Rect scanRect, int minY, int maxY, ObraSiteJudge.BlockLookup seen) {
        Set<Pos> known = new HashSet<>(agreed.getOrDefault(
                town == null ? "" : town.toLowerCase(Locale.ROOT), Set.of()));
        known.removeIf(p -> p.y() < minY || p.y() > maxY || p.x() < scanRect.minX() || p.x() > scanRect.maxX()
                || p.z() < scanRect.minZ() || p.z() > scanRect.maxZ() || seen.protectedAt(p.x(), p.y(), p.z())
                || ObraSiteJudge.isValuable(seen.at(p.x(), p.y(), p.z()))); // somebody used it meanwhile
        return known;
    }

    private static Set<Pos> targetPlaces(World world, Set<Pos> going, ObraTurn turn) {
        Set<Pos> out = new LinkedHashSet<>();
        for (Pos p : going) {
            if (!world.getType(p.x(), p.y(), p.z()).isAir()) {
                out.add(turn.map(p));
            }
        }
        return out;
    }

    private static Rect bounds(Rect rect, Set<Pos> places) {
        int minX = rect.minX();
        int minZ = rect.minZ();
        int maxX = rect.maxX();
        int maxZ = rect.maxZ();
        for (Pos p : places) {
            minX = Math.min(minX, p.x());
            minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x());
            maxZ = Math.max(maxZ, p.z());
        }
        return new Rect(minX, minZ, maxX, maxZ);
    }

    private static int[] yBounds(World world, int estY, int shapeMaxY, Set<Pos> places) {
        int minY = Math.max(world.getMinHeight() + 1, estY - 4);
        int maxY = Math.min(world.getMaxHeight() - 1, estY + shapeMaxY + 4);
        for (Pos p : places) {
            minY = Math.min(minY, p.y());
            maxY = Math.max(maxY, p.y());
        }
        return new int[]{minY, maxY};
    }

    /** Remembers the rubble that a plan of the town counted on, because the roads that go away change what touches it. */
    void agreed(String town, Set<Pos> scrap) {
        agreed.put(town.toLowerCase(Locale.ROOT), Set.copyOf(scrap));
    }

    /** What the judge sees of a place, with everything that belongs to a region, a work or a building protected. */
    ObraSiteJudge.BlockLookup lookup(World world) {
        Material ring = plugin.getCivsHook().townRing();
        return new ObraSiteJudge.BlockLookup() {
            @Override
            public Material at(int x, int y, int z) {
                Material m = world.isChunkLoaded(x >> 4, z >> 4) ? world.getType(x, y, z) : Material.AIR;
                return m == ring ? Material.AIR : m; // the border of the town is nobody's rubble
            }

            @Override
            public boolean protectedAt(int x, int y, int z) {
                return world.isChunkLoaded(x >> 4, z >> 4) && isProtected(world.getBlockAt(x, y, z));
            }
        };
    }

    /** Clears non-protected player scrap/paving/rubble columns directly in {@code terrain} so that every plan and the mover agree. */
    Set<Long> clearScrap(World world, ObraTerrain terrain, int cx, int cz, int radius, Set<Pos> blocks) {
        return clearScrap(world, terrain, cx, cz, radius, blocks, Set.of());
    }

    /** {@code roads}: blocks of the town's own roads, which are taken away before anything gets built. */
    Set<Long> clearScrap(World world, ObraTerrain terrain, int cx, int cz, int radius, Set<Pos> blocks,
                         Set<Pos> roads) {
        Set<Long> cleared = new HashSet<>();
        Material ring = plugin.getCivsHook().townRing();
        ObraSiteJudge.BlockLookup now = lookup(world);
        ObraSiteJudge.BlockLookup lookup = new ObraSiteJudge.BlockLookup() {
            @Override
            public Material at(int x, int y, int z) {
                return roads.contains(new Pos(x, y, z)) ? Material.AIR : now.at(x, y, z);
            }

            @Override
            public boolean protectedAt(int x, int y, int z) {
                return now.protectedAt(x, y, z);
            }
        };
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                long col = ObraTerraform.columnKey(x, z);
                if (!terrain.taken(x, z) || !world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                int highest = world.getHighestBlockYAt(x, z);
                int cx0 = x;
                int cz0 = z;
                Set<Pos> scrap = new HashSet<>();
                while (terrain.taken(x, z)) { // a tall post shows more of itself every time
                    int low = Math.max(world.getMinHeight() + 1, terrain.floor(x, z) - 2);
                    ObraSiteJudge.Report report = ObraSiteJudge.judge(new Rect(x, z, x, z), low, highest, lookup);
                    if (report.verdict() != ObraSiteJudge.Verdict.CLEAR_SCRAP || !scrap.addAll(report.scrap())) {
                        break;
                    }
                    terrain.reread(x, z, y -> scrap.contains(new Pos(cx0, y, cz0))
                            || roads.contains(new Pos(cx0, y, cz0)) ? Material.AIR : world.getType(cx0, y, cz0),
                            world.getMinHeight(), highest, ring);
                }
                if (!terrain.taken(x, z)) {
                    cleared.add(col);
                    blocks.addAll(scrap);
                }
            }
        }
        return cleared;
    }

    private void go(Job job, Move move, ObraModel ground, ObraModel model, Set<Pos> scrap, Consumer<String> done) {
        World world = Bukkit.getWorld(job.world);
        ObraModel old = designer.model(job);
        Set<Pos> going = going(job, old);
        ObraTurn turn = ObraTurn.of(move.from, move.to);
        Set<Pos> places = new LinkedHashSet<>();
        going.forEach(p -> places.add(turn.map(p)));
        Set<Pos> all = new HashSet<>(going);
        all.addAll(places);
        Predicate<Block> canReplace = b -> builder.free(b) || scrap.contains(pos(b))
                || (!isProtected(b) && (ObraItems.paving(b.getType()) || ObraItems.loose(b.getType())));
        builder.hold(world, all, release -> {
            String inTheWay = blocked(world, going, turn, canReplace);
            if (inTheWay != null) {
                release.run();
                leave(job, inTheWay, done);
                return;
            }
            try {
                if (ground != null) {
                    builder.saveInstance(move.to.site() + LEVELLED, ground);
                }
                builder.saveInstance(move.to.site(), model);
                keepGround(world, move.from.site() + LEVELLED, going);
            } catch (IOException e) {
                release.run();
                leave(job, e.getMessage(), done);
                return;
            }
            move.phase = Move.PREPARING;
            state.moves.add(move);
            designer.save();
            Set<Pos> beyond = new LinkedHashSet<>(places);
            int bottom = floor(job, old) + move.to.y() - move.from.y();
            Map<Pos, String> groundBlocks = ground == null ? Map.of() : ground.blocks();
            scrap.stream().filter(p -> p.y() >= bottom && !groundBlocks.containsKey(p))
                    .forEach(beyond::add); // or it would hang in the rooms, and come along when the building returns
            beyond.removeAll(model.blocks().keySet());
            Location aside = CivsDesigner.outside(job);
            Runnable then = () -> builder.prepare(move.to.site(), model, places, beyond, world,
                    pace(), aside, canReplace, () -> {
                        String why = swap(job, move, old, turn, aside, canReplace);
                        if (why != null) {
                            release.run();
                            undoPlace(world, move.to.site(), aside, () -> {
                                forget(move.to.site(), move);
                                state.moves.remove(move);
                                designer.save();
                                leave(job, why, done);
                            });
                            return;
                        }
                        clean(job, move, () -> {
                            release.run();
                            leave(job, null, done);
                        });
                    });
            if (ground == null) {
                then.run();
            } else {
                builder.build(move.to.site() + LEVELLED, ground, 0, world, pace(), aside, canReplace, then);
            }
        });
    }

    /** Notes how the ground looks today, such as a slope made later, so that a building that returns finds it again. */
    private void keepGround(World world, String site, Set<Pos> going) throws IOException {
        ObraModel ground = builder.instance(site);
        if (ground == null) {
            return;
        }
        Map<Pos, String> now = today(ground.blocks(), going, p -> {
            Block b = world.getBlockAt(p.x(), p.y(), p.z());
            return builder.free(b) ? b.getBlockData().getAsString().substring(10) : null; // without "minecraft:"
        });
        if (!now.equals(ground.blocks())) {
            builder.saveInstance(site, ObraGrid.model(List.of(now)));
            builder.forget(site);
        }
    }

    /** {@code ground} with what {@code world} has there now; it gives null for what players built. */
    static Map<Pos, String> today(Map<Pos, String> ground, Set<Pos> going, Function<Pos, String> world) {
        Map<Pos, String> now = new LinkedHashMap<>(ground);
        now.replaceAll((p, was) -> {
            String is = going.contains(p) ? null : world.apply(p);
            return is == null ? was : is;
        });
        return now;
    }

    private Set<Pos> going(Job job, ObraModel model) {
        int floor = floor(job, model);
        Set<Pos> out = new LinkedHashSet<>(body(job, model, floor).keySet());
        out.addAll(additions(job, model, floor));
        return out;
    }

    /** Leaves out the ground of a hill that comes up to the building; earth that players piled up inside stays in. */
    private static void hill(World world, Set<Pos> out, Set<Pos> drawn, int floor) {
        Set<Pos> earth = new HashSet<>(out.stream().filter(p -> p.y() >= floor && earth(world, p)).toList());
        Deque<Pos> queue = new ArrayDeque<>();
        for (Pos p : List.copyOf(earth)) {
            for (int[] step : SIX) {
                Pos n = new Pos(p.x() + step[0], p.y() + step[1], p.z() + step[2]);
                if (!out.contains(n) && !drawn.contains(n) && earth(world, n) && earth.remove(p)) {
                    queue.add(p);
                }
            }
        }
        while (!queue.isEmpty()) {
            Pos p = queue.poll();
            out.remove(p);
            for (int[] step : SIX) {
                Pos n = new Pos(p.x() + step[0], p.y() + step[1], p.z() + step[2]);
                if (earth.remove(n)) {
                    queue.add(n);
                }
            }
        }
    }

    private static boolean earth(World world, Pos p) {
        Material m = world.getType(p.x(), p.y(), p.z());
        return m.isOccluding() && ObraItems.natural(m);
    }

    private String blocked(World world, Set<Pos> going, ObraTurn turn, Predicate<Block> canReplace) {
        for (Pos p : going) {
            Pos to = turn.map(p);
            Block there = world.getBlockAt(to.x(), to.y(), to.z());
            if (going.contains(to)) {
                return "o lugar novo encosta no antigo";
            }
            if (!canReplace.test(there) && !world.getType(p.x(), p.y(), p.z()).isAir()) {
                ObraSiteJudge.Report detail = ObraSiteJudge.judge(
                        new Rect(to.x(), to.z(), to.x(), to.z()), to.y(), to.y(), lookup(world));
                if (!detail.canBuild() && detail.reason() != null) {
                    return detail.reason();
                }
                return "já há algo construído em " + to.x() + ", " + to.y() + ", " + to.z();
            }
        }
        return null;
    }

    /** The building itself changes place. Nothing here waits, so nobody can take or leave anything in between. */
    private String swap(Job job, Move move, ObraModel old, ObraTurn turn, Location aside, Predicate<Block> canReplace) {
        World world = Bukkit.getWorld(job.world);
        Set<Pos> going = going(job, old);
        ObraModel model;
        ObraModel before;
        try {
            model = builder.instance(move.to.site());
            before = builder.before(job.site, 0);
        } catch (IOException e) {
            return e.getMessage();
        }
        Set<Pos> prepared = model.blocks().keySet();
        Map<Pos, Pos> places = new LinkedHashMap<>();
        for (Pos p : going) {
            Pos to = turn.map(p);
            if (!canReplace.test(world.getBlockAt(to.x(), to.y(), to.z())) && !prepared.contains(to)) {
                if (world.getType(p.x(), p.y(), p.z()).isAir()) {
                    continue;
                }
                return "alguém construiu no lugar novo";
            }
            places.put(p, to);
        }
        int floor = floor(job, old);
        List<Entity> inside = inside(world, going, floor, false);
        Set<Pos> there = new HashSet<>(places.values());
        inside(world, there, floor + move.to.y() - job.y, true).forEach(e -> e.teleport(aside));

        Map<Pos, BlockState> tiles = new LinkedHashMap<>();
        Map<Pos, BlockData> blocks = new LinkedHashMap<>();
        Map<Location, Location> chests = new HashMap<>();
        Map<Pos, String> oldBlocks = old.blocks();
        places.forEach((from, to) -> {
            Block block = world.getBlockAt(from.x(), from.y(), from.z());
            BlockData data = block.getBlockData().clone();
            data.rotate(turn.rotation());
            if (lump(job, block, oldBlocks.get(from))) {
                return; // a bit of hill or a trunk that got into it stays behind
            }
            blocks.put(to, data);
            if (block.getState(false) instanceof TileState live) {
                if (live instanceof InventoryHolder holder) {
                    new ArrayList<>(holder.getInventory().getViewers()).forEach(v -> v.closeInventory());
                    chests.put(block.getLocation(), turn.block(block.getLocation()));
                }
                BlockState copy = block.getState().copy(new Location(world, to.x(), to.y(), to.z()));
                copy.setBlockData(data);
                tiles.put(to, copy);
            }
            if (Tag.BEDS.isTagged(block.getType()) || block.getType() == Material.RESPAWN_ANCHOR) {
                move.beds.put(text(from), text(to));
            }
        });
        Set<Pos> known = before == null ? Set.of() : before.blocks().keySet();
        BlockData air = Material.AIR.createBlockData();
        BlockData dirt = Material.DIRT.createBlockData();
        places.keySet().forEach(p -> {
            Block block = world.getBlockAt(p.x(), p.y(), p.z());
            if (block.getState(false) instanceof InventoryHolder holder) {
                holder.getInventory().clear(); // its copy has everything
            }
            block.setBlockData(p.y() < floor && !known.contains(p) ? dirt : air, false);
        });
        blocks.forEach((p, data) -> {
            if (tiles.containsKey(p)) {
                tiles.get(p).update(true, false);
            } else {
                world.getBlockAt(p.x(), p.y(), p.z()).setBlockData(data, false);
            }
        });
        ObraBuilder.mendHalfChests(blocks.keySet().stream().map(p -> world.getBlockAt(p.x(), p.y(), p.z())).toList());
        for (Entity e : inside) {
            carry(e, turn);
        }
        Bukkit.getOnlinePlayers().forEach(p -> sleepAgain(p, List.of(move)));

        Location mark = CivsDesigner.mark(job);
        if (!ObraSmall.is(job.type) && !plugin.getCivsHook().moveBuilding(mark, turn::block, turn.turns())) {
            plugin.getLogger().severe("O Civs não mudou " + job.type + " de " + mark.toVector() + " para "
                    + turn.to());
        }
        places.keySet().forEach(p -> plugin.getCivsHook().moveLoggedBlock(new Location(world, p.x(), p.y(), p.z()),
                turn.block(new Location(world, p.x(), p.y(), p.z()))));
        designer.unindex(job);
        String post = move.to.post();
        job.place(move.to);
        if (job.who != null && post == null) {
            job.post = CivsDesigner.post(job, model);
            move.to = job.place();
        }
        designer.index(job);
        move.phase = Move.CLEANING;
        designer.save();
        world.save();
        designer.moved(job);
        plugin.getVillageStorageService().chestsMoved(chests);
        Bukkit.getPluginManager().callEvent(new BuildingMovedEvent(chests));
        return null;
    }

    /** Ground where the drawing has air. A trunk in a building that players run may be theirs. */
    static boolean lump(Job job, Block block, String drawn) {
        Material m = block.getType();
        return ObraGrid.AIR.equals(drawn) && m.isSolid() && ObraItems.natural(m)
                && (ObraItems.earth(m) || ObraSmall.is(job.type));
    }

    private static String text(Pos p) {
        return p.x() + "," + p.y() + "," + p.z();
    }

    /** Whoever and whatever is in the building: pictures on its walls, animals, people, things on the floor. */
    private List<Entity> inside(World world, Set<Pos> places, int floor, boolean living) {
        BoundingBox box = null;
        for (Pos p : places) {
            BoundingBox one = new BoundingBox(p.x(), p.y(), p.z(), p.x() + 1, p.y() + 1, p.z() + 1);
            box = box == null ? one : box.union(one);
        }
        List<Entity> out = new ArrayList<>();
        for (Entity e : world.getNearbyEntities(box.clone().expand(1))) {
            Location at = e.getLocation();
            boolean here = e instanceof Hanging hanging
                    ? places.contains(pos(at.getBlock().getRelative(hanging.getAttachedFace())))
                    : at.getY() >= floor - ROOTS && box.contains(at.toVector());
            if (here && !(e instanceof LeashHitch) && !e.isInsideVehicle() && designer.stranger(e)
                    && (!living || !(e instanceof Hanging))) {
                out.add(e);
            }
        }
        return out;
    }

    private static void carry(Entity e, ObraTurn turn) {
        List<Entity> riders = List.copyOf(e.getPassengers());
        riders.forEach(e::removePassenger);
        if (e instanceof Hanging hanging) {
            org.bukkit.block.BlockFace facing = turn.map(hanging.getFacing());
            hanging.teleport(turn.map(hanging.getLocation()));
            hanging.setFacingDirection(facing, true);
        } else {
            e.teleport(turn.map(e.getLocation()));
        }
        riders.forEach(r -> {
            r.teleport(e.getLocation());
            e.addPassenger(r);
        });
        if (e instanceof Villager villager) {
            for (MemoryKey<Location> key : List.of(MemoryKey.HOME, MemoryKey.JOB_SITE, MemoryKey.MEETING_POINT)) {
                Location known = villager.getMemory(key);
                if (known != null) { // only what moved with it stands there now
                    Location there = turn.block(known);
                    if (known.getBlock().getType().isAir() && !there.getBlock().getType().isAir()) {
                        villager.setMemory(key, there);
                    }
                }
            }
        }
    }

    /** Players who sleep in a bed that moved keep waking up in it. */
    void sleepAgain(Player player) {
        sleepAgain(player, state.moves);
    }

    private static void sleepAgain(Player player, List<Move> moves) {
        Location bed = player.getRespawnLocation(false);
        if (bed == null) {
            return;
        }
        Pos at = new Pos(bed.getBlockX(), bed.getBlockY(), bed.getBlockZ());
        boolean changed = false;
        for (Move move : moves) {
            for (int dy = 0; dy >= -1; dy--) { // Minecraft may give the block or the place above it
                String to = move.beds.get(text(new Pos(at.x(), at.y() + dy, at.z())));
                if (to != null && !Tag.BEDS.isTagged(bed.getWorld().getType(at.x(), at.y() + dy, at.z()))) {
                    String[] p = to.split(",");
                    at = new Pos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
                    changed = true;
                    break;
                }
            }
        }
        if (changed) {
            player.setRespawnLocation(new Location(bed.getWorld(), at.x(), at.y(), at.z(), bed.getYaw(), 0), false);
        }
    }

    // ---- the old place ------------------------------------------------------

    private void clean(Job job, Move move, Runnable done) {
        World world = Bukkit.getWorld(job.world);
        undoPlace(world, move.from.site(), CivsDesigner.outside(job), () -> {
            move.phase = null;
            designer.save();
            done.run();
        });
    }

    /** Gives a place back its ground, first under the building and then around it. The drawings stay on record. */
    private void undoPlace(World world, String site, Location aside, Runnable done) {
        undoOne(world, site, aside, () -> undoOne(world, site + LEVELLED, aside, done));
    }

    private void undoOne(World world, String site, Location aside, Runnable done) {
        try {
            ObraModel model = builder.instance(site);
            builder.forget(site);
            if (model == null || !builder.hasBackup(site)
                    || !builder.undo(site, model, List.of(), 0, world, pace(), aside, done)) {
                done.run();
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Terreno de " + site + ": " + e.getMessage());
            done.run();
        }
    }

    /** Finishes or takes back the trips that a restart interrupted. */
    void resume() {
        for (Move move : List.copyOf(state.moves)) {
            Job job = state.jobs.get(move.job);
            World world = job == null ? null : Bukkit.getWorld(job.world);
            if (move.phase == null || world == null) {
                continue;
            }
            busy.add(job.id);
            if (move.phase.equals(Move.CLEANING)) {
                clean(job, move, () -> busy.remove(job.id));
            } else {
                undoPlace(world, move.to.site(), CivsDesigner.outside(job), () -> {
                    forget(move.to.site(), move);
                    state.moves.remove(move);
                    busy.remove(job.id);
                    designer.save();
                });
            }
        }
    }

    /** Drops the files of a place that no other trip needs. */
    private void forget(String site, Move except) {
        if (state.moves.stream().noneMatch(m -> m != except && (m.from.site().equals(site)
                || m.to.site().equals(site))) && state.jobs.values().stream().noneMatch(j -> j.site.equals(site))) {
            builder.dropInstance(site);
            builder.dropInstance(site + LEVELLED);
            builder.dropBackup(site, 0);
            builder.dropBackup(site + LEVELLED, 0);
        }
    }

    /** The building is gone or was rebuilt, or its trips are too old to undo. */
    void drop(List<Move> old) {
        state.moves.removeAll(old);
        old.forEach(m -> {
            forget(m.from.site(), null);
            forget(m.to.site(), null);
        });
    }

    /** Places in use besides the ones where buildings stand. */
    List<Rect> reserved(World world) {
        List<Rect> out = new ArrayList<>();
        for (Move move : state.moves) {
            Job job = state.jobs.get(move.job);
            if (move.phase != null && job != null && job.world.equals(world.getName())) {
                for (Place p : List.of(move.from, move.to)) {
                    out.add(new Rect(p.x() - job.radius, p.z() - job.radius, p.x() + job.radius, p.z() + job.radius));
                }
            }
        }
        return out;
    }
}
