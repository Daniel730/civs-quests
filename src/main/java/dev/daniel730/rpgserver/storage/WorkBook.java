package dev.daniel730.rpgserver.storage;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The rules of trabalho.yml, and how far the residents of each town have come (trabalho-estado.yml). */
final class WorkBook {

    record Level(int trips, int workers, String name, String gives) { }

    /** What was carried and by whom. {@code from} and {@code to} are kinds of building; null is the warehouse. */
    record Entry(String who, WorkShift.Kind kind, String from, String to, Material item, int amount, double coins,
                 boolean crafted) { }

    static final class Town {
        boolean on;
        int trips;
        /** Real day the numbers below are about. */
        long day;
        double coins;
        double sales;
        int harvested;
        int supplied;
        /** Accumulated town dividend waiting to be claimed; never reset by {@link #today(long)}. */
        double pendingDividend;
        /** Newest first; not kept across restarts. */
        final Deque<Entry> last = new ArrayDeque<>();
        /** When the last shift was; not kept either. */
        long worked;
        /** The last shift found nothing to carry. */
        boolean idle;

        void today(long now) {
            if (day != now) {
                day = now;
                coins = 0;
                sales = 0;
                harvested = 0;
                supplied = 0;
            }
        }
    }

    private static final int LAST = 6;

    final int minutes;
    final int awayEvery;
    final int keep;
    final int reserve;
    final int minLoad;
    final int maxLoad;
    final double coinsPerWorker;
    final double dividendShare;
    final List<Level> levels = new ArrayList<>();
    final Map<Material, Double> prices = new EnumMap<>(Material.class);

    WorkBook(YamlConfiguration rules) {
        minutes = Math.max(1, rules.getInt("minutes", 5));
        awayEvery = Math.max(1, rules.getInt("away-every", 3));
        keep = rules.getInt("keep", 640);
        reserve = rules.getInt("reserve", 128);
        minLoad = rules.getInt("min-load", 32);
        maxLoad = Math.max(1, rules.getInt("max-load", 256));
        coinsPerWorker = rules.getDouble("coins-per-worker", 40);
        double rawShare = rules.getDouble("dividend-share", 0.30);
        dividendShare = Double.isFinite(rawShare) ? Math.max(0.0, Math.min(0.50, rawShare)) : 0.30;
        for (Map<?, ?> m : rules.getMapList("levels")) {
            levels.add(new Level(((Number) m.get("trips")).intValue(), ((Number) m.get("workers")).intValue(),
                    String.valueOf(m.get("name")), String.valueOf(m.get("gives"))));
        }
        if (levels.isEmpty()) {
            levels.add(new Level(0, 1, "Ajudantes", ""));
        }
        ConfigurationSection each = Objects.requireNonNullElseGet(rules.getConfigurationSection("prices"),
                YamlConfiguration::new);
        for (String key : each.getKeys(false)) {
            Material type = Material.getMaterial(key);
            if (type != null) {
                prices.put(type, each.getDouble(key) / 64);
            }
        }
    }

    /** From 1. */
    int level(int trips) {
        int level = 1;
        for (int i = 0; i < levels.size(); i++) {
            if (trips >= levels.get(i).trips()) {
                level = i + 1;
            }
        }
        return level;
    }

    int workers(int trips, int residents) {
        return Math.min(residents, levels.get(level(trips) - 1).workers());
    }

    WorkShift.Rules shift(Town town, int workers, int shifts) {
        return shift(town, workers, shifts, 1.0, 1.0);
    }

    WorkShift.Rules shift(Town town, int workers, int shifts, double incomeMult, double saleMult) {
        double cap = VillageWorkMath.dailyCap(workers, coinsPerWorker, incomeMult);
        Map<Material, Double> effectivePrices = saleMult == 1.0 ? prices : scalePrices(prices, saleMult);
        return new WorkShift.Rules(level(town.trips), workers * shifts,
                Math.max(0, cap - town.coins), keep, reserve, minLoad, maxLoad, effectivePrices);
    }

    private static Map<Material, Double> scalePrices(Map<Material, Double> base, double saleMult) {
        double mult = Double.isFinite(saleMult) ? Math.max(0.0, saleMult) : 1.0;
        Map<Material, Double> out = new EnumMap<>(Material.class);
        base.forEach((material, price) -> out.put(material, price * mult));
        return out;
    }

    /** Writes down a shift that really happened. */
    static void note(Town town, WorkShift<?> shift, List<Entry> entries) {
        town.coins += shift.used();
        town.trips += shift.loads();
        for (Entry e : entries) {
            switch (e.kind()) {
                case HARVEST -> town.harvested += e.amount();
                case SUPPLY -> town.supplied += e.amount();
                case SALE -> town.sales += e.coins();
            }
            town.last.addFirst(e);
        }
        while (town.last.size() > LAST) {
            town.last.removeLast();
        }
    }

    static Map<String, Town> read(YamlConfiguration yaml) {
        Map<String, Town> out = new LinkedHashMap<>();
        ConfigurationSection all = yaml.getConfigurationSection("vilas");
        for (String name : all == null ? List.<String>of() : all.getKeys(false)) {
            ConfigurationSection s = Objects.requireNonNull(all.getConfigurationSection(name));
            Town town = new Town();
            town.on = s.getBoolean("ligado");
            town.trips = s.getInt("viagens");
            town.day = s.getLong("dia");
            town.coins = s.getDouble("moedas");
            town.sales = s.getDouble("vendas");
            town.harvested = s.getInt("colhido");
            town.supplied = s.getInt("levado");
            double dividend = s.getDouble("dividendo", 0.0);
            town.pendingDividend = Double.isFinite(dividend) ? Math.max(0.0, dividend) : 0.0;
            out.put(name, town);
        }
        return out;
    }

    static YamlConfiguration write(Map<String, Town> towns) {
        YamlConfiguration yaml = new YamlConfiguration();
        towns.forEach((name, town) -> {
            ConfigurationSection s = yaml.createSection("vilas." + name);
            s.set("ligado", town.on);
            s.set("viagens", town.trips);
            s.set("dia", town.day);
            s.set("moedas", town.coins);
            s.set("vendas", town.sales);
            s.set("colhido", town.harvested);
            s.set("levado", town.supplied);
            s.set("dividendo", town.pendingDividend);
        });
        return yaml;
    }
}
