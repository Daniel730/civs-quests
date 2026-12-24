package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.hook.CivsHook.Blueprint;
import dev.daniel730.rpgserver.hook.CivsHook.Building;
import dev.daniel730.rpgserver.hook.CivsHook.TownSnapshot;
import dev.daniel730.rpgserver.obra.CivsCost.Bill;
import dev.daniel730.rpgserver.obra.CivsJobs.Job;
import dev.daniel730.rpgserver.obra.ObraDefinition.Npc;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPeople.Person;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Ready-made buildings for Civs blueprints: the player picks style, blocks, colour, plan and place, pays with the
 * blocks Civs asks for (or coins), and the building is registered as if they had made it by hand.
 */
public final class CivsDesigner {

    /** These need a sign with somebody's name over their block, so they are made by hand. */
    private static final Set<String> BY_HAND = Set.of("hunt", "raid_port", "charging_raid_port", "drain_power",
            "charging_drain_power");
    private static final int REACH = 80;
    static final int NEARBY = 120;
    private static final int SUGGESTIONS = 3;
    private static final String GROUND = "-antes";

    private final RpgServerPlugin plugin;
    private final ObraPlacement placement;
    private final ObraService obras;
    private final ObraBuilder builder;
    private final CivsDesignMenu menu;
    /** "style|palette|colour" of the player's last building. */
    private final NamespacedKey lastKey;
    /** Player preferences for optional terraforming and automatic paths (0/1). */
    private final NamespacedKey terraformKey;
    private final NamespacedKey autoPathKey;
    private final Map<UUID, CivsDraft> drafts = new HashMap<>();
    /** Blocks of the generated buildings by world. */
    private final Map<String, Map<Long, Material>> built = new HashMap<>();
    private final Map<String, Set<Long>> rooms = new HashMap<>();
    private final Set<String> running = new HashSet<>();
    private YamlConfiguration config = new YamlConfiguration();
    private Map<String, CivsLook> looks = Map.of();
    private CivsJobs state;
    private CivsMover mover;
    private CivsTown planner;
    private boolean enabled;

    public CivsDesigner(RpgServerPlugin plugin, ObraPlacement placement, ObraService obras) {
        this.plugin = plugin;
        this.placement = placement;
        this.obras = obras;
        this.builder = obras.builder(); // one cache of the drawings for both
        this.menu = new CivsDesignMenu(plugin, this);
        this.lastKey = new NamespacedKey(plugin, "construcao_visual");
        this.terraformKey = new NamespacedKey(plugin, "obra_terraform");
        this.autoPathKey = new NamespacedKey(plugin, "obra_autopath");
        obras.use(this);
    }

