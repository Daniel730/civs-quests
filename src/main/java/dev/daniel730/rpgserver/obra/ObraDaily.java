package dev.daniel730.rpgserver.obra;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** What each player already did today, kept on the player, and what the towns ask for today. */
final class ObraDaily {

    private final NamespacedKey key;

    ObraDaily(Plugin plugin) {
        this.key = new NamespacedKey(plugin, "obra_dia");
    }

    static String today() {
        return LocalDate.now().toString();
    }

    /** Same picks for everybody until midnight. */
    static <T> List<T> picks(List<T> pool, int count, String seed) {
        List<T> out = new ArrayList<>(pool);
        Collections.shuffle(out, new Random((today() + seed).hashCode() * 0x9E3779B97F4A7C15L));
        return out.subList(0, Math.min(count, out.size()));
    }

    /** Today's record; empty again after midnight. */
    Map<String, Integer> read(Player player) {
        List<String> raw = player.getPersistentDataContainer()
                .getOrDefault(key, PersistentDataType.LIST.strings(), List.of());
        Map<String, Integer> out = new LinkedHashMap<>();
        if (!raw.isEmpty() && raw.get(0).equals(today())) {
            for (String line : raw.subList(1, raw.size())) {
                int cut = line.lastIndexOf('=');
                out.put(line.substring(0, cut), Integer.parseInt(line.substring(cut + 1)));
            }
        }
        return out;
    }

    int count(Player player, String what) {
        return read(player).getOrDefault(what, 0);
    }

    boolean did(Player player, String what) {
        return count(player, what) > 0;
    }

    void put(Player player, String what, int amount) {
        Map<String, Integer> all = read(player);
        all.put(what, amount);
        List<String> raw = new ArrayList<>(List.of(today()));
        all.forEach((k, v) -> raw.add(k + "=" + v));
        player.getPersistentDataContainer().set(key, PersistentDataType.LIST.strings(), raw);
    }

    void add(Player player, String what, int amount) {
        put(player, what, count(player, what) + amount);
    }
}
