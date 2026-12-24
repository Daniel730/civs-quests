package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Plays a smooth, crash-safe spectator camera orbit around a newly completed building or town reorganization.
 * Persists the player's previous mode/location in PDC before switching to {@link GameMode#SPECTATOR} so a crash
 * can never leave anyone stuck in spectator mode.
 */
final class ObraCinematic implements Listener {

    record CameraPose(double x, double y, double z, float yaw, float pitch) {
    }

    private static final class Session {
        final Player player;
        final Location center;
        final int radius;
        final int turns;
        final int durationTicks;
        final GameMode savedMode;
        final Location savedLocation;
        int tick;
        BukkitTask task;

        Session(Player player, Location center, int radius, int turns, int durationTicks,
                GameMode savedMode, Location savedLocation) {
            this.player = player;
            this.center = center;
            this.radius = radius;
            this.turns = turns;
            this.durationTicks = durationTicks;
            this.savedMode = savedMode;
            this.savedLocation = savedLocation;
        }
    }

    private final RpgServerPlugin plugin;
    private final ObraPlacement placement;
    private final NamespacedKey modeKey;
    private final NamespacedKey locKey;
    private final NamespacedKey offKey;
    private final Map<UUID, Session> sessions = new HashMap<>();

    ObraCinematic(RpgServerPlugin plugin, ObraPlacement placement) {
        this.plugin = plugin;
        this.placement = placement;
        this.modeKey = new NamespacedKey(plugin, "obra_cine_mode");
        this.locKey = new NamespacedKey(plugin, "obra_cine_loc");
        this.offKey = new NamespacedKey(plugin, "obra_cine_off");
    }

    // ---- pure camera math (unit-testable) -----------------------------------

    static double easeInOut(double t) {
        double c = Math.max(0.0, Math.min(1.0, t));
        return c < 0.5 ? 4.0 * c * c * c : 1.0 - Math.pow(-2.0 * c + 2.0, 3) / 2.0;
    }

    /** Radial angle in radians matching {@link ObraGrid#STEP} (0=-Z, 1=+X, 2=+Z, 3=-X). */
    static double frontAngle(int turns) {
        return switch (Math.floorMod(turns, 4)) {
            case 0 -> -Math.PI / 2.0;
            case 1 -> 0.0;
            case 2 -> Math.PI / 2.0;
            default -> Math.PI;
        };
    }

    static CameraPose frame(double cx, double cy, double cz, int radius, int turns, int tick, int durationTicks) {
        int r = Math.max(5, Math.min(32, radius));
        double raw = durationTicks <= 0 ? 1.0 : (double) tick / durationTicks;
        double t = easeInOut(raw);
        double arc = Math.toRadians(140.0);
        double angle = frontAngle(turns) - arc / 2.0 + arc * t;
        double dist = (r * 1.45 + 5.0) + (r * 0.45 + 3.0) * t;
        double height = (r * 0.45 + 3.0) + (r * 0.50 + 5.0) * t;
        double camX = cx + Math.cos(angle) * dist;
        double camY = cy + height;
        double camZ = cz + Math.sin(angle) * dist;
        double targetY = cy + Math.min(12.0, r * 0.35 + 2.5);
        return lookAt(camX, camY, camZ, cx, targetY, cz);
    }

