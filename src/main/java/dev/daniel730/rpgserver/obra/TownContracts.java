package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.ObraMenu.Holder;
import dev.daniel730.rpgserver.obra.TownContractsMath.ContractSpec;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Weekly market contracts and inter-town export caravans funded from player inventory and owned chests. */
final class TownContracts {

    private static final int[] WEEKLY_SLOTS = {11, 13, 15};
    private static final int SUMMARY_SLOT = 4;
    private static final int CARAVAN_SLOT = 22;
    private static final int CLOSE_SLOT = 31;

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final File file;
    /** weekKey -> townName -> contractId -> delivered */
    private final Map<String, Map<String, Map<String, Integer>>> delivered = new LinkedHashMap<>();

    TownContracts(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
        this.file = new File(plugin.getDataFolder(), "contratos-estado.yml");
    }

    void start() {
        load();
    }

    void stop() {
        save();
    }

    void openMenu(Player player, String townName) {
        TownSnapshot snapshot = service.town(townName);
        if (snapshot == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        String canonicalTown = snapshot.name();
        String weekKey = TownContractsMath.currentWeekKey(LocalDate.now());
        ObraService.TownBonuses bonuses = service.townBonuses(canonicalTown);
        int salePct = (int) Math.round((bonuses.saleMultiplier() - 1.0) * 100.0);
        List<Inventory> chests = service.ownedChests(player);

        Holder holder = ObraMenu.create("Contratos & Caravana • " + canonicalTown, 36);
        holder.getInventory().setItem(SUMMARY_SLOT, ObraMenu.item(
                Material.WRITABLE_BOOK,
                "§6Contratos da Semana §e" + weekKey,
                List.of(
                        "§7Vila: §f" + canonicalTown,
                        "§7Bônus de venda: §a+" + salePct + "%",
                        "§7As entregas puxam automaticamente da",
                        "§7mochila e dos seus baús na vila."
                )
        ));

        List<ContractSpec> contracts = TownContractsMath.weeklyContracts(canonicalTown, weekKey);
        for (int i = 0; i < contracts.size() && i < WEEKLY_SLOTS.length; i++) {
            ContractSpec spec = contracts.get(i);
            renderContract(holder, WEEKLY_SLOTS[i], player, canonicalTown, weekKey, spec, null, bonuses, chests);
        }

        List<String> allTowns = service.towns().stream().map(TownSnapshot::name).toList();
        String destTown = TownContractsMath.caravanDestination(canonicalTown, allTowns, weekKey);
        ContractSpec caravan = TownContractsMath.caravanContract(canonicalTown, allTowns, weekKey);
        if (caravan == null || destTown == null) {
            holder.getInventory().setItem(CARAVAN_SLOT, ObraMenu.item(
                    Material.GRAY_DYE,
                    "§7Caravana entre Vilas",
                    List.of(
                            "§7Indisponível no momento.",
                            "§7É preciso haver pelo menos 2 vilas",
                            "§7para abrir rotas de exportação."
                    )
            ));
        } else {
            renderContract(holder, CARAVAN_SLOT, player, canonicalTown, weekKey, caravan, destTown, bonuses, chests);
        }

        ObraMenu.button(holder, CLOSE_SLOT,
                ObraMenu.item(Material.BARRIER, "§7Fechar", List.of()),
                shift -> player.closeInventory());

        player.openInventory(holder.getInventory());
    }

    private void renderContract(Holder holder, int slot, Player player, String townName, String weekKey,
                                ContractSpec spec, String destTown, ObraService.TownBonuses bonuses,
                                List<Inventory> chests) {
        int done = getDelivered(weekKey, townName, spec.id());
        int need = TownContractsMath.remaining(spec.amount(), done);
        boolean complete = need == 0;
        int coins = TownContractsMath.scaledReward(spec.baseCoins(), bonuses.saleMultiplier());
        ObraStorage.Count available = ObraStorage.count(player, chests, spec.materialKey());

        List<Component> lore = new ArrayList<>();
        lore.add(ObraMenu.text("§7Material: §f" + spec.amount() + "x ").append(ObraItems.name(spec.materialKey())));
        lore.add(ObraMenu.text("§7Progresso: " + (complete ? "§a" : "§e")
                + Math.min(done, spec.amount()) + "/" + spec.amount()));
        if (destTown != null) {
            lore.add(ObraMenu.text("§6Exportação: §fdestino §b" + destTown));
            lore.add(ObraMenu.text("§7Banco de §b" + destTown + "§7: §a+"
                    + TownContractsMath.caravanDestBankBonus() + " moedas"));
        }
        lore.add(ObraMenu.text("§7Recompensa: §e" + coins + " moedas"));
        if (spec.bonusItem() != null && spec.bonusAmount() > 0) {
            lore.add(ObraMenu.text("§7Bônus: §a" + spec.bonusAmount() + "x ")
                    .append(ObraItems.name(spec.bonusItem())));
        }
        if (complete) {
            lore.add(ObraMenu.text("§a✔ Contrato concluído nesta semana."));
        } else {
            lore.add(ObraMenu.text("§7Disponível (mochila + baús): §f" + available.total()
                    + (available.inChests() > 0 ? " §8(" + available.inChests() + " nos baús)" : "")));
            lore.add(ObraMenu.text(available.total() > 0
                    ? "§8Clique para entregar (prêmio ao concluir)"
                    : "§8Reúna o material na mochila ou baús"));
        }

        Material iconMat = complete ? Material.LIME_DYE
                : destTown != null ? Material.CHEST_MINECART
                : ObraItems.icon(spec.materialKey());
        ItemStack icon = new ItemStack(iconMat);
        icon.editMeta(meta -> {
            meta.displayName(ObraMenu.text((complete ? "§a✔ " : destTown != null ? "§6⇄ " : "§e") + spec.title()));
            meta.lore(lore);
        });

        if (complete) {
            holder.getInventory().setItem(slot, icon);
            return;
        }
        ObraMenu.button(holder, slot, icon, shift ->
                deliver(player, townName, weekKey, spec, destTown));
    }

    private void deliver(Player player, String townName, String weekKey, ContractSpec spec, String destTown) {
        String currentWeek = TownContractsMath.currentWeekKey(LocalDate.now());
        if (!currentWeek.equals(weekKey)) {
            player.sendMessage("§eOs contratos da semana viraram! Atualizando menu...");
            openMenu(player, townName);
            return;
        }
        if (service.town(townName) == null) {
            player.sendMessage("§cVila não encontrada: §f" + townName);
            return;
        }
        if (destTown != null && service.town(destTown) == null) {
            player.sendMessage("§eA vila de destino (§f" + destTown + "§e) não existe mais. Atualizando...");
            openMenu(player, townName);
            return;
        }
        int current = getDelivered(weekKey, townName, spec.id());
        int need = TownContractsMath.remaining(spec.amount(), current);
        if (need == 0) {
            openMenu(player, townName);
            return;
        }
        ObraService.TownBonuses bonuses = service.townBonuses(townName);
        int coins = TownContractsMath.scaledReward(spec.baseCoins(), bonuses.saleMultiplier());
        if (coins > 0 && !plugin.getVaultHook().isEnabled()) {
            player.sendMessage("§cA economia do servidor está indisponível agora.");
            return;
        }

        List<Inventory> chests = service.ownedChests(player);
        ObraStorage.TakeResult taken = ObraStorage.take(player, chests, spec.materialKey(), need);
        if (taken.total() == 0) {
            player.sendMessage(Component.text("§eVocê não possui ").append(ObraItems.name(spec.materialKey()))
                    .append(Component.text("§e na mochila nem nos seus baús.")));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1f);
            return;
        }

        int next = current + taken.total();
        setDelivered(weekKey, townName, spec.id(), next);
        // Save before granting rewards to prevent duplication on crash/restart.
        if (!save()) {
            setDelivered(weekKey, townName, spec.id(), current);
            ItemStack refund = ObraItems.stack(spec.materialKey() + ":" + taken.total());
            if (refund != null) {
                ObraItems.give(player, refund);
            }
            player.sendMessage("§cFalha ao salvar progresso do contrato. Seus itens foram devolvidos.");
            refuseSound(player);
            return;
        }

        String fromChests = taken.fromChests() > 0 ? " §7(" + taken.fromChests() + " dos baús)" : "";
        if (next < spec.amount()) {
            player.sendMessage("§a✔ Entregue §f" + taken.total() + "x §7(" + next + "/" + spec.amount() + ")"
                    + fromChests + "§7.");
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.2f);
            openMenu(player, townName);
            return;
        }

