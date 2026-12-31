package dev.daniel730.rpgserver.hud;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Keeps every player at one row of 10 hearts and shows the rest as colored layers with a counter.
 * AuraSkills and Civs each set their own health scale, so this service owns it and puts it back.
 * Players without the resource pack get the counter as text above the hotbar.
 */
public final class HeartStackService implements Listener {

    private static final UUID PACK_ID = UUID.fromString("5b0f8c0e-6a51-4c43-9a55-1d2f7f3f7a10");
    private static final String PACK_RESOURCE = "resource-packs/coracoes.zip";
    private static final Key FONT = Key.key("rpg", "coracoes");
    private static final long CHECK_TICKS = 4L;
    /** The row lives in the action bar, so messages from other plugins hide it until the next refresh. */
    private static final int REFRESH_TICKS = 12;
    private static final int NOTICE_TICKS = 40;

    private final RpgServerPlugin plugin;
    private final Set<UUID> packLoaded = new HashSet<>();
    private final Map<UUID, Shown> shown = new HashMap<>();
    private final Map<UUID, Notice> notices = new HashMap<>();
    /** Also read while players connect, off the main thread. */
    private volatile BukkitTask task;
    private volatile byte[] packHash;

    private record Shown(String text, int layers, boolean pack, int tick) { }

    private record Notice(String text, NamedTextColor color, int until) { }

    public HeartStackService(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("hud.heart-stacks");
        return s != null ? s : new org.bukkit.configuration.MemoryConfiguration();
    }

    public void start() {
        stop();
        if (!cfg().getBoolean("enabled", true)) {
            return;
        }
        packHash = hashPack();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, CHECK_TICKS, CHECK_TICKS);
        for (Player player : Bukkit.getOnlinePlayers()) {
            sendPack(player);
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        shown.clear();
        notices.clear();
    }

    private String packUrl() {
        return cfg().getString("pack-url", "").trim();
    }

    private byte[] hashPack() {
        try (InputStream in = plugin.getResource(PACK_RESOURCE)) {
            return in == null ? null : MessageDigest.getInstance("SHA-1").digest(in.readAllBytes());
        } catch (IOException | NoSuchAlgorithmException e) {
            plugin.getLogger().warning("Pacote dos corações ilegível: " + e.getMessage());
            return null;
        }
    }

    private void sendPack(Player player) {
        if (task == null || packHash == null || packUrl().isEmpty() || packLoaded.contains(player.getUniqueId())) {
            return;
        }
        player.addResourcePack(PACK_ID, packUrl(), packHash,
                "Mostra os corações extra em cores. É opcional e muito pequeno.", false);
    }

    /** The pack to offer while a player connects, if there is one. */
    public Optional<ResourcePackInfo> joinPack() {
        return task == null || packHash == null || packUrl().isEmpty() ? Optional.empty()
                : Optional.of(ResourcePackInfo.resourcePackInfo(PACK_ID, URI.create(packUrl()),
                        HexFormat.of().formatHex(packHash)));
    }

    public void packsLoaded(UUID player, Set<UUID> packs) {
        if (packs.contains(PACK_ID)) {
            packLoaded.add(player);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        packLoaded.remove(event.getPlayer().getUniqueId());
        shown.remove(event.getPlayer().getUniqueId());
        notices.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onPackStatus(PlayerResourcePackStatusEvent event) {
        if (!PACK_ID.equals(event.getID())) {
            return;
        }
        switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED -> packLoaded.add(event.getPlayer().getUniqueId());
            case ACCEPTED, DOWNLOADED -> { }
            default -> packLoaded.remove(event.getPlayer().getUniqueId());
        }
    }

    /** Shows numbers such as a boss's {@code 640/800} in place of the mana for a moment. */
    public void notice(Player player, String numbers) {
        notices.put(player.getUniqueId(),
                new Notice(numbers, NamedTextColor.DARK_RED, Bukkit.getCurrentTick() + NOTICE_TICKS));
    }

    /** Shows points just earned, such as {@code +36 XP Espadas}, unless a boss's health is there. */
    public void points(Player player, String text) {
        Notice last = activeNotice(player);
        if (last == null || last.color != NamedTextColor.DARK_RED) {
            notices.put(player.getUniqueId(),
                    new Notice(text, NamedTextColor.GREEN, Bukkit.getCurrentTick() + NOTICE_TICKS));
        }
    }

    private Notice activeNotice(Player player) {
        Notice notice = notices.get(player.getUniqueId());
        return notice != null && notice.until > Bukkit.getCurrentTick() ? notice : null;
    }

    private void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!player.isHealthScaled() || player.getHealthScale() != HeartStacks.LAYER_HEALTH) {
                player.setHealthScale(HeartStacks.LAYER_HEALTH); // also turns scaling on
            }
            if (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE) {
                show(player);
            }
        }
    }

    private void show(Player player) {
        double health = player.getHealth();
        double max = player.getAttribute(Attribute.MAX_HEALTH).getValue();
        String hp = HeartStacks.numbers(health, max);
        Notice notice = activeNotice(player);
        String mana = notice != null ? notice.text : mana(player);
        int layers = HeartStacks.layers(health);
        boolean pack = packLoaded.contains(player.getUniqueId());
        Shown last = shown.get(player.getUniqueId());
        int now = Bukkit.getCurrentTick();
        String text = hp + mana;
        if (last != null && last.pack == pack && last.layers == layers && last.text.equals(text)
                && now - last.tick < REFRESH_TICKS) {
            return;
        }
        shown.put(player.getUniqueId(), new Shown(text, layers, pack, now));
        TextColor color = TextColor.fromHexString(HeartStacks.hex(layers));
        Component line = Component.text(hp, color);
        if (!pack && max > HeartStacks.LAYER_HEALTH) {
            line = line.append(Component.text(" ❤×" + layers, color));
        }
        if (!mana.isEmpty()) {
            line = line.append(Component.text("     " + mana,
                    notice != null ? notice.color : NamedTextColor.AQUA));
        }
        if (pack && max > HeartStacks.LAYER_HEALTH) {
            int width = HeartStacks.textWidth(mana.isEmpty() ? hp : hp + "     " + mana);
            line = Component.empty().append(line).append(Component.text(HeartStacks.overlay(health, width))
                    .font(FONT).color(NamedTextColor.WHITE).shadowColor(ShadowColor.none()));
        }
        player.sendActionBar(line);
    }

    /** AuraSkills mana, which its own action bar used to show. */
    private String mana(Player player) {
        Plugin papi = Bukkit.getPluginManager().getPlugin("PlaceholderAPI");
        if (papi == null || !plugin.getAuraSkillsHook().isEnabled()) {
            return "";
        }
        String raw = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player,
                "%auraskills_mana_int%/%auraskills_mana_max_int%");
        return raw.matches("\\d+/\\d+") ? raw : "";
    }
}
