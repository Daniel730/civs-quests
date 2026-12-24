package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.LifePlan.Act;
import dev.daniel730.rpgserver.obra.LifePlan.Temper;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The day of whoever works in the towns: they work, visit each other, eat and sleep, and when a monster comes some
 * fight and the others run. Only those with a player around are awake; the rest stand at their posts and cost nothing.
 */
final class ObraLife implements Listener {

    /** How often bodies move and how often people think, in ticks. */
    private static final int STEP = 2;
    private static final int THINK = 10;
    private static final double WALK = 0.12;
    private static final double RUN = 0.27;
    private static final double CHASE = 0.25;

    private static final double AWAKE = 48;
    /** Who left with a load goes out of sight and comes back, instead of being home all of a sudden. */
    private static final double ERRAND = 120;
    private static final double SCARY = 11;
    private static final double BRAVE = 16;
    private static final double HEARS = 10;
    /** Close enough to a chest to use it. */
    private static final double BESIDE = 2;
    /** Who fights goes no further than this from the post. */
    private static final double LEASH = 32;
    private static final double VISIT = 45;
    private static final double BLOW = 2.4;
    private static final int CELLS_PER_STEP = 250;
    private static final int MOST_CELLS = 5000;
    /** Further than this, up and down the hills, the shortest way would take too long to find. */
    private static final double FAR = 40;
    private static final double EAGER = 3;
    private static final long NO_WAY = 5 * 60 * 20L;
    private static final long GREETING = 5 * 60 * 20L;

    private enum Mode { POST, WALK, OUT, FLEE, COWER, FIGHT, SLEEP, CARRY }

    /** Something to be fetched at one place and left at another, for show: the items are already there. */
    private record Errand(Location from, Location to, ItemStack item) {
    }

    /** Somebody awake. Times are in ticks of {@link #now}. */
    private static final class Soul {
        private final String tag;
        private final LivingEntity body;
        private Person person;
        private Temper temper;
        private Mode mode = Mode.POST;
        private List<Vector> route = List.of();
        private int leg;
        private double gone;
        private double speed = WALK;
        /** What happens at the end of the route; null means being home. */
        private Mode then;
        private LivingEntity foe;
        private Block bed;
        /** Whoever is visited, and what is still to be said. */
        private Soul friend;
        private final Deque<String> talk = new ArrayDeque<>();
        private Location look;
        private long until;
        private long nextWork;
        private long nextStroll;
        private long nextBlow;
        private long nextSpeech;
        private long nextWay;
        /** After a monster that could not be reached, they do not look for another one before this. */
        private long nextAlarm;
        private long calmAt;
        private long pausedUntil;
        private long nextPause;
        private boolean searching;
        private boolean eating;
        private Errand errand;
        /** What was in the hand before the load; null while there is none. */
        private ItemStack hand;
        private TextDisplay bubble;
        private long bubbleUntil;
        private final Map<UUID, Long> greeted = new HashMap<>();

        private Soul(Person person, LivingEntity body) {
            this.tag = person.tag();
            this.person = person;
            this.body = body;
        }

        private boolean moving() {
            return leg < route.size();
        }

        private Location at() {
            return body.getLocation();
        }
    }

    private record Search(Soul soul, LifePath path, double speed, Mode mode, Mode then) {
    }

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final ObraWatch watch;
    private final LifeLines lines = new LifeLines();
    private final Map<String, Soul> souls = new HashMap<>();
    private final Deque<Search> searches = new ArrayDeque<>();
    /** Doors opened by our people, and when they close. */
    private final Map<Location, Long> doors = new HashMap<>();
    /** Ways that do not exist, so that nobody looks for them again and again. */
    private final Map<String, Long> noWay = new HashMap<>();
    private List<LivingEntity> foes = List.of();
    private BukkitTask task;
    private long now;

    ObraLife(RpgServerPlugin plugin, ObraService service, ObraWatch watch) {
        this.plugin = plugin;
        this.service = service;
        this.watch = watch;
    }

