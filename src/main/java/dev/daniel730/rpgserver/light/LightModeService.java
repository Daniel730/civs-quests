package dev.daniel730.rpgserver.light;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.WeatherType;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Personal light mode for weak PCs: the server sends that player less to draw. Nothing changes for
 * the others and no client mod is needed. Stored on the player, so it survives restarts.
 */
public final class LightModeService implements Listener, CommandExecutor, TabCompleter {

    /** Displays are tracked from this far; anything beyond is not sent to the player anyway. */
    private static final double SCAN = 128;
    /** Blocks an entity must come closer than the limit before it shows again, so it does not flicker. */
    private static final int MARGIN = 4;

    private final RpgServerPlugin plugin;
    private final NamespacedKey key;
    private final LightParticleFilter particles = new LightParticleFilter();
    /** Players with the mode applied right now, and what was hidden from each. */
    private final Map<UUID, Set<UUID>> hidden = new HashMap<>();
    private BukkitTask task;

    public LightModeService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "light_mode");
    }

    /** Also used by reload: puts everyone back to normal and applies the new settings. */
    public void start() {
        stop();
        if (!featureEnabled()) {
            return;
        }
        Bukkit.getOnlinePlayers().stream().filter(this::isOn).forEach(this::apply);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshEntities, 20L, 20L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        Bukkit.getOnlinePlayers().forEach(this::restore);
        hidden.clear();
    }

    private boolean featureEnabled() {
        return plugin.getConfig().getBoolean("light-mode.enabled", true);
    }

    private int entityLimit() {
        return Math.max(MARGIN * 2, plugin.getConfig().getInt("light-mode.entity-distance", 32));
    }

    public boolean isOn(Player player) {
        return player.getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    /** Toggles light mode for the player and returns the new state (true = on). */
    public boolean toggle(Player player) {
        if (!featureEnabled()) {
            player.sendMessage("§7O modo leve está desligado neste servidor.");
            return isOn(player);
        }
        if (isOn(player)) {
            player.getPersistentDataContainer().remove(key);
            restore(player);
            player.sendMessage("§eModo leve desligado. §7Você voltou a ver tudo.");
            return false;
        }
        player.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        apply(player);
        player.sendMessage("§aModo leve ligado. §7Você vê menos longe, sem chuva nem neve a cair, com menos "
                + "partículas, e os NPCs e letreiros só aparecem de perto. Use §f/leve off §7para voltar.");
        return true;
    }

    private void apply(Player player) {
        hidden.computeIfAbsent(player.getUniqueId(), id -> new HashSet<>());
        applyView(player);
        try {
            particles.install(player);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("/leve: não consegui filtrar as partículas: " + e);
        }
    }

    private void applyView(Player player) {
        int chunks = Math.clamp(plugin.getConfig().getInt("light-mode.view-distance", 5), 2, 32);
        player.setViewDistance(Math.min(chunks, player.getWorld().getViewDistance()));
        player.setPlayerWeather(WeatherType.CLEAR);
    }

    private void restore(Player player) {
        Set<UUID> gone = hidden.remove(player.getUniqueId());
        if (gone == null) {
            return;
        }
        for (UUID id : gone) {
            // Entities that were unloaded meanwhile are forgotten by the server itself.
            Entity entity = Bukkit.getEntity(id);
            if (entity != null) {
                player.showEntity(plugin, entity);
            }
        }
        player.setViewDistance(-1);
        player.resetPlayerWeather();
        try {
            particles.remove(player);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("/leve: não consegui repor as partículas: " + e);
        }
    }

    private void refreshEntities() {
        int limit = entityLimit();
        for (Map.Entry<UUID, Set<UUID>> entry : hidden.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) {
                continue;
            }
            for (Entity entity : player.getNearbyEntities(SCAN, SCAN, SCAN)) {
                if (!isScenery(entity)) {
                    continue;
                }
                boolean wasHidden = !player.canSee(entity);
                boolean hide = shouldHide(wasHidden, entity.getLocation().distanceSquared(player.getLocation()), limit);
                if (hide && !wasHidden) {
                    player.hideEntity(plugin, entity);
                    entry.getValue().add(entity.getUniqueId());
                } else if (!hide && entry.getValue().remove(entity.getUniqueId())) {
                    player.showEntity(plugin, entity);
                }
            }
        }
    }

    static boolean shouldHide(boolean hidden, double distanceSquared, int limit) {
        int edge = hidden ? limit - MARGIN : limit;
        return distanceSquared > (double) edge * edge;
    }

    /** NPCs, holograms and decoration. Never players, monsters, animals or anything being ridden. */
    private static boolean isScenery(Entity entity) {
        return (entity instanceof Display || entity instanceof ArmorStand || entity instanceof Hanging
                || entity instanceof AbstractVillager || entity instanceof Mannequin)
                && entity.getPassengers().isEmpty() && !entity.isInsideVehicle();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (featureEnabled() && isOn(event.getPlayer())) {
            apply(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        hidden.remove(event.getPlayer().getUniqueId());
    }

    // The server forgets the personal view distance when it recreates the player.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerPostRespawnEvent event) {
        reapplyView(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        reapplyView(event.getPlayer());
    }

    private void reapplyView(Player player) {
        if (hidden.containsKey(player.getUniqueId())) {
            applyView(player);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Só jogadores podem usar /leve.");
            return true;
        }
        if (!featureEnabled()) {
            player.sendMessage("§7O modo leve está desligado neste servidor.");
            return true;
        }
        String choice = args.length == 0 ? (isOn(player) ? "off" : "on") : args[0].toLowerCase(Locale.ROOT);
        switch (choice) {
            case "on" -> {
                player.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
                apply(player);
                player.sendMessage("§aModo leve ligado. §7Você vê menos longe, sem chuva nem neve a cair, com menos "
                        + "partículas, e os NPCs e letreiros só aparecem de perto. Use §f/leve off §7para voltar.");
            }
            case "off" -> {
                player.getPersistentDataContainer().remove(key);
                restore(player);
                player.sendMessage("§eModo leve desligado. §7Você voltou a ver tudo.");
            }
            case "status" -> player.sendMessage(isOn(player)
                    ? "§aSeu modo leve está ligado." : "§eSeu modo leve está desligado.");
            default -> player.sendMessage("§7Uso: /leve [on|off|status]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) {
            return List.of();
        }
        return List.of("on", "off", "status").stream()
                .filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}
