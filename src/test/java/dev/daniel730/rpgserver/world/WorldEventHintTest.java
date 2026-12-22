package dev.daniel730.rpgserver.world;

import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class WorldEventHintTest {

    private final World world = mock(World.class);
    private final Location chest = new Location(world, 1936, 104, -1931);

    @Test
    public void theTextMayBeVagueOrExact() {
        assertEquals("perto de X 1920, Z -1920", WorldEventService.hint(chest, 40));
        assertEquals("em X 1936, Y 104, Z -1931", WorldEventService.hint(chest, 0));
    }

    @Test
    public void theButtonLeadsToTheChestItself() {
        when(world.getKey()).thenReturn(NamespacedKey.minecraft("overworld"));

        String message = GsonComponentSerializer.gson()
                .serialize(WorldEventService.tracked(WorldEventService.Type.TREASURE, "§eUm baú", chest));

        assertTrue(message, message.contains("/rastrear minecraft:overworld 1936 104 -1931 #ffff00 Baú do tesouro"));
    }
}
