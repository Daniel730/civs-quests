package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WildHousesTest {

    @Test
    public void everyKindHasRoomForItsDoorBedsAndWorkInEveryStyle() {
        Map<String, CivsLook> looks = CivsLook.parse(YamlConfiguration
                .loadConfiguration(new File("src/main/resources/construcoes.yml")).getConfigurationSection("palettes"));
        for (int i = 0; i < WildHouses.Kind.values().length; i++) {
            for (String style : List.of("MEDIEVAL", "PORTUGUES", "JAPONES", "COGUMELO", "DESERTO", "CASTELO",
                    "NORDICO", "GOTICO", "ELFICO")) {
                for (int plan = 0; plan < 6; plan++) {
                    CivsArchitect.Design d = WildHouses.design(new WildHouses.Order("t", i, style, "carvalho", "red",
                            plan), looks);
                    assertTrue(d.model().stages().get(0).size() > 100);
                    assertEquals(WildHouses.Kind.of(i) + " " + style + " " + plan, List.of(), d.missing());
                }
            }
        }
    }
}
