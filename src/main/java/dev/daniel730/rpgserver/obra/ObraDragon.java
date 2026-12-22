package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;

import java.io.IOException;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** The End stays shut until the towns gather the seven dragon balls and somebody calls Shenlong. */
final class ObraDragon implements Listener {

    static final int BALLS = 7;
    private static final String STATUE = "shenlong";
    /** Stages of the statue that are the dragon itself: tail, body and head. */
    private static final int FIRST_STAGE = 1;
    private static final int LAST_STAGE = 3;
    private static final int AWAY = 42;
    private static final int UP = 14;
    private static final int RISE = 40;
    private static final int HALF = 15;
    private static final int SEEN_FROM = 160;
    private static final long NIGHT = 18000L;
    private static final List<BlockFace> SKIN = List.of(BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.EAST,
            BlockFace.SOUTH, BlockFace.WEST);
    private static final long WARN_EVERY = 3000L;

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final Map<UUID, Long> warned = new HashMap<>();

    ObraDragon(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
    }

    boolean locked() {
        return service.enabled() && service.config().getBoolean("end.locked", false) && !service.endOpen();
    }

    /** A town just got a dragon ball. */
    void gathered() {
        if (!locked()) {
            return;
        }
        int balls = service.spheres();
        String news = balls < BALLS
                ? "§6✦ Esferas do dragão reunidas: §e" + balls + "/" + BALLS + "§6. §fCom as sete, o Shenlong abre o End."
                : "§6✦ As sete esferas do dragão estão reunidas! §fFale com um Mestre de Obras e chame o Shenlong.";
        Bukkit.getConsoleSender().sendMessage(Component.text(news));
        for (Player player : Bukkit.getOnlinePlayers()) {
            Location master = nearestMaster(player);
            player.sendMessage(master == null ? Component.text(news)
                    : WaypointTrackerService.withButton(news, "Mestre de Obras", master, Color.ORANGE));
        }
    }

    /** The masters are who calls Shenlong and shows the balls. All of them live in the same world. */
    private Location nearestMaster(Player player) {
        Location from = player.getLocation();
        return service.people().all().stream()
                .filter(p -> p.role().equals(ObraService.MASTER) && p.at() != null)
                .map(ObraPeople.Person::at)
                .min(Comparator.comparingDouble(at -> Math.hypot(at.getX() - from.getX(), at.getZ() - from.getZ())))
                .orElse(null);
    }

