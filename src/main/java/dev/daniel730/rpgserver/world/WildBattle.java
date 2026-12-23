package dev.daniel730.rpgserver.world;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Raider;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Troops on the field: the guards of a village somebody challenged, or invaders from another village. */
final class WildBattle {

    private static final int FAR = 48;

    enum Kind { CONQUEST, RAID_VILLAGE, RAID_TOWN }

    final String id;
    final Kind kind;
    final WildVillage village;    // the one being defended; null when a player's town is
    final WildVillage attacker;   // null in a conquest
    final String town;            // name of the player's town under attack
    final UUID challenger;
    final Location center;
    final int radius;             // how far from the middle players still count as fighting
    final int level;
    final int waves;
    final long ends;
    int wave;
    long lastPlayer = System.currentTimeMillis();
    final Set<UUID> troops = new HashSet<>();
    final Set<UUID> helpers = new HashSet<>();
    final BossBar bar;
    private final Set<Player> watching = new HashSet<>();
    private final String troopName;
    private int waveSize = 1;

    WildBattle(String id, Kind kind, WildVillage village, WildVillage attacker, String town, UUID challenger,
               Location center, int radius, int waves, long ends) {
        this.id = id;
        this.kind = kind;
        this.village = village;
        this.attacker = attacker;
        this.town = town;
        this.challenger = challenger;
        this.center = center;
        this.radius = radius;
        this.waves = waves;
        this.ends = ends;
        this.level = attacker != null ? attacker.level : village.level;
        this.troopName = attacker != null ? "§cInvasor de " + attacker.name : "§eGuarda de " + village.name;
        this.bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
    }

    String place() {
        return village != null ? village.name : town;
    }

    List<Player> players() {
        return center.getWorld().getPlayers().stream().filter(p -> !p.isDead()
                && p.getGameMode() != org.bukkit.GameMode.SPECTATOR
                && p.getLocation().distanceSquared(center) <= (double) radius * radius).toList();
    }

    /** False when not a single one could be placed. */
    boolean nextWave(NamespacedKey key, int size, double from, double to) {
        wave++;
        boolean last = wave >= waves;
        for (int i = 0; i < size; i++) {
            Location at = ground(from, to);
            boolean captain = last && i == 0;
            EntityType type = captain || i % 3 != 2 ? EntityType.VINDICATOR : EntityType.PILLAGER;
            Entity e = center.getWorld().spawnEntity(at, type);
            if (!(e instanceof Mob mob) || !e.isValid()) {
                e.remove();
                continue;
            }
            mob.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
            mob.setPersistent(true);
            mob.setRemoveWhenFarAway(false);
            mob.setCanPickupItems(false);
            if (mob instanceof Raider raider) {
                raider.setCanJoinRaid(false);
                raider.setPatrolLeader(false);
            }
            if (mob.getEquipment() != null) {
                mob.getEquipment().setHelmet(null);
                mob.getEquipment().setDropChance(EquipmentSlot.HAND, 0f);
            }
            mob.customName(Component.text(captain ? troopName.replace("Guarda", "Capitão").replace("Invasor", "Chefe")
                    : troopName));
            if (captain) {
                mob.setCustomNameVisible(true);
                attribute(mob, Attribute.MAX_HEALTH, 40 + 12 * level);
                attribute(mob, Attribute.SCALE, 1.25);
                mob.setHealth(40 + 12 * level);
            }
            troops.add(mob.getUniqueId());
        }
        waveSize = Math.max(1, troops.size());
        return !troops.isEmpty();
    }

    private static void attribute(LivingEntity e, Attribute attribute, double value) {
        AttributeInstance inst = e.getAttribute(attribute);
        if (inst != null) {
            inst.setBaseValue(value);
        }
    }

    /** A dry spot around the middle, at about its height when there is one, so nobody starts on a roof. */
    private Location ground(double from, double to) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location best = null;
        double off = Double.MAX_VALUE;
        for (int i = 0; i < 10; i++) {
            double angle = r.nextDouble() * Math.PI * 2;
            double far = from + r.nextDouble() * Math.max(1, to - from);
            Location at = center.clone().add(Math.cos(angle) * far, 0, Math.sin(angle) * far);
            var top = center.getWorld().getHighestBlockAt(at);
            double height = Math.abs(top.getY() + 1 - center.getY()) + (top.isLiquid() || top.getType() == Material.LAVA
                    ? 100 : 0);
            if (height < off) {
                off = height;
                best = top.getLocation().add(0.5, 1, 0.5);
            }
        }
        return best;
    }

    /** Points the troops at the players, brings back the lost ones and forgets those that are gone. */
    void command() {
        List<Player> players = players();
        if (!players.isEmpty()) {
            lastPlayer = System.currentTimeMillis();
        }
        for (UUID one : Set.copyOf(troops)) {
            Entity e = Bukkit.getEntity(one);
            if (!(e instanceof Mob mob) || e.isDead()) {
                if (center.isChunkLoaded() && !players.isEmpty()) {
                    troops.remove(one);
                }
                continue;
            }
            if (mob.getLocation().distanceSquared(center) > (double) radius * radius) {
                mob.teleport(ground(4, 12));
            }
            mob.setGlowing(troops.size() <= 2); // the last ones may be stuck out of sight
            if (!(mob.getTarget() instanceof Player)) {
                players.stream().filter(p -> p.getGameMode() == org.bukkit.GameMode.SURVIVAL
                                || p.getGameMode() == org.bukkit.GameMode.ADVENTURE)
                        .filter(p -> p.getLocation().distanceSquared(mob.getLocation()) < FAR * FAR)
                        .min(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(mob.getLocation())))
                        .ifPresent(mob::setTarget);
            }
        }
        bar.name(Component.text(title() + "  •  onda " + wave + " de " + waves + "  •  restam " + troops.size()));
        bar.progress(Math.clamp(troops.size() / (float) waveSize, 0f, 1f));
        watching.removeIf(p -> {
            boolean left = !players.contains(p);
            if (left) {
                p.hideBossBar(bar);
            }
            return left;
        });
        players.stream().filter(watching::add).forEach(p -> p.showBossBar(bar));
    }

    private String title() {
        return kind == Kind.CONQUEST ? "Conquista de " + place() : "Defenda " + place();
    }

    void clear() {
        for (UUID one : troops) {
            Entity e = Bukkit.getEntity(one);
            if (e != null) {
                e.remove();
            }
        }
        troops.clear();
        watching.forEach(p -> p.hideBossBar(bar));
        watching.clear();
    }
}
