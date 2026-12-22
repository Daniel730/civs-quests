package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraDefinition.Stage;
import dev.daniel730.rpgserver.obra.ObraState.Work;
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
import java.util.LinkedHashMap;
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
    private final CivsDesigner designer;
    final NamespacedKey mealKey;
    private final NamespacedKey trainedKey;

    ObraMenu(RpgServerPlugin plugin, ObraService service, CivsDesigner designer) {
        this.plugin = plugin;
        this.service = service;
        this.designer = designer;
        this.mealKey = new NamespacedKey(plugin, "obra_meal");
        this.trainedKey = new NamespacedKey(plugin, "obra_trained");
    }

    static Holder create(String title, int size) {
        Holder holder = new Holder();
        holder.inventory = Bukkit.createInventory(holder, size, Component.text(title));
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < size; i++) {
            holder.inventory.setItem(i, pane);
        }
        return holder;
    }

    static ItemStack item(Material material, String name, List<String> lore) {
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

    static void button(Holder holder, int slot, ItemStack item, Consumer<Boolean> action) {
        holder.inventory.setItem(slot, item);
        holder.actions.put(slot, action);
    }

    // ---- buildings ----------------------------------------------------------

    /** Kinds of building of a town, one row per ring. */
    void openList(Player player, String town) {
        List<ObraDefinition> obras = service.obras(town);
        int rings = obras.stream().mapToInt(ObraDefinition::ring).max().orElse(1);
        int size = Math.min(54, (rings + 2) * 9);
        Holder holder = create("Obras de " + town, size);
        for (int ring = 1; ring <= Math.min(rings, 4); ring++) {
            Map<String, List<ObraDefinition>> kinds = new LinkedHashMap<>();
            for (ObraDefinition obra : obras) {
                if (obra.ring() == ring) {
                    kinds.computeIfAbsent(obra.category(), k -> new ArrayList<>()).add(obra);
                }
            }
            int slot = (ring - 1) * 9 + Math.max(0, 5 - kinds.size());
            for (Map.Entry<String, List<ObraDefinition>> kind : kinds.entrySet()) {
                List<ObraDefinition> designs = kind.getValue();
                ObraDefinition first = designs.get(0);
                if (designs.size() == 1) {
                    button(holder, slot, item(first.icon(), "§6" + first.name(), listLore(town, first)),
                            shift -> openObra(player, town, first));
                } else {
                    button(holder, slot, item(first.icon(), "§6" + categoryName(kind.getKey()),
                            List.of("§7" + designs.size() + " modelos para escolher", "§8Clique para ver")),
                            shift -> openDesigns(player, town, kind.getKey(), designs));
                }
                slot += kinds.size() > 5 ? 1 : 2;
            }
        }
        holder.inventory.setItem(size - 5, item(Material.ORANGE_DYE, "§6Esferas do dragão: " + service.spheres()
                + "/7", List.of("§7Algumas obras guardam uma esfera.", "§7Com as sete, o Shenlong abre o End.")));
        if (designer.enabled()) {
            button(holder, size - 7, item(Material.WRITABLE_BOOK, "§bConstruções do Civs", List.of(
                    "§7Casas, lojas, fazendas e oficinas prontas,", "§7no estilo e nos blocos que você escolher.",
                    "§8Clique para ver")), shift -> designer.menu().openItems(player));
        }
        player.openInventory(holder.inventory);
    }

    private String categoryName(String category) {
        return service.config().getString("categories." + category, category);
    }

    private void openDesigns(Player player, String town, String category, List<ObraDefinition> designs) {
        Holder holder = create(categoryName(category), 27);
        int slot = 9;
        for (ObraDefinition obra : designs.stream().limit(9).toList()) {
            button(holder, slot++, item(obra.icon(), "§6" + obra.name(), listLore(town, obra)),
                    shift -> openObra(player, town, obra));
        }
        button(holder, 18, item(Material.ARROW, "§7Voltar", List.of()), shift -> openList(player, town));
        player.openInventory(holder.inventory);
    }

    private List<String> listLore(String town, ObraDefinition obra) {
        Work work = service.work(town, obra);
        boolean open = service.ringOpen(town, obra.ring());
        return List.of("§7" + obra.description(),
                "§7Anel " + obra.ring() + " • §f" + work.done + "/" + obra.stages().size() + " etapas",
                service.finished(town, obra) ? "§a✔ Pronta" : work.building ? "§6⚒ Em construção"
                        : !open ? "§c✖ Abre quando a vila crescer até este anel"
                        : !work.placed ? "§bEscolha o visual e o lugar"
                        : "§eEtapa atual: §f" + obra.stages().get(work.done).name(),
                "§8Clique para abrir");
    }

    void openObra(Player player, String town, ObraDefinition obra) {
        Holder holder = create(obra.name(), 54);
        Work work = service.work(town, obra);
        List<String> info = new ArrayList<>(List.of("§7" + obra.description()));
        for (int i = 0; i < obra.stages().size(); i++) {
            info.add((i < work.done ? "§a✔ " : i == work.done ? "§e➤ " : "§8• ") + obra.stages().get(i).name());
        }
        holder.inventory.setItem(4, item(obra.icon(), "§6" + obra.name(), info));
        boolean open = service.ringOpen(town, obra.ring());
        if (open && work.untouched() && obra.fixedTown() == null) {
            renderChoices(player, town, obra, work, holder);
        }
        if (!open && !service.finished(town, obra)) {
            holder.inventory.setItem(31, item(Material.BARRIER, "§cAinda fechada",
                    List.of("§7Abre quando a vila crescer até o anel " + obra.ring() + ".")));
        } else if (service.finished(town, obra) || work.building) {
            holder.inventory.setItem(31, item(work.building ? Material.SCAFFOLDING : Material.LIME_DYE,
                    work.building ? "§6Em construção, vá ver!" : "§aObra concluída",
                    obra.fixedTown() != null ? List.of()
                            : List.of("§7Fica em " + work.x + ", " + work.z)));
        } else if (work.placed) {
            renderNeeds(player, town, obra, work, holder);
        } else {
            holder.inventory.setItem(40, item(Material.PAPER, "§eAs entregas abrem depois de escolher o "
                    + (obra.wall() ? "formato" : "lugar"), List.of()));
        }
        button(holder, 45, item(Material.ARROW, "§7Voltar", List.of()), shift -> openList(player, town));
        if (work.placed && !service.finished(town, obra)) {
            button(holder, 49, item(Material.SPYGLASS, "§bVer prévia no mundo",
                    List.of("§7Mostra a obra pronta por 20 segundos, só para você.")),
                    shift -> service.preview(player, work, obra));
        }
        player.openInventory(holder.inventory);
    }

    /** Blocks, shape and place: only until the first delivery. */
    private void renderChoices(Player player, String town, ObraDefinition obra, Work work, Holder holder) {
        int slot = 9;
        for (Palette palette : service.palettes().values()) {
            if (slot > 17) {
                break;
            }
            boolean chosen = palette.id().equals(work.palette);
            button(holder, slot++, item(chosen ? Material.LIME_DYE : palette.icon(), "§e" + palette.name()
                    + (chosen ? " §a(escolhida)" : ""), List.of("§7Blocos usados na obra")), shift -> {
                        service.choosePalette(player, work, obra, palette.id());
                        openObra(player, town, obra);
                    });
        }
        if (obra.wall()) {
            slot = 20;
            for (String shape : List.of(ObraWalls.ROUND, ObraWalls.SQUARE)) {
                boolean chosen = shape.equals(work.shape);
                button(holder, slot, item(chosen ? Material.LIME_CONCRETE : Material.STONE_BRICK_WALL,
                        "§eMuralha " + shape + (chosen ? " §a(escolhida)" : ""),
                        List.of("§7Acompanha o terreno à volta da vila", "§7e contorna o que já existe.")), shift -> {
                            service.chooseShape(player, work, obra, shape);
                            openObra(player, town, obra);
                        });
                slot += 4;
            }
            return;
        }
        button(holder, 20, item(Material.COMPASS, "§eEscolher o lugar com a mira", List.of(
                work.placed ? "§7Agora está em " + work.x + ", " + work.z : "§7Um holograma acompanha a sua mira.",
                "§7Clique esquerdo gira, F constrói.")), shift -> service.place(player, work, obra, -1));
        button(holder, 24, item(Material.FILLED_MAP, "§bPedir sugestão ao mestre", List.of(
                "§7O mestre mede o terreno da vila e mostra", "§7os melhores lugares para esta obra.")),
                shift -> service.suggestions(player, work, obra, (terrain, shape, spots) -> {
                    if (player.isOnline()) {
                        openSuggestions(player, town, obra, work, terrain, shape, spots);
                    }
                }));
    }

    private void openSuggestions(Player player, String town, ObraDefinition obra, Work work, ObraTerrain terrain,
                                 ObraShape shape, List<ObraShape.Spot> spots) {
        Holder holder = create("Onde pôr: " + obra.name(), 27);
        var center = service.town(town).center();
        int slot = 11;
        for (int i = 0; i < spots.size(); i++) {
            int chosen = i;
            ObraShape.Spot at = spots.get(i);
            ObraShape.Rect r = shape.rect(at);
            ObraTerrain.Fit fit = terrain.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
            double dx = at.x() - center.getX();
            double dz = at.z() - center.getZ();
            List<String> lore = new ArrayList<>(List.of("§7" + (int) Math.hypot(dx, dz) + " blocos a "
                    + direction(dx, dz) + " do centro (" + at.x() + ", " + at.z() + ")",
                    fit.spread() <= 1 ? "§aTerreno plano" : "§eDesnível de " + fit.spread()
                            + " blocos, a obra leva fundação"));
            if (fit.water() > 10) {
                lore.add("§bParte fica sobre água");
            }
            lore.add("§8Clique para ver o holograma lá");
            button(holder, slot, item(List.of(Material.LIME_CONCRETE, Material.YELLOW_CONCRETE,
                    Material.ORANGE_CONCRETE).get(Math.min(i, 2)), "§eSugestão " + (i + 1), lore),
                    shift -> service.place(player, work, obra, chosen));
            slot += 2;
        }
        if (spots.isEmpty()) {
            holder.inventory.setItem(13, item(Material.BARRIER, "§cNenhum lugar livre desse tamanho",
                    List.of("§7Limpe um espaço de " + (shape.maxX() - shape.minX() + 1) + "x"
                            + (shape.maxZ() - shape.minZ() + 1) + " na vila", "§7ou espere ela crescer.")));
        }
        button(holder, 18, item(Material.ARROW, "§7Voltar", List.of()), shift -> openObra(player, town, obra));
        player.openInventory(holder.inventory);
    }

    private static String direction(double dx, double dz) {
        String[] names = {"leste", "sudeste", "sul", "sudoeste", "oeste", "noroeste", "norte", "nordeste"};
        return names[Math.floorMod((int) Math.round(Math.atan2(dz, dx) / (Math.PI / 4)), 8)];
    }

    private void renderNeeds(Player player, String town, ObraDefinition obra, Work work, Holder holder) {
        Stage stage = service.openStage(work, obra);
        int slot = 37;
        for (Map.Entry<String, Integer> need : stage.needs().entrySet()) {
            String key = need.getKey();
            int paid = work.paid.getOrDefault(key, 0);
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
                    service.deliverCoins(player, work, obra, shift ? Integer.MAX_VALUE : 100);
                } else if (!key.equals(ObraDefinition.HUNT)) {
                    service.deliverItems(player, work, obra, key);
                }
                if (player.getOpenInventory().getTopInventory().getHolder() == holder) {
                    openObra(player, town, obra);
                }
            });
        }
    }

    // ---- npc services -------------------------------------------------------

    void openShop(Player player, String town) {
        Holder holder = create("Loja do Urahara", 45);
        int built = service.finishedCount(town);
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
