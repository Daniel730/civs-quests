package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.hook.CivsHook.GrowthHome;
import dev.daniel730.rpgserver.hook.CivsHook.GrowthNeed;
import dev.daniel730.rpgserver.hook.CivsHook.GrowthNeeds;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.DistrictKind;
import dev.daniel730.rpgserver.obra.ObraMasterPlan.Terrace;
import dev.daniel730.rpgserver.obra.ObraNeeds.Kept;
import dev.daniel730.rpgserver.obra.ObraNeeds.Need;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraNeedsTest {

    private static final GrowthNeeds TOWN = new GrowthNeeds("Cidade", List.of(
            new GrowthNeed("town_hall", "Prefeitura", 1, Set.of("town_hall"), List.of(11), "Sala do Conselho"),
            new GrowthNeed("quarry", "Pedreira", 1, Set.of("sand_pit", "cobble_quarry"), List.of(7, 5, 7), null),
            new GrowthNeed("farm", "Fazenda", 3, Set.of("wheat_farm", "ranch"), List.of(9, 7, 13, 9, 7, 9), null)),
            10, List.of(new GrowthHome("npc_shack", "Cabana", 1, 7), new GrowthHome("npc_house", "Casa", 4, 11),
            new GrowthHome("npc_mansion", "Mansão", 6, 21)));

    private static List<String> keys(List<Need> needs) {
        return needs.stream().map(Need::key).toList();
    }

    private static Terrace plot(int id, int side) {
        int x = id * 40;
        return new Terrace(id, DistrictKind.LOTE, new ObraShape.Rect(x, 0, x + side - 1, side - 1), 64, 3, false, false);
    }

    @Test
    public void whatCivsAsksComesFirstAndHomesAfter() {
        List<Need> needs = ObraNeeds.of(TOWN, List.of(), k -> false);
        assertEquals(List.of("farm", "farm", "farm", "quarry", "casas", "casas", "casas"), keys(needs));
        assertEquals(9, needs.get(0).side());
        assertEquals(7, needs.get(3).side());
        assertEquals("the most people for the ground", 11, needs.get(4).side());
        assertTrue("a smaller home will do", needs.get(4).types().contains("npc_shack"));
        assertFalse("this one does not fit", needs.get(4).types().contains("npc_mansion"));
    }

    @Test
    public void whatIsBeingBuiltNeedsNoGroundAnymore() {
        List<Need> needs = ObraNeeds.of(TOWN, List.of("ranch", "npc_house", "npc_house", "ranch"), k -> false);
        assertEquals(List.of("farm", "quarry", "casas"), keys(needs));
    }

    @Test
    public void theOwnerLetsGroundGo() {
        assertEquals(List.of("quarry"), keys(ObraNeeds.of(TOWN, List.of(),
                k -> Set.of("civs:farm", "civs:casas").contains(k))));
        assertEquals(List.of(), ObraNeeds.of(null, List.of(), k -> false));
    }

    @Test
    public void everyBuildingGetsTheTightestPlot() {
        List<Need> needs = ObraNeeds.of(TOWN, List.of(), k -> false);
        List<Terrace> plots = List.of(plot(1, 15), plot(2, 9), plot(3, 7), plot(4, 9), plot(5, 11), plot(6, 7));
        Kept kept = ObraNeeds.keep(needs, plots);
        assertEquals("farm", kept.plots().get(2).key());
        assertEquals("farm", kept.plots().get(4).key());
        assertEquals("farm", kept.plots().get(5).key());
        assertEquals("quarry", kept.plots().get(3).key());
        assertEquals("casas", kept.plots().get(1).key());
        assertEquals("a small home is better than none", "casas", kept.plots().get(6).key());
        assertEquals(List.of("casas"), keys(kept.open()));
        assertTrue(kept.refuses(plots.get(1), "smithy"));
        assertFalse(kept.refuses(plots.get(1), "wheat_farm"));
        assertEquals(Map.of("Casa", 1), ObraNeeds.count(kept.open()));
    }

    @Test
    public void nothingElseGoesOnAPlotThatWaits() {
        List<Terrace> plots = List.of(plot(1, 9), plot(2, 9));
        Kept kept = ObraNeeds.keep(List.of(new Need("farm", "Fazenda", 9, 7, Set.of("ranch"))), plots);
        var reserved = CivsTown.reserved(kept, plots, "smithy");
        assertEquals(Set.of(plots.get(0)), reserved.keySet());
        ObraShape.Rect on = new ObraShape.Rect(45, 5, 52, 12);
        assertTrue(CivsTown.notice(reserved, on, 65).contains("Fazenda"));
        assertEquals("on a floor high over it", null, CivsTown.notice(reserved, on, 90));
        assertEquals(null, CivsTown.notice(reserved, new ObraShape.Rect(80, 0, 88, 8), 65));
        assertEquals(Map.of(), CivsTown.reserved(kept, plots, "ranch"));
    }
}
