package dev.daniel730.rpgserver.obra;

import java.util.Collection;
import java.util.Locale;

/** Pure synergy calculations connecting completed village works to economy and daily rewards. */
public final class ObraSynergy {

    public static final double MAX_INCOME_MULTIPLIER = 1.80;
    public static final double MAX_SALE_MULTIPLIER = 1.50;
    public static final double MAX_DAILY_TAX = 2500.0;

    public record WorkLevel(String category, int level) {
    }

    public static ObraService.TownBonuses compute(Collection<WorkLevel> works) {
        if (works == null || works.isEmpty()) {
            return ObraService.TownBonuses.NONE;
        }
        int completedWorks = 0;
        int totalLevels = 0;
        boolean hasCastle = false;
        boolean hasMarket = false;
        boolean hasKitchen = false;
        boolean hasDojo = false;
        boolean hasWall = false;

        for (WorkLevel work : works) {
            if (work == null || work.level() < 1) {
                continue;
            }
            completedWorks++;
            totalLevels += work.level();
            String category = work.category() == null ? "" : work.category().trim().toLowerCase(Locale.ROOT);
            switch (category) {
                case "castelo" -> hasCastle = true;
                case "loja" -> hasMarket = true;
                case "cozinha" -> hasKitchen = true;
                case "treino" -> hasDojo = true;
                case "muralha" -> hasWall = true;
                default -> {
                    // monumentos e outras categorias contam em completedWorks e totalLevels
                }
            }
        }

        if (completedWorks == 0) {
            return ObraService.TownBonuses.NONE;
        }

        double incomeMultiplier = Math.min(MAX_INCOME_MULTIPLIER,
                1.0
                        + (hasCastle ? 0.20 : 0.0)
                        + (hasKitchen ? 0.15 : 0.0)
                        + (hasDojo ? 0.10 : 0.0)
                        + (hasWall ? 0.05 : 0.0)
                        + Math.min(0.30, totalLevels * 0.02));

        double saleMultiplier = Math.min(MAX_SALE_MULTIPLIER,
                1.0
                        + (hasMarket ? 0.25 : 0.0)
                        + Math.min(0.25, totalLevels * 0.02));

        return new ObraService.TownBonuses(
                completedWorks,
                totalLevels,
                hasCastle,
                hasMarket,
                hasKitchen,
                hasDojo,
                hasWall,
                incomeMultiplier,
                saleMultiplier,
                completedWorks
        );
    }

    public static double scaledDailyTax(double baseTax, int residents, int activeBuildings,
                                        ObraService.TownBonuses bonuses) {
        double safeBase = Math.max(0.0, baseTax);
        int safeResidents = Math.max(0, residents);
        int safeBuildings = Math.max(0, activeBuildings);
        ObraService.TownBonuses safeBonuses = bonuses == null ? ObraService.TownBonuses.NONE : bonuses;
        double scaled = (safeResidents * 25.0 + safeBuildings * 10.0) * safeBonuses.incomeMultiplier();
        return Math.min(MAX_DAILY_TAX, Math.round(Math.max(safeBase, scaled)));
    }

    public static int bonusOrderReward(int baseCoins, ObraService.TownBonuses bonuses) {
        if (baseCoins <= 0) {
            return 0;
        }
        ObraService.TownBonuses safeBonuses = bonuses == null ? ObraService.TownBonuses.NONE : bonuses;
        return Math.max(baseCoins, (int) Math.round(baseCoins * safeBonuses.saleMultiplier()));
    }
}