    // ---- the closed door ----------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        if (enters(event.getFrom(), event.getTo(), event.getCause()) && !event.getPlayer().hasPermission("rpg.admin")) {
            event.setCancelled(true);
            turnBack(event.getPlayer());
        }
    }

    /** Pearls and other ways in. Homes and commands still work, for who already had something there. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() != TeleportCause.COMMAND && event.getCause() != TeleportCause.PLUGIN
                && enters(event.getFrom(), event.getTo(), event.getCause())
                && !event.getPlayer().hasPermission("rpg.admin")) {
            event.setCancelled(true);
            turnBack(event.getPlayer());
        }
    }

    /** Boats, horses and things thrown in; whoever rides stays too. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPortal(EntityPortalEvent event) {
        if (enters(event.getFrom(), event.getTo(), TeleportCause.END_PORTAL)) {
            event.setCancelled(true);
            if (event.getEntity() instanceof EnderPearl pearl) {
                giveBack(pearl);
            }
            for (Entity rider : event.getEntity().getPassengers()) {
                if (rider instanceof Player player) {
                    turnBack(player);
                }
            }
        }
    }

    /** A pearl that went on falling would take its owner to the lava under the portal. */
    private void giveBack(EnderPearl pearl) {
        pearl.remove();
        if (pearl.getShooter() instanceof Player player) {
            if (player.getGameMode() != GameMode.CREATIVE) {
                player.getInventory().addItem(pearl.getItem().asOne());
            }
            warn(player);
        }
    }

    private boolean enters(Location from, Location to, TeleportCause cause) {
        if (!locked() || from.getWorld().getEnvironment() == World.Environment.THE_END) {
            return false;
        }
        return to == null || to.getWorld() == null ? cause == TeleportCause.END_PORTAL
                : to.getWorld().getEnvironment() == World.Environment.THE_END;
    }

    /** Puts the player on the frame of the portal, because there is lava under it. */
    private void turnBack(Player player) {
        Location at = beside(player.getLocation());
        Bukkit.getScheduler().runTask(plugin, () -> {
            player.leaveVehicle();
            player.setFallDistance(0);
            player.teleport(at);
        });
        warn(player);
    }

    private void warn(Player player) {
        long now = System.currentTimeMillis();
        if (now - warned.getOrDefault(player.getUniqueId(), 0L) > WARN_EVERY) {
            warned.put(player.getUniqueId(), now);
            player.sendMessage("§5O End está fechado. §fAs vilas já juntaram §6" + service.spheres() + "/" + BALLS
                    + "§f esferas do dragão. Com as sete, o Shenlong abre o portal para todos.");
            player.playSound(player.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.8f, 0.6f);
        }
    }

    private static Location beside(Location portal) {
        Block best = null;
        for (int x = -4; x <= 4; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -4; z <= 4; z++) {
                    Block b = portal.getBlock().getRelative(x, y, z);
                    if (b.getType() == Material.END_PORTAL_FRAME && b.getRelative(BlockFace.UP).isPassable()
                            && (best == null || b.getLocation().distanceSquared(portal)
                                    < best.getLocation().distanceSquared(portal))) {
                        best = b;
                    }
                }
            }
        }
        if (best == null) {
            return portal.getWorld().getSpawnLocation();
        }
        Location at = best.getLocation().add(0.5, 1, 0.5);
        at.setYaw(portal.getYaw());
        at.setPitch(portal.getPitch());
        return at;
    }

    // ---- the wish -----------------------------------------------------------

    /** Shenlong rises in front of this player and opens the End for everybody, for good. */
    void summon(Player player) {
        if (!locked()) {
            return;
        }
        service.openEnd(true); // the show may be interrupted, the wish may not
        Bukkit.broadcast(Component.text("§6✦ §e" + player.getName() + "§f juntou as sete esferas do dragão. O céu"
                + " escureceu..."));
        World world = player.getWorld();
        Spot spot = before(player);
        Location middle = new Location(world, spot.x(), spot.y(), spot.z());
        List<Player> watching = world.getPlayers().stream()
                .filter(p -> p.getLocation().distance(middle) < SEEN_FROM).toList();
        Map<Position, BlockData> dragon = dragon(world, spot);
        watching.forEach(p -> p.setPlayerTime(NIGHT, false));
        for (int tick = 0; tick < 420; tick += 12) {
            later(tick, () -> world.strikeLightningEffect(around(middle)));
        }
        later(50, () -> {
            watching.stream().filter(p -> p.isOnline() && p.getWorld().equals(world))
                    .forEach(p -> p.sendMultiBlockChange(dragon));
            tell("§a§lShenlong", "§fJuntaram as sete esferas. Façam o seu desejo!", Sound.ENTITY_ENDER_DRAGON_GROWL);
        });
        later(170, () -> tell("§e" + player.getName(), "§fQueremos que o End se abra para todos!",
                Sound.BLOCK_BEACON_POWER_SELECT));
        later(290, () -> {
            tell("§a§lShenlong", "§fO desejo foi realizado. Adeus!", Sound.BLOCK_END_PORTAL_SPAWN);
            Bukkit.broadcast(Component.text("§5✦ O Shenlong abriu o End. §fOs portais funcionam para todos!"));
        });
        later(420, () -> watching.stream().filter(Player::isOnline).forEach(p -> {
            p.resetPlayerTime();
            if (p.getWorld().equals(world)) {
                ObraPlacement.restore(p, dragon.keySet());
            }
        }));
    }

    private void later(long ticks, Runnable what) {
        Bukkit.getScheduler().runTaskLater(plugin, what, ticks);
    }

    private static void tell(String title, String subtitle, Sound sound) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.text(title), Component.text(subtitle),
                    Title.Times.times(Duration.ofMillis(400), Duration.ofMillis(4200), Duration.ofMillis(600))));
            p.playSound(p.getLocation(), sound, 1f, 1f);
        }
    }

    private static Location around(Location middle) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return middle.clone().add(random.nextInt(-30, 31), 0, random.nextInt(-30, 31));
    }

    /** Where the dragon floats: ahead of the player, over whatever stands there and looking back at them. */
    private static Spot before(Player player) {
        Location at = player.getLocation();
        BlockFace ahead = player.getFacing();
        int turns = switch (ahead) {
            case SOUTH -> 0;
            case WEST -> 1;
            case NORTH -> 2;
            default -> 3;
        };
        int x = at.getBlockX() + ahead.getModX() * AWAY;
        int z = at.getBlockZ() + ahead.getModZ() * AWAY;
        return new Spot(x, Math.min(clear(at.getWorld(), x, at.getBlockY() + UP, z), at.getWorld().getMaxHeight() - 50),
                z, turns);
    }

    /** The height from this one up that leaves roofs and hills under the dragon, as far as it can still be seen. */
    private static int clear(World world, int x, int low, int z) {
        int y = low;
        for (int i = x - HALF; i <= x + HALF; i++) {
            for (int k = z - HALF; k <= z + HALF; k++) {
                for (int top = low + RISE; top >= y && world.isChunkLoaded(i >> 4, k >> 4); top--) {
                    if (!world.getBlockAt(i, top, k).isEmpty()) {
                        y = top + 1;
                    }
                }
            }
        }
        return y;
    }

    /** The dragon of the statue, only where there is nothing in the way. */
    private Map<Position, BlockData> dragon(World world, Spot spot) {
        try {
            ObraShape statue = ObraShape.of(service.builder().model(STATUE));
            Map<Position, BlockData> out = ObraPlacement.ghost(ObraGrid.model(statue.placed(spot, s -> s)
                    .subList(FIRST_STAGE, LAST_STAGE + 1)));
            out.entrySet().removeIf(e -> e.getValue().getMaterial().isAir() || !free(world, e.getKey()));
            glow(world, out);
            return out;
        } catch (IOException e) {
            plugin.getLogger().warning("Shenlong: " + e.getMessage());
            return Map.of();
        }
    }

    private static boolean free(World world, Position at) {
        return world.isChunkLoaded(at.blockX() >> 4, at.blockZ() >> 4)
                && world.getBlockAt(at.blockX(), at.blockY(), at.blockZ()).isEmpty();
    }

    /** Invisible lights all over its skin, so that it shines in the dark sky. */
    private static void glow(World world, Map<Position, BlockData> dragon) {
        BlockData light = Material.LIGHT.createBlockData();
        for (Position part : List.copyOf(dragon.keySet())) {
            for (BlockFace face : SKIN) {
                Position at = Position.block(part.blockX() + face.getModX(), part.blockY() + face.getModY(),
                        part.blockZ() + face.getModZ());
                if (at.blockX() % 3 == 0 && at.blockY() % 3 == 0 && at.blockZ() % 3 == 0
                        && !dragon.containsKey(at) && free(world, at)) {
                    dragon.put(at, light);
                }
            }
        }
    }
}
