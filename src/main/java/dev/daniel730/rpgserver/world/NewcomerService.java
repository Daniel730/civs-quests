package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;

/**
 * First visit: players with little play time arrive once next to the guides, get a starter kit and
 * are ignored by monsters for a while. Protection counts play time (not real time) and ends early
 * when the player attacks a monster. State lives on the player, so it survives restarts.
 */
public final class NewcomerService implements Listener {

    static final long TICKS_PER_HOUR = 72_000L;
    private static final long PROTECTION_OVER = 0L;

    private final RpgServerPlugin plugin;
    private final NamespacedKey arrivedKey;
    private final NamespacedKey protectedUntilKey;
    private BukkitTask task;

    public NewcomerService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.arrivedKey = new NamespacedKey(plugin, "newcomer_arrived");
        this.protectedUntilKey = new NamespacedKey(plugin, "newcomer_protected_until");
    }

    public void start() {
        stop();
        if (cfg() != null && cfg().getBoolean("enabled", false)) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::expireProtection, 20L * 30, 20L * 30);
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private ConfigurationSection cfg() {
        return plugin.getConfig().getConfigurationSection("newcomers");
    }

    private boolean enabled() {
        return task != null;
    }

    static boolean shouldArrive(boolean alreadyArrived, long playedTicks, double maxHours) {
        return !alreadyArrived && playedTicks < maxHours * TICKS_PER_HOUR;
    }

    static boolean protectionActive(Long protectedUntil, long playedTicks) {
        return protectedUntil != null && playedTicks < protectedUntil;
    }

    private static long played(Player player) {
        return player.getStatistic(Statistic.PLAY_ONE_MINUTE); // counted in ticks despite the name
    }

    private boolean isProtected(Player player) {
        return protectionActive(player.getPersistentDataContainer().get(protectedUntilKey, PersistentDataType.LONG),
                played(player));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (enabled()) {
            arriveWhenLoggedIn(event.getPlayer());
        }
    }

    /** AuthMe freezes players until they log in, so moving them earlier would be undone. */
    private void arriveWhenLoggedIn(Player player) {
        Bukkit.getScheduler().runTaskTimer(plugin, timer -> {
            if (!player.isOnline() || !enabled()) {
                timer.cancel();
            } else if (isAuthenticated(player)) {
                timer.cancel();
                arrive(player);
            }
        }, 20L, 20L);
    }

    private void arrive(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        ConfigurationSection c = cfg();
        if (!shouldArrive(data.has(arrivedKey, PersistentDataType.BYTE), played(player),
                c.getDouble("max-play-hours", 5))) {
            return;
        }
        Location target = parsePoint(c.getString("location", ""));
        if (target == null) {
            plugin.getLogger().warning("newcomers.location inválido; esperado \"mundo,x,y,z,yaw\".");
            return;
        }
        player.teleportAsync(target).thenAccept(ok -> {
            if (!ok) {
                return; // tries again on the next join
            }
            data.set(arrivedKey, PersistentDataType.BYTE, (byte) 1);
            giveKit(player, c);
            double hours = c.getDouble("protection-hours", 2);
            if (hours > 0) {
                data.set(protectedUntilKey, PersistentDataType.LONG, played(player) + (long) (hours * TICKS_PER_HOUR));
            }
            player.playSound(target, Sound.BLOCK_BELL_USE, 1f, 1f);
            for (String line : c.getStringList("welcome")) {
                player.sendMessage(line.replace('&', '§'));
            }
        });
    }

    /** Reads "world,x,y,z[,yaw]"; null when it is malformed or the world is not loaded. */
    public static Location parsePoint(String raw) {
        String[] p = raw.split(",");
        World world = p.length >= 4 ? Bukkit.getWorld(p[0].trim()) : null;
        if (world == null) {
            return null;
        }
        try {
            float yaw = p.length > 4 ? Float.parseFloat(p[4].trim()) : 0f;
            return new Location(world, Double.parseDouble(p[1].trim()), Double.parseDouble(p[2].trim()),
                    Double.parseDouble(p[3].trim()), yaw, 0f);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void giveKit(Player player, ConfigurationSection c) {
        for (String raw : c.getStringList("kit")) {
            ItemStack stack = WorldRewards.parseItem(raw, 1);
            if (stack != null) {
                player.getInventory().addItem(stack).values()
                        .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
            }
        }
    }

    private boolean isAuthenticated(Player player) {
        Plugin authMe = Bukkit.getPluginManager().getPlugin("AuthMe");
        if (authMe == null || !authMe.isEnabled()) {
            return true;
        }
        try {
            Class<?> api = Class.forName("fr.xephi.authme.api.v3.AuthMeApi", true, authMe.getClass().getClassLoader());
            Object instance = api.getMethod("getInstance").invoke(null);
            Method check = api.getMethod("isAuthenticated", Player.class);
            return instance != null && (boolean) check.invoke(instance, player);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("AuthMe sem a API esperada: " + e.getMessage());
            return true;
        }
    }

    // ---- protection ---------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent event) {
        if (enabled() && event.getTarget() instanceof Player player && event.getEntity() instanceof Enemy
                && isProtected(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!enabled()) {
            return;
        }
        Entity source = source(event.getDamager());
        if (event.getEntity() instanceof Player victim && source instanceof Enemy && isProtected(victim)) {
            event.setCancelled(true);
        } else if (source instanceof Player attacker && event.getEntity() instanceof Enemy && isProtected(attacker)) {
            endProtection(attacker, "§eVocê atacou um monstro: a proteção de novato acabou. Boa luta!");
        }
    }

    private static Entity source(Entity damager) {
        return damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter
                ? shooter : damager;
    }

    private void expireProtection() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Long until = player.getPersistentDataContainer().get(protectedUntilKey, PersistentDataType.LONG);
            if (until != null && until != PROTECTION_OVER && !protectionActive(until, played(player))) {
                endProtection(player, "§eSua proteção de novato acabou. Os monstros já podem te atacar.");
            }
        }
    }

    private void endProtection(Player player, String message) {
        player.getPersistentDataContainer().set(protectedUntilKey, PersistentDataType.LONG, PROTECTION_OVER);
        player.sendMessage(message);
    }
}
