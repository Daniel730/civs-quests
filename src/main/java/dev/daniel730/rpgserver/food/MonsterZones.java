package dev.daniel730.rpgserver.food;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Natural monsters get stronger with the distance to the nearest town border, so towns push danger
 * away. Hordes, the weekly boss, spawners and Civs mobs keep their own strength.
 */
public final class MonsterZones implements Listener {

    record Zone(String id, double from, String name, double health, double damage, double xp, double elite) { }

    private final RpgServerPlugin plugin;
    private final FoodService food;
    private final NamespacedKey zoneKey;
    private final NamespacedKey eliteKey;
    private final List<Zone> zones = new ArrayList<>();
    private final Map<UUID, String> lastZone = new HashMap<>();
    private List<CivsHook.TownSnapshot> towns = List.of();
    private BukkitTask task;

    public MonsterZones(RpgServerPlugin plugin, FoodService food) {
        this.plugin = plugin;
        this.food = food;
        this.zoneKey = new NamespacedKey(plugin, "zone");
        this.eliteKey = new NamespacedKey(plugin, "elite");
    }

    /** Call after {@link FoodService#start()}, which loads food.yml. */
    public void start() {
        stop();
        ConfigurationSection c = food.config().getConfigurationSection("monsters");
        if (!food.isEnabled() || c == null || !c.getBoolean("enabled", false)) {
            return;
        }
        ConfigurationSection z = c.getConfigurationSection("zones");
        if (z != null) {
            for (String id : z.getKeys(false)) {
                zones.add(new Zone(id, z.getDouble(id + ".from"), z.getString(id + ".name", id),
                        z.getDouble(id + ".health"), z.getDouble(id + ".damage"), z.getDouble(id + ".xp"),
                        z.getDouble(id + ".elite")));
            }
        }
        zones.sort(Comparator.comparingDouble(Zone::from));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 40L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        zones.clear();
        lastZone.clear();
    }

    static Zone zoneFor(List<Zone> sorted, double distance) {
        Zone out = null;
        for (Zone zone : sorted) {
            if (distance > zone.from()) {
                out = zone;
            }
        }
        return out;
    }

    /** Null means safe. */
    private Zone zoneAt(Location at) {
        World world = at.getWorld();
        if (world.getEnvironment() == World.Environment.NETHER) {
            return byId(food.config().getString("monsters.nether-zone", ""));
        }
        if (world.getEnvironment() != World.Environment.NORMAL) {
            return null;
        }
        double nearest = Double.MAX_VALUE;
        for (CivsHook.TownSnapshot town : towns) {
            if (world.equals(town.center().getWorld())) {
                nearest = Math.min(nearest, Math.hypot(at.getX() - town.center().getX(), at.getZ() - town.center().getZ())
                        - town.radius());
            }
        }
        if (nearest == Double.MAX_VALUE) { // no town here yet: measure from the spawn
            nearest = Math.hypot(at.getX() - world.getSpawnLocation().getX(), at.getZ() - world.getSpawnLocation().getZ());
        }
        return zoneFor(zones, nearest);
    }

    private Zone byId(String id) {
        return zones.stream().filter(z -> z.id().equals(id)).findFirst().orElse(null);
    }

    private void tick() {
        towns = plugin.getCivsHook().listTowns();
        for (Player player : Bukkit.getOnlinePlayers()) {
            Zone zone = zoneAt(player.getLocation());
            String id = zone == null ? "" : zone.id();
            String before = lastZone.put(player.getUniqueId(), id);
            if (before != null && !before.equals(id)) {
                player.showTitle(Title.title(Component.empty(),
                        Component.text(zone == null ? "§aZona segura" : zone.name()),
                        Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(500))));
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastZone.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        if (task == null || !(event.getEntity() instanceof Enemy)) {
            return;
        }
        switch (event.getSpawnReason()) {
            case NATURAL, REINFORCEMENTS, JOCKEY, PATROL -> { }
            default -> {
                return;
            }
        }
        Zone zone = zoneAt(event.getLocation());
        if (zone == null) {
            return;
        }
        LivingEntity mob = event.getEntity();
        mob.getPersistentDataContainer().set(zoneKey, PersistentDataType.STRING, zone.id());
        boost(mob, Attribute.MAX_HEALTH, zoneKey, zone.health());
        if (ThreadLocalRandom.current().nextDouble() < zone.elite()) {
            makeElite(mob);
        }
        mob.setHealth(mob.getAttribute(Attribute.MAX_HEALTH).getValue());
    }

    private void makeElite(LivingEntity mob) {
        ConfigurationSection c = food.config().getConfigurationSection("monsters.elite");
        if (c == null) {
            return;
        }
        mob.getPersistentDataContainer().set(eliteKey, PersistentDataType.BYTE, (byte) 1);
        boost(mob, Attribute.MAX_HEALTH, eliteKey, c.getDouble("health", 1));
        boost(mob, Attribute.SCALE, eliteKey, c.getDouble("scale", 1.3) - 1);
        mob.customName(Component.text("☠ ", NamedTextColor.DARK_PURPLE)
                .append(Component.translatable(mob.getType().translationKey())).append(Component.text(" de elite")));
    }

    /** Multiplies on top of the other boosts, so an elite has twice the health of its zone. */
    private static void boost(LivingEntity mob, Attribute attribute, NamespacedKey key, double amount) {
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance != null && amount != 0) {
            instance.addModifier(new AttributeModifier(key, amount, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (task == null || !(event.getEntity() instanceof Player)) {
            return;
        }
        Entity source = event.getDamager() instanceof Projectile p && p.getShooter() instanceof Entity shooter
                ? shooter : event.getDamager();
        Zone zone = byId(source.getPersistentDataContainer().getOrDefault(zoneKey, PersistentDataType.STRING, ""));
        if (zone != null) {
            event.setDamage(event.getDamage() * (1 + zone.damage()));
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        LivingEntity mob = event.getEntity();
        Zone zone = byId(mob.getPersistentDataContainer().getOrDefault(zoneKey, PersistentDataType.STRING, ""));
        if (task == null || zone == null || mob.getKiller() == null) {
            return;
        }
        event.setDroppedExp((int) Math.round(event.getDroppedExp() * (1 + zone.xp())));
        if (mob.getPersistentDataContainer().has(eliteKey, PersistentDataType.BYTE)) {
            ItemStack drop = food.item(food.config().getString("monsters.elite.drop", ""), 1);
            if (drop != null) {
                event.getDrops().add(drop);
            }
        }
    }
}
