package dev.daniel730.rpgserver.festa;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowman;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Christmas party at the lobby tavern: the decoration while the season lasts, and a few times a day everybody from
 * all the towns together, with songs, a supper, Santa and his presents. Hours and places come from festa.yml.
 */
public final class FestaService implements Listener, CommandExecutor, TabCompleter {

    /** From here one sees the ornaments, and hears the songs. */
    private static final double NEAR = 96;
    private static final double HEARS = 60;
    private static final long CALM = 10_000;
    private static final int HOSTS_PER_TOWN = 3;
    private static final int[][] SNOWMEN = {{-5, 0, 24, -68}, {6, 0, 13, 25}, {-3, 0, 5, -11}};
    private static final double[] SANTA = {4.5, 0, 21.5, 40};
    private static final double[][] REINDEER = {{9.6, 0, 26.6, 60}, {11.4, 0, 26.6, 40}};
    private static final List<String> SAYS = List.of("Feliz Natal!", "Viemos de longe para a festa!",
            "Lá na vila não temos uma árvore dessas.", "Que música boa!", "Tem mais bolo?",
            "Boas festas, aventureiro!");

    private final RpgServerPlugin plugin;
    private final FestaDecor decor;
    private final NamespacedKey giftKey;
    private final NamespacedKey capKey;
    private final List<Entity> cast = new ArrayList<>();
    private final Set<UUID> guests = new HashSet<>();
    private final Map<UUID, Long> hurt = new HashMap<>();
    private final Set<String> told = new HashSet<>();
    private final List<BukkitTask> tasks = new ArrayList<>();

    private YamlConfiguration config = new YamlConfiguration();
    private FestaPlan plan = new FestaPlan(List.of(), 1, null, null);
    private Location origin;
    private Location gate;
    private UUID santa;
    /** Start of the party that is on, or null. It also tells one party's presents from another's. */
    private LocalDateTime party;
    private LocalDateTime ends;
    private boolean supper;
    /** A party somebody stopped by hand does not come back by itself. */
    private LocalDateTime cancelled;
    private boolean placing;
    private Carols.Song song;
    private int songNumber;
    private long songTick;

