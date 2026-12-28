package dev.daniel730.rpgserver.obra;

import com.destroystokyo.paper.profile.ProfileProperty;
import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraDefinition.Outfit;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Whoever works in the towns' buildings, one body for each and always in place, and the signs of the buildings. */
final class ObraPeople {

    /** Profession of somebody who prefers to be a black cat. */
    private static final String CAT = "cat";

    private static final double SEES = 7;
    static final String CAP = "#c8141e";

    /** {@code place} is the building; {@code outfit} is null for a plain villager. */
    record Person(String role, String town, String place, String name, String job, String profession, String says,
                  Outfit outfit, Location at) {
        String tag() {
            return role + "|" + town + "|" + place;
        }

        private int look() {
            return Objects.hash(name, job, profession, outfit);
        }
    }

    /** Text floating on a finished building. */
    record Sign(ObraDefinition.Label label, Location at) {
    }

    private final RpgServerPlugin plugin;
    /** "role|town|place" on every body. */
    private final NamespacedKey tagKey;
    private final NamespacedKey lookKey;
    private final NamespacedKey labelKey;
    private final YamlConfiguration skins;
    private Map<String, Person> known = Map.of();
    private final Map<String, LivingEntity> bodies = new HashMap<>();
    /** Whoever {@link ObraLife} is moving now, so they may be away from their place. */
    private final Set<String> free = new HashSet<>();
    /** Whoever left with a player, so nobody stands at their post. */
    private final Set<String> away = new HashSet<>();
    /** At the Christmas party everybody comes with a red cap. */
    private boolean caps;

    ObraPeople(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.tagKey = new NamespacedKey(plugin, "obra_npc");
        this.lookKey = new NamespacedKey(plugin, "obra_npc_look");
        this.labelKey = new NamespacedKey(plugin, "obra_label");
        this.skins = YamlConfiguration.loadConfiguration(new InputStreamReader(Objects.requireNonNull(
                ObraPeople.class.getResourceAsStream("/skins.yml")), StandardCharsets.UTF_8));
    }

    void caps(boolean on) {
        caps = on;
    }

    /** Tag of one of our people, or null. */
    String tag(Entity entity) {
        return entity.getPersistentDataContainer().get(tagKey, PersistentDataType.STRING);
    }

    Person person(Entity entity) {
        String tag = tag(entity);
        return tag == null ? null : known.get(tag);
    }

    Collection<Person> all() {
        return known.values();
    }

    LivingEntity body(String tag) {
        LivingEntity body = bodies.get(tag);
        return body != null && body.isValid() ? body : null;
    }

    Collection<LivingEntity> loadedBodies() {
        return List.copyOf(bodies.values());
    }

