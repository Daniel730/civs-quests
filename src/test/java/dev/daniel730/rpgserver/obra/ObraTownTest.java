package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.hook.CivsHook.TownGrowth;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What a town still needs and what it already earned, with the shipped obras.yml. */
public class ObraTownTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private ObraService service;

    @Before
    public void setUp() throws Exception {
        YamlConfiguration shipped = YamlConfiguration.loadConfiguration(new File("src/main/resources/obras.yml"));
        shipped.getConfigurationSection("small").getKeys(false) // only a running server knows which items these are
                .forEach(id -> shipped.set("small." + id + ".items", null));
        shipped.save(new File(folder.getRoot(), "obras.yml"));
        RpgServerPlugin plugin = mock(RpgServerPlugin.class);
        when(plugin.getName()).thenReturn("RPGServer");
        when(plugin.namespace()).thenReturn("rpgserver");
        when(plugin.getDataFolder()).thenReturn(folder.getRoot());
        when(plugin.getCivsHook()).thenReturn(mock(CivsHook.class));
        service = new ObraService(plugin, mock(ObraPlacement.class));
        service.start(); // reads everything and stops there, because the shipped file is not enabled
    }

    private ObraState.Work work(String town, String obra) {
        return service.work(town, service.obra(obra));
    }

    private void finish(String town, String... obras) {
        for (String obra : obras) {
            work(town, obra).done = service.obra(obra).base();
        }
    }

    @Test
    public void aRingAsksForOneOfEachKindWhateverTheDesign() {
        assertEquals(List.of("uma cozinha", "uma loja", "uma casa de treino", "um castelo", "uma muralha",
                "6 obras pequenas ou modelos do Civs"), service.missing("Vila", 1));
        work("Vila", "baratie").paid.put("LOGS", 1);
        assertEquals("a que já começou aparece pelo nome", "Restaurante Baratie", service.missing("Vila", 1).get(0));
        finish("Vila", "baratie", "castelo-japones");
        assertEquals(List.of("uma loja", "uma casa de treino", "uma muralha", "6 obras pequenas ou modelos do Civs"),
                service.missing("Vila", 1));
        assertTrue(service.missing("Vila", 2).contains("Estátua do Shenlong"));
        assertTrue(service.missing("Kingdomshow", 2).contains("um monumento"));
    }

    @Test
    public void lotsAreForTheKindsStillToPlace() {
        assertEquals("sem a muralha, e só do anel aberto", List.of("cozinha", "loja", "treino", "castelo"),
                service.unplacedKinds("Vila"));
        work("Vila", "castelo").placed = true;
        work("Vila", "baratie").paid.put("LOGS", 1);
        assertEquals(List.of("loja", "treino"), service.unplacedKinds("Vila"));
    }

    @Test
    public void theMasterTellsWhatGrowingTakes() {
        assertEquals(List.of(), ObraMenu.growth(null));
        assertEquals(List.of("§7Para virar §6Vila§7:", "§a✔ §fMoradores: 18/15",
                "§c✖ §fSuas moedas para a planta: 7.557/8.000", "§8  o banco da vila devolve 6.459",
                "§c✖ §f2x Utilidades §7(Civs)"),
                ObraMenu.growth(new TownGrowth("Vila", 18, 15, 7557.9, 8000, 6459, Map.of("Utilidades", 2))));
    }

    @Test
    public void onlyOneWallFitsInEachRing() {
        ObraDefinition stone = service.obra("muralha");
        ObraDefinition white = service.obra("seireitei");
        assertNull(service.rival("Vila", white));
        work("Vila", "muralha").placed = true;
        assertNull("escolhida ainda dá para trocar", service.rival("Vila", white));
        work("Vila", "muralha").paid.put("STONE", 1);
        assertEquals(stone, service.rival("Vila", white));
        assertNull(service.rival("Vila", stone));
        assertNull("outro anel", service.rival("Vila", service.obra("seireitei2")));
        assertNull("outra vila", service.rival("Benders", white));
        work("Vila", "ichiraku").paid.put("LOGS", 1);
        assertNull("cozinhas podem ser várias", service.rival("Vila", service.obra("baratie")));
    }

    @Test
    public void ballsCountOncePerKindAndRingInEveryTown() {
        finish("Kingdomshow", "ichiraku", "castelo");
        assertEquals(1, service.spheres());
        finish("Kingdomshow", "castelo-japones");
        assertEquals("o segundo castelo não dá outra", 1, service.spheres());
        finish("Kingdomshow", "seireitei", "muralha2", "shenlong", "hokage");
        assertEquals(4, service.spheres("Kingdomshow"));
        finish("Benders", "castelo", "muralha", "seireitei2");
        assertEquals(7, service.spheres());
        finish("Benders", "shenlong");
        assertEquals("nunca passam de sete", 7, service.spheres());
    }

    @Test
    public void newBlocksCostAShareOfTheFinishedStages() {
        ObraDefinition castle = service.obra("castelo");
        ObraState.Work work = work("Vila", "castelo");
        assertEquals(0, service.repaintCost(work, castle));
        work.done = 2;
        int coins = castle.stages().subList(0, 2).stream().mapToInt(s -> s.needs().get(ObraDefinition.COINS)).sum();
        assertEquals(Math.round(coins * 0.25), service.repaintCost(work, castle));
    }

    @Test
    public void theWishAndAnUnfinishedRepaintSurviveARestart() {
        assertFalse(service.endOpen());
        ObraState.Work kitchen = work("Vila", "ichiraku");
        kitchen.placed = true;
        kitchen.repainting = "deserto";
        service.openEnd(true);
        ObraState read = new ObraState(new File(folder.getRoot(), "obras-state.yml"));
        assertTrue(read.endOpen);
        assertEquals("deserto", read.work("Vila", "ichiraku").repainting);
        service.openEnd(false);
        assertFalse(new ObraState(new File(folder.getRoot(), "obras-state.yml")).endOpen);
    }

    @Test
    public void theTownHasTheShapeOfItsWall() {
        java.util.Set<Long> round = CivsTown.inside(0, 0, 80, ObraWalls.ROUND);
        java.util.Set<Long> square = CivsTown.inside(0, 0, 80, ObraWalls.SQUARE);
        assertTrue(round.contains(ObraTerraform.columnKey(80, 0)));
        assertTrue(!round.contains(ObraTerraform.columnKey(70, 70)));
        assertTrue(square.contains(ObraTerraform.columnKey(80, -80)));
        assertTrue(!square.contains(ObraTerraform.columnKey(81, 0)));
    }
}
