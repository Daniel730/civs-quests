package dev.daniel730.rpgserver.music;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Plays zone-scoped positional music (tavern folk & rock) via an optional resource pack.
 * Uses addResourcePack with its own UUID so it coexists with HeartStackService's hearts pack.
 */
public final class TavernMusicService implements Listener {

    static final UUID PACK_ID = UUID.fromString("9c74d2e0-3d84-4a51-b9e1-60e4c85b22a1");
    private static final long TICK_PERIOD = 20L;

    private final RpgServerPlugin plugin;
    private final PlaylistPicker picker = new PlaylistPicker(new Random());
    private final Set<UUID> muted = new HashSet<>();
    private final Set<UUID> packLoaded = new HashSet<>();
    private final Map<UUID, PlaybackState> playing = new HashMap<>();

    private MusicConfig config;
    private BukkitTask task;
    private boolean hushed;

    private record PlaybackState(String zoneId, MusicTrack track, long nextStartMs) { }

    public TavernMusicService(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stop();
        loadMuted();
        config = MusicConfig.from(plugin.getConfig());
        if (!config.isEnabled()) {
            return;
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, TICK_PERIOD, TICK_PERIOD);
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (config.isSendOnJoin() && !isMuted(player.getUniqueId())) {
                sendPack(player);
            }
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Map.Entry<UUID, PlaybackState> entry : new HashMap<>(playing).entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null) {
                player.stopSound(entry.getValue().track().sound(), SoundCategory.RECORDS);
            }
        }
        playing.clear();
    }

    /** Silent while something else plays at the tavern. */
    public void hush(boolean on) {
        hushed = on;
    }

    public MusicConfig getConfig() {
        return config != null ? config : MusicConfig.from(plugin.getConfig());
    }

    public boolean isMuted(UUID uuid) {
        return muted.contains(uuid);
    }

    public boolean setMuted(Player player, boolean mute) {
        UUID uuid = player.getUniqueId();
        boolean changed = mute ? muted.add(uuid) : muted.remove(uuid);
        if (changed) {
            saveMuted();
        }
        if (mute) {
            stopFor(player);
        } else {
            if (getConfig().hasValidPack() && !packLoaded.contains(uuid)) {
                sendPack(player);
            }
            tickPlayer(player, System.currentTimeMillis());
        }
        return mute;
    }

    public boolean toggle(Player player) {
        boolean nowMuted = !isMuted(player.getUniqueId());
        setMuted(player, nowMuted);
        return nowMuted;
    }

    public Optional<MusicTrack> currentTrack(UUID uuid) {
        PlaybackState s = playing.get(uuid);
        return s != null && System.currentTimeMillis() < s.nextStartMs() ? Optional.of(s.track()) : Optional.empty();
    }

    public boolean sendPack(Player player) {
        MusicConfig cfg = getConfig();
        if (!cfg.isEnabled() || !cfg.hasValidPack()) {
            return false;
        }
        player.addResourcePack(PACK_ID, cfg.getPackUrl(), cfg.getPackSha1(), cfg.getPackPrompt(), false);
        return true;
    }

    public boolean moveZoneTo(String zoneId, Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return false;
        }
        String key = (zoneId == null || zoneId.isBlank() ? "taverna" : zoneId.trim().toLowerCase(Locale.ROOT));
        String path = "music.zones." + key;
        if (!plugin.getConfig().isConfigurationSection(path)) {
            return false;
        }
        plugin.getConfig().set(path + ".world", loc.getWorld().getName());
        plugin.getConfig().set(path + ".x", Math.round(loc.getX()));
        plugin.getConfig().set(path + ".y", Math.round(loc.getY()));
        plugin.getConfig().set(path + ".z", Math.round(loc.getZ()));
        plugin.saveConfig();
        start();
        return true;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            tickPlayer(player, now);
        }
    }

    private void tickPlayer(Player player, long now) {
        UUID uuid = player.getUniqueId();
        if (config == null || !config.isEnabled() || hushed || isMuted(uuid)) {
            stopFor(player);
            return;
        }
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        Optional<MusicZone> optZone = config.findZoneAt(world.getName(), loc.getX(), loc.getY(), loc.getZ());
        if (optZone.isEmpty()) {
            stopFor(player);
            return;
        }
        if (config.hasValidPack() && !packLoaded.contains(uuid)) {
            return; // the client would drop the sound, leaving silence for the whole track
        }
        MusicZone zone = optZone.get();
        PlaybackState state = playing.get(uuid);
        if (state != null && state.zoneId().equals(zone.id()) && now < state.nextStartMs()) {
            return;
        }
        if (state != null && !state.zoneId().equals(zone.id())) {
            player.stopSound(state.track().sound(), SoundCategory.RECORDS);
        }
        MusicTrack next = picker.next(zone.tracks(), state != null ? state.track() : null);
        if (next == null) {
            return;
        }
        Location origin = new Location(world, zone.x() + 0.5, zone.y() + 1.0, zone.z() + 0.5);
        player.playSound(origin, next.sound(), SoundCategory.RECORDS, zone.volume(), 1.0f);
        long nextAt = now + (next.durationSeconds() + zone.gapSeconds()) * 1000L;
        playing.put(uuid, new PlaybackState(zone.id(), next, nextAt));
    }

    private void stopFor(Player player) {
        PlaybackState prev = playing.remove(player.getUniqueId());
        if (prev != null) {
            player.stopSound(prev.track().sound(), SoundCategory.RECORDS);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (config != null && config.isEnabled() && config.isSendOnJoin() && !isMuted(player.getUniqueId())) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && !isMuted(player.getUniqueId())) {
                    sendPack(player);
                }
            }, 60L); // offset after HeartStackService's 40-tick prompt
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        playing.remove(uuid);
        packLoaded.remove(uuid);
    }

    @EventHandler
    public void onPackStatus(PlayerResourcePackStatusEvent event) {
        if (event.getStatus() == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) {
            // Loading any pack restarts the client's sound engine and cuts the current track.
            playing.remove(event.getPlayer().getUniqueId());
        }
        if (!PACK_ID.equals(event.getID())) {
            return;
        }
        switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED -> packLoaded.add(event.getPlayer().getUniqueId());
            case ACCEPTED, DOWNLOADED -> { }
            default -> packLoaded.remove(event.getPlayer().getUniqueId());
        }
    }

    private File mutedFile() {
        return new File(plugin.getDataFolder(), "music-muted.yml");
    }

    private void loadMuted() {
        muted.clear();
        File file = mutedFile();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String raw : yaml.getStringList("muted")) {
            try {
                muted.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {
                // Skip corrupted entries
            }
        }
    }

    private void saveMuted() {
        File file = mutedFile();
        file.getParentFile().mkdirs();
        YamlConfiguration yaml = new YamlConfiguration();
        List<String> list = new ArrayList<>();
        for (UUID uuid : muted) {
            list.add(uuid.toString());
        }
        yaml.set("muted", list);
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Falha ao salvar music-muted.yml: " + e.getMessage());
        }
    }
}
