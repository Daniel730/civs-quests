package dev.daniel730.rpgserver.village;

import dev.daniel730.rpgserver.gui.PlayerHubHolder.HubClick;
import dev.daniel730.rpgserver.hook.CivsHook;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.junit.Test;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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

    @Test
    public void wantedShowsCustomItemNameAndKeepsTranslationForVanillaItems() {
        Material coal = mock(Material.class);
        when(coal.translationKey()).thenReturn("item.minecraft.coal");
        List<Component> components = VillageTasks.wanted(List.of(
                new CivsHook.Wanted(Material.EMERALD, 16, "Jade"),
                new CivsHook.Wanted(coal, 8)
        ));
        assertEquals("Jade x16", PlainTextComponentSerializer.plainText().serialize(components.get(0)));
        assertFalse(components.get(0) instanceof TranslatableComponent);
        assertTrue(components.get(1) instanceof TranslatableComponent);
        assertEquals("item.minecraft.coal", ((TranslatableComponent) components.get(1)).key());
        assertEquals(" x8", PlainTextComponentSerializer.plainText().serialize(components.get(1).children().getFirst()));
    }

    @Test
    public void multiRecipeBlockersDoNotFalsePositiveWhenAnotherStockedRecipeCanRun() {
        // Recipe 0 is output-full, recipe 1 has room and power -> not full, powered.
        boolean[] ok = CivsHook.evaluateStockedBlockers(List.of(false, true), List.of(true, true));
        assertFalse(ok[0]);
        assertTrue(ok[1]);

        // Recipe 0 has room but no power, recipe 1 has room and power -> not full, powered.
        boolean[] ok2 = CivsHook.evaluateStockedBlockers(List.of(true, true), List.of(false, true));
        assertFalse(ok2[0]);
        assertTrue(ok2[1]);

        // All recipes output-full -> full.
        boolean[] full = CivsHook.evaluateStockedBlockers(List.of(false, false), List.of(true, true));
        assertTrue(full[0]);
        assertFalse(full[1]);

        // Recipe 0 full, recipe 1 has room but lacks power -> not full, not powered.
        boolean[] noPower = CivsHook.evaluateStockedBlockers(List.of(false, true), List.of(true, false));
        assertFalse(noPower[0]);
        assertFalse(noPower[1]);
    }

    @Test
    public void housingAlertLinksToNpcHousingShop() {
        VillageTask task = VillageTasks.town(new CivsHook.TownNeed("Benders", CivsHook.TownNeedKind.HOUSING, 16, 18));
        assertEquals(HubClick.civsMenu("shop?parent=npchousing"), task.open());
        assertEquals(List.of("Moradores: 16 de 18.", "Construa casas de NPC para aumentar habitação e moradores."),
                plain(task.lines()));
    }

    @Test
    public void categorizesCivsBuildingsForTrackerFilters() {
        assertEquals(CivsHook.BuildingCategory.HOUSING, CivsHook.categorize("npc_shack", List.of("npchousing")));
        assertEquals(CivsHook.BuildingCategory.HOUSING, CivsHook.categorize("barracks", List.of("utility")));
        assertEquals(CivsHook.BuildingCategory.SHOPS, CivsHook.categorize("jade_shop", List.of("shop")));
        assertEquals(CivsHook.BuildingCategory.SHOPS, CivsHook.categorize("bank", List.of()));
        assertEquals(CivsHook.BuildingCategory.FARMS, CivsHook.categorize("wheat_farm", List.of("farm")));
        assertEquals(CivsHook.BuildingCategory.FARMS, CivsHook.categorize("iron_mine", List.of("mine")));
        assertEquals(CivsHook.BuildingCategory.SERVICES, CivsHook.categorize("council_room", List.of("utility")));
        assertEquals(CivsHook.BuildingCategory.SERVICES, CivsHook.categorize("church", List.of("defense")));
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
