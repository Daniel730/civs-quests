package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.hook.CivsHook.GrowthNeeds;
import dev.daniel730.rpgserver.hook.CivsHook.TownGrowth;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.ObraDefinition.Npc;
import dev.daniel730.rpgserver.obra.ObraDefinition.Stage;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import dev.daniel730.rpgserver.obra.ObraState.Book;
import dev.daniel730.rpgserver.obra.ObraState.Work;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/**
 * Ready-made buildings that appear stage by stage as players deliver materials, coins and hunts.
 * Every town has its own master builder, and its owner chooses what to build, where and in which blocks.
 */
public final class ObraService {

    static final String MASTER = "mestre";
    /** Kept with the experience waiting for who is away; no skill has this name. */
    private static final String STAGES = "@etapas";
    /** Share of a stage's deliveries that counts as having helped with it, for the quests. */
    private static final double HELPED_SHARE = 0.1;
    /** Higher than this above a work hangs only the border of the town. */
    private static final int REACH = 48;
    private static final long PREVIEW_TICKS = 20L * 20;
    private static final int SUGGESTIONS = 3;
    /** Swapping blocks goes faster than building. */
    private static final int REPAINT_PACE = 4;

    private final RpgServerPlugin plugin;
    private final ObraBuilder builder;
    private final ObraPlacement placement;
    private final File configFile;
    private final ObraPeople people;
    private final ObraFolk folk;
    private final FriendService friends;
    private BiConsumer<Player, String> worksMenu = (player, town) -> { };
    private final ObraArena arena;
    private final ObraWatch watch;
    private ObraParty party;
    private final ObraDragon dragon;
    private final ObraCinematic cinematic;
    private final ObraBrush brush;
    private final TownContracts contracts;
    private final NpcArmory armory;
    private final ObraSiege siege;
    private final ObraTerrainHistory terrainHistory;
    private final ObraSynergy synergy = new ObraSynergy();
    /** Makes the little buildings. */
    private CivsDesigner designer;
    private YamlConfiguration config = new YamlConfiguration();
    private List<ObraDefinition> obras = List.of();
    private Map<String, ObraKind> kinds = Map.of();
    private Map<String, ObraSmall> small = Map.of();
    private Map<String, Palette> palettes = Map.of();
    private ObraState state;
    private ObraLots lots;
    private BukkitTask task;
    private final Set<String> running = new HashSet<>();
    private final Set<String> searchingMaster = new HashSet<>();
    /** Who waits for the lots of a town to be measured. */
    private final Map<String, List<Runnable>> measuring = new HashMap<>();
    private final Set<UUID> previewing = new HashSet<>();
    private final Map<Long, Material> builtBlocks = new HashMap<>();
    private final Set<Long> rooms = new HashSet<>();

    public ObraService(RpgServerPlugin plugin, ObraPlacement placement) {
        this.plugin = plugin;
        this.placement = placement;
        this.builder = new ObraBuilder(plugin);
        this.configFile = new File(plugin.getDataFolder(), "obras.yml");
        this.people = new ObraPeople(plugin);
        this.folk = new ObraFolk(plugin, this);
        this.arena = new ObraArena(plugin, this);
        this.watch = new ObraWatch(plugin, this);
        this.friends = new FriendService(plugin, this, watch);
        this.dragon = new ObraDragon(plugin, this);
        this.cinematic = new ObraCinematic(plugin, placement);
        this.brush = new ObraBrush(plugin, this);
        this.contracts = new TownContracts(plugin, this);
        this.armory = new NpcArmory(plugin, this);
        this.siege = new ObraSiege(plugin, this);
        this.terrainHistory = new ObraTerrainHistory(new File(plugin.getDataFolder(), "obras-terrain"),
                plugin.getLogger());
    }

    ObraBrush brush() {
        return brush;
    }

    ObraTerrainHistory terrainHistory() {
        return terrainHistory;
    }

    ObraCinematic cinematic() {
        return cinematic;
    }

    void use(CivsDesigner designer) {
        this.designer = designer;
    }

    /** Everything that listens to the game on behalf of the finished buildings. */
    public List<Listener> listeners() {
        return List.of(arena, watch, dragon, cinematic, brush, friends, siege);
    }

