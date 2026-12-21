package dev.daniel730.rpgserver.food;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.world.Season;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Lightable;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** /comida and the town cauldron share one menu: active meals on top, recipes below. */
public final class KitchenMenu implements Listener, TabExecutor {

    private static final int SIZE = 27;
    private static final int FIRST_MEAL_SLOT = 3;
    private static final int FIRST_DISH_SLOT = 9;

    private final RpgServerPlugin plugin;
    private final FoodService food;

    /** {@code pot} is null when the menu was opened by command, which only shows the recipes. */
    private static final class Holder implements InventoryHolder {
        private final Location pot;
        private final List<Dish> dishes;
        private Inventory inventory;

        private Holder(Location pot, List<Dish> dishes) {
            this.pot = pot;
            this.dishes = dishes;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    public KitchenMenu(RpgServerPlugin plugin, FoodService food) {
        this.plugin = plugin;
        this.food = food;
    }

    private void open(Player player, Location pot) {
        Holder holder = new Holder(pot, List.copyOf(food.dishes()));
        holder.inventory = Bukkit.createInventory(holder, SIZE,
                Component.text(pot != null ? "Cozinha da vila" : "Comida"));
        render(player, holder);
        player.openInventory(holder.inventory);
    }

    private void render(Player player, Holder holder) {
        List<Meals.Meal> meals = food.meals(player).list();
        for (int i = 0; i < Meals.SLOTS; i++) {
            ItemStack icon;
            if (i < meals.size()) {
                Meals.Meal meal = meals.get(i);
                icon = food.mealIcon(meal.id());
                label(icon, "§a" + food.mealName(meal.id()), List.of("§c+" + Dish.number(meal.hearts()) + " ❤",
                        "§7Faltam " + Math.max(1, Math.round(meal.secondsLeft() / 60f)) + " min"));
            } else {
                icon = new ItemStack(Material.BOWL);
                label(icon, "§7Espaço vazio", List.of("§8Coma algo diferente para somar corações"));
            }
            holder.inventory.setItem(FIRST_MEAL_SLOT + i, icon);
        }
        for (int i = 0; i < holder.dishes.size() && FIRST_DISH_SLOT + i < SIZE; i++) {
            holder.inventory.setItem(FIRST_DISH_SLOT + i, dishIcon(player, holder, holder.dishes.get(i)));
        }
    }

    private static void label(ItemStack stack, String name, List<String> lore) {
        ItemMeta meta = stack.getItemMeta();
        meta.setItemName(name);
        meta.setLore(lore);
        stack.setItemMeta(meta);
    }

    private ItemStack dishIcon(Player player, Holder holder, Dish dish) {
        ItemStack icon = food.item(dish.id(), 1);
        ItemMeta meta = icon.getItemMeta();
        List<Component> lore = new ArrayList<>(meta.lore());
        lore.add(Component.empty());
        dish.ingredients().forEach((ingredient, amount) -> {
            boolean enough = count(player, ingredient) >= amount;
            String custom = food.ingredientName(ingredient);
            Component name = custom != null ? Component.text(custom)
                    : Component.translatable(Material.matchMaterial(ingredient).translationKey());
            lore.add(Component.text((enough ? "✔ " : "✘ ") + amount + "× ").append(name)
                    .color(enough ? NamedTextColor.GREEN : NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false));
        });
        if (dish.season() != null) {
            lore.add(line("Só se cozinha: " + dish.season().displayName(), NamedTextColor.AQUA));
        }
        if (dish.inn()) {
            lore.add(line("Só numa Estalagem", NamedTextColor.LIGHT_PURPLE));
        }
        lore.add(Component.empty());
        String problem = holder.pot == null ? "Caldeirão sobre fogueira acesa, numa vila"
                : problem(player, holder.pot, dish);
        lore.add(problem == null ? line("Clique para cozinhar", NamedTextColor.YELLOW)
                : line(problem, holder.pot == null ? NamedTextColor.DARK_GRAY : NamedTextColor.RED));
        meta.lore(lore);
        icon.setItemMeta(meta);
        return icon;
    }

    private static Component line(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    /** Why this dish can't be cooked here and now, or null. */
    private String problem(Player player, Location pot, Dish dish) {
        if (!isKitchen(pot.getBlock())) {
            return "A fogueira apagou";
        }
        if (dish.season() != null && plugin.getSeasonService().isEnabled()) {
            Season now = plugin.getSeasonService().current();
            if (now != dish.season()) {
                return "Fora da estação (" + now.displayName() + ")";
            }
        }
        if (dish.inn() && !plugin.getCivsHook().isInsideInn(pot)) {
            return "Precisa de uma Estalagem";
        }
        for (Map.Entry<String, Integer> e : dish.ingredients().entrySet()) {
            if (count(player, e.getKey()) < e.getValue()) {
                return "Faltam ingredientes";
            }
        }
        return null;
    }

    private int count(Player player, String ingredient) {
        int total = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (food.matches(stack, ingredient)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    private void cook(Player player, Holder holder, Dish dish) {
        String problem = problem(player, holder.pot, dish);
        if (problem != null) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f);
            return;
        }
        List<ItemStack> leftovers = new ArrayList<>();
        dish.ingredients().forEach((ingredient, amount) -> {
            int missing = amount;
            ItemStack[] contents = player.getInventory().getStorageContents();
            for (int slot = 0; slot < contents.length && missing > 0; slot++) {
                ItemStack stack = contents[slot];
                if (food.matches(stack, ingredient)) {
                    int used = Math.min(missing, stack.getAmount());
                    missing -= used;
                    stack.setAmount(stack.getAmount() - used);
                    player.getInventory().setItem(slot, stack.getAmount() > 0 ? stack : null);
                }
            }
            Material material = Material.matchMaterial(ingredient);
            if (material != null && material.getCraftingRemainingItem() != null) {
                leftovers.add(new ItemStack(material.getCraftingRemainingItem(), amount));
            }
        });
        FoodService.give(player, food.item(dish.id(), 1));
        leftovers.forEach(stack -> FoodService.give(player, stack));
        player.playSound(player.getLocation(), Sound.BLOCK_BREWING_STAND_BREW, 0.8f, 1.2f);
    }

    // ---- cauldron -----------------------------------------------------------

    private static boolean isKitchen(Block pot) {
        return pot.getType().name().endsWith("CAULDRON") && pot.getType() != Material.LAVA_CAULDRON
                && pot.getRelative(BlockFace.DOWN).getType().name().endsWith("CAMPFIRE")
                && pot.getRelative(BlockFace.DOWN).getBlockData() instanceof Lightable fire && fire.isLit();
    }

    @EventHandler(ignoreCancelled = true)
    public void onUsePot(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (!food.isEnabled() || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.getPlayer().isSneaking() || block == null || !isKitchen(block)) {
            return;
        }
        String held = event.getPlayer().getInventory().getItemInMainHand().getType().name();
        if (held.endsWith("BUCKET") || held.endsWith("BOTTLE") || held.equals("POTION")) {
            return; // filling and emptying the cauldron still works
        }
        event.setCancelled(true);
        if (plugin.getCivsHook().townNameAt(block.getLocation()) == null) {
            event.getPlayer().sendMessage("§eSó dá para cozinhar pratos dentro de uma vila.");
            return;
        }
        open(event.getPlayer(), block.getLocation());
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder(false) instanceof Holder holder)) {
            return;
        }
        event.setCancelled(true);
        int index = event.getRawSlot() - FIRST_DISH_SLOT;
        if (holder.pot == null || index < 0 || event.getRawSlot() >= SIZE || index >= holder.dishes.size()) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        if (event.isLeftClick() || event.isRightClick()) {
            cook(player, holder, holder.dishes.get(index));
            render(player, holder);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder(false) instanceof Holder) {
            event.setCancelled(true);
        }
    }

    // ---- /comida ------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!food.isEnabled()) {
            sender.sendMessage("§eA alimentação está desligada.");
            return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("dar") && sender.hasPermission("rpg.admin")) {
            Player target = args.length > 3 ? Bukkit.getPlayerExact(args[3]) : sender instanceof Player p ? p : null;
            int amount = args.length > 2 && args[2].matches("\\d{1,2}") ? Integer.parseInt(args[2]) : 1;
            ItemStack stack = food.item(args[1], amount);
            if (stack == null || target == null) {
                sender.sendMessage("§e/comida dar <id> [quantidade] [jogador]");
            } else {
                FoodService.give(target, stack);
            }
            return true;
        }
        if (sender instanceof Player player) {
            open(player, null);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("rpg.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return List.of("dar");
        }
        return args.length == 2 ? food.dishes().stream().map(Dish::id).filter(id -> id.startsWith(args[1])).toList()
                : args.length == 4 ? null : List.of();
    }
}
