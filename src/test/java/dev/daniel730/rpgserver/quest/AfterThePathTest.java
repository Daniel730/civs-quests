package dev.daniel730.rpgserver.quest;

import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.quest.objective.ObjectiveTypeRegistry;
import dev.daniel730.rpgserver.quest.objective.ObjectiveTypes;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Whoever finishes a path always has something to do next. */
public class AfterThePathTest {

    private static final File RESOURCES = new File("src/main/resources");
    private static final Map<String, String> LAST_OF_THE_PATH = Map.of("warrior", "hunt_frost_watchtower",
            "builder", "hunt_quarry_depths", "merchant", "hunt_sunken_caravan");

    private static Map<String, YamlConfiguration> quests() {
        Map<String, YamlConfiguration> out = new HashMap<>();
        File[] files = new File(RESOURCES, "quests").listFiles((d, n) -> n.endsWith(".yml"));
        assertNotNull(files);
        for (File file : files) {
            YamlConfiguration quest = YamlConfiguration.loadConfiguration(file);
            out.put(quest.getString("id"), quest);
        }
        return out;
    }

    @Test
    public void everyPathGoesOnUntilItsLegendAndHasAWeeklyContract() {
        Map<String, YamlConfiguration> quests = quests();
        LAST_OF_THE_PATH.forEach((path, last) -> {
            YamlConfiguration contract = quests.get(path + "_contrato");
            assertEquals(QuestSchedule.WEEKLY, QuestSchedule.fromYaml(contract.getString("schedule")));
            assertEquals(List.of(last), contract.getStringList("requires"));

            int steps = 0;
            String at = path + "_lenda";
            while (!at.equals(last)) {
                YamlConfiguration quest = quests.get(at);
                assertEquals(at, path, quest.getString("archetype"));
                at = quest.getStringList("requires").getFirst();
                steps++;
            }
            assertEquals(path, 4, steps);
        });
    }

    @Test
    public void newObjectivesAskForThingsThatExist() {
        ObjectiveTypeRegistry registry = new ObjectiveTypeRegistry();
        registry.registerDefaults();
        Set<String> zones = YamlConfiguration.loadConfiguration(new File(RESOURCES, "food.yml"))
                .getConfigurationSection("monsters.zones").getKeys(false);
        quests().forEach((id, quest) -> quest.getMapList("objectives").forEach(raw -> {
            Quest.Objective o = registry.parseObjective(raw);
            switch (o.getTypeId()) {
                case ObjectiveTypes.ZONE_KILL -> assertTrue(id, o.getMob() == null || o.getMob().equals("elite")
                        || zones.contains(o.getMob()));
                case ObjectiveTypes.WORLD_EVENT -> assertTrue(id,
                        Set.of("horde", "boss", "meteor", "treasure", "conquest").contains(o.getMob()));
                case ObjectiveTypes.TOWN_TYPE -> assertTrue(id, CivsHook.townRank(o.getRegion()) > 0);
                default -> { }
            }
        }));
    }

    @Test
    public void zoneKillsMatchAnyZoneOneZoneOrElites() {
        assertTrue(QuestManager.zoneMatches(null, "selvagem", false));
        assertTrue(QuestManager.zoneMatches("mortal", "mortal", false));
        assertFalse(QuestManager.zoneMatches("mortal", "selvagem", true));
        assertTrue(QuestManager.zoneMatches("elite", "mortal", true));
        assertFalse(QuestManager.zoneMatches("elite", "mortal", false));
    }

    @Test
    public void townsAreRankedBySize() {
        assertEquals(0, CivsHook.townRank("Hamlet"));
        assertEquals(-1, CivsHook.townRank("settlement"));
        assertEquals(-1, CivsHook.townRank(null));
        assertEquals("town", CivsHook.nextTownRank("village"));
        assertNull(CivsHook.nextTownRank("metropolis"));
        assertNull(CivsHook.nextTownRank("settlement"));
    }
}
