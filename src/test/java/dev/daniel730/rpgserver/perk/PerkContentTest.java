package dev.daniel730.rpgserver.perk;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Each path ships 3–4 concise perks, each with a known type, a description and one existing quest. */
public class PerkContentTest {

    private static final File RESOURCES = new File("src/main/resources");

    @Test
    public void eachPathHasThreeOrFourValidPerks() {
        Set<String> questIds = new HashSet<>();
        for (File file : yamlFiles("quests")) {
            questIds.add(YamlConfiguration.loadConfiguration(file).getString("id"));
        }

        Map<String, Integer> perksPerPath = new HashMap<>();
        for (File file : yamlFiles("perks")) {
            YamlConfiguration perk = YamlConfiguration.loadConfiguration(file);
            String id = perk.getString("id");
            assertNotNull(file.getName() + ": type desconhecido",
                    PerkDefinition.PerkType.fromYaml(perk.getString("type")));
            assertFalse(id + ": sem stat", perk.getString("stat", "").isBlank());
            assertFalse(id + ": sem description", perk.getString("description", "").isBlank());
            assertEquals(id + ": requires deve ter uma quest", 1, perk.getStringList("requires").size());
            assertTrue(id + ": quest inexistente", questIds.contains(perk.getStringList("requires").get(0)));
            perksPerPath.merge(perk.getString("archetype"), 1, Integer::sum);
        }

        assertEquals(Set.of("warrior", "builder", "merchant"), perksPerPath.keySet());
        perksPerPath.forEach((path, count) ->
                assertTrue(path + " tem " + count + " perks", count >= 3 && count <= 4));
    }

    private static File[] yamlFiles(String dir) {
        File[] files = new File(RESOURCES, dir).listFiles((d, name) -> name.endsWith(".yml"));
        assertNotNull(dir, files);
        return files;
    }
}
