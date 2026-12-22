package dev.daniel730.rpgserver.light;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LightModeTest {

    /** Same names as the server's packet classes, which the plugin cannot compile against. */
    public record ClientboundLevelParticlesPacket(Object particle) { }

    public record DustParticleOptions() { }

    public record SimpleParticleType() { }

    @Test
    public void dropsParticlesButKeepsOutlinesAndOtherPackets() {
        EmbeddedChannel channel = new EmbeddedChannel(new LightParticleFilter());
        var outline = new ClientboundLevelParticlesPacket(new DustParticleOptions());

        assertTrue(channel.writeOneOutbound(new ClientboundLevelParticlesPacket(new SimpleParticleType())).isSuccess());
        channel.writeOutbound(outline, "chat");

        assertEquals(outline, channel.readOutbound());
        assertEquals("chat", channel.readOutbound());
        assertNull(channel.readOutbound());
    }

    @Test
    public void entitiesAtTheEdgeDoNotFlicker() {
        assertFalse(LightModeService.shouldHide(false, 30 * 30, 32));
        assertTrue(LightModeService.shouldHide(true, 30 * 30, 32));
        assertTrue(LightModeService.shouldHide(false, 33 * 33, 32));
        assertFalse(LightModeService.shouldHide(true, 27 * 27, 32));
    }
}
