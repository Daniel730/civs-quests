package dev.daniel730.rpgserver.food;

import dev.daniel730.rpgserver.world.Season;
import org.bukkit.configuration.ConfigurationSection;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** A cooked dish from food.yml. {@code season} is null when it can be cooked all year. */
public record Dish(String id, String name, String model, double hearts, int seconds, Season season, boolean inn,
                   Map<String, Integer> ingredients, Map<String, Double> bonus, int regenSeconds, Set<String> immune) {

    static Dish parse(String id, ConfigurationSection c) {
        Map<String, Integer> ingredients = new LinkedHashMap<>();
        ConfigurationSection in = c.getConfigurationSection("ingredients");
        if (in != null) {
            in.getKeys(false).forEach(k -> ingredients.put(k, Math.max(1, in.getInt(k))));
        }
        Map<String, Double> bonus = new LinkedHashMap<>();
        ConfigurationSection b = c.getConfigurationSection("bonus");
        if (b != null) {
            b.getKeys(false).forEach(k -> bonus.put(k.toLowerCase(Locale.ROOT), b.getDouble(k)));
        }
        String season = c.getString("season");
        Season parsed = Season.parse(season);
        if (season != null && parsed == null) {
            throw new IllegalArgumentException("estação desconhecida: " + season);
        }
        if (ingredients.isEmpty()) {
            throw new IllegalArgumentException("sem ingredientes");
        }
        return new Dish(id, c.getString("name", id), c.getString("model", "bread"), c.getDouble("hearts", 2),
                Math.max(1, (int) (c.getDouble("minutes", 30) * 60)), parsed, c.getBoolean("inn"),
                ingredients, bonus, c.getInt("regen-seconds"), new HashSet<>(c.getStringList("immune")));
    }

    /** Player-facing lines for the bonus, empty when the dish only gives hearts. */
    String bonusText() {
        StringBuilder out = new StringBuilder();
        bonus.forEach((stat, value) -> append(out, switch (stat) {
            case "attack_damage" -> "+" + number(value) + " de dano";
            case "armor" -> "+" + number(value) + " de armadura";
            case "movement_speed" -> "+" + number(value * 100) + "% de velocidade";
            case "block_break_speed" -> "+" + number(value * 100) + "% ao quebrar blocos";
            default -> stat + " +" + number(value);
        }));
        if (regenSeconds > 0) {
            append(out, "recupera ½❤ a cada " + regenSeconds + " s");
        }
        immune.forEach(i -> append(out, "imune a " + i));
        return out.toString();
    }

    private static void append(StringBuilder out, String text) {
        out.append(out.isEmpty() ? "" : ", ").append(text);
    }

    static String number(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }
}
