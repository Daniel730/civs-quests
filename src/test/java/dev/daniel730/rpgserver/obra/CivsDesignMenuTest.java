package dev.daniel730.rpgserver.obra;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

/** "/obra desmontar abrigo" used to ignore the name. */
public class CivsDesignMenuTest {

    private static final List<String> TOWN = List.of("§eAbrigo", "Poço de areia", "Abrigo de pedra", "Casa");

    @Test
    public void theExactNameWinsOverLongerOnes() {
        assertEquals(List.of("§eAbrigo"), named("abrigo"));
        assertEquals(List.of("Abrigo de pedra"), named("de pedra"));
        assertEquals(List.of("§eAbrigo"), named("shelter"));
    }

    @Test
    public void accentsAndCaseDoNotMatter() {
        assertEquals(List.of("Poço de areia"), named("POCO"));
        assertEquals(List.of(), named("castelo"));
    }

    private static List<String> named(String wanted) {
        return CivsDesignMenu.named(TOWN, n -> List.of(n, n.endsWith("Abrigo") ? "shelter" : ""), wanted);
    }
}
