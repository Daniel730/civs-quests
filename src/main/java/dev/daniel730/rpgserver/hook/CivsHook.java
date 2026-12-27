package dev.daniel730.rpgserver.hook;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.perk.TerritorialPerk;
import dev.daniel730.rpgserver.storage.WorkRecipe;
import dev.daniel730.rpgserver.village.StopReason;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.redcastlemedia.multitallented.civs.mobs.CustomMobManager;
import org.redcastlemedia.multitallented.civs.npc.GuideNpcDefinition;
import org.redcastlemedia.multitallented.civs.npc.GuideNpcManager;
import org.bukkit.inventory.Inventory;
import org.redcastlemedia.multitallented.civs.BlockLogger;
import org.redcastlemedia.multitallented.civs.Civs;
import org.redcastlemedia.multitallented.civs.civilians.Civilian;
import org.redcastlemedia.multitallented.civs.civilians.CivilianManager;
import org.redcastlemedia.multitallented.civs.ConfigManager;
import org.redcastlemedia.multitallented.civs.items.CVInventory;
import org.redcastlemedia.multitallented.civs.items.CVItem;
import org.redcastlemedia.multitallented.civs.items.CivItem;
import org.redcastlemedia.multitallented.civs.items.ItemManager;
import org.redcastlemedia.multitallented.civs.localization.LocaleConstants;
import org.redcastlemedia.multitallented.civs.localization.LocaleManager;
import org.redcastlemedia.multitallented.civs.menus.MenuManager;
import org.redcastlemedia.multitallented.civs.util.Constants;
import org.redcastlemedia.multitallented.civs.util.Util;
import org.redcastlemedia.multitallented.civs.regions.Region;
import org.redcastlemedia.multitallented.civs.regions.RegionChestUtil;
import org.redcastlemedia.multitallented.civs.regions.RegionEffectConstants;
import org.redcastlemedia.multitallented.civs.regions.RegionManager;
import org.redcastlemedia.multitallented.civs.regions.RegionType;
import org.redcastlemedia.multitallented.civs.regions.RegionUpkeep;
import org.redcastlemedia.multitallented.civs.regions.effects.ConveyorEffect;
import org.redcastlemedia.multitallented.civs.regions.effects.HousingEffect;
import org.redcastlemedia.multitallented.civs.regions.effects.WarehouseEffect;
import org.redcastlemedia.multitallented.civs.skills.Skill;
import org.redcastlemedia.multitallented.civs.stats.StatManager;
import org.redcastlemedia.multitallented.civs.stats.StatModifier;
import org.redcastlemedia.multitallented.civs.stats.StatOperation;
import org.redcastlemedia.multitallented.civs.stats.TerritorialStat;
import org.redcastlemedia.multitallented.civs.towns.Government;
import org.redcastlemedia.multitallented.civs.towns.GovernmentManager;
import org.redcastlemedia.multitallented.civs.towns.GovernmentType;
import org.redcastlemedia.multitallented.civs.towns.Town;
import org.redcastlemedia.multitallented.civs.towns.TownManager;
import org.redcastlemedia.multitallented.civs.towns.TownType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

public final class CivsHook {

    private static final String TERRITORIAL_MODIFIER_PREFIX = "rpg_";

    private final RpgServerPlugin plugin;
    private boolean enabled;

    public CivsHook(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    public void enable() {
        if (!plugin.getPluginConfig().isCivsEnabled()) {
            enabled = false;
            return;
        }
        Plugin civs = Bukkit.getPluginManager().getPlugin("Civs");
        if (civs == null) {
            enabled = false;
            plugin.getLogger().warning("Civs não encontrado — objetivos Civs e perks territoriais ficarão inativos.");
            return;
        }
        if (!civs.isEnabled()) {
            enabled = false;
            plugin.getLogger().warning(
                    "Civs presente mas falhou ao iniciar — objetivos Civs e perks territoriais ficarão inativos.");
            return;
        }
        enabled = probeCivsRuntime();
        if (enabled) {
            plugin.getLogger().info("Civs detectado — região, skills internas, leilão e StatManager habilitados.");
        } else {
            plugin.getLogger().warning("Civs presente mas API indisponível — integração pausada até o plugin terminar de carregar.");
        }
    }

    public void refresh() {
        enable();
    }

    /** Called when Civs is disabled/reloaded; must not touch Civs classes. */
    public void onCivsDisabled() {
        if (enabled) {
            enabled = false;
            plugin.getLogger().info("Civs desabilitado — integração RPG pausada até novo carregamento.");
        }
    }

    public boolean isEnabled() {
        return enabled && isCivsPluginActive();
    }

    private boolean isCivsPluginActive() {
        Plugin civs = Bukkit.getPluginManager().getPlugin("Civs");
        return civs != null && civs.isEnabled();
    }

    private boolean probeCivsRuntime() {
        if (!isCivsPluginActive()) {
            return false;
        }
        try {
            CivilianManager.getInstance();
            return true;
        } catch (Throwable error) {
            markCivsUnavailable(error);
            return false;
        }
    }

    private boolean ensureCivsReady() {
        if (!enabled) {
            return false;
        }
        if (!isCivsPluginActive()) {
            enabled = false;
            return false;
        }
        return true;
    }

    private void markCivsUnavailable(Throwable error) {
        if (enabled) {
            enabled = false;
            plugin.getLogger().warning("Integração Civs pausada (Civs indisponível ou recarregando): "
                    + error.getClass().getSimpleName() + " — " + error.getMessage());
        }
    }

    private <T> T withCivs(CivsSupplier<T> action, T fallback) {
        if (!ensureCivsReady()) {
            return fallback;
        }
        try {
            return action.get();
        } catch (Throwable error) {
            markCivsUnavailable(error);
            return fallback;
        }
    }

    public boolean isCivsMenuOpen(UUID uuid) {
        return withCivs(() -> MenuManager.getInstance().hasMenuOpen(uuid), false);
    }

    public int getCivsMenuHistorySize(UUID uuid) {
        return withCivs(() -> MenuManager.getHistorySize(uuid), Integer.MAX_VALUE);
    }

    public boolean isCivsBackButtonClick(Player player, ItemStack item) {
        if (player == null || item == null) {
            return false;
        }
        return withCivs(() -> {
            Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
            if (civilian == null) {
                return false;
            }
            return MenuManager.getInstance().getBackButton()
                    .createCVItem(civilian.getLocale(), 0)
                    .equivalentItem(item, true, true);
        }, false);
    }

    @FunctionalInterface
    private interface CivsSupplier<T> {
        T get() throws Exception;
    }

    /**
     * Opens a Civs {@link MenuManager} screen (same as {@code /cv menu <name>}).
     * Closes any RPG inventory the player has open first.
     */
    public boolean openMenu(Player player, String menuName) {
        return openMenu(player, menuName, Map.of());
    }

    public boolean openMenu(Player player, String menuName, Map<String, String> params) {
        if (!ensureCivsReady() || player == null || menuName == null || menuName.isBlank()) {
            return false;
        }
        if (!hasMenuPermission(player)) {
            return false;
        }
        return withCivs(() -> {
            player.closeInventory();
            MenuManager.clearHistory(player.getUniqueId());
            Inventory inventory = MenuManager.getInstance().openMenu(player, menuName, new HashMap<>(params));
            return inventory != null;
        }, false);
    }

    /** Opens the Civs port / locations list ({@code menu:port} from the starter book). */
    public boolean openLocationsMenu(Player player) {
        return openMenu(player, "port");
    }

    /** Opens the Civs main menu ({@code /cv menu}). */
    public boolean openMainMenu(Player player) {
        return openMenu(player, "main");
    }

    /**
     * Re-shows the Civs mana HUD (BossBar or ActionBar per Civs mana-hud config)
     * after a temporary quest ActionBar pulse.
     */
    public void refreshManaBar(Player player) {
        if (!ensureCivsReady() || player == null || !player.isOnline()) {
            return;
        }
        withCivs(() -> {
            Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
            if (civilian != null) {
                civilian.setMana(civilian.getMana(), true);
            }
            return null;
        }, null);
    }

    /**
     * Opens a Civs menu from a menu string (e.g. {@code select-town?prevMenu=town&uuid=...}).
     */
    public boolean openMenuFromString(Player player, String menuString) {
        if (!ensureCivsReady() || player == null || menuString == null || menuString.isBlank()) {
            return false;
        }
        if (!hasMenuPermission(player)) {
            return false;
        }
        return withCivs(() -> {
            Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
            if (civilian == null) {
                return false;
            }
            player.closeInventory();
            MenuManager.clearHistory(player.getUniqueId());
            Inventory inventory = MenuManager.openMenuFromString(civilian, menuString);
            return inventory != null;
        }, false);
    }

    private boolean hasMenuPermission(Player player) {
        return withCivs(() -> {
            if (Civs.perm != null && !Civs.perm.has(player, Constants.MENU_PERMISSION)) {
                player.sendMessage(Civs.getPrefix() + LocaleManager.getInstance().getTranslation(player,
                        LocaleConstants.PERMISSION_DENIED));
                return false;
            }
            return true;
        }, false);
    }

    public boolean hasBuiltRegion(Player player, String regionKey) {
        if (!ensureCivsReady() || player == null || regionKey == null || regionKey.isBlank()) {
            return false;
        }
        return withCivs(() -> hasBuiltRegionUnsafe(player, regionKey), false);
    }

    private boolean hasBuiltRegionUnsafe(Player player, String regionKey) {
        String normalized = regionKey.toLowerCase(Locale.ROOT);
        Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
        if (civilian == null) {
            return false;
        }
        Skill building = civilian.getSkills().get("building");
        if (building != null && building.getAccomplishments().getOrDefault(normalized, 0) > 0) {
            return true;
        }
        Map<String, Integer> stash = civilian.getStashItems();
        if (stash != null && stash.getOrDefault(normalized, 0) > 0) {
            return true;
        }
        for (Region region : RegionManager.getInstance().getAllRegions()) {
            if (region.getType().equalsIgnoreCase(normalized)
                    && region.getOwners().contains(player.getUniqueId())) {
                return true;
            }
        }
        return false;
    }

    public int getMobKillCount(Player player, String mobKey) {
        if (!ensureCivsReady() || player == null || mobKey == null || mobKey.isBlank()) {
            return 0;
        }
        return withCivs(() -> getMobKillCountUnsafe(player, mobKey), 0);
    }

    private int getMobKillCountUnsafe(Player player, String mobKey) {
        Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
        if (civilian == null) {
            return 0;
        }
        String normalizedMob = mobKey.toLowerCase(Locale.ROOT);
        int total = 0;
        for (String combatSkill : List.of("sword", "axe")) {
            Skill skill = civilian.getSkills().get(combatSkill);
            if (skill == null) {
                continue;
            }
            for (Map.Entry<String, Integer> entry : skill.getAccomplishments().entrySet()) {
                String key = entry.getKey().toLowerCase(Locale.ROOT);
                if (key.equals(normalizedMob)) {
                    total += entry.getValue();
                }
            }
        }
        return total;
    }

    /** Snapshot of a Civs town for world-life features (center, radius, members). */
    public record TownSnapshot(String name, org.bukkit.Location center, int radius, Set<UUID> members) { }

    public List<TownSnapshot> listTowns() {
        if (!ensureCivsReady()) {
            return List.of();
        }
        return withCivs(() -> {
            java.util.ArrayList<TownSnapshot> out = new java.util.ArrayList<>();
            for (Town town : TownManager.getInstance().getTowns()) {
                if (town == null || town.getLocation() == null || town.getLocation().getWorld() == null) {
                    continue;
                }
                int radius = 25;
                Object type = org.redcastlemedia.multitallented.civs.items.ItemManager.getInstance()
                        .getItemType(town.getType());
                if (type instanceof org.redcastlemedia.multitallented.civs.towns.TownType townType) {
                    radius = townType.getBuildRadius();
                }
                out.add(new TownSnapshot(town.getName(), town.getLocation().clone(), radius,
                        town.getRawPeople().entrySet().stream().filter(e -> e.getValue() == null || !e.getValue().contains("ally")).map(java.util.Map.Entry::getKey).collect(java.util.stream.Collectors.toSet())));
            }
            return (List<TownSnapshot>) out;
        }, List.of());
    }

    private static final List<String> TOWN_RANKS = List.of("hamlet", "village", "town", "city", "metropolis");

    /** 0 for a hamlet up to 4 for a metropolis, -1 for anything smaller or unknown. */
    public static int townRank(String townType) {
        return townType == null ? -1 : TOWN_RANKS.indexOf(townType.toLowerCase(Locale.ROOT));
    }

    /** What a town of this type grows into, or null when it is the last one or too small to be on the list. */
    public static String nextTownRank(String townType) {
        int rank = townRank(townType);
        return rank < 0 || rank + 1 >= TOWN_RANKS.size() ? null : TOWN_RANKS.get(rank + 1);
    }

    /** Rank of the biggest town the player belongs to, or -1. */
    public int highestTownRank(Player player) {
        return listTowns().stream().filter(t -> t.members().contains(player.getUniqueId()))
                .mapToInt(t -> townRank(townType(t.name()))).max().orElse(-1);
    }

    /** Spawns a Civs YAML mob (bypasses town deny_mob_spawn). Returns null when unavailable. */
    public org.bukkit.entity.LivingEntity spawnCivsMob(String mobId, org.bukkit.Location location) {
        if (!ensureCivsReady() || mobId == null || location == null) {
            return null;
        }
        return withCivs(() -> CustomMobManager.getInstance().spawn(mobId, location), null);
    }

    /** Name of the town at the location, or null. */
    public String townNameAt(org.bukkit.Location location) {
        if (!ensureCivsReady() || location == null) {
            return null;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTownAt(location);
            return town == null ? null : town.getName();
        }, null);
    }

