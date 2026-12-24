package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/** Who fights, who runs and what each one says about it, from life.yml inside the plugin. */
final class LifeLines {

    private final YamlConfiguration file = new YamlConfiguration();

    LifeLines() {
        file.options().pathSeparator('/'); // there is a "Mr. Satan"
        try (InputStreamReader in = new InputStreamReader(Objects.requireNonNull(
                LifeLines.class.getResourceAsStream("/life.yml")), StandardCharsets.UTF_8)) {
            file.load(in);
        } catch (Exception e) {
            throw new IllegalStateException("life.yml", e);
        }
    }

    LifePlan.Temper temper(String role, String name) {
        return LifePlan.temper(role, file.getString("gente/" + name + "/jeito"));
    }

    /** Damage of one blow, or {@code usual} when this person hits like everybody else. */
    double blow(String name, double usual) {
        return file.getDouble("gente/" + name + "/golpe", usual);
    }

    /** One line for this moment, their own when they have one. Empty when there is nothing to say. */
    String line(String name, String moment) {
        List<String> lines = file.getStringList("gente/" + name + "/" + moment);
        if (lines.isEmpty()) {
            lines = file.getStringList("todos/" + moment);
        }
        return lines.isEmpty() ? "" : lines.get(ThreadLocalRandom.current().nextInt(lines.size()));
    }

    /** What two people say to each other, one line each in turn. */
    List<String> talk(boolean christmas) {
        List<List<String>> talks = talks(christmas ? "conversas-natal" : "conversas");
        return talks.isEmpty() ? List.of() : talks.get(ThreadLocalRandom.current().nextInt(talks.size()));
    }

    List<List<String>> talks(String list) {
        List<List<String>> out = new ArrayList<>();
        for (Object talk : file.getList(list, List.of())) {
            if (talk instanceof List<?> lines) {
                out.add(lines.stream().map(String::valueOf).toList());
            }
        }
        return out;
    }

    /** Everybody with something of their own. */
    ConfigurationSection people() {
        return file.getConfigurationSection("gente");
    }
}
