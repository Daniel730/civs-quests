package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraInspect.Kind;
import org.junit.Test;

import java.util.Arrays;
import java.util.function.IntBinaryOperator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ObraReliefTest {

    private static final int SIZE = 30;
    private static final IntBinaryOperator HILL = (x, z) -> 64 + Math.max(0, x) / 2;

    static ObraRelief.Land ground(IntBinaryOperator height) {
        return new ObraRelief.Land() {
            @Override
            public Kind at(int x, int y, int z) {
                return y <= height.applyAsInt(x, z) ? Kind.EARTH : Kind.AIR;
            }

            @Override
            public boolean soil(int x, int y, int z) {
                return y == height.applyAsInt(x, z);
            }

            @Override
            public int highest(int x, int z) {
                return height.applyAsInt(x, z);
            }
        };
    }

    private static ObraOriginal original() {
        return ObraOriginal.of(-SIZE, -SIZE, 2 * SIZE + 1, 2 * SIZE + 1, 40, (x, z) -> {
            String[] out = new String[HILL.applyAsInt(x, z) - 39];
            Arrays.fill(out, "stone");
            out[out.length - 1] = "grass_block";
            return out;
        });
    }

    private static ObraRelief.Result heal(ObraRelief.Land land) {
        return ObraRelief.heal(original(), land, -SIZE, -SIZE, SIZE, SIZE, c -> true);
    }

    @Test
    public void landAsItWasStays() {
        assertTrue(heal(ground(HILL)).blocks().isEmpty());
    }

    @Test
    public void aCutIsFilledAndAHeapGoes() {
        IntBinaryOperator damaged = (x, z) -> x >= 6 && x <= 14 && Math.abs(z) <= 5 ? 60
                : x >= -14 && x <= -6 && Math.abs(z) <= 5 ? 70 : HILL.applyAsInt(x, z);
        ObraRelief.Result healed = heal(ground(damaged));
        assertEquals("grass_block", healed.blocks().get(new Pos(10, HILL.applyAsInt(10, 0), 0)));
        assertEquals("stone", healed.blocks().get(new Pos(10, 63, 0)));
        assertEquals("air", healed.blocks().get(new Pos(-10, 70, 0)));
        assertEquals("air", healed.blocks().get(new Pos(-10, 65, 0)));
        assertNull(healed.blocks().get(new Pos(-10, 63, 0)));
    }

    @Test
    public void whatStandsInACutIsNotBuried() {
        IntBinaryOperator cut = (x, z) -> x >= 12 && x <= 28 && Math.abs(z) <= 10 ? 60 : HILL.applyAsInt(x, z);
        ObraRelief.Land bare = ground(cut);
        ObraRelief.Land land = new ObraRelief.Land() {
            private boolean house(int x, int y, int z) {
                return Math.abs(x - 20) <= 3 && Math.abs(z) <= 3 && y > 60 && y <= 66;
            }

            @Override
            public Kind at(int x, int y, int z) {
                return house(x, y, z) ? Kind.KEPT : bare.at(x, y, z);
            }

            @Override
            public boolean soil(int x, int y, int z) {
                return bare.soil(x, y, z);
            }

            @Override
            public int highest(int x, int z) {
                return house(x, 66, z) ? 66 : bare.highest(x, z);
            }
        };
        ObraRelief.Result healed = heal(land);
        assertTrue(healed.blocks().keySet().stream().noneMatch(p -> Math.abs(p.x() - 20) <= 3 && Math.abs(p.z()) <= 3));
        assertTrue(healed.heights().getOrDefault(ObraTerraform.columnKey(24, 0), 60) <= 61);
        assertTrue(healed.heights().get(ObraTerraform.columnKey(13, 0)) > 61);
    }
}
