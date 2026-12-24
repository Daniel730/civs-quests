package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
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
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    record Area(ObraTerrain terrain, int centerX, int centerZ, int radius, int tolerance, String outside,
                boolean terraform) {
        Area(ObraTerrain terrain, int centerX, int centerZ, int radius, int tolerance, String outside) {
            this(terrain, centerX, centerZ, radius, tolerance, outside, false);
        }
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
        boolean inSpec;
        GameMode savedMode;
        Location savedLocation;
        int specRadius;
        final Map<Position, BlockData> ghost = new HashMap<>();

        Session(Player player, Request request) {
            this.player = player;
            this.request = request;
            this.shape = request.shape;
            this.world = player.getWorld();
            this.specRadius = Math.clamp(request.area.radius + 10, 24, 48);
        }
    }

    private final RpgServerPlugin plugin;
    private final NamespacedKey specModeKey;
    private final NamespacedKey specLocKey;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private BukkitTask task;

    public ObraPlacement(RpgServerPlugin plugin) {
        this.plugin = plugin;
        String ns = plugin != null ? plugin.getName() : null;
        this.specModeKey = ns != null && !ns.isBlank() ? new NamespacedKey(plugin, "obra_spec_mode") : null;
        this.specLocKey = ns != null && !ns.isBlank() ? new NamespacedKey(plugin, "obra_spec_loc") : null;
    }

    void start(Player player, Request request) {
        cancel(player, null);
        if (plugin.getObraService() != null) {
            plugin.getObraService().hidePlan(player);
        }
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
        player.sendMessage(Component.text("§6⚒ Posicionando: §f" + request.name + "\n"
                + "§eClique esquerdo§7 gira  §8•  §eF§7 constrói aqui"
                + (fixed ? "" : "  §8•  §eAgachar§7 prende ou solta") + "\n"
                + (fixed ? "" : "§eRoda do rato§7 mostra os lugares que o mestre sugere ("
                + request.suggestions.size() + ")  §8•  ")
                + (request.controls.redraws() ? "§eAgachar + F§7 desenha outra planta  §8•  " : "")
                + "§eQ§7, §eAgachar + clique esquerdo§7 ou §e/obra cancelar§7 cancela  §8•  ")
                .append(Component.text("§b§n[Modo Espectador]")
                        .clickEvent(ClickEvent.runCommand("/obra spec"))));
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
            Set<Position> ghost = new HashSet<>(s.ghost.keySet());
            hideGhost(s); // before the way back, which can be far from it
            exitSpec(s);
            restoreLater(plugin, player, ghost);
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

    /** Toggles restricted spectator preview mode during placement so the player can inspect and position better. */
    public boolean toggleSpec(Player player) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null) {
            return false;
        }
        if (s.inSpec) {
            exitSpec(s);
            player.sendMessage("§e👁 Você saiu do modo espectador e voltou ao ponto inicial.");
            return true;
        }
        s.savedMode = player.getGameMode();
        s.savedLocation = player.getLocation().clone();
        s.inSpec = true;
        if (specModeKey != null && specLocKey != null) {
            player.getPersistentDataContainer().set(specModeKey, PersistentDataType.STRING, s.savedMode.name());
            player.getPersistentDataContainer().set(specLocKey, PersistentDataType.STRING,
                    s.savedLocation.getWorld().getName() + "," + s.savedLocation.getX() + ","
                            + s.savedLocation.getY() + "," + s.savedLocation.getZ() + ","
                            + s.savedLocation.getYaw() + "," + s.savedLocation.getPitch());
        }
        player.setGameMode(GameMode.SPECTATOR);
        sendSpecControls(s);
        return true;
    }

    private void exitSpec(Session s) {
        if (!s.inSpec) {
            return;
        }
        s.inSpec = false;
        if (specModeKey != null && specLocKey != null) {
            s.player.getPersistentDataContainer().remove(specModeKey);
            s.player.getPersistentDataContainer().remove(specLocKey);
        }
        if (s.player.isOnline()) {
            GameMode restore = s.savedMode != null && s.savedMode != GameMode.SPECTATOR
                    ? s.savedMode : GameMode.SURVIVAL;
            if (s.savedLocation != null && s.savedLocation.getWorld() != null) {
                s.player.teleport(ObraFooting.free(s.savedLocation));
            }
            s.player.setGameMode(restore);
        }
        s.savedMode = null;
        s.savedLocation = null;
    }

    private void sendSpecControls(Session s) {
        Component bar = Component.text("§b👁 Modo Espectador §7(raio " + s.specRadius + "b)  ")
                .append(Component.text("§a§n[Confirmar]")
                        .clickEvent(ClickEvent.runCommand("/obra pos confirmar")))
                .append(Component.text("  "))
                .append(Component.text("§e§n[Girar]")
                        .clickEvent(ClickEvent.runCommand("/obra pos girar")));
        if (s.request.controls.redraws()) {
            bar = bar.append(Component.text("  "))
                    .append(Component.text("§e§n[Outra planta]")
                            .clickEvent(ClickEvent.runCommand("/obra pos planta")));
        }
        if (!s.request.suggestions.isEmpty() && s.request.controls.fixed() == null) {
            bar = bar.append(Component.text("  "))
                    .append(Component.text("§b§n[Sugestão]")
                            .clickEvent(ClickEvent.runCommand("/obra pos sugestao")));
        }
        bar = bar.append(Component.text("  "))
                .append(Component.text("§c§n[Sair do Spec]")
                        .clickEvent(ClickEvent.runCommand("/obra spec")));
        s.player.sendMessage(bar);
    }

    /** Executes placement actions from clickable chat buttons (works inside Spectator mode). */
    public boolean specAction(Player player, String action) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null) {
            return false;
        }
        switch (action.toLowerCase(java.util.Locale.ROOT)) {
            case "girar" -> {
                s.turns = (s.turns + 1) % 4;
                if (s.spot != null) {
                    hideGhost(s);
                    s.spot = settled(s);
                    s.still = 0;
                }
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f);
            }
            case "planta" -> {
                if (s.request.controls.redraws()) {
                    hideGhost(s);
                    s.shape = s.request.controls.redraw();
                    s.spot = s.spot == null ? null : settled(s);
                    s.still = 0;
                    player.playSound(player.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1f);
                }
            }
            case "sugestao" -> {
                int n = s.request.suggestions.size();
                if (n > 0 && s.request.controls.fixed() == null) {
                    s.suggestion = s.suggestion < 0 ? 0 : Math.floorMod(s.suggestion + 1, n);
                    hideGhost(s);
                    hold(s, s.request.suggestions.get(s.suggestion));
                }
            }
            case "confirmar" -> {
                if (s.spot == null) {
                    player.sendMessage("§eAponte para o lugar antes de confirmar.");
                    return true;
                }
                String problem = problem(s.request, s.shape, s.spot);
                if (problem != null) {
                    player.sendMessage("§cNão dá para construir aqui: " + problem + ".");
                    player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                    return true;
                }
                cancel(player, null);
                s.request.controls.confirm(s.spot);
            }
            default -> {
                return false;
            }
        }
        return true;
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
        int y = hit.getHitBlock().getY();
        int z = hit.getHitBlock().getZ();
        if (s.request.area.terraform && ObraTerrain.underground(s.world, x, y, z)) {
            return new Spot(x, y + 1, z, s.turns);
        }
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
            for (int x = r.minX(); x <= r.maxX(); x++) {
                for (int z = r.minZ(); z <= r.maxZ(); z++) {
                    if (a.terrain.taken(x, z)) {
                        return "já há construção neste espaço, em " + x + ", " + z;
                    }
                }
            }
            return "já há construção neste espaço";
        }
        boolean embedded = a.terrain.overhead(at.x(), at.z())
                || at.y() - 1 < a.terrain.surface(at.x(), at.z()) - ObraTerraform.MAX_SPREAD;
        if (embedded) {
            if (!a.terraform) {
                return "há montanha/desnível aqui — ligue Terraformar para embutir";
            }
            return q.controls.check(at);
        }
        if (fit.spread() > a.tolerance) {
            return "o terreno é inclinado demais (" + fit.spread() + " blocos)"
                    + (a.terraform ? "" : " — ligue Terraformar");
        }
        return q.controls.check(at);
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
        if (s.locked) {
            double px = s.player.getLocation().getX();
            double py = s.player.getLocation().getY();
            double pz = s.player.getLocation().getZ();
            double dx = s.spot.x() + 0.5 - px;
            double dz = s.spot.z() + 0.5 - pz;
            double dist = Math.hypot(dx, dz);
            if (dist > 4.0) {
                Particle.DustOptions guide = new Particle.DustOptions(Color.AQUA, 1.3f);
                double ux = dx / dist;
                double uz = dz / dist;
                double maxStep = Math.min(dist - 1.5, 28.0);
                for (double stepD = 2.0; stepD <= maxStep; stepD += 1.5) {
                    double gx = px + ux * stepD;
                    double gz = pz + uz * stepD;
                    double gy = localFloorY(s.world, (int) Math.floor(gx), (int) Math.floor(py),
                            (int) Math.floor(gz)) + 0.35;
                    dot(s, guide, gx, gy, gz);
                }
            }
            if (dist > 20.0) {
                for (int up = 0; up < 60; up += 2) {
                    dot(s, dust, s.spot.x() + 0.5, y + up, s.spot.z() + 0.5);
                }
            }
        }
    }

    private static int localFloorY(World world, int x, int refY, int z) {
        for (int d = 0; d <= 6; d++) {
            int[] ys = d == 0 ? new int[]{refY - 1} : new int[]{refY - 1 - d, refY - 1 + d};
            for (int y : ys) {
                if (y < world.getMinHeight() || y + 1 >= world.getMaxHeight()) {
                    continue;
                }
                if (world.getBlockAt(x, y, z).getType().isSolid()
                        && world.getBlockAt(x, y + 1, z).isPassable()) {
                    return y + 1;
                }
            }
        }
        return refY;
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

    /** Once more after a moment, for what the player's game was still loading or had asked about meanwhile. */
    static void restoreLater(RpgServerPlugin plugin, Player player, Set<Position> positions) {
        if (positions.isEmpty() || !plugin.isEnabled()) {
            return;
        }
        World world = player.getWorld();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && player.getWorld().equals(world)) {
                restore(player, positions);
            }
        }, 20L);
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

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        abandon(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (specModeKey == null || specLocKey == null) {
            return;
        }
        Player p = event.getPlayer();
        String modeName = p.getPersistentDataContainer().get(specModeKey, PersistentDataType.STRING);
        if (modeName == null) {
            return;
        }
        String locRaw = p.getPersistentDataContainer().get(specLocKey, PersistentDataType.STRING);
        p.getPersistentDataContainer().remove(specModeKey);
        p.getPersistentDataContainer().remove(specLocKey);
        GameMode mode = GameMode.SURVIVAL;
        try {
            GameMode parsed = GameMode.valueOf(modeName);
            if (parsed != GameMode.SPECTATOR) {
                mode = parsed;
            }
        } catch (IllegalArgumentException ignored) {
            // default SURVIVAL
        }
        if (locRaw != null) {
            String[] parts = locRaw.split(",");
            if (parts.length == 6) {
                World w = Bukkit.getWorld(parts[0]);
                if (w != null) {
                    try {
                        p.teleport(ObraFooting.free(new Location(w, Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                                Double.parseDouble(parts[3]), Float.parseFloat(parts[4]), Float.parseFloat(parts[5]))));
                    } catch (NumberFormatException ignored) {
                        // ignore malformed fallback
                    }
                }
            }
        }
        p.setGameMode(mode);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSpectateTeleport(PlayerTeleportEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s != null && s.inSpec && event.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpecMove(PlayerMoveEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s == null || !s.inSpec || s.savedLocation == null || event.getTo() == null) {
            return;
        }
        double dx = event.getTo().getX() - s.savedLocation.getX();
        double dz = event.getTo().getZ() - s.savedLocation.getZ();
        double dy = event.getTo().getY() - s.savedLocation.getY();
        if (dx * dx + dz * dz > s.specRadius * s.specRadius || Math.abs(dy) > 24) {
            event.setCancelled(true);
            plugin.getHudMessageService().show(s.player,
                    Component.text("§e👁 Limite da área de prévia (" + s.specRadius + " blocos)."));
        }
    }

    /** Positions of a model that are worth showing: all of them, last stage on top. */
    static Map<Position, BlockData> ghost(ObraModel model) {
        List<BlockData> states = ObraBuilder.states(model);
        Map<Position, BlockData> out = new HashMap<>();
        model.merged().forEach((e, state) -> out.put(Position.block(e.x(), e.y(), e.z()), states.get(state)));
        return out;
    }
}
