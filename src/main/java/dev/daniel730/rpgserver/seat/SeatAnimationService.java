package dev.daniel730.rpgserver.seat;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Brings players seated with GSit to life: they look around, dance, eat, drink and toast. Jump changes the
 * move, /sentar picks one. No mod or resource pack needed, and nothing of the player really changes.
 */
public final class SeatAnimationService implements Listener, CommandExecutor, TabCompleter {

    /** Tag GSit puts on the invisible armor stand under whoever sits on a block. */
    private static final String SEAT_TAG = "GSit_sit";
    /** How often everything is sent again, for whoever has just arrived. */
    private static final int REFRESH = 20;
    /** The head is left alone for this long after the player looks elsewhere. */
    private static final int LOOK_REST = 60;

    private static final long SIT_WAIT = 10L;

    private final RpgServerPlugin plugin;
    private final Map<UUID, Seated> seated = new HashMap<>();
    private final Set<UUID> jumping = new HashSet<>();
    private final Set<UUID> hinted = new HashSet<>();
    /** Moves asked for with /sentar while still standing. */
    private final Map<UUID, SeatMove> wanted = new HashMap<>();
    private SeatPackets packets;
    private BukkitTask task;

    private static final class Seated {
        private final Player player;
        private final Entity seat;
        private SeatMove move = SeatMove.IDLE;
        private ItemStack food;
        /** Arms on the screens right now; null to send them again. */
        private SeatMove.Arms arms;
        /** Own arms, on the player's own screen. */
        private boolean raised;
        /** Pretend items are on the screens. */
        private boolean props;
        private boolean lifted;
        private boolean turned;
        private float yaw;
        private float pitch;
        private int lookedAt;

        private Seated(Player player, Entity seat) {
            this.player = player;
            this.seat = seat;
        }
    }

