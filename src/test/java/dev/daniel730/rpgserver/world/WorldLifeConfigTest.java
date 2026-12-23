package dev.daniel730.rpgserver.world;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class WorldLifeConfigTest {

    @Test
    public void defaultConfigHasWorldLifeSections() throws Exception {
        try (var in = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(in);
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
            assertTrue(cfg.getBoolean("world-life.enabled"));
            for (String section : new String[] {"reforestation", "pvp-toggle", "seasons", "events", "abandonment",
                "wild-villages"}) {
                assertTrue("missing world-life." + section, cfg.isConfigurationSection("world-life." + section));
            }
            for (String type : new String[] {"meteor", "treasure", "horde", "boss"}) {
                assertTrue("missing reward for " + type,
                        cfg.isConfigurationSection("world-life.events." + type + ".reward"));
            }
            assertEquals(12, cfg.getStringList("world-life.events.merchant.trades").size());
            assertTrue(cfg.getBoolean("world-life.pvp-toggle.enabled"));
        }
    }

    @Test
    public void parsesSeasonAndEventNamesInPortuguese() {
        assertEquals(Season.WINTER, Season.parse("inverno"));
        assertEquals(Season.SUMMER, Season.parse("verão"));
        assertNull(Season.parse("monção"));
        assertEquals(WorldEventService.Type.METEOR, WorldEventService.parseType("meteoro"));
        assertEquals(WorldEventService.Type.TREASURE, WorldEventService.parseType("baú"));
        assertEquals(WorldEventService.Type.BOSS, WorldEventService.parseType("boss"));
        assertNull(WorldEventService.parseType("dragão"));
    }
}
