package dev.daniel730.rpgserver.light;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler.Sharable;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;

/**
 * Drops particle packets on their way to one player, whoever spawned them (this plugin, Civs, vanilla).
 * Bukkit sends world particles to everyone nearby, so there is no API to leave a single player out.
 * Coloured dust still goes through: it draws the outline of works and Civs buildings being placed.
 */
@Sharable
final class LightParticleFilter extends ChannelDuplexHandler {

    static final String NAME = "rpg_leve";
    private static final String BEFORE = "packet_handler";
    private static final String PARTICLES = "ClientboundLevelParticlesPacket";
    private static final String DUST = "DustParticleOptions";

    private volatile Method particle;

    @Override
    public void write(ChannelHandlerContext ctx, Object packet, ChannelPromise promise) throws Exception {
        if (drops(packet)) {
            promise.trySuccess();
            return;
        }
        super.write(ctx, packet, promise);
    }

    private boolean drops(Object packet) {
        if (!packet.getClass().getSimpleName().equals(PARTICLES)) {
            return false;
        }
        try {
            Method read = particle;
            if (read == null) {
                read = packet.getClass().getMethod("particle");
                particle = read;
            }
            return !read.invoke(packet).getClass().getSimpleName().equals(DUST);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    void install(Player player) throws ReflectiveOperationException {
        Channel channel = channel(player);
        channel.eventLoop().execute(() -> {
            ChannelPipeline pipeline = channel.pipeline();
            if (pipeline.get(NAME) == null && pipeline.get(BEFORE) != null) {
                pipeline.addBefore(BEFORE, NAME, this);
            }
        });
    }

    void remove(Player player) throws ReflectiveOperationException {
        Channel channel = channel(player);
        channel.eventLoop().execute(() -> {
            if (channel.pipeline().get(NAME) != null) {
                channel.pipeline().remove(NAME);
            }
        });
    }

    private static Channel channel(Player player) throws ReflectiveOperationException {
        Object handle = player.getClass().getMethod("getHandle").invoke(player);
        Object listener = handle.getClass().getField("connection").get(handle);
        Object connection = listener.getClass().getField("connection").get(listener);
        return (Channel) connection.getClass().getField("channel").get(connection);
    }
}
