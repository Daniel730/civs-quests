package dev.daniel730.rpgserver.storage;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VillageWorkMathTest {

    @Test
    public void incomeMultiplierCombinesBuildingsLevelsAndCapsAt180() {
        assertEquals(1.0, VillageWorkMath.incomeMultiplier(0, 0, false, false, false, false, false), 1e-9);
        assertEquals(1.20, VillageWorkMath.incomeMultiplier(1, 0, true, false, false, false, false), 1e-9);
        assertEquals(1.15, VillageWorkMath.incomeMultiplier(1, 0, false, false, true, false, false), 1e-9);
        assertEquals(1.10, VillageWorkMath.incomeMultiplier(1, 0, false, false, false, true, false), 1e-9);
        assertEquals(1.05, VillageWorkMath.incomeMultiplier(1, 0, false, false, false, false, true), 1e-9);
        assertEquals(1.0, VillageWorkMath.incomeMultiplier(1, 0, false, true, false, false, false), 1e-9);
        assertEquals(1.30, VillageWorkMath.incomeMultiplier(0, 15, false, false, false, false, false), 1e-9);
        assertEquals(1.30, VillageWorkMath.incomeMultiplier(0, 50, false, false, false, false, false), 1e-9);
        assertEquals(1.0, VillageWorkMath.incomeMultiplier(0, -5, false, false, false, false, false), 1e-9);
        assertEquals(1.80, VillageWorkMath.incomeMultiplier(5, 25, true, true, true, true, true), 1e-9);
    }

    @Test
    public void saleMultiplierCombinesMarketLevelsAndCapsAt150() {
        assertEquals(1.0, VillageWorkMath.saleMultiplier(false, 0), 1e-9);
        assertEquals(1.25, VillageWorkMath.saleMultiplier(true, 0), 1e-9);
        assertEquals(1.20, VillageWorkMath.saleMultiplier(false, 10), 1e-9);
        assertEquals(1.25, VillageWorkMath.saleMultiplier(false, 30), 1e-9);
        assertEquals(1.0, VillageWorkMath.saleMultiplier(false, -3), 1e-9);
        assertEquals(1.50, VillageWorkMath.saleMultiplier(true, 20), 1e-9);
    }

    @Test
    public void dailyCapHandlesNormalAndInvalidInputs() {
        assertEquals(1800.0, VillageWorkMath.dailyCap(10, 180.0, 1.0), 1e-9);
        assertEquals(2700.0, VillageWorkMath.dailyCap(10, 180.0, 1.5), 1e-9);
        assertEquals(0.0, VillageWorkMath.dailyCap(0, 180.0, 1.5), 1e-9);
        assertEquals(0.0, VillageWorkMath.dailyCap(-2, 180.0, 1.5), 1e-9);
        assertEquals(0.0, VillageWorkMath.dailyCap(5, -10.0, 1.0), 1e-9);
        assertEquals(0.0, VillageWorkMath.dailyCap(5, Double.NaN, 1.0), 1e-9);
    }

    @Test
    public void splitSaleConservesCoinsAndClampsShare() {
        double[] normal = VillageWorkMath.splitSale(100.0, 0.30);
        assertEquals(70.0, normal[0], 1e-9);
        assertEquals(30.0, normal[1], 1e-9);
        assertEquals(100.0, normal[0] + normal[1], 1e-12);

        double[] clampedHigh = VillageWorkMath.splitSale(123.45, 0.95);
        assertEquals(61.725, clampedHigh[0], 1e-9);
        assertEquals(61.725, clampedHigh[1], 1e-9);
        assertEquals(123.45, clampedHigh[0] + clampedHigh[1], 1e-12);

        double[] clampedLow = VillageWorkMath.splitSale(80.0, -0.20);
        assertEquals(80.0, clampedLow[0], 1e-9);
        assertEquals(0.0, clampedLow[1], 1e-9);

        double[] zero = VillageWorkMath.splitSale(0.0, 0.30);
        assertEquals(0.0, zero[0], 1e-9);
        assertEquals(0.0, zero[1], 1e-9);

        double[] nan = VillageWorkMath.splitSale(50.0, Double.NaN);
        assertEquals(50.0, nan[0], 1e-9);
        assertEquals(0.0, nan[1], 1e-9);
    }
}
