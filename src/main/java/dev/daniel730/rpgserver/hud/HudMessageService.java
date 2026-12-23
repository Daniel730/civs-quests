package dev.daniel730.rpgserver.hud;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Short messages at the top of the screen. The action bar belongs to {@link HeartStackService}, which
 * redraws it all the time: anything else sent there flickers with the hearts.
 */
public final class HudMessageService implements Listener {

    private static final long STAY_TICKS = 50L;

    private final RpgServerPlugin plugin;
    private final Map<UUID, Message> messages = new HashMap<>();

    private record Message(Player player, BossBar bar, BukkitTask end) { }

    public HudMessageService(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    /** Shows the text for a moment. Calling again replaces it and starts the time over. */
    public void show(Player player, Component text) {
        if (plugin.getQaRecorder() != null) {
            plugin.getQaRecorder().notice(player, text);
        }
        Message last = messages.get(player.getUniqueId());
        BossBar bar;
        if (last == null) {
            bar = BossBar.bossBar(text, 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            player.showBossBar(bar);
        } else {
            last.end.cancel();
            bar = last.bar.name(text);
        }
        messages.put(player.getUniqueId(), new Message(player, bar, plugin.getServer().getScheduler()
                .runTaskLater(plugin, () -> clear(player), STAY_TICKS)));
    }

    public void clear(Player player) {
        Message last = messages.remove(player.getUniqueId());
        if (last != null) {
            last.end.cancel();
            last.player.hideBossBar(last.bar);
        }
    }

    public void stop() {
        new ArrayList<>(messages.values()).forEach(m -> clear(m.player));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clear(event.getPlayer());
    }
}