    public void start() {
        stop();
        if (!configFile.isFile()) {
            plugin.saveResource("obras.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(configFile);
        obras = ObraDefinition.parse(config.getConfigurationSection("obras"));
        kinds = ObraKind.parse(config.getConfigurationSection("categories"));
        small = ObraSmall.parse(config.getConfigurationSection("small"));
        palettes = Palette.parse(config.getConfigurationSection("palettes"));
        if (state == null) {
            state = new ObraState(new File(plugin.getDataFolder(), "obras-state.yml"));
            lots = new ObraLots(state);
        }
        builder.clearCache();
        if (!config.getBoolean("enabled", false)) {
            return;
        }
        if (world() == null) {
            plugin.getLogger().warning("obras.yml: mundo '" + config.getString("world") + "' não existe.");
            return;
        }
        indexBuiltBlocks();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, 20L * 30);
        watch.start();
        friends.start();
        brush.start();
        contracts.start();
        siege.start();
        for (Work work : state.all()) {
            ObraDefinition obra = obra(work.id);
            if (work.building && obra != null) {
                build(work, obra); // a restart interrupted this stage
            } else if (work.repainting != null && obra != null) {
                repaint(work, obra);
            }
        }
    }

    public void stop() {
        siege.stop();
        contracts.stop();
        brush.stop();
        cinematic.stop();
        friends.stop();
        placement.stop();
        watch.stop();
        arena.stop();
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (state != null) {
            save();
        }
    }

    public record WorkPoint(String town, String id, String name, Material icon, Location location, int done, int total) {
    }

    static boolean isPlacedAt(Work work) {
        return work != null && work.placed && !(work.x == 0 && work.y == 0 && work.z == 0);
    }

    /** Where the works of the player's towns are; whoever travels looks for the floor there, once it is loaded. */
    public List<WorkPoint> teleportPoints(Player player) {
        World w = world();
        if (!enabled() || w == null || player == null || state == null) {
            return List.of();
        }
        List<WorkPoint> points = new ArrayList<>();
        UUID uuid = player.getUniqueId();
        for (TownSnapshot town : plugin.getCivsHook().listTowns()) {
            if (!town.members().contains(uuid)) {
                continue;
            }
            for (Work work : state.works(town.name())) {
                if (!isPlacedAt(work)) {
                    continue;
                }
                ObraDefinition def = obra(work.id);
                if (def == null) {
                    continue;
                }
                Location loc = new Location(w, work.x + 0.5, work.y, work.z + 0.5);
                points.add(new WorkPoint(work.town, work.id, def.name(), def.icon(), loc, work.done, def.stages().size()));
            }
        }
        return points;
    }

    /** A building whose open stage still needs deliveries. */
    public record WorkTask(String town, String name, Material icon, Location location, String stage,
                           List<Component> missing) {
    }

    /** What the town still has to build to finish the ring it is filling. */
    public record RingTask(String town, int ring, List<String> missing) {
    }

    /** Buildings of the player's towns that wait for deliveries. */
    public List<WorkTask> openWorks(Player player) {
        List<WorkTask> out = new ArrayList<>();
        for (String town : townsOf(player)) {
            for (Work work : state.works(town)) {
                ObraDefinition obra = obra(work.id);
                Stage stage = obra == null ? null : openStage(work, obra);
                if (stage == null) {
                    continue;
                }
                List<Component> missing = new ArrayList<>();
                stage.needs().keySet().stream().filter(key -> stage.missing(key, work.paid) > 0)
                        .forEach(key -> missing.add(ObraItems.name(key)
                                .append(Component.text(": " + stage.missing(key, work.paid)))));
                out.add(new WorkTask(town, obra.name(), obra.icon(), isPlacedAt(work)
                        ? new Location(world(), work.x + 0.5, work.y, work.z + 0.5) : null, stage.name(), missing));
            }
        }
        return out;
    }

    /** The ring each of the player's towns is filling, for those that have one to finish. */
    public List<RingTask> unfinishedRings(Player player) {
        List<RingTask> out = new ArrayList<>();
        for (String town : townsOf(player)) {
            int ring = currentRing(town);
            if (ring > 0) {
                out.add(new RingTask(town, ring, missing(town, ring)));
            }
        }
        return out;
    }

    private List<String> townsOf(Player player) {
        return !enabled() || world() == null || state == null ? List.of() : towns().stream()
                .filter(t -> t.members().contains(player.getUniqueId())).map(TownSnapshot::name).toList();
    }

    boolean enabled() {
        return task != null;
    }

    ConfigurationSection config() {
        return config;
    }

    List<ObraDefinition> obras() {
        return obras;
    }

    Map<String, Palette> palettes() {
        return palettes;
    }

    ObraPeople people() {
        return people;
    }

    ObraFolk folk() {
        return folk;
    }

    public FriendService friends() {
        return friends;
    }

    /** How to open the town's list of works, which is not this class's. */
    void worksMenu(BiConsumer<Player, String> open) {
        worksMenu = open;
    }

    /** Opens what this person does for the town. */
    void serve(Player player, Person person) {
        if (!folk.talk(player, person)) {
            worksMenu.accept(player, person.town());
        }
    }

    ObraArena arena() {
        return arena;
    }

    ObraDragon dragon() {
        return dragon;
    }

    TownContracts contracts() {
        return contracts;
    }

    NpcArmory armory() {
        return armory;
    }

    ObraSiege siege() {
        return siege;
    }

    ObraBuilder builder() {
        return builder;
    }

    CivsDesigner designer() {
        return designer;
    }

    ObraKind kind(String category) {
        return kinds.getOrDefault(category, new ObraKind(category, category, category, List.of()));
    }

    Map<String, ObraSmall> small() {
        return small;
    }

    /** Little building behind a job's type, or null. */
    ObraSmall small(String type) {
        return ObraSmall.is(type) ? small.get(type.substring(ObraSmall.MARK.length())) : null;
    }

    ObraDefinition obra(String id) {
        return obras.stream().filter(o -> o.id().equalsIgnoreCase(id)).findFirst().orElse(null);
    }

    World world() {
        return Bukkit.getWorld(config.getString("world", "world"));
    }

    // ---- towns --------------------------------------------------------------

    /** Town whose growth depends on its buildings and where newcomers arrive. */
    private String capital() {
        return config.getString("town", "");
    }

    List<TownSnapshot> towns() {
        return plugin.getCivsHook().listTowns().stream().filter(t -> t.center().getWorld().equals(world())).toList();
    }

    TownSnapshot town(String name) {
        return towns().stream().filter(t -> t.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    /** Town for a menu opened by command: where the player is, or theirs, or the capital. */
    String townFor(Player player) {
        String here = player.getWorld().equals(world()) ? plugin.getCivsHook().townNameAt(player.getLocation()) : null;
        if (here != null) {
            return here;
        }
        return towns().stream().filter(t -> t.members().contains(player.getUniqueId())).map(TownSnapshot::name)
                .findFirst().orElse(capital());
    }

    /** Town that the player belongs to (prefers the one they stand in), or null when they have none. */
    String memberTownFor(Player player) {
        String here = player.getWorld().equals(world()) ? plugin.getCivsHook().townNameAt(player.getLocation()) : null;
        if (here != null) {
            TownSnapshot standing = town(here);
            if (standing != null && standing.members().contains(player.getUniqueId())) {
                return standing.name();
            }
        }
        return towns().stream().filter(t -> t.members().contains(player.getUniqueId())).map(TownSnapshot::name)
                .findFirst().orElse(null);
    }

    /** Only the owner, operators too: /obra opens the town where they stand. They have /obra admin for the rest. */
    boolean mayChoose(Player player, String town) {
        return plugin.getCivsHook().isTownOwner(player, town);
    }

    private boolean refuse(Player player, String town) {
        if (mayChoose(player, town)) {
            return false;
        }
        player.sendMessage("§cSó o dono de " + town + " decide as obras. Você pode ajudar com as entregas.");
        return true;
    }

    /** Rings the town already covers. The first one is always open. */
    int openRings(String town) {
        String type = plugin.getCivsHook().townType(town);
        return 1 + (type == null ? 0 : ringsRequired(type));
    }

    boolean ringOpen(String town, int ring) {
        return ring <= openRings(town);
    }

    /** How many rings must be finished before the town can be of this type. */
    private int ringsRequired(String townType) {
        return config.getInt("expansion-gate." + townType.toLowerCase(Locale.ROOT), 0);
    }

    List<ObraDefinition> obras(String town) {
        return obras.stream().filter(o -> o.availableIn(town)).toList();
    }

    /** Weekly bosses that the people of any town must have defeated before it can be of this type. */
    int bossesRequired(String townType) {
        // the server keeps its own obras.yml, so the numbers have to work without the block too
        int usual = switch (townType.toLowerCase(Locale.ROOT)) {
            case "town" -> 1;
            case "city" -> 3;
            case "metropolis" -> 6;
            default -> 0;
        };
        return config.getInt("boss-gate." + townType.toLowerCase(Locale.ROOT), usual);
    }

    /** The same for the next type of the town. */
    int bossesToGrow(String town) {
        String next = CivsHook.nextTownRank(plugin.getCivsHook().townType(town));
        return next == null ? 0 : bossesRequired(next);
    }

    int bossesDefeated(String town) {
        return plugin.getWorldEventService().bossesDefeated(town);
    }

    /** Why the town cannot become this type yet, or null when it can. */
    String expansionBlock(String town, String townType) {
        int bosses = bossesRequired(townType) - bossesDefeated(town);
        if (bosses > 0) {
            return "§eAntes de crescer, o povo de " + town + " precisa ajudar a derrotar §f" + bosses
                    + (bosses == 1 ? " chefe da semana" : " chefes da semana") + "§e. Veja onde ele está em §f/mundo§e.";
        }
        int ring = town.equalsIgnoreCase(capital()) ? ringsRequired(townType) : 0;
        if (ring == 0 || ringFinished(town, ring)) {
            return null;
        }
        List<String> missing = missing(town, ring);
        return missing.isEmpty() ? "§eO próximo anel de " + town + " ainda não foi aberto."
                : "§eAntes de expandir " + town + ", termine as obras deste anel: §f" + String.join(", ", missing);
    }

    /** What the town still has to build in this ring, or nothing when the ring has no buildings yet. */
    List<String> missing(String town, int ring) {
        Set<String> out = new LinkedHashSet<>();
        List<ObraDefinition> own = obras(town).stream().filter(o -> o.ring() == ring).toList();
        for (ObraDefinition obra : own) {
            List<ObraDefinition> designs = designs(town, obra);
            if (designs.stream().noneMatch(o -> finished(town, o))) { // any of them will do
                out.add(designs.stream().filter(o -> begun(town, o)).findFirst().map(ObraDefinition::name)
                        .orElse(designs.size() == 1 ? obra.name() : kind(obra.category()).one()));
            }
        }
        int left = own.isEmpty() ? 0 : smallNeeded(ring) - smallCount(town);
        if (left > 0) {
            out.add(left + (left == 1 ? " obra pequena ou modelo do Civs" : " obras pequenas ou modelos do Civs"));
        }
        return List.copyOf(out);
    }

    /** Little buildings a town needs to finish this ring, counting the ones of the rings inside it. */
    int smallNeeded(int ring) {
        return small.isEmpty() ? 0 : ring * config.getInt("small-per-ring", 6);
    }

    /** Finished buildings that fill the town and count for its rings: the little ones and the Civs models. */
    int smallCount(String town) {
        return (int) smallWorks(town).stream().filter(j -> small(j.type).counts()).count() + models(town);
    }

    int models(String town) {
        return designer == null ? 0 : designer.models(town);
    }

    List<CivsJobs.Job> smallWorks(String town) {
        return designer == null ? List.of() : designer.small(town);
    }

    private boolean ringFinished(String town, int ring) {
        List<ObraDefinition> own = obras(town).stream().filter(o -> o.ring() == ring).toList();
        return !own.isEmpty() && missing(town, ring).isEmpty();
    }

    /** Ring the town is filling now, or 0 when every open one is done. */
    int currentRing(String town) {
        for (int ring = 1; ring <= openRings(town); ring++) {
            if (!missing(town, ring).isEmpty()) {
                return ring;
            }
        }
        return 0;
    }

    // ---- lots ---------------------------------------------------------------

    /** Kinds of great building of the open rings that the town still has to place, walls aside. */
    List<String> unplacedKinds(String town) {
        Set<String> out = new LinkedHashSet<>();
        for (ObraDefinition obra : obras(town)) {
            if (!obra.wall() && ringOpen(town, obra.ring()) && designs(town, obra).stream()
                    .noneMatch(o -> o.fixedTown() != null || placed(town, o) || begun(town, o))) {
                out.add(obra.category());
            }
        }
        return List.copyOf(out);
    }

    private boolean placed(String town, ObraDefinition obra) {
        Work work = state.work(town, obra.id());
        return work != null && work.placed;
    }

    /** Ground kept for the great buildings that are still to come. */
    List<ObraLots.Lot> lots(String town) {
        return lots == null ? List.of() : lots.kept(town, unplacedKinds(town));
    }

    boolean lotReleased(String town, String category) {
        return lots.released(town, category);
    }

    boolean lotFull(String town, String category) {
        return lots.full(town, category);
    }

    /** Writes or replaces the lot of a kind. */
    void keepLot(String town, ObraLots.Lot lot) {
        lots.keep(town, lot);
    }

    /** Forgets where a kind goes, so that it is measured again. */
    void dropLot(String town, String category) {
        lots.release(town, category);
        lots.want(town, category);
    }

    /** Saved functional district terraces for a town. */
    List<ObraMasterPlan.Terrace> allDistricts(String town) {
        return state == null || town == null ? List.of() : state.districts.getOrDefault(town, List.of());
    }

    /** Saved terraces belonging to {@code kind} in {@code town}. */
    List<ObraMasterPlan.Terrace> districts(String town, ObraMasterPlan.DistrictKind kind) {
        if (kind == null) {
            return List.of();
        }
        return allDistricts(town).stream().filter(t -> t.kind() == kind).toList();
    }

    /** Replaces and persists the town's planned district terraces. */
    void saveDistricts(String town, List<ObraMasterPlan.Terrace> list) {
        if (state == null || town == null) {
            return;
        }
        if (list == null || list.isEmpty()) {
            state.districts.remove(town);
        } else {
            state.districts.put(town, List.copyOf(list));
        }
        state.markDirty();
        save();
    }

    /** Designs of a kind that are open to the town, the largest first. */
    List<ObraLots.Design> designs(String town, String category) {
        List<ObraLots.Design> out = new ArrayList<>();
        for (ObraDefinition obra : obras(town)) {
            if (obra.category().equals(category) && !obra.wall() && ringOpen(town, obra.ring())) {
                try {
                    out.add(new ObraLots.Design(obra.id(), ObraShape.of(builder.model(obra.model())), obra.beyond(),
                            obra.tolerance()));
                } catch (IOException e) {
                    plugin.getLogger().warning("Obra " + obra.id() + ": " + e.getMessage());
                }
            }
        }
        out.sort(Comparator.comparingInt(d -> -d.area()));
        return out;
    }

    /** Where the roads of the gates start, inside and outside. */
    List<ObraPather.Point> gates(String town) {
        List<ObraPather.Point> out = new ArrayList<>();
        for (Work work : walls(town)) {
            if (work.done > 0) {
                posts(work, ObraWalls.ROAD).forEach(l -> out.add(new ObraPather.Point(l.getBlockX(), l.getBlockZ())));
            }
        }
        return out;
    }

    /** Works that have a place and nothing on it yet. */
    List<Work> unstarted(String town) {
        return state.works(town).stream().filter(w -> obra(w.id) != null && !obra(w.id).wall() && w.placed
                && obra(w.id).fixedTown() == null && w.untouched()).toList();
    }

    /** Where the roads of the great buildings start. */
    List<ObraPather.Point> entrances(String town) {
        return entranceDetails(town).stream().map(ObraPather.Entrance::at).toList();
    }

    /** What the stairs and pillars of the town are made of: the same as most of its great works. */
    ObraWays.Trim trim(String town) {
        Map<ObraWays.Trim, Integer> votes = new LinkedHashMap<>();
        for (Work work : state.works(town)) {
            ObraDefinition obra = obra(work.id);
            if (obra != null && work.done > 0) {
                votes.merge(ObraWays.Trim.like(paint(work.palette, "stone_bricks")), obra.wall() ? 2 : 1, Integer::sum);
            }
        }
        return votes.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey)
                .orElse(ObraWays.Trim.STONE);
    }

    /** Real door position, doorstep ground height, and facing direction for each great building in {@code town}. */
    List<ObraPather.Entrance> entranceDetails(String town) {
        List<ObraPather.Entrance> out = new ArrayList<>();
        for (Work work : state.works(town)) {
            ObraDefinition obra = obra(work.id);
            if (obra != null && obra.wall() && work.done > 0) {
                posts(work, ObraWalls.ROAD).forEach(l -> out.add(new ObraPather.Entrance(
                        new ObraPather.Point(l.getBlockX(), l.getBlockZ()), l.getBlockY() - 1, 0, 0)));
            }
            if (obra != null && work.placed && work.done > 0 && !obra.wall() && obra.fixedTown() == null) {
                try {
                    ObraModel placed = standing(work, obra);
                    ObraShape shape = ObraShape.of(builder.model(obra.model()));
                    Rect r = shape.rect(spot(work));
                    int halfSpan = Math.max(r.maxX() - r.minX(), r.maxZ() - r.minZ()) / 2;
                    out.add(ObraPather.entranceOf(placed, work.x, work.z, halfSpan, work.turns, work.y, null));
                } catch (IOException e) {
                    plugin.getLogger().warning("Obra " + obra.id() + ": " + e.getMessage());
                }
            }
        }
        return out;
    }

    /** Protected village NPC point of interest (Master Builder, Civs guide NPCs, or great-work NPCs). */
    record NpcPoi(String id, String name, String roleLabel, Location at, int reserveRadius, boolean plaza) {
    }

    static final String ARRIVAL = "arrival-";
    static final String GUIDE = "guide-";

    /** Collects village NPC POIs and arrivals within {@code radius} of {@code (cx, cz)} in {@code world}. */
    List<NpcPoi> townNpcPois(String town, World world, int cx, int cz, int radius) {
        List<NpcPoi> out = new ArrayList<>();
        if (world == null) {
            return out;
        }
        Location masterLoc = master(town);
        if (masterLoc != null && world.equals(masterLoc.getWorld())
                && Math.abs(masterLoc.getBlockX() - cx) <= radius + 8
                && Math.abs(masterLoc.getBlockZ() - cz) <= radius + 8) {
            out.add(new NpcPoi("master", "Mestre de Obras", "Obras e Plano da Vila", masterLoc, 2, true));
        }
        for (dev.daniel730.rpgserver.hook.CivsHook.GuideNpc guide
                : plugin.getCivsHook().guideNpcsNear(world, cx, cz, radius + 8)) {
            String role = switch (guide.archetype() == null ? "" : guide.archetype().toLowerCase(Locale.ROOT)) {
                case "warrior" -> "Guia de Guerreiro";
                case "merchant" -> "Guia de Mercador";
                case "builder" -> "Guia de Construtor";
                default -> "Guia da Vila";
            };
            out.add(new NpcPoi(GUIDE + guide.id(), guide.name(), role, guide.at(), 2, true));
        }
        if (plugin.getPortalService() != null) { // where the arches of the lobby lead to
            for (dev.daniel730.rpgserver.world.PortalService.Destination d : plugin.getPortalService().destinations()) {
                Location at = dev.daniel730.rpgserver.world.NewcomerService.parsePoint(d.targetSpec());
                if (at != null && world.equals(at.getWorld()) && Math.abs(at.getBlockX() - cx) <= radius
                        && Math.abs(at.getBlockZ() - cz) <= radius) {
                    out.add(new NpcPoi(ARRIVAL + d.id(), d.name(), "Chegada da vila", at, 2, true));
                }
            }
        }
        for (Work work : state.works(town)) {
            ObraDefinition obra = obra(work.id);
            if (obra == null || work.done == 0 || obra.wall()) {
                continue;
            }
            obra.npcs().headMap(obra.level(work.done), true).forEach((level, npc) -> {
                Location at = point(work, obra, npc.at());
                if (at != null && world.equals(at.getWorld())) {
                    out.add(new NpcPoi("work-" + work.id + "-" + level, npc.name(),
                            kind(obra.category()).level(level).title(), at, 1, false));
                }
            });
        }
        return out;
    }

    /** How the names of all roads begin. */
    static final String ROAD = "path-";

    static String roadPrefix(String town) {
        return ROAD + town.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_") + "-";
    }

    /** The road that "/obra caminhos desfazer" takes away; null when there is none left. */
    void lastRoad(String town, String id) {
        if (id == null) {
            state.lastPath.remove(town);
        } else {
            state.lastPath.put(town, id);
        }
        save();
    }

    /** The owner lets the lot of a kind go, or asks for one again. */
    void toggleLot(Player player, String town, String category, Runnable then) {
        if (refuse(player, town)) {
            return;
        }
        if (lots.released(town, category) || lots.full(town, category)) {
            lots.want(town, category);
            plugin.getHudMessageService().show(player, Component.text("§6O mestre está medindo o terreno..."));
            measureLots(town, then);
        } else {
            lots.release(town, category);
            then.run();
        }
    }

    /** Civs buildings that the town misses to become the next type and that need ground. */
    List<ObraNeeds.Need> needs(Player player, String town, Collection<String> coming) {
        return ObraNeeds.of(growthNeeds(player, town), coming, k -> lots != null && lots.released(town, k));
    }

    GrowthNeeds growthNeeds(Player player, String town) {
        reportResidents();
        return plugin.getCivsHook().growthNeeds(player, town);
    }

    /** The owner lets the plots for a building of the next type go, or wants them back. */
    void toggleNeed(Player player, String town, String key) {
        if (refuse(player, town)) {
            return;
        }
        if (lots.released(town, ObraNeeds.MARK + key)) {
            lots.want(town, ObraNeeds.MARK + key);
        } else {
            lots.release(town, ObraNeeds.MARK + key);
        }
    }

    /** Lot that a building there would take, or null. */
    ObraLots.Lot lotAt(World world, Rect r) {
        if (!enabled() || !world.equals(world())) {
            return null;
        }
        return state.lots.keySet().stream().map(town -> ObraLots.hit(lots(town), r)).filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    String lotNotice(ObraLots.Lot lot) {
        return "lugar guardado para " + kind(lot.category()).one() + ", o dono libera em /obra";
    }

    /** Keeps suggestions out of the lots, except those of one kind. */
    void holdLots(World world, ObraTerrain terrain, String except) {
        if (enabled() && world.equals(world())) {
            state.lots.keySet().forEach(town -> lots(town).stream().filter(l -> !l.category().equals(except))
                    .forEach(l -> terrain.hold(l.rect())));
        }
    }

    /** Looks for ground for the kinds that have none yet, and then goes on, at once when there is nothing to do. */
    void measureLots(String name, Runnable then) {
        TownSnapshot town = enabled() ? town(name) : null;
        List<String> pending = town == null ? List.of() : lots.pending(town.name(), unplacedKinds(town.name()));
        if (pending.isEmpty()) {
            then.run();
            return;
        }
        List<Runnable> waiting = measuring.get(town.name());
        if (waiting != null) {
            waiting.add(then);
            return;
        }
        Map<String, List<ObraLots.Design>> wanted = new LinkedHashMap<>();
        int reach = town.radius();
        try {
            for (ObraDefinition obra : obras(town.name())) {
                if (pending.contains(obra.category()) && ringOpen(town.name(), obra.ring())) {
                    int far = town.radius() + obra.beyond();
                    reach = Math.max(reach, far);
                    wanted.computeIfAbsent(obra.category(), k -> new ArrayList<>()).add(new ObraLots.Design(obra.id(),
                            ObraShape.of(builder.model(obra.model())), far, obra.tolerance()));
                }
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Lugares de " + town.name() + ": " + e.getMessage());
            then.run();
            return;
        }
        measuring.put(town.name(), new ArrayList<>(List.of(then)));
        survey(town, reach + 4, null, terrain -> {
            if (terrain == null) {
                measured(town.name());
                return;
            }
            lots(town.name()).forEach(l -> {
                Rect r = l.rect().grow(1);
                terrain.take(r.minX(), r.minZ(), r.maxX(), r.maxZ());
            });
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                Map<String, ObraLots.Lot> found = new HashMap<>();
                try {
                    found.putAll(ObraLots.search(terrain, town.center().getBlockX(), town.center().getBlockZ(),
                            town.radius(), wanted));
                } finally {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        lots.found(town.name(), pending, found);
                        measured(town.name());
                    });
                }
            });
        });
    }

