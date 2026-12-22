package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Fights under the training houses: waves of monsters where nobody dies or loses anything. */
final class ObraArena implements Listener {

    /** Daily record of who already got the prize. */
    static final String PRIZE = "torneio";
    private static final int REACH = 20;
    private static final int RING = 7;
    private static final int BREAK = 5;
    /** Seconds after which whoever is stuck somewhere comes back to the middle. */
    private static final int LOST = 45;

    private static final class Fight {
        final String town;
        final Location middle;
        final String title;
        final List<ConfigurationSection> waves;
        /** Who fights, and where each one came from. */
        final Map<UUID, Location> fighters = new LinkedHashMap<>();
        final Set<LivingEntity> monsters = new HashSet<>();
        int wave;          // waves that already began
        int clock;         // seconds until the next one, or since the last one began
        boolean fighting;
        boolean over;

        Fight(String town, Location middle, String title, List<ConfigurationSection> waves) {
            this.town = town;
            this.middle = middle;
            this.title = title;
            this.waves = waves;
        }

        boolean holds(Location at) {
            return at.getWorld().equals(middle.getWorld()) && at.distanceSquared(middle) < REACH * REACH;
        }
    }

    private final RpgServerPlugin plugin;
    private final ObraService service;
    /** Marks the monsters, so that they never leave drops or count as hunts. */
    private final NamespacedKey monsterKey;
    /** "x,y,z,yaw" to go back to, in case the server stops in the middle of a fight. */
    private final NamespacedKey backKey;
    private final Map<Location, Fight> fights = new HashMap<>();
    private BukkitTask task;

    ObraArena(RpgServerPlugin plugin, ObraService service) {
        this.plugin = plugin;
        this.service = service;
        this.monsterKey = new NamespacedKey(plugin, "obra_arena");
        this.backKey = new NamespacedKey(plugin, "obra_arena_back");
    }

    boolean owns(Entity entity) {
        return entity.getPersistentDataContainer().has(monsterKey, PersistentDataType.BYTE);
    }

    void stop() {
        List.copyOf(fights.values()).forEach(this::close);
    }

    private Fight fightOf(Player player) {
        return fights.isEmpty() ? null : fights.values().stream()
                .filter(f -> f.fighters.containsKey(player.getUniqueId())).findFirst().orElse(null);
    }

    /** The waves of each training house, from its own section. */
    private static List<ConfigurationSection> waves(ConfigurationSection event) {
        List<ConfigurationSection> out = new ArrayList<>();
        event.getMapList("waves").forEach(raw -> out.add(new MemoryConfiguration().createSection("w", raw)));
        return out;
    }

