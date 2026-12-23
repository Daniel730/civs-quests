package dev.daniel730.rpgserver.tracker;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TrackRequestTest {

    /** A Location only holds its world weakly, so without this the mock may be gone before it is asked for. */
    private static final List<World> WORLDS = new ArrayList<>();

    private static World world() {
        World world = mock(World.class);
        WORLDS.add(world);
        when(world.getKey()).thenReturn(NamespacedKey.minecraft("overworld"));
        return world;
    }

    private static TrackRequest parse(String line) {
        return TrackRequest.parse(line.split(" "));
    }

    private static String commandOf(Component component) {
        ClickEvent click = component.clickEvent();
        if (click != null) {
            assertEquals(ClickEvent.Action.RUN_COMMAND, click.action());
            return ((ClickEvent.Payload.Text) click.payload()).value();
        }
        return component.children().stream().map(TrackRequestTest::commandOf).filter(c -> c != null)
                .findFirst().orElse(null);
    }

    private static TrackRequest click(Component button) {
        String command = commandOf(button);
        assertNotNull(command);
        assertTrue(command, command.startsWith("/rastrear "));
        String[] words = command.split(" ");
        return TrackRequest.parse(Arrays.copyOfRange(words, 1, words.length));
    }

    @Test
    public void clickingTheButtonAsksForTheSamePlace() {
        TrackRequest request = click(WaypointTrackerService.trackButton("Baú do tesouro",
                new Location(world(), -120, 71, 340), Color.YELLOW));

        assertEquals(new TrackRequest("minecraft:overworld", -120, 71, 340, Color.YELLOW, "Baú do tesouro"), request);
    }

    @Test
    public void theButtonReadsRastrear() {
        assertEquals(" [Rastrear]", PlainTextComponentSerializer.plainText()
                .serialize(WaypointTrackerService.trackButton("Meteoro", new Location(world(), 1, 2, 3))));
    }

    @Test
    public void aPlaceOfUnknownHeightKeepsItUnknown() {
        TrackRequest request = click(WaypointTrackerService.trackButton("Meteoro",
                new Location(world(), 100, Double.NaN, 50)));

        assertTrue(Double.isNaN(request.y()));
        assertEquals(50, request.z(), 0);
    }

    @Test
    public void labelsCannotCarryColoursOrFloodTheScreen() {
        assertEquals("Vila", parse("world 1 2 3 §cVi§lla").label());
        assertEquals(TrackRequest.MAX_LABEL, parse("world 1 2 3 " + "a".repeat(200)).label().length());
    }

    @Test
    public void playersMayTypeOnlyTheCoordinates() {
        assertEquals(new TrackRequest(null, 10, 64, -20.5, TrackRequest.DEFAULT_COLOR, "X 10, Z -21"),
                parse("10 64 -20.5"));
        assertEquals("minha casa", parse("10 ~ 20 minha casa").label());
    }

    @Test
    public void refusesWhatIsNotAPlace() {
        for (String line : new String[] {"", "world", "world 1 2", "1 2", "world a 2 3", "world NaN 2 3",
                "world 1 2 Infinity", "world 1 2 99999999", "world ~ 2 3", "world 1 1e300 3"}) {
            assertNull(line, parse(line));
        }
    }
}
