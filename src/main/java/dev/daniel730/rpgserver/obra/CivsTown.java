package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.CivsJobs.Batch;
import dev.daniel730.rpgserver.obra.CivsJobs.Job;
import dev.daniel730.rpgserver.obra.CivsJobs.Move;
import dev.daniel730.rpgserver.obra.CivsJobs.Next;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;

/**
 * Moves the finished buildings of a town: one where its owner points, or all of them after a plan that also leaves
 * room for the great buildings. Whatever was done together is undone together, roads included.
 */
final class CivsTown {

    private static final int KEPT = 5;          // batches of each town that can still be undone
    private static final int AROUND = 28;       // blocks read beyond the town
    /** Times that the master repairs what an inspection finds after a job. */
    private static final int ROUNDS = 3;
    /** Ground around a single building that moved which the master may touch; the rest of the town stays as it is. */
    private static final int NEARBY = 8;
    /** Ground beyond it that tells how high its edge should be. */
    /** How far below the middle of a town its walls and fences are looked at. */
    private static final int DEEP = 48;
    private static final int MARGIN = 4;
    private static final int PLAZA = 12;       // the middle of the town keeps the sky
    private static final long SHOWN = 20 * 90L; // ticks that the outlines of a plan stay

    private final Map<String, Optional<ObraOriginal>> originals = new HashMap<>();

    /** A plan that nobody accepted yet. */
    record Proposal(TownSnapshot town, World world, boolean tidy, ObraPlanner.Plan plan,
                    Map<String, ObraLots.Design> designs, List<Fence> walls, Map<String, Found> found,
                    Set<Long> streets, ObraMasterPlan.Result master, int npcPoiCount,
                    List<ObraService.NpcPoi> npcPois, Room room, List<ObraLedge> ledges, ObraModel rock) {
        Proposal(TownSnapshot town, World world, boolean tidy, ObraPlanner.Plan plan,
                 Map<String, ObraLots.Design> designs, List<Fence> walls, Map<String, Found> found,
                 Set<Long> streets, ObraMasterPlan.Result master, int npcPoiCount, List<ObraService.NpcPoi> npcPois) {
            this(town, world, tidy, plan, designs, walls, found, streets, master, npcPoiCount, npcPois, Room.NONE,
                    List.of(), null);
        }

        Proposal with(Room room) {
            return new Proposal(town, world, tidy, plan, designs, walls, found, streets, master, npcPoiCount, npcPois,
                    room, ledges, rock);
        }

        /** {@code ledges}: new ground of the mountain that this plan counts on, made of the {@code rock}. */
        Proposal over(ObraPlanner.Plan plan, List<ObraLedge> ledges, ObraModel rock) {
            return new Proposal(town, world, tidy, plan, designs, walls, found, streets, master, npcPoiCount, npcPois,
                    room, ledges, rock);
        }

        /** Where a great work that stands goes, by its id. */
        Map<String, Spot> works() {
            Map<String, Spot> out = new LinkedHashMap<>();
            plan.lots().forEach((kind, spot) -> {
                if (kind.startsWith(ObraPlanner.Lot.STANDING)) {
                    out.put(kind.substring(ObraPlanner.Lot.STANDING.length()), spot);
                }
            });
            return out;
        }

        /** Kinds of great work that got room, or did not. */
        List<String> kinds(boolean placed) {
            return designs.keySet().stream().filter(k -> !k.startsWith(ObraPlanner.Lot.STANDING)
                    && plan.lots().containsKey(k) == placed).toList();
        }

        /** Works that stand on the way of a wall and have nowhere to go. */
        List<String> stuck() {
            return designs.keySet().stream().filter(k -> k.startsWith(ObraPlanner.Lot.STANDING)
                    && !plan.lots().containsKey(k)).map(k -> k.substring(1)).toList();
        }

        /** Walls that are raised again. */
        List<Fence> again() {
            return walls.stream().filter(Fence::again).toList();
        }

        boolean empty() {
            return moving() == 0 && ledges.isEmpty() && plan.lots().isEmpty() && again().isEmpty()
                    && (master == null || master.terraformingModel().blocks().isEmpty()) && room.fresh.isEmpty();
        }

        /** Whether the plan leaves this ground alone. */
        boolean spares(Rect r) {
            return plan.steps().stream().noneMatch(s -> ObraPlanner.touch(r, s.piece().rect(s.to())))
                    && plan.lots().entrySet().stream().noneMatch(e -> ObraPlanner.touch(r,
                    designs.get(e.getKey()).shape().rect(e.getValue())))
                    && (master == null || master.terraces().stream().noneMatch(t -> ObraPlanner.touch(r,
                    t.area().grow(t.apron()))) && !on(master.roads(), r));
        }

        /** Buildings that end up somewhere else. */
        int moving() {
            return (int) plan.steps().stream().map(s -> s.piece().id()).distinct().count();
        }
    }

    /**
     * Ground that a plan keeps for the next type of the town. {@code waiting}: plots of the town that are ready;
     * {@code fresh}: the ones that are made ready along with it, and how; {@code kept}: what they wait for.
     */
    record Room(List<ObraMasterPlan.Terrace> waiting, List<ObraMasterPlan.Terrace> fresh, ObraModel model,
                ObraNeeds.Kept kept) {
        static final Room NONE = new Room(List.of(), List.of(), null, ObraNeeds.Kept.NONE);

        List<ObraMasterPlan.Terrace> reserved() {
            return java.util.stream.Stream.concat(waiting.stream(), fresh.stream()).filter(kept::holds).toList();
        }
    }

    /** A building that somebody made by hand, as it stands, and the ground that it leaves behind. */
    record Found(Job job, ObraModel model, ObraModel ground) {
    }

    /**
     * A wall around the town as it is best drawn now. {@code again}: the one that stands has holes or gates that
     * lead nowhere, so it is raised again like that. A town that was drawn anew keeps the walls that it got then.
     */
    record Fence(ObraState.Work work, int radius, String gates, Set<Long> columns, Set<Long> yielding,
                 boolean again) {
        /** {@code great}: a great work, for which the wall gives up a tower. */
        boolean touches(Rect r, boolean great) {
            for (int x = r.minX(); x <= r.maxX(); x++) {
                for (int z = r.minZ(); z <= r.maxZ(); z++) {
                    long c = ObraTerraform.columnKey(x, z);
                    if (columns.contains(c) && !(great && yielding.contains(c))) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /** What a wall is drawn from, read on the main thread. */
    private record Ring(ObraState.Work work, ObraDefinition obra, int radius, Map<String, ObraWalls.Gate> fixed,
                        Set<Long> standing) {
    }

    private record Standing(ObraState.Work work, ObraLots.Design design, Rect rect) {
    }

    /** Columns that a wall may lack before it is worth raising it again. */
    private static final int HOLES = 60;
    /** Works this close to the line of a wall may be on its way. */
    private static final int NEAR = ObraGates.ROAD + 2;

    private final RpgServerPlugin plugin;
    private final CivsDesigner designer;
    private final ObraService obras;
    private final ObraBuilder builder;
    private final CivsJobs state;
    private final ObraPlacement placement;
    private final ObraRefit refit;
    private final Map<UUID, Set<Location>> outlines = new HashMap<>();
    /** Terrain history snapshot per running batch so {@code Desfazer} reverts baseline/playerEdited on disk. */
    /** Made by people, as they stood when the work that goes on began, and the batch of that work. */
    private List<ObraStairs.Stairs> stairs = List.of();
    private String spared;

    CivsTown(RpgServerPlugin plugin, CivsDesigner designer, ObraService obras, ObraBuilder builder, CivsJobs state,
             ObraPlacement placement, ObraRefit refit) {
        this.plugin = plugin;
        this.designer = designer;
        this.obras = obras;
        this.builder = builder;
        this.state = state;
        this.placement = placement;
        this.refit = refit;
    }

    /** Buildings of the same trade are neighbours. */
    static String group(String type) {
        if (type.equals("@horta") || type.equals("greenhouse") || type.equals("mill") || type.equals("apiary")
                || type.equals("allay_gathering") || type.contains("farm") || type.contains("ranch")
                || type.contains("lumberyard") || type.contains("pasture") || type.contains("barn")) {
            return "campo";
        }
        if (type.contains("shop") || type.contains("market") || type.contains("warehouse") || type.contains("bank")) {
            return "comercio";
        }
        if (type.equals("@casa") || type.equals("shelter") || type.equals("shack") || type.equals("npc_hovel")
                || type.contains("house") || type.contains("inn") || type.contains("tavern")) {
            return "casas";
        }
        return type.startsWith("@") ? "luzes" : "oficinas";
    }

    /** Only these get a street of their own; people walk over the grass to a plain house or a field. */
    static boolean main(String type) {
        return type.equals("@praca") || group(type).equals("comercio") && !type.contains("shop")
                || MAIN.stream().anyMatch(type::contains);
    }

    private static final List<String> MAIN = List.of("town_hall", "council", "capitol", "palace", "embassy", "inn",
            "tavern", "arena", "university", "barracks", "hospital");

    private static Rect rect(Job job) {
        return new Rect(job.x - job.radius, job.z - job.radius, job.x + job.radius, job.z + job.radius);
    }

    private Batch running() {
        return state.batches.values().stream().filter(b -> b.stage != null).findFirst().orElse(null);
    }

    /** Places that a plan still has to fill. */
    List<Rect> reserved(World world) {
        List<Rect> out = new ArrayList<>();
        for (Batch batch : state.batches.values()) {
            for (Next next : batch.todo) {
                Job job = state.jobs.get(next.job());
                if (batch.stage != null && job != null && job.world.equals(world.getName())) {
                    out.add(new Rect(next.x() - job.radius, next.z() - job.radius, next.x() + job.radius,
                            next.z() + job.radius));
                }
            }
        }
        return out;
    }

    // ---- one building -------------------------------------------------------

    /** Whether a floor in the air ends at the walls of a building, on at least a quarter of the way round it. */
    static boolean onDeck(Rect r, Set<Long> decks) {
        Set<Long> edge = columns(r.grow(2));
        edge.removeAll(columns(r));
        int all = edge.size();
        edge.retainAll(decks);
        return edge.size() * 4 >= all;
    }

    private static Set<Long> columns(Rect r) {
        Set<Long> out = new HashSet<>();
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                out.add(ObraTerraform.columnKey(x, z));
            }
        }
        return out;
    }

    /** Hands a finished building to the player's crosshair to choose its new place. */
    void choose(Player player, Job job) {
        String refusal = running() != null ? "o mestre ainda está mudando outra" : designer.mover().refusal(job);
        World world = Bukkit.getWorld(job.world);
        if (refusal != null || !player.getWorld().equals(world)) {
            player.sendMessage("§eNão dá para mudar " + job.name + " de lugar agora: "
                    + (refusal == null ? "chegue mais perto dela" : refusal) + ".");
            return;
        }
        TownSnapshot town = obras.town(job.town != null ? job.town
                : plugin.getCivsHook().townNameAt(CivsDesigner.mark(job)));
        Location centre = town == null ? CivsDesigner.mark(job) : town.center();
        int reach = town == null ? 60 : town.radius();
        ObraShape shape = CivsMover.shape(job, designer.model(job));
        plugin.getHudMessageService().show(player, Component.text("§6O mestre está medindo o terreno..."));
        ObraTerrain.scan(plugin, world, centre.getBlockX(), centre.getBlockZ(), reach + 8,
                ObraTerrain.reference(player.getLocation()), terrain -> {
                    if (terrain == null || !player.isOnline() || !player.getWorld().equals(world)) {
                        return;
                    }
                    Map<ObraMasterPlan.Terrace, ObraNeeds.Need> reserved = town == null ? Map.of()
                            : reserved(player, world, town.name(), terrain, job.type);
                    designer.survey(world, terrain);
                    obras.holdLots(world, terrain, null);
                    reserved.keySet().forEach(t -> terrain.hold(t.area()));
                    ObraPlacement.Area area = new ObraPlacement.Area(terrain, centre.getBlockX(), centre.getBlockZ(),
                            reach, ObraTerraform.MAX_SPREAD, town == null ? "fica longe demais" : "fica fora da vila",
                            true);
                    Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                        List<Spot> spots = shape.suggest(terrain, centre.getBlockX(), centre.getBlockZ(), reach,
                                reach, ObraTerraform.MAX_SPREAD, 5);
                        Bukkit.getScheduler().runTask(plugin, () -> placement.start(player,
                                new ObraPlacement.Request(job.name, shape, s -> s, area, spots, -1, null,
                                        controls(player, job, shape, reserved))));
                    });
                });
    }

    private ObraPlacement.Controls controls(Player player, Job job, ObraShape shape,
                                           Map<ObraMasterPlan.Terrace, ObraNeeds.Need> reserved) {
        World world = Bukkit.getWorld(job.world);
        return new ObraPlacement.Controls() {
            @Override
            public void confirm(Spot at) {
                String refusal = running() != null ? "o mestre ainda está mudando outra"
                        : designer.mover().refusal(job);
                if (refusal != null) {
                    player.sendMessage("§cNão deu para mudar: " + refusal + ".");
                    return;
                }
                String town = job.town != null ? job.town : plugin.getCivsHook().townNameAt(CivsDesigner.mark(job));
                Batch batch = batch(town == null ? "" : town, player);
                batch.stage = Batch.MOVING;
                player.sendMessage("§6⚒ Mudando " + job.name + " de lugar...");
                designer.mover().move(job, at, batch.id, why -> {
                    if (why != null) {
                        state.batches.remove(batch.id);
                        designer.save();
                        player.sendMessage("§cNão deu para mudar " + job.name + ": " + why + ".");
                        return;
                    }
                    batch.stage = Batch.PAVING;
                    go(batch);
                });
            }

            @Override
            public String check(Spot at) {
                ObraLots.Lot lot = obras.lotAt(world, shape.rect(at));
                return lot != null ? obras.lotNotice(lot) : notice(reserved, shape.rect(at), at.y());
            }
        };
    }

    // ---- ground for the next type of the town --------------------------------

    /** Which of the {@code waiting} plots are kept for buildings that the town needs to grow. */
    ObraNeeds.Kept kept(Player player, World world, String town, List<ObraMasterPlan.Terrace> waiting,
                        ObraTerrain under) {
        return ObraNeeds.keep(needs(player, world, town), open(waiting, under));
    }

    private List<ObraNeeds.Need> needs(Player player, World world, String town) {
        return obras.needs(player, town, state.jobs.values().stream().filter(j -> j.active()
                && j.world.equals(world.getName()) && town.equalsIgnoreCase(j.town != null ? j.town
                : plugin.getCivsHook().townNameAt(CivsDesigner.mark(j)))).map(j -> j.type).toList());
    }

    /** Under a low floor nobody knows whether the building fits. */
    private static List<ObraMasterPlan.Terrace> open(List<ObraMasterPlan.Terrace> plots, ObraTerrain under) {
        return plots.stream().filter(t -> !ObraPlots.low(under, t)).toList();
    }

    private Map<ObraMasterPlan.Terrace, ObraNeeds.Need> reserved(Player player, World world, String town,
                                                                 ObraTerrain terrain, String type) {
        ObraTerrain under = terrain.under();
        List<ObraMasterPlan.Terrace> waiting = waiting(world, town, terrain, under);
        return reserved(kept(player, world, town, waiting, under), waiting, type);
    }

    /** The plots where a building of this type may not go, and what they wait for. */
    static Map<ObraMasterPlan.Terrace, ObraNeeds.Need> reserved(ObraNeeds.Kept kept,
                                                                List<ObraMasterPlan.Terrace> plots, String type) {
        Map<ObraMasterPlan.Terrace, ObraNeeds.Need> out = new LinkedHashMap<>();
        plots.stream().filter(t -> kept.refuses(t, type)).forEach(t -> out.put(t, kept.plots().get(t.id())));
        return out;
    }

    /** Why nothing else goes there, or null. */
    static String notice(Map<ObraMasterPlan.Terrace, ObraNeeds.Need> reserved, Rect r, int y) {
        return reserved.entrySet().stream().filter(e -> ObraPlanner.touch(e.getKey().area(), r)
                        && Math.abs(y - 1 - e.getKey().targetY()) < ObraPlots.HEADROOM)
                .map(e -> "lugar guardado para " + e.getValue().name() + ", que a vila precisa para crescer; o dono"
                        + " libera em /obra").findFirst().orElse(null);
    }

    /** Reads the town to tell the {@code then} which plots wait for what. */
    void room(Player player, String name, Consumer<Room> then) {
        TownSnapshot town = obras.town(name);
        World world = town == null ? null : town.center().getWorld();
        if (world == null) {
            return;
        }
        ObraTerrain.scan(plugin, world, town.center().getBlockX(), town.center().getBlockZ(), town.radius() + AROUND,
                terrain -> {
                    if (terrain != null) {
                        ObraTerrain under = terrain.under();
                        List<ObraMasterPlan.Terrace> waiting = waiting(world, name, terrain, under);
                        then.accept(new Room(waiting, List.of(), null, kept(player, world, name, waiting, under)));
                    }
                });
    }

    // ---- the plan -----------------------------------------------------------

    /** Why nobody can plan the town now, or null. */
    String busy() {
        Batch batch = running();
        return batch == null ? null : "o mestre ainda está mudando construções em " + batch.town;
    }

    /** Draws the town anew. {@code tidy}: every building in rows; otherwise only what is in the way moves. */
    void propose(Player player, String name, boolean tidy, Consumer<Proposal> then) {
        if (busy() != null || !obras.mayChoose(player, name) || obras.town(name) == null) {
            propose(player, name, tidy, Room.NONE, then); // says why not
        } else if (tidy) { // room for what the town needs to grow comes before everything else
            plots(player, name, false, p -> propose(player, name, true, p.room(), then));
        } else {
            room(player, name, room -> propose(player, name, false, room, then));
        }
    }

