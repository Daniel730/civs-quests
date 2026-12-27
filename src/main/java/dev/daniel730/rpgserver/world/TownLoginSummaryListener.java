package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.List;

/** Sends the player a short summary of their village production shortly after login. */
public final class TownLoginSummaryListener implements Listener {

    private final RpgServerPlugin plugin;

    public TownLoginSummaryListener(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || plugin.getVillageWorkService() == null) {
                return;
            }
            List<String> lines = plugin.getVillageWorkService().loginSummary(player);
            if (lines == null || lines.isEmpty()) {
                return;
            }
            player.sendMessage("§6⚒ Resumo da sua vila");
            for (String line : lines) {
                player.sendMessage(line);
            }
            player.sendMessage(Component.text("[Abrir Lucro da Vila]", NamedTextColor.AQUA, TextDecoration.UNDERLINED)
                    .clickEvent(ClickEvent.runCommand("/rpg lucro"))
                    .hoverEvent(HoverEvent.showText(Component.text("Abrir o Lucro da Vila (/rpg lucro)"))));
        }, 100L);
    }
}
