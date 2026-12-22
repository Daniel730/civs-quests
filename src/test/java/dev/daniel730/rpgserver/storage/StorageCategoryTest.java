package dev.daniel730.rpgserver.storage;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class StorageCategoryTest {

    @Test
    public void readsTheSignsPlayersAlreadyWrote() {
        assertEquals(StorageCategory.PLANTS, StorageCategory.fromSign("PLANTAS "));
        assertEquals(StorageCategory.ORES, StorageCategory.fromSign("MINERIOS"));
        assertEquals(StorageCategory.BUILDING, StorageCategory.fromSign("CONSTRUÇÕES"));
        assertEquals(StorageCategory.STONE, StorageCategory.fromSign("Pedra 2"));
    }

    @Test
    public void shopAndHouseSignsAreNotCategories() {
        assertNull(StorageCategory.fromSign("smokeshow 64 B 10:S 5 Pedra"));
        assertNull(StorageCategory.fromSign("Casa de morador de Gon"));
        assertNull(StorageCategory.fromSign(""));
    }

    @Test
    public void sortsCommonItems() {
        assertEquals(StorageCategory.WOOD, of("OAK_LOG"));
        assertEquals(StorageCategory.WOOD, of("CRIMSON_STEM"));
        assertEquals(StorageCategory.STONE, of("COBBLESTONE_STAIRS"));
        assertEquals(StorageCategory.EARTH, of("DIRT"));
        assertEquals(StorageCategory.EARTH, of("SAND"));
        assertEquals(StorageCategory.ORES, of("RAW_COPPER"));
        assertEquals(StorageCategory.ORES, of("DEEPSLATE_IRON_ORE"));
        assertEquals(StorageCategory.REDSTONE, of("REDSTONE"));
        assertEquals(StorageCategory.TOOLS, of("IRON_PICKAXE"));
        assertEquals(StorageCategory.TOOLS, of("CROSSBOW"));
        assertEquals(StorageCategory.MOBS, of("ROTTEN_FLESH"));
        assertEquals(StorageCategory.ANIMALS, of("WHITE_WOOL"));
        assertEquals(StorageCategory.PLANTS, of("WHEAT"));
        assertEquals(StorageCategory.PLANTS, of("CHERRY_LEAVES"));
        assertEquals(StorageCategory.BUILDING, of("GLOWSTONE"));
        assertEquals(StorageCategory.BUILDING, of("WHITE_CONCRETE"));
        assertEquals(StorageCategory.FOOD, StorageCategory.of("COOKED_BEEF", true, false));
        assertEquals(StorageCategory.OTHER, StorageCategory.of("BOOK", false, false));
    }

    private static StorageCategory of(String name) {
        return StorageCategory.of(name, false, true);
    }
}