    private void propose(Player player, String name, boolean tidy, Room room, Consumer<Proposal> then) {
        TownSnapshot town = obras.town(name);
        World world = town == null ? null : town.center().getWorld();
        if (world == null || !obras.mayChoose(player, name)) {
            player.sendMessage("§cSó o dono de " + name + " muda as construções de lugar.");
            return;
        }
        if (busy() != null) {
            player.sendMessage("§eEspere um pouco: " + busy() + ".");
            return;
        }
        plugin.getHudMessageService().show(player, Component.text("§6O mestre está desenhando a vila nova, leva até um minuto..."));
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        ObraTerrain.scan(plugin, world, cx, cz, town.radius() + AROUND, terrain -> {
            if (terrain == null) {
                player.sendMessage("§cNão deu para ler o terreno da vila.");
                return;
            }
            Set<Long> decks = terrain.lowerDecks();
            Set<Long> floors = Set.copyOf(decks);
            List<ObraStairs.Stairs> flights = stairs(world, terrain);
            applyTerrainLayers(name, terrain, flights);
            Map<String, Found> found = found(player, town, world, terrain);
            Map<Job, ObraPlanner.Piece> pieces = pieces(player, town, world, terrain, found);
            Bukkit.getScheduler().runTask(plugin, () -> { // one tick must not carry all of it
            List<ObraModel> roadBefores = new ArrayList<>();
            Set<Pos> raised = new HashSet<>();
            for (String road : builder.saved(ObraService.roadPrefix(name)).reversed()) {
                try {
                    ObraModel copy = builder.before(road, 0);
                    if (copy != null) {
                        // the paving stays, but a bridge or a lamp of a road keeps no work away: all is drawn again
                        ObraModel over = onTaken(copy, terrain);
                        raised.addAll(over.blocks().keySet());
                        roadBefores.add(tidy ? copy : over);
                    }
                } catch (IOException e) {
                    plugin.getLogger().warning("Caminho " + road + ": " + e.getMessage());
                }
            }
            if (!roadBefores.isEmpty()) {
                obras.bare(terrain, world, roadBefores);
            }
            Bukkit.getScheduler().runTask(plugin, () -> { // one tick must not carry all of it
            Set<Location> marks = new HashSet<>();
            pieces.keySet().forEach(j -> marks.add(CivsDesigner.mark(j)));
            Set<Location> empty = plugin.getCivsHook().emptyRegions(world, ObraItems::natural);
            List<int[]> rects = plugin.getCivsHook().regionRectsExcept(world, marks);
            pieces.values().forEach(p -> decks.removeAll(columns(p.rect(p.at()))));
            decks.forEach(c -> terrain.take(ObraTerraform.columnX(c), ObraTerraform.columnZ(c),
                    ObraTerraform.columnX(c), ObraTerraform.columnZ(c))); // no room under a floor, nor in it
            marks.addAll(empty); // a street may cross them, but nothing gets built there
            plugin.getCivsHook().regionRectsExcept(world, marks)
                    .forEach(r -> terrain.take(r[0], r[1], r[2], r[3]));
            Set<Long> loose = loose(world, terrain, cx, cz, town.radius());
            // What the mover takes away is free for the planner too. Before the reserves, which stay whole.
            Set<Pos> rubble = new HashSet<>();
            Set<Long> scrap = designer.mover().clearScrap(world, terrain, cx, cz, town.radius(), rubble,
                    raised);
            designer.mover().agreed(name, rubble);
            Bukkit.getScheduler().runTask(plugin, () -> { // one tick must not carry all of it
            boolean whole = tidy && healed(name, world, terrain, pieces, rubble, cx, cz, town.radius());
            Bukkit.getScheduler().runTask(plugin, () -> { // one tick must not carry all of it
            List<Ring> rings = new ArrayList<>();
            List<Standing> standing = new ArrayList<>();
            List<Standing> finished = new ArrayList<>();
            try {
                read(town, world, terrain, rings, standing, finished);
            } catch (IOException e) {
                plugin.getLogger().warning("Muralhas de " + name + ": " + e.getMessage());
            }
            // somebody made a floor in the air for these: they stay, whatever goes on under it
            Set<Standing> upstairs = new HashSet<>(standing);
            upstairs.addAll(finished);
            upstairs.removeIf(s -> s.work.done == 0 || !onDeck(s.rect, floors));
            standing.removeAll(upstairs);
            finished.removeAll(upstairs);
            finished.addAll(upstairs);
            Set<ObraState.Work> apart = new HashSet<>();
            rings.forEach(r -> apart.add(r.work));
            standing.forEach(s -> apart.add(s.work));
            finished.forEach(s -> apart.add(s.work));
            obras.reserve(world, terrain, apart);
            designer.reserve(world, terrain, pieces.keySet());
            Bukkit.getScheduler().runTask(plugin, () -> { // one tick must not carry all of it
            List<ObraService.NpcPoi> npcPois = obras.townNpcPois(name, world, cx, cz, town.radius());
            List<Point> npcPoiPoints = new ArrayList<>();
            for (ObraService.NpcPoi poi : npcPois) {
                if (poi.plaza() && poi.at() != null) {
                    int nx = poi.at().getBlockX();
                    int nz = poi.at().getBlockZ();
                    int rr = poi.reserveRadius();
                    terrain.take(nx - rr, nz - rr, nx + rr, nz + rr);
                    npcPoiPoints.add(new Point(nx, nz));
                }
            }
            List<Point> fixedDoorPoints = new ArrayList<>();
            obras.entranceDetails(name).forEach(e -> fixedDoorPoints.add(e.at()));
            loose.removeIf(c -> terrain.taken(ObraTerraform.columnX(c), ObraTerraform.columnZ(c)));
            loose.forEach(c -> terrain.take(ObraTerraform.columnX(c), ObraTerraform.columnZ(c),
                    ObraTerraform.columnX(c), ObraTerraform.columnZ(c)));
            scrap.removeIf(c -> terrain.taken(ObraTerraform.columnX(c), ObraTerraform.columnZ(c)));
            loose.addAll(scrap);
            spare(terrain, flights);
            flights.forEach(s -> s.blocks().forEach(p -> loose.remove(ObraTerraform.columnKey(p.x(), p.z()))));
            long drawn = whole ? state.drawn(name) : Long.MIN_VALUE;
            Set<String> staying = new HashSet<>();
            pieces.keySet().stream().filter(j -> CivsJobs.before(j.id, drawn)).forEach(j -> staying.add(j.id));
            Map<String, List<ObraLots.Design>> kinds = new LinkedHashMap<>();
            obras.unplacedKinds(name).forEach(k -> kinds.put(k, obras.designs(name, k)));
            kinds.values().removeIf(List::isEmpty);
            int[][] tops = whole ? tops(world, terrain, rects) : null;
            Set<Long> sky = new HashSet<>(columns(around(new Point(cx, cz), PLAZA)));
            standing.forEach(s -> sky.addAll(columns(s.rect.grow(2))));
            finished.forEach(s -> sky.addAll(columns(s.rect.grow(2))));
            flights.forEach(s -> s.blocks().forEach(p -> sky.add(ObraTerraform.columnKey(p.x(), p.z()))));
            room.reserved().forEach(t -> sky.addAll(columns(t.area().grow(1))));
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                List<Standing> built = new ArrayList<>(finished);
                built.removeAll(upstairs);
                standing.stream().filter(s -> s.work.done > 0).forEach(built::add);
                Function<ObraTerrain, Proposal> best = land -> {
                    BiFunction<Standing, Boolean, Proposal> draft = (freed, around) -> draft(land.copy(), cx, cz, town,
                            world, tidy, whole, staying, found, List.copyOf(pieces.values()), rings, standing, finished, freed, around,
                            rects, loose, kinds, npcPoiPoints, npcPois, fixedDoorPoints);
                    return roomier(draft.apply(null, false), built, freed -> draft.apply(freed, true));
                };
                Proposal flat = keeping(terrain, room, best);
                Proposal done = whole ? ledges(flat, terrain, pieces.values(), tops, sky, cx, cz, town.radius()) : flat;
                Bukkit.getScheduler().runTask(plugin, () -> then.accept(done.ledges.isEmpty() ? done
                        : done.over(done.plan, done.ledges, rock(world, terrain, done.ledges))));
            });
            });});});});});
        });
    }

    /** Gives the buildings without a place one on a ledge of the mountain. Crops keep the sun. */
    static Proposal ledges(Proposal now, ObraTerrain terrain, java.util.Collection<ObraPlanner.Piece> pieces,
                           int[][] tops, Set<Long> sky, int cx, int cz, int radius) {
        List<ObraPlanner.Piece> homeless = pieces.stream().filter(p -> !p.id().isEmpty() && now.plan.without().contains(p.id())
                && now.plan.steps().stream().noneMatch(s -> s.piece().id().equals(p.id()))).toList();
        if (homeless.isEmpty()) {
            return now;
        }
        ObraTerrain land = terrain.copy();
        Set<Long> barred = new HashSet<>(sky);
        now.walls.forEach(w -> barred.addAll(w.columns));
        now.plan.steps().forEach(s -> barred.addAll(columns(s.piece().rect(s.to()).grow(1))));
        now.plan.lots().forEach((kind, spot) -> barred.addAll(columns(now.designs.get(kind).shape().rect(spot).grow(1))));
        for (ObraPlanner.Piece p : pieces) {
            take(land, p.rect(p.at()));
            if (p.group().equals("campo") && !homeless.contains(p)) {
                barred.addAll(columns(p.rect(p.at()).grow(1)));
            }
        }
        Map<ObraPlanner.Piece, ObraLedge.Place> places;
        while (true) {
            places = ObraLedge.find(land.copy(), (x, z) -> tops[x - land.x0][z - land.z0], cx, cz, radius,
                    barred::contains, homeless);
            Set<ObraPlanner.Piece> moves = places.keySet();
            List<Rect> roofs = places.values().stream().map(at -> at.ledge().area()).toList();
            List<ObraPlanner.Piece> dark = homeless.stream().filter(p -> p.group().equals("campo") && !moves.contains(p)
                    && roofs.stream().anyMatch(r -> ObraPlanner.touch(r, p.rect(p.at())))).toList();
            if (dark.isEmpty()) {
                break;
            }
            dark.forEach(p -> barred.addAll(columns(p.rect(p.at()).grow(1))));
        }
        if (places.isEmpty()) {
            return now;
        }
        List<ObraPlanner.Step> steps = new ArrayList<>(now.plan.steps());
        List<String> without = new ArrayList<>(now.plan.without());
        places.forEach((p, at) -> {
            steps.add(new ObraPlanner.Step(p, at.spot(), false));
            without.remove(p.id());
        });
        return now.over(new ObraPlanner.Plan(now.plan.lots(), steps, without),
                places.values().stream().map(ObraLedge.Place::ledge).toList(), null);
    }

    /** Highest block of every column, and the top of the regions there: the ring of the town in the sky aside. */
    private int[][] tops(World world, ObraTerrain terrain, List<int[]> regions) {
        int[][] out = new int[terrain.size][terrain.size];
        Material ring = plugin.getCivsHook().townRing();
        for (int i = 0; i < terrain.size; i++) {
            for (int j = 0; j < terrain.size; j++) {
                int x = terrain.x0 + i;
                int z = terrain.z0 + j;
                int y = world.isChunkLoaded(x >> 4, z >> 4) ? world.getHighestBlockYAt(x, z) : world.getMaxHeight();
                while (y > world.getMinHeight() && (world.getType(x, y, z).isAir() || world.getType(x, y, z) == ring)) {
                    y--;
                }
                out[i][j] = y;
            }
        }
        for (int[] r : regions) {
            for (int x = Math.max(r[0], terrain.x0); x <= Math.min(r[2], terrain.x0 + terrain.size - 1); x++) {
                for (int z = Math.max(r[1], terrain.z0); z <= Math.min(r[3], terrain.z0 + terrain.size - 1); z++) {
                    out[x - terrain.x0][z - terrain.z0] = Math.max(out[x - terrain.x0][z - terrain.z0], r[4]);
                }
            }
        }
        return out;
    }

    /** What the ledges are made of. */
    private ObraModel rock(World world, ObraTerrain terrain, List<ObraLedge> ledges) {
        ObraInspect.Ground ground = ground(world, terrain, Set.of());
        Map<Pos, String> out = new LinkedHashMap<>();
        Map<Integer, Set<Long>> floors = new java.util.TreeMap<>(); // those side by side are one
        ledges.forEach(l -> floors.computeIfAbsent(l.level(), y -> new HashSet<>()).addAll(l.columns()));
        floors.forEach((level, columns) -> {
            columns.removeIf(c -> terrain.surface(ObraTerraform.columnX(c), ObraTerraform.columnZ(c)) >= level
                    && !terrain.taken(ObraTerraform.columnX(c), ObraTerraform.columnZ(c)));
            out.putAll(ObraShelf.grow(columns, level, (x, z) -> terrain.inside(x, z) ? bare(terrain, ground, x, z) : null,
                    ground));
        });
        return ObraGrid.model(List.of(out));
    }

    /** The great works come before the plots, when there is no room for both. */
    static Proposal keeping(ObraTerrain terrain, Room room, Function<ObraTerrain, Proposal> best) {
        if (room.reserved().isEmpty()) {
            return best.apply(terrain).with(new Room(room.waiting, List.of(), null, room.kept));
        }
        ObraTerrain land = terrain.copy();
        room.reserved().forEach(t -> take(land, t.area().grow(1)));
        Proposal with = best.apply(land).with(room);
        if (with.kinds(false).isEmpty() && with.stuck().isEmpty()) {
            return with;
        }
        Proposal without = best.apply(terrain);
        return without.kinds(true).size() > with.kinds(true).size() || without.stuck().size() < with.stuck().size()
                ? without.with(new Room(room.waiting, List.of(), null, ObraNeeds.Kept.NONE)) : with;
    }

    /**
     * {@code freed}: a great work that stands and may go somewhere else this time, or null. {@code around}: the new
     * works get their place first and the streets go round them.
     */
    private static Proposal draft(ObraTerrain terrain, int cx, int cz, TownSnapshot town, World world, boolean tidy,
                                  boolean whole, Set<String> staying, Map<String, Found> found,
                                  List<ObraPlanner.Piece> all, List<Ring> rings,
                                  List<Standing> standing, List<Standing> finished, Standing freed, boolean around,
                                  List<int[]> rects, Set<Long> loose, Map<String, List<ObraLots.Design>> missing,
                                  List<Point> npcPoiPoints, List<ObraService.NpcPoi> npcPois,
                                  List<Point> fixedDoorPoints) {
        Map<String, List<ObraLots.Design>> kinds = new LinkedHashMap<>(missing);
        finished.stream().filter(s -> s != freed).forEach(s -> take(terrain, s.rect.grow(1)));
        List<Fence> walls = rings.stream().map(r -> fence(r, terrain, all, standing, staying.isEmpty())).toList();
        Set<String> evicted = new HashSet<>();
        for (Fence wall : walls) {
            all.stream().filter(p -> wall.again || !staying.contains(p.id())).filter(p -> wall.touches(p.rect(p.at()).grow(p.radius() > 1 ? 1 : 0), false))
                    .forEach(p -> evicted.add(p.id()));
        }
        List<Standing> going = new ArrayList<>(standing);
        going.removeIf(s -> s != freed && walls.stream().noneMatch(w -> w.touches(s.rect, true)) && s.work.done > 0
                && take(terrain, s.rect.grow(ObraPlanner.STREET - 1)));
        List<Rect> stay = standing.stream().filter(s -> !going.contains(s)).map(s ->
                s.rect.grow(ObraPlanner.STREET - 1)).toList();
        all.stream().filter(p -> stay.stream().anyMatch(r -> ObraPlanner.touch(r, p.rect(p.at()))))
                .forEach(p -> evicted.add(p.id()));
        walls.forEach(w -> w.columns.forEach(c -> terrain.take(ObraTerraform.columnX(c),
                ObraTerraform.columnZ(c), ObraTerraform.columnX(c), ObraTerraform.columnZ(c))));
        List<Rect> soft = new ArrayList<>(all.stream().map(ObraPlanner.Piece::walls).toList());
        if (freed != null && !going.contains(freed)) {
            going.add(freed);
        }
        going.stream().filter(s -> s.work.done == 0).forEach(s -> soft.add(s.rect));
        List<ObraAvenues.Gate> gateList = walls.stream().flatMap(w -> gates(w, terrain).stream()).toList();
        ObraTerrain asNow = freed == null ? terrain : terrain.copy();
        if (freed != null) { // the streets stay where they are, or they would take the room it leaves
            take(asNow, freed.rect.grow(1));
        }
        Set<ObraAvenues.Gate> lost = new HashSet<>();
        Set<Long> streets = ObraAvenues.plan(asNow, gateList, new Point(cx, cz), soft, lost);
        for (Standing s : going) {
            if (s == freed || walls.stream().anyMatch(w -> w.touches(s.rect, true)) || on(streets, s.rect)) {
                kinds.put(ObraPlanner.Lot.STANDING + s.work.id, List.of(s.design));
            } else {
                take(terrain, s.rect.grow(ObraPlanner.STREET - 1));
            }
        }
        rects.forEach(r -> terrain.take(r[0], r[1], r[2], r[3]));
        Set<Long> yielding = new HashSet<>(loose);
        Set<Long> fence = new HashSet<>();
        for (Fence wall : walls) {
            yielding.addAll(wall.yielding);
            fence.addAll(wall.columns);
            fence.removeAll(wall.yielding);
        }
        if (around) {
            ObraTerrain free = terrain.copy();
            gateList.forEach(g -> take(free, g.square())); // nothing in front of a gate
            Proposal first = draw(free, cx, cz, all, evicted, yielding, fence, gateList,
                    planner(free, cx, cz, town.radius(), all, whole).staying(staying).evict(evicted).yielding(yielding, fence),
                    town, world, false, kinds, walls, found, Set.of(), npcPoiPoints, npcPois, fixedDoorPoints);
            ObraTerrain land = terrain.copy();
            first.plan.lots().forEach((kind, at) -> take(land, ObraPlanner.Lot.of(kind, first.designs.get(kind))
                    .rect(at).grow(2)));
            List<Rect> ends = all.stream().map(p -> p.rect(first.plan.end(p))).toList();
            Set<ObraAvenues.Gate> cut = new HashSet<>();
            Set<Long> round = ObraAvenues.plan(land, gateList, new Point(cx, cz), ends, cut);
            if (lost.containsAll(cut)) { // everybody still gets from the gates to the middle
                if (ends.stream().noneMatch(r -> on(round, r))) {
                    return new Proposal(town, world, tidy, first.plan, first.designs, walls, found, round, null,
                            first.npcPoiCount, npcPois);
                }
                ObraPlanner.Plan plan = planner(terrain.copy(), cx, cz, town.radius(), all, whole).staying(staying).evict(evicted)
                        .yielding(yielding, fence).streets(round).settled(first.plan.lots())
                        .plan(first.designs.entrySet().stream().filter(e -> first.plan.lots().containsKey(e.getKey()))
                                .map(e -> ObraPlanner.Lot.of(e.getKey(), e.getValue())).toList(), false);
                if (plan.lots().keySet().equals(first.plan.lots().keySet())) {
                    return new Proposal(town, world, tidy, plan, first.designs, walls, found, round, null,
                            first.npcPoiCount, npcPois);
                }
            }
        }
        return draw(terrain, cx, cz, all, evicted, yielding, fence, gateList,
                planner(terrain, cx, cz, town.radius(), all, whole).staying(staying).evict(evicted)
                        .yielding(yielding, fence).streets(streets), town, world, tidy, kinds, walls, found,
                streets, npcPoiPoints, npcPois, fixedDoorPoints);
    }

    private static ObraPlanner planner(ObraTerrain land, int cx, int cz, int radius, List<ObraPlanner.Piece> all,
                                       boolean whole) {
        ObraPlanner out = new ObraPlanner(land, cx, cz, radius, all);
        return whole ? out.whole() : out;
    }

    /**
     * Shows the terrain as it will be once the town gave its holes back to the mountain, with the buildings that may
     * move lifted off it. False when nobody knows how the land was made.
     */
    private boolean healed(String town, World world, ObraTerrain terrain, Map<Job, ObraPlanner.Piece> pieces,
                           Set<Pos> rubble, int cx, int cz, int radius) {
        ObraOriginal original = original(town);
        if (original == null) {
            return false;
        }
        Set<Pos> gone = new HashSet<>(rubble);
        gone.addAll(roadBlocks(town));
        pieces.keySet().forEach(job -> {
            ObraModel model = job.hand ? null : designer.model(job);
            if (model != null) {
                gone.addAll(CivsMover.body(job, model, CivsMover.floor(job, model)).keySet());
            }
        });
        ObraInspect.Ground now = ground(world, terrain, Set.of());
        ObraRelief.Land land = land(world, new ObraInspect.Ground() {
            @Override
            public ObraInspect.Kind at(int x, int y, int z) {
                return gone.contains(new Pos(x, y, z)) ? ObraInspect.Kind.AIR : now.at(x, y, z);
            }

            @Override
            public boolean soil(int x, int y, int z) {
                return now.soil(x, y, z);
            }
        });
        ObraRelief.heal(original, land, cx - radius, cz - radius, cx + radius, cz + radius, c -> true).heights()
                .forEach((c, y) -> {
                    int x = ObraTerraform.columnX(c);
                    int z = ObraTerraform.columnZ(c);
                    if (!terrain.taken(x, z)) {
                        terrain.setGround(x, z, y);
                        terrain.setBaseline(x, z, y);
                    }
                });
        return true;
    }

    /** How the land of the town was generated, or null. */
    private ObraOriginal original(String town) {
        return originals.computeIfAbsent(town, t -> {
            File file = ObraOriginal.file(new File(plugin.getDataFolder(), "obras-original"), t);
            try {
                return Optional.ofNullable(file.isFile() ? ObraOriginal.read(file) : null);
            } catch (IOException e) {
                plugin.getLogger().warning("Relevo original de " + t + ": " + e.getMessage());
                return Optional.empty();
            }
        }).orElse(null);
    }

    private static ObraRelief.Land land(World world, ObraInspect.Ground ground) {
        return new ObraRelief.Land() {
            @Override
            public int highest(int x, int z) {
                return world.getHighestBlockYAt(x, z);
            }

            @Override
            public ObraInspect.Kind at(int x, int y, int z) {
                return ground.at(x, y, z);
            }

            @Override
            public boolean soil(int x, int y, int z) {
                return ground.soil(x, y, z);
            }
        };
    }

    /** When a new work found no room, sees whether one that stands may make way: the smallest first, only one moves. */
    private static Proposal roomier(Proposal now, List<Standing> built, Function<Standing, Proposal> draft) {
        if (now.kinds(false).isEmpty()) {
            return now;
        }
        List<Standing> tries = new ArrayList<>(built);
        tries.sort(Comparator.comparingInt(s -> area(s.rect)));
        tries.addFirst(null); // nobody moves, only the streets go another way
        for (Standing one : tries) {
            Proposal with = draft.apply(one);
            if (with.stuck().size() <= now.stuck().size() && (one == null || with.works().containsKey(one.work.id))
                    && with.kinds(true).size() > now.kinds(true).size()) {
                return with;
            }
        }
        return now;
    }

    private static int area(Rect r) {
        return (r.maxX() - r.minX() + 1) * (r.maxZ() - r.minZ() + 1);
    }

    private static boolean take(ObraTerrain terrain, Rect r) {
        terrain.take(r.minX(), r.minZ(), r.maxX(), r.maxZ());
        return true;
    }

    private static boolean on(Set<Long> columns, Rect r) {
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if (columns.contains(ObraTerraform.columnKey(x, z))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The part of a copy that lies in columns where nothing may be built. */
    private static ObraModel onTaken(ObraModel copy, ObraTerrain terrain) {
        Map<Pos, String> out = new LinkedHashMap<>();
        copy.blocks().forEach((p, state) -> {
            if (terrain.taken(p.x(), p.z())) {
                out.put(p, state);
            }
        });
        return ObraGrid.model(List.of(out));
    }

    /** Where the roads of a wall's gates come out inside the town. */
    private static List<ObraAvenues.Gate> gates(Fence wall, ObraTerrain terrain) {
        List<ObraAvenues.Gate> out = new ArrayList<>();
        ObraGates.parse(wall.gates).forEach((side, gate) -> {
            int[] step = ObraGrid.STEP[ObraGrid.side(side)];
            int x = wall.work.x + step[0] * wall.radius + (step[0] != 0 ? 0 : gate.shift());
            int z = wall.work.z + step[1] * wall.radius + (step[0] != 0 ? gate.shift() : 0);
            int end = ObraGates.road(terrain, x, z, -step[0], -step[1], ObraGates.WIDTH, terrain.surface(x, z)).end();
            out.add(new ObraAvenues.Gate(new Point(x - step[0] * end, z - step[1] * end), -step[0], -step[1]));
        });
        return out;
    }

    /** Columns with nothing but a small thing left on the ground; they are free in the terrain from now on. */
    private Set<Long> loose(World world, ObraTerrain terrain, int cx, int cz, int radius) {
        Set<Long> out = new HashSet<>();
        Material ring = plugin.getCivsHook().townRing();
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                if (!terrain.taken(x, z) || !world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                int at = x;
                int row = z;
                boolean[] any = {false};
                IntFunction<Material> column = y -> {
                    Material m = world.getType(at, y, row);
                    any[0] |= ObraItems.loose(m);
                    return ObraItems.loose(m) ? Material.AIR : m;
                };
                int highest = world.getHighestBlockYAt(x, z);
                if (!ObraTerrain.look(column, world.getMinHeight(), highest, ring).built() && any[0]) {
                    terrain.reread(x, z, column, world.getMinHeight(), highest, ring);
                    out.add(ObraTerraform.columnKey(x, z));
                }
            }
        }
        return out;
    }

    /** Room for the largest design of each kind; the ones that do not fit try again with the next design. */
    private static Proposal draw(ObraTerrain terrain, int cx, int cz, List<ObraPlanner.Piece> all,
                                 Set<String> evicted, Set<Long> yielding, Set<Long> fence,
                                 List<ObraAvenues.Gate> gateList, ObraPlanner planner, TownSnapshot town,
                                 World world, boolean tidy, Map<String, List<ObraLots.Design>> kinds,
                                 List<Fence> walls, Map<String, Found> found, Set<Long> streets,
                                 List<Point> npcPoiPoints, List<ObraService.NpcPoi> npcPois,
                                 List<Point> fixedDoorPoints) {
        Map<String, ObraLots.Design> designs = new LinkedHashMap<>();
        kinds.forEach((kind, allDesigns) -> designs.put(kind, allDesigns.get(0)));
        Proposal best = null;
        int plazaCount = (int) npcPois.stream().filter(ObraService.NpcPoi::plaza).count();
        while (true) {
            List<ObraPlanner.Lot> lots = designs.entrySet().stream().map(e -> ObraPlanner.Lot.of(e.getKey(), e.getValue()))
                    .toList();
            ObraPlanner.Plan plan = planner.plan(lots, false);
            if (best == null || worth(plan) > worth(best.plan)) {
                best = new Proposal(town, world, tidy, plan, new LinkedHashMap<>(designs), walls, found, streets,
                        null, plazaCount, npcPois);
            }
            boolean another = false;
            for (Map.Entry<String, List<ObraLots.Design>> kind : kinds.entrySet()) {
                int next = kind.getValue().indexOf(designs.get(kind.getKey())) + 1;
                if (!plan.lots().containsKey(kind.getKey()) && next < kind.getValue().size()) {
                    designs.put(kind.getKey(), kind.getValue().get(next));
                    another = true;
                }
            }
            if (!another) {
                return best;
            }
        }
    }

    /** Whether a great work would go where a building stays. */
    static boolean crushes(ObraPlanner.Plan plan, List<ObraPlanner.Piece> all, List<ObraPlanner.Lot> lots) {
        List<Rect> rooms = lots.stream().filter(l -> plan.lots().containsKey(l.category()))
                .map(l -> l.rect(plan.lots().get(l.category()))).toList();
        return all.stream().anyMatch(p -> {
            Rect end = p.rect(plan.end(p));
            return rooms.stream().anyMatch(r -> ObraPlanner.touch(r, end));
        });
    }

    /** What stands and has to go somewhere counts more than room for what may come. */
    private static int worth(ObraPlanner.Plan plan) {
        return plan.lots().keySet().stream().mapToInt(k -> k.startsWith(ObraPlanner.Lot.STANDING) ? 100 : 1).sum();
    }

    /**
     * The town's walls and the great works close to them, whose ground shows bare in the terrain from now on.
     * {@code finished}: other great works, which only make way for one that has no room yet.
     */
    private void read(TownSnapshot town, World world, ObraTerrain terrain, List<Ring> rings, List<Standing> standing,
                      List<Standing> finished) throws IOException {
        if (!obras.enabled() || !world.equals(obras.world())) {
            return;
        }
        for (ObraState.Work work : obras.walls(town.name())) {
            ObraDefinition obra = obras.obra(work.id);
            int radius = obras.wallRadius(obra);
            if (radius + ObraWalls.reach(0) > town.radius() + AROUND + 4) {
                continue; // too far out to be read
            }
            Set<Long> now = new HashSet<>();
            ObraModel model = work.done == 0 ? null : builder.instance(work.key());
            if (model != null) {
                now.addAll(columns(model));
            }
            rings.add(new Ring(work, obra, radius, obras.fixedGates(town.name(), obra), now));
        }
        List<ObraState.Work> unstarted = obras.unstarted(town.name());
        for (ObraState.Work work : obras.movable(town.name())) {
            Rect rect = obras.rect(work);
            ObraDefinition obra = obras.obra(work.id);
            Standing one = new Standing(work, new ObraLots.Design(work.id, ObraShape.of(builder.model(obra.model())),
                    0, obra.tolerance()), rect);
            boolean asked = !rings.isEmpty() && (unstarted.contains(work) || rings.stream().anyMatch(r -> close(r, rect)));
            (asked ? standing : finished).add(one);
        }
        List<ObraState.Work> gone = new ArrayList<>(rings.stream().map(Ring::work).toList());
        standing.forEach(s -> gone.add(s.work));
        finished.forEach(s -> gone.add(s.work));
        obras.bare(terrain, gone);
    }

    private static boolean close(Ring ring, Rect r) {
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                int dx = x - ring.work.x;
                int dz = z - ring.work.z;
                double far = ObraWalls.ROUND.equals(ring.work.shape) ? Math.hypot(dx, dz)
                        : Math.max(Math.abs(dx), Math.abs(dz));
                if (Math.abs(far - ring.radius) <= NEAR) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Set<Long> columns(ObraModel model) {
        Set<Long> out = new HashSet<>();
        model.blocks().forEach((p, s) -> {
            if (!s.equals(ObraGrid.AIR)) {
                out.add(ObraTerraform.columnKey(p.x(), p.z()));
            }
        });
        return out;
    }

    private static Fence fence(Ring ring, ObraTerrain terrain, List<ObraPlanner.Piece> pieces,
                               List<Standing> standing, boolean anew) {
        List<Rect> movable = new ArrayList<>(pieces.stream().map(p -> p.rect(p.at())).toList());
        standing.forEach(s -> movable.add(s.rect));
        Map<String, ObraWalls.Gate> gates = ring.work.gates != null && ring.work.done > 0 // its gates stay where they are
                ? new HashMap<>(ObraGates.parse(ring.work.gates)) : ObraGates.choose(terrain, ring.work.x, ring.work.z, ring.radius,
                ObraWalls.ROUND.equals(ring.work.shape), ring.fixed, movable);
        ObraWalls.Wall wall = ObraWalls.generate(terrain, ring.work.x, ring.work.z, ring.radius, ring.work.shape,
                ring.obra.wallStyle(), gates);
        Set<Long> columns = columns(wall.model());
        Set<Long> towers = wall.yielding();
        long holes = columns.stream().filter(c -> !ring.standing.contains(c) && !towers.contains(c)).count();
        Fence out = new Fence(ring.work, ring.radius, ObraGates.text(gates), columns, towers, false);
        boolean ledge = gates(out, terrain).stream().anyMatch(g -> !ring.standing.contains( // its road ends too soon
                ObraTerraform.columnKey(g.at().x() - g.dx(), g.at().z() - g.dz())));
        boolean again = anew && ring.work.done > 0 && (holes > HOLES || ledge);
        if (!again) {
            columns.addAll(ring.standing); // it stays as it is, also where it would be drawn another way now
        }
        return new Fence(ring.work, ring.radius, out.gates, columns, towers, again);
    }

    /** The buildings that may move, with their ground cleared in the terrain. */
    private Map<Job, ObraPlanner.Piece> pieces(Player player, TownSnapshot town, World world, ObraTerrain terrain,
                                               Map<String, Found> found) {
        Map<Job, ObraPlanner.Piece> out = new LinkedHashMap<>();
        List<ObraModel> before = new ArrayList<>();
        for (Job job : state.jobs.values()) {
            boolean here = job.world.equals(world.getName()) && (ObraSmall.is(job.type)
                    ? town.name().equalsIgnoreCase(job.town) : plugin.getCivsHook().ownsBuilding(player.getUniqueId(), CivsDesigner.mark(job))
                    && town.name().equalsIgnoreCase(plugin.getCivsHook().townNameAt(CivsDesigner.mark(job))));
            if (!here || found.containsKey(job.id) || designer.mover().refusal(job) != null) {
                continue;
            }
            ObraModel model = designer.model(job);
            int floor = CivsMover.floor(job, model);
            CivsMover.body(job, model, floor).keySet()
                    .forEach(p -> terrain.level(new Rect(p.x(), p.z(), p.x(), p.z()), floor - 1));
            terrain.level(rect(job), floor - 1);
            try { // the hill that was cut for it comes back when it leaves
                for (String site : List.of(job.site, job.site + CivsMover.LEVELLED)) {
                    ObraModel copy = builder.before(site, 0);
                    if (copy != null) {
                        before.add(copy);
                    }
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Terreno de " + job.id + ": " + e.getMessage());
            }
            out.put(job, piece(job, model, floor));
        }
        obras.bare(terrain, world, before);
        out.forEach((job, piece) -> {
            Rect r = rect(job);
            for (int x = r.minX(); x <= r.maxX(); x++) {
                for (int z = r.minZ(); z <= r.maxZ(); z++) {
                    if (terrain.taken(x, z)) { // something that players added to it
                        terrain.level(new Rect(x, z, x, z), piece.at().y() - 1);
                    }
                }
            }
        });
        for (Found one : found.values()) {
            int floor = CivsMover.floor(one.job, one.model);
            one.model.blocks().keySet().forEach(p -> terrain.level(new Rect(p.x(), p.z(), p.x(), p.z()), floor - 1));
            out.put(one.job, piece(one.job, one.model, floor));
        }
        return out;
    }

    /** As wide as what sticks out of it. */
    private ObraPlanner.Piece piece(Job job, ObraModel model, int floor) {
        return new ObraPlanner.Piece(job.id, job.radius + (job.radius <= 1 ? 0 : designer.mover().overhang(job, model)),
                job.radius, group(job.type), new Spot(job.x, floor, job.z, Math.floorMod(job.turns, 4)));
    }

    // ---- built by hand ------------------------------------------------------

    /** More blocks than this going on beyond a building: it is part of something larger, which stays. */
    private static final int LARGER = 40;
    private static final int UNEVEN = 6;

    /** The buildings of the town that players made by hand and that can be carried, by the id of their job. */
    private Map<String, Found> found(Player player, TownSnapshot town, World world, ObraTerrain terrain) {
        Map<String, Found> out = new LinkedHashMap<>();
        CivsHook civs = plugin.getCivsHook();
        for (CivsHook.Building b : civs.buildingsOf(player, 4 * town.radius(), null)) {
            if (!town.name().equalsIgnoreCase(civs.townNameAt(b.at()))) {
                continue;
            }
            Found one = found(player, b, world, terrain);
            if (one != null) {
                out.put(one.job.id, one);
            }
        }
        return out;
    }

    /** The building with everything that belongs to it, or null when it has to stay. */
    private Found found(Player player, CivsHook.Building b, World world, ObraTerrain terrain) {
        CivsHook civs = plugin.getCivsHook();
        int x = b.at().getBlockX();
        int y = b.at().getBlockY();
        int z = b.at().getBlockZ();
        Job known = state.jobs.values().stream().filter(j -> j.at(b.at())).findFirst().orElse(null);
        if (known != null && (!known.hand || state.moves.stream().anyMatch(m -> m.job.equals(known.id)))
                || b.key().startsWith("plot") || civs.holdsTown(b.at()) || !civs.ownsBuilding(player.getUniqueId(), b.at())) {
            return null;
        }
        Rect box = new Rect(x - b.radiusX(), z - b.radiusZ(), x + b.radiusX(), z + b.radiusZ());
        int floor = CivsSalvage.groundAround(terrain, box, b.at()) + 1;
        Rect ring = box.grow(1);
        ObraTerrain.Fit fit = terrain.fit(ring.minX(), ring.minZ(), ring.maxX(), ring.maxZ());
        if (Math.abs(floor - y) > b.radiusY() + 1 || Math.abs(fit.level() + 1 - floor) > UNEVEN
                || ObraTerrain.reference(world, x, y - 1, z) != null) {
            return null; // it is a part of the hill
        }
        Set<Pos> all = CivsSalvage.blocks(world, box, floor - 1 - ObraTerraform.MAX_FILL_DEPTH, y + b.radiusY(),
                floor - 1, box.grow(CivsMover.FOLLOWED), at -> designer.taken(at) || builder.step(at) || (at.getX() < box.minX()
                        || at.getX() > box.maxX() || at.getZ() < box.minZ() || at.getZ() > box.maxZ())
                        && civs.isInOtherRegion(at.getLocation(), b.at()));
        if (CivsMover.cut(all, box, CivsMover.FOLLOWED, CivsMover.fences(world)) > LARGER) {
            return null;
        }
        Set<Long> lawn = lawn(world, all, box, new Pos(x, y, z), floor - 1);
        if (world.getType(x, y, z).isAir()) {
            return null; // it was taken down
        }
        Pos mark = new Pos(x, y, z);
        Map<Pos, String> model = new LinkedHashMap<>();
        Map<Pos, String> ground = new LinkedHashMap<>();
        for (int i = box.minX(); i <= box.maxX(); i++) {
            for (int j = box.minZ(); j <= box.maxZ(); j++) {
                if (lawn.contains(ObraTerraform.columnKey(i, j))) {
                    continue;
                }
                all.add(new Pos(i, floor - 1, j));
                for (int h = floor; h <= y + b.radiusY(); h++) {
                    model.put(new Pos(i, h, j), ObraGrid.AIR);
                }
            }
        }
        all.forEach(p -> model.put(p, world.getBlockAt(p.x(), p.y(), p.z()).getBlockData().getAsString()
                .substring("minecraft:".length())));
        model.remove(mark);
        model.keySet().forEach(p -> ground.put(p, p.y() >= floor ? ObraGrid.AIR : p.y() == floor - 1 ? "grass_block"
                : "dirt"));
        Job job = known != null ? known : new Job("m" + Long.toString(System.currentTimeMillis(), 36) + "x" + x + "z" + z,
                player.getUniqueId(), b.key());
        job.hand = true;
        job.stage = CivsJobs.READY;
        job.name = known != null ? known.name : name(player, b.key());
        job.world = world.getName();
        job.x = x;
        job.y = y;
        job.z = z;
        job.radius = Math.max(b.radiusX(), b.radiusZ());
        job.turns = front(world, all, box);
        job.icon = world.getType(x, y, z).getKey().getKey();
        return new Found(job, ObraGrid.model(List.of(model)), ObraGrid.model(List.of(ground)));
    }

    /** Plain ground from the edge of the box up to the first thing that is built. It is no part of the building. */
    private static Set<Long> lawn(World world, Set<Pos> built, Rect box, Pos mark, int ground) {
        Set<Long> used = new HashSet<>(Set.of(ObraTerraform.columnKey(mark.x(), mark.z())));
        built.forEach(p -> used.add(ObraTerraform.columnKey(p.x(), p.z())));
        Set<Long> out = new HashSet<>();
        Deque<int[]> queue = new ArrayDeque<>();
        for (int x = box.minX(); x <= box.maxX(); x++) {
            for (int z = box.minZ(); z <= box.maxZ(); z++) {
                if (x == box.minX() || x == box.maxX() || z == box.minZ() || z == box.maxZ()) {
                    queue.add(new int[]{x, z});
                }
            }
        }
        while (!queue.isEmpty()) {
            int[] at = queue.poll();
            long column = ObraTerraform.columnKey(at[0], at[1]);
            if (at[0] < box.minX() || at[0] > box.maxX() || at[1] < box.minZ() || at[1] > box.maxZ()
                    || used.contains(column) || !ObraItems.natural(world.getType(at[0], ground, at[1]))
                    || !out.add(column)) {
                continue;
            }
            for (int[] step : ObraGrid.STEP) {
                queue.add(new int[]{at[0] + step[0], at[1] + step[1]});
            }
        }
        return out;
    }

    private String name(Player player, String key) {
        CivsHook.Blueprint blueprint = plugin.getCivsHook().blueprint(key, player);
        return blueprint == null ? key : blueprint.name();
    }

    /** The side where its outermost door is, or the north one. */
    private static int front(World world, Set<Pos> blocks, Rect box) {
        int turns = 0;
        int least = Integer.MAX_VALUE;
        for (Pos p : blocks) {
            String name = world.getType(p.x(), p.y(), p.z()).getKey().getKey();
            if (!name.endsWith("_door") && !name.endsWith("_fence_gate")) {
                continue;
            }
            int[] far = {p.z() - box.minZ(), box.maxX() - p.x(), box.maxZ() - p.z(), p.x() - box.minX()};
            for (int side = 0; side < 4; side++) {
                int away = far[side] * 2 + (name.endsWith("_door") ? 0 : 1);
                if (away < least) {
                    least = away;
                    turns = side;
                }
            }
        }
        return turns;
    }

    /** From now on the master knows this building and can carry it. */
    private boolean register(Found found) {
        try {
            builder.saveInstance(found.job.site, found.model);
            builder.dropBackup(found.job.site, 0);
            builder.remember(found.job.site, 0, found.ground);
            state.jobs.put(found.job.id, found.job);
            return true;
        } catch (IOException e) {
            plugin.getLogger().warning("Construção " + found.job.name + ": " + e.getMessage());
            return false;
        }
    }

    /** Same as {@link #choose(Player, Job)} for a building that a player made by hand. */
    void choose(Player player, CivsHook.Building building) {
        World world = building.at().getWorld();
        Job known = state.jobs.values().stream().filter(j -> j.hand && j.at(building.at())).findFirst().orElse(null);
        if (known != null && (designer.model(known) != null
                || state.moves.stream().anyMatch(m -> m.job.equals(known.id)))) {
            choose(player, known);
            return;
        }
        ObraTerrain.scan(plugin, world, building.at().getBlockX(), building.at().getBlockZ(),
                Math.max(building.radiusX(), building.radiusZ()) + 8, terrain -> {
                    Found found = terrain == null || !player.isOnline() ? null : found(player, building, world, terrain);
                    if (found == null || !register(found)) {
                        player.sendMessage("§eO mestre não consegue levar esta construção inteira: ela faz parte da vila,"
                                + " do morro ou de algo maior em volta.");
                        return;
                    }
                    designer.save();
                    choose(player, found.job);
                });
    }

    /** Draws the plan on the ground, for this player only: districts/terraces when using the 6-phase master plan. */
    void show(Player player, Proposal proposal) {
        hide(player);
        Set<Location> shown = outlines.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>());
        Map<String, ObraPlanner.Step> last = new LinkedHashMap<>();
        proposal.plan.steps().forEach(s -> last.put(s.piece().id(), s));
        last.values().forEach(s -> outline(player, proposal.world, s.piece().rect(s.to()),
                Material.LIME_CONCRETE.createBlockData(), shown));
        proposal.ledges.forEach(l -> outline(player, proposal.world, l.area(), l.level(),
                Material.CYAN_CONCRETE.createBlockData(), shown));
        if (proposal.npcPois() != null) {
            for (ObraService.NpcPoi poi : proposal.npcPois()) {
                if (poi.plaza() && poi.at() != null) {
                    int nx = poi.at().getBlockX();
                    int nz = poi.at().getBlockZ();
                    outline(player, proposal.world, new Rect(nx - 2, nz - 2, nx + 2, nz + 2),
                            Material.SEA_LANTERN.createBlockData(), shown);
                }
            }
        }
        if (proposal.npcPoiCount() > 0) {
            player.sendMessage("§b★ " + proposal.npcPoiCount()
                    + " NPCs da vila protegidos em praça própria e ligados aos caminhos.");
        }
        proposal.again().forEach(w -> posts(player, proposal.world, w, shown));
        proposal.room.reserved().forEach(t -> outline(player, proposal.world, t.area(), t.targetY(),
                Material.MAGENTA_CONCRETE.createBlockData(), shown));
        proposal.plan.lots().forEach((kind, spot) -> outline(player, proposal.world,
                proposal.designs.get(kind).shape().rect(spot), Material.GOLD_BLOCK.createBlockData(), shown));
        Set<Long> roadPreview = proposal.streets();
        if (roadPreview != null && !roadPreview.isEmpty()) {
            BlockData roadData = Material.YELLOW_TERRACOTTA.createBlockData();
            for (long col : roadPreview) {
                int sx = ObraTerraform.columnX(col);
                int sz = ObraTerraform.columnZ(col);
                if (proposal.world.isChunkLoaded(sx >> 4, sz >> 4)) {
                    Location at = proposal.world.getHighestBlockAt(sx, sz).getLocation();
                    if (!shown.contains(at)) {
                        player.sendBlockChange(at, roadData);
                        shown.add(at);
                    }
                }
            }
            player.sendMessage("§e⚒ Caminhos planejados destacados em amarelo no chão.");
        }
        player.sendMessage(Component.text("§7São só desenhos, somem em " + SHOWN / 20 + " segundos. ")
                .append(Component.text("§b§n[Esconder agora]")
                        .clickEvent(ClickEvent.runCommand("/obra reorganizar esconder"))));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (outlines.get(player.getUniqueId()) == shown) {
                hide(player);
            }
        }, SHOWN);
    }

    /** Marks the roads of the gates that a wall will have. */
    private static void posts(Player player, World world, Fence wall, Set<Location> shown) {
        ObraGates.parse(wall.gates).forEach((side, gate) -> {
            int[] step = ObraGrid.STEP[ObraGrid.side(side)];
            int x = wall.work.x + step[0] * wall.radius() + (step[0] != 0 ? 0 : gate.shift());
            int z = wall.work.z + step[1] * wall.radius() + (step[0] != 0 ? gate.shift() : 0);
            outline(player, world, ObraGates.strip(x - step[0] * 10, z - step[1] * 10, step[0], step[1], 20),
                    Material.LIGHT_BLUE_CONCRETE.createBlockData(), shown);
        });
    }

    private static void outline(Player player, World world, Rect r, BlockData data, Set<Location> shown) {
        int minY = world.getMinHeight();
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if ((x == r.minX() || x == r.maxX() || z == r.minZ() || z == r.maxZ())
                        && world.isChunkLoaded(x >> 4, z >> 4)) {
                    Block top = world.getHighestBlockAt(x, z);
                    while (top.getY() > minY && (top.getType().isAir()
                            || Tag.LEAVES.isTagged(top.getType()) || Tag.LOGS.isTagged(top.getType()))) {
                        top = world.getBlockAt(x, top.getY() - 1, z);
                    }
                    Location at = top.getLocation();
                    player.sendBlockChange(at, data);
                    shown.add(at);
                }
            }
        }
    }

    void hide(Player player) {
        Set<Location> shown = outlines.remove(player.getUniqueId());
        if (shown != null && player.isOnline()) {
            Set<Position> ghost = new HashSet<>();
            shown.stream().filter(l -> l.getWorld().equals(player.getWorld())).forEach(l ->
                    ghost.add(Position.block(l.getBlockX(), l.getBlockY(), l.getBlockZ())));
            ObraPlacement.restore(player, ghost);
            ObraPlacement.restoreLater(plugin, player, ghost);
        }
    }

    void forget(Player player) {
        outlines.remove(player.getUniqueId());
    }

    /** Carries a plan out. */
    void accept(Player player, Proposal proposal) {
        hide(player);
        String town = proposal.town.name();
        if (busy() != null || !obras.mayChoose(player, town)) {
            player.sendMessage("§eNão dá para começar agora" + (busy() == null ? "." : ": " + busy() + "."));
            return;
        }
        Batch batch = batch(town, player);
        batch.whole = proposal.tidy;
        Set<String> lost = new HashSet<>();
        proposal.found.forEach((id, found) -> {
            boolean moves = proposal.plan.steps().stream().anyMatch(s -> s.piece().id().equals(id));
            if (moves && !register(found)) {
                lost.add(id);
            }
        });
        proposal.plan.steps().stream().filter(s -> !lost.contains(s.piece().id())).forEach(s -> {
            Integer terraceGround = proposal.master != null
                    ? ObraMasterPlan.terraceGroundYAt(proposal.master.terraces(), s.to().x(), s.to().z())
                    : null;
            int nextY = s.inside() || proposal.tidy && original(town) != null ? s.to().y()
                    : terraceGround != null ? terraceGround + 1
                    : CivsMover.ANY;
            batch.todo.add(new Next(s.piece().id(), s.to().x(), nextY, s.to().z(), s.to().turns()));
        });
        proposal.kinds(true).forEach(kind -> {
            Spot spot = proposal.plan.lots().get(kind);
            ObraLots.Design design = proposal.designs.get(kind);
            obras.keepLot(town, new ObraLots.Lot(kind, design.obra(), spot, design.shape().rect(spot), true));
            batch.lots.add(kind);
        });
        proposal.kinds(false).forEach(kind -> obras.dropLot(town, kind)); // it was measured in the old town
        proposal.again().forEach(w -> batch.trips.add(trip(w.work, null, w.gates)));
        proposal.works().forEach((id, spot) -> batch.trips.add(trip(obras.work(town, obras.obra(id)), spot, null)));
        if (proposal.tidy || !batch.trips.isEmpty() || crossed(town, proposal)) {
            batch.oldRoads.addAll(liveRoads(town));
        }
        Map<Pos, String> levelled = new LinkedHashMap<>();
        if (proposal.master != null) {
            levelled.putAll(proposal.master.terraformingModel().blocks());
        }
        if (proposal.rock != null) {
            levelled.putAll(proposal.rock.blocks());
        }
        if (!proposal.room.fresh.isEmpty()) {
            levelled.putAll(proposal.room.model.blocks());
        }
        if (!levelled.isEmpty()) {
            String tSite = terraceSite(batch);
            try {
                builder.saveInstance(tSite, ObraGrid.model(List.of(levelled)));
                batch.terraceSite = tSite;
            } catch (IOException e) {
                plugin.getLogger().warning("Terraplanagem de " + town + ": " + e.getMessage());
            }
        }
        if (proposal.master != null || !proposal.room.fresh.isEmpty()) {
            obras.allDistricts(town).forEach(t -> batch.previousDistricts.add(ObraMasterPlan.encodeTerrace(t)));
            after(proposal, obras.allDistricts(town)).forEach(t ->
                    batch.plannedDistricts.add(ObraMasterPlan.encodeTerrace(t)));
        }
        batch.stage = Batch.CLEARING;
        designer.save();
        go(batch);
    }

    /** The districts of the plan, and the plots that it leaves alone. */
    static List<ObraMasterPlan.Terrace> after(Proposal proposal, List<ObraMasterPlan.Terrace> now) {
        List<ObraMasterPlan.Terrace> out = new ArrayList<>(proposal.master == null
                ? now.stream().filter(t -> t.kind() != ObraMasterPlan.DistrictKind.LOTE).toList()
                : proposal.master.terraces().stream().filter(t -> t.kind()
                != ObraMasterPlan.DistrictKind.OBRAS_MAIORES).toList());
        int id = java.util.stream.Stream.concat(now.stream(), proposal.master == null ? java.util.stream.Stream.empty()
                : proposal.master.terraces().stream()).mapToInt(ObraMasterPlan.Terrace::id).max().orElse(0);
        List<ObraMasterPlan.Terrace> plots = new ArrayList<>(proposal.room.waiting.stream().filter(t ->
                proposal.room.kept.holds(t) || proposal.spares(t.area())).toList());
        plots.addAll(proposal.room.fresh);
        for (ObraMasterPlan.Terrace t : plots) {
            out.add(new ObraMasterPlan.Terrace(++id, t.kind(), t.area(), t.targetY(), t.apron(), t.carvedMountain(),
                    t.raisedFill()));
        }
        return out;
    }

    /** Whether a road of today runs through the room of a new work, which would cut it in two. */
    private boolean crossed(String town, Proposal proposal) {
        List<Rect> lots = proposal.kinds(true).stream().map(k -> proposal.designs.get(k).shape()
                .rect(proposal.plan.lots().get(k))).toList();
        for (String road : lots.isEmpty() ? List.<String>of() : builder.saved(ObraService.roadPrefix(town))) {
            try {
                ObraModel model = builder.instance(road);
                if (model != null && model.blocks().entrySet().stream().anyMatch(e -> !e.getValue().equals(ObraGrid.AIR)
                        && lots.stream().anyMatch(r -> e.getKey().x() >= r.minX() && e.getKey().x() <= r.maxX()
                        && e.getKey().z() >= r.minZ() && e.getKey().z() <= r.maxZ()))) {
                    return true;
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Caminho " + road + ": " + e.getMessage());
            }
        }
        return false;
    }

    /** Draws the roads of the town again and leaves the buildings where they are. */
    void roads(Player player, String name) {
        if (busy() != null || !obras.mayChoose(player, name) || obras.town(name) == null) {
            player.sendMessage("§eNão dá para começar agora" + (busy() == null ? "." : ": " + busy() + "."));
            return;
        }
        Batch batch = batch(name, player);
        batch.roadsOnly = true;
        batch.oldRoads.addAll(liveRoads(name));
        batch.stage = Batch.CLEARING;
        player.sendMessage("§6⚒ Refazendo os caminhos de " + name + "...");
        go(batch);
    }

    /** The last touch on the town as it stands: no building and no street moves. */
    void touch(Player player, String name) {
        if (busy() != null || !obras.mayChoose(player, name) || obras.town(name) == null) {
            player.sendMessage("§eNão dá para começar agora" + (busy() == null ? "." : ": " + busy() + "."));
            return;
        }
        Batch batch = batch(name, player);
        batch.finishOnly = true;
        liveRoads(name).stream().filter(CivsTown::finish).forEach(batch.oldRoads::add);
        batch.stage = Batch.CLEARING;
        player.sendMessage("§6⚒ Dando o acabamento em " + name + "...");
        go(batch);
    }

    // ---- plots that wait for a building --------------------------------------

    /** New plots for a town, before anybody agreed to them. */
    record PlotPlan(TownSnapshot town, World world, List<ObraMasterPlan.Terrace> waiting, ObraPlots.Plan plan,
                    ObraNeeds.Kept kept) {
        Room room() {
            return new Room(waiting, plan.plots(), plan.model(), kept);
        }
    }

    /** Looks for ground that can be made ready for the next buildings; what stands and the streets stay. */
    void plots(Player player, String name, Consumer<PlotPlan> then) {
        plots(player, name, true, then);
    }

    /** Without {@code more} only the plots that the town needs to grow. */
    private void plots(Player player, String name, boolean more, Consumer<PlotPlan> then) {
        TownSnapshot town = obras.town(name);
        World world = town == null ? null : town.center().getWorld();
        if (world == null || !obras.mayChoose(player, name)) {
            player.sendMessage("§cSó o dono de " + name + " prepara lotes.");
            return;
        }
        if (busy() != null) {
            player.sendMessage("§eEspere um pouco: " + busy() + ".");
            return;
        }
        plugin.getHudMessageService().show(player, Component.text("§6O mestre está procurando lugar para os lotes..."));
        obras.measureLots(name, () -> plots(player, town, world, more, then)); // the great buildings choose first
    }

    private void plots(Player player, TownSnapshot town, World world, boolean more, Consumer<PlotPlan> then) {
        String name = town.name();
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        ObraTerrain.scan(plugin, world, cx, cz, town.radius() + AROUND, terrain -> {
            if (terrain == null) {
                player.sendMessage("§cNão deu para ler o terreno da vila.");
                return;
            }
            ObraTerrain under = terrain.under();
            List<ObraStairs.Stairs> flights = stairs(world, terrain);
            applyTerrainLayers(name, terrain, flights);
            obras.terrainHistory().applyTo(name, under);
            flights.forEach(s -> s.blocks().forEach(p -> under.setPlayerEdited(p.x(), p.z(), true)));
            List<ObraMasterPlan.Terrace> all = obras.districts(name, ObraMasterPlan.DistrictKind.LOTE);
            List<ObraMasterPlan.Terrace> waiting = waiting(world, name, terrain, under);
            List<ObraNeeds.Need> needs = needs(player, world, name);
            ObraTerrain now = under.copy();
            ObraNeeds.Kept kept = ObraNeeds.keep(needs, open(waiting, now));
            Map<Rect, Integer> keep = new LinkedHashMap<>(); // and how high it is
            keep.put(around(new Point(cx, cz), ObraMasterPlan.SPAWN_RESERVE + 1), town.center().getBlockY());
            obras.lots(name).forEach(l -> keep.put(l.rect().grow(1), l.at().y()));
            all.forEach(t -> keep.put(t.area().grow(1), t.targetY() + 1));
            for (Job job : state.jobs.values()) {
                if (!job.active() && job.world.equals(world.getName()) && !job.type.equals("@poste")
                        && Math.abs(job.x - cx) <= town.radius() && Math.abs(job.z - cz) <= town.radius()) {
                    keep.put(around(designer.entranceOf(job, terrain).at(), 1), job.y);
                }
            }
            obras.entranceDetails(name).forEach(e -> keep.put(around(e.at(), 4), e.groundY() + 1));
            obras.gates(name).forEach(g -> keep.put(around(g, 6), terrain.surface(g.x(), g.z()) + 1));
            obras.townNpcPois(name, world, cx, cz, town.radius()).stream().filter(p -> p.at() != null).forEach(p ->
                    keep.put(around(new Point(p.at().getBlockX(), p.at().getBlockZ()), p.reserveRadius() + 1),
                            p.at().getBlockY()));
            for (ObraTerrain land : List.of(terrain, under)) {
                loose(world, land, under);
                ObraPlots.clearPatches(land);
                spare(land, flights);
                takeBelow(world, name, land);
                keep.forEach((r, y) -> {
                    if (!upstairs(land, (r.minX() + r.maxX()) / 2, y, (r.minZ() + r.maxZ()) / 2)) {
                        land.hold(r);
                    }
                });
            }
            int next = obras.allDistricts(name).stream().mapToInt(ObraMasterPlan.Terrace::id).max().orElse(0) + 1;
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                ObraPlots.Plan plan = ObraPlots.plan(terrain, under, cx, cz, town.radius(), List.of(new Point(cx, cz)),
                        waiting, next, kept.open(), kept.plots().keySet(), more);
                List<ObraMasterPlan.Terrace> both = new ArrayList<>(waiting);
                both.addAll(plan.plots());
                ObraNeeds.Kept last = ObraNeeds.keep(needs, open(both, now));
                Bukkit.getScheduler().runTask(plugin, () -> then.accept(new PlotPlan(town, world, waiting, plan,
                        last)));
            });
        });
    }

    /** Marks what stands or will stand in the town, except what is on an upper floor that the terrain looks under. */
    private void takeBelow(World world, String town, ObraTerrain terrain) {
        plugin.getCivsHook().regionRectsExcept(world, plugin.getCivsHook().emptyRegions(world, ObraItems::natural))
                .stream().filter(r -> !upstairs(terrain, (r[0] + r[2]) / 2, r[5], (r[1] + r[3]) / 2))
                .forEach(r -> terrain.take(r[0], r[1], r[2], r[3]));
        obras.reserve(world, terrain, obras.upstairs(town, terrain));
        designer.reserve(world, terrain, state.jobs.values().stream().filter(j -> j.world.equals(world.getName())
                && upstairs(terrain, j.x, j.y, j.z)).collect(java.util.stream.Collectors.toSet()));
    }

    private static boolean upstairs(ObraTerrain terrain, int x, int y, int z) {
        Integer lid = terrain.lid(x, z);
        return lid != null && y > lid;
    }

    /** Lone stones of the slopes and old roads are no floor that somebody laid. */
    private static void loose(World world, ObraTerrain land, ObraTerrain under) {
        for (int x = land.x0; x < land.x0 + land.size; x++) {
            for (int z = land.z0; z < land.z0 + land.size; z++) {
                if (land.paved(x, z)) {
                    Material m = world.getType(x, land.surface(x, z), z);
                    if (m == Material.COBBLESTONE || m == Material.MOSSY_COBBLESTONE) {
                        land.setGround(x, z, land.surface(x, z));
                    }
                } else if (land != under && land.taken(x, z) && land.hollow(x, z) && !under.taken(x, z)
                        && floats(land, x, z)) {
                    land.setGround(x, z, under.surface(x, z)); // one block that hangs high in the air
                }
            }
        }
    }

    private static boolean floats(ObraTerrain land, int x, int z) {
        for (int[] step : ObraGrid.STEP) {
            if (land.taken(x + step[0], z + step[1]) || land.surface(x + step[0], z + step[1])
                    > land.surface(x, z) - ObraPlots.HEADROOM) {
                return false;
            }
        }
        return true;
    }

    private static Rect around(Point p, int far) {
        return new Rect(p.x() - far, p.z() - far, p.x() + far, p.z() + far);
    }

    /** Plots of the town where nothing stands yet. {@code under}: the {@code terrain} from under its upper floors. */
    List<ObraMasterPlan.Terrace> waiting(World world, String town, ObraTerrain terrain, ObraTerrain under) {
        return obras.districts(town, ObraMasterPlan.DistrictKind.LOTE).stream().filter(t -> waits(world,
                ObraPlots.hung(under, t) ? under : terrain, t)).toList();
    }

    private boolean waits(World world, ObraTerrain terrain, ObraMasterPlan.Terrace t) {
        Rect a = t.area();
        for (int x = a.minX(); x <= a.maxX(); x++) {
            for (int z = a.minZ(); z <= a.maxZ(); z++) {
                if (terrain.taken(x, z)) {
                    return false;
                }
            }
        }
        return state.jobs.values().stream().noneMatch(j -> j.world.equals(world.getName())
                && ObraPlanner.touch(a, rect(j)) && Math.abs(j.y - t.targetY()) < ObraPlots.HEADROOM)
                && plugin.getCivsHook().regionRects(world).stream().noneMatch(r -> ObraPlanner.touch(a,
                new Rect(r[0], r[1], r[2], r[3])) && Math.abs(r[5] - t.targetY()) < ObraPlots.HEADROOM);
    }

    void show(Player player, PlotPlan plan) {
        hide(player);
        Set<Location> shown = outlines.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>());
        plan.plan.plots().forEach(t -> outline(player, plan.world, t.area(), t.targetY(),
                Material.LIME_CONCRETE.createBlockData(), shown));
        plan.waiting.forEach(t -> outline(player, plan.world, t.area(), t.targetY(),
                Material.LIGHT_BLUE_CONCRETE.createBlockData(), shown));
        plan.room().reserved().forEach(t -> outline(player, plan.world, t.area(), t.targetY(),
                Material.MAGENTA_CONCRETE.createBlockData(), shown));
        player.sendMessage(Component.text("§7Verde: lotes novos. Azul: os que já estão prontos. §dRosa§7: guardados"
                + " para a vila crescer. Somem em " + SHOWN / 20
                + " segundos. ").append(Component.text("§b§n[Esconder agora]")
                        .clickEvent(ClickEvent.runCommand("/obra reorganizar esconder"))));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (outlines.get(player.getUniqueId()) == shown) {
                hide(player);
            }
        }, SHOWN);
    }

    /** On the ground as it is, or at the height of the plot when an upper floor hides it. */
    private static void outline(Player player, World world, Rect r, int y, BlockData data, Set<Location> shown) {
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if ((x == r.minX() || x == r.maxX() || z == r.minZ() || z == r.maxZ())
                        && world.isChunkLoaded(x >> 4, z >> 4)) {
                    Location top = world.getHighestBlockAt(x, z).getLocation();
                    Location at = top.getBlockY() > y && world.getBlockAt(x, y + 2, z).isEmpty()
                            ? new Location(world, x, y, z) : top;
                    player.sendBlockChange(at, data);
                    shown.add(at);
                }
            }
        }
    }

    void accept(Player player, PlotPlan plan) {
        hide(player);
        String town = plan.town.name();
        if (busy() != null || !obras.mayChoose(player, town)) {
            player.sendMessage("§eNão dá para começar agora" + (busy() == null ? "." : ": " + busy() + "."));
            return;
        }
        Batch batch = batch(town, player);
        batch.plotsOnly = true;
        String site = terraceSite(batch);
        try {
            builder.saveInstance(site, plan.plan.model());
            batch.terraceSite = site;
        } catch (IOException e) {
            plugin.getLogger().warning("Lotes de " + town + ": " + e.getMessage());
            drop(batch);
            player.sendMessage("§cNão deu para guardar o plano dos lotes.");
            return;
        }
        obras.allDistricts(town).forEach(t -> batch.previousDistricts.add(ObraMasterPlan.encodeTerrace(t)));
        batch.plannedDistricts.addAll(batch.previousDistricts);
        plan.plan.plots().forEach(t -> batch.plannedDistricts.add(ObraMasterPlan.encodeTerrace(t)));
        batch.stage = Batch.TERRAFORMING;
        designer.save();
        go(batch);
    }

    private static String terraceSite(Batch batch) {
        return "terrace-" + batch.town.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "_") + "-" + batch.id;
    }

    /** Plots that the streets have to reach: those of the town, or the ones being made right now. */
    private List<ObraMasterPlan.Terrace> plots(Batch batch) {
        return batch.undoing() || batch.plannedDistricts.isEmpty()
                ? obras.districts(batch.town, ObraMasterPlan.DistrictKind.LOTE)
                : batch.plannedDistricts.stream().map(ObraMasterPlan::decodeTerrace).filter(t -> t != null
                        && t.kind() == ObraMasterPlan.DistrictKind.LOTE).toList();
    }

    private static CivsJobs.Trip trip(ObraState.Work work, Spot to, String gates) {
        CivsJobs.Trip trip = new CivsJobs.Trip(work.id, ObraService.spot(work), to, work.done, gates);
        trip.oldGates = work.gates;
        trip.oldPosts.addAll(work.posts);
        return trip;
    }

    private Batch batch(String town, Player player) {
        Batch batch = new Batch(Long.toString(System.currentTimeMillis(), 36), town, player.getUniqueId(),
                System.currentTimeMillis());
        state.batches.put(batch.id, batch);
        List<Batch> all = state.batches.values().stream().filter(b -> b.town.equals(town)).toList();
        all.subList(0, Math.max(0, all.size() - KEPT)).forEach(this::drop);
        return batch;
    }

    private List<String> liveRoads(String town) {
        Set<String> retired = new HashSet<>();
        for (Batch b : state.batches.values()) {
            if (b.town.equalsIgnoreCase(town)) {
                retired.addAll(b.oldRoads);
            }
        }
        return builder.saved(ObraService.roadPrefix(town)).stream()
                .filter(r -> !retired.contains(r)).toList();
    }

    private boolean referencedElsewhere(String site) {
        for (Batch b : state.batches.values()) {
            if (b.oldRoads.contains(site) || b.newRoads.contains(site)
                    || b.inspections.contains(site) || site.equals(b.terraceSite)) {
                return true;
            }
        }
        return false;
    }

    private void drop(Batch batch) {
        state.batches.remove(batch.id);
        if (batch.drew()) {
            state.drawn.merge(batch.town, batch.when, Math::max);
        }
        obras.terrainHistory().dropBackup(batch.id);
        designer.mover().drop(state.moves.stream().filter(m -> batch.id.equals(m.batch)).toList());
        batch.oldRoads.forEach(road -> {
            if (!referencedElsewhere(road)) {
                builder.dropInstance(road);
                builder.dropBackup(road, 0);
            }
        });
        batch.inspections.forEach(site -> {
            if (!referencedElsewhere(site)) {
                builder.dropInstance(site);
                builder.dropBackup(site, 0);
            }
        });
        if (batch.terraceSite != null && !referencedElsewhere(batch.terraceSite)) {
            builder.dropInstance(batch.terraceSite);
            builder.dropBackup(batch.terraceSite, 0);
        }
        refit.drop(batch);
    }

    // ---- carrying it out ----------------------------------------------------

    /** Goes on after a restart. */
    void resume() {
        Batch batch = running();
        if (batch != null) {
            whenFree(batch);
        }
    }

    private void whenFree(Batch batch) {
        if (state.moves.stream().anyMatch(m -> m.phase != null)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> whenFree(batch), 20L);
        } else {
            go(batch);
        }
    }

    private void go(Batch batch) {
        if (!batch.undoing()) {
            snapshotTerrainHistory(batch.id, batch.town);
        }
        TownSnapshot town = obras.town(batch.town);
        if (town == null || batch.id.equals(spared)) {
            carryOn(batch);
            return;
        }
        World world = world(batch);
        ObraTerrain.scan(plugin, world, town.center().getBlockX(), town.center().getBlockZ(), town.radius() + AROUND,
                terrain -> {
                    stairs = terrain == null ? List.of() : stairs(world, terrain).stream()
                            .filter(f -> ObraStairs.stands(f.blocks(), stairBlocks(world))).toList();
                    Set<Long> keys = new HashSet<>();
                    stairs.forEach(s -> s.blocks().forEach(p -> keys.add(ObraBuilder.key(p.x(), p.y(), p.z()))));
                    builder.keep(world, keys);
                    spared = batch.id;
                    if (Batch.CLEARING.equals(batch.stage) && !stairs.isEmpty()) {
                        tell(batch, "§a⚒ " + (stairs.size() == 1 ? "A escada que vocês fizeram fica" : "As "
                                + stairs.size() + " escadas que vocês fizeram ficam") + " como " + (stairs.size() == 1
                                ? "está." : "estão."));
                    }
                    carryOn(batch);
                });
    }

    /** The stairs that people built in the town; the master works around them. */
    private List<ObraStairs.Stairs> stairs(World world, ObraTerrain terrain) {
        return ObraStairs.find(terrain.stairs(), stairBlocks(world));
    }

    private ObraStairs.Blocks stairBlocks(World world) {
        List<int[]> others = others(world);
        return new ObraStairs.Blocks() {
            @Override
            public ObraStairs.Kind at(int x, int y, int z) {
                return ObraStairs.Kind.of(world.getType(x, y, z));
            }

            @Override
            public boolean ours(int x, int y, int z) {
                return builder.step(world.getBlockAt(x, y, z));
            }

            @Override
            public boolean closed(int x, int y, int z) {
                return !obras.free(world.getBlockAt(x, y, z)) || within(others, x, y, z);
            }
        };
    }

    private void snapshotTerrainHistory(String batchId, String town) {
        if (batchId != null) {
            obras.terrainHistory().saveBackup(town, batchId);
        }
    }

    private void applyTerrainLayers(String batchId, String town, ObraTerrain terrain,
                                    List<ObraStairs.Stairs> flights) {
        snapshotTerrainHistory(batchId, town);
        applyTerrainLayers(town, terrain, flights);
    }

    private void applyTerrainLayers(String town, ObraTerrain terrain, List<ObraStairs.Stairs> flights) {
        if (town == null || town.isBlank()) {
            return;
        }
        String slug = town.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "_");
        List<ObraModel> chronological = new ArrayList<>();
        for (String prefix : List.of("terrace-" + slug + "-", ObraService.roadPrefix(town))) {
            for (String site : builder.saved(prefix)) {
                try {
                    ObraModel before = builder.before(site, 0);
                    if (before != null) {
                        chronological.add(before);
                    }
                } catch (IOException e) {
                    plugin.getLogger().warning("Histórico de " + site + ": " + e.getMessage());
                }
            }
        }
        Map<Long, Integer> reconstructed = ObraTerrainHistory.reconstructBefore(chronological);
        ObraTerrainHistory history = obras.terrainHistory();
        history.seedBaseline(town, terrain, reconstructed);
        history.applyTo(town, terrain);
        if (flights != null) {
            flights.forEach(s -> s.blocks().forEach(p -> terrain.setPlayerEdited(p.x(), p.z(), true)));
        }
        history.save(town);
    }

    private static void spare(ObraTerrain terrain, List<ObraStairs.Stairs> stairs) {
        stairs.forEach(s -> s.blocks().forEach(p -> terrain.take(p.x(), p.z(), p.x(), p.z())));
    }

    private void carryOn(Batch batch) {
        World world = world(batch);
        designer.save();
        switch (batch.stage) {
            case Batch.CLEARING -> clearRoads(batch, world);
            case Batch.TAKING -> {
                if (!batch.trips.isEmpty()) {
                    tell(batch, "§6⚒ Desmontando " + names(batch) + " para montar no lugar certo...");
                }
                refit.take(batch, false, () -> stage(batch, Batch.TERRAFORMING));
            }
            case Batch.TERRAFORMING -> terraformTerraces(batch, world);
            case Batch.MOVING -> next(batch, new ArrayList<>(), new HashSet<>(), batch.todo.size());
            case Batch.RAISING -> {
                clear(batch, world);
                if (!batch.trips.isEmpty()) {
                    tell(batch, "§6⚒ Montando " + names(batch) + " de novo...");
                }
                refit.raise(batch, false, () -> stage(batch, Batch.INSPECTING));
            }
            case Batch.INSPECTING -> {
                if (batch.plotsOnly) {
                    stage(batch, Batch.PAVING);
                } else {
                    inspect(batch, world);
                }
            }
            case Batch.PAVING -> pave(batch, world);
            case Batch.UNDOING -> undoRoads(batch, world);
            case Batch.BURYING -> bury(batch, world, 0, () -> stage(batch, Batch.LOWERING));
            case Batch.LOWERING -> refit.take(batch, true, () -> stage(batch, Batch.RETURNING));
            case Batch.RETURNING -> back(batch, world, new ArrayList<>());
            case Batch.UNTERRAFORMING -> unterraformTerraces(batch, world);
            case Batch.RESTORING -> refit.raise(batch, true, () -> repave(batch, world, List.copyOf(batch.oldRoads)));
            default -> finish(batch, "§c⚒ O mestre se perdeu no meio do plano.");
        }
    }

    private void stage(Batch batch, String stage) {
        batch.stage = stage;
        go(batch);
    }

    /** A great work whose new place is still occupied, because a building could not leave it, returns to the old one. */
    private void clear(Batch batch, World world) {
        for (CivsJobs.Trip trip : batch.trips) {
            ObraDefinition obra = obras.obra(trip.work);
            if (trip.to == null || trip.to.equals(trip.from) || obra == null) {
                continue;
            }
            try {
                Rect r = ObraShape.of(builder.model(obra.model())).rect(trip.to);
                if (state.jobs.values().stream().anyMatch(j -> j.world.equals(world.getName())
                        && ObraPlanner.touch(r, rect(j)))) {
                    trip.to = trip.from;
                    ObraState.Work work = obras.work(batch.town, obra);
                    work.x = trip.to.x();
                    work.y = trip.to.y();
                    work.z = trip.to.z();
                    work.turns = trip.to.turns();
                    obras.save();
                    tell(batch, "§e⚒ " + obra.name() + " volta para onde estava: o lugar novo não ficou livre.");
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Obra " + trip.work + ": " + e.getMessage());
            }
        }
        designer.save();
    }

    /** "Castelo japonês e Muralha Seireitei". */
    private String names(Batch batch) {
        return String.join(" e ", batch.trips.stream().map(t -> obras.obra(t.work)).filter(o -> o != null)
                .map(ObraDefinition::name).toList());
    }

    private World world(Batch batch) {
        TownSnapshot town = obras.town(batch.town);
        return town != null ? town.center().getWorld() : state.moves.stream().filter(m -> batch.id.equals(m.batch))
                .map(m -> state.jobs.get(m.job)).filter(j -> j != null).map(j -> Bukkit.getWorld(j.world))
                .findFirst().orElse(obras.world());
    }

    private int perTick() {
        return designer.config().getInt("move-blocks-per-tick", 150);
    }

    /** Old roads go first, newest before oldest, because each one remembers what it covered. */
    private void clearRoads(Batch batch, World world) {
        try {
            if (!batch.oldRoads.isEmpty()) {
                bare(batch, world);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Caminhos de " + batch.town + ": " + e.getMessage());
        }
        if (batch.finishOnly) {
            unpave(batch.oldRoads.reversed(), world, (c, paved) -> false, Set.of(), () ->
                    loose(batch, world, () -> touch(batch, world, () -> join(batch, () ->
                            finish(batch, done(batch, 0))))));
            return;
        }
        Set<Long> lots = lots(batch, 0);
        Set<Long> banks = lots(batch, ObraPlots.BANK);
        Set<Pos> inspected = inspectionBlocks(batch.town);
        unpave(batch.oldRoads.reversed(), world, (c, paved) -> lots.contains(c) || !paved && banks.contains(c),
                inspected, () -> {
            if (!batch.oldRoads.isEmpty()) {
                obras.lastRoad(batch.town, null);
            }
            stage(batch, Batch.TAKING);
        });
    }

    /** Columns of the ready plots, with {@code more} around them: their ground is as it should be. */
    private Set<Long> lots(Batch batch, int more) {
        Set<Long> out = new HashSet<>();
        plots(batch).forEach(t -> out.addAll(columns(t.area().grow(more))));
        return out;
    }

    /** Buildings made over a road remember it, and would bring pieces of it back when they leave. */
    private void bare(Batch batch, World world) throws IOException {
        Map<Pos, String> ground = new HashMap<>();
        Map<Pos, String> paved = new HashMap<>();
        for (String road : batch.oldRoads.reversed()) {
            ObraModel model = builder.instance(road);
            ObraModel before = builder.before(road, 0);
            builder.forget(road);
            if (model != null && before != null) {
                model.blocks().forEach((p, s) -> {
                    if (!s.equals(ObraGrid.AIR)) {
                        paved.put(p, ObraGrid.name(s));
                    }
                });
                Map<Pos, String> under = covered(before.blocks(), model.blocks());
                if (!under.isEmpty()) {
                    builder.remember(road, 0, ObraGrid.model(List.of(under)));
                }
                before.blocks().forEach(ground::put); // the oldest road saw the ground as it was
                ground.putAll(under);
            }
        }
        for (Job job : state.jobs.values()) {
            if (!job.world.equals(world.getName())) {
                continue;
            }
            for (String file : List.of(job.site, job.site + CivsMover.LEVELLED)) {
                ObraModel before = builder.before(file, 0);
                Map<Pos, String> fixed = new LinkedHashMap<>();
                if (before != null) {
                    before.blocks().forEach((p, s) -> {
                        if (ObraGrid.name(s).equals(paved.get(p)) && ground.containsKey(p)) {
                            fixed.put(p, ground.get(p));
                        }
                    });
                }
                if (!fixed.isEmpty()) {
                    builder.remember(file, 0, ObraGrid.model(List.of(fixed)));
                }
            }
        }
    }

    /**
     * Earth and air for the remains of a building that a road was laid over: they would come back when the road goes,
     * long after the building they were part of.
     */
    static Map<Pos, String> covered(Map<Pos, String> before, Map<Pos, String> road) {
        Map<Long, Integer> top = new HashMap<>();
        road.forEach((p, s) -> {
            if (!s.equals(ObraGrid.AIR)) {
                top.merge(ObraTerraform.columnKey(p.x(), p.z()), p.y(), Math::max);
            }
        });
        Map<Pos, String> out = new LinkedHashMap<>();
        before.forEach((p, s) -> {
            Material was = Material.matchMaterial(ObraGrid.name(s));
            Integer y = top.get(ObraTerraform.columnKey(p.x(), p.z()));
            if (was != null && y != null && ObraItems.worked(was)) {
                out.put(p, p.y() > y ? ObraGrid.AIR : p.y() == y ? "grass_block" : "dirt");
            }
        });
        return out;
    }

    private Set<Pos> inspectionBlocks(String town) {
        Set<Pos> out = new HashSet<>();
        for (Batch b : state.batches.values()) {
            if (b.town.equalsIgnoreCase(town)) {
                out.addAll(inspectionBlocks(b));
            }
        }
        return out;
    }

    private Set<Pos> inspectionBlocks(Batch batch) {
        Set<Pos> out = new HashSet<>();
        for (String site : batch.inspections) {
            try {
                ObraModel model = builder.instance(site);
                if (model != null) {
                    out.addAll(model.blocks().keySet());
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Vistoria " + site + ": " + e.getMessage());
            }
        }
        return out;
    }

    private void unpave(List<String> roads, World world, BiPredicate<Long, Boolean> settled, Set<Pos> inspected,
                        Runnable then) {
        if (roads.isEmpty()) {
            then.run();
            return;
        }
        Runnable rest = () -> unpave(roads.subList(1, roads.size()), world, settled, inspected, then);
        try {
            ObraModel touch = finish(roads.get(0)) ? builder.instance(roads.get(0)) : null; // it goes block by block
            builder.unpave(roads.get(0), world, perTick(), obras::isPathReplaceable, settled,
                    touch != null ? touch.blocks().keySet() : inspected, rest);
        } catch (IOException e) {
            plugin.getLogger().warning("Caminho " + roads.get(0) + ": " + e.getMessage());
            rest.run();
        }
    }

    /** Applies the planned district/big-work terraces before buildings move onto them. */
    private void terraformTerraces(Batch batch, World world) {
        if (batch.terraceSite == null) {
            stage(batch, Batch.MOVING);
            return;
        }
        try {
            ObraModel model = builder.instance(batch.terraceSite);
            if (model == null || model.blocks().isEmpty()) {
                stage(batch, Batch.MOVING);
                return;
            }
            tell(batch, batch.plotsOnly ? "§6⚒ Preparando o terreno dos lotes..."
                    : "§6⚒ Refazendo o terreno e as plataformas da vila...");
            Set<Long> protectedNpcCols = new HashSet<>();
            TownSnapshot town = obras.town(batch.town);
            if (town != null) {
                int tcx = town.center().getBlockX();
                int tcz = town.center().getBlockZ();
                for (int dx = -ObraMasterPlan.SPAWN_RESERVE; dx <= ObraMasterPlan.SPAWN_RESERVE; dx++) {
                    for (int dz = -ObraMasterPlan.SPAWN_RESERVE; dz <= ObraMasterPlan.SPAWN_RESERVE; dz++) {
                        protectedNpcCols.add(ObraTerraform.columnKey(tcx + dx, tcz + dz));
                    }
                }
                for (ObraService.NpcPoi poi : obras.townNpcPois(batch.town, world, tcx, tcz, town.radius())) {
                    if (poi.plaza() && poi.at() != null) {
                        int nx = poi.at().getBlockX();
                        int nz = poi.at().getBlockZ();
                        for (int dx = -1; dx <= 1; dx++) {
                            for (int dz = -1; dz <= 1; dz++) {
                                protectedNpcCols.add(ObraTerraform.columnKey(nx + dx, nz + dz));
                            }
                        }
                    }
                }
            }
            builder.buildPath(batch.terraceSite, model, world, perTick(), null,
                    b -> !protectedNpcCols.contains(ObraTerraform.columnKey(b.getX(), b.getZ())) && terraceFree(b),
                    changed -> stage(batch, Batch.MOVING));
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Terraplanagem de " + batch.town + ": " + e.getMessage());
            stage(batch, Batch.MOVING);
        }
    }

    /** Whether a terrace terraform edit may modify this block: natural, paving, loose, or replaceable ground outside Civs regions. */
    private boolean terraceFree(Block b) {
        return obras.free(b) && !plugin.getCivsHook().isInRegion(b.getLocation())
                && (ObraItems.natural(b.getType()) || ObraItems.paving(b.getType())
                || ObraItems.loose(b.getType()) || builder.free(b));
    }

    /** Rolls back terrace terraforming during {@code Desfazer} after buildings returned to their old spots. */
    private void unterraformTerraces(Batch batch, World world) {
        if (batch.terraceSite == null) {
            stage(batch, Batch.RESTORING);
            return;
        }
        Runnable done = () -> {
            builder.dropInstance(batch.terraceSite);
            builder.dropBackup(batch.terraceSite, 0);
            batch.terraceSite = null;
            designer.save();
            stage(batch, Batch.RESTORING);
        };
        try {
            ObraModel model = builder.instance(batch.terraceSite);
            if (model == null || !builder.undo(batch.terraceSite, model, List.of(), 0, world, perTick(), null, done)) {
                done.run();
            } else {
                tell(batch, "§6⚒ Restaurando o terreno dos " + (batch.plotsOnly ? "lotes..." : "platôs..."));
            }
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Restaurar terraplanagem de " + batch.town + ": " + e.getMessage());
            done.run();
        }
    }

    static void dropFollowingSteps(List<Next> todo, String jobId) {
        todo.removeIf(n -> n.job().equals(jobId));
    }

    private void next(Batch batch, List<String> stayed, Set<String> moved, int total) {
        if (batch.todo.isEmpty()) {
            if (!stayed.isEmpty()) {
                tell(batch, "§eFicaram onde estavam: §f" + String.join("§7; §f", stayed) + "§e.");
            }
            stage(batch, Batch.RAISING);
            return;
        }
        Next next = batch.todo.get(0);
        Job job = state.jobs.get(next.job());
        Consumer<String> then = why -> {
            batch.todo.remove(next);
            if (why != null) {
                stayed.add(job.name + " §7(" + why + ")");
                if (!moved.contains(job.id)) {
                    dropFollowingSteps(batch.todo, next.job());
                }
            } else {
                moved.add(job.id);
            }
            designer.save();
            next(batch, stayed, moved, total);
        };
        if (job == null || job.x == next.x() && job.z == next.z()) { // gone, or it got there before a restart
            batch.todo.remove(next);
            next(batch, stayed, moved, total);
            return;
        }
        Player player = Bukkit.getPlayer(batch.player);
        if (player != null) {
            plugin.getHudMessageService().show(player, Component.text("§6⚒ Mudando " + job.name + " §7("
                    + (total - batch.todo.size() + 1) + "/" + total + ")"));
        }
        designer.mover().move(job, new Spot(next.x(), next.y(), next.z(), next.turns()), batch.id, then);
    }

    /** Joins the doors of the buildings that moved, or of the whole town when its old roads are gone. */
    private void pave(Batch batch, World world) {
        TownSnapshot town = obras.town(batch.town);
        Set<String> moved = new HashSet<>();
        state.moves.stream().filter(m -> batch.id.equals(m.batch)).forEach(m -> moved.add(m.job));
        if (town == null || moved.isEmpty() && batch.oldRoads.isEmpty() && !batch.roadsOnly && !batch.plotsOnly) {
            finish(batch, moved.isEmpty() && batch.trips.isEmpty() ? "§e⚒ Nada mudou de lugar."
                    : done(batch, moved.size()));
            return;
        }
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        Zone zone = zone(batch, town, false);
        ObraTerrain.scan(plugin, world, cx, cz, town.radius() + AROUND, terrain -> {
            if (terrain == null) {
                finish(batch, done(batch, moved.size()));
                return;
            }
            ObraTerrain under = terrain.under();
            ObraTerrain upper = terrain.copy();
            spare(upper, stairs);
            List<ObraMasterPlan.Terrace> plots = plots(batch).stream().filter(t -> waits(world,
                    ObraPlots.hung(under, t) ? under : terrain, t)).toList();
            terrain.lowerDecks(); // the streets run under an upper floor
            spare(terrain, stairs);
            spare(under, stairs);
            applyTerrainLayers(batch.id, batch.town, terrain, stairs);
            obras.terrainHistory().applyTo(batch.town, under);
            stairs.forEach(s -> s.blocks().forEach(p -> under.setPlayerEdited(p.x(), p.z(), true)));
            takeBelow(world, batch.town, under);
            ObraPlots.clearPatches(under);
            if (batch.plotsOnly) {
                loose(world, terrain, under);
                loose(world, under, under);
                ObraPlots.clearPatches(terrain);
            }
            takeBelow(world, batch.town, terrain);
            obras.lots(batch.town).forEach(l -> terrain.take(l.rect().minX(), l.rect().minZ(), l.rect().maxX(),
                    l.rect().maxZ()));
            plots.forEach(t -> ObraPlots.take(ObraPlots.hung(under, t) ? under : terrain, t));
            boolean all = !batch.plotsOnly && (!batch.oldRoads.isEmpty() || moved.isEmpty());
            // The land in two layers: `low` as one walks under the ledges and floors, `upper` with them on it.
            ObraTerrain low = terrain;
            Set<Long> halls = low.walkIns(under);
            low.adopt(under, (x, z) -> halls.contains(ObraTerraform.columnKey(x, z)));
            List<ObraPaving.Piece> old = new ArrayList<>(ObraPaving.lift(low, world::getType)); // paved by players
            old.addAll(ObraPaving.lift(upper, world::getType).stream().filter(p -> low.lid(p.x(), p.z()) != null)
                    .toList());
            upper.adopt(low, (x, z) -> low.lid(x, z) == null);
            List<Point> gates = obras.gates(batch.town);
            List<Point> roots = new ArrayList<>(List.of(new Point(cx, cz)));
            Location master = obras.master(batch.town);
            if (master != null && world.equals(master.getWorld())) {
                roots.add(new Point(master.getBlockX(), master.getBlockZ()));
            }
            Map<Point, ObraPather.Style> doors = new LinkedHashMap<>();
            Map<Point, Integer> doorHeights = new LinkedHashMap<>();
            List<ObraPather.Entrance> great = obras.entranceDetails(batch.town);
            for (ObraPather.Entrance e : great) {
                doors.put(e.at(), ObraPather.Style.VILLAGE);
                doorHeights.put(e.at(), e.groundY());
            }
            Map<String, ObraPather.Entrance> jobEntrances = new HashMap<>();
            for (Job job : state.jobs.values()) {
                if (!job.active() && job.world.equals(world.getName()) && main(job.type)
                        && Math.abs(job.x - cx) <= town.radius() && Math.abs(job.z - cz) <= town.radius()) {
                    ObraPather.Entrance e = designer.entranceOf(job, upstairs(low, job.x, job.y, job.z) ? upper : low);
                    jobEntrances.put(job.id, e);
                    doors.put(e.at(), CivsDesigner.pathStyle(job));
                    doorHeights.put(e.at(), e.groundY());
                }
            }
            List<ObraService.NpcPoi> npcPois = obras.townNpcPois(batch.town, world, cx, cz, town.radius());
            List<ObraInspect.Building> standing = buildings(world, batch.town, cx, cz, town.radius());
            Map<Long, Integer> levels = ObraInspect.levels(standing);
            Map<Pos, String> npcPlazas = new LinkedHashMap<>();
            Set<Long> npcFixed = new HashSet<>();
            for (ObraService.NpcPoi poi : npcPois) {
                if (!poi.plaza() || poi.at() == null) {
                    continue;
                }
                boolean stays = batch.plotsOnly || !zone.has(poi.at().getBlockX(), poi.at().getBlockZ());
                ObraTerrain layer = upstairs(low, poi.at().getBlockX(), poi.at().getBlockY(), poi.at().getBlockZ())
                        ? upper : low;
                Pos spot = stays ? null : spot(layer, levels, poi, npcFixed);
                if (stays) { // the way to a plot goes around everybody
                    npcFixed.addAll(columns(around(new Point(poi.at().getBlockX(), poi.at().getBlockZ()), 2)));
                }
                if (spot == null) {
                    continue;
                }
                int nx = spot.x();
                int nz = spot.z();
                int ny = spot.y();
                Location now = new Location(world, nx + 0.5, ny + 1, nz + 0.5);
                Location snappedPoi = ObraPeople.snapToGround(poi.at());
                if (now.distanceSquared(snappedPoi) > 0.25 || Math.abs(now.getY() - snappedPoi.getY()) > 0.25) {
                    if (poi.id().startsWith(ObraService.GUIDE)) {
                        plugin.getCivsHook().moveGuide(poi.id().substring(ObraService.GUIDE.length()), now);
                        tell(batch, "§e⚒ " + poi.name() + " §7(" + poi.roleLabel() + ")§e estava tapado e mudou para "
                                + nx + ", " + (ny + 1) + ", " + nz + ".");
                    } else if (poi.id().equals("master")) {
                        now.setYaw(poi.at().getYaw());
                        obras.moveMaster(batch.town, now);
                    }
                }
                npcPlazas.putAll(ObraPather.npcPlaza(layer, nx, nz, ny));
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        npcFixed.add(ObraTerraform.columnKey(nx + dx, nz + dz));
                    }
                }
                int dx = cx - nx;
                int dz = cz - nz;
                int sdx = Math.abs(dx) >= Math.abs(dz) ? (dx >= 0 ? 1 : -1) : 0;
                int sdz = sdx == 0 ? (dz >= 0 ? 1 : -1) : 0;
                Point edge = new Point(nx + sdx * 2, nz + sdz * 2);
                Point doorPt = layer.inside(edge.x(), edge.z()) && !layer.taken(edge.x(), edge.z())
                        ? edge : new Point(nx, nz);
                doors.put(doorPt, ObraPather.Style.STONE);
                doorHeights.put(doorPt, ny);
            }
            if (!all) {
                Set<Point> ours = new HashSet<>();
                moved.stream().map(state.jobs::get).filter(j -> j != null && main(j.type)).forEach(j -> {
                    ObraPather.Entrance e = jobEntrances.get(j.id);
                    ours.add(e != null ? e.at() : designer.entranceOf(j, terrain).at());
                });
                doors.keySet().stream().filter(p -> !ours.contains(p)).forEach(roots::add);
                doors.keySet().retainAll(ours);
            }
            Set<Long> yards = levels.keySet();
            List<ObraStairs.Stairs> flights = stairs;
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    List<Point> unreached = new ArrayList<>();
                    ObraWays.Trim trim = obras.trim(batch.town);
                    ObraModel main = ObraWays.network(low, upper, roots, gates, doors, doorHeights,
                            all ? flights : List.of(), trim, town.radius() * 3, all, unreached);
                    Map<Pos, String> lamps = new LinkedHashMap<>();
                    ObraModel roads = all || batch.plotsOnly ? toPlots(upper, low, plots, roots, main,
                            trim, town.radius() * 3, lamps) : main;
                    Set<Long> fixed = new HashSet<>(npcFixed);
                    fixed.addAll(columns(around(new Point(cx, cz), ObraMasterPlan.SPAWN_RESERVE)));
                    fixed.addAll(yards);
                    for (int x = terrain.x0; x < terrain.x0 + terrain.size; x++) {
                        for (int z = terrain.z0; z < terrain.z0 + terrain.size; z++) {
                            if (terrain.playerEdited(x, z)) {
                                fixed.add(ObraTerraform.columnKey(x, z));
                            }
                        }
                    }
                    roads.blocks().keySet().forEach(p -> fixed.add(ObraTerraform.columnKey(p.x(), p.z())));
                    Map<Pos, String> lifted = batch.plotsOnly ? new HashMap<>() : ObraPaving.blocks(old, fixed, all);
                    lifted.keySet().removeIf(p -> !zone.has(p.x(), p.z()));
                    old.forEach(p -> fixed.add(ObraTerraform.columnKey(p.x(), p.z())));
                    doors.keySet().forEach(p -> fixed.addAll(around(p)));
                    plots.forEach(t -> fixed.addAll(columns(t.area().grow(1))));
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        try {
                            Map<Pos, String> blocks = new LinkedHashMap<>(lifted);
                            blocks.putAll(roads.blocks());
                            if (!batch.plotsOnly) {
                                blocks.putAll(npcPlazas);
                            }
                            blocks.putAll(lamps);
                            List<ObraPather.Entrance> ways = new ArrayList<>(all ? great : List.of());
                            jobEntrances.forEach((id, e) -> {
                                if (all || moved.contains(id)) {
                                    ways.add(e);
                                }
                            });
                            Set<Pos> closed = doorways(world, ways, roads, blocks, doors);
                            List<String> cutOff = jobEntrances.entrySet().stream()
                                    // a last bit of path from the door may do where no whole street fits
                                    .filter(e -> e.getValue().door() != null ? closed.contains(e.getValue().door())
                                            : unreached.contains(e.getValue().at()))
                                    .map(e -> state.jobs.get(e.getKey())).filter(j -> j != null)
                                    .map(j -> j.name + " §7(" + j.x + ", " + j.z + ")").toList();
                            if (!cutOff.isEmpty()) {
                                tell(batch, "§eNão achei caminho até: §f" + String.join("§7; §f", cutOff)
                                        + "§e. Mude de lugar pelo mestre ou abra uma passagem no morro.");
                            }
                            sweep(world, zone, blocks, swept -> {
                                grass(world, blocks);
                                build(batch, world, ObraGrid.model(List.of(blocks)), swept, moved.size());
                            });
                        } catch (RuntimeException e) {
                            plugin.getLogger().log(java.util.logging.Level.WARNING, "Caminhos de " + batch.town, e);
                            finish(batch, "§c⚒ Não deu para traçar os caminhos agora.");
                        }
                    });
                } catch (RuntimeException e) {
                    plugin.getLogger().log(java.util.logging.Level.WARNING, "Caminhos de " + batch.town, e);
                    Bukkit.getScheduler().runTask(plugin, () ->
                            finish(batch, "§c⚒ Não deu para traçar os caminhos agora."));
                }
            });
        });
    }

    /** The streets of the town with one to each plot, and the {@code lamps} that mark the plots. */
    private static ObraModel toPlots(ObraTerrain terrain, ObraTerrain under, List<ObraMasterPlan.Terrace> plots,
                                     List<Point> roots, ObraModel main, ObraWays.Trim trim, int maxDistance,
                                     Map<Pos, String> lamps) {
        Map<Pos, String> all = new LinkedHashMap<>(main.blocks());
        for (ObraMasterPlan.Terrace t : plots) {
            boolean hung = ObraPlots.hung(under, t);
            if (hung) { // the streets that were drawn from above go on down here
                all.forEach((p, state) -> {
                    Integer lid = under.lid(p.x(), p.z());
                    if (state.equals("dirt_path") && (lid == null || p.y() < lid) && !under.taken(p.x(), p.z())) {
                        under.setGround(p.x(), p.z(), p.y());
                        under.setRoad(p.x(), p.z(), true);
                    }
                });
            }
            ObraTerrain land = hung ? under : terrain;
            ObraPlots.rim(t).stream().filter(p -> land.surface(p.x(), p.z()) == p.y())
                    .forEach(p -> lamps.put(p, "coarse_dirt"));
            ObraPlots.Front front = ObraPlots.front(land, ObraPlots.walks(land, roots), t.area(), t.targetY());
            ObraModel way = front == null ? null : ObraPlots.street(land, front, trim, maxDistance);
            if (way != null) {
                way.blocks().forEach(all::putIfAbsent);
                Set<Long> streets = new HashSet<>();
                all.keySet().forEach(p -> streets.add(ObraTerraform.columnKey(p.x(), p.z())));
                lamps.putAll(ObraPlots.posts(land, t, front, streets));
            }
        }
        return ObraGrid.model(List.of(all));
    }

    /** A villager under a building walks this far to a free place at most. */
    private static final int ASIDE = 14;

    /**
     * Ground under somebody who waits in the town, or where people arrive: at their feet, or as high as the ground is
     * by now. Beside the building when one stands there; null when nothing is free, or for an arrival, which stays.
     */
    private static Pos spot(ObraTerrain terrain, Map<Long, Integer> levels, ObraService.NpcPoi poi, Set<Long> busy) {
        int x = poi.at().getBlockX();
        int z = poi.at().getBlockZ();
        int feet = poi.at().getBlockY() - 1;
        if (!terrain.inside(x, z)) {
            return null;
        }
        if (!terrain.taken(x, z)) {
            int y = soon(terrain, levels, x, z);
            return new Pos(x, y, z);
        }
        if (poi.id().startsWith(ObraService.ARRIVAL)) {
            return null;
        }
        Pos best = null;
        double least = Double.MAX_VALUE;
        for (int dx = -ASIDE; dx <= ASIDE; dx++) {
            for (int dz = -ASIDE; dz <= ASIDE; dz++) {
                int y = terrain.inside(x + dx, z + dz) ? soon(terrain, levels, x + dx, z + dz) : 0;
                double far = Math.hypot(dx, dz) + 2 * Math.abs(y - feet);
                if (far < least && open(terrain, levels, x + dx, y, z + dz, busy)) {
                    least = far;
                    best = new Pos(x + dx, y, z + dz);
                }
            }
        }
        return best;
    }

    private static int soon(ObraTerrain terrain, Map<Long, Integer> levels, int x, int z) {
        Integer level = levels.get(ObraTerraform.columnKey(x, z));
        return level == null ? terrain.surface(x, z) : level;
    }

    private static boolean open(ObraTerrain terrain, Map<Long, Integer> levels, int x, int y, int z, Set<Long> busy) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!terrain.inside(x + dx, z + dz) || !terrain.open(x + dx, z + dz) || terrain.water(x + dx, z + dz)
                        || busy.contains(ObraTerraform.columnKey(x + dx, z + dz))
                        || Math.abs(soon(terrain, levels, x + dx, z + dz) - y) > 1) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Adds to {@code blocks} the removal of the bits of hill and tree that hang in the air, see {@link ObraLoose}. */
    private void sweep(World world, Zone zone, Map<Pos, String> blocks, Consumer<Set<Pos>> then) {
        int cx = zone.x();
        int cz = zone.z();
        int radius = zone.columns() == null ? zone.radius() : zone.radius() + MARGIN; // what leaves the box counts as held
        Map<Pos, ObraLoose.Kind> planned = new HashMap<>();
        int bottom = Integer.MAX_VALUE;
        int top = Integer.MIN_VALUE;
        for (Map.Entry<Pos, String> e : blocks.entrySet()) {
            Pos p = e.getKey();
            Material m = Material.matchMaterial(ObraGrid.name(e.getValue()));
            if (m != null && gives(world.getBlockAt(p.x(), p.y(), p.z()))) {
                planned.put(p, ObraLoose.kind(m));
            }
        }
        Map<Long, CompletableFuture<ChunkSnapshot>> chunks = new HashMap<>();
        for (int x = cx - radius; x <= cx + radius; x++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                int y = world.getHighestBlockYAt(x, z);
                bottom = Math.min(bottom, y);
                top = Math.max(top, y);
                int chunkX = x >> 4;
                int chunkZ = z >> 4;
                chunks.computeIfAbsent(ObraTerraform.columnKey(chunkX, chunkZ), k ->
                        world.getChunkAtAsync(chunkX, chunkZ, true).thenApply(Chunk::getChunkSnapshot));
            }
        }
        Pos low = new Pos(cx - radius, Math.max(world.getMinHeight(), bottom - 2), cz - radius);
        Pos high = new Pos(cx + radius, Math.min(world.getMaxHeight() - 1, top + 1), cz + radius);
        CompletableFuture.allOf(chunks.values().toArray(CompletableFuture[]::new)).thenApplyAsync(ready -> {
            Map<Long, ChunkSnapshot> read = new HashMap<>();
            chunks.forEach((k, v) -> read.put(k, v.join()));
            Map<Material, ObraLoose.Kind> kinds = new EnumMap<>(Material.class);
            return ObraLoose.floating(low, high, (x, y, z) -> {
                ObraLoose.Kind soon = planned.get(new Pos(x, y, z));
                return soon != null ? soon : kinds.computeIfAbsent(read.get(ObraTerraform.columnKey(x >> 4, z >> 4))
                        .getBlockType(x & 15, y, z & 15), ObraLoose::kind);
            });
        }).whenComplete((bits, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
            Set<Pos> swept = new HashSet<>();
            if (error != null) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Blocos soltos", error);
            } else {
                List<int[]> others = others(world);
                bits.stream().filter(bit -> bit.stream().anyMatch(p -> zone.has(p.x(), p.z()))
                        && bit.stream().allMatch(p -> obras.free(world.getBlockAt(p.x(), p.y(), p.z())))
                        && (oldFlight(world, bit)
                        || bit.stream().noneMatch(p -> within(others, p.x(), p.y(), p.z()))))
                        .forEach(swept::addAll);
                swept.forEach(p -> blocks.put(p, ObraGrid.AIR));
            }
            then.accept(swept);
        }));
    }

    /** Makes sure that every door opens onto a way to the roads, see {@link ObraDoorway}. Returns the doors without one. */
    private Set<Pos> doorways(World world, List<ObraPather.Entrance> entrances, ObraModel roads,
                              Map<Pos, String> blocks, Map<Point, ObraPather.Style> doorStyles) {
        Map<Long, Integer> tops = new HashMap<>();
        Set<Long> rails = new HashSet<>();
        roads.blocks().forEach((p, state) -> {
            long column = ObraTerraform.columnKey(p.x(), p.z());
            if (ObraPather.railing(state)) {
                rails.add(column);
            } else if (!state.equals(ObraGrid.AIR) && !ObraPather.step(state)) {
                tops.merge(column, p.y(), Math::max);
            }
        });
        tops.keySet().removeAll(rails);
        ObraDoorway.Ground ground = new ObraDoorway.Ground() {
            @Override
            public ObraDoorway.Kind at(int x, int y, int z) {
                String planned = blocks.get(new Pos(x, y, z));
                Block b = world.getBlockAt(x, y, z);
                boolean free = obras.free(b);
                Material m = planned == null || !free ? b.getType()
                        : Material.matchMaterial(ObraGrid.name(planned));
                return kind(m == null ? b.getType() : m, free);
            }

            @Override
            public boolean road(int x, int y, int z) {
                Integer top = tops.get(ObraTerraform.columnKey(x, z));
                return top != null ? top == y : !rails.contains(ObraTerraform.columnKey(x, z))
                        && !blocks.containsKey(new Pos(x, y, z)) && world.getType(x, y, z) == Material.DIRT_PATH;
            }
        };
        Set<Pos> closed = new HashSet<>();
        for (ObraPather.Entrance e : entrances) {
            if (e.door() != null) {
                ObraPather.Style style = doorStyles.getOrDefault(e.at(), ObraPather.Style.VILLAGE);
                String stairs = switch (style) {
                    case STONE -> "stone_brick_stairs";
                    case DESERT -> "sandstone_stairs";
                    case VILLAGE -> "spruce_stairs";
                };
                blocks.putAll(ObraDoorway.join(e.door(), e.dirX(), e.dirZ(), stairs, ground, closed));
            }
        }
        return closed;
    }

    /** {@code free}: it belongs to no building. */
    static ObraDoorway.Kind kind(Material m, boolean free) {
        if (m == Material.WATER || m == Material.LAVA) {
            return ObraDoorway.Kind.WATER;
        }
        if (Tag.CROPS.isTagged(m) || m == Material.FARMLAND) {
            return ObraDoorway.Kind.SOLID;
        }
        if (!m.isSolid()) {
            return !m.isAir() && free && ObraItems.natural(m) ? ObraDoorway.Kind.PLANT : ObraDoorway.Kind.OPEN;
        }
        String name = m.name();
        if (name.endsWith("_DOOR") || name.endsWith("_FENCE_GATE") || name.endsWith("_SIGN")
                || name.endsWith("_PRESSURE_PLATE")) {
            return ObraDoorway.Kind.OPEN;
        }
        return free && (ObraItems.earth(m) || m == Material.DIRT_PATH || m == Material.COARSE_DIRT)
                ? ObraDoorway.Kind.EARTH : ObraDoorway.Kind.SOLID;
    }

    private static Set<Long> around(Point door) {
        Set<Long> out = new HashSet<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                out.add(ObraTerraform.columnKey(door.x() + dx, door.z() + dz));
            }
        }
        return out;
    }

    private void build(Batch batch, World world, ObraModel roads, Set<Pos> swept, int moved) {
        String id = ObraService.roadPrefix(batch.town) + Long.toString(System.currentTimeMillis(), 36);
        try {
            if (!roads.blocks().isEmpty()) {
                builder.saveInstance(id, roads);
                batch.newRoads.add(id);
                batch.looked = batch.inspections.size();
                designer.save();
                builder.buildPath(id, roads, world, perTick(), null,
                        b -> gives(b) || swept.contains(new Pos(b.getX(), b.getY(), b.getZ())), changed ->
                        review(batch, world, done(batch, moved)));
                return;
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Caminhos de " + batch.town + ": " + e.getMessage());
        }
        review(batch, world, done(batch, moved));
    }

    // ---- the last touch -----------------------------------------------------

    private static final String FINISH = "-acabamento";

    /** Whether this road is the last touch on a town, which goes and comes like one. */
    static boolean finish(String road) {
        return road.endsWith(FINISH);
    }

    /** What tells which road came first. */
    static String laid(String road) {
        return finish(road) ? road.substring(0, road.length() - FINISH.length()) : road;
    }

    /** Takes down what hangs in the air anywhere in the town. */
    private void loose(Batch batch, World world, Runnable then) {
        TownSnapshot town = obras.town(batch.town);
        if (town == null) {
            then.run();
            return;
        }
        Map<Pos, String> blocks = new LinkedHashMap<>();
        sweep(world, area(town), blocks, swept -> {
            if (!swept.isEmpty()) {
                tell(batch, "§6⚒ Vistoria: tirei " + swept.size() + " blocos soltos no ar.");
            }
            dig(batch, world, blocks, swept, then);
        });
    }

    /** Joins every wall, fence and pane of the town to what stands beside it, whoever put it there and when. */
    private void join(Batch batch, Runnable then) {
        TownSnapshot town = obras.town(batch.town);
        World world = world(batch);
        if (town == null || world == null) {
            then.run();
            return;
        }
        Zone zone = area(town);
        Map<Long, CompletableFuture<ChunkSnapshot>> chunks = new HashMap<>();
        for (long c : zone.columns()) {
            int x = ObraTerraform.columnX(c) >> 4;
            int z = ObraTerraform.columnZ(c) >> 4;
            chunks.computeIfAbsent(ObraTerraform.columnKey(x, z), k -> world.getChunkAtAsync(x, z, true)
                    .thenApply(Chunk::getChunkSnapshot));
        }
        int bottom = Math.max(world.getMinHeight(), town.center().getBlockY() - DEEP);
        CompletableFuture.allOf(chunks.values().toArray(CompletableFuture[]::new)).thenApplyAsync(ready -> {
            List<Pos> found = new ArrayList<>();
            Map<Material, Boolean> joins = new EnumMap<>(Material.class);
            for (long c : zone.columns()) {
                int x = ObraTerraform.columnX(c);
                int z = ObraTerraform.columnZ(c);
                ChunkSnapshot chunk = chunks.get(ObraTerraform.columnKey(x >> 4, z >> 4)).join();
                for (int y = Math.min(world.getMaxHeight() - 1, chunk.getHighestBlockYAt(x & 15, z & 15) + 1);
                     y >= bottom; y--) {
                    if (joins.computeIfAbsent(chunk.getBlockType(x & 15, y, z & 15), ObraJoin::joins)) {
                        found.add(new Pos(x, y, z));
                    }
                }
            }
            return found;
        }).whenComplete((found, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Muretas de " + batch.town, error);
                then.run();
                return;
            }
            builder.join(world, found, then);
        }));
    }

    /** Edges, earth, trees and lamps, see {@link ObraFinish}. It is kept like a road, on top of the others. */
    private void touch(Batch batch, World world, Runnable then) {
        TownSnapshot town = obras.town(batch.town);
        if (town == null) {
            then.run();
            return;
        }
        ObraTerrain.scan(plugin, world, town.center().getBlockX(), town.center().getBlockZ(), town.radius() + AROUND,
                terrain -> touch(batch, world, town, terrain, then));
    }

    private void touch(Batch batch, World world, TownSnapshot town, ObraTerrain terrain, Runnable then) {
        ObraTerrain upper = terrain == null ? null : terrain.copy();
        if (terrain != null) {
            terrain.lowerDecks();
        }
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        Zone zone = area(town);
        int r = zone.radius() + Math.max(Math.abs(zone.x() - cx), Math.abs(zone.z() - cz));
        tell(batch, "§6⚒ Acabamento: bordas, plantas e luzes...");
        Set<Long> quiet = new HashSet<>(columns(around(new Point(cx, cz), PLAZA)));
        quiet.addAll(lots(batch, 1));
        obras.districts(batch.town, ObraMasterPlan.DistrictKind.LOTE).forEach(t ->
                quiet.addAll(columns(t.area().grow(1))));
        obras.lots(batch.town).forEach(l -> quiet.addAll(columns(l.rect().grow(1))));
        List<Pos> doors = new ArrayList<>();
        obras.entranceDetails(batch.town).forEach(e -> {
            quiet.addAll(around(e.at()));
            doors.add(new Pos(e.at().x(), e.groundY(), e.at().z()));
        });
        obras.townNpcPois(batch.town, world, cx, cz, r).stream().filter(p -> p.at() != null).forEach(p ->
                quiet.addAll(columns(around(new Point(p.at().getBlockX(), p.at().getBlockZ()), 2))));
        Set<Pos> built = new HashSet<>();
        for (ObraInspect.Building b : buildings(world, batch.town, cx, cz, r + AROUND)) {
            built.addAll(b.drawn());
            built.addAll(b.rooms());
        }
        for (Job job : state.jobs.values()) {
            if (!job.active() && job.world.equals(world.getName()) && Math.abs(job.x - cx) <= r
                    && Math.abs(job.z - cz) <= r) {
                ObraPather.Entrance e = designer.model(job) == null ? null : designer.entranceOf(job, null);
                if (e != null) {
                    quiet.addAll(around(e.at()));
                    doors.add(new Pos(e.at().x(), e.groundY(), e.at().z()));
                }
            }
        }
        Map<Long, Integer> others = new HashMap<>(); // somebody's own region, up to this height
        others(world).forEach(o -> {
            for (int x = Math.max(o[0], cx - r); x <= Math.min(o[2], cx + r); x++) {
                for (int z = Math.max(o[1], cz - r); z <= Math.min(o[3], cz + r); z++) {
                    others.merge(ObraTerraform.columnKey(x, z), o[4], Math::max);
                }
            }
        });
        Set<Pos> roads = roadBlocks(batch.town);
        ObraWays.Trim trim = obras.trim(batch.town);
        Map<Long, CompletableFuture<ChunkSnapshot>> chunks = new HashMap<>();
        for (int x = (cx - r) >> 4; x <= (cx + r) >> 4; x++) {
            for (int z = (cz - r) >> 4; z <= (cz + r) >> 4; z++) {
                chunks.put(ObraTerraform.columnKey(x, z), world.getChunkAtAsync(x, z, true)
                        .thenApply(Chunk::getChunkSnapshot));
            }
        }
        CompletableFuture.allOf(chunks.values().toArray(CompletableFuture[]::new)).thenApplyAsync(ready -> {
            Map<Long, ChunkSnapshot> read = new HashMap<>();
            chunks.forEach((k, v) -> read.put(k, v.join()));
            int low = Integer.MAX_VALUE;
            int high = Integer.MIN_VALUE;
            for (int x = cx - r; x <= cx + r; x++) {
                for (int z = cz - r; z <= cz + r; z++) {
                    int y = read.get(ObraTerraform.columnKey(x >> 4, z >> 4)).getHighestBlockYAt(x & 15, z & 15);
                    low = Math.min(low, y);
                    high = Math.max(high, y);
                }
            }
            low = Math.max(world.getMinHeight(), low - 4);
            high = Math.min(world.getMaxHeight() - 1, high + 8);
            Map<Material, ObraFinish.Kind> kinds = new EnumMap<>(Material.class);
            return ObraFinish.plan(new ObraFinish.Box(cx - r, low, cz - r, cx + r, high, cz + r, zone::has,
                    quiet::contains, doors), new ObraFinish.Land() {
                @Override
                public boolean roof(int x, int y, int z) {
                    Material m = read.get(ObraTerraform.columnKey(x >> 4, z >> 4)).getBlockType(x & 15, y, z & 15);
                    return Tag.SLABS.isTagged(m) || Tag.STAIRS.isTagged(m);
                }

                @Override
                public Map<Pos, String> streets(List<Pos> cut, List<Pos> met) {
                    if (terrain == null) {
                        return Map.of();
                    }
                    Map<Point, Integer> heights = new LinkedHashMap<>();
                    met.forEach(p -> heights.put(new Point(p.x(), p.z()), p.y()));
                    List<Point> roots = List.copyOf(heights.keySet());
                    Map<Point, ObraPather.Style> to = new LinkedHashMap<>();
                    cut.forEach(p -> {
                        heights.put(new Point(p.x(), p.z()), p.y());
                        to.put(new Point(p.x(), p.z()), ObraPather.Style.VILLAGE);
                    });
                    return ObraWays.network(terrain, upper, roots, List.of(), to, heights, List.of(), trim,
                            town.radius() * 3, false, new ArrayList<>()).blocks();
                }

                @Override
                public ObraFinish.Kind at(int x, int y, int z) {
                    Material m = read.get(ObraTerraform.columnKey(x >> 4, z >> 4)).getBlockType(x & 15, y, z & 15);
                    ObraFinish.Kind kind = kinds.computeIfAbsent(m, CivsTown::finishKind);
                    Pos p = new Pos(x, y, z);
                    if (m == Material.COARSE_DIRT && quiet.contains(ObraTerraform.columnKey(x, z))) {
                        return ObraFinish.Kind.SAND; // it marks a plot
                    }
                    // the rock under a street is no street
                    if (roads.contains(p) && (kind == ObraFinish.Kind.BUILT || kind == ObraFinish.Kind.ROAD)) {
                        return ObraTerrain.rail(m) || m.name().endsWith("_WALL") ? ObraFinish.Kind.RAIL : ObraFinish.Kind.ROAD;
                    }
                    return kind == ObraFinish.Kind.AIR || kind == ObraFinish.Kind.LIGHT ? kind
                            : built.contains(p) || y <= others.getOrDefault(ObraTerraform.columnKey(x, z), Integer.MIN_VALUE)
                            ? ObraFinish.Kind.BUILT : kind;
                }
            }, trim);
        }).whenComplete((blocks, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (error != null || blocks.isEmpty()) {
                if (error != null) {
                    plugin.getLogger().log(java.util.logging.Level.WARNING, "Acabamento de " + batch.town, error);
                }
                then.run();
                return;
            }
            String id = ObraService.roadPrefix(batch.town) + Long.toString(System.currentTimeMillis(), 36) + FINISH;
            try {
                ObraModel model = ObraGrid.model(List.of(blocks));
                builder.saveInstance(id, model);
                batch.newRoads.add(id);
                designer.save();
                builder.buildPath(id, model, world, perTick(), null, this::gives, n -> then.run());
            } catch (IOException e) {
                plugin.getLogger().warning("Acabamento de " + batch.town + ": " + e.getMessage());
                then.run();
            }
        }));
    }

    /** Rock that grass may cover where it lies flat under the sky; sand, ore and snow stay as they are. */
    private static final Set<Material> STONES = Set.of(Material.STONE, Material.ANDESITE, Material.DIORITE,
            Material.GRANITE, Material.TUFF, Material.DEEPSLATE, Material.GRAVEL);

    static ObraFinish.Kind finishKind(Material m) {
        String name = m.name();
        if (m.isAir()) {
            return ObraFinish.Kind.AIR;
        }
        if (m == Material.WATER || m == Material.LAVA || Tag.ICE.isTagged(m)) {
            return ObraFinish.Kind.WATER;
        }
        if (Tag.CROPS.isTagged(m) || m == Material.FARMLAND || m == Material.SUGAR_CANE || Tag.SAPLINGS.isTagged(m)
                || m == Material.CACTUS || m == Material.PUMPKIN || m == Material.MELON || m == Material.SWEET_BERRY_BUSH) {
            return ObraFinish.Kind.FARM;
        }
        if (ObraItems.light(m) || name.endsWith("LANTERN") || name.endsWith("TORCH")) {
            return ObraFinish.Kind.LIGHT;
        }
        if (Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m)) {
            return ObraItems.natural(m) ? ObraFinish.Kind.WOOD : ObraFinish.Kind.BUILT;
        }
        if (m == Material.DIRT_PATH) {
            return ObraFinish.Kind.ROAD;
        }
        if (!ObraItems.natural(m)) {
            return name.endsWith("COBBLESTONE") ? ObraFinish.Kind.ROCK : ObraFinish.Kind.BUILT;
        }
        if (m == Material.DIRT || m == Material.COARSE_DIRT || m == Material.PODZOL) {
            return ObraFinish.Kind.DIRT;
        }
        return m == Material.GRASS_BLOCK || m == Material.MOSS_BLOCK ? ObraFinish.Kind.GRASS
                : !m.isSolid() ? ObraFinish.Kind.PLANT : STONES.contains(m) ? ObraFinish.Kind.ROCK : ObraFinish.Kind.SAND;
    }

    // ---- looking at how it turned out ---------------------------------------

    /** Columns that may change; {@code null} means the whole town. */
    private record Zone(Set<Long> columns, int x, int z, int radius) {
        boolean has(long column) {
            return columns == null || columns.contains(column);
        }

        boolean has(int x, int z) {
            return has(ObraTerraform.columnKey(x, z));
        }
    }

    /**
     * The whole town as its players see it: what lies inside of its outermost wall, round or square like the wall,
     * with the wall itself. Without a wall it is the square of the town's own radius.
     */
    private Zone area(TownSnapshot town) {
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        ObraState.Work outer = null;
        Set<Long> walls = new HashSet<>();
        for (ObraState.Work work : obras.walls(town.name())) {
            if (work.done == 0) {
                continue;
            }
            if (outer == null || obras.wallRadius(obras.obra(work.id)) > obras.wallRadius(obras.obra(outer.id))) {
                outer = work;
            }
            try {
                ObraModel model = builder.instance(work.key());
                if (model != null) {
                    walls.addAll(columns(model));
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Muralha " + work.id + ": " + e.getMessage());
            }
        }
        if (outer == null) {
            return zone(inside(cx, cz, town.radius(), ObraWalls.SQUARE));
        }
        walls.addAll(inside(outer.x, outer.z, Math.max(town.radius(), obras.wallRadius(obras.obra(outer.id))),
                outer.shape));
        return zone(walls);
    }

    /** Columns within a wall of this shape. */
    static Set<Long> inside(int cx, int cz, int radius, String shape) {
        Set<Long> out = new HashSet<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (!ObraWalls.ROUND.equals(shape) || Math.hypot(dx, dz) <= radius + 0.5) {
                    out.add(ObraTerraform.columnKey(cx + dx, cz + dz));
                }
            }
        }
        return out;
    }

    /** Where to work after a batch: only around what the batch touched. */
    private Zone zone(Batch batch, TownSnapshot town, boolean roads) {
        Set<Long> out = new HashSet<>();
        for (Move move : state.moves) {
            if (!batch.id.equals(move.batch)) {
                continue;
            }
            Job job = state.jobs.get(move.job);
            int reach = (job == null ? 6 : job.radius) + NEARBY;
            for (CivsJobs.Place place : List.of(move.from, move.to)) {
                out.addAll(columns(around(new Point(place.x(), place.z()), reach)));
            }
        }
        if (!batch.lots.isEmpty()) {
            out.addAll(lots(batch, 2));
        }
        for (CivsJobs.Trip trip : batch.trips) {
            if (trip.gates != null) {
                ObraState.Work work = obras.walls(batch.town).stream()
                        .filter(w -> w.id.equals(trip.work)).findFirst().orElse(null);
                if (work != null) {
                    try {
                        ObraModel wall = builder.instance(work.key());
                        if (wall != null && !wall.blocks().isEmpty()) {
                            wall.blocks().keySet().forEach(p ->
                                    out.addAll(columns(around(new Point(p.x(), p.z()), 2))));
                            continue;
                        }
                    } catch (IOException e) {
                        plugin.getLogger().warning("Muralha " + trip.work + ": " + e.getMessage());
                    }
                    ObraDefinition def = obras.obra(work.id);
                    int wr = def == null ? 0 : obras.wallRadius(def);
                    ObraGates.parse(trip.gates).forEach((side, gate) -> {
                        int[] step = ObraGrid.STEP[ObraGrid.side(side)];
                        int gx = work.x + step[0] * wr + (step[0] != 0 ? 0 : gate.shift());
                        int gz = work.z + step[1] * wr + (step[0] != 0 ? gate.shift() : 0);
                        out.addAll(columns(around(new Point(gx, gz), ObraGates.ROAD + NEARBY)));
                    });
                }
                continue;
            }
            for (Spot spot : java.util.Arrays.asList(trip.from, trip.to)) {
                if (spot != null) {
                    out.addAll(columns(around(new Point(spot.x(), spot.z()), 16)));
                }
            }
        }
        if (batch.terraceSite != null) {
            try {
                ObraModel terrace = builder.instance(batch.terraceSite);
                if (terrace != null) {
                    terrace.blocks().keySet().forEach(p ->
                            out.addAll(columns(around(new Point(p.x(), p.z()), 2))));
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Terraço " + batch.terraceSite + ": " + e.getMessage());
            }
        }
        if (roads) {
            List<String> allRoads = new ArrayList<>(batch.newRoads);
            allRoads.addAll(batch.oldRoads);
            for (String road : allRoads) {
                try {
                    ObraModel model = builder.instance(road);
                    if (model != null) {
                        model.blocks().keySet().forEach(p ->
                                out.addAll(columns(around(new Point(p.x(), p.z()), 2))));
                    }
                } catch (IOException e) {
                    plugin.getLogger().warning("Caminho " + road + ": " + e.getMessage());
                }
            }
        }
        return out.isEmpty()
                ? new Zone(null, town.center().getBlockX(), town.center().getBlockZ(), town.radius())
                : zone(out);
    }

    private static Zone zone(Set<Long> columns) {
        int x0 = columns.stream().mapToInt(ObraTerraform::columnX).min().orElse(0);
        int x1 = columns.stream().mapToInt(ObraTerraform::columnX).max().orElse(0);
        int z0 = columns.stream().mapToInt(ObraTerraform::columnZ).min().orElse(0);
        int z1 = columns.stream().mapToInt(ObraTerraform::columnZ).max().orElse(0);
        return new Zone(columns, (x0 + x1) / 2, (z0 + z1) / 2, (Math.max(x1 - x0, z1 - z0) + 1) / 2 + MARGIN);
    }

    /** Digs out what got buried before the roads are drawn, so that they lead along the walls as they should be. */
    private void inspect(Batch batch, World world) {
        heal(batch, world, () -> shape(batch, world, () -> look(batch, world, true, (blocks, found) ->
                dig(batch, world, blocks, () -> {
                    batch.dug += found.dug();
                    stage(batch, Batch.PAVING);
                }), () -> stage(batch, Batch.PAVING))));
    }

    /** Gives the land around what stands now the shape back that it was made with, see {@link ObraRelief}. */
    private void heal(Batch batch, World world, Runnable then) {
        TownSnapshot town = obras.town(batch.town);
        ObraOriginal original = town == null || batch.plotsOnly ? null : original(batch.town);
        if (original == null) {
            then.run();
            return;
        }
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        int r = town.radius();
        Zone zone = batch.whole ? new Zone(null, cx, cz, r) : zone(batch, town, true);
        Set<Long> held = lots(batch, 1);
        obras.districts(batch.town, ObraMasterPlan.DistrictKind.LOTE).forEach(t ->
                held.addAll(columns(t.area().grow(1))));
        obras.lots(batch.town).forEach(l -> held.addAll(columns(l.rect().grow(1))));
        ObraTerrain.scan(plugin, world, cx, cz, r + AROUND, terrain -> {
            if (terrain == null) {
                then.run();
                return;
            }
            Map<Pos, String> blocks = new LinkedHashMap<>();
            try {
                blocks.putAll(ObraRelief.heal(original, land(world, ground(world, terrain, roadBlocks(batch.town))),
                        cx - r, cz - r, cx + r, cz + r, c -> zone.has(c) && !held.contains(c)).blocks());
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Relevo de " + batch.town, e);
            }
            dig(batch, world, blocks, then);
        });
    }

    /** Makes ledges of the upper floors that people laid in the air, and rock of the bare walls of earth. */
    private void shape(Batch batch, World world, Runnable then) {
        TownSnapshot town = obras.town(batch.town);
        boolean noLandChange = state.moves.stream().noneMatch(m -> batch.id.equals(m.batch))
                && batch.lots.isEmpty() && batch.trips.isEmpty() && batch.terraceSite == null;
        if (town == null || batch.roadsOnly || noLandChange) {
            then.run();
            return;
        }
        Zone zone = zone(batch, town, false);
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        int r = town.radius();
        Set<Long> lots = lots(batch, 1);
        ObraTerrain.scan(plugin, world, cx, cz, r + AROUND, terrain -> {
            if (terrain == null) {
                then.run();
                return;
            }
            spare(terrain, stairs);
            applyTerrainLayers(batch.id, batch.town, terrain, stairs);
            Map<Pos, String> blocks = new LinkedHashMap<>();
            try {
                ObraInspect.Ground ground = ground(world, terrain, Set.of());
                ObraInspect.Surface open = (x, z) -> lots.contains(ObraTerraform.columnKey(x, z)) ? null
                            : bare(terrain, ground, x, z);
                blocks.putAll(ObraShelf.shape(cx - r, cz - r, cx + r, cz + r, open, ground));
                ObraInspect.Ground ramps = ramps(world, ground);
                ObraShelf.slivers(cx - r, cz - r, cx + r, cz + r, (x, z) -> !terrain.inside(x, z)
                        || lots.contains(ObraTerraform.columnKey(x, z)) || terrain.water(x, z) || ramps.at(x, terrain.surface(x, z), z) != ObraInspect.Kind.EARTH
                        ? null : Integer.valueOf(terrain.surface(x, z)), ramps, blocks);
                blocks.keySet().removeIf(p -> !zone.has(p.x(), p.z()));
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Forma do terreno de " + batch.town, e);
            }
            dig(batch, world, blocks, then);
        });
    }

    /** When everything is in place: repairs what the roads and slopes did, looks again, and tells what it saw. */
    private void review(Batch batch, World world, String message) {
        review(batch, world, message, 0, 0);
    }

    private void review(Batch batch, World world, String message, int round, int hung) {
        if (batch.plotsOnly) { // nothing was built, and the rest of the town is as it was
            finish(batch, message);
            return;
        }
        TownSnapshot town = obras.town(batch.town);
        Zone sweepZone = town == null ? null : area(town); // what hangs may be far from what changed
        look(batch, world, round == 0, (blocks, found) -> {
            if (round == ROUNDS || round > 0 && blocks.isEmpty()) {
                finishReview(batch, found, hung, message);
                return;
            }
            sweep(world, sweepZone, blocks, swept -> {
                if (blocks.isEmpty()) {
                    finishReview(batch, found, hung + swept.size(), message);
                    return;
                }
                batch.dug += found.dug();
                dig(batch, world, blocks, swept, () -> review(batch, world, message, round + 1, hung + swept.size()));
            });
        }, () -> finish(batch, message));
    }

    private void finishReview(Batch batch, ObraInspect.Result found, int hung, String message) {
        List<String> bad = new ArrayList<>(new TreeSet<>(found.inside().keySet()));
        found.around().keySet().stream().filter(n -> !bad.contains(n)).forEach(bad::add);
        tell(batch, (batch.dug + hung == 0 ? "§a⚒ Vistoria: está tudo no lugar."
                : "§a⚒ Vistoria: tirei " + batch.dug + " blocos de terra e tronco que tapavam construções"
                + (hung == 0 ? "" : " e " + hung + " soltos no ar") + ".") + (bad.isEmpty() ? ""
                : " §eAinda há terra em: §f" + String.join("§7; §f", bad) + "§e."));
        if (batch.whole || batch.oldRoads.stream().anyMatch(CivsTown::finish)) {
            touch(batch, world(batch), () -> join(batch, () -> finish(batch, message)));
        } else {
            join(batch, () -> finish(batch, message));
        }
    }

    /** Looks at one building that was just finished, and digs out what still covers it. */
    void tidy(Job job, String town, Player player, Runnable then) {
        World world = Bukkit.getWorld(job.world);
        ObraModel model = designer.model(job);
        if (world == null || model == null || job.hand) {
            then.run();
            return;
        }
        int reach = job.radius + ObraInspect.REACH;
        ObraTerrain.scan(plugin, world, job.x, job.z, reach + AROUND, terrain -> {
            if (terrain == null) {
                then.run();
                return;
            }
            terrain.lowerDecks();
            Map<Pos, String> blocks = new LinkedHashMap<>(ObraInspect.look(buildings(world, town, job.x, job.z,
                    2 * reach), ground(world, terrain, town == null ? Set.of() : roadBlocks(town))).blocks());
            blocks.keySet().removeIf(p -> Math.abs(p.x() - job.x) > reach || Math.abs(p.z() - job.z) > reach);
            if (blocks.isEmpty()) {
                then.run();
                return;
            }
            String site = "vistoria-" + job.id;
            builder.buildPath(site, ObraGrid.model(List.of(blocks)), world, perTick(), null,
                    b -> ObraItems.natural(b.getType()), n -> {
                        builder.dropBackup(site, 0); // the ground stays level when the building goes
                        if (player != null && n > 0) {
                            player.sendMessage("§a⚒ Vistoria: tirei " + n + " blocos de terra em volta de "
                                    + job.name + ".");
                        }
                        then.run();
                    });
        });
    }

    private interface Seen {
        void accept(Map<Pos, String> blocks, ObraInspect.Result found);
    }

    /** {@code nothing}: the town cannot be read now. */
    private void look(Batch batch, World world, boolean first, Seen then, Runnable nothing) {
        TownSnapshot town = obras.town(batch.town);
        if (town == null) {
            nothing.run();
            return;
        }
        Zone zone = zone(batch, town, true);
        int cx = zone.x();
        int cz = zone.z();
        int r = zone.radius();
        Set<Long> lots = lots(batch, 1);
        ObraTerrain.scan(plugin, world, cx, cz, r + AROUND, terrain -> {
            if (terrain == null) {
                nothing.run();
                return;
            }
            terrain.lowerDecks();
            spare(terrain, stairs);
            applyTerrainLayers(batch.id, batch.town, terrain, stairs);
            List<ObraInspect.Building> buildings = buildings(world, batch.town, cx, cz,
                    zone.columns() == null ? r : r + AROUND);
            Set<Pos> places = new HashSet<>();
            buildings.forEach(b -> places.addAll(b.drawn()));
            builder.hold(world, places, release -> {
                Map<Pos, String> blocks = new LinkedHashMap<>();
                ObraInspect.Result found = null;
                try {
                    Set<Pos> roads = roadBlocks(batch.town);
                    ObraInspect.Ground ground = ground(world, terrain, roads);
                    ObraInspect.Surface open = (x, z) -> lots.contains(ObraTerraform.columnKey(x, z)) ? null
                            : bare(terrain, ground, x, z);
                    found = ObraInspect.look(buildings, ground, zone::has);
                    blocks.putAll(found.blocks());
                    boolean known = original(batch.town) != null; // then the relief is right already
                    if (first && !batch.roadsOnly && !known) {
                        ObraInspect.even(cx - r, cz - r, cx + r, cz + r, open, ground, blocks);
                    }
                    if (!known) {
                        ObraInspect.smooth(cx - r, cz - r, cx + r, cz + r, open, ground, blocks);
                    }
                    blocks.keySet().removeIf(p -> !zone.has(p.x(), p.z())); // it had to see the ground beyond
                } catch (RuntimeException e) {
                    plugin.getLogger().log(java.util.logging.Level.WARNING, "Vistoria de " + batch.town, e);
                }
                release.run();
                if (found == null) {
                    nothing.run();
                } else {
                    then.accept(blocks, found);
                }
            });
        });
    }

    /** The ground with the planks and steps of old ramps on it, which nobody owns any more, as part of their earth. */
    private ObraInspect.Ground ramps(World world, ObraInspect.Ground ground) {
        return new ObraInspect.Ground() {
            @Override
            public ObraInspect.Kind at(int x, int y, int z) {
                ObraInspect.Kind kind = ground.at(x, y, z);
                if (kind != ObraInspect.Kind.KEPT || !RAMP.contains(world.getType(x, y, z))
                        || !obras.free(world.getBlockAt(x, y, z))) {
                    return kind;
                }
                int below = RAMP.contains(world.getType(x, y - 1, z)) ? y - 2 : y - 1;
                return ground.soil(x, below, z) ? ObraInspect.Kind.EARTH : kind;
            }

            @Override
            public boolean soil(int x, int y, int z) {
                return ground.soil(x, y, z);
            }
        };
    }

    /** A piece of the wooden stairs that the first roads of the master had, also when it hangs over somebody's land. */
    private static boolean oldFlight(World world, Set<Pos> bit) {
        Set<Material> made = EnumSet.noneOf(Material.class);
        bit.forEach(p -> made.add(world.getType(p.x(), p.y(), p.z())));
        return made.contains(Material.OAK_FENCE) && made.contains(Material.OAK_PLANKS)
                && made.contains(Material.SPRUCE_STAIRS) && made.size() == 3;
    }

    private static final Set<Material> RAMP = Set.of(Material.OAK_PLANKS, Material.OAK_STAIRS, Material.SPRUCE_PLANKS,
            Material.SPRUCE_STAIRS, Material.DIRT_PATH);

    /** Ground that nobody built on; under a building, on a road and in water there is nothing to smooth. */
    private static Integer bare(ObraTerrain terrain, ObraInspect.Ground ground, int x, int z) {
        if (!terrain.inside(x, z) || terrain.taken(x, z) || terrain.water(x, z) || terrain.playerEdited(x, z)) {
            return null;
        }
        int y = terrain.surface(x, z);
        return ground.at(x, y, z) == ObraInspect.Kind.EARTH ? y : null;
    }

    /** The finished buildings and great works of a town, as they were drawn. */
    List<ObraInspect.Building> buildings(World world, String town, int cx, int cz, int radius) {
        List<ObraInspect.Building> out = new ArrayList<>(town == null ? List.of() : obras.standing(town));
        for (Job job : state.jobs.values()) {
            if (!job.active() && !job.hand && job.world.equals(world.getName()) && Math.abs(job.x - cx) <= radius
                    && Math.abs(job.z - cz) <= radius) {
                ObraModel model = designer.model(job);
                if (model != null) {
                    out.add(ObraInspect.building(job.name + " §7(" + job.x + ", " + job.z + ")§f", model,
                            CivsMover.floor(job, model), ObraSmall.is(job.type),
                            !job.type.equals("@poste") && !isWall(job)));
                }
                builder.forget(job.site);
            }
        }
        return out;
    }

    /** What the roads of the town are made of. */
    private Set<Pos> roadBlocks(String town) {
        Set<Pos> out = new HashSet<>();
        for (String road : builder.saved(ObraService.roadPrefix(town))) {
            try {
                ObraModel model = builder.instance(road);
                model.blocks().forEach((p, s) -> {
                    if (!s.equals(ObraGrid.AIR) && !s.equals("dirt") && !s.equals("grass_block")) {
                        out.add(p);
                    }
                });
            } catch (IOException e) {
                plugin.getLogger().warning("Caminho " + road + ": " + e.getMessage());
            }
        }
        return out;
    }

    /** Regions that no building of the master stands in, as {minX, minZ, maxX, maxZ, maxY, middleY}. */
    private List<int[]> others(World world) {
        Set<Location> ours = new HashSet<>(plugin.getCivsHook().emptyRegions(world, ObraItems::natural));
        state.jobs.values().stream().filter(j -> !j.active() && !j.hand && j.world.equals(world.getName()))
                .forEach(j -> ours.add(CivsDesigner.mark(j)));
        return plugin.getCivsHook().regionRectsExcept(world, ours);
    }

    private static boolean within(List<int[]> regions, int x, int y, int z) {
        return regions.stream().anyMatch(r -> x >= r[0] && z >= r[1] && x <= r[2] && z <= r[3] && y <= r[4]);
    }

    /** Somebody's own region keeps its ground as it is. */
    private ObraInspect.Ground ground(World world, ObraTerrain terrain, Set<Pos> roads) {
        List<int[]> others = others(world);
        return new ObraInspect.Ground() {
            @Override
            public ObraInspect.Kind at(int x, int y, int z) {
                Material m = world.getType(x, y, z);
                if (m.isAir()) {
                    return ObraInspect.Kind.AIR;
                }
                if (m == Material.WATER || m == Material.LAVA) {
                    return ObraInspect.Kind.WATER;
                }
                Integer lid = terrain.lid(x, z);
                if (!ObraItems.natural(m) || lid != null && y > lid || roads.contains(new Pos(x, y, z))
                        || !obras.free(world.getBlockAt(x, y, z)) || within(others, x, y, z)) {
                    return ObraInspect.Kind.KEPT;
                }
                return Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m) ? ObraInspect.Kind.WOOD
                        : m.isSolid() ? ObraInspect.Kind.EARTH : ObraInspect.Kind.SOFT;
            }

            @Override
            public boolean soil(int x, int y, int z) {
                Material m = world.getType(x, y, z);
                return at(x, y, z) == ObraInspect.Kind.EARTH && (m == Material.DIRT || m == Material.COARSE_DIRT);
            }
        };
    }

    private void dig(Batch batch, World world, Map<Pos, String> blocks, Runnable then) {
        dig(batch, world, blocks, Set.of(), then);
    }

    private void dig(Batch batch, World world, Map<Pos, String> blocks, Set<Pos> swept, Runnable then) {
        if (blocks.isEmpty()) {
            then.run();
            return;
        }
        grass(world, blocks);
        String site = "vistoria-" + batch.id + "-" + batch.inspections.size();
        ObraModel model = ObraGrid.model(List.of(blocks));
        try {
            builder.saveInstance(site, model);
            batch.inspections.add(site);
            designer.save();
            builder.buildPath(site, model, world, perTick(), null, b -> ObraItems.natural(b.getType())
                    || ObraItems.paving(b.getType())
                    || swept.contains(new Pos(b.getX(), b.getY(), b.getZ())), n -> then.run());
        } catch (IOException e) {
            plugin.getLogger().warning("Vistoria de " + batch.town + ": " + e.getMessage());
            then.run();
        }
    }

    /** Bare earth that the planned work leaves in the open grows over, except under what somebody built. */
    private void grass(World world, Map<Pos, String> blocks) {
        Map<Pos, String> green = new HashMap<>();
        blocks.forEach((p, state) -> {
            if (state.equals("dirt")) {
                Pos up = new Pos(p.x(), p.y() + 1, p.z());
                String above = blocks.get(up);
                if (above == null ? world.getType(up.x(), up.y(), up.z()).isAir() : above.equals(ObraGrid.AIR)) {
                    green.put(p, "grass_block");
                }
            } else if (state.equals(ObraGrid.AIR)) {
                Pos under = new Pos(p.x(), p.y() - 1, p.z());
                Block b = world.getBlockAt(under.x(), under.y(), under.z());
                if (!blocks.containsKey(under) && b.getType() == Material.DIRT && obras.free(b)
                        && !plugin.getCivsHook().isInRegion(b.getLocation())) {
                    green.put(under, "grass_block");
                }
            }
        });
        blocks.putAll(green);
    }

    private static boolean isWall(Job job) {
        String type = job.type == null ? "" : job.type.toLowerCase(java.util.Locale.ROOT);
        String name = job.name == null ? "" : job.name.toLowerCase(java.util.Locale.ROOT);
        return type.contains("wall") || type.contains("muralha") || name.contains("muralha");
    }

    /** The ground that the inspections took comes back, but never into a building. */
    private void bury(Batch batch, World world, int left, Runnable then) {
        if (batch.inspections.size() <= left) {
            then.run();
            return;
        }
        String site = batch.inspections.getLast();
        Runnable rest = () -> {
            batch.inspections.remove(site);
            designer.save();
            bury(batch, world, left, then);
        };
        try {
            Map<Long, String> expected = new HashMap<>();
            ObraModel placed = builder.instance(site);
            if (placed != null) {
                placed.blocks().forEach((p, s) ->
                        expected.put(ObraBuilder.key(p.x(), p.y(), p.z()), ObraGrid.name(s)));
            }
            builder.putBack(site, world, perTick(),
                    b -> obras.free(b) && canBury(b.getType(), expected.get(b.getBlockKey())), rest);
        } catch (IOException e) {
            plugin.getLogger().warning("Vistoria " + site + ": " + e.getMessage());
            rest.run();
        }
    }

    private static boolean canBury(Material actual, String expected) {
        if (ObraItems.natural(actual) || ObraItems.paving(actual)) {
            return true;
        }
        return expected != null && ObraBuilder.sameOrAgedKey(expected, actual.getKey().getKey());
    }

    /** Whether a road may take the place of this block: ground, paving laid before, a railing that it opens. */
    private boolean gives(Block b) {
        return obras.isPathReplaceable(b) || obras.free(b)
                && !plugin.getCivsHook().isInRegion(b.getLocation())
                && (ObraItems.paving(b.getType()) || ObraTerrain.rail(b.getType()));
    }

    private String done(Batch batch, int moved) {
        if (batch.plotsOnly) {
            int made = batch.plannedDistricts.size() - batch.previousDistricts.size();
            return "§a⚒ Pronto! " + (made == 1 ? "1 lote novo espera" : made + " lotes novos esperam")
                    + " por construções em " + batch.town + ". Escolha uma planta que o mestre sugere o lote.";
        }
        if (batch.finishOnly) {
            return "§a⚒ Pronto! " + batch.town + " ganhou o acabamento.";
        }
        if (moved == 0 && batch.trips.isEmpty()) {
            if (batch.roadsOnly) {
                return "§a⚒ Pronto! Os caminhos de " + batch.town + " foram refeitos.";
            }
            if (batch.whole) {
                return "§a⚒ Pronto! As construções de " + batch.town
                        + " já estavam bem colocadas; ruas e acabamento foram refeitos.";
            }
            return batch.terraceSite != null
                    ? "§e⚒ Nenhuma construção pôde mudar de lugar (platôs e caminhos atualizados)."
                    : "§e⚒ Nenhuma construção mudou de lugar.";
        }
        if (!batch.trips.isEmpty()) {
            return "§a⚒ Pronto! " + names(batch) + (moved == 0 ? "" : " e mais " + moved + (moved == 1
                    ? " construção" : " construções")) + " no lugar certo em " + batch.town + ".";
        }
        return "§a⚒ Pronto! " + (moved == 1 ? "A construção está no lugar novo" : moved + " construções de "
                + batch.town + " estão no lugar novo") + ", com tudo o que havia dentro.";
    }

    private void finish(Batch batch, String message) {
        boolean undone = batch.undoing();
        batch.stage = null;
        spared = null;
        builder.keep(null, Set.of());
        batch.todo.clear();
        boolean actuallyMoved = !batch.trips.isEmpty()
                || state.moves.stream().anyMatch(m -> batch.id.equals(m.batch));
        boolean undoable = actuallyMoved || batch.terraceSite != null
                || !batch.oldRoads.isEmpty() || !batch.newRoads.isEmpty();
        if (!undone && !batch.roadsOnly && !batch.plannedDistricts.isEmpty() && undoable) {
            List<ObraMasterPlan.Terrace> decoded = batch.plannedDistricts.stream()
                    .map(ObraMasterPlan::decodeTerrace)
                    .filter(t -> t != null)
                    .toList();
            obras.saveDistricts(batch.town, decoded);
        } else if (undone && (!batch.previousDistricts.isEmpty() || !batch.plannedDistricts.isEmpty())) {
            List<ObraMasterPlan.Terrace> restored = batch.previousDistricts.stream()
                    .map(ObraMasterPlan::decodeTerrace)
                    .filter(t -> t != null)
                    .toList();
            obras.saveDistricts(batch.town, restored);
        }
        if (undone || !undoable) {
            if (undone) {
                obras.terrainHistory().restoreBackup(batch.town, batch.id);
            } else {
                obras.terrainHistory().dropBackup(batch.id);
            }
            if (batch.terraceSite != null) {
                builder.dropInstance(batch.terraceSite);
                builder.dropBackup(batch.terraceSite, 0);
                batch.terraceSite = null;
            }
            state.batches.remove(batch.id);
            refit.drop(batch);
        }
        designer.save();
        if (obras != null) {
            obras.ensureNpcs();
        }
        tell(batch, message);
        Player player = Bukkit.getPlayer(batch.player);
        if (player != null) {
            if (undone || actuallyMoved || batch.roadsOnly || batch.plotsOnly || batch.finishOnly) {
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f);
            }
            if (!undone && undoable) {
                player.sendMessage(Component.text("§7Não gostou? §b§n[Desfazer]§7 põe tudo de volta.").clickEvent(
                        ClickEvent.runCommand("/obra reorganizar desfazer")));
            }
            if (!undone && !batch.roadsOnly && actuallyMoved) {
                TownSnapshot town = obras.town(batch.town);
                if (town != null) {
                    obras.cinematic().play(player, town.center(),
                            Math.min(28, Math.max(12, town.radius() / 3)), 0, batch.town,
                            "§fVila reorganizada!", 110, 120.0);
                }
            }
        }
    }

    private void tell(Batch batch, String message) {
        Player player = Bukkit.getPlayer(batch.player);
        if (player != null) {
            player.sendMessage(message);
        }
        plugin.getLogger().info(batch.town + ": " + message.replaceAll("§.", ""));
    }

    // ---- undoing ------------------------------------------------------------

    /** Last change of the town that can be taken back, or null. */
    Batch last(String town) {
        return state.batches.values().stream().filter(b -> b.stage == null && b.town.equalsIgnoreCase(town))
                .reduce((a, b) -> b).orElse(null);
    }

    int moved(Batch batch) {
        return (int) state.moves.stream().filter(m -> batch.id.equals(m.batch)).map(m -> m.job).distinct().count();
    }

    void undo(Player player, String town) {
        Batch batch = last(town);
        if (batch == null || busy() != null || !obras.mayChoose(player, town)
                && !batch.player.equals(player.getUniqueId())) {
            player.sendMessage(busy() != null ? "§eEspere um pouco: " + busy() + "."
                    : batch == null ? "§eNada para desfazer em " + town + "." : "§cSó o dono de " + town + " desfaz.");
            return;
        }
        player.sendMessage("§6⚒ Pondo tudo de volta...");
        batch.stage = Batch.UNDOING;
        go(batch);
    }

    private void undoRoads(Batch batch, World world) {
        Set<Pos> inspected = inspectionBlocks(batch);
        List<String> touched = batch.newRoads.stream().filter(CivsTown::finish).toList();
        List<String> streets = batch.newRoads.stream().filter(r -> !finish(r)).toList();
        // the last touch goes first; what was dug after the roads were laid comes back before they go
        unpave(touched, world, (c, paved) -> false, inspected, () ->
                bury(batch, world, batch.looked < 0 ? batch.inspections.size() : batch.looked, () ->
                unpave(streets.reversed(), world, (c, paved) -> false, inspected, () -> {
                    batch.newRoads.forEach(road -> {
                        builder.dropInstance(road);
                        builder.dropBackup(road, 0);
                    });
                    batch.newRoads.clear();
                    stage(batch, Batch.BURYING);
                })));
    }

    private void back(Batch batch, World world, List<String> stayed) {
        Move move = state.moves.stream().filter(m -> batch.id.equals(m.batch)).reduce((a, b) -> b).orElse(null);
        Job job = move == null ? null : state.jobs.get(move.job);
        if (move == null) {
            if (!stayed.isEmpty()) {
                tell(batch, "§eNão voltaram: §f" + String.join("§7; §f", stayed) + "§e.");
            }
            batch.lots.forEach(kind -> obras.dropLot(batch.town, kind));
            stage(batch, Batch.UNTERRAFORMING);
            return;
        }
        if (job == null) {
            designer.mover().drop(List.of(move));
            back(batch, world, stayed);
            return;
        }
        if (job.site.equals(move.from.site())) { // it went back right before a restart
            designer.mover().drop(List.of(move));
            back(batch, world, stayed);
            return;
        }
        designer.mover().back(job, move, null, why -> {
            if (why != null) {
                stayed.add(job.name + " §7(" + why + ")");
            }
            List<Move> over = new ArrayList<>(List.of(move));
            state.moves.stream().filter(m -> m.batch == null && m.job.equals(job.id)).forEach(over::add);
            designer.mover().drop(over);
            designer.save();
            back(batch, world, stayed);
        });
    }

    private void repave(Batch batch, World world, List<String> roads) {
        if (roads.isEmpty()) {
            if (!batch.oldRoads.isEmpty()) {
                obras.lastRoad(batch.town, batch.oldRoads.getLast());
            }
            finish(batch, "§a⚒ Tudo voltou para onde estava.");
            return;
        }
        Runnable rest = () -> repave(batch, world, roads.subList(1, roads.size()));
        try {
            ObraModel road = builder.instance(roads.get(0));
            if (road == null) {
                rest.run();
                return;
            }
            builder.buildPath(roads.get(0), road, world, perTick(), null, b -> gives(b)
                    || ObraItems.worked(b.getType()) && obras.free(b)
                    || obras.free(b) && !plugin.getCivsHook().isInRegion(b.getLocation())
                    && (ObraWays.made(b.getType().getKey().getKey()) // a railing that the finish took away
                    || b.getType().name().endsWith("COBBLESTONE")), n -> rest.run());
        } catch (IOException e) {
            plugin.getLogger().warning("Caminho " + roads.get(0) + ": " + e.getMessage());
            rest.run();
        }
    }
}
