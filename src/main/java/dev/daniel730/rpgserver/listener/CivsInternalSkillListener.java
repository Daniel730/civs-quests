package dev.daniel730.rpgserver.listener;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.progression.CivsSkillNames;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.redcastlemedia.multitallented.civs.events.GainExpEvent;

/**
 * Civs-internal skill objectives via {@link GainExpEvent} (territorial/building XP ledger).
 */
public final class CivsInternalSkillListener implements Listener {

    private static final int MAX_LEVEL = 10;

    private final RpgServerPlugin plugin;

    public CivsInternalSkillListener(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGainExp(GainExpEvent event) {
        Player player = Bukkit.getPlayer(event.getUuid());
        if (player == null) {
            return;
        }
        plugin.getQuestManager().handleCivsSkillXp(player, event.getType(), event.getExp());
        showPoints(player, event.getType(), event.getExp());
        plugin.getQuestManager().checkCivsSkillLevels(player);
    }

    /** Civs writes this in the action bar, where the hearts cover it at once, and says nothing about a new level. */
    private void showPoints(Player player, String skill, double exp) {
        String name = CivsSkillNames.of(skill);
        if (exp >= 0.5) {
            plugin.getHeartStackService().points(player, "+" + Math.round(exp) + " XP " + name);
        }
        int before = plugin.getCivsHook().getSkillLevel(player, skill);
        Bukkit.getScheduler().runTask(plugin, () -> {
            int level = plugin.getCivsHook().getSkillLevel(player, skill);
            if (player.isOnline() && level > before) {
                plugin.getHudMessageService().show(player, Component.text("§6★ " + name + " chegou ao nível " + level
                        + (level >= MAX_LEVEL ? "§7, o máximo" : "§7 de " + MAX_LEVEL)));
            }
        });
    }
}
