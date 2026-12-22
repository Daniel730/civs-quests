package dev.daniel730.rpgserver.tracker;

import org.bukkit.Color;
import org.bukkit.Location;

import java.util.Arrays;
import java.util.Locale;

/**
 * What {@code /rastrear [mundo] <x> <y|~> <z> [#cor] [nome]} asks for. {@code world} is null for the
 * player's own world and {@code y} is NaN when typed as {@code ~}.
 */
record TrackRequest(String world, double x, double y, double z, Color color, String label) {

    static final Color DEFAULT_COLOR = Color.AQUA;
    static final int MAX_LABEL = 40;

    private static final String ANY_HEIGHT = "~";
    private static final double MAX_COORDINATE = 30_000_000;

    /** Null when the words are not a place. */
    static TrackRequest parse(String[] args) {
        int at = args.length > 0 && number(args[0]) == null ? 1 : 0;
        if (args.length < at + 3) {
            return null;
        }
        Double x = number(args[at]);
        Double y = args[at + 1].equals(ANY_HEIGHT) ? Double.valueOf(Double.NaN) : number(args[at + 1]);
        Double z = number(args[at + 2]);
        if (x == null || y == null || z == null) {
            return null;
        }
        int name = at + 3;
        Color color = DEFAULT_COLOR;
        if (name < args.length && args[name].matches("#[0-9a-fA-F]{6}")) {
            color = Color.fromRGB(Integer.parseInt(args[name].substring(1), 16));
            name++;
        }
        String label = clean(String.join(" ", Arrays.copyOfRange(args, name, args.length)));
        return new TrackRequest(at == 0 ? null : args[0], x, y, z, color,
                label.isEmpty() ? "X " + (long) Math.floor(x) + ", Z " + (long) Math.floor(z) : label);
    }

    /** The command that parses back to this place. */
    static String command(String label, Location target, Color color) {
        return "/rastrear " + target.getWorld().getKey().asString() + " " + target.getBlockX() + " "
                + (Double.isNaN(target.getY()) ? ANY_HEIGHT : String.valueOf(target.getBlockY())) + " "
                + target.getBlockZ() + " " + String.format(Locale.ROOT, "#%06x", color.asRGB()) + " " + clean(label);
    }

    private static String clean(String label) {
        String plain = label.replaceAll("§.?", "").replaceAll("\\p{Cntrl}", "").trim();
        return plain.length() <= MAX_LABEL ? plain : plain.substring(0, MAX_LABEL);
    }

    private static Double number(String raw) {
        try {
            double value = Double.parseDouble(raw);
            return Math.abs(value) <= MAX_COORDINATE ? value : null; // also refuses NaN
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