    void start() {
        stop();
        if (service.config().getBoolean("life.enabled", true)) {
            Bukkit.getPluginManager().registerEvents(this, plugin);
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 140L, STEP);
        }
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
            HandlerList.unregisterAll(this);
        }
        new ArrayList<>(souls.values()).forEach(this::dismiss);
        souls.clear();
        searches.clear();
        noWay.clear();
        doors.keySet().forEach(at -> swing(at.getBlock(), false));
        doors.clear();
    }

    private void tick() {
        now += STEP;
        if (now % THINK == 0) {
            think();
        }
        closeDoors(); // also after the last player left
        if (souls.isEmpty()) {
            return;
        }
        search();
        for (Soul soul : souls.values()) {
            if (soul.body.isValid()) {
                if (soul.moving() && now >= soul.pausedUntil) {
                    advance(soul);
                }
                follow(soul);
            }
        }
    }

    // ---- who is awake -------------------------------------------------------

    private void think() {
        World world = service.world();
        List<Player> players = world == null ? List.of() : world.getPlayers().stream()
                .filter(p -> !p.isDead() && p.getGameMode() != GameMode.SPECTATOR).toList();
        if (players.isEmpty() && souls.isEmpty()) {
            return;
        }
        Set<String> awake = new HashSet<>();
        for (Person person : service.people().all()) {
            LivingEntity body = service.people().body(person.tag());
            if (body == null || !body.getWorld().equals(world)) {
                continue;
            }
            Location at = body.getLocation();
            Soul soul = souls.get(person.tag());
            double reach = soul != null && soul.errand != null ? ERRAND : AWAKE;
            if (players.stream().noneMatch(p -> p.getLocation().distanceSquared(at) < reach * reach)) {
                continue;
            }
            if (soul == null || soul.body != body) {
                if (soul != null) {
                    dismiss(soul);
                }
                soul = new Soul(person, body);
                soul.nextStroll = now + random(100, 1200);
                souls.put(person.tag(), soul);
                if (service.party() != null && service.party().arrives(person)) {
                    free(soul);
                    soul.temper = lines.temper(person.role(), person.name());
                    soul.person = person;
                    place(soul, service.party().gate());
                }
            }
            soul.person = person;
            soul.temper = lines.temper(person.role(), person.name());
            awake.add(person.tag());
        }
        for (Iterator<Soul> it = souls.values().iterator(); it.hasNext(); ) {
            Soul soul = it.next();
            if (!awake.contains(soul.tag)) {
                it.remove();
                dismiss(soul);
            }
        }
        if (souls.isEmpty()) {
            return;
        }
        if (now % (2 * THINK) == 0) {
            foes = players.stream().flatMap(p -> p.getLocation()
                    .getNearbyLivingEntities(AWAKE, 24, watch::hostile).stream()).distinct().toList();
            noWay.values().removeIf(t -> t < now);
        }
        for (Soul soul : List.copyOf(souls.values())) {
            think(soul, players);
        }
    }

    /** Everybody back at their posts at once, because the posts are about to change. */
    void release() {
        new ArrayList<>(souls.values()).forEach(this::dismiss);
        souls.clear();
        searches.clear();
    }

    /** Back at the post at once: nobody is there to see it, or the body is about to go. */
    private void dismiss(Soul soul) {
        if (soul.bubble != null) {
            soul.bubble.remove();
        }
        drop(soul);
        soul.route = List.of();
        service.people().free(soul.tag, false);
        if (!soul.body.isValid()) {
            return;
        }
        Location post = soul.person.at();
        if (!post.getWorld().isChunkLoaded(post.getBlockX() >> 4, post.getBlockZ() >> 4)) {
            soul.body.remove(); // comes back with the building
            return;
        }
        soul.mode = Mode.POST;
        stand(soul);
        place(soul, post);
        soul.body.setPersistent(true);
    }

    // ---- one mind -----------------------------------------------------------

    private void think(Soul soul, List<Player> players) {
        if (danger(soul)) {
            return;
        }
        Player near = nearest(soul.at(), players);
        double far = near == null ? 99 : near.getLocation().distance(soul.at());
        switch (soul.mode) {
            case WALK -> {
                // somebody comes to talk: stop for a moment, so that they can click
                if (far < 3 && now >= soul.nextPause && soul.moving()) {
                    soul.pausedUntil = now + 80;
                    soul.nextPause = now + 300;
                    greet(soul, near);
                }
                if (now < soul.pausedUntil && near != null) {
                    face(soul, near.getEyeLocation());
                }
                if (!soul.moving() && !soul.searching) {
                    home(soul, WALK);
                }
            }
            case OUT -> out(soul, near, far);
            case CARRY -> carry(soul);
            case SLEEP -> {
                if (!sleepy(soul)) {
                    stand(soul);
                    home(soul, WALK);
                } else if (near != null && far < 12 && chance(0.06)) {
                    say(soul, "dorme");
                }
            }
            case COWER, FLEE -> {
                if (now >= soul.calmAt && !soul.moving()) {
                    stand(soul);
                    home(soul, WALK);
                }
            }
            case FIGHT -> {
                stand(soul);
                home(soul, WALK);
            }
            case POST -> post(soul, near, far, players);
        }
    }

    private void post(Soul soul, Player near, double far, List<Player> players) {
        if (soul.searching || soul.moving()) {
            return;
        }
        if (soul.at().distanceSquared(soul.person.at()) > 0.3) {
            home(soul, WALK);
            return;
        }
        if (near != null && far < 5) {
            greet(soul, near);
        }
        Act act = plan(soul);
        if (act == Act.SLEEP) {
            sleep(soul);
            return;
        }
        if (soul.temper != Temper.GUARD && far > 5 && now >= soul.nextStroll) {
            soul.nextStroll = now + (service.party() != null ? random(200, 700) : random(400, 1000));
            boolean feast = service.party() != null ? chance(0.35) : feast(soul);
            if (feast || act == Act.LUNCH || act == Act.STROLL) {
                go(soul, act == Act.LUNCH || feast);
                return;
            }
        }
        if (now >= soul.nextWork) {
            soul.nextWork = now + random(80, 260);
            if (far > 3) {
                work(soul);
            }
        }
    }

    private Act plan(Soul soul) {
        World world = soul.body.getWorld();
        if (service.party() != null) {
            return soul.temper == Temper.GUARD ? Act.WORK : Act.STROLL;
        }
        return LifePlan.act(world.getTime(), world.hasStorm(), soul.temper, soul.tag.hashCode());
    }

    private boolean feast(Soul soul) {
        return service.book(soul.person.town()).feast > System.currentTimeMillis();
    }

    private boolean sleepy(Soul soul) {
        return plan(soul) == Act.SLEEP;
    }

    private void out(Soul soul, Player near, double far) {
        // a customer at an empty counter
        Location post = soul.person.at();
        if (near != null && near.getLocation().distanceSquared(post) < 36
                && soul.at().distanceSquared(post) > 64) {
            say(soul, "volta");
            home(soul, RUN);
            return;
        }
        if (soul.body.getWorld().hasStorm() && service.party() == null) {
            say(soul, "chuva");
            home(soul, RUN);
            return;
        }
        boolean company = soul.friend != null && soul.friend.body.isValid() && !panicking(soul.friend)
                && soul.friend.at().distanceSquared(soul.at()) < 30;
        if (sleepy(soul) || now >= soul.until && (!company || soul.talk.isEmpty())) {
            home(soul, WALK);
            return;
        }
        if (company) {
            face(soul, soul.friend.body.getEyeLocation());
            if (soul.friend.mode == Mode.POST || soul.friend.mode == Mode.OUT) {
                face(soul.friend, soul.body.getEyeLocation());
            }
            if (!soul.talk.isEmpty() && now >= soul.nextSpeech) {
                Soul speaker = soul.talk.size() % 2 == 0 ? soul : soul.friend;
                speak(speaker, soul.talk.poll(), 60);
                speaker.body.swingMainHand();
                soul.nextSpeech = now + 60;
                soul.until = Math.max(soul.until, now + 70);
            }
            return;
        }
        if (soul.eating && now >= soul.nextWork) {
            soul.nextWork = now + 16;
            eat(soul);
        }
        if (near != null && far < 5) {
            greet(soul, near);
            face(soul, near.getEyeLocation());
        }
    }

    private static boolean panicking(Soul soul) {
        return soul.mode == Mode.FLEE || soul.mode == Mode.COWER || soul.mode == Mode.FIGHT;
    }

    // ---- the day ------------------------------------------------------------

    /** Somewhere to go: the kitchen, a square or garden, or a friend. */
    private void go(Soul soul, boolean hungry) {
        long walkers = souls.values().stream().filter(s -> s.mode == Mode.WALK || s.mode == Mode.OUT).count();
        if (walkers >= service.config().getInt("life.walkers", 10)) {
            return;
        }
        Location home = soul.person.at();
        List<Soul> friends = souls.values().stream().filter(s -> s != soul && s.mode == Mode.POST && !s.moving()
                && (service.party() != null || s.person.town().equals(soul.person.town())) && s.at().distanceSquared(home) < VISIT * VISIT
                && open(soul, s.at())).toList();
        List<Soul> cooks = friends.stream().filter(s -> s.person.role().equals("cozinheiro")
                || s.person.role().equals("banquete")).toList();
        List<Location> squares = service.smallWorks(soul.person.town()).stream()
                .filter(j -> service.small(j.type).calm() > 0 && service.small(j.type).radius() > 2 && j.world.equals(
                        home.getWorld().getName())).map(j -> CivsDesigner.mark(j).add(0.5, 0, 0.5))
                .filter(at -> at.distanceSquared(home) < VISIT * VISIT && open(soul, at)).toList();
        soul.friend = null;
        soul.talk.clear();
        soul.eating = hungry;
        Location to;
        if (hungry && !cooks.isEmpty()) {
            to = pick(cooks).at();
        } else if (!friends.isEmpty() && (squares.isEmpty() || chance(0.6))) {
            soul.friend = pick(friends);
            soul.talk.addAll(lines.talk(service.party() != null));
            to = soul.friend.at();
        } else if (!squares.isEmpty()) {
            to = pick(squares);
        } else {
            to = around(home, random(5, 12), ThreadLocalRandom.current().nextDouble(Math.PI * 2));
        }
        send(soul, to, soul.friend != null ? 2 : 4, WALK, Mode.WALK, Mode.OUT);
    }

    private void sleep(Soul soul) {
        soul.mode = Mode.SLEEP;
        free(soul);
        Block bed = soul.body instanceof Cat ? null : bed(soul.person.at());
        if (bed != null && bed.getBlockData() instanceof Bed data) {
            // the body lies from its feet, which are on the other half of the bed, towards the pillow
            Vector pillow = data.getFacing().getDirection();
            Location on = bed.getLocation().add(0.5, 0.69, 0.5).subtract(pillow.clone().multiply(1.25));
            on.setYaw((float) Math.toDegrees(Math.atan2(pillow.getZ(), -pillow.getX())));
            soul.bed = bed;
            place(soul, on);
            soul.body.setPose(Pose.SLEEPING, true);
        } else {
            Location at = soul.person.at().clone();
            at.setPitch(45);
            place(soul, at);
        }
    }

    /** Pillow of a free bed next to the post. */
    private Block bed(Location post) {
        Block from = post.getBlock();
        for (int y = 0; y <= 4; y++) {
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    Block one = from.getRelative(x, y, z);
                    if (one.getBlockData() instanceof Bed b && b.getPart() == Bed.Part.HEAD && !b.isOccupied()
                            && souls.values().stream().noneMatch(s -> s.mode == Mode.SLEEP
                            && one.equals(s.bed))) {
                        return one;
                    }
                }
            }
        }
        return null;
    }

    /** Residents without a counter to mind, who do the errands of the town. */
    static boolean works(Person person) {
        return person.role().equals("morador") || person.role().equals("lavrador");
    }

    /** Awake, at home and with nothing to do, so that they can be sent on an errand from here. */
    boolean idle(Person person, Location from) {
        Soul soul = souls.get(person.tag());
        return soul != null && service.party() == null && soul.mode == Mode.POST && !soul.moving() && !soul.searching && !sleepy(soul)
                && !(soul.body instanceof Cat) && soul.body.getWorld().equals(from.getWorld())
                && !soul.body.getWorld().hasStorm() && open(soul, from.clone().add(0.5, 0, 0.5));
    }

    void errand(Person person, Location from, Location to, Material item) {
        if (!idle(person, from)) {
            return;
        }
        Soul soul = souls.get(person.tag());
        soul.errand = new Errand(from.clone().add(0.5, 0, 0.5), to.clone().add(0.5, 0, 0.5), new ItemStack(item));
        send(soul, soul.errand.from, BESIDE, WALK, Mode.WALK, Mode.CARRY);
    }

    /** At a chest: picks the load up, or puts it down and goes home. */
    private void carry(Soul soul) {
        if (soul.searching || soul.moving()) {
            return;
        }
        soul.body.swingMainHand();
        if (soul.errand == null || soul.hand != null) {
            home(soul, WALK);
            return;
        }
        face(soul, soul.errand.from);
        soul.hand = soul.body.getEquipment().getItemInMainHand().clone();
        soul.body.getEquipment().setItemInMainHand(soul.errand.item);
        soul.body.getWorld().playSound(soul.at(), Sound.BLOCK_CHEST_OPEN, 0.3f, 1.1f);
        say(soul, "carrega");
        send(soul, soul.errand.to, BESIDE, WALK, Mode.WALK, Mode.CARRY);
    }

    private static void drop(Soul soul) {
        soul.errand = null;
        if (soul.hand != null) {
            soul.body.getEquipment().setItemInMainHand(soul.hand);
            soul.hand = null;
        }
    }

    /** Small noises of the trade, so that the shops do not look abandoned. */
    private void work(Soul soul) {
        Location hands = soul.at().add(soul.at().getDirection().setY(0).multiply(0.6)).add(0, 1.1, 0);
        World world = hands.getWorld();
        if (!(soul.body instanceof Cat)) {
            soul.body.swingMainHand();
        }
        if (service.party() != null) {
            world.spawnParticle(Particle.HAPPY_VILLAGER, soul.body.getEyeLocation().add(0, 0.5, 0), 2, 0.3, 0.1, 0.3);
            if (chance(0.25)) {
                say(soul, "natal");
            }
            return;
        }
        switch (soul.person.role()) {
            case "ferreiro" -> {
                world.playSound(hands, Sound.BLOCK_ANVIL_USE, 0.15f, 1.3f);
                world.spawnParticle(Particle.CRIT, hands, 6, 0.1, 0.1, 0.1, 0.1);
            }
            case "cozinheiro", "ajudante", "banquete" -> {
                world.playSound(hands, Sound.BLOCK_CAMPFIRE_CRACKLE, 0.5f, 1f);
                world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, hands, 1, 0.1, 0, 0.1, 0.01);
            }
            case "lavrador" -> world.spawnParticle(Particle.HAPPY_VILLAGER, soul.at().add(0, 0.4, 0), 5, 0.8, 0.2, 0.8);
            case "tesoureiro", "vendedor", "comprador" ->
                    world.playSound(hands, Sound.BLOCK_CHAIN_PLACE, 0.25f, 1.7f);
            case "conselheiro", "historiador" -> world.playSound(hands, Sound.ITEM_BOOK_PAGE_TURN, 0.5f, 1f);
            default -> {
                if (soul.temper == Temper.FIGHT) {
                    world.playSound(hands, Sound.ENTITY_PLAYER_ATTACK_WEAK, 0.25f, 1.2f);
                    later(soul, 6);
                    later(soul, 12);
                }
            }
        }
    }

    private void later(Soul soul, long ticks) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (soul.body.isValid()) {
                soul.body.swingMainHand();
            }
        }, ticks);
    }

    private void eat(Soul soul) {
        Location mouth = soul.body.getEyeLocation().add(soul.at().getDirection().multiply(0.35)).subtract(0, 0.2, 0);
        mouth.getWorld().spawnParticle(Particle.ITEM, mouth, 5, 0.05, 0.05, 0.05, 0.03, new ItemStack(Material.BREAD));
        mouth.getWorld().playSound(mouth, Sound.ENTITY_GENERIC_EAT, 0.35f, 1f);
        soul.body.swingMainHand();
        if (chance(0.12)) {
            say(soul, service.party() != null ? "natal" : feast(soul) ? "festa" : "come");
        }
    }

    private void greet(Soul soul, Player player) {
        if (soul.greeted.getOrDefault(player.getUniqueId(), 0L) > now) {
            return;
        }
        soul.greeted.put(player.getUniqueId(), now + GREETING);
        boolean hurt = player.getHealth() < player.getAttribute(Attribute.MAX_HEALTH).getValue() * 0.4;
        soul.body.swingMainHand();
        say(soul, hurt ? "ferido" : service.party() != null ? "natal" : "oi");
    }

    // ---- monsters -----------------------------------------------------------

    /** True when a monster is what matters now. */
    private boolean danger(Soul soul) {
        if (soul.temper == Temper.GUARD) {
            return false; // ObraWatch shoots for them
        }
        if (soul.temper == Temper.FIGHT) {
            return fight(soul);
        }
        LivingEntity foe = threat(soul, SCARY);
        if (foe == null) {
            return false;
        }
        boolean fresh = !panicking(soul);
        soul.calmAt = now + 120;
        double far = foe.getLocation().distance(soul.at());
        if (soul.moving() && soul.mode == Mode.FLEE || soul.searching && !fresh) {
            return true;
        }
        if (fresh) {
            stand(soul);
            say(soul, "foge");
            soul.body.getWorld().playSound(soul.at(), Sound.ENTITY_VILLAGER_HURT, 0.6f, 1.3f);
        }
        boolean indoors = soul.at().distanceSquared(soul.person.at()) < 1;
        if (indoors && far > 5 || now < soul.nextWay && !fresh) {
            cower(soul);
            return true;
        }
        soul.nextWay = now + 30;
        soul.mode = Mode.FLEE;
        flee(soul, foe.getLocation());
        return true;
    }

    private void cower(Soul soul) {
        soul.mode = Mode.COWER;
        free(soul);
        soul.body.setPose(Pose.SNEAKING, true);
        soul.body.getWorld().spawnParticle(Particle.SPLASH, soul.body.getEyeLocation().add(0, 0.3, 0), 4, 0.2, 0.1,
                0.2);
    }

    private void flee(Soul soul, Location from) {
        Location me = soul.at();
        double close = from.distance(me);
        List<Location> places = new ArrayList<>();
        places.add(soul.person.at());
        souls.values().stream().filter(s -> s != soul && s.temper != Temper.FLEE
                && s.at().distanceSquared(me) < 900).forEach(s -> places.add(s.at()));
        double away = Math.atan2(me.getZ() - from.getZ(), me.getX() - from.getX());
        for (double turn : new double[]{0, 0.6, -0.6, 1.2, -1.2}) {
            places.add(around(me, 12, away + turn));
        }
        places.stream().filter(at -> open(soul, at)).filter(at -> LifePlan.refuge(at.distance(from), at.distance(me),
                        close) > 0)
                .max(Comparator.comparingDouble(at -> LifePlan.refuge(at.distance(from), at.distance(me), close)))
                .ifPresentOrElse(at -> send(soul, at, 1.5, RUN, Mode.FLEE, Mode.COWER), () -> cower(soul));
    }

    private boolean fight(Soul soul) {
        if (soul.foe != null && (!soul.foe.isValid() || soul.foe.isDead())) {
            soul.foe = null;
            if (soul.mode == Mode.FIGHT) {
                say(soul, "vence");
            }
        }
        Location post = soul.person.at();
        if (soul.foe == null || soul.foe.getLocation().distanceSquared(post) > LEASH * LEASH) {
            soul.foe = now < soul.nextAlarm ? null : threat(soul, BRAVE);
        }
        if (soul.foe == null || soul.foe.getLocation().distanceSquared(post) > LEASH * LEASH) {
            return false;
        }
        if (soul.mode != Mode.FIGHT) {
            stand(soul);
            say(soul, "luta");
            soul.mode = Mode.FIGHT;
            free(soul);
        }
        double far = soul.foe.getLocation().distance(soul.at());
        if (far <= BLOW) {
            soul.route = List.of();
            soul.leg = 0;
            face(soul, soul.foe.getEyeLocation());
            if (now >= soul.nextBlow) {
                soul.nextBlow = now + 20;
                blow(soul, soul.foe);
            }
        } else if (!soul.searching && now >= soul.nextWay) {
            soul.nextWay = now + 20;
            if (open(soul, soul.foe.getLocation())) {
                send(soul, soul.foe.getLocation(), 1.5, CHASE, Mode.FIGHT, Mode.FIGHT);
            } else {
                soul.foe = null;
                soul.nextAlarm = now + 300;
                return false;
            }
        }
        return true;
    }

    private void blow(Soul soul, LivingEntity foe) {
        double damage = lines.blow(soul.person.name(), service.config().getDouble("life.damage", 5));
        soul.body.swingMainHand();
        Vector push = foe.getLocation().toVector().subtract(soul.at().toVector()).setY(0);
        if (push.lengthSquared() > 0.01) {
            foe.setVelocity(push.normalize().multiply(damage > 20 ? 1.6 : 0.35).setY(damage > 20 ? 0.7 : 0.25));
        }
        World world = foe.getWorld();
        world.spawnParticle(Particle.SWEEP_ATTACK, foe.getLocation().add(0, 1, 0), 1);
        world.playSound(foe.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.8f, 1f);
        watch.hurt(foe, damage);
        // it turns to whoever hit it and leaves the players alone; a creeper would blow the street up
        if (foe instanceof Mob mob && !(foe instanceof Creeper) && !foe.isDead()) {
            mob.setTarget(soul.body);
        }
    }

    /** The closest monster, if this person can tell that it is there. */
    private LivingEntity threat(Soul soul, double reach) {
        Location eyes = soul.body.getEyeLocation();
        LivingEntity best = null;
        double close = reach * reach;
        for (LivingEntity foe : foes) {
            if (!foe.isValid() || foe.isDead() || !foe.getWorld().equals(eyes.getWorld())) {
                continue;
            }
            double d = foe.getLocation().distanceSquared(eyes);
            if (d < close) {
                close = d;
                best = foe;
            }
        }
        // who fights also hears what is right outside, through the wall
        return best == null || soul.temper == Temper.FIGHT && close < HEARS * HEARS
                && Math.abs(best.getY() - soul.body.getY()) < 3 || sees(eyes, best) ? best : null;
    }

    private static boolean sees(Location eyes, LivingEntity one) {
        Vector way = one.getEyeLocation().toVector().subtract(eyes.toVector());
        double length = way.length();
        return length < 1 || eyes.getWorld().rayTraceBlocks(eyes, way, length, FluidCollisionMode.NEVER, true) == null;
    }

    /** They cannot be hurt, but they do not like it. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(PrePlayerAttackEntityEvent event) {
        Soul soul = event.getAttacked() instanceof LivingEntity body ? soul(service.people().tag(body)) : null;
        if (soul == null || now < soul.nextSpeech) {
            return;
        }
        soul.nextSpeech = now + 40;
        soul.body.playHurtAnimation(0);
        say(soul, "apanha");
        if (soul.temper == Temper.FLEE && !panicking(soul)) {
            stand(soul);
            soul.calmAt = now + 100;
            soul.mode = Mode.FLEE;
            flee(soul, event.getPlayer().getLocation());
        } else if (soul.mode != Mode.FIGHT) {
            face(soul, event.getPlayer().getEyeLocation());
            soul.body.swingMainHand();
        }
    }

    /** Whoever is walking waits while a player talks to them. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onTalk(PlayerInteractEntityEvent event) {
        Soul soul = soul(service.people().tag(event.getRightClicked()));
        if (soul != null && !panicking(soul)) {
            soul.pausedUntil = now + 200;
            soul.until = Math.max(soul.until, now + 200);
            face(soul, event.getPlayer().getEyeLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBang(EntityExplodeEvent event) {
        Location at = event.getLocation();
        for (Soul soul : List.copyOf(souls.values())) {
            if (!soul.at().getWorld().equals(at.getWorld()) || soul.at().distanceSquared(at) > 625
                    || soul.temper == Temper.GUARD || soul.mode == Mode.FIGHT) {
                continue;
            }
            stand(soul);
            say(soul, "susto");
            face(soul, at);
            if (soul.temper == Temper.FLEE) {
                soul.calmAt = now + 160;
                soul.mode = Mode.FLEE;
                flee(soul, at);
            }
        }
    }

    private Soul soul(String tag) {
        return tag == null ? null : souls.get(tag);
    }

    // ---- walking ------------------------------------------------------------

    private void home(Soul soul, double speed) {
        drop(soul);
        soul.friend = null;
        soul.talk.clear();
        if (soul.at().distanceSquared(soul.person.at()) < 0.3) {
            arrive(soul, null);
        } else if (!soul.searching) {
            if (!open(soul, soul.person.at())) { // the way back is gone: the post itself still is there
                arrive(soul, null);
            } else {
                send(soul, soul.person.at(), 0, speed, Mode.WALK, null);
            }
        }
    }

    private String way(Soul soul, Location to) {
        return soul.tag + ">" + to.getBlockX() + "," + to.getBlockY() + "," + to.getBlockZ();
    }

    private boolean open(Soul soul, Location to) {
        return !noWay.containsKey(way(soul, to));
    }

    private void send(Soul soul, Location to, double near, double speed, Mode mode, Mode then) {
        soul.searching = true;
        searches.removeIf(s -> s.soul == soul);
        Search search = new Search(soul, new LifePath(new LifeGround(soul.body.getWorld()), soul.at().toVector(),
                to.toVector(), near, MOST_CELLS, soul.at().distance(to) > FAR ? EAGER : 1), speed, mode, then);
        soul.look = to;
        if (speed > WALK) {
            searches.addFirst(search);
        } else {
            searches.addLast(search);
        }
    }

    private void search() {
        Search next = searches.peek();
        if (next == null) {
            return;
        }
        List<Vector> route = next.path.search(CELLS_PER_STEP);
        if (route == null) {
            return;
        }
        searches.poll();
        Soul soul = next.soul;
        soul.searching = false;
        if (!soul.body.isValid() || souls.get(soul.tag) != soul) {
            return;
        }
        if (route.isEmpty()) {
            noWay.put(way(soul, soul.look), now + (panicking(soul) ? 100 : NO_WAY));
            if (next.then == Mode.CARRY) {
                home(soul, WALK);
            } else if (next.then == null) {
                arrive(soul, null);
            } else if (soul.mode == Mode.FLEE) {
                cower(soul);
            } else if (soul.mode == Mode.FIGHT) {
                soul.foe = null;
                soul.nextAlarm = now + 300;
            }
            return;
        }
        stand(soul);
        free(soul);
        // from where the feet are now, not from the middle of the block where the search began
        Vector feet = soul.at().toVector();
        if (feet.distanceSquared(route.getFirst()) < 9) {
            route.set(0, feet);
        }
        soul.route = route;
        soul.leg = 1;
        soul.gone = 0;
        soul.speed = next.speed;
        soul.mode = next.mode;
        soul.then = next.then;
        if (route.size() < 2) {
            arrive(soul, next.then);
        }
    }

    private void advance(Soul soul) {
        double left = soul.speed * STEP;
        Vector a = soul.route.get(soul.leg - 1);
        Vector b = soul.route.get(soul.leg);
        double length = Math.max(0.01, Math.hypot(b.getX() - a.getX(), b.getZ() - a.getZ()));
        soul.gone += left / length;
        while (soul.gone >= 1) {
            soul.leg++;
            if (!soul.moving()) {
                Location end = at(soul, b, b.clone().subtract(a));
                place(soul, end);
                arrive(soul, soul.then);
                return;
            }
            double rest = (soul.gone - 1) * length;
            a = b;
            b = soul.route.get(soul.leg);
            length = Math.max(0.01, Math.hypot(b.getX() - a.getX(), b.getZ() - a.getZ()));
            soul.gone = rest / length;
        }
        openDoor(soul, b);
        double t = soul.gone;
        double rise = b.getY() - a.getY();
        // up before the edge of the step, down only after it
        double lift = rise > 0 ? Math.min(1, t * 1.8) : Math.max(0, t * 1.8 - 0.8);
        Vector spot = new Vector(a.getX() + (b.getX() - a.getX()) * t, a.getY() + rise * lift,
                a.getZ() + (b.getZ() - a.getZ()) * t);
        place(soul, at(soul, spot, b.clone().subtract(a)));
        if (soul.speed > WALK && now % 6 == 0) {
            soul.body.getWorld().spawnParticle(Particle.CLOUD, soul.at().add(0, 0.1, 0), 2, 0.15, 0.02, 0.15, 0.01);
        }
    }

    private static Location at(Soul soul, Vector spot, Vector way) {
        Location out = spot.toLocation(soul.body.getWorld());
        out.setYaw(yaw(way));
        return out;
    }

    /** End of a route. */
    private void arrive(Soul soul, Mode then) {
        soul.route = List.of();
        soul.leg = 0;
        if (then == null) {
            soul.mode = Mode.POST;
            stand(soul);
            place(soul, soul.person.at());
            soul.eating = false;
            soul.nextStroll = now + random(300, 900);
            soul.body.setPersistent(true);
            service.people().free(soul.tag, false);
        } else if (then == Mode.COWER) {
            cower(soul);
        } else {
            soul.mode = then;
            soul.until = now + random(200, 500);
            soul.nextSpeech = now + 10;
        }
    }

    /** From here on the body is ours to move, and is not saved away from its post. */
    private void free(Soul soul) {
        service.people().free(soul.tag, true);
        soul.body.setPersistent(false);
    }

    private void stand(Soul soul) {
        soul.route = List.of();
        soul.leg = 0;
        if (soul.body.getPose() != Pose.STANDING) {
            boolean lying = soul.body.getPose() == Pose.SLEEPING;
            soul.body.setPose(Pose.STANDING, false);
            if (lying) {
                place(soul, soul.person.at());
            }
        }
        if (soul.body instanceof Cat cat) {
            cat.setSitting(soul.mode == Mode.POST);
        }
    }

    private static void place(Soul soul, Location to) {
        soul.body.teleport(to);
        soul.body.setBodyYaw(to.getYaw());
    }

    private static void face(Soul soul, Location to) {
        Location look = soul.body.getEyeLocation();
        look.setDirection(to.toVector().subtract(look.toVector()));
        soul.body.setRotation(look.getYaw(), look.getPitch());
        soul.body.setBodyYaw(look.getYaw());
    }

    private static float yaw(Vector way) {
        return (float) Math.toDegrees(Math.atan2(-way.getX(), way.getZ()));
    }

    private void openDoor(Soul soul, Vector next) {
        Block block = next.toLocation(soul.body.getWorld()).add(0, 0.1, 0).getBlock();
        if (!LifeGround.door(block.getType())) {
            return;
        }
        Location at = block.getLocation();
        if (doors.containsKey(at) || block.getBlockData() instanceof Openable door && !door.isOpen()) {
            if (!doors.containsKey(at)) {
                swing(block, true);
            }
            doors.put(at, now + 24);
        }
    }

    private void closeDoors() {
        doors.entrySet().removeIf(door -> {
            if (door.getValue() > now) {
                return false;
            }
            swing(door.getKey().getBlock(), false);
            return true;
        });
    }

    private static void swing(Block block, boolean open) {
        if (!LifeGround.door(block.getType()) || !(block.getBlockData() instanceof Openable door)
                || door.isOpen() == open) {
            return;
        }
        for (Block half : new Block[]{block, block.getRelative(0, 1, 0)}) {
            if (half.getType() == block.getType() && half.getBlockData() instanceof Openable part) {
                part.setOpen(open);
                half.setBlockData(part, false);
            }
        }
        block.getWorld().playSound(block.getLocation().add(0.5, 0.5, 0.5),
                open ? Sound.BLOCK_WOODEN_DOOR_OPEN : Sound.BLOCK_WOODEN_DOOR_CLOSE, 0.6f, 1f);
    }

    // ---- speech -------------------------------------------------------------

    private void say(Soul soul, String moment) {
        speak(soul, lines.line(soul.person.name(), moment), 60);
    }

    /** Text over the head for a while; nothing goes to the chat. */
    private void speak(Soul soul, String line, long ticks) {
        if (line.isEmpty()) {
            return;
        }
        soul.bubbleUntil = now + ticks;
        if (soul.bubble != null && soul.bubble.isValid()) {
            soul.bubble.text(Component.text(line));
            return;
        }
        soul.bubble = soul.body.getWorld().spawn(over(soul), TextDisplay.class, t -> {
            t.setPersistent(false);
            t.text(Component.text(line));
            t.setBillboard(Display.Billboard.CENTER);
            t.setBackgroundColor(Color.fromARGB(150, 20, 20, 24));
            t.setLineWidth(160);
            t.setTeleportDuration(3);
            t.setViewRange(0.4f);
            t.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.7f), new Quaternionf()));
        });
    }

    private static Location over(Soul soul) {
        Location at = soul.at().add(0, soul.body.getHeight() + (soul.body instanceof Cat ? 0.6 : 0.95), 0);
        at.setYaw(0);
        at.setPitch(0);
        return at;
    }

    private void follow(Soul soul) {
        if (soul.bubble == null) {
            return;
        }
        if (now >= soul.bubbleUntil || !soul.bubble.isValid()) {
            soul.bubble.remove();
            soul.bubble = null;
        } else if (soul.moving()) {
            soul.bubble.teleport(over(soul));
        }
    }

    // ---- small things -------------------------------------------------------

    private static Player nearest(Location at, List<Player> players) {
        return players.stream().filter(p -> p.getWorld().equals(at.getWorld()))
                .min(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(at))).orElse(null);
    }

    private static Location around(Location from, double far, double angle) {
        return from.clone().add(Math.cos(angle) * far, 0, Math.sin(angle) * far);
    }

    private static <T> T pick(List<T> list) {
        return list.get(ThreadLocalRandom.current().nextInt(list.size()));
    }

    private static boolean chance(double odds) {
        return ThreadLocalRandom.current().nextDouble() < odds;
    }

    private static long random(int from, int to) {
        return ThreadLocalRandom.current().nextLong(from, to);
    }
}
