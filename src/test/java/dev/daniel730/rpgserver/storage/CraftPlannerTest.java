package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.storage.CraftPlanner.Stock;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class CraftPlannerTest {

    private static final Set<Integer> ANY = Set.of(0, 1);

    @Test
    public void takesTheFirstKindAndThenTheNext() {
        List<Stock> planks = List.of(new Stock(2, 64), new Stock(100, 64));
        assertArrayEquals(new int[]{0, 0, 1, 1}, CraftPlanner.fill(List.of(ANY, ANY, ANY, ANY), planks, 1));
    }

    @Test
    public void leavesAKindForTheCellThatTakesNothingElse() {
        List<Stock> stock = List.of(new Stock(1, 64), new Stock(1, 64));
        assertArrayEquals(new int[]{1, 0}, CraftPlanner.fill(List.of(ANY, Set.of(0)), stock, 1));
    }

    @Test
    public void eachCellHoldsASingleKind() {
        List<Stock> stock = List.of(new Stock(3, 64), new Stock(3, 64));
        assertNull(CraftPlanner.fill(List.of(ANY), stock, 4));
        assertEquals(3, CraftPlanner.most(List.of(ANY, ANY), stock));
    }

    @Test
    public void neverMoreThanAStack() {
        assertEquals(64, CraftPlanner.most(List.of(Set.of(0)), List.of(new Stock(1000, 64))));
        assertEquals(1, CraftPlanner.most(List.of(Set.of(0), Set.of(1)),
                List.of(new Stock(5, 1), new Stock(1000, 64))));
    }

    @Test
    public void nothingWithoutEveryIngredient() {
        assertEquals(0, CraftPlanner.most(List.of(Set.of(0), Set.of()), List.of(new Stock(64, 64))));
        assertEquals(0, CraftPlanner.most(List.of(Set.of()), List.of()));
    }
}
