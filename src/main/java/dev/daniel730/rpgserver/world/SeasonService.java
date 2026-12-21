package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Snow;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Real-time seasons: each lasts {@code days-per-season} real days and keeps turning while the
 * server is empty. Spring speeds growth, summer brings wind gusts, autumn gives harvest bonus and
 * rain, winter brings blizzards, ice and slow crops.
 */
public final class SeasonService implements Listener {

    private static final long DAY_MS = 24L * 60L * 60L * 1000L;

    private final RpgServerPlugin plugin;
    private final WorldLifeStore store;
    private final List<BukkitTask> tasks = new ArrayList<>();

    private boolean enabled;
    private double daysPerSeason;
    private Season lastAnnounced;
    private long gustUntil;
    private Vector gustDirection = new Vector(1, 0, 0);

    public SeasonService(RpgServerPlugin plugin, WorldLifeStore store) {
        this.plugin = plugin;
        this.store = store;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("world-life.seasons");
        return s != null ? s : new org.bukkit.configuration.MemoryConfiguration();
    }

    public void start() {
        stop();
        enabled = plugin.getConfig().getBoolean("world-life.enabled", true) && cfg().getBoolean("enabled", true);
        if (!enabled) {
            return;
        }
        daysPerSeason = Math.max(0.01, cfg().getDouble("days-per-season", 7));
        if (!store.data().contains("seasons.epoch")) {
            store.data().set("seasons.epoch", System.currentTimeMillis());
            store.save();
        }
        lastAnnounced = current();
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::weatherTick, 20L * 30, 20L * 60 * 5));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::effectsTick, 40L, 40L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::terrainTick, 20L * 10, 20L * 10));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::checkSeasonChange, 20L * 60, 20L * 60));
    }

    public void stop() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
    }

    public boolean isEnabled() {
        return enabled;
    }

    // ---- time -------------------------------------------------------------

    private long seasonLengthMs() {
        return (long) (daysPerSeason * DAY_MS);
    }

    public Season current() {
        long epoch = store.data().getLong("seasons.epoch", System.currentTimeMillis());
        long elapsed = Math.max(0, System.currentTimeMillis() - epoch);
        int idx = (int) ((elapsed / seasonLengthMs()) % 4);
        return Season.values()[idx];
    }

    /** Real days left in the current season. */
    public double daysLeft() {
        long epoch = store.data().getLong("seasons.epoch", System.currentTimeMillis());
        long elapsed = Math.max(0, System.currentTimeMillis() - epoch);
        long into = elapsed % seasonLengthMs();
        return (seasonLengthMs() - into) / (double) DAY_MS;
    }

    /** Admin: jump to the start of a season. */
    public void setSeason(Season season) {
        long now = System.currentTimeMillis();
        long epoch = now - (long) season.ordinal() * seasonLengthMs();
        store.data().set("seasons.epoch", epoch);
        store.save();
        checkSeasonChange();
    }

    public boolean isGusting() {
        return System.currentTimeMillis() < gustUntil;
    }

    private void checkSeasonChange() {
        Season now = current();
        if (now != lastAnnounced) {
            lastAnnounced = now;
            for (Player p : Bukkit.getOnlinePlayers()) {
                announce(p, true);
            }
        }
    }

    public void announce(Player player, boolean changed) {
        Season s = current();
        if (changed) {
            player.showTitle(Title.title(Component.text(s.colored()), Component.text("§7" + s.hint()),
                    Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(3), Duration.ofSeconds(1))));
        }
        player.sendMessage("§7Estação: " + s.colored() + " §7(" + s.hint() + "), mais "
                + String.format(java.util.Locale.ROOT, "%.1f", daysLeft()) + " dias.");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (enabled) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (event.getPlayer().isOnline()) {
                    announce(event.getPlayer(), false);
                }
            }, 60L);
        }
    }

    // ---- growth -----------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent event) {
        if (!enabled || !(event.getNewState().getBlockData() instanceof Ageable)) {
            return;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Season s = current();
        if (s == Season.WINTER && r.nextDouble() < cfg().getDouble("winter.crop-skip-chance", 0.6)) {
            event.setCancelled(true);
        } else if (s == Season.SPRING && r.nextDouble() < cfg().getDouble("spring.extra-growth-chance", 0.5)) {
            Block block = event.getBlock();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (block.getBlockData() instanceof Ageable age && age.getAge() < age.getMaximumAge()) {
                    age.setAge(age.getAge() + 1);
                    block.setBlockData(age, true);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTreeGrow(StructureGrowEvent event) {
        if (enabled && current() == Season.WINTER
                && ThreadLocalRandom.current().nextDouble() < cfg().getDouble("winter.tree-skip-chance", 0.5)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHarvest(BlockDropItemEvent event) {
        if (!enabled || current() != Season.AUTUMN || event.getItems().isEmpty()) {
            return;
        }
        BlockData data = event.getBlockState().getBlockData();
        if (!(data instanceof Ageable age) || age.getAge() < age.getMaximumAge()
                || data.getMaterial() == Material.BAMBOO) {
            return;
        }
        if (ThreadLocalRandom.current().nextDouble() < cfg().getDouble("autumn.harvest-bonus-chance", 0.5)) {
            ItemStack bonus = event.getItems().get(0).getItemStack().clone();
            bonus.setAmount(1);
            event.getBlock().getWorld().dropItemNaturally(event.getBlock().getLocation().add(0.5, 0.5, 0.5), bonus);
        }
    }

    // ---- weather ----------------------------------------------------------

    private void weatherTick() {
        Season s = current();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        String key = switch (s) {
            case SPRING -> "spring.storm-chance";
            case SUMMER -> "summer.storm-chance";
            case AUTUMN -> "autumn.storm-chance";
            case WINTER -> "winter.storm-chance";
        };
        double stormChance = cfg().getDouble(key, switch (s) {
            case SPRING -> 0.25;
            case SUMMER -> 0.08;
            case AUTUMN -> 0.45;
            case WINTER -> 0.5;
        });
        for (World world : overworlds()) {
            if (!world.hasStorm() && r.nextDouble() < stormChance) {
                world.setStorm(true);
                world.setWeatherDuration(20 * 60 * (4 + r.nextInt(7)));
                if (s == Season.WINTER) {
                    broadcast(world, "§b❄ Uma nevasca começou. Fique abrigado ou use roupa de couro.");
                }
            }
        }
        double gustChance = s == Season.SUMMER ? cfg().getDouble("summer.gust-chance", 0.5)
                : s == Season.AUTUMN ? cfg().getDouble("autumn.gust-chance", 0.2) : 0.0;
        if (!isGusting() && r.nextDouble() < gustChance) {
            double angle = r.nextDouble() * Math.PI * 2;
            gustDirection = new Vector(Math.cos(angle), 0, Math.sin(angle));
            gustUntil = System.currentTimeMillis() + 1000L * (20 + r.nextInt(25));
            for (World world : overworlds()) {
                broadcast(world, "§f🌬 Uma ventania forte passa pela região...");
            }
        }
    }

    private void broadcast(World world, String msg) {
        for (Player p : world.getPlayers()) {
            p.sendMessage(msg);
        }
    }

    private List<World> overworlds() {
        List<World> out = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                out.add(w);
            }
        }
        return out;
    }

    // ---- per-player effects (every 2s) -------------------------------------

    private void effectsTick() {
        Season s = current();
        boolean gust = isGusting();
        double gustStrength = cfg().getDouble("summer.gust-strength", 0.18);
        for (Player p : Bukkit.getOnlinePlayers()) {
            World w = p.getWorld();
            if (w.getEnvironment() != World.Environment.NORMAL || !exposedToSky(p.getLocation())) {
                continue;
            }
            if (s == Season.WINTER && w.hasStorm()) {
                w.spawnParticle(Particle.SNOWFLAKE, p.getLocation().add(0, 2, 0), 40, 4, 2, 4, 0.02);
                if (cfg().getBoolean("winter.blizzard-slowness", true) && !wearsLeather(p)
                        && !plugin.getFoodService().isImmune(p, "nevasca")) {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 0, true, false, true));
                }
            }
            if (gust) {
                w.spawnParticle(Particle.CLOUD, p.getLocation().add(gustDirection.clone().multiply(-4)).add(0, 1.5, 0),
                        12, 2, 1, 2, 0.15);
                if (!p.isFlying() && !p.isGliding() && !p.isSneaking()
                        && !plugin.getFoodService().isImmune(p, "ventania")) {
                    p.setVelocity(p.getVelocity().add(gustDirection.clone().multiply(gustStrength)));
                }
                for (Entity e : p.getNearbyEntities(16, 6, 16)) {
                    if (e instanceof Item item && exposedToSky(item.getLocation())) {
                        item.setVelocity(item.getVelocity().add(gustDirection.clone().multiply(gustStrength * 1.5))
                                .setY(0.15));
                    }
                }
            }
        }
    }

    private static boolean exposedToSky(Location loc) {
        return loc.getWorld().getHighestBlockYAt(loc) <= loc.getBlockY();
    }

    private static boolean wearsLeather(Player p) {
        for (ItemStack armor : p.getInventory().getArmorContents()) {
            if (armor != null && armor.getType().name().startsWith("LEATHER_")) {
                return true;
            }
        }
        return false;
    }

    // ---- terrain: freeze in winter, thaw in spring ---------------------------

    private void terrainTick() {
        Season s = current();
        if (s != Season.WINTER && s != Season.SPRING) {
            return;
        }
        int perPlayer = cfg().getInt("terrain-changes-per-player", 6);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        CivsHook civs = plugin.getCivsHook();
        for (Player p : Bukkit.getOnlinePlayers()) {
            World w = p.getWorld();
            if (w.getEnvironment() != World.Environment.NORMAL) {
                continue;
            }
            for (int i = 0; i < perPlayer; i++) {
                int x = p.getLocation().getBlockX() + r.nextInt(-48, 49);
                int z = p.getLocation().getBlockZ() + r.nextInt(-48, 49);
                if (!w.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                Block top = w.getHighestBlockAt(x, z);
                if (top.getTemperature() < 0.15) {
                    continue; // naturally snowy biome: vanilla already handles it
                }
                if (civs != null && civs.isInTownOrRegion(top.getLocation())) {
                    continue;
                }
                if (s == Season.WINTER) {
                    freeze(top, w.hasStorm());
                } else {
                    thaw(top);
                }
            }
        }
    }

    private void freeze(Block top, boolean storming) {
        if (top.getType() == Material.WATER && top.getBlockData() instanceof org.bukkit.block.data.Levelled lv
                && lv.getLevel() == 0) {
            top.setType(Material.ICE, false);
            return;
        }
        if (!storming) {
            return;
        }
        Block above = top.getRelative(BlockFace.UP);
        if (top.getType() == Material.SNOW && top.getBlockData() instanceof Snow snow
                && snow.getLayers() < 3) {
            snow.setLayers(snow.getLayers() + 1);
            top.setBlockData(snow, false);
        } else if (above.getType().isAir() && top.getType().isSolid() && top.getType().isOccluding()) {
            above.setType(Material.SNOW, false);
        }
    }

    private void thaw(Block top) {
        if (top.getType() == Material.SNOW) {
            top.setType(Material.AIR, false);
        } else if (top.getType() == Material.ICE) {
            top.setType(Material.WATER, true);
        }
    }
}
