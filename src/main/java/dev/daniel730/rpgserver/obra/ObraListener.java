package dev.daniel730.rpgserver.obra;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** Events and the /obra command of {@link ObraService}. */
public final class ObraListener implements Listener, TabExecutor {

    private static final String[][] ADMIN = {
            {"concluir <vila> <obra>", "constrói já a próxima etapa"},
            {"desfazer <vila> <obra>", "desfaz a última etapa"},
            {"por <vila> <obra> <paleta> <x y z giros>", "põe a obra num lugar"},
            {"end <abrir | fechar>", "abre ou tranca o End"},
            {"atualizar baus", "junta os baús duplos das construções"},
            {"atualizar modelos <todos | vila>", "refaz as construções com o desenho novo"}};

    private static final long WARN_EVERY = 60 * 1000L;

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final CivsDesigner designer;
    private final ObraMenu menu;
    private final Map<UUID, Long> warned = new HashMap<>();

    public ObraListener(RpgServerPlugin plugin, ObraService service, CivsDesigner designer) {
        this.plugin = plugin;
        this.service = service;
        this.designer = designer;
        this.menu = new ObraMenu(service, designer);
        service.worksMenu(menu::openList);
    }

    // ---- menus and npcs -----------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onNpc(PlayerInteractEntityEvent event) {
        if (service.people().tag(event.getRightClicked()) == null) {
            return;
        }
        event.setCancelled(true);
        Person person = service.people().person(event.getRightClicked());
        if (service.enabled() && event.getHand() == EquipmentSlot.HAND && person != null
                && !service.friends().click(event.getPlayer(), person)) {
            service.serve(event.getPlayer(), person);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ObraMenu.Holder holder)) {
            return;
        }
        event.setCancelled(true);
        Consumer<Boolean> action = holder.actions.get(event.getRawSlot());
        if (action != null && (service.enabled() || designer.enabled())) {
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
        String effects = event.getItem().getPersistentDataContainer()
                .get(service.folk().mealKey, PersistentDataType.STRING);
        if (effects != null) {
            service.applyEffects(event.getPlayer(), Arrays.asList(effects.split(",")), 0);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        menu.forget(event.getPlayer());
    }

    // ---- progress -----------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (service.enabled() && killer != null && event.getEntity() instanceof Enemy
                && !service.arena().owns(event.getEntity()) && !service.siege().owns(event.getEntity())) {
            service.countHunt(killer, service.huntWorth(event.getEntity()));
            service.folk().hunted(killer, event.getEntityType());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // Civs loads the player's skills on join, so the xp waits a moment
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (service.enabled() && event.getPlayer().isOnline()) {
                service.payPendingXp(event.getPlayer());
                service.folk().joinFeast(event.getPlayer());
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
        blocks.removeIf(b -> built(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMobGrief(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof Player) && event.getEntity() instanceof Enemy
                && built(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    private Material built(Block block) {
        Material built = service.built(block);
        return built != null ? built : designer.built(block);
    }

    /** A block that came with a ready-made building, so it is not material for the one who takes it. */
    private boolean gift(Block block) {
        return !ObraItems.droppable(block.getType()) && built(block) == block.getType();
    }

    /** Only town owners and recruiters may break non-harvestable blocks of town works outside Civs regions. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTownWorkBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        if (player.getGameMode() == GameMode.CREATIVE || player.hasPermission("rpg.admin")) {
            return;
        }
        if (built(block) != null && !ObraItems.harvest(block.getType())
                && !plugin.getCivsHook().isInRegion(block.getLocation())
                && !plugin.getCivsHook().isTownOwnerOrRecruiterAt(player, block.getLocation())) {
            event.setCancelled(true);
            player.sendMessage("§cApenas o dono ou recrutador da vila pode quebrar blocos desta obra.");
        }
    }

    /** Whoever takes a ready-made building apart by hand gets no blocks; it was not paid for block by block. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (event.getPlayer().getGameMode() == GameMode.CREATIVE) {
            return;
        }
        if (built(block) == block.getType() && ObraItems.droppable(block.getType())) {
            service.forgetBuilt(block);
            designer.forgetBuilt(block);
            return;
        }
        if (!gift(block) || service.built(block) == null
                && !block.getDrops(event.getPlayer().getInventory().getItemInMainHand(), event.getPlayer()).isEmpty()
                && designer.release(block)) {
            return;
        }
        CivsSalvage.contents(block.getWorld(), List.of(new Pos(block.getX(), block.getY(), block.getZ())))
                .forEach(i -> block.getWorld().dropItemNaturally(block.getLocation(), i));
        event.setDropItems(false);
        event.setExpToDrop(0);
        warn(event.getPlayer());
    }

    /** Doors, torches and carpets that fall with the block they stood on. */
    @EventHandler(ignoreCancelled = true)
    public void onFall(BlockDestroyEvent event) {
        if (gift(event.getBlock())) {
            event.setWillDrop(false);
        }
    }

    private boolean npcSnapPending;

    /** Re-snaps nearby NPCs onto the new floor after a block underneath or next to them is broken. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreakSnapNpc(BlockBreakEvent event) {
        if (!service.enabled() || npcSnapPending) {
            return;
        }
        Block block = event.getBlock();
        int bx = block.getX();
        int by = block.getY();
        int bz = block.getZ();
        for (LivingEntity npc : service.people().loadedBodies()) {
            if (!npc.isValid() || !npc.getWorld().equals(block.getWorld())) {
                continue;
            }
            Location loc = npc.getLocation();
            double dy = loc.getY() - by;
            if (dy >= 0 && dy <= 2.5
                    && Math.abs(loc.getBlockX() - bx) <= 1
                    && Math.abs(loc.getBlockZ() - bz) <= 1) {
                npcSnapPending = true;
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    npcSnapPending = false;
                    service.ensureNpcs();
                }, 1L);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onScoop(PlayerBucketFillEvent event) {
        if (event.getPlayer().getGameMode() != GameMode.CREATIVE && gift(event.getBlock())) {
            event.setCancelled(true);
            warn(event.getPlayer());
        }
    }

    private void warn(Player player) {
        long now = System.currentTimeMillis();
        if (now - warned.getOrDefault(player.getUniqueId(), 0L) > WARN_EVERY) {
            warned.put(player.getUniqueId(), now);
            player.sendMessage("§eIsto veio com a construção pronta: dá para tirar e trocar, mas não vira material."
                    + " §7As suas construções do Civs devolvem tudo em §f/obra desmontar§7.");
        }
    }

    // ---- expansion gate -----------------------------------------------------
    // Civs upgrades a town when its blueprint is placed inside it or with "/cv town" while holding it.

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTerrainPlace(BlockPlaceEvent event) {
        recordTerrainEdit(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTerrainBreak(BlockBreakEvent event) {
        recordTerrainEdit(event.getBlock());
    }

    private void recordTerrainEdit(Block block) {
        if (!service.enabled()) {
            return;
        }
        String town = plugin.getCivsHook().townNameAt(block.getLocation());
        if (town != null && !plugin.getCivsHook().isInRegion(block.getLocation())
                && service.built(block) == null && (designer == null || designer.built(block) == null)) {
            service.terrainHistory().recordPlayerEdit(town, block.getX(), block.getZ());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlaceBlueprint(BlockPlaceEvent event) {
        Location at = event.getBlock().getLocation();
        if (blocksExpansion(event.getPlayer(), event.getItemInHand(), at)
                || onLot(event.getPlayer(), event.getItemInHand(), at)) {
            event.setCancelled(true);
        }
    }

    /** A Civs building made by hand stays out of the ground kept for the great ones, too. */
    private boolean onLot(Player player, ItemStack item, Location at) {
        CivsHook.Blueprint blueprint = service.enabled() ? plugin.getCivsHook().blueprint(item, player) : null;
        if (blueprint == null || plugin.getCivsHook().isInRegion(at)) { // there it takes over from another one
            return false;
        }
        ObraLots.Lot lot = service.lotAt(at.getWorld(), new ObraShape.Rect(at.getBlockX(), at.getBlockZ(),
                at.getBlockX(), at.getBlockZ()).grow(blueprint.radius()));
        if (lot != null) {
            player.sendMessage("§eAqui não: " + service.lotNotice(lot) + ".");
        }
        return lot != null;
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
        if (args.length > 0 && sender instanceof Player player && args[0].equalsIgnoreCase("pular")) {
            if (!service.cinematic().skip(player)) {
                player.sendMessage("§eNenhuma cinemática em andamento.");
            }
            return true;
        }
        if (args.length > 0 && sender instanceof Player player && args[0].equalsIgnoreCase("cinematica")) {
            boolean on = service.cinematic().toggleEnabled(player);
            player.sendMessage(on ? "§a🎬 Cinemáticas de conclusão ativadas."
                    : "§7🎬 Cinemáticas de conclusão desativadas.");
            return true;
        }
        if (args.length > 0 && sender instanceof Player player && args[0].equalsIgnoreCase("cancelar")) {
            if (!service.abandonPlacement(player)) {
                player.sendMessage("§eVocê não está posicionando nenhuma construção.");
            }
            return true;
        }
        if (args.length > 0 && sender instanceof Player player && args[0].equalsIgnoreCase("spec")) {
            if (!service.togglePlacementSpec(player)) {
                player.sendMessage("§eVocê não está posicionando nenhuma construção.");
            }
            return true;
        }
        if (args.length > 1 && sender instanceof Player player && args[0].equalsIgnoreCase("pos")) {
            if (!service.placementSpecAction(player, args[1])) {
                player.sendMessage("§eUse: /obra pos <confirmar | girar | planta | sugestao>");
            }
            return true;
        }
        if (args.length > 0 && sender instanceof Player player && args[0].equalsIgnoreCase("pincel")) {
            pincel(player, args);
            return true;
        }
        if (args.length > 0 && sender instanceof Player player && designer.enabled() && designed(player, args)) {
            return true;
        }
        if (!service.enabled()) {
            sender.sendMessage("§eAs obras ainda não foram abertas.");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("admin")) {
            if (!sender.hasPermission("rpg.admin")) {
                sender.sendMessage("§cSó operadores usam o /obra admin.");
            } else if (args.length == 1) {
                sender.sendMessage(adminHelp());
            } else {
                sender.sendMessage(admin(sender, args));
            }
        } else if (sender instanceof Player player) {
            String town = service.townFor(player);
            if (args.length > 0 && args[0].equalsIgnoreCase("mestre")) {
                player.sendMessage(moveMaster(player));
            } else if (args.length > 0 && args[0].equalsIgnoreCase("caminhos")) {
                caminhos(player, town, args);
            } else if (args.length > 0 && args[0].equalsIgnoreCase("reorganizar") && designer.enabled()) {
                menu.tidy(player, town, args.length > 1 ? args[1] : "");
            } else if (args.length > 0 && args[0].equalsIgnoreCase("pequenas") && designer.enabled()) {
                menu.openSmall(player, town);
            } else if (args.length > 0 && args[0].equalsIgnoreCase("contratos")) {
                String ownTown = service.memberTownFor(player);
                if (ownTown == null) {
                    player.sendMessage("§eEntre ou crie uma vila primeiro para ver contratos.");
                } else {
                    service.contracts().openMenu(player, ownTown);
                }
            } else if (args.length > 0 && args[0].equalsIgnoreCase("forja")) {
                String ownTown = service.memberTownFor(player);
                if (ownTown == null) {
                    player.sendMessage("§eEntre ou crie uma vila primeiro para usar a forja.");
                } else {
                    service.armory().openForge(player, ownTown);
                }
            } else if (args.length > 0 && args[0].equalsIgnoreCase("suprimentos")) {
                String ownTown = service.memberTownFor(player);
                if (ownTown == null) {
                    player.sendMessage("§eEntre ou crie uma vila primeiro para ver suprimentos.");
                } else {
                    service.armory().openSupplies(player, ownTown);
                }
            } else if (args.length > 0 && args[0].equalsIgnoreCase("cerco")) {
                cerco(player, service.memberTownFor(player), args);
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

    /** "modelos", "caixa" and "desmontar [construção]". */
    private boolean designed(Player player, String[] args) {
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "modelos" -> designer.menu().openItems(player);
            case "caixa" -> designer.openCrate(player);
            case "desmontar" -> {
                CivsJobs.Job job = args.length > 1 ? designer.job(args[1]) : null;
                if (job != null && designer.mayChange(player, job)) {
                    designer.menu().openDismantle(player, job);
                } else if (args.length > 1 && job == null) {
                    designer.menu().openDismantle(player, String.join(" ", List.of(args).subList(1, args.length)));
                } else {
                    designer.menu().openStanding(player);
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void cerco(Player player, String town, String[] args) {
        if (town == null || town.isBlank()) {
            player.sendMessage("§eEntre ou crie uma vila primeiro para defender um cerco.");
            return;
        }
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "iniciar" -> service.siege().startSiege(player, town);
            case "status" -> service.siege().sendStatus(player, town);
            default -> service.siege().openMenu(player, town);
        }
    }

    private void pincel(Player player, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "", "pegar", "item" -> service.brush().giveBrush(player);
            case "modo" -> service.brush().setMode(player, args.length > 2 ? args[2] : null);
            case "raio" -> service.brush().setRadius(player, args.length > 2 ? args[2] : null);
            case "desfazer" -> service.brush().undo(player);
            case "cancelar" -> service.brush().cancelRamp(player);
            default -> player.sendMessage("§eUse: /obra pincel [modo <nivelar|suavizar|subir|cavar|rampa> | raio <3|5|7> | desfazer | cancelar]");
        }
    }

    private void caminhos(Player player, String town, String[] args) {
        if (town != null && !town.isBlank()
                && !service.mayChoose(player, town)
                && !plugin.getCivsHook().isTownMember(player, town)) {
            player.sendMessage("§cSó membros ou o dono de " + town + " gerenciam caminhos aqui.");
            return;
        }
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "conectar";
        switch (sub) {
            case "conectar" -> service.connectNearestPath(player, town);
            case "desfazer" -> player.sendMessage(service.undoLastPath(player, town));
            case "auto" -> {
                service.togglePrefersAutoPath(player);
                player.sendMessage("§a🛤 Caminhos automáticos: "
                        + (service.prefersAutoPath(player) ? "§aLIGADO" : "§7DESLIGADO"));
            }
            default -> player.sendMessage("§eUse: /obra caminhos <conectar | desfazer | auto>");
        }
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

    /** Every admin command, to click and complete. */
    static Component adminHelp() {
        Component out = Component.text("§6⚒ Comandos de administrador §7(clique para escrever)");
        for (String[] line : ADMIN) {
            String command = "/obra admin " + line[0];
            int args = command.indexOf(" <");
            out = out.append(Component.newline()).append(Component.text("§e" + command + " §7" + line[1])
                    .clickEvent(ClickEvent.suggestCommand(args < 0 ? command : command.substring(0, args + 1))));
        }
        return out;
    }

    /**
     * "admin concluir <vila> <obra>", "admin desfazer <vila> <obra>", "admin por <vila> <obra> <paleta> ...",
     * "admin end <abrir | fechar>" and "admin atualizar [baus | modelos [id|vila|todos]]"
     */
    private String admin(CommandSender sender, String[] args) {
        if (args[1].equalsIgnoreCase("atualizar")) {
            String what = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "baus";
            if (what.equals("baus")) {
                service.upgradeExistingChests(sender);
                return "§6⚒ Verificando e emparelhando baús duplos nas construções existentes...";
            }
            if (what.equals("modelos")) {
                if (!designer.enabled()) {
                    return "§cConstruções prontas estão desligadas.";
                }
                String filter = args.length > 3 ? args[3] : "todos";
                designer.upgradeExistingModels(sender, filter);
                return "§6⚒ Atualizando modelos existentes (" + filter + ")...";
            }
            return "§eUse: /obra admin atualizar <baus | modelos [id|vila|todos]>";
        }
        if (args[1].equalsIgnoreCase("end") && args.length > 2) {
            boolean open = args[2].equalsIgnoreCase("abrir");
            if (open && sender instanceof Player player) {
                service.dragon().summon(player);
            } else {
                service.openEnd(open);
            }
            return open ? "§aO End está aberto." : "§aO End fecha até as vilas juntarem as sete esferas.";
        }
        ObraDefinition obra = args.length > 3 ? service.obra(args[3]) : null;
        if (obra == null || service.town(args[2]) == null) {
            return "§eUse: /obra admin <concluir | desfazer> <vila> <obra>, ou /obra admin por <vila> <obra> <paleta>"
                    + " <x y z giros | redonda | quadrada>, ou /obra admin end <abrir | fechar>";
        }
        ObraState.Work work = service.work(service.town(args[2]).name(), obra);
        try {
            switch (args[1].toLowerCase(Locale.ROOT)) {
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
        if (args.length > 1 && args[0].equalsIgnoreCase("desmontar")) {
            String typed = String.join(" ", List.of(args).subList(1, args.length)).toLowerCase(Locale.ROOT);
            int done = typed.lastIndexOf(' ') + 1; // the client only replaces the last word
            return !(sender instanceof Player player) || !designer.enabled() ? List.of() : designer.menu().names(player)
                    .stream().filter(n -> n.startsWith(typed)).map(n -> n.substring(done)).toList();
        }
        List<String> options = switch (args.length) {
            case 1 -> Stream.of("mestre", "caminhos", "pincel", "contratos", "forja", "suprimentos", "cerco",
                            "cancelar", "spec", "pos", "pular", "cinematica", "pequenas", "modelos", "reorganizar",
                            "caixa", "desmontar", "admin")
                    .filter(o -> o.equals("mestre") || o.equals("caminhos") || o.equals("pincel")
                            || o.equals("contratos") || o.equals("forja") || o.equals("suprimentos")
                            || o.equals("cerco") || o.equals("cancelar")
                            || o.equals("spec") || o.equals("pos") || o.equals("pular") || o.equals("cinematica")
                            || (o.equals("admin") ? admin : designer.enabled())).toList();
            case 2 -> args[0].equalsIgnoreCase("caminhos") ? List.of("conectar", "desfazer", "auto")
                    : args[0].equalsIgnoreCase("cerco") ? List.of("iniciar", "status")
                    : args[0].equalsIgnoreCase("pincel") ? List.of("modo", "raio", "desfazer", "cancelar")
                    : args[0].equalsIgnoreCase("reorganizar") ? List.of("plano", "caminhos", "lotes", "acabamento", "esconder", "desfazer")
                    : args[0].equalsIgnoreCase("pos") ? List.of("confirmar", "girar", "planta", "sugestao")
                    : admin ? List.of("por", "concluir", "desfazer", "end", "atualizar") : List.<String>of();
            case 3 -> args[0].equalsIgnoreCase("pincel") && args[1].equalsIgnoreCase("modo")
                    ? List.of("nivelar", "suavizar", "subir", "cavar", "rampa")
                    : args[0].equalsIgnoreCase("pincel") && args[1].equalsIgnoreCase("raio")
                    ? List.of("3", "5", "7")
                    : !admin ? List.<String>of()
                    : args[1].equalsIgnoreCase("end") ? List.of("abrir", "fechar")
                    : args[1].equalsIgnoreCase("atualizar") ? List.of("baus", "modelos")
                    : service.towns().stream().map(t -> t.name()).toList();
            case 4 -> !admin ? List.<String>of()
                    : args[1].equalsIgnoreCase("atualizar") && args[2].equalsIgnoreCase("modelos")
                    ? Stream.concat(Stream.of("todos"), service.towns().stream().map(t -> t.name())).toList()
                    : service.obras().stream().map(ObraDefinition::id).toList();
            default -> List.<String>of();
        };
        return options.stream().filter(o -> o.startsWith(args[args.length - 1])).toList();
    }
}
