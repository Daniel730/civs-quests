package dev.daniel730.rpgserver.command;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;

/** {@code /plantas}: the player's store of Civs blueprints. {@code guardar} puts in it the ones they carry. */
public final class BlueprintsCommand implements TabExecutor {

    private static final String STORE = "guardar";

    private final RpgServerPlugin plugin;

    public BlueprintsCommand(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Só jogadores têm plantas.");
            return true;
        }
        if (args.length > 0 && !STORE.equalsIgnoreCase(args[0])) {
            return false;
        }
        if (!plugin.getCivsHook().isEnabled()) {
            player.sendMessage("§eO Civs não está ligado agora.");
        } else if (args.length > 0) {
            player.performCommand("cv plantas " + STORE);
        } else {
            plugin.getCivsHook().openMenu(player, "blueprints");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return args.length == 1 && STORE.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))
                ? List.of(STORE) : List.of();
    }
}