    /** Snaps a location vertically onto the top surface of its supporting block without loading chunks. */
    static Location snapToGround(Location at) {
        if (at == null) {
            return null;
        }
        World world = at.getWorld();
        if (world == null) {
            return at.clone();
        }
        int bx = at.getBlockX();
        int bz = at.getBlockZ();
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return at.clone();
        }
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight() - 1;
        int y = Math.max(minY, Math.min(maxY, at.getBlockY()));
        for (int up = 0; up < 3 && y < maxY; up++) {
            Block current = world.getBlockAt(bx, y, bz);
            if (current.isPassable()) {
                break;
            }
            y++;
        }
        for (int down = 0; down < 12 && y > minY; down++) {
            Block below = world.getBlockAt(bx, y - 1, bz);
            if (!below.isPassable() && !below.isLiquid()) {
                break;
            }
            y--;
        }
        double topY = y;
        if (y > minY) {
            Block support = world.getBlockAt(bx, y - 1, bz);
            if (!support.isPassable() && !support.isLiquid()) {
                BoundingBox box = support.getBoundingBox();
                double maxBoxY = box == null ? Double.NaN : box.getMaxY();
                if (box != null && box.getHeight() > 0 && Double.isFinite(maxBoxY)) {
                    topY = maxBoxY;
                } else {
                    topY = support.getY() + 1.0;
                }
            }
        }
        return new Location(world, at.getX(), topY, at.getZ(), at.getYaw(), at.getPitch());
    }

    /** Call {@link ObraService#ensureNpcs()} after this. */
    void away(String tag, boolean on) {
        if (on) {
            away.add(tag);
        } else {
            away.remove(tag);
        }
    }

    boolean away(String tag) {
        return away.contains(tag);
    }

    void free(String tag, boolean on) {
        if (on) {
            free.add(tag);
        } else {
            free.remove(tag);
        }
    }

    /** Spawns who is missing and removes extras, the outdated and whoever ended up somewhere else. */
    void ensure(World world, Collection<Person> everybody) {
        Map<String, Person> expected = new LinkedHashMap<>();
        Map<String, Location> targets = new HashMap<>();
        for (Person p : everybody) {
            expected.put(p.tag(), p);
            targets.put(p.tag(), snapToGround(p.at()));
        }
        known = expected;
        bodies.clear();
        for (Entity entity : world.getEntitiesByClasses(Villager.class, Mannequin.class, Cat.class)) {
            String tag = tag(entity);
            if (tag == null) {
                continue;
            }
            Person person = expected.get(tag);
            Location target = targets.get(tag);
            Integer look = entity.getPersistentDataContainer().get(lookKey, PersistentDataType.INTEGER);
            if (person == null || target == null || away.contains(tag) || look == null || look != person.look()
                    || bodies.containsKey(tag)
                    || !free.contains(tag) && target.distanceSquared(entity.getLocation()) > 0.09) {
                entity.remove();
            } else {
                bodies.put(tag, (LivingEntity) entity);
            }
        }
        for (Person person : expected.values()) {
            Location target = targets.get(person.tag());
            if (target != null && !away.contains(person.tag()) && !bodies.containsKey(person.tag()) && loaded(target)) {
                bodies.put(person.tag(), person.outfit() != null ? figure(person, target)
                        : person.profession().equalsIgnoreCase(CAT) ? cat(person, target) : villager(person, target));
            }
        }
    }

    private static boolean loaded(Location at) {
        return at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                && at.getChunk().isEntitiesLoaded();
    }

    /** The same person, to walk with a player: never saved, and without the mark of who is at a post. */
    LivingEntity traveller(Person person, Location at) {
        if (person.outfit() == null) {
            return at.getWorld().spawn(at, Cat.class, c -> {
                c.setAI(false);
                c.setAdult();
                c.setCatType(Cat.Type.ALL_BLACK);
                c.setPersistent(false);
                c.setInvulnerable(true);
                c.setSilent(true);
                c.setCollidable(false);
                c.setGravity(false);
                c.customName(Component.text("§6" + person.name()));
                c.setCustomNameVisible(true);
            });
        }
        Mannequin body = visitor(at, person.outfit().skin(), person.name(), person.job());
        body.customName(Component.text("§6" + person.name()));
        dress(body, person.outfit());
        return body;
    }

    /** Only who has a player's shape, or a cat's, can walk along. */
    static boolean travels(Person person) {
        return person.outfit() != null || person.profession().equalsIgnoreCase(CAT);
    }

    /** The person's head, for a menu. */
    ItemStack head(Person person) {
        if (person.outfit() == null) {
            return new ItemStack(travels(person) ? Material.STRING : Material.VILLAGER_SPAWN_EGG);
        }
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        head.setData(DataComponentTypes.PROFILE, profile(person.outfit().skin()));
        return head;
    }

    private Villager villager(Person person, Location at) {
        return at.getWorld().spawn(at, Villager.class, v -> {
            v.setAI(false);
            Villager.Profession profession = Registry.VILLAGER_PROFESSION.get(
                    NamespacedKey.minecraft(person.profession().toLowerCase(Locale.ROOT)));
            if (profession != null) {
                v.setProfession(profession);
            }
            v.setVillagerLevel(5);
            settle(v, person);
        });
    }

    private Cat cat(Person person, Location at) {
        return at.getWorld().spawn(at, Cat.class, c -> {
            c.setAI(false);
            c.setAdult();
            c.setCatType(Cat.Type.ALL_BLACK);
            c.setSitting(true);
            settle(c, person);
        });
    }

    /** Somebody with a player's shape, dressed from obras.yml. */
    private Mannequin figure(Person person, Location at) {
        Outfit o = person.outfit();
        return at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setImmovable(true);
            m.setProfile(profile(o.skin()));
            m.setDescription(Component.text("§7" + person.job()));
            dress(m, o);
            settle(m, person);
        });
    }

    private void dress(Mannequin body, Outfit o) {
        EntityEquipment worn = body.getEquipment();
        worn.setHelmet(piece(caps ? CAP : o.head(), Material.LEATHER_HELMET));
        worn.setChestplate(piece(o.body(), Material.LEATHER_CHESTPLATE));
        worn.setLeggings(piece(o.legs(), Material.LEATHER_LEGGINGS));
        worn.setBoots(piece(o.feet(), Material.LEATHER_BOOTS));
        worn.setItemInMainHand(piece(o.hand(), Material.STICK));
    }

    /** Somebody who is only here for a while: never saved, and not one of the people of a town. */
    Mannequin visitor(Location at, String skin, String name, String about) {
        return at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setPersistent(false);
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setCollidable(false);
            m.setGravity(false);
            m.setProfile(profile(skin));
            m.setDescription(Component.text("§7" + about));
            m.customName(Component.text("§c" + name));
            m.setCustomNameVisible(true);
        });
    }

    /** A skin of skins.yml, or else one of the game's own. */
    private ResolvableProfile profile(String skin) {
        ConfigurationSection texture = skins.getConfigurationSection(skin);
        if (texture != null) {
            return ResolvableProfile.resolvableProfile().addProperty(new ProfileProperty("textures",
                    texture.getString("value", ""), texture.getString("signature"))).build();
        }
        return ResolvableProfile.resolvableProfile().skinPatch(ResolvableProfile.SkinPatch.skinPatch()
                .body(Key.key("minecraft", "entity/player/wide/" + skin)).build()).build();
    }

    /** "#rrggbb" is dyed leather and anything else an item; empty is nothing. */
    static ItemStack piece(String value, Material leather) {
        if (value.startsWith("#")) {
            ItemStack item = new ItemStack(leather);
            item.editMeta(LeatherArmorMeta.class, m -> m.setColor(Color.fromRGB(Integer.parseInt(value.substring(1),
                    16))));
            return item;
        }
        Material m = value.isEmpty() ? null : Material.matchMaterial(value);
        return m == null || !m.isItem() ? null : new ItemStack(m);
    }

    private void settle(LivingEntity body, Person person) {
        body.setInvulnerable(true);
        body.setSilent(true);
        body.setCollidable(false);
        body.setGravity(false);
        body.setRemoveWhenFarAway(false);
        body.customName(Component.text("§6" + person.name()));
        body.setCustomNameVisible(true);
        body.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, person.tag());
        body.getPersistentDataContainer().set(lookKey, PersistentDataType.INTEGER, person.look());
    }

    /** People look at whoever comes close, and back to the front when nobody is there. */
    void turn(Collection<? extends Player> players) {
        bodies.forEach((tag, body) -> {
            Person person = known.get(tag);
            if (person == null || !body.isValid() || free.contains(tag)) {
                return;
            }
            Player near = null;
            double best = SEES * SEES;
            for (Player p : players) {
                double d = p.getWorld().equals(body.getWorld()) ? p.getLocation().distanceSquared(person.at()) : best;
                if (d < best) {
                    best = d;
                    near = p;
                }
            }
            float yaw = person.at().getYaw();
            float pitch = 0;
            if (near != null) {
                Location look = body.getEyeLocation().setDirection(near.getEyeLocation().toVector()
                        .subtract(body.getEyeLocation().toVector()));
                yaw = look.getYaw();
                pitch = look.getPitch();
            }
            if (Math.abs(body.getYaw() - yaw) > 1 || Math.abs(body.getPitch() - pitch) > 1) {
                body.setRotation(yaw, pitch);
                body.setBodyYaw(yaw);
            }
        });
    }

    /** Same idea for the signs: one text for each finished building that has one. */
    void label(World world, Map<String, Sign> signs) {
        Set<String> present = new HashSet<>();
        for (TextDisplay text : world.getEntitiesByClass(TextDisplay.class)) {
            String id = text.getPersistentDataContainer().get(labelKey, PersistentDataType.STRING);
            if (id != null && (!signs.containsKey(id) || signs.get(id).at().distanceSquared(text.getLocation()) > 0.01
                    || !present.add(id))) {
                text.remove();
            }
        }
        signs.forEach((id, sign) -> {
            if (!present.contains(id) && loaded(sign.at()) && sign.at().getBlock().isPassable()) {
                world.spawn(sign.at(), TextDisplay.class, t -> {
                    t.text(LegacyComponentSerializer.legacySection().deserialize(sign.label().text()));
                    t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                    t.setBrightness(new Display.Brightness(15, 15));
                    float scale = sign.label().scale();
                    t.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                            new Vector3f(scale, scale, 1f), new Quaternionf()));
                    t.getPersistentDataContainer().set(labelKey, PersistentDataType.STRING, id);
                });
            }
        });
    }
}
