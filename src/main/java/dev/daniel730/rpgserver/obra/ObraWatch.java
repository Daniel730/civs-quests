package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.PigZombie;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent.RegainReason;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** What the buildings do by themselves: guards and towers shoot, fountains heal and lamps keep monsters away. */
final class ObraWatch implements Listener {

    /** Health of the strongest monster they deal with; bosses are for the players. */
    private static final double TOUGH = 150;
    private static final int HIGH = 24;

    /** Reach of a little building over the ground around it. */
    private record Reach(Location at, int radius) {
        boolean covers(Location other) {
            double dx = other.getX() - at.getX();
            double dz = other.getZ() - at.getZ();
            return dx * dx + dz * dz <= radius * radius && Math.abs(other.getY() - at.getY()) <= HIGH;
        }
    }

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final NamespacedKey shotKey;
    private final ObraLife life;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private List<Reach> calm = List.of();
    private List<Reach> fountains = List.of();

    ObraWatch(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
        this.shotKey = new NamespacedKey(plugin, "obra_shot");
        this.life = new ObraLife(plugin, service, this);
    }

    ObraLife life() {
        return life;
    }

    void start() {
        stop();
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::patrol, 130L, 40L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, () ->
                service.people().turn(service.world().getPlayers()), 130L, 10L));
        life.start();
    }

    void stop() {
        life.stop();
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        calm = List.of();
        fountains = List.of();
    }

    private void patrol() {
        readSmallWorks();
        World world = service.world();
        if (world.getPlayers().isEmpty()) {
            return;
        }
        double reach = service.config().getDouble("guard.reach", 16);
        double damage = service.config().getDouble("guard.damage", 6);
        for (Person person : service.people().all()) {
            LivingEntity body = person.role().equals(ObraWalls.GUARD) ? service.people().body(person.tag()) : null;
            LivingEntity target = body == null ? null : shoot(body.getEyeLocation(), reach, damage);
            if (target != null) {
                Location look = body.getEyeLocation().setDirection(target.getLocation().toVector()
                        .subtract(body.getLocation().toVector()));
                body.setRotation(look.getYaw(), look.getPitch());
                body.setBodyYaw(look.getYaw());
                body.swingMainHand();
            }
        }
        for (Location tower : service.towers()) {
            if (world.isChunkLoaded(tower.getBlockX() >> 4, tower.getBlockZ() >> 4)) {
                shoot(tower, service.config().getDouble("tower.reach", 40),
                        service.config().getDouble("tower.damage", 8));
            }
        }
        for (Player player : world.getPlayers()) {
            double most = player.getAttribute(Attribute.MAX_HEALTH).getValue();
            if (!player.isDead() && player.getHealth() < most && fountains.stream().anyMatch(f ->
                    f.covers(player.getLocation()))) {
                player.heal(Math.max(1, most / 25), RegainReason.MAGIC);
                world.spawnParticle(Particle.HEART, player.getLocation().add(0, 2.1, 0), 1);
            }
        }
    }

    private void readSmallWorks() {
        List<Reach> quiet = new ArrayList<>();
        List<Reach> healing = new ArrayList<>();
        for (TownSnapshot town : service.towns()) {
            for (CivsJobs.Job job : service.smallWorks(town.name())) {
                ObraSmall small = service.small(job.type);
                Location at = CivsDesigner.mark(job).add(0.5, 0.5, 0.5);
                if (small.calm() > 0) {
                    quiet.add(new Reach(at, small.calm()));
                }
                if (small.heals() > 0) {
                    healing.add(new Reach(at, small.heals()));
                }
            }
        }
        calm = quiet;
        fountains = healing;
    }

    // ---- shots --------------------------------------------------------------

    /** Hits the closest monster in sight, if there is any. */
    private LivingEntity shoot(Location from, double reach, double damage) {
        LivingEntity target = null;
        double best = reach * reach;
        for (LivingEntity one : from.getNearbyLivingEntities(reach, this::hostile)) {
            double d = one.getEyeLocation().distanceSquared(from);
            if (d < best && inSight(from, one)) {
                best = d;
                target = one;
            }
        }
        if (target == null) {
            return null;
        }
        World world = from.getWorld();
        Vector step = target.getEyeLocation().toVector().subtract(from.toVector());
        int points = (int) step.length();
        step.normalize();
        for (int i = 1; i <= points; i++) {
            world.spawnParticle(Particle.CRIT, from.getX() + step.getX() * i, from.getY() + step.getY() * i,
                    from.getZ() + step.getZ() * i, 1, 0, 0, 0, 0);
        }
        world.playSound(from, Sound.ENTITY_ARROW_SHOOT, 1f, 0.9f);
        hurt(target, damage);
        return target;
    }

    /** Damage from the town itself. */
    void hurt(LivingEntity target, double damage) {
        target.getPersistentDataContainer().set(shotKey, PersistentDataType.BYTE, (byte) 1);
        target.damage(damage);
    }

    /** Monsters that the town deals with. */
    boolean hostile(LivingEntity one) {
        if (!(one instanceof Enemy) || one.isDead() || service.arena().owns(one)
                || one.getAttribute(Attribute.MAX_HEALTH) == null
                || one.getAttribute(Attribute.MAX_HEALTH).getValue() > TOUGH) {
            return false;
        }
        if (one.customName() != null && one.getPersistentDataContainer().isEmpty()) {
            return false; // somebody named it to keep it
        }
        return !(one instanceof Enderman || one instanceof PigZombie) || ((Mob) one).getTarget() != null;
    }

    private static boolean inSight(Location from, LivingEntity one) {
        Vector way = one.getEyeLocation().toVector().subtract(from.toVector());
        double length = way.length();
        return length < 0.5 || from.getWorld().rayTraceBlocks(from, way, length, FluidCollisionMode.NEVER, true) == null;
    }

    /** The wall is no monster farm: what it kills alone leaves nothing behind. */
    @EventHandler(ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        if (event.getEntity().getKiller() == null
                && event.getEntity().getPersistentDataContainer().has(shotKey, PersistentDataType.BYTE)) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    // ---- calm places and experience -----------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        if (calm.isEmpty() || event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL
                || !(event.getEntity() instanceof Enemy) || !event.getLocation().getWorld().equals(service.world())) {
            return;
        }
        for (Reach reach : calm) {
            if (reach.covers(event.getLocation())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExperience(PlayerExpChangeEvent event) {
        double extra = event.getAmount() * service.fame(event.getPlayer());
        if (extra > 0) {
            event.setAmount(event.getAmount() + (int) (extra + ThreadLocalRandom.current().nextDouble()));
        }
    }
}
