package dev.daniel730.rpgserver.food;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class MealsTest {

    private static void pass(Meals meals, int seconds) {
        for (int i = 0; i < seconds; i++) {
            meals.tick();
        }
    }

    @Test
    public void threeDifferentMealsAddUpAndAFourthOfTheSameValueWaits() {
        Meals meals = new Meals();
        assertEquals(Meals.Result.ADDED, meals.eat("a", 1, 100));
        assertEquals(Meals.Result.ADDED, meals.eat("b", 1, 100));
        assertEquals(Meals.Result.ADDED, meals.eat("c", 1, 100));
        assertEquals(Meals.Result.FULL, meals.eat("d", 1, 100));
        assertEquals(3, meals.list().size());
    }

    @Test
    public void repeatingAMealOnlyRenewsPastHalf() {
        Meals meals = new Meals();
        meals.eat("a", 1, 100);
        assertEquals(Meals.Result.TOO_SOON, meals.eat("a", 1, 100));
        pass(meals, 51);
        assertEquals(Meals.Result.RENEWED, meals.eat("a", 1, 100));
        assertEquals(1, meals.list().size());
        assertEquals(100, meals.get("a").secondsLeft());
    }

    @Test
    public void betterFoodReplacesTheWeakest() {
        Meals meals = new Meals();
        meals.eat("feast", 4, 100);
        meals.eat("bread", 1, 100);
        meals.eat("stew", 2, 100);
        assertEquals(Meals.Result.REPLACED, meals.eat("feast2", 4, 100));
        assertNull(meals.get("bread"));
    }

    @Test
    public void mealsEndAndSurviveSaving() {
        Meals meals = new Meals();
        meals.eat("a", 1, 10);
        meals.eat("b", 2.5, 30);
        pass(meals, 9);
        Meals loaded = Meals.parse(meals.serialize());
        assertEquals(1, loaded.get("a").secondsLeft());
        assertEquals(2.5, loaded.get("b").hearts(), 0);
        List<Meals.Meal> ended = loaded.tick();
        assertEquals("a", ended.get(0).id());
        assertEquals(1, loaded.list().size());
        assertEquals(0, Meals.parse("lixo;x,y,z,w;").list().size());
    }

    @Test
    public void zonesStartPastTheirDistance() {
        List<MonsterZones.Zone> zones = List.of(new MonsterZones.Zone("selvagem", 150, "", 0, 0, 0, 0, 1),
                new MonsterZones.Zone("mortal", 600, "", 0, 0, 0, 0, 1));
        assertNull(MonsterZones.zoneFor(zones, 150));
        assertEquals("selvagem", MonsterZones.zoneFor(zones, 151).id());
        assertEquals("mortal", MonsterZones.zoneFor(zones, 601).id());
    }
}
