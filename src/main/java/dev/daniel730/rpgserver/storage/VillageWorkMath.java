package dev.daniel730.rpgserver.storage;

/** Pure math helpers for village work multipliers, daily caps and sale splits (no Bukkit dependency). */
public final class VillageWorkMath {

    private static final double MAX_INCOME_MULTIPLIER = 1.80;
    private static final double MAX_SALE_MULTIPLIER = 1.50;
    private static final double MAX_DIVIDEND_SHARE = 0.50;

    private VillageWorkMath() {
    }

    public static double incomeMultiplier(int completedWorks, int totalLevels, boolean hasCastle,
                                          boolean hasMarket, boolean hasKitchen, boolean hasDojo, boolean hasWall) {
        double mult = 1.0;
        if (hasCastle) {
            mult += 0.20;
        }
        if (hasKitchen) {
            mult += 0.15;
        }
        if (hasDojo) {
            mult += 0.10;
        }
        if (hasWall) {
            mult += 0.05;
        }
        mult += Math.min(0.30, Math.max(0, totalLevels) * 0.02);
        return Math.min(MAX_INCOME_MULTIPLIER, mult);
    }

    public static double saleMultiplier(boolean hasMarket, int totalLevels) {
        double mult = 1.0;
        if (hasMarket) {
            mult += 0.25;
        }
        mult += Math.min(0.25, Math.max(0, totalLevels) * 0.02);
        return Math.min(MAX_SALE_MULTIPLIER, mult);
    }

    public static double dailyCap(int workers, double coinsPerWorker, double incomeMult) {
        if (workers <= 0 || !Double.isFinite(coinsPerWorker) || !Double.isFinite(incomeMult)) {
            return 0.0;
        }
        return Math.max(0.0, workers * coinsPerWorker * incomeMult);
    }

    /** Splits a sale into {@code {ownerDirect, treasuryDividend}} without inflating total coins. */
    public static double[] splitSale(double totalCoins, double dividendShare) {
        if (totalCoins <= 0.0 || !Double.isFinite(totalCoins)) {
            return new double[]{0.0, 0.0};
        }
        double share = Double.isFinite(dividendShare)
                ? Math.max(0.0, Math.min(MAX_DIVIDEND_SHARE, dividendShare))
                : 0.0;
        double treasuryDividend = totalCoins * share;
        double ownerDirect = Math.max(0.0, totalCoins - treasuryDividend);
        return new double[]{ownerDirect, treasuryDividend};
    }
}
