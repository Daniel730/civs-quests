package dev.daniel730.rpgserver.festa;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * New Year: the towns, of the players and of the seed, launch fireworks by themselves until the date in anonovo.yml.
 * Only where somebody is near enough to see them, and they hurt nobody.
 */
public final class NewYearService implements Listener, CommandExecutor, TabCompleter {

    /** How far outside a town one still counts as being there. */
    private static final int AROUND = 64;
    private static final int WILD_RADIUS = 40;
    /** Rockets are only sent to clients within 64 blocks. */
    private static final int NEAREST = 12;
    private static final int FARTHEST = 42;
    private static final Color[] COLORS = {Color.RED, Color.LIME, Color.YELLOW, Color.WHITE, Color.AQUA, Color.FUCHSIA,
            Color.ORANGE, Color.BLUE};
    private static final FireworkEffect.Type[] TYPES = {FireworkEffect.Type.BALL_LARGE, FireworkEffect.Type.BALL_LARGE,
            FireworkEffect.Type.STAR, FireworkEffect.Type.BURST};

    /** A place that launches fireworks. */
    private record Site(Location center, int radius) {
        boolean covers(Location at, int margin) {
            double reach = radius + margin;
            double dx = at.getX() - center.getX();
            double dz = at.getZ() - center.getZ();
            return at.getWorld().equals(center.getWorld()) && dx * dx + dz * dz <= reach * reach;
        }
    }

    private final RpgServerPlugin plugin;
    private final NamespacedKey rocketKey;
    private final NamespacedKey greetedKey;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private YamlConfiguration config = new YamlConfiguration();
    private NewYearPlan plan = NewYearPlan.of(null, null, 5, List.of());
    private LocalDateTime minute;

