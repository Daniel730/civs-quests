package dev.daniel730.rpgserver.music;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TavernMusicServiceTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void waitsForThePackAndStartsOverWhenAnotherPackLoads() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                music:
                  resource-pack:
                    url: "https://example.com/pack.zip"
                    sha1: "2106ed67894d48ec60e509fa4a903b3bfb3c60fe"
                  zones:
                    taverna:
                      world: world
                      x: 0
                      y: 64
                      z: 0
                      tracks:
                        - sound: "taverna.a"
                """);
        RpgServerPlugin plugin = mock(RpgServerPlugin.class);
        when(plugin.getConfig()).thenReturn(yaml);
        when(plugin.getDataFolder()).thenReturn(folder.getRoot());
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenReturn(new Location(world, 5, 64, 0));
        BukkitScheduler scheduler = mock(BukkitScheduler.class);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player));
            TavernMusicService service = new TavernMusicService(plugin);
            service.start();
            ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskTimer(eq(plugin), tick.capture(), anyLong(), anyLong());

            tick.getValue().run();
            verifyPlayed(player, 0);

            service.onPackStatus(loaded(player, TavernMusicService.PACK_ID));
            tick.getValue().run();
            tick.getValue().run();
            verifyPlayed(player, 1);

            service.onPackStatus(loaded(player, UUID.randomUUID()));
            tick.getValue().run();
            verifyPlayed(player, 2);
        }
    }

    private static PlayerResourcePackStatusEvent loaded(Player player, UUID pack) {
        return new PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED);
    }

    private static void verifyPlayed(Player player, int count) {
        verify(player, times(count)).playSound(any(Location.class), anyString(),
                eq(SoundCategory.RECORDS), anyFloat(), anyFloat());
    }
}
