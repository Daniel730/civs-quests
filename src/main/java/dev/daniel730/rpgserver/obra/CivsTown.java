package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.CivsJobs.Batch;
import dev.daniel730.rpgserver.obra.CivsJobs.Job;
import dev.daniel730.rpgserver.obra.CivsJobs.Move;
import dev.daniel730.rpgserver.obra.CivsJobs.Next;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Moves the finished buildings of a town: one where its owner points, or all of them after a plan that also leaves
 * room for the great buildings. Whatever was done together is undone together, roads included.
 */
final class CivsTown {

    private static final int KEPT = 5;          // batches of each town that can still be undone
    private static final int AROUND = 28;       // blocks read beyond the town
    private static final long SHOWN = 20 * 90L; // ticks that the outlines of a plan stay

    /** A plan that nobody accepted yet. */
    record Proposal(TownSnapshot town, World world, boolean tidy, ObraPlanner.Plan plan,
                    Map<String, ObraLots.Design> designs) {
        /** Buildings that end up somewhere else. */
        int moving() {
            return (int) plan.steps().stream().map(s -> s.piece().id()).distinct().count();
        }
    }

    private final RpgServerPlugin plugin;
    private final CivsDesigner designer;
    private final ObraService obras;
    private final ObraBuilder builder;
    private final CivsJobs state;
    private final ObraPlacement placement;
    private final Map<UUID, Set<Location>> outlines = new HashMap<>();

    CivsTown(RpgServerPlugin plugin, CivsDesigner designer, ObraService obras, ObraBuilder builder, CivsJobs state,
             ObraPlacement placement) {
        this.plugin = plugin;
        this.designer = designer;
        this.obras = obras;
        this.builder = builder;
        this.state = state;
        this.placement = placement;
    }