    /** True inside a Civs Inn, evolved ones included. */
    public boolean isInsideInn(org.bukkit.Location location) {
        if (!ensureCivsReady() || location == null) {
            return false;
        }
        return withCivs(() -> {
            Region region = RegionManager.getInstance().getRegionAt(location);
            return region != null && region.getType().toLowerCase(Locale.ROOT).matches("inn\\d*");
        }, false);
    }

    /** Adds money to a town's bank (Civs). */
    public boolean depositTownBank(String townName, double amount) {
        if (!ensureCivsReady() || townName == null || amount <= 0) {
            return false;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTown(townName);
            if (town == null) {
                return false;
            }
            town.setBankAccount(town.getBankAccount() + amount);
            TownManager.getInstance().saveTown(town);
            return true;
        }, false);
    }

    /** True when the location belongs to a Civs region (a building with its own block requirements). */
    public boolean isInRegion(org.bukkit.Location location) {
        if (!ensureCivsReady() || location == null) {
            return false;
        }
        return withCivs(() -> RegionManager.getInstance().getRegionAt(location) != null, false);
    }

    /**
     * True when the location belongs to a region other than the one marked by the block at {@code mark}. Civs counts
     * one block more to the east and south than the radius, so a building's own walls may be in its region there.
     */
    public boolean isInOtherRegion(org.bukkit.Location location, org.bukkit.Location mark) {
        if (!ensureCivsReady() || location == null) {
            return false;
        }
        return withCivs(() -> {
            Region region = RegionManager.getInstance().getRegionAt(location);
            return region != null && !region.getLocation().toBlockLocation().equals(mark.toBlockLocation());
        }, false);
    }

    /** Block of the rings that Civs hangs in the sky over the border of each town. */
    public Material townRing() {
        return isEnabled() ? withCivs(() -> ConfigManager.getInstance().getTownRingMat(), null) : null;
    }

    /** Ground covered by every Civs region of the world, as {minX, minZ, maxX, maxZ, maxY, middleY}. */
    public List<int[]> regionRects(org.bukkit.World world) {
        return regionRects(world, null);
    }

    /** Same, leaving out the region marked by the block at {@code except}. */
    public List<int[]> regionRects(org.bukkit.World world, org.bukkit.Location except) {
        return regionRectsExcept(world, except == null ? Set.of() : Set.of(except.toBlockLocation()));
    }

    /** Same, leaving out every region marked by one of the blocks. */
    public List<int[]> regionRectsExcept(org.bukkit.World world, Set<org.bukkit.Location> except) {
        if (!ensureCivsReady() || world == null) {
            return List.of();
        }
        return withCivs(() -> {
            List<int[]> out = new ArrayList<>();
            for (Region region : RegionManager.getInstance().getAllRegions()) {
                org.bukkit.Location at = region.getLocation();
                if (at != null && world.equals(at.getWorld())
                        && !except.contains(new org.bukkit.Location(world, at.getBlockX(), at.getBlockY(),
                                at.getBlockZ()))) {
                    out.add(new int[]{at.getBlockX() - region.getRadiusXN(), at.getBlockZ() - region.getRadiusZN(),
                        at.getBlockX() + region.getRadiusXP(), at.getBlockZ() + region.getRadiusZP(),
                        at.getBlockY() + region.getRadiusYP(), at.getBlockY()});
                }
            }
            return out;
        }, List.of());
    }

    /** Regions of buildings that somebody took down: nothing but natural blocks is left, not even their mark. */
    public Set<org.bukkit.Location> emptyRegions(org.bukkit.World world, Predicate<Material> natural) {
        if (!ensureCivsReady() || world == null) {
            return Set.of();
        }
        return withCivs(() -> {
            Set<org.bukkit.Location> out = new HashSet<>();
            for (Region region : RegionManager.getInstance().getAllRegions()) {
                org.bukkit.Location at = region.getLocation();
                if (at != null && world.equals(at.getWorld()) && world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)
                        && at.getBlock().getType().isAir() && empty(region, world, at, natural)) {
                    out.add(new org.bukkit.Location(world, at.getBlockX(), at.getBlockY(), at.getBlockZ()));
                }
            }
            return out;
        }, Set.of());
    }

    private static boolean empty(Region region, org.bukkit.World world, org.bukkit.Location at,
                                 Predicate<Material> natural) {
        for (int x = at.getBlockX() - region.getRadiusXN(); x <= at.getBlockX() + region.getRadiusXP(); x++) {
            for (int z = at.getBlockZ() - region.getRadiusZN(); z <= at.getBlockZ() + region.getRadiusZP(); z++) {
                for (int y = at.getBlockY() - region.getRadiusYN(); y <= at.getBlockY() + region.getRadiusYP(); y++) {
                    if (!natural.test(world.getType(x, y, z))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * What a Civs building asks for. {@code needs}: any of the materials, and how many. {@code replaces}: types it
     * may take the place of, {@code onlyReplaces} when it cannot be built on free ground.
     */
    public record Blueprint(String key, String name, Material icon, int radius, int radiusY,
                            List<Map.Entry<Set<Material>, Integer>> needs, Set<String> effects,
                            List<String> replaces, boolean onlyReplaces) { }

    /** Blueprint held in the item, or null when it is not a Civs building. */
    public Blueprint blueprint(ItemStack item, Player player) {
        if (!ensureCivsReady() || item == null || item.isEmpty()) {
            return null;
        }
        return withCivs(() -> CVItem.isCivsItem(item) && CivItem.getFromItemStack(item) instanceof RegionType type
                ? blueprint(type, player) : null, null);
    }

    public Blueprint blueprint(String key, Player player) {
        if (!ensureCivsReady() || key == null) {
            return null;
        }
        return withCivs(() -> ItemManager.getInstance().getItemType(key) instanceof RegionType type
                ? blueprint(type, player) : null, null);
    }

    private static Blueprint blueprint(RegionType type, Player player) {
        List<Map.Entry<Set<Material>, Integer>> needs = new ArrayList<>();
        for (List<CVItem> any : type.getReqs()) {
            Set<Material> materials = new LinkedHashSet<>();
            any.forEach(i -> materials.add(i.getMat()));
            if (!any.isEmpty()) {
                // each material may have its own amount, and Civs goes by the first block it finds
                needs.add(Map.entry(materials, any.stream().mapToInt(CVItem::getQty).max().orElse(1)));
            }
        }
        return new Blueprint(type.getProcessedName(), type.getDisplayName(player), type.getMat(),
                Math.min(type.getBuildRadiusX(), type.getBuildRadiusZ()), type.getBuildRadiusY(), needs,
                Set.copyOf(type.getEffects().keySet()), List.copyOf(type.getRebuild()), type.isRebuildRequired());
    }

    /**
     * Why Civs would not accept this building at the location, or null when it would. {@code replacing}: it takes
     * the place of one that already counts for the town's limits.
     */
    public String buildingRefusal(Player player, String key, org.bukkit.Location at, boolean replacing) {
        if (!ensureCivsReady()) {
            return "o Civs não está ligado";
        }
        return withCivs(() -> buildingRefusalUnsafe(player, (RegionType) ItemManager.getInstance().getItemType(key),
                at, replacing), "o Civs não respondeu");
    }

    private static String buildingRefusalUnsafe(Player player, RegionType type, org.bukkit.Location at,
                                                boolean replacing) {
        if (Util.isDisallowedByWorld(at.getWorld().getName())
                || !type.getWorlds().isEmpty() && !type.getWorlds().contains(at.getWorld().getName())) {
            return "não é permitida neste mundo";
        }
        if (!type.getBiomes().isEmpty() && !type.getBiomes().contains(at.getBlock().getBiome())) {
            return "não é permitida neste bioma";
        }
        if (type.getEffects().containsKey(Constants.WONDER) && RegionManager.getInstance().getAllRegions().stream()
                .anyMatch(r -> r.getType().equals(type.getProcessedName()))) {
            return "esta maravilha já foi construída por alguém";
        }
        if (!replacing && !type.getRebuild().isEmpty() && CivilianManager.getInstance().getCivilian(
                player.getUniqueId()).isAtMax(type) != null) {
            return "você já tem o máximo deste tipo, esta só pode evoluir uma que já existe";
        }
        Town town = TownManager.getInstance().getTownAt(at);
        if (town == null) {
            return type.getTowns().isEmpty() && !type.getEffects().containsKey("villager") ? null
                    : "precisa ficar dentro de uma vila";
        }
        String role = town.getRawPeople().get(player.getUniqueId());
        boolean admin = player.hasPermission("rpg.admin");
        if (!admin && (role == null || role.contains("ally"))) {
            return "só moradores constroem em " + town.getName();
        }
        if (!type.getTowns().isEmpty() && !type.getTowns().contains(town.getType())) {
            return town.getName() + " não é do tamanho que ela pede";
        }
        Government government = GovernmentManager.getInstance().getGovernment(town.getGovernmentType());
        if (government.getGovernmentType() == GovernmentType.FEUDALISM
                && (role == null || !role.contains(Constants.OWNER))) {
            return "no feudalismo só o dono da vila constrói";
        }
        if (!type.getGovTypes().isEmpty() && !type.getGovTypes().contains(government.getGovernmentType().name())) {
            return "o governo de " + town.getName() + " não permite";
        }
        if (type.isWarEnabled() && !town.isHasWarBuildings() && !town.getOwners().contains(player.getUniqueId())
                && !Set.of(GovernmentType.LIBERTARIAN, GovernmentType.LIBERTARIAN_SOCIALISM,
                GovernmentType.DISESTABLISHMENT).contains(government.getGovernmentType())) {
            return town.getName() + " é pacífica, só o dono pode começar com construções de guerra";
        }
        return limitReached(type, town, replacing ? at : null);
    }

    /** {@code leaving}: marking block of the building that gives its place, so it does not count. */
    private static String limitReached(RegionType type, Town town, org.bukkit.Location leaving) {
        TownType townType = (TownType) ItemManager.getInstance().getItemType(town.getType());
        Map<String, Integer> count = new HashMap<>();
        Set<String> exclusive = type.getEffects().containsKey(Constants.EXCLUSIVE)
                ? Set.of(type.getEffects().get(Constants.EXCLUSIVE).split("\\.")) : Set.of();
        for (Region region : TownManager.getInstance().getContainingRegions(town.getName())) {
            if (exclusive.contains(region.getType().toLowerCase(Locale.ROOT))) { // Civs counts the leaving one too
                return "não pode existir na mesma vila que " + ItemManager.getInstance().getItemType(region.getType())
                        .getDisplayName(null);
            }
            if (leaving != null && region.getLocation().toBlockLocation().equals(leaving.toBlockLocation())) {
                continue;
            }
            count.merge(region.getType(), 1, Integer::sum);
            if (ItemManager.getInstance().getItemType(region.getType()) instanceof RegionType other) {
                new HashSet<>(other.getGroups()).forEach(g -> count.merge(g, 1, Integer::sum));
            }
        }
        List<String> names = new ArrayList<>(type.getGroups());
        names.add(type.getProcessedName());
        for (String name : names) {
            int limit = townType.getRegionLimit(name);
            if (limit > -1 && count.getOrDefault(name, 0) >= limit) {
                return town.getName() + " já tem o máximo deste tipo (" + limit + ")";
            }
        }
        return null;
    }

    /** Registers the finished building in Civs, as if its block had just been placed by the player. */
    public boolean createRegion(Player player, String key, org.bukkit.Location at) {
        if (!ensureCivsReady()) {
            return false;
        }
        return withCivs(() -> RegionManager.getInstance().adminCreateRegion(player, at,
                (RegionType) ItemManager.getInstance().getItemType(key)), false);
    }

    /** Blocks that Civs still misses to accept the building there, for the log. */
    public String missingBlocks(String key, org.bukkit.Location at) {
        if (!ensureCivsReady()) {
            return "Civs desligado";
        }
        return withCivs(() -> {
            List<HashMap<Material, Integer>> missing = Region.hasRequiredBlocksOnCenter(
                    (RegionType) ItemManager.getInstance().getItemType(key), at).getMissingItems();
            return missing == null ? "nada" : missing.stream().map(m -> m.values().stream().findFirst().orElse(0)
                    + " " + m.keySet().stream().findFirst().orElse(null)).toList().toString();
        }, "?");
    }

    /** Blueprints of the type in the player's inventory. */
    public int countBlueprints(Player player, String key) {
        int n = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            Blueprint b = blueprint(item, player);
            n += b != null && b.key().equals(key) ? item.getAmount() : 0;
        }
        return n;
    }

    /** Buildings whose blueprints wait in the player's Civs store, which opens anywhere, and how many of each. */
    public Map<Blueprint, Integer> storedBlueprints(Player player) {
        if (!ensureCivsReady()) {
            return Map.of();
        }
        return withCivs(() -> {
            Map<Blueprint, Integer> out = new LinkedHashMap<>();
            new TreeMap<>(CivilianManager.getInstance().getCivilian(player.getUniqueId()).getStashItems())
                    .forEach((key, amount) -> {
                        if (amount > 0 && ItemManager.getInstance().getItemType(key) instanceof RegionType type) {
                            out.put(blueprint(type, player), amount);
                        }
                    });
            return out;
        }, Map.of());
    }

    /** Takes one blueprint of the type out of the player's Civs store, or gives null when there is none. */
    public ItemStack takeStoredBlueprint(Player player, String key) {
        if (!ensureCivsReady() || isCivsMenuOpen(player.getUniqueId())) {
            return null; // the open store counts what it shows, so nothing may leave it meanwhile
        }
        return withCivs(() -> {
            Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
            if (civilian.getStashItems().getOrDefault(key, 0) < 1
                    || !(ItemManager.getInstance().getItemType(key) instanceof RegionType type)) {
                return null;
            }
            ItemStack one = type.createItemStack(player).asOne();
            civilian.getStashItems().computeIfPresent(key, (k, n) -> n > 1 ? n - 1 : null);
            CivilianManager.getInstance().saveCivilian(civilian);
            return one;
        }, null);
    }

    /** A Civs building that already stands. */
    public record Building(String key, org.bukkit.Location at, int radiusX, int radiusY, int radiusZ) { }

    /** Axis-aligned 3D bounds of a player-owned region or building. */
    public record RegionBounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }
    }

    /** Bounds of regions in {@code world} owned by {@code player} (or inside a town they own) within {@code maxDistance}. */
    public List<RegionBounds> ownedRegionBounds(Player player, org.bukkit.World world, int maxDistance) {
        if (!ensureCivsReady() || player == null || world == null) {
            return List.of();
        }
        return withCivs(() -> {
            List<RegionBounds> out = new ArrayList<>();
            org.bukkit.Location origin = player.getLocation();
            double maxSq = (double) maxDistance * maxDistance;
            for (Region r : RegionManager.getInstance().getAllRegions()) {
                org.bukkit.Location at = r.getLocation();
                if (at == null || !world.equals(at.getWorld()) || !mayChange(player, r)) {
                    continue;
                }
                Town town = TownManager.getInstance().getTownAt(at);
                boolean ownsTown = town != null && town.getRawPeople().get(player.getUniqueId()) != null
                        && town.getRawPeople().get(player.getUniqueId()).contains(Constants.OWNER);
                if (!ownsTown && world.equals(origin.getWorld()) && at.distanceSquared(origin) > maxSq) {
                    continue;
                }
                out.add(boundsOf(r));
            }
            return out;
        }, List.of());
    }

    /** What the storage of a town needs to know about it. Guests from allied towns are not in {@code people}. */
    public record StorageTown(String name, org.bukkit.Location center, int radius, Set<UUID> people,
                              Set<UUID> owners, List<RegionBounds> warehouses) { }

    public enum ChestPlace {
        /** In the town, outside every building. */
        LOOSE,
        /** In the building the town grows around. */
        HALL,
        WAREHOUSE,
        /** The chest that marks the warehouse; Civs itself empties it into the others. */
        WAREHOUSE_DOOR,
        HOME,
        /** Shops, and buildings that use up or make items: what is in their chests is part of their work. */
        WORK
    }

    /** Where a chest is, who in the town may open it, and the building around it, or null. */
    public record ChestSpot(ChestPlace place, Set<UUID> access, String building, Set<UUID> buildingOwners) { }

    public StorageTown storageTown(String townName) {
        if (!ensureCivsReady() || townName == null) {
            return null;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTown(townName);
            if (town == null || town.getLocation().getWorld() == null
                    || !(ItemManager.getInstance().getItemType(town.getType()) instanceof TownType type)) {
                return null;
            }
            List<RegionBounds> warehouses = new ArrayList<>();
            for (Region region : TownManager.getInstance().getContainingRegions(town.getName())) {
                if (region.getEffects().containsKey(WarehouseEffect.KEY)) {
                    warehouses.add(boundsOf(region));
                }
            }
            return new StorageTown(town.getName(), town.getLocation().clone(), type.getBuildRadius(),
                    withRole(town.getRawPeople(), Constants.OWNER, Constants.MEMBER),
                    withRole(town.getRawPeople(), Constants.OWNER), warehouses);
        }, null);
    }

    /** Null when the chest is not in this town. */
    public ChestSpot chestSpot(org.bukkit.block.Block chest, StorageTown storage) {
        if (!ensureCivsReady()) {
            return null;
        }
        return withCivs(() -> {
            org.bukkit.Location at = Region.idToLocation(Region.blockLocationToString(chest.getLocation()));
            Town town = TownManager.getInstance().getTownAt(at);
            if (town == null || !town.getName().equals(storage.name())) {
                return null;
            }
            Region region = RegionManager.getInstance().getRegionAt(at);
            if (region == null) {
                return new ChestSpot(ChestPlace.LOOSE, storage.people(), null, Set.of());
            }
            Set<UUID> owners = withRole(region.getRawPeople(), Constants.OWNER);
            Set<UUID> access = storage.people();
            if (region.getEffects().containsKey(RegionEffectConstants.CHEST_USE)) {
                access = withRole(region.getRawPeople(), Constants.OWNER, Constants.MEMBER);
                access.retainAll(storage.people());
                access.addAll(storage.owners());
            }
            return new ChestSpot(placeOf(region, at), access, Region.locationToString(region.getLocation()), owners);
        }, null);
    }

    private static ChestPlace placeOf(Region region, org.bukkit.Location at) {
        if (region.getEffects().containsKey(WarehouseEffect.KEY)) {
            return at.toBlockLocation().equals(region.getLocation().toBlockLocation())
                    ? ChestPlace.WAREHOUSE_DOOR : ChestPlace.WAREHOUSE;
        }
        if (!(ItemManager.getInstance().getItemType(region.getType()) instanceof RegionType type)
                || type.getGroups().contains("shop") || region.getEffects().containsKey(ConveyorEffect.KEY)
                || type.getUpkeeps().stream().anyMatch(u -> !u.getReagents().isEmpty() || !u.getTools().isEmpty()
                || !u.getInputs().isEmpty() || !u.getOutputs().isEmpty())) {
            return ChestPlace.WORK;
        }
        return type.getGroups().contains("town_center") ? ChestPlace.HALL : ChestPlace.HOME;
    }

    private static Set<UUID> withRole(Map<UUID, String> people, String... roles) {
        Set<UUID> out = new HashSet<>();
        people.forEach((id, role) -> {
            if (role != null && java.util.Arrays.stream(roles).anyMatch(role::contains)) {
                out.add(id);
            }
        });
        return out;
    }

    /**
     * A building of the town that uses up or makes items. {@code at}: the chest it works from. {@code supplied}:
     * whether it works and its owner lets the warehouse bring things to it.
     */
    public record Workplace(String type, org.bukkit.Location at, Set<UUID> owners, RegionBounds bounds, boolean farm,
                            boolean supplied, List<WorkRecipe> recipes) { }

    /** Loads no chunks. */
    public List<Workplace> workplaces(String townName) {
        if (!ensureCivsReady() || townName == null || TownManager.getInstance().getTown(townName) == null) {
            return List.of();
        }
        return withCivs(() -> {
            List<Workplace> out = new ArrayList<>();
            for (Region region : TownManager.getInstance().getContainingRegions(townName)) {
                if (!(ItemManager.getInstance().getItemType(region.getType()) instanceof RegionType type)
                        || region.getEffects().containsKey(WarehouseEffect.KEY)) {
                    continue;
                }
                List<WorkRecipe> recipes = type.getUpkeeps().stream().map(CivsHook::recipe)
                        .filter(r -> r != null && !(r.uses().isEmpty() && r.tools().isEmpty() && r.makes().isEmpty()))
                        .toList();
                if (!recipes.isEmpty()) {
                    out.add(new Workplace(region.getType(), region.getLocation().toBlockLocation(),
                            withRole(region.getRawPeople(), Constants.OWNER), boundsOf(region),
                            RegionChestUtil.isFarmRegion(region),
                            region.isWarehouseEnabled() && region.getMissingBlocks().isEmpty(), recipes));
                }
            }
            return out;
        }, List.of());
    }

    /** Null when it asks for something that is not a plain item, which nobody else can get for it. */
    private static WorkRecipe recipe(RegionUpkeep upkeep) {
        List<WorkRecipe.Need> uses = new ArrayList<>();
        List<WorkRecipe.Need> tools = new ArrayList<>();
        Util.consumableReagents(upkeep.getReagents()).forEach(g -> uses.add(need(g, false)));
        upkeep.getInputs().forEach(g -> uses.add(need(g, true)));
        Util.mergeToolRequirements(upkeep.getReagents(), upkeep.getTools()).forEach(g -> tools.add(need(g, false)));
        if (uses.stream().anyMatch(n -> n.any().isEmpty()) || tools.stream().anyMatch(n -> n.any().isEmpty())) {
            return null;
        }
        Set<Material> makes = new LinkedHashSet<>();
        upkeep.getOutputs().forEach(g -> g.stream().filter(CivsHook::isPlain).forEach(i -> makes.add(i.getMat())));
        return new WorkRecipe(uses, tools.stream().distinct().toList(), makes,
                Math.max(0, upkeep.getPayout() + upkeep.getBankPayout()));
    }

    private static WorkRecipe.Need need(List<CVItem> group, boolean delivered) {
        Map<Material, Integer> any = new LinkedHashMap<>();
        group.stream().filter(CivsHook::isPlain).forEach(i -> any.putIfAbsent(i.getMat(), Math.max(1, i.getQty())));
        return new WorkRecipe.Need(any, delivered);
    }

    private static boolean isPlain(CVItem item) {
        return item.getMat() != null && item.getMat().isItem() && item.getDisplayName() == null
                && item.getLore().isEmpty() && !item.createItemStack().hasItemMeta();
    }

    /** People who live in the town, in houses of Civs or of the master builder. */
    public int residents(String townName) {
        if (!ensureCivsReady() || townName == null) {
            return 0;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTown(townName);
            return town == null ? 0 : growthPopulation(town);
        }, 0);
    }

    /** Name of a kind of building in the player's language. */
    public String buildingName(Player player, String type) {
        return withCivs(() -> {
            CivItem item = ItemManager.getInstance().getItemType(type);
            return item == null ? type : item.getDisplayName(player);
        }, type);
    }

    /** Blueprints and other items of Civs, which it does not let anyone pass on through a chest. */
    public boolean isCivsItem(ItemStack item) {
        return withCivs(() -> CVItem.isCivsItem(item), true);
    }

    /** Tells Civs that a chest changed; its warehouses remember which of their chests have something. */
    public void chestChanged(org.bukkit.block.Block chest) {
        if (ensureCivsReady()) {
            withCivs(() -> {
                RegionManager.getInstance().removeCheckedRegion(
                        Region.idToLocation(Region.blockLocationToString(chest.getLocation())));
                return null;
            }, null);
        }
    }

    private static RegionBounds boundsOf(Region r) {
        org.bukkit.Location at = r.getLocation();
        return new RegionBounds(at.getBlockX() - r.getRadiusXN(), at.getBlockY() - r.getRadiusYN(),
                at.getBlockZ() - r.getRadiusZN(), at.getBlockX() + r.getRadiusXP(),
                at.getBlockY() + r.getRadiusYP(), at.getBlockZ() + r.getRadiusZP());
    }

    /**
     * Buildings of the player, or of the town they own, closest first. {@code types}: only these Civs types or
     * groups, or null for any.
     */
    public List<Building> buildingsOf(Player player, int within, Collection<String> types) {
        if (!ensureCivsReady()) {
            return List.of();
        }
        return withCivs(() -> {
            List<Building> out = new ArrayList<>();
            for (Region r : RegionManager.getInstance().getAllRegions()) {
                org.bukkit.Location at = r.getLocation();
                if (at == null || !player.getWorld().equals(at.getWorld())
                        || at.distance(player.getLocation()) > within || !mayChange(player, r)
                        || !(ItemManager.getInstance().getItemType(r.getType()) instanceof RegionType type)
                        || types != null && !types.contains(r.getType())
                        && type.getGroups().stream().noneMatch(types::contains)) {
                    continue;
                }
                out.add(new Building(r.getType(), at.clone(), Math.max(r.getRadiusXN(), r.getRadiusXP()),
                        Math.max(r.getRadiusYN(), r.getRadiusYP()), Math.max(r.getRadiusZN(), r.getRadiusZP())));
            }
            out.sort(Comparator.comparingDouble(b -> b.at().distanceSquared(player.getLocation())));
            return out;
        }, List.of());
    }

    /** Whether the player owns the building marked by exactly this block. */
    public boolean ownsBuilding(UUID player, org.bukkit.Location at) {
        return ensureCivsReady() && withCivs(() -> {
            Region region = regionMarkedBy(at);
            return region != null && region.getOwners().contains(player);
        }, false);
    }

    /** Civs type of the building marked by exactly this block, or null. */
    public String buildingAt(org.bukkit.Location at) {
        if (!ensureCivsReady()) {
            return null;
        }
        return withCivs(() -> {
            Region region = regionMarkedBy(at);
            return region == null ? null : region.getType();
        }, null);
    }

    /** Takes the building off Civs' map; only the block that marks it goes away. */
    public void removeBuilding(org.bukkit.Location at) {
        if (ensureCivsReady()) {
            withCivs(() -> {
                Region region = regionMarkedBy(at);
                if (region != null) {
                    RegionManager.getInstance().removeRegion(region, false, true);
                }
                return null;
            }, null);
        }
    }

    /**
     * The building marked by {@code from} now stands where {@code map} says, turned clockwise. Same people, stock
     * order, experience and history; the town counts it once, as before. Its blocks have to be there already.
     */
    public boolean moveBuilding(org.bukkit.Location from, UnaryOperator<org.bukkit.Location> map, int turns) {
        if (!ensureCivsReady()) {
            return false;
        }
        return withCivs(() -> {
            Region old = regionMarkedBy(from);
            if (old == null) {
                return false;
            }
            org.bukkit.Location to = map.apply(from.toBlockLocation()).toBlockLocation().add(0.5, 0.5, 0.5);
            int[] side = {old.getRadiusZN(), old.getRadiusXP(), old.getRadiusZP(), old.getRadiusXN()}; // N E S W
            int t = Math.floorMod(turns, 4);
            int[] radii = {side[(5 - t) % 4], side[(6 - t) % 4], side[(7 - t) % 4], side[(4 - t) % 4],
                old.getRadiusYP(), old.getRadiusYN()};
            Region moved = new Region(old.getType(), new HashMap<>(old.getRawPeople()), to, radii,
                    new HashMap<>(old.getEffects()), old.getExp());
            moved.getUpkeepHistory().putAll(old.getUpkeepHistory());
            moved.setFailingUpkeeps(new HashSet<>(old.getFailingUpkeeps()));
            moved.setLastActive(old.getLastActive());
            moved.setForSale(old.getForSale());
            moved.setDisplayName(old.getDisplayName());
            moved.setWarehouseEnabled(old.isWarehouseEnabled());
            moved.setMissingBlocks(old.getMissingBlocks());
            moved.setIdle(old.isIdle());
            for (String chest : old.getChests()) {
                org.bukkit.Location at = Region.idToLocation(chest);
                if (at != null) {
                    moved.getChests().add(Region.locationToString(map.apply(at.toBlockLocation())));
                }
            }
            CVItem stored = BlockLogger.getInstance().getBlock(from);
            Town town = TownManager.getInstance().getTownAt(from);
            int[] counts = town == null ? null : new int[]{town.getHousing(), town.getVillagers(),
                town.getMaxPower()};
            RegionManager.getInstance().removeRegion(old, false, false);
            RegionManager.getInstance().addRegion(moved);
            if (stored != null) {
                BlockLogger.getInstance().putBlock(to, stored);
            }
            if (town != null && town.equals(TownManager.getInstance().getTownAt(to))) {
                town.setHousing(counts[0]);
                town.setVillagers(counts[1]);
                town.setMaxPower(counts[2]);
                TownManager.getInstance().saveTown(town);
            }
            return true;
        }, false);
    }

    /** What Civs remembers about a block that was placed from one of its items goes along with it. */
    public void moveLoggedBlock(org.bukkit.Location from, org.bukkit.Location to) {
        if (ensureCivsReady()) {
            withCivs(() -> {
                CVItem stored = BlockLogger.getInstance().getBlock(from);
                if (stored != null) {
                    BlockLogger.getInstance().removeBlock(from);
                    BlockLogger.getInstance().putBlock(to, stored);
                }
                return null;
            }, null);
        }
    }

    private static Region regionMarkedBy(org.bukkit.Location at) {
        Region region = RegionManager.getInstance().getRegionAt(at);
        return region != null && region.getLocation().toBlockLocation().equals(at.toBlockLocation()) ? region : null;
    }

    /** True when the town would fall without this building. */
    public boolean holdsTown(org.bukkit.Location at) {
        if (!ensureCivsReady()) {
            return true;
        }
        return withCivs(() -> {
            Region region = regionMarkedBy(at);
            Town town = region == null ? null : TownManager.getInstance().getTownAt(at);
            if (town == null) {
                return false;
            }
            RegionType type = (RegionType) ItemManager.getInstance().getItemType(region.getType());
            List<String> critical = ((TownType) ItemManager.getInstance().getItemType(town.getType())).getCriticalReqs();
            return critical.contains(region.getType().toLowerCase(Locale.ROOT))
                    || type.getGroups().stream().anyMatch(critical::contains);
        }, true);
    }

    /** The blueprint that comes back when the block marking a building is broken by hand, or null. */
    public ItemStack storedBlueprint(org.bukkit.Location at) {
        if (!ensureCivsReady()) {
            return null;
        }
        return withCivs(() -> {
            CVItem stored = BlockLogger.getInstance().getBlock(at);
            return stored == null ? null : stored.createItemStack();
        }, null);
    }

    public void storeBlueprint(org.bukkit.Location at, ItemStack blueprint) {
        if (ensureCivsReady()) {
            withCivs(() -> {
                BlockLogger.getInstance().putBlock(at, CVItem.createFromItemStack(blueprint));
                return null;
            }, null);
        }
    }

    /** Money in the bank of the town there; cooperative towns help to pay for some buildings. */
    public double townBank(org.bukkit.Location at) {
        if (!ensureCivsReady()) {
            return 0;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTownAt(at);
            return town == null ? 0 : town.getBankAccount();
        }, 0D);
    }

    public void payTownBank(org.bukkit.Location at, double amount) {
        if (ensureCivsReady()) {
            withCivs(() -> {
                Town town = TownManager.getInstance().getTownAt(at);
                if (town != null) {
                    town.setBankAccount(town.getBankAccount() + amount);
                    TownManager.getInstance().saveTown(town);
                }
                return null;
            }, null);
        }
    }

    /** An item a building asks for. {@code customName} is set when Civs requires a named custom item (e.g. Jade). */
    public record Wanted(Material item, int amount, String customName) {
        public Wanted(Material item, int amount) {
            this(item, amount, null);
        }
    }

    /**
     * A building that is not working. {@code missing} is what its simplest recipe still needs and {@code instead}
     * what would make another of its recipes run.
     */
    public record BuildingNeed(String id, String name, Material icon, org.bukkit.Location at, StopReason reason,
                               List<Wanted> missing, List<Wanted> instead) { }

    public enum TownNeedKind { POWER, HOUSING, VOTE }

    public record TownNeed(String town, TownNeedKind kind, int has, int of) { }

    public enum BuildingCategory {
        ALL("Todas"),
        PROBLEMS("Com problema"),
        FARMS("Farms & Minas"),
        SHOPS("Lojas"),
        HOUSING("Casas"),
        SERVICES("Serviços & Defesa");

        private final String label;

        BuildingCategory(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public BuildingCategory next() {
            BuildingCategory[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    public record TrackedBuilding(String id, String typeKey, String name, String town, BuildingCategory category,
                                  Material icon, org.bukkit.Location at, StopReason stopReason, String statusHint) { }

    /** Categorizes a Civs region type using its group tags and key (pure, unit-testable). */
    public static BuildingCategory categorize(String typeKey, Collection<String> groups) {
        String key = typeKey == null ? "" : typeKey.toLowerCase(Locale.ROOT);
        Set<String> g = new HashSet<>();
        if (groups != null) {
            for (String s : groups) {
                if (s != null) {
                    g.add(s.toLowerCase(Locale.ROOT));
                }
            }
        }
        if (g.contains("housing") || g.contains("npchousing") || g.contains("allhousing")
                || key.startsWith("npc_") || key.contains("house") || key.contains("shack")
                || key.contains("hovel") || key.contains("cottage") || key.contains("mansion")
                || key.contains("villa") || key.equals("shelter") || key.equals("barracks")) {
            return BuildingCategory.HOUSING;
        }
        if (g.contains("shop") || g.contains("store") || g.contains("market")
                || key.contains("shop") || key.contains("store") || key.contains("market")
                || key.contains("bank") || key.contains("auction")) {
            return BuildingCategory.SHOPS;
        }
        if (g.contains("farm") || g.contains("mine") || g.contains("quarry") || g.contains("lumber")
                || g.contains("woodworks") || g.contains("ranch") || g.contains("fishing")
                || key.contains("farm") || key.contains("mine") || key.contains("quarry")
                || key.contains("lumber") || key.contains("ranch") || key.contains("factory")
                || key.contains("mill") || key.contains("sand_pit") || key.contains("cobble")) {
            return BuildingCategory.FARMS;
        }
        return BuildingCategory.SERVICES;
    }

    private static String statusHint(StopReason reason) {
        if (reason == null) {
            return "Funcionando";
        }
        return switch (reason) {
            case BLOCKS -> "Faltam blocos";
            case NO_CHEST -> "Baú principal sumiu";
            case SUPPLIES -> "Faltam insumos";
            case OUTPUT_FULL -> "Baú de saída cheio";
            case POWER -> "Sem energia";
            case UNSEEN -> "Parada na última checagem";
        };
    }

    /** All Civs buildings owned or manageable by the player, problems first, then nearest. Loads no chunks. */
    public List<TrackedBuilding> trackedBuildings(Player player) {
        if (!ensureCivsReady() || player == null) {
            return List.of();
        }
        org.bukkit.Location origin = player.getLocation();
        return withCivs(() -> {
            List<TrackedBuilding> out = new ArrayList<>();
            for (Region region : RegionManager.getInstance().getAllRegions()) {
                org.bukkit.Location at = region.getLocation();
                if (at == null || at.getWorld() == null || !(belongsTo(player, region) || mayChange(player, region))
                        || !(ItemManager.getInstance().getItemType(region.getType()) instanceof RegionType type)) {
                    continue;
                }
                BuildingNeed need = needOf(player, region, type);
                StopReason stop = need == null ? null : need.reason();
                Town town = TownManager.getInstance().getTownAt(at);
                String townName = town == null ? "" : town.getName();
                BuildingCategory cat = categorize(region.getType(), type.getGroups());
                out.add(new TrackedBuilding(region.getId(), region.getType(), region.getDisplayName(player),
                        townName, cat, type.getShopIcon(player).getMat(), at.clone(), stop, statusHint(stop)));
            }
            out.sort((a, b) -> {
                int ap = a.stopReason() == null ? 2 : (a.stopReason() == StopReason.BLOCKS ? 0 : 1);
                int bp = b.stopReason() == null ? 2 : (b.stopReason() == StopReason.BLOCKS ? 0 : 1);
                if (ap != bp) {
                    return Integer.compare(ap, bp);
                }
                boolean aSame = origin.getWorld() != null && origin.getWorld().equals(a.at().getWorld());
                boolean bSame = origin.getWorld() != null && origin.getWorld().equals(b.at().getWorld());
                if (aSame != bSame) {
                    return aSame ? -1 : 1;
                }
                if (aSame) {
                    int dc = Double.compare(a.at().distanceSquared(origin), b.at().distanceSquared(origin));
                    if (dc != 0) {
                        return dc;
                    }
                }
                return a.name().compareToIgnoreCase(b.name());
            });
            return out;
        }, List.of());
    }

    /** Buildings of the player, or of the town they own, that stopped or lost blocks. Loads no chunks. */
    public List<BuildingNeed> buildingNeeds(Player player) {
        if (!ensureCivsReady() || player == null) {
            return List.of();
        }
        return withCivs(() -> {
            List<BuildingNeed> out = new ArrayList<>();
            for (Region region : RegionManager.getInstance().getAllRegions()) {
                org.bukkit.Location at = region.getLocation();
                if (at == null || at.getWorld() == null || !(belongsTo(player, region) || mayChange(player, region))
                        || !(ItemManager.getInstance().getItemType(region.getType()) instanceof RegionType type)) {
                    continue;
                }
                BuildingNeed need = needOf(player, region, type);
                if (need != null) {
                    out.add(need);
                }
            }
            return out;
        }, List.of());
    }

    private static boolean belongsTo(Player player, Region region) {
        String role = region.getRawPeople().get(player.getUniqueId());
        return role != null && !role.contains("ally");
    }

    private static BuildingNeed needOf(Player player, Region region, RegionType type) {
        if (!region.getMissingBlocks().isEmpty()) {
            return need(player, region, type, StopReason.BLOCKS, firstOfEach(region.getMissingBlocks()), List.of());
        }
        List<RegionUpkeep> recipes = type.getUpkeeps().stream().filter(CivsHook::usesItems).toList();
        boolean others = recipes.size() < type.getUpkeeps().size();
        int failing = region.getFailingUpkeeps().size();
        if (recipes.isEmpty() || others) {
            return null;
        }
        boolean loaded = Util.isChunkLoadedAt(region.getLocation());
        CVInventory chest = loaded ? RegionChestUtil.getInputChest(region) : null;
        boolean hasChest = chest != null && chest.isValid();
        List<RegionUpkeep> stocked = !hasChest ? List.of()
                : recipes.stream().filter(r -> lacking(r, chest).isEmpty()).toList();
        boolean full = false;
        boolean powered = true;
        if (!stocked.isEmpty() && failing >= recipes.size()) {
            List<Boolean> hasRoom = stocked.stream().map(r -> !isOutputFull(region, r)).toList();
            List<Boolean> hasPower = stocked.stream().map(r -> hasTownPower(region, r)).toList();
            boolean[] blockers = evaluateStockedBlockers(hasRoom, hasPower);
            full = blockers[0];
            powered = blockers[1];
        }
        StopReason reason = StopReason.of(recipes.size(), others, failing, loaded, hasChest, !stocked.isEmpty(), full,
                powered);
        if (reason == null) {
            return null;
        }
        if (reason != StopReason.SUPPLIES && reason != StopReason.UNSEEN) {
            return need(player, region, type, reason, List.of(), List.of());
        }
        List<Wanted> first = lacking(recipes.getFirst(), chest);
        List<Wanted> instead = recipes.stream().skip(1).map(r -> lacking(r, chest)).filter(l -> l.size() == 1)
                .map(List::getFirst).filter(w -> !first.contains(w)).distinct().limit(3).toList();
        return need(player, region, type, reason, first, instead);
    }

    private static BuildingNeed need(Player player, Region region, RegionType type, StopReason reason,
                                     List<Wanted> missing, List<Wanted> instead) {
        return new BuildingNeed(region.getId(), region.getDisplayName(player), type.getShopIcon(player).getMat(),
                region.getLocation().clone(), reason, missing, instead);
    }

    private static boolean usesItems(RegionUpkeep upkeep) {
        return !upkeep.getReagents().isEmpty() || !upkeep.getTools().isEmpty() || !upkeep.getInputs().isEmpty();
    }

    private static boolean isOutputFull(Region region, RegionUpkeep upkeep) {
        if (upkeep.getOutputs().isEmpty()) {
            return false;
        }
        ItemStack[] output = Util.getItems(upkeep.getOutputs());
        CVInventory out = RegionChestUtil.findOutputChest(region, output);
        return out == null || !out.checkAddItems(output).isEmpty();
    }

    private static boolean hasTownPower(Region region, RegionUpkeep upkeep) {
        int power = Math.max(upkeep.getPowerReagent(), upkeep.getPowerInput());
        if (power <= 0) {
            return true;
        }
        Town town = TownManager.getInstance().getTownAt(region.getLocation());
        return town != null && town.getPower() >= power;
    }

    /** Evaluates output-room and power blockers across all stocked recipes of a stopped building. */
    public static boolean[] evaluateStockedBlockers(List<Boolean> hasOutputRoom, List<Boolean> hasPower) {
        boolean anyRoom = false;
        boolean anyRunnable = false;
        int n = Math.min(hasOutputRoom.size(), hasPower.size());
        for (int i = 0; i < n; i++) {
            if (Boolean.TRUE.equals(hasOutputRoom.get(i))) {
                anyRoom = true;
                if (Boolean.TRUE.equals(hasPower.get(i))) {
                    anyRunnable = true;
                    break;
                }
            }
        }
        boolean full = !anyRoom;
        boolean powered = !full && anyRunnable;
        return new boolean[]{full, powered};
    }

    /** What the chest lacks for the recipe to run; everything it uses when there is no chest to look at. */
    private static List<Wanted> lacking(RegionUpkeep upkeep, CVInventory chest) {
        List<List<CVItem>> items = new ArrayList<>(Util.consumableReagents(upkeep.getReagents()));
        items.addAll(upkeep.getInputs());
        List<List<CVItem>> tools = Util.mergeToolRequirements(upkeep.getReagents(), upkeep.getTools());
        List<List<CVItem>> missing = new ArrayList<>();
        items.stream().filter(g -> chest == null || !Util.containsItems(List.of(g), chest)).forEach(missing::add);
        List<Wanted> out = new ArrayList<>(firstOfEach(missing));
        tools.stream().filter(g -> !g.isEmpty() && (chest == null || !Util.containsTools(List.of(g), chest)))
                .forEach(g -> {
                    CVItem first = g.getFirst();
                    out.add(new Wanted(first.getMat(), 1, customNameOf(first))); // their amount is wear, not pieces
                });
        return out.stream().distinct().toList(); // a tool may be listed both as reagent and as tool
    }

    private static List<Wanted> firstOfEach(List<List<CVItem>> groups) {
        return groups.stream().filter(g -> !g.isEmpty()).map(List::getFirst)
                .map(i -> new Wanted(i.getMat(), i.getQty(), customNameOf(i))).toList();
    }

    private static String customNameOf(CVItem item) {
        String displayName = item.getDisplayName();
        if (displayName == null || displayName.isBlank()) {
            return null;
        }
        String stripped = ChatColor.stripColor(displayName);
        if (stripped == null) {
            return null;
        }
        stripped = stripped.trim();
        return stripped.isEmpty() ? null : stripped;
    }

    /** What the player's towns are short of, by the same rules as the announcements of Civs. */
    public List<TownNeed> townNeeds(Player player) {
        if (!ensureCivsReady() || player == null) {
            return List.of();
        }
        return withCivs(() -> {
            List<TownNeed> out = new ArrayList<>();
            UUID id = player.getUniqueId();
            for (Town town : TownManager.getInstance().getTownsForPlayer(id)) {
                Government government = GovernmentManager.getInstance().getGovernment(town.getGovernmentType());
                if (government == null || town.getRawPeople().get(id).contains("ally")) {
                    continue;
                }
                GovernmentType rule = government.getGovernmentType();
                if (rule != GovernmentType.FEUDALISM && town.getPower() < town.getMaxPower() / 3) {
                    out.add(new TownNeed(town.getName(), TownNeedKind.POWER, town.getPower(), town.getMaxPower()));
                }
                if (rule != GovernmentType.FEUDALISM && town.getPopulation() >= town.getHousing()
                        && !town.getEffects().containsKey(HousingEffect.HOUSING_EXCEPT)) {
                    out.add(new TownNeed(town.getName(), TownNeedKind.HOUSING, town.getPopulation(),
                            town.getHousing()));
                }
                if (Set.of(GovernmentType.DEMOCRACY, GovernmentType.COOPERATIVE, GovernmentType.DEMOCRATIC_SOCIALISM,
                        GovernmentType.CAPITALISM).contains(rule) && town.getRawPeople().size() > 1
                        && !town.getVotes().containsKey(id)) {
                    out.add(new TownNeed(town.getName(), TownNeedKind.VOTE, 0, 0));
                }
            }
            return out;
        }, List.of());
    }

    private static boolean mayChange(Player player, Region region) {
        String role = region.getRawPeople().get(player.getUniqueId());
        if (role != null && role.contains(Constants.OWNER)) {
            return true;
        }
        Town town = TownManager.getInstance().getTownAt(region.getLocation());
        String townRole = town == null ? null : town.getRawPeople().get(player.getUniqueId());
        return townRole != null && townRole.contains(Constants.OWNER);
    }

    /** Town type of the Civs blueprint in the item that upgrades an existing town, or null. */
    public String townUpgradeType(ItemStack item) {
        if (!ensureCivsReady() || item == null || item.isEmpty()) {
            return null;
        }
        return withCivs(() -> CVItem.isCivsItem(item) && CivItem.getFromItemStack(item) instanceof TownType type
                && type.getChild() != null ? type.getProcessedName() : null, null);
    }

    /** Current type (hamlet, village...) of the town, or null when it does not exist. */
    public String townType(String townName) {
        if (!ensureCivsReady() || townName == null) {
            return null;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTown(townName);
            return town == null ? null : town.getType();
        }, null);
    }

    /**
     * What a town still needs to become the next type. {@code refund}: what its bank gives back to who pays the
     * {@code price} of the blueprint. {@code buildings}: Civs buildings missing, by name.
     */
    public record TownGrowth(String name, int residents, int residentsNeeded, double balance, double price,
                             double refund, Map<String, Integer> buildings) { }

    /** Growth of the town as this player would pay for it, or null when there is no bigger type. */
    public TownGrowth townGrowth(Player player, String townName) {
        if (!ensureCivsReady() || player == null || townName == null) {
            return null;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTown(townName);
            TownType next = town == null ? null : nextType(town.getType());
            if (next == null) {
                return null;
            }
            double price = next.getPrice(CivilianManager.getInstance().getCivilian(player.getUniqueId()));
            Government government = GovernmentManager.getInstance().getGovernment(town.getGovernmentType());
            boolean shared = government != null && government.getGovernmentType() == GovernmentType.COOPERATIVE;
            return new TownGrowth(next.getDisplayName(player), growthPopulation(town), next.getChildPopulation(),
                    plugin.getVaultHook().getBalance(player), price,
                    shared ? Math.max(0, Math.min(price, town.getBankAccount())) : 0,
                    missingBuildings(town, next, player));
        }, null);
    }

    private static TownType nextType(String type) {
        for (CivItem item : ItemManager.getInstance().getAllItemTypes().values()) {
            if (item instanceof TownType next && type.equalsIgnoreCase(next.getChild())) {
                return next;
            }
        }
        return null;
    }

    /** Same count as Civs makes when the blueprint is used: by type, or else by the first group that is asked. */
    private static Map<String, Integer> missingKeys(Town town, TownType next) {
        Map<String, Integer> left = new java.util.LinkedHashMap<>(next.getReqs());
        for (Region region : RegionManager.getInstance().getRegionsXYZ(town.getLocation(), next.getBuildRadius(),
                next.getBuildRadiusY(), next.getBuildRadius(), false)) {
            if (ItemManager.getInstance().getItemType(region.getType()) instanceof RegionType type) {
                names(type).stream().filter(left::containsKey).findFirst()
                        .ifPresent(n -> left.computeIfPresent(n, (k, count) -> count > 1 ? count - 1 : null));
            }
        }
        return left;
    }

    private static Map<String, Integer> missingBuildings(Town town, TownType next, Player player) {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        missingKeys(town, next).forEach((key, count) -> out.merge(needName(key, player), count, Integer::sum));
        return out;
    }

    private static String needName(String key, Player player) {
        CivItem item = ItemManager.getInstance().getItemType(key);
        return item != null ? item.getDisplayName(player) : LocaleManager.getInstance().getTranslation(player,
                key + LocaleConstants.GROUP_SUFFIX);
    }

    /** What a building counts as: its type first, then its groups. */
    private static List<String> names(RegionType type) {
        List<String> names = new ArrayList<>(List.of(type.getProcessedName()));
        type.getGroups().forEach(g -> names.add(g.toLowerCase(Locale.ROOT)));
        return names;
    }

    /**
     * Buildings that a town has to get before it becomes the next type. {@code types}: every one that will do.
     * {@code sizes}: side of those that this town can build on free ground, one for each type. {@code replaces}: the
     * building of the town that turns into it, so that it takes no ground, or null.
     */
    public record GrowthNeed(String key, String name, int count, Set<String> types, List<Integer> sizes,
                           String replaces) { }

    /** A house for villagers: how many live there and how wide it is. */
    public record GrowthHome(String key, String name, int beds, int side) { }

    /**
     * What the next type of the town asks for. {@code residents}: how many are still missing when every home that
     * stands is full.
     */
    public record GrowthNeeds(String next, List<GrowthNeed> buildings, int residents, List<GrowthHome> homes) { }

    /** Null when there is no bigger type. */
    public GrowthNeeds growthNeeds(Player player, String townName) {
        if (!ensureCivsReady() || townName == null) {
            return null;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTown(townName);
            TownType next = town == null ? null : nextType(town.getType());
            if (next == null) {
                return null;
            }
            Map<String, String> standing = new HashMap<>(); // type and its name
            int beds = 0;
            for (Region region : TownManager.getInstance().getContainingRegions(town.getName())) {
                if (ItemManager.getInstance().getItemType(region.getType()) instanceof RegionType type) {
                    standing.put(type.getProcessedName(), type.getDisplayName(player));
                    beds += beds(type);
                }
            }
            List<RegionType> all = ItemManager.getInstance().getAllItemTypes().values().stream()
                    .filter(RegionType.class::isInstance).map(RegionType.class::cast).toList();
            List<GrowthNeed> needs = new ArrayList<>();
            missingKeys(town, next).forEach((key, count) -> {
                List<RegionType> types = all.stream().filter(t -> names(t).contains(key)).toList();
                List<RegionType> free = types.stream().filter(t -> buildable(t, town)).toList();
                String old = !free.isEmpty() ? null : types.stream().filter(RegionType::isRebuildRequired)
                        .flatMap(t -> t.getRebuild().stream()).map(standing::get).filter(java.util.Objects::nonNull)
                        .findFirst().orElse(null);
                // one that only takes the place of another needs the ground of that one
                List<RegionType> sized = free.isEmpty() ? types : free;
                needs.add(new GrowthNeed(key, needName(key, player), count, types.stream()
                        .map(RegionType::getProcessedName).collect(java.util.stream.Collectors.toSet()),
                        sized.stream().map(CivsHook::side).toList(), old));
            });
            List<GrowthHome> homes = all.stream().filter(t -> beds(t) > 0 && buildable(t, town))
                    .map(t -> new GrowthHome(t.getProcessedName(), t.getDisplayName(player), beds(t), side(t))).toList();
            int living = growthPopulation(town) - town.getVillagers() + Math.max(beds, town.getVillagers());
            return new GrowthNeeds(next.getDisplayName(player), needs, Math.max(0, next.getChildPopulation() - living),
                    homes);
        }, null);
    }

    private static boolean buildable(RegionType type, Town town) {
        return type.getInShop() && !type.isRebuildRequired()
                && (type.getTowns().isEmpty() || type.getTowns().contains(town.getType()));
    }

    private static int side(RegionType type) {
        return Math.max(type.getBuildRadiusX(), type.getBuildRadiusZ()) * 2 + 1;
    }

    /** Villagers that come to live in a building of the type. */
    private static int beds(RegionType type) {
        String beds = type.getEffects().get("villager");
        if (beds == null) {
            return type.getEffects().containsKey("villager") ? 1 : 0;
        }
        try {
            return Integer.parseInt(beds.split("\\.")[0]);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /** Residents that count for growing; older versions of Civs only know their own. */
    private static int growthPopulation(Town town) {
        try {
            return (int) Town.class.getMethod("getGrowthPopulation").invoke(town);
        } catch (ReflectiveOperationException e) {
            return town.getPopulation();
        }
    }

    /** Tells Civs how many people live in houses that it does not know. Nothing happens in older versions. */
    public void reportResidents(String townName, int count) {
        if (!ensureCivsReady() || townName == null) {
            return;
        }
        withCivs(() -> {
            Town town = TownManager.getInstance().getTown(townName);
            if (town != null) {
                try {
                    Town.class.getMethod("setExternalResidents", int.class).invoke(town, count);
                } catch (ReflectiveOperationException ignored) {
                    // this Civs only counts its own houses
                }
            }
            return null;
        }, null);
    }

    /** True when the location is inside a Civs town or region (used to keep world-life features out of builds). */
    public boolean isInTownOrRegion(org.bukkit.Location location) {
        if (!ensureCivsReady() || location == null) {
            return false;
        }
        return withCivs(() -> TownManager.getInstance().getTownAt(location) != null
                || RegionManager.getInstance().getRegionAt(location) != null, false);
    }

    /**
     * Returns true when the player belongs to a town (owner, member, or guest role in raw roster).
     * When {@code townName} is set, only that town matches.
     */
    public boolean isTownMember(Player player, String townName) {
        if (!ensureCivsReady() || player == null) {
            return false;
        }
        return withCivs(() -> isTownMemberUnsafe(player, townName), false);
    }

    private boolean isTownMemberUnsafe(Player player, String townName) {
        Set<Town> towns = TownManager.getInstance().getTownsForPlayer(player.getUniqueId());
        if (towns.isEmpty()) {
            return false;
        }
        if (townName == null || townName.isBlank()) {
            return true;
        }
        String filter = townName.toLowerCase(Locale.ROOT);
        for (Town town : towns) {
            if (town.getName().equalsIgnoreCase(filter)) {
                return true;
            }
        }
        return false;
    }

    /** Towns where the player is listed as owner in Civs raw roster. */
    public boolean isTownOwner(Player player, String townName) {
        if (!ensureCivsReady() || player == null) {
            return false;
        }
        return withCivs(() -> isTownOwnerUnsafe(player, townName), false);
    }

    private boolean isTownOwnerUnsafe(Player player, String townName) {
        for (Town town : TownManager.getInstance().getTownsForPlayer(player.getUniqueId())) {
            if (townName != null && !townName.isBlank()
                    && !town.getName().equalsIgnoreCase(townName)) {
                continue;
            }
            String role = town.getRawPeople().get(player.getUniqueId());
            if (role != null && role.toLowerCase(Locale.ROOT).contains(Constants.OWNER)) {
                return true;
            }
        }
        return false;
    }

    /** True when outside any town, or when the player is owner/recruiter of the town at {@code at}. */
    public boolean isTownOwnerOrRecruiterAt(Player player, org.bukkit.Location at) {
        if (!ensureCivsReady() || player == null || at == null) {
            return true;
        }
        return withCivs(() -> {
            Town town = TownManager.getInstance().getTownAt(at);
            if (town == null) {
                return true;
            }
            String role = town.getRawPeople().get(player.getUniqueId());
            if (role == null) {
                return false;
            }
            String lower = role.toLowerCase(Locale.ROOT);
            return lower.contains(Constants.OWNER) || lower.contains(Constants.RECRUITER);
        }, true);
    }

    /** Number of other players (non-owner) in any town the player belongs to. */
    public int countTownCoMembers(Player player) {
        if (!ensureCivsReady() || player == null) {
            return 0;
        }
        return withCivs(() -> countTownCoMembersUnsafe(player), 0);
    }

    private int countTownCoMembersUnsafe(Player player) {
        int count = 0;
        UUID self = player.getUniqueId();
        for (Town town : TownManager.getInstance().getTownsForPlayer(self)) {
            for (UUID member : town.getRawPeople().keySet()) {
                if (!member.equals(self)) {
                    count++;
                }
            }
        }
        return count;
    }

    public double getSkillTotalExp(Player player, String skillKey) {
        if (!ensureCivsReady() || player == null) {
            return 0;
        }
        return withCivs(() -> getSkillTotalExpUnsafe(player, skillKey), 0D);
    }

    private double getSkillTotalExpUnsafe(Player player, String skillKey) {
        Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
        if (civilian == null) {
            return 0;
        }
        if (skillKey == null || skillKey.isBlank()) {
            double total = 0;
            for (Skill skill : civilian.getSkills().values()) {
                total += skill.getTotalExp();
            }
            return total;
        }
        Skill skill = findSkill(civilian, skillKey);
        return skill == null ? 0 : skill.getTotalExp();
    }

    public int getSkillLevel(Player player, String skillKey) {
        if (!ensureCivsReady() || player == null || skillKey == null || skillKey.isBlank()) {
            return 0;
        }
        return withCivs(() -> getSkillLevelUnsafe(player, skillKey), 0);
    }

    private int getSkillLevelUnsafe(Player player, String skillKey) {
        Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
        if (civilian == null) {
            return 0;
        }
        Skill skill = findSkill(civilian, skillKey);
        return skill == null ? 0 : skill.getLevel();
    }

    public boolean addTerritorialModifier(Player player, TerritorialPerk perk) {
        if (!ensureCivsReady() || player == null || perk == null) {
            return false;
        }
        return withCivs(() -> addTerritorialModifierUnsafe(player, perk), false);
    }

    public boolean isTerritorialStat(String key) {
        if (!ensureCivsReady() || key == null || key.isBlank()) {
            return false;
        }
        return withCivs(() -> TerritorialStat.fromKey(key) != null, false);
    }

    public boolean addPathTraitModifier(Player player, String modifierId, String statKey,
                                        double value, String operation) {
        if (!ensureCivsReady() || player == null || modifierId == null || modifierId.isBlank()
                || statKey == null || statKey.isBlank()) {
            return false;
        }
        return withCivs(() -> {
            TerritorialStat stat = TerritorialStat.fromKey(statKey);
            if (stat == null) {
                plugin.getLogger().warning("Stat territorial Civs desconhecido: " + statKey);
                return false;
            }
            StatOperation statOperation = "multiply".equalsIgnoreCase(operation)
                    ? StatOperation.MULTIPLY
                    : StatOperation.ADD;
            StatModifier modifier = new StatModifier(modifierId, stat, value, statOperation);
            StatManager.getInstance().removeModifier(player.getUniqueId(), modifierId);
            StatManager.getInstance().addModifier(player.getUniqueId(), modifier);
            return true;
        }, false);
    }

    private boolean addTerritorialModifierUnsafe(Player player, TerritorialPerk perk) {
        TerritorialStat stat = TerritorialStat.fromKey(perk.getStatKey());
        if (stat == null) {
            plugin.getLogger().warning("Stat territorial Civs desconhecido: " + perk.getStatKey());
            return false;
        }
        StatOperation operation = perk.getOperation() == TerritorialPerk.Operation.MULTIPLY
                ? StatOperation.MULTIPLY
                : StatOperation.ADD;
        StatModifier modifier = new StatModifier(
                territorialModifierId(perk.getId()),
                stat,
                perk.getValue(),
                operation);
        StatManager.getInstance().removeModifier(player.getUniqueId(), territorialModifierId(perk.getId()));
        StatManager.getInstance().addModifier(player.getUniqueId(), modifier);
        return true;
    }

    public boolean removeTerritorialModifier(Player player, String perkId) {
        if (!ensureCivsReady() || player == null || perkId == null || perkId.isBlank()) {
            return false;
        }
        return withCivs(() -> StatManager.getInstance().removeModifier(player.getUniqueId(), territorialModifierId(perkId)),
                false);
    }

    public boolean hasTerritorialModifier(Player player, String perkId) {
        if (!ensureCivsReady() || player == null || perkId == null || perkId.isBlank()) {
            return false;
        }
        return withCivs(() -> StatManager.getInstance().hasModifier(player.getUniqueId(), territorialModifierId(perkId)),
                false);
    }

    public boolean addSkillXp(Player player, String skillKey, double amount) {
        if (!ensureCivsReady() || player == null || skillKey == null || skillKey.isBlank() || amount <= 0) {
            return false;
        }
        return withCivs(() -> {
            Civilian civilian = CivilianManager.getInstance().getCivilian(player.getUniqueId());
            if (civilian == null) {
                return false;
            }
            return civilian.addSkillXp(player, skillKey, amount) > 0;
        }, false);
    }

    public boolean spawnQuestMob(Player player, String mobId, double partyRadius) {
        if (!ensureCivsReady() || player == null || mobId == null || mobId.isBlank()) {
            return false;
        }
        return withCivs(() -> spawnQuestMobUnsafe(player, mobId, partyRadius), false);
    }

    private boolean spawnQuestMobUnsafe(Player player, String mobId, double partyRadius) {
            CustomMobManager manager = CustomMobManager.getInstance();
            if (!manager.isEnabled() || manager.getMob(mobId) == null) {
                plugin.getLogger().warning("Mob customizado desconhecido ou desabilitado: " + mobId);
                return false;
            }
            return manager.spawnForQuest(mobId, player.getLocation(), player.getUniqueId(), partyRadius) != null;
    }

    public static String resolveCivsClassForArchetype(String archetype) {
        if (archetype == null || archetype.isBlank()) {
            return "default";
        }
        return switch (archetype.trim().toLowerCase(Locale.ROOT)) {
            case "warrior", "guerreiro" -> "warrior";
            case "merchant", "mercador" -> "merchant";
            case "builder", "construtor" -> "builder";
            default -> "default";
        };
    }

    /**
     * Synchronizes the player's Civs class with their RPG path via reflection so CI stays green before
     * the companion Civs PR is merged. Returns true when syncExternalClass was invoked.
     */
    public boolean syncPlayerClass(Player player, String archetype) {
        if (player == null || !isEnabled()) {
            return false;
        }
        String targetClass = resolveCivsClassForArchetype(archetype);
        try {
            Class<?> managerClass = Class.forName("org.redcastlemedia.multitallented.civs.civclass.ClassManager");
            Object manager = managerClass.getMethod("getInstance").invoke(null);
            if (manager == null) {
                return false;
            }
            managerClass.getMethod("syncExternalClass", Player.class, String.class)
                    .invoke(manager, player, targetClass);
            return true;
        } catch (NoSuchMethodException | ClassNotFoundException ignored) {
            return false;
        } catch (Throwable error) {
            plugin.getLogger().warning("Falha ao sincronizar classe Civs para " + player.getName()
                    + ": " + error.getClass().getSimpleName() + " — " + error.getMessage());
            return false;
        }
    }

    /** Static guide NPC registered in Civs ({@code npc/guides.yml}). */
    public record GuideNpc(String id, String name, String archetype, org.bukkit.Location at) {
    }

    public List<GuideNpc> guideNpcsNear(org.bukkit.World world, int cx, int cz, int radius) {
        if (!ensureCivsReady() || world == null) {
            return List.of();
        }
        return withCivs(() -> {
            List<GuideNpc> out = new ArrayList<>();
            for (GuideNpcDefinition g : GuideNpcManager.getInstance().getAllGuides()) {
                org.bukkit.Location loc = g.toLocation();
                if (loc != null && world.equals(loc.getWorld())
                        && Math.abs(loc.getBlockX() - cx) <= radius
                        && Math.abs(loc.getBlockZ() - cz) <= radius) {
                    out.add(new GuideNpc(g.getId(), g.getDisplayName(), g.getArchetype(), loc));
                }
            }
            return out;
        }, List.of());
    }

    /** Moves a guide for good: its place in Civs' own file changes and it appears there. */
    public boolean moveGuide(String id, org.bukkit.Location to) {
        if (!ensureCivsReady() || id == null || to.getWorld() == null) {
            return false;
        }
        java.io.File file = new java.io.File(org.bukkit.Bukkit.getPluginsFolder(), "Civs/npc/guides.yml");
        var yml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        var guides = yml.getConfigurationSection("guides");
        var guide = guides == null ? null : guides.getConfigurationSection(guides.getKeys(false).stream()
                .filter(id::equalsIgnoreCase).findFirst().orElse(id));
        if (guide == null) {
            return false;
        }
        guide.set("world", to.getWorld().getName());
        guide.set("x", to.getX());
        guide.set("y", to.getY());
        guide.set("z", to.getZ());
        try {
            yml.save(file);
        } catch (java.io.IOException e) {
            plugin.getLogger().warning("Guia " + id + ": " + e.getMessage());
            return false;
        }
        return withCivs(() -> {
            GuideNpcManager.getInstance().reload();
            return true;
        }, false);
    }

    public static String territorialModifierId(String perkId) {
        if (perkId == null || perkId.isBlank()) {
            throw new IllegalArgumentException("perk id is required");
        }
        return perkId.startsWith(TERRITORIAL_MODIFIER_PREFIX) ? perkId : TERRITORIAL_MODIFIER_PREFIX + perkId;
    }

    private Skill findSkill(Civilian civilian, String name) {
        Skill skill = civilian.getSkills().get(name.toLowerCase(Locale.ROOT));
        if (skill != null) {
            return skill;
        }
        for (Skill current : civilian.getSkills().values()) {
            if (current.getType().equalsIgnoreCase(name)) {
                return current;
            }
        }
        return null;
    }
}
