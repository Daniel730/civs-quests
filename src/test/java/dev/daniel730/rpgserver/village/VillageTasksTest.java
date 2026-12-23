package dev.daniel730.rpgserver.village;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.Test;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class VillageTasksTest {

    // Fields, because Location only keeps a weak reference to its world: a collected mock counts as unloaded.
    private final World world = mock(World.class);
    private final World otherWorld = mock(World.class);

    @Test
    public void listsUrgentKindsFirstAndThenTheClosest() {
        VillageTask crate = task(VillageTask.Kind.CRATE, "caixa", null);
        VillageTask far = task(VillageTask.Kind.STOPPED, "longe", new Location(world, 90, 64, 0));
        VillageTask near = task(VillageTask.Kind.STOPPED, "perto", new Location(world, 5, 64, 0));
        VillageTask elsewhere = task(VillageTask.Kind.STOPPED, "outro mundo", new Location(otherWorld, 0, 64, 0));
        VillageTask broken = task(VillageTask.Kind.BROKEN, "quebrada", new Location(world, 500, 64, 0));

        assertEquals(List.of(broken, near, far, elsewhere, crate), Stream.of(crate, elsewhere, far, near, broken)
                .sorted(VillageTask.order(new Location(world, 0, 64, 0))).toList());
    }

    @Test
    public void longListsSayHowManyWereLeftOut() {
        List<String> lines = plain(VillageTasks.list("Falta:", names(8)));
        assertEquals(6, lines.size());
        assertEquals("e mais 4", lines.getLast());
        assertEquals(6, VillageTasks.list("Falta:", names(5)).size());
        assertTrue(VillageTasks.list("Falta:", List.of()).isEmpty());
    }

    private static List<Component> names(int amount) {
        return IntStream.range(0, amount).mapToObj(i -> (Component) Component.text("item " + i)).toList();
    }

    private static List<String> plain(List<Component> lines) {
        return lines.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
    }

    private static VillageTask task(VillageTask.Kind kind, String title, Location at) {
        return new VillageTask(kind, null, title, List.of(), null, null, at);
    }
}
