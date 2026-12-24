package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.LifePlan.Act;
import dev.daniel730.rpgserver.obra.LifePlan.Temper;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LifePlanTest {

    private static final Set<String> MOMENTS = Set.of("oi", "ferido", "foge", "luta", "vence", "chuva", "apanha",
            "volta", "come", "dorme", "susto", "festa", "natal");

    @Test
    public void theDayHasWorkLunchABreakAndSleep() {
        assertEquals(Act.WORK, LifePlan.act(1000, false, Temper.FLEE, 0));
        assertEquals(Act.STROLL, LifePlan.act(3000, false, Temper.FLEE, 0));
        assertEquals(Act.LUNCH, LifePlan.act(6000, false, Temper.FLEE, 0));
        assertEquals(Act.STROLL, LifePlan.act(11_000, false, Temper.FIGHT, 0));
        assertEquals(Act.SLEEP, LifePlan.act(18_000, false, Temper.FIGHT, 0));
        assertEquals(Act.WORK, LifePlan.act(24_000 * 5 + 1000, false, Temper.FLEE, 0));
    }

    @Test
    public void rainKeepsPeopleInsideAndGuardsNeverSleep() {
        assertEquals(Act.WORK, LifePlan.act(6000, true, Temper.FLEE, 0));
        assertEquals(Act.WORK, LifePlan.act(18_000, false, Temper.GUARD, 0));
    }

    @Test
    public void hoursDifferFromPersonToPersonEvenWithNegativeSeeds() {
        assertEquals(Act.SLEEP, LifePlan.act(12_700, false, Temper.FLEE, 0));
        assertEquals(Act.STROLL, LifePlan.act(12_700, false, Temper.FLEE, 800));
        assertEquals(Act.STROLL, LifePlan.act(12_700, false, Temper.FLEE, -100));
    }

    @Test
    public void nobodyRunsTowardsTheMonster() {
        assertTrue(LifePlan.refuge(3, 10, 6) < 0);
        assertTrue(LifePlan.refuge(20, 10, 6) > LifePlan.refuge(20, 25, 6));
    }

    @Test
    public void whoFightsAndWhoRuns() {
        LifeLines lines = new LifeLines();
        assertEquals(Temper.FIGHT, lines.temper("morador", "Zoro"));
        assertEquals(Temper.FLEE, lines.temper("arena", "Mr. Satan"));
        assertEquals(Temper.GUARD, lines.temper(ObraWalls.GUARD, "Guarda do portão"));
        assertEquals(Temper.FIGHT, lines.temper("treinador", "Alguém novo"));
        assertEquals(Temper.FLEE, lines.temper("vendedor", "Alguém novo"));
        assertEquals(100, lines.blow("Saitama", 5), 0.001);
        assertEquals(5, lines.blow("Alguém novo", 5), 0.001);
        assertFalse(lines.line("Alguém novo", "foge").isEmpty());
    }

    @Test
    public void everyNameInTheFileExistsAndEveryMomentIsKnown() {
        YamlConfiguration obras = YamlConfiguration.loadConfiguration(new File("src/main/resources/obras.yml"));
        Set<String> names = new HashSet<>(Set.of("Mestre de Obras"));
        ConfigurationSection works = obras.getConfigurationSection("obras");
        for (String key : works.getKeys(true)) {
            if (key.contains(".npcs.") && key.endsWith(".name")) {
                names.add(works.getString(key));
            }
        }
        for (String key : obras.getConfigurationSection("small").getKeys(false)) {
            for (Map<?, ?> one : obras.getMapList("small." + key + ".people")) {
                names.add(String.valueOf(one.get("name")));
            }
        }
        LifeLines lines = new LifeLines();
        ConfigurationSection people = lines.people();
        for (String name : people.getKeys(false)) {
            assertTrue(name, names.contains(name));
            ConfigurationSection own = people.getConfigurationSection(name);
            assertTrue(name, List.of("luta", "foge").contains(own.getString("jeito")));
            own.getKeys(false).stream().filter(k -> !k.equals("jeito") && !k.equals("golpe")).forEach(k -> {
                assertTrue(name + " " + k, MOMENTS.contains(k));
                assertFalse(name + " " + k, own.getStringList(k).isEmpty());
            });
        }
        MOMENTS.forEach(m -> assertFalse(m, lines.line("ninguém", m).isEmpty()));
        assertTrue(lines.talks("conversas").size() >= 8);
        assertTrue(lines.talks("conversas").stream().allMatch(t -> t.size() >= 2));
    }
}