    /** Buildings of the same trade are neighbours. */
    static String group(String type) {
        if (type.equals("@casa")) {
            return "casas";
        }
        if (type.equals("@horta") || type.contains("farm") || type.contains("ranch") || type.contains("lumberyard")
                || type.equals("greenhouse")) {
            return "campo";
        }
        if (type.contains("shop") || type.contains("market") || type.contains("warehouse")) {
            return "comercio";
        }
        return type.startsWith("@") ? "luzes" : "oficinas";
    }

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
                    designer.survey(world, terrain);
                    obras.holdLots(world, terrain, null);
                    ObraPlacement.Area area = new ObraPlacement.Area(terrain, centre.getBlockX(), centre.getBlockZ(),
                            reach, ObraTerraform.MAX_SPREAD, town == null ? "fica longe demais" : "fica fora da vila",
                            true);
                    Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                        List<Spot> spots = shape.suggest(terrain, centre.getBlockX(), centre.getBlockZ(), reach,
                                reach, ObraTerraform.MAX_SPREAD, 5);
                        Bukkit.getScheduler().runTask(plugin, () -> placement.start(player,
                                new ObraPlacement.Request(job.name, shape, s -> s, area, spots, -1, null,
                                        controls(player, job, shape))));
                    });
                });
    }

    private ObraPlacement.Controls controls(Player player, Job job, ObraShape shape) {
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
                return lot == null ? null : obras.lotNotice(lot);
            }
        };
    }

    // ---- the plan -----------------------------------------------------------

    /** Why nobody can plan the town now, or null. */
    String busy() {
        Batch batch = running();
        return batch == null ? null : "o mestre ainda está mudando construções em " + batch.town;
    }

    /** Draws the town anew. {@code tidy}: every building in rows; otherwise only what is in the way moves. */
    void propose(Player player, String name, boolean tidy, Consumer<Proposal> then) {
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
            Map<Job, ObraPlanner.Piece> pieces = pieces(player, town, world, terrain);
            Set<Location> marks = new HashSet<>();
            pieces.keySet().forEach(j -> marks.add(CivsDesigner.mark(j)));
            plugin.getCivsHook().regionRectsExcept(world, marks)
                    .forEach(r -> terrain.take(r[0], r[1], r[2], r[3]));
            obras.reserve(world, terrain);
            designer.reserve(world, terrain, pieces.keySet());
            Map<String, List<ObraLots.Design>> kinds = new LinkedHashMap<>();
            obras.unplacedKinds(name).forEach(k -> kinds.put(k, obras.designs(name, k)));
            kinds.values().removeIf(List::isEmpty);
            ObraPlanner planner = new ObraPlanner(terrain, cx, cz, town.radius(), List.copyOf(pieces.values()));
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                Proposal proposal = draw(planner, town, world, tidy, kinds);
                Bukkit.getScheduler().runTask(plugin, () -> then.accept(proposal));
            });
        });
    }

    /** Room for the largest design of each kind; the ones that do not fit try again with the next design. */
    private static Proposal draw(ObraPlanner planner, TownSnapshot town, World world, boolean tidy,
                                 Map<String, List<ObraLots.Design>> kinds) {
        Map<String, ObraLots.Design> designs = new LinkedHashMap<>();
        kinds.forEach((kind, all) -> designs.put(kind, all.get(0)));
        Proposal best = null;
        while (true) {
            ObraPlanner.Plan plan = planner.plan(designs.entrySet().stream().map(e -> {
                ObraShape s = e.getValue().shape();
                return new ObraPlanner.Lot(e.getKey(), s.maxX() - s.minX() + 1, s.maxZ() - s.minZ() + 1,
                        e.getValue().reach());
            }).toList(), tidy);
            if (best == null || plan.lots().size() > best.plan.lots().size()) {
                best = new Proposal(town, world, tidy, plan, Map.copyOf(designs));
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

    /** The buildings that may move, with their ground cleared in the terrain. */
    private Map<Job, ObraPlanner.Piece> pieces(Player player, TownSnapshot town, World world, ObraTerrain terrain) {
        Map<Job, ObraPlanner.Piece> out = new LinkedHashMap<>();
        for (Job job : state.jobs.values()) {
            boolean here = job.world.equals(world.getName()) && (ObraSmall.is(job.type)
                    ? town.name().equalsIgnoreCase(job.town) : plugin.getCivsHook().ownsBuilding(player.getUniqueId(), CivsDesigner.mark(job))
                    && town.name().equalsIgnoreCase(plugin.getCivsHook().townNameAt(CivsDesigner.mark(job))));
            if (!here || designer.mover().refusal(job) != null) {
                continue;
            }
            ObraModel model = designer.model(job);
            int floor = CivsMover.floor(job, model);
            CivsMover.body(job, model, floor).keySet()
                    .forEach(p -> terrain.level(new Rect(p.x(), p.z(), p.x(), p.z()), floor - 1));
            terrain.level(rect(job), floor - 1);
            out.put(job, new ObraPlanner.Piece(job.id, job.radius, group(job.type),
                    new Spot(job.x, floor, job.z, Math.floorMod(job.turns, 4))));
        }
        return out;
    }

    /** Draws the plan on the ground, for this player only: lime for buildings that move, gold for the great ones. */
    void show(Player player, Proposal proposal) {
        hide(player);
        Set<Location> shown = outlines.computeIfAbsent(player.getUniqueId(), k -> new HashSet<>());
        Map<String, ObraPlanner.Step> last = new LinkedHashMap<>();
        proposal.plan.steps().forEach(s -> last.put(s.piece().id(), s));
        last.values().forEach(s -> outline(player, proposal.world, s.piece().rect(s.to()),
                Material.LIME_CONCRETE.createBlockData(), shown));
        proposal.plan.lots().forEach((kind, spot) -> outline(player, proposal.world,
                proposal.designs.get(kind).shape().rect(spot), Material.GOLD_BLOCK.createBlockData(), shown));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (outlines.get(player.getUniqueId()) == shown) {
                hide(player);
            }
        }, SHOWN);
    }

    private static void outline(Player player, World world, Rect r, BlockData data, Set<Location> shown) {
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if ((x == r.minX() || x == r.maxX() || z == r.minZ() || z == r.maxZ())
                        && world.isChunkLoaded(x >> 4, z >> 4)) {
                    Location at = world.getHighestBlockAt(x, z).getLocation();
                    player.sendBlockChange(at, data);
                    shown.add(at);
                }
            }
        }
    }

    void hide(Player player) {
        Set<Location> shown = outlines.remove(player.getUniqueId());
        if (shown != null && player.isOnline()) {
            shown.stream().filter(l -> l.getWorld().equals(player.getWorld()) && l.isChunkLoaded())
                    .forEach(l -> player.sendBlockChange(l, l.getBlock().getBlockData()));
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
        proposal.plan.steps().forEach(s -> batch.todo.add(new Next(s.piece().id(), s.to().x(), s.to().z(),
                s.to().turns())));
        proposal.plan.lots().forEach((kind, spot) -> {
            ObraLots.Design design = proposal.designs.get(kind);
            obras.keepLot(town, new ObraLots.Lot(kind, design.obra(), spot, design.shape().rect(spot), true));
            batch.lots.add(kind);
        });
        if (proposal.tidy) {
            batch.oldRoads.addAll(builder.saved(ObraService.roadPrefix(town)));
        }
        batch.stage = Batch.CLEARING;
        designer.save();
        go(batch);
    }

    private Batch batch(String town, Player player) {
        Batch batch = new Batch(Long.toString(System.currentTimeMillis(), 36), town, player.getUniqueId(),
                System.currentTimeMillis());
        state.batches.put(batch.id, batch);
        List<Batch> all = state.batches.values().stream().filter(b -> b.town.equals(town)).toList();
        all.subList(0, Math.max(0, all.size() - KEPT)).forEach(this::drop);
        return batch;
    }

    private void drop(Batch batch) {
        state.batches.remove(batch.id);
        designer.mover().drop(state.moves.stream().filter(m -> batch.id.equals(m.batch)).toList());
        batch.oldRoads.forEach(builder::dropInstance);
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
        World world = world(batch);
        designer.save();
        switch (batch.stage) {
            case Batch.CLEARING -> clearRoads(batch, world);
            case Batch.MOVING -> next(batch, new ArrayList<>(), batch.todo.size());
            case Batch.PAVING -> pave(batch, world);
            case Batch.UNDOING -> undoRoads(batch, world);
            default -> finish(batch, "§c⚒ O mestre se perdeu no meio do plano.");
        }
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
        unpave(batch.oldRoads.reversed(), world, () -> {
            if (!batch.oldRoads.isEmpty()) {
                obras.lastRoad(batch.town, null);
            }
            batch.stage = Batch.MOVING;
            go(batch);
        });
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
                before.blocks().forEach(ground::put); // the oldest road saw the ground as it was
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

    private void unpave(List<String> roads, World world, Runnable then) {
        if (roads.isEmpty()) {
            then.run();
            return;
        }
        Runnable rest = () -> unpave(roads.subList(1, roads.size()), world, then);
        try {
            builder.unpave(roads.get(0), world, perTick(), obras::isPathReplaceable, rest);
        } catch (IOException e) {
            plugin.getLogger().warning("Caminho " + roads.get(0) + ": " + e.getMessage());
            rest.run();
        }
    }

    private void next(Batch batch, List<String> stayed, int total) {
        if (batch.todo.isEmpty()) {
            if (!stayed.isEmpty()) {
                tell(batch, "§eFicaram onde estavam: §f" + String.join("§7; §f", stayed) + "§e.");
            }
            batch.stage = Batch.PAVING;
            go(batch);
            return;
        }
        Next next = batch.todo.get(0);
        Job job = state.jobs.get(next.job());
        Consumer<String> then = why -> {
            if (why != null) {
                stayed.add(job.name + " §7(" + why + ")");
            }
            batch.todo.remove(next);
            designer.save();
            next(batch, stayed, total);
        };
        if (job == null || job.x == next.x() && job.z == next.z()) { // gone, or it got there before a restart
            batch.todo.remove(next);
            next(batch, stayed, total);
            return;
        }
        Player player = Bukkit.getPlayer(batch.player);
        if (player != null) {
            plugin.getHudMessageService().show(player, Component.text("§6⚒ Mudando " + job.name + " §7("
                    + (total - batch.todo.size() + 1) + "/" + total + ")"));
        }
        designer.mover().move(job, new Spot(next.x(), CivsMover.ANY, next.z(), next.turns()), batch.id, then);
    }

    /** Joins the doors of the buildings that moved, or of the whole town when its old roads are gone. */
    private void pave(Batch batch, World world) {
        TownSnapshot town = obras.town(batch.town);
        Set<String> moved = new HashSet<>();
        state.moves.stream().filter(m -> batch.id.equals(m.batch)).forEach(m -> moved.add(m.job));
        if (town == null || moved.isEmpty() && batch.oldRoads.isEmpty()) {
            finish(batch, moved.isEmpty() ? "§e⚒ Nada mudou de lugar." : done(batch, moved.size()));
            return;
        }
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        ObraTerrain.scan(plugin, world, cx, cz, town.radius() + AROUND, terrain -> {
            if (terrain == null) {
                finish(batch, done(batch, moved.size()));
                return;
            }
            designer.survey(world, terrain);
            obras.lots(batch.town).forEach(l -> terrain.take(l.rect().minX(), l.rect().minZ(), l.rect().maxX(),
                    l.rect().maxZ()));
            boolean all = !batch.oldRoads.isEmpty();
            List<Point> roots = new ArrayList<>(List.of(new Point(cx, cz)));
            Location master = obras.master(batch.town);
            if (master != null && world.equals(master.getWorld())) {
                roots.add(new Point(master.getBlockX(), master.getBlockZ()));
            }
            Map<Point, ObraPather.Style> doors = new LinkedHashMap<>();
            obras.entrances(batch.town).forEach(p -> doors.put(p, ObraPather.Style.VILLAGE));
            for (Job job : state.jobs.values()) {
                if (!job.active() && job.world.equals(world.getName()) && !job.type.equals("@poste")
                        && Math.abs(job.x - cx) <= town.radius() && Math.abs(job.z - cz) <= town.radius()) {
                    doors.put(ObraPather.entrance(job.x, job.z, job.radius, job.turns), CivsDesigner.pathStyle(job));
                }
            }
            if (!all) {
                Set<Point> ours = new HashSet<>();
                moved.stream().map(state.jobs::get).filter(j -> j != null && !j.type.equals("@poste")).forEach(j ->
                        ours.add(ObraPather.entrance(j.x, j.z, j.radius, j.turns)));
                doors.keySet().stream().filter(p -> !ours.contains(p)).forEach(roots::add);
                doors.keySet().retainAll(ours);
            }
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                List<Point> unreached = new ArrayList<>();
                ObraModel roads = ObraPather.network(terrain, roots, doors, town.radius() * 3, all, unreached);
                Bukkit.getScheduler().runTask(plugin, () -> build(batch, world, roads, moved.size()));
            });
        });
    }

    private void build(Batch batch, World world, ObraModel roads, int moved) {
        String id = ObraService.roadPrefix(batch.town) + Long.toString(System.currentTimeMillis(), 36);
        try {
            if (!roads.blocks().isEmpty()) {
                builder.saveInstance(id, roads);
                batch.newRoads.add(id);
                designer.save();
                builder.buildPath(id, roads, world, perTick(), null, obras::isPathReplaceable, changed ->
                        finish(batch, done(batch, moved)));
                return;
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Caminhos de " + batch.town + ": " + e.getMessage());
        }
        finish(batch, done(batch, moved));
    }

    private static String done(Batch batch, int moved) {
        return "§a⚒ Pronto! " + (moved == 1 ? "A construção está no lugar novo" : moved + " construções de "
                + batch.town + " estão no lugar novo") + ", com tudo o que havia dentro.";
    }

    private void finish(Batch batch, String message) {
        boolean undone = Batch.UNDOING.equals(batch.stage);
        batch.stage = null;
        batch.todo.clear();
        boolean moved = state.moves.stream().anyMatch(m -> batch.id.equals(m.batch));
        if (undone || !moved && batch.oldRoads.isEmpty()) {
            state.batches.remove(batch.id);
        }
        designer.save();
        tell(batch, message);
        Player player = Bukkit.getPlayer(batch.player);
        if (player != null) {
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f);
            if (!undone && moved) {
                player.sendMessage(Component.text("§7Não gostou? §b§n[Desfazer]§7 põe tudo de volta.").clickEvent(
                        ClickEvent.runCommand("/obra reorganizar desfazer")));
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
        unpave(batch.newRoads.reversed(), world, () -> {
            batch.newRoads.forEach(builder::dropInstance);
            batch.newRoads.clear();
            back(batch, world, new ArrayList<>());
        });
    }

    private void back(Batch batch, World world, List<String> stayed) {
        Move move = state.moves.stream().filter(m -> batch.id.equals(m.batch)).reduce((a, b) -> b).orElse(null);
        Job job = move == null ? null : state.jobs.get(move.job);
        if (move == null) {
            if (!stayed.isEmpty()) {
                tell(batch, "§eNão voltaram: §f" + String.join("§7; §f", stayed) + "§e.");
            }
            batch.lots.forEach(kind -> obras.dropLot(batch.town, kind));
            repave(batch, world, List.copyOf(batch.oldRoads));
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
            builder.buildPath(roads.get(0), road, world, perTick(), null, obras::isPathReplaceable, n -> rest.run());
        } catch (IOException e) {
            plugin.getLogger().warning("Caminho " + roads.get(0) + ": " + e.getMessage());
            rest.run();
        }
    }
}
