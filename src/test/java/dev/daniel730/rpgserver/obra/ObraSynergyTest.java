package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraService.TownBonuses;
import dev.daniel730.rpgserver.obra.ObraSynergy.WorkLevel;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ObraSynergyTest {

    private static final double EPS = 1e-6;

    @Test
    public void emptyNullOrUnbuiltWorksReturnNone() {
        assertSame(TownBonuses.NONE, ObraSynergy.compute(null));
        assertSame(TownBonuses.NONE, ObraSynergy.compute(List.of()));
        assertSame(TownBonuses.NONE, ObraSynergy.compute(List.of(
                new WorkLevel("castelo", 0),
                new WorkLevel("loja", -1)
        )));
    }

    @Test
    public void computesFlagsCountsAndMultipliers() {
        TownBonuses bonuses = ObraSynergy.compute(List.of(
                new WorkLevel("castelo", 2),
                new WorkLevel("LOJA", 1),
                new WorkLevel("cozinha", 1),
                new WorkLevel("monumento", 0)
        ));

        assertEquals(3, bonuses.completedWorks());
        assertEquals(4, bonuses.totalLevels());
        assertEquals(3, bonuses.dailyKitBonus());
        assertTrue(bonuses.hasCastle());
        assertTrue(bonuses.hasMarket());
        assertTrue(bonuses.hasKitchen());
        assertFalse(bonuses.hasDojo());
        assertFalse(bonuses.hasWall());
        // 1.0 + 0.20 (castle) + 0.15 (kitchen) + 4 * 0.02 = 1.43
        assertEquals(1.43, bonuses.incomeMultiplier(), EPS);
        // 1.0 + 0.25 (market) + 4 * 0.02 = 1.33
        assertEquals(1.33, bonuses.saleMultiplier(), EPS);
    }

    @Test
    public void enforcesIncomeAndSaleMultiplierCaps() {
        TownBonuses bonuses = ObraSynergy.compute(List.of(
                new WorkLevel("castelo", 10),
                new WorkLevel("loja", 10),
                new WorkLevel("cozinha", 10),
                new WorkLevel("treino", 10),
                new WorkLevel("muralha", 10),
                new WorkLevel("monumento", 10)
        ));

        assertEquals(6, bonuses.completedWorks());
        assertEquals(60, bonuses.totalLevels());
        assertEquals(1.80, bonuses.incomeMultiplier(), EPS);
        assertEquals(1.50, bonuses.saleMultiplier(), EPS);
    }

    @Test
    public void scaledDailyTaxUsesBaseResidentsBuildingsMultiplierAndCap() {
        assertEquals(100.0, ObraSynergy.scaledDailyTax(100.0, 0, 0, TownBonuses.NONE), EPS);
        // (4 * 25 + 3 * 10) * 1.51 = 130 * 1.51 = 196.3 -> 196.0
        TownBonuses bonuses = ObraSynergy.compute(List.of(
                new WorkLevel("castelo", 1),
                new WorkLevel("cozinha", 1),
                new WorkLevel("treino", 1)
        ));
        assertEquals(1.51, bonuses.incomeMultiplier(), EPS);
        assertEquals(196.0, ObraSynergy.scaledDailyTax(80.0, 4, 3, bonuses), EPS);
        // Cap at 2500.0 even with huge residents/buildings or base tax
        assertEquals(2500.0, ObraSynergy.scaledDailyTax(80.0, 100, 50, bonuses), EPS);
        assertEquals(2500.0, ObraSynergy.scaledDailyTax(4000.0, 1, 1, TownBonuses.NONE), EPS);
        // Handles null bonuses and negative inputs safely
        assertEquals(50.0, ObraSynergy.scaledDailyTax(50.0, -5, -2, null), EPS);
    }

    @Test
    public void bonusOrderRewardScalesWithMarketAndGuardsEdgeCases() {
        assertEquals(0, ObraSynergy.bonusOrderReward(0, TownBonuses.NONE));
        assertEquals(0, ObraSynergy.bonusOrderReward(-10, TownBonuses.NONE));
        assertEquals(100, ObraSynergy.bonusOrderReward(100, TownBonuses.NONE));
        assertEquals(100, ObraSynergy.bonusOrderReward(100, null));

        TownBonuses market = ObraSynergy.compute(List.of(new WorkLevel("loja", 1)));
        // 1.0 + 0.25 + 0.02 = 1.27
        assertEquals(127, ObraSynergy.bonusOrderReward(100, market));
    }
}
