package dev.daniel730.rpgserver.telemetry;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.gui.PlayerHubHolder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.scheduler.BukkitTask;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

/**
 * Lightweight, async-flushed JSONL audit log of player actions and RPGServer warnings/errors so
 * the periodic Ollama watchdog can correlate server bugs with the exact actions preceding them.
 * Passwords/emails in authentication commands are always redacted before enqueueing.
 */
public final class PlayerAuditLogger implements Listener {

    private static final int RETENTION_DAYS = 7;
    private static final long FLUSH_INTERVAL_TICKS = 40L;
    private static final long DENY_THROTTLE_MS = 1000L;
    private static final long KEY_BLOCK_THROTTLE_MS = 400L;
    private static final double MIN_TELEPORT_DIST_SQ = 32.0 * 32.0;

    private static final Set<String> SENSITIVE_COMMANDS = Set.of(
            "login", "l", "register", "reg", "changepassword", "changepass",
            "cp", "authme", "email", "unregister", "logout", "captcha"
    );

    private static final Set<Material> KEY_CONTAINERS = Set.of(
            Material.CHEST, Material.TRAPPED_CHEST, Material.BARREL,
            Material.SPAWNER, Material.HOPPER, Material.ENDER_CHEST
    );

    private final RpgServerPlugin plugin;
    private final Path logDir;
    private final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<>();
    private final Map<UUID, Long> lastDenyMs = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastKeyBlockMs = new ConcurrentHashMap<>();
    private BukkitTask flushTask;
    private Handler logHandler;
    private volatile boolean started;

    public PlayerAuditLogger(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.logDir = plugin.getDataFolder().toPath().resolve("logs");
    }

