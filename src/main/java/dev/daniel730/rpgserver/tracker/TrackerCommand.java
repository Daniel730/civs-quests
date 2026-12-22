package dev.daniel730.rpgserver.tracker;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /rastrear: what the [Rastrear] buttons run. Players can also type coordinates a friend told them. */
public final class TrackerCommand implements CommandExecutor, TabCompleter {

    private static final String STOP = "parar";

    private final WaypointTrackerService tracker;

    public TrackerCommand(WaypointTrackerService tracker) {
        this.tracker = tracker;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Só jogadores podem usar /rastrear.");
            return true;
        }
        if (args.length == 1 && List.of(STOP, "off", "stop").contains(args[0].toLowerCase(Locale.ROOT))) {
            String place = tracker.cancel(player);
            player.sendMessage(place == null ? "§7Você não está rastreando nada."
                    : "§eRastreio de §f" + place + " §edesligado.");
            return true;
        }
        TrackRequest request = TrackRequest.parse(args);
        if (request == null) {
            player.sendMessage("§7Uso: /rastrear <x> <y|~> <z> [nome], ou /rastrear parar. "
                    + "Os eventos em /mundo têm um botão [Rastrear].");
            return true;
        }
        World world = request.world() == null ? player.getWorld() : world(request.world());
        if (world == null) {
            player.sendMessage("§cEsse mundo não existe.");
            return true;
        }
        tracker.track(player, request, world);
        return true;
    }

    private static World world(String raw) {
        NamespacedKey key = NamespacedKey.fromString(raw);
        World world = key == null ? null : Bukkit.getWorld(key);
        return world != null ? world : Bukkit.getWorld(raw);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length == 1 && STOP.startsWith(args[0].toLowerCase(Locale.ROOT)) ? List.of(STOP) : List.of();
    }
}
