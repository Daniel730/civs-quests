package dev.daniel730.rpgserver.seat;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Moves a player only on the screen of others: head, arm in use and height of the seat. Bukkit has no API
 * to show this without really turning the player's camera, so the packets are built by reflection.
 */
final class SeatPackets {

    private static final String GAME = "net.minecraft.network.protocol.game.";

    private final Method send;
    private final Constructor<?> head;
    private final Constructor<?> rotation;
    private final Constructor<?> data;
    private final Method dataValue;
    private final Object handFlags;
    private final Constructor<?> position;
    private final Method path;
    private final Constructor<?> vector;

    SeatPackets() throws ReflectiveOperationException {
        Class<?> entity = Class.forName("net.minecraft.world.entity.Entity");
        Class<?> vec = Class.forName("net.minecraft.world.phys.Vec3");
        Class<?> positionPath = Class.forName("net.minecraft.world.entity.PositionPath");
        send = Class.forName("net.minecraft.server.network.ServerCommonPacketListenerImpl")
                .getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"));
        head = Class.forName(GAME + "ClientboundRotateHeadPacket").getConstructor(entity, byte.class);
        rotation = Class.forName(GAME + "ClientboundMoveEntityPacket$Rot")
                .getConstructor(int.class, byte.class, byte.class, boolean.class);
        data = Class.forName(GAME + "ClientboundSetEntityDataPacket").getConstructor(int.class, List.class);
        dataValue = Class.forName("net.minecraft.network.syncher.SynchedEntityData$DataValue")
                .getMethod("create", Class.forName("net.minecraft.network.syncher.EntityDataAccessor"), Object.class);
        Field flags = Class.forName("net.minecraft.world.entity.LivingEntity")
                .getDeclaredField("DATA_LIVING_ENTITY_FLAGS");
        flags.setAccessible(true);
        handFlags = flags.get(null);
        position = Class.forName(GAME + "ClientboundEntityPositionSyncPacket")
                .getConstructor(int.class, positionPath, float.class, float.class, boolean.class);
        path = positionPath.getMethod("of", vec);
        vector = vec.getConstructor(double.class, double.class, double.class);
    }

    void look(Iterable<Player> viewers, Player player, float bodyYaw, float headYaw, float pitch)
            throws ReflectiveOperationException {
        Object turn = rotation.newInstance(player.getEntityId(), angle(bodyYaw), angle(pitch), false);
        Object face = head.newInstance(handle(player), angle(headYaw));
        for (Player viewer : viewers) {
            send(viewer, turn);
            send(viewer, face);
        }
    }

    /** Shows the hand using its item (which lifts the arm as the item says) or resting. */
    void useHand(Iterable<Player> viewers, Player player, boolean using, boolean offHand)
            throws ReflectiveOperationException {
        byte flags = (byte) ((using ? 1 : 0) | (offHand ? 2 : 0));
        Object packet = data.newInstance(player.getEntityId(), List.of(dataValue.invoke(null, handFlags, flags)));
        for (Player viewer : viewers) {
            send(viewer, packet);
        }
    }

    void lift(Iterable<Player> viewers, Entity seat, double height) throws ReflectiveOperationException {
        Location at = seat.getLocation();
        Object to = path.invoke(null, vector.newInstance(at.getX(), at.getY() + height, at.getZ()));
        Object packet = position.newInstance(seat.getEntityId(), to, at.getYaw(), at.getPitch(), false);
        for (Player viewer : viewers) {
            send(viewer, packet);
        }
    }

    static byte angle(float degrees) {
        return (byte) Math.floor(degrees * 256f / 360f);
    }

    private void send(Player viewer, Object packet) throws ReflectiveOperationException {
        Object handle = handle(viewer);
        Object connection = handle.getClass().getField("connection").get(handle);
        if (connection != null) {
            send.invoke(connection, packet);
        }
    }

    private static Object handle(Player player) throws ReflectiveOperationException {
        return player.getClass().getMethod("getHandle").invoke(player);
    }
}
