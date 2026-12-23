package dev.daniel730.rpgserver.qa;

import com.google.gson.JsonObject;
import dev.daniel730.rpgserver.RpgServerPlugin;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Writes down what each player tries to do and what the server answers, so that someone can later compare
 * the two and find what the error log never shows. It only watches: it changes no event and sends nothing.
 * scripts/qa/qa_analyst.py reads the result.
 */
public final class QaRecorder implements Listener {

    private static final long FLUSH_TICKS = 20L * 20;
    private static final long MINUTE_TICKS = 20L * 60;
    private static final double SLOW_TPS = 17;
    private static final int FAR_TELEPORT = 16;

    private final RpgServerPlugin plugin;
    private final Map<UUID, Watch> watched = new HashMap<>();
    private QaJournal journal;
    private BukkitTask flush;
    private BukkitTask minute;

    /** One online player. The tallies belong to the server thread, the repeats are shared with the network. */
    private static final class Watch {
        final Map<String, Integer> tally = new TreeMap<>();
        final QaRepeats told = new QaRepeats(60_000, 5);
        /** The hearts are redrawn on the action bar all the time. */
        final QaRepeats bar = new QaRepeats(600_000, 1);
        final QaRepeats blocked = new QaRepeats(60_000, 3);
        Location last;
    }

