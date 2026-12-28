package dev.daniel730.rpgserver.obra;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ObraTerrainTest {

    @Test
    public void reliefReturnsDefaultWhenNoOpenNonWaterColumnsExist() {
        ObraTerrain terrain = new ObraTerrain(-5, -5, 11);
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                terrain.set(x, z, 58, 62, false); // underwater everywhere
            }
        }
        ObraTerrain.Relief wet = terrain.relief(0, 0, 5);
        assertEquals(new ObraTerrain.Relief(64, 64, 64, 64, 64, 0), wet);

        ObraTerrain blocked = new ObraTerrain(-5, -5, 11);
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                blocked.set(x, z, 70, 70, true); // occupied everywhere
            }
        }
        assertEquals(0, blocked.relief(0, 0, 5).samples());
        assertEquals(0, blocked.relief(0, 0, -1).samples());
    }

    @Test
    public void reliefComputesPercentilesAcrossOpenCircleOnly() {
        ObraTerrain terrain = new ObraTerrain(-10, -10, 21);
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                int y = 60 + (x + 10); // 60..80 gradient
                // Extreme spike outside radius 6 must be ignored
                if (x * x + z * z > 36) {
                    y = 200;
                }
                terrain.set(x, z, y, y, false);
            }
        }
        // Water column and taken column inside the circle must be ignored
        terrain.set(0, 0, 40, 65, false);
        terrain.set(1, 0, 120, 120, true);

        ObraTerrain.Relief r = terrain.relief(0, 0, 6);
        assertTrue("expected > 100 open samples in r=6 circle, got " + r.samples(), r.samples() > 100);
        assertEquals(64, r.minY());
        assertEquals(76, r.maxY());
        assertTrue("ordered percentiles expected: " + r,
                r.minY() <= r.p10() && r.p10() <= r.medianY() && r.medianY() <= r.p90() && r.p90() <= r.maxY());
        assertEquals(70, r.medianY());
    }
}