    private static CameraPose lookAt(double camX, double camY, double camZ, double tx, double ty, double tz) {
        double dx = tx - camX;
        double dy = ty - camY;
        double dz = tz - camZ;
        double horiz = Math.hypot(dx, dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(-Math.atan2(dy, Math.max(1e-6, horiz)));
        return new CameraPose(camX, camY, camZ, yaw, pitch);
    }

    // ---- settings & playback ------------------------------------------------

    boolean isEnabled(Player player) {
        Byte off = player.getPersistentDataContainer().get(offKey, PersistentDataType.BYTE);
        return off == null || off != 1;
    }

    boolean toggleEnabled(Player player) {
        boolean next = !isEnabled(player);
        if (next) {
            player.getPersistentDataContainer().remove(offKey);
        } else {
            player.getPersistentDataContainer().set(offKey, PersistentDataType.BYTE, (byte) 1);
            skip(player);
        }
        return next;
    }

    void playNearby(Location center, int radius, int turns, String title, String subtitle,
                    int durationTicks, double maxDistance) {
        if (center == null || center.getWorld() == null) {
            return;
        }
        for (Player player : center.getWorld().getPlayers()) {
            play(player, center, radius, turns, title, subtitle, durationTicks, maxDistance);
        }
    }

    void play(Player player, Location center, int radius, int turns, String title, String subtitle,
              int durationTicks, double maxDistance) {
        if (player == null || !player.isOnline() || player.isDead()
                || center == null || center.getWorld() == null
                || !player.getWorld().equals(center.getWorld())
                || player.getLocation().distanceSquared(center) > maxDistance * maxDistance
                || !isEnabled(player)
                || player.getGameMode() == GameMode.SPECTATOR
                || (placement != null && placement.active(player))
                || sessions.containsKey(player.getUniqueId())) {
            return;
        }
        GameMode savedMode = player.getGameMode();
        Location savedLocation = player.getLocation().clone();
        saveRecovery(player, savedMode, savedLocation);

        Session session = new Session(player, center.clone(), radius, turns, durationTicks, savedMode, savedLocation);
        sessions.put(player.getUniqueId(), session);

        player.setGameMode(GameMode.SPECTATOR);
        player.showTitle(Title.title(
                Component.text("§6✦ " + title + " ✦"),
                Component.text(subtitle),
                Title.Times.times(Duration.ofMillis(400), Duration.ofMillis(2600), Duration.ofMillis(700))));
        player.sendMessage(Component.text("§7🎬 Cinemática de §f" + title
                + " §7— agache (§fShift§7) ou clique em §b§n[Pular]§7.")
                .clickEvent(ClickEvent.runCommand("/obra pular")));

        step(session);
        session.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!sessions.containsKey(player.getUniqueId()) || !player.isOnline() || player.isDead()) {
                end(session, true);
                return;
            }
            session.tick++;
            if (session.tick >= session.durationTicks) {
                end(session, true);
                return;
            }
            step(session);
        }, 1L, 1L);
    }

    private void step(Session s) {
        World world = s.center.getWorld();
        if (world == null) {
            return;
        }
        CameraPose pose = frame(s.center.getX(), s.center.getY(), s.center.getZ(),
                s.radius, s.turns, s.tick, s.durationTicks);
        double safeY = pose.y();
        int bx = (int) Math.floor(pose.x());
        int bz = (int) Math.floor(pose.z());
        for (int lift = 0; lift < 12; lift++) {
            int by = (int) Math.floor(safeY);
            if (!world.getBlockAt(bx, by, bz).isSolid() && !world.getBlockAt(bx, by + 1, bz).isSolid()) {
                break;
            }
            safeY += 1.0;
        }
        s.player.teleport(new Location(world, pose.x(), safeY, pose.z(), pose.yaw(), pose.pitch()));
        if (s.tick % 10 == 0) {
            s.player.sendActionBar(Component.text("§7🎬 Cinemática §8• §fShift §7para pular"));
        }
        if (s.tick == 0) {
            s.player.playSound(s.player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.0f);
        } else if (s.tick == 16) {
            s.player.playSound(s.player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.25f);
        } else if (s.tick == 32) {
            s.player.playSound(s.player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.5f);
        }
        if (s.tick % 6 == 0) {
            double focalY = Math.min(12.0, Math.max(5, Math.min(32, s.radius)) * 0.35 + 2.5);
            double spread = Math.max(2.5, Math.min(10.0, s.radius * 0.55));
            Location burst = new Location(world, s.center.getX(), s.center.getY() + focalY, s.center.getZ());
            world.spawnParticle(Particle.END_ROD, burst, 8, spread, 2.5, spread, 0.02);
            world.spawnParticle(Particle.HAPPY_VILLAGER, burst, 6, spread, 2.0, spread, 0.0);
            if (s.tick % 18 == 0) {
                world.spawnParticle(Particle.FIREWORK, burst, 6, spread * 0.7, 2.0, spread * 0.7, 0.05);
            }
        }
    }

    boolean skip(Player player) {
        if (player == null) {
            return false;
        }
        Session s = sessions.get(player.getUniqueId());
        if (s == null) {
            return false;
        }
        end(s, true);
        return true;
    }

    void stop() {
        for (Session s : List.copyOf(sessions.values())) {
            end(s, true);
        }
    }

    private void end(Session s, boolean restorePlayer) {
        if (sessions.remove(s.player.getUniqueId()) != s) {
            return;
        }
        if (s.task != null) {
            s.task.cancel();
            s.task = null;
        }
        clearRecovery(s.player);
        if (restorePlayer && s.player.isOnline()) {
            GameMode restore = s.savedMode != null && s.savedMode != GameMode.SPECTATOR
                    ? s.savedMode : GameMode.SURVIVAL;
            if (s.savedLocation != null && s.savedLocation.getWorld() != null) {
                s.player.teleport(ObraFooting.free(s.savedLocation));
            }
            s.player.setGameMode(restore);
            s.player.sendActionBar(Component.empty());
        }
    }

    private void saveRecovery(Player player, GameMode mode, Location loc) {
        player.getPersistentDataContainer().set(modeKey, PersistentDataType.STRING, mode.name());
        player.getPersistentDataContainer().set(locKey, PersistentDataType.STRING,
                loc.getWorld().getName() + "," + loc.getX() + "," + loc.getY() + ","
                        + loc.getZ() + "," + loc.getYaw() + "," + loc.getPitch());
    }

    private void clearRecovery(Player player) {
        player.getPersistentDataContainer().remove(modeKey);
        player.getPersistentDataContainer().remove(locKey);
    }

    // ---- event handlers -----------------------------------------------------

    @EventHandler
    public void onToggleSneak(PlayerToggleSneakEvent event) {
        if (event.isSneaking() && sessions.containsKey(event.getPlayer().getUniqueId())) {
            skip(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSpectateTeleport(PlayerTeleportEvent event) {
        if (sessions.containsKey(event.getPlayer().getUniqueId())
                && event.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s != null) {
            end(s, true);
        }
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s != null) {
            end(s, true);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Session s = sessions.get(event.getEntity().getUniqueId());
        if (s != null) {
            end(s, false);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        String modeName = p.getPersistentDataContainer().get(modeKey, PersistentDataType.STRING);
        if (modeName == null) {
            return;
        }
        String locRaw = p.getPersistentDataContainer().get(locKey, PersistentDataType.STRING);
        clearRecovery(p);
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
}
