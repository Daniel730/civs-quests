package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.ChestPlace;
import dev.daniel730.rpgserver.hook.CivsHook.RegionBounds;
import dev.daniel730.rpgserver.hook.CivsHook.StorageTown;
import dev.daniel730.rpgserver.storage.StorageChests.Found;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Keeps the chests of a town in order. Whatever is put in any common chest goes to the warehouse, or to a chest with
 * a sign such as "Madeira", and there each chest holds one kind of thing.
 *
 * <p>Off until an owner of the town turns it on. Never touches shops, buildings that use up or make items, or homes;
 * and never moves an item to where someone who could reach it no longer can, or where more people can.
 */
public final class VillageStorageService implements Listener {

    private static final long AFTER_CLOSING_TICKS = 40;
    private static final long EVERY_TICKS = 5 * 60 * 20;

    private final RpgServerPlugin plugin;
    private final StorageChests chests;
    private final StorageKeeper keeper;
    private final File file;
    private final Set<String> towns = new HashSet<>();
    /** Chests closed since the last tidying of each town, and by whom. */
    private final Map<String, Map<Block, UUID>> closed = new HashMap<>();
    private final Set<UUID> told = new HashSet<>();
    private BukkitTask task;

    public VillageStorageService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.chests = new StorageChests(plugin);
        this.keeper = new StorageKeeper(plugin, chests.categoryKey());
        this.file = new File(plugin.getDataFolder(), "baus.yml");
    }

    public void start() {
        stop();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        towns.clear();
        towns.addAll(yaml.getStringList("vilas"));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tidyWhereSomeoneIs, EVERY_TICKS, EVERY_TICKS);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        closed.clear();
    }

    /** Only when the server starts: later the chests are ahead of the journal's times, never behind. */
    public void recover() {
        Bukkit.getWorlds().forEach(keeper::recover);
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("vilas", List.copyOf(towns));
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Baús: não deu para gravar baus.yml.", e);
        }
    }

    // ---- when -----------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        Block block = chestOf(event.getInventory());
        if (block == null || !(event.getPlayer() instanceof Player player)) {
            return;
        }
        String town = plugin.getCivsHook().townNameAt(block.getLocation());
        if (town == null) {
            return;
        }
        if (!towns.contains(town)) {
            offer(player, town, block);
            return;
        }
        boolean waiting = closed.containsKey(town);
        closed.computeIfAbsent(town, t -> new LinkedHashMap<>()).put(block, player.getUniqueId());
        if (!waiting) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Map<Block, UUID> now = closed.remove(town);
                if (now != null) {
                    tidy(town, now);
                }
            }, AFTER_CLOSING_TICKS);
        }
    }

    /** The chest says what it is for. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        Block block = chestOf(event.getInventory());
        if (block == null || event.titleOverride() != null || !(block.getState(false) instanceof Chest chest)
                || chest.customName() != null) {
            return;
        }
        StorageCategory category = StorageCategory.byName(chest.getPersistentDataContainer()
                .getOrDefault(chests.categoryKey(), PersistentDataType.STRING, ""));
        if (category != null && towns.contains(plugin.getCivsHook().townNameAt(block.getLocation()))) {
            event.titleOverride(Component.text("Armazém: " + category.label()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() == Material.CHEST) {
            keeper.forget(event.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (event.getBlock().getType() == Material.CHEST) {
            keeper.forget(event.getBlock());
        }
    }

    /** Chests carried to another place with what they have, by old position. */
    public void chestsMoved(Map<Location, Location> moved) {
        moved.forEach((from, to) -> {
            keeper.forget(from.getBlock());
            keeper.forget(to.getBlock());
        });
    }

    /** Hoppers and Civs itself also put things in the warehouse. */
    private void tidyWhereSomeoneIs() {
        keeper.prune();
        Set<String> here = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            String town = plugin.getCivsHook().townNameAt(player.getLocation());
            if (town != null && towns.contains(town)) {
                here.add(town);
            }
        }
        here.forEach(town -> tidy(town, Map.of()));
    }

    private static Block chestOf(Inventory inventory) {
        Location at = inventory.getLocation();
        return at != null && at.getBlock().getType() == Material.CHEST ? at.getBlock() : null;
    }

    // ---- what -----------------------------------------------------------------

    /** {@code from}: common chests to empty into the storage, and who put things there. */
    private void tidy(String townName, Map<Block, UUID> from) {
        StorageTown town = plugin.getCivsHook().storageTown(townName);
        if (town == null || !towns.contains(townName)) {
            return;
        }
        withWarehouses(town, () -> {
            List<Found> all = chests.in(town);
            Map<Found, UUID> sources = new LinkedHashMap<>();
            for (Found found : all) {
                found.blocks().stream().filter(from::containsKey).findFirst()
                        .ifPresent(block -> sources.put(found, from.get(block)));
            }
            Map<Found, Location> moved = new LinkedHashMap<>();
            for (Pool pool : pools(all, sources)) {
                Map<Found, Integer> left = keeper.tidy(pool.chests(), false);
                if (left != null) {
                    left.keySet().stream().filter(sources::containsKey)
                            .forEach(f -> moved.put(f, pool.chests().getFirst().first().getLocation()));
                }
            }
            moved.forEach((found, to) -> tell(Bukkit.getPlayer(sources.get(found)), found, to));
        });
    }

    /** Chests that the same people may open. The first one is a shelf. */
    private record Pool(Set<UUID> access, List<Found> chests) { }

    private Collection<Pool> pools(List<Found> all, Map<Found, UUID> sources) {
        Set<String> homes = sendingHomes(all);
        Map<Set<UUID>, Pool> pools = new LinkedHashMap<>();
        for (Found found : all) {
            if (found.isShelf() && !found.spot().access().isEmpty()) {
                pools.computeIfAbsent(found.spot().access(), a -> new Pool(a, new ArrayList<>())).chests().add(found);
            }
        }
        for (Found found : all) {
            if (found.isShelf() || found.isPrivate()) {
                continue;
            }
            if (found.spot().place() == ChestPlace.WAREHOUSE_DOOR) {
                Pool own = pools.get(found.spot().access());
                if (own != null) {
                    own.chests().add(found);
                }
            } else if (sources.containsKey(found) && gives(found, homes)) {
                pools.values().stream().filter(p -> p.access().contains(sources.get(found))
                                && accepts(p.access(), found))
                        .max(Comparator.comparingInt(p -> p.access().size()))
                        .ifPresent(p -> p.chests().add(found));
            }
        }
        return pools.values();
    }

    /** Nobody new gets to the items, and the owners of a home still get to theirs. */
    private static boolean accepts(Set<UUID> shelf, Found source) {
        return source.spot().access().containsAll(shelf) && (source.spot().place() != ChestPlace.HOME
                || shelf.containsAll(source.spot().buildingOwners()));
    }

    private static Set<String> sendingHomes(List<Found> all) {
        return all.stream().filter(Found::sends).map(f -> f.spot().building()).filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private static boolean gives(Found found, Set<String> homes) {
        return !found.isPrivate() && !found.isShelf() && switch (found.spot().place()) {
            case LOOSE, HALL -> true;
            case HOME -> homes.contains(found.spot().building());
            default -> false;
        };
    }

    /**
     * Chests a crafting table or /pegar may use for the player: the ones that keep the things of the town and, where
     * it lets them be tidied, the ones that send there.
     */
    List<Found> chestsToTakeFrom(Player player, StorageTown town) {
        List<Found> all = chests.in(town);
        Set<String> homes = sendingHomes(all);
        return all.stream().filter(f -> !f.isPrivate() && f.spot().access().contains(player.getUniqueId())
                && (f.isShelf() || f.spot().place() == ChestPlace.WAREHOUSE_DOOR
                || towns.contains(town.name()) && gives(f, homes))).toList();
    }

    /** Returns how many were not there. {@code from} gets the chests that gave something. */
    int takeFrom(List<Chest> chests, ItemStack kind, int amount, Set<Block> from) {
        int left = amount;
        for (Chest chest : chests) {
            ItemStack[] contents = VillageCrafting.copy(chest.getBlockInventory().getContents());
            int before = left;
            left = VillageCrafting.take(contents, kind, left);
            if (left < before) {
                chest.getBlockInventory().setContents(contents);
                from.add(chest.getBlock());
                plugin.getCivsHook().chestChanged(chest.getBlock());
            }
        }
        return left;
    }

    /** Runs with every warehouse of the town loaded, so that a chest is not filled for want of seeing another. */
    void withWarehouses(StorageTown town, Runnable action) {
        withLoaded(town.center().getWorld(), town.warehouses(), action);
    }

    void withLoaded(World world, List<RegionBounds> places, Runnable action) {
        List<CompletableFuture<Chunk>> loading = new ArrayList<>();
        for (RegionBounds b : places) {
            for (int cx = b.minX() >> 4; cx <= b.maxX() >> 4; cx++) {
                for (int cz = b.minZ() >> 4; cz <= b.maxZ() >> 4; cz++) {
                    if (!world.isChunkLoaded(cx, cz)) {
                        loading.add(world.getChunkAtAsync(cx, cz));
                    }
                }
            }
        }
        if (loading.isEmpty()) {
            action.run();
            return;
        }
        CompletableFuture.allOf(loading.toArray(CompletableFuture[]::new)).thenRun(() -> {
            if (Bukkit.isPrimaryThread()) {
                action.run();
            } else {
                Bukkit.getScheduler().runTask(plugin, action);
            }
        });
    }

    // ---- messages and /baus ---------------------------------------------------

    private void tell(Player player, Found found, Location to) {
        if (player == null) {
            return;
        }
        if (!told.add(player.getUniqueId())) {
            player.sendActionBar(Component.text("Itens guardados no armazém da vila", NamedTextColor.GOLD));
            return;
        }
        Block b = found.first();
        player.sendMessage(Component.textOfChildren(
                Component.text("Os itens deste baú foram para o armazém da vila.", NamedTextColor.GOLD),
                WaypointTrackerService.trackButton("Armazém", to, Color.ORANGE),
                button("Deixar este baú de fora", "/baus privado " + b.getX() + " " + b.getY() + " " + b.getZ(),
                        "O que estiver aqui não sai mais sozinho")));
    }

    private void offer(Player player, String townName, Block block) {
        if (told.contains(player.getUniqueId()) || !plugin.getCivsHook().isTownOwner(player, townName)) {
            return;
        }
        StorageTown town = plugin.getCivsHook().storageTown(townName);
        Found found = town == null ? null : chests.at(block, town);
        if (found != null && (found.isShelf() || found.spot().place() == ChestPlace.WAREHOUSE_DOOR)) {
            told.add(player.getUniqueId());
            player.sendMessage(Component.textOfChildren(
                    Component.text("Os baús desta vila podem se arrumar sozinhos.", NamedTextColor.GOLD),
                    button("Ver como fica", "/baus ligar", "Nada muda antes de você confirmar")));
        }
    }

    static Component button(String label, String command, String hover) {
        return Component.textOfChildren(Component.text(" "),
                Component.text("[" + label + "]", NamedTextColor.AQUA, TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.runCommand(command))
                        .hoverEvent(HoverEvent.showText(Component.text(hover))));
    }

    void status(Player player) {
        StorageTown town = townOf(player);
        if (town == null) {
            return;
        }
        boolean on = towns.contains(town.name());
        List<Found> all = chests.in(town);
        Set<String> homes = sendingHomes(all);
        player.sendMessage("§6§lBaús de " + town.name() + "§r " + (on ? "§aarrumados sozinhos" : "§7sem arrumação"));
        player.sendMessage("§7Guardam: §f" + all.stream().filter(Found::isShelf).count()
                + " baús§7, do armazém ou com uma placa como §fMadeira§7, §fPedra§7 ou §fComida§7.");
        player.sendMessage("§7Mandam para lá: §f" + all.stream().filter(f -> gives(f, homes)).count()
                + " baús§7, os da sede e os soltos pela vila.");
        player.sendMessage("§7Lojas, produção, casas e baús privados ficam como estão.");
        player.sendMessage("§7As bancadas de trabalho da vila também usam estes baús: clique na receita no livro.");
        player.sendMessage(Component.textOfChildren(
                button("Pegar itens daqui", "/pegar", "Direto para a mochila, sem ir até o armazém"),
                button("Trabalho dos moradores", "/trabalho", "Eles colhem, abastecem as farms e vendem o que sobra")));
        if (!isOwner(player, town)) {
            return;
        }
        player.sendMessage(on
                ? Component.textOfChildren(button("Arrumar tudo agora", "/baus agora", "Esvazia também os baús soltos"),
                        button("Desligar", "/baus desligar", "Os itens ficam onde estão"))
                : button("Ver como fica", "/baus ligar", "Nada muda antes de você confirmar"));
    }

    void turnOn(Player player, boolean sure) {
        StorageTown town = ownTown(player);
        if (town == null) {
            return;
        }
        if (sure) {
            towns.add(town.name());
            save();
            tidyAll(player, town);
            return;
        }
        withWarehouses(town, () -> {
            List<Found> all = chests.in(town);
            if (all.stream().noneMatch(Found::isShelf)) {
                player.sendMessage("§cFalta onde guardar. §7Construa um Armazém ou ponha em um baú solto uma placa "
                        + "com o que ele guarda, como §fMadeira§7.");
                return;
            }
            int from = 0;
            int stacks = 0;
            for (Pool pool : pools(all, everyChest(all, player))) {
                Map<Found, Integer> left = keeper.tidy(pool.chests(), true);
                from += left.size();
                stacks += left.values().stream().mapToInt(Integer::intValue).sum();
            }
            player.sendMessage("§6Vão para o armazém §f" + stacks + " pilhas§6 de §f" + from + " baús§6 soltos e da "
                    + "sede. §7Depois, o que alguém guardar neles vai sozinho.");
            player.sendMessage(button("Ligar e arrumar", "/baus ligar sim", "Dá para desligar quando quiser"));
        });
    }

    void turnOff(Player player) {
        StorageTown town = ownTown(player);
        if (town != null) {
            towns.remove(town.name());
            save();
            player.sendMessage("§eArrumação desligada. §7Os itens ficam onde estão.");
        }
    }

    void tidyAll(Player player) {
        StorageTown town = ownTown(player);
        if (town == null) {
            return;
        }
        if (!towns.contains(town.name())) {
            turnOn(player, false);
            return;
        }
        tidyAll(player, town);
    }

    private void tidyAll(Player player, StorageTown town) {
        withWarehouses(town, () -> {
            List<Found> all = chests.in(town);
            int stacks = 0;
            int stuck = 0;
            for (Pool pool : pools(all, everyChest(all, player))) {
                Map<Found, Integer> left = keeper.tidy(pool.chests(), false);
                if (left == null) {
                    stuck++;
                } else {
                    stacks += left.values().stream().mapToInt(Integer::intValue).sum();
                }
            }
            player.sendMessage(stuck > 0 ? "§cNão deu para arrumar agora, nada foi mexido."
                    : "§aBaús arrumados. §7" + stacks + " pilhas foram para o armazém.");
        });
    }

    private Map<Found, UUID> everyChest(List<Found> all, Player player) {
        Map<Found, UUID> out = new LinkedHashMap<>();
        Set<String> homes = sendingHomes(all);
        all.stream().filter(f -> gives(f, homes)).forEach(f -> out.put(f, player.getUniqueId()));
        return out;
    }

    /** Keeps the chest out of the storage, or lets it back in. */
    void togglePrivate(Player player, Block block) {
        StorageTown town = townOf(player);
        Found found = town == null || block == null ? null : chests.at(block, town);
        if (found == null || !found.spot().access().contains(player.getUniqueId())
                || block.getLocation().distanceSquared(player.getLocation()) > 32 * 32) {
            player.sendMessage("§cOlhe para um baú seu ou da vila. §7Lojas e produção já ficam de fora.");
            return;
        }
        chests.mark(found, StorageChests.PRIVATE, !found.isPrivate());
        player.sendMessage(!found.isPrivate() ? "§aBaú privado: §7nada entra nem sai dele sozinho."
                : "§eBaú da vila: §7volta a participar da arrumação.");
    }

    /** Lets the chests of a home or plot send their things too. */
    void toggleHome(Player player, Block block) {
        StorageTown town = townOf(player);
        Found found = town == null || block == null ? null : chests.at(block, town);
        if (found == null || found.spot().place() != ChestPlace.HOME
                || !found.spot().buildingOwners().contains(player.getUniqueId())) {
            player.sendMessage("§cOlhe para um baú dentro de uma casa ou lote seu.");
            return;
        }
        List<Found> all = chests.in(town);
        List<Found> here = all.stream()
                .filter(f -> found.spot().building().equals(f.spot().building())).toList();
        boolean on = here.stream().noneMatch(Found::sends);
        if (on && all.stream().noneMatch(f -> f.isShelf() && f.spot().access().contains(player.getUniqueId())
                && accepts(f.spot().access(), found))) {
            player.sendMessage("§cNenhum armazém desta vila abre só para quem usa esta casa e para todos os donos dela. "
                    + "§7Os baús ficam como estão.");
            return;
        }
        here.forEach(f -> chests.mark(f, StorageChests.SENDS, on));
        player.sendMessage(on ? "§aOs baús desta casa agora também mandam para o armazém. §7Use §f/baus agora§7 para "
                + "esvaziar já." : "§eOs baús desta casa voltam a ficar como você deixar.");
    }

    /** The town the player is in; says so when there is none. */
    StorageTown townOf(Player player) {
        StorageTown town = plugin.getCivsHook().storageTown(
                plugin.getCivsHook().townNameAt(player.getLocation()));
        if (town == null) {
            player.sendMessage("§cEntre em uma vila primeiro.");
        }
        return town;
    }

    StorageTown ownTown(Player player) {
        StorageTown town = townOf(player);
        if (town != null && !isOwner(player, town)) {
            player.sendMessage("§cSó o dono da vila decide isto.");
            return null;
        }
        return town;
    }

    StorageChests chests() {
        return chests;
    }

    StorageKeeper keeper() {
        return keeper;
    }

    static boolean isOwner(Player player, StorageTown town) {
        return town.owners().contains(player.getUniqueId());
    }
}
