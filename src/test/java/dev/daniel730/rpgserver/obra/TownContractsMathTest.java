package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.TownContractsMath.ContractSpec;
import org.junit.Test;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TownContractsMathTest {

    @Test
    public void currentWeekKeyUsesIsoFormat() {
        assertEquals("2026-W52", TownContractsMath.currentWeekKey(LocalDate.of(2026, 12, 27)));
        assertEquals("2026-W53", TownContractsMath.currentWeekKey(LocalDate.of(2026, 12, 28)));
        assertEquals("2027-W01", TownContractsMath.currentWeekKey(LocalDate.of(2027, 1, 4)));
    }

    @Test
    public void weeklyContractsAreDeterministicAndDistinct() {
        List<ContractSpec> first = TownContractsMath.weeklyContracts("Vila.Norte", "2026-W52");
        List<ContractSpec> second = TownContractsMath.weeklyContracts("Vila.Norte", "2026-W52");
        assertEquals(3, first.size());
        assertEquals(first, second);

        Set<String> ids = new HashSet<>();
        Set<String> materials = new HashSet<>();
        for (ContractSpec spec : first) {
            assertTrue(ids.add(spec.id()));
            assertTrue(materials.add(spec.materialKey()));
            assertTrue(spec.amount() > 0);
            assertTrue(spec.baseCoins() > 0);
            assertNotNull(spec.bonusItem());
            assertTrue(spec.bonusAmount() > 0);
        }
    }

    @Test
    public void caravanContractReturnsNullWithFewerThanTwoTowns() {
        assertNull(TownContractsMath.caravanContract("Alpha", List.of(), "2026-W52"));
        assertNull(TownContractsMath.caravanContract("Alpha", List.of("Alpha"), "2026-W52"));
        assertNull(TownContractsMath.caravanContract("Alpha", List.of("alpha", "ALPHA"), "2026-W52"));
    }

    @Test
    public void caravanContractSelectsDistinctDestinationDeterministically() {
        List<String> towns = List.of("Zeta", "Alpha", "Beta");
        String dest1 = TownContractsMath.caravanDestination("Alpha", towns, "2026-W52");
        String dest2 = TownContractsMath.caravanDestination("Alpha", List.of("Beta", "Zeta", "Alpha"), "2026-W52");
        assertNotNull(dest1);
        assertEquals(dest1, dest2);
        assertNotEquals("Alpha", dest1);

        ContractSpec caravan = TownContractsMath.caravanContract("Alpha", towns, "2026-W52");
        assertNotNull(caravan);
        assertEquals(128, caravan.amount());
        assertEquals(900, caravan.baseCoins());
        assertEquals(250, TownContractsMath.caravanDestBankBonus());
        assertTrue(caravan.title().contains(dest1));
    }

    @Test
    public void scaledRewardAndRemainingClampProperly() {
        assertEquals(0, TownContractsMath.scaledReward(0, 1.5));
        assertEquals(0, TownContractsMath.scaledReward(-10, 1.5));
        assertEquals(500, TownContractsMath.scaledReward(500, 0.8));
        assertEquals(500, TownContractsMath.scaledReward(500, Double.NaN));
        assertEquals(750, TownContractsMath.scaledReward(500, 1.5));

        assertEquals(128, TownContractsMath.remaining(128, 0));
        assertEquals(48, TownContractsMath.remaining(128, 80));
        assertEquals(0, TownContractsMath.remaining(128, 128));
        assertEquals(0, TownContractsMath.remaining(128, 200));
        assertEquals(128, TownContractsMath.remaining(128, -5));
    }

    @Test
    public void prismarineMaterialsAppearInWeeklyAndCaravanPools() {
        Set<String> weeklyMats = new HashSet<>();
        Set<String> caravanMats = new HashSet<>();
        List<String> towns = List.of("Alpha", "Beta");
        for (int week = 1; week <= 52; week++) {
            String weekKey = String.format("2026-W%02d", week);
            for (ContractSpec spec : TownContractsMath.weeklyContracts("Alpha", weekKey)) {
                weeklyMats.add(spec.materialKey());
            }
            ContractSpec caravan = TownContractsMath.caravanContract("Alpha", towns, weekKey);
            if (caravan != null) {
                caravanMats.add(caravan.materialKey());
            }
        }
        assertTrue(weeklyMats.contains("PRISMARINE_SHARD"));
        assertTrue(weeklyMats.contains("PRISMARINE_CRYSTALS"));
        assertTrue(caravanMats.contains("PRISMARINE_SHARD"));
        assertTrue(caravanMats.contains("PRISMARINE_CRYSTALS"));
    }
}
