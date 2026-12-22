package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Lets a player choose where a building goes: only they see it, following their crosshair or standing on one
 * of the suggested places. Every control works with empty hands.
 */
public final class ObraPlacement implements Listener {

    private static final int TICKS = 3;
    private static final int STILL = 3;           // checks without moving before the ghost shows up
    private static final int LIMIT = 20 * 60 * 4 / TICKS;
    private static final int SIGHT = 70;

    /** What is being placed. {@code start} is the suggestion to begin with, or -1 to follow the crosshair. */
    record Request(String name, ObraShape shape, UnaryOperator<String> palette, Area area, List<Spot> suggestions,
                   int start, Spot previous, Controls controls) {
    }

    /** Ground where the building may stand; {@code outside} says why it cannot leave it. */
    record Area(ObraTerrain terrain, int centerX, int centerZ, int radius, int tolerance, String outside) {
    }

    /** What happens while the player looks for the place. */
    @FunctionalInterface
    interface Controls {
        void confirm(Spot at);

        /** Any other reason not to build there, or null. */
        default String check(Spot at) {
            return null;
        }

        /** There are more drawings of the same building, one at each sneak + F. */
        default boolean redraws() {
            return false;
        }

        /** The next drawing. */
        default ObraShape redraw() {
            throw new UnsupportedOperationException();
        }

        /** Its only place when it takes over from another building, so that it just turns; null otherwise. */
        default Spot fixed() {
            return null;
        }

        /** Blocks that will be gone, so the ghost hides them. */
        default Collection<Pos> removed() {
            return List.of();
        }

        default void cancelled() {
        }
    }

    private final class Session {
        final Player player;
        final Request request;
        final World world;
        ObraShape shape;
        int suggestion;            // -1 while following the crosshair
        Spot spot;
        Spot shown;
        boolean locked;
        String problem;
        int turns;
        int still;
        int age;
        long lastClick;
        boolean usedSneak;         // sneaking was part of another control, so it does not lock
        final Map<Position, BlockData> ghost = new HashMap<>();

        Session(Player player, Request request) {
            this.player = player;
            this.request = request;
            this.shape = request.shape;
            this.world = player.getWorld();
        }
    }

    private final RpgServerPlugin plugin;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private BukkitTask task;