    private void measured(String town) {
        List<Runnable> waiting = measuring.remove(town);
        if (waiting != null) {
            waiting.forEach(Runnable::run);
        }
    }

    /** Keeps the lots before somebody builds by hand: only towns with players in them, each kind once. */
    private void measureVisited() {
        Set<String> visited = new HashSet<>();
        world().getPlayers().forEach(p -> visited.add(plugin.getCivsHook().townNameAt(p.getLocation())));
        visited.stream().filter(Objects::nonNull).filter(t -> lots.pending(t, unplacedKinds(t)).stream()
                .anyMatch(c -> !lots.full(t, c))).forEach(t -> measureLots(t, () -> { }));
    }

    // ---- growth -------------------------------------------------------------

    /** People who live in the little houses of the town. */
    int houseResidents(String town) {
        return (int) smallWorks(town).stream().filter(j -> small(j.type).role().equals("morador")).count();
    }

    /** Something that a resident takes from one place to another. */
    public record Load(Location from, Location to, Material item) { }

    /**
     * Shares the loads among whoever lives in the little houses and gardens, each to the closest, first to those that a
     * player could see walking. Shows it, but moves no items.
     *
     * @return who took each load; null when nobody lives there
     */
    public String[] errands(String town, List<Load> loads) {
        String[] out = new String[loads.size()];
        List<Person> all = people.all().stream().filter(p -> p.town().equals(town) && ObraLife.works(p)).toList();
        Set<Person> free = new LinkedHashSet<>(all);
        for (int round = 0; round < loads.size() && !all.isEmpty(); round++) {
            if (free.isEmpty()) {
                free.addAll(all);
            }
            int best = -1;
            Person who = null;
            double least = Double.MAX_VALUE;
            for (int i = 0; i < out.length; i++) {
                Location from = loads.get(i).from();
                for (Person person : out[i] == null ? free : Set.<Person>of()) {
                    double far = person.at().getWorld().equals(from.getWorld()) ? person.at().distance(from) : 1e6;
                    far += watch.life().idle(person, from) ? 0 : 1e4;
                    if (far < least) {
                        least = far;
                        best = i;
                        who = person;
                    }
                }
            }
            Load load = loads.get(best);
            free.remove(who);
            out[best] = who.name();
            watch.life().errand(who, load.from(), load.to(), load.item());
        }
        return out;
    }

    /** Tells Civs who lives in the little houses, because they count for the town to grow. */
    private void reportResidents() {
        towns().forEach(t -> plugin.getCivsHook().reportResidents(t.name(), houseResidents(t.name())));
    }

    /** What Civs asks for the next type of town, or null when there is none. */
    TownGrowth growth(Player player, String town) {
        reportResidents();
        return plugin.getCivsHook().townGrowth(player, town);
    }

    // ---- works --------------------------------------------------------------

    /** What the town chose for this building; created on first use. */
    Work work(String town, ObraDefinition obra) {
        Work work = state.work(town, obra.id());
        if (work == null) {
            work = new Work(town, obra.id());
            work.placed = obra.fixedTown() != null;
            state.add(work);
        }
        return work;
    }

    /** The building stands; it may still have upgrades ahead. */
    boolean finished(String town, ObraDefinition obra) {
        return level(town, obra) > 0;
    }

    boolean begun(String town, ObraDefinition obra) {
        Work work = state.work(town, obra.id());
        return work != null && !work.untouched();
    }

    /** All the designs that serve the same purpose in the same ring, this one included. */
    List<ObraDefinition> designs(String town, ObraDefinition obra) {
        return obras(town).stream().filter(o -> o.ring() == obra.ring() && o.category().equals(obra.category()))
                .toList();
    }

    /** Wall that the town already began in the same ring, where only one fits; null when there is none. */
    ObraDefinition rival(String town, ObraDefinition obra) {
        return !obra.wall() ? null : designs(town, obra).stream().filter(o -> !o.equals(obra) && begun(town, o))
                .findFirst().orElse(null);
    }

    public record TownBonuses(int completedWorks, int totalLevels, boolean hasCastle, boolean hasMarket,
                              boolean hasKitchen, boolean hasDojo, boolean hasWall,
                              double incomeMultiplier, double saleMultiplier, int dailyKitBonus) {
        public static final TownBonuses NONE = new TownBonuses(0, 0, false, false, false, false, false, 1.0, 1.0, 0);
    }

    public ObraSynergy synergy() {
        return synergy;
    }

    public TownBonuses townBonuses(String townName) {
        if (townName == null || townName.isBlank() || state == null) {
            return TownBonuses.NONE;
        }
        List<ObraSynergy.WorkLevel> levels = new ArrayList<>();
        for (ObraDefinition obra : obras(townName)) {
            levels.add(new ObraSynergy.WorkLevel(obra.category(), level(townName, obra)));
        }
        return ObraSynergy.compute(levels);
    }

    /** 0 until the building stands. */
    int level(String town, ObraDefinition obra) {
        Work work = state.work(town, obra.id());
        return work == null ? 0 : obra.level(work.done);
    }

    int finishedCount(String town) {
        return (int) obras(town).stream().filter(o -> finished(town, o)).count();
    }

    /** Whether some building of the town grew enough to have who does this. */
    boolean has(String town, String role) {
        return obras(town).stream().anyMatch(o -> kind(o.category()).levels().stream().limit(level(town, o))
                .anyMatch(l -> l.role().equals(role)));
    }

    Book book(String town) {
        return state.book(town);
    }

    /** Extra share of experience where this player is, thanks to the town's monument. */
    public double fame(Player player) {
        String town = enabled() ? plugin.getCivsHook().townNameAt(player.getLocation()) : null;
        return town != null && has(town, "fama") ? config.getDouble("fame", 0.1) : 0;
    }

    /** Adds to the town's story, which the historian tells. */
    void count(String town, String what, int amount) {
        state.book(town).counts.merge(what, amount, Integer::sum);
        state.markDirty();
    }

    void changed() {
        state.markDirty();
    }

    /** How far the town is in something the historian keeps track of. */
    int metric(String town, String what) {
        return switch (what) {
            case "obras" -> finishedCount(town);
            case "niveis" -> obras(town).stream().mapToInt(o -> level(town, o)).sum();
            case "aneis" -> (int) IntStream.rangeClosed(1, openRings(town)).filter(r -> ringFinished(town, r)).count();
            case "pequenas" -> smallCount(town);
            case "esferas" -> spheres();
            default -> state.book(town).counts.getOrDefault(what, 0);
        };
    }

    /** Dragon balls of all the towns together. */
    int spheres() {
        return Math.min(ObraDragon.BALLS, state.all().stream().map(w -> w.town).distinct()
                .mapToInt(this::spheres).sum());
    }

    /** A town gets one for each kind of building that holds them, in each ring. */
    int spheres(String town) {
        return (int) obras(town).stream().filter(o -> o.sphere() && finished(town, o))
                .map(o -> o.ring() + o.category()).distinct().count();
    }

    boolean endOpen() {
        return state.endOpen;
    }

    void openEnd(boolean open) {
        state.endOpen = open;
        save();
    }

    /** Stage currently collecting deliveries, or null when finished, closed, unplaced or under construction. */
    Stage openStage(Work work, ObraDefinition obra) {
        return !work.placed || work.busy() || work.done >= obra.stages().size()
                || !ringOpen(work.town, obra.ring()) ? null : obra.stages().get(work.done);
    }

    private void tick() {
        findMasters();
        ensureNpcs();
        reportResidents();
        measureVisited();
        folk.collectTaxes();
        try {
            state.saveIfDirty();
        } catch (IOException e) {
            plugin.getLogger().warning("Não foi possível salvar obras-state.yml: " + e.getMessage());
        }
    }

    void save() {
        try {
            state.save();
        } catch (IOException e) {
            plugin.getLogger().warning("Não foi possível salvar obras-state.yml: " + e.getMessage());
        }
        terrainHistory.saveAll();
    }

    // ---- choices ------------------------------------------------------------

    private boolean locked(Player player, Work work, ObraDefinition obra) {
        if (refuse(player, work.town)) {
            return true;
        }
        if (!work.untouched()) {
            player.sendMessage("§eA obra já começou, então o lugar não muda mais.");
            return true;
        }
        if (!ringOpen(work.town, obra.ring())) {
            player.sendMessage("§eEsta obra abre quando a vila crescer até o anel " + obra.ring() + ".");
            return true;
        }
        return false;
    }

