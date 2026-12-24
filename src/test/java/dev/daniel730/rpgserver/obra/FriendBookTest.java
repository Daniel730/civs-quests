package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.FriendBook.Bond;
import dev.daniel730.rpgserver.obra.FriendBook.Step;
import dev.daniel730.rpgserver.obra.FriendBook.Trip;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FriendBookTest {

    @Test
    public void heartsComeEveryHundredPointsAndStopAtTen() {
        Bond bond = new Bond();
        assertFalse(bond.add(99));
        assertEquals(0, bond.hearts());
        assertTrue(bond.add(1));
        assertEquals(1, bond.hearts());
        assertFalse(bond.add(-500));
        assertEquals(0, bond.points);
        assertTrue(bond.add(99_999));
        assertEquals(10, bond.hearts());
        assertFalse(bond.add(50));
        assertEquals(1000, bond.points);
    }

    @Test
    public void walkingTogetherCountsUpToTheDaysLimit() {
        Bond bond = new Bond();
        assertTrue(bond.walk("2026-12-24", 2));
        assertTrue(bond.walk("2026-12-24", 2));
        assertFalse(bond.walk("2026-12-24", 2));
        assertTrue(bond.walk("2026-12-25", 2));
    }

    @Test
    public void onlyTheFirstAdventuresOfTheDayPayCoins() {
        FriendBook book = new FriendBook();
        assertEquals(80, book.pay("2026-12-24", 80, 2));
        assertEquals(90, book.pay("2026-12-24", 90, 2));
        assertEquals(0, book.pay("2026-12-24", 100, 2));
        assertEquals(100, book.pay("2026-12-25", 100, 2));
    }

    @Test
    public void theBookIsReadBackAsItWasWritten() {
        FriendBook book = new FriendBook();
        Bond bond = book.bond("Mr. Satan");
        bond.add(345);
        bond.talked = "2026-12-24";
        bond.gifted = "2026-12-23";
        bond.helped = "2026-12-22";
        bond.walk("2026-12-24", 30);
        bond.treated = "2026-W52";
        bond.story = 1;
        bond.keepsake = true;
        book.bond("Vó Pinako");
        book.pay("2026-12-24", 10, 3);
        book.trip = new Trip("Holo", "Kingdomshow", "O caminho de Yoitsu", 1, Step.BACK, "world", -120,
                Trip.NOWHERE, 900, "", 95);

        FriendBook read = FriendBook.read(book.write());

        assertEquals(book.write(), read.write());
        assertEquals(book.trip, read.trip);
        assertEquals(3, read.hearts("Mr. Satan"));
        assertTrue(read.bond("Mr. Satan").keepsake);
        assertEquals(0, read.hearts("Ninguém"));
    }

    @Test
    public void aDamagedLineLosesOnlyItself() {
        FriendBook good = new FriendBook();
        good.bond("Rukia").add(200);
        List<String> lines = new java.util.ArrayList<>(good.write());
        lines.add("Zoro\tmuitos\t\t\t\t=0\t\t0\tfalse");
        lines.add(">\tsó\tisto");
        lines.add("");
        FriendBook read = FriendBook.read(lines);
        assertEquals(2, read.hearts("Rukia"));
        assertFalse(read.bonds.containsKey("Zoro"));
        assertNull(read.trip);
    }
}
