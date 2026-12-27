package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Villages nobody visits slowly go back to nature (grass, flowers, vines, moss: only adds plants or
 * mossy variants, never breaks a build). After longer, bandits occupy the village; killing them
 * takes it back and pays everyone who helped.
 */
public final class AbandonmentService implements Listener {

    private static final long DAY_MS = 24L * 60L * 60L * 1000L;
    private static final List<Material> PLANTS = List.of(Material.SHORT_GRASS, Material.SHORT_GRASS,
            Material.SHORT_GRASS, Material.FERN, Material.DANDELION, Material.POPPY, Material.AZURE_BLUET,
            Material.OXEYE_DAISY, Material.OAK_SAPLING);

    private final RpgServerPlugin plugin;
    private final WorldLifeStore store;
    private final WorldRewards rewards;
    private final NamespacedKey banditKey;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private boolean enabled;

    public AbandonmentService(RpgServerPlugin plugin, WorldLifeStore store, WorldRewards rewards) {
        this.plugin = plugin;
        this.store = store;
        this.rewards = rewards;
        this.banditKey = new NamespacedKey(plugin, "abandon_bandit");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("world-life.abandonment");
        return s != null ? s : new MemoryConfiguration();
    }

    public void start() {
        stop();
        enabled = plugin.getConfig().getBoolean("world-life.enabled", true) && cfg().getBoolean("enabled", true);
        if (!enabled) {
            return;
        }
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::trackVisits, 20L * 20, 20L * 60));
        long decay = 20L * 60L * Math.max(1, cfg().getInt("decay-interval-minutes", 10));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::decayTick, decay, decay));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::leashTick, 200L, 200L));
    }

    public void stop() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
    }

    private CivsHook civs() {
        return plugin.getCivsHook();
    }

    private String visitPath(String town) {
        return "abandon.last-visit." + town;
    }

    private String occupyPath(String town) {
        return "abandon.occupied." + town;
    }

    public double idleDays(String town) {
        long last = store.data().getLong(visitPath(town), System.currentTimeMillis());
        return (System.currentTimeMillis() - last) / (double) DAY_MS;
    }

    // ---- visits ----------------------------------------------------------------------

    private void trackVisits() {
        CivsHook civs = civs();
        if (civs == null) {
            return;
        }
        long now = System.currentTimeMillis();
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            String path = visitPath(town.name());
            if (!store.data().contains(path)) {
                store.data().set(path, now); // new or first seen: start the clock today
                store.markDirty();
            }
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (town.members().contains(p.getUniqueId()) && p.getWorld().equals(town.center().getWorld())
                        && p.getLocation().distance(town.center()) <= town.radius() + 8) {
                    store.data().set(path, now);
                    store.markDirty();
                    break;
                }
            }
        }
        store.saveIfDirty();
    }

    // ---- decay -------------------------------------------------------------------------

    private void decayTick() {
        CivsHook civs = civs();
        if (civs == null) {
            return;
        }
        double growDays = cfg().getDouble("overgrowth-after-days", 4);
        double banditDays = cfg().getDouble("bandits-after-days", 8);
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            double idle = idleDays(town.name());
            if (idle >= growDays) {
                overgrow(town, idle >= growDays * 2 ? 2 : 1);
            }
            if (idle >= banditDays && !store.data().contains(occupyPath(town.name()))) {
                occupy(town);
            }
        }
        store.saveIfDirty();
    }

    private void overgrow(CivsHook.TownSnapshot town, int intensity) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        World w = town.center().getWorld();
        int samples = cfg().getInt("changes-per-run", 10) * intensity;
        boolean moss = cfg().getBoolean("mossify", true);
        for (int i = 0; i < samples; i++) {
            int x = town.center().getBlockX() + r.nextInt(-town.radius(), town.radius() + 1);
            int z = town.center().getBlockZ() + r.nextInt(-town.radius(), town.radius() + 1);
            Block top = w.getHighestBlockAt(x, z);
            int roll = r.nextInt(3);
            if (roll == 0 && top.getType() == Material.GRASS_BLOCK) {
                Block above = top.getRelative(BlockFace.UP);
                if (above.getType().isAir()) {
                    above.setType(PLANTS.get(r.nextInt(PLANTS.size())), false);
                }
            } else if (roll == 1) {
                // a wall somewhere between ground and roof: hang a vine on its side
                int y = town.center().getBlockY() + r.nextInt(-2, 10);
                Block wall = w.getBlockAt(x, y, z);
                if (!wall.getType().isOccluding()) {
                    continue;
                }
                BlockFace face = List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST).get(r.nextInt(4));
                Block spot = wall.getRelative(face);
                if (spot.getType().isAir()) {
                    spot.setType(Material.VINE, false);
                    if (spot.getBlockData() instanceof MultipleFacing vine) {
                        vine.setFace(face.getOppositeFace(), true);
                        spot.setBlockData(vine, false);
                    }
                }
            } else if (moss) {
                int y = town.center().getBlockY() + r.nextInt(-3, 8);
                Block b = w.getBlockAt(x, y, z);
                Material mossy = switch (b.getType()) {
                    case COBBLESTONE -> Material.MOSSY_COBBLESTONE;
                    case STONE_BRICKS -> Material.MOSSY_STONE_BRICKS;
                    default -> null;
                };
                if (mossy != null) {
                    b.setType(mossy, false);
                }
            }
        }
    }

    // ---- bandits ------------------------------------------------------------------------

    private void occupy(CivsHook.TownSnapshot town) {
        CivsHook civs = civs();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int count = cfg().getInt("bandit-count", 6);
        List<String> mobIds = cfg().getStringList("bandit-mobs");
        if (mobIds.isEmpty()) {
            mobIds = List.of("bandit_scout");
        }
        List<String> uuids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int dx = r.nextInt(-Math.max(2, town.radius() / 2), Math.max(2, town.radius() / 2) + 1);
            int dz = r.nextInt(-Math.max(2, town.radius() / 2), Math.max(2, town.radius() / 2) + 1);
            Location at = town.center().clone().add(dx, 0, dz);
            at = at.getWorld().getHighestBlockAt(at).getLocation().add(0.5, 1, 0.5);
            LivingEntity mob = civs.spawnCivsMob(mobIds.get(r.nextInt(mobIds.size())), at);
            if (mob == null) {
                Entity e = at.getWorld().spawnEntity(at, r.nextBoolean() ? EntityType.PILLAGER : EntityType.VINDICATOR);
                mob = e instanceof LivingEntity le && e.isValid() ? le : null;
            }
            if (mob == null) {
                continue;
            }
            mob.setPersistent(true);
            mob.setRemoveWhenFarAway(false);
            mob.getPersistentDataContainer().set(banditKey, PersistentDataType.STRING, town.name());
            uuids.add(mob.getUniqueId().toString());
        }
        if (uuids.isEmpty()) {
            return;
        }
        store.data().set(occupyPath(town.name()) + ".entities", uuids);
        store.data().set(occupyPath(town.name()) + ".since", System.currentTimeMillis());
        store.markDirty();
        Component news = tracked(town, true, "§c⚑ Bandidos ocuparam a vila abandonada " + town.name()
                + ". Expulsá-los dá recompensa.");
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendMessage(news);
        }
        plugin.getLogger().info("[mundo] bandidos ocuparam " + town.name());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBanditHit(EntityDamageByEntityEvent event) {
        String town = event.getEntity().getPersistentDataContainer().get(banditKey, PersistentDataType.STRING);
        Player p = WorldEventService.resolvePlayer(event.getDamager());
        if (town == null || p == null || !store.data().contains(occupyPath(town))) {
            return;
        }
        String path = occupyPath(town) + ".helpers";
        List<String> helpers = new ArrayList<>(store.data().getStringList(path));
        if (!helpers.contains(p.getUniqueId().toString())) {
            helpers.add(p.getUniqueId().toString());
            store.data().set(path, helpers);
            store.markDirty();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBanditDeath(EntityDeathEvent event) {
        String town = event.getEntity().getPersistentDataContainer().get(banditKey, PersistentDataType.STRING);
        if (town == null || !store.data().contains(occupyPath(town))) {
            return;
        }
        String path = occupyPath(town) + ".entities";
        List<String> left = new ArrayList<>(store.data().getStringList(path));
        left.remove(event.getEntity().getUniqueId().toString());
        store.data().set(path, left);
        store.markDirty();
        if (left.isEmpty()) {
            ConfigurationSection reward = WorldRewards.section(plugin.getConfig(),
                    "world-life.abandonment.reclaim-reward");
            for (String raw : store.data().getStringList(occupyPath(town) + ".helpers")) {
                Player p = Bukkit.getPlayer(UUID.fromString(raw));
                if (p != null) {
                    rewards.grant(p, reward, 1.0, null);
                    plugin.getQuestManager().handleWorldEvent(p, "abandonment");
                }
            }
            CivsHook civs = civs();
            double bank = reward != null ? reward.getDouble("town-bank", 0) : 0;
            if (bank > 0 && civs != null) {
                civs.depositTownBank(town, bank);
            }
            store.data().set(occupyPath(town), null);
            store.data().set(visitPath(town), System.currentTimeMillis());
            store.markDirty();
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.sendMessage("§a⚑ A vila " + town + " foi retomada dos bandidos!");
            }
        }
        store.saveIfDirty();
    }

    /** Bandits don't wander off; leftovers of freed villages are removed when they load. */
    private void leashTick() {
        CivsHook civs = civs();
        if (civs == null) {
            return;
        }
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            for (String raw : store.data().getStringList(occupyPath(town.name()) + ".entities")) {
                Entity e = Bukkit.getEntity(UUID.fromString(raw));
                if (e != null && e.getWorld().equals(town.center().getWorld())
                        && e.getLocation().distance(town.center()) > town.radius() + 10) {
                    e.teleport(town.center().getWorld().getHighestBlockAt(town.center()).getLocation().add(0.5, 1, 0.5));
                }
            }
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            String town = e.getPersistentDataContainer().get(banditKey, PersistentDataType.STRING);
            if (town != null && !store.data().getStringList(occupyPath(town) + ".entities")
                    .contains(e.getUniqueId().toString())) {
                e.remove();
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!enabled || civs() == null) {
            return;
        }
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            double growDays = cfg().getDouble("overgrowth-after-days", 4);
            for (CivsHook.TownSnapshot town : civs().listTowns()) {
                if (!town.members().contains(p.getUniqueId())) {
                    continue;
                }
                if (store.data().contains(occupyPath(town.name()))) {
                    p.sendMessage(tracked(town, true,
                            "§c⚑ Sua vila " + town.name() + " está ocupada por bandidos!"));
                } else if (idleDays(town.name()) >= growDays) {
                    p.sendMessage(tracked(town, false, "§2🌿 Ninguém visita " + town.name() + " há "
                            + String.format(Locale.ROOT, "%.0f", idleDays(town.name()))
                            + " dias. A natureza está tomando conta."));
                }
            }
        }, 100L);
    }

    /** The message with a button that leads to the middle of the village. */
    private static Component tracked(CivsHook.TownSnapshot town, boolean bandits, String msg) {
        return WaypointTrackerService.withButton(msg, (bandits ? "Bandidos em " : "Vila ") + town.name(),
                town.center(), bandits ? Color.RED : Color.GREEN);
    }

    public record AbandonNotice(String town, boolean occupied, double idleDays, Location at) {
    }

    /** Occupied or overgrown villages belonging to the player, for the hub notices tab. */
    public List<AbandonNotice> playerNotices(Player player) {
        List<AbandonNotice> out = new ArrayList<>();
        CivsHook civs = civs();
        if (!enabled || civs == null || player == null) {
            return out;
        }
        double growDays = cfg().getDouble("overgrowth-after-days", 4);
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            if (!town.members().contains(player.getUniqueId())) {
                continue;
            }
            if (store.data().contains(occupyPath(town.name()))) {
                out.add(new AbandonNotice(town.name(), true, idleDays(town.name()), town.center()));
            } else if (idleDays(town.name()) >= growDays) {
                out.add(new AbandonNotice(town.name(), false, idleDays(town.name()), town.center()));
            }
        }
        return out;
    }

    public List<Component> describe() {
        List<Component> out = new ArrayList<>();
        CivsHook civs = civs();
        if (civs == null) {
            return out;
        }
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            if (store.data().contains(occupyPath(town.name()))) {
                out.add(tracked(town, true, "§c⚑ " + town.name() + " ocupada por bandidos"));
            } else if (idleDays(town.name()) >= cfg().getDouble("overgrowth-after-days", 4)) {
                out.add(tracked(town, false, "§2🌿 " + town.name() + " abandonada há "
                        + String.format(Locale.ROOT, "%.0f", idleDays(town.name())) + " dias"));
            }
        }
        return out;
    }
}