    public FestaService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.decor = new FestaDecor(new File(plugin.getDataFolder(), "festa-blocos.txt"));
        this.giftKey = new NamespacedKey(plugin, "natal_presente");
        this.capKey = new NamespacedKey(plugin, "natal_gorro");
    }

    public void start() {
        stop();
        File own = new File(plugin.getDataFolder(), "festa.yml");
        config = own.isFile() ? YamlConfiguration.loadConfiguration(own)
                : YamlConfiguration.loadConfiguration(new InputStreamReader(Objects.requireNonNull(
                FestaService.class.getResourceAsStream("/festa.yml")), StandardCharsets.UTF_8));
        World world = Bukkit.getWorld(config.getString("world", "world"));
        List<Double> o = config.getDoubleList("origin");
        List<Double> g = config.getDoubleList("gate");
        if (world == null || o.size() != 3 || g.size() != 4) {
            return;
        }
        plan = FestaPlan.of(config.getStringList("parties"), config.getInt("minutes", 45),
                config.getString("decor.from"), config.getString("decor.until"));
        origin = new Location(world, o.get(0), o.get(1), o.get(2));
        gate = spot(g.get(0) + 0.5, g.get(1), g.get(2) + 0.5, g.get(3));
        try {
            decor.load();
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Festa: decoração ilegível, fica desligada: " + e);
            return;
        }
        if (!config.getBoolean("enabled", true) && !decor.placed()) {
            return;
        }
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::minute, 200L, 100L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::second, 210L, 20L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::sing, 220L, 1L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::snow, 220L, 4L));
    }

    public void stop() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        if (party != null) {
            leave();
        }
        decor.hide();
        clearCast();
    }

    private Location spot(double x, double y, double z, double yaw) {
        Location at = origin.clone().add(x, y, z);
        at.setYaw((float) yaw);
        return at;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now();
    }

    private List<Player> near(double reach) {
        return origin.getWorld().getPlayers().stream()
                .filter(p -> p.getLocation().distanceSquared(origin) < reach * reach).toList();
    }

    // ---- the clock ----------------------------------------------------------

    /** Decoration, warnings, beginnings and ends. */
    private void minute() {
        LocalDateTime now = now();
        boolean season = config.getBoolean("enabled", true) && plan.decorated(now);
        if (season != decor.placed() || season && told.add("enfeites")) {
            decorate(season);
        }
        if (party != null && !now.isBefore(ends)) {
            finish();
        }
        if (party == null && config.getBoolean("enabled", true)) {
            LocalDateTime due = plan.current(now);
            if (due != null && !due.equals(cancelled)) {
                begin(due, due.plusMinutes(plan.minutes()));
                return;
            }
            long left = plan.untilNext(now);
            for (int warn : config.getIntegerList("warn-minutes")) {
                if (left == warn && told.add(plan.next(now).getFirst() + "|" + warn)) {
                    tell("§c🎄 §fA festa de Natal na taverna começa em §e" + warn + (warn == 1 ? " minuto" : " minutos")
                            + "§f. Os moradores de todas as vilas vão!", warn <= 10);
                }
            }
        }
        if (party != null && !supper && now.isAfter(party.plusSeconds(java.time.Duration.between(party, ends)
                .toSeconds() / 2))) {
            supper();
        }
    }

    private void second() {
        List<Player> close = near(NEAR);
        if (close.isEmpty()) {
            return;
        }
        if (decor.placed()) {
            decor.show(origin);
            decor.blink();
        }
        if (party != null) {
            if (cast.isEmpty() || cast.stream().anyMatch(e -> !e.isValid())) {
                spawnCast();
            }
            watch(close);
        }
    }

    /** All the chunks first, without stopping the server. */
    private void decorate(boolean up) {
        if (placing) {
            return;
        }
        placing = true;
        World world = origin.getWorld();
        CompletableFuture.allOf(decor.chunks(origin).stream().map(c -> world.getChunkAtAsync(c[0], c[1]))
                .toArray(CompletableFuture[]::new)).whenComplete((done, error) -> Bukkit.getScheduler()
                .runTask(plugin, () -> {
                    placing = false;
                    try {
                        if (error != null) {
                            throw new IOException(error);
                        }
                        int count = up ? decor.place(origin) : decor.remove(origin);
                        if (!up) {
                            decor.hide();
                        }
                        plugin.getLogger().info("Festa: " + count + " blocos " + (up ? "enfeitados." : "de volta."));
                    } catch (IOException | RuntimeException e) {
                        plugin.getLogger().warning("Festa: a decoração falhou: " + e);
                    }
                }));
    }

    // ---- the party ----------------------------------------------------------

    private void begin(LocalDateTime from, LocalDateTime until) {
        party = from;
        ends = until;
        supper = false;
        song = null;
        songTick = 0;
        List<Location> seats = decor.seats().stream().map(s -> spot(s.x() + 0.5, s.y(), s.z() + 0.5, s.yaw()))
                .toList();
        int taken = plugin.getObraService().partyBegins(seats, gate);
        guestSeats = seats.subList(taken, seats.size());
        plugin.getTavernMusicService().hush(true);
        tell("§c🎄 §eA festa de Natal começou na taverna! §fMoradores de todas as vilas estão lá, e o Papai Noel tem um"
                + " presente para cada um.", true);
        Title title = Title.title(text("§cFeliz Natal!"), text("§fA festa começou na taverna"));
        Bukkit.getOnlinePlayers().forEach(p -> {
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.BLOCK_BELL_RESONATE, 0.6f, 1.4f);
        });
        fireworks(12);
        plugin.getLogger().info("Festa: começou, " + taken + " moradores e " + guestSeats.size() + " visitantes.");
    }

    private List<Location> guestSeats = List.of();

    private void supper() {
        supper = true;
        List<Player> here = near(HEARS);
        here.forEach(p -> {
            plugin.getObraService().feed(p, 1200);
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_BURP, 0.5f, 1f);
        });
        tell("§c🎄 §fA ceia está na mesa! §eQuem está na taverna ganhou a força do banquete por 20 minutos.", false);
        fireworks(6);
    }

    private void finish() {
        fireworks(10);
        leave();
        List<LocalDateTime> next = plan.next(now());
        tell("§c🎄 §fA festa acabou e os moradores voltaram para casa. Feliz Natal! " + (next.isEmpty() ? ""
                : "§eA próxima é " + FestaPlan.say(next.getFirst(), now()) + "."), false);
    }

    private void leave() {
        party = null;
        clearCast();
        plugin.getObraService().partyEnds();
        plugin.getTavernMusicService().hush(false);
    }

    private void clearCast() {
        cast.forEach(Entity::remove);
        cast.clear();
        guests.clear();
        santa = null;
    }

    /** Santa, the reindeer, the snowmen and the neighbours without a name of their own. */
    private void spawnCast() {
        clearCast();
        var works = plugin.getObraService();
        Entity noel = works.visitor(spot(SANTA[0], SANTA[1], SANTA[2], SANTA[3]), "papai-noel", "Papai Noel",
                "Clique para o seu presente");
        santa = noel.getUniqueId();
        cast.add(noel);
        String[] names = {"Rodolfo", "Trovão"};
        for (int i = 0; i < REINDEER.length; i++) {
            double[] r = REINDEER[i];
            cast.add(works.visitor(spot(r[0], r[1], r[2], r[3]), "rena", names[i], "Rena do trenó"));
        }
        for (int[] s : SNOWMEN) {
            cast.add(origin.getWorld().spawn(spot(s[0] + 0.5, s[1], s[2] + 0.5, s[3]), Snowman.class, m -> {
                extra(m);
                m.setAI(false);
            }));
        }
        List<String> from = new ArrayList<>();
        for (int i = 0; i < HOSTS_PER_TOWN; i++) {
            from.addAll(works.townNames());
            from.addAll(plugin.getWildVillageService().names());
        }
        List<Villager.Profession> jobs = Registry.VILLAGER_PROFESSION.stream().toList();
        for (int i = 0; i < Math.min(from.size(), guestSeats.size()); i++) {
            String home = from.get(i);
            Villager.Profession job = jobs.get(i % jobs.size());
            Villager one = origin.getWorld().spawn(guestSeats.get(i), Villager.class, v -> {
                extra(v);
                v.setAI(false);
                v.setAdult();
                v.setVillagerType(Villager.Type.SNOW);
                v.setProfession(job);
                v.customName(text("§6Morador de " + home));
                v.setCustomNameVisible(true);
            });
            cast.add(one);
            guests.add(one.getUniqueId());
        }
    }

    private static void extra(LivingEntity body) {
        body.setPersistent(false);
        body.setInvulnerable(true);
        body.setSilent(true);
        body.setCollidable(false);
        body.setRemoveWhenFarAway(false);
    }

    /** The visitors look at whoever comes close and cheer now and then. */
    private void watch(List<Player> players) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Entity e : cast) {
            Player best = null;
            double close = 49;
            for (Player p : players) {
                double d = p.getLocation().distanceSquared(e.getLocation());
                if (d < close && p.getGameMode() != GameMode.SPECTATOR) {
                    close = d;
                    best = p;
                }
            }
            if (best != null && e instanceof LivingEntity body) {
                Location look = body.getEyeLocation();
                look.setDirection(best.getEyeLocation().toVector().subtract(look.toVector()));
                body.setRotation(look.getYaw(), look.getPitch());
                body.setBodyYaw(look.getYaw());
            }
            if (guests.contains(e.getUniqueId()) && r.nextInt(12) == 0) {
                e.getWorld().spawnParticle(r.nextInt(3) == 0 ? Particle.HEART : Particle.NOTE,
                        e.getLocation().add(0, 2.4, 0), 1, 0.2, 0.1, 0.2);
            }
        }
        if (r.nextInt(40) == 0) {
            fireworks(1);
        }
    }

    private void fireworks(int count) {
        if (near(NEAR).isEmpty()) {
            return;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Color[] colors = {Color.RED, Color.LIME, Color.YELLOW, Color.WHITE, Color.AQUA};
        FireworkEffect.Type[] types = {FireworkEffect.Type.BALL_LARGE, FireworkEffect.Type.STAR,
                FireworkEffect.Type.BURST};
        for (int i = 0; i < count; i++) {
            // to the sides of the ring, over open ground
            Location at = spot(r.nextBoolean() ? r.nextDouble(5, 8) : r.nextDouble(-6, -3), 1, r.nextDouble(27, 31), 0);
            Bukkit.getScheduler().runTaskLater(plugin, () -> at.getWorld().spawn(at, Firework.class, f -> {
                FireworkMeta meta = f.getFireworkMeta();
                meta.setPower(2);
                meta.addEffect(FireworkEffect.builder().with(types[r.nextInt(types.length)]).trail(true)
                        .withColor(colors[r.nextInt(colors.length)], colors[r.nextInt(colors.length)])
                        .withFade(Color.WHITE).build());
                f.setFireworkMeta(meta);
                f.setPersistent(false);
            }), i * 12L);
        }
    }

    // ---- songs and snow -----------------------------------------------------

    private void sing() {
        if (party == null) {
            return;
        }
        if (song == null || songTick > (long) song.length() * song.ticks() + 100) {
            song = Carols.ALL.get(songNumber++ % Carols.ALL.size());
            songTick = -40;
        }
        songTick++;
        if (songTick < 0 || songTick % song.ticks() != 0) {
            return;
        }
        int step = (int) (songTick / song.ticks());
        List<Carols.Note> notes = song.notes().stream().filter(n -> n.at() == step).toList();
        if (notes.isEmpty()) {
            return;
        }
        Location hall = spot(0.5, 4, -6, 0);
        for (Player p : near(HEARS)) {
            if (plugin.getTavernMusicService().isMuted(p.getUniqueId())) {
                continue;
            }
            for (Carols.Note n : notes) {
                float pitch = Carols.pitch(n.key());
                switch (n.voice()) {
                    case MELODY -> {
                        p.playSound(hall, Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.RECORDS, 2.5f, pitch);
                        p.playSound(hall, Sound.BLOCK_NOTE_BLOCK_HARP, SoundCategory.RECORDS, 2.5f, pitch);
                    }
                    case CHORD -> p.playSound(hall, Sound.BLOCK_NOTE_BLOCK_GUITAR, SoundCategory.RECORDS, 1.2f, pitch);
                    case BASS -> p.playSound(hall, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.RECORDS, 2.5f, pitch);
                }
            }
        }
    }

    /** Flakes around whoever is near, only in the open air. */
    private void snow() {
        if (!decor.placed()) {
            return;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Player p : near(HEARS)) {
            if (plugin.getLightModeService().isOn(p)) {
                continue;
            }
            for (int i = 0; i < 14; i++) {
                Location at = p.getLocation().add(r.nextDouble(-14, 14), r.nextDouble(2, 9), r.nextDouble(-14, 14));
                if (at.getY() > at.getWorld().getHighestBlockYAt(at, HeightMap.MOTION_BLOCKING) + 1) {
                    p.spawnParticle(Particle.SNOWFLAKE, at, 1, 0.5, 0.5, 0.5, 0.01);
                }
            }
        }
    }

    // ---- players ------------------------------------------------------------

    private static Component text(String line) {
        return LegacyComponentSerializer.legacySection().deserialize(line);
    }

    private static void tell(String line, boolean invite) {
        Component out = text(line);
        if (invite) {
            out = out.append(text(" §a[Ir para a taverna]").clickEvent(ClickEvent.runCommand("/natal ir"))
                    .hoverEvent(HoverEvent.showText(text("§7Leva você até a taverna"))));
        }
        Bukkit.broadcast(out);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (origin == null || !config.getBoolean("enabled", true)) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (event.getPlayer().isOnline() && (party != null || !plan.next(now()).isEmpty())) {
                info(event.getPlayer());
            }
        }, 100L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        hurt.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player p) {
            hurt.put(p.getUniqueId(), System.currentTimeMillis());
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTalk(PlayerInteractEntityEvent event) {
        Entity one = event.getRightClicked();
        if (!cast.contains(one)) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        if (one.getUniqueId().equals(santa)) {
            gift(player);
        } else if (guests.contains(one.getUniqueId())) {
            player.sendMessage(Objects.requireNonNull(one.customName()).append(text("§f: "
                    + SAYS.get(ThreadLocalRandom.current().nextInt(SAYS.size())))));
        }
    }

    /** One for each player at each party. */
    private void gift(Player player) {
        var data = player.getPersistentDataContainer();
        long id = party.atZone(ZoneId.systemDefault()).toEpochSecond();
        if (data.getOrDefault(giftKey, PersistentDataType.LONG, 0L) == id) {
            player.sendMessage("§cPapai Noel: §fHo ho ho! O seu presente desta festa você já ganhou.");
            return;
        }
        data.set(giftKey, PersistentDataType.LONG, id);
        List<ItemStack> all = new ArrayList<>();
        for (String raw : config.getStringList("gift")) {
            String[] p = raw.split(":");
            Material m = Material.matchMaterial(p[0].trim());
            if (m != null && m.isItem()) {
                all.add(new ItemStack(m, p.length > 1 ? Math.clamp(Integer.parseInt(p[1].trim()), 1,
                        m.getMaxStackSize()) : 1));
            }
        }
        if (!data.has(capKey, PersistentDataType.BYTE)) {
            data.set(capKey, PersistentDataType.BYTE, (byte) 1);
            ItemStack cap = new ItemStack(Material.LEATHER_HELMET);
            cap.editMeta(LeatherArmorMeta.class, m -> {
                m.setColor(Color.fromRGB(0xC8141E));
                m.displayName(text("§c🎄 Gorro de Natal de " + now().getYear()));
            });
            all.add(cap);
        }
        for (ItemStack item : all) {
            player.getInventory().addItem(item).values().forEach(left ->
                    player.getWorld().dropItem(player.getLocation(), left));
        }
        player.sendMessage("§cPapai Noel: §fHo ho ho! Feliz Natal, " + player.getName() + "!");
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.5f);
        player.getWorld().spawnParticle(Particle.FIREWORK, player.getLocation().add(0, 1.5, 0), 30, 0.4, 0.4, 0.4, 0.08);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (decorated(event.getBlock()) && event.getPlayer().getGameMode() != GameMode.CREATIVE) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(text("§cÉ da decoração de Natal!"));
        }
    }

    /** The snow lies next to lanterns, where it would melt. */
    @EventHandler(ignoreCancelled = true)
    public void onMelt(BlockFadeEvent event) {
        if (decorated(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBang(EntityExplodeEvent event) {
        event.blockList().removeIf(this::decorated);
    }

    private boolean decorated(Block block) {
        return decor.placed() && block.getWorld().equals(origin.getWorld()) && decor.owns(block);
    }

    // ---- /natal -------------------------------------------------------------

    private void info(CommandSender to) {
        LocalDateTime now = now();
        if (party != null) {
            tellOne(to, "§c🎄 §eA festa de Natal está acontecendo na taverna!", true);
        }
        List<LocalDateTime> next = plan.next(now);
        if (!next.isEmpty()) {
            to.sendMessage(text("§c🎄 §fPróximas festas de Natal na taverna: §e" + String.join("§7, §e",
                    next.stream().map(t -> FestaPlan.say(t, now)).toList()) + "§7 (agora são "
                    + now.toLocalTime().withSecond(0).withNano(0) + ")"));
        } else if (party == null) {
            to.sendMessage(text("§c🎄 §fAs festas deste Natal já acabaram. Até o ano que vem!"));
        }
    }

    private static void tellOne(CommandSender to, String line, boolean invite) {
        Component out = text(line);
        to.sendMessage(!invite ? out : out.append(text(" §a[Ir para a taverna]")
                .clickEvent(ClickEvent.runCommand("/natal ir"))));
    }

    private void go(Player player) {
        long left = plan.untilNext(now());
        if (party == null && (left < 0 || left > 10)) {
            info(player);
        } else if (player.isInsideVehicle()) {
            player.sendMessage("§eDesça antes de ir para a festa.");
        } else if (System.currentTimeMillis() - hurt.getOrDefault(player.getUniqueId(), 0L) < CALM) {
            player.sendMessage("§eVocê acabou de se machucar. Espere uns segundos em segurança.");
        } else {
            player.teleportAsync(gate).thenAccept(ok -> player.sendMessage(ok
                    ? "§c🎄 §fBem-vindo à festa! §7Para voltar, use os arcos na sala ao lado do salão."
                    : "§eNão deu para ir agora. Tente de novo."));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String what = args.length == 0 ? "" : args[0].toLowerCase(java.util.Locale.ROOT);
        if (origin == null) {
            sender.sendMessage("§eA festa está desligada.");
            if (!what.equals("recarregar")) {
                return true;
            }
        }
        if (what.equals("ir") && sender instanceof Player player) {
            go(player);
            return true;
        }
        if (what.isEmpty() || !sender.hasPermission("rpg.admin")) {
            info(sender);
            return true;
        }
        switch (what) {
            case "comecar" -> {
                int minutes = plan.minutes();
                if (args.length > 1 && args[1].matches("\\d{1,3}")) {
                    minutes = Math.max(1, Integer.parseInt(args[1]));
                }
                if (party != null) {
                    sender.sendMessage("§eA festa já está acontecendo.");
                } else {
                    begin(now(), now().plusMinutes(minutes));
                }
            }
            case "parar" -> {
                if (party == null) {
                    sender.sendMessage("§eNão há festa agora.");
                } else {
                    cancelled = plan.current(now());
                    finish();
                }
            }
            case "recarregar" -> {
                start();
                info(sender);
            }
            default -> sender.sendMessage("§e/natal [ir|comecar [minutos]|parar|recarregar]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return args.length != 1 ? List.of() : (sender.hasPermission("rpg.admin")
                ? List.of("ir", "comecar", "parar", "recarregar") : List.of("ir")).stream()
                .filter(s -> s.startsWith(args[0])).toList();
    }
}