    public ObraPlacement(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    void start(Player player, Request request) {
        cancel(player, null);
        Session s = new Session(player, request);
        s.suggestion = request.start;
        boolean fixed = request.controls.fixed() != null;
        if (fixed) {
            s.suggestion = -1;
            hold(s, request.controls.fixed());
        } else if (s.suggestion >= 0 && s.suggestion < request.suggestions.size()) {
            hold(s, request.suggestions.get(s.suggestion));
        } else if (request.previous != null) {
            s.suggestion = -1;
            hold(s, request.previous);
        } else {
            s.suggestion = -1;
            s.turns = Math.floorMod(Math.round(player.getYaw() / 90f), 4); // front towards the player
        }
        sessions.put(player.getUniqueId(), s);
        player.closeInventory();
        player.sendMessage("§6⚒ Posicionando: §f" + request.name + "\n"
                + "§eClique esquerdo§7 gira  §8•  §eF§7 constrói aqui"
                + (fixed ? "" : "  §8•  §eAgachar§7 prende ou solta") + "\n"
                + (fixed ? "" : "§eRoda do rato§7 mostra os lugares que o mestre sugere ("
                + request.suggestions.size() + ")  §8•  ")
                + (request.controls.redraws() ? "§eAgachar + F§7 desenha outra planta  §8•  " : "")
                + "§eQ§7, §eAgachar + clique esquerdo§7 ou §e/obra cancelar§7 cancela");
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, TICKS);
        }
    }

    void stop() {
        new ArrayList<>(sessions.values()).forEach(s -> cancel(s.player, null));
    }

    boolean active(Player player) {
        return sessions.containsKey(player.getUniqueId());
    }

    void cancel(Player player, String message) {
        Session s = sessions.remove(player.getUniqueId());
        if (s != null) {
            hideGhost(s);
            plugin.getHudMessageService().clear(player);
            if (message != null) {
                player.sendMessage(message);
            }
        }
        if (sessions.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    /** The player gave up; false when nothing was being placed. */
    boolean abandon(Player player) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null) {
            return false;
        }
        cancel(player, "§ePosicionamento cancelado.");
        s.request.controls.cancelled();
        return true;
    }

    private static void hold(Session s, Spot spot) {
        s.locked = true;
        s.turns = spot.turns();
        s.spot = spot;
        s.still = 0;
        s.problem = null;
    }

    private void tick() {
        for (Session s : new ArrayList<>(sessions.values())) {
            if (++s.age > LIMIT || !s.player.isOnline() || !s.player.getWorld().equals(s.world)) {
                abandon(s.player);
                continue;
            }
            Spot next = s.locked ? s.spot : aimed(s);
            if (next == null) {
                show(s, "§eAponte para o chão onde quer construir");
                continue;
            }
            s.still = next.equals(s.spot) ? s.still + 1 : 0;
            s.spot = next;
            if (s.still == 0) {
                hideGhost(s);
            }
            if (s.still <= 1) {
                s.problem = problem(s.request, s.shape, next);
            }
            if (s.still == STILL) {
                showGhost(s);
            }
            if (s.age % 2 == 0) {
                outline(s);
            }
            if (s.age % 4 == 0) {
                status(s);
            }
        }
    }

    private static Spot aimed(Session s) {
        RayTraceResult hit = s.world.rayTraceBlocks(s.player.getEyeLocation(), s.player.getEyeLocation().getDirection(),
                SIGHT, FluidCollisionMode.ALWAYS, true);
        if (hit == null || hit.getHitBlock() == null) {
            return null;
        }
        int x = hit.getHitBlock().getX();
        int z = hit.getHitBlock().getZ();
        return grounded(s, x, z);
    }

    /** Same place after the building turned or changed. */
    private static Spot settled(Session s) {
        Spot only = s.request.controls.fixed();
        return only == null ? grounded(s, s.spot.x(), s.spot.z()) : new Spot(only.x(), only.y(), only.z(), s.turns);
    }

    private static Spot grounded(Session s, int x, int z) {
        Rect r = s.shape.rect(new Spot(x, 0, z, s.turns));
        return new Spot(x, s.request.area.terrain.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ()).level() + 1, z,
                s.turns);
    }

    /** Why the building cannot stand there, or null when it can. */
    private static String problem(Request q, ObraShape shape, Spot at) {
        Area a = q.area;
        Rect r = shape.rect(at);
        if (r.minX() < a.centerX - a.radius || r.maxX() > a.centerX + a.radius
                || r.minZ() < a.centerZ - a.radius || r.maxZ() > a.centerZ + a.radius) {
            return a.outside;
        }
        ObraTerrain.Fit fit = a.terrain.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
        if (fit.taken() > 0) {
            return "já há construção neste espaço";
        }
        return fit.spread() > a.tolerance ? "o terreno é inclinado demais (" + fit.spread() + " blocos)"
                : q.controls.check(at);
    }

    private void show(Session s, String text) {
        // an empty hand has nothing to drop, so the game does not tell the server about Q
        String key = s.player.getInventory().getItemInMainHand().isEmpty() ? "Agachar + clique esquerdo" : "Q";
        plugin.getHudMessageService().show(s.player, Component.text(text + " §8• §e" + key + "§7 cancela"));
    }

    private void status(Session s) {
        String place = s.suggestion >= 0 ? "§bSugestão " + (s.suggestion + 1) + "/" + s.request.suggestions.size()
                + " §8• " : "";
        int away = (int) Math.hypot(s.spot.x() - s.player.getLocation().getX(),
                s.spot.z() - s.player.getLocation().getZ());
        show(s, place + (s.problem == null ? "§a✔ Cabe aqui §8• §eF§7 constrói"
                : "§c✖ " + s.problem) + (s.locked && away > 30 ? " §8• §7a " + away + " blocos, siga a luz" : ""));
    }

    private static void outline(Session s) {
        Particle.DustOptions dust = new Particle.DustOptions(s.problem == null ? Color.LIME : Color.RED, 1.6f);
        Rect r = s.shape.rect(s.spot);
        double y = s.spot.y() + 0.2;
        double step = Math.max(1, (r.maxX() - r.minX() + r.maxZ() - r.minZ()) / 40.0);
        for (double x = r.minX(); x <= r.maxX() + 1; x += step) {
            dot(s, dust, x, y, r.minZ());
            dot(s, dust, x, y, r.maxZ() + 1);
        }
        for (double z = r.minZ(); z <= r.maxZ() + 1; z += step) {
            dot(s, dust, r.minX(), y, z);
            dot(s, dust, r.maxX() + 1, y, z);
        }
        if (s.locked && s.player.getLocation().distanceSquared(
                new Location(s.world, s.spot.x(), s.player.getLocation().getY(), s.spot.z())) > 900) {
            for (int up = 0; up < 60; up += 2) {
                dot(s, dust, s.spot.x() + 0.5, y + up, s.spot.z() + 0.5);
            }
        }
    }

    private static void dot(Session s, Particle.DustOptions dust, double x, double y, double z) {
        s.player.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, dust, true);
    }

    private static void showGhost(Session s) {
        Map<String, BlockData> known = new HashMap<>();
        s.request.controls.removed().forEach(p -> s.ghost.put(Position.block(p.x(), p.y(), p.z()),
                known.computeIfAbsent("minecraft:air", Bukkit::createBlockData)));
        s.shape.placed(s.spot, s.request.palette).forEach(stage -> stage.forEach((p, state) ->
                s.ghost.put(Position.block(p.x(), p.y(), p.z()),
                        known.computeIfAbsent(state, Bukkit::createBlockData))));
        s.player.sendMultiBlockChange(s.ghost);
        s.shown = s.spot;
    }

    private static void hideGhost(Session s) {
        if (s.shown == null) {
            return;
        }
        if (s.player.isOnline() && s.player.getWorld().equals(s.world)) {
            restore(s.player, s.ghost.keySet());
        }
        s.ghost.clear();
        s.shown = null;
    }

    /** Sends the real blocks back to the player. */
    static void restore(Player player, Iterable<Position> positions) {
        World world = player.getWorld();
        Map<Position, BlockData> real = new HashMap<>();
        for (Position p : positions) {
            if (world.isChunkLoaded(p.blockX() >> 4, p.blockZ() >> 4)) {
                real.put(p, world.getBlockData(p.blockX(), p.blockY(), p.blockZ()));
            }
        }
        player.sendMultiBlockChange(real);
    }

    // ---- controls -----------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(PlayerInteractEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getAction() != Action.LEFT_CLICK_AIR && event.getAction() != Action.LEFT_CLICK_BLOCK
                || System.currentTimeMillis() - s.lastClick < 200) {
            return;
        }
        s.lastClick = System.currentTimeMillis();
        if (event.getPlayer().isSneaking()) {
            abandon(event.getPlayer());
            return;
        }
        s.turns = (s.turns + 1) % 4;
        if (s.spot != null) {
            hideGhost(s);
            s.spot = settled(s);
            s.still = 0;
        }
        event.getPlayer().playSound(event.getPlayer().getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (abandon(event.getPlayer())) {
            event.setCancelled(true); // the item stays with the player
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent event) {
        if (active(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onConfirm(PlayerSwapHandItemsEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getPlayer().isSneaking()) {
            s.usedSneak = true;
            if (s.request.controls.redraws()) {
                hideGhost(s);
                s.shape = s.request.controls.redraw();
                s.spot = s.spot == null ? null : settled(s);
                s.still = 0;
                event.getPlayer().playSound(event.getPlayer().getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1f);
            }
            return;
        }
        if (s.spot == null) {
            return;
        }
        String problem = problem(s.request, s.shape, s.spot);
        if (problem != null) {
            event.getPlayer().sendMessage("§cNão dá para construir aqui: " + problem + ".");
            event.getPlayer().playSound(event.getPlayer().getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        cancel(event.getPlayer(), null);
        s.request.controls.confirm(s.spot);
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        // decided on release, so that sneaking to cancel does not also let go of the building
        if (s == null || event.isSneaking() || s.spot == null || s.request.controls.fixed() != null) {
            return;
        }
        if (s.usedSneak) {
            s.usedSneak = false;
            return;
        }
        s.locked = !s.locked;
        s.suggestion = -1;
        event.getPlayer().playSound(event.getPlayer().getLocation(), Sound.BLOCK_LEVER_CLICK, 0.6f,
                s.locked ? 1.2f : 0.8f);
    }

    @EventHandler
    public void onScroll(PlayerItemHeldEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s == null) {
            return;
        }
        event.setCancelled(true);
        int n = s.request.suggestions.size();
        if (n == 0 || s.request.controls.fixed() != null) {
            return;
        }
        int by = Math.floorMod(event.getNewSlot() - event.getPreviousSlot(), 9) < 5 ? 1 : -1;
        s.suggestion = s.suggestion < 0 ? 0 : Math.floorMod(s.suggestion + by, n);
        hideGhost(s);
        hold(s, s.request.suggestions.get(s.suggestion));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cancel(event.getPlayer(), null);
    }

    /** Positions of a model that are worth showing: all of them, last stage on top. */
    static Map<Position, BlockData> ghost(ObraModel model) {
        List<BlockData> states = ObraBuilder.states(model);
        Map<Position, BlockData> out = new HashMap<>();
        model.merged().forEach((e, state) -> out.put(Position.block(e.x(), e.y(), e.z()), states.get(state)));
        return out;
    }
}
