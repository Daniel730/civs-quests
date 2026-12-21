package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraDefinition.Stage;
import dev.daniel730.rpgserver.obra.ObraState.Progress;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Chest menus of the buildings: list, deliveries, Urahara's shop, Ichiraku and Kame's training. */
final class ObraMenu {

    static final class Holder implements InventoryHolder {
        private Inventory inventory;
        /** Slot to click action; the boolean tells whether shift was held. */
        final Map<Integer, Consumer<Boolean>> actions = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final RpgServerPlugin plugin;
    private final ObraService service;
    final NamespacedKey mealKey;
    private final NamespacedKey trainedKey;

    ObraMenu(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
        this.mealKey = new NamespacedKey(plugin, "obra_meal");
        this.trainedKey = new NamespacedKey(plugin, "obra_trained");
    }

    private static Holder create(String title, int size) {
        Holder holder = new Holder();
        holder.inventory = Bukkit.createInventory(holder, size, Component.text(title));
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < size; i++) {
            holder.inventory.setItem(i, pane);
        }
        return holder;
    }

    private static ItemStack item(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(text(name));
            meta.lore(lore.stream().map(ObraMenu::text).toList());
        });
        return item;
    }

    private static Component text(String legacy) {
        return Component.text(legacy).decoration(TextDecoration.ITALIC, false);
    }

    private static void button(Holder holder, int slot, ItemStack item, Consumer<Boolean> action) {
        holder.inventory.setItem(slot, item);
        holder.actions.put(slot, action);
    }

    // ---- buildings ----------------------------------------------------------

    void openList(Player player) {
        int rings = service.obras().stream().mapToInt(ObraDefinition::ring).max().orElse(1);
        int size = Math.min(54, (Math.max(rings, 1) + 2) * 9);
        Holder holder = create("Obras de " + service.config().getString("town"), size);
        for (int ring = 1; ring <= rings; ring++) {
            int r = ring;
            List<ObraDefinition> row = service.obras().stream().filter(o -> o.ring() == r).limit(5).toList();
            boolean open = service.ringOpen(ring);
            int slot = (ring - 1) * 9 + 5 - row.size();
            for (ObraDefinition obra : row) {
                button(holder, slot, item(obra.icon(), (open ? "§6" : "§7") + obra.name(), listLore(obra, open)),
                        shift -> openObra(player, obra));
                slot += 2;
            }
        }
        long spheres = service.obras().stream().filter(o -> o.sphere() && service.finished(o)).count();
        holder.inventory.setItem(size - 5, item(Material.ORANGE_DYE, "§6Esferas do dragão: " + spheres + "/7",
                List.of("§7Algumas obras guardam uma esfera.", "§7Com as sete, o Shenlong abre o End.")));
        player.openInventory(holder.inventory);
    }

    private List<String> listLore(ObraDefinition obra, boolean open) {
        Progress p = service.progress(obra);
        return List.of("§7" + obra.description(),
                "§7Anel " + obra.ring() + " • §f" + p.done + "/" + obra.stages().size() + " etapas",
                service.finished(obra) ? "§a✔ Pronta" : p.building ? "§6⚒ Em construção"
                        : !open ? "§c✖ Abre quando a vila crescer até este anel"
                        : "§eEtapa atual: §f" + obra.stages().get(p.done).name(),
                "§8Clique para abrir");
    }

    void openObra(Player player, ObraDefinition obra) {
        Holder holder = create(obra.name(), 45);
        renderObra(player, obra, holder);
        player.openInventory(holder.inventory);
    }

    private void renderObra(Player player, ObraDefinition obra, Holder holder) {
        Progress p = service.progress(obra);
        Stage stage = service.openStage(obra);
        List<String> info = new ArrayList<>(List.of("§7" + obra.description()));
        for (int i = 0; i < obra.stages().size(); i++) {
            info.add((i < p.done ? "§a✔ " : i == p.done ? "§e➤ " : "§8• ") + obra.stages().get(i).name());
        }
        holder.inventory.setItem(4, item(obra.icon(), "§6" + obra.name(), info));

        if (service.canChooseVariant(obra)) {
            int slot = 20;
            for (String variant : obra.models().keySet()) {
                boolean chosen = variant.equals(p.variant);
                button(holder, slot, item(chosen ? Material.LIME_CONCRETE : Material.STONE_BRICKS,
                        "§eMuralha " + variant + (chosen ? " §a(escolhida)" : ""),
                        List.of("§7Clique para escolher.", "§7Shift + clique para ver a prévia.")), shift -> {
                    if (shift) {
                        service.preview(player, obra, variant);
                    } else {
                        service.chooseVariant(player, obra, variant);
                        openObra(player, obra);
                    }
                });
                slot += 4;
            }
        }
        if (stage != null && !service.needsVariant(obra)) {
            int slot = 28;
            for (Map.Entry<String, Integer> need : stage.needs().entrySet()) {
                String key = need.getKey();
                int paid = p.paid.getOrDefault(key, 0);
                boolean done = paid >= need.getValue();
                List<String> lore = new ArrayList<>(List.of((done ? "§a" : "§f") + paid + "/" + need.getValue()));
                if (!done) {
                    lore.add(switch (key) {
                        case ObraDefinition.COINS -> "§7Clique: 100 • Shift + clique: tudo o que falta";
                        case ObraDefinition.HUNT -> "§7Derrote monstros em qualquer lugar.";
                        default -> "§7Clique para entregar o que você tem.";
                    });
                }
                ItemStack icon = item(done ? Material.LIME_DYE : ObraItems.icon(key),
                        "§e" + ObraItems.label(key), lore);
                button(holder, slot++, icon, shift -> {
                    if (key.equals(ObraDefinition.COINS)) {
                        service.deliverCoins(player, obra, shift ? Integer.MAX_VALUE : 100);
                    } else if (!key.equals(ObraDefinition.HUNT)) {
                        service.deliverItems(player, obra, key);
                    }
                    if (player.getOpenInventory().getTopInventory().getHolder() == holder) {
                        openObra(player, obra);
                    }
                });
            }
        } else if (stage == null && !p.building && !service.finished(obra)) {
            holder.inventory.setItem(31, item(Material.BARRIER, "§cAinda fechada",
                    List.of("§7Abre quando a vila crescer até o anel " + obra.ring() + ".")));
        } else if (stage == null) {
            holder.inventory.setItem(31, item(p.building ? Material.SCAFFOLDING : Material.LIME_DYE,
                    p.building ? "§6Em construção, vá ver!" : "§aObra concluída", List.of()));
        }
        button(holder, 36, item(Material.ARROW, "§7Voltar", List.of()), shift -> openList(player));
        if (!service.finished(obra) && !service.needsVariant(obra)) {
            button(holder, 40, item(Material.SPYGLASS, "§bVer prévia no mundo",
                    List.of("§7Mostra a obra pronta por 20 segundos, só para você.")),
                    shift -> service.preview(player, obra, service.variant(obra)));
        }
    }

    // ---- npc services -------------------------------------------------------

    void openShop(Player player) {
        Holder holder = create("Loja do Urahara", 45);
        int built = service.finishedCount();
        int slot = 9;
        for (Map<?, ?> raw : service.config().getMapList("shop")) {
            Material material = Material.matchMaterial(String.valueOf(raw.get("item")));
            if (material == null || !material.isItem() || slot >= 45) {
                continue;
            }
            int amount = Math.min(material.getMaxStackSize(), number(raw, "amount", 1));
            int price = number(raw, "price", 1);
            int needed = number(raw, "obras", 0);
            if (built < needed) {
                holder.inventory.setItem(slot++, item(Material.BARRIER, "§8Bloqueado",
                        List.of("§7Precisa de " + needed + " obras prontas (" + built + ").")));
                continue;
            }
            ItemStack icon = new ItemStack(material, amount);
            icon.editMeta(m -> m.lore(List.of(text("§e" + price + " moedas"), text("§7Clique para comprar"))));
            button(holder, slot++, icon, shift -> buy(player, new ItemStack(material, amount), price));
        }
        player.openInventory(holder.inventory);
    }

    void openFood(Player player) {
        Holder holder = create("Lámen Ichiraku", 27);
        int slot = 11;
        for (Map<?, ?> raw : service.config().getMapList("menu")) {
            String name = String.valueOf(raw.get("name"));
            int price = number(raw, "price", 1);
            String effects = String.join(",", strings(raw.get("effects")));
            ItemStack meal = item(Material.MUSHROOM_STEW, "§6" + name, effectLines(effects));
            ItemStack icon = meal.clone();
            icon.editMeta(m -> {
                List<Component> lore = new ArrayList<>(m.lore());
                lore.add(text("§e" + price + " moedas"));
                m.lore(lore);
            });
            meal.editMeta(m -> {
                m.getPersistentDataContainer().set(mealKey, PersistentDataType.STRING, effects);
                // people eat before leaving town, usually with a full hunger bar
                var food = m.getFood();
                food.setNutrition(8);
                food.setSaturation(10f);
                food.setCanAlwaysEat(true);
                m.setFood(food);
            });
            button(holder, slot, icon, shift -> buy(player, meal.clone(), price));
            slot += 2;
        }
        player.openInventory(holder.inventory);
    }

    void openTraining(Player player) {
        Holder holder = create("Treino do Mestre Kame", 27);
        int slot = 11;
        for (Map<?, ?> raw : service.config().getMapList("training")) {
            Material icon = Material.matchMaterial(String.valueOf(raw.get("icon")));
            List<String> effects = strings(raw.get("effects"));
            List<String> lore = new ArrayList<>(effectLines(String.join(",", effects)));
            lore.add("§8Um treino por dia");
            button(holder, slot, item(icon == null ? Material.IRON_SWORD : icon, "§6" + raw.get("name"), lore),
                    shift -> train(player, effects));
            slot += 2;
        }
        player.openInventory(holder.inventory);
    }

    private void train(Player player, List<String> effects) {
        String today = LocalDate.now().toString();
        player.closeInventory();
        if (today.equals(player.getPersistentDataContainer().get(trainedKey, PersistentDataType.STRING))) {
            player.sendMessage("§6Mestre Kame: §fPor hoje chega. Descanse e volte amanhã!");
            return;
        }
        player.getPersistentDataContainer().set(trainedKey, PersistentDataType.STRING, today);
        service.applyEffects(player, effects);
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        player.sendMessage("§6Mestre Kame: §fBom treino! O corpo lembra por meia hora.");
    }

    private void buy(Player player, ItemStack stack, int price) {
        if (!plugin.getVaultHook().isEnabled()) {
            return;
        }
        if (player.getInventory().firstEmpty() < 0) {
            player.sendMessage("§eSeu inventário está cheio.");
        } else if (!plugin.getVaultHook().getEconomy().has(player, price)
                || !plugin.getVaultHook().getEconomy().withdrawPlayer(player, price).transactionSuccess()) {
            player.sendMessage("§eFaltam moedas: isso custa " + price + ".");
        } else {
            player.getInventory().addItem(stack);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1f);
        }
    }

    private static List<String> effectLines(String effects) {
        List<String> out = new ArrayList<>();
        for (String raw : effects.split(",")) {
            String[] p = raw.split(":");
            if (p.length == 3) {
                int seconds = number(p[2]);
                out.add("§b" + effectName(p[0]) + (p[1].equals("1") ? "" : " " + p[1]) + " §7por "
                        + (seconds >= 60 ? seconds / 60 + " min" : seconds + " s"));
            }
        }
        return out;
    }

    private static String effectName(String key) {
        return switch (key) {
            case "REGENERATION" -> "Regeneração";
            case "RESISTANCE" -> "Resistência";
            case "STRENGTH" -> "Força";
            case "SPEED" -> "Velocidade";
            case "HASTE" -> "Pressa";
            case "JUMP_BOOST" -> "Salto";
            default -> key;
        };
    }

    private static int number(Map<?, ?> raw, String key, int fallback) {
        return raw.get(key) instanceof Number n ? n.intValue() : fallback;
    }

    private static int number(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<String> strings(Object raw) {
        return raw instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }
}
