package dev.daniel730.rpgserver.obra;

import java.util.List;

/** Pure wave, reward and cooldown math for town wall sieges. */
final class ObraSiegeMath {

    record WaveMob(String entityTypeName, int count, double healthMultiplier, boolean armored) {
    }

    record SiegeReward(int coins, int xpBonus, String bonusItem, int bonusAmount) {
    }

    static final int TOTAL_WAVES = 3;
    static final long COOLDOWN_MS = 6L * 3600L * 1000L;
    static final int TIMEOUT_SECONDS = 600;
    static final int MAX_COINS = 2000;

    private ObraSiegeMath() {
    }

    static List<WaveMob> waveSpec(int waveIndex, int defenderCount, boolean hasWall) {
        int scale = Math.clamp(defenderCount, 1, 4);
        double wallFactor = hasWall ? 1.15 : 1.0;
        return switch (waveIndex) {
            case 0 -> List.of(
                    new WaveMob("ZOMBIE", 3 + scale, round2(1.0 * wallFactor), false),
                    new WaveMob("SKELETON", 1 + scale, round2(1.0 * wallFactor), false)
            );
            case 1 -> List.of(
                    new WaveMob("ZOMBIE", 2 + scale, round2(1.2 * wallFactor), true),
                    new WaveMob("SKELETON", 2 + scale / 2, round2(1.1 * wallFactor), false),
                    new WaveMob("PILLAGER", 1 + scale / 2, round2(1.1 * wallFactor), false),
                    new WaveMob("SPIDER", scale, round2(1.0 * wallFactor), false)
            );
            case 2 -> List.of(
                    new WaveMob("VINDICATOR", 1 + scale, round2(1.25 * wallFactor), true),
                    new WaveMob("PILLAGER", 2 + scale / 2, round2(1.2 * wallFactor), false),
                    new WaveMob(hasWall ? "RAVAGER" : "WITHER_SKELETON", 1,
                            round2((1.5 + 0.35 * (scale - 1)) * wallFactor), true)
            );
            default -> List.of();
        };
    }

    static SiegeReward rewardFor(boolean hasWall, int defenderCount, int completedWorks) {
        int safeDefenders = Math.max(0, defenderCount);
        int safeWorks = Math.max(0, completedWorks);
        int coins = Math.min(MAX_COINS, 500 + (hasWall ? 250 : 0) + safeDefenders * 100 + safeWorks * 75);
        int xpBonus = 150 + (hasWall ? 100 : 0) + safeDefenders * 50 + safeWorks * 25;
        String bonusItem = hasWall ? "NETHERITE_SCRAP" : "GOLDEN_APPLE";
        int bonusAmount = hasWall ? 2 : 3;
        return new SiegeReward(coins, xpBonus, bonusItem, bonusAmount);
    }

    static boolean isCooldownActive(long lastEndMs, long nowMs) {
        return lastEndMs > 0 && nowMs - lastEndMs < COOLDOWN_MS;
    }

    static long remainingCooldownSeconds(long lastEndMs, long nowMs) {
        if (!isCooldownActive(lastEndMs, nowMs)) {
            return 0L;
        }
        long remainingMs = COOLDOWN_MS - (nowMs - lastEndMs);
        return Math.max(0L, (remainingMs + 999L) / 1000L);
    }

    static String formatDuration(long totalSeconds) {
        long safe = Math.max(0L, totalSeconds);
        long hours = safe / 3600L;
        long minutes = (safe % 3600L) / 60L;
        long seconds = safe % 60L;
        if (hours > 0) {
            return hours + "h " + minutes + "m";
        }
        if (minutes > 0) {
            return minutes + "m " + seconds + "s";
        }
        return seconds + "s";
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
