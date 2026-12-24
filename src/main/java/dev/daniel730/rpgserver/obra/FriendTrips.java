package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.FriendBook.Bond;
import dev.daniel730.rpgserver.obra.FriendBook.Step;
import dev.daniel730.rpgserver.obra.FriendBook.Trip;
import dev.daniel730.rpgserver.obra.FriendPlaces.Spot;
import dev.daniel730.rpgserver.obra.FriendTales.Kind;
import dev.daniel730.rpgserver.obra.FriendTales.Tale;
import dev.daniel730.rpgserver.obra.ObraMenu.Holder;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Husk;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static dev.daniel730.rpgserver.obra.ObraMenu.item;
import static dev.daniel730.rpgserver.obra.ObraMenu.text;

/**
 * The adventures that friends ask for: one at a time for each player, at some place in the wild. Nothing is built
 * there, only creatures that come when the player does and go when they leave.
 */
final class FriendTrips {

    /** The place comes alive when the player is this close, and empties again further than the second one. */
    private static final double ARRIVES = 44;
    private static final double LEAVES = 90;
    private static final double TOUCH = 2.6;
    private static final double TAKES = 4;
    /** Free ground around towns. */
    private static final int TOWN_MARGIN = 80;
    /** Height at which the biome is read before the place is known. */
    private static final int SURFACE = 90;
    private static final int LOOK = 24;
    private static final List<EntityType> BAND = List.of(EntityType.HUSK, EntityType.HUSK, EntityType.PILLAGER,
            EntityType.VINDICATOR, EntityType.CAVE_SPIDER);

    /** What stands at the place of somebody's adventure while they are there. */
    private static final class Scene {
        private final Location at;
        private final List<LivingEntity> band = new ArrayList<>();
        private ItemDisplay thing;
        private LivingEntity lost;
        private boolean told;

        private Scene(Location at) {
            this.at = at;
        }

        private boolean clear() {
            return band.stream().noneMatch(m -> m.isValid() && !m.isDead());
        }

        private void remove() {
            band.forEach(Entity::remove);
            if (thing != null) {
                thing.remove();
            }
            if (lost != null) {
                lost.remove();
            }
        }
    }

    private record Offer(String day, Tale tale, Trip trip) {
    }

    private final RpgServerPlugin plugin;
    private final ObraService service;
    private final FriendService friends;
    private final ObraWatch watch;
    private final Map<UUID, Scene> scenes = new HashMap<>();
    /** Whoever was found and is on the way home. */
    private final Map<UUID, FriendCompanion> rescued = new HashMap<>();
    private final Map<String, Offer> offers = new HashMap<>();

    FriendTrips(RpgServerPlugin plugin, ObraService service, FriendService friends, ObraWatch watch) {
        this.plugin = plugin;
        this.service = service;
        this.friends = friends;
        this.watch = watch;
    }

    void stop() {
        scenes.values().forEach(Scene::remove);
        scenes.clear();
        rescued.values().forEach(FriendCompanion::remove);
        rescued.clear();
        offers.clear();
    }

    void quit(Player player) {
        leave(player);
        offers.keySet().removeIf(k -> k.startsWith(player.getUniqueId().toString()));
    }

    private void leave(Player player) {
        Scene scene = scenes.remove(player.getUniqueId());
        if (scene != null) {
            scene.remove();
        }
        FriendCompanion saved = rescued.remove(player.getUniqueId());
        if (saved != null) {
            saved.remove();
        }
    }

    boolean owns(Entity entity) {
        return rescued.values().stream().anyMatch(c -> c.is(entity))
                || scenes.values().stream().anyMatch(s -> entity.equals(s.lost));
    }

    private Tale tale(Trip trip) {
        return friends.tales().tale(trip.person(), trip.tale());
    }

    /** True while the adventure is to take this very person somewhere. */
    boolean walksWith(Player player, Person person) {
        Trip trip = friends.book(player).trip;
        Tale tale = trip == null || !trip.person().equals(person.name()) ? null : tale(trip);
        return tale != null && tale.kind() == Kind.PASSEIO;
    }

