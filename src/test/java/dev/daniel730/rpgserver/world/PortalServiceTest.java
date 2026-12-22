package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.world.PortalService.Area;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PortalServiceTest {

    @Test
    public void cornersCanComeInAnyOrder() {
        assertEquals(Area.parse("world,1,64,-10,3,66,-8"), Area.parse("world, 3,66,-8, 1,64,-10"));
    }

    @Test
    public void areaIncludesBothCornersAndNothingElse() {
        Area area = Area.parse("world,2154,64,-1858,2154,65,-1858");
        assertTrue(area.contains("world", 2154, 64, -1858));
        assertTrue(area.contains("world", 2154, 65, -1858));
        assertFalse(area.contains("world", 2154, 66, -1858));
        assertFalse(area.contains("world", 2154, 64, -1857));
        assertFalse(area.contains("world_nether", 2154, 64, -1858));
    }

    @Test
    public void malformedAreasAreRejected() {
        assertNull(Area.parse(null));
        assertNull(Area.parse(""));
        assertNull(Area.parse("world,1,2,3"));
        assertNull(Area.parse("world,1,2,3,4,5,x"));
        assertNull(Area.parse(",1,2,3,4,5,6"));
    }
}
