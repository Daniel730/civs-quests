package dev.daniel730.rpgserver.obra;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** What the towns' people like, say and ask for, from amizade.yml. */
final class FriendTales {

    enum Taste { ADORA, GOSTA, TANTO_FAZ, DETESTA }

    enum Kind { PERDIDO, COVIL, RESGATE, PASSEIO, CARTA }

    /** One adventure. {@code hearts} and {@code extra} are only for somebody's own stories. */
    record Tale(Kind kind, String title, String text, String end, String biome, String thing, Material item,
                String chief, String who, String skin, int hearts, List<String> extra) {
    }

    /** Hearts from which each list of common lines, and each of somebody's own lines, may be said. */
    private static final int HEARTS_PER_LINE = 3;

    private final YamlConfiguration file = new YamlConfiguration();
    private final List<Tale> common;

    /** {@code own} is the server's copy, used instead of the one in the jar when it is there. */
    FriendTales(File own) throws IOException, InvalidConfigurationException {
        file.options().pathSeparator('/'); // there is a "Mr. Satan"
        if (own != null && own.isFile()) {
            file.loadFromString(Files.readString(own.toPath()));
        } else {
            try (InputStreamReader in = new InputStreamReader(Objects.requireNonNull(
                    FriendTales.class.getResourceAsStream("/amizade.yml")), StandardCharsets.UTF_8)) {
                file.load(in);
            }
        }
        common = tales("aventuras");
    }

    boolean enabled() {
        return file.getBoolean("enabled", true);
    }

    int number(String path) {
        return file.getInt(path);
    }

    List<String> strings(String path) {
        return file.getStringList(path);
    }

    /** What they say to a best friend, with something of their own. */
    String best() {
        return file.getString("todos/melhor", "");
    }

    Set<String> people() {
        ConfigurationSection people = file.getConfigurationSection("gente");
        return people == null ? Set.of() : people.getKeys(false);
    }

    // ---- tastes and lines ---------------------------------------------------

    List<String> loves(String name) {
        return strings("gente/" + name + "/adora");
    }

    Taste taste(String name, Material gift) {
        if (matches(loves(name), gift)) {
            return Taste.ADORA;
        }
        if (matches(strings("gente/" + name + "/detesta"), gift)) {
            return Taste.DETESTA;
        }
        return matches(strings("todos/gosta"), gift) ? Taste.GOSTA
                : matches(strings("todos/detesta"), gift) ? Taste.DETESTA : Taste.TANTO_FAZ;
    }

    private static boolean matches(List<String> keys, Material gift) {
        return keys.contains(gift.name())
                || keys.stream().anyMatch(key -> ObraItems.group(key) && ObraItems.matches(key, gift));
    }

    static String key(Taste taste) {
        return taste.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** Everything this person may say to somebody with so many hearts; their own lines come twice. */
    List<String> talk(String name, int hearts) {
        List<String> out = new ArrayList<>();
        List<String> own = strings("gente/" + name + "/falas");
        for (int i = 0; i < own.size() && i * HEARTS_PER_LINE <= hearts; i++) {
            out.add(own.get(i));
            out.add(own.get(i));
        }
        List<?> all = file.getList("todos/falas", List.of());
        int at = Math.min(hearts / HEARTS_PER_LINE, all.size() - 1);
        if (at >= 0 && all.get(at) instanceof List<?> lines) {
            lines.forEach(l -> out.add(String.valueOf(l)));
        }
        return out;
    }

    /** What goes in the place of {this} in a line; materials keep the game's own name in the player's language. */
    static Component fill(String line, Map<String, Component> words) {
        Component out = Component.empty();
        int from = 0;
        for (int open = line.indexOf('{'); open >= 0; open = line.indexOf('{', from)) {
            int close = line.indexOf('}', open);
            Component word = close < 0 ? null : words.get(line.substring(open + 1, close));
            if (word == null) {
                break;
            }
            out = out.append(Component.text(line.substring(from, open))).append(word);
            from = close + 1;
        }
        return out.append(Component.text(line.substring(from)));
    }

    // ---- adventures ---------------------------------------------------------

    List<Tale> common() {
        return common;
    }

    List<Tale> stories(String name) {
        return tales("historias/" + name);
    }

    /** The one with this title: a story of this person, or a common one. Null when it is gone from the file. */
    Tale tale(String name, String title) {
        return stories(name).stream().filter(t -> t.title().equals(title)).findFirst().orElseGet(() ->
                common.stream().filter(t -> t.title().equals(title)).findFirst().orElse(null));
    }

    private List<Tale> tales(String path) {
        List<Tale> out = new ArrayList<>();
        for (Map<?, ?> raw : file.getMapList(path)) {
            Material item = Material.matchMaterial(word(raw, "item"));
            out.add(new Tale(Kind.valueOf(word(raw, "tipo").toUpperCase(Locale.ROOT)), word(raw, "titulo"),
                    word(raw, "texto"), word(raw, "fim"), word(raw, "bioma"), word(raw, "coisa"),
                    item == null ? Material.BUNDLE : item, word(raw, "chefe"), word(raw, "quem"), word(raw, "skin"),
                    raw.get("coracoes") instanceof Number n ? n.intValue() : 0,
                    raw.get("da") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of()));
        }
        return List.copyOf(out);
    }

    private static String word(Map<?, ?> raw, String key) {
        Object value = raw.get(key);
        return value == null ? "" : value.toString();
    }

    /** Names of the biomes of a kind of place; empty when any will do. */
    Set<String> biomes(String kind) {
        return new HashSet<>(strings("biomas/" + kind + "/lista"));
    }

    String place(String kind) {
        return kind.isEmpty() ? "um lugar longe daqui" : file.getString("biomas/" + kind + "/nome", kind);
    }

    /** Coins for an adventure this far away. */
    int coins(double distance) {
        return (int) Math.min(number("aventura/moedas-maximo"),
                number("aventura/moedas") + distance / 100 * number("aventura/moedas-por-100"));
    }
}
