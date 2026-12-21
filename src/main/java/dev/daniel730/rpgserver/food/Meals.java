package dev.daniel730.rpgserver.food;

import java.util.ArrayList;
import java.util.List;

/** The three food slots of one player. Pure logic: no Bukkit, one instance per player. */
public final class Meals {

    public static final int SLOTS = 3;

    public static final class Meal {
        final String id;
        final double hearts;
        final int total;
        int left;

        Meal(String id, double hearts, int total, int left) {
            this.id = id;
            this.hearts = hearts;
            this.total = total;
            this.left = left;
        }

        public String id() {
            return id;
        }

        public double hearts() {
            return hearts;
        }

        public int secondsLeft() {
            return left;
        }

        boolean renewable() {
            return left * 2 < total;
        }
    }

    public enum Result { ADDED, RENEWED, REPLACED, TOO_SOON, FULL }

    private final List<Meal> meals = new ArrayList<>();

    public List<Meal> list() {
        return List.copyOf(meals);
    }

    public Meal get(String id) {
        return meals.stream().filter(m -> m.id.equals(id)).findFirst().orElse(null);
    }

    /** What eating would do, without changing anything. */
    public Result check(String id, double hearts) {
        Meal same = get(id);
        if (same != null) {
            return same.renewable() ? Result.RENEWED : Result.TOO_SOON;
        }
        if (meals.size() < SLOTS) {
            return Result.ADDED;
        }
        return replaceable(hearts) != null ? Result.REPLACED : Result.FULL;
    }

    public Result eat(String id, double hearts, int seconds) {
        Result result = check(id, hearts);
        switch (result) {
            case RENEWED -> meals.remove(get(id));
            case REPLACED -> meals.remove(replaceable(hearts));
            case TOO_SOON, FULL -> {
                return result;
            }
            case ADDED -> { }
        }
        meals.add(new Meal(id, hearts, seconds, seconds));
        return result;
    }

    /** A weaker meal gives way first, then one past half of its time. */
    private Meal replaceable(double hearts) {
        Meal pick = null;
        for (Meal m : meals) {
            if ((m.hearts < hearts || m.renewable()) && (pick == null || m.hearts < pick.hearts
                    || m.hearts == pick.hearts && m.left < pick.left)) {
                pick = m;
            }
        }
        return pick;
    }

    /** One second of play. Returns the meals that ended. */
    public List<Meal> tick() {
        List<Meal> ended = new ArrayList<>();
        for (Meal m : meals) {
            if (--m.left <= 0) {
                ended.add(m);
            }
        }
        meals.removeAll(ended);
        return ended;
    }

    public String serialize() {
        StringBuilder out = new StringBuilder();
        for (Meal m : meals) {
            out.append(m.id).append(',').append(m.hearts).append(',').append(m.total).append(',').append(m.left).append(';');
        }
        return out.toString();
    }

    public static Meals parse(String raw) {
        Meals out = new Meals();
        if (raw == null) {
            return out;
        }
        for (String part : raw.split(";")) {
            String[] f = part.split(",");
            if (f.length == 4 && out.meals.size() < SLOTS) {
                try {
                    out.meals.add(new Meal(f[0], Double.parseDouble(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3])));
                } catch (NumberFormatException ignored) {
                    // a damaged entry only costs that meal
                }
            }
        }
        return out;
    }
}
