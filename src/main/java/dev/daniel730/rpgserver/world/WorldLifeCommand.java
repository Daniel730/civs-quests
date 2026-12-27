package dev.daniel730.rpgserver.world;

import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** /mundo: season, active events and villages, wild or abandoned. Admins can force events and seasons. */
public final class WorldLifeCommand implements CommandExecutor, TabCompleter {

    private final SeasonService seasons;
    private final WorldEventService events;
    private final AbandonmentService abandonment;
    private final WildVillageService wild;

    public WorldLifeCommand(SeasonService seasons, WorldEventService events, AbandonmentService abandonment,
                            WildVillageService wild) {
        this.seasons = seasons;
        this.events = events;
        this.abandonment = abandonment;
        this.wild = wild;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && sender instanceof Player p) {
            if (args[0].equalsIgnoreCase("desafiar")) {
                wild.challenge(p);
                return true;
            }
            if (args[0].equalsIgnoreCase("tributo")) {
                wild.collect(p);
                return true;
            }
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("vilas")) {
            List<Component> known = wild.describe(sender instanceof Player p ? p : null);
            sender.sendMessage(known.isEmpty() ? "§7Nenhuma vila do mundo descoberta ainda." : "§fVilas do mundo:");
            known.forEach(sender::sendMessage);
            return true;
        }
        if (args.length >= 2 && sender.hasPermission("rpg.admin")) {
            if (args[0].equalsIgnoreCase("evento")) {
                WorldEventService.Type type = WorldEventService.parseType(args[1]);
                if (type == null) {
                    sender.sendMessage("§cTipos: meteoro, tesouro, mercador, horda, boss");
                    return true;
                }
                String result = events.startEvent(type, sender instanceof Player p ? p : null);
                sender.sendMessage(result != null ? "§aEvento iniciado." : "§cNão deu para iniciar agora "
                        + "(horda exige você dentro da sua vila; mercador e boss só um por vez).");
                return true;
            }
            if (args[0].equalsIgnoreCase("vila") && args.length >= 3) {
                String result = wild.admin(args[1].toLowerCase(Locale.ROOT),
                        String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                sender.sendMessage(result != null ? result
                        : "§cUse: /mundo vila <crescer|guerra|libertar> <nome da vila>");
                return true;
            }
            if (args[0].equalsIgnoreCase("estacao") || args[0].equalsIgnoreCase("estação")) {
                Season s = Season.parse(args[1]);
                if (s == null) {
                    sender.sendMessage("§cEstações: primavera, verao, outono, inverno");
                    return true;
                }
                seasons.setSeason(s);
                sender.sendMessage("§aEstação agora: " + s.colored());
                return true;
            }
        }
        if (seasons.isEnabled()) {
            if (sender instanceof Player p) {
                seasons.announce(p, false);
            } else {
                sender.sendMessage("Estação: " + seasons.current().displayName());
            }
        }
        List<Component> active = events.describeActive();
        sender.sendMessage(active.isEmpty() ? "§7Nenhum evento ativo agora." : "§fEventos ativos:");
        active.forEach(sender::sendMessage);
        abandonment.describe().forEach(sender::sendMessage);
        sender.sendMessage("§7Vilas do mundo: §f/mundo vilas §8| §f/mundo desafiar §8| §f/mundo tributo");
        if (sender.hasPermission("rpg.admin")) {
            sender.sendMessage("§8Admin: /mundo evento <meteoro|tesouro|mercador|horda|boss>, /mundo estacao <nome>, "
                    + "/mundo vila <crescer|guerra|libertar> <nome>");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("rpg.admin")) {
            String prefix = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
            return args.length == 1
                    ? List.of("vilas", "desafiar", "tributo").stream().filter(o -> o.startsWith(prefix)).toList()
                    : List.of();
        }
        List<String> options = switch (args.length) {
            case 1 -> List.of("evento", "estacao", "vila", "vilas", "desafiar", "tributo");
            case 2 -> args[0].equalsIgnoreCase("evento")
                    ? List.of("meteoro", "tesouro", "mercador", "horda", "boss")
                    : args[0].equalsIgnoreCase("vila") ? List.of("crescer", "guerra", "libertar")
                    : List.of("primavera", "verao", "outono", "inverno");
            case 3 -> args[0].equalsIgnoreCase("vila") ? wild.names() : List.of();
            default -> List.of();
        };
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.startsWith(prefix)).toList();
    }
}
