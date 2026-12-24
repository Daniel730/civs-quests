package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.RegionBounds;
import dev.daniel730.rpgserver.hook.CivsHook.StorageTown;
import dev.daniel730.rpgserver.hook.CivsHook.Workplace;
import dev.daniel730.rpgserver.obra.ObraService;
import dev.daniel730.rpgserver.storage.StorageChests.Found;
import dev.daniel730.rpgserver.storage.WorkBook.Entry;
import dev.daniel730.rpgserver.storage.WorkBox.Good;
import dev.daniel730.rpgserver.storage.WorkBox.Stack;
import dev.daniel730.rpgserver.storage.WorkShift.Formula;
import dev.daniel730.rpgserver.storage.WorkShift.Goods;
import dev.daniel730.rpgserver.storage.WorkShift.Kind;
import dev.daniel730.rpgserver.storage.WorkShift.Site;
import dev.daniel730.rpgserver.storage.WorkShift.Trip;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;

/**
 * The residents of a town work in it: they bring the harvest of the farms to the warehouse, take tools and supplies to
 * the buildings that stopped, sell what is left over and, with practice, craft what is missing. Also with nobody
 * online.
 *
 * <p>Off until an owner of the town turns it on. The money of a day is limited by how many people work, whatever the
 * farms make. {@link WorkShift} decides what is carried; here it is read from the chests and written to them.
 */
public final class VillageWorkService {

    private static final long APART_TICKS = 100;

    private final RpgServerPlugin plugin;
    private final VillageStorageService storage;
    private final File file;
    private final File ownRules;
    private Map<String, WorkBook.Town> towns = new LinkedHashMap<>();
    private WorkBook book;
    /** Looking recipes up is slow; the ones of the game do not change. */
    private final Handbook handbook = new Handbook();
    private BukkitTask task;
    private long round;

    public VillageWorkService(RpgServerPlugin plugin, VillageStorageService storage) {
        this.plugin = plugin;
        this.storage = storage;
        this.file = new File(plugin.getDataFolder(), "trabalho-estado.yml");
        this.ownRules = new File(plugin.getDataFolder(), "trabalho.yml");
    }

    public void start() {
        stop();
        book = new WorkBook(ownRules.isFile() ? YamlConfiguration.loadConfiguration(ownRules)
                : YamlConfiguration.loadConfiguration(new InputStreamReader(Objects.requireNonNull(
                VillageWorkService.class.getResourceAsStream("/trabalho.yml")), StandardCharsets.UTF_8)));
        Map<String, WorkBook.Town> read = WorkBook.read(YamlConfiguration.loadConfiguration(file));
        read.forEach((name, town) -> {
            if (towns.containsKey(name)) {
                town.last.addAll(towns.get(name).last);
                town.worked = towns.get(name).worked;
            }
        });
        towns = read;
        long every = book.minutes * 60L * 20;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::round, every, every);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void save() {
        try {
            WorkBook.write(towns).save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Trabalho: não deu para gravar trabalho-estado.yml.", e);
        }
    }

    // ---- when -----------------------------------------------------------------

