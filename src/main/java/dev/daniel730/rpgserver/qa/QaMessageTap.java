package dev.daniel730.rpgserver.qa;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Reads the text the server sends to one player, whichever plugin sent it. Bukkit has no event for this and
 * the answer to a command is the only way to know whether the player got what they asked for. Packets always
 * go through untouched.
 */
final class QaMessageTap extends ChannelDuplexHandler {

    private static final String NAME = "rpg_qa";
    private static final String BEFORE = "packet_handler";
    private static final Map<Class<?>, Reader> READERS = new ConcurrentHashMap<>();
    private static final Reader IGNORED = new Reader(null, null, null);

    /** @param overlay says at runtime that a chat packet is really for the action bar */
    private record Reader(String via, Method text, Method overlay) { }

    private final BiConsumer<String, String> onText;

    QaMessageTap(BiConsumer<String, String> onText) {
        this.onText = onText;
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object packet, ChannelPromise promise) throws Exception {
        super.write(ctx, packet, promise);
        try {
            Reader reader = READERS.computeIfAbsent(packet.getClass(), QaMessageTap::reader);
            if (reader != IGNORED) {
                Object component = reader.text.invoke(packet);
                boolean bar = reader.overlay != null && (boolean) reader.overlay.invoke(packet);
                String text = (String) component.getClass().getMethod("getString").invoke(component);
                onText.accept(bar ? "bar" : reader.via, text);
            }
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            // Not worth disturbing the connection.
        }
    }

    private static Reader reader(Class<?> packet) {
        try {
            return switch (packet.getSimpleName()) {
                case "ClientboundSystemChatPacket" ->
                        new Reader("chat", packet.getMethod("content"), packet.getMethod("overlay"));
                case "ClientboundSetTitleTextPacket" -> new Reader("title", packet.getMethod("text"), null);
                case "ClientboundSetSubtitleTextPacket" -> new Reader("subtitle", packet.getMethod("text"), null);
                case "ClientboundSetActionBarTextPacket" -> new Reader("bar", packet.getMethod("text"), null);
                default -> IGNORED;
            };
        } catch (NoSuchMethodException otherVersion) {
            return IGNORED;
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

    static void remove(Player player) throws ReflectiveOperationException {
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
