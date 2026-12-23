package dev.daniel730.rpgserver.storage;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;

public class CraftLoanTest {

    private final CraftLoan<String> loan = new CraftLoan<>();

    @Test
    public void unusedItemsAreStillOwed() {
        loan.lay(Map.of("wheat", 2), Map.of("wheat", 3));
        assertEquals(Map.of("wheat", 2), loan.owed(Map.of("wheat", 3)));
    }

    @Test
    public void whatIsUsedCountsAsTheirsFirst() {
        loan.lay(Map.of("wheat", 2), Map.of("wheat", 3));
        assertEquals(Map.of("wheat", 1), loan.owed(Map.of("wheat", 2)));
        assertEquals(Map.of(), loan.owed(Map.of()));
    }

    @Test
    public void whatThePlayerAddsLaterStaysTheirs() {
        loan.lay(Map.of("wheat", 3), Map.of("wheat", 3));
        loan.owed(Map.of());
        assertEquals(Map.of(), loan.owed(Map.of("wheat", 10)));
    }

    @Test
    public void addingDoesNotRaiseWhatIsOwed() {
        loan.lay(Map.of("wheat", 3), Map.of("wheat", 3));
        assertEquals(Map.of("wheat", 3), loan.owed(Map.of("wheat", 13)));
    }
}
