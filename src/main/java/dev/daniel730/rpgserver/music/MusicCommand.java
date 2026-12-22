package dev.daniel730.rpgserver.music;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

public final class MusicCommand implements CommandExecutor, TabCompleter {

    private final RpgServerPlugin plugin;
    private final TavernMusicService service;

    public MusicCommand(RpgServerPlugin plugin, TavernMusicService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Use este comando dentro do jogo.");
            return true;
        }
        String sub = args.length == 0 ? "toggle" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "toggle" -> {
                boolean muted = service.toggle(player);
                plugin.getMessageUtil().send(player, muted
                        ? "<gray>Música desligada só para você. Use </gray><yellow>/musica on</yellow><gray> para ligar.</gray>"
                        : "<green>Música ligada!</green> <gray>Aproxime-se da taverna para ouvir.</gray>");
            }
            case "on", "ligar" -> {
                service.setMuted(player, false);
                plugin.getMessageUtil().send(player,
                        "<green>Música ligada!</green> <gray>Aproxime-se da taverna para ouvir.</gray>");
            }
            case "off", "desligar" -> {
                service.setMuted(player, true);
                plugin.getMessageUtil().send(player,
                        "<gray>Música desligada só para você.</gray>");
            }
            case "pack", "pacote" -> {
                if (service.sendPack(player)) {
                    plugin.getMessageUtil().send(player,
                            "<yellow>Reenviando o pacote opcional de músicas da taverna...</yellow>");
                } else {
                    plugin.getMessageUtil().send(player,
                            "<red>Pacote de músicas não está configurado ou está desativado.</red>");
                }
            }
            case "status" -> {
                boolean muted = service.isMuted(player.getUniqueId());
                String track = service.currentTrack(player.getUniqueId())
                        .map(t -> t.title() + " (" + t.genre() + ")")
                        .orElse("nenhuma faixa agora");
                plugin.getMessageUtil().send(player,
                        "<gold>Música:</gold> " + (muted ? "<red>desligada</red>" : "<green>ligada</green>")
                                + " <gray>• Tocando:</gray> <white>" + track + "</white>");
            }
            case "admin" -> handleAdmin(player, args);
            default -> plugin.getMessageUtil().send(player,
                    "<yellow>Uso:</yellow> <white>/musica [on|off|status|pack]</white>");
        }
        return true;
    }

    private void handleAdmin(Player player, String[] args) {
        if (!player.hasPermission("rpg.admin")) {
            plugin.getMessageUtil().send(player, "<red>Sem permissão.</red>");
            return;
        }
        if (args.length >= 2 && "aqui".equalsIgnoreCase(args[1])) {
            String zoneId = args.length >= 3 ? args[2] : "taverna";
            if (service.moveZoneTo(zoneId, player.getLocation())) {
                plugin.getMessageUtil().send(player,
                        "<green>Zona de música '" + zoneId + "' movida para a sua posição atual.</green>");
            } else {
                plugin.getMessageUtil().send(player,
                        "<red>Zona '" + zoneId + "' não encontrada em config.yml (music.zones).</red>");
            }
            return;
        }
        plugin.getMessageUtil().send(player,
                "<yellow>Uso admin:</yellow> <white>/musica admin aqui [zona]</white>");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> base = sender.hasPermission("rpg.admin")
                    ? List.of("on", "off", "status", "pack", "admin")
                    : List.of("on", "off", "status", "pack");
            return base.stream().filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        if (args.length == 2 && "admin".equalsIgnoreCase(args[0]) && sender.hasPermission("rpg.admin")) {
            return List.of("aqui");
        }
        if (args.length == 3 && "admin".equalsIgnoreCase(args[0]) && "aqui".equalsIgnoreCase(args[1])
                && sender.hasPermission("rpg.admin")) {
            return List.copyOf(service.getConfig().getZones().keySet());
        }
        return List.of();
    }
}
