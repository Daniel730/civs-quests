package dev.daniel730.rpgserver.gui;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PlayerHubLayoutTest {

    private static void assertValidInnerLayout(String tabName, int[] slots) {
        Set<Integer> seen = new HashSet<>();
        for (int slot : slots) {
            int col = slot % 9;
            assertTrue(tabName + " slot " + slot + " overlaps top tab row", slot >= 9);
            assertTrue(tabName + " slot " + slot + " overlaps bottom footer row", slot < 45);
            assertTrue(tabName + " slot " + slot + " overlaps side border", col >= 1 && col <= 7);
            assertTrue(tabName + " has duplicate slot " + slot, seen.add(slot));
        }
    }

    @Test
    public void allHubTabsStayInsideBorderWithUniqueSlots() {
        assertValidInnerLayout("INICIO", PlayerHubGui.INICIO_SLOTS);
        assertValidInnerLayout("CIVS", PlayerHubGui.CIVS_SLOTS);
        int[] tasks = java.util.stream.IntStream.concat(java.util.Arrays.stream(PlayerHubGui.TASK_SLOTS),
                java.util.Arrays.stream(PlayerHubGui.TASK_NAV_SLOTS)).toArray();
        assertValidInnerLayout("AVISOS", tasks);
        assertValidInnerLayout("RPG", PlayerHubGui.RPG_SLOTS);
        assertValidInnerLayout("CONFIG", PlayerHubGui.CONFIG_SLOTS);
        assertValidInnerLayout("QUESTS", PlayerHubGui.INNER_QUEST_SLOTS);
        assertValidInnerLayout("QUEST_TREE", PlayerHubGui.QUEST_TREE_SLOTS);
    }

    @Test
    public void everyTabHasItsOwnSlot() {
        assertEquals(PlayerHubHolder.HubTab.values().length, PlayerHubHolder.TAB_SLOTS.length);
        for (PlayerHubHolder.HubTab tab : PlayerHubHolder.HubTab.values()) {
            assertEquals(tab, PlayerHubHolder.HubTab.fromTabSlot(tab.getTabSlot()));
        }
    }

    @Test
    public void tasksAreSplitIntoPages() {
        assertEquals(1, PlayerHubGui.pages(0));
        assertEquals(1, PlayerHubGui.pages(21));
        assertEquals(2, PlayerHubGui.pages(22));
    }

    @Test
    public void headerTabsAndFooterDoNotOverlap() {
        Set<Integer> header = new HashSet<>();
        for (int s : PlayerHubHolder.TAB_SLOTS) {
            assertTrue("tab slot out of top row: " + s, s >= 0 && s < 9);
            assertTrue("duplicate tab slot: " + s, header.add(s));
        }
        int[] footer = {
                PlayerHubHolder.FOOTER_REFRESH_SLOT,
                PlayerHubHolder.FOOTER_BACK_SLOT,
                PlayerHubHolder.FOOTER_TRACK_SLOT,
                PlayerHubHolder.FOOTER_SYNC_SLOT,
                PlayerHubHolder.FOOTER_CLOSE_SLOT
        };
        Set<Integer> seenFooter = new HashSet<>();
        for (int s : footer) {
            assertTrue("footer slot out of bottom row: " + s, s >= 45 && s < 54);
            assertTrue("duplicate footer slot: " + s, seenFooter.add(s));
        }
    }
}
