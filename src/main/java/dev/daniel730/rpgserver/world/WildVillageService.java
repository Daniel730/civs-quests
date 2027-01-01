package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.obra.WildHouses;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import dev.daniel730.rpgserver.world.WildVillage.Mood;
import dev.daniel730.rpgserver.world.WildVillageRules.Taste;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.generator.structure.GeneratedStructure;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Gives a life of their own to the villages the seed makes: each has a name, a style and a mood, raises houses as
 * it levels up and goes to war with others. Players challenge one at its bell; beaten, it pays tribute to them and
 * keeps growing. Nothing a player built is ever touched, and a village inside a player's town stays quiet.
 */
public final class WildVillageService implements Listener {

    private static final String ROOT = "wild.villages";
    private static final String WAR = "wild.war";
    private static final long HOUR_MS = 60L * 60L * 1000L;
    private static final long AWAY_MS = 90_000L;
    private static final int[][] AROUND = {{0, 0}, {5, 0}, {0, 5}, {-5, 0}, {0, -5}};

    private final RpgServerPlugin plugin;
    private final WorldLifeStore store;
    private final WorldRewards rewards;
    private final WildHouses builder;
    private final NamespacedKey troopKey;
    private final NamespacedKey signKey;
    private final Map<String, WildVillage> villages = new LinkedHashMap<>();
    private final Map<String, WildBattle> battles = new HashMap<>();
    private final Map<UUID, String> inside = new HashMap<>();
    private final Set<String> full = new HashSet<>();     // no room for another house, until the next start
    private final Deque<int[]> survey = new ArrayDeque<>();
    private final List<BukkitTask> tasks = new ArrayList<>();
    private boolean building;
    private int around;

    public WildVillageService(RpgServerPlugin plugin, WorldLifeStore store, WorldRewards rewards) {
        this.plugin = plugin;
        this.store = store;
        this.rewards = rewards;
        this.builder = new WildHouses(plugin);
        this.troopKey = new NamespacedKey(plugin, "wild_troop");
        this.signKey = new NamespacedKey(plugin, "wild_sign");
        ConfigurationSection saved = store.data().getConfigurationSection(ROOT);
        for (String id : saved == null ? Set.<String>of() : saved.getKeys(false)) {
            WildVillage v = WildVillage.load(id, saved.getConfigurationSection(id));
            if (v != null) {
                villages.put(id, v);
            }
        }
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("world-life.wild-villages");
        return s != null ? s : new MemoryConfiguration();
    }

