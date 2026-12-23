package dev.daniel730.rpgserver.tracker;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Color;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class WaypointTrackerRelogTest {

    @Test
    public void trackingSurvivesQuitAndRestoresBossBarOnJoin() {
        RpgServerPlugin plugin = mock(RpgServerPlugin.class);
        WaypointTrackerService service = new WaypointTrackerService(plugin);
        World world = mock(World.class);
        Player player = mock(Player.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new org.bukkit.Location(world, 0, 64, 0));
        when(plugin.getLightModeService()).thenReturn(mock(dev.daniel730.rpgserver.light.LightModeService.class));

        TrackRequest req = new TrackRequest("world", 30, 64, 0, Color.ORANGE, "Meteoro");
        service.track(player, req, world);
        verify(player, times(1)).showBossBar(any(BossBar.class));

        PlayerQuitEvent quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(player);
        service.onQuit(quit);
        verify(player, times(1)).hideBossBar(any(BossBar.class));

        PlayerJoinEvent join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(player);
        service.onJoin(join);
        verify(player, times(2)).showBossBar(any(BossBar.class));

        assertEquals("Meteoro", service.cancel(player));
        assertNull(service.cancel(player));
    }
}
