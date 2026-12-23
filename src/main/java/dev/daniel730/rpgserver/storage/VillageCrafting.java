package dev.daniel730.rpgserver.storage;

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent;
import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.StorageTown;
import dev.daniel730.rpgserver.storage.CraftPlanner.Stock;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryInteractEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The crafting tables of a town also use its chests: a recipe clicked in the recipe book is laid out with what the
 * player has and, for the rest, with what is in the chests they may open. What is not used goes back.
 */
public final class VillageCrafting implements Listener {

    private static final int CELLS = 9;

    private final RpgServerPlugin plugin;
    private final VillageStorageService storage;
    private final Map<UUID, Table> tables = new HashMap<>();

    /** A crafting table someone has open. {@code from}: chests that lent what is on it. */
    private record Table(Player player, CraftingInventory grid, String town, CraftLoan<ItemStack> loan,
                         Set<Block> from) { }

    public VillageCrafting(RpgServerPlugin plugin, VillageStorageService storage) {
        this.plugin = plugin;
        this.storage = storage;
    }

    public void stop() {
        tables.values().forEach(this::giveBack);
        tables.clear();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        Location at = event.getInventory().getLocation();
        if (!(event.getInventory() instanceof CraftingInventory grid) || !(event.getPlayer() instanceof Player player)
                || at == null || at.getBlock().getType() != Material.CRAFTING_TABLE) {
            return;
        }
        StorageTown town = plugin.getCivsHook().storageTown(plugin.getCivsHook().townNameAt(at));
        if (town == null || !town.people().contains(player.getUniqueId())) {
            return;
        }
        tables.put(player.getUniqueId(),
                new Table(player, grid, town.name(), new CraftLoan<>(), new LinkedHashSet<>()));
        if (event.titleOverride() == null && !storage.chestsToCraftWith(player, town).isEmpty()) {
            event.titleOverride(Component.text("Bancada + baús da vila"));
        }
        storage.withWarehouses(town, () -> { }); // so that they are there by the first click
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        Table table = tables.get(event.getPlayer().getUniqueId());
        if (table != null && table.grid().equals(event.getInventory())) {
            tables.remove(event.getPlayer().getUniqueId());
            giveBack(table);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClick(InventoryClickEvent event) {
        look(event);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDrag(InventoryDragEvent event) {
        look(event);
    }

    /** Before the table changes, sees what the last change took from it. */
    private void look(InventoryInteractEvent event) {
        Table table = tables.get(event.getWhoClicked().getUniqueId());
        if (table != null) {
            table.loan().owed(count(table.grid().getMatrix()));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRecipe(PlayerRecipeBookClickEvent event) {
        Player player = event.getPlayer();
        Table table = tables.get(player.getUniqueId());
        if (table == null || !table.grid().equals(player.getOpenInventory().getTopInventory())
                || !player.hasDiscoveredRecipe(event.getRecipe())) {
            return;
        }
        Recipe recipe = Bukkit.getRecipe(event.getRecipe());
        RecipeChoice[] layout = layout(recipe);
        StorageTown town = plugin.getCivsHook().storageTown(table.town());
        if (layout == null || town == null) {
            giveBack(table);
            return;
        }
        boolean[] inEvent = {true};
        boolean[] done = {false};
        storage.withWarehouses(town, () -> {
            done[0] = true;
            if (inEvent[0]) {
                event.setCancelled(lay(table, town, recipe, layout, event.isMakeAll()));
            } else if (tables.get(player.getUniqueId()) == table
                    && !lay(table, town, recipe, layout, event.isMakeAll())) {
                player.sendActionBar(Component.text("Falta material, com você e nos baús da vila", NamedTextColor.RED));
            }
        });
        inEvent[0] = false;
        if (!done[0]) {
            event.setCancelled(true);
        }
    }

    /** False when it is better left to the game: the player has everything, or there is not enough anywhere. */
    private boolean lay(Table table, StorageTown town, Recipe recipe, RecipeChoice[] layout, boolean all) {
        Player player = table.player();
        CraftingInventory grid = table.grid();
        boolean lent = !table.loan().owed(count(grid.getMatrix())).isEmpty();
        int now = sameRecipe(grid.getRecipe(), recipe) ? Arrays.stream(grid.getMatrix())
                .filter(VillageCrafting::isThere).mapToInt(ItemStack::getAmount).min().orElse(0) : 0;
        giveBack(table);

        List<Chest> chests = storage.chestsToCraftWith(player, town).stream()
                .flatMap(f -> f.blocks().stream()).map(b -> (Chest) b.getState(false)).toList();
        Map<ItemStack, Integer> own = new LinkedHashMap<>();
        add(own, grid.getMatrix());
        add(own, player.getInventory().getStorageContents());
        Map<ItemStack, Integer> everything = new LinkedHashMap<>(own);
        chests.forEach(chest -> add(everything, chest.getBlockInventory().getContents()));

        List<ItemStack> kinds = List.copyOf(everything.keySet());
        List<RecipeChoice> needs = Arrays.stream(layout).filter(c -> c != null).toList();
        List<Set<Integer>> cells = needs.stream().map(choice -> fitting(choice, kinds)).toList();
        List<Stock> stock = stock(kinds, everything);
        int most = CraftPlanner.most(cells, stock);
        int times = all ? most : Math.min(now + 1, most);
        if (times == 0 || !lent && CraftPlanner.fill(cells, stock(kinds, own), times) != null) {
            return false;
        }
        int[] picked = CraftPlanner.fill(cells, stock, times);
        ItemStack[] matrix = new ItemStack[CELLS];
        for (int slot = 0, cell = 0; slot < CELLS; slot++) {
            if (layout[slot] != null) {
                matrix[slot] = kinds.get(picked[cell++]).asQuantity(times);
            }
        }

        // the player's own first, and what was on the table goes to their pockets
        ItemStack[] onTable = copy(grid.getMatrix());
        Inventory pockets = Bukkit.createInventory(null, 36);
        pockets.setContents(copy(player.getInventory().getStorageContents()));
        ItemStack[] carried = pockets.getContents();
        Map<ItemStack, Integer> missing = new LinkedHashMap<>();
        count(matrix).forEach((kind, amount) -> {
            int left = take(carried, kind, take(onTable, kind, amount));
            if (left > 0) {
                missing.put(kind, left);
            }
        });
        pockets.setContents(carried);
        if (!pockets.addItem(Arrays.stream(onTable).filter(VillageCrafting::isThere).toArray(ItemStack[]::new))
                .isEmpty()) {
            player.sendActionBar(Component.text("Abra espaço na mochila para trocar de receita", NamedTextColor.RED));
            return true;
        }
        player.getInventory().setStorageContents(pockets.getContents());
        missing.forEach((kind, amount) -> takeFrom(chests, kind, amount, table.from()));
        grid.setMatrix(matrix);
        table.loan().lay(missing, count(matrix));
        if (!missing.isEmpty()) {
            player.sendActionBar(Component.text("Dos baús da vila: ", NamedTextColor.GOLD).append(Component.join(
                    JoinConfiguration.commas(true), missing.entrySet().stream().map(e -> Component.textOfChildren(
                            Component.text(e.getValue() + " "), e.getKey().effectiveName())).toList())));
        }
        return true;
    }

    /** What the chests lent and was not used. What no longer fits there stays for the player. */
    private void giveBack(Table table) {
        ItemStack[] matrix = copy(table.grid().getMatrix());
        Map<ItemStack, Integer> owed = table.loan().owed(count(matrix));
        if (!owed.isEmpty()) {
            owed.forEach((kind, amount) -> {
                int left = amount;
                for (Block block : table.from()) {
                    if (left > 0 && block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4)
                            && block.getType() == Material.CHEST && block.getState(false) instanceof Chest chest) {
                        left = chest.getBlockInventory().addItem(kind.asQuantity(left)).values().stream()
                                .mapToInt(ItemStack::getAmount).sum();
                        plugin.getCivsHook().chestChanged(block);
                    }
                }
                take(matrix, kind, amount - left);
            });
            table.grid().setMatrix(matrix);
        }
        table.loan().clear();
        table.from().clear();
    }

    private void takeFrom(List<Chest> chests, ItemStack kind, int amount, Set<Block> from) {
        int left = amount;
        for (Chest chest : chests) {
            ItemStack[] contents = copy(chest.getBlockInventory().getContents());
            int before = left;
            left = take(contents, kind, left);
            if (left < before) {
                chest.getBlockInventory().setContents(contents);
                from.add(chest.getBlock());
                plugin.getCivsHook().chestChanged(chest.getBlock());
            }
        }
    }

    // ---- items ----------------------------------------------------------------

    /** What goes in each cell, or null for recipes that are not a list of ingredients. */
    private static RecipeChoice[] layout(Recipe recipe) {
        RecipeChoice[] out = new RecipeChoice[CELLS];
        if (recipe instanceof ShapedRecipe shaped) {
            String[] rows = shaped.getShape();
            for (int row = 0; row < rows.length; row++) {
                for (int col = 0; col < rows[row].length(); col++) {
                    out[row * 3 + col] = shaped.getChoiceMap().get(rows[row].charAt(col));
                }
            }
            return out;
        }
        return recipe instanceof ShapelessRecipe shapeless ? shapeless.getChoiceList().toArray(out) : null;
    }

    private static boolean sameRecipe(Recipe a, Recipe b) {
        return a instanceof org.bukkit.Keyed one && b instanceof org.bukkit.Keyed other
                && one.getKey().equals(other.getKey());
    }

    /** Like the game, leaves alone what is worn, enchanted or named, unless the recipe asks for exactly that. */
    private Set<Integer> fitting(RecipeChoice choice, List<ItemStack> kinds) {
        Set<Integer> out = new HashSet<>();
        for (int i = 0; i < kinds.size(); i++) {
            ItemStack kind = kinds.get(i);
            if ((choice instanceof RecipeChoice.ExactChoice || !kind.hasItemMeta()) && choice.test(kind)
                    && !plugin.getCivsHook().isCivsItem(kind)) {
                out.add(i);
            }
        }
        return out;
    }

    private static List<Stock> stock(List<ItemStack> kinds, Map<ItemStack, Integer> amounts) {
        return kinds.stream().map(k -> new Stock(amounts.getOrDefault(k, 0), k.getMaxStackSize())).toList();
    }

    private static Map<ItemStack, Integer> count(ItemStack[] stacks) {
        Map<ItemStack, Integer> out = new LinkedHashMap<>();
        add(out, stacks);
        return out;
    }

    private static void add(Map<ItemStack, Integer> to, ItemStack[] stacks) {
        for (ItemStack stack : stacks) {
            if (isThere(stack)) {
                to.merge(stack.asOne(), stack.getAmount(), Integer::sum);
            }
        }
    }

    /** Returns how many were not there. */
    private static int take(ItemStack[] stacks, ItemStack kind, int amount) {
        int left = amount;
        for (int i = 0; i < stacks.length && left > 0; i++) {
            if (isThere(stacks[i]) && stacks[i].isSimilar(kind)) {
                int taken = Math.min(left, stacks[i].getAmount());
                stacks[i] = taken == stacks[i].getAmount() ? null : stacks[i].asQuantity(stacks[i].getAmount() - taken);
                left -= taken;
            }
        }
        return left;
    }

    private static ItemStack[] copy(ItemStack[] stacks) {
        return Arrays.stream(stacks).map(s -> isThere(s) ? s.clone() : null).toArray(ItemStack[]::new);
    }

    private static boolean isThere(ItemStack stack) {
        return stack != null && !stack.isEmpty();
    }
}
