package dev.daniel730.rpgserver.storage;

import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /baus: how the chests of the town are kept, and which ones stay out of it. */
public final class StorageCommand implements CommandExecutor, TabCompleter {

    private final VillageStorageService storage;

    public StorageCommand(VillageStorageService storage) {
        this.storage = storage;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Só dentro do jogo.");
            return true;
        }
        switch (args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT)) {
            case "ligar" -> storage.turnOn(player, args.length > 1 && args[1].equalsIgnoreCase("sim"));
            case "desligar" -> storage.turnOff(player);
            case "agora" -> storage.tidyAll(player);
            case "privado" -> storage.togglePrivate(player, chest(player, args));
            case "casa" -> storage.toggleHome(player, player.getTargetBlockExact(6));
            default -> storage.status(player);
        }
        return true;
    }

    private static Block chest(Player player, String[] args) {
        if (args.length < 4) {
            return player.getTargetBlockExact(6);
        }
        try {
            int x = Integer.parseInt(args[1]);
            int z = Integer.parseInt(args[3]);
            return player.getWorld().isChunkLoaded(x >> 4, z >> 4)
                    ? player.getWorld().getBlockAt(x, Integer.parseInt(args[2]), z) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length != 1 ? List.of()
                : List.of("ligar", "desligar", "agora", "privado", "casa").stream()
                .filter(o -> o.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}
