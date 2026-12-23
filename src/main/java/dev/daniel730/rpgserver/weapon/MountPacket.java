package dev.daniel730.rpgserver.weapon;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.stream.IntStream;

/**
 * Tells a client that something rides a player, when on the server nothing does. A real passenger would
 * follow just as well, but the server refuses to take a player with passengers to another world. Bukkit has
 * no API for this, so the packet is built by reflection.
 */
final class MountPacket {

    private final Constructor<?> packet;
    private final Constructor<?> buffer;
    private final Method newBytes;
    private final Method writeInt;
    private final Method writeInts;
    private final Method send;

    MountPacket() throws ReflectiveOperationException {
        Class<?> buf = Class.forName("net.minecraft.network.FriendlyByteBuf");
        packet = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPassengersPacket")
                .getDeclaredConstructor(buf);
        packet.setAccessible(true);
        buffer = buf.getConstructor(Class.forName("io.netty.buffer.ByteBuf"));
        newBytes = Class.forName("io.netty.buffer.Unpooled").getMethod("buffer");
        writeInt = buf.getMethod("writeVarInt", int.class);
        writeInts = buf.getMethod("writeVarIntArray", int[].class);
        send = Class.forName("net.minecraft.server.network.ServerCommonPacketListenerImpl")
                .getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"));
    }

    /** The real passengers go along, because the client replaces the whole list. */
    void send(Player viewer, Player vehicle, Entity rider) throws ReflectiveOperationException {
        Object data = buffer.newInstance(newBytes.invoke(null));
        writeInt.invoke(data, vehicle.getEntityId());
        writeInts.invoke(data, (Object) IntStream.concat(
                vehicle.getPassengers().stream().mapToInt(Entity::getEntityId),
                IntStream.of(rider.getEntityId())).toArray());
        Object handle = viewer.getClass().getMethod("getHandle").invoke(viewer);
        send.invoke(handle.getClass().getField("connection").get(handle), packet.newInstance(data));
    }
}