    public void start() {
        File file = new File(plugin.getDataFolder(), "construcoes.yml");
        if (!file.isFile()) {
            plugin.saveResource("construcoes.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
        looks = CivsLook.parse(config.getConfigurationSection("palettes"));
        if (state == null) {
            state = new CivsJobs(new File(plugin.getDataFolder(), "construcoes-state.yml"));
            mover = new CivsMover(plugin, this, builder, state);
            planner = new CivsTown(plugin, this, obras, builder, state, placement,
                    new ObraRefit(plugin, this, obras, builder));
        }
        drafts.clear();
        enabled = config.getBoolean("enabled", false) && !looks.isEmpty();
        if (!enabled) {
            return;
        }
        built.clear();
        rooms.clear();
        for (Job job : List.copyOf(state.jobs.values())) {
            index(job);
            if (job.stage.equals(CivsJobs.WORK)) {
                raise(job); // a restart interrupted it
            } else if (job.stage.equals(CivsJobs.UNDO)) {
                takeDown(job);
            }
        }
        mover.resume();
        planner.resume();
        obras.ensureNpcs();
        Bukkit.getScheduler().runTaskLater(plugin, this::mendChests, 200L); // when all worlds are there
    }

    /** The chest that marks a building may have been left as half of a double chest whose other half is gone. */
    private void mendChests() {
        Map<World, List<Pos>> marks = new HashMap<>();
        for (Job job : state.jobs.values()) {
            World world = Bukkit.getWorld(job.world);
            if (world != null && !job.active() && !mover.busy(job) && job.icon != null
                    && ObraGrid.name(job.icon).endsWith("chest")) {
                marks.computeIfAbsent(world, w -> new ArrayList<>()).add(new Pos(job.x, job.y, job.z));
            }
        }
        marks.forEach((world, places) -> builder.mendChests(world, places, mended -> {
            if (mended > 0) {
                plugin.getLogger().info("Baús cortados ao meio que voltaram a ser inteiros: " + mended);
            }
        }));
    }

    CivsTown planner() {
        return planner;
    }

    CivsMover mover() {
        return mover;
    }

    boolean running(Job job) {
        return running.contains(job.id);
    }

    /** Part of a ready-made building or of a work of the town. */
    boolean taken(Block block) {
        return built(block) != null || obras.built(block) != null;
    }

    /** Not one of the people of the town, who find their own way. */
    boolean stranger(org.bukkit.entity.Entity e) {
        return obras.people().tag(e) == null;
    }

    /** People follow the building where they live. */
    void moved(Job job) {
        obras.ensureNpcs();
    }

    /** Marks everything that has to stay. */
    void survey(World world, ObraTerrain terrain) {
        civs().regionRects(world).forEach(r -> terrain.take(r[0], r[1], r[2], r[3]));
        obras.reserve(world, terrain);
        reserve(world, terrain, Set.of());
    }

    public void stop() {
        enabled = false;
        if (state != null) {
            save();
        }
    }

    boolean enabled() {
        return enabled;
    }

    CivsDesignMenu menu() {
        return menu;
    }

    ConfigurationSection config() {
        return config;
    }

    Map<String, CivsLook> looks() {
        return looks;
    }

    private CivsHook civs() {
        return plugin.getCivsHook();
    }

    void save() {
        try {
            state.save();
        } catch (IOException e) {
            plugin.getLogger().warning("Não foi possível salvar construcoes-state.yml: " + e.getMessage());
        }
    }

    // ---- choices ------------------------------------------------------------

    static boolean supported(Blueprint blueprint) {
        return blueprint != null && blueprint.icon().isBlock()
                && blueprint.effects().stream().noneMatch(BY_HAND::contains);
    }

    /** Blueprints that can be drawn, each kind once: the ones the player carries, then the ones in their Civs store. */
    List<Blueprint> available(Player player) {
        Map<String, Blueprint> out = new LinkedHashMap<>();
        for (ItemStack item : player.getInventory().getStorageContents()) {
            Blueprint b = civs().blueprint(item, player);
            if (supported(b)) {
                out.putIfAbsent(b.key(), b);
            }
        }
        civs().storedBlueprints(player).keySet().stream().filter(CivsDesigner::supported)
                .forEach(b -> out.putIfAbsent(b.key(), b));
        return List.copyOf(out.values());
    }

    /** The player's draft of this building on free ground, kept until they pick another blueprint. */
    CivsDraft draft(Player player, Blueprint blueprint) {
        CivsDraft known = drafts.get(player.getUniqueId());
        if (known != null && known.old == null && known.blueprint.key().equals(blueprint.key())) {
            return known;
        }
        return begin(player, new CivsDraft(blueprint, looks));
    }

    /** Same for one of the little buildings of a town. */
    CivsDraft draft(Player player, ObraSmall small, String town) {
        CivsDraft known = drafts.get(player.getUniqueId());
        return known != null && known.small == small && known.town.equals(town) ? known
                : begin(player, new CivsDraft(small, town, looks));
    }

    /** Starts from the look the player used last, on a plan nobody has seen yet. */
    private CivsDraft begin(Player player, CivsDraft draft) {
        draft.surprise(ThreadLocalRandom.current());
        String[] last = player.getPersistentDataContainer().getOrDefault(lastKey, PersistentDataType.STRING, "")
                .split("\\|");
        if (last.length == 3 && looks.containsKey(last[1]) && CivsLook.COLORS.contains(last[2])) {
            Arrays.stream(CivsStyle.values()).filter(s -> s.name().equals(last[0])).findFirst()
                    .ifPresent(style -> draft.choose(style, last[1], last[2]));
        }
        draft.terraform = prefersTerraform(player);
        draft.autoPath = prefersAutoPath(player);
        drafts.put(player.getUniqueId(), draft);
        return draft;
    }

    public boolean prefersTerraform(Player player) {
        return player.getPersistentDataContainer().getOrDefault(terraformKey, PersistentDataType.BYTE, (byte) 0) == 1;
    }

    public void setPrefersTerraform(Player player, boolean value) {
        player.getPersistentDataContainer().set(terraformKey, PersistentDataType.BYTE, (byte) (value ? 1 : 0));
    }

    public boolean prefersAutoPath(Player player) {
        return player.getPersistentDataContainer().getOrDefault(autoPathKey, PersistentDataType.BYTE, (byte) 0) == 1;
    }

    public void setPrefersAutoPath(Player player, boolean value) {
        player.getPersistentDataContainer().set(autoPathKey, PersistentDataType.BYTE, (byte) (value ? 1 : 0));
    }

    List<CivsHook.RegionBounds> ownedSmallBounds(Player player) {
        if (state == null || player == null) {
            return List.of();
        }
        String worldName = player.getWorld().getName();
        List<CivsHook.RegionBounds> out = new ArrayList<>();
        for (Job job : state.jobs.values()) {
            if (job.active() || !worldName.equals(job.world) || !ObraSmall.is(job.type)) {
                continue;
            }
            if (job.player.equals(player.getUniqueId())
                    || (job.town != null && obras.mayChoose(player, job.town))) {
                int r = Math.max(2, job.radius);
                out.add(new CivsHook.RegionBounds(job.x - r, job.y - 4, job.z - r, job.x + r, job.y + 8, job.z + r));
            }
        }
        return out;
    }

    ObraPather.Entrance entranceOf(Job job, ObraTerrain terrain) {
        ObraModel m = model(job);
        int floor = m != null ? CivsMover.floor(job, m) : job.y;
        return ObraPather.entranceOf(m, job.x, job.z, job.radius, job.turns, floor, terrain);
    }

    List<ObraPather.Point> buildingEntrances(World world, String town, ObraPather.Point exclude) {
        if (state == null || world == null) {
            return List.of();
        }
        List<ObraPather.Point> out = new ArrayList<>();
        for (Job job : state.jobs.values()) {
            if (job.active() || !world.getName().equals(job.world) || "@poste".equalsIgnoreCase(job.type)) {
                continue;
            }
            if (town != null && !town.isEmpty() && job.town != null && !town.equalsIgnoreCase(job.town)) {
                continue;
            }
            ObraPather.Point p = entranceOf(job, null).at();
            if (!p.equals(exclude) && Math.hypot(p.x() - exclude.x(), p.z() - exclude.z()) >= 6) {
                out.add(p);
            }
        }
        return out;
    }

    void forget(Player player) {
        drafts.remove(player.getUniqueId());
    }

    /** Studies a standing building before drawing the one that takes its place. */
    void replace(Player player, Building old, Blueprint blueprint, Consumer<CivsDraft> then) {
        World world = old.at().getWorld();
        Rect box = box(old);
        if (!player.getWorld().equals(world) || player.getLocation().distance(old.at()) > NEARBY / 2.0) {
            player.sendMessage("§eChegue mais perto da construção.");
            return;
        }
        int reach = Math.max(old.radiusX(), old.radiusZ()) + 6;
        Integer ref = ObraTerrain.reference(old.at());
        ObraTerrain.scan(plugin, world, old.at().getBlockX(), old.at().getBlockZ(), reach, ref, terrain -> {
            if (terrain == null || !player.isOnline()) {
                return;
            }
            int ground = CivsSalvage.groundAround(terrain, box, old.at()) + 1;
            if (Math.abs(ground - old.at().getBlockY()) > old.radiusY() + 2) {
                ground = old.at().getBlockY();
            }
            then.accept(begin(player, new CivsDraft(blueprint, looks, old, ground, standing(old, ground))));
        });
    }

    private static Rect box(Building b) {
        int x = b.at().getBlockX();
        int z = b.at().getBlockZ();
        return new Rect(x - b.radiusX(), z - b.radiusZ(), x + b.radiusX(), z + b.radiusZ());
    }

    private Set<Pos> standing(Building old, int ground) {
        int y = old.at().getBlockY();
        Rect box = box(old);
        Block mark = old.at().getBlock();
        Set<Pos> out = CivsSalvage.blocks(old.at().getWorld(), box, y - old.radiusY(), y + old.radiusY(), ground - 1,
                box.grow(2), b -> b.equals(mark) || obras.built(b) != null
                        || !inside(box, b) && civs().isInOtherRegion(b.getLocation(), old.at()));
        Job job = jobAt(old.at());
        ObraModel model = job == null ? null : model(job);
        if (model != null) { // its foundations too
            Map<Long, Material> known = built.getOrDefault(job.world, Map.of());
            model.blocks().keySet().stream().filter(p -> !p.equals(new Pos(job.x, job.y, job.z))
                    && old.at().getWorld().getType(p.x(), p.y(), p.z())
                    == known.get(ObraBuilder.key(p.x(), p.y(), p.z()))).forEach(out::add);
        }
        return out;
    }

    private static boolean inside(Rect r, Block b) {
        return b.getX() >= r.minX() && b.getX() <= r.maxX() && b.getZ() >= r.minZ() && b.getZ() <= r.maxZ();
    }

    // ---- standing buildings -------------------------------------------------

    /** A Civs building, the job that made it when it was a ready-made one, or what is left of it. */
    record Standing(Building building, Job job) {
    }

    /** Buildings around the player that they may change, closest first; ruins of ready-made ones at the end. */
    List<Standing> standing(Player player, Collection<String> types) {
        List<Standing> out = new ArrayList<>();
        for (Building b : civs().buildingsOf(player, NEARBY, types)) {
            Job job = jobAt(b.at());
            if (job == null || !job.active()) {
                out.add(new Standing(b, job));
            }
        }
        for (Job job : state.jobs.values()) {
            if (types == null && !job.active() && !job.hand && (job.player.equals(player.getUniqueId())
                    || ObraSmall.is(job.type) && obras.mayChoose(player, job.town))
                    && Bukkit.getWorld(job.world) != null && civs().buildingAt(mark(job)) == null) {
                out.add(new Standing(null, job));
            }
        }
        return out;
    }

    /** Finished little buildings of a town. */
    List<Job> small(String town) {
        return state == null ? List.of() : state.jobs.values().stream().filter(j -> !j.active()
                && obras.small(j.type) != null && j.town.equalsIgnoreCase(town)).toList();
    }

    /** Ready-made Civs buildings that stand in a town. */
    int models(String town) {
        return state == null ? 0 : (int) state.jobs.values().stream().filter(j -> !j.active()
                && !j.hand && !ObraSmall.is(j.type) && Bukkit.getWorld(j.world) != null && civs().buildingAt(mark(j)) != null
                && town.equalsIgnoreCase(civs().townNameAt(mark(j)))).count();
    }

    /** Who lives in the little buildings of a town. */
    List<Person> residents(String town) {
        List<Person> out = new ArrayList<>();
        for (Job job : small(town)) {
            ObraSmall small = obras.small(job.type);
            small.people().stream().filter(n -> job.post != null && n.name().equals(job.who)).findFirst().ifPresent(n ->
                    out.add(new Person(small.role(), town, job.id, n.name(), small.title(), n.profession(), n.says(),
                            n.outfit(), ObraService.location(Bukkit.getWorld(job.world), job.post))));
        }
        return out;
    }

    /** Marks the ground of the little buildings, and of whatever is still being built. */
    void reserve(World world, ObraTerrain terrain) {
        if (state != null) {
            reserve(world, terrain, Set.of());
            planner.reserved(world).forEach(r -> terrain.take(r.minX(), r.minZ(), r.maxX(), r.maxZ()));
        }
    }

    /** Same, without the buildings in {@code except} and the places that a plan of the town still has to fill. */
    void reserve(World world, ObraTerrain terrain, Set<Job> except) {
        if (state != null) {
            state.jobs.values().stream().filter(j -> !except.contains(j) && (j.active() || ObraSmall.is(j.type))
                    && j.world.equals(world.getName())).forEach(j ->
                            terrain.take(j.x - j.radius, j.z - j.radius, j.x + j.radius, j.z + j.radius, top(j)));
            mover.reserved(world).forEach(r -> terrain.take(r.minX(), r.minZ(), r.maxX(), r.maxZ()));
        }
    }

    /** How high a building reaches. */
    private int top(Job job) {
        ObraModel model = model(job);
        return model == null || model.stages().isEmpty() ? job.y + 3 * job.radius
                : model.stages().stream().flatMap(List::stream).filter(e -> !model.palette().get(e.state()).endsWith(":air"))
                        .mapToInt(ObraModel.Entry::y).max().orElse(job.y);
    }

    private Job jobAt(Location mark) {
        return state.jobs.values().stream().filter(j -> !j.hand && j.at(mark)).reduce((a, b) -> b).orElse(null);
    }

    Job job(String id) {
        return state.jobs.get(id);
    }

    /** Little building behind a job, or null when it is a Civs one. */
    ObraSmall small(Job job) {
        return obras.small(job.type);
    }

    /** Theirs, or standing in a town they own. */
    boolean mayChange(Player player, Job job) {
        return job.player.equals(player.getUniqueId()) || player.hasPermission("rpg.admin")
                || standing(player, null).stream().anyMatch(s -> s.job() == job);
    }

    static Location mark(Job job) {
        return new Location(Bukkit.getWorld(job.world), job.x, job.y, job.z);
    }

    // ---- payment ------------------------------------------------------------

    /** What is still missing, counting the building it replaces. */
    Bill bill(Player player, CivsDraft draft) {
        Job before = draft.old == null ? null : jobAt(draft.old.at());
        if (draft.reform() && before != null) {
            return new Bill(List.of(), Map.of()); // already paid for
        }
        Collection<ItemStack> reused = draft.old == null ? List.of() : before != null ? owed(before)
                : CivsSalvage.drops(draft.old.at().getWorld(), draft.standing);
        Material free = draft.small == null ? draft.blueprint.icon() : Material.AIR; // the blueprint is that block
        List<ItemStack> available = new ArrayList<>(Arrays.asList(player.getInventory().getStorageContents()));
        available.addAll(ObraStorage.plainItems(obras.ownedChests(player)));
        return CivsCost.bill(draft.blueprint.needs(), free, CivsCost.plain(reused),
                CivsCost.plain(available), config);
    }

    int coins(CivsDraft draft, Bill bill) {
        Job before = draft.old == null ? null : jobAt(draft.old.at());
        return (int) Math.max(0, bill.coins() - (before == null ? 0 : before.coins))
                + (draft.reform() ? config.getInt("reform-price", 50) : 0)
                + (draft.small == null ? 0 : draft.small.coins());
    }

    private static List<ItemStack> stacks(Map<Material, Integer> amounts) {
        List<ItemStack> out = new ArrayList<>();
        amounts.forEach((m, n) -> CivsSalvage.add(out, new ItemStack(m, n)));
        return out;
    }

    /** Takes plain items from the inventory; special ones are not touched. */
    private static void take(Player player, Map<Material, Integer> amounts) {
        Map<Material, Integer> left = new HashMap<>(amounts);
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (ItemStack stack : contents) {
            if (stack != null && !stack.hasItemMeta() && left.getOrDefault(stack.getType(), 0) > 0) {
                Material type = stack.getType();
                int n = Math.min(stack.getAmount(), left.get(type));
                stack.setAmount(stack.getAmount() - n);
                left.merge(type, -n, Integer::sum);
            }
        }
        player.getInventory().setStorageContents(contents);
    }

    /** Takes one blueprint of the type out of the inventory, or gives null when there is none. */
    private ItemStack takeBlueprint(Player player, String key) {
        for (ItemStack item : player.getInventory().getStorageContents()) {
            Blueprint b = civs().blueprint(item, player);
            if (b != null && b.key().equals(key)) {
                ItemStack one = item.asOne();
                item.setAmount(item.getAmount() - 1);
                return one;
            }
        }
        return null;
    }

    /** Hands things over; what does not fit waits in the player's crate. */
    void give(UUID owner, Collection<ItemStack> items) {
        Player player = Bukkit.getPlayer(owner);
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack item : items) {
            if (player == null) {
                left.add(item);
            } else {
                left.addAll(player.getInventory().addItem(item.clone()).values());
            }
        }
        if (!left.isEmpty()) {
            state.crates.computeIfAbsent(owner, k -> new ArrayList<>()).addAll(left);
            if (player != null) {
                remindCrate(player);
            }
        }
        save();
    }

    public int crate(Player player) {
        return state == null ? 0 : state.crates.getOrDefault(player.getUniqueId(), List.of()).stream()
                .mapToInt(ItemStack::getAmount).sum();
    }

    void remindCrate(Player player) {
        int items = crate(player);
        player.sendMessage(Component.text("§e⚒ O Mestre de Obras guardou " + items + (items == 1 ? " item seu"
                : " itens seus") + ". §b§n[Receber]").clickEvent(ClickEvent.runCommand("/obra caixa")));
    }

    void openCrate(Player player) {
        List<ItemStack> items = state.crates.remove(player.getUniqueId());
        if (items == null) {
            player.sendMessage("§eO Mestre de Obras não tem nada seu guardado.");
            return;
        }
        give(player.getUniqueId(), items);
        if (crate(player) == 0) {
            player.sendMessage("§aVocê recebeu tudo o que estava guardado.");
        }
    }

    // ---- place --------------------------------------------------------------

    /** Measures the ground and hands the building to the player's crosshair. */
    void place(Player player, CivsDraft draft, boolean suggest) {
        World world = player.getWorld();
        if (world.getEnvironment() == World.Environment.NETHER) {
            player.sendMessage("§eNo Nether o mestre não trabalha, lá só dá para construir à mão.");
            return;
        }
        TownSnapshot town = town(player.getLocation());
        if (draft.small != null && (town == null || !town.name().equalsIgnoreCase(draft.town))) {
            player.sendMessage("§eVá até " + draft.town + " para escolher o lugar.");
            return;
        }
        if (town == null || draft.old != null) {
            measure(player, draft, suggest, world, town);
        } else { // the great buildings choose first
            obras.measureLots(town.name(), () -> {
                if (player.isOnline() && player.getWorld().equals(world)) {
                    measure(player, draft, suggest, world, town);
                }
            });
        }
    }

    private void measure(Player player, CivsDraft draft, boolean suggest, World world, TownSnapshot town) {
        boolean wholeTown = town != null && town.radius() <= REACH;
        Location centre = draft.old != null ? draft.old.at() : wholeTown ? town.center() : player.getLocation();
        int reach = draft.old != null ? draft.spec.radius() + 10 : wholeTown ? town.radius() : REACH;
        int cx = centre.getBlockX();
        int cz = centre.getBlockZ();
        plugin.getHudMessageService().show(player, Component.text("§6O mestre está medindo o terreno..."));
        ObraTerrain.scan(plugin, world, cx, cz, reach + 3, ObraTerrain.reference(player.getLocation()), terrain -> {
            if (terrain == null || !player.isOnline() || !player.getWorld().equals(world)) {
                return;
            }
            ObraTerrain under = terrain.under();
            List<ObraMasterPlan.Terrace> waiting = town == null ? List.of()
                    : planner.waiting(world, town.name(), terrain, under);
            ObraNeeds.Kept kept = town == null ? ObraNeeds.Kept.NONE
                    : planner.kept(player, world, town.name(), waiting, under);
            survey(world, terrain, draft);
            if (draft.old == null) {
                draft.reserved = CivsTown.reserved(kept, waiting, draft.blueprint.key());
                draft.reserved.keySet().forEach(t -> terrain.hold(t.area()));
            }
            int r = draft.spec.radius();
            int baseTolerance = r <= 3 ? 4 : 8; // level places come first anyway
            int tolerance = draft.terraform ? Math.max(baseTolerance, ObraTerraform.MAX_SPREAD) : baseTolerance;
            ObraPlacement.Area area = new ObraPlacement.Area(terrain, cx, cz, reach, tolerance,
                    wholeTown ? "fica fora da vila" : "está longe demais, chegue mais perto", draft.terraform);
            if (draft.old != null) {
                start(player, draft, area, List.of(), -1);
                return;
            }
            ObraShape shape = draft.shape();
            List<ObraMasterPlan.Terrace> plots = waiting.stream().filter(t -> roof(under, t, shape)
                    && !draft.reserved.containsKey(t)).toList();
            plots.forEach(t -> terrain.level(t.area(), t.targetY()));
            List<Spot> ready = new ArrayList<>(); // first the plots that wait for this very building
            for (boolean mine : new boolean[]{true, false}) {
                ready.addAll(ObraPlots.suggest(shape, terrain, plots.stream().filter(t -> kept.holds(t) == mine)
                        .toList(), List.of(new ObraPather.Point(cx, cz)), SUGGESTIONS - ready.size()));
            }
            long waited = plots.stream().filter(kept::holds).count();
            String group = CivsTown.group(draft.small != null ? draft.small.type() : draft.blueprint.key());
            ObraMasterPlan.DistrictKind distKind = "luzes".equals(group)
                    ? null : ObraMasterPlan.DistrictKind.fromGroup(group);
            List<ObraMasterPlan.Terrace> distTerraces = town != null && distKind != null
                    ? obras.districts(town.name(), distKind) : List.of();
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                List<Spot> distSpots = distTerraces.isEmpty() ? List.of()
                        : ObraMasterPlan.suggestInDistrict(shape, terrain, distTerraces, cx, cz, reach, tolerance,
                                SUGGESTIONS);
                List<Spot> general = shape.suggest(terrain, cx, cz, reach, wholeTown ? reach : 0, tolerance,
                        SUGGESTIONS);
                List<Spot> spots = new ArrayList<>(ready);
                List<Spot> others = new ArrayList<>(distSpots);
                others.addAll(general);
                for (Spot g : others) {
                    if (spots.size() >= SUGGESTIONS) {
                        break;
                    }
                    boolean dup = spots.stream().anyMatch(d -> Math.hypot(d.x() - g.x(), d.z() - g.z()) < 4.0);
                    if (!dup) {
                        spots.add(g);
                    }
                }
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (suggest && waited > 0 && !ready.isEmpty()) {
                        player.sendMessage("§a⚒ Há lugar guardado para esta construção, que a vila precisa para crescer.");
                    } else if (suggest && !ready.isEmpty()) {
                        player.sendMessage("§a⚒ " + (ready.size() == 1 ? "Há 1 lote pronto" : "Há " + ready.size()
                                + " lotes prontos") + " para esta construção, com o terreno já nivelado.");
                    } else if (suggest && !distSpots.isEmpty()) {
                        player.sendMessage("§a⚒ Sugestões priorizadas no distrito " + distKind.color()
                                + distKind.label() + "§a (" + distSpots.size() + " vagas livres).");
                    } else if (suggest && !distTerraces.isEmpty()) {
                        player.sendMessage("§e⚒ O distrito " + distKind.color() + distKind.label()
                                + "§e está sem vagas livres — mostrando áreas próximas. O mestre pode §fPreparar lotes prontos§e"
                                + " em Reorganizar a vila.");
                    }
                    if (suggest && spots.isEmpty()) {
                        player.sendMessage("§eO mestre não achou espaço livre e plano de " + draft.side() + "x"
                                + draft.side() + " por aqui. Tente apontar você mesmo.");
                    }
                    if (player.isOnline() && player.getWorld().equals(world)) {
                        start(player, draft, area, spots, suggest && !spots.isEmpty() ? 0 : -1);
                    }
                });
            });
        });
    }

    /** An upper floor over the plot is high enough for the building. */
    private static boolean roof(ObraTerrain terrain, ObraMasterPlan.Terrace t, ObraShape shape) {
        for (int x = t.area().minX(); x <= t.area().maxX(); x++) {
            for (int z = t.area().minZ(); z <= t.area().maxZ(); z++) {
                Integer lid = terrain.lid(x, z);
                if (lid != null && lid > t.targetY() && lid - t.targetY() <= shape.maxY() + ObraShape.AIR_OVER) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The plot that was made ready for a building at this place, or null. */
    private ObraMasterPlan.Terrace plot(World world, Rect r, int ground) {
        TownSnapshot town = town(new Location(world, r.minX(), ground, r.minZ()));
        return town == null ? null : obras.districts(town.name(), ObraMasterPlan.DistrictKind.LOTE).stream()
                .filter(t -> t.targetY() == ground && ObraPlots.covers(t, r)).findFirst().orElse(null);
    }

    private TownSnapshot town(Location at) {
        String name = civs().townNameAt(at);
        return name == null ? null : civs().listTowns().stream().filter(t -> t.name().equals(name)).findFirst()
                .orElse(null);
    }

    /** Marks everything that has to stay, except the building that gives its place. */
    private void survey(World world, ObraTerrain terrain, CivsDraft draft) {
        Location old = draft.old == null ? null : draft.old.at();
        if (old != null) {
            draft.standing.forEach(p -> terrain.level(new Rect(p.x(), p.z(), p.x(), p.z()), draft.ground - 1));
            terrain.level(box(draft.old), draft.ground - 1);
        }
        terrain.tiered();
        civs().regionRects(world, old).forEach(r -> terrain.take(r[0], r[1], r[2], r[3], r[4]));
        obras.reserve(world, terrain);
        reserve(world, terrain);
        obras.holdLots(world, terrain, null);
    }

    private void start(Player player, CivsDraft draft, ObraPlacement.Area area, List<Spot> spots, int first) {
        placement.start(player, new ObraPlacement.Request(draft.blueprint.name(), draft.shape(), s -> s, area, spots,
                first, null, new ObraPlacement.Controls() {
                    @Override
                    public void confirm(Spot at) {
                        draft.spot = at;
                        menu.openBill(player, draft);
                    }

                    @Override
                    public String check(Spot at) {
                        return refusal(player, draft, at);
                    }

                    @Override
                    public boolean redraws() {
                        return true;
                    }

                    @Override
                    public ObraShape redraw() {
                        draft.turnPage(1);
                        return draft.shape();
                    }

                    @Override
                    public Spot fixed() {
                        return draft.place();
                    }

                    @Override
                    public Collection<Pos> removed() {
                        return draft.standing;
                    }
                }));
    }

    private String refusal(Player player, CivsDraft draft, Spot at) {
        if (!draft.design().missing().isEmpty()) {
            return "este desenho não chega ao que o Civs pede, tente outra planta";
        }
        int step = draft.old == null ? 0 : at.y() - draft.ground;
        if (step < -1 || step > 2) {
            return "o bloco da construção antiga está " + (step > 0 ? "alto" : "baixo") + " demais para um modelo";
        }
        ObraLots.Lot lot = draft.old == null ? obras.lotAt(player.getWorld(), draft.box(at)) : null;
        if (lot != null) {
            return obras.lotNotice(lot);
        }
        String kept = draft.old != null ? null : CivsTown.notice(draft.reserved, draft.box(at), at.y());
        if (kept != null) {
            return kept;
        }
        if (draft.small != null) {
            return smallRefusal(player, draft, at);
        }
        return draft.reform() ? null : civs().buildingRefusal(player, draft.blueprint.key(),
                draft.mark(player.getWorld(), at), draft.old != null);
    }

    private String smallRefusal(Player player, CivsDraft draft, Spot at) {
        if (!draft.town.equalsIgnoreCase(civs().townNameAt(draft.mark(player.getWorld(), at)))) {
            return "fica fora de " + draft.town;
        }
        if (!civs().isTownMember(player, draft.town) && !obras.mayChoose(player, draft.town)) {
            return "só quem é de " + draft.town + " constrói aqui";
        }
        long standing = state.jobs.values().stream().filter(j -> j.type.equals(draft.small.type())
                && draft.town.equalsIgnoreCase(j.town)).count();
        return standing < draft.small.max() ? null : draft.town + " já tem " + standing + ", que é o máximo";
    }

    // ---- construction -------------------------------------------------------

    /** Takes the payment and starts building. Returns why it cannot, or null. */
    String order(Player player, CivsDraft draft) {
        World world = player.getWorld();
        Spot at = draft.spot;
        String refusal = !enabled || at == null ? "escolha o lugar de novo" : refusal(player, draft, at);
        Job before = draft.old == null ? null : jobAt(draft.old.at());
        if (refusal == null && draft.old != null && (before != null && (before.active() || mover.busy(before))
                || !draft.old.key().equals(civs().buildingAt(draft.old.at())))) {
            refusal = "a construção antiga mudou, comece de novo";
        }
        Bill bill = bill(player, draft);
        int coins = coins(draft, bill);
        if (refusal == null && !bill.covered()) {
            refusal = "faltam blocos que não dá para pagar em moedas";
        } else if (refusal == null && coins > 0 && plugin.getVaultHook().getBalance(player) < coins) {
            refusal = "faltam moedas, isso custa " + coins;
        }
        ItemStack blueprint = null;
        if (refusal == null && !draft.reform() && draft.small == null) {
            blueprint = takeBlueprint(player, draft.blueprint.key());
            if (blueprint == null) {
                blueprint = civs().takeStoredBlueprint(player, draft.blueprint.key());
            }
            refusal = blueprint == null ? "você não está mais com a planta de " + draft.blueprint.name() : null;
        }
        if (refusal != null) {
            return refusal;
        }
        if (coins > 0 && !plugin.getVaultHook().getEconomy().withdrawPlayer(player, coins).transactionSuccess()) {
            give(player.getUniqueId(), blueprint == null ? List.of() : List.of(blueprint));
            return "o pagamento não passou";
        }
        int fromChests = ObraStorage.takePlainFromInventories(player, obras.ownedChests(player), bill.taken());
        if (fromChests > 0) {
            player.sendMessage("§7(" + fromChests + " blocos retirados dos seus baús)");
        }

        Location mark = draft.mark(world, at);
        Job job = new Job("c" + Long.toString(System.currentTimeMillis(), 36), player.getUniqueId(),
                draft.blueprint.key());
        job.name = draft.blueprint.name();
        job.world = world.getName();
        job.x = mark.getBlockX();
        job.y = mark.getBlockY();
        job.z = mark.getBlockZ();
        job.radius = draft.spec.radius();
        job.turns = at.turns();
        job.icon = ObraGrid.rotate(CivsNeeds.dressed(draft.spec.icon()), at.turns());
        job.reform = draft.reform();
        job.town = draft.town;
        job.terraform = draft.terraform;
        job.autoPath = draft.autoPath;
        job.style = draft.style.name();
        job.look = draft.look;
        job.color = draft.color;
        job.plan = draft.plan();
        job.coins = coins;
        job.paid.addAll(stacks(bill.taken()));
        if (blueprint != null) {
            job.paid.add(blueprint);
        }
        Set<Pos> cleared = draft.old == null ? Set.of() : clear(job, draft, before, bill);
        state.jobs.put(job.id, job);
        save();
        player.getPersistentDataContainer().set(lastKey, PersistentDataType.STRING,
                draft.style.name() + "|" + draft.look + "|" + draft.color);
        setPrefersTerraform(player, draft.terraform);
        setPrefersAutoPath(player, draft.autoPath);
        drafts.remove(player.getUniqueId());
        settle(job, draft, at, cleared, (model, tfPlan) -> {
            try {
                if (model == null) {
                    throw new IOException("terreno indisponível");
                }
                builder.saveInstance(job.site, model);
                index(job);
                if (tfPlan != null && !tfPlan.isEmpty()) {
                    builder.terraform(tfPlan.toModel(), world, perTick(model), outside(job), tfPlan.filledDirt(),
                            drops -> {
                                if (!drops.isEmpty()) {
                                    give(job.player, drops);
                                    Player p = Bukkit.getPlayer(job.player);
                                    if (p != null) {
                                        int total = drops.stream().mapToInt(ItemStack::getAmount).sum();
                                        p.sendMessage("§a⛏ Terraformação concluída! §f" + total
                                                + " blocos escavados devolvidos (ou guardados em §b/obra caixa§f).");
                                    }
                                }
                            }, () -> raise(job));
                } else {
                    raise(job);
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Construção " + job.id + ": " + e.getMessage());
                refund(job);
            }
        });
        player.sendMessage("§6⚒ " + job.name + "§f: a obra começou!");
        return null;
    }

    /** Empties the old building and notes what each side gets out of it. Returns the blocks that go away. */
    private Set<Pos> clear(Job job, CivsDraft draft, Job before, Bill bill) {
        World world = draft.old.at().getWorld();
        int y = draft.old.at().getBlockY();
        Set<Pos> blocks = standing(draft.old, draft.ground);
        blocks.addAll(draft.standing);
        List<Pos> all = new ArrayList<>(List.of(new Pos(job.x, job.y, job.z)));
        all.addAll(blocks);
        job.replaces = true;
        job.contents.addAll(CivsSalvage.contents(world, all));
        job.contents.addAll(CivsSalvage.ornaments(world, box(draft.old).grow(1), y - draft.old.radiusY(),
                y + draft.old.radiusY() + 6));
        Map<Pos, String> ground = new HashMap<>();
        blocks.forEach(p -> ground.put(p, p.y() < draft.ground ? "dirt" : ObraGrid.AIR));
        if (before == null) {
            job.reused.addAll(stacks(bill.reused()));
            job.salvaged.addAll(without(CivsSalvage.drops(world, blocks), new HashMap<>(bill.reused())));
            ItemStack stored = draft.reform() ? civs().storedBlueprint(draft.old.at()) : null;
            if (stored != null) {
                job.reused.add(stored);
            }
            Job handJob = state.jobs.values().stream().filter(j -> j.hand && j.at(draft.old.at())).findFirst()
                    .orElse(null);
            if (handJob != null) {
                job.old = handJob.id;
            }
        } else {
            Map<Long, Material> known = built.getOrDefault(job.world, Map.of());
            job.salvaged.addAll(CivsSalvage.drops(world, blocks.stream().filter(p -> known.get(
                    ObraBuilder.key(p.x(), p.y(), p.z())) != world.getBlockAt(p.x(), p.y(), p.z()).getType()).toList()));
            owed(before).stream().filter(i -> draft.reform() || civs().blueprint(i, null) == null)
                    .forEach(i -> job.reused.add(i.clone()));
            job.old = before.id;
        }
        try {
            ObraModel terrain = before == null ? null : builder.before(before.site, 0);
            if (terrain != null) {
                ground.putAll(terrain.blocks());
            }
            ground.put(new Pos(job.x, job.y, job.z), ObraGrid.AIR);
            builder.saveInstance(job.site + GROUND, ObraGrid.model(List.of(ground)));
        } catch (IOException e) {
            plugin.getLogger().warning("Construção " + job.id + " sem o terreno de origem: " + e.getMessage());
        }
        return blocks;
    }

    private static List<ItemStack> without(List<ItemStack> items, Map<Material, Integer> used) {
        for (ItemStack item : items) {
            int n = item.hasItemMeta() ? 0 : Math.min(item.getAmount(), used.getOrDefault(item.getType(), 0));
            used.merge(item.getType(), -n, Integer::sum);
            item.setAmount(item.getAmount() - n);
        }
        items.removeIf(ItemStack::isEmpty);
        return items;
    }

    /** The building's blocks in world coordinates, over the terrain as it is now. */
    private void settle(Job job, CivsDraft draft, Spot at, Set<Pos> cleared,
                        java.util.function.BiConsumer<ObraModel, ObraTerraform.Plan> then) {
        World world = Bukkit.getWorld(job.world);
        ObraShape shape = draft.shape();
        String edge = draft.palette().block("@base");
        int scanReach = job.radius + 6 + (job.terraform ? ObraTerraform.MARGIN : 0);
        Integer cave = ObraTerrain.reference(world, at.x(), at.y() - 1, at.z());
        ObraTerrain.scan(plugin, world, at.x(), at.z(), scanReach, cave, terrain -> {
            if (terrain == null) {
                then.accept(null, null);
                return;
            }
            survey(world, terrain, draft);
            ObraTerraform.Plan tfPlan = null;
            ObraMasterPlan.Terrace plot = draft.old == null ? plot(world, shape.rect(at), at.y() - 1) : null;
            if (plot != null) { // it is level already, and there may be an upper floor over it
                terrain.level(plot.area(), plot.targetY());
            } else if (job.terraform) {
                tfPlan = ObraTerraform.planInWorld(shape.rect(at), at.y() - 1, world, terrain, ObraTerraform.MARGIN,
                        shape.maxY() + 4, cave != null, at.turns(),
                        b -> ObraItems.natural(b.getType()) && !civs().isInRegion(b.getLocation()));
                tfPlan.targetHeights().forEach((k, targetY) ->
                        terrain.setGround(ObraTerraform.columnX(k), ObraTerraform.columnZ(k), targetY));
            }
            if (!job.replaces) {
                then.accept(shape.settled(at, s -> s, terrain, 1, edge), tfPlan);
                return;
            }
            Map<Pos, String> blocks = new HashMap<>();
            cleared.forEach(p -> blocks.put(p, p.y() < draft.ground ? "dirt" : ObraGrid.AIR));
            blocks.putAll(shape.settled(at, s -> s, terrain, 1, edge).blocks());
            blocks.remove(new Pos(job.x, job.y, job.z)); // Civs still needs the old one there
            then.accept(ObraGrid.model(List.of(blocks)), tfPlan);
        });
    }

    int perTick(ObraModel model) {
        return Math.max(Math.max(1, config.getInt("blocks-per-tick", 25)), model.stages().get(0).size() / 300);
    }

    /** In front of the door. */
    static Location outside(Job job) {
        int[] front = ObraGrid.STEP[Math.floorMod(job.turns, 4)];
        int x = job.x + front[0] * (job.radius + 3);
        int z = job.z + front[1] * (job.radius + 3);
        World world = Bukkit.getWorld(job.world);
        if (ObraTerrain.underground(world, job.x, job.y - 1, job.z)) {
            return new Location(world, x + 0.5, job.y, z + 0.5);
        }
        return new Location(world, x + 0.5, world.getHighestBlockYAt(x, z) + 1, z + 0.5);
    }

    private void raise(Job job) {
        World world = Bukkit.getWorld(job.world);
        if (world == null || !running.add(job.id)) {
            return;
        }
        try {
            ObraModel model = builder.instance(job.site);
            if (model == null) {
                throw new IOException("sem o modelo");
            }
            builder.build(job.site, model, 0, world, perTick(model), outside(job), job.replaces, () -> {
                running.remove(job.id);
                if (ObraSmall.is(job.type)) {
                    settleIn(job, model);
                    return;
                }
                job.stage = CivsJobs.BUILT;
                save();
                Player player = Bukkit.getPlayer(job.player);
                if (player != null) {
                    register(player, job);
                }
            });
        } catch (IOException e) {
            running.remove(job.id);
            plugin.getLogger().warning("Construção " + job.id + ": " + e.getMessage());
            refund(job);
        }
    }

    /** A little building belongs to its town, so there is nothing to register, but somebody may move in. */
    private void settleIn(Job job, ObraModel model) {
        ObraSmall small = obras.small(job.type);
        String owner = Bukkit.getOfflinePlayer(job.player).getName();
        if (small != null && !small.people().isEmpty()) {
            Set<String> known = new HashSet<>();
            small(job.town).forEach(j -> known.add(j.who));
            List<Npc> free = small.people().stream().filter(n -> !known.contains(n.name())).toList();
            List<Npc> choice = free.isEmpty() ? small.people() : free;
            job.who = choice.get(ThreadLocalRandom.current().nextInt(choice.size())).name();
            job.post = post(job, model);
        }
        job.stage = CivsJobs.READY;
        sign(job, model, job.who != null ? job.who : owner == null ? job.town : owner);
        builder.forget(job.site);
        save();
        Bukkit.broadcast(Component.text("§6⚒ " + job.town + " ganhou " + job.name + (owner == null ? ""
                : "§f, obra de §e" + owner) + (job.who == null ? "§f." : "§f. §6" + job.who + "§f mudou-se para lá!")));
        Player player = Bukkit.getPlayer(job.player);
        if (player != null) {
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f);
            player.sendMessage(Component.text("§7Mudou de ideia? §b§n[Desmontar]§7 devolve tudo.").clickEvent(
                    ClickEvent.runCommand("/obra desmontar " + job.id)));
            if (!"@poste".equalsIgnoreCase(job.type)) {
                obras.cinematic().play(player, new Location(Bukkit.getWorld(job.world), job.x + 0.5, job.y, job.z + 0.5),
                        Math.max(5, job.radius), job.turns, job.name, "§fConstrução concluída!", 80, 80.0);
            }
        }
        obras.smallChanged(job.town, true);
        planner.tidy(job, job.town, player, () -> {
            if (job.autoPath && !"@poste".equalsIgnoreCase(job.type)) {
                obras.connectPath(player, Bukkit.getWorld(job.world), job.town,
                        entranceOf(job, null).at(), pathStyle(job));
            }
        });
    }

    static ObraPather.Style pathStyle(Job job) {
        if (job.style != null) {
            try {
                return ObraPather.Style.forStyle(CivsStyle.valueOf(job.style));
            } catch (IllegalArgumentException ignored) {
                // fall back to VILLAGE
            }
        }
        return ObraPather.Style.VILLAGE;
    }

    /** Free place to stand beside the way in, looking away from the building; on a slope, the closest one around. */
    static String post(Job job, ObraModel model) {
        World world = Bukkit.getWorld(job.world);
        int[] front = ObraGrid.STEP[Math.floorMod(job.turns, 4)];
        Pos door = model.blocks().entrySet().stream().filter(e -> e.getValue().contains("half=lower")
                || e.getValue().contains("_fence_gate")).map(Map.Entry::getKey).min(Comparator.comparingInt((Pos p) ->
                        -(p.x() - job.x) * front[0] - (p.z() - job.z) * front[1]).thenComparingInt(Pos::y))
                .orElse(new Pos(job.x, job.y, job.z));
        List<Pos> places = new ArrayList<>();
        for (int[] step : new int[][]{{1, 1}, {1, -1}, {1, 2}, {1, -2}, {2, 1}, {2, -1}, {-2, 0}, {-2, 1}, {-2, -1},
            {2, 0}, {3, 0}}) { // forward and sideways
            places.add(new Pos(door.x() + front[0] * step[0] - front[1] * step[1], door.y() + 1,
                    door.z() + front[1] * step[0] + front[0] * step[1]));
        }
        List<Pos> around = new ArrayList<>();
        int out = job.radius + 3;
        for (int x = job.x - out; x <= job.x + out; x++) {
            for (int z = job.z - out; z <= job.z + out; z++) {
                if (Math.max(Math.abs(x - job.x), Math.abs(z - job.z)) > job.radius) {
                    around.add(new Pos(x, door.y() + 1, z));
                }
            }
        }
        around.sort(Comparator.comparingInt(p -> (p.x() - door.x()) * (p.x() - door.x())
                + (p.z() - door.z()) * (p.z() - door.z())));
        for (int far = 0; far < 2; far++) {
            for (Pos p : far == 0 ? places : around) {
                for (int y = p.y() + far * 3; y >= p.y() - 3 - far * 5; y--) {
                    if (standable(world.getBlockAt(p.x(), y, p.z()))) {
                        return (p.x() + .5) + "," + y + "," + (p.z() + .5) + ","
                                + new int[]{180, -90, 0, 90}[Math.floorMod(job.turns, 4)];
                    }
                }
            }
        }
        return null;
    }

    private static boolean standable(Block feet) {
        Material floor = feet.getRelative(0, -1, 0).getType();
        return feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable()
                && !feet.getRelative(0, 1, 0).isLiquid() && (floor.isOccluding() || floor == Material.DIRT_PATH);
    }

    /** Buildings finished while the player was away, and things kept for them. */
    void welcome(Player player) {
        if (enabled) {
            mover.sleepAgain(player);
        }
        if (!enabled || !civs().isEnabled()) {
            return;
        }
        for (Job job : List.copyOf(state.jobs.values())) {
            if (job.player.equals(player.getUniqueId()) && job.stage.equals(CivsJobs.BUILT)) {
                register(player, job);
            }
        }
        if (crate(player) > 0) {
            remindCrate(player);
        }
    }

    /** Each kind counts once for a player's quests: taking a building down gives everything back. */
    private boolean firstOfItsKind(Player player, String type) {
        NamespacedKey key = new NamespacedKey(plugin, "models_built");
        String built = player.getPersistentDataContainer().getOrDefault(key, PersistentDataType.STRING, "");
        String kind = type.toLowerCase(Locale.ROOT);
        if (List.of(built.split(",")).contains(kind)) {
            return false;
        }
        player.getPersistentDataContainer().set(key, PersistentDataType.STRING,
                built.isEmpty() ? kind : built + "," + kind);
        return true;
    }

    /** Civs takes note of the building as if the player had just placed its block. */
    private void register(Player player, Job job) {
        Location mark = mark(job);
        Block block = mark.getBlock();
        BlockData old = block.getBlockData();
        BlockData icon = Bukkit.createBlockData("minecraft:" + job.icon);
        if (old.getMaterial() == icon.getMaterial()
                && old instanceof org.bukkit.block.data.type.Chest existing
                && existing.getType() != org.bukkit.block.data.type.Chest.Type.SINGLE) {
            icon = existing.clone();
        }
        block.setBlockData(icon, false);
        if (!job.reform) {
            int had = civs().countBlueprints(player, job.type);
            double bank = civs().townBank(mark);
            boolean accepted = civs().createRegion(player, job.type, mark);
            job.help = Math.max(0, bank - civs().townBank(mark));
            int has = civs().countBlueprints(player, job.type);
            if (has > had) {
                takeBlueprint(player, job.type); // the one Civs lent for the paperwork
            }
            if (!accepted) {
                plugin.getLogger().warning("O Civs recusou " + job.type + " em " + mark.toVector() + "; falta: "
                        + civs().missingBlocks(job.type, mark));
                block.setBlockData(job.replaces ? old : icon, false);
                player.sendMessage("§cO Civs não aceitou " + job.name + ". A obra é desfeita e volta tudo para você.");
                job.stage = CivsJobs.UNDO;
                save();
                takeDown(job);
                return;
            }
            block.setBlockData(icon, false);
            job.paid.stream().filter(i -> civs().blueprint(i, player) != null).findFirst().ifPresent(i -> {
                civs().storeBlueprint(mark, i);
                if (has < had) {
                    give(job.player, List.of(i.clone())); // Civs took another one the player was carrying
                }
            });
        }
        job.stage = CivsJobs.READY;
        if (!job.reform && firstOfItsKind(player, job.type)) {
            plugin.getQuestManager().handleObraStage(player, 1);
        }
        ObraBuilder.mendHalfChests(List.of(block));
        boolean another = job.old == null;
        settleOld(job);
        ObraModel model = model(job);
        if (model != null) {
            sign(job, model, player.getName());
            List<ItemStack> left = new ArrayList<>(job.salvaged);
            left.addAll(putBack(job, model));
            job.salvaged.clear();
            job.contents.clear();
            give(job.player, left);
        }
        builder.forget(job.site);
        save();
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f);
        player.sendMessage(Component.text("§a⚒ " + job.name + " está de pé! §7Quebrar os blocos dela à mão não dá"
                + " material: para tirar e receber tudo de volta, use §b§n[Desmontar]").clickEvent(
                ClickEvent.runCommand("/obra desmontar " + job.id)));
        if (!"@poste".equalsIgnoreCase(job.type)) {
            obras.cinematic().play(player, mark, Math.max(5, job.radius), job.turns, job.name,
                    "§fConstrução concluída!", 80, 80.0);
        }
        String town = civs().townNameAt(mark);
        if (another && town != null) {
            obras.smallChanged(town, true);
        }
        planner.tidy(job, town != null ? town : job.town, player, () -> {
            if (job.autoPath && !"@poste".equalsIgnoreCase(job.type)) {
                obras.connectPath(player, mark.getWorld(), town != null ? town : job.town,
                        entranceOf(job, null).at(), pathStyle(job));
            }
        });
    }

    /** The new building answers for the ground and for the payment of the one it replaced. */
    private void settleOld(Job job) {
        try {
            ObraModel ground = job.replaces ? builder.instance(job.site + GROUND) : null;
            if (ground != null) {
                builder.remember(job.site, 0, ground);
                builder.dropInstance(job.site + GROUND);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Construção " + job.id + ": " + e.getMessage());
        }
        job.paid.addAll(job.reused);
        job.reused.clear();
        Job before = job.old == null ? null : state.jobs.remove(job.old);
        if (before != null) {
            job.coins += before.coins;
            job.help += before.help;
            unindex(before);
            mover.drop(state.moves.stream().filter(m -> m.job.equals(before.id)).toList());
            builder.dropInstance(before.site);
            builder.dropBackup(before.site, 0);
            index(job);
        }
        job.old = null;
    }

    ObraModel model(Job job) {
        try {
            return builder.instance(job.site);
        } catch (IOException e) {
            plugin.getLogger().warning("Construção " + job.id + ": " + e.getMessage());
            return null;
        }
    }

    private static void sign(Job job, ObraModel model, String owner) {
        World world = Bukkit.getWorld(job.world);
        List<String> lines = wrap(job.name, 15);
        model.blocks().forEach((p, state) -> {
            if (state.contains("_sign") && world.getBlockAt(p.x(), p.y(), p.z()).getState() instanceof Sign sign) {
                for (int i = 0; i < Math.min(2, lines.size()); i++) {
                    sign.getSide(Side.FRONT).line(i, Component.text(lines.get(i)));
                }
                sign.getSide(Side.FRONT).line(2, Component.text("de"));
                sign.getSide(Side.FRONT).line(3, Component.text(owner));
                sign.update(false, false);
            }
        });
    }

    private static List<String> wrap(String text, int width) {
        List<String> out = new ArrayList<>(List.of(""));
        for (String word : text.split(" ")) {
            String line = out.getLast();
            if (line.isEmpty() || line.length() + word.length() < width) {
                out.set(out.size() - 1, line.isEmpty() ? word : line + " " + word);
            } else {
                out.add(word);
            }
        }
        return out;
    }

    /** Puts what the old chests held into the new ones, the marking block first. Returns what did not fit. */
    private static List<ItemStack> putBack(Job job, ObraModel model) {
        World world = Bukkit.getWorld(job.world);
        List<Pos> chests = new ArrayList<>(List.of(new Pos(job.x, job.y, job.z)));
        model.blocks().forEach((p, state) -> {
            if (ObraGrid.name(state).equals("chest") || ObraGrid.name(state).equals("barrel")) {
                chests.add(p);
            }
        });
        List<ItemStack> left = new ArrayList<>(job.contents);
        for (Pos p : chests) {
            if (world.getBlockAt(p.x(), p.y(), p.z()).getState(false) instanceof Container c && c.getInventory()
                    .getSize() >= 27) {
                Inventory inventory = c instanceof Chest chest ? chest.getBlockInventory() : c.getInventory();
                left = new ArrayList<>(inventory.addItem(left.toArray(ItemStack[]::new)).values());
            }
        }
        return left;
    }

    // ---- taking down --------------------------------------------------------

    /** Why this building cannot be taken down, or null. */
    String dismantle(Player player, Job job) {
        if (job.active() || mover.busy(job) || !enabled) {
            return "a obra ainda está em andamento";
        }
        Location mark = mark(job);
        if (mark.getWorld() == null) {
            return "o mundo dela não está carregado";
        }
        boolean registered = job.type.equals(civs().buildingAt(mark));
        if (registered && civs().holdsTown(mark)) {
            return "a vila depende desta construção";
        }
        ObraModel model = model(job);
        if (model == null) {
            return "o modelo dela se perdeu, desmonte à mão";
        }
        List<Pos> blocks = new ArrayList<>(model.blocks().keySet());
        blocks.add(new Pos(job.x, job.y, job.z));
        List<ItemStack> owed = owed(job);
        job.paid.clear();
        job.paid.addAll(owed);
        job.contents.addAll(CivsSalvage.contents(mark.getWorld(), blocks));
        if (registered) {
            civs().removeBuilding(mark);
        } else {
            job.paid.removeIf(i -> civs().blueprint(i, player) != null); // it came back when the block was broken
        }
        job.stage = CivsJobs.UNDO;
        mover.drop(state.moves.stream().filter(m -> m.job.equals(job.id)).toList());
        save();
        if (ObraSmall.is(job.type)) {
            obras.smallChanged(job.town, false);
        }
        takeDown(job);
        return null;
    }

    /** What was paid, less the chests, furnaces and the like that somebody already broke off and kept. */
    private List<ItemStack> owed(Job job) {
        List<ItemStack> paid = new ArrayList<>(job.paid.stream().map(ItemStack::clone).toList());
        World world = Bukkit.getWorld(job.world);
        ObraModel model = world == null ? null : model(job);
        return model == null ? paid : without(paid, new HashMap<>(CivsSalvage.kept(model.blocks(),
                new Pos(job.x, job.y, job.z), p -> world.getType(p.x(), p.y(), p.z()))));
    }

    private void takeDown(Job job) {
        World world = Bukkit.getWorld(job.world);
        if (world == null || !running.add(job.id)) {
            return;
        }
        Runnable done = () -> {
            running.remove(job.id);
            refund(job);
        };
        try {
            ObraModel model = builder.instance(job.site);
            if (model == null
                    || !builder.undo(job.site, model, List.of(), 0, world, perTick(model), outside(job), done)) {
                done.run();
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Construção " + job.id + ": " + e.getMessage());
            done.run();
        }
    }

    /** Gives back everything that was paid and forgets the building. */
    private void refund(Job job) {
        unindex(job);
        state.jobs.remove(job.id);
        builder.dropInstance(job.site);
        builder.dropInstance(job.site + GROUND);
        builder.dropBackup(job.site, 0);
        builder.dropInstance(job.site + CivsMover.LEVELLED);
        builder.dropBackup(job.site + CivsMover.LEVELLED, 0);
        if (job.old != null && state.jobs.get(job.old) != null) {
            index(state.jobs.get(job.old)); // it stands again
        }
        List<ItemStack> back = new ArrayList<>(job.paid);
        back.addAll(job.contents);
        if (job.help > 0) {
            civs().payTownBank(mark(job), job.help);
        }
        if (plugin.getVaultHook().isEnabled()) {
            OfflinePlayer owner = Bukkit.getOfflinePlayer(job.player);
            if (job.coins > job.help) {
                plugin.getVaultHook().getEconomy().depositPlayer(owner, job.coins - job.help);
            } else if (job.coins < job.help) {
                plugin.getVaultHook().getEconomy().withdrawPlayer(owner, job.help - job.coins);
            }
        }
        give(job.player, back);
        Player player = Bukkit.getPlayer(job.player);
        if (player != null) {
            player.sendMessage("§a" + job.name + ": §fvocê recebeu de volta o que tinha pago"
                    + (job.coins > 0 ? ", com " + (int) job.coins + " moedas" : "") + (job.help > 0
                    ? ". As " + (int) job.help + " que a vila deu de ajuda voltaram para o banco dela." : "."));
        }
    }

    // ---- built blocks -------------------------------------------------------

    /** What a ready-made building put there, or null when the place is not theirs. */
    Material built(Block block) {
        return enabled ? built.getOrDefault(block.getWorld().getName(), Map.of()).get(block.getBlockKey()) : null;
    }

    /** Stops tracking a block after it was broken and dropped normally (prevents duplication on dismantle). */
    void forgetBuilt(Block block) {
        if (enabled && block != null) {
            Map<Long, Material> map = built.get(block.getWorld().getName());
            if (map != null) {
                map.remove(block.getBlockKey());
            }
        }
    }

    /**
     * A block that the building needs to work was paid for, so whoever breaks it may keep it and put it back. It
     * comes off what taking the building down returns. False when it is only part of the drawing.
     */
    boolean release(Block block) {
        Job job = built(block) != block.getType() ? null : state.jobs.values().stream()
                .filter(j -> !j.hand && !j.active() && j.world.equals(block.getWorld().getName())
                        && Math.max(Math.abs(j.x - block.getX()), Math.abs(j.z - block.getZ())) <= j.radius)
                .filter(j -> j.type.equals(civs().buildingAt(mark(j)))).findFirst().orElse(null);
        Blueprint type = job == null ? null : civs().blueprint(job.type, null);
        if (type == null) {
            return false;
        }
        CivsSpec spec = CivsDraftSpec(type);
        Map<Pos, String> standing = new HashMap<>();
        for (int x = -spec.radius(); x <= spec.radius(); x++) {
            for (int y = -spec.radiusY(); y <= spec.radiusY(); y++) {
                for (int z = -spec.radius(); z <= spec.radius(); z++) {
                    standing.put(new Pos(x, y, z), block.getWorld().getType(job.x + x, job.y + y, job.z + z)
                            .getKey().getKey());
                }
            }
        }
        CivsSpec.Need need = spec.shortWithout(standing, 0,
                new Pos(block.getX() - job.x, block.getY() - job.y, block.getZ() - job.z));
        if (need == null) {
            return false;
        }
        Set<Material> any = need.any().stream().map(Material::matchMaterial).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        ItemStack paid = job.paid.stream().filter(i -> any.contains(i.getType()) && !i.hasItemMeta())
                .findFirst().orElse(null);
        double price = CivsCost.price(any, config);
        if (paid != null) {
            paid.setAmount(paid.getAmount() - 1);
            job.paid.removeIf(ItemStack::isEmpty);
        } else if (price >= 0 && job.coins >= price) {
            job.coins -= price;
        } else {
            return false;
        }
        forgetBuilt(block);
        save();
        return true;
    }

    void index(Job job) {
        ObraModel model = job.hand ? null : model(job); // whoever built it may still change it
        if (model == null) {
            return;
        }
        Map<Long, Material> blocks = built.computeIfAbsent(job.world, k -> new HashMap<>());
        List<Material> materials = ObraBuilder.states(model).stream().map(BlockData::getMaterial).toList();
        model.stages().get(0).stream().filter(e -> !materials.get(e.state()).isAir()).forEach(e ->
                blocks.put(ObraBuilder.key(e.x(), e.y(), e.z()), materials.get(e.state())));
        rooms.computeIfAbsent(job.world, k -> new HashSet<>()).addAll(ObraBuilder.rooms(model, 1));
        if (!running.contains(job.id) && !job.active()) {
            builder.forget(job.site);
        }
    }

    void unindex(Job job) {
        ObraModel model = model(job);
        Map<Long, Material> blocks = built.get(job.world);
        if (model != null && blocks != null) {
            model.stages().get(0).forEach(e -> blocks.remove(ObraBuilder.key(e.x(), e.y(), e.z())));
            rooms.getOrDefault(job.world, new HashSet<>()).removeAll(ObraBuilder.rooms(model, 1));
        }
    }

    /** Whether a finished building has a room there, or the open space that belongs to it. */
    boolean room(Block block) {
        return enabled && rooms.getOrDefault(block.getWorld().getName(), Set.of()).contains(block.getBlockKey());
    }

    // ---- upgrade existing buildings -----------------------------------------

    /** Upgrades saved `.obra.gz` models and pairs adjacent single chests across all standing player buildings. */
    void upgradeExistingChests(org.bukkit.command.CommandSender sender) {
        if (state == null) {
            return;
        }
        Map<String, List<Pos>> byWorld = new LinkedHashMap<>();
        int checked = 0;
        int modelsUpdated = 0;
        for (Job job : List.copyOf(state.jobs.values())) {
            if (job.active() || job.hand) {
                continue;
            }
            World world = Bukkit.getWorld(job.world);
            if (world == null) {
                continue;
            }
            checked++;
            List<Pos> list = byWorld.computeIfAbsent(job.world, k -> new ArrayList<>());
            try {
                ObraModel raw = builder.instance(job.site);
                if (raw != null) {
                    ObraModel upgraded = ObraGrid.pairChestsInModel(raw);
                    builder.saveInstance(job.site, upgraded);
                    modelsUpdated++;
                    upgraded.blocks().forEach((p, stateName) -> {
                        String n = ObraGrid.name(stateName);
                        if (n.equals("chest") || n.equals("trapped_chest")) {
                            list.add(p);
                        }
                    });
                    builder.forget(job.site);
                } else {
                    int r = Math.max(2, job.radius);
                    for (int x = job.x - r; x <= job.x + r; x++) {
                        for (int z = job.z - r; z <= job.z + r; z++) {
                            for (int y = job.y - 2; y <= job.y + r + 4; y++) {
                                list.add(new Pos(x, y, z));
                            }
                        }
                    }
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Atualizar baús de " + job.id + ": " + e.getMessage());
            }
        }
        if (byWorld.isEmpty()) {
            sender.sendMessage("§eNenhuma construção pronta encontrada para atualizar baús.");
            return;
        }
        int finalChecked = checked;
        int finalModelsUpdated = modelsUpdated;
        List<Map.Entry<String, List<Pos>>> entries = new ArrayList<>(byWorld.entrySet());
        int[] totalPairs = {0};
        runChestPairBatch(entries, 0, totalPairs, () -> sender.sendMessage(
                "§a⚒ Baús atualizados em §f" + finalChecked + "§a construções (§f" + finalModelsUpdated
                        + "§a modelos salvos): §e" + totalPairs[0]
                        + "§a baús duplos formados (nenhum item foi perdido)."));
    }

    private void runChestPairBatch(List<Map.Entry<String, List<Pos>>> entries, int idx, int[] totalPairs,
                                   Runnable whenAllDone) {
        if (idx >= entries.size()) {
            whenAllDone.run();
            return;
        }
        Map.Entry<String, List<Pos>> entry = entries.get(idx);
        World world = Bukkit.getWorld(entry.getKey());
        if (world == null) {
            runChestPairBatch(entries, idx + 1, totalPairs, whenAllDone);
            return;
        }
        builder.pairChestsInArea(world, entry.getValue(), pairs -> {
            totalPairs[0] += pairs;
            runChestPairBatch(entries, idx + 1, totalPairs, whenAllDone);
        });
    }

    /**
     * Rebuilds standing ready-made buildings in place with the latest generator, keeping their contents and their
     * place in Civs. Only those whose drawing is on record and that nobody changed since.
     */
    void upgradeExistingModels(org.bukkit.command.CommandSender sender, String filter) {
        if (state == null) {
            return;
        }
        String f = filter == null || filter.isBlank() ? "todos" : filter.trim();
        List<Job> targets = state.jobs.values().stream()
                .filter(j -> !j.active() && !running.contains(j.id) && !mover.busy(j))
                .filter(j -> f.equalsIgnoreCase("todos")
                        || j.id.equalsIgnoreCase(f)
                        || (j.town != null && j.town.equalsIgnoreCase(f)))
                .toList();
        if (targets.isEmpty()) {
            sender.sendMessage("§eNenhuma construção pronta encontrada para '" + f + "'.");
            return;
        }
        List<Job> known = targets.stream().filter(CivsDesigner::drawingKnown).toList();
        if (known.size() < targets.size()) {
            sender.sendMessage("§e" + (targets.size() - known.size()) + " construções são de antes de o desenho ficar"
                    + " guardado e continuam como estão. Para mudar uma delas, use §f/obra modelos§e.");
        }
        if (known.isEmpty()) {
            return;
        }
        sender.sendMessage("§6⚒ Iniciando atualização de §f" + known.size() + "§6 construções...");
        runModelUpgradeQueue(known, 0, new int[2], sender);
    }

    /** Without its style and palette on record, a redrawn building would come out as another one. */
    static boolean drawingKnown(Job job) {
        return job.style != null && job.look != null && job.color != null
                && Arrays.stream(CivsStyle.values()).anyMatch(s -> s.name().equals(job.style));
    }

    /** {@code doneCount}: rebuilt, and left alone because somebody changed them. */
    private void runModelUpgradeQueue(List<Job> targets, int idx, int[] doneCount,
                                      org.bukkit.command.CommandSender sender) {
        if (idx >= targets.size()) {
            sender.sendMessage("§a⚒ Atualização concluída: §f" + doneCount[0] + "/" + targets.size()
                    + "§a construções reconstruídas com o novo modelo."
                    + (doneCount[1] == 0 ? "" : " §e" + doneCount[1] + " têm mudanças de jogadores e ficaram como"
                    + " estão."));
            return;
        }
        Job job = targets.get(idx);
        World world = Bukkit.getWorld(job.world);
        ObraSmall small = obras.small(job.type);
        Blueprint bp = small != null ? small.blueprint() : civs().blueprint(job.type, null);
        if (world == null || bp == null || !running.add(job.id)) {
            runModelUpgradeQueue(targets, idx + 1, doneCount, sender);
            return;
        }
        try {
            ObraModel oldModel = builder.instance(job.site);
            CivsLook drawn = looks.get(job.look);
            if (oldModel == null || drawn == null) {
                throw new IOException("sem o modelo ou a paleta");
            }
            CivsLook look = drawn.withColor(job.color);
            CivsSpec spec = small != null ? small.spec() : CivsDraftSpec(bp);
            CivsArchitect.Design design = CivsArchitect.draw(spec, CivsStyle.valueOf(job.style), look, job.plan);
            if (!design.missing().isEmpty()) {
                throw new IOException("o desenho novo não chega ao que o Civs pede");
            }
            ObraShape shape = CivsArchitect.shape(design, spec);
            Spot at = new Spot(job.x, job.y - design.centerY(), job.z, job.turns);

            ObraTerrain.scan(plugin, world, job.x, job.z, Math.max(4, job.radius) + 6, terrain -> {
                if (terrain == null) {
                    running.remove(job.id);
                    runModelUpgradeQueue(targets, idx + 1, doneCount, sender);
                    return;
                }
                Map<Pos, String> old = oldModel.blocks();
                if (CivsSalvage.altered(old, new Pos(job.x, job.y, job.z),
                        p -> world.getType(p.x(), p.y(), p.z()).getKey().getKey())) {
                    doneCount[1]++;
                    running.remove(job.id);
                    runModelUpgradeQueue(targets, idx + 1, doneCount, sender);
                    return;
                }
                List<Pos> contentPositions = new ArrayList<>(old.keySet());
                contentPositions.add(new Pos(job.x, job.y, job.z));
                List<ItemStack> savedContents = CivsSalvage.contents(world, contentPositions);
                Rect box = new Rect(job.x - job.radius - 1, job.z - job.radius - 1,
                        job.x + job.radius + 1, job.z + job.radius + 1);
                savedContents.addAll(CivsSalvage.ornaments(world, box, job.y - job.radius - 2,
                        job.y + job.radius + 8));

                Map<Pos, String> combined = new HashMap<>();
                Map<Pos, String> standing = new HashMap<>();
                old.forEach((p, was) -> {
                    if (p.y() < at.y()) {
                        standing.put(p, was); // the foundations hold the new one too
                    } else {
                        combined.put(p, ObraGrid.AIR);
                    }
                });
                standing.putAll(shape.settled(at, s -> s, terrain, 1, look.block("@base")).blocks());
                ObraModel fresh = ObraGrid.model(List.of(standing));
                combined.putAll(standing);
                combined.remove(new Pos(job.x, job.y, job.z)); // keep Civs marking block intact
                ObraModel merged = ObraGrid.model(List.of(combined));

                unindex(job);
                try {
                    builder.saveInstance(job.site, fresh);
                    save();
                } catch (IOException e) {
                    plugin.getLogger().warning("Atualizar modelo " + job.id + ": " + e.getMessage());
                    running.remove(job.id);
                    runModelUpgradeQueue(targets, idx + 1, doneCount, sender);
                    return;
                }

                builder.build(job.site + "-upg", merged, 0, world, perTick(merged), outside(job), true, () -> {
                    keepGround(job);
                    index(job);
                    OfflinePlayer owner = Bukkit.getOfflinePlayer(job.player);
                    sign(job, fresh, job.who != null ? job.who : owner.getName() == null ? job.name : owner.getName());
                    job.contents.addAll(savedContents);
                    List<ItemStack> leftover = putBack(job, fresh);
                    job.contents.clear();
                    if (!leftover.isEmpty()) {
                        give(job.player, leftover);
                    }
                    running.remove(job.id);
                    doneCount[0]++;
                    runModelUpgradeQueue(targets, idx + 1, doneCount, sender);
                });
            });
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Atualizar modelo " + job.id + ": " + e.getMessage());
            running.remove(job.id);
            runModelUpgradeQueue(targets, idx + 1, doneCount, sender);
        }
    }

    /** What the new model covered for the first time joins the memory of the ground, for when it is taken down. */
    private void keepGround(Job job) {
        try {
            ObraModel before = builder.before(job.site, 0);
            ObraModel covered = builder.before(job.site + "-upg", 0);
            if (before != null && covered != null) {
                Map<Pos, String> added = covered.blocks();
                added.keySet().removeAll(before.blocks().keySet());
                if (!added.isEmpty()) {
                    builder.remember(job.site, 0, ObraGrid.model(List.of(added)));
                }
            }
            builder.dropBackup(job.site + "-upg", 0);
        } catch (IOException e) {
            plugin.getLogger().warning("Terreno de " + job.id + ": " + e.getMessage());
        }
    }

    private static CivsSpec CivsDraftSpec(Blueprint b) {
        List<CivsSpec.Need> needs = new ArrayList<>();
        b.needs().forEach(n -> needs.add(new CivsSpec.Need(n.getKey().stream()
                .map(m -> m.name().toLowerCase(java.util.Locale.ROOT))
                .collect(java.util.stream.Collectors.toSet()), n.getValue())));
        return new CivsSpec(b.key(), b.icon().name().toLowerCase(java.util.Locale.ROOT), b.radius(), b.radiusY(), needs);
    }
}
