package dev.daniel730.rpgserver.obra;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class CivsCostTest {

    @Test
    public void pickyNeedsChooseBeforeTheOnesThatAcceptAnything() {
        // the roof takes any stairs, the chest corner only oak ones
        List<Map<String, Integer>> taken = CivsCost.allocate(List.of(Set.of("oak", "stone"), Set.of("oak")),
                List.of(10, 6), Map.of("oak", 8, "stone", 5));
        assertEquals(Map.of("oak", 6), taken.get(1));
        assertEquals(Map.of("stone", 5, "oak", 2), taken.get(0));
    }

    @Test
    public void takesFromTheBiggestPileAndNeverMoreThanAsked() {
        List<Map<String, Integer>> taken = CivsCost.allocate(List.of(Set.of("oak", "birch", "spruce")), List.of(20),
                Map.of("oak", 4, "birch", 64, "sand", 64));
        assertEquals(List.of(Map.of("birch", 20)), taken);
    }

    @Test
    public void whatIsMissingIsLeftForTheCoins() {
        List<Map<String, Integer>> taken = CivsCost.allocate(List.of(Set.of("chest"), Set.of("bed")), List.of(2, 1),
                Map.of("chest", 1));
        assertEquals(List.of(Map.of("chest", 1), Map.of()), taken);
    }

    @Test
    public void samePileIsNotSpentTwice() {
        List<Map<String, Integer>> taken = CivsCost.allocate(List.of(Set.of("oak"), Set.of("oak")), List.of(5, 9),
                Map.of("oak", 10));
        assertEquals(10, taken.stream().mapToInt(t -> t.getOrDefault("oak", 0)).sum());
    }
}
