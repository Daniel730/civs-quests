package dev.daniel730.rpgserver.discovery;

import org.bukkit.World;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MinecraftPoiServiceTest {

    @Test
    public void groupsStructureVariantsIntoSinglePoiIds() {
        assertEquals("village", MinecraftPoiService.mapStructureKey("minecraft:village_plains"));
        assertEquals("village", MinecraftPoiService.mapStructureKey("village_taiga"));
        assertEquals("village", MinecraftPoiService.mapStructureKey("village_snowy"));
        assertEquals("ruined_portal", MinecraftPoiService.mapStructureKey("ruined_portal_ocean"));
        assertEquals("ruined_portal", MinecraftPoiService.mapStructureKey("minecraft:ruined_portal"));
        assertEquals("shipwreck", MinecraftPoiService.mapStructureKey("shipwreck_beached"));
        assertEquals("trial_chambers", MinecraftPoiService.mapStructureKey("minecraft:trial_chambers"));
        assertEquals("bastion_remnant", MinecraftPoiService.mapStructureKey("bastion_remnant"));
        assertEquals("end_city", MinecraftPoiService.mapStructureKey("end_city"));
        assertNull(MinecraftPoiService.mapStructureKey("unknown_structure"));
    }

    @Test
    public void filtersCatalogByDimension() {
        List<String> overworld = MinecraftPoiService.catalogFor(World.Environment.NORMAL)
                .stream().map(MinecraftPoiService.StructurePoi::id).toList();
        List<String> nether = MinecraftPoiService.catalogFor(World.Environment.NETHER)
                .stream().map(MinecraftPoiService.StructurePoi::id).toList();
        List<String> end = MinecraftPoiService.catalogFor(World.Environment.THE_END)
                .stream().map(MinecraftPoiService.StructurePoi::id).toList();

        assertTrue(overworld.contains("village"));
        assertTrue(overworld.contains("trial_chambers"));
        assertFalse(overworld.contains("fortress"));
        assertEquals(List.of("fortress", "bastion_remnant"), nether);
        assertEquals(List.of("end_city"), end);
    }

    @Test
    public void bucketsLocateCacheKeysBy512Blocks() {
        assertEquals(
                MinecraftPoiService.cacheKey("world", 0, 0, "village"),
                MinecraftPoiService.cacheKey("world", 511, 511, "village"));
        assertNotEquals(
                MinecraftPoiService.cacheKey("world", 511, 0, "village"),
                MinecraftPoiService.cacheKey("world", 512, 0, "village"));
        assertNotEquals(
                MinecraftPoiService.cacheKey("world", 0, 0, "village"),
                MinecraftPoiService.cacheKey("world", -1, 0, "village"));
    }
}
