package dev.daniel730.rpgserver.storage;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /trabalho: what the residents of the town do for it. */
public final class WorkCommand implements CommandExecutor, TabCompleter {

    private final VillageWorkService work;

    public WorkCommand(VillageWorkService work) {
        this.work = work;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Só dentro do jogo.");
            return true;
        }
        switch (args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT)) {
            case "ligar" -> work.turn(player, true);
            case "desligar" -> work.turn(player, false);
            case "fora" -> work.toggleBuilding(player);
            default -> work.status(player);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length != 1 ? List.of() : List.of("ligar", "desligar", "fora").stream()
                .filter(o -> o.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}