    public QaRecorder(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (!plugin.getConfig().getBoolean("qa-journal.enabled", true)) {
            return;
        }
        journal = new QaJournal(plugin.getDataFolder().toPath().resolve("qa"),
                Math.max(1, plugin.getConfig().getInt("qa-journal.keep-days", 45)),
                Math.max(1, plugin.getConfig().getInt("qa-journal.max-mb-per-day", 20)) * 1024L * 1024L);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        JsonObject line = QaJournal.line(Instant.now(), null, "server-start");
        for (String name : new String[] {"RPGServer", "Civs"}) {
            var other = Bukkit.getPluginManager().getPlugin(name);
            if (other != null) {
                line.addProperty(name, other.getDescription().getVersion());
            }
        }
        journal.add(line);
        Bukkit.getOnlinePlayers().forEach(this::watch);
        flush = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> write(true), FLUSH_TICKS, FLUSH_TICKS);
        minute = Bukkit.getScheduler().runTaskTimer(plugin, this::everyMinute, MINUTE_TICKS, MINUTE_TICKS);
    }

    public void stop() {
        if (journal == null) {
            return;
        }
        flush.cancel();
        minute.cancel();
        for (Player player : Bukkit.getOnlinePlayers()) {
            summary(player);
            try {
                QaMessageTap.remove(player);
            } catch (ReflectiveOperationException e) {
                // It leaves with the connection.
            }
        }
        journal.add(QaJournal.line(Instant.now(), null, "server-stop"));
        write(false);
        journal = null;
    }

    private void write(boolean dropOld) {
        try {
            journal.flush();
            if (dropOld) {
                journal.dropOld(QaJournal.today());
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Diário de QA: não consegui gravar: " + e);
        }
    }

    // ---------- who is watched ----------

    private void watch(Player player) {
        Watch watch = new Watch();
        watch.last = player.getLocation();
        watched.put(player.getUniqueId(), watch);
        String name = player.getName();
        try {
            new QaMessageTap((via, text) -> told(watch, name, via, text)).install(player);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Diário de QA: não consigo ler as mensagens de " + name + ": " + e);
        }
    }

    /** Runs on the network thread. */
    private void told(Watch watch, String player, String via, String raw) {
        QaJournal to = journal;
        String text = QaText.shown(raw);
        if (to == null || text == null) {
            return;
        }
        int left = (via.equals("bar") ? watch.bar : watch.told)
                .admit(via + QaText.signature(text), System.currentTimeMillis());
        if (left < 0) {
            return;
        }
        JsonObject line = QaJournal.line(Instant.now(), player, "told");
        line.addProperty("via", via);
        line.addProperty("text", text);
        if (left > 0) {
            line.addProperty("more", left);
        }
        to.add(line);
    }

    /** A notice shown in a boss bar, which the message tap does not see. */
    public void notice(Player player, Component text) {
        Watch watch = watched.get(player.getUniqueId());
        if (watch != null) {
            told(watch, player.getName(), "notice", plain(text));
        }
    }

    private void everyMinute() {
        double tps = Bukkit.getTPS()[0];
        if (tps < SLOW_TPS && !watched.isEmpty()) {
            JsonObject line = QaJournal.line(Instant.now(), null, "lag");
            line.addProperty("tps", Math.round(tps * 10) / 10.0);
            line.addProperty("mspt", Math.round(Bukkit.getAverageTickTime()));
            journal.add(line);
        }
        Bukkit.getOnlinePlayers().forEach(this::summary);
    }

    /** What is too frequent to write one by one: blocks, crafting, fights, walking. */
    private void summary(Player player) {
        Watch watch = watched.get(player.getUniqueId());
        if (watch == null) {
            return;
        }
        Location now = player.getLocation();
        JsonObject line = line(player, "minute");
        line.addProperty("at", at(now));
        if (now.getWorld().equals(watch.last.getWorld())) {
            line.addProperty("moved", Math.round(now.distance(watch.last)));
        }
        line.addProperty("hp", Math.round(player.getHealth()));
        line.addProperty("food", player.getFoodLevel());
        line.addProperty("ping", player.getPing());
        line.addProperty("mode", player.getGameMode().name());
        if (player.getInventory().firstEmpty() < 0) {
            line.addProperty("full", true);
        }
        if (!watch.tally.isEmpty()) {
            JsonObject did = new JsonObject();
            watch.tally.forEach(did::addProperty);
            line.add("did", did);
        }
        watch.tally.clear();
        watch.last = now;
        journal.add(line);
    }

    // ---------- events ----------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        JsonObject line = line(player, "join");
        line.addProperty("at", at(player.getLocation()));
        if (!player.hasPlayedBefore()) {
            line.addProperty("first", true);
        }
        journal.add(line);
        watch(player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        summary(event.getPlayer());
        watched.remove(event.getPlayer().getUniqueId());
        JsonObject line = line(event.getPlayer(), "quit");
        line.addProperty("why", event.getReason().name());
        journal.add(line);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKick(PlayerKickEvent event) {
        JsonObject line = line(event.getPlayer(), "kick");
        line.addProperty("text", QaText.shown(plain(event.reason())));
        line.addProperty("why", event.getCause().name());
        journal.add(line);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        JsonObject line = line(event.getPlayer(), "cmd");
        line.addProperty("text", QaText.command(event.getMessage(), event.isCancelled()));
        if (event.isCancelled()) {
            line.addProperty("refused", true);
        } else if (Bukkit.getCommandMap().getCommand(QaText.label(event.getMessage())) == null) {
            line.addProperty("unknown", true);
        }
        journal.add(line);
    }

    /** Refused chat is left out: before the login it may be a password typed without the slash. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        String text = QaText.shown(plain(event.message()));
        if (text != null) {
            JsonObject line = line(event.getPlayer(), "chat");
            line.addProperty("text", text);
            journal.add(line);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (!menu(event.getInventory().getType(), event.getInventory().getHolder(false)) && !event.isCancelled()) {
            tally(player, "open:" + event.getInventory().getType().name().toLowerCase(Locale.ROOT));
            return;
        }
        JsonObject line = line(player, "menu");
        line.addProperty("title", plain(event.getView().title()));
        if (event.isCancelled()) {
            line.addProperty("refused", true);
        }
        journal.add(line);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() == null
                || !menu(event.getInventory().getType(), event.getInventory().getHolder(false))) {
            return;
        }
        ItemStack item = event.getCurrentItem();
        if (item == null || item.isEmpty()) {
            tally(player, "click-empty");
            return;
        }
        JsonObject line = line(player, "click");
        line.addProperty("title", plain(event.getView().title()));
        line.addProperty("item", name(item));
        line.addProperty("slot", event.getRawSlot());
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            line.addProperty("own", true);
        }
        journal.add(line);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player
                && menu(event.getInventory().getType(), event.getInventory().getHolder(false))) {
            JsonObject line = line(player, "menu-close");
            line.addProperty("why", event.getReason().name());
            journal.add(line);
        }
    }

    /** A screen drawn by a plugin, not a real chest, furnace or the player's own inventory. */
    private static boolean menu(InventoryType type, InventoryHolder holder) {
        return switch (type) {
            case CHEST, BARREL, HOPPER, DISPENSER, DROPPER -> holder == null
                    || holder.getClass().getName().startsWith("dev.daniel730.")
                    || holder.getClass().getName().startsWith("org.redcastlemedia.")
                    || holder instanceof Player;
            default -> false;
        };
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(BlockBreakEvent event) {
        did(event.getPlayer(), "break", event.getBlock(), event.isCancelled());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlace(BlockPlaceEvent event) {
        did(event.getPlayer(), "place", event.getBlockPlaced(), event.isCancelled() || !event.canBuild());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUse(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && block != null && event.getHand() == EquipmentSlot.HAND
                && block.getType().isInteractable()) {
            did(event.getPlayer(), "use", block, event.useInteractedBlock() == Event.Result.DENY);
        }
    }

    private void did(Player player, String what, Block block, boolean refused) {
        String thing = block.getType().getKey().getKey();
        if (!refused) {
            tally(player, what + ":" + thing);
            return;
        }
        Watch watch = watched.get(player.getUniqueId());
        if (watch == null || watch.blocked.admit(what + thing, System.currentTimeMillis()) < 0) {
            tally(player, "refused-" + what + ":" + thing);
            return;
        }
        JsonObject line = line(player, "refused");
        line.addProperty("what", what);
        line.addProperty("thing", thing);
        line.addProperty("at", at(block.getLocation()));
        ItemStack hand = player.getInventory().getItemInMainHand();
        line.addProperty("hand", hand.isEmpty() ? "nada" : name(hand));
        journal.add(line);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTalk(PlayerInteractEntityEvent event) {
        Entity entity = event.getRightClicked();
        Component name = entity.customName();
        if (event.getHand() != EquipmentSlot.HAND || entity instanceof Player || name == null) {
            return;
        }
        JsonObject line = line(event.getPlayer(), "talk");
        line.addProperty("to", plain(name));
        journal.add(line);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        boolean near = event.getFrom().getWorld().equals(event.getTo().getWorld())
                && event.getFrom().distanceSquared(event.getTo()) < FAR_TELEPORT * FAR_TELEPORT;
        Watch watch = watched.get(event.getPlayer().getUniqueId());
        if (near || watch == null) {
            return;
        }
        watch.last = event.getTo();
        JsonObject line = line(event.getPlayer(), "teleport");
        line.addProperty("why", event.getCause().name());
        line.addProperty("from", at(event.getFrom()));
        line.addProperty("at", at(event.getTo()));
        journal.add(line);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getPlayer();
        JsonObject line = line(player, "death");
        line.addProperty("at", at(player.getLocation()));
        EntityDamageEvent last = player.getLastDamageCause();
        if (last != null) {
            line.addProperty("why", last.getCause().name());
            if (last instanceof EntityDamageByEntityEvent hit) {
                line.addProperty("by", hit.getDamager().getType().getKey().getKey());
            }
        }
        journal.add(line);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            tally(player, "hurt:" + event.getCause().name().toLowerCase(Locale.ROOT));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            tally(killer, "kill:" + event.getEntityType().getKey().getKey());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            tally(player, "craft:" + event.getRecipe().getResult().getType().getKey().getKey());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEat(PlayerItemConsumeEvent event) {
        tally(event.getPlayer(), "eat:" + event.getItem().getType().getKey().getKey());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBed(PlayerBedEnterEvent event) {
        tally(event.getPlayer(), event.isCancelled() ? "refused-bed" : "bed");
    }

    // ---------- helpers ----------

    private void tally(Player player, String what) {
        Watch watch = watched.get(player.getUniqueId());
        if (watch != null) {
            watch.tally.merge(what, 1, Integer::sum);
        }
    }

    private static JsonObject line(Player player, String kind) {
        return QaJournal.line(Instant.now(), player.getName(), kind);
    }

    private static String at(Location at) {
        return at.getWorld().getName() + " " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
    }

    /** Menus often blank the name of their decoration. */
    private static String name(ItemStack item) {
        String shown = plain(item.effectiveName()).strip();
        return shown.isEmpty() ? item.getType().getKey().getKey() : shown;
    }

    private static String plain(Component text) {
        return PlainTextComponentSerializer.plainText().serialize(text);
    }
}