    public void start() {
        stop();
        try {
            Files.createDirectories(logDir);
            cleanupOldLogs();
        } catch (IOException e) {
            plugin.getLogger().warning("PlayerAuditLogger: não foi possível preparar pasta de logs: " + e.getMessage());
            return;
        }
        started = true;
        logHandler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (!started || record == null || record.getLevel().intValue() < Level.WARNING.intValue()) {
                    return;
                }
                String msg = record.getMessage() == null ? "" : record.getMessage();
                if (msg.contains("PlayerAuditLogger")) {
                    return; // prevent recursion
                }
                if (record.getThrown() != null) {
                    msg = msg + " | " + record.getThrown().getClass().getSimpleName()
                            + ": " + String.valueOf(record.getThrown().getMessage());
                }
                enqueue("RPG_LOG", null, null, null, null, null, null,
                        record.getLevel().getName() + ": " + trim(msg, 400));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        plugin.getLogger().addHandler(logHandler);
        flushTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::flush,
                FLUSH_INTERVAL_TICKS, FLUSH_INTERVAL_TICKS);
    }

    public void stop() {
        started = false;
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        if (logHandler != null) {
            plugin.getLogger().removeHandler(logHandler);
            logHandler = null;
        }
        flush();
        lastDenyMs.clear();
        lastKeyBlockMs.clear();
    }

    private void cleanupOldLogs() {
        LocalDate cutoff = LocalDate.now(ZoneOffset.UTC).minusDays(RETENTION_DAYS);
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(logDir, "player-actions-*.jsonl")) {
            for (Path file : stream) {
                String name = file.getFileName().toString();
                String datePart = name.substring("player-actions-".length(), name.length() - ".jsonl".length());
                try {
                    if (LocalDate.parse(datePart).isBefore(cutoff)) {
                        Files.deleteIfExists(file);
                    }
                } catch (RuntimeException ignored) {
                    // ignore unexpected filenames
                }
            }
        } catch (IOException ignored) {
            // non-fatal cleanup
        }
    }

    private void flush() {
        if (queue.isEmpty()) {
            return;
        }
        List<String> batch = new ArrayList<>(128);
        String line;
        while ((line = queue.poll()) != null) {
            batch.add(line);
        }
        if (batch.isEmpty()) {
            return;
        }
        Path target = logDir.resolve("player-actions-" + LocalDate.now(ZoneOffset.UTC) + ".jsonl");
        try {
            Files.createDirectories(logDir);
            try (BufferedWriter out = Files.newBufferedWriter(target, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                for (String entry : batch) {
                    out.write(entry);
                    out.newLine();
                }
            }
        } catch (IOException ignored) {
            // never spam logger from inside its own handler
        }
    }

    private void enqueue(String event, String player, String world, Integer x, Integer y, Integer z,
                         String town, String detail) {
        if (!started) {
            return;
        }
        queue.add(formatLine(Instant.now(), event, player, world, x, y, z, town, detail));
    }

    private void enqueueAt(String event, Player player, Location loc, String detail) {
        String world = loc != null && loc.getWorld() != null ? loc.getWorld().getName() : null;
        Integer x = loc != null ? loc.getBlockX() : null;
        Integer y = loc != null ? loc.getBlockY() : null;
        Integer z = loc != null ? loc.getBlockZ() : null;
        String town = null;
        if (loc != null && plugin.getCivsHook() != null && plugin.getCivsHook().isEnabled()) {
            try {
                town = plugin.getCivsHook().townNameAt(loc);
            } catch (Throwable ignored) {
                town = null;
            }
        }
        enqueue(event, player == null ? null : player.getName(), world, x, y, z, town, detail);
    }

    // ---- events -------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        enqueueAt("JOIN", p, p.getLocation(), null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        enqueueAt("QUIT", p, p.getLocation(), null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        String cause = p.getLastDamageCause() == null ? "unknown" : p.getLastDamageCause().getCause().name();
        enqueueAt("DEATH", p, p.getLocation(), cause);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player p = event.getPlayer();
        enqueueAt("WORLD_CHANGE", p, p.getLocation(), event.getFrom().getName() + "->" + p.getWorld().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        boolean crossWorld = from.getWorld() != null && to.getWorld() != null && !from.getWorld().equals(to.getWorld());
        if (crossWorld || from.distanceSquared(to) >= MIN_TELEPORT_DIST_SQ) {
            String detail = event.getCause().name() + (crossWorld ? " cross_world" : "");
            enqueueAt("TELEPORT", event.getPlayer(), to, detail);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String sanitized = sanitizeCommand(event.getMessage());
        enqueueAt("COMMAND", event.getPlayer(), event.getPlayer().getLocation(),
                (event.isCancelled() ? "[CANCELLED] " : "") + sanitized);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMenuOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder == null) {
            return;
        }
        String name = holder.getClass().getName();
        if (holder instanceof PlayerHubHolder
                || name.endsWith(".ObraMenu$Holder")
                || name.endsWith(".CivsDesignMenu$Holder")
                || name.endsWith(".CivsDesignMenu")) {
            enqueueAt("MENU_OPEN", player, player.getLocation(), holder.getClass().getSimpleName());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBlockBreak(BlockBreakEvent event) {
        handleBlockEvent("BREAK", event.getPlayer(), event.getBlock(), event.isCancelled());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBlockPlace(BlockPlaceEvent event) {
        handleBlockEvent("PLACE", event.getPlayer(), event.getBlock(), event.isCancelled());
    }

    private void handleBlockEvent(String action, Player player, Block block, boolean cancelled) {
        long now = System.currentTimeMillis();
        UUID id = player.getUniqueId();
        if (cancelled) {
            Long prev = lastDenyMs.get(id);
            if (prev != null && now - prev < DENY_THROTTLE_MS) {
                return;
            }
            lastDenyMs.put(id, now);
            enqueueAt("BLOCK_DENIED", player, block.getLocation(), action + " " + block.getType().name());
            return;
        }
        boolean isKey = KEY_CONTAINERS.contains(block.getType());
        if (!isKey && plugin.getCivsHook() != null && plugin.getCivsHook().isEnabled()) {
            try {
                isKey = plugin.getCivsHook().isInRegion(block.getLocation());
            } catch (Throwable ignored) {
                isKey = false;
            }
        }
        if (isKey) {
            Long prev = lastKeyBlockMs.get(id);
            if (prev != null && now - prev < KEY_BLOCK_THROTTLE_MS) {
                return;
            }
            lastKeyBlockMs.put(id, now);
            enqueueAt("BLOCK_KEY", player, block.getLocation(), action + " " + block.getType().name());
        }
    }

    // ---- pure testable helpers ----------------------------------------------

    static String sanitizeCommand(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String body = trimmed.startsWith("/") ? trimmed.substring(1) : trimmed;
        int space = body.indexOf(' ');
        String label = (space < 0 ? body : body.substring(0, space)).toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        String baseLabel = colon >= 0 ? label.substring(colon + 1) : label;
        if (SENSITIVE_COMMANDS.contains(baseLabel)) {
            return "/" + label + (space >= 0 ? " [REDACTED]" : "");
        }
        return trim(trimmed, 180);
    }

    static String formatLine(Instant ts, String event, String player, String world,
                             Integer x, Integer y, Integer z, String town, String detail) {
        StringBuilder sb = new StringBuilder(160);
        sb.append("{\"ts\":\"").append(escape(ts == null ? Instant.EPOCH.toString() : ts.toString())).append('"');
        sb.append(",\"event\":\"").append(escape(event)).append('"');
        if (player != null) {
            sb.append(",\"player\":\"").append(escape(player)).append('"');
        }
        if (world != null) {
            sb.append(",\"world\":\"").append(escape(world)).append('"');
        }
        if (x != null && y != null && z != null) {
            sb.append(",\"x\":").append(x).append(",\"y\":").append(y).append(",\"z\":").append(z);
        }
        if (town != null && !town.isBlank()) {
            sb.append(",\"town\":\"").append(escape(town)).append('"');
        }
        if (detail != null && !detail.isEmpty()) {
            sb.append(",\"detail\":\"").append(escape(detail)).append('"');
        }
        sb.append('}');
        return sb.toString();
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private static String trim(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
