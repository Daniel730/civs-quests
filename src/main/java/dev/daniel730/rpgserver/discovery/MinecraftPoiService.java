package dev.daniel730.rpgserver.discovery;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.profile.PlayerProfile;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.generator.structure.GeneratedStructure;
import org.bukkit.generator.structure.Structure;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.StructureSearchResult;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Turns real Minecraft generated structures into RPG points of interest: zero-lag discovery when
 * entering a structure's chunk, plus cached on-demand locating for particle tracking.
 */
public final class MinecraftPoiService implements Listener {

    public record StructurePoi(String id, String name, World.Environment env, Material icon,
                               List<String> structureKeys, int searchRadiusChunks,
                               double firstReward, double repeatReward) {
        public String typeId() {
            return "mc:" + id;
        }
    }

    public static final int LOCATE_BUCKET = 512;
    private static final long HIT_TTL_MS = 10 * 60 * 1000L;
    private static final long MISS_TTL_MS = 2 * 60 * 1000L;
    private static final double BBOX_MARGIN = 4.0;

    private static final List<StructurePoi> CATALOG = List.of(
            // Overworld
            new StructurePoi("village", "Vila", World.Environment.NORMAL, Material.BELL,
                    List.of("village_plains", "village_taiga", "village_savanna",
                            "village_desert", "village_snowy"), 64, 50, 20),
            new StructurePoi("pillager_outpost", "Posto Pillager", World.Environment.NORMAL, Material.CROSSBOW,
                    List.of("pillager_outpost"), 64, 60, 25),
            new StructurePoi("ruined_portal", "Portal em Ruínas", World.Environment.NORMAL, Material.OBSIDIAN,
                    List.of("ruined_portal", "ruined_portal_desert", "ruined_portal_jungle",
                            "ruined_portal_mountain", "ruined_portal_ocean", "ruined_portal_swamp"), 48, 40, 15),
            new StructurePoi("shipwreck", "Navio Naufragado", World.Environment.NORMAL, Material.OAK_BOAT,
                    List.of("shipwreck", "shipwreck_beached"), 64, 45, 20),
            new StructurePoi("desert_pyramid", "Templo do Deserto", World.Environment.NORMAL, Material.SANDSTONE,
                    List.of("desert_pyramid"), 80, 75, 30),
            new StructurePoi("jungle_pyramid", "Templo da Selva", World.Environment.NORMAL, Material.MOSSY_COBBLESTONE,
                    List.of("jungle_pyramid"), 80, 75, 30),
            new StructurePoi("igloo", "Iglu", World.Environment.NORMAL, Material.SNOW_BLOCK,
                    List.of("igloo"), 64, 50, 20),
            new StructurePoi("swamp_hut", "Cabana da Bruxa", World.Environment.NORMAL, Material.CAULDRON,
                    List.of("swamp_hut"), 80, 60, 25),
            new StructurePoi("trail_ruins", "Ruínas de Trilha", World.Environment.NORMAL, Material.TERRACOTTA,
                    List.of("trail_ruins"), 80, 60, 25),
            new StructurePoi("trial_chambers", "Câmara dos Desafios", World.Environment.NORMAL, Material.COPPER_BULB,
                    List.of("trial_chambers"), 80, 100, 40),
            new StructurePoi("monument", "Monumento Oceânico", World.Environment.NORMAL, Material.SEA_LANTERN,
                    List.of("monument"), 100, 120, 50),
            new StructurePoi("mansion", "Mansão da Floresta", World.Environment.NORMAL, Material.DARK_OAK_DOOR,
                    List.of("mansion"), 120, 150, 60),
            new StructurePoi("ancient_city", "Cidade Ancestral", World.Environment.NORMAL, Material.SCULK_CATALYST,
                    List.of("ancient_city"), 100, 150, 60),
            new StructurePoi("stronghold", "Fortaleza do End", World.Environment.NORMAL, Material.ENDER_EYE,
                    List.of("stronghold"), 120, 150, 60),
            // Nether
            new StructurePoi("fortress", "Fortaleza do Nether", World.Environment.NETHER, Material.NETHER_BRICKS,
                    List.of("fortress"), 80, 100, 40),
            new StructurePoi("bastion_remnant", "Bastião", World.Environment.NETHER,
                    Material.POLISHED_BLACKSTONE_BRICKS, List.of("bastion_remnant"), 80, 100, 40),
            // End
            new StructurePoi("end_city", "Cidade do End", World.Environment.THE_END, Material.PURPUR_BLOCK,
                    List.of("end_city"), 100, 150, 60)
    );

    private record CachedLocate(Location location, long expiresAt) { }

    private final RpgServerPlugin plugin;
    private final Map<UUID, String> lastChunk = new HashMap<>();
    private final Map<String, CachedLocate> locateCache = new HashMap<>();