        boolean paidCoins = false;
        if (coins > 0) {
            paidCoins = plugin.getVaultHook().deposit(player, coins);
            if (!paidCoins) {
                plugin.getLogger().warning("TownContracts: falha ao depositar " + coins
                        + " moedas para " + player.getName() + " (" + townName + "/" + spec.id() + ")");
            }
        }
        if (spec.bonusItem() != null && spec.bonusAmount() > 0) {
            ItemStack bonus = ObraItems.stack(spec.bonusItem() + ":" + spec.bonusAmount());
            if (bonus != null) {
                ObraItems.give(player, bonus);
            }
        }
        if (destTown != null) {
            int bankBonus = TownContractsMath.caravanDestBankBonus();
            boolean depositedBank = plugin.getCivsHook().depositTownBank(destTown, bankBonus);
            if (!depositedBank) {
                plugin.getLogger().warning("TownContracts: falha ao depositar " + bankBonus
                        + " no banco destino " + destTown + " (" + townName + "/" + spec.id() + ")");
            }
            String coinsNote = paidCoins ? "+" + coins + " moedas" : "pagamento pendente (erro no banco)";
            String bankNote = depositedBank ? "; +" + bankBonus + " no banco de " + destTown : "";
            announceTown(townName, "§6⇄ " + player.getName() + " concluiu a §e" + spec.title()
                    + "§6! (" + coinsNote + bankNote + ")");
            if (depositedBank) {
                announceTown(destTown, "§6⇄ Caravana de §e" + townName + "§6 chegou! +"
                        + bankBonus + " moedas no banco da vila.");
            }
        } else {
            announceTown(townName, "§6✔ " + player.getName() + " concluiu o contrato §e"
                    + spec.title() + "§6 em " + townName + "!");
        }
        player.sendMessage("§a✔ Contrato concluído! "
                + (paidCoins ? "§f+" + coins + " moedas"
                : coins > 0 ? "§c(falha ao depositar moedas; avise a staff)" : "")
                + (spec.bonusItem() != null && spec.bonusAmount() > 0
                ? " §7+ §a" + spec.bonusAmount() + "x " + spec.bonusItem() : "")
                + fromChests);
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
        openMenu(player, townName);
    }

    private static void refuseSound(Player player) {
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1f);
    }

    private void announceTown(String townName, String message) {
        TownSnapshot snapshot = service.town(townName);
        if (snapshot == null) {
            return;
        }
        Set<java.util.UUID> members = snapshot.members();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (members.contains(online.getUniqueId())) {
                online.sendMessage(message);
            }
        }
    }

    private static String townKey(String townName) {
        return townName == null ? "" : townName.trim().toLowerCase(Locale.ROOT);
    }

    private int getDelivered(String weekKey, String townName, String contractId) {
        return delivered.getOrDefault(weekKey, Map.of())
                .getOrDefault(townKey(townName), Map.of())
                .getOrDefault(contractId, 0);
    }

    private void setDelivered(String weekKey, String townName, String contractId, int value) {
        delivered.computeIfAbsent(weekKey, k -> new LinkedHashMap<>())
                .computeIfAbsent(townKey(townName), k -> new LinkedHashMap<>())
                .put(contractId, value);
    }

    private void load() {
        delivered.clear();
        if (!file.isFile()) {
            return;
        }
        YamlConfiguration y = new YamlConfiguration();
        y.options().pathSeparator('/');
        try {
            y.load(file);
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException e) {
            plugin.getLogger().warning("Falha ao ler " + file.getName() + ": " + e.getMessage());
            return;
        }
        for (String weekKey : y.getKeys(false)) {
            ConfigurationSection weekSec = y.getConfigurationSection(weekKey);
            if (weekSec == null) {
                continue;
            }
            for (String townName : weekSec.getKeys(false)) {
                ConfigurationSection townSec = weekSec.getConfigurationSection(townName);
                if (townSec == null) {
                    continue;
                }
                for (String contractId : townSec.getKeys(false)) {
                    int value = townSec.getInt(contractId, 0);
                    if (value > 0) {
                        setDelivered(weekKey, townName, contractId, value);
                    }
                }
            }
        }
    }

    private boolean save() {
        // Keep at most the 4 most recent week keys to avoid unbounded YAML growth.
        if (delivered.size() > 4) {
            List<String> sortedWeeks = new ArrayList<>(delivered.keySet());
            sortedWeeks.sort(Comparator.reverseOrder());
            for (int i = 4; i < sortedWeeks.size(); i++) {
                delivered.remove(sortedWeeks.get(i));
            }
        }
        YamlConfiguration y = new YamlConfiguration();
        y.options().pathSeparator('/');
        delivered.forEach((weekKey, towns) ->
                towns.forEach((townName, contracts) ->
                        contracts.forEach((contractId, value) -> {
                            if (value != null && value > 0) {
                                y.set(weekKey + "/" + townName + "/" + contractId, value);
                            }
                        })));
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            plugin.getLogger().warning("Não foi possível criar diretório para " + file.getName());
            return false;
        }
        File tmp = new File(parent, file.getName() + ".tmp");
        byte[] bytes = y.saveToString().getBytes(StandardCharsets.UTF_8);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
                out.flush();
                out.getFD().sync();
            }
            try {
                Files.move(tmp.toPath(), file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            plugin.getLogger().warning("Falha ao salvar " + file.getName() + ": " + e.getMessage());
            return false;
        }
    }
}
