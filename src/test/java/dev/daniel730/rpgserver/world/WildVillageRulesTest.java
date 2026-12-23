package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.world.WildVillage.Mood;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class WildVillageRulesTest {

    private static WildVillage village(String id, int x) {
        WildVillage v = new WildVillage(id, "world");
        v.x = x;
        v.name = id;
        v.style = "MEDIEVAL";
        v.look = "carvalho";
        v.color = "red";
        return v;
    }

    @Test
    public void namesRepeatForTheSameVillageAndNeverForTwo() {
        Set<String> used = new HashSet<>();
        for (int i = 0; i < 250; i++) {
            assertTrue(used.add(WildVillageRules.name(i, used)));
        }
        assertEquals(WildVillageRules.name(7, Set.of()), WildVillageRules.name(7, Set.of()));
    }

    @Test
    public void raisesOneHouseAtOnceAndMoreWithEachLevel() {
        assertEquals(1, WildVillageRules.houses(1, 2));
        assertEquals(9, WildVillageRules.houses(5, 2));
        assertEquals(9, WildVillageRules.houses(12, 2));
    }

    @Test
    public void higherLevelsTakeLongerAndPeacefulVillagesLess() {
        assertEquals(2 * WildVillageRules.DAY_MS, WildVillageRules.growthMs(1, 2, Mood.TRADER));
        assertEquals(4 * WildVillageRules.DAY_MS, WildVillageRules.growthMs(3, 2, Mood.TRADER));
        assertTrue(WildVillageRules.growthMs(1, 2, Mood.PEACEFUL) < WildVillageRules.growthMs(1, 2, Mood.WARLIKE));
    }

    @Test
    public void strongerSideWinsMoreButDefendersHaveTheEdge() {
        assertTrue(WildVillageRules.winChance(20, 20) < 0.5);
        assertTrue(WildVillageRules.winChance(50, 20) > 0.8);
    }

    @Test
    public void attacksOnlyOtherSidesWithinReach() {
        WildVillage from = village("a", 0);
        WildVillage subject = village("b", 300);
        subject.overlord = "a";
        WildVillage far = village("c", 5000);
        assertNull(WildVillageRules.target(from, List.of(from, subject, far), 1500, new Random(1)));
        WildVillage enemy = village("d", 800);
        assertSame(enemy, WildVillageRules.target(from, List.of(from, subject, far, enemy), 1500, new Random(1)));
    }

    @Test
    public void vassalsOfTheSameTownAreOnTheSameSide() {
        WildVillage a = village("a", 0);
        WildVillage b = village("b", 10);
        a.owner = UUID.randomUUID();
        b.owner = UUID.randomUUID();
        assertNotEquals(a.side(), b.side());
        a.town = "Kingdomshow";
        b.town = "Kingdomshow";
        assertEquals(a.side(), b.side());
    }

    @Test
    public void tributeStopsPilingUp() {
        long day = WildVillageRules.DAY_MS;
        assertEquals(0, WildVillageRules.tribute(0, 1000, 2, 25, 5));
        assertEquals(100, WildVillageRules.tribute(0, 2 * day, 2, 25, 5));
        assertEquals(250, WildVillageRules.tribute(0, 90 * day, 2, 25, 5));
        assertEquals(0, WildVillageRules.tribute(day, 0, 2, 25, 5)); // the clock went back
    }

    @Test
    public void survivesARestart() {
        WildVillage v = village("world_1_-2", 40);
        v.y = 70;
        v.z = -9;
        v.pieces = List.of(new int[]{-1, -2, 3, 4});
        v.mood = Mood.WARLIKE;
        v.level = 3;
        v.owner = UUID.randomUUID();
        v.town = "Benders";
        YamlConfiguration yml = new YamlConfiguration();
        v.save(yml.createSection("v"));
        WildVillage back = WildVillage.load(v.id, yml.getConfigurationSection("v"));
        assertEquals(40, back.x);
        assertEquals(-9, back.z);
        assertArrayEquals(new int[]{-1, -2, 3, 4}, back.pieces.get(0));
        assertEquals(Mood.WARLIKE, back.mood);
        assertEquals(v.owner, back.owner);
        assertEquals("Benders", back.town);
        assertNull(WildVillage.load("x", new YamlConfiguration()));
    }
}
