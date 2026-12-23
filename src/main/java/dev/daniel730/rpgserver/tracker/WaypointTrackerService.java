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
import org.bukkit.event.player.PlayerJoinEvent;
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
    private static final long LASTS_MS = 30L * 60L * 1000L;
    /** With /leve the trail is half as long and half as dense. */
    private static final int LIGHT = 2;
    private static final float DUST_SIZE = 1.7f;
    private static final double OVER_GROUND = 0.5; // over the grass
    /** A column of dust shows the place itself from this close, over trees and slopes. */
    private static final double BEAM_FROM = 64;
    private static final int BEAM_HEIGHT = 16;
    /** Draws the column stays for after arriving. */
    private static final int BEAM_STAYS = 50;

    private final RpgServerPlugin plugin;
    private final Map<UUID, Track> tracks = new HashMap<>();
    private BukkitTask task;

    private static final class Track {
        private final Waypoint target;
        private final BossBar bar;
        private final Guide guide;
        private int leaving;

        Track(Waypoint target) {
            this.target = target;
            this.guide = new Guide(() -> new WorldGround(target.world()),
                    new Vector(target.x(), target.y(), target.z()));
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

    /** What a player runs, without the slash, to be guided to the place. */
    public static String trackCommand(String label, Location target) {
        return TrackRequest.command(label, target, TrackRequest.DEFAULT_COLOR).substring(1);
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
        Track track = new Track(new Waypoint(request.label(), world, Math.floor(request.x()) + 0.5, request.y(),
                Math.floor(request.z()) + 0.5, request.color(), System.currentTimeMillis() + LASTS_MS));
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
        long now = System.currentTimeMillis();
        for (UUID id : List.copyOf(tracks.keySet())) {
            Player player = Bukkit.getPlayer(id);
            Track track = tracks.get(id);
            if (track == null) {
                continue;
            }
            if (player == null) {
                if (track.target.expired(now)) {
                    tracks.remove(id);
                }
            } else if (!player.isDead()) {
                guide(player, track);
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
            track.bar.name(Component.text("§b➤ §f" + target.label() + " §7· em outro mundo"));
            return;
        }
        Location at = player.getLocation();
        int less = plugin.getLightModeService().isOn(player) ? LIGHT : 1;
        if (!target.vague() && target.distance(at) < BEAM_FROM) {
            beam(player, target, less);
        }
        if (track.leaving > 0) {
            if (--track.leaving == 0) {
                remove(player.getUniqueId(), player);
            }
            return;
        }
        if (target.reachedFrom(at)) {
            player.hideBossBar(track.bar);
            track.leaving = BEAM_STAYS;
            player.sendMessage(target.vague()
                    ? "§a✔ É por aqui: §f" + target.label() + "§a. Agora procure por perto."
                    : "§a✔ Você chegou: §f" + target.label() + "§a. Está debaixo da coluna de luz.");
            player.playSound(at, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.4f);
            return;
        }
        List<Vector> trail = track.guide.ahead(at.toVector(), Guide.LENGTH / less, Guide.SPACING * less);
        track.bar.name(Component.text(target.hud(at, at.getYaw())
                + (track.guide.noWay() ? " §7· §csem caminho a pé daqui" : "")));
        Particle.DustOptions dust = dust(target);
        for (Vector point : trail) {
            player.spawnParticle(Particle.DUST, point.getX(), point.getY() + OVER_GROUND, point.getZ(), 1,
                    0, 0, 0, 0, dust);
        }
    }

    private static void beam(Player player, Waypoint target, int step) {
        for (int up = 1; up <= BEAM_HEIGHT; up += step) {
            player.spawnParticle(Particle.DUST, target.x(), target.y() + up, target.z(), 1, 0, 0, 0, 0,
                    dust(target), true); // forced, or it would only show from 32 blocks
        }
    }

    /** Dust, because the /leve filter drops every other kind of particle. */
    private static Particle.DustOptions dust(Waypoint target) {
        return new Particle.DustOptions(target.color(), DUST_SIZE);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Track track = tracks.get(event.getPlayer().getUniqueId());
        if (track != null) {
            event.getPlayer().hideBossBar(track.bar);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        Track track = tracks.get(id);
        if (track == null) {
            return;
        }
        if (track.target.expired(System.currentTimeMillis())) {
            tracks.remove(id);
            return;
        }
        event.getPlayer().showBossBar(track.bar);
    }
}