    private static Map<String, Component> words(Trip trip, Tale tale) {
        return Map.of("coisa", Component.text(tale.thing()), "quem", Component.text(trip.to().isEmpty() ? tale.who()
                : trip.to()), "vila", Component.text(trip.town()));
    }

    // ---- what they ask for --------------------------------------------------

    /** What this person asks this player for today, or null. The same until it is done or the day ends. */
    private Offer offer(Player player, Person person, Bond bond) {
        String day = FriendService.today();
        String key = player.getUniqueId() + person.name() + bond.story;
        offers.values().removeIf(o -> !o.day().equals(day));
        if (!offers.containsKey(key)) {
            offers.put(key, choose(person, bond, day));
        }
        return offers.get(key);
    }

    private Offer choose(Person person, Bond bond, String day) {
        FriendTales tales = friends.tales();
        List<Tale> own = tales.stories(person.name());
        if (bond.story < own.size() && bond.hearts() >= own.get(bond.story).hearts()) {
            Trip trip = plan(person, own.get(bond.story), bond.story);
            if (trip != null) {
                return new Offer(day, own.get(bond.story), trip);
            }
        }
        List<Tale> pool = new ArrayList<>(tales.common());
        Collections.shuffle(pool, new Random((day + person.name()).hashCode() * 0x9E3779B97F4A7C15L));
        for (Tale tale : pool) {
            Trip trip = plan(person, tale, -1);
            if (trip != null) {
                return new Offer(day, tale, trip);
            }
        }
        return new Offer(day, null, null);
    }

    /** Null when this adventure cannot happen from here. */
    private Trip plan(Person person, Tale tale, int story) {
        FriendTales tales = friends.tales();
        Location from = person.at();
        World world = from.getWorld();
        if (tale.kind() == Kind.PASSEIO && !ObraPeople.travels(person)) {
            return null;
        }
        if (tale.kind() == Kind.CARTA) {
            List<Person> far = service.people().all().stream().filter(p -> !p.town().equals(person.town())
                    && !p.name().equals(person.name()) && ObraPeople.travels(p) && FriendService.befriends(p)
                    && p.at().getWorld().equals(world)).toList();
            if (far.isEmpty()) {
                return null;
            }
            Person to = far.get(Math.floorMod((FriendService.today() + person.name()).hashCode(), far.size()));
            return new Trip(person.name(), to.town(), tale.title(), story, Step.GO, world.getName(),
                    to.at().getBlockX(), to.at().getBlockY(), to.at().getBlockZ(), to.name(),
                    tales.coins(to.at().distance(from)));
        }
        List<TownSnapshot> towns = service.towns();
        Spot spot = FriendPlaces.find(from.getBlockX(), from.getBlockZ(), tales.number("aventura/perto"),
                tales.number(tale.biome().isEmpty() ? "aventura/longe" : "aventura/historia"),
                tales.biomes(tale.biome()), (x, z) -> world.getComputedBiome(x, SURFACE, z).getKey().getKey(),
                s -> world.getWorldBorder().isInside(new Location(world, s.x(), SURFACE, s.z()))
                        && towns.stream().noneMatch(t -> world.equals(t.center().getWorld()) && Math.hypot(
                        s.x() - t.center().getX(), s.z() - t.center().getZ()) < t.radius() + TOWN_MARGIN),
                ThreadLocalRandom.current());
        return spot == null ? null : new Trip(person.name(), person.town(), tale.title(), story, Step.GO,
                world.getName(), spot.x(), Trip.NOWHERE, spot.z(), "",
                tales.coins(Math.hypot(spot.x() - from.getX(), spot.z() - from.getZ())));
    }

    // ---- menus --------------------------------------------------------------

