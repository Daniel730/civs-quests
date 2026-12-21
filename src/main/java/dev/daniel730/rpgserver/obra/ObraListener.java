package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Events and the /obra command of {@link ObraService}. */
public final class ObraListener implements Listener, TabExecutor {

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final ObraMenu menu;

    public ObraListener(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
        this.menu = new ObraMenu(plugin, service);
    }

    // ---- menus and npcs -----------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onNpc(PlayerInteractEntityEvent event) {
        String tag = service.tag(event.getRightClicked());
        if (tag == null) {
            return;
        }
        event.setCancelled(true);
        if (!service.enabled()) {
            return;
        }
        String[] parts = tag.split("\\|", 2);
        String town = parts.length > 1 ? parts[1] : service.townFor(event.getPlayer());
        switch (parts[0]) {
            case "urahara" -> menu.openShop(event.getPlayer(), town);
            case "ichiraku" -> menu.openFood(event.getPlayer());
            case "kame" -> menu.openTraining(event.getPlayer());
            default -> menu.openList(event.getPlayer(), town);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ObraMenu.Holder holder)) {
            return;
        }
        event.setCancelled(true);
        Consumer<Boolean> action = holder.actions.get(event.getRawSlot());
        if (action != null && service.enabled()) {
            action.accept(event.isShiftClick());
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ObraMenu.Holder) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEat(PlayerItemConsumeEvent event) {
        String effects = event.getItem().getPersistentDataContainer().get(menu.mealKey, PersistentDataType.STRING);
        if (effects != null) {
            service.applyEffects(event.getPlayer(), Arrays.asList(effects.split(",")));
        }
    }

    // ---- progress -----------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (service.enabled() && killer != null && event.getEntity() instanceof Enemy) {
            service.countHunt(killer);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // Civs loads the player's skills on join, so the xp waits a moment
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (service.enabled() && event.getPlayer().isOnline()) {
                service.payPendingXp(event.getPlayer());
            }
        }, 100L);
    }

    // ---- protection ---------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        protect(event.blockList());
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent event) {
        protect(event.blockList());
    }

    private void protect(List<Block> blocks) {
        if (service.enabled()) {
            blocks.removeIf(this::isBuilt);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMobGrief(EntityChangeBlockEvent event) {
        if (service.enabled() && !(event.getEntity() instanceof Player) && event.getEntity() instanceof Enemy
                && isBuilt(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    private boolean isBuilt(Block block) {
        return block.getWorld().equals(service.world()) && service.isBuilt(block.getBlockKey());
    }

    // ---- expansion gate -----------------------------------------------------
    // Civs upgrades a town when its blueprint is placed inside it or with "/cv town" while holding it.

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlaceBlueprint(BlockPlaceEvent event) {
        if (blocksExpansion(event.getPlayer(), event.getItemInHand(), event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTownCommand(PlayerCommandPreprocessEvent event) {
        String[] words = event.getMessage().trim().split("\\s+");
        if (words.length > 1 && words[1].equalsIgnoreCase("town") && blocksExpansion(event.getPlayer(),
                event.getPlayer().getInventory().getItemInMainHand(), event.getPlayer().getLocation())) {
            event.setCancelled(true);
        }
    }

    private boolean blocksExpansion(Player player, ItemStack item, Location at) {
        if (!service.enabled()) {
            return false;
        }
        String type = plugin.getCivsHook().townUpgradeType(item);
        String town = type == null ? null : plugin.getCivsHook().townNameAt(at);
        if (town == null) {
            return false;
        }
        String reason = service.expansionBlock(town, type);
        if (reason != null) {
            player.sendMessage(reason);
        }
        return reason != null;
    }

    // ---- command ------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!service.enabled()) {
            sender.sendMessage("§eAs obras ainda não foram abertas.");
            return true;
        }
        if (args.length > 1 && args[0].equalsIgnoreCase("admin") && sender.hasPermission("rpg.admin")) {
            sender.sendMessage(admin(sender, args));
        } else if (sender instanceof Player player) {
            String town = service.townFor(player);
            if (args.length > 0 && args[0].equalsIgnoreCase("mestre")) {
                player.sendMessage(moveMaster(player));
            } else {
                menu.openList(player, town);
            }
        } else {
            service.towns().forEach(t -> service.obras(t.name()).forEach(o -> {
                ObraState.Work w = service.work(t.name(), o);
                sender.sendMessage(t.name() + "/" + o.id() + ": " + w.done + "/" + o.stages().size()
                        + (w.building ? " (construindo)" : w.placed ? "" : " (sem lugar)"));
            }));
        }
        return true;
    }

    private String moveMaster(Player player) {
        String here = player.getWorld().equals(service.world())
                ? plugin.getCivsHook().townNameAt(player.getLocation()) : null;
        if (here == null || !service.mayChoose(player, here)) {
            return "§eSó o dono pode mudar o mestre de lugar, e dentro da vila.";
        }
        service.moveMaster(here, player.getLocation());
        return "§aO Mestre de Obras de " + here + " agora fica aqui.";
    }

    /** "admin concluir <vila> <obra>", "admin desfazer <vila> <obra>", "admin por <vila> <obra> <paleta> ..." */
    private String admin(CommandSender sender, String[] args) {
        ObraDefinition obra = args.length > 3 ? service.obra(args[3]) : null;
        if (obra == null || service.town(args[2]) == null) {
            return "§eUse: /obra admin <concluir | desfazer> <vila> <obra>, ou /obra admin por <vila> <obra> <paleta>"
                    + " <x y z giros | redonda | quadrada>";
        }
        ObraState.Work work = service.work(service.town(args[2]).name(), obra);
        try {
            switch (args[1].toLowerCase(java.util.Locale.ROOT)) {
                case "por" -> {
                    return service.put(work, obra, Arrays.copyOfRange(args, 4, args.length))
                            ? "§a" + obra.name() + " posicionada." : "§cLugar, paleta ou formato inválido, ou já começou.";
                }
                case "concluir" -> {
                    return service.forceStage(work, obra) ? "§aConstruindo a próxima etapa de " + obra.name() + "."
                            : "§cNada para concluir agora (pronta, em construção, fechada ou sem lugar).";
                }
                case "desfazer" -> {
                    return service.undoStage(work, obra) ? "§aDesfazendo a última etapa de " + obra.name() + "."
                            : "§cNão há etapa para desfazer.";
                }
                default -> {
                    return "§eOpção desconhecida.";
                }
            }
        } catch (IOException e) {
            plugin.getLogger().warning("/obra admin: " + e.getMessage());
            return "§cFalhou: " + e.getMessage();
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        boolean admin = sender.hasPermission("rpg.admin");
        List<String> options = switch (args.length) {
            case 1 -> admin ? List.of("mestre", "admin") : List.of("mestre");
            case 2 -> admin ? List.of("por", "concluir", "desfazer") : List.<String>of();
            case 3 -> admin ? service.towns().stream().map(t -> t.name()).toList() : List.<String>of();
            case 4 -> admin ? service.obras().stream().map(ObraDefinition::id).toList() : List.<String>of();
            default -> List.<String>of();
        };
        return options.stream().filter(o -> o.startsWith(args[args.length - 1])).toList();
    }
}
