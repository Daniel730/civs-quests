package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.gui.GuideConversationGui;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.ObraMenu.Holder;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import dev.daniel730.rpgserver.obra.ObraState.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static dev.daniel730.rpgserver.obra.ObraMenu.button;
import static dev.daniel730.rpgserver.obra.ObraMenu.create;
import static dev.daniel730.rpgserver.obra.ObraMenu.item;
import static dev.daniel730.rpgserver.obra.ObraMenu.text;

/** What the people of the finished buildings do for the players. Prices, pools and prizes come from obras.yml. */
final class ObraFolk {

    private static final int[] THREE = {11, 13, 15};

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final ObraDaily daily;
    /** "EFEITO:nível:segundos,..." on every meal of the kitchen. */
    final NamespacedKey mealKey;

    ObraFolk(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
        this.daily = new ObraDaily(plugin);
        this.mealKey = new NamespacedKey(plugin, "obra_meal");
    }

    /** Opens what this person offers; false when that is somebody else's business. */
    boolean talk(Player player, Person person) {
        switch (person.role()) {
            case "vendedor" -> openShop(player, person);
            case "comprador" -> openOrders(player, person);
            case "mensageiro" -> openQuests(player, person, "merchant");
            case "cozinheiro" -> openKitchen(player, person);
            case "ajudante" -> openSwaps(player, person);
            case "banquete" -> openFeast(player, person);
            case "treinador" -> openTraining(player, person);
            case "veterano" -> openQuests(player, person, "warrior");
            case "arena" -> openArena(player, person);
            case "conselheiro" -> openQuests(player, person, councilPath(player));
            case "ferreiro" -> openSmith(player, person);
            case "tesoureiro" -> openTreasury(player, person);
            case "capitao" -> openHunts(player, person);
            case "historiador" -> openHistory(player, person);
            case "morador" -> openFavour(player, person);
            case "lavrador" -> openBasket(player, person);
            case "guarda" -> say(player, person, person.says());
            default -> {
                return false;
            }
        }
        return true;
    }

    // ---- shared pieces ------------------------------------------------------

    private static void say(Player player, Person person, String line) {
        player.sendMessage("§6" + person.name() + ": §f" + line);
    }

    /** Menu with the person's face and what they say at the top. */
    private Holder open(Player player, Person person, int size, Material face) {
        Holder holder = create(person.name() + " • " + person.job(), size);
        holder.getInventory().setItem(4, item(face, "§6" + person.name(), List.of("§f\"" + person.says() + "\"")));
        service.friends().door(player, person, holder, 8);
        return holder;
    }

    private static void show(Player player, Holder holder) {
        player.openInventory(holder.getInventory());
    }

    private List<ConfigurationSection> list(String path) {
        List<ConfigurationSection> out = new ArrayList<>();
        for (Map<?, ?> raw : service.config().getMapList(path)) {
            out.add(new MemoryConfiguration().createSection("s", raw));
        }
        return out;
    }

    private ConfigurationSection section(String path) {
        return ObraDefinition.section(service.config(), path);
    }

    /** Icon that keeps the game's own name, so everybody reads it in their language. */
    private static ItemStack goods(Material material, int amount, List<String> lore) {
        ItemStack icon = new ItemStack(material, Math.clamp(amount, 1, material.getMaxStackSize()));
        icon.editMeta(m -> m.lore(lore.stream().map(ObraMenu::text).toList()));
        return icon;
    }

    boolean charge(Player player, int coins) {
        var vault = plugin.getVaultHook();
        if (!vault.isEnabled() || !vault.getEconomy().has(player, coins)
                || !vault.getEconomy().withdrawPlayer(player, coins).transactionSuccess()) {
            player.sendMessage("§eFaltam moedas: isso custa " + coins + ".");
            return false;
        }
        return true;
    }

    /** Coins and Civs skill experience ("coins", "skill-xp") of a section, with a line that tells about them. */
    private void reward(Player player, ConfigurationSection prize, String why) {
        List<String> got = new ArrayList<>();
        int coins = prize.getInt("coins");
        if (coins > 0 && plugin.getVaultHook().deposit(player, coins)) {
            got.add("+" + coins + " moedas");
        }
        ConfigurationSection xp = ObraDefinition.section(prize, "skill-xp");
        for (String skill : xp.getKeys(false)) {
            if (plugin.getCivsHook().addSkillXp(player, skill, xp.getDouble(skill))) {
                got.add("+" + (int) xp.getDouble(skill) + " XP de " + service.config()
                        .getString("skill-names." + skill, skill));
            }
        }
        player.sendMessage("§a✔ " + why + (got.isEmpty() ? "" : ": §f" + String.join("§7, §f", got)));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
    }