    public SeatAnimationService(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    /** Also used by reload. */
    public void start() {
        stop();
        if (!plugin.getConfig().getBoolean("seat-animations.enabled", true)) {
            return;
        }
        try {
            packets = new SeatPackets();
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Animações sentado desligadas, esta versão do Paper mudou: " + e);
            return;
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, SeatMove.STEP, SeatMove.STEP);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        new ArrayList<>(seated.values()).forEach(this::leave);
        seated.clear();
    }

    private void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Entity seat = seatOf(player);
            Seated now = seated.get(player.getUniqueId());
            if (now != null && now.seat != seat) {
                seated.remove(player.getUniqueId());
                leave(now);
                now = null;
            }
            if (seat != null && now == null) {
                now = new Seated(player, seat);
                seated.put(player.getUniqueId(), now);
                SeatMove move = wanted.remove(player.getUniqueId());
                if (move != null) {
                    play(player, move);
                } else {
                    hint(player);
                }
            }
        }
        int tick = Bukkit.getCurrentTick();
        try {
            for (Seated s : seated.values()) {
                animate(s, tick - tick % SeatMove.STEP);
            }
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Animações sentado desligadas: " + e);
            stop();
        }
    }

    private static Entity seatOf(Player player) {
        Entity vehicle = player.getVehicle();
        return vehicle != null && vehicle.getScoreboardTags().contains(SEAT_TAG) ? vehicle : null;
    }

    private void animate(Seated s, int tick) throws ReflectiveOperationException {
        Player player = s.player;
        if (s.move != SeatMove.IDLE && player.isHandRaised()) {
            choose(s, SeatMove.IDLE); // eating or blocking for real
        }
        Collection<Player> viewers = player.getTrackedBy();
        SeatMove.Frame frame = s.move.frame(tick);
        boolean refresh = tick % REFRESH == 0;
        if (s.move != SeatMove.IDLE) {
            boolean again = refresh || s.arms == null;
            if (again || frame.raised() != s.raised) {
                showOwnArms(s, frame.raised());
            }
            if (again || frame.arms() != s.arms) {
                showArms(s, viewers, frame.arms());
            }
        }
        turnHead(s, viewers, frame, tick);
        if (frame.lift() > 0 || s.lifted) {
            packets.lift(viewers, s.seat, frame.lift());
            s.lifted = frame.lift() > 0;
        }
        if (frame.swing() == SeatMove.Swing.MAIN) {
            player.swingMainHand();
        } else if (frame.swing() == SeatMove.Swing.OFF) {
            player.swingOffHand();
        }
        cue(s, frame.cue());
    }

    private void showArms(Seated s, Collection<Player> viewers, SeatMove.Arms arms)
            throws ReflectiveOperationException {
        ItemStack item = SeatProps.shown(s.move, arms, s.food);
        // The other hand is only drawn as busy in the dance, which is empty-handed.
        ItemStack other = s.move == SeatMove.DANCE ? item : s.player.getInventory().getItemInOffHand();
        boolean using = arms != SeatMove.Arms.REST;
        if (!using) {
            packets.useHand(viewers, s.player, false, false);
        }
        for (Player viewer : viewers) {
            viewer.sendEquipmentChange(s.player, Map.of(EquipmentSlot.HAND, item, EquipmentSlot.OFF_HAND, other));
        }
        if (using) {
            packets.useHand(viewers, s.player, true, arms == SeatMove.Arms.OFF_UP);
        }
        s.arms = arms;
        s.props = true;
    }

    private void showOwnArms(Seated s, boolean raised) {
        s.raised = raised;
        // A creative client could turn the pretend item into a real one.
        if (s.player.getGameMode() != GameMode.CREATIVE) {
            s.player.sendEquipmentChange(s.player, EquipmentSlot.HAND, SeatProps.own(s.move, raised, s.food));
        }
    }

    private void turnHead(Seated s, Collection<Player> viewers, SeatMove.Frame frame, int tick)
            throws ReflectiveOperationException {
        Location at = s.player.getLocation();
        if (at.getYaw() != s.yaw || at.getPitch() != s.pitch) {
            s.yaw = at.getYaw();
            s.pitch = at.getPitch();
            s.lookedAt = tick;
        }
        boolean still = frame.yaw() == 0 && frame.pitch() == 0 && !s.move.hasProp();
        if (still || s.move == SeatMove.IDLE && tick - s.lookedAt < LOOK_REST) {
            if (s.turned) {
                packets.look(viewers, s.player, s.yaw, s.yaw, s.pitch);
                s.turned = false;
            }
            return;
        }
        float pitch = s.move.hasProp() ? frame.pitch() : Math.clamp(s.pitch + frame.pitch(), -90f, 90f);
        packets.look(viewers, s.player, s.yaw, s.yaw + frame.yaw(), pitch);
        s.turned = true;
    }

    private void cue(Seated s, SeatMove.Cue cue) {
        if (cue == SeatMove.Cue.NONE) {
            return;
        }
        Location eyes = s.player.getEyeLocation();
        eyes.setPitch(0);
        Location mouth = eyes.clone().add(eyes.getDirection().multiply(0.4)).subtract(0, 0.2, 0);
        switch (cue) {
            case NOTE -> s.player.getWorld().spawnParticle(Particle.NOTE, eyes.add(0, 0.7, 0), 1, 0.3, 0.1, 0.3, 1);
            case BITE -> {
                s.player.getWorld().spawnParticle(Particle.ITEM, mouth, 5, 0.06, 0.05, 0.06, 0.03, s.food);
                sound(s.player, Sound.ENTITY_GENERIC_EAT, 0.5f, 1f);
            }
            case GULP -> sound(s.player, Sound.ENTITY_GENERIC_DRINK, 0.5f, 1f);
            case CLINK -> {
                s.player.getWorld().spawnParticle(Particle.WAX_ON, eyes.add(0, 0.8, 0), 8, 0.25, 0.15, 0.25, 1);
                sound(s.player, Sound.BLOCK_GLASS_HIT, 0.8f, 1.6f);
                sound(s.player, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.4f);
            }
            default -> { }
        }
    }

    private static void sound(Player player, Sound sound, float volume, float pitch) {
        player.getWorld().playSound(player.getEyeLocation(), sound, SoundCategory.PLAYERS, volume, pitch);
    }

    private void choose(Seated s, SeatMove move) throws ReflectiveOperationException {
        s.move = move;
        s.food = SeatProps.food(s.player.getInventory().getItemInMainHand());
        s.arms = null;
        if (move == SeatMove.IDLE) {
            showRealHands(s);
        }
    }

    private void showRealHands(Seated s) throws ReflectiveOperationException {
        if (!s.props) {
            return;
        }
        s.props = false;
        PlayerInventory inventory = s.player.getInventory();
        Collection<Player> viewers = s.player.getTrackedBy();
        for (Player viewer : viewers) {
            viewer.sendEquipmentChange(s.player, Map.of(EquipmentSlot.HAND, inventory.getItemInMainHand(),
                    EquipmentSlot.OFF_HAND, inventory.getItemInOffHand()));
        }
        packets.useHand(viewers, s.player, s.player.isHandRaised(),
                s.player.isHandRaised() && s.player.getHandRaised() == EquipmentSlot.OFF_HAND);
        s.player.updateInventory();
    }

    /** Puts everything back as it really is. */
    private void leave(Seated s) {
        if (!s.player.isOnline()) {
            return;
        }
        try {
            showRealHands(s);
            Collection<Player> viewers = s.player.getTrackedBy();
            Location at = s.player.getLocation();
            packets.look(viewers, s.player, at.getYaw(), at.getYaw(), at.getPitch());
            if (s.lifted && s.seat.isValid()) {
                packets.lift(viewers, s.seat, 0);
            }
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Animação sentado não foi desfeita: " + e);
        }
    }

    private void hint(Player player) {
        if (hinted.add(player.getUniqueId())) {
            plugin.getHudMessageService().show(player,
                    Component.text("Pule para trocar de animação", NamedTextColor.YELLOW));
        }
    }

    private void play(Player player, SeatMove move) {
        Seated s = seated.get(player.getUniqueId());
        if (s == null) {
            return;
        }
        try {
            choose(s, move);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Animação sentado falhou: " + e);
            return;
        }
        plugin.getHudMessageService().show(player, Component.text(move.label(), NamedTextColor.YELLOW));
    }

    @EventHandler
    public void onInput(PlayerInputEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!event.getInput().isJump()) {
            jumping.remove(id);
        } else if (jumping.add(id)) {
            Seated s = seated.get(id);
            if (s != null) {
                play(event.getPlayer(), s.move.next());
            }
        }
    }

    /** The own client keeps the pretend item in the slot it was sent to. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent event) {
        Seated s = seated.get(event.getPlayer().getUniqueId());
        if (s != null && s.props) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                s.player.updateInventory();
                s.arms = null;
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        Seated s = seated.get(event.getPlayer().getUniqueId());
        if (s != null && s.move != SeatMove.IDLE) {
            play(event.getPlayer(), SeatMove.IDLE);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        seated.remove(id);
        jumping.remove(id);
        hinted.remove(id);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            return true;
        }
        if (task == null) {
            player.sendMessage("§7As animações sentado estão desligadas neste servidor.");
            return true;
        }
        SeatMove move = args.length == 0 ? SeatMove.IDLE : SeatMove.byId(args[0]).orElse(null);
        if (move == null) {
            player.sendMessage("§eUse §f/sentar parado§e, §fdancar§e, §fcomer§e, §fbeber §eou §fbrindar§e.");
            return true;
        }
        if (seatOf(player) == null) {
            if (Bukkit.getPluginManager().isPluginEnabled("GSit")) {
                // Sits a moment later, or says why it cannot.
                player.performCommand("gsit:sit");
                wanted.put(player.getUniqueId(), move);
                Bukkit.getScheduler().runTaskLater(plugin, () -> wanted.remove(player.getUniqueId()), SIT_WAIT);
            }
            return true;
        }
        play(player, move);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) {
            return List.of();
        }
        String typed = args[0].toLowerCase(Locale.ROOT);
        return Arrays.stream(SeatMove.values()).map(SeatMove::id).filter(id -> id.startsWith(typed)).toList();
    }
}