    void button(Player player, Person person, Holder holder, int slot) {
        FriendBook book = friends.book(player);
        Bond bond = book.bond(person.name());
        if (book.trip != null) {
            current(player, holder, slot);
            return;
        }
        if (bond.helped.equals(FriendService.today())) {
            holder.getInventory().setItem(slot, item(Material.LIME_DYE, "§aAventura de hoje cumprida",
                    List.of("§7Amanhã tem outra.")));
            return;
        }
        Offer offer = offer(player, person, bond);
        if (offer.tale() == null) {
            holder.getInventory().setItem(slot, item(Material.MAP, "§8Nenhuma aventura hoje", List.of()));
            return;
        }
        Tale tale = offer.tale();
        Trip trip = offer.trip();
        int distance = (int) Math.hypot(trip.x() - person.at().getX(), trip.z() - person.at().getZ());
        List<Component> lore = new ArrayList<>(ObraMenu.wrap(FriendTales.fill(tale.text(), words(trip, tale))));
        lore.add(text(" "));
        lore.add(text("§7" + goal(tale, trip)));
        lore.add(text("§7Fica a uns §f" + distance / 50 * 50 + " blocos§7 daqui"));
        lore.add(text("§7Paga §e" + trip.coins() + " moedas§7, exploração e muita amizade"));
        if (trip.story() >= 0) {
            lore.add(text("§dUma história de " + person.name()));
        }
        lore.add(text("§8Clique para aceitar"));
        ItemStack icon = item(trip.story() >= 0 ? Material.WRITTEN_BOOK : Material.FILLED_MAP, "§6" + tale.title(),
                List.of());
        icon.editMeta(m -> m.lore(lore));
        ObraMenu.button(holder, slot, icon, shift -> {
            player.closeInventory();
            accept(player, person, trip, tale);
        });
    }

    private String goal(Tale tale, Trip trip) {
        String where = friends.tales().place(tale.biome());
        return switch (tale.kind()) {
            case PERDIDO -> "Ache " + tale.thing() + " em " + where + " e traga de volta";
            case COVIL -> "Derrote o bando de " + tale.chief() + " em " + where;
            case RESGATE -> "Ache " + tale.who() + " em " + where + " e volte com ele ou ela";
            case PASSEIO -> "Leve " + trip.person() + " até " + where;
            case CARTA -> "Entregue a carta a " + trip.to() + ", em " + trip.town();
        };
    }

    /** The adventure that is on, wherever the menu wants it. */
    void current(Player player, Holder holder, int slot) {
        Trip trip = friends.book(player).trip;
        Tale tale = trip == null ? null : tale(trip);
        if (tale == null) {
            holder.getInventory().setItem(slot, item(Material.MAP, "§7Nenhuma aventura agora",
                    List.of("§7Converse com alguém da vila", "§7para saber quem precisa de você.")));
            return;
        }
        ObraMenu.button(holder, slot, item(Material.COMPASS, "§6" + tale.title(), List.of(
                "§7Pedido de §f" + trip.person(), "§7" + (trip.step() == Step.GO ? goal(tale, trip)
                        : tale.kind() == Kind.RESGATE ? "Volte com " + tale.who() + " para " + trip.town()
                        : "Volte e fale com " + trip.person()), "§8Clique para uma trilha até lá",
                "§8Shift + clique para desistir")), shift -> {
                    player.closeInventory();
                    if (shift) {
                        leave(player);
                        friends.book(player).trip = null;
                        friends.save(player);
                        player.sendMessage("§eVocê desistiu de \"" + tale.title() + "\".");
                    } else {
                        track(player, trip);
                    }
                });
    }

    private void accept(Player player, Person person, Trip trip, Tale tale) {
        FriendBook book = friends.book(player);
        if (book.trip != null) {
            return;
        }
        if (tale.kind() == Kind.PASSEIO && !friends.with(player, person.name()) && !friends.follow(player, person)) {
            return;
        }
        book.trip = trip;
        friends.save(player);
        player.sendMessage("§6✦ Aventura: §f" + tale.title() + "§7. " + goal(tale, trip)
                + ". §8Veja em /amigos.");
        player.playSound(player.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1f);
        track(player, trip);
    }

    /** Shows the way: to the place, or back to whoever asked. */
    private void track(Player player, Trip trip) {
        Location to;
        if (trip.step() == Step.BACK) {
            Person person = friends.find(trip.person(), trip.town());
            to = person == null ? null : person.at();
        } else {
            to = place(trip);
        }
        if (to != null) {
            player.performCommand(WaypointTrackerService.trackCommand(trip.step() == Step.BACK ? trip.person()
                    : trip.tale(), to));
        }
    }