    public MinecraftPoiService(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    public static List<StructurePoi> catalogFor(World.Environment env) {
        return CATALOG.stream().filter(p -> p.env() == env).toList();
    }

    public static StructurePoi byId(String id) {
        if (id == null) {
            return null;
        }
        for (StructurePoi poi : CATALOG) {
            if (poi.id().equalsIgnoreCase(id)) {
                return poi;
            }
        }
        return null;
    }

    /** Maps a Minecraft structure key (e.g. {@code village_plains}) to its grouped POI id (e.g. {@code village}). */
    static String mapStructureKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return null;
        }
        String key = rawKey.toLowerCase(Locale.ROOT);
        int colon = key.indexOf(':');
        if (colon >= 0) {
            key = key.substring(colon + 1);
        }
        if (key.startsWith("village_")) {
            return "village";
        }
        if (key.startsWith("ruined_portal")) {
            return "ruined_portal";
        }
        if (key.startsWith("shipwreck")) {
            return "shipwreck";
        }
        for (StructurePoi poi : CATALOG) {
            if (poi.id().equals(key)) {
                return poi.id();
            }
        }
        return null;
    }

    static String cacheKey(String worldName, int blockX, int blockZ, String poiId) {
        return worldName + ":" + Math.floorDiv(blockX, LOCATE_BUCKET) + ":" + Math.floorDiv(blockZ, LOCATE_BUCKET)
                + ":" + poiId;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastChunk.remove(event.getPlayer().getUniqueId());
    }

    /** Zero-lag check invoked on block move; inspects chunk structures only when entering a new chunk. */
    public boolean checkStructures(Player player, Location location, PlayerProfile profile) {
        if (player == null || location == null || location.getWorld() == null || profile == null) {
            return false;
        }
        int cx = location.getBlockX() >> 4;
        int cz = location.getBlockZ() >> 4;
        String chunkToken = location.getWorld().getName() + ":" + cx + ":" + cz;
        if (chunkToken.equals(lastChunk.put(player.getUniqueId(), chunkToken))) {
            return false;
        }
        boolean changed = false;
        for (GeneratedStructure gen : location.getChunk().getStructures()) {
            BoundingBox box = gen.getBoundingBox().clone().expand(BBOX_MARGIN, 2.0, BBOX_MARGIN);
            if (!box.contains(location.getX(), location.getY(), location.getZ())) {
                continue;
            }
            String poiId = mapStructureKey(gen.getStructure().key().value());
            StructurePoi poi = byId(poiId);
            if (poi == null) {
                continue;
            }
            int centerX = (int) Math.floor(gen.getBoundingBox().getCenterX());
            int centerZ = (int) Math.floor(gen.getBoundingBox().getCenterZ());
            String instanceId = poi.typeId() + ":" + (centerX >> 4) + ":" + (centerZ >> 4);
            if (profile.hasDiscoveredPoi(instanceId)) {
                continue;
            }
            boolean firstOfType = !profile.hasDiscoveredPoi(poi.typeId());
            profile.discoverPoi(instanceId);
            if (firstOfType) {
                profile.discoverPoi(poi.typeId());
            }
            plugin.getQuestManager().handleDiscoverPoi(player, poi.typeId());
            double reward = firstOfType ? poi.firstReward() : poi.repeatReward();
            String rewardText = "";
            if (reward > 0 && plugin.getVaultHook() != null && plugin.getVaultHook().isEnabled()
                    && plugin.getVaultHook().deposit(player, reward)) {
                rewardText = " <green>(+" + (long) Math.round(reward) + " moedas)</green>";
            }
            plugin.getMessageUtil().send(player,
                    "<aqua>★</aqua> <white>" + (firstOfType ? "Novo Ponto de Interesse:" : "Local descoberto:")
                            + "</white> <yellow>" + poi.name() + "</yellow>" + rewardText);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, firstOfType ? 1.3f : 1.6f);
            changed = true;
        }
        return changed;
    }

    /** Locates the nearest structure of the given POI in the player's world, cached in 512-block buckets. */
    public Location locateNearest(Player player, StructurePoi poi) {
        if (player == null || poi == null || player.getWorld() == null) {
            return null;
        }
        World world = player.getWorld();
        Location origin = player.getLocation();
        String key = cacheKey(world.getName(), origin.getBlockX(), origin.getBlockZ(), poi.id());
        long now = System.currentTimeMillis();
        CachedLocate cached = locateCache.get(key);
        if (cached != null && cached.expiresAt() > now) {
            return cached.location() == null ? null : cached.location().clone();
        }
        Location best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (String structureKey : poi.structureKeys()) {
            Structure structure = Registry.STRUCTURE.get(NamespacedKey.minecraft(structureKey));
            if (structure == null) {
                continue;
            }
            StructureSearchResult result = world.locateNearestStructure(origin, structure,
                    poi.searchRadiusChunks(), false);
            if (result == null || result.getLocation() == null) {
                continue;
            }
            Location hit = result.getLocation();
            double dx = hit.getX() - origin.getX();
            double dz = hit.getZ() - origin.getZ();
            double distSq = dx * dx + dz * dz;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = new Location(world, hit.getBlockX() + 0.5, Double.NaN, hit.getBlockZ() + 0.5);
            }
        }
        locateCache.put(key, new CachedLocate(best, now + (best == null ? MISS_TTL_MS : HIT_TTL_MS)));
        return best == null ? null : best.clone();
    }
}
