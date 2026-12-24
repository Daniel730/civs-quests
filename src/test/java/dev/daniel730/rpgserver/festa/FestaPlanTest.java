package dev.daniel730.rpgserver.festa;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FestaPlanTest {

    private static final FestaPlan PLAN = FestaPlan.of(List.of("2026-12-25T11:00", "2026-12-24T23:30", "tarde"), 45,
            "2026-12-24T00:00", "2027-01-06T12:00");

    private static LocalDateTime at(String time) {
        return LocalDateTime.parse(time);
    }

    @Test
    public void aPartyMayPassMidnight() {
        assertNull(PLAN.current(at("2026-12-24T23:29:59")));
        assertEquals(at("2026-12-24T23:30"), PLAN.current(at("2026-12-24T23:30")));
        assertEquals(at("2026-12-24T23:30"), PLAN.current(at("2026-12-25T00:14:59")));
        assertNull(PLAN.current(at("2026-12-25T00:15")));
    }

    @Test
    public void saysWhenTheNextOneIs() {
        LocalDateTime now = at("2026-12-24T23:29:30");
        assertEquals(1, PLAN.untilNext(now));
        assertEquals(30, PLAN.untilNext(at("2026-12-24T23:00")));
        assertEquals(-1, PLAN.untilNext(at("2026-12-25T11:00")));
        assertEquals("hoje às 23:30 em Lisboa (20:30 em Brasília)", FestaPlan.say(PLAN.parties().get(0), now));
        assertEquals("amanhã às 11:00 em Lisboa (08:00 em Brasília)", FestaPlan.say(PLAN.parties().get(1), now));
        assertEquals("25/12 às 11:00 em Lisboa (08:00 em Brasília)",
                FestaPlan.say(PLAN.parties().get(1), at("2026-12-20T10:00")));
    }

    @Test
    public void theDayMayBeAnotherInBrazil() {
        assertEquals("hoje às 11:00 em Lisboa (amanhã às 08:00 em Brasília)",
                FestaPlan.say(PLAN.parties().get(1), at("2026-12-25T00:30")));
        assertEquals("amanhã às 01:00 em Lisboa (hoje às 22:00 em Brasília)",
                FestaPlan.say(at("2026-12-26T01:00"), at("2026-12-25T20:00")));
        assertEquals("00:30 em Lisboa, 21:30 em Brasília", FestaPlan.clock(at("2026-12-25T00:30")));
    }

    @Test
    public void theDecorationHasAnEnd() {
        assertTrue(PLAN.decorated(at("2026-12-26T10:00")));
        assertFalse(PLAN.decorated(at("2027-01-06T12:00")));
        assertFalse(FestaPlan.of(List.of(), 45, null, "x").decorated(at("2026-12-26T10:00")));
    }

    @Test
    public void theFileOfThePluginIsRight() {
        YamlConfiguration c = YamlConfiguration.loadConfiguration(new File("src/main/resources/festa.yml"));
        FestaPlan plan = FestaPlan.of(c.getStringList("parties"), c.getInt("minutes"), c.getString("decor.from"),
                c.getString("decor.until"));
        assertEquals(c.getStringList("parties").size(), plan.parties().size());
        for (int i = 0; i < plan.parties().size(); i++) {
            assertTrue(plan.decorated(plan.parties().get(i)));
            assertTrue(i == 0 || !plan.parties().get(i - 1).plusMinutes(plan.minutes())
                    .isAfter(plan.parties().get(i)));
        }
        assertEquals(3, c.getDoubleList("origin").size());
        assertEquals(4, c.getDoubleList("gate").size());
    }
}