    /** Tells everybody of the town who is online. */
    private void announce(String town, String message) {
        TownSnapshot t = service.town(town);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (t != null && t.members().contains(p.getUniqueId())) {
                p.sendMessage(message);
            }
        }
    }

    private static void refuse(Player player) {
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1f);
    }

    // ---- shop ---------------------------------------------------------------

    /** Building blocks for coins; more of them as the town finishes buildings. */
    private void openShop(Player player, Person person) {
        List<ConfigurationSection> shop = list("shop");
        Holder holder = open(player, person, 45, Material.BARREL);
        button(holder, 2, item(Material.CHEST, "§6§lSuprimentos & Relíquias",
                List.of("§7Itens úteis, poções, flechas e relíquias", "§7liberados pelo progresso da vila.",
                        "§8Clique para abrir")),
                shift -> service.armory().openSupplies(player, person.town()));
        button(holder, 6, item(Material.WRITABLE_BOOK, "§e§lContratos & Caravana",
                List.of("§7Encomendas semanais e exportação", "§7com bônus entre vilas.",
                        "§8Clique para abrir")),
                shift -> service.contracts().openMenu(player, person.town()));
        int built = service.finishedCount(person.town());
        int slot = 9;
        for (ConfigurationSection s : shop) {
            Material material = Material.matchMaterial(s.getString("item", ""));
            if (material == null || !material.isItem() || slot >= 45) {
                continue;
            }
            int amount = Math.min(material.getMaxStackSize(), s.getInt("amount", 1));
            int price = s.getInt("price", 1);
            int needed = s.getInt("obras");
            if (built < needed) {
                holder.getInventory().setItem(slot++, item(Material.BARRIER, "§8Bloqueado",
                        List.of("§7Precisa de " + needed + " obras prontas (" + built + ").")));
                continue;
            }
            button(holder, slot++, goods(material, amount, List.of("§e" + price + " moedas", "§7Clique para comprar")),
                    shift -> buy(player, new ItemStack(material, amount), price));
        }
        show(player, holder);
    }

    private void buy(Player player, ItemStack stack, int price) {
        if (player.getInventory().firstEmpty() < 0) {
            player.sendMessage("§eSeu inventário está cheio.");
        } else if (charge(player, price)) {
            player.getInventory().addItem(stack);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1f);
        }
    }

    /** Three things the town wants today, each one paid once to every player. */
    private void openOrders(Player player, Person person) {
        Holder holder = open(player, person, 27, Material.CHEST);
        ObraService.TownBonuses bonuses = service.townBonuses(person.town());
        int marketBonusPct = (int) Math.round((bonuses.saleMultiplier() - 1.0) * 100.0);
        List<ConfigurationSection> orders = ObraDaily.picks(list("orders"), 3, "pedidos" + person.town());
        for (int i = 0; i < orders.size(); i++) {
            ConfigurationSection order = orders.get(i);
            String key = "pedido:" + person.town() + ":" + i;
            if (daily.did(player, key)) {
                holder.getInventory().setItem(THREE[i],
                        item(Material.LIME_DYE, "§aEntregue", List.of("§7Amanhã tem outra.")));
                continue;
            }
            String wanted = order.getString("item", "BREAD").toUpperCase(Locale.ROOT);
            int amount = order.getInt("amount", 1);
            int finalCoins = ObraSynergy.bonusOrderReward(order.getInt("coins"), bonuses);
            int have = ObraItems.count(player, wanted);
            List<String> lore = new ArrayList<>();
            if (order.isString("text")) {
                lore.add("§f\"" + order.getString("text") + "\"");
            }
            if (amount > ObraItems.icon(wanted).getMaxStackSize()) {
                lore.add("§7Quantidade: §f" + amount);
            }
            lore.add("§7Paga §e" + finalCoins + " moedas");
            if (bonuses.saleMultiplier() > 1.0) {
                String bonusLabel = bonuses.hasMarket() ? "Bônus do Mercado" : "Bônus de Obras";
                lore.add("§a" + bonusLabel + ": +" + marketBonusPct + "%");
            }
            lore.add((have >= amount ? "§a" : "§f") + Math.min(have, amount) + "/" + amount + "§7 com você");
            lore.add(have >= amount ? "§8Clique para entregar" : "§8Traga tudo de uma vez");
            ItemStack icon = goods(ObraItems.icon(wanted), amount, lore);
            if (ObraItems.group(wanted)) {
                icon.editMeta(m -> m.displayName(text("").append(ObraItems.name(wanted).color(NamedTextColor.YELLOW))));
            }
            button(holder, THREE[i], icon, shift -> {
                if (daily.did(player, key)) {
                    return;
                }
                if (ObraItems.count(player, wanted) < amount) {
                    player.sendMessage("§eAinda faltam " + (amount - ObraItems.count(player, wanted)) + ".");
                    refuse(player);
                    return;
                }
                if (finalCoins > 0 && !plugin.getVaultHook().isEnabled()) {
                    player.sendMessage("§cA economia do servidor está indisponível agora.");
                    return;
                }
                ObraItems.take(player, wanted, amount);
                daily.put(player, key, 1);
                service.count(person.town(), "pedidos", 1);
                List<String> got = new ArrayList<>();
                if (finalCoins > 0 && plugin.getVaultHook().deposit(player, finalCoins)) {
                    got.add("+" + finalCoins + " moedas");
                }
                ConfigurationSection xp = ObraDefinition.section(order, "skill-xp");
                for (String skill : xp.getKeys(false)) {
                    if (plugin.getCivsHook().addSkillXp(player, skill, xp.getDouble(skill))) {
                        got.add("+" + (int) xp.getDouble(skill) + " XP de " + service.config()
                                .getString("skill-names." + skill, skill));
                    }
                }
                player.sendMessage("§a✔ Encomenda entregue" + (got.isEmpty() ? "" : ": §f" + String.join("§7, §f", got)));
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
                openOrders(player, person);
            });
        }
        button(holder, 22, item(Material.CHEST_MINECART, "§6§lContratos & Caravana",
                List.of("§7Entregas semanais em lote direto dos", "§7seus baús e caravana entre vilas.",
                        "§8Clique para abrir")),
                shift -> service.contracts().openMenu(player, person.town()));
        show(player, holder);
    }

    /** "Bring me N of this" once a day, for {@code coins} and {@code skill-xp}. */
    private void errand(Player player, Person person, Holder holder, int slot, ConfigurationSection errand,
                        String key, String count, String done, Runnable reopen) {
        String wanted = errand.getString("item", "BREAD").toUpperCase(Locale.ROOT);
        int amount = errand.getInt("amount", 1);
        if (daily.did(player, key)) {
            holder.getInventory().setItem(slot, item(Material.LIME_DYE, "§aEntregue", List.of("§7Amanhã tem outra.")));
            return;
        }
        int have = ObraItems.count(player, wanted);
        List<String> lore = new ArrayList<>();
        if (errand.isString("text")) {
            lore.add("§f\"" + errand.getString("text") + "\"");
        }
        if (amount > ObraItems.icon(wanted).getMaxStackSize()) {
            lore.add("§7Quantidade: §f" + amount);
        }
        lore.add("§7Paga §e" + errand.getInt("coins") + " moedas");
        lore.add((have >= amount ? "§a" : "§f") + Math.min(have, amount) + "/" + amount + "§7 com você");
        lore.add(have >= amount ? "§8Clique para entregar" : "§8Traga tudo de uma vez");
        ItemStack icon = goods(ObraItems.icon(wanted), amount, lore);
        if (ObraItems.group(wanted)) {
            icon.editMeta(m -> m.displayName(text("").append(ObraItems.name(wanted).color(NamedTextColor.YELLOW))));
        }
        button(holder, slot, icon, shift -> {
            if (daily.did(player, key)) {
                return;
            }
            if (ObraItems.count(player, wanted) < amount) {
                player.sendMessage("§eAinda faltam " + (amount - ObraItems.count(player, wanted)) + ".");
                refuse(player);
                return;
            }
            int coins = errand.getInt("coins");
            if (coins > 0 && !plugin.getVaultHook().isEnabled()) {
                player.sendMessage("§cA economia do servidor está indisponível agora.");
                return;
            }
            ObraItems.take(player, wanted, amount);
            daily.put(player, key, 1);
            service.count(person.town(), count, 1);
            reward(player, errand, done);
            reopen.run();
        });
    }

    // ---- quests -------------------------------------------------------------

    private void openQuests(Player player, Person person, String path) {
        GuideConversationGui.open(plugin, player, person.name(), path, List.of(person.says()));
    }

    /** The messenger and the veteran have their own quests; the council shows a builder's, or everybody's. */
    private String councilPath(Player player) {
        String own = plugin.getProfileManager().getOrCreate(player).getArchetype();
        return "builder".equalsIgnoreCase(own) ? "builder" : "neutral";
    }

    // ---- kitchen ------------------------------------------------------------

    private void openKitchen(Player player, Person person) {
        Holder holder = open(player, person, 27, Material.CAMPFIRE);
        int slot = 0;
        for (ConfigurationSection s : list("menu." + person.place()).stream().limit(THREE.length).toList()) {
            int price = s.getInt("price", 1);
            String effects = String.join(",", s.getStringList("effects"));
            ItemStack meal = item(Material.MUSHROOM_STEW, "§6" + s.getString("name"), effectLines(effects));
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
            button(holder, THREE[slot++], icon, shift -> buy(player, meal.clone(), price));
        }
        String rationKey = "racao:" + person.town();
        ObraService.TownBonuses bonuses = service.townBonuses(person.town());
        if (!bonuses.hasKitchen()) {
            holder.getInventory().setItem(22, item(Material.GRAY_DYE, "§7Ração Diária da Vila",
                    List.of("§7Construa uma cozinha para liberar.")));
        } else if (daily.did(player, rationKey)) {
            holder.getInventory().setItem(22, item(Material.LIME_DYE, "§aRação Diária já recebida",
                    List.of("§7Volte amanhã para pegar outra.")));
        } else {
            String rationEffects = "REGENERATION:1:60,SPEED:1:60";
            List<String> rationLore = new ArrayList<>();
            rationLore.add("§74x Pão quente da vila (grátis)");
            rationLore.addAll(effectLines(rationEffects));
            rationLore.add("§81x por dia por vila");
            button(holder, 22, item(Material.BREAD, "§aRação Diária da Vila", rationLore), shift -> {
                if (daily.did(player, rationKey) || !service.townBonuses(person.town()).hasKitchen()) {
                    return;
                }
                if (player.getInventory().firstEmpty() < 0) {
                    player.sendMessage("§eSeu inventário está cheio.");
                    refuse(player);
                    return;
                }
                ItemStack ration = item(Material.BREAD, "§aRação da Vila", effectLines(rationEffects));
                ration.setAmount(4);
                ration.editMeta(m -> {
                    m.getPersistentDataContainer().set(mealKey, PersistentDataType.STRING, rationEffects);
                    var food = m.getFood();
                    food.setNutrition(6);
                    food.setSaturation(8f);
                    food.setCanAlwaysEat(true);
                    m.setFood(food);
                });
                daily.put(player, rationKey, 1);
                ObraItems.give(player, ration);
                player.sendMessage("§a✔ Você recebeu 4x Ração da Vila!");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1f);
                openKitchen(player, person);
            });
        }
        show(player, holder);
    }

    /** Harvest for dishes, a few times a day. */
    private void openSwaps(Player player, Person person) {
        Holder holder = open(player, person, 27, Material.WHEAT);
        String key = "troca:" + person.town();
        int left = section("swaps").getInt("per-day", 3) - daily.count(player, key);
        int slot = 10;
        for (ConfigurationSection s : list("swaps.list").stream().limit(7).toList()) {
            String crop = s.getString("item", "WHEAT").toUpperCase(Locale.ROOT);
            int amount = s.getInt("amount", 16);
            ItemStack dish = plugin.getFoodService().item(s.getString("dish", ""), s.getInt("dishes", 1));
            if (dish == null) {
                continue;
            }
            ItemStack icon = dish.clone();
            int have = ObraItems.count(player, crop);
            icon.editMeta(m -> {
                List<Component> lore = m.hasLore() ? new ArrayList<>(m.lore()) : new ArrayList<>();
                lore.add(text(" "));
                lore.add(text("§7Troca por §e" + amount + "x ").append(Component.translatable(ObraItems.icon(crop)
                        .translationKey())).append(text((have >= amount ? "§a" : "§f") + " (" + have + ")")));
                m.lore(lore);
            });
            button(holder, slot++, icon, shift -> {
                if (daily.count(player, key) >= section("swaps").getInt("per-day", 3)) {
                    say(player, person, "Por hoje a panela está vazia. Volte amanhã!");
                } else if (ObraItems.count(player, crop) < amount) {
                    player.sendMessage("§eIsso pede " + amount + " de cada vez.");
                    refuse(player);
                } else {
                    ObraItems.take(player, crop, amount);
                    daily.add(player, key, 1);
                    ObraItems.give(player, dish.clone());
                    player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1f);
                    openSwaps(player, person);
                }
            });
        }
        holder.getInventory().setItem(22, item(Material.CLOCK, "§eTrocas de hoje: " + Math.max(0, left), List.of()));
        show(player, holder);
    }

    /** One feast a day for the whole town, paid by whoever calls it. */
    private void openFeast(Player player, Person person) {
        ConfigurationSection c = section("feast");
        Book book = service.book(person.town());
        Holder holder = open(player, person, 27, Material.CAKE);
        List<String> lore = new ArrayList<>(List.of("§7Todos de " + person.town() + " ganham:"));
        String effects = String.join(",", c.getStringList("effects"));
        lore.addAll(effectLines(effects));
        if (ObraDaily.today().equals(book.days.get("banquete"))) {
            lore.add(book.feast > System.currentTimeMillis() ? "§aO banquete está na mesa!" : "§eO próximo é amanhã.");
            holder.getInventory().setItem(13, item(Material.CAKE, "§6Banquete da vila", lore));
            show(player, holder);
            return;
        }
        int coins = c.getInt("coins", 150);
        int food = c.getInt("food", 24);
        lore.add("§7Custa §e" + coins + " moedas§7 e §e" + food + " de comida");
        lore.add("§7(carne, peixe, pão, trigo ou legumes)");
        lore.add("§8Clique para chamar todos");
        button(holder, 13, item(Material.CAKE, "§6Banquete da vila", lore), shift -> {
            if (ObraDaily.today().equals(book.days.get("banquete"))) {
                openFeast(player, person);
            } else if (ObraItems.count(player, "FOOD") < food) {
                player.sendMessage("§eFalta comida: são " + food + ", e você tem " + ObraItems.count(player, "FOOD")
                        + ".");
                refuse(player);
            } else if (charge(player, coins)) {
                ObraItems.take(player, "FOOD", food);
                book.days.put("banquete", ObraDaily.today());
                book.feast = System.currentTimeMillis() + c.getInt("minutes", 30) * 60_000L;
                service.count(person.town(), "banquetes", 1);
                player.closeInventory();
                Bukkit.broadcast(Component.text("§6🍜 " + player.getName() + " ofereceu um banquete em "
                        + person.town() + "! §fA vila inteira come por " + c.getInt("minutes", 30) + " minutos."));
                Bukkit.getOnlinePlayers().forEach(this::joinFeast);
            }
        });
        show(player, holder);
    }

    /** Whoever belongs to a town with the table set, or is visiting it, eats for the time that is left. */
    void joinFeast(Player player) {
        for (TownSnapshot town : service.towns()) {
            long left = (service.book(town.name()).feast - System.currentTimeMillis()) / 1000;
            if (left > 5 && (town.members().contains(player.getUniqueId())
                    || town.name().equals(plugin.getCivsHook().townNameAt(player.getLocation())))) {
                service.applyEffects(player, section("feast").getStringList("effects"), (int) left);
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_BURP, 0.8f, 1f);
            }
        }
    }

    // ---- training -----------------------------------------------------------

    private void openTraining(Player player, Person person) {
        Holder holder = open(player, person, 27, Material.TURTLE_HELMET);
        int slot = 0;
        for (ConfigurationSection s : list("training").stream().limit(THREE.length).toList()) {
            Material icon = Material.matchMaterial(s.getString("icon", "IRON_SWORD"));
            List<String> effects = s.getStringList("effects");
            List<String> lore = new ArrayList<>(effectLines(String.join(",", effects)));
            lore.add("§8Um treino por dia");
            button(holder, THREE[slot++], item(icon == null ? Material.IRON_SWORD : icon, "§6" + s.getString("name"),
                    lore), shift -> {
                        player.closeInventory();
                        if (daily.did(player, "treino")) {
                            say(player, person, "Por hoje chega. Descanse e volte amanhã!");
                            return;
                        }
                        daily.put(player, "treino", 1);
                        service.applyEffects(player, effects, 0);
                        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
                        say(player, person, "Bom treino! O corpo lembra por meia hora.");
                    });
        }
        show(player, holder);
    }

    private void openArena(Player player, Person person) {
        Holder holder = open(player, person, 27, Material.IRON_SWORD);
        boolean paid = daily.did(player, ObraArena.PRIZE);
        ConfigurationSection prize = section("arena.prize");
        ConfigurationSection event = section("arena." + person.place());
        button(holder, 13, item(Material.DIAMOND_SWORD, "§6" + event.getString("title"), List.of(
                "§7" + event.getMapList("waves").size() + " ondas de monstros, sozinho ou com amigos.",
                "§7Quem cair sai sem perder nada.", paid ? "§eO prêmio de hoje já é seu, agora é só pela glória."
                        : "§7Prêmio do dia: §e" + prize.getInt("coins") + " moedas", "§8Clique para lutar")),
                shift -> {
                    player.closeInventory();
                    String refusal = service.arena().enter(player, person);
                    if (refusal != null) {
                        say(player, person, refusal);
                    }
                });
        show(player, holder);
    }

    /** Called by the arena for whoever is still standing after the last wave. */
    void champion(Player player, String town) {
        service.count(town, "torneios", 1);
        if (!daily.did(player, ObraArena.PRIZE)) {
            daily.put(player, ObraArena.PRIZE, 1);
            reward(player, section("arena.prize"), "Campeão do torneio");
        }
    }

    // ---- castle -------------------------------------------------------------

    /** Repairs damaged gear for coins. */
    private void openSmith(Player player, Person person) {
        Holder holder = open(player, person, 54, Material.ANVIL);
        double rate = section("smith").getDouble("coins-per-point", 0.08);
        ItemStack[] all = player.getInventory().getContents();
        int slot = 9;
        int total = 0;
        for (int i = 0; i < all.length && slot < 45; i++) {
            int cost = repairCost(all[i], rate);
            if (cost == 0) {
                continue;
            }
            total += cost;
            int index = i;
            ItemStack broken = all[i];
            ItemStack icon = broken.clone();
            icon.editMeta(m -> {
                List<Component> lore = m.hasLore() ? new ArrayList<>(m.lore()) : new ArrayList<>();
                lore.add(text("§e" + cost + " moedas para consertar"));
                m.lore(lore);
            });
            button(holder, slot++, icon, shift -> {
                if (broken.equals(player.getInventory().getItem(index)) && charge(player, cost)) {
                    repair(player, index);
                }
                openSmith(player, person);
            });
        }
        int sum = total;
        if (slot == 9) {
            holder.getInventory().setItem(22, item(Material.LIME_DYE, "§aTudo em bom estado", List.of()));
        } else {
            button(holder, 49, item(Material.ANVIL, "§aConsertar tudo", List.of("§e" + sum + " moedas")), shift -> {
                ItemStack[] now = player.getInventory().getContents();
                int price = 0;
                for (ItemStack stack : now) {
                    price += repairCost(stack, rate);
                }
                if (price > 0 && charge(player, price)) {
                    for (int i = 0; i < now.length; i++) {
                        if (repairCost(now[i], rate) > 0) {
                            repair(player, i);
                        }
                    }
                }
                openSmith(player, person);
            });
        }
        button(holder, 46, item(Material.SMITHING_TABLE, "§6§lMelhorar Equipamento (Forja)",
                List.of("§7Encante e compre kits temperados", "§7com moedas e materiais da vila.",
                        "§8Clique para abrir")),
                shift -> service.armory().openForge(player, person.town()));
        button(holder, 52, item(Material.BUNDLE, "§e§lSuprimentos da Vila",
                List.of("§7Itens práticos e utilitários diários.", "§8Clique para abrir")),
                shift -> service.armory().openSupplies(player, person.town()));
        show(player, holder);
    }

    static int repairCost(ItemStack stack, double rate) {
        return stack != null && !stack.isEmpty() && stack.getItemMeta() instanceof Damageable d && d.hasDamage()
                && d.getDamage() > 0 ? (int) Math.max(1, Math.ceil(d.getDamage() * rate)) : 0;
    }

    private static void repair(Player player, int slot) {
        ItemStack stack = player.getInventory().getItem(slot);
        stack.editMeta(Damageable.class, m -> m.setDamage(0));
        player.getInventory().setItem(slot, stack);
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.6f, 1.2f);
    }

    private int income(String town) {
        ConfigurationSection c = section("treasury");
        return c.getInt("base", 60) + c.getInt("per-obra", 20) * service.finishedCount(town)
                + c.getInt("per-small", 5) * service.smallCount(town);
    }

    /** Pays the day's income of every town with a treasurer while somebody of the town is around. */
    void collectTaxes() {
        for (TownSnapshot town : service.towns()) {
            Book book = service.book(town.name());
            if (service.has(town.name(), "tesoureiro") && !ObraDaily.today().equals(book.days.get("tesouro"))
                    && Bukkit.getOnlinePlayers().stream().anyMatch(p -> town.members().contains(p.getUniqueId()))) {
                ObraService.TownBonuses bonuses = service.townBonuses(town.name());
                int residents = plugin.getCivsHook().residents(town.name());
                int activeBuildings = plugin.getCivsHook().workplaces(town.name()).size();
                int payout = (int) Math.round(ObraSynergy.scaledDailyTax(income(town.name()), residents,
                        activeBuildings, bonuses));
                if (payout > 0 && plugin.getCivsHook().depositTownBank(town.name(), payout)) {
                    book.days.put("tesouro", ObraDaily.today());
                    service.changed();
                    announce(town.name(), "§6⚖ O tesoureiro pôs " + payout + " moedas no banco de "
                            + town.name() + ".");
                }
            }
        }
    }

    private void openTreasury(Player player, Person person) {
        Holder holder = open(player, person, 27, Material.GOLD_BLOCK);
        TownSnapshot town = service.town(person.town());
        double bank = town == null ? 0.0 : plugin.getCivsHook().townBank(town.center());
        boolean paid = ObraDaily.today().equals(service.book(person.town()).days.get("tesouro"));
        ObraService.TownBonuses bonuses = service.townBonuses(person.town());
        int residents = plugin.getCivsHook().residents(person.town());
        int activeBuildings = plugin.getCivsHook().workplaces(person.town()).size();
        int dailyIncome = (int) Math.round(ObraSynergy.scaledDailyTax(income(person.town()), residents,
                activeBuildings, bonuses));
        int incomePct = (int) Math.round((bonuses.incomeMultiplier() - 1.0) * 100.0);
        int salePct = (int) Math.round((bonuses.saleMultiplier() - 1.0) * 100.0);

        holder.getInventory().setItem(10, item(Material.CHEST, "§eBanco da vila: " + (int) bank + " moedas",
                List.of("§7Os donos usam estas moedas no menu do Civs.")));
        holder.getInventory().setItem(12, item(Material.CLOCK, "§eRenda de hoje: " + dailyIncome + " moedas",
                List.of(paid ? "§aJá está no banco" : "§7Entra quando alguém da vila aparece",
                        "§7Residentes: §f" + residents + " §8| §7Prédios: §f" + activeBuildings,
                        "§7Obras concluídas: §f" + bonuses.completedWorks()
                                + " §8(nível total " + bonuses.totalLevels() + ")",
                        "§aBônus de renda: +" + incomePct + "%",
                        "§aBônus de venda: +" + salePct + "%")));
        button(holder, 14, item(Material.GOLD_NUGGET, "§aDoar para a vila", List.of("§7Clique: 50 moedas",
                "§7Shift + clique: 500 moedas")), shift -> {
                    int coins = shift ? 500 : 50;
                    if (!charge(player, coins)) {
                        return;
                    }
                    if (!plugin.getCivsHook().depositTownBank(person.town(), coins)) {
                        plugin.getVaultHook().deposit(player, coins);
                        say(player, person, "O cofre emperrou! Guarde as suas moedas e tente mais tarde.");
                        return;
                    }
                    player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 0.8f);
                    openTreasury(player, person);
                });
        var workService = plugin.getVillageWorkService();
        boolean canClaim = plugin.getCivsHook().isTownOwner(player, person.town())
                || player.hasPermission("rpg.admin");
        if (workService != null && canClaim) {
            var rep = workService.report(person.town());
            double pending = rep == null ? 0.0 : rep.pendingDividend();
            button(holder, 16, item(pending >= 0.01 ? Material.EMERALD : Material.GRAY_DYE,
                    pending >= 0.01 ? "§a§lResgatar Dividendos" : "§7Resgatar Dividendos",
                    List.of("§7Disponível: §6" + String.format(Locale.US, "%.2f", pending) + " moedas",
                            "§7Gerados pelos trabalhadores de " + person.town() + ".")),
                    shift -> {
                        double got = workService.claimDividend(player, person.town());
                        if (got > 0) {
                            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.1f);
                            player.sendMessage("§aDividendos resgatados: §6"
                                    + String.format(Locale.US, "%.2f", got) + " moedas§a!");
                        } else {
                            player.sendMessage("§eNenhum dividendo disponível para resgatar agora.");
                        }
                        openTreasury(player, person);
                    });
        } else {
            button(holder, 16, item(Material.GRAY_DYE, "§7Resgatar Dividendos",
                    List.of(workService == null ? "§7Use /rpg para acessar os dividendos."
                            : "§7Apenas o dono da vila pode resgatar.")),
                    shift -> player.sendMessage(workService == null
                            ? "§eUse /rpg para acessar os dividendos da vila."
                            : "§eApenas o dono de " + person.town() + " pode resgatar dividendos."));
        }
        show(player, holder);
    }

    // ---- wall ---------------------------------------------------------------

    private static String hunt(String town, int index) {
        return "caca:" + town + ":" + index;
    }

    private List<ConfigurationSection> hunts(String town) {
        return ObraDaily.picks(list("hunts"), 3, "cacas" + town);
    }

    /** Looking at the captain's list is enough to join the day's hunts. */
    private void openHunts(Player player, Person person) {
        Holder holder = open(player, person, 27, Material.IRON_SWORD);
        List<ConfigurationSection> hunts = hunts(person.town());
        Map<String, Integer> today = daily.read(player);
        for (int i = 0; i < hunts.size(); i++) {
            ConfigurationSection h = hunts.get(i);
            int amount = h.getInt("amount", 10);
            Integer killed = today.get(hunt(person.town(), i));
            if (killed == null) {
                daily.put(player, hunt(person.town(), i), 0);
                killed = 0;
            }
            boolean done = killed >= amount;
            Material icon = Material.matchMaterial(h.getString("icon", "IRON_SWORD"));
            holder.getInventory().setItem(THREE[i], item(done || icon == null ? Material.LIME_DYE : icon,
                    (done ? "§a✔ " : "§e") + h.getString("name"), List.of((done ? "§a" : "§f") + killed + "/" + amount,
                            "§7Paga §e" + h.getInt("coins") + " moedas", done ? "§7Amanhã tem outra lista."
                                    : "§7Conta a partir de agora, em qualquer lugar.")));
        }
        button(holder, 22, item(Material.SHIELD, "§c§lCerco da Muralha",
                List.of("§7Defenda " + person.town() + " contra 3 ondas",
                        "§7para ganhar moedas, XP e itens raros.",
                        "§8Clique para abrir")),
                shift -> service.siege().openMenu(player, person.town()));
        show(player, holder);
    }

    /** A monster fell to a player who joined today's hunts. */
    void hunted(Player player, EntityType type) {
        for (Map.Entry<String, Integer> e : daily.read(player).entrySet()) {
            String[] key = e.getKey().split(":");
            if (key.length != 3 || !key[0].equals("caca")) {
                continue;
            }
            List<ConfigurationSection> hunts = hunts(key[1]);
            int index = Integer.parseInt(key[2]);
            ConfigurationSection h = index < hunts.size() ? hunts.get(index) : null;
            if (h == null || !h.getStringList("mobs").contains(type.name()) || e.getValue() >= h.getInt("amount")) {
                continue;
            }
            int killed = e.getValue() + 1;
            daily.put(player, e.getKey(), killed);
            if (killed < h.getInt("amount")) {
                plugin.getHudMessageService().show(player, Component.text("§6" + h.getString("name") + " §e"
                        + killed + "/" + h.getInt("amount")));
            } else {
                service.count(key[1], "cacadas", 1);
                reward(player, h, "Caçada do dia completa (" + h.getString("name") + ")");
            }
        }
    }

    // ---- monument -----------------------------------------------------------

    /** Goals of the town with a prize for its bank, and who helped the most. */
    private void openHistory(Player player, Person person) {
        Holder holder = open(player, person, 45, Material.WRITTEN_BOOK);
        Book book = service.book(person.town());
        int slot = 9;
        for (ConfigurationSection a : list("achievements").stream().limit(18).toList()) {
            String id = a.getString("id", a.getString("name", ""));
            int now = service.metric(person.town(), a.getString("metric", ""));
            int goal = a.getInt("amount", 1);
            boolean claimed = book.claimed.contains(id);
            boolean ready = now >= goal && !claimed;
            Material icon = Material.matchMaterial(a.getString("icon", "PAPER"));
            ItemStack view = item(claimed || icon == null ? Material.LIME_DYE : icon, (claimed ? "§a✔ " : ready ? "§6★ "
                    : "§e") + a.getString("name"), List.of("§7" + a.getString("text", ""), "§f" + Math.min(now, goal)
                            + "/" + goal, claimed ? "§aPrêmio recebido" : "§7Prêmio: §e" + a.getInt("coins")
                            + " moedas para o banco da vila", ready ? "§8Clique para registrar" : " "));
            button(holder, slot++, view, shift -> {
                if (book.claimed.contains(id) || service.metric(person.town(), a.getString("metric", "")) < goal
                        || !plugin.getCivsHook().depositTownBank(person.town(), a.getInt("coins"))) {
                    return;
                }
                book.claimed.add(id);
                service.changed();
                Bukkit.broadcast(Component.text("§6📜 " + person.town() + " entrou para a história: §e"
                        + a.getString("name") + "§f! O banco da vila ganhou " + a.getInt("coins") + " moedas."));
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
                openHistory(player, person);
            });
        }
        List<String> best = new ArrayList<>();
        book.helped.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue().reversed()).limit(5)
                .forEach(e -> {
                    OfflinePlayer who = Bukkit.getOfflinePlayer(UUID.fromString(e.getKey()));
                    best.add("§e" + (best.size() + 1) + ". §f" + (who.getName() == null ? "?" : who.getName())
                            + " §7(" + String.format(Locale.ROOT, "%.1f", e.getValue()) + " etapas)");
                });
        holder.getInventory().setItem(40, item(Material.GOLDEN_SHOVEL, "§6Quem mais ajudou nas obras",
                best.isEmpty() ? List.of("§7Ninguém ainda. As entregas contam.") : best));
        show(player, holder);
    }

    // ---- small buildings ----------------------------------------------------

    /** One small request a day from whoever lives there. */
    private void openFavour(Player player, Person person) {
        Holder holder = open(player, person, 27, Material.OAK_DOOR);
        for (ConfigurationSection f : ObraDaily.picks(list("favours"), 1, person.place())) {
            errand(player, person, holder, 13, f, "favor:" + person.place(), "favores", person.name() + " agradece",
                    () -> openFavour(player, person));
        }
        show(player, holder);
    }

    /** Today's harvest, for the players of the town. */
    private void openBasket(Player player, Person person) {
        String key = "cesta:" + person.place();
        TownSnapshot town = service.town(person.town());
        if (town == null || !town.members().contains(player.getUniqueId())) {
            say(player, person, "A colheita daqui é para quem é de " + person.town() + ".");
        } else if (daily.did(player, key)) {
            say(player, person, "Já dei a sua cesta de hoje. A terra também descansa!");
        } else {
            daily.put(player, key, 1);
            ConfigurationSection basket = section("basket");
            Map<Material, Integer> given = new LinkedHashMap<>();
            for (String name : basket.getKeys(false)) {
                Material m = Material.matchMaterial(name);
                if (m != null && m.isItem()) {
                    given.put(m, basket.getInt(name));
                }
            }
            given.forEach((m, n) -> ObraItems.give(player, new ItemStack(m, n)));
            say(player, person, person.says());
            player.sendMessage("§a✔ Colheita de hoje recebida. §7O ajudante da cozinha troca isto por pratos.");
            player.playSound(player.getLocation(), Sound.BLOCK_CROP_BREAK, 1f, 1f);
        }
    }

    // ---- effects ------------------------------------------------------------

    private static List<String> effectLines(String effects) {
        List<String> out = new ArrayList<>();
        for (String raw : effects.split(",")) {
            String[] p = raw.split(":");
            if (p.length == 3) {
                int seconds = Integer.parseInt(p[2].trim());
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
            case "HEALTH_BOOST" -> "Corações extra";
            case "LUCK" -> "Sorte";
            default -> key;
        };
    }
}
