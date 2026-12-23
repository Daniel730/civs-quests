package dev.daniel730.rpgserver.world;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** A village the world's seed made, with the life this plugin gives it. Kept in world-life-state.yml. */
final class WildVillage {

    /** How the village behaves: how fast it grows, how often it goes to war and how hard it hits. */
    enum Mood {
        PEACEFUL("pacífica", 0.85, 0, 0),
        TRADER("mercante", 1.0, 1.6, 2),
        WARLIKE("guerreira", 1.2, 0.7, 6);

        final String label;
        final double growth;    // times the days between levels
        final double war;       // times the days between wars; 0 never attacks
        final int strength;

        Mood(String label, double growth, double war, int strength) {
            this.label = label;
            this.growth = growth;
            this.war = war;
            this.strength = strength;
        }
    }

    final String id;
    final String world;
    String name;
    int x;
    int y;
    int z;
    boolean bell;            // x, y, z is the bell already, not only the middle of the ruins
    int reach;               // from the middle to the farthest house
    List<int[]> pieces = List.of();   // ground of the houses and streets: {minX, minZ, maxX, maxZ}
    String style;
    String look;
    String color;
    Mood mood = Mood.TRADER;
    int level = 1;
    int houses;              // raised by the village itself
    boolean seen;            // a player has been there
    long nextGrowth;
    long nextWar;
    UUID owner;
    String town;             // the owner's town when it was conquered
    String overlord;         // id of the village that rules this one
    long tributeSince;
    long quietUntil;         // no challenge before this
    UUID sign;

    WildVillage(String id, String world) {
        this.id = id;
        this.world = world;
    }

    boolean owned() {
        return owner != null;
    }

    /** Villages of the same side do not fight each other. */
    String side() {
        return owner != null ? "player:" + (town != null ? town : owner) : overlord != null ? overlord : id;
    }

    /** Null while its world is not loaded. */
    Location center() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x + 0.5, y, z + 0.5);
    }

    double distance(double toX, double toZ) {
        return Math.hypot(toX - x, toZ - z);
    }

    void save(ConfigurationSection s) {
        s.set("world", world);
        s.set("name", name);
        s.set("at", x + "," + y + "," + z);
        s.set("bell", bell);
        s.set("reach", reach);
        s.set("pieces", pieces.stream().map(p -> p[0] + "," + p[1] + "," + p[2] + "," + p[3]).toList());
        s.set("style", style);
        s.set("look", look);
        s.set("color", color);
        s.set("mood", mood.name());
        s.set("level", level);
        s.set("houses", houses);
        s.set("seen", seen);
        s.set("next-growth", nextGrowth);
        s.set("next-war", nextWar);
        s.set("owner", owner == null ? null : owner.toString());
        s.set("town", town);
        s.set("overlord", overlord);
        s.set("tribute-since", tributeSince);
        s.set("quiet-until", quietUntil);
        s.set("sign", sign == null ? null : sign.toString());
    }

    /** Null when the entry is damaged. */
    static WildVillage load(String id, ConfigurationSection s) {
        try {
            WildVillage v = new WildVillage(id, s.getString("world", "world"));
            int[] at = ints(s.getString("at", ""));
            v.x = at[0];
            v.y = at[1];
            v.z = at[2];
            v.name = s.getString("name", id);
            v.bell = s.getBoolean("bell");
            v.reach = s.getInt("reach", 48);
            v.pieces = new ArrayList<>(s.getStringList("pieces").stream().map(WildVillage::ints).toList());
            v.style = s.getString("style", "MEDIEVAL");
            v.look = s.getString("look", "carvalho");
            v.color = s.getString("color", "red");
            v.mood = Mood.valueOf(s.getString("mood", "TRADER").toUpperCase(Locale.ROOT));
            v.level = s.getInt("level", 1);
            v.houses = s.getInt("houses");
            v.seen = s.getBoolean("seen");
            v.nextGrowth = s.getLong("next-growth");
            v.nextWar = s.getLong("next-war");
            v.owner = uuid(s.getString("owner"));
            v.town = s.getString("town");
            v.overlord = s.getString("overlord");
            v.tributeSince = s.getLong("tribute-since");
            v.quietUntil = s.getLong("quiet-until");
            v.sign = uuid(s.getString("sign"));
            return v;
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    private static UUID uuid(String raw) {
        return raw == null ? null : UUID.fromString(raw);
    }

    private static int[] ints(String raw) {
        return Arrays.stream(raw.split(",")).mapToInt(p -> Integer.parseInt(p.trim())).toArray();
    }
}