    public void start() {
        stop();
        if (!plugin.getConfig().getBoolean("world-life.enabled", true) || !cfg().getBoolean("enabled", true)) {
            return;
        }
        full.clear();
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::presence, 100L, 100L));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::fight, 40L, 20L));
        long check = 20L * 60L * Math.max(1, cfg().getInt("check-minutes", 5));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::live, 20L * 60, check));
        tasks.add(Bukkit.getScheduler().runTaskLater(plugin, this::planSurvey, 20L * 60));
        tasks.add(Bukkit.getScheduler().runTaskTimer(plugin, this::surveyNext, 20L * 65, 40L));
    }

    public void stop() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        survey.clear();
        battles.values().forEach(WildBattle::clear);
        battles.clear();
        inside.clear();
    }

    private boolean running() {
        return !tasks.isEmpty();
    }

    private void save(WildVillage v) {
        v.save(store.data().createSection(ROOT + "." + v.id));
        store.markDirty();
    }

    // ---- finding them -----------------------------------------------------------------

    private boolean allowed(World w) {
        List<String> worlds = cfg().getStringList("worlds");
        return w.getEnvironment() == World.Environment.NORMAL && (worlds.isEmpty() || worlds.contains(w.getName()));
    }

    /** Villages that already exist around the towns, so there are neighbours before anybody travels. */
    private void planSurvey() {
        CivsHook civs = plugin.getCivsHook();
        int range = cfg().getInt("survey-distance", 1500);
        if (civs == null || range <= 0) {
            return;
        }
        Set<List<Integer>> squares = new HashSet<>();
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            World w = town.center().getWorld();
            if (!w.equals(Bukkit.getWorlds().get(0)) || !allowed(w)) {
                continue;
            }
            int cx = town.center().getBlockX();
            int cz = town.center().getBlockZ();
            for (int x = WildVillageRules.square(cx - range); x <= WildVillageRules.square(cx + range); x++) {
                for (int z = WildVillageRules.square(cz - range); z <= WildVillageRules.square(cz + range); z++) {
                    if (squares.add(List.of(x, z))) {
                        survey.add(WildVillageRules.candidate(w.getSeed(), x, z));
                    }
                }
            }
        }
    }

    /** One chunk at a time, and only those that were generated before: nothing new is written to the disk. */
    private void surveyNext() {
        int[] at = survey.poll();
        if (at != null) {
            Bukkit.getWorlds().get(0).getChunkAtAsync(at[0], at[1], false).thenAccept(chunk -> {
                if (chunk != null && running()) {
                    look(chunk);
                }
            });
        }
    }

    private void look(Chunk chunk) {
        for (GeneratedStructure s : chunk.getStructures()) {
            NamespacedKey key = RegistryAccess.registryAccess().getRegistry(RegistryKey.STRUCTURE)
                    .getKey(s.getStructure());
            if (key != null && key.getKey().startsWith("village") && !s.getPieces().isEmpty()) {
                BoundingBox box = s.getBoundingBox();
                String id = chunk.getWorld().getName().replace('.', '_') + "_" + (int) box.getMinX() + "_"
                        + (int) box.getMinZ();
                if (!villages.containsKey(id)) {
                    found(id, chunk.getWorld(), key.getKey(), s);
                }
            }
        }
    }

    private void found(String id, World world, String structure, GeneratedStructure s) {
        WildVillage v = new WildVillage(id, world.getName());
        BoundingBox middle = s.getPieces().iterator().next().getBoundingBox(); // the square, where the bell is
        v.x = (int) Math.floor(middle.getCenterX());
        v.y = (int) Math.floor(middle.getMinY()) + 1;
        v.z = (int) Math.floor(middle.getCenterZ());
        v.pieces = new ArrayList<>();
        for (var piece : s.getPieces()) {
            BoundingBox b = piece.getBoundingBox();
            v.pieces.add(new int[]{(int) b.getMinX(), (int) b.getMinZ(), (int) b.getMaxX(), (int) b.getMaxZ()});
        }
        BoundingBox box = s.getBoundingBox();
        v.reach = (int) Math.clamp(Math.max(Math.max(box.getMaxX() - v.x, v.x - box.getMinX()),
                Math.max(box.getMaxZ() - v.z, v.z - box.getMinZ())), 32, 96);
        Random r = new Random(world.getSeed() ^ id.hashCode() * 31L);
        List<Taste> tastes = WildVillageRules.tastes(structure);
        Taste taste = tastes.get(r.nextInt(tastes.size()));
        Set<String> used = new HashSet<>();
        villages.values().forEach(o -> used.add(o.name));
        v.name = WildVillageRules.name(r.nextLong(), used);
        v.style = taste.style();
        v.look = taste.looks().get(r.nextInt(taste.looks().size()));
        v.color = WildHouses.colors().get(r.nextInt(WildHouses.colors().size()));
        v.mood = WildVillageRules.mood(r);
        long now = System.currentTimeMillis();
        v.nextGrowth = now + WildVillageRules.growthMs(1, cfg().getDouble("growth-days", 2), v.mood);
        v.nextWar = now + WildVillageRules.warMs(cfg().getDouble("war-days", 3), v.mood, r);
        villages.put(id, v);
        save(v);
        plugin.getLogger().info("[mundo] vila da seed: " + v.name + " em " + v.x + "," + v.z + " (" + structure + ")");
    }

    /** With the village in sight: finds its bell, or hangs one where it should be. */
    private void findBell(WildVillage v, World world) {
        int from = Math.max(world.getMinHeight(), v.y - 8);
        for (int[] p : v.pieces) {
            for (int x = p[0]; x <= p[2]; x++) {
                for (int z = p[1]; z <= p[3]; z++) {
                    if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                        return; // later, with all of it loaded
                    }
                    for (int y = from; y < v.y + 24; y++) {
                        if (world.getType(x, y, z) == Material.BELL) {
                            place(v, x, y, z);
                            return;
                        }
                    }
                }
            }
        }
        Block top = world.getHighestBlockAt(v.x, v.z);
        Block above = top.getRelative(0, 1, 0);
        if (top.isSolid() && above.getType().isAir()) {
            above.setType(Material.BELL, false);
        }
        place(v, v.x, above.getY(), v.z);
    }

    private void place(WildVillage v, int x, int y, int z) {
        v.x = x;
        v.y = y;
        v.z = z;
        v.bell = true;
        save(v);
    }

    /** Players live there: their town covers it, so it is theirs to shape. */
    private boolean quiet(WildVillage v, List<CivsHook.TownSnapshot> towns) {
        return towns.stream().anyMatch(t -> t.center().getWorld().getName().equals(v.world)
                && v.distance(t.center().getX(), t.center().getZ()) < t.radius() + v.reach);
    }

    private List<CivsHook.TownSnapshot> towns() {
        CivsHook civs = plugin.getCivsHook();
        return civs == null ? List.of() : civs.listTowns();
    }

    private List<WildVillage> awake(List<CivsHook.TownSnapshot> towns) {
        return villages.values().stream().filter(v -> v.center() != null && !quiet(v, towns)).toList();
    }

    // ---- who is there -------------------------------------------------------------------

    private void presence() {
        around = (around + 1) % AROUND.length;
        List<CivsHook.TownSnapshot> towns = towns();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!allowed(p.getWorld())) {
                inside.remove(p.getUniqueId());
                continue;
            }
            int cx = p.getLocation().getBlockX() >> 4;
            int cz = p.getLocation().getBlockZ() >> 4;
            for (int[] d : around == 0 ? new int[][]{{0, 0}} : new int[][]{{0, 0}, AROUND[around]}) {
                if (p.getWorld().isChunkLoaded(cx + d[0], cz + d[1])) {
                    look(p.getWorld().getChunkAt(cx + d[0], cz + d[1]));
                }
            }
            WildVillage here = at(p.getLocation());
            if (here == null || quiet(here, towns)) {
                inside.remove(p.getUniqueId());
                continue;
            }
            if (!here.bell) {
                findBell(here, p.getWorld());
            }
            if (!here.seen) {
                here.seen = true;
                save(here);
                news(here, "§e⚑ " + p.getName() + " descobriu " + here.name + "§e.", Color.YELLOW);
            }
            sign(here);
            if (!here.id.equals(inside.put(p.getUniqueId(), here.id))) {
                p.showTitle(Title.title(Component.text(here.name, NamedTextColor.GOLD),
                        LegacyComponentSerializer.legacySection().deserialize("§7" + summary(here))));
            }
            if (here.owned() && lords(here, towns).contains(p.getUniqueId())) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.HERO_OF_THE_VILLAGE, 300, 0, true, false, true));
            }
        }
        store.saveIfDirty();
    }

    private WildVillage at(Location l) {
        return villages.values().stream().filter(v -> v.world.equals(l.getWorld().getName())
                        && v.distance(l.getX(), l.getZ()) <= v.reach + 8)
                .min(Comparator.comparingDouble(v -> v.distance(l.getX(), l.getZ()))).orElse(null);
    }

    private String ruler(WildVillage v) {
        if (v.owned()) {
            OfflinePlayer owner = Bukkit.getOfflinePlayer(v.owner);
            return "vassala de " + (v.town != null ? v.town : owner.getName());
        }
        WildVillage lord = v.overlord == null ? null : villages.get(v.overlord);
        return lord != null ? "dominada por " + lord.name : "livre";
    }

    private String summary(WildVillage v) {
        return WildVillageRules.title(v.level) + " " + v.mood.label + " • nível " + v.level + " • " + ruler(v);
    }

    /** The name over the bell. */
    private void sign(WildVillage v) {
        Location at = v.center();
        if (!v.bell || at == null || !at.isChunkLoaded() || !at.getChunk().isEntitiesLoaded()) {
            return;
        }
        TextDisplay sign = v.sign != null && Bukkit.getEntity(v.sign) instanceof TextDisplay t ? t : null;
        if (sign == null) {
            sign = at.getWorld().spawn(at.clone().add(0, 2.6, 0), TextDisplay.class, t -> {
                t.setBillboard(Display.Billboard.CENTER);
                t.setPersistent(true);
                t.getPersistentDataContainer().set(signKey, PersistentDataType.STRING, v.id);
            });
            v.sign = sign.getUniqueId();
            save(v);
        }
        Component text = LegacyComponentSerializer.legacySection().deserialize("§6§l" + v.name + "\n§f"
                + WildVillageRules.title(v.level) + " • nível " + v.level + "\n§7" + ruler(v)
                + "\n§8Toque o sino");
        if (!text.equals(sign.text())) {
            sign.text(text);
        }
    }

    /** Everybody the tribute belongs to: the town that conquered it, or only who did. */
    private Set<UUID> lords(WildVillage v, List<CivsHook.TownSnapshot> towns) {
        Set<UUID> out = new HashSet<>();
        if (v.owner != null) {
            out.add(v.owner);
            towns.stream().filter(t -> t.name().equals(v.town)).forEach(t -> out.addAll(t.members()));
        }
        return out;
    }

    // ---- growing and choosing wars ---------------------------------------------------------

    private void live() {
        long now = System.currentTimeMillis();
        List<CivsHook.TownSnapshot> towns = towns();
        List<WildVillage> awake = awake(towns);
        for (WildVillage v : awake) {
            if (v.level < WildVillageRules.MAX_LEVEL && now >= v.nextGrowth && !fighting(v)) {
                grow(v, now);
            }
        }
        raiseNext(awake);
        if (!Bukkit.getOnlinePlayers().isEmpty()) {
            war(awake, towns, now);
        }
        store.saveIfDirty();
    }

    private void grow(WildVillage v, long now) {
        v.level++;
        v.nextGrowth = now + WildVillageRules.growthMs(v.level, cfg().getDouble("growth-days", 2), v.mood);
        full.remove(v.id);
        save(v);
        sign(v);
    }

    /** One house at a time in the whole world. */
    private void raiseNext(List<WildVillage> awake) {
        int perLevel = cfg().getInt("houses-per-level", 2);
        for (WildVillage v : awake) {
            if (!building && !full.contains(v.id) && !fighting(v)
                    && v.houses < WildVillageRules.houses(v.level, perLevel)) {
                raise(v);
                return;
            }
        }
    }

    private void raise(WildVillage v) {
        building = true;
        int radius = Math.min(v.reach + 12 + v.level * 4, 104);
        WildHouses.Order order = new WildHouses.Order(v.id, v.houses, v.style, v.look, v.color,
                v.id.hashCode() * 31L + v.houses);
        try {
            builder.raise(order, v.center(), radius, v.pieces, cfg().getInt("blocks-per-tick", 20), done -> {
                building = false;
                if (done == null) {
                    full.add(v.id);
                    return;
                }
                v.houses++;
                v.pieces.add(done.ground());
                settle(v, done.front());
                save(v);
                store.saveIfDirty();
                plugin.getLogger().info("[mundo] " + v.name + " ergueu a casa " + v.houses + " em "
                        + done.front().getBlockX() + "," + done.front().getBlockY() + "," + done.front().getBlockZ());
            });
        } catch (RuntimeException e) {
            building = false;
            full.add(v.id);
            plugin.getLogger().warning("[mundo] casa de " + v.name + ": " + e);
        }
    }

    private void settle(WildVillage v, Location door) {
        for (int i = 0; i < cfg().getInt("villagers-per-house", 2); i++) {
            door.getWorld().spawn(door, Villager.class, villager -> villager.setPersistent(true));
        }
    }

    private int strength(WildVillage v) {
        return WildVillageRules.strength(v.level, v.mood,
                (int) villages.values().stream().filter(o -> v.id.equals(o.overlord)).count());
    }

    private void war(List<WildVillage> awake, List<CivsHook.TownSnapshot> towns, long now) {
        ConfigurationSection war = store.data().getConfigurationSection(WAR);
        if (war != null) {
            if (now >= war.getLong("at")) {
                store.data().set(WAR, null);
                store.markDirty();
                march(villages.get(war.getString("attacker", "")), war.getString("target", ""), towns);
            }
            return;
        }
        if (!cfg().getBoolean("wars", true) || !battles.isEmpty()) {
            return;
        }
        for (WildVillage v : awake) {
            if (v.level >= 2 && v.mood.war > 0 && !v.owned() && v.overlord == null && now >= v.nextWar) {
                v.nextWar = now + WildVillageRules.warMs(cfg().getDouble("war-days", 3), v.mood,
                        ThreadLocalRandom.current());
                save(v);
                if (declare(v, awake, towns)) {
                    return;
                }
            }
        }
    }

    /** Players' places are only chosen while somebody is there to defend them. */
    private boolean declare(WildVillage from, List<WildVillage> awake, List<CivsHook.TownSnapshot> towns) {
        double range = cfg().getDouble("war-distance", 1500);
        List<CivsHook.TownSnapshot> near = !cfg().getBoolean("attack-towns", true) ? List.of()
                : towns.stream().filter(t -> t.center().getWorld().getName().equals(from.world)
                        && from.distance(t.center().getX(), t.center().getZ()) <= range
                        && !defenders(t).isEmpty()).toList();
        List<WildVillage> open = awake.stream().filter(v -> !v.owned()
                || lords(v, towns).stream().anyMatch(id -> Bukkit.getPlayer(id) != null)).toList();
        WildVillage target = WildVillageRules.target(from, open, range, ThreadLocalRandom.current());
        String goal;
        if (!near.isEmpty() && (target == null || ThreadLocalRandom.current().nextInt(3) == 0)) {
            goal = "town:" + near.get(ThreadLocalRandom.current().nextInt(near.size())).name();
        } else if (target != null) {
            goal = target.id;
        } else {
            return false;
        }
        declare(from, goal);
        return true;
    }

    private void declare(WildVillage from, String goal) {
        int minutes = Math.max(1, cfg().getInt("war-warning-minutes", 15));
        store.data().set(WAR + ".attacker", from.id);
        store.data().set(WAR + ".target", goal);
        store.data().set(WAR + ".at", System.currentTimeMillis() + minutes * 60_000L);
        store.markDirty();
        WildVillage target = villages.get(goal);
        if (target == null) {
            news(from, "§c⚔ " + from.name + " marcha contra a vila " + goal.substring(5) + "§c! Chega em " + minutes
                    + " min.", Color.RED);
        } else if (target.seen || from.seen) {
            news(target, "§c⚔ " + from.name + " vai invadir " + target.name + " em " + minutes
                    + " min. Defender dá recompensa.", Color.RED);
        }
    }

    private List<Player> defenders(CivsHook.TownSnapshot town) {
        return town.center().getWorld().getPlayers().stream().filter(p -> town.members().contains(p.getUniqueId())
                && p.getLocation().distance(town.center()) <= town.radius() + 48).toList();
    }

    private void march(WildVillage from, String goal, List<CivsHook.TownSnapshot> towns) {
        if (from == null || from.owned() || from.overlord != null || fighting(from)) {
            return; // it was conquered on the way
        }
        long ends = System.currentTimeMillis() + cfg().getLong("battle-minutes", 15) * 60_000L;
        if (goal.startsWith("town:")) {
            for (CivsHook.TownSnapshot town : towns) {
                if (town.name().equals(goal.substring(5)) && !defenders(town).isEmpty() && canFight(town.center())) {
                    WildBattle battle = new WildBattle(UUID.randomUUID().toString(), WildBattle.Kind.RAID_TOWN, null,
                            from, town.name(), null, town.center(), town.radius() + 48, 1, ends);
                    begin(battle, town.radius() + 6, town.radius() + 14);
                    return;
                }
            }
            news(from, "§7Os guerreiros de " + from.name + " voltaram para casa sem lutar.", null);
            return;
        }
        WildVillage target = villages.get(goal);
        if (target == null || target.center() == null || quiet(target, towns) || fighting(target)
                || target.side().equals(from.side())) {
            return;
        }
        WildBattle battle = new WildBattle(UUID.randomUUID().toString(), WildBattle.Kind.RAID_VILLAGE, target, from,
                null, null, target.center(), target.reach + 32, 1 + from.level / 3, ends);
        if (battle.players().isEmpty() || !canFight(target.center())) {
            settleApart(from, target);
        } else {
            begin(battle, target.reach * 0.6, target.reach * 0.9);
        }
    }

    private static boolean canFight(Location l) {
        return l.getWorld().getDifficulty() != Difficulty.PEACEFUL;
    }

    /** Nobody saw the fight. */
    private void settleApart(WildVillage from, WildVillage target) {
        boolean won = ThreadLocalRandom.current().nextDouble()
                < WildVillageRules.winChance(strength(from), strength(target));
        if (won) {
            fall(target, from);
        } else if (target.seen || from.seen) {
            news(target, "§a⚑ " + target.name + " resistiu ao ataque de " + from.name + "§a.", null);
        }
    }

    private void fall(WildVillage v, WildVillage winner) {
        boolean lost = v.owned();
        v.owner = null;
        v.town = null;
        v.overlord = winner.id;
        v.level = Math.max(1, v.level - 1);
        freeSubjects(v);
        save(v);
        sign(v);
        if (v.seen || winner.seen) {
            news(v, "§c⚑ " + winner.name + " dominou " + v.name + (lost ? "§c, que deixou de pagar tributo." : "§c."),
                    Color.RED);
        }
    }

    private void freeSubjects(WildVillage lord) {
        villages.values().stream().filter(o -> lord.id.equals(o.overlord)).forEach(o -> {
            o.overlord = null;
            save(o);
        });
    }

    // ---- battles -----------------------------------------------------------------------------

    private boolean fighting(WildVillage v) {
        return battles.values().stream().anyMatch(b -> b.village == v || b.attacker == v);
    }

    private boolean begin(WildBattle battle, double from, double to) {
        int players = Math.min(5, battle.players().size());
        battles.put(battle.id, battle);
        if (!battle.nextWave(troopKey, WildVillageRules.waveSize(battle.level, players), from, to)) {
            battles.remove(battle.id);
            return false;
        }
        for (Player p : battle.players()) {
            p.showTitle(Title.title(Component.text(battle.kind == WildBattle.Kind.CONQUEST ? "Aos sinos!" : "Invasão!",
                    NamedTextColor.RED), Component.text(battle.kind == WildBattle.Kind.CONQUEST
                    ? "Vença os guardas de " + battle.place() : "Defenda " + battle.place(), NamedTextColor.GRAY)));
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 1f, 1f);
        }
        battle.command();
        return true;
    }

    private void fight() {
        long now = System.currentTimeMillis();
        for (WildBattle b : List.copyOf(battles.values())) {
            b.command();
            if (now >= b.ends || now - b.lastPlayer > AWAY_MS) {
                finish(b, false);
            } else if (b.troops.isEmpty()) {
                if (b.wave >= b.waves) {
                    finish(b, true);
                } else if (!b.nextWave(troopKey, WildVillageRules.waveSize(b.level,
                        Math.min(5, b.players().size())), 10, 20)) {
                    finish(b, false);
                }
            }
        }
    }

    private void finish(WildBattle b, boolean playersWon) {
        battles.remove(b.id);
        b.clear();
        List<Player> there = b.players();
        if (b.kind == WildBattle.Kind.CONQUEST) {
            b.village.quietUntil = System.currentTimeMillis()
                    + (playersWon ? 0 : (long) (cfg().getDouble("retry-hours", 2) * HOUR_MS));
            if (playersWon) {
                conquer(b);
            } else {
                there.forEach(p -> p.sendMessage("§cOs guardas de " + b.village.name + " resistiram."));
            }
            save(b.village);
        } else if (playersWon) {
            news(b.attacker, "§a⚑ " + b.place() + " expulsou os invasores de " + b.attacker.name + "§a!", null);
        } else if (b.kind == WildBattle.Kind.RAID_VILLAGE) {
            settleApart(b.attacker, b.village);
        } else {
            news(b.attacker, "§7Os invasores de " + b.attacker.name + " foram embora.", null);
        }
        if (playersWon) {
            ConfigurationSection reward = WorldRewards.section(plugin.getConfig(), "world-life.wild-villages."
                    + (b.kind == WildBattle.Kind.CONQUEST ? "conquest-reward" : "defense-reward"));
            for (UUID id : b.helpers) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    rewards.grant(p, reward, 1.0, null);
                    if (b.kind == WildBattle.Kind.CONQUEST) {
                        plugin.getQuestManager().handleWorldEvent(p, "conquest");
                    }
                }
            }
        }
        store.saveIfDirty();
    }

    private void conquer(WildBattle b) {
        WildVillage v = b.village;
        v.owner = b.challenger;
        v.town = townOf(b.challenger);
        v.overlord = null;
        v.tributeSince = System.currentTimeMillis();
        freeSubjects(v);
        sign(v);
        OfflinePlayer who = Bukkit.getOfflinePlayer(b.challenger);
        news(v, "§6⚑ " + who.getName() + " conquistou " + v.name + "§6! Ela agora paga tributo"
                + (v.town != null ? " a " + v.town : "") + ".", Color.ORANGE);
        Location at = v.center();
        at.getWorld().playSound(at, Sound.UI_TOAST_CHALLENGE_COMPLETE, 2f, 1f);
    }

    private String townOf(UUID player) {
        return towns().stream().filter(t -> t.members().contains(player)).map(CivsHook.TownSnapshot::name)
                .findFirst().orElse(null);
    }

    // ---- at the bell ---------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBell(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND || block == null
                || block.getType() != Material.BELL || !running()) {
            return;
        }
        WildVillage v = at(block.getLocation());
        if (v != null && v.bell && v.x == block.getX() && v.y == block.getY() && v.z == block.getZ()
                && !quiet(v, towns())) {
            card(event.getPlayer(), v);
        }
    }

    private void card(Player p, WildVillage v) {
        p.sendMessage(Component.text("⚑ " + v.name, NamedTextColor.GOLD, TextDecoration.BOLD));
        p.sendMessage("§7" + summary(v));
        if (fighting(v)) {
            p.sendMessage("§cHá uma batalha aqui agora.");
        } else if (v.owned() && lords(v, towns()).contains(p.getUniqueId())) {
            p.sendMessage(button("[Receber tributo: " + tribute(v) + " moedas]", "/mundo tributo",
                    "O tributo junta por até " + cfg().getInt("tribute.max-days", 5) + " dias"));
        } else if (!v.owned()) {
            p.sendMessage(button("[Desafiar os guardas]", "/mundo desafiar",
                    WildVillageRules.waves(v.level) + " onda(s) de guardas. Vencendo, a vila paga tributo a você"));
        }
    }

    private static Component button(String text, String command, String hover) {
        return Component.text(text, NamedTextColor.AQUA, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.runCommand(command)).hoverEvent(HoverEvent.showText(Component.text(hover)));
    }

    private int tribute(WildVillage v) {
        return WildVillageRules.tribute(v.tributeSince, System.currentTimeMillis(), v.level,
                cfg().getDouble("tribute.per-level-day", 25), cfg().getDouble("tribute.max-days", 5));
    }

    /** The village the player may deal with: they have to stand by its bell. */
    private WildVillage dealing(Player p) {
        WildVillage v = running() ? at(p.getLocation()) : null;
        if (v == null || !v.bell || quiet(v, towns()) || p.getLocation().distance(v.center()) > 12) {
            p.sendMessage("§cChegue perto do sino de uma vila do mundo.");
            return null;
        }
        return v;
    }

    void challenge(Player p) {
        WildVillage v = dealing(p);
        if (v == null) {
            return;
        }
        long wait = v.quietUntil - System.currentTimeMillis();
        String town = townOf(p.getUniqueId());
        int max = cfg().getInt("max-vassals", 3);
        long mine = villages.values().stream().filter(o -> o.owned()
                && (town != null ? town.equals(o.town) : p.getUniqueId().equals(o.owner))).count();
        String no = v.owned() ? "§c" + v.name + " já é " + ruler(v) + "."
                : fighting(v) ? "§cHá uma batalha aqui agora."
                : wait > 0 ? "§cOs guardas estão atentos. Volte em " + (wait / 60_000L + 1) + " min."
                : mine >= max ? "§cVocê já tem " + max + " vassalas, o máximo."
                : !canFight(v.center()) ? "§cNão há guardas no modo pacífico." : null;
        if (no != null) {
            p.sendMessage(no);
            return;
        }
        WildBattle battle = new WildBattle(UUID.randomUUID().toString(), WildBattle.Kind.CONQUEST, v, null, null,
                p.getUniqueId(), v.center(), v.reach + 16, WildVillageRules.waves(v.level),
                System.currentTimeMillis() + cfg().getLong("battle-minutes", 15) * 60_000L);
        if (!begin(battle, 10, 20)) {
            p.sendMessage("§cOs guardas não apareceram. Tente de novo.");
        }
    }

    void collect(Player p) {
        WildVillage v = dealing(p);
        if (v == null) {
            return;
        }
        int coins = tribute(v);
        if (!v.owned() || !lords(v, towns()).contains(p.getUniqueId())) {
            p.sendMessage("§c" + v.name + " não paga tributo a você.");
        } else if (coins < 1) {
            p.sendMessage("§7Ainda não há tributo para receber.");
        } else {
            CivsHook civs = plugin.getCivsHook();
            boolean bank = v.town != null && civs != null && civs.depositTownBank(v.town, coins);
            if (bank || plugin.getVaultHook() != null && plugin.getVaultHook().deposit(p, coins)) {
                v.tributeSince = System.currentTimeMillis();
                save(v);
                store.saveIfDirty();
                p.sendMessage("§6+" + coins + " moedas" + (bank ? " no banco de " + v.town : "") + ".");
            } else {
                p.sendMessage("§cNão foi possível receber agora.");
            }
        }
    }

    // ---- fair play --------------------------------------------------------------------------------

    private WildBattle battleOf(Entity e) {
        String id = e.getPersistentDataContainer().get(troopKey, PersistentDataType.STRING);
        return id == null ? null : battles.get(id);
    }

    /** Troops only care about players and golems; in a conquest the golems stay out of it. */
    private static boolean mayFight(WildBattle b, Entity other) {
        return other instanceof Player || other instanceof IronGolem && b.kind != WildBattle.Kind.CONQUEST;
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (event.getTarget() == null || battles.isEmpty()) {
            return;
        }
        WildBattle b = battleOf(event.getEntity());
        WildBattle of = battleOf(event.getTarget());
        if (b != null && !mayFight(b, event.getTarget()) || of != null && !mayFight(of, event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHurt(EntityDamageByEntityEvent event) {
        if (battles.isEmpty()) {
            return;
        }
        Entity from = event.getDamager() instanceof Projectile shot && shot.getShooter() instanceof Entity e ? e
                : event.getDamager();
        WildBattle b = battleOf(from);
        if (b != null && !mayFight(b, event.getEntity())) {
            event.setCancelled(true);
            return;
        }
        WildBattle hit = battleOf(event.getEntity());
        Player p = WorldEventService.resolvePlayer(event.getDamager());
        if (hit != null && p != null) {
            hit.helpers.add(p.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        WildBattle b = battleOf(event.getEntity());
        if (b != null) {
            b.troops.remove(event.getEntity().getUniqueId());
        }
    }

    /** Troops of battles that are over, and copies of a sign. */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            String troop = e.getPersistentDataContainer().get(troopKey, PersistentDataType.STRING);
            String sign = e.getPersistentDataContainer().get(signKey, PersistentDataType.STRING);
            WildVillage v = sign == null ? null : villages.get(sign);
            if (troop != null && !battles.containsKey(troop)
                    || sign != null && (v == null || !e.getUniqueId().equals(v.sign))) {
                e.remove();
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        inside.remove(event.getPlayer().getUniqueId());
    }

    // ---- telling players ------------------------------------------------------------------------------

    /** {@code color} null leaves the button out. */
    private void news(WildVillage v, String message, Color color) {
        Component text = color == null ? LegacyComponentSerializer.legacySection().deserialize(message)
                : WaypointTrackerService.withButton(message, v.name, v.center(), color);
        Bukkit.getOnlinePlayers().forEach(p -> p.sendMessage(text));
        plugin.getLogger().info("[mundo] " + message.replaceAll("§.", ""));
    }

    /** One line for each known village, the closest first when a player asks. */
    List<Component> describe(Player near) {
        Collection<WildVillage> known = villages.values().stream().filter(v -> v.seen && v.center() != null)
                .sorted(Comparator.comparingDouble(v -> near == null || !near.getWorld().getName().equals(v.world)
                        ? Double.MAX_VALUE : v.distance(near.getLocation().getX(), near.getLocation().getZ()))).toList();
        List<Component> out = new ArrayList<>();
        known.stream().limit(10).forEach(v -> out.add(WaypointTrackerService.withButton("§6⚑ " + v.name + " §7"
                + summary(v), v.name, v.center(), Color.ORANGE)));
        return out;
    }

    /** What a player has to do about their vassals. */
    public record Notice(String name, int coins, boolean attacked, Location at) {
    }

    /** Vassals with a good tribute waiting or an army on the way, for the "Avisos" tab. */
    public List<Notice> notices(Player player) {
        List<Notice> out = new ArrayList<>();
        if (!running()) {
            return out;
        }
        List<CivsHook.TownSnapshot> towns = towns();
        String target = store.data().getString(WAR + ".target");
        for (WildVillage v : villages.values()) {
            if (v.owned() && v.center() != null && lords(v, towns).contains(player.getUniqueId())) {
                boolean attacked = v.id.equals(target)
                        || battles.values().stream().anyMatch(b -> b.village == v);
                int coins = tribute(v);
                if (attacked || coins >= v.level * cfg().getDouble("tribute.per-level-day", 25)) {
                    out.add(new Notice(v.name, coins, attacked, v.center()));
                }
            }
        }
        return out;
    }

    // ---- admin ---------------------------------------------------------------------------------------

    /** {@code /mundo vila <crescer|guerra|libertar> <name>}; null when the words make no sense. */
    String admin(String action, String name) {
        WildVillage v = villages.values().stream().filter(o -> o.name.equalsIgnoreCase(name)).findFirst().orElse(null);
        if (v == null || v.center() == null || !running()) {
            return null;
        }
        switch (action) {
            case "crescer" -> {
                if (v.level < WildVillageRules.MAX_LEVEL) {
                    grow(v, System.currentTimeMillis());
                }
                raiseNext(List.of(v));
            }
            case "guerra" -> {
                List<CivsHook.TownSnapshot> towns = towns();
                if (!declare(v, awake(towns), towns)) {
                    return "§cNinguém ao alcance de " + v.name + ".";
                }
            }
            case "libertar" -> {
                v.owner = null;
                v.town = null;
                v.overlord = null;
                v.quietUntil = 0;
                save(v);
                sign(v);
            }
            default -> {
                return null;
            }
        }
        store.saveIfDirty();
        return "§a" + v.name + ": " + summary(v);
    }

    /** Where the villages are, while their world is loaded. */
    public List<Location> centers() {
        return villages.values().stream().map(WildVillage::center).filter(java.util.Objects::nonNull).toList();
    }

    public List<String> names() {
        return villages.values().stream().map(v -> v.name).toList();
    }
}