    public NewYearService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.rocketKey = new NamespacedKey(plugin, "anonovo_fogo");
        this.greetedKey = new NamespacedKey(plugin, "anonovo_saudado");
    }

    public void start() {
        stop();
        File own = new File(plugin.getDataFolder(), "anonovo.yml");
        config = own.isFile() ? YamlConfiguration.loadConfiguration(own)
                : YamlConfiguration.loadConfiguration(new InputStreamReader(Objects.requireNonNull(
                NewYearService.class.getResourceAsStream("/anonovo.yml")), StandardCharsets.UTF_8));
        boolean on = config.getBoolean("enabled", true);
        plan = NewYearPlan.of(on ? config.getString("from") : null, config.getString("until"),
                config.getInt("every-minutes", 5), config.getStringList("midnights"));
        if (on && plan.until() != null && now().isBefore(plan.until())) {
            tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 200L, 20L));
        }
    }

    public void stop() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(FestaPlan.LISBON);
    }

    private static Component text(String line) {
        return LegacyComponentSerializer.legacySection().deserialize(line);
    }

    private void tick() {
        LocalDateTime now = now().truncatedTo(ChronoUnit.MINUTES);
        if (now.equals(minute)) {
            return;
        }
        minute = now;
        NewYearPlan.Show show = plan.at(now);
        if (show != NewYearPlan.Show.NONE && !Bukkit.getOnlinePlayers().isEmpty()) {
            launch(show);
        }
    }

    // ---- the fireworks ------------------------------------------------------

    /** How many towns have somebody to watch. */
    private int launch(NewYearPlan.Show show) {
        if (show == NewYearPlan.Show.MIDNIGHT) {
            Title title = Title.title(text("§6Feliz " + now().getYear() + "!"), text("§fAs vilas estão em festa"));
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.showTitle(title);
                p.playSound(p.getLocation(), Sound.BLOCK_BELL_RESONATE, 0.6f, 1.4f);
            }
            Bukkit.broadcast(text("§6🎆 §eFeliz " + now().getYear() + "! §fOlhem para o céu das vilas."));
        }
        int rockets = Math.clamp(config.getInt("rockets." + show.name().toLowerCase(Locale.ROOT), 6), 0, 200);
        int gap = show == NewYearPlan.Show.SMALL ? 25 : 8;
        int count = 0;
        for (Site site : sites()) {
            if (viewers(site).isEmpty()) {
                continue;
            }
            count++;
            for (int i = 0; i < rockets; i++) {
                tasks.add(Bukkit.getScheduler().runTaskLater(plugin, () -> rocket(site),
                        (long) i * gap + ThreadLocalRandom.current().nextInt(gap)));
            }
        }
        tasks.removeIf(t -> t.isCancelled() || !Bukkit.getScheduler().isQueued(t.getTaskId())
                && !Bukkit.getScheduler().isCurrentlyRunning(t.getTaskId()));
        return count;
    }

    /** All towns; a village of the seed inside a town is part of it. */
    private List<Site> sites() {
        List<Site> out = new ArrayList<>();
        plugin.getCivsHook().listTowns().forEach(t -> out.add(new Site(t.center(), t.radius())));
        for (Location at : plugin.getWildVillageService().centers()) {
            if (out.stream().noneMatch(s -> s.covers(at, 0))) {
                out.add(new Site(at, WILD_RADIUS));
            }
        }
        return out;
    }

    private static List<Player> viewers(Site site) {
        return site.center().getWorld().getPlayers().stream().filter(p -> site.covers(p.getLocation(), AROUND))
                .toList();
    }

    /** One rocket over the roofs of the town, where somebody can see it. */
    private void rocket(Site site) {
        List<Player> viewers = viewers(site);
        if (viewers.isEmpty()) {
            return;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location eye = viewers.get(r.nextInt(viewers.size())).getLocation();
        World world = eye.getWorld();
        for (int attempt = 0; attempt < 10; attempt++) {
            double angle = r.nextDouble(Math.PI * 2);
            double far = r.nextDouble(NEAREST, FARTHEST);
            Location at = eye.clone().add(Math.cos(angle) * far, 0, Math.sin(angle) * far);
            if (!site.covers(at, 0) || !world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
                continue;
            }
            at.setY(world.getHighestBlockYAt(at, HeightMap.MOTION_BLOCKING) + 1.2);
            Firework rocket = world.spawn(at, Firework.class, f -> dress(f, r));
            // weak PCs get one in three
            if (r.nextInt(3) != 0) {
                viewers.stream().filter(p -> plugin.getLightModeService().isOn(p))
                        .forEach(p -> p.hideEntity(plugin, rocket));
            }
            return;
        }
    }

    private void dress(Firework f, ThreadLocalRandom r) {
        FireworkMeta meta = f.getFireworkMeta();
        meta.setPower(r.nextInt(1, 3));
        meta.addEffect(FireworkEffect.builder().with(TYPES[r.nextInt(TYPES.length)]).trail(r.nextBoolean())
                .flicker(r.nextBoolean()).withColor(COLORS[r.nextInt(COLORS.length)], COLORS[r.nextInt(COLORS.length)])
                .withFade(COLORS[r.nextInt(COLORS.length)]).build());
        f.setFireworkMeta(meta);
        f.setPersistent(false);
        f.getPersistentDataContainer().set(rocketKey, PersistentDataType.BYTE, (byte) 1);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Firework f
                && f.getPersistentDataContainer().has(rocketKey, PersistentDataType.BYTE)) {
            event.setCancelled(true);
        }
    }

    // ---- players ------------------------------------------------------------

    /** Once for each player. */
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            int year = now().getYear();
            var data = player.getPersistentDataContainer();
            if (player.isOnline() && plan.active(now())
                    && data.getOrDefault(greetedKey, PersistentDataType.INTEGER, 0) != year) {
                data.set(greetedKey, PersistentDataType.INTEGER, year);
                info(player);
            }
        }, 120L);
    }

    private void info(CommandSender to) {
        LocalDateTime now = now();
        if (plan.active(now)) {
            to.sendMessage(text("§6🎆 §eFeliz " + now.getYear() + "! §fAs vilas soltam fogos a cada " + plan.every()
                    + " minutos até 5 de janeiro, e muito mais na hora certa."));
        } else {
            to.sendMessage(text("§6🎆 §fNão há fogos de Ano Novo agora."));
        }
    }

    // ---- /fogos -------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || !sender.hasPermission("rpg.admin")) {
            info(sender);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "agora" -> sender.sendMessage("§eVilas com fogos: " + launch(NewYearPlan.Show.HOUR));
            case "virada" -> sender.sendMessage("§eVilas com fogos: " + launch(NewYearPlan.Show.MIDNIGHT));
            case "recarregar" -> {
                start();
                info(sender);
            }
            default -> sender.sendMessage("§e/fogos [agora|virada|recarregar]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length != 1 || !sender.hasPermission("rpg.admin") ? List.of()
                : List.of("agora", "virada", "recarregar").stream().filter(s -> s.startsWith(args[0])).toList();
    }
}
