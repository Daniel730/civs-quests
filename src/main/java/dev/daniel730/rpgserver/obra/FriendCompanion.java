package dev.daniel730.rpgserver.obra;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.function.Predicate;

/**
 * Somebody walking along with a player. The figures cannot walk by themselves, so a creature that nobody sees finds
 * the way, like any other of the game, and the figure goes where it goes.
 */
final class FriendCompanion {

    /** How often {@link #tick} is called, in ticks. */
    static final int STEP = 2;
    private static final int THINK = 10;
    private static final double NEAR = 3.5;
    private static final double RUNS = 6;
    /** Further than this they appear next to the player instead of walking. */
    private static final double LOST = 22;
    private static final double GUARDS = 11;
    private static final double BLOW = 2.6;
    private static final double PACE = 0.4;
    private static final int STUCK = 80;

    private final ObraWatch watch;
    private final Player player;
    private final LivingEntity body;
    /** Damage of one blow; 0 for who does not fight. */
    private final double strength;
    private final long began = System.currentTimeMillis();
    private Mob legs;
    private LivingEntity foe;
    private TextDisplay bubble;
    private long now;
    private long bubbleUntil;
    private long nextBlow;
    private long still;
    private Location last;

    FriendCompanion(ObraWatch watch, Player player, LivingEntity body, double strength) {
        this.watch = watch;
        this.player = player;
        this.body = body;
        this.strength = strength;
        body.setPersistent(false);
        walkFrom(body.getLocation());
    }

    Player player() {
        return player;
    }

    LivingEntity body() {
        return body;
    }

    boolean fights() {
        return strength > 0;
    }

    boolean fighting() {
        return foe != null;
    }

    long minutes() {
        return (System.currentTimeMillis() - began) / 60_000;
    }

    boolean valid() {
        return body.isValid();
    }

    /** True for the figure and for the creature under it. */
    boolean is(Entity entity) {
        return entity.equals(body) || entity.equals(legs);
    }

    private void walkFrom(Location at) {
        if (legs != null) {
            legs.remove();
        }
        legs = at.getWorld().spawn(at, WanderingTrader.class, t -> {
            t.setVisibleByDefault(false);
            t.setPersistent(false);
            t.setInvulnerable(true);
            t.setSilent(true);
            t.setCollidable(false);
            t.setDespawnDelay(0); // never leaves by itself
            t.setCanPickupItems(false);
            t.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(PACE);
            t.getAttribute(Attribute.STEP_HEIGHT).setBaseValue(1.1);
            t.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(LOST + 6);
        });
        var goals = Bukkit.getMobGoals();
        goals.getAllGoals(legs).stream().filter(g -> !g.getKey().equals(VanillaGoal.FLOAT))
                .toList().forEach(g -> goals.removeGoal(legs, g));
        legs.getPathfinder().setCanFloat(true);
        last = at;
        still = 0;
    }

    void remove() {
        if (bubble != null) {
            bubble.remove();
        }
        if (legs != null) {
            legs.remove();
        }
        if (body.isValid()) {
            body.getWorld().spawnParticle(Particle.CLOUD, body.getLocation().add(0, 1, 0), 12, 0.3, 0.6, 0.3, 0.02);
            body.remove();
        }
    }

    void tick() {
        now += STEP;
        if (!body.isValid() || player.isDead()) {
            return;
        }
        boolean away = !player.getWorld().equals(body.getWorld())
                || player.getLocation().distanceSquared(body.getLocation()) > LOST * LOST;
        if (away || !legs.isValid()) {
            catchUp();
            return;
        }
        if (now % THINK == 0) {
            think();
        }
        Location at = legs.getLocation();
        boolean moves = at.distanceSquared(body.getLocation()) > 0.0004;
        if (moves) {
            at.setPitch(0);
            at.setYaw(yaw(at.toVector().subtract(body.getLocation().toVector()), body.getYaw()));
        } else {
            face(at, foe != null && foe.isValid() ? foe.getEyeLocation() : player.getEyeLocation());
        }
        body.teleport(at);
        body.setBodyYaw(at.getYaw());
        if (foe != null) {
            strike();
        }
        drawBubble();
    }

    private void think() {
        foe = strength > 0 ? threat() : null;
        double far = player.getLocation().distance(legs.getLocation());
        if (foe != null) {
            legs.getPathfinder().moveTo(foe, 1);
        } else if (far > NEAR) {
            legs.getPathfinder().moveTo(player, far > RUNS || player.isSprinting() ? 1 : 0.8);
        } else {
            legs.getPathfinder().stopPathfinding();
        }
        // a wall, a river or a door in between: they find another way when nobody looks
        still = far > RUNS && foe == null && last.distanceSquared(legs.getLocation()) < 0.25 ? still + THINK : 0;
        last = legs.getLocation();
        if (still >= STUCK) {
            catchUp();
        }
    }

