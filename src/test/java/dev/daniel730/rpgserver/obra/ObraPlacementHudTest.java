package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hud.HudMessageService;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import dev.daniel730.rpgserver.testutil.BukkitTestSupport;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The hearts own the action bar, so the placement hint must stay out of it and say how to give up. */
public class ObraPlacementHudTest {

    private final Player player = mock(Player.class);
    private final ItemStack hand = mock(ItemStack.class);
    private final ObraPlacement.Controls controls = mock(ObraPlacement.Controls.class);
    private ObraPlacement placement;
    private Runnable tick;

    @Before
    public void startPlacing() {
        BukkitTestSupport.install();
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(Bukkit.getServer().getScheduler()).thenReturn(scheduler);
        when(scheduler.runTaskTimer(any(), any(Runnable.class), anyLong(), anyLong())).thenReturn(mock(BukkitTask.class));
        when(scheduler.runTaskLater(any(), any(Runnable.class), anyLong())).thenReturn(mock(BukkitTask.class));

        Server server = Bukkit.getServer();
        RpgServerPlugin plugin = mock(RpgServerPlugin.class);
        when(plugin.getServer()).thenReturn(server);
        HudMessageService hud = new HudMessageService(plugin);
        when(plugin.getHudMessageService()).thenReturn(hud);

        World world = mock(World.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(world);
        when(player.isOnline()).thenReturn(true);
        when(player.getLocation()).thenAnswer(i -> new Location(world, 0, 64, 0));
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(hand);

        Spot spot = new Spot(0, 64, 0, 0);
        ObraTerrain terrain = mock(ObraTerrain.class);
        when(terrain.fit(anyInt(), anyInt(), anyInt(), anyInt())).thenReturn(new ObraTerrain.Fit(63, 0, 0, 0));
        ObraShape shape = mock(ObraShape.class);
        when(shape.rect(any())).thenReturn(new ObraShape.Rect(-2, -2, 2, 2));
        when(shape.placed(any(), any())).thenReturn(List.of());
        placement = new ObraPlacement(plugin);
        placement.start(player, new ObraPlacement.Request("Casa", shape, s -> s,
                new ObraPlacement.Area(terrain, 0, 0, 50, 3, "fora"), List.of(spot), 0, null, controls));
        ArgumentCaptor<Runnable> run = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTaskTimer(any(), run.capture(), anyLong(), anyLong());
        tick = run.getValue();
    }

    private String hint() {
        for (int i = 0; i < 12; i++) {
            tick.run();
        }
        ArgumentCaptor<BossBar> bar = ArgumentCaptor.forClass(BossBar.class);
        verify(player, times(1)).showBossBar(bar.capture());
        verify(player, never()).sendActionBar(any(Component.class));
        return ((TextComponent) bar.getValue().name()).content();
    }

    @Test
    public void hintStaysOnOneBarAndNamesTheKeys() {
        String hint = hint();
        assertTrue(hint, hint.contains("§eF§7 constrói"));
        assertTrue(hint, hint.contains("§eQ§7 cancela"));
    }

    @Test
    public void emptyHandIsToldTheClickThatWorks() {
        when(hand.isEmpty()).thenReturn(true);
        String hint = hint();
        assertTrue(hint, hint.contains("Agachar + clique esquerdo§7 cancela"));
    }

    @Test
    public void droppingCancelsKeepsTheItemAndHidesTheHint() {
        hint();
        PlayerDropItemEvent drop = new PlayerDropItemEvent(player, mock(Item.class));
        placement.onDrop(drop);
        assertTrue(drop.isCancelled());
        assertFalse(placement.active(player));
        verify(controls).cancelled();
        verify(player).hideBossBar(any(BossBar.class));

        PlayerDropItemEvent later = new PlayerDropItemEvent(player, mock(Item.class));
        placement.onDrop(later);
        assertFalse("without a placement Q drops as always", later.isCancelled());
    }
}
