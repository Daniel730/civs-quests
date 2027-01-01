package dev.daniel730.rpgserver.festa;

import dev.daniel730.rpgserver.festa.NewYearPlan.Show;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NewYearPlanTest {

    private static final NewYearPlan PLAN = NewYearPlan.of("2027-01-01T00:00", "2027-01-06T03:00", 5,
            List.of("2027-01-01T03:00", "meia-noite"));

    private static LocalDateTime at(String time) {
        return LocalDateTime.parse(time);
    }

    @Test
    public void eachMinuteHasItsShow() {
        assertEquals(Show.SMALL, PLAN.at(at("2027-01-01T01:05:40")));
        assertEquals(Show.NONE, PLAN.at(at("2027-01-01T01:06")));
        assertEquals(Show.HOUR, PLAN.at(at("2027-01-02T20:00:09")));
        assertEquals(Show.MIDNIGHT, PLAN.at(at("2027-01-01T03:00:59")));
        assertEquals(Show.HOUR, PLAN.at(at("2027-01-02T03:00")));
    }

    @Test
    public void nothingOutsideTheDates() {
        assertEquals(Show.NONE, PLAN.at(at("2026-12-31T23:00")));
        assertEquals(Show.HOUR, PLAN.at(at("2027-01-06T02:00")));
        assertEquals(Show.NONE, PLAN.at(at("2027-01-06T03:00")));
        assertFalse(NewYearPlan.of(null, "x", 5, List.of()).active(at("2027-01-02T20:00")));
    }

    @Test
    public void theFileOfThePluginIsRight() {
        YamlConfiguration c = YamlConfiguration.loadConfiguration(new File("src/main/resources/anonovo.yml"));
        NewYearPlan plan = NewYearPlan.of(c.getString("from"), c.getString("until"), c.getInt("every-minutes"),
                c.getStringList("midnights"));
        assertEquals(c.getStringList("midnights").size(), plan.midnights().size());
        assertTrue(plan.midnights().stream().allMatch(m -> plan.at(m) == Show.MIDNIGHT));
        assertTrue(plan.active(at("2027-01-05T23:59")));
        for (String kind : List.of("small", "hour", "midnight")) {
            assertTrue(c.getInt("rockets." + kind) > 0);
        }
    }
}
