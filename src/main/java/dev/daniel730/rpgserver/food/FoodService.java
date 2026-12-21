package dev.daniel730.rpgserver.food;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.FoodComponent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Valheim-style food: up to three different meals, each giving extra hearts and maybe a bonus.
 * Meals live on the player, only count down while online and survive death. Vanilla hunger is untouched.
 */
public final class FoodService implements Listener {

    private static final String SIMPLE = "simples:";
    private static final String MODIFIER = "food_";
    private static final int STACK = 16;

    private final RpgServerPlugin plugin;
    private final NamespacedKey itemKey;
    private final NamespacedKey mealsKey;
    private final Map<String, Dish> dishes = new LinkedHashMap<>();
    private final Map<UUID, Meals> online = new HashMap<>();
    private final Set<Material> simple = new HashSet<>();
    private YamlConfiguration config = new YamlConfiguration();
    private BukkitTask task;

    public FoodService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "food_item");
        this.mealsKey = new NamespacedKey(plugin, "meals");
    }

    public void start() {
        stop();
        File file = new File(plugin.getDataFolder(), "food.yml");
        if (!file.exists()) {
            plugin.saveResource("food.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
        dishes.clear();
        simple.clear();
        if (!config.getBoolean("enabled", false)) {
            Bukkit.getOnlinePlayers().forEach(p -> applyModifiers(p, new Meals()));
            return;
        }
        for (String name : config.getStringList("simple.materials")) {
            Material material = Material.matchMaterial(name);
            if (material != null) {
                simple.add(material);
            }
        }
        ConfigurationSection section = config.getConfigurationSection("dishes");
        if (section != null) {
            for (String id : section.getKeys(false)) {
                try {
                    Dish dish = Dish.parse(id, section.getConfigurationSection(id));
                    for (String ingredient : dish.ingredients().keySet()) {
                        if (ingredient(ingredient, section) == null) {
                            throw new IllegalArgumentException("ingrediente desconhecido: " + ingredient);
                        }
                    }
                    dishes.put(id, dish);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("food.yml: prato " + id + " ignorado (" + e.getMessage() + ")");
                }
            }
        }
        Bukkit.getOnlinePlayers().forEach(this::load);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        plugin.getLogger().info("Alimentação: " + dishes.size() + " pratos.");
    }

    private Object ingredient(String key, ConfigurationSection dishSection) {
        if (key.startsWith("@")) {
            String id = key.substring(1);
            return dishSection.contains(id) ? id : config.get("tokens." + id);
        }
        return Material.matchMaterial(key);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        online.forEach((uuid, meals) -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                save(player, meals);
            }
        });
        online.clear();
    }

    public boolean isEnabled() {
        return task != null;
    }

    YamlConfiguration config() {
        return config;
    }

    Collection<Dish> dishes() {
        return dishes.values();
    }

    Meals meals(Player player) {
        return online.computeIfAbsent(player.getUniqueId(), u -> Meals.parse(
                player.getPersistentDataContainer().get(mealsKey, PersistentDataType.STRING)));
    }

    /** True when an active dish protects from {@code ventania} or {@code nevasca}. */
    public boolean isImmune(Player player, String weather) {
        return isEnabled() && meals(player).list().stream()
                .map(m -> dishes.get(m.id())).anyMatch(d -> d != null && d.immune().contains(weather));
    }

    // ---- items ------------------------------------------------------------

    /** Item of a dish or token, or null when the id is unknown. */
    public ItemStack item(String id, int amount) {
        Dish dish = dishes.get(id);
        ConfigurationSection token = config.getConfigurationSection("tokens." + id);
        if (dish == null && token == null) {
            return null;
        }
        ItemStack stack = new ItemStack(dish != null ? Material.BREAD : Material.PAPER);
        ItemMeta meta = stack.getItemMeta();
        List<String> lore = new ArrayList<>();
        if (dish != null) {
            meta.setItemName("§6" + dish.name());
            meta.setItemModel(NamespacedKey.minecraft(dish.model()));
            meta.setMaxStackSize(STACK);
            FoodComponent food = meta.getFood();
            food.setNutrition(8);
            food.setSaturation(10f);
            food.setCanAlwaysEat(true);
            meta.setFood(food);
            lore.addAll(describe(dish));
        } else {
            meta.setItemName("§d" + token.getString("name", id));
            meta.setItemModel(NamespacedKey.minecraft(token.getString("model", "paper")));
            lore.add("§7" + token.getString("lore", ""));
        }
        meta.setLore(lore);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, id);
        stack.setItemMeta(meta);
        stack.setAmount(Math.max(1, Math.min(amount, stack.getMaxStackSize())));
        return stack;
    }

    static List<String> describe(Dish dish) {
        List<String> lore = new ArrayList<>();
        lore.add("§c+" + Dish.number(dish.hearts()) + " ❤ §7por " + dish.seconds() / 60 + " min");
        if (!dish.bonusText().isEmpty()) {
            lore.add("§a" + dish.bonusText());
        }
        return lore;
    }

    String idOf(ItemStack stack) {
        return stack == null || !stack.hasItemMeta() ? null
                : stack.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    boolean matches(ItemStack stack, String ingredient) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String id = idOf(stack);
        return ingredient.startsWith("@") ? ingredient.substring(1).equals(id)
                : id == null && stack.getType() == Material.matchMaterial(ingredient);
    }

    String ingredientName(String ingredient) {
        if (!ingredient.startsWith("@")) {
            return null;
        }
        String id = ingredient.substring(1);
        return dishes.containsKey(id) ? dishes.get(id).name() : config.getString("tokens." + id + ".name", id);
    }

    public static void give(Player player, ItemStack stack) {
        player.getInventory().addItem(stack).values()
                .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
    }

    /** Extra reward of a horde or boss, for everyone who helped. */
    public void grantEventDrops(Player player, String eventKey) {
        ConfigurationSection drops = config.getConfigurationSection("event-drops." + eventKey);
        if (!isEnabled() || drops == null) {
            return;
        }
        for (String id : drops.getKeys(false)) {
            ItemStack stack = item(id, drops.getInt(id));
            if (stack != null) {
                player.sendMessage("§6★ §f+" + stack.getAmount() + " " + stack.getItemMeta().getItemName());
                give(player, stack);
            }
        }
    }

    public List<MerchantRecipe> merchantTrades() {
        List<MerchantRecipe> out = new ArrayList<>();
        ConfigurationSection trades = config.getConfigurationSection("merchant");
        if (isEnabled() && trades != null) {
            for (String id : trades.getKeys(false)) {
                ItemStack stack = item(id, 1);
                if (stack != null) {
                    MerchantRecipe recipe = new MerchantRecipe(stack, 4);
                    recipe.addIngredient(new ItemStack(Material.EMERALD, Math.max(1, Math.min(64, trades.getInt(id)))));
                    out.add(recipe);
                }
            }
        }
        return out;
    }

    /** Dishes are bread and tokens are paper underneath: keep them out of vanilla recipes. */
    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        if (Arrays.stream(event.getInventory().getMatrix()).anyMatch(stack -> idOf(stack) != null)) {
            event.getInventory().setResult(null);
        }
    }

    // ---- eating -----------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEat(PlayerItemConsumeEvent event) {
        if (!isEnabled()) {
            return;
        }
        Player player = event.getPlayer();
        String id = idOf(event.getItem());
        Dish dish = id == null ? null : dishes.get(id);
        if (dish == null && (id != null || !simple.contains(event.getItem().getType()))) {
            return;
        }
        String mealId = dish != null ? dish.id() : SIMPLE + event.getItem().getType().name();
        double hearts = dish != null ? dish.hearts() : config.getDouble("simple.hearts", 1);
        int seconds = dish != null ? dish.seconds() : (int) (config.getDouble("simple.minutes", 20) * 60);

        Meals meals = meals(player);
        double before = player.getAttribute(Attribute.MAX_HEALTH).getValue();
        Meals.Result result = meals.eat(mealId, hearts, seconds);
        if (result == Meals.Result.TOO_SOON || result == Meals.Result.FULL) {
            if (dish != null) { // a dish is too good to waste; plain food still feeds
                event.setCancelled(true);
                player.sendMessage(result == Meals.Result.FULL
                        ? "§eVocê já está satisfeito. Os 3 espaços de comida estão ocupados (/comida)."
                        : "§eVocê comeu isso há pouco. Espere passar metade do tempo.");
            }
            return;
        }
        save(player, meals);
        applyModifiers(player, meals);
        double gained = player.getAttribute(Attribute.MAX_HEALTH).getValue() - before;
        if (gained > 0) {
            heal(player, gained);
        }
        player.sendMessage("§a" + mealName(mealId) + "§7: §c+" + Dish.number(hearts) + " ❤ §7por " + seconds / 60
                + " min" + (dish != null && !dish.bonusText().isEmpty() ? ", §a" + dish.bonusText() : "")
                + " §8(" + meals.list().size() + "/" + Meals.SLOTS + ")");
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_BURP, 0.6f, 1f);
    }

    private static void heal(Player player, double amount) {
        if (!player.isDead()) {
            player.setHealth(Math.min(player.getAttribute(Attribute.MAX_HEALTH).getValue(), player.getHealth() + amount));
        }
    }

    String mealName(String mealId) {
        if (mealId.startsWith(SIMPLE)) {
            return simpleName(mealId.substring(SIMPLE.length()));
        }
        Dish dish = dishes.get(mealId);
        return dish != null ? dish.name() : mealId;
    }

    ItemStack mealIcon(String mealId) {
        if (mealId.startsWith(SIMPLE)) {
            Material material = Material.matchMaterial(mealId.substring(SIMPLE.length()));
            return new ItemStack(material != null ? material : Material.BREAD);
        }
        ItemStack stack = item(mealId, 1);
        return stack != null ? stack : new ItemStack(Material.BREAD);
    }

    private static String simpleName(String material) {
        return switch (material) {
            case "BREAD" -> "Pão";
            case "BAKED_POTATO" -> "Batata assada";
            case "COOKED_BEEF" -> "Bife";
            case "COOKED_PORKCHOP" -> "Costeleta de porco";
            case "COOKED_CHICKEN" -> "Frango assado";
            case "COOKED_MUTTON" -> "Carneiro assado";
            case "COOKED_RABBIT" -> "Coelho assado";
            case "COOKED_COD" -> "Bacalhau assado";
            case "COOKED_SALMON" -> "Salmão assado";
            default -> material.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        };
    }

    private void tick() {
        int warnAt = (int) (config.getDouble("warn-minutes", 2) * 60);
        int second = Bukkit.getCurrentTick() / 20;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isDead()) {
                continue;
            }
            Meals meals = meals(player);
            if (meals.list().isEmpty()) {
                continue;
            }
            List<Meals.Meal> ended = meals.tick();
            for (Meals.Meal meal : ended) {
                player.sendMessage("§e" + mealName(meal.id()) + " acabou.");
            }
            if (!ended.isEmpty()) {
                applyModifiers(player, meals);
            }
            for (Meals.Meal meal : meals.list()) {
                if (meal.secondsLeft() == warnAt) {
                    player.sendMessage("§e" + mealName(meal.id()) + " acaba em " + Math.max(1, warnAt / 60) + " min.");
                }
                Dish dish = dishes.get(meal.id());
                if (dish != null && dish.regenSeconds() > 0 && second % dish.regenSeconds() == 0) {
                    heal(player, 1);
                }
            }
            save(player, meals);
        }
    }

    // ---- state on the player ------------------------------------------------

    private void save(Player player, Meals meals) {
        player.getPersistentDataContainer().set(mealsKey, PersistentDataType.STRING, meals.serialize());
    }

    private void load(Player player) {
        online.remove(player.getUniqueId());
        applyModifiers(player, meals(player));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (isEnabled()) {
            load(event.getPlayer());
        } else {
            applyModifiers(event.getPlayer(), new Meals());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Meals meals = online.remove(event.getPlayer().getUniqueId());
        if (meals != null) {
            save(event.getPlayer(), meals);
        }
    }

    /** The new body starts without modifiers, so give them back and fill the extra hearts. */
    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (!isEnabled() || event.getRespawnReason() != PlayerRespawnEvent.RespawnReason.DEATH) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && !player.isDead()) {
                applyModifiers(player, meals(player));
                player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
            }
        }, 2L);
    }

    /** Makes the player's food modifiers match the meals exactly. Unchanged ones are left alone. */
    private void applyModifiers(Player player, Meals meals) {
        Map<Attribute, Map<NamespacedKey, AttributeModifier>> wanted = new HashMap<>();
        for (Meals.Meal meal : meals.list()) {
            put(wanted, Attribute.MAX_HEALTH, meal.id(), meal.hearts() * 2, AttributeModifier.Operation.ADD_NUMBER);
            Dish dish = dishes.get(meal.id());
            if (dish != null) {
                dish.bonus().forEach((stat, value) -> {
                    Attribute attribute = Registry.ATTRIBUTE.get(NamespacedKey.minecraft(stat));
                    if (attribute != null) {
                        put(wanted, attribute, meal.id(), value, stat.endsWith("_speed")
                                ? AttributeModifier.Operation.ADD_SCALAR : AttributeModifier.Operation.ADD_NUMBER);
                    }
                });
            }
        }
        for (Attribute attribute : Registry.ATTRIBUTE) {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance == null) {
                continue;
            }
            Map<NamespacedKey, AttributeModifier> want = wanted.getOrDefault(attribute, Map.of());
            Set<NamespacedKey> kept = new HashSet<>();
            for (AttributeModifier current : List.copyOf(instance.getModifiers())) {
                NamespacedKey key = current.getKey();
                if (!key.getNamespace().equals(itemKey.getNamespace()) || !key.getKey().startsWith(MODIFIER)) {
                    continue;
                }
                AttributeModifier target = want.get(key);
                if (target != null && target.getAmount() == current.getAmount()) {
                    kept.add(key);
                } else {
                    instance.removeModifier(current);
                }
            }
            want.forEach((key, modifier) -> {
                if (!kept.contains(key)) {
                    instance.addModifier(modifier);
                }
            });
        }
    }

    private void put(Map<Attribute, Map<NamespacedKey, AttributeModifier>> wanted, Attribute attribute, String mealId,
                     double amount, AttributeModifier.Operation operation) {
        NamespacedKey key = new NamespacedKey(plugin,
                MODIFIER + mealId.toLowerCase(java.util.Locale.ROOT).replace(':', '_'));
        wanted.computeIfAbsent(attribute, a -> new HashMap<>()).put(key, new AttributeModifier(key, amount, operation));
    }
}
