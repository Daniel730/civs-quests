package dev.daniel730.rpgserver.obra;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.joml.Vector3f;
import org.joml.Quaternionf;
import org.bukkit.util.Transformation;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display;
import org.bukkit.Color;
import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.obra.ObraDefinition.Stage;
import dev.daniel730.rpgserver.obra.ObraState.Progress;
import io.papermc.paper.math.Position;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Obra do Reino: ready-made buildings that appear stage by stage as players deliver materials,
 * coins and hunts. A town only grows to the next ring once every building of the current one is up.
 */
public final class ObraService {

    static final String MASTER = "mestre";
    private static final long PREVIEW_TICKS = 20L * 20;

    private final RpgServerPlugin plugin;
    private final ObraBuilder builder;
    private final File configFile;
    final NamespacedKey npcKey;
    private final NamespacedKey labelKey;
    private YamlConfiguration config = new YamlConfiguration();
    private List<ObraDefinition> obras = List.of();
    private ObraState state;
    private BukkitTask task;
    private final Set<String> running = new HashSet<>();
    private final Set<UUID> previewing = new HashSet<>();
    private final Set<Long> builtBlocks = new HashSet<>();

    public ObraService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.builder = new ObraBuilder(plugin);
        this.configFile = new File(plugin.getDataFolder(), "obras.yml");
        this.npcKey = new NamespacedKey(plugin, "obra_npc");
        this.labelKey = new NamespacedKey(plugin, "obra_label");
    }

    public void start() {
        stop();
        if (!configFile.isFile()) {
            plugin.saveResource("obras.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(configFile);
        obras = ObraDefinition.parse(config.getConfigurationSection("obras"));
        if (state == null) {
            state = new ObraState(new File(plugin.getDataFolder(), "obras-state.yml"));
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
        for (ObraDefinition obra : obras) {
            if (progress(obra).building) {
                build(obra); // a restart interrupted this stage
            }
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (state != null) {
            save();
        }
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

    ObraDefinition obra(String id) {
        return obras.stream().filter(o -> o.id().equalsIgnoreCase(id)).findFirst().orElse(null);
    }

    Progress progress(ObraDefinition obra) {
        return state.of(obra.id());
    }

    boolean finished(ObraDefinition obra) {
        return progress(obra).done >= obra.stages().size();
    }

    int finishedCount() {
        return (int) obras.stream().filter(this::finished).count();
    }

    /** The first ring is always open; the others open once the town has grown over them. */
    boolean ringOpen(int ring) {
        if (ring <= 1) {
            return true;
        }
        String type = plugin.getCivsHook().townType(config.getString("town"));
        return type != null && ringsRequired(type) >= ring - 1;
    }

    /** How many rings must be finished before the town can be of this type. */
    private int ringsRequired(String townType) {
        return config.getInt("expansion-gate." + townType.toLowerCase(Locale.ROOT), 0);
    }

    /** Chosen shape, copied from another building when this one follows it. */
    String variant(ObraDefinition obra) {
        ObraDefinition source = obra.follows() == null ? null : obra(obra.follows());
        return progress(source != null ? source : obra).variant;
    }

    /** Stage currently collecting deliveries, or null when finished, closed or under construction. */
    Stage openStage(ObraDefinition obra) {
        Progress p = progress(obra);
        return p.building || finished(obra) || !ringOpen(obra.ring()) ? null : obra.stages().get(p.done);
    }

    World world() {
        return Bukkit.getWorld(config.getString("world", "world"));
    }

    private void tick() {
        ensureNpcs();
        try {
            state.saveIfDirty();
        } catch (IOException e) {
            plugin.getLogger().warning("Não foi possível salvar obras-state.yml: " + e.getMessage());
        }
    }

    private void save() {
        try {
            state.save();
        } catch (IOException e) {
            plugin.getLogger().warning("Não foi possível salvar obras-state.yml: " + e.getMessage());
        }
    }

    // ---- deliveries ---------------------------------------------------------

    void deliverItems(Player player, ObraDefinition obra, String key) {
        Stage stage = openStage(obra);
        if (stage == null || !variantReady(player, obra)) {
            return;
        }
        int missing = stage.missing(key, progress(obra).paid);
        int taken = 0;
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && taken < missing; i++) {
            if (ObraItems.deliverable(key, contents[i])) {
                int n = Math.min(contents[i].getAmount(), missing - taken);
                contents[i].setAmount(contents[i].getAmount() - n);
                taken += n;
            }
        }
        if (taken == 0) {
            player.sendMessage(missing == 0 ? "§aIsso já está completo."
                    : "§eVocê não tem: §f" + ObraItems.label(key) + "§e.");
            return;
        }
        player.getInventory().setStorageContents(contents);
        contribute(player, obra, key, taken);
    }

    void deliverCoins(Player player, ObraDefinition obra, int wanted) {
        Stage stage = openStage(obra);
        if (stage == null || !variantReady(player, obra) || !plugin.getVaultHook().isEnabled()) {
            return;
        }
        int amount = (int) Math.min(Math.min(wanted, stage.missing(ObraDefinition.COINS, progress(obra).paid)),
                Math.floor(plugin.getVaultHook().getBalance(player)));
        Economy economy = plugin.getVaultHook().getEconomy();
        if (amount <= 0 || !economy.withdrawPlayer(player, amount).transactionSuccess()) {
            player.sendMessage("§eNada para entregar em moedas.");
            return;
        }
        contribute(player, obra, ObraDefinition.COINS, amount);
    }

    /** A monster counts for the first building that still asks for hunting. */
    void countHunt(Player player) {
        for (ObraDefinition obra : obras) {
            Stage stage = openStage(obra);
            if (stage != null && !needsVariant(obra)
                    && stage.missing(ObraDefinition.HUNT, progress(obra).paid) > 0) {
                contribute(player, obra, ObraDefinition.HUNT, 1);
                return;
            }
        }
    }

    boolean needsVariant(ObraDefinition obra) {
        return obra.models().size() > 1 && !obra.models().containsKey(String.valueOf(variant(obra)));
    }

    boolean canChooseVariant(ObraDefinition obra) {
        Progress p = progress(obra);
        return obra.choosable() && ringOpen(obra.ring()) && p.done == 0 && !p.building && p.paid.isEmpty();
    }

    void chooseVariant(Player player, ObraDefinition obra, String variant) {
        if (!canChooseVariant(obra) || !obra.models().containsKey(variant)) {
            return;
        }
        if (!plugin.getCivsHook().isTownMember(player, config.getString("town"))
                && !player.hasPermission("rpg.admin")) {
            player.sendMessage("§cSó quem é de " + config.getString("town") + " escolhe o formato.");
            return;
        }
        progress(obra).variant = variant;
        save();
        player.sendMessage("§a" + obra.name() + ": §f" + variant + "§a. Dá para trocar até a primeira entrega.");
    }

    private boolean variantReady(Player player, ObraDefinition obra) {
        if (needsVariant(obra)) {
            player.sendMessage("§eEscolha o formato antes de entregar.");
            return false;
        }
        return true;
    }

    private void contribute(Player player, ObraDefinition obra, String key, int amount) {
        Progress p = progress(obra);
        Stage stage = obra.stages().get(p.done);
        p.paid.merge(key, amount, Integer::sum);
        p.helpers.merge(player.getUniqueId().toString(), stage.weight(key, amount), Double::sum);
        state.markDirty();
        player.sendActionBar(Component.text("§6" + obra.name() + " §7• §f" + ObraItems.label(key) + " §e"
                + p.paid.get(key) + "/" + stage.needs().get(key)));
        if (key.equals(ObraDefinition.HUNT)) {
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.4f);
        } else {
            player.playSound(player.getLocation(), Sound.BLOCK_WOOD_PLACE, 1f, 1f);
        }
        if (stage.complete(p.paid)) {
            p.building = true;
            save();
            Bukkit.broadcast(Component.text("§6⚒ " + obra.name() + "§f: a etapa §e" + stage.name()
                    + "§f está completa. A construção começou!"));
            build(obra);
        }
    }

    /** Completes the open stage without deliveries (admin). */
    boolean forceStage(ObraDefinition obra) {
        if (openStage(obra) == null || needsVariant(obra)) {
            return false;
        }
        progress(obra).building = true;
        save();
        build(obra);
        return true;
    }

    // ---- construction -------------------------------------------------------

    ObraModel model(ObraDefinition obra, String variant) throws IOException {
        String name = obra.models().get(variant);
        return builder.model(name != null ? name : obra.models().values().iterator().next());
    }

    private int perTick() {
        return Math.max(1, config.getInt("blocks-per-tick", 25));
    }

    private Location evacuationPoint() {
        Location master = place(config.getString("mestre", ""));
        return master != null ? master : world().getSpawnLocation();
    }

    private void build(ObraDefinition obra) {
        if (!running.add(obra.id())) {
            return;
        }
        Progress p = progress(obra);
        int stage = p.done;
        try {
            ObraModel model = model(obra, variant(obra));
            builder.build(obra.id(), model, stage, world(), perTick(), evacuationPoint(), () -> {
                running.remove(obra.id());
                index(model, stage);
                stageBuilt(obra, stage);
            });
        } catch (IOException | RuntimeException e) {
            running.remove(obra.id());
            plugin.getLogger().warning("Obra " + obra.id() + " não pôde ser construída: " + e.getMessage());
        }
    }

    private void stageBuilt(ObraDefinition obra, int index) {
        Progress p = progress(obra);
        Stage stage = obra.stages().get(index);
        double total = p.helpers.values().stream().mapToDouble(Double::doubleValue).sum();
        p.helpers.forEach((id, weight) -> stage.skillXp().forEach((skill, xp) ->
                state.pendingXp.computeIfAbsent(id, k -> new LinkedHashMap<>())
                        .merge(skill, xp * weight / total, Double::sum)));
        p.done = index + 1;
        p.building = false;
        p.paid.clear();
        p.helpers.clear();
        save();
        Bukkit.getOnlinePlayers().forEach(this::payPendingXp);

        boolean whole = finished(obra);
        String subtitle = whole ? obra.sphere() ? "§fObra concluída. O reino ganhou uma esfera do dragão!"
                : "§fObra concluída!" : "§fEtapa pronta: " + stage.name();
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.showTitle(Title.title(Component.text("§6" + obra.name()), Component.text(subtitle)));
            player.playSound(player.getLocation(), whole ? Sound.UI_TOAST_CHALLENGE_COMPLETE
                    : Sound.BLOCK_ANVIL_USE, 1f, 1f);
        }
        ensureNpcs();
        if (whole && ringFinished(obra.ring())) {
            Bukkit.broadcast(Component.text("§6★ O anel " + obra.ring() + " de " + config.getString("town")
                    + " está completo! §fA vila já pode crescer."));
        }
    }

    void payPendingXp(Player player) {
        if (state == null || !plugin.getCivsHook().isEnabled()) {
            return;
        }
        Map<String, Double> xp = state.pendingXp.remove(player.getUniqueId().toString());
        if (xp != null) {
            xp.forEach((skill, amount) -> plugin.getCivsHook().addSkillXp(player, skill, amount));
            player.sendMessage("§6⚒ Sua ajuda nas obras rendeu experiência de construção.");
            save();
        }
    }

    /** Removes the last finished stage (admin). Deliveries are not returned. */
    boolean undoStage(ObraDefinition obra) throws IOException {
        Progress p = progress(obra);
        if (p.building || p.done == 0 || !running.add(obra.id())) {
            return false;
        }
        ObraModel model = model(obra, variant(obra));
        boolean started = false;
        try {
            started = builder.undo(obra.id(), model, p.done - 1, world(), perTick(), evacuationPoint(), () -> {
                running.remove(obra.id());
                p.done--;
                p.paid.clear();
                p.helpers.clear();
                save();
                indexBuiltBlocks();
                ensureNpcs();
            });
            return started;
        } finally {
            if (!started) {
                running.remove(obra.id());
            }
        }
    }

    boolean isBuilt(long blockKey) {
        return builtBlocks.contains(blockKey);
    }

    private void indexBuiltBlocks() {
        builtBlocks.clear();
        for (ObraDefinition obra : obras) {
            Progress p = progress(obra);
            if (p.done == 0) {
                continue;
            }
            try {
                ObraModel model = model(obra, variant(obra));
                for (int i = 0; i < p.done; i++) {
                    index(model, i);
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Obra " + obra.id() + ": " + e.getMessage());
            }
        }
    }

    private void index(ObraModel model, int stage) {
        for (ObraModel.Entry e : model.stages().get(stage)) {
            if (!model.palette().get(e.state()).equals("minecraft:air")) {
                builtBlocks.add(ObraBuilder.key(e.x(), e.y(), e.z()));
            }
        }
    }

    /** Shows the finished building only to this player for a few seconds. */
    void preview(Player player, ObraDefinition obra, String variant) {
        World world = world();
        if (!player.getWorld().equals(world)) {
            player.sendMessage("§eVá até " + config.getString("town") + " para ver a prévia.");
            return;
        }
        if (!previewing.add(player.getUniqueId())) {
            player.sendMessage("§eA prévia atual ainda está aparecendo.");
            return;
        }
        Map<Position, BlockData> ghost = new HashMap<>();
        try {
            ObraModel model = model(obra, variant);
            List<BlockData> states = ObraBuilder.states(model);
            model.merged().forEach((e, s) -> ghost.put(Position.block(e.x(), e.y(), e.z()), states.get(s)));
        } catch (IOException e) {
            previewing.remove(player.getUniqueId());
            plugin.getLogger().warning("Prévia de " + obra.id() + ": " + e.getMessage());
            return;
        }
        player.closeInventory();
        player.sendMultiBlockChange(ghost);
        player.sendMessage("§b✦ Prévia de " + obra.name() + "§f por 20 segundos. Só você está vendo.");
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            previewing.remove(player.getUniqueId());
            if (player.isOnline() && player.getWorld().equals(world)) {
                ghost.replaceAll((pos, old) -> world.isChunkLoaded(pos.blockX() >> 4, pos.blockZ() >> 4)
                        ? world.getBlockAt(pos.blockX(), pos.blockY(), pos.blockZ()).getBlockData() : old);
                player.sendMultiBlockChange(ghost);
            }
        }, PREVIEW_TICKS);
    }

    // ---- expansion gate -----------------------------------------------------

    boolean ringFinished(int ring) {
        List<ObraDefinition> inRing = obras.stream().filter(o -> o.ring() == ring).toList();
        return !inRing.isEmpty() && inRing.stream().allMatch(this::finished);
    }

    /** Message explaining why the town cannot grow to this type yet, or null when it can. */
    String expansionBlock(String townType) {
        int needed = ringsRequired(townType);
        for (int ring = 1; ring <= needed; ring++) {
            int r = ring;
            if (ringFinished(ring)) {
                continue;
            }
            List<String> missing = obras.stream().filter(o -> o.ring() == r && !finished(o))
                    .map(ObraDefinition::name).toList();
            return missing.isEmpty() ? "§cAs obras do anel " + ring + " ainda não foram abertas."
                    : "§cAntes de crescer, termine as obras do anel " + ring + ": §f" + String.join(", ", missing)
                    + "§c. Use §e/obra§c.";
        }
        return null;
    }

    // ---- npcs ---------------------------------------------------------------

    private record NpcSpot(String role, String name, String profession, Location at) {
    }

    private List<NpcSpot> expectedNpcs() {
        List<NpcSpot> out = new ArrayList<>();
        out.add(new NpcSpot(MASTER, "Mestre de Obras", "toolsmith", place(config.getString("mestre", ""))));
        for (ObraDefinition obra : obras) {
            if (obra.npc() != null && finished(obra)) {
                out.add(new NpcSpot(obra.npc().role(), obra.npc().name(), obra.npc().profession(),
                        place(obra.npc().at())));
            }
        }
        out.removeIf(n -> n.at() == null);
        return out;
    }

    /** One tagged villager per role, exactly at its place; extras and outdated ones are removed. */
    void ensureNpcs() {
        if (!enabled()) {
            return;
        }
        Map<String, NpcSpot> expected = new LinkedHashMap<>();
        expectedNpcs().forEach(n -> expected.put(n.role(), n));
        Set<String> present = new HashSet<>();
        for (Villager villager : world().getEntitiesByClass(Villager.class)) {
            String role = role(villager);
            if (role == null) {
                continue;
            }
            NpcSpot spot = expected.get(role);
            if (spot == null || spot.at().distanceSquared(villager.getLocation()) > 1 || !present.add(role)) {
                villager.remove();
            }
        }
        for (NpcSpot spot : expected.values()) {
            Location at = spot.at();
            if (!present.contains(spot.role()) && world().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                    && at.getChunk().isEntitiesLoaded()) {
                spawn(spot);
            }
        }
        ensureLabels();
    }

    /** Same idea as the NPCs: one text per finished building that has a sign. */
    private void ensureLabels() {
        Map<String, ObraDefinition> expected = new LinkedHashMap<>();
        obras.stream().filter(o -> o.label() != null && finished(o) && place(o.label().at()) != null)
                .forEach(o -> expected.put(o.id(), o));
        Set<String> present = new HashSet<>();
        for (TextDisplay text : world().getEntitiesByClass(TextDisplay.class)) {
            String id = text.getPersistentDataContainer().get(labelKey, PersistentDataType.STRING);
            if (id != null && (!expected.containsKey(id) || !present.add(id)
                    || place(expected.get(id).label().at()).distanceSquared(text.getLocation()) > 0.01)) {
                text.remove();
                present.remove(id);
            }
        }
        for (ObraDefinition obra : expected.values()) {
            Location at = place(obra.label().at());
            if (!present.contains(obra.id()) && world().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                    && at.getChunk().isEntitiesLoaded()) {
                world().spawn(at, TextDisplay.class, t -> {
                    t.text(LegacyComponentSerializer.legacySection().deserialize(obra.label().text()));
                    t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                    t.setBrightness(new Display.Brightness(15, 15));
                    float scale = obra.label().scale();
                    t.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                            new Vector3f(scale, scale, 1f), new Quaternionf()));
                    t.getPersistentDataContainer().set(labelKey, PersistentDataType.STRING, obra.id());
                });
            }
        }
    }

    private void spawn(NpcSpot spot) {
        world().spawn(spot.at(), Villager.class, v -> {
            v.setAI(false);
            v.setInvulnerable(true);
            v.setSilent(true);
            v.setCollidable(false);
            v.setRemoveWhenFarAway(false);
            Villager.Profession profession = Registry.VILLAGER_PROFESSION.get(
                    NamespacedKey.minecraft(spot.profession().toLowerCase(Locale.ROOT)));
            if (profession != null) {
                v.setProfession(profession);
            }
            v.setVillagerLevel(5);
            v.customName(Component.text("§6" + spot.name()));
            v.setCustomNameVisible(true);
            v.getPersistentDataContainer().set(npcKey, PersistentDataType.STRING, spot.role());
        });
    }

    String role(Entity entity) {
        return entity.getPersistentDataContainer().get(npcKey, PersistentDataType.STRING);
    }

    void moveMaster(Location to) throws IOException {
        config.set("mestre", String.format(Locale.ROOT, "%.1f,%.1f,%.1f,%.0f", to.getX(), to.getY(), to.getZ(),
                to.getYaw()));
        config.save(configFile);
        ensureNpcs();
    }

    /** Parses "x,y,z,yaw" in the configured world; null when malformed. */
    private Location place(String raw) {
        String[] p = raw.split(",");
        try {
            return new Location(world(), Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()),
                    Double.parseDouble(p[2].trim()), p.length > 3 ? Float.parseFloat(p[3].trim()) : 0f, 0f);
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    // ---- effects ------------------------------------------------------------

    /** Applies "EFEITO:nível:segundos" entries. */
    void applyEffects(Player player, List<String> effects) {
        for (String raw : effects) {
            PotionEffect effect = parseEffect(raw);
            if (effect == null) {
                plugin.getLogger().warning("obras.yml: efeito inválido '" + raw + "'");
            } else {
                player.addPotionEffect(effect);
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