    /** Coins to change the blocks of the building: part of what its finished stages cost. */
    int repaintCost(Work work, ObraDefinition obra) {
        return (int) Math.round(config.getDouble("repaint-share", 0.25) * obra.stages().stream().limit(work.done)
                .mapToInt(s -> s.needs().getOrDefault(ObraDefinition.COINS, 0)).sum());
    }

    /** Changes the blocks, also of what already stands. */
    void choosePalette(Player player, Work work, ObraDefinition obra, String palette) {
        if (obra.fixedTown() != null || !palettes.containsKey(palette) || palette.equals(work.palette)
                || refuse(player, work.town)) {
            return;
        }
        if (work.busy() || running.contains(work.key())) {
            player.sendMessage("§eEspere os pedreiros terminarem para trocar os blocos.");
            return;
        }
        int cost = repaintCost(work, obra);
        if (cost > 0 && !folk.charge(player, cost)) {
            return;
        }
        String old = work.palette;
        work.palette = palette;
        if (work.done > 0) {
            work.repainting = old;
            if (repaint(work, obra)) {
                player.sendMessage("§a⚒ " + obra.name() + ": §fos pedreiros estão trocando os blocos.");
            } else {
                plugin.getVaultHook().deposit(player, cost);
                player.sendMessage("§cNão deu para trocar os blocos. Suas moedas voltaram.");
            }
        }
        save();
    }

    /** Swaps the blocks of the finished stages from the palette they had to the one in use now, if it can. */
    private boolean repaint(Work work, ObraDefinition obra) {
        if (!running.add(work.key())) {
            return false;
        }
        try {
            ObraModel raw = builder.instance(work.key());
            if (raw == null) {
                throw new IOException("modelo da obra perdido");
            }
            ObraModel built = new ObraModel(raw.palette(), raw.stages().subList(0, work.done));
            builder.repaint(built.painted(s -> paint(work.repainting, s)), built.painted(s -> paint(work.palette, s)),
                    world(), perTick() * REPAINT_PACE, () -> {
                        running.remove(work.key());
                        work.repainting = null;
                        save();
                        indexBuiltBlocks();
                    });
            return true;
        } catch (IOException | RuntimeException e) {
            work.palette = work.repainting;
            work.repainting = null;
            failed(work, e);
            return false;
        }
    }

    void chooseShape(Player player, Work work, ObraDefinition obra, String shape) {
        if (!obra.wall() || locked(player, work, obra)) {
            return;
        }
        TownSnapshot town = town(work.town);
        ObraDefinition rival = rival(work.town, obra);
        if (rival != null || town == null || town.radius() < wallRadius(obra) + 2) {
            player.sendMessage(rival != null ? "§eA vila já começou outra neste anel: " + rival.name() + "."
                    : "§eA vila ainda é pequena demais para esta muralha.");
            return;
        }
        raise(work, obra, shape, town);
        player.sendMessage("§a" + obra.name() + ": §f" + shape + "§a. Dá para trocar até a primeira entrega.");
    }

    /** This wall goes round the town, instead of any other that was only planned. */
    private void raise(Work work, ObraDefinition obra, String shape, TownSnapshot town) {
        designs(work.town, obra).forEach(o -> work(work.town, o).placed = false);
        work.shape = shape;
        work.gates = null;
        work.x = town.center().getBlockX();
        work.z = town.center().getBlockZ();
        work.placed = true;
        builder.dropInstance(work.key());
        save();
    }

    /** Places a building from a command: palette and then "x y z turns" or the wall's shape. */
    boolean put(Work work, ObraDefinition obra, String[] args) {
        if (!work.untouched() || args.length < 2 || !palettes.containsKey(args[0]) || obra.fixedTown() != null) {
            return false;
        }
        TownSnapshot town = town(work.town);
        if (obra.wall()) {
            if (!List.of(ObraWalls.ROUND, ObraWalls.SQUARE).contains(args[1]) || rival(work.town, obra) != null) {
                return false;
            }
            work.palette = args[0];
            raise(work, obra, args[1], town);
            return true;
        }
        try {
            work.x = Integer.parseInt(args[1]);
            work.y = Integer.parseInt(args[2]);
            work.z = Integer.parseInt(args[3]);
            work.turns = Math.floorMod(Integer.parseInt(args[4]), 4);
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return false;
        }
        work.palette = args[0];
        work.placed = true;
        builder.dropInstance(work.key());
        save();
        return true;
    }

    int wallRadius(ObraDefinition obra) {
        return config.getInt("obras." + obra.id() + ".radius", 58);
    }

    static Spot spot(Work work) {
        return new Spot(work.x, work.y, work.z, work.turns);
    }

    String paint(String palette, String blockState) {
        return palettes.getOrDefault(palette, palettes.get(Palette.DEFAULT)).apply(blockState);
    }

    /** Terrain around the town with everything that must be left alone marked as taken. */
    private void survey(TownSnapshot town, int radius, Work except, Consumer<ObraTerrain> then) {
        survey(town, radius, except, null, false, then);
    }

    /** {@code tiered}: an upper floor over other buildings is ground like any other. */
    private void survey(TownSnapshot town, int radius, Work except, Integer referenceY, boolean tiered,
                        Consumer<ObraTerrain> then) {
        ObraDefinition drawn = except == null ? null : obra(except.id);
        boolean wall = drawn != null && drawn.wall(); // it may pass right next to a work
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        ObraTerrain.scan(plugin, world(), cx, cz, radius, referenceY, terrain -> {
            if (terrain != null) {
                if (tiered) {
                    terrain.tiered();
                }
                if (!wall) {
                    designer.mover().clearScrap(world(), terrain, cx, cz, Math.min(radius, town.radius()),
                            new HashSet<>());
                }
                plugin.getCivsHook().regionRects(world()).forEach(r -> terrain.take(r[0], r[1], r[2], r[3], r[4]));
                try {
                    takeWorks(town.name(), except == null ? Set.of() : Set.of(except), terrain,
                            wall ? 0 : 1);
                    designer.reserve(world(), terrain);
                } catch (IOException e) {
                    plugin.getLogger().warning("Obras de " + town.name() + ": " + e.getMessage());
                }
            }
            then.accept(terrain);
        });
    }

    /** Walls that the town began or chose, and that can be drawn again now. */
    List<Work> walls(String town) {
        return state.works(town).stream().filter(w -> obra(w.id) != null && obra(w.id).wall() && w.placed
                && w.shape != null && mayTravel(w)).toList();
    }

    /** Great works with a place of their own that could go somewhere else. */
    List<Work> movable(String town) {
        return state.works(town).stream().filter(w -> obra(w.id) != null && !obra(w.id).wall() && w.placed
                && obra(w.id).fixedTown() == null && mayTravel(w)).toList();
    }

    /** Nothing goes on there, and it is known what was under it. */
    private boolean mayTravel(Work work) {
        try {
            boolean known = work.done == 0 || builder.instance(work.key()) != null;
            for (int stage = 0; stage < work.done; stage++) {
                known &= builder.hasBackup(work.key(), stage);
            }
            return known && !work.busy() && !running.contains(work.key());
        } catch (IOException e) {
            plugin.getLogger().warning("Obra " + work.key() + ": " + e.getMessage());
            return false;
        }
    }

    Rect rect(Work work) throws IOException {
        return ObraShape.of(builder.model(obra(work.id).model())).rect(spot(work));
    }

    /** Shows in the terrain the ground that will be there once these works are gone. */
    void bare(ObraTerrain terrain, Collection<Work> works) throws IOException {
        List<ObraModel> all = new ArrayList<>();
        for (Work work : works) {
            for (int stage = work.done - 1; stage >= 0; stage--) { // the first one saw the ground as it was
                ObraModel before = builder.before(work.key(), stage);
                if (before != null) {
                    all.add(before);
                }
            }
        }
        Map<Long, int[]> carried = new HashMap<>(); // what people put on a work goes with it, see ObraRefit
        for (Work work : works) {
            ObraModel now = work.done == 0 || obra(work.id) == null || obra(work.id).wall() ? null : builder.instance(work.key());
            if (now == null) {
                continue;
            }
            Set<ObraGrid.Pos> blocks = now.blocks().keySet();
            int[] heights = {blocks.stream().mapToInt(ObraGrid.Pos::y).min().orElse(0),
                blocks.stream().mapToInt(ObraGrid.Pos::y).max().orElse(-1) + ObraRefit.OVERHEAD};
            Rect r = rect(work);
            for (int x = r.minX(); x <= r.maxX(); x++) {
                for (int z = r.minZ(); z <= r.maxZ(); z++) {
                    carried.put(ObraTerraform.columnKey(x, z), heights);
                }
            }
        }
        bare(terrain, world(), all, carried);
    }

    /** Shows in the terrain what these copies of the world remember, the last ones over the others. */
    void bare(ObraTerrain terrain, World world, List<ObraModel> copies) {
        bare(terrain, world, copies, Map.of());
    }

    /** {@code carried}: between these heights, only what grows by itself is there. */
    private void bare(ObraTerrain terrain, World world, List<ObraModel> copies, Map<Long, int[]> carried) {
        Map<Long, Map<Integer, Material>> under = new HashMap<>();
        Map<Long, Integer> highest = new HashMap<>();
        for (ObraModel before : copies) {
            Map<Integer, Material> kinds = new HashMap<>();
            before.stages().get(0).forEach(e -> {
                long column = ObraTerraform.columnKey(e.x(), e.z());
                under.computeIfAbsent(column, k -> new HashMap<>()).put(e.y(), kinds.computeIfAbsent(e.state(),
                        k -> Material.matchMaterial(ObraGrid.name(before.palette().get(k)))));
                highest.merge(column, e.y(), Math::max);
            });
        }
        Material ring = plugin.getCivsHook().townRing();
        carried.keySet().forEach(column -> under.computeIfAbsent(column, k -> new HashMap<>()));
        under.forEach((column, known) -> {
            int x = ObraTerraform.columnX(column);
            int z = ObraTerraform.columnZ(column);
            int[] own = carried.get(column);
            terrain.reread(x, z, y -> {
                Material m = known.containsKey(y) ? known.get(y) : world.getType(x, y, z);
                return own != null && y >= own[0] && y <= own[1] && !ObraItems.natural(m) ? Material.AIR : m;
            }, world.getMinHeight(), Math.max(highest.getOrDefault(column, Integer.MIN_VALUE),
                    world.getHighestBlockYAt(x, z)), ring);
        });
    }

    /** Marks what the towns built or reserved here, so that other buildings stay away. */
    void reserve(World world, ObraTerrain terrain) {
        reserve(world, terrain, Set.of());
    }

    void reserve(World world, ObraTerrain terrain, Set<Work> except) {
        if (!enabled() || !world.equals(world())) {
            return;
        }
        for (TownSnapshot town : towns()) {
            try {
                takeWorks(town.name(), except, terrain, 1);
            } catch (IOException e) {
                plugin.getLogger().warning("Obras de " + town.name() + ": " + e.getMessage());
            }
        }
    }

    /** Works of the town that stand on an upper floor, over the ground that {@code terrain} shows. */
    Set<Work> upstairs(String town, ObraTerrain terrain) {
        Set<Work> out = new HashSet<>();
        for (Work work : state.works(town)) {
            Integer lid = work.placed ? terrain.lid(work.x, work.z) : null;
            if (lid != null && work.y > lid) {
                out.add(work);
            }
        }
        return out;
    }

    /** {@code margin}: columns around a work that stay free too. */
    private void takeWorks(String town, Set<Work> except, ObraTerrain terrain, int margin) throws IOException {
        for (ObraDefinition obra : obras(town)) {
            Work other = state.work(town, obra.id());
            if (other != null && except.contains(other)) {
                continue;
            }
            if (obra.fixedTown() != null) { // its place is reserved even before it is built
                takeColumns(builder.model(obra.model()), terrain);
            } else if (other != null && other.placed && !obra.wall()) {
                ObraShape shape = ObraShape.of(builder.model(obra.model()));
                Rect r = shape.rect(spot(other)).grow(margin);
                terrain.take(r.minX(), r.minZ(), r.maxX(), r.maxZ(), other.y + shape.maxY());
            } else if (other != null && other.away != null) { // it comes back
                ObraWalls.reserve(terrain, other.x, other.z, wallRadius(obra), other.shape);
            } else if (other != null && !other.untouched() && builder.instance(other.key()) != null) {
                takeColumns(builder.instance(other.key()), terrain);
            }
        }
    }

