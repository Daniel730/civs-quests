package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.text.Component;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import dev.daniel730.rpgserver.hook.CivsHook;
import org.bukkit.scheduler.BukkitTask;

/** Arches that take whoever steps into them somewhere else, such as the ones in the lobby tavern. */
public final class PortalService implements Listener {

    /** Blocks of an arch, both corners included. */
    record Area(String world, int x1, int y1, int z1, int x2, int y2, int z2) {

        /** Reads "world,x1,y1,z1,x2,y2,z2" with the corners in any order; null when it is malformed. */
        static Area parse(String raw) {
            String[] p = raw == null ? new String[0] : raw.split(",");
            if (p.length != 7 || p[0].isBlank()) {
                return null;
            }
            int[] n = new int[6];
            try {
                for (int i = 0; i < n.length; i++) {
                    n[i] = Integer.parseInt(p[i + 1].trim());
                }
            } catch (NumberFormatException e) {
                return null;
            }
            return new Area(p[0].trim(), Math.min(n[0], n[3]), Math.min(n[1], n[4]), Math.min(n[2], n[5]),
                    Math.max(n[0], n[3]), Math.max(n[1], n[4]), Math.max(n[2], n[5]));
        }

        boolean contains(String inWorld, int x, int y, int z) {
            return world.equals(inWorld) && x >= x1 && x <= x2 && y >= y1 && y <= y2 && z >= z1 && z <= z2;
        }
    }

    public record Destination(String id, String name, String targetSpec) {
    }

    private record Arch(String id, String name, Area from, String to, boolean auto) {
    }

    /** How far from the place itself, and how much higher or lower, one may arrive when it is closed. */
    private static final int LANDING = 8;
    private static final int CLIMB = 14;
    private static final long SYNC_INITIAL_DELAY_TICKS = 40L;
    private static final long SYNC_INTERVAL_TICKS = 1200L;

    private final RpgServerPlugin plugin;
    private final LobbyPortalGallery gallery;
    private final Set<UUID> travelling = new HashSet<>();
    private List<Arch> manualArches = List.of();
    private List<Arch> arches = List.of();
    private BukkitTask syncTask;

    public PortalService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.gallery = new LobbyPortalGallery(plugin);
    }

    public void reload() {
        List<Arch> loaded = new ArrayList<>();
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("portals");
        ConfigurationSection list = c != null && c.getBoolean("enabled", false)
                ? c.getConfigurationSection("arches") : null;
        if (list != null) {
            for (String id : list.getKeys(false)) {
                Area from = Area.parse(list.getString(id + ".from"));
                String to = list.getString(id + ".to", "");
                if (from == null || NewcomerService.parsePoint(to) == null) {
                    plugin.getLogger().warning("portals.arches." + id + " inválido: confira \"from\" e \"to\".");
                } else {
                    loaded.add(new Arch(id, list.getString(id + ".name", id), from, to, false));
                }
            }
        }
        manualArches = List.copyOf(loaded);
        gallery.load();
        rebuildArches();
    }

    /** Starts periodic town-to-lobby portal synchronization (called after plugin enable and reload). */
    public void start() {
        stop();
        syncTask = plugin.getServer().getScheduler().runTaskTimer(
                plugin, this::syncTowns, SYNC_INITIAL_DELAY_TICKS, SYNC_INTERVAL_TICKS);
    }

    public void stop() {
        if (syncTask != null) {
            syncTask.cancel();
            syncTask = null;
        }
    }

    public void syncTowns() {
        Set<String> manualNames = new HashSet<>();
        for (Arch arch : manualArches) {
            manualNames.add(arch.name().toLowerCase(Locale.ROOT));
            manualNames.add(arch.id().toLowerCase(Locale.ROOT));
        }
        gallery.sync(manualNames, this::rebuildArches);
    }

    private void rebuildArches() {
        List<Arch> combined = new ArrayList<>(manualArches);
        for (LobbyPortalGallery.Entry entry : gallery.entries()) {
            Area from = Area.parse(entry.from());
            if (from != null && NewcomerService.parsePoint(entry.to()) != null) {
                combined.add(new Arch("auto_" + entry.slot(), entry.town(), from, entry.to(), true));
            }
        }
        arches = List.copyOf(combined);
    }

    public List<Destination> destinations() {
        List<Destination> result = new ArrayList<>(arches.size());
        for (Arch arch : arches) {
            result.add(new Destination(arch.id(), arch.name(), arch.to()));
        }
        return result;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (arches.isEmpty() || event instanceof PlayerTeleportEvent || !event.hasChangedBlock()) {
            return;
        }
        Location at = event.getTo();
        for (Arch arch : arches) {
            if (arch.from().contains(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ())) {
                travel(event.getPlayer(), arch);
                return;
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        travelling.remove(event.getPlayer().getUniqueId());
    }

    private void travel(Player player, Arch arch) {
        Location target = resolveTarget(arch);
        if (target == null || player.isInsideVehicle() || !travelling.add(player.getUniqueId())) {
            return;
        }
        target.getWorld().getChunkAtAsync(target).whenComplete((chunk, failed) -> {
            Location free = failed == null ? landing(target) : target;
            player.teleportAsync(free).whenComplete((ok, error) -> arrived(player, arch, free, ok, error));
        });
    }

    private Location resolveTarget(Arch arch) {
        if (arch.auto() && plugin.getCivsHook() != null && plugin.getCivsHook().isEnabled()) {
            for (CivsHook.TownSnapshot town : plugin.getCivsHook().listTowns()) {
                if (town != null && town.name() != null && town.name().equalsIgnoreCase(arch.name())
                        && town.center() != null && town.center().getWorld() != null) {
                    return town.center();
                }
            }
        }
        return NewcomerService.parsePoint(arch.to());
    }

    /** The place itself, or the closest open ground when hill or walls have closed it since. */
    public static Location landing(Location target) {
        if (stands(target.getWorld(), target.getBlockX(), target.getBlockY(), target.getBlockZ())) {
            return target;
        }
        for (int far = 0; far <= LANDING; far++) {
            for (int dx = -far; dx <= far; dx++) {
                for (int dz = -far; dz <= far; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != far) {
                        continue;
                    }
                    int x = target.getBlockX() + dx;
                    int z = target.getBlockZ() + dz;
                    int y = target.getWorld().getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
                    if (Math.abs(y - target.getBlockY()) <= CLIMB && stands(target.getWorld(), x, y, z)) {
                        Location at = target.clone();
                        at.set(x + 0.5, y, z + 0.5);
                        return at;
                    }
                }
            }
        }
        return target;
    }

    private static boolean stands(World world, int x, int y, int z) {
        Block feet = world.getBlockAt(x, y, z);
        Block head = feet.getRelative(BlockFace.UP);
        Block floor = feet.getRelative(BlockFace.DOWN);
        return feet.isPassable() && !feet.isLiquid() && head.isPassable() && !head.isLiquid()
                && (!floor.isPassable() || !floor.getRelative(BlockFace.DOWN).isPassable()) && !floor.isLiquid();
    }

    private void arrived(Player player, Arch arch, Location target, Boolean ok, Throwable error) {
        travelling.remove(player.getUniqueId());
        if (error != null || !ok) {
            player.sendMessage("§cO arco não conseguiu te levar agora. Saia dele e tente de novo.");
            return;
        }
        player.playSound(target, Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.2f);
        player.getWorld().spawnParticle(Particle.PORTAL, target.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.2);
        player.sendActionBar(Component.text("Você chegou a " + arch.name()));
    }
}
