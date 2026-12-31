package dev.daniel730.rpgserver.pack;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hud.HeartStackService;
import dev.daniel730.rpgserver.music.TavernMusicService;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Offers every resource pack in one go while the player is still connecting. Each pack loaded inside
 * the world makes the client rebuild all its textures with the shaders running, which closes the game
 * of some players.
 */
public final class JoinPackService implements Listener {

    private static final Component PROMPT = Component.text(
            "Corações coloridos e músicas da Taverna dos Amigos. É opcional.");
    /** Later than this the player enters anyway and the packs finish loading inside the world. */
    private static final Duration PATIENCE = Duration.ofSeconds(60);
    private static final long CHECK_MILLIS = 250L;

    private final RpgServerPlugin plugin;
    private final HeartStackService hearts;
    private final TavernMusicService music;
    private final Map<UUID, Set<UUID>> loaded = new ConcurrentHashMap<>();

    public JoinPackService(RpgServerPlugin plugin, HeartStackService hearts, TavernMusicService music) {
        this.plugin = plugin;
        this.hearts = hearts;
        this.music = music;
    }

    @EventHandler
    public void onConfigure(AsyncPlayerConnectionConfigureEvent event) {
        PlayerConfigurationConnection connection = event.getConnection();
        UUID player = connection.getProfile().getId();
        if (player == null) {
            return;
        }
        loaded.remove(player);
        List<ResourcePackInfo> packs = new ArrayList<>();
        hearts.joinPack().ifPresent(packs::add);
        music.joinPack(player).ifPresent(packs::add);
        if (packs.isEmpty()) {
            return;
        }
        try {
            Set<UUID> ready = offer(connection.getAudience(), packs, connection::isConnected, PATIENCE);
            if (connection.isConnected()) {
                loaded.put(player, ready);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Pacotes de recursos não enviados na entrada: " + e);
        }
    }

    /** Before the other join handlers, so the hearts are already drawn with the pack. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        UUID player = event.getPlayer().getUniqueId();
        Set<UUID> ready = loaded.remove(player);
        if (ready != null) {
            hearts.packsLoaded(player, ready);
            music.packsLoaded(player, ready);
        }
    }

    /** Sends the packs and waits until each one is loaded or refused; answers which ones loaded. */
    static Set<UUID> offer(Audience audience, List<ResourcePackInfo> packs, BooleanSupplier connected,
                           Duration patience) throws InterruptedException {
        Set<UUID> ready = ConcurrentHashMap.newKeySet();
        Set<UUID> waiting = ConcurrentHashMap.newKeySet();
        packs.forEach(pack -> waiting.add(pack.id()));
        CountDownLatch done = new CountDownLatch(packs.size());
        audience.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(packs)
                .prompt(PROMPT)
                .required(false)
                .callback((id, status, who) -> {
                    if (status.intermediate()) {
                        return;
                    }
                    if (status == ResourcePackStatus.SUCCESSFULLY_LOADED) {
                        ready.add(id);
                    }
                    if (waiting.remove(id)) {
                        done.countDown();
                    }
                })
                .build());
        long end = System.nanoTime() + patience.toNanos();
        while (connected.getAsBoolean() && System.nanoTime() < end
                && !done.await(CHECK_MILLIS, TimeUnit.MILLISECONDS)) {
            // keep waiting
        }
        return Set.copyOf(ready);
    }
}
