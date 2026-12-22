package dev.daniel730.rpgserver.music;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class MusicConfig {

    private final boolean enabled;
    private final String packUrl;
    private final byte[] packSha1;
    private final String packPrompt;
    private final boolean sendOnJoin;
    private final Map<String, MusicZone> zones;

    public MusicConfig(boolean enabled, String packUrl, byte[] packSha1, String packPrompt,
                       boolean sendOnJoin, Map<String, MusicZone> zones) {
        this.enabled = enabled;
        this.packUrl = packUrl == null ? "" : packUrl.trim();
        this.packSha1 = packSha1;
        this.packPrompt = packPrompt == null || packPrompt.isBlank()
                ? "Músicas da Taverna (taverna e rock). É opcional."
                : packPrompt;
        this.sendOnJoin = sendOnJoin;
        this.zones = zones == null ? Map.of() : Map.copyOf(zones);
    }

    public static MusicConfig from(FileConfiguration root) {
        ConfigurationSection section = root == null ? null : root.getConfigurationSection("music");
        if (section == null) {
            return new MusicConfig(false, "", null, "", false, Map.of());
        }
        boolean enabled = section.getBoolean("enabled", true);
        ConfigurationSection pack = section.getConfigurationSection("resource-pack");
        String url = pack != null ? pack.getString("url", "") : "";
        byte[] sha1 = pack != null ? parseSha1(pack.getString("sha1", "")) : null;
        String prompt = pack != null ? pack.getString("prompt", "") : "";
        boolean sendOnJoin = pack != null && pack.getBoolean("send-on-join", true);

        Map<String, MusicZone> zones = new LinkedHashMap<>();
        ConfigurationSection zonesSec = section.getConfigurationSection("zones");
        if (zonesSec != null) {
            for (String id : zonesSec.getKeys(false)) {
                ConfigurationSection z = zonesSec.getConfigurationSection(id);
                if (z == null) {
                    continue;
                }
                List<MusicTrack> tracks = new ArrayList<>();
                for (Map<?, ?> raw : z.getMapList("tracks")) {
                    Object soundObj = raw.get("sound");
                    if (soundObj == null || soundObj.toString().isBlank()) {
                        continue;
                    }
                    String sound = soundObj.toString().trim();
                    String title = raw.get("title") != null ? raw.get("title").toString() : sound;
                    String genre = raw.get("genre") != null ? raw.get("genre").toString() : "taverna";
                    int dur = parsePositiveInt(raw.get("duration-seconds"), 180);
                    tracks.add(new MusicTrack(sound, title, genre, dur));
                }
                MusicZone zone = new MusicZone(
                        id,
                        z.getString("world", "world"),
                        z.getDouble("x", 0.0),
                        z.getDouble("y", 64.0),
                        z.getDouble("z", 0.0),
                        z.getDouble("radius", 42.0),
                        (float) z.getDouble("volume", 1.0),
                        z.getInt("gap-seconds", 3),
                        tracks);
                zones.put(id.toLowerCase(Locale.ROOT), zone);
            }
        }
        return new MusicConfig(enabled, url, sha1, prompt, sendOnJoin, zones);
    }

    public static byte[] parseSha1(String hex) {
        if (hex == null) {
            return null;
        }
        String clean = hex.trim().toLowerCase(Locale.ROOT);
        if (clean.length() != 40) {
            return null;
        }
        byte[] out = new byte[20];
        for (int i = 0; i < 20; i++) {
            int hi = Character.digit(clean.charAt(i * 2), 16);
            int lo = Character.digit(clean.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static int parsePositiveInt(Object raw, int fallback) {
        if (raw instanceof Number n) {
            return Math.max(1, n.intValue());
        }
        if (raw != null) {
            try {
                return Math.max(1, Integer.parseInt(raw.toString().trim()));
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public boolean isEnabled() { return enabled; }
    public String getPackUrl() { return packUrl; }
    public byte[] getPackSha1() { return packSha1; }
    public String getPackPrompt() { return packPrompt; }
    public boolean isSendOnJoin() { return sendOnJoin; }
    public Map<String, MusicZone> getZones() { return zones; }

    public boolean hasValidPack() {
        return !packUrl.isEmpty() && packSha1 != null && packSha1.length == 20;
    }

    public Optional<MusicZone> findZoneAt(String worldName, double x, double y, double z) {
        MusicZone best = null;
        double bestDist = Double.MAX_VALUE;
        for (MusicZone zone : zones.values()) {
            if (!zone.tracks().isEmpty() && zone.contains(worldName, x, y, z)) {
                double d = zone.distanceSquared(x, y, z);
                if (d < bestDist) {
                    bestDist = d;
                    best = zone;
                }
            }
        }
        return Optional.ofNullable(best);
    }
}