    static void takeColumns(ObraModel model, ObraTerrain terrain) {
        Set<Long> columns = new HashSet<>();
        model.stages().forEach(stage -> stage.forEach(e -> {
            if (columns.add(ObraBuilder.key(e.x(), 0, e.z()))) {
                terrain.take(e.x(), e.z(), e.x(), e.z());
            }
        }));
    }

    /** Reads the terrain, asks the master for good places and hands the building to the player's crosshair. */
    void place(Player player, Work work, ObraDefinition obra, int suggestion) {
        TownSnapshot town = town(work.town);
        if (obra.wall() || obra.fixedTown() != null || town == null || locked(player, work, obra)) {
            return;
        }
        if (!player.getWorld().equals(world())) {
            player.sendMessage("§eVá até " + work.town + " para escolher o lugar.");
            return;
        }
        suggestions(player, work, obra, (terrain, shape, spots) -> {
            if (!player.isOnline() || !player.getWorld().equals(world())) {
                return;
            }
            Spot previous = work.placed ? spot(work) : null;
            int tolerance = work.terraform ? Math.max(obra.tolerance(), ObraTerraform.MAX_SPREAD) : obra.tolerance();
            placement.start(player, new ObraPlacement.Request(obra.name(), shape, s -> paint(work.palette, s),
                    new ObraPlacement.Area(terrain, town.center().getBlockX(), town.center().getBlockZ(),
                            town.radius() + obra.beyond(), tolerance, "fica fora do anel aberto da vila",
                            work.terraform),
                    spots, suggestion, previous, at -> placed(player, work, obra, at)));
        });
    }

    interface Suggested {
        void accept(ObraTerrain terrain, ObraShape shape, List<Spot> spots);
    }

    /** Gives up on the building the player is placing; false when there is none. */
    boolean abandonPlacement(Player player) {
        return placement.abandon(player);
    }

    boolean togglePlacementSpec(Player player) {
        return placement.toggleSpec(player);
    }

    boolean placementSpecAction(Player player, String action) {
        return placement.specAction(player, action);
    }

