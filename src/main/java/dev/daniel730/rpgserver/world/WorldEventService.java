package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Random world events that wait for players instead of punishing who is offline: meteor, treasure
 * chest, travelling merchant, horde attacking a village, and a weekly boss whose health does not
 * regenerate, so everyone can hit it on their own schedule. Rewards for offline helpers are kept
 * and delivered on their next login.
 */
public final class WorldEventService implements Listener {

    public enum Type { METEOR, TREASURE, MERCHANT, HORDE, BOSS }

    private static final long HOUR_MS = 60L * 60L * 1000L;
    private static final long WEEK_MS = 7L * 24L * HOUR_MS;
    private static final int METEOR_FUZZ = 50;

    private final RpgServerPlugin plugin;
    private final WorldLifeStore store;
    private final WorldRewards rewards;
    private final NamespacedKey eventKey;
    private final NamespacedKey toughKey;
    private BukkitTask tickTask;
    private BukkitTask leashTask;
    private boolean enabled;

    public WorldEventService(RpgServerPlugin plugin, WorldLifeStore store, WorldRewards rewards) {
        this.plugin = plugin;
        this.store = store;
        this.rewards = rewards;
        this.eventKey = new NamespacedKey(plugin, "world_event");
        this.toughKey = new NamespacedKey(plugin, "boss_toughness");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("world-life.events");
        return s != null ? s : new MemoryConfiguration();
    }

    private ConfigurationSection typeCfg(Type type) {
        ConfigurationSection s = cfg().getConfigurationSection(key(type));
        return s != null ? s : new MemoryConfiguration();
    }

    private static String key(Type type) {
        return switch (type) {
            case METEOR -> "meteor";
            case TREASURE -> "treasure";
            case MERCHANT -> "merchant";
            case HORDE -> "horde";
            case BOSS -> "boss";
        };
    }

    public static Type parseType(String raw) {
        if (raw == null) {
            return null;
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "meteoro", "meteor" -> Type.METEOR;
            case "tesouro", "bau", "baú", "treasure" -> Type.TREASURE;
            case "mercador", "merchant" -> Type.MERCHANT;
            case "horda", "horde" -> Type.HORDE;
            case "boss", "chefe" -> Type.BOSS;
            default -> null;
        };
    }

