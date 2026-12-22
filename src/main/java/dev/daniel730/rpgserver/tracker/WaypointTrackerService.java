package dev.daniel730.rpgserver.tracker;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Guides each player to one place at a time: a trail of dust on the ground, which only they see, and
 * the distance and direction at the top of the screen.
 */
public final class WaypointTrackerService implements Listener {

    private static final long PERIOD_TICKS = 8L;
    /** The way is searched again once in this many draws; in between the same points are drawn. */
    private static final int DRAWS_PER_SEARCH = 3;
    private static final long LASTS_MS = 30L * 60L * 1000L;
    /** With /leve the trail is half as long and half as dense. */
    private static final int LIGHT = 2;
    private static final float DUST_SIZE = 1.3f;
    private static final double OVER_GROUND = 0.2;

    private final RpgServerPlugin plugin;
    private final Map<UUID, Track> tracks = new HashMap<>();
    private BukkitTask task;

    private static final class Track {
        private final Waypoint target;
        private final BossBar bar;
        private List<Vector> trail = List.of();
        private int draws;

        Track(Waypoint target) {
            this.target = target;
            this.bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        }
    }

    public WaypointTrackerService(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, PERIOD_TICKS, PERIOD_TICKS);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        List.copyOf(tracks.keySet()).forEach(id -> remove(id, Bukkit.getPlayer(id)));
    }

    // ---- buttons in messages ------------------------------------------------

    /** {@code [Rastrear]}, to put after a message about this place. A NaN height tracks only the area. */
    public static Component trackButton(String label, Location target) {
        return trackButton(label, target, TrackRequest.DEFAULT_COLOR);
    }

    public static Component trackButton(String label, Location target, Color color) {
        return Component.textOfChildren(Component.text(" "),
                Component.text("[Rastrear]", NamedTextColor.AQUA, TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.runCommand(TrackRequest.command(label, target, color)))
                        .hoverEvent(HoverEvent.showText(Component.text("Seguir uma trilha no chão até lá"))));
    }

    /** A message written with § colours, followed by its button. */
    public static Component withButton(String message, String label, Location target, Color color) {
        return Component.textOfChildren(LegacyComponentSerializer.legacySection().deserialize(message),
                trackButton(label, target, color));
    }

    // ---- tracking -----------------------------------------------------------

    /** Starts guiding the player, instead of to wherever they were going. */
    void track(Player player, TrackRequest request, World world) {
        remove(player.getUniqueId(), player);
        Track track = new Track(new Waypoint(request.label(), world, request.x(), request.y(), request.z(),
                request.color(), System.currentTimeMillis() + LASTS_MS));
        tracks.put(player.getUniqueId(), track);
        player.sendMessage("§b➤ Rastreando §f" + request.label()
                + "§b. §7Siga a trilha no chão; §f/rastrear parar §7desliga.");
        player.showBossBar(track.bar);
        guide(player, track);
    }

    /** Returns the name of the place the player was going to, or null. */
    String cancel(Player player) {
        Track track = remove(player.getUniqueId(), player);
        return track == null ? null : track.target.label();
    }

    private Track remove(UUID id, Player player) {
        Track track = tracks.remove(id);
        if (track != null && player != null) {
            player.hideBossBar(track.bar);
        }
        return track;
    }

    private void tick() {
        for (UUID id : List.copyOf(tracks.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                tracks.remove(id);
            } else if (!player.isDead()) {
                guide(player, tracks.get(id));
            }
        }
    }

    private void guide(Player player, Track track) {
        Waypoint target = track.target;
        if (target.expired(System.currentTimeMillis())) {
            remove(player.getUniqueId(), player);
            player.sendMessage("§7O rastreio de §f" + target.label() + " §7terminou.");
            return;
        }
        if (!player.getWorld().equals(target.world())) {
            track.trail = List.of();
            track.draws = 0;
            track.bar.name(Component.text("§b➤ §f" + target.label() + " §7· em outro mundo"));
            return;
        }
        Location at = player.getLocation();
        if (target.reachedFrom(at)) {
            remove(player.getUniqueId(), player);
            player.sendMessage(target.vague()
                    ? "§a✔ É por aqui: §f" + target.label() + "§a. Agora procure por perto."
                    : "§a✔ Você chegou: §f" + target.label() + "§a.");
            player.playSound(at, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.4f);
            return;
        }
        track.bar.name(Component.text(target.hud(at, at.getYaw())));
        int less = plugin.getLightModeService().isOn(player) ? LIGHT : 1;
        if (track.draws++ % DRAWS_PER_SEARCH == 0) {
            track.trail = TrailPath.trail(new WorldGround(target.world()), at.toVector(),
                    new Vector(target.x(), target.y(), target.z()), TrailPath.LENGTH / less, TrailPath.SPACING * less);
        }
        // Dust, because the /leve filter drops every other kind of particle.
        Particle.DustOptions dust = new Particle.DustOptions(target.color(), DUST_SIZE);
        for (Vector point : track.trail) {
            player.spawnParticle(Particle.DUST, point.getX(), point.getY() + OVER_GROUND, point.getZ(), 1,
                    0, 0, 0, 0, dust);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        remove(event.getPlayer().getUniqueId(), event.getPlayer());
    }
}
