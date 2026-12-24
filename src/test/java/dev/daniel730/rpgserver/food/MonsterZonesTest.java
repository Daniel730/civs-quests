package dev.daniel730.rpgserver.food;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MonsterZonesTest {

    private final ConfigurationSection monsters = YamlConfiguration
            .loadConfiguration(new File("src/main/resources/food.yml")).getConfigurationSection("monsters");

    @Test
    public void biggerTownsDrawStrongerMonsters() {
        assertEquals(0, MonsterZones.threat(monsters, "Hamlet"), 1e-9);
        assertEquals(0, MonsterZones.threat(monsters, null), 1e-9);
        assertEquals(0, MonsterZones.threat(monsters, "settlement"), 1e-9);
        assertTrue(MonsterZones.threat(monsters, "village") < MonsterZones.threat(monsters, "town"));
        assertTrue(MonsterZones.threat(monsters, "city") < MonsterZones.threat(monsters, "metropolis"));
    }

    @Test
    public void harderMonstersAreWorthMoreHunting() {
        int wild = monsters.getInt("zones.selvagem.hunt");
        int deadly = monsters.getInt("zones.mortal.hunt");
        assertTrue(1 < wild && wild < deadly && deadly < monsters.getInt("elite.hunt"));
    }
}