    /** Next to the player, as soon as there is ground there to stand on. */
    private void catchUp() {
        if (now % THINK != 0 || player.isInsideVehicle() || player.isGliding() || player.isFlying()) {
            return;
        }
        Location to = beside(player.getLocation());
        if (to == null) {
            return;
        }
        foe = null;
        if (bubble != null) {
            bubble.remove();
            bubble = null;
        }
        body.teleport(to);
        walkFrom(to);
        to.getWorld().spawnParticle(Particle.CLOUD, to.clone().add(0, 0.5, 0), 5, 0.2, 0.3, 0.2, 0.01);
    }

    /** Somewhere to stand close to this place, behind it if possible; null when there is only air or water. */
    static Location beside(Location at) {
        double back = Math.toRadians(at.getYaw()) - Math.PI / 2;
        for (double far : new double[]{2, 3, 1}) {
            for (double turn : new double[]{0, 0.8, -0.8, 1.6, -1.6, 2.4, -2.4, Math.PI}) {
                Block feet = at.clone().add(Math.cos(back + turn) * far, 0.1, Math.sin(back + turn) * far).getBlock();
                for (int dy : new int[]{0, 1, -1, -2}) {
                    Block one = feet.getRelative(0, dy, 0);
                    if (stands(one)) {
                        return one.getLocation().add(0.5, 0, 0.5);
                    }
                }
            }
        }
        return stands(at.getBlock()) ? at.clone() : null;
    }

    static boolean stands(Block feet) {
        return clear(feet) && clear(feet.getRelative(0, 1, 0)) && feet.getRelative(0, -1, 0).isSolid()
                && LifeGround.safe(feet.getRelative(0, -1, 0).getType());
    }

    private static boolean clear(Block block) {
        return block.isPassable() && !block.isLiquid() && LifeGround.safe(block.getType());
    }

    // ---- fighting -----------------------------------------------------------

    private LivingEntity threat() {
        Predicate<LivingEntity> mine = one -> watch.hostile(one) && sees(one);
        if (foe != null && foe.isValid() && mine.test(foe)
                && foe.getLocation().distanceSquared(player.getLocation()) < GUARDS * GUARDS * 1.7) {
            return foe;
        }
        LivingEntity best = null;
        double close = Double.MAX_VALUE;
        for (LivingEntity one : player.getLocation().getNearbyLivingEntities(GUARDS, 6, mine)) {
            double d = one.getLocation().distanceSquared(body.getLocation());
            if (d < close) {
                close = d;
                best = one;
            }
        }
        return best;
    }

    private boolean sees(LivingEntity one) {
        Location eyes = body.getEyeLocation();
        Vector way = one.getEyeLocation().toVector().subtract(eyes.toVector());
        double length = way.length();
        return length < 1 || eyes.getWorld().rayTraceBlocks(eyes, way, length, FluidCollisionMode.NEVER, true) == null;
    }

    private void strike() {
        if (!foe.isValid() || foe.isDead() || now < nextBlow
                || foe.getLocation().distanceSquared(body.getLocation()) > BLOW * BLOW) {
            return;
        }
        nextBlow = now + 24;
        body.swingMainHand();
        Vector push = foe.getLocation().toVector().subtract(body.getLocation().toVector()).setY(0);
        if (push.lengthSquared() > 0.01) {
            foe.setVelocity(push.normalize().multiply(foe instanceof Creeper ? 0.7 : 0.3).setY(0.2));
        }
        World world = foe.getWorld();
        world.spawnParticle(Particle.SWEEP_ATTACK, foe.getLocation().add(0, 1, 0), 1);
        world.playSound(foe.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.7f, 1f);
        watch.hurt(foe, strength);
    }

    // ---- speech -------------------------------------------------------------

    void say(Component line, long ticks) {
        bubbleUntil = now + ticks;
        if (bubble != null && bubble.isValid()) {
            bubble.text(line);
            return;
        }
        bubble = bubble(over(), line);
    }

    /** Words over a head. */
    static TextDisplay bubble(Location at, Component line) {
        return at.getWorld().spawn(at, TextDisplay.class, t -> {
            t.setPersistent(false);
            t.text(line);
            t.setBillboard(Display.Billboard.CENTER);
            t.setBackgroundColor(Color.fromARGB(150, 20, 20, 24));
            t.setLineWidth(180);
            t.setTeleportDuration(3);
            t.setViewRange(0.4f);
            t.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.7f),
                    new Quaternionf()));
        });
    }

    private Location over() {
        Location at = body.getLocation().add(0, body.getHeight() + (body instanceof Cat ? 0.6 : 0.95), 0);
        at.setYaw(0);
        at.setPitch(0);
        return at;
    }

    private void drawBubble() {
        if (bubble == null) {
            return;
        }
        if (now >= bubbleUntil || !bubble.isValid()) {
            bubble.remove();
            bubble = null;
        } else {
            bubble.teleport(over());
        }
    }

    // ---- small things -------------------------------------------------------

    private static float yaw(Vector way, float otherwise) {
        return way.getX() * way.getX() + way.getZ() * way.getZ() < 0.0001 ? otherwise
                : (float) Math.toDegrees(Math.atan2(-way.getX(), way.getZ()));
    }

    private void face(Location at, Location to) {
        Vector way = to.toVector().subtract(body.getEyeLocation().toVector());
        if (way.lengthSquared() > 0.01) {
            at.setDirection(way);
        }
    }
}
