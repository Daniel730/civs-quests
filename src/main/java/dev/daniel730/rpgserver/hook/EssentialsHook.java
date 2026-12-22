package dev.daniel730.rpgserver.hook;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class EssentialsHook {

    private final RpgServerPlugin plugin;
    private boolean enabled;

    public EssentialsHook(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    public void enable() {
        if (!plugin.getPluginConfig().isEssentialsEnabled()) {
            enabled = false;
            return;
        }
        if (Bukkit.getPluginManager().getPlugin("Essentials") == null) {
            plugin.getLogger().info("Essentials ausente — recompensas kit/warp e balance_min via Vault apenas.");
            enabled = false;
            return;
        }
        enabled = true;
        plugin.getLogger().info("Essentials hook ativo.");
    }

    public void refresh() {
        enabled = false;
        enable();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean giveKit(Player player, String kitName) {
        if (!enabled || player == null || kitName == null || kitName.isBlank()) {
            return false;
        }
        if (!plugin.getPluginConfig().isEssentialsKitRewardsEnabled()) {
            return false;
        }
        dispatchConsoleCommand("kit " + kitName + " " + player.getName());
        return true;
    }

    public List<String> listWarps() {
        if (!enabled) {
            return List.of();
        }
        Plugin essentials = Bukkit.getPluginManager().getPlugin("Essentials");
        if (essentials == null) {
            return List.of();
        }
        return listWarpNames(new File(essentials.getDataFolder(), "warps"));
    }

    static List<String> listWarpNames(File warpsDir) {
        if (warpsDir == null || !warpsDir.isDirectory()) {
            return List.of();
        }
        File[] files = warpsDir.listFiles();
        if (files == null || files.length == 0) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (File file : files) {
            String fileName = file.getName();
            if (file.isFile() && fileName.toLowerCase(Locale.ROOT).endsWith(".yml") && fileName.length() > 4) {
                names.add(fileName.substring(0, fileName.length() - 4));
            }
        }
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    public boolean teleportToWarp(Player player, String warpName) {
        if (!enabled || player == null || warpName == null || warpName.isBlank()) {
            return false;
        }
        dispatchConsoleCommand("warp " + warpName + " " + player.getName());
        return true;
    }

    public boolean warpPlayer(Player player, String warpName) {
        if (!enabled || player == null || warpName == null || warpName.isBlank()) {
            return false;
        }
        if (!plugin.getPluginConfig().isEssentialsWarpRewardsEnabled()) {
            return false;
        }
        dispatchConsoleCommand("warp " + warpName + " " + player.getName());
        return true;
    }

    private void dispatchConsoleCommand(String command) {
        if (Bukkit.isPrimaryThread()) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
        } else {
            Bukkit.getScheduler().runTask(plugin, () ->
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command));
        }
    }
}