    /** Takes the player down to the arena. Returns why not, or null. */
    String enter(Player player, Person host) {
        Location middle = service.arenaOf(host);
        ConfigurationSection event = ObraDefinition.section(service.config(), "arena." + host.place());
        if (middle == null || waves(event).isEmpty() || fightOf(player) != null) {
            return "A arena ainda está fechada.";
        }
        Fight fight = fights.computeIfAbsent(middle, k -> new Fight(host.town(), middle, event.getString("title"),
                waves(event)));
        if (fight.wave > 0) {
            return "Já tem gente lutando lá dentro. Espere só um pouco!";
        }
        if (fight.fighters.isEmpty()) {
            fight.clock = service.config().getInt("arena.wait", 15);
        }
        Location back = player.getLocation();
        player.leaveVehicle();
        if (!player.teleport(middle)) {
            return "Não consegui levar você até lá.";
        }
        fight.fighters.put(player.getUniqueId(), back);
        player.getPersistentDataContainer().set(backKey, PersistentDataType.STRING, String.format(Locale.ROOT,
                "%s,%.2f,%.2f,%.2f,%.0f", back.getWorld().getName(), back.getX(), back.getY(), back.getZ(),
                back.getYaw()));
        title(player, "§6" + fight.title, "§fQuem cair sai sem perder nada");
        if (fight.fighters.size() == 1) {
            for (Player other : middle.getWorld().getPlayers()) {
                if (other != player && other.getLocation().distanceSquared(back) < 100 * 100) {
                    other.sendMessage("§6⚔ " + player.getName() + " vai lutar: " + fight.title + "! §fFale com "
                            + host.name() + " nos próximos " + fight.clock + " segundos para ir junto.");
                }
            }
        }
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, () -> List.copyOf(fights.values()).forEach(this::tick),
                    20L, 20L);
        }
        return null;
    }

    private static void title(Player player, String title, String subtitle) {
        player.showTitle(Title.title(Component.text(title), Component.text(subtitle)));
    }

    private List<Player> players(Fight fight) {
        return fight.fighters.keySet().stream().map(Bukkit::getPlayer).filter(p -> p != null).toList();
    }

    // ---- waves --------------------------------------------------------------

    private void tick(Fight fight) {
        for (Player player : players(fight)) {
            if (!fight.holds(player.getLocation())) { // left on their own, with a command for example
                forget(fight, player);
            }
        }
        if (players(fight).isEmpty()) {
            close(fight);
            return;
        }
        List<ConfigurationSection> waves = fight.waves;
        if (!fight.fighting) {
            if (--fight.clock > 0) {
                players(fight).forEach(p -> plugin.getHudMessageService().show(p, Component.text(fight.over ? "§6Voltando em "
                        + fight.clock : "§e" + waves.get(fight.wave).getString("name") + " em " + fight.clock)));
            } else if (fight.over) {
                close(fight);
            } else {
                begin(fight, waves.get(fight.wave++));
            }
            return;
        }
        fight.clock++;
        fight.monsters.removeIf(m -> !m.isValid());
        if (fight.monsters.isEmpty()) {
            fight.fighting = false;
            fight.clock = BREAK;
            fight.over = fight.wave >= waves.size();
            for (Player player : players(fight)) {
                if (fight.over) {
                    win(fight, player);
                } else {
                    player.heal(player.getAttribute(Attribute.MAX_HEALTH).getValue() / 4);
                    title(player, "", "§aOnda " + fight.wave + " vencida");
                    player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.5f);
                }
            }
            return;
        }
        for (LivingEntity monster : fight.monsters) {
            if (!fight.holds(monster.getLocation()) || fight.clock % LOST == 0) {
                monster.teleport(fight.middle);
                monster.setGlowing(true);
            }
            if (monster instanceof Mob mob && !(mob.getTarget() instanceof Player)) {
                players(fight).stream().min((a, b) -> Double.compare(a.getLocation().distanceSquared(mob.getLocation()),
                        b.getLocation().distanceSquared(mob.getLocation()))).ifPresent(mob::setTarget);
            }
        }
        String status = "§6" + waves.get(fight.wave - 1).getString("name") + " §7• §fonda " + fight.wave + "/"
                + waves.size() + " §7• §c" + fight.monsters.size() + (fight.monsters.size() == 1 ? " inimigo"
                : " inimigos");
        players(fight).forEach(p -> plugin.getHudMessageService().show(p, Component.text(status)));
    }

    private void begin(Fight fight, ConfigurationSection wave) {
        int friends = players(fight).size() - 1;
        List<ConfigurationSection> squad = new ArrayList<>();
        for (Map<?, ?> raw : wave.getMapList("mobs")) {
            ConfigurationSection c = new MemoryConfiguration().createSection("m", raw);
            int amount = c.getInt("amount", 1);
            if (amount == 1) { // one strong enemy gets stronger instead of coming twice
                c.set("health", c.getDouble("health", 20) * (1 + 0.7 * friends));
            } else {
                amount += Math.round(amount * 0.6f * friends);
            }
            for (int i = 0; i < amount; i++) {
                squad.add(c);
            }
        }
        for (int i = 0; i < squad.size(); i++) {
            double angle = 2 * Math.PI * i / squad.size();
            Location at = fight.middle.clone().add(Math.cos(angle) * RING, 0, Math.sin(angle) * RING);
            LivingEntity monster = spawn(at.setDirection(fight.middle.toVector().subtract(at.toVector())), squad.get(i));
            if (monster != null) {
                fight.monsters.add(monster);
            }
        }
        fight.fighting = true;
        fight.clock = 0;
        for (Player player : players(fight)) {
            title(player, "§c" + wave.getString("name"), "§fOnda " + fight.wave);
            player.playSound(player.getLocation(), Sound.EVENT_RAID_HORN, 1f, 1f);
        }
    }

    private LivingEntity spawn(Location at, ConfigurationSection c) {
        Class<? extends Entity> type;
        try {
            type = EntityType.valueOf(c.getString("type", "ZOMBIE").toUpperCase(Locale.ROOT)).getEntityClass();
        } catch (IllegalArgumentException e) {
            type = null;
        }
        if (type == null || !Mob.class.isAssignableFrom(type)) {
            plugin.getLogger().warning("obras.yml: monstro inválido na arena: " + c.getString("type"));
            return null;
        }
        // towns that forbid monsters still let the ones of a spawner in
        Mob mob = at.getWorld().spawn(at, type.asSubclass(Mob.class), m -> dress(m, c), SpawnReason.SPAWNER);
        return mob.isValid() ? mob : null;
    }

    private void dress(Mob mob, ConfigurationSection c) {
        mob.getPersistentDataContainer().set(monsterKey, PersistentDataType.BYTE, (byte) 1);
        mob.setPersistent(false);
        mob.setRemoveWhenFarAway(false);
        mob.setCanPickupItems(false);
        if (mob instanceof Ageable a) {
            a.setAdult();
        }
        mob.customName(Component.text("§c" + c.getString("name", "")));
        mob.setCustomNameVisible(true);
        attribute(mob, Attribute.SCALE, c.getDouble("scale", 0));
        attribute(mob, Attribute.ATTACK_DAMAGE, c.getDouble("damage", 0));
        attribute(mob, Attribute.MOVEMENT_SPEED, c.getDouble("speed", 0));
        attribute(mob, Attribute.FOLLOW_RANGE, REACH * 2);
        attribute(mob, Attribute.MAX_HEALTH, c.getDouble("health", 0));
        mob.setHealth(mob.getAttribute(Attribute.MAX_HEALTH).getValue());
        EntityEquipment worn = mob.getEquipment();
        worn.setHelmet(ObraPeople.piece(c.getString("head", ""), Material.LEATHER_HELMET));
        worn.setChestplate(ObraPeople.piece(c.getString("body", ""), Material.LEATHER_CHESTPLATE));
        worn.setLeggings(ObraPeople.piece(c.getString("legs", ""), Material.LEATHER_LEGGINGS));
        worn.setBoots(ObraPeople.piece(c.getString("feet", ""), Material.LEATHER_BOOTS));
        if (c.isString("hand")) {
            worn.setItemInMainHand(ObraPeople.piece(c.getString("hand"), Material.STICK));
        }
        for (EquipmentSlot slot : List.of(EquipmentSlot.HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            worn.setDropChance(slot, 0f);
        }
    }

    private static void attribute(LivingEntity one, Attribute attribute, double value) {
        AttributeInstance a = one.getAttribute(attribute);
        if (a != null && value > 0) {
            a.setBaseValue(value);
        }
    }

    // ---- ends ---------------------------------------------------------------

    private void win(Fight fight, Player player) {
        title(player, "§6★ Vitória! ★", "§f" + fight.title);
        Firework rocket = player.getWorld().spawn(fight.middle, Firework.class);
        var meta = rocket.getFireworkMeta();
        meta.addEffect(FireworkEffect.builder().withColor(Color.ORANGE, Color.YELLOW)
                .with(FireworkEffect.Type.STAR).build());
        rocket.setFireworkMeta(meta);
        rocket.detonate();
        service.folk().champion(player, fight.town);
    }

    private void forget(Fight fight, Player player) {
        fight.fighters.remove(player.getUniqueId());
        player.getPersistentDataContainer().remove(backKey);
    }

    private void leave(Fight fight, Player player) {
        Location back = fight.fighters.get(player.getUniqueId());
        forget(fight, player);
        player.teleport(back);
    }

    private void close(Fight fight) {
        players(fight).forEach(p -> leave(fight, p));
        fight.monsters.forEach(Entity::remove);
        fights.remove(fight.middle);
        if (fights.isEmpty() && task != null) {
            task.cancel();
            task = null;
        }
    }

    /** The blow that would kill sends the player back upstairs instead. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent event) {
        Fight fight = event.getEntity() instanceof Player player ? fightOf(player) : null;
        if (fight == null) {
            return;
        }
        Player player = (Player) event.getEntity();
        if (!fight.fighting) {
            event.setCancelled(true);
        } else if (event.getFinalDamage() >= player.getHealth()) {
            event.setCancelled(true);
            player.setHealth(player.getAttribute(Attribute.MAX_HEALTH).getValue());
            player.setFireTicks(0);
            player.setFallDistance(0);
            List.of(PotionEffectType.WITHER, PotionEffectType.POISON, PotionEffectType.SLOWNESS)
                    .forEach(player::removePotionEffect);
            int wave = fight.wave;
            leave(fight, player);
            title(player, "§cVocê caiu na onda " + wave, "§fSem perdas. Tente outra vez!");
        }
    }

    /** Friends do not hurt each other down there, and neither do the monsters. */
    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        Entity by = event.getDamager() instanceof Projectile p && p.getShooter() instanceof Entity shooter ? shooter
                : event.getDamager();
        if (owns(event.getEntity()) && owns(by) || event.getEntity() instanceof Player hurt && by instanceof Player
                && fightOf(hurt) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMonsterDeath(EntityDeathEvent event) {
        if (owns(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        Fight fight = fightOf(event.getPlayer());
        if (fight != null) {
            event.setKeepInventory(true);
            event.setKeepLevel(true);
            event.getDrops().clear();
            event.setDroppedExp(0);
            forget(fight, event.getPlayer());
        }
    }

    /** The way back stays noted until they return, whatever the login does with where they left. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Fight fight = fightOf(event.getPlayer());
        if (fight != null) {
            event.getPlayer().teleport(fight.fighters.remove(event.getPlayer().getUniqueId()));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String back = player.getPersistentDataContainer().get(backKey, PersistentDataType.STRING);
        if (back == null) {
            return;
        }
        player.getPersistentDataContainer().remove(backKey);
        String[] p = back.split(",");
        World world = Bukkit.getWorld(p[0]);
        if (world != null) {
            player.teleport(new Location(world, Double.parseDouble(p[1]), Double.parseDouble(p[2]),
                    Double.parseDouble(p[3]), Float.parseFloat(p[4]), 0f));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        keep(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        keep(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent event) {
        keep(event.getPlayer(), event);
    }

    private void keep(Player player, Cancellable event) {
        if (fightOf(player) != null) {
            event.setCancelled(true);
        }
    }
}