    public void start() {
        stop();
        enabled = plugin.getConfig().getBoolean("world-life.enabled", true) && cfg().getBoolean("enabled", true);
        if (!enabled) {
            return;
        }
        long period = 20L * 60L * Math.max(1, cfg().getInt("check-minutes", 20));
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 90, period);
        leashTask = Bukkit.getScheduler().runTaskTimer(plugin, this::fastTick, 100L, 100L);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (leashTask != null) {
            leashTask.cancel();
            leashTask = null;
        }
    }

    // ---- state helpers ------------------------------------------------------

    private ConfigurationSection active() {
        ConfigurationSection s = store.data().getConfigurationSection("events.active");
        return s != null ? s : store.data().createSection("events.active");
    }

    private List<String> activeIds(Type type) {
        List<String> out = new ArrayList<>();
        for (String id : active().getKeys(false)) {
            if (type == null || type.name().equals(active().getString(id + ".type"))) {
                out.add(id);
            }
        }
        return out;
    }

    private String newId(Type type) {
        return type.name().toLowerCase(Locale.ROOT) + "-" + Long.toString(System.currentTimeMillis(), 36);
    }

    private void close(String id) {
        active().set(id, null);
        store.markDirty();
    }

    private static String fmt(Location l) {
        return l.getWorld().getName() + "," + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }

    private static Location parse(String raw) {
        if (raw == null) {
            return null;
        }
        String[] p = raw.split(",");
        World w = p.length == 4 ? Bukkit.getWorld(p[0]) : null;
        if (w == null) {
            return null;
        }
        return new Location(w, Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
    }

    static String hint(Location l, int fuzz) {
        int x = l.getBlockX();
        int z = l.getBlockZ();
        return fuzz > 0 ? "perto de X " + Math.round(x / (float) fuzz) * fuzz + ", Z "
                + Math.round(z / (float) fuzz) * fuzz : "em X " + x + ", Y " + l.getBlockY() + ", Z " + z;
    }

    private int fuzz(Type type) {
        return switch (type) {
            case METEOR -> METEOR_FUZZ;
            case TREASURE -> typeCfg(Type.TREASURE).getInt("hint-fuzz", 40);
            default -> 0;
        };
    }

    /**
     * The message with a button that leads to the thing itself, even when its text is vague: a rounded
     * spot can be 35 blocks away, at the foot of the cliff where the chest stands.
     */
    static Component tracked(Type type, String msg, Location l) {
        String label = switch (type) {
            case METEOR -> "Meteoro";
            case TREASURE -> "Baú do tesouro";
            case MERCHANT -> "Mercador Viajante";
            case HORDE -> "Horda";
            case BOSS -> "Chefe da semana";
        };
        Color color = switch (type) {
            case METEOR -> Color.ORANGE;
            case TREASURE -> Color.YELLOW;
            case MERCHANT -> Color.LIME;
            case HORDE, BOSS -> Color.RED;
        };
        return WaypointTrackerService.withButton(msg, label, l, color);
    }

    // ---- scheduler ----------------------------------------------------------

    private void tick() {
        expireOld();
        if (Bukkit.getOnlinePlayers().isEmpty()) {
            store.saveIfDirty();
            return;
        }
        if (typeCfg(Type.BOSS).getBoolean("enabled", true)) {
            ensureWeeklyBoss();
        }
        int maxActive = cfg().getInt("max-active", 3);
        int running = activeIds(null).size() - activeIds(Type.BOSS).size();
        if (running < maxActive && ThreadLocalRandom.current().nextDouble() < cfg().getDouble("chance-per-check", 0.35)) {
            List<Type> pool = new ArrayList<>();
            for (Type t : List.of(Type.METEOR, Type.TREASURE, Type.MERCHANT, Type.HORDE)) {
                if (typeCfg(t).getBoolean("enabled", true)) {
                    pool.add(t);
                }
            }
            Collections.shuffle(pool);
            for (Type t : pool) {
                if (startEvent(t, null) != null) {
                    break;
                }
            }
        }
        store.saveIfDirty();
    }

    private void expireOld() {
        long now = System.currentTimeMillis();
        for (String id : new ArrayList<>(active().getKeys(false))) {
            long expires = active().getLong(id + ".expires", Long.MAX_VALUE);
            if (now < expires) {
                continue;
            }
            Type type = Type.valueOf(active().getString(id + ".type", "METEOR"));
            removeEventEntities(id);
            if (type == Type.HORDE) {
                tellTown(active().getString(id + ".town"), "§7A horda recuou para a floresta.");
            } else if (type == Type.MERCHANT) {
                broadcast("§7O Mercador Viajante seguiu viagem.");
            } else if (type == Type.BOSS) {
                broadcast("§7O chefe da semana escapou. Um novo virá.");
            }
            close(id);
        }
    }

    /** Admin/forced start. Returns a short description or null when it couldn't start. */
    public String startEvent(Type type, Player near) {
        return switch (type) {
            case METEOR -> startMeteor(near);
            case TREASURE -> startTreasure(near);
            case MERCHANT -> startMerchant();
            case HORDE -> startHorde(near);
            case BOSS -> spawnBoss(true);
        };
    }

    // ---- location helpers ---------------------------------------------------

    private Player randomOnline() {
        List<Player> list = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().getEnvironment() == World.Environment.NORMAL) {
                list.add(p);
            }
        }
        return list.isEmpty() ? null : list.get(ThreadLocalRandom.current().nextInt(list.size()));
    }

    /** Near the given/random online player, or the main world's spawn when nobody is online. */
    private Location anchorLocation(Player near) {
        Player p = near != null ? near : randomOnline();
        if (p != null) {
            return p.getLocation();
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0).getSpawnLocation();
    }

    private Location randomSurface(Location around, int minDist, int maxDist) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        CivsHook civs = plugin.getCivsHook();
        for (int i = 0; i < 16; i++) {
            double angle = r.nextDouble() * Math.PI * 2;
            double dist = minDist + r.nextDouble() * Math.max(1, maxDist - minDist);
            int x = around.getBlockX() + (int) (Math.cos(angle) * dist);
            int z = around.getBlockZ() + (int) (Math.sin(angle) * dist);
            Block top = around.getWorld().getHighestBlockAt(x, z);
            Material m = top.getType();
            if (top.isLiquid() || !m.isSolid() || m.name().endsWith("_LEAVES")) {
                continue;
            }
            Location loc = top.getLocation().add(0, 1, 0);
            if (civs != null && civs.isInTownOrRegion(loc)) {
                continue;
            }
            return loc;
        }
        return null;
    }

    // ---- meteor -------------------------------------------------------------

    private String startMeteor(Player near) {
        Location anchor = anchorLocation(near);
        if (anchor == null) {
            return null;
        }
        ConfigurationSection c = typeCfg(Type.METEOR);
        Location impact = randomSurface(anchor, c.getInt("min-distance", 150), c.getInt("max-distance", 400));
        if (impact == null) {
            return null;
        }
        World w = impact.getWorld();
        w.createExplosion(impact, (float) c.getDouble("crater-power", 3.0), false, true);
        Block core = w.getHighestBlockAt(impact).getRelative(BlockFace.UP);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<String> shell = c.getStringList("shell-blocks");
        if (shell.isEmpty()) {
            shell = List.of("MAGMA_BLOCK", "BLACKSTONE", "BLACKSTONE", "DIAMOND_ORE", "GOLD_ORE", "RAW_IRON_BLOCK",
                    "OBSIDIAN");
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = 0; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Block b = core.getRelative(dx, dy, dz);
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    if (dy == 1 && (dx != 0 && dz != 0)) {
                        continue;
                    }
                    Material m = Material.matchMaterial(shell.get(r.nextInt(shell.size())));
                    if (m != null && m.isBlock()) {
                        b.setType(m, false);
                    }
                }
            }
        }
        Material coreMat = Material.matchMaterial(c.getString("core-block", "ANCIENT_DEBRIS"));
        core.setType(coreMat != null && coreMat.isBlock() ? coreMat : Material.ANCIENT_DEBRIS, false);
        w.strikeLightningEffect(core.getLocation());
        w.playSound(core.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 4f, 0.5f);

        String id = newId(Type.METEOR);
        active().set(id + ".type", Type.METEOR.name());
        active().set(id + ".loc", fmt(core.getLocation()));
        active().set(id + ".expires", System.currentTimeMillis() + c.getLong("hours", 72) * HOUR_MS);
        store.markDirty();
        String msg = "§6☄ Um meteoro caiu " + hint(core.getLocation(), fuzz(Type.METEOR))
                + "§6! O núcleo tem minério raro. §7(/mundo)";
        broadcast(Type.METEOR, msg, core.getLocation());
        return msg;
    }

    // ---- treasure -----------------------------------------------------------

    private String startTreasure(Player near) {
        Location anchor = anchorLocation(near);
        if (anchor == null) {
            return null;
        }
        ConfigurationSection c = typeCfg(Type.TREASURE);
        Location spot = randomSurface(anchor, c.getInt("min-distance", 150), c.getInt("max-distance", 500));
        if (spot == null) {
            return null;
        }
        Block block = spot.getBlock();
        block.setType(Material.CHEST, false);
        if (block.getState() instanceof Chest chest) {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            List<String> loot = c.getStringList("loot");
            if (loot.isEmpty()) {
                loot = List.of("DIAMOND:3:0.8", "EMERALD:12:1.0", "GOLDEN_APPLE:2:0.7", "ENCHANTED_GOLDEN_APPLE:1:0.15",
                        "NAME_TAG:1:0.5", "EXPERIENCE_BOTTLE:16:0.8", "NETHERITE_SCRAP:1:0.25", "SADDLE:1:0.4");
            }
            for (String raw : loot) {
                String[] p = raw.split(":");
                double chance = p.length > 2 ? Double.parseDouble(p[2]) : 1.0;
                if (r.nextDouble() < chance) {
                    ItemStack stack = WorldRewards.parseItem(p[0] + ":" + (p.length > 1 ? p[1] : "1"), 1.0);
                    if (stack != null) {
                        chest.getBlockInventory().setItem(r.nextInt(27), stack);
                    }
                }
            }
        }
        String id = newId(Type.TREASURE);
        active().set(id + ".type", Type.TREASURE.name());
        active().set(id + ".loc", fmt(spot));
        active().set(id + ".expires", System.currentTimeMillis() + c.getLong("hours", 72) * HOUR_MS);
        store.markDirty();
        String msg = "§e✦ Um mapa rasgado aponta um baú do tesouro " + hint(spot, fuzz(Type.TREASURE))
                + "§e. Quem achar primeiro, leva.";
        broadcast(Type.TREASURE, msg, spot);
        return msg;
    }

    // ---- merchant -----------------------------------------------------------

    private String startMerchant() {
        if (!activeIds(Type.MERCHANT).isEmpty()) {
            return null;
        }
        ConfigurationSection c = typeCfg(Type.MERCHANT);
        Location base = null;
        String where = "no spawn";
        CivsHook civs = plugin.getCivsHook();
        List<CivsHook.TownSnapshot> towns = civs != null ? civs.listTowns() : List.of();
        if (!towns.isEmpty()) {
            CivsHook.TownSnapshot town = towns.get(ThreadLocalRandom.current().nextInt(towns.size()));
            base = town.center();
            where = "na vila " + town.name();
        }
        if (base == null) {
            World w = Bukkit.getWorlds().get(0);
            base = w.getSpawnLocation();
        }
        Location spot = base.getWorld().getHighestBlockAt(base).getLocation().add(0.5, 1, 0.5);
        WanderingTrader trader = (WanderingTrader) spot.getWorld().spawnEntity(spot, EntityType.WANDERING_TRADER);
        trader.customName(Component.text("§6Mercador Viajante"));
        trader.setCustomNameVisible(true);
        trader.setPersistent(true);
        trader.setRemoveWhenFarAway(false);
        trader.setDespawnDelay(0);
        trader.setRecipes(buildTrades(c));
        String id = newId(Type.MERCHANT);
        tag(trader, id);
        active().set(id + ".type", Type.MERCHANT.name());
        active().set(id + ".loc", fmt(spot));
        active().set(id + ".entities", List.of(trader.getUniqueId().toString()));
        active().set(id + ".expires", System.currentTimeMillis() + c.getLong("hours", 24) * HOUR_MS);
        store.markDirty();
        String msg = "§6⚖ Um Mercador Viajante chegou " + where + " §6com itens raros. Fica só por "
                + c.getLong("hours", 24) + "h.";
        broadcast(Type.MERCHANT, msg, spot);
        return msg;
    }

    private List<MerchantRecipe> buildTrades(ConfigurationSection c) {
        List<String> pool = new ArrayList<>(c.getStringList("trades"));
        if (pool.isEmpty()) {
            pool = new ArrayList<>(List.of(
                    "ENCHANTED_BOOK@mending:1=24", "ENCHANTED_BOOK@unbreaking:1=12", "TOTEM_OF_UNDYING:1=20",
                    "ENCHANTED_GOLDEN_APPLE:1=32", "HEART_OF_THE_SEA:1=16", "TRIDENT:1=28",
                    "NETHERITE_UPGRADE_SMITHING_TEMPLATE:1=30", "MUSIC_DISC_PIGSTEP:1=10", "NAME_TAG:2=4",
                    "SADDLE:1=6", "SHULKER_SHELL:2=18", "ELYTRA:1=64"));
        }
        Collections.shuffle(pool);
        int count = Math.min(pool.size(), c.getInt("trades-per-visit", 5));
        List<MerchantRecipe> out = new ArrayList<>();
        for (String raw : pool.subList(0, count)) {
            try {
                String[] sides = raw.split("=");
                int price = Integer.parseInt(sides[1].trim());
                String[] item = sides[0].split(":");
                String[] matEnch = item[0].split("@");
                Material mat = Material.matchMaterial(matEnch[0].trim());
                if (mat == null) {
                    continue;
                }
                ItemStack result = new ItemStack(mat, item.length > 1 ? Integer.parseInt(item[1].trim()) : 1);
                if (matEnch.length > 1 && result.getItemMeta() instanceof EnchantmentStorageMeta meta) {
                    Enchantment ench = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(matEnch[1].trim()));
                    if (ench == null) {
                        continue;
                    }
                    meta.addStoredEnchant(ench, ench.getMaxLevel(), true);
                    result.setItemMeta(meta);
                }
                MerchantRecipe recipe = new MerchantRecipe(result, c.getInt("max-uses", 2));
                recipe.addIngredient(new ItemStack(Material.EMERALD, Math.min(64, Math.max(1, price))));
                out.add(recipe);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Troca inválida do mercador: " + raw);
            }
        }
        out.addAll(plugin.getFoodService().merchantTrades());
        return out;
    }

    // ---- horde --------------------------------------------------------------

    private String startHorde(Player forced) {
        CivsHook civs = plugin.getCivsHook();
        if (civs == null) {
            return null;
        }
        ConfigurationSection c = typeCfg(Type.HORDE);
        long cooldown = c.getLong("town-cooldown-hours", 24) * HOUR_MS;
        List<CivsHook.TownSnapshot> candidates = new ArrayList<>();
        Map<String, List<Player>> defenders = new HashMap<>();
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            if (!activeIdsForTown(town.name()).isEmpty()) {
                continue;
            }
            long last = store.data().getLong("events.horde-last." + town.name(), 0);
            if (forced == null && System.currentTimeMillis() - last < cooldown) {
                continue;
            }
            List<Player> here = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (town.members().contains(p.getUniqueId()) && p.getWorld().equals(town.center().getWorld())
                        && p.getLocation().distance(town.center()) <= town.radius() + 48) {
                    here.add(p);
                }
            }
            if (forced != null && !here.contains(forced)) {
                continue;
            }
            if (!here.isEmpty()) {
                candidates.add(town);
                defenders.put(town.name(), here);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        CivsHook.TownSnapshot town = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        int size = c.getInt("base-size", 5) + c.getInt("per-defender", 3) * defenders.get(town.name()).size()
                + c.getInt("per-town-rank", 3) * Math.max(0, CivsHook.townRank(civs.townType(town.name())));
        List<String> types = c.getStringList("mobs");
        if (types.isEmpty()) {
            types = List.of("ZOMBIE", "ZOMBIE", "SKELETON", "PILLAGER", "VINDICATOR", "SPIDER");
        }
        String id = newId(Type.HORDE);
        List<String> uuids = new ArrayList<>();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < size; i++) {
            double angle = r.nextDouble() * Math.PI * 2;
            double dist = town.radius() + 6 + r.nextInt(8);
            double[] off = aroundSquare(angle, dist);
            Location at = town.center().clone().add(off[0], 0, off[1]);
            at = at.getWorld().getHighestBlockAt(at).getLocation().add(0.5, 1, 0.5);
            EntityType et;
            try {
                et = EntityType.valueOf(types.get(r.nextInt(types.size())).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                et = EntityType.ZOMBIE;
            }
            Entity e = at.getWorld().spawnEntity(at, et);
            if (!e.isValid()) {
                continue; // refused: nobody could kill it, and the horde would never be over
            }
            if (e instanceof LivingEntity le) {
                le.setRemoveWhenFarAway(false);
                le.setPersistent(true);
                if (le.getEquipment() != null) {
                    le.getEquipment().setHelmet(new ItemStack(Material.LEATHER_HELMET));
                    le.getEquipment().setDropChance(EquipmentSlot.HEAD, 0f);
                }
                if (le instanceof Mob mob) {
                    List<Player> d = defenders.get(town.name());
                    mob.setTarget(d.get(r.nextInt(d.size())));
                }
            }
            tag(e, id);
            uuids.add(e.getUniqueId().toString());
        }
        if (uuids.isEmpty()) {
            return null;
        }
        active().set(id + ".type", Type.HORDE.name());
        active().set(id + ".town", town.name());
        active().set(id + ".loc", fmt(town.center()));
        active().set(id + ".entities", uuids);
        active().set(id + ".expires", System.currentTimeMillis() + c.getLong("minutes", 15) * 60_000L);
        store.data().set("events.horde-last." + town.name(), System.currentTimeMillis());
        store.markDirty();
        for (Player p : defenders.get(town.name())) {
            p.showTitle(Title.title(Component.text("§cHorda!"), Component.text("§7Defenda " + town.name())));
            p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 1f, 1f);
        }
        String msg = "§c⚔ Uma horda de " + uuids.size() + " monstros ataca a vila " + town.name() + "!";
        broadcast(Type.HORDE, msg, town.center());
        return msg;
    }

    /** A town is a square where Civs lets no monster appear, so a circle would lose the ones at its corners. */
    static double[] aroundSquare(double angle, double side) {
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        double scale = side / Math.max(Math.abs(cos), Math.abs(sin));
        return new double[]{cos * scale, sin * scale};
    }

    private List<String> activeIdsForTown(String town) {
        List<String> out = new ArrayList<>();
        for (String id : activeIds(Type.HORDE)) {
            if (town.equals(active().getString(id + ".town"))) {
                out.add(id);
            }
        }
        return out;
    }

    // ---- boss ---------------------------------------------------------------

    private long weekIndex() {
        return System.currentTimeMillis() / WEEK_MS;
    }

    private void ensureWeeklyBoss() {
        long week = weekIndex();
        List<String> bosses = activeIds(Type.BOSS);
        for (String id : bosses) {
            if (active().getLong(id + ".week", week) < week) {
                removeEventEntities(id);
                broadcast("§7O chefe da semana passada escapou.");
                close(id);
            }
        }
        if (activeIds(Type.BOSS).isEmpty() && store.data().getLong("events.boss-week", -1) < week) {
            spawnBoss(false);
        }
    }

    private String spawnBoss(boolean forced) {
        if (!activeIds(Type.BOSS).isEmpty()) {
            return forced ? null : null;
        }
        ConfigurationSection c = typeCfg(Type.BOSS);
        World w = Bukkit.getWorlds().get(0);
        Location home = parse(c.getString("location", ""));
        if (home == null) {
            home = randomSurface(w.getSpawnLocation(), c.getInt("min-distance", 250), c.getInt("max-distance", 600));
        }
        if (home == null) {
            return null;
        }
        EntityType type;
        try {
            type = EntityType.valueOf(c.getString("entity", "WITHER_SKELETON").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            type = EntityType.WITHER_SKELETON;
        }
        Entity e = w.spawnEntity(home.clone().add(0.5, 0, 0.5), type);
        if (!(e instanceof LivingEntity boss)) {
            e.remove();
            return null;
        }
        String name = c.getString("name", "§4☠ Rei Ossudo");
        boss.customName(Component.text(name));
        boss.setCustomNameVisible(true);
        boss.setPersistent(true);
        boss.setRemoveWhenFarAway(false);
        int fallen = store.data().getInt("events.boss-kills", 0);
        setAttr(boss, Attribute.MAX_HEALTH, c.getDouble("health", 800));
        boss.setHealth(Math.min(c.getDouble("health", 800), attrValue(boss, Attribute.MAX_HEALTH)));
        // The game stops at 1024 of health, so a boss that comes back takes less from each blow instead.
        boss.getPersistentDataContainer().set(toughKey, PersistentDataType.DOUBLE,
                growth(fallen, c.getDouble("toughness-per-kill", 0.15), c.getDouble("max-toughness", 2.5)));
        setAttr(boss, Attribute.SCALE, c.getDouble("scale", 2.0));
        setAttr(boss, Attribute.ATTACK_DAMAGE, c.getDouble("damage", 14)
                * growth(fallen, c.getDouble("damage-per-kill", 0.05), c.getDouble("max-damage-growth", 1.5)));
        setAttr(boss, Attribute.KNOCKBACK_RESISTANCE, 0.8);
        if (boss.getEquipment() != null) {
            boss.getEquipment().setItemInMainHand(new ItemStack(Material.NETHERITE_SWORD));
            boss.getEquipment().setHelmet(new ItemStack(Material.NETHERITE_HELMET));
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                try {
                    boss.getEquipment().setDropChance(slot, 0f);
                } catch (IllegalArgumentException ignored) {
                    // body/saddle slots aren't valid for every mob
                }
            }
        }
        String id = newId(Type.BOSS);
        tag(boss, id);
        active().set(id + ".type", Type.BOSS.name());
        active().set(id + ".loc", fmt(home));
        active().set(id + ".week", weekIndex());
        active().set(id + ".entities", List.of(boss.getUniqueId().toString()));
        active().set(id + ".expires", (weekIndex() + 1) * WEEK_MS);
        store.data().set("events.boss-week", weekIndex());
        store.markDirty();
        String msg = "§4☠ O chefe da semana, " + name + "§4, despertou " + hint(home, 0)
                + "§4. A vida dele não regenera: cada golpe conta, no seu horário."
                + (fallen > 0 ? " §7Já caiu " + fallen + (fallen == 1 ? " vez" : " vezes") + " e volta mais forte." : "");
        broadcast(Type.BOSS, msg, home);
        return msg;
    }

    /** How many times stronger the boss is after it fell this often. */
    static double growth(int fallen, double each, double most) {
        return Math.max(1, Math.min(most, 1 + Math.max(0, fallen) * each));
    }

    /** Weekly bosses that members of this town helped to defeat, one for each fight. */
    public int bossesDefeated(String town) {
        return store.data().getInt("events.town-bosses." + town, 0);
    }

    private void countBoss(String id) {
        ConfigurationSection damage = active().getConfigurationSection(id + ".damage");
        CivsHook civs = plugin.getCivsHook();
        store.data().set("events.boss-kills", store.data().getInt("events.boss-kills", 0) + 1);
        if (damage == null || civs == null) {
            return;
        }
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            if (town.members().stream().anyMatch(m -> damage.contains(m.toString()))) {
                store.data().set("events.town-bosses." + town.name(), bossesDefeated(town.name()) + 1);
            }
        }
    }

    /** What a monster of an event is worth as hunting, or 0 when it belongs to none. */
    public int huntWorth(Entity e) {
        String id = eventIdOf(e);
        return id == null ? 0 : id.startsWith("boss-") ? typeCfg(Type.BOSS).getInt("hunt", 25)
                : id.startsWith("horde-") ? typeCfg(Type.HORDE).getInt("hunt", 2) : 0;
    }

    private static void setAttr(LivingEntity e, Attribute attribute, double value) {
        AttributeInstance inst = e.getAttribute(attribute);
        if (inst != null) {
            inst.setBaseValue(value);
        }
    }

    private static double attrValue(LivingEntity e, Attribute attribute) {
        AttributeInstance inst = e.getAttribute(attribute);
        return inst != null ? inst.getValue() : e.getHealth();
    }

    private String eventIdOf(Entity e) {
        return e.getPersistentDataContainer().get(eventKey, PersistentDataType.STRING);
    }

    private void tag(Entity e, String id) {
        e.getPersistentDataContainer().set(eventKey, PersistentDataType.STRING, id);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBossRegain(EntityRegainHealthEvent event) {
        String id = eventIdOf(event.getEntity());
        if (id != null && id.startsWith("boss-")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBossDamaged(EntityDamageEvent event) {
        double tough = event.getEntity().getPersistentDataContainer()
                .getOrDefault(toughKey, PersistentDataType.DOUBLE, 1.0);
        if (tough > 1) {
            event.setDamage(event.getDamage() / tough);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEventMobDamaged(EntityDamageByEntityEvent event) {
        String id = eventIdOf(event.getEntity());
        if (id == null || !(event.getEntity() instanceof LivingEntity le)) {
            return;
        }
        Player attacker = resolvePlayer(event.getDamager());
        if (attacker == null || !active().contains(id)) {
            return;
        }
        double dealt = Math.min(event.getFinalDamage(), le.getHealth());
        String path = id + ".damage." + attacker.getUniqueId();
        active().set(path, active().getDouble(path, 0) + dealt);
        store.markDirty();
        if (id.startsWith("boss-")) {
            double max = attrValue(le, Attribute.MAX_HEALTH);
            plugin.getHeartStackService().notice(attacker,
                    (int) Math.max(0, le.getHealth() - dealt) + "/" + (int) max);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEventMobDeath(EntityDeathEvent event) {
        String id = eventIdOf(event.getEntity());
        if (id == null || !active().contains(id)) {
            return;
        }
        Type type = Type.valueOf(active().getString(id + ".type"));
        List<String> remaining = new ArrayList<>(active().getStringList(id + ".entities"));
        remaining.remove(event.getEntity().getUniqueId().toString());
        active().set(id + ".entities", remaining);
        store.markDirty();
        if (type == Type.HORDE && remaining.isEmpty()) {
            String town = active().getString(id + ".town");
            payContributors(id, Type.HORDE, town, false);
            ConfigurationSection hordeReward = WorldRewards.section(plugin.getConfig(), "world-life.events.horde.reward");
            double bank = hordeReward != null ? hordeReward.getDouble("town-bank", 0) : 0;
            CivsHook civs = plugin.getCivsHook();
            if (bank > 0 && civs != null && civs.depositTownBank(town, bank)) {
                tellTown(town, "§6+" + (long) bank + " no banco da vila.");
            }
            tellTown(town, "§a✔ A horda foi derrotada! A vila " + town + " está a salvo.");
            close(id);
        } else if (type == Type.BOSS) {
            countBoss(id);
            payContributors(id, Type.BOSS, null, true);
            broadcast("§a✔ O chefe da semana caiu! Todos que ajudaram recebem sua parte.");
            close(id);
        }
        store.saveIfDirty();
    }

    private void payContributors(String id, Type type, String town, boolean proportional) {
        ConfigurationSection dmg = active().getConfigurationSection(id + ".damage");
        if (dmg == null) {
            return;
        }
        double top = 0;
        for (String k : dmg.getKeys(false)) {
            top = Math.max(top, dmg.getDouble(k));
        }
        for (String k : dmg.getKeys(false)) {
            double share = proportional && top > 0 ? Math.max(0.25, dmg.getDouble(k) / top) : 1.0;
            UUID uuid = UUID.fromString(k);
            // Town bank is paid once below for hordes; for other events it goes to the helper's own town.
            String playerTown = type == Type.HORDE ? null : firstTownOf(uuid);
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                rewards.grant(p, WorldRewards.section(plugin.getConfig(), "world-life.events." + key(type) + ".reward"),
                        share, playerTown);
                plugin.getFoodService().grantEventDrops(p, key(type));
                plugin.getQuestManager().handleWorldEvent(p, key(type));
            } else {
                queuePending(uuid, key(type), share, playerTown);
            }
        }
    }

    private String firstTownOf(UUID uuid) {
        CivsHook civs = plugin.getCivsHook();
        if (civs == null) {
            return null;
        }
        for (CivsHook.TownSnapshot t : civs.listTowns()) {
            if (t.members().contains(uuid)) {
                return t.name();
            }
        }
        return null;
    }

    // ---- meteor / treasure completion ----------------------------------------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        String here = fmt(event.getBlock().getLocation());
        for (String id : activeIds(Type.TREASURE)) {
            if (here.equals(active().getString(id + ".loc"))) {
                foundTreasure(id, event.getPlayer()); // broken instead of opened: the loot drops all the same
                return;
            }
        }
        for (String id : activeIds(Type.METEOR)) {
            if (here.equals(active().getString(id + ".loc"))) {
                Player p = event.getPlayer();
                rewards.grant(p, WorldRewards.section(plugin.getConfig(), "world-life.events.meteor.reward"),
                        1.0, firstTownOf(p.getUniqueId()));
                broadcast("§6☄ " + p.getName() + " extraiu o núcleo do meteoro!");
                plugin.getQuestManager().handleWorldEvent(p, key(Type.METEOR));
                close(id);
                store.saveIfDirty();
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (!(event.getInventory().getHolder() instanceof Chest chest) || !(event.getPlayer() instanceof Player p)) {
            return;
        }
        String here = fmt(chest.getLocation());
        for (String id : activeIds(Type.TREASURE)) {
            if (here.equals(active().getString(id + ".loc"))) {
                foundTreasure(id, p);
                return;
            }
        }
    }

    private void foundTreasure(String id, Player p) {
        rewards.grant(p, WorldRewards.section(plugin.getConfig(), "world-life.events.treasure.reward"),
                1.0, firstTownOf(p.getUniqueId()));
        broadcast("§e✦ " + p.getName() + " encontrou o baú do tesouro!");
        plugin.getQuestManager().handleWorldEvent(p, key(Type.TREASURE));
        close(id);
        store.saveIfDirty();
    }

    // ---- entities lifecycle ------------------------------------------------------

    private void removeEventEntities(String id) {
        for (String raw : active().getStringList(id + ".entities")) {
            Entity e = Bukkit.getEntity(UUID.fromString(raw));
            if (e != null) {
                e.remove();
            }
        }
    }

    /** Removes leftovers of finished events when their chunk loads again. */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            String id = eventIdOf(e);
            if (id != null && !active().contains(id)) {
                e.remove();
            }
        }
    }

    /** Keeps the boss near home and refreshes horde targets. */
    private void fastTick() {
        expireOld();
        for (String id : activeIds(Type.BOSS)) {
            Location home = parse(active().getString(id + ".loc"));
            for (String raw : active().getStringList(id + ".entities")) {
                Entity e = Bukkit.getEntity(UUID.fromString(raw));
                if (e != null && home != null && e.getWorld().equals(home.getWorld())
                        && e.getLocation().distanceSquared(home) > 24 * 24) {
                    e.teleport(home.clone().add(0.5, 0, 0.5));
                }
            }
        }
    }

    // ---- pending rewards & join info ------------------------------------------------

    private void queuePending(UUID uuid, String rewardKey, double share, String town) {
        String base = "pending." + uuid;
        List<String> list = new ArrayList<>(store.data().getStringList(base));
        list.add(rewardKey + "|" + share + "|" + (town == null ? "" : town));
        store.data().set(base, list);
        store.markDirty();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!enabled) {
            return;
        }
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            String base = "pending." + p.getUniqueId();
            List<String> pending = store.data().getStringList(base);
            if (!pending.isEmpty()) {
                p.sendMessage("§6Enquanto você estava fora, um evento que você ajudou terminou:");
                for (String raw : pending) {
                    String[] parts = raw.split("\\|", -1);
                    Type t = parseType(parts[0]);
                    if (t != null) {
                        rewards.grant(p, WorldRewards.section(plugin.getConfig(), "world-life.events." + key(t) + ".reward"),
                                Double.parseDouble(parts[1]), parts[2].isEmpty() ? null : parts[2]);
                        plugin.getFoodService().grantEventDrops(p, key(t));
                        plugin.getQuestManager().handleWorldEvent(p, key(t));
                    }
                }
                store.data().set(base, null);
                store.markDirty();
                store.saveIfDirty();
            }
            for (Component line : describeActive()) {
                p.sendMessage(line);
            }
        }, 80L);
    }

    public record EventNotice(Type type, String title, String detail, Location at) {
    }

    /** Active world events in a lightweight form for the hub notices tab. */
    public List<EventNotice> activeNotices() {
        List<EventNotice> out = new ArrayList<>();
        for (String id : active().getKeys(false)) {
            String rawType = active().getString(id + ".type");
            if (rawType == null) {
                continue;
            }
            Type t;
            try {
                t = Type.valueOf(rawType);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            Location l = parse(active().getString(id + ".loc"));
            if (l == null) {
                continue;
            }
            long hoursLeft = Math.max(0, (active().getLong(id + ".expires") - System.currentTimeMillis()) / HOUR_MS);
            String title = switch (t) {
                case METEOR -> "Meteoro";
                case TREASURE -> "Baú do tesouro";
                case MERCHANT -> "Mercador Viajante";
                case HORDE -> "Horda em " + active().getString(id + ".town");
                case BOSS -> "Chefe da semana";
            };
            String detail = switch (t) {
                case METEOR, TREASURE -> hint(l, fuzz(t)) + " (" + hoursLeft + "h restantes)";
                case MERCHANT -> hint(l, 0) + " (" + hoursLeft + "h restantes)";
                case HORDE -> "Defenda a vila agora!";
                case BOSS -> hint(l, 0) + " (até o fim da semana)";
            };
            out.add(new EventNotice(t, title, detail, l));
        }
        return out;
    }

    /** One line for each event, with its [Rastrear] button. */
    public List<Component> describeActive() {
        List<Component> out = new ArrayList<>();
        for (String id : active().getKeys(false)) {
            String rawType = active().getString(id + ".type");
            if (rawType == null) {
                continue;
            }
            Type t;
            try {
                t = Type.valueOf(rawType);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            Location l = parse(active().getString(id + ".loc"));
            if (l == null) {
                continue;
            }
            long hoursLeft = Math.max(0, (active().getLong(id + ".expires") - System.currentTimeMillis()) / HOUR_MS);
            String line = switch (t) {
                case METEOR -> "§6☄ Meteoro " + hint(l, fuzz(t)) + " §7(" + hoursLeft + "h)";
                case TREASURE -> "§e✦ Baú do tesouro " + hint(l, fuzz(t))
                        + " §7(" + hoursLeft + "h)";
                case MERCHANT -> "§6⚖ Mercador Viajante " + hint(l, 0) + " §7(" + hoursLeft + "h)";
                case HORDE -> "§c⚔ Horda atacando " + active().getString(id + ".town");
                case BOSS -> "§4☠ Chefe da semana " + hint(l, 0) + " §7(até o fim da semana)";
            };
            out.add(tracked(t, line, l));
        }
        return out;
    }

    // ---- messaging ---------------------------------------------------------------

    private void broadcast(Type type, String msg, Location where) {
        broadcast(msg, tracked(type, msg, where));
    }

    private void broadcast(String msg) {
        broadcast(msg, LegacyComponentSerializer.legacySection().deserialize(msg));
    }

    private void broadcast(String msg, Component shown) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendMessage(shown);
        }
        plugin.getLogger().info("[mundo] " + msg.replaceAll("§.", ""));
    }

    private void tellTown(String town, String msg) {
        CivsHook civs = plugin.getCivsHook();
        if (civs == null || town == null) {
            return;
        }
        Set<UUID> members = new HashSet<>();
        for (CivsHook.TownSnapshot t : civs.listTowns()) {
            if (t.name().equals(town)) {
                members.addAll(t.members());
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (members.contains(p.getUniqueId())) {
                p.sendMessage(msg);
            }
        }
    }

    static Player resolvePlayer(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        ProjectileSource src = null;
        if (damager instanceof Projectile proj) {
            src = proj.getShooter();
        } else if (damager instanceof AreaEffectCloud cloud) {
            src = cloud.getSource();
        }
        return src instanceof Player p ? p : null;
    }
}
