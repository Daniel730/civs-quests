package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraSiegeMath.SiegeReward;
import dev.daniel730.rpgserver.obra.ObraSiegeMath.WaveMob;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ObraSiegeMathTest {

    private static final double EPS = 1e-6;

    @Test
    public void waveSpecReturnsThreeEscalatingWavesAndEmptyForInvalid() {
        List<WaveMob> w0 = ObraSiegeMath.waveSpec(0, 1, false);
        List<WaveMob> w1 = ObraSiegeMath.waveSpec(1, 1, false);
        List<WaveMob> w2 = ObraSiegeMath.waveSpec(2, 1, false);

        assertEquals(3, ObraSiegeMath.TOTAL_WAVES);
        assertFalse(w0.isEmpty());
        assertFalse(w1.isEmpty());
        assertFalse(w2.isEmpty());
        assertTrue(w0.stream().anyMatch(m -> m.entityTypeName().equals("ZOMBIE")));
        assertTrue(w0.stream().anyMatch(m -> m.entityTypeName().equals("SKELETON")));
        assertTrue(w1.stream().anyMatch(WaveMob::armored));
        assertTrue(w2.stream().anyMatch(m -> m.entityTypeName().equals("VINDICATOR")));
        assertTrue(w2.stream().anyMatch(m -> m.entityTypeName().equals("WITHER_SKELETON")));
        assertTrue(ObraSiegeMath.waveSpec(3, 1, true).isEmpty());
        assertTrue(ObraSiegeMath.waveSpec(-1, 1, true).isEmpty());
    }

    @Test
    public void waveSpecScalesWithDefendersAndWall() {
        List<WaveMob> solo = ObraSiegeMath.waveSpec(0, 1, false);
        List<WaveMob> clampedLow = ObraSiegeMath.waveSpec(0, 0, false);
        List<WaveMob> squad = ObraSiegeMath.waveSpec(0, 4, false);
        List<WaveMob> clampedHigh = ObraSiegeMath.waveSpec(0, 10, false);

        assertEquals(solo, clampedLow);
        assertEquals(squad, clampedHigh);

        int soloCount = solo.stream().mapToInt(WaveMob::count).sum();
        int squadCount = squad.stream().mapToInt(WaveMob::count).sum();
        assertTrue(squadCount > soloCount);

        List<WaveMob> finalWithWall = ObraSiegeMath.waveSpec(2, 4, true);
        WaveMob boss = finalWithWall.stream()
                .filter(m -> m.entityTypeName().equals("RAVAGER"))
                .findFirst()
                .orElseThrow();
        assertTrue(boss.armored());
        assertTrue(boss.healthMultiplier() > 2.5);
        assertEquals(2.93, boss.healthMultiplier(), EPS);
    }

    @Test
    public void rewardForRespectsWallBonusAndCoinsCap() {
        SiegeReward noWall = ObraSiegeMath.rewardFor(false, 2, 1);
        assertEquals(500 + 200 + 75, noWall.coins());
        assertEquals("GOLDEN_APPLE", noWall.bonusItem());
        assertEquals(3, noWall.bonusAmount());
        assertTrue(noWall.xpBonus() > 0);

        SiegeReward withWall = ObraSiegeMath.rewardFor(true, 2, 1);
        assertEquals(500 + 250 + 200 + 75, withWall.coins());
        assertEquals("NETHERITE_SCRAP", withWall.bonusItem());
        assertEquals(2, withWall.bonusAmount());
        assertTrue(withWall.xpBonus() > noWall.xpBonus());

        SiegeReward capped = ObraSiegeMath.rewardFor(true, 20, 30);
        assertEquals(2000, capped.coins());
    }

    @Test
    public void cooldownChecksAndRemainingSecondsWork() {
        long start = 1_000_000L;
        assertFalse(ObraSiegeMath.isCooldownActive(0L, start));
        assertEquals(0L, ObraSiegeMath.remainingCooldownSeconds(0L, start));

        assertTrue(ObraSiegeMath.isCooldownActive(start, start));
        assertEquals(6L * 3600L, ObraSiegeMath.remainingCooldownSeconds(start, start));

        assertTrue(ObraSiegeMath.isCooldownActive(start, start + 1_500L));
        assertEquals(6L * 3600L - 1L, ObraSiegeMath.remainingCooldownSeconds(start, start + 1_500L));

        long atLimit = start + ObraSiegeMath.COOLDOWN_MS;
        assertFalse(ObraSiegeMath.isCooldownActive(start, atLimit));
        assertEquals(0L, ObraSiegeMath.remainingCooldownSeconds(start, atLimit));
    }

    @Test
    public void formatDurationFormatsHoursMinutesAndSeconds() {
        assertEquals("6h 0m", ObraSiegeMath.formatDuration(6L * 3600L));
        assertEquals("10m 0s", ObraSiegeMath.formatDuration(600L));
        assertEquals("45s", ObraSiegeMath.formatDuration(45L));
        assertEquals("0s", ObraSiegeMath.formatDuration(-5L));
    }
}
