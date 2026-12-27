package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.NpcArmoryCatalog.ForgeUpgradeSpec;
import dev.daniel730.rpgserver.obra.NpcArmoryCatalog.SupplySpec;
import dev.daniel730.rpgserver.obra.ObraMenu.Holder;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Whiterun/Enshrouded-style supply vendor and blacksmith forge backed by town progression. */
final class NpcArmory {

    private static final int[] SUPPLY_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23};
    private static final int[] UPGRADE_SLOTS = {10, 11, 12, 13, 14, 15, 16};
    private static final int CLOSE_SLOT = 31;

    private record MaterialCost(String materialKey, int amount) {
    }

    private final RpgServerPlugin plugin;
    private final ObraService service;

    NpcArmory(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
    }

    void openSupplies(Player player, String townName) {
        if (service.town(townName) == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        ObraService.TownBonuses bonuses = service.townBonuses(townName);
        Holder holder = ObraMenu.create("Suprimentos • " + townName, 36);
        holder.getInventory().setItem(4, ObraMenu.item(
                Material.BARREL,
                "§6Armazém de " + townName,
                List.of(
                        "§7Obras concluídas: §f" + bonuses.completedWorks(),
                        "§7Níveis totais: §f" + bonuses.totalLevels(),
                        "§7Novos suprimentos abrem conforme a vila cresce."
                )
        ));

        List<SupplySpec> supplies = NpcArmoryCatalog.supplies();
        for (int i = 0; i < supplies.size() && i < SUPPLY_SLOTS.length; i++) {
            SupplySpec spec = supplies.get(i);
            int slot = SUPPLY_SLOTS[i];
            boolean unlocked = NpcArmoryCatalog.isUnlocked(
                    bonuses.completedWorks(), bonuses.totalLevels(), bonuses.hasCastle(),
                    spec.requiredWorks(), spec.requiredLevels(), false);
            if (!unlocked) {
                holder.getInventory().setItem(slot, ObraMenu.item(
                        Material.BARRIER,
                        "§8" + spec.name() + " (Bloqueado)",
                        List.of(
                                "§7" + spec.description(),
                                "§cPrecisa de " + spec.requiredWorks() + " obras concluídas"
                                        + (spec.requiredLevels() > 0 ? " e " + spec.requiredLevels() + " níveis" : "")
                                        + " (" + bonuses.completedWorks() + ")."
                        )
                ));
                continue;
            }
            Material mat = Material.matchMaterial(spec.materialName());
            if (mat == null || !mat.isItem()) {
                continue;
            }
            ItemStack icon = new ItemStack(mat, Math.clamp(spec.amount(), 1, mat.getMaxStackSize()));
            icon.editMeta(meta -> {
                meta.displayName(ObraMenu.text("§e" + spec.name() + " §7x" + spec.amount()));
                meta.lore(List.of(
                        ObraMenu.text("§7" + spec.description()),
                        ObraMenu.text("§7Preço: §e" + spec.price() + " moedas"),
                        ObraMenu.text("§8Clique para comprar")
                ));
            });
            ObraMenu.button(holder, slot, icon, shift -> buySupply(player, townName, spec));
        }

        ObraMenu.button(holder, CLOSE_SLOT,
                ObraMenu.item(Material.BARRIER, "§7Fechar", List.of()),
                shift -> player.closeInventory());
        player.openInventory(holder.getInventory());
    }

    private void buySupply(Player player, String townName, SupplySpec spec) {
        if (service.town(townName) == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        ObraService.TownBonuses bonuses = service.townBonuses(townName);
        if (!NpcArmoryCatalog.isUnlocked(bonuses.completedWorks(), bonuses.totalLevels(), bonuses.hasCastle(),
                spec.requiredWorks(), spec.requiredLevels(), false)) {
            player.sendMessage("§cEste suprimento ainda não está liberado em " + townName + ".");
            refuse(player);
            return;
        }
        Material mat = Material.matchMaterial(spec.materialName());
        if (mat == null || !mat.isItem()) {
            return;
        }
        if (!canFit(player, mat, spec.amount())) {
            player.sendMessage("§eSeu inventário está cheio.");
            refuse(player);
            return;
        }
        if (!chargeCoins(player, spec.price())) {
            return;
        }
        player.getInventory().addItem(new ItemStack(mat, spec.amount()));
        player.sendMessage("§a✔ Comprou §f" + spec.amount() + "x " + spec.name() + "§a.");
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1f);
        openSupplies(player, townName);
    }

    void openForge(Player player, String townName) {
        if (service.town(townName) == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        ObraService.TownBonuses bonuses = service.townBonuses(townName);
        ItemStack hand = player.getInventory().getItemInMainHand();
        boolean hasItem = hand != null && !hand.isEmpty();
        List<Inventory> chests = service.ownedChests(player);

        Holder holder = ObraMenu.create("Forja & Armaria • " + townName, 36);
        List<Component> headerLore = new ArrayList<>();
        headerLore.add(ObraMenu.text("§7Obras concluídas: §f" + bonuses.completedWorks()
                + " §8| §7Castelo: " + (bonuses.hasCastle() ? "§aSim" : "§cNão")));
        if (hasItem) {
            headerLore.add(ObraMenu.text("§7Item na mão: §f").append(Component.translatable(hand.getType().translationKey())));
            headerLore.add(ObraMenu.text("§8Os upgrades abaixo aplicam neste item."));
        } else {
            headerLore.add(ObraMenu.text("§eSegure uma arma, ferramenta ou armadura"));
            headerLore.add(ObraMenu.text("§ena mão principal para aprimorar."));
        }
        ItemStack header = ObraMenu.item(hasItem ? hand.getType() : Material.ANVIL, "§6Forja de " + townName, List.of());
        header.editMeta(meta -> meta.lore(headerLore));
        holder.getInventory().setItem(4, header);

        List<ForgeUpgradeSpec> upgrades = NpcArmoryCatalog.forgeUpgrades();
        for (int i = 0; i < upgrades.size() && i < UPGRADE_SLOTS.length; i++) {
            ForgeUpgradeSpec spec = upgrades.get(i);
            renderUpgrade(holder, UPGRADE_SLOTS[i], player, townName, spec, hand, bonuses, chests);
        }

        // Ready-made forged gear in slots 20, 22, 24.
        renderCraft(holder, 20, player, townName, bonuses, chests,
                Material.IRON_CHESTPLATE, "Kit Ferro Reforçado",
                400, List.of(new MaterialCost("IRON_INGOT", 12)), 0,
                List.of("Capacete, Peitoral, Calças, Botas", "e Espada de Ferro com Durabilidade I"),
                () -> buildIronKit());
        renderCraft(holder, 22, player, townName, bonuses, chests,
                Material.DIAMOND_SWORD, "Espada de Diamante Temperada",
                950, List.of(new MaterialCost("DIAMOND", 3), new MaterialCost("COAL", 8)), 2,
                List.of("Afiação II + Durabilidade II"),
                () -> List.of(forgedItem(Material.DIAMOND_SWORD, "SHARPNESS", 2, "UNBREAKING", 2)));
        renderCraft(holder, 24, player, townName, bonuses, chests,
                Material.DIAMOND_PICKAXE, "Picareta de Diamante Eficiente",
                950, List.of(new MaterialCost("DIAMOND", 3), new MaterialCost("COAL", 8)), 2,
                List.of("Eficiência III + Durabilidade II"),
                () -> List.of(forgedItem(Material.DIAMOND_PICKAXE, "EFFICIENCY", 3, "UNBREAKING", 2)));

        ObraMenu.button(holder, CLOSE_SLOT,
                ObraMenu.item(Material.BARRIER, "§7Fechar", List.of()),
                shift -> player.closeInventory());
        player.openInventory(holder.getInventory());
    }

    private void renderUpgrade(Holder holder, int slot, Player player, String townName,
                               ForgeUpgradeSpec spec, ItemStack hand, ObraService.TownBonuses bonuses,
                               List<Inventory> chests) {
        boolean unlocked = NpcArmoryCatalog.isUnlocked(
                bonuses.completedWorks(), bonuses.totalLevels(), bonuses.hasCastle(),
                spec.requiredWorks(), 0, spec.needsCastle());
        if (!unlocked) {
            List<String> req = new ArrayList<>();
            req.add("§7" + spec.description());
            if (bonuses.completedWorks() < spec.requiredWorks()) {
                req.add("§cPrecisa de " + spec.requiredWorks() + " obras concluídas ("
                        + bonuses.completedWorks() + ").");
            }
            if (spec.needsCastle() && !bonuses.hasCastle()) {
                req.add("§cPrecisa de um Castelo construído na vila.");
            }
            holder.getInventory().setItem(slot,
                    ObraMenu.item(Material.BARRIER, "§8" + spec.name() + " (Bloqueado)", req));
            return;
        }

        Enchantment enchant = resolveEnchantment(spec.enchantName());
        boolean hasItem = hand != null && !hand.isEmpty();
        int current = hasItem && enchant != null ? hand.getEnchantmentLevel(enchant) : 0;
        boolean maxed = current >= spec.maxLevel();
        boolean applicable = hasItem && enchant != null && enchant.canEnchantItem(hand) && !hasConflict(hand, enchant);
        int coins = NpcArmoryCatalog.upgradeCostCoins(spec, current);
        int matCost = NpcArmoryCatalog.upgradeCostMaterial(spec, current);
        ObraStorage.Count available = ObraStorage.count(player, chests, spec.costMaterial());

        List<Component> lore = new ArrayList<>();
        lore.add(ObraMenu.text("§7" + spec.description()));
        lore.add(ObraMenu.text("§7Nível: §f" + current + "/" + spec.maxLevel()));
        if (maxed) {
            lore.add(ObraMenu.text("§a✔ Já está no nível máximo."));
        } else {
            lore.add(ObraMenu.text("§7Custo para nível §e" + (current + 1) + "§7:"));
            lore.add(ObraMenu.text("§8• §e" + coins + " moedas"));
            lore.add(ObraMenu.text("§8• " + (available.total() >= matCost ? "§a" : "§c")
                    + matCost + "x ").append(ObraItems.name(spec.costMaterial()))
                    .append(ObraMenu.text(" §7(tem " + available.total() + ")")));
            if (!hasItem) {
                lore.add(ObraMenu.text("§eSegure um item na mão principal."));
            } else if (!applicable) {
                lore.add(ObraMenu.text("§cIncompatível com o item na mão."));
            } else {
                lore.add(ObraMenu.text("§8Clique para aprimorar o item na mão"));
            }
        }

        ItemStack icon = ObraMenu.item(maxed ? Material.NETHER_STAR
                : applicable ? Material.ENCHANTED_BOOK : Material.BOOK,
                (maxed ? "§a" : applicable ? "§6" : "§7") + spec.name(), List.of());
        icon.editMeta(meta -> meta.lore(lore));
        ObraMenu.button(holder, slot, icon, shift -> applyUpgrade(player, townName, spec));
    }

    private void applyUpgrade(Player player, String townName, ForgeUpgradeSpec spec) {
        if (service.town(townName) == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        ObraService.TownBonuses bonuses = service.townBonuses(townName);
        if (!NpcArmoryCatalog.isUnlocked(bonuses.completedWorks(), bonuses.totalLevels(), bonuses.hasCastle(),
                spec.requiredWorks(), 0, spec.needsCastle())) {
            player.sendMessage("§cEste aprimoramento ainda não está liberado em " + townName + ".");
            refuse(player);
            return;
        }
        Enchantment enchant = resolveEnchantment(spec.enchantName());
        if (enchant == null) {
            player.sendMessage("§cEncantamento indisponível.");
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || hand.isEmpty()) {
            player.sendMessage("§eSegure o item que deseja aprimorar na mão principal.");
            refuse(player);
            return;
        }
        if (hand.getAmount() != 1) {
            player.sendMessage("§eSegure apenas 1 unidade do item para aprimorar.");
            refuse(player);
            return;
        }
        if (!enchant.canEnchantItem(hand)) {
            player.sendMessage("§eEste aprimoramento não serve para o item na sua mão.");
            refuse(player);
            return;
        }
        if (hasConflict(hand, enchant)) {
            player.sendMessage("§eEste item já possui um encantamento incompatível.");
            refuse(player);
            return;
        }
        int current = hand.getEnchantmentLevel(enchant);
        if (current >= spec.maxLevel()) {
            player.sendMessage("§aEste item já está no nível máximo de " + spec.name() + ".");
            return;
        }
        int nextLevel = current + 1;
        if (nextLevel > enchant.getMaxLevel()) {
            player.sendMessage("§aEste encantamento já atingiu o limite máximo.");
            return;
        }

        int coinCost = NpcArmoryCatalog.upgradeCostCoins(spec, current);
        int matCost = NpcArmoryCatalog.upgradeCostMaterial(spec, current);
        List<Inventory> chests = service.ownedChests(player);

        // Verify ALL costs before debiting anything.
        if (!plugin.getVaultHook().isEnabled() || !plugin.getVaultHook().getEconomy().has(player, coinCost)) {
            player.sendMessage("§eFaltam moedas: isso custa " + coinCost + ".");
            refuse(player);
            return;
        }
        ObraStorage.Count available = ObraStorage.count(player, chests, spec.costMaterial());
        if (available.total() < matCost) {
            player.sendMessage(Component.text("§eFaltam materiais: precisa de " + matCost + "x ")
                    .append(ObraItems.name(spec.costMaterial()))
                    .append(Component.text("§e (tem " + available.total() + ").")));
            refuse(player);
            return;
        }

        if (!plugin.getVaultHook().getEconomy().withdrawPlayer(player, coinCost).transactionSuccess()) {
            player.sendMessage("§eNão foi possível debitar as moedas agora.");
            refuse(player);
            return;
        }
        ObraStorage.TakeResult taken = ObraStorage.take(player, chests, spec.costMaterial(), matCost);
        if (taken.total() < matCost) {
            // Defensive rollback if storage changed concurrently.
            if (!plugin.getVaultHook().deposit(player, coinCost)) {
                plugin.getLogger().warning("NpcArmory: falha ao estornar " + coinCost
                        + " moedas para " + player.getName());
            }
            if (taken.total() > 0) {
                ItemStack refund = ObraItems.stack(spec.costMaterial() + ":" + taken.total());
                if (refund != null) {
                    ObraItems.give(player, refund);
                }
            }
            player.sendMessage("§cOs materiais mudaram durante a operação. Nada foi cobrado.");
            refuse(player);
            return;
        }

        hand.addEnchantment(enchant, nextLevel);
        player.sendMessage("§a✔ " + spec.name() + " aplicado (nível " + nextLevel + ")!"
                + (taken.fromChests() > 0 ? " §7(" + taken.fromChests() + " materiais dos baús)" : ""));
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.8f, 1.1f);
        openForge(player, townName);
    }

    private void renderCraft(Holder holder, int slot, Player player, String townName,
                             ObraService.TownBonuses bonuses, List<Inventory> chests,
                             Material iconMat, String name, int coins, List<MaterialCost> costs,
                             int reqWorks, List<String> details, java.util.function.Supplier<List<ItemStack>> factory) {
        if (bonuses.completedWorks() < reqWorks) {
            holder.getInventory().setItem(slot, ObraMenu.item(
                    Material.BARRIER,
                    "§8" + name + " (Bloqueado)",
                    List.of("§cPrecisa de " + reqWorks + " obras concluídas (" + bonuses.completedWorks() + ").")
            ));
            return;
        }
        List<Component> lore = new ArrayList<>();
        for (String line : details) {
            lore.add(ObraMenu.text("§7" + line));
        }
        lore.add(ObraMenu.text("§7Custo:"));
        lore.add(ObraMenu.text("§8• §e" + coins + " moedas"));
        for (MaterialCost cost : costs) {
            int have = ObraStorage.count(player, chests, cost.materialKey()).total();
            lore.add(ObraMenu.text("§8• " + (have >= cost.amount() ? "§a" : "§c") + cost.amount() + "x ")
                    .append(ObraItems.name(cost.materialKey()))
                    .append(ObraMenu.text(" §7(tem " + have + ")")));
        }
        lore.add(ObraMenu.text("§8Clique para forjar"));

        ItemStack icon = ObraMenu.item(iconMat, "§6" + name, List.of());
        icon.editMeta(meta -> meta.lore(lore));
        ObraMenu.button(holder, slot, icon, shift ->
                craftGear(player, townName, name, coins, costs, reqWorks, factory));
    }

    private void craftGear(Player player, String townName, String name, int coins, List<MaterialCost> costs,
                           int reqWorks, java.util.function.Supplier<List<ItemStack>> factory) {
        if (service.town(townName) == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        ObraService.TownBonuses bonuses = service.townBonuses(townName);
        if (bonuses.completedWorks() < reqWorks) {
            player.sendMessage("§cPrecisa de " + reqWorks + " obras concluídas em " + townName + ".");
            refuse(player);
            return;
        }
        List<ItemStack> outputs = factory.get();
        if (emptyStorageSlots(player) < outputs.size()) {
            player.sendMessage("§eLibere pelo menos " + outputs.size() + " espaço(s) no inventário.");
            refuse(player);
            return;
        }
        if (!plugin.getVaultHook().isEnabled() || !plugin.getVaultHook().getEconomy().has(player, coins)) {
            player.sendMessage("§eFaltam moedas: isso custa " + coins + ".");
            refuse(player);
            return;
        }
        List<Inventory> chests = service.ownedChests(player);
        for (MaterialCost cost : costs) {
            int have = ObraStorage.count(player, chests, cost.materialKey()).total();
            if (have < cost.amount()) {
                player.sendMessage(Component.text("§eFaltam materiais: precisa de " + cost.amount() + "x ")
                        .append(ObraItems.name(cost.materialKey()))
                        .append(Component.text("§e (tem " + have + ").")));
                refuse(player);
                return;
            }
        }

        if (!plugin.getVaultHook().getEconomy().withdrawPlayer(player, coins).transactionSuccess()) {
            player.sendMessage("§eNão foi possível debitar as moedas agora.");
            refuse(player);
            return;
        }
        Map<String, Integer> takenMap = new LinkedHashMap<>();
        int fromChests = 0;
        for (MaterialCost cost : costs) {
            ObraStorage.TakeResult res = ObraStorage.take(player, chests, cost.materialKey(), cost.amount());
            if (res.total() > 0) {
                takenMap.put(cost.materialKey(), res.total());
                fromChests += res.fromChests();
            }
            if (res.total() < cost.amount()) {
                if (!plugin.getVaultHook().deposit(player, coins)) {
                    plugin.getLogger().warning("NpcArmory: falha ao estornar " + coins
                            + " moedas na forja para " + player.getName());
                }
                takenMap.forEach((key, qty) -> {
                    ItemStack refund = ObraItems.stack(key + ":" + qty);
                    if (refund != null) {
                        ObraItems.give(player, refund);
                    }
                });
                player.sendMessage("§cOs materiais mudaram durante a forja. Nada foi cobrado.");
                refuse(player);
                return;
            }
        }

        for (ItemStack item : outputs) {
            ObraItems.give(player, item);
        }
        player.sendMessage("§a✔ Forjou §f" + name + "§a!"
                + (fromChests > 0 ? " §7(" + fromChests + " materiais dos baús)" : ""));
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.9f, 1.0f);
        openForge(player, townName);
    }

    private static boolean canFit(Player player, Material mat, int amount) {
        int space = 0;
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot == null || slot.isEmpty()) {
                space += mat.getMaxStackSize();
            } else if (slot.getType() == mat && !slot.hasItemMeta()) {
                space += Math.max(0, mat.getMaxStackSize() - slot.getAmount());
            }
            if (space >= amount) {
                return true;
            }
        }
        return false;
    }

    private boolean chargeCoins(Player player, int coins) {
        var vault = plugin.getVaultHook();
        if (!vault.isEnabled() || !vault.getEconomy().has(player, coins)
                || !vault.getEconomy().withdrawPlayer(player, coins).transactionSuccess()) {
            player.sendMessage("§eFaltam moedas: isso custa " + coins + ".");
            refuse(player);
            return false;
        }
        return true;
    }

    private static int emptyStorageSlots(Player player) {
        int empty = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack == null || stack.isEmpty()) {
                empty++;
            }
        }
        return empty;
    }

    private static boolean hasConflict(ItemStack item, Enchantment target) {
        for (Enchantment existing : item.getEnchantments().keySet()) {
            if (!existing.equals(target) && existing.conflictsWith(target)) {
                return true;
            }
        }
        return false;
    }

    private static Enchantment resolveEnchantment(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return Registry.ENCHANTMENT.get(NamespacedKey.minecraft(name.toLowerCase(Locale.ROOT)));
    }

    private static List<ItemStack> buildIronKit() {
        return List.of(
                forgedItem(Material.IRON_HELMET, "UNBREAKING", 1, null, 0),
                forgedItem(Material.IRON_CHESTPLATE, "UNBREAKING", 1, null, 0),
                forgedItem(Material.IRON_LEGGINGS, "UNBREAKING", 1, null, 0),
                forgedItem(Material.IRON_BOOTS, "UNBREAKING", 1, null, 0),
                forgedItem(Material.IRON_SWORD, "UNBREAKING", 1, null, 0)
        );
    }

    private static ItemStack forgedItem(Material material, String firstEnch, int firstLvl,
                                        String secondEnch, int secondLvl) {
        ItemStack stack = new ItemStack(material);
        Enchantment first = resolveEnchantment(firstEnch);
        if (first != null && firstLvl > 0) {
            stack.addEnchantment(first, Math.min(firstLvl, first.getMaxLevel()));
        }
        Enchantment second = resolveEnchantment(secondEnch);
        if (second != null && secondLvl > 0) {
            stack.addEnchantment(second, Math.min(secondLvl, second.getMaxLevel()));
        }
        return stack;
    }

    private static void refuse(Player player) {
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1f);
    }
}
