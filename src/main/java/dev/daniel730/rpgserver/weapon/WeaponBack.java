package dev.daniel730.rpgserver.weapon;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Draws a weapon on the back of a player: a display that rides them on the screens, so that it follows
 * without lag. It is only a picture, never saved with the world, and can be made again at any moment.
 */
final class WeaponBack {

    /** In degrees. Beyond this the wearer, in first person, would see the blade in front of the camera. */
    private static final float LOOKING_DOWN = 35f;
    private static final int SWING_TICKS = 6;
    private static final float SCALE = 0.85f;

    /** The clients place the display; on the server it only has to stay near, to be sent to the right players. */
    private static final double STRAY = 4;

    private final Plugin plugin;
    private final MountPacket mount;
    private final Set<UUID> mounted = new HashSet<>();
    private final Player player;
    private final ItemStack weapon;
    private final BodyYaw body;
    private int swinging;
    private ItemDisplay display;
    private Transformation shape;

    WeaponBack(Plugin plugin, MountPacket mount, Player player, ItemStack weapon) {
        this.plugin = plugin;
        this.mount = mount;
        this.player = player;
        this.weapon = weapon;
        this.body = new BodyYaw(player.getX(), player.getZ(), player.getBodyYaw());
    }

    /** The body turns to where the player looks while the arm swings. */
    void swing() {
        swinging = SWING_TICKS;
    }

    ItemStack weapon() {
        return weapon;
    }

    void update() throws ReflectiveOperationException {
        float yaw = body.tick(player.getX(), player.getZ(), player.getYaw(), swinging > 0);
        swinging = Math.max(0, swinging - 1);
        if (!visible()) {
            remove();
            return;
        }
        if (display == null || !display.isValid() || !display.getWorld().equals(player.getWorld())) {
            remove();
            display = player.getWorld().spawn(player.getLocation(), ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setItemStack(weapon);
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                d.setBillboard(Display.Billboard.FIXED);
                d.setTeleportDuration(1);
                d.setInterpolationDuration(2);
                d.setRotation(yaw, 0f);
            });
            shape = null;
        } else if (display.getLocation().distanceSquared(player.getLocation()) > STRAY * STRAY) {
            display.teleport(player.getLocation());
        }
        display.setRotation(yaw, 0f);
        Transformation now = shape(player.getPose() == Pose.SNEAKING, armored());
        if (!now.equals(shape)) {
            shape = now;
            display.setInterpolationDelay(0);
            display.setTransformation(now);
        }
        boolean inTheWay = player.getPitch() > LOOKING_DOWN;
        if (inTheWay && player.canSee(display)) {
            player.hideEntity(plugin, display);
        } else if (!inTheWay && !player.canSee(display)) {
            player.showEntity(plugin, display);
        }
        mount();
    }

    /** Once for each player who starts seeing both the wearer and the weapon. */
    private void mount() throws ReflectiveOperationException {
        Set<Player> viewers = new HashSet<>(display.getTrackedBy());
        viewers.removeIf(viewer -> !viewer.equals(player) && !player.getTrackedBy().contains(viewer));
        mounted.removeIf(id -> viewers.stream().noneMatch(viewer -> viewer.getUniqueId().equals(id)));
        for (Player viewer : viewers) {
            if (mounted.add(viewer.getUniqueId())) {
                mount.send(viewer, player, display);
            }
        }
    }

    void remove() {
        if (display != null) {
            display.remove();
            display = null;
            mounted.clear();
        }
    }

    private boolean visible() {
        if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR || player.isInvisible()
                || player.hasMetadata("vanished")) {
            return false;
        }
        return switch (player.getPose()) {
            case STANDING, SNEAKING, SITTING -> true;
            default -> false; // lying, swimming or gliding: the body is not upright
        };
    }

    private boolean armored() {
        ItemStack chest = player.getInventory().getChestplate();
        return chest != null && chest.getType() != Material.AIR;
    }

    /** Relative to the top of the head. The handle points over the right shoulder. */
    private static Transformation shape(boolean sneaking, boolean armored) {
        float out = armored ? 0.24f : 0.18f;
        Quaternionf turn = new Quaternionf().rotateX(sneaking ? 0.5f : 0f).rotateZ((float) -Math.PI / 2);
        return new Transformation(new Vector3f(0f, sneaking ? -0.55f : -0.7f, -out - (sneaking ? 0.1f : 0f)),
                turn, new Vector3f(SCALE), new Quaternionf());
    }
}