    /** Best places for the building in the town, computed away from the main thread. */
    void suggestions(Player player, Work work, ObraDefinition obra, Suggested then) {
        TownSnapshot town = town(work.town);
        if (town == null) {
            return;
        }
        plugin.getHudMessageService().show(player, Component.text("§6O mestre está medindo o terreno..."));
        survey(town, town.radius() + obra.beyond() + 4, work, ObraTerrain.reference(player.getLocation()), true, terrain -> {
            if (terrain == null) {
                return;
            }
            ObraShape shape;
            try {
                shape = ObraShape.of(builder.model(obra.model()));
            } catch (IOException e) {
                plugin.getLogger().warning("Obra " + obra.id() + ": " + e.getMessage());
                return;
            }
            int tolerance = work.terraform ? Math.max(obra.tolerance(), ObraTerraform.MAX_SPREAD) : obra.tolerance();
            holdLots(world(), terrain, obra.category());
            Spot kept = lots(work.town).stream().filter(l -> l.obra().equals(obra.id())
                    && terrain.takenIn(l.rect().minX(), l.rect().minZ(), l.rect().maxX(), l.rect().maxZ()) == 0
                    && terrain.fit(l.rect().minX(), l.rect().minZ(), l.rect().maxX(), l.rect().maxZ()).spread()
                    <= tolerance)
                    .map(ObraLots.Lot::at).findFirst().orElse(null);
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                List<Spot> spots = new ArrayList<>(shape.suggest(terrain, town.center().getBlockX(),
                        town.center().getBlockZ(), town.radius() + obra.beyond(), town.radius(), tolerance,
                        SUGGESTIONS));
                if (kept != null) { // the place that was kept for it goes first
                    spots.remove(kept);
                    spots.addFirst(kept);
                    spots.subList(Math.min(SUGGESTIONS, spots.size()), spots.size()).clear();
                }
                Bukkit.getScheduler().runTask(plugin, () -> then.accept(terrain, shape, spots));
            });
        });
    }

    private void placed(Player player, Work work, ObraDefinition obra, Spot at) {
        if (locked(player, work, obra)) { // somebody delivered meanwhile
            return;
        }
        work.x = at.x();
        work.y = at.y();
        work.z = at.z();
        work.turns = at.turns();
        work.placed = true;
        builder.dropInstance(work.key());
        try {
            lots.covered(work.town, ObraShape.of(builder.model(obra.model())).rect(at).grow(1));
        } catch (IOException e) {
            plugin.getLogger().warning("Obra " + obra.id() + ": " + e.getMessage());
        }
        save();
        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.7f, 1.2f);
        player.sendMessage("§a⚒ " + obra.name() + " vai ficar aqui. §7Entregue o material ao Mestre de Obras para"
                + " começar. Dá para mudar de ideia até a primeira entrega.");
    }

    // ---- deliveries ---------------------------------------------------------

    List<org.bukkit.inventory.Inventory> ownedChests(Player player) {
        if (player == null) {
            return List.of();
        }
        List<CivsHook.RegionBounds> extra = designer == null ? List.of() : designer.ownedSmallBounds(player);
        return ObraStorage.ownedInventories(plugin, player, extra);
    }

    void deliverItems(Player player, Work work, ObraDefinition obra, String key) {
        Stage stage = openStage(work, obra);
        if (stage == null) {
            return;
        }
        int missing = stage.missing(key, work.paid);
        ObraStorage.TakeResult res = ObraStorage.take(player, ownedChests(player), key, missing);
        if (res.total() == 0) {
            player.sendMessage(missing == 0 ? Component.text("§aIsso já está completo.")
                    : Component.text("§eVocê não tem (nem nos seus baús): ").append(ObraItems.name(key)));
            return;
        }
        if (res.fromChests() > 0) {
            player.sendMessage("§7(" + res.fromChests() + " retirados dos seus baús)");
        }
        contribute(player, work, obra, key, res.total());
    }

    void deliverCoins(Player player, Work work, ObraDefinition obra, int wanted) {
        Stage stage = openStage(work, obra);
        if (stage == null || !plugin.getVaultHook().isEnabled()) {
            return;
        }
        int amount = (int) Math.min(Math.min(wanted, stage.missing(ObraDefinition.COINS, work.paid)),
                Math.floor(plugin.getVaultHook().getBalance(player)));
        Economy economy = plugin.getVaultHook().getEconomy();
        if (amount <= 0 || !economy.withdrawPlayer(player, amount).transactionSuccess()) {
            player.sendMessage("§eNada para entregar em moedas.");
            return;
        }
        contribute(player, work, obra, ObraDefinition.COINS, amount);
    }

    /**
     * A monster counts for the first building of the hunter's towns that asks for hunting, else the capital's.
     * Buildings that do not stand yet come before upgrades.
     */
    void countHunt(Player player, int worth) {
        List<String> names = new ArrayList<>(towns().stream()
                .filter(t -> t.members().contains(player.getUniqueId())).map(TownSnapshot::name).toList());
        names.add(capital());
        for (String town : names) {
            for (boolean upgrades : new boolean[]{false, true}) {
                for (Work work : state.works(town)) {
                    ObraDefinition obra = obra(work.id);
                    Stage stage = obra == null ? null : openStage(work, obra);
                    if (stage != null && work.done >= obra.base() == upgrades
                            && stage.missing(ObraDefinition.HUNT, work.paid) > 0) {
                        contribute(player, work, obra, ObraDefinition.HUNT,
                                Math.min(worth, stage.missing(ObraDefinition.HUNT, work.paid)));
                        return;
                    }
                }
            }
        }
    }

    /** Harder monsters count as more than one. */
    int huntWorth(Entity mob) {
        return Math.max(plugin.getWorldEventService().huntWorth(mob), plugin.getMonsterZones().huntWorth(mob));
    }

    private void contribute(Player player, Work work, ObraDefinition obra, String key, int amount) {
        Stage stage = obra.stages().get(work.done);
        work.paid.merge(key, amount, Integer::sum);
        String id = player.getUniqueId().toString();
        work.helpers.merge(id, stage.weight(key, amount), Double::sum);
        state.book(work.town).helped.merge(id, stage.weight(key, amount), Double::sum);
        state.markDirty();
        plugin.getHudMessageService().show(player, Component.text("§6" + obra.name() + " §7• ")
                .append(ObraItems.name(key)).append(Component.text(" §e" + work.paid.get(key) + "/" + stage.needs().get(key))));
        if (key.equals(ObraDefinition.HUNT)) {
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.4f);
        } else {
            player.playSound(player.getLocation(), Sound.BLOCK_WOOD_PLACE, 1f, 1f);
        }
        if (stage.complete(work.paid)) {
            work.building = true;
            if (work.done == 0 && work.terraform) {
                work.terraformBy = player.getUniqueId();
            }
            if (work.done == 0 && !obra.wall()) {
                try {
                    pickUp(player.getUniqueId(), rect(work), work.y);
                    clear(player.getUniqueId(), rect(work), work.y);
                } catch (IOException e) {
                    plugin.getLogger().warning("Obra " + work.id + ": " + e.getMessage());
                }
            }
            save();
            Bukkit.broadcast(Component.text("§6⚒ " + obra.name() + " §7(" + work.town + ")§f: a etapa §e"
                    + stage.name() + "§f está completa. A construção começou!"));
            build(work, obra);
        }
    }

    /** Crafting tables, torches and lights left where a work goes return to whoever ordered it. */
    void pickUp(UUID player, ObraShape.Rect r, int ground) {
        List<ItemStack> found = new ArrayList<>();
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                for (int y = Math.min(ground + REACH, world().getHighestBlockYAt(x, z)); y >= ground - ObraTerraform.MAX_SPREAD; y--) {
                    Block block = world().getBlockAt(x, y, z);
                    if (ObraItems.loose(block.getType())) {
                        found.add(new ItemStack(block.getType()));
                        block.setType(Material.AIR, false);
                    } else if (block.getType().isOccluding()) {
                        break;
                    }
                }
            }
        }
        if (!found.isEmpty()) {
            designer.give(player, found);
        }
    }

    /** Rubble that the master counted as free ground when it chose the place: it goes to whoever ordered the work. */
    private void clear(UUID player, ObraShape.Rect r, int ground) {
        int top = ground;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                top = Math.max(top, Math.min(ground + REACH, world().getHighestBlockYAt(x, z)));
            }
        }
        ObraSiteJudge.Report site = ObraSiteJudge.judge(r, ground - ObraTerraform.MAX_SPREAD, top,
                designer.mover().lookup(world()));
        if (site.verdict() != ObraSiteJudge.Verdict.CLEAR_SCRAP) {
            return;
        }
        List<ItemStack> found = new ArrayList<>();
        for (ObraGrid.Pos p : site.scrap()) {
            Block block = world().getBlockAt(p.x(), p.y(), p.z());
            if (block.getType().isItem()) {
                found.add(new ItemStack(block.getType()));
            }
            block.setType(Material.AIR, false);
        }
        designer.give(player, found);
    }

    /** Completes the open stage without deliveries (admin). */
    boolean forceStage(Work work, ObraDefinition obra) {
        if (openStage(work, obra) == null) {
            return false;
        }
        work.building = true;
        save();
        build(work, obra);
        return true;
    }

    // ---- construction -------------------------------------------------------

    private int perTick() {
        return Math.max(1, config.getInt("blocks-per-tick", 25));
    }

    Location evacuationPoint(String town) {
        Location master = master(town);
        return master != null ? master : world().getSpawnLocation();
    }

    /**
     * Hands over the building's blocks in world coordinates, settling it on the terrain the first time. They are
     * the ones of the catalogue; the palette comes later, so that it can change.
     */
    private void instance(Work work, ObraDefinition obra, Consumer<ObraModel> then) throws IOException {
        if (obra.fixedTown() != null) {
            then.accept(builder.model(obra.model()));
            return;
        }
        ObraModel known = builder.instance(work.key());
        TownSnapshot town = town(work.town);
        if (known != null || town == null) {
            then.accept(known);
            return;
        }
        if (obra.wall()) {
            drawWall(work, obra, town, then);
        } else {
            ObraShape shape = ObraShape.of(builder.model(obra.model()));
            int reach = Math.max(shape.maxX() - shape.minX(), shape.maxZ() - shape.minZ()) / 2 + 3;
            ObraTerrain.scan(plugin, world(), work.x, work.z, reach, terrain -> then.accept(
                    terrain == null ? null : settled(shape, spot(work), terrain, obra)));
        }
    }

    /** The building on its ground. Its cellar goes under whatever stands below, when it is on an upper floor. */
    ObraModel settled(ObraShape shape, Spot at, ObraTerrain terrain, ObraDefinition obra) {
        ObraModel model = shape.settled(at, s -> s, terrain, obra.base());
        if (obra.arena() == null || !terrain.deck(shape.rect(at))) {
            return model;
        }
        List<int[]> regions = plugin.getCivsHook().regionRects(world());
        return ObraCellar.sink(model, obra.base(), at.y() - ObraCellar.DEEP, world().getMinHeight() + 6, (x, y, z) -> {
            Material m = world().getType(x, y, z);
            return m.isSolid() && ObraItems.natural(m) && regions.stream().noneMatch(r -> x >= r[0] && x <= r[2]
                    && z >= r[1] && z <= r[3] && y <= r[4] && y >= 2 * r[5] - r[4]);
        });
    }

    /** Gates that the owner of the server fixed by hand for this wall, which nothing else changes. */
    Map<String, ObraWalls.Gate> fixedGates(String town, ObraDefinition obra) {
        Map<String, ObraWalls.Gate> gates = new HashMap<>();
        ConfigurationSection g = config.getConfigurationSection("towns." + town + ".gates." + obra.ring());
        if (g != null) {
            g.getKeys(false).forEach(side -> gates.put(side, new ObraWalls.Gate(g.getInt(side + ".shift"),
                    g.getInt(side + ".half-width", 2))));
        }
        return gates;
    }

    void drawWall(Work work, ObraDefinition obra, TownSnapshot town, Consumer<ObraModel> then) {
        int r = wallRadius(obra);
        List<int[]> keep = new ArrayList<>();
        for (String box : config.getStringList("towns." + town.name() + ".keep")) {
            keep.add(Arrays.stream(box.split(",")).mapToInt(n -> Integer.parseInt(n.trim())).toArray());
        }
        Map<String, ObraWalls.Gate> fixed = fixedGates(town.name(), obra);
        survey(town, ObraWalls.reach(r), work, terrain -> {
            if (terrain == null) {
                then.accept(null);
                return;
            }
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                Map<String, ObraWalls.Gate> gates = new HashMap<>(work.gates != null ? ObraGates.parse(work.gates)
                        : ObraGates.choose(terrain, work.x, work.z, r, ObraWalls.ROUND.equals(work.shape), fixed,
                                List.of()));
                gates.putAll(fixed);
                ObraWalls.Wall drawn = ObraWalls.generate(terrain, work.x, work.z, r, work.shape, obra.wallStyle(),
                        gates);
                ObraModel wall = drawn.model();
                ObraModel around = new ObraModel(wall.palette(), wall.stages().stream().map(stage -> stage.stream()
                        .filter(e -> keep.stream().noneMatch(b -> e.x() >= b[0] && e.y() >= b[1] && e.z() >= b[2]
                                && e.x() <= b[3] && e.y() <= b[4] && e.z() <= b[5])).toList()).toList());
                Bukkit.getScheduler().runTask(plugin, () -> {
                    work.posts.clear();
                    work.posts.addAll(drawn.posts());
                    work.gates = ObraGates.text(gates);
                    then.accept(around);
                });
            });
        });
    }

    private void build(Work work, ObraDefinition obra) {
        if (!running.add(work.key())) {
            return;
        }
        int stage = work.done;
        try {
            if (stage == 0 && work.terraform && !obra.wall() && obra.fixedTown() == null
                    && builder.instance(work.key()) == null) {
                buildWithTerraform(work, obra, stage);
                return;
            }
            instance(work, obra, model -> {
                try {
                    if (model == null) {
                        throw new IOException("terreno ou vila indisponível");
                    }
                    if (obra.fixedTown() == null) {
                        builder.saveInstance(work.key(), model);
                    }
                    ObraModel painted = model.painted(s -> paint(work.palette, s));
                    builder.build(work.key(), painted, stage, world(), perTick(), evacuationPoint(work.town), () -> {
                        running.remove(work.key());
                        index(painted, stage);
                        stageBuilt(work, obra, stage);
                    });
                } catch (IOException | RuntimeException e) {
                    failed(work, e);
                }
            });
        } catch (IOException | RuntimeException e) {
            failed(work, e);
        }
    }

    private void buildWithTerraform(Work work, ObraDefinition obra, int stage) throws IOException {
        ObraShape shape = ObraShape.of(builder.model(obra.model()));
        Spot at = spot(work);
        int reach = Math.max(shape.maxX() - shape.minX(), shape.maxZ() - shape.minZ()) / 2 + 3 + ObraTerraform.MARGIN;
        Integer cave = ObraTerrain.reference(world(), work.x, work.y - 1, work.z);
        ObraTerrain.scan(plugin, world(), work.x, work.z, reach, cave, terrain -> {
            try {
                if (terrain == null) {
                    throw new IOException("terreno indisponível");
                }
                ObraTerraform.Plan tfPlan = ObraTerraform.planInWorld(shape.rect(at), at.y() - 1, world(), terrain,
                        ObraTerraform.MARGIN, shape.maxY() + 4, cave != null, at.turns(),
                        b -> ObraItems.natural(b.getType()) && built(b) == null
                                && (designer == null || designer.built(b) == null)
                                && !(plugin.getCivsHook() != null && plugin.getCivsHook().isInRegion(b.getLocation())));
                tfPlan.targetHeights().forEach((k, targetY) ->
                        terrain.setGround(ObraTerraform.columnX(k), ObraTerraform.columnZ(k), targetY));
                ObraModel model = settled(shape, at, terrain, obra);
                builder.saveInstance(work.key(), model);
                ObraModel painted = model.painted(s -> paint(work.palette, s));
                Runnable runBuild = () -> builder.build(work.key(), painted, stage, world(), perTick(),
                        evacuationPoint(work.town), () -> {
                            running.remove(work.key());
                            index(painted, stage);
                            stageBuilt(work, obra, stage);
                        });
                if (!tfPlan.isEmpty()) {
                    UUID recipient = work.terraformBy;
                    builder.terraform(tfPlan.toModel(), world(), perTick(), evacuationPoint(work.town),
                            tfPlan.filledDirt(), drops -> {
                                if (!drops.isEmpty() && recipient != null) {
                                    if (designer != null) {
                                        designer.give(recipient, drops);
                                    } else {
                                        Player online = Bukkit.getPlayer(recipient);
                                        if (online != null) {
                                            drops.forEach(item -> ObraItems.give(online, item));
                                        }
                                    }
                                    Player p = Bukkit.getPlayer(recipient);
                                    if (p != null) {
                                        int total = drops.stream().mapToInt(ItemStack::getAmount).sum();
                                        p.sendMessage("§a⛏ Terraformação concluída! §f" + total
                                                + " blocos escavados devolvidos (ou guardados em §b/obra caixa§f).");
                                    }
                                }
                            }, runBuild);
                } else {
                    runBuild.run();
                }
            } catch (IOException | RuntimeException e) {
                failed(work, e);
            }
        });
    }

    private void failed(Work work, Exception e) {
        running.remove(work.key());
        plugin.getLogger().warning("Obra " + work.key() + " não pôde ser construída: " + e.getMessage());
    }

    private void stageBuilt(Work work, ObraDefinition obra, int index) {
        Stage stage = obra.stages().get(index);
        double total = work.helpers.values().stream().mapToDouble(Double::doubleValue).sum();
        work.helpers.forEach((id, weight) -> stage.skillXp().forEach((skill, xp) ->
                state.pendingXp.computeIfAbsent(id, k -> new LinkedHashMap<>())
                        .merge(skill, xp * weight / total, Double::sum)));
        work.helpers.forEach((id, weight) -> {
            if (weight >= total * HELPED_SHARE) {
                state.pendingXp.computeIfAbsent(id, k -> new LinkedHashMap<>()).merge(STAGES, 1.0, Double::sum);
            }
        });
        work.done = index + 1;
        work.building = false;
        work.paid.clear();
        work.helpers.clear();
        save();
        Bukkit.getOnlinePlayers().forEach(this::payPendingXp);

        int level = level(work.town, obra);
        String news = kind(obra.category()).level(level).gives();
        boolean ball = level == 1 && obra.sphere()
                && designs(work.town, obra).stream().filter(o -> finished(work.town, o)).count() == 1;
        String subtitle = level == 0 ? "§fEtapa pronta: " + stage.name()
                : level > 1 ? "§eNível " + level + "§f: " + news
                : ball ? "§fObra concluída. O reino ganhou uma esfera do dragão!" : "§fObra concluída!";
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.showTitle(Title.title(Component.text("§6" + obra.name()), Component.text(subtitle)));
            player.playSound(player.getLocation(), level > 0 ? Sound.UI_TOAST_CHALLENGE_COMPLETE
                    : Sound.BLOCK_ANVIL_USE, 1f, 1f);
        }
        if (level > 0) {
            Bukkit.broadcast(Component.text("§6⚒ " + obra.name() + " §7(" + work.town + ")§f: §e★ nível " + level
                    + (news.isEmpty() ? "" : "§f. " + news + ".")));
            TownSnapshot townSnap = obra.fixedTown() != null ? town(work.town) : null;
            Location cineCenter = townSnap != null ? townSnap.center()
                    : new Location(world(), work.x + 0.5, work.y, work.z + 0.5);
            int cineRadius = 12;
            if (obra.wall()) {
                cineRadius = Math.min(28, wallRadius(obra));
            } else if (obra.fixedTown() == null) {
                try {
                    ObraShape shape = ObraShape.of(builder.model(obra.model()));
                    int span = Math.max(shape.maxX() - shape.minX(), shape.maxZ() - shape.minZ());
                    cineRadius = Math.max(8, Math.min(28, span / 2));
                } catch (IOException ignored) {
                    cineRadius = 12;
                }
            }
            cinematic.playNearby(cineCenter, cineRadius, work.turns, obra.name(), subtitle, 110, 96.0);
        }
        ensureNpcs();
        if (level == 1) {
            announceRing(work.town, obra.ring());
        }
        if (ball) {
            dragon.gathered();
        }
        if (level == 1 && !obra.wall() && work.autoPath) {
            try {
                ObraShape shape = obra.fixedTown() != null ? null : ObraShape.of(builder.model(obra.model()));
                int r = shape == null ? 6 : Math.max(shape.maxX() - shape.minX(), shape.maxZ() - shape.minZ()) / 2;
                ObraModel placed = obra.fixedTown() != null ? null : standing(work, obra);
                ObraPather.Point entry = ObraPather.entranceOf(placed, work.x, work.z, r, work.turns, work.y, null).at();
                connectPath(null, world(), work.town, entry, ObraPather.Style.forPalette(work.palette));
            } catch (IOException e) {
                plugin.getLogger().warning("Caminho automático de " + work.key() + ": " + e.getMessage());
            }
        }
    }

    // ---- auto pather --------------------------------------------------------

    void connectPath(Player requester, World targetWorld, String town, ObraPather.Point start,
                     ObraPather.Style style) {
        if (targetWorld == null || start == null) {
            return;
        }
        int radius = ObraPather.DEFAULT_MAX_DISTANCE;
        Integer refY = requester != null ? ObraTerrain.reference(requester.getLocation()) : null;
        ObraTerrain.scan(plugin, targetWorld, start.x(), start.z(), radius + 4, refY, terrain -> {
            if (terrain == null) {
                if (requester != null && requester.isOnline()) {
                    requester.sendMessage("§cNão deu para ler o terreno para traçar o caminho.");
                }
                return;
            }
            plugin.getCivsHook().regionRects(targetWorld).forEach(r -> terrain.take(r[0], r[1], r[2], r[3]));
            reserve(targetWorld, terrain);
            if (designer != null) {
                designer.reserve(targetWorld, terrain);
            }
            List<ObraPather.Point> goals = pathGoals(targetWorld, town, start);
            if (goals.isEmpty()) {
                if (requester != null && requester.isOnline()) {
                    requester.sendMessage("§eNenhuma construção próxima encontrada para ligar um caminho.");
                }
                return;
            }
            ObraWays.Trim trim = trim(town);
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                List<ObraPather.Point> unreached = new ArrayList<>();
                ObraModel way = ObraWays.network(terrain, null, goals.stream().filter(g -> terrain.inside(g.x(), g.z()))
                        .toList(), List.of(), Map.of(start, style), Map.of(), List.of(), trim, radius, false, unreached);
                ObraModel model = unreached.isEmpty() ? way : null;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (model == null || model.stages().get(0).isEmpty()) {
                        if (requester != null && requester.isOnline()) {
                            requester.sendMessage("§eNão foi possível encontrar um caminho livre até outra construção.");
                        }
                        return;
                    }
                    String townKey = town == null || town.isBlank() ? targetWorld.getName() : town;
                    String pathId = roadPrefix(townKey) + Long.toString(System.currentTimeMillis(), 36);
                    try {
                        builder.saveInstance(pathId, model);
                        state.lastPath.put(townKey, pathId);
                        save();
                        Location ev = new Location(targetWorld, start.x() + 0.5,
                                terrain.surface(start.x(), start.z()) + 1, start.z() + 0.5);
                        builder.buildPath(pathId, model, targetWorld, Math.max(15, perTick()), ev,
                                this::isPathReplaceable, changed -> {
                                    if (requester != null && requester.isOnline()) {
                                        if (changed > 0) {
                                            requester.sendMessage("§a🛤 Caminho automático pronto (" + changed
                                                    + " blocos alterados)! §7Desfaça com §f/obra caminhos desfazer§7.");
                                        } else {
                                            requester.sendMessage("§e🛤 Caminho já estava pavimentado ou bloqueado "
                                                    + "por construções.");
                                        }
                                    }
                                });
                    } catch (IOException e) {
                        plugin.getLogger().warning("Caminho automático " + pathId + ": " + e.getMessage());
                    }
                });
            });
        });
    }

    boolean isPathReplaceable(Block b) {
        return (ObraItems.natural(b.getType()) || builder.step(b)) && free(b);
    }

    /** Takes the drawing of a town plan off the ground that the player sees. */
    void hidePlan(Player player) {
        if (designer != null && designer.enabled()) {
            designer.planner().hide(player);
        }
    }

    /** The inside of a building that stands, where no hill may come back. */
    boolean room(Block b) {
        return enabled() && b.getWorld().equals(world()) && rooms.contains(b.getBlockKey())
                || designer != null && designer.room(b);
    }

    /** No building stands there. */
    boolean free(Block b) {
        return built(b) == null && (designer == null || designer.built(b) == null)
                && !builder.kept(b);
    }

    private List<ObraPather.Point> pathGoals(World targetWorld, String town, ObraPather.Point exclude) {
        List<ObraPather.Point> goals = new ArrayList<>();
        if (town != null && !town.isBlank()) {
            TownSnapshot snap = town(town);
            if (snap != null && snap.center().getWorld().equals(targetWorld)) {
                ObraPather.Point center = new ObraPather.Point(snap.center().getBlockX(), snap.center().getBlockZ());
                if (Math.hypot(center.x() - exclude.x(), center.z() - exclude.z()) >= 6) {
                    goals.add(center);
                }
            }
            Location masterLoc = master(town);
            if (masterLoc != null && masterLoc.getWorld().equals(targetWorld)) {
                ObraPather.Point m = new ObraPather.Point(masterLoc.getBlockX(), masterLoc.getBlockZ());
                if (Math.hypot(m.x() - exclude.x(), m.z() - exclude.z()) >= 6) {
                    goals.add(m);
                }
            }
            for (Work w : state.works(town)) {
                ObraDefinition o = obra(w.id);
                if (o != null && w.placed && !o.wall()) {
                    ObraPather.Point p = new ObraPather.Point(w.x, w.z);
                    if (Math.hypot(p.x() - exclude.x(), p.z() - exclude.z()) >= 6) {
                        goals.add(p);
                    }
                }
            }
        }
        if (designer != null) {
            goals.addAll(designer.buildingEntrances(targetWorld, town, exclude));
        }
        return goals;
    }

    void connectNearestPath(Player player, String town) {
        if (!player.getWorld().equals(world()) && (town == null || town.isBlank())) {
            player.sendMessage("§eVá até o mundo das obras para ligar caminhos.");
            return;
        }
        ObraPather.Point here = new ObraPather.Point(player.getLocation().getBlockX(), player.getLocation().getBlockZ());
        ObraPather.Style style = ObraPather.Style.VILLAGE;
        player.sendMessage("§6🛤 Traçando caminho até a construção ou estrada mais próxima...");
        connectPath(player, player.getWorld(), town, here, style);
    }

    String undoLastPath(Player player, String town) {
        String townKey = town == null || town.isBlank() ? player.getWorld().getName() : town;
        String pathId = state.lastPath.get(townKey);
        if (pathId == null) {
            return "§eNão há caminho automático recente para desfazer em " + townKey + ".";
        }
        try {
            ObraModel model = builder.instance(pathId);
            if (model == null) {
                state.lastPath.remove(townKey);
                save();
                return "§eO registro do último caminho não foi encontrado.";
            }
            boolean started = builder.undo(pathId, model, List.of(model), 0, player.getWorld(),
                    Math.max(15, perTick()), player.getLocation(), () -> {
                        builder.dropInstance(pathId);
                        state.lastPath.remove(townKey);
                        save();
                        if (player.isOnline()) {
                            player.sendMessage("§a🛤 Último caminho automático desfeito.");
                        }
                    });
            return started ? "§6🛤 Desfazendo o último caminho automático..." : "§eNão há backup para desfazer.";
        } catch (IOException e) {
            plugin.getLogger().warning("Desfazer caminho " + pathId + ": " + e.getMessage());
            return "§cFalhou ao desfazer o caminho: " + e.getMessage();
        }
    }

    void toggleTerraform(Player player, Work work) {
        if (refuse(player, work.town)) {
            return;
        }
        work.terraform = !work.terraform;
        if (designer != null) {
            designer.setPrefersTerraform(player, work.terraform);
        }
        save();
    }

    void toggleAutoPath(Player player, Work work) {
        if (refuse(player, work.town)) {
            return;
        }
        work.autoPath = !work.autoPath;
        if (designer != null) {
            designer.setPrefersAutoPath(player, work.autoPath);
        }
        save();
    }

    boolean prefersAutoPath(Player player) {
        return designer != null && designer.prefersAutoPath(player);
    }

    void togglePrefersAutoPath(Player player) {
        if (designer != null) {
            designer.setPrefersAutoPath(player, !designer.prefersAutoPath(player));
        }
    }

    /** Upgrades saved models and pairs adjacent single chests across all kingdom works and player buildings. */
    void upgradeExistingChests(org.bukkit.command.CommandSender sender) {
        int kingdomCount = 0;
        List<ObraGrid.Pos> kingdomChests = new ArrayList<>();
        for (Work work : state.all()) {
            ObraDefinition obra = obra(work.id);
            if (obra == null || work.done == 0 || obra.fixedTown() != null) {
                continue;
            }
            try {
                ObraModel raw = builder.instance(work.key());
                if (raw == null) {
                    continue;
                }
                ObraModel upgraded = ObraGrid.pairChestsInModel(raw);
                builder.saveInstance(work.key(), upgraded);
                upgraded.blocks().forEach((p, stateName) -> {
                    String n = ObraGrid.name(stateName);
                    if (n.equals("chest") || n.equals("trapped_chest")) {
                        kingdomChests.add(p);
                    }
                });
                kingdomCount++;
            } catch (IOException e) {
                plugin.getLogger().warning("Atualizar baús de " + work.key() + ": " + e.getMessage());
            }
        }
        int finalKingdomCount = kingdomCount;
        Runnable next = () -> {
            if (designer != null) {
                designer.upgradeExistingChests(sender);
            }
        };
        if (!kingdomChests.isEmpty() && world() != null) {
            builder.pairChestsInArea(world(), kingdomChests, paired -> {
                sender.sendMessage("§a⚒ Obras da vila: §f" + finalKingdomCount + " verificadas, §e" + paired
                        + "§f baús duplos formados.");
                next.run();
            });
        } else {
            next.run();
        }
    }

    /** Called when something that counts for the ring was finished. */
    private void announceRing(String town, int ring) {
        if (ringFinished(town, ring)) {
            Bukkit.broadcast(Component.text("§6★ O anel " + ring + " de " + town + " está completo!"
                    + (town.equalsIgnoreCase(capital()) ? " §fA vila já pode crescer." : "")));
        }
    }

    /** A little building is ready or gone. */
    void smallChanged(String town, boolean built) {
        ensureNpcs();
        reportResidents();
        int count = smallCount(town);
        for (int ring = 1; built && ring <= openRings(town); ring++) {
            if (count == smallNeeded(ring)) {
                announceRing(town, ring);
            }
        }
    }

    void payPendingXp(Player player) {
        if (state == null || !plugin.getCivsHook().isEnabled()) {
            return;
        }
        Map<String, Double> xp = state.pendingXp.remove(player.getUniqueId().toString());
        if (xp != null) {
            Double stages = xp.remove(STAGES);
            xp.forEach((skill, amount) -> plugin.getCivsHook().addSkillXp(player, skill, amount));
            if (!xp.isEmpty()) {
                player.sendMessage("§6⚒ Sua ajuda nas obras rendeu experiência de construção.");
            }
            save();
            if (stages != null) {
                plugin.getQuestManager().handleObraStage(player, stages.intValue());
            }
        }
    }

    /** Removes the last finished stage (admin). Deliveries are not returned. */
    boolean undoStage(Work work, ObraDefinition obra) throws IOException {
        if (work.busy() || work.done == 0 || !running.add(work.key())) {
            return false;
        }
        boolean started = false;
        try {
            ObraModel model = standing(work, obra);
            started = model != null && builder.undo(work.key(), model, looks(work, obra), work.done - 1, world(),
                    perTick(), evacuationPoint(work.town), () -> {
                        running.remove(work.key());
                        work.done--;
                        work.paid.clear();
                        work.helpers.clear();
                        if (work.done == 0 && obra.fixedTown() == null) {
                            builder.dropInstance(work.key()); // may be placed elsewhere now
                            work.posts.clear();
                        }
                        save();
                        indexBuiltBlocks();
                        ensureNpcs();
                    });
            return started;
        } finally {
            if (!started) {
                running.remove(work.key());
            }
        }
    }

    /** The building as it stands in the world, or null when it was not settled yet. */
    ObraModel standing(Work work, ObraDefinition obra) throws IOException {
        ObraModel raw = unpainted(work, obra);
        return raw == null ? null : raw.painted(s -> paint(work.palette, s));
    }

    /** The great works of a town as an inspection sees them: their walls follow the ground, so nobody digs around. */
    List<ObraInspect.Building> standing(String town) {
        List<ObraInspect.Building> out = new ArrayList<>();
        for (Work work : state.works(town)) {
            ObraDefinition obra = obra(work.id);
            try {
                ObraModel model = obra == null || work.done == 0 ? null : standing(work, obra);
                if (model != null) {
                    int stages = Math.min(work.done, model.stages().size());
                    out.add(ObraInspect.building(obra.name(), new ObraModel(model.palette(),
                            model.stages().subList(0, stages)), work.y, false, false));
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Obra " + work.key() + ": " + e.getMessage());
            }
        }
        return out;
    }

    private ObraModel unpainted(Work work, ObraDefinition obra) throws IOException {
        return obra.fixedTown() != null ? builder.model(obra.model()) : builder.instance(work.key());
    }

    List<ObraModel> looks(Work work, ObraDefinition obra) throws IOException {
        ObraModel raw = unpainted(work, obra);
        return palettes.keySet().stream().map(p -> raw.painted(s -> paint(p, s))).toList();
    }

    /** What the buildings put there, or null when the place is not theirs. */
    Material built(Block block) {
        return enabled() && block.getWorld().equals(world()) ? builtBlocks.get(block.getBlockKey()) : null;
    }

    /** Stops tracking a block after it was broken and dropped normally (prevents duplication on dismantle). */
    void forgetBuilt(Block block) {
        if (enabled() && block != null && block.getWorld().equals(world())) {
            builtBlocks.remove(block.getBlockKey());
        }
    }

    void indexBuiltBlocks() {
        builtBlocks.clear();
        rooms.clear();
        for (Work work : state.all()) {
            ObraDefinition obra = obra(work.id);
            if (obra == null || work.done == 0) {
                continue;
            }
            try {
                ObraModel model = standing(work, obra);
                for (int i = 0; model != null && i < Math.min(work.done, model.stages().size()); i++) {
                    index(model, i);
                }
                if (model != null) {
                    rooms.addAll(ObraBuilder.rooms(model, work.done));
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Obra " + work.key() + ": " + e.getMessage());
            }
        }
    }

    void index(ObraModel model, int stage) {
        List<Material> materials = ObraBuilder.states(model).stream().map(BlockData::getMaterial).toList();
        for (ObraModel.Entry e : model.stages().get(stage)) {
            Material material = materials.get(e.state());
            if (!material.isAir()) {
                builtBlocks.put(ObraBuilder.key(e.x(), e.y(), e.z()), material);
            }
        }
    }

    /** Shows the building with what is being paid for, only to this player and for a few seconds. */
    void preview(Player player, Work work, ObraDefinition obra) {
        preview(player, work, obra, work.palette, Math.max(obra.base(), work.done + 1));
    }

    /** What stands, in other blocks. */
    void previewPalette(Player player, Work work, ObraDefinition obra, String palette) {
        preview(player, work, obra, palette, work.done == 0 ? obra.base() : work.done);
    }

    private void preview(Player player, Work work, ObraDefinition obra, String palette, int stages) {
        World world = world();
        if (!work.placed) {
            return;
        }
        if (!player.getWorld().equals(world)) {
            player.sendMessage("§eVá até " + work.town + " para ver a prévia.");
            return;
        }
        if (!previewing.add(player.getUniqueId())) {
            player.sendMessage("§eA prévia atual ainda está aparecendo.");
            return;
        }
        player.closeInventory();
        hidePlan(player);
        try {
            instance(work, obra, model -> {
                if (model == null || !player.isOnline() || !player.getWorld().equals(world)) {
                    previewing.remove(player.getUniqueId());
                    return;
                }
                Map<Position, BlockData> ghost = ObraPlacement.ghost(new ObraModel(model.palette(),
                        model.stages().subList(0, Math.min(model.stages().size(), stages)))
                        .painted(s -> paint(palette, s)));
                player.sendMultiBlockChange(ghost);
                player.sendMessage("§bPrévia de " + obra.name() + ": §faparece só para você por 20 segundos, em "
                        + work.x + ", " + work.z + ". Ande para longe e volte se algo não aparecer.");
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    previewing.remove(player.getUniqueId());
                    if (player.isOnline() && player.getWorld().equals(world)) {
                        ObraPlacement.restore(player, ghost.keySet());
                        ObraPlacement.restoreLater(plugin, player, ghost.keySet());
                    }
                }, PREVIEW_TICKS);
            });
        } catch (IOException e) {
            previewing.remove(player.getUniqueId());
            plugin.getLogger().warning("Prévia de " + obra.id() + ": " + e.getMessage());
        }
    }

    // ---- npcs ---------------------------------------------------------------

    Location master(String town) {
        String at = state.masters.get(town);
        return location(at != null ? at : config.getString("towns." + town + ".master", ""));
    }

    /** Gives a master builder to every town that has none, on a free spot near its middle. */
    private void findMasters() {
        for (TownSnapshot town : towns()) {
            if (master(town.name()) != null || !searchingMaster.add(town.name())) {
                continue;
            }
            survey(town, 20, null, terrain -> {
                searchingMaster.remove(town.name());
                Location at = terrain == null ? null : standingPlace(town, terrain);
                if (at != null) {
                    moveMaster(town.name(), at);
                }
            });
        }
    }

    private Location standingPlace(TownSnapshot town, ObraTerrain terrain) {
        int cx = town.center().getBlockX();
        int cz = town.center().getBlockZ();
        for (int r = 4; r < 19; r++) {
            for (int x = -r; x <= r; x++) {
                for (int z = -r; z <= r; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != r || terrain.takenIn(cx + x - 1, cz + z - 1,
                            cx + x + 1, cz + z + 1) > 0 || terrain.water(cx + x, cz + z)) {
                        continue;
                    }
                    Block feet = world().getBlockAt(cx + x, terrain.floor(cx + x, cz + z) + 1, cz + z);
                    if (feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable()) {
                        Location at = feet.getLocation().add(0.5, 0, 0.5);
                        at.setDirection(town.center().toVector().subtract(at.toVector()).setY(0));
                        return ObraPeople.snapToGround(at);
                    }
                }
            }
        }
        return null;
    }

    private Location point(Work work, ObraDefinition obra, String raw) {
        if (obra.fixedTown() != null) {
            return location(raw);
        }
        try {
            double[] p = ObraShape.of(builder.model(obra.model())).point(raw, spot(work));
            return p == null ? null : new Location(world(), p[0], p[1], p[2], (float) p[3], 0f);
        } catch (IOException e) {
            return null;
        }
    }

    /** Everybody who should be at work now. */
    private List<Person> everybody() {
        List<Person> out = new ArrayList<>();
        for (TownSnapshot town : towns()) {
            out.add(new Person(MASTER, town.name(), "", "Mestre de Obras", "Obras da vila", "toolsmith", "", null,
                    master(town.name())));
            for (Work work : state.works(town.name())) {
                ObraDefinition obra = obra(work.id);
                if (obra != null) {
                    obra.npcs().headMap(obra.level(work.done), true).forEach((level, npc) ->
                            out.addAll(workers(work, obra, kind(obra.category()).level(level), npc)));
                }
            }
            if (designer != null) {
                out.addAll(designer.residents(town.name()));
            }
        }
        out.removeIf(p -> p.at() == null);
        return party == null ? out : party.seat(out);
    }

    // ---- the party at the tavern --------------------------------------------

    /**
     * Everybody but the guards of the walls leaves the towns for these places, coming in through the gate; empty when
     * the works are off. Returns how many places were taken.
     */
    public int partyBegins(List<Location> seats, Location gate) {
        if (!enabled() || world() == null) {
            return 0;
        }
        watch.life().release();
        party = new ObraParty(seats, gate);
        people.caps(true);
        ensureNpcs();
        return party.taken();
    }

    public void partyEnds() {
        if (party == null) {
            return;
        }
        watch.life().release();
        party = null;
        people.caps(false);
        ensureNpcs();
    }

    /** The party that has everybody away from the towns, or null. */
    ObraParty party() {
        return party;
    }

    /** The effects of a town's feast, for this many seconds. */
    public void feed(Player player, int seconds) {
        applyEffects(player, ObraDefinition.section(config, "feast").getStringList("effects"), seconds);
    }

    public List<String> townNames() {
        return towns().stream().map(TownSnapshot::name).toList();
    }

    public Mannequin visitor(Location at, String skin, String name, String about) {
        return people.visitor(at, skin, name, about);
    }

    private List<Person> workers(Work work, ObraDefinition obra, ObraKind.Level does, Npc npc) {
        if (!obra.wall()) {
            return List.of(worker(work, does, npc, work.id, point(work, obra, npc.at())));
        }
        List<Person> out = new ArrayList<>();
        posts(work, does.role()).forEach(at ->
                out.add(worker(work, does, npc, work.id + "#" + out.size(), at)));
        return out;
    }

    private static Person worker(Work work, ObraKind.Level does, Npc npc, String place, Location at) {
        return new Person(does.role(), work.town, place, npc.name(), does.title(), npc.profession(), npc.says(),
                npc.outfit(), at);
    }

    /** Where the wall keeps its people and armed towers. */
    private List<Location> posts(Work work, String role) {
        return work.posts.stream().filter(p -> p.startsWith(role + " "))
                .map(p -> location(p.substring(role.length() + 1))).toList();
    }

    /** Towers that shoot, from every wall that got them. */
    List<Location> towers() {
        List<Location> out = new ArrayList<>();
        for (Work work : state.all()) {
            ObraDefinition obra = obra(work.id);
            if (obra != null && obra.wall() && kind(obra.category()).levels().stream().limit(obra.level(work.done))
                    .anyMatch(l -> l.role().equals(ObraWalls.TOWER))) {
                out.addAll(posts(work, ObraWalls.TOWER));
            }
        }
        return out;
    }

    /** Middle of the tournament floor of the building this person works in, or null. */
    Location arenaOf(Person person) {
        ObraDefinition obra = obra(person.place());
        Work work = obra == null ? null : state.work(person.town(), obra.id());
        Location at = work == null || obra.arena() == null ? null : point(work, obra, obra.arena());
        if (at == null || obra.fixedTown() != null || at.getY() > work.y - ObraCellar.DEEP) {
            return at;
        }
        try {
            ObraModel built = builder.instance(work.key());
            return built == null ? at : at.subtract(0, ObraCellar.depth(built, builder.model(obra.model()), work.y), 0);
        } catch (IOException e) {
            return at;
        }
    }

    void ensureNpcs() {
        if (!enabled()) {
            return;
        }
        people.ensure(world(), everybody());
        Map<String, ObraPeople.Sign> signs = new LinkedHashMap<>();
        for (Work work : state.all()) {
            ObraDefinition obra = obra(work.id);
            if (obra == null || work.done == 0) {
                continue;
            }
            if (work.done >= obra.base()) {
                sign(signs, work.key(), work, obra, obra.label());
            }
            for (int i = 0; i < Math.min(work.done, obra.stages().size()); i++) {
                sign(signs, work.key() + "#" + i, work, obra, obra.stages().get(i).label());
            }
            work.posts.stream().filter(p -> p.startsWith(ObraWalls.SIGN + " ")).forEach(p -> {
                String[] s = p.substring(ObraWalls.SIGN.length() + 1).split("\\|");
                if (Integer.parseInt(s[0]) < work.done) {
                    signs.put(work.key() + "@" + s[3], new ObraPeople.Sign(new ObraDefinition.Label(s[2], s[3],
                            Float.parseFloat(s[1])), location(s[3])));
                }
            });
        }
        World w = world();
        if (w != null) {
            for (TownSnapshot town : towns()) {
                int cx = town.center().getBlockX();
                int cz = town.center().getBlockZ();
                for (NpcPoi poi : townNpcPois(town.name(), w, cx, cz, town.radius())) {
                    if (!poi.plaza() || poi.at() == null || poi.id().startsWith(ARRIVAL)) {
                        continue;
                    }
                    Location signLoc = ObraPeople.snapToGround(poi.at()).add(0, 2.65, 0);
                    String text = "§6★ " + poi.name() + "\n§e" + poi.roleLabel();
                    signs.put("npc-poi|" + town.name() + "|" + poi.id(),
                            new ObraPeople.Sign(new ObraDefinition.Label(text, "", 0.85f), signLoc));
                }
            }
        }
        people.label(w, signs);
    }

    private void sign(Map<String, ObraPeople.Sign> signs, String key, Work work, ObraDefinition obra,
                      ObraDefinition.Label label) {
        Location at = label == null ? null : point(work, obra, label.at());
        if (at != null) {
            signs.put(key, new ObraPeople.Sign(label, at));
        }
    }

    void moveMaster(String town, Location to) {
        Location snapped = ObraPeople.snapToGround(to);
        state.masters.put(town, String.format(Locale.ROOT, "%.1f,%.1f,%.1f,%.0f", snapped.getX(), snapped.getY(),
                snapped.getZ(), snapped.getYaw()));
        save();
        ensureNpcs();
    }

    private Location location(String raw) {
        return location(world(), raw);
    }

    /** Parses "x,y,z,yaw"; null when malformed. */
    static Location location(World world, String raw) {
        String[] p = raw.split(",");
        try {
            return new Location(world, Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()),
                    Double.parseDouble(p[2].trim()), p.length > 3 ? Float.parseFloat(p[3].trim()) : 0f, 0f);
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    // ---- effects ------------------------------------------------------------

    /** Applies "EFEITO:nível:segundos" entries, for {@code seconds} when that is not 0. */
    void applyEffects(Player player, List<String> effects, int seconds) {
        for (String raw : effects) {
            PotionEffect effect = parseEffect(raw);
            if (effect == null) {
                plugin.getLogger().warning("obras.yml: efeito inválido '" + raw + "'");
            } else {
                player.addPotionEffect(seconds == 0 ? effect : effect.withDuration(seconds * 20));
            }
        }
    }

    private static PotionEffect parseEffect(String raw) {
        String[] p = raw.split(":");
        PotionEffectType type = p.length < 3 ? null
                : Registry.MOB_EFFECT.get(NamespacedKey.minecraft(p[0].trim().toLowerCase(Locale.ROOT)));
        try {
            return type == null ? null : new PotionEffect(type, Integer.parseInt(p[2].trim()) * 20,
                    Math.max(0, Integer.parseInt(p[1].trim()) - 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
