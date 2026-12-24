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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Natural monsters get stronger with the distance to the nearest town border, so towns push danger
 * away. Hordes, the weekly boss, spawners and Civs mobs keep their own strength.
 */
public final class MonsterZones implements Listener {

    record Zone(String id, double from, String name, double health, double damage, double xp, double elite,
                int hunt) { }

    /** Where a spot is and how much the town next to it makes the monsters stronger. */
    private record Danger(Zone zone, double threat) { }

    private final RpgServerPlugin plugin;
    private final FoodService food;
    private final NamespacedKey zoneKey;
    private final NamespacedKey eliteKey;
    private final NamespacedKey damageKey;
    private final List<Zone> zones = new ArrayList<>();
    private final Map<UUID, String> lastZone = new HashMap<>();
    private Map<CivsHook.TownSnapshot, Double> towns = Map.of();
    private BukkitTask task;

    public MonsterZones(RpgServerPlugin plugin, FoodService food) {
        this.plugin = plugin;
        this.food = food;
        this.zoneKey = new NamespacedKey(plugin, "zone");
        this.eliteKey = new NamespacedKey(plugin, "elite");
        this.damageKey = new NamespacedKey(plugin, "zone_damage");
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
                        z.getDouble(id + ".elite"), Math.max(1, z.getInt(id + ".hunt", 1))));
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

    /** How many times more the monsters of a zone gain next to a town of this type. */
    static double threat(ConfigurationSection monsters, String townType) {
        return monsters == null || townType == null ? 0
                : Math.max(0, monsters.getDouble("town-threat." + townType.toLowerCase(Locale.ROOT), 0));
    }

    /** What a kill is worth where a building asks for hunting: the harder the monster, the more. */
    public int huntWorth(Entity mob) {
        if (task == null) {
            return 1;
        }
        Zone zone = zoneOf(mob);
        int worth = zone == null ? 1 : zone.hunt();
        return isElite(mob) ? Math.max(worth, food.config().getInt("monsters.elite.hunt", worth)) : worth;
    }

    private Zone zoneOf(Entity mob) {
        return byId(mob.getPersistentDataContainer().getOrDefault(zoneKey, PersistentDataType.STRING, ""));
    }

    private boolean isElite(Entity mob) {
        return mob.getPersistentDataContainer().has(eliteKey, PersistentDataType.BYTE);
    }

    /** Null zone means safe. */
    private Danger dangerAt(Location at) {
        World world = at.getWorld();
        if (world.getEnvironment() == World.Environment.NETHER) {
            return new Danger(byId(food.config().getString("monsters.nether-zone", "")), 0);
        }
        if (world.getEnvironment() != World.Environment.NORMAL) {
            return new Danger(null, 0);
        }
        double nearest = Double.MAX_VALUE;
        double threat = 0;
        for (Map.Entry<CivsHook.TownSnapshot, Double> entry : towns.entrySet()) {
            CivsHook.TownSnapshot town = entry.getKey();
            if (world.equals(town.center().getWorld())) {
                double distance = Math.hypot(at.getX() - town.center().getX(), at.getZ() - town.center().getZ())
                        - town.radius();
                if (distance < nearest) {
                    nearest = distance;
                    threat = entry.getValue();
                }
            }
        }
        if (nearest == Double.MAX_VALUE) { // no town here yet: measure from the spawn
            nearest = Math.hypot(at.getX() - world.getSpawnLocation().getX(), at.getZ() - world.getSpawnLocation().getZ());
        }
        return new Danger(zoneFor(zones, nearest), threat);
    }

    private Zone byId(String id) {
        return zones.stream().filter(z -> z.id().equals(id)).findFirst().orElse(null);
    }

    private void tick() {
        ConfigurationSection monsters = food.config().getConfigurationSection("monsters");
        Map<CivsHook.TownSnapshot, Double> now = new HashMap<>();
        for (CivsHook.TownSnapshot town : plugin.getCivsHook().listTowns()) {
            now.put(town, threat(monsters, plugin.getCivsHook().townType(town.name())));
        }
        towns = now;
        for (Player player : Bukkit.getOnlinePlayers()) {
            Zone zone = dangerAt(player.getLocation()).zone();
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
        Danger danger = dangerAt(event.getLocation());
        Zone zone = danger.zone();
        if (zone == null) {
            return;
        }
        LivingEntity mob = event.getEntity();
        mob.getPersistentDataContainer().set(zoneKey, PersistentDataType.STRING, zone.id());
        mob.getPersistentDataContainer().set(damageKey, PersistentDataType.DOUBLE,
                zone.damage() * (1 + danger.threat()));
        boost(mob, Attribute.MAX_HEALTH, zoneKey, zone.health() * (1 + danger.threat()));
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
        double more = source.getPersistentDataContainer().getOrDefault(damageKey, PersistentDataType.DOUBLE, 0.0);
        if (more > 0) {
            event.setDamage(event.getDamage() * (1 + more));
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        LivingEntity mob = event.getEntity();
        Zone zone = zoneOf(mob);
        if (task == null || zone == null || mob.getKiller() == null) {
            return;
        }
        event.setDroppedExp((int) Math.round(event.getDroppedExp() * (1 + zone.xp())));
        plugin.getQuestManager().handleZoneKill(mob.getKiller(), zone.id(), isElite(mob));
        if (isElite(mob)) {
            ItemStack drop = food.item(food.config().getString("monsters.elite.drop", ""), 1);
            if (drop != null) {
                event.getDrops().add(drop);
            }
        }
    }
}
