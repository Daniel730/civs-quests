package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.storage.ItemSearch.Entry;
import dev.daniel730.rpgserver.storage.WithdrawMenu.Request;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class ItemSearchTest {

    private static final List<Entry> STOCK = List.of("oak_log", "oak_planks", "dark_oak_planks", "wheat",
            "wheat_seeds", "iron_ingot", "iron_ore", "raw_iron", "coal", "charcoal", "stick", "red_wool", "stone",
            "cobblestone", "cooked_beef", "golden_apple", "apple", "oak_leaves", "iron_shovel", "bread",
            "glass").stream().map(id -> new Entry(id, "")).toList();

    @Test
    public void findsByIdAndByEverydayPortuguese() {
        assertEquals(List.of("oak_planks"), find("oak_planks"));
        assertEquals(List.of("oak_planks"), find("tábuas de carvalho"));
        assertEquals(List.of("dark_oak_planks"), find("Tábua de carvalho escuro"));
        assertEquals(List.of("wheat"), find("trigo"));
        assertEquals(List.of("wheat_seeds"), find("sementes de trigo"));
        assertEquals(List.of("iron_ingot"), find("barras de ferro"));
        assertEquals(List.of("coal", "charcoal"), find("carvões"));
        assertEquals(List.of("red_wool"), find("lã vermelha"));
        assertEquals(List.of("golden_apple"), find("maçã de ouro"));
        assertEquals(List.of("apple"), find("maçã"));
        assertEquals(List.of("iron_shovel"), find("pá de ferro"));
        assertEquals(List.of("bread"), find("pães"));
    }

    @Test
    public void showsAllThatFitWhenTheWordIsNotEnough() {
        assertEquals(List.of("iron_ingot", "iron_ore", "raw_iron", "iron_shovel"), find("ferro"));
        assertEquals(List.of("oak_log", "oak_planks", "dark_oak_planks", "oak_leaves"), find("carvalho"));
        assertEquals(List.of("cobblestone"), find("cobble"));
        assertEquals(List.of(), find("diamante"));
        assertEquals(List.of(), find("de"));
    }

    @Test
    public void findsNamedItemsByTheirName() {
        List<Entry> stock = List.of(new Entry("iron_sword", "Lâmina do Rei"), new Entry("iron_sword", ""));
        assertEquals(List.of(0), ItemSearch.find("lamina do rei", stock));
        assertEquals(List.of(0), ItemSearch.find("lamina", stock));
        assertEquals(List.of(0, 1), ItemSearch.find("iron_sword", stock));
    }

    @Test
    public void suggestsWhileTheWordIsStillBeingTyped() {
        assertEquals(List.of("iron_ingot", "iron_ore", "raw_iron", "iron_shovel"),
                ItemSearch.suggest("ferr", STOCK, 40));
        assertEquals(List.of("oak_planks"), ItemSearch.suggest("oak_p", STOCK, 40));
        assertEquals(List.of("oak_log", "oak_planks", "dark_oak_planks"), ItemSearch.suggest("", STOCK, 3));
    }

    @Test
    public void readsTheAmountBeforeOrAfterTheItem() {
        assertEquals(new Request("oak_log", 32), Request.of(new String[]{"oak_log", "32"}));
        assertEquals(new Request("tronco de carvalho", 32), Request.of("32 tronco de carvalho".split(" ")));
        assertEquals(new Request("trigo", Integer.MAX_VALUE), Request.of(new String[]{"trigo", "tudo"}));
        assertEquals(new Request("trigo", 0), Request.of(new String[]{"trigo"}));
        assertEquals(new Request("", 0), Request.of(new String[0]));
    }

    private static List<String> find(String typed) {
        return ItemSearch.find(typed, STOCK).stream().map(i -> STOCK.get(i).id()).toList();
    }
}
