package dev.daniel730.rpgserver.pack;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import org.junit.Test;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JoinPackServiceTest {

    private static final Duration LONG = Duration.ofSeconds(30);

    private final ResourcePackInfo hearts = pack();
    private final ResourcePackInfo music = pack();
    private final List<ResourcePackRequest> sent = new ArrayList<>();

    @Test(timeout = 5000)
    public void sendsEverythingTogetherAndReportsOnlyWhatLoaded() throws Exception {
        Set<UUID> ready = JoinPackService.offer(client(ResourcePackStatus.DECLINED),
                List.of(hearts, music), () -> true, LONG);

        assertEquals("one request means one reload", 1, sent.size());
        assertEquals(List.of(hearts, music), sent.getFirst().packs());
        assertFalse(sent.getFirst().required());
        assertEquals(Set.of(hearts.id()), ready);
    }

    @Test(timeout = 5000)
    public void aDownloadedPackIsNotLoadedYet() throws Exception {
        Set<UUID> ready = JoinPackService.offer(client(ResourcePackStatus.DOWNLOADED),
                List.of(hearts, music), () -> true, Duration.ofMillis(300));

        assertEquals(Set.of(hearts.id()), ready);
    }

    @Test(timeout = 5000)
    public void stopsWaitingWhenThePlayerLeaves() throws Exception {
        AtomicBoolean connected = new AtomicBoolean(true);
        Audience silent = new Audience() {
            @Override
            public void sendResourcePacks(ResourcePackRequest request) {
                connected.set(false);
            }
        };

        assertTrue(JoinPackService.offer(silent, List.of(hearts), connected::get, LONG).isEmpty());
    }

    /** Loads the hearts and answers {@code musicStatus} for the music. */
    private Audience client(ResourcePackStatus musicStatus) {
        return new Audience() {
            @Override
            public void sendResourcePacks(ResourcePackRequest request) {
                sent.add(request);
                for (ResourcePackStatus step : List.of(ResourcePackStatus.ACCEPTED, ResourcePackStatus.DOWNLOADED,
                        ResourcePackStatus.SUCCESSFULLY_LOADED)) {
                    request.callback().packEventReceived(hearts.id(), step, this);
                }
                request.callback().packEventReceived(music.id(), musicStatus, this);
            }
        };
    }

    private static ResourcePackInfo pack() {
        return ResourcePackInfo.resourcePackInfo(UUID.randomUUID(), URI.create("https://example.com/p.zip"),
                "2106ed67894d48ec60e509fa4a903b3bfb3c60fe");
    }
}