    private void round() {
        round++;
        Set<String> here = new HashSet<>();
        Bukkit.getOnlinePlayers().forEach(p -> here.add(plugin.getCivsHook().townNameAt(p.getLocation())));
        long wait = 0;
        for (Map.Entry<String, WorkBook.Town> e : towns.entrySet()) {
            boolean seen = here.contains(e.getKey());
            if (e.getValue().on && (seen || round % book.awayEvery == 0)) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> shift(e.getKey(), seen ? 1 : book.awayEvery), wait);
                wait += APART_TICKS; // never two towns in the same tick
            }
        }
    }

    private void shift(String name, int shifts) {
        WorkBook.Town record = towns.get(name);
        StorageTown town = plugin.getCivsHook().storageTown(name);
        if (record == null || !record.on || town == null || town.warehouses().isEmpty()) {
            return;
        }
        List<Workplace> places = plugin.getCivsHook().workplaces(name);
        List<RegionBounds> load = new ArrayList<>(town.warehouses());
        places.forEach(p -> load.add(p.farm() ? p.bounds() : aroundChest(p.at())));
        storage.withLoaded(town.center().getWorld(), load, () -> work(town, record, places, shifts));
    }

    /** The chest and its other half. */
    private static RegionBounds aroundChest(Location at) {
        return new RegionBounds(at.getBlockX() - 1, at.getBlockY(), at.getBlockZ() - 1,
                at.getBlockX() + 1, at.getBlockY(), at.getBlockZ() + 1);
    }

    // ---- what -----------------------------------------------------------------

    /** A chest as it was read. {@code box} covers all its halves. */
    private record Source(List<Chest> halves, List<ItemStack[]> before, WorkBox<ItemStack> box) { }

    private void work(StorageTown town, WorkBook.Town record, List<Workplace> places, int shifts) {
        long now = System.currentTimeMillis();
        if (!record.on || now - record.worked < book.minutes * 30_000L) {
            return; // turning it off and on again does not make them work more
        }
        record.worked = now;
        record.today(LocalDate.now().toEpochDay());
        World world = town.center().getWorld();
        Map<Set<UUID>, List<Found>> pools = new LinkedHashMap<>();
        for (Found found : storage.chests().in(town)) {
            if (found.isShelf() && !found.spot().access().isEmpty()) {
                pools.computeIfAbsent(found.spot().access(), a -> new ArrayList<>()).add(found);
            }
        }
        // each building works with the warehouse that most people share and all its owners may open
        List<Set<UUID>> biggest = new ArrayList<>(pools.keySet());
        biggest.sort(Comparator.comparingInt((Set<UUID> a) -> -a.size()));
        Map<Set<UUID>, List<Workplace>> groups = new LinkedHashMap<>();
        for (Workplace place : places) {
            biggest.stream().filter(a -> !place.owners().isEmpty() && a.containsAll(place.owners())
                            && town.people().containsAll(a)).findFirst()
                    .ifPresent(a -> groups.computeIfAbsent(a, x -> new ArrayList<>()).add(place));
        }
        int workers = book.workers(record.trips, plugin.getCivsHook().residents(town.name()));
        int loads = 0;
        for (Map.Entry<Set<UUID>, List<Workplace>> group : groups.entrySet()) {
            WorkShift.Rules rules = book.shift(record, workers, shifts);
            if (rules.loads() > loads) {
                WorkShift.Rules left = new WorkShift.Rules(rules.level(), rules.loads() - loads, rules.coins(),
                        rules.keep(), rules.reserve(), rules.minLoad(), rules.maxLoad(),
                        plugin.getVaultHook().isEnabled() ? rules.prices() : Map.of());
                loads += work(town, record, world, pools.get(group.getKey()), group.getValue(), left);
            }
        }
        record.idle = loads == 0;
        if (loads > 0) {
            save();
        }
    }

    private int work(StorageTown town, WorkBook.Town record, World world, List<Found> shelves,
                     List<Workplace> places, WorkShift.Rules rules) {
        List<Source> sources = new ArrayList<>();
        List<WorkBox<ItemStack>> storeroom = new ArrayList<>();
        for (Found shelf : shelves) {
            Source source = read(shelf.blocks(), shelf.sign() != null ? shelf.sign() : shelf.before());
            if (source != null) {
                sources.add(source);
                storeroom.add(source.box());
            }
        }
        Map<String, Workplace> byId = new HashMap<>();
        List<Site<ItemStack>> sites = new ArrayList<>();
        List<Workplace> anyOrder = new ArrayList<>(places);
        Collections.shuffle(anyOrder); // so that everybody gets their turn
        for (Workplace place : anyOrder) {
            Site<ItemStack> site = site(place, town, sources);
            if (site != null) {
                byId.put(site.id(), place);
                sites.add(site);
            }
        }
        if (storeroom.isEmpty() || sites.isEmpty()) {
            return 0;
        }
        WorkShift<ItemStack> shift = new WorkShift<>(sites, storeroom, rules, handbook);
        List<Trip> trips = shift.run();
        if (trips.isEmpty() || !write(world, sources, shift.ledger())) {
            return 0;
        }
        List<Entry> entries = new ArrayList<>();
        Location warehouse = shelves.getFirst().first().getLocation();
        String[] who = plugin.getObraService() == null ? new String[trips.size()]
                : plugin.getObraService().errands(town.name(), trips.stream().map(t -> new ObraService.Load(
                        at(byId.get(t.from()), warehouse), at(byId.get(t.to()), warehouse), t.item())).toList());
        for (Trip trip : trips) {
            Workplace from = byId.get(trip.from());
            Workplace to = byId.get(trip.to());
            if (trip.kind() == Kind.SALE) {
                pay(from.owners(), trip.coins());
            }
            entries.add(new Entry(who[entries.size()], trip.kind(), from == null ? null : from.type(),
                    to == null ? null : to.type(), trip.item(), trip.amount(), trip.coins(), trip.crafted()));
        }
        int before = book.level(record.trips);
        WorkBook.note(record, shift, entries);
        int level = book.level(record.trips);
        if (level > before) {
            WorkBook.Level now = book.levels.get(level - 1);
            Component news = Component.text("Os moradores de " + town.name() + " chegaram ao nível " + level + ", "
                    + now.name() + ": " + now.gives() + ".", NamedTextColor.GOLD);
            town.owners().stream().map(Bukkit::getPlayer).filter(Objects::nonNull).forEach(p -> p.sendMessage(news));
        }
        return shift.loads();
    }

    private static Location at(Workplace place, Location warehouse) {
        return place == null ? warehouse : place.at();
    }

    private void pay(Set<UUID> owners, double coins) {
        for (UUID owner : owners) {
            plugin.getVaultHook().getEconomy().depositPlayer(Bukkit.getOfflinePlayer(owner), coins / owners.size());
        }
    }

    // ---- chests ---------------------------------------------------------------

    /** Null when the building has no chest that may be used now. */
    private Site<ItemStack> site(Workplace place, StorageTown town, List<Source> sources) {
        List<Block> main = open(place.at().getBlock());
        Source input = main == null ? null : read(main, null);
        if (input == null) {
            return null;
        }
        List<Source> all = new ArrayList<>(List.of(input));
        if (place.farm()) {
            Set<Block> seen = new HashSet<>(main);
            for (Block block : chestsIn(place)) {
                List<Block> parts = seen.contains(block) ? null : open(block);
                if (parts != null && seen.addAll(parts)) {
                    Source store = read(parts, null);
                    if (store != null) {
                        all.add(store);
                    }
                }
            }
        }
        // the same chest may be within two buildings
        Set<Block> taken = new HashSet<>();
        sources.forEach(s -> s.halves().forEach(h -> taken.add(h.getBlock())));
        if (input.halves().stream().anyMatch(h -> taken.contains(h.getBlock()))) {
            return null;
        }
        all.removeIf(s -> s.halves().stream().anyMatch(h -> taken.contains(h.getBlock())));
        sources.addAll(all);
        Location at = place.at();
        return new Site<>(at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ(), input.box(),
                all.stream().skip(1).map(Source::box).toList(), place.recipes(), place.supplied());
    }

    /** Chests of a farm that belong to it, closest to the main one first, as Civs looks for them. */
    private List<Block> chestsIn(Workplace place) {
        RegionBounds b = place.bounds();
        World world = place.at().getWorld();
        List<Block> out = new ArrayList<>();
        for (int cx = b.minX() >> 4; cx <= b.maxX() >> 4; cx++) {
            for (int cz = b.minZ() >> 4; cz <= b.maxZ() >> 4; cz++) {
                if (world.isChunkLoaded(cx, cz)) {
                    for (BlockState tile : world.getChunkAt(cx, cz).getTileEntities(t -> t.getType() == Material.CHEST
                            && b.contains(t.getX(), t.getY(), t.getZ()), false)) {
                        if (plugin.getCivsHook().isInOtherRegion(tile.getLocation(), place.at())) {
                            continue;
                        }
                        out.add(tile.getBlock());
                    }
                }
            }
        }
        out.sort(Comparator.comparingDouble(c -> c.getLocation().distanceSquared(place.at())));
        return out;
    }

    /** Both halves, or null when it is not a chest, is not loaded or somebody wants it left alone. */
    private List<Block> open(Block block) {
        if (!block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)
                || block.getType() != Material.CHEST) {
            return null;
        }
        List<Block> parts = StorageChests.parts(block);
        return parts == null || parts.stream().map(p -> (Chest) p.getState(false)).anyMatch(c -> c.isLocked()
                || c.hasLootTable() || c.getPersistentDataContainer().has(
                        storage.chests().key(StorageChests.PRIVATE))) ? null : parts;
    }

    /** Null while somebody has it open. */
    private Source read(List<Block> blocks, StorageCategory category) {
        List<Chest> halves = blocks.stream().map(b -> (Chest) b.getState(false)).toList();
        List<ItemStack[]> before = new ArrayList<>();
        List<Stack<ItemStack>> slots = new ArrayList<>();
        for (Chest half : halves) {
            if (!half.getInventory().getViewers().isEmpty() || !half.getBlockInventory().getViewers().isEmpty()) {
                return null;
            }
            ItemStack[] here = VillageCrafting.copy(half.getBlockInventory().getContents());
            before.add(here);
            for (ItemStack stack : here) {
                slots.add(stack == null || stack.isEmpty() ? null : new Stack<>(good(stack), stack.getAmount()));
            }
        }
        return new Source(halves, before, new WorkBox<>(slots, category));
    }

    private static Good<ItemStack> good(ItemStack stack) {
        return new Good<>(stack.asOne(), stack.getType(), stack.getMaxStackSize(), isCommon(stack));
    }

    /** Only the item, at most a bit worn. */
    private static boolean isCommon(ItemStack stack) {
        if (!stack.hasItemMeta()) {
            return true;
        }
        ItemStack plain = stack.asOne();
        ItemMeta meta = plain.getItemMeta();
        if (!(meta instanceof Damageable worn) || !worn.hasDamage()) {
            return false;
        }
        worn.setDamage(0);
        plain.setItemMeta(meta);
        return plain.isSimilar(new ItemStack(stack.getType()));
    }

    private boolean write(World world, List<Source> sources, Map<ItemStack, Integer> ledger) {
        Map<ItemStack, Integer> expected = new HashMap<>(ledger);
        Map<ItemStack, Integer> found = new HashMap<>();
        Map<Chest, ItemStack[]> changes = new LinkedHashMap<>();
        for (Source source : sources) {
            List<Stack<ItemStack>> slots = source.box().slots();
            for (int h = 0; h < source.halves().size(); h++) {
                ItemStack[] before = source.before().get(h);
                ItemStack[] after = new ItemStack[before.length];
                for (int i = 0; i < before.length; i++) {
                    Stack<ItemStack> stack = slots.get(h * before.length + i);
                    after[i] = stack == null ? null : stack.good().kind().asQuantity(stack.amount());
                }
                count(expected, before);
                count(found, after);
                if (!Arrays.equals(before, after)) {
                    changes.put(source.halves().get(h), after);
                }
            }
        }
        expected.values().removeIf(n -> n == 0);
        if (!expected.equals(found)) {
            plugin.getLogger().severe("Trabalho: o turno não bateu com o que havia nos baús, nada foi mexido.");
            return false;
        }
        return storage.keeper().replace(world, changes);
    }

    private static void count(Map<ItemStack, Integer> into, ItemStack[] stacks) {
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty()) {
                into.merge(stack.asOne(), stack.getAmount(), Integer::sum);
            }
        }
    }

    /** Items and crafting as the game knows them. */
    private static final class Handbook implements Goods<ItemStack> {

        private final Map<Material, Good<ItemStack>> goods = new HashMap<>();
        private final Map<Material, List<Formula>> formulas = new HashMap<>();

        @Override
        public Good<ItemStack> of(Material type) {
            return goods.computeIfAbsent(type, t -> good(new ItemStack(t)));
        }

        @Override
        public StorageCategory category(Material type) {
            return StorageCategory.of(type);
        }

        @Override
        public List<Formula> formulas(Material type) {
            List<Formula> known = formulas.get(type);
            if (known == null) {
                known = new ArrayList<>();
                for (Recipe recipe : Bukkit.getRecipesFor(new ItemStack(type))) {
                    Formula formula = formula(recipe);
                    if (formula != null) {
                        known.add(formula);
                    }
                }
                formulas.put(type, known);
            }
            return known;
        }

        /** Null for what a person would not do for the town, such as breaking up a block of iron. */
        private static Formula formula(Recipe recipe) {
            RecipeChoice[] layout = VillageCrafting.layout(recipe);
            if (layout == null || recipe.getResult().hasItemMeta()) {
                return null;
            }
            List<Set<Material>> cells = new ArrayList<>();
            for (RecipeChoice choice : layout) {
                if (choice == null) {
                    continue;
                }
                if (!(choice instanceof RecipeChoice.MaterialChoice any) || any.getChoices().stream().anyMatch(
                        m -> m.name().endsWith("_BLOCK") || m.getCraftingRemainingItem() != null)) {
                    return null;
                }
                cells.add(new HashSet<>(any.getChoices()));
            }
            return cells.isEmpty() ? null : new Formula(cells, recipe.getResult().getAmount());
        }
    }

    // ---- /trabalho ------------------------------------------------------------

    void status(Player player) {
        StorageTown town = storage.townOf(player);
        if (town == null) {
            return;
        }
        WorkBook.Town record = towns.getOrDefault(town.name(), new WorkBook.Town());
        record.today(LocalDate.now().toEpochDay());
        int residents = plugin.getCivsHook().residents(town.name());
        int workers = book.workers(record.trips, residents);
        int level = book.level(record.trips);
        player.sendMessage("§6§lTrabalho em " + town.name() + "§r " + (record.on ? "§aligado" : "§7desligado")
                + "§7, nível §f" + level + " §7(" + book.levels.get(level - 1).name() + ")");
        if (town.warehouses().isEmpty()) {
            player.sendMessage("§eFalta um Armazém: §7é para lá que vai a colheita.");
        }
        player.sendMessage(residents == 0 ? "§eAinda não há moradores: §7construa uma casa para alguém vir trabalhar."
                : "§7Trabalham §f" + workers + "§7 de §f" + residents + "§7 moradores. Fazem o que já sabem:");
        for (int i = 0; i < level && residents > 0; i++) {
            player.sendMessage("§8• §7" + book.levels.get(i).gives());
        }
        if (record.on) {
            player.sendMessage("§7Hoje: §f" + record.harvested + "§7 itens guardados, §f" + record.supplied
                    + "§7 levados às construções, §f" + Math.round(record.sales) + "§7 moedas em vendas.");
            player.sendMessage("§7Renda do dia usada: §f" + Math.round(record.coins) + " de "
                    + Math.round(workers * book.coinsPerWorker) + " moedas§7. Conta as vendas e o que vai para quem paga.");
            record.last.forEach(e -> player.sendMessage(line(player, e)));
            if (record.idle) {
                player.sendMessage("§7No último turno ninguém levou nada: ou as construções tinham menos de §f"
                        + book.minLoad + "§7 itens prontos, ou o armazém está quase cheio.");
            }
        }
        if (level < book.levels.size()) {
            WorkBook.Level next = book.levels.get(level);
            player.sendMessage("§7Próximo nível, §f" + next.name() + "§7: " + next.gives() + ". Faltam §f"
                    + (next.trips() - record.trips) + "§7 viagens.");
        }
        if (VillageStorageService.isOwner(player, town)) {
            player.sendMessage(record.on
                    ? VillageStorageService.button("Desligar", "/trabalho desligar", "Os itens ficam onde estão")
                    : VillageStorageService.button("Pôr os moradores para trabalhar", "/trabalho ligar",
                    "Guardam " + book.keep + " de cada item e só vendem o que passar disso"));
        }
    }

    private Component line(Player player, Entry e) {
        String who = e.who() == null ? "Um morador" : e.who();
        Component what = Component.textOfChildren(Component.text(e.amount() + " "),
                Component.translatable(e.item().translationKey())).color(NamedTextColor.WHITE);
        String from = e.from() == null ? "o armazém" : plugin.getCivsHook().buildingName(player, e.from());
        String to = e.to() == null ? "o armazém" : plugin.getCivsHook().buildingName(player, e.to());
        return Component.textOfChildren(Component.text("• ", NamedTextColor.DARK_GRAY),
                Component.text(who + switch (e.kind()) {
                    case HARVEST -> " guardou ";
                    case SUPPLY -> e.crafted() ? " fez e levou " : " levou ";
                    case SALE -> " vendeu ";
                }), what, Component.text(switch (e.kind()) {
                    case HARVEST -> " (" + from + ")";
                    case SUPPLY -> " para " + to;
                    case SALE -> " por " + Math.round(e.coins()) + " moedas (" + from + ")";
                })).colorIfAbsent(NamedTextColor.GRAY);
    }

    void turn(Player player, boolean on) {
        StorageTown town = storage.ownTown(player);
        if (town == null) {
            return;
        }
        if (on && town.warehouses().isEmpty()) {
            player.sendMessage("§cFalta um Armazém. §7É para lá que os moradores levam a colheita.");
            return;
        }
        towns.computeIfAbsent(town.name(), n -> new WorkBook.Town()).on = on;
        save();
        if (!on) {
            player.sendMessage("§eOs moradores pararam de trabalhar. §7Os itens ficam onde estão.");
            return;
        }
        player.sendMessage("§aOs moradores começaram a trabalhar. §7Veja o que fizeram em §f/trabalho§7.");
        shift(town.name(), 1);
    }

    /** Keeps the building the player is in out of the work, or lets it back in. */
    void toggleBuilding(Player player) {
        StorageTown town = storage.townOf(player);
        if (town == null) {
            return;
        }
        Location at = player.getLocation();
        Workplace place = plugin.getCivsHook().workplaces(town.name()).stream()
                .filter(p -> p.bounds().contains(at.getBlockX(), at.getBlockY(), at.getBlockZ()))
                .filter(p -> p.owners().contains(player.getUniqueId()) || VillageStorageService.isOwner(player, town))
                .min(Comparator.comparingDouble(p -> p.at().distanceSquared(at))).orElse(null);
        List<Block> parts = place == null || !place.at().isChunkLoaded() ? null
                : StorageChests.parts(place.at().getBlock());
        if (parts == null) {
            player.sendMessage("§cEntre em uma construção sua que produza ou use itens.");
            return;
        }
        boolean out = parts.stream().noneMatch(p -> ((Chest) p.getState(false)).getPersistentDataContainer()
                .has(storage.chests().key(StorageChests.PRIVATE)));
        storage.chests().mark(parts, StorageChests.PRIVATE, out);
        String name = plugin.getCivsHook().buildingName(player, place.type());
        player.sendMessage(out ? "§eOs moradores não mexem mais em §f" + name + "§e."
                : "§aOs moradores voltam a trabalhar em §f" + name + "§a.");
    }
}
