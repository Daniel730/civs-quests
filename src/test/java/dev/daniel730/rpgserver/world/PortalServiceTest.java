package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.world.LobbyPortalGallery.Entry;
import dev.daniel730.rpgserver.world.PortalService.Area;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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

    @Test
    public void gallerySlotsExtendEastWithoutOverlappingExistingRoom() {
        assertEquals(0, LobbyPortalGallery.moduleIndex(0));
        assertEquals(0, LobbyPortalGallery.moduleIndex(1));
        assertEquals(1, LobbyPortalGallery.moduleIndex(2));
        assertTrue(LobbyPortalGallery.isNorthBay(0));
        assertFalse(LobbyPortalGallery.isNorthBay(1));
        assertEquals(2163, LobbyPortalGallery.archX(0));
        assertEquals(2163, LobbyPortalGallery.archX(1));
        assertEquals(2167, LobbyPortalGallery.archX(2));
        assertTrue(LobbyPortalGallery.archX(0) > LobbyPortalGallery.DOOR_X);

        Area north0 = LobbyPortalGallery.slotArea(0);
        Area south0 = LobbyPortalGallery.slotArea(1);
        assertTrue(north0.contains("world", 2163, 64, -1858));
        assertTrue(north0.contains("world", 2163, 65, -1858));
        assertFalse(north0.contains("world", 2163, 64, -1850));
        assertTrue(south0.contains("world", 2163, 64, -1850));
        assertNotEquals(LobbyPortalGallery.paletteFor(0).id(), LobbyPortalGallery.paletteFor(1).id());
        assertEquals(LobbyPortalGallery.paletteFor(0).id(),
                LobbyPortalGallery.paletteFor(LobbyPortalGallery.PALETTES.size()).id());
    }

    @Test
    public void plannerSkipsManualAndExistingTownsAndAssignsSequentialSlots() {
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        List<CivsHook.TownSnapshot> towns = List.of(
                new CivsHook.TownSnapshot("Kingdomshow", new Location(world, 2035.5, 69.5, -2005.5), 80, Set.of()),
                new CivsHook.TownSnapshot("Benders", new Location(world, -232.5, 64.5, -3657.5), 80, Set.of()),
                new CivsHook.TownSnapshot("Reis_world", new Location(world, -603.5, 70.5, -3662.5), 80, Set.of()),
                new CivsHook.TownSnapshot("Kings", new Location(world, 52.5, 65.5, -3361.5), 80, Set.of())
        );
        Map<String, Entry> existing = new LinkedHashMap<>();
        List<Entry> added = LobbyPortalGallery.planNewEntries(towns, Set.of("kingdomshow", "benders"), existing);
        assertEquals(2, added.size());
        assertEquals(0, added.get(0).slot());
        assertEquals("Reis_world", added.get(0).town());
        assertEquals(1, added.get(1).slot());
        assertEquals("Kings", added.get(1).town());
        assertTrue(LobbyPortalGallery.planNewEntries(towns, Set.of("kingdomshow", "benders"), existing).isEmpty());
    }
}
