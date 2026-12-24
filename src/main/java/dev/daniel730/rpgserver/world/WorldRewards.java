package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.hook.VaultHook;
import dev.daniel730.rpgserver.progression.CivsSkillNames;
import org.bukkit.Material;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Grants a reward section from config:
 * <pre>
 * money: 150          # Vault, pessoal
 * town-bank: 200      # banco da vila do jogador (Civs)
 * skill-xp: {sword: 300}
 * items: ["DIAMOND:2"]
 * </pre>
 * {@code share} (0..1) scales the amounts, e.g. a player's share of boss damage.
 */
public final class WorldRewards {

    private final RpgServerPlugin plugin;

    public WorldRewards(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * The reward at {@code path}. A section that only exists in the jar's config reads as empty through the
     * server's one, so an older config.yml would pay nothing: take it from the defaults instead.
     */
    static ConfigurationSection section(Configuration config, String path) {
        Configuration defaults = config.getDefaults();
        return config.isSet(path) || defaults == null ? config.getConfigurationSection(path)
                : defaults.getConfigurationSection(path);
    }

    public List<String> grant(Player player, ConfigurationSection reward, double share, String townName) {
        List<String> lines = new ArrayList<>();
        if (reward == null || player == null) {
            return lines;
        }
        share = Math.max(0.0, Math.min(1.0, share));
        double money = reward.getDouble("money", 0) * share;
        VaultHook vault = plugin.getVaultHook();
        if (money >= 1 && vault != null && vault.isEnabled() && vault.deposit(player, Math.floor(money))) {
            lines.add("+" + (long) Math.floor(money) + " moedas");
        }
        double bank = reward.getDouble("town-bank", 0) * share;
        CivsHook civs = plugin.getCivsHook();
        if (bank >= 1 && civs != null && townName != null && civs.depositTownBank(townName, Math.floor(bank))) {
            lines.add("+" + (long) Math.floor(bank) + " no banco de " + townName);
        }
        ConfigurationSection xp = reward.getConfigurationSection("skill-xp");
        if (xp != null && civs != null) {
            for (String skill : xp.getKeys(false)) {
                double amount = xp.getDouble(skill) * share;
                if (amount >= 1 && civs.addSkillXp(player, skill, amount)) {
                    lines.add("+" + (long) amount + " XP em " + CivsSkillNames.of(skill));
                }
            }
        }
        for (String raw : reward.getStringList("items")) {
            ItemStack stack = parseItem(raw, share);
            if (stack != null) {
                player.getInventory().addItem(stack).values()
                        .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
                lines.add("+" + stack.getAmount() + " " + stack.getType().name().toLowerCase(Locale.ROOT));
            }
        }
        if (!lines.isEmpty()) {
            player.sendMessage("§6★ Recompensa: §f" + String.join("§7, §f", lines));
        }
        return lines;
    }

    static ItemStack parseItem(String raw, double share) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parts = raw.split(":");
        Material material = Material.matchMaterial(parts[0].trim());
        if (material == null || !material.isItem()) {
            return null;
        }
        int amount = 1;
        if (parts.length > 1) {
            try {
                amount = Integer.parseInt(parts[1].trim());
            } catch (NumberFormatException ignored) {
                amount = 1;
            }
        }
        amount = (int) Math.max(1, Math.round(amount * share));
        return new ItemStack(material, Math.min(amount, material.getMaxStackSize()));
    }
}
