package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.projectiles.ProjectileSource;

import java.util.List;

/**
 * Personal PvP switch: two players can only hurt each other when both turned PvP on.
 * Defaults to off, so the server is cooperative unless someone opts in. Stored on the player
 * (persistent data), so it survives restarts.
 */
public final class PvpToggleService implements Listener, CommandExecutor, TabCompleter {

    private final RpgServerPlugin plugin;
    private final NamespacedKey key;

    public PvpToggleService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "pvp_enabled");
    }

    private boolean featureEnabled() {
        return plugin.getConfig().getBoolean("world-life.enabled", true)
                && plugin.getConfig().getBoolean("world-life.pvp-toggle.enabled", true);
    }

    public boolean isPvpOn(Player player) {
        boolean def = plugin.getConfig().getBoolean("world-life.pvp-toggle.default-on", false);
        Byte stored = player.getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        return stored == null ? def : stored == 1;
    }

    public void setPvp(Player player, boolean on) {
        player.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) (on ? 1 : 0));
    }

    /** Before Civs (NORMAL), which tags both players as in combat unless the hit is already cancelled. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!featureEnabled() || !(event.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = resolveAttacker(event.getDamager());
        if (attacker == null || attacker.equals(victim)) {
            return;
        }
        if (!isPvpOn(attacker) || !isPvpOn(victim)) {
            event.setCancelled(true);
            if (!isPvpOn(attacker)) {
                plugin.getHudMessageService().show(attacker, net.kyori.adventure.text.Component.text(
                        "Seu PvP está desligado. Use /pvp on para lutar.",
                        net.kyori.adventure.text.format.NamedTextColor.GRAY));
            } else {
                plugin.getHudMessageService().show(attacker, net.kyori.adventure.text.Component.text(
                        victim.getName() + " está com PvP desligado.",
                        net.kyori.adventure.text.format.NamedTextColor.GRAY));
            }
        }
    }

    private static Player resolveAttacker(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        ProjectileSource source = null;
        if (damager instanceof Projectile projectile) {
            source = projectile.getShooter();
        } else if (damager instanceof AreaEffectCloud cloud) {
            source = cloud.getSource();
        } else if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) {
            return p;
        }
        return source instanceof Player p ? p : null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Só jogadores podem usar /pvp.");
            return true;
        }
        if (!featureEnabled()) {
            player.sendMessage("§7O interruptor de PvP está desligado neste servidor.");
            return true;
        }
        boolean next;
        if (args.length == 0) {
            next = !isPvpOn(player);
        } else if (args[0].equalsIgnoreCase("on")) {
            next = true;
        } else if (args[0].equalsIgnoreCase("off")) {
            next = false;
        } else if (args[0].equalsIgnoreCase("status")) {
            player.sendMessage(isPvpOn(player) ? "§cSeu PvP está ligado." : "§aSeu PvP está desligado.");
            return true;
        } else {
            player.sendMessage("§7Uso: /pvp [on|off|status]");
            return true;
        }
        setPvp(player, next);
        player.sendMessage(next
                ? "§cPvP ligado. Você pode lutar com quem também ligou e disputar loot de eventos."
                : "§aPvP desligado. Ninguém pode te atacar e os eventos ficam cooperativos para você.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("on", "off", "status").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))).toList();
        }
        return List.of();
    }
}