    /** With no height while nobody has been there; null when its world is gone. */
    private static Location place(Trip trip) {
        World world = Bukkit.getWorld(trip.world());
        return world == null ? null : new Location(world, trip.x() + 0.5, trip.y() == Trip.NOWHERE ? Double.NaN
                : trip.y(), trip.z() + 0.5);
    }

    // ---- on the way ---------------------------------------------------------

    void tick(long now) {
        rescued.values().removeIf(c -> {
            if (c.valid()) {
                c.tick();
                return false;
            }
            c.remove();
            return true;
        });
        if (now % 20 == 0) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                Trip trip = friends.book(player).trip;
                Tale tale = trip == null ? null : tale(trip);
                if (tale != null && !player.isDead()) {
                    second(player, trip, tale);
                }
            }
        }
    }

    private void second(Player player, Trip trip, Tale tale) {
        if (trip.step() == Step.BACK) {
            if (tale.kind() == Kind.RESGATE) {
                homeward(player, trip, tale);
            }
            return;
        }
        Location place = place(trip);
        if (place == null || tale.kind() == Kind.CARTA) {
            return;
        }
        boolean here = player.getWorld().equals(place.getWorld());
        double far = here ? Math.hypot(player.getX() - place.getX(), player.getZ() - place.getZ()) : LEAVES + 1;
        if (tale.kind() == Kind.PASSEIO) {
            stroll(player, trip, tale, far);
            return;
        }
        Scene scene = scenes.get(player.getUniqueId());
        if (scene == null) {
            if (far < ARRIVES) {
                arrive(player, trip, tale, place);
            }
        } else if (far > LEAVES) {
            scenes.remove(player.getUniqueId()).remove();
        } else {
            play(player, trip, tale, scene);
        }
    }

    /** Together in the kind of place they wanted to see, even if it is not the one that was marked. */
    private void stroll(Player player, Trip trip, Tale tale, double far) {
        Set<String> wanted = friends.tales().biomes(tale.biome());
        boolean there = far < ARRIVES / 2 || wanted.contains(player.getWorld().getBiome(player.getLocation()).getKey()
                .getKey());
        if (!there) {
            return;
        }
        Person person = friends.find(trip.person(), trip.town());
        if (person == null || !friends.with(player, trip.person())) {
            plugin.getHudMessageService().show(player, Component.text("§e" + trip.person()
                    + " queria ver isto com você. Volte e chame."));
            return;
        }
        finish(player, person, trip, tale);
    }

    private void arrive(Player player, Trip trip, Tale tale, Location place) {
        Location ground = trip.y() == Trip.NOWHERE ? ground(place, player) : place;
        if (ground == null) {
            return; // still loading
        }
        if (trip.y() == Trip.NOWHERE) {
            Trip exact = trip.at(ground.getBlockX(), ground.getBlockY(), ground.getBlockZ());
            friends.book(player).trip = exact;
            friends.save(player);
            track(player, exact);
        }
        Scene scene = new Scene(ground);
        scenes.put(player.getUniqueId(), scene);
        int hearts = friends.book(player).hearts(trip.person());
        int band = tale.kind() == Kind.COVIL ? 5 + hearts / 3 : 3 + hearts / 4;
        for (int i = 0; i < band; i++) {
            mob(scene, BAND.get(ThreadLocalRandom.current().nextInt(BAND.size())), player, null);
        }
        switch (tale.kind()) {
            case COVIL -> mob(scene, EntityType.HUSK, player, tale.chief());
            case RESGATE -> {
                scene.lost = service.visitor(ground, tale.skin(), tale.who(), "Precisa de ajuda");
                scene.lost.setPose(org.bukkit.entity.Pose.SNEAKING, true);
            }
            default -> scene.thing = ground.getWorld().spawn(ground.clone().add(0, 0.9, 0), ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setItemStack(new ItemStack(tale.item()));
                d.setBillboard(Display.Billboard.VERTICAL);
                d.setGlowing(true);
                d.setGlowColorOverride(Color.YELLOW);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.9f),
                        new Quaternionf()));
            });
        }
    }

    /** Open ground close to the place; null while the land around it is not loaded. */
    private Location ground(Location place, Player player) {
        World world = place.getWorld();
        int x = place.getBlockX();
        int z = place.getBlockZ();
        for (int cx = x - LOOK >> 4; cx <= x + LOOK >> 4; cx++) {
            for (int cz = z - LOOK >> 4; cz <= z + LOOK >> 4; cz++) {
                if (!world.isChunkLoaded(cx, cz)) {
                    return null;
                }
            }
        }
        for (int far = 0; far <= LOOK; far += 4) {
            for (int turn = 0; turn < (far == 0 ? 1 : 12); turn++) {
                double angle = turn * Math.PI / 6;
                Location at = open(world, x + (int) (Math.cos(angle) * far), z + (int) (Math.sin(angle) * far));
                if (at != null) {
                    return at;
                }
            }
        }
        Location beside = FriendCompanion.beside(player.getLocation()); // all water or somebody's work
        return beside == null || plugin.getCivsHook().isInTownOrRegion(beside) ? null : beside;
    }

    private Location open(World world, int x, int z) {
        Block floor = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        Block feet = floor.getRelative(0, 1, 0);
        Location at = feet.getLocation().add(0.5, 0, 0.5);
        return ObraItems.natural(floor.getType()) && !Tag.LOGS.isTagged(floor.getType())
                && FriendCompanion.stands(feet) && !plugin.getCivsHook().isInTownOrRegion(at) ? at : null;
    }

    private void mob(Scene scene, EntityType type, Player player, String chief) {
        Location at = null;
        for (int tries = 0; tries < 12 && at == null; tries++) {
            double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
            double far = chief != null ? 2 : ThreadLocalRandom.current().nextDouble(3, 8);
            int x = (int) Math.floor(scene.at.getX() + Math.cos(angle) * far);
            int z = (int) Math.floor(scene.at.getZ() + Math.sin(angle) * far);
            Location spot = open(scene.at.getWorld(), x, z);
            at = spot != null && Math.abs(spot.getY() - scene.at.getY()) < 6 ? spot : null;
        }
        Mob mob = (Mob) scene.at.getWorld().spawnEntity(at == null ? scene.at : at, type);
        mob.setPersistent(false);
        mob.setRemoveWhenFarAway(false);
        if (mob instanceof Husk husk) {
            husk.setAdult();
        }
        if (chief != null) {
            chief(mob, chief, friends.book(player).hearts(friends.book(player).trip.person()));
        }
        mob.setTarget(player);
        scene.band.add(mob);
    }

    private static void chief(Mob mob, String name, int hearts) {
        mob.customName(Component.text("☠ " + name, NamedTextColor.RED));
        mob.setCustomNameVisible(true);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(50 + hearts * 5);
        mob.setHealth(50 + hearts * 5);
        mob.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(6);
        mob.getAttribute(Attribute.SCALE).setBaseValue(1.25);
        EntityEquipment gear = mob.getEquipment();
        gear.setHelmet(new ItemStack(Material.CHAINMAIL_HELMET));
        gear.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
        gear.setItemInMainHand(new ItemStack(Material.IRON_AXE));
        gear.setHelmetDropChance(0);
        gear.setChestplateDropChance(0);
        gear.setItemInMainHandDropChance(0);
    }

    private void play(Player player, Trip trip, Tale tale, Scene scene) {
        double far = player.getLocation().distance(scene.at);
        if (scene.thing != null) {
            scene.at.getWorld().spawnParticle(Particle.END_ROD, scene.at.clone().add(0, 1, 0), 2, 0.2, 0.5, 0.2, 0.01);
        }
        if (!scene.clear()) {
            if (!scene.told && far < 16) {
                scene.told = true;
                plugin.getHudMessageService().show(player, Component.text("§cHá monstros guardando o lugar!"));
            } else if (far < TOUCH) {
                plugin.getHudMessageService().show(player, Component.text("§cDerrote primeiro quem está à volta."));
            }
            return;
        }
        switch (tale.kind()) {
            case COVIL -> back(player, trip, "§a✔ O bando de " + tale.chief() + " acabou.");
            case PERDIDO -> {
                if (far < TOUCH) {
                    player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 0.8f);
                    back(player, trip, "§a✔ Você achou " + tale.thing() + ".");
                }
            }
            case RESGATE -> {
                if (far < TAKES) {
                    LivingEntity lost = scene.lost;
                    scene.lost = null;
                    lost.setPose(org.bukkit.entity.Pose.STANDING, false);
                    FriendCompanion with = new FriendCompanion(watch, player, lost, 0);
                    with.say(Component.text("Você veio! Vamos embora daqui!"), 80);
                    rescued.put(player.getUniqueId(), with);
                    back(player, trip, "§a✔ " + tale.who() + " vai com você.");
                }
            }
            default -> {
            }
        }
    }

    private void back(Player player, Trip trip, String what) {
        Scene scene = scenes.remove(player.getUniqueId());
        if (scene != null) {
            scene.remove();
        }
        Trip next = trip.step(Step.BACK);
        friends.book(player).trip = next;
        friends.save(player);
        player.sendMessage(what + " §7Volte para " + trip.person() + ", em " + trip.town() + ".");
        track(player, next);
    }

    /** Whoever was lost gets home by getting to the town of who asked. */
    private void homeward(Player player, Trip trip, Tale tale) {
        FriendCompanion with = rescued.get(player.getUniqueId());
        if (with == null) { // the player left the game on the way
            friends.book(player).trip = trip.step(Step.GO);
            friends.save(player);
            player.sendMessage("§e" + tale.who() + " ficou para trás e voltou a se esconder no mesmo lugar.");
            return;
        }
        Person person = friends.find(trip.person(), trip.town());
        if (person != null && person.at().getWorld().equals(player.getWorld())
                && (trip.town().equalsIgnoreCase(plugin.getCivsHook().townNameAt(player.getLocation()))
                || person.at().distanceSquared(player.getLocation()) < 900)) {
            with.say(Component.text("Estou em casa! Obrigado!"), 80);
            rescued.remove(player.getUniqueId());
            Bukkit.getScheduler().runTaskLater(plugin, with::remove, 60L);
            finish(player, person, trip, tale);
        }
    }

    // ---- the end ------------------------------------------------------------

    /** True when the player came to this person to end an adventure. */
    boolean meets(Player player, Person person) {
        Trip trip = friends.book(player).trip;
        Tale tale = trip == null ? null : tale(trip);
        if (tale == null) {
            return false;
        }
        boolean letter = tale.kind() == Kind.CARTA && person.name().equals(trip.to())
                && person.town().equals(trip.town());
        boolean home = trip.step() == Step.BACK && tale.kind() != Kind.RESGATE
                && person.name().equals(trip.person());
        if (letter || home) {
            finish(player, person, trip, tale);
        }
        return letter || home;
    }

    /** {@code person} is who says the last words: who gets the letter, or who asked for the rest. */
    private void finish(Player player, Person person, Trip trip, Tale tale) {
        FriendTales tales = friends.tales();
        FriendBook book = friends.book(player);
        Bond bond = book.bond(trip.person());
        book.trip = null;
        bond.helped = FriendService.today();
        if (trip.story() >= 0) {
            bond.story = trip.story() + 1;
        }
        int coins = book.pay(FriendService.today(), trip.coins(), tales.number("aventura/por-dia"));
        friends.save(player);
        friends.say(player, person, tale.end(), words(trip, tale));
        List<String> got = new ArrayList<>();
        if (coins > 0 && plugin.getVaultHook().deposit(player, coins)) {
            got.add("+" + coins + " moedas");
        }
        int xp = tales.number("aventura/xp");
        if (plugin.getCivsHook().addSkillXp(player, "exploration", xp)) {
            got.add("+" + xp + " XP de Exploração");
        }
        friends.grant(player, tale.extra());
        player.sendMessage("§6★ " + tale.title() + "§f " + String.join("§7, §f", got));
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.5f, 1.2f);
        int points = tales.number(trip.story() >= 0 ? "pontos/historia" : "pontos/aventura");
        Person asked = Objects.requireNonNullElse(friends.find(trip.person(), trip.town()), person);
        friends.gain(player, asked, points);
        if (!person.name().equals(trip.person())) {
            friends.gain(player, person, points / 2); // who got the letter
        }
    }
}
