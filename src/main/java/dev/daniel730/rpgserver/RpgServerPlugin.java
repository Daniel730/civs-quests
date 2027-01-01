package dev.daniel730.rpgserver;

import dev.daniel730.rpgserver.command.BlueprintsCommand;
import dev.daniel730.rpgserver.command.RpgCommand;
import dev.daniel730.rpgserver.config.PluginConfig;
import dev.daniel730.rpgserver.festa.FestaService;
import dev.daniel730.rpgserver.festa.NewYearService;
import dev.daniel730.rpgserver.food.FoodService;
import dev.daniel730.rpgserver.food.KitchenMenu;
import dev.daniel730.rpgserver.food.MonsterZones;
import dev.daniel730.rpgserver.hook.AuraSkillsHook;
import dev.daniel730.rpgserver.hook.ChestShopHook;
import dev.daniel730.rpgserver.hook.CivsCustomMobHook;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.hook.EssentialsHook;
import dev.daniel730.rpgserver.hook.LuckPermsHook;
import dev.daniel730.rpgserver.hook.PlaceholderHook;
import dev.daniel730.rpgserver.hook.SoftHookFactory;
import dev.daniel730.rpgserver.hook.VaultHook;
import dev.daniel730.rpgserver.hook.VeinMinerHook;
import dev.daniel730.rpgserver.hud.ComposedHudService;
import dev.daniel730.rpgserver.hud.HeartStackService;
import dev.daniel730.rpgserver.hud.HudMessageService;
import dev.daniel730.rpgserver.hud.HideHeartsPackService;
import dev.daniel730.rpgserver.light.LightModeService;
import dev.daniel730.rpgserver.music.MusicCommand;
import dev.daniel730.rpgserver.music.TavernMusicService;
import dev.daniel730.rpgserver.pack.JoinPackService;
import dev.daniel730.rpgserver.listener.AuctionQuestListener;
import dev.daniel730.rpgserver.listener.BukkitQuestListener;
import dev.daniel730.rpgserver.listener.CivsInternalSkillListener;
import dev.daniel730.rpgserver.listener.CivsQuestListener;
import dev.daniel730.rpgserver.listener.CivsSpellQuestListener;
import dev.daniel730.rpgserver.listener.EconomyQuestListener;
import dev.daniel730.rpgserver.discovery.DiscoveryRegistry;
import dev.daniel730.rpgserver.discovery.DiscoveryService;
import dev.daniel730.rpgserver.discovery.MinecraftPoiService;
import dev.daniel730.rpgserver.listener.CombatQuestListener;
import dev.daniel730.rpgserver.listener.CodexListener;
import dev.daniel730.rpgserver.listener.DiscoveryListener;
import dev.daniel730.rpgserver.listener.GuiMotionListener;
import dev.daniel730.rpgserver.listener.GuideNpcQuestListener;
import dev.daniel730.rpgserver.listener.RpgTutorialBridgeListener;
import dev.daniel730.rpgserver.listener.SkillTreeListener;
import dev.daniel730.rpgserver.progression.PathTraitService;
import dev.daniel730.rpgserver.progression.RebirthService;
import dev.daniel730.rpgserver.qa.QaRecorder;
import dev.daniel730.rpgserver.telemetry.PlayerAuditLogger;
import dev.daniel730.rpgserver.quest.HuntSpawnService;
import dev.daniel730.rpgserver.quest.LootTableService;
import dev.daniel730.rpgserver.listener.CivsIntegrationLifecycleListener;
import dev.daniel730.rpgserver.listener.PlayerHubListener;
import dev.daniel730.rpgserver.listener.PlayerProfileListener;
import dev.daniel730.rpgserver.listener.QuestJournalListener;
import dev.daniel730.rpgserver.listener.RebirthListener;
import dev.daniel730.rpgserver.profile.ProfileManager;
import dev.daniel730.rpgserver.progression.SkillTreeManager;
import dev.daniel730.rpgserver.quest.PlayerHubService;
import dev.daniel730.rpgserver.quest.QuestFeedbackService;
import dev.daniel730.rpgserver.quest.QuestManager;
import dev.daniel730.rpgserver.error.ErrorReportingConfig;
import dev.daniel730.rpgserver.error.ErrorReportingManager;
import dev.daniel730.rpgserver.obra.CivsDesigner;
import dev.daniel730.rpgserver.obra.CivsDesignerListener;
import dev.daniel730.rpgserver.obra.ObraListener;
import dev.daniel730.rpgserver.obra.ObraPlacement;
import dev.daniel730.rpgserver.obra.ObraService;
import dev.daniel730.rpgserver.seat.SeatAnimationService;
import dev.daniel730.rpgserver.storage.StorageCommand;
import dev.daniel730.rpgserver.storage.VillageCrafting;
import dev.daniel730.rpgserver.storage.VillageStorageService;
import dev.daniel730.rpgserver.storage.VillageWorkService;
import dev.daniel730.rpgserver.storage.WithdrawMenu;
import dev.daniel730.rpgserver.storage.WorkCommand;
import dev.daniel730.rpgserver.tracker.TrackerCommand;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import dev.daniel730.rpgserver.util.MessageUtil;
import dev.daniel730.rpgserver.weapon.WeaponSheathService;
import dev.daniel730.rpgserver.world.AbandonmentService;
import dev.daniel730.rpgserver.world.NewcomerService;
import dev.daniel730.rpgserver.world.TownLoginSummaryListener;
import dev.daniel730.rpgserver.world.PortalService;
import dev.daniel730.rpgserver.world.PvpToggleService;
import dev.daniel730.rpgserver.world.SeasonService;
import dev.daniel730.rpgserver.world.WildVillageService;
import dev.daniel730.rpgserver.world.WorldEventService;
import dev.daniel730.rpgserver.world.WorldLifeCommand;
import dev.daniel730.rpgserver.world.WorldLifeStore;
import dev.daniel730.rpgserver.world.WorldRewards;
import dev.daniel730.rpgserver.world.ReforestationService;
import org.bukkit.Bukkit;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

public final class RpgServerPlugin extends JavaPlugin {

    private static RpgServerPlugin instance;

    private PluginConfig pluginConfig;
    private VaultHook vaultHook;
    private CivsHook civsHook;
    private AuraSkillsHook auraSkillsHook;
    private ChestShopHook chestShopHook;
    private CivsCustomMobHook civsCustomMobHook;
    private EssentialsHook essentialsHook;
    private PlaceholderHook placeholderHook;
    private LuckPermsHook luckPermsHook;
    private VeinMinerHook veinMinerHook;
    private ProfileManager profileManager;
    private QuestManager questManager;
    private PlayerHubService playerHubService;
    private QuestFeedbackService questFeedbackService;
    private ComposedHudService composedHudService;
    private HideHeartsPackService hideHeartsPackService;
    private HeartStackService heartStackService;
    private HudMessageService hudMessageService;
    private WeaponSheathService weaponSheathService;
    private SkillTreeManager skillTreeManager;
    private DiscoveryRegistry discoveryRegistry;
    private DiscoveryService discoveryService;
    private MinecraftPoiService minecraftPoiService;
    private HuntSpawnService huntSpawnService;
    private RebirthService rebirthService;
    private PathTraitService pathTraitService;
    private LootTableService lootTableService;
    private MessageUtil messageUtil;
    private ErrorReportingManager errorReportingManager;
    private ReforestationService reforestationService;
    private PvpToggleService pvpToggleService;
    private LightModeService lightModeService;
    private SeatAnimationService seatAnimationService;
    private TavernMusicService tavernMusicService;
    private WaypointTrackerService waypointTrackerService;
    private VillageStorageService villageStorageService;
    private VillageCrafting villageCrafting;
    private VillageWorkService villageWorkService;
    private NewcomerService newcomerService;
    private PortalService portalService;
    private ObraService obraService;
    private CivsDesigner civsDesigner;
    private WorldLifeStore worldLifeStore;
    private SeasonService seasonService;
    private WorldEventService worldEventService;
    private AbandonmentService abandonmentService;
    private WildVillageService wildVillageService;
    private FestaService festaService;
    private NewYearService newYearService;
    private FoodService foodService;
    private MonsterZones monsterZones;
    private QaRecorder qaRecorder;
    private PlayerAuditLogger playerAuditLogger;

    private CivsQuestListener civsQuestListener;
    private CivsInternalSkillListener civsInternalSkillListener;
    private AuctionQuestListener auctionQuestListener;
    private CivsSpellQuestListener civsSpellQuestListener;
    private Listener auraSkillsQuestListener;
    private EconomyQuestListener economyQuestListener;
    private CombatQuestListener combatQuestListener;
    private GuideNpcQuestListener guideNpcQuestListener;
    private RpgTutorialBridgeListener rpgTutorialBridgeListener;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        pluginConfig = new PluginConfig(getConfig());
        messageUtil = new MessageUtil(pluginConfig);

        vaultHook = new VaultHook(this);
        civsHook = new CivsHook(this);
        // Soft-depend hooks with hard API imports must be loaded via SoftHookFactory
        // (classlinkage to LuckPerms/AuraSkills aborts onEnable when those plugins are absent).
        auraSkillsHook = SoftHookFactory.auraSkills(this);
        chestShopHook = new ChestShopHook(this);
        civsCustomMobHook = new CivsCustomMobHook(this);
        essentialsHook = new EssentialsHook(this);
        placeholderHook = new PlaceholderHook(this);
        luckPermsHook = SoftHookFactory.luckPerms(this);
        veinMinerHook = new VeinMinerHook(this);

        vaultHook.enable();
        civsHook.enable();
        auraSkillsHook.enable();
        essentialsHook.enable();
        placeholderHook.enable();
        luckPermsHook.enable();

        profileManager = new ProfileManager(this);
        questManager = new QuestManager(this);
        playerHubService = new PlayerHubService(this);
        questFeedbackService = new QuestFeedbackService(this);
        composedHudService = new ComposedHudService(this);
        hideHeartsPackService = new HideHeartsPackService(this);
        skillTreeManager = new SkillTreeManager(this);
        discoveryRegistry = new DiscoveryRegistry(this);
        discoveryService = new DiscoveryService(this, discoveryRegistry);
        minecraftPoiService = new MinecraftPoiService(this);
        huntSpawnService = new HuntSpawnService(this);
        rebirthService = new RebirthService(this);
        pathTraitService = new PathTraitService(this);
        lootTableService = new LootTableService(this);
        discoveryRegistry.load();
        lootTableService.load();
        questManager.loadQuests();
        skillTreeManager.loadPerks();

        profileManager.loadOnlinePlayers();
        for (org.bukkit.entity.Player online : Bukkit.getOnlinePlayers()) {
            questFeedbackService.refreshTrackedHud(online);
        }

        composedHudService.start();
        hideHeartsPackService.start();
        heartStackService = new HeartStackService(this);
        getServer().getPluginManager().registerEvents(heartStackService, this);
        heartStackService.start();
        hudMessageService = new HudMessageService(this);
        getServer().getPluginManager().registerEvents(hudMessageService, this);
        weaponSheathService = new WeaponSheathService(this);
        getServer().getPluginManager().registerEvents(weaponSheathService, this);
        weaponSheathService.start();

        chestShopHook.enable();
        civsCustomMobHook.enable();
        veinMinerHook.enable();

        RpgCommand rpgCommand = new RpgCommand(this);
        getCommand("rpg").setExecutor(rpgCommand);
        getCommand("rpg").setTabCompleter(rpgCommand);

        getServer().getPluginManager().registerEvents(new PlayerProfileListener(this), this);
        getServer().getPluginManager().registerEvents(new PlayerHubListener(this), this);
        getServer().getPluginManager().registerEvents(new GuiMotionListener(), this);
        getServer().getPluginManager().registerEvents(new CivsIntegrationLifecycleListener(this), this);
        getServer().getPluginManager().registerEvents(new QuestJournalListener(this), this);
        getServer().getPluginManager().registerEvents(new BukkitQuestListener(this), this);
        getServer().getPluginManager().registerEvents(new DiscoveryListener(this), this);
        getServer().getPluginManager().registerEvents(minecraftPoiService, this);
        getServer().getPluginManager().registerEvents(new SkillTreeListener(this), this);
        getServer().getPluginManager().registerEvents(new CodexListener(this), this);
        getServer().getPluginManager().registerEvents(new RebirthListener(this), this);
        registerIntegrationListeners();

        reforestationService = new ReforestationService(this);
        reforestationService.start();
        pvpToggleService = new PvpToggleService(this);
        getServer().getPluginManager().registerEvents(pvpToggleService, this);
        if (getCommand("pvp") != null) {
            getCommand("pvp").setExecutor(pvpToggleService);
            getCommand("pvp").setTabCompleter(pvpToggleService);
        }
        lightModeService = new LightModeService(this);
        getServer().getPluginManager().registerEvents(lightModeService, this);
        if (getCommand("leve") != null) {
            getCommand("leve").setExecutor(lightModeService);
            getCommand("leve").setTabCompleter(lightModeService);
        }
        lightModeService.start();
        seatAnimationService = new SeatAnimationService(this);
        getServer().getPluginManager().registerEvents(seatAnimationService, this);
        if (getCommand("sentar") != null) {
            getCommand("sentar").setExecutor(seatAnimationService);
            getCommand("sentar").setTabCompleter(seatAnimationService);
        }
        seatAnimationService.start();
        tavernMusicService = new TavernMusicService(this);
        getServer().getPluginManager().registerEvents(tavernMusicService, this);
        getServer().getPluginManager().registerEvents(
                new JoinPackService(this, heartStackService, tavernMusicService), this);
        if (getCommand("musica") != null) {
            MusicCommand musicCommand = new MusicCommand(this, tavernMusicService);
            getCommand("musica").setExecutor(musicCommand);
            getCommand("musica").setTabCompleter(musicCommand);
        }
        tavernMusicService.start();
        waypointTrackerService = new WaypointTrackerService(this);
        getServer().getPluginManager().registerEvents(waypointTrackerService, this);
        if (getCommand("rastrear") != null) {
            TrackerCommand trackerCommand = new TrackerCommand(waypointTrackerService);
            getCommand("rastrear").setExecutor(trackerCommand);
            getCommand("rastrear").setTabCompleter(trackerCommand);
        }
        waypointTrackerService.start();
        villageStorageService = new VillageStorageService(this);
        getServer().getPluginManager().registerEvents(villageStorageService, this);
        villageCrafting = new VillageCrafting(this, villageStorageService);
        getServer().getPluginManager().registerEvents(villageCrafting, this);
        if (getCommand("plantas") != null) {
            BlueprintsCommand blueprintsCommand = new BlueprintsCommand(this);
            getCommand("plantas").setExecutor(blueprintsCommand);
            getCommand("plantas").setTabCompleter(blueprintsCommand);
        }

        if (getCommand("avisos") != null) {
            getCommand("avisos").setExecutor((sender, command, label, args) -> {
                if (sender instanceof org.bukkit.entity.Player player) {
                    playerHubService.openHub(player, dev.daniel730.rpgserver.gui.PlayerHubHolder.HubTab.AVISOS);
                }
                return true;
            });
        }
        if (getCommand("baus") != null) {
            StorageCommand storageCommand = new StorageCommand(villageStorageService);
            getCommand("baus").setExecutor(storageCommand);
            getCommand("baus").setTabCompleter(storageCommand);
        }
        if (getCommand("pegar") != null) {
            WithdrawMenu withdrawMenu = new WithdrawMenu(this, villageStorageService);
            getServer().getPluginManager().registerEvents(withdrawMenu, this);
            getCommand("pegar").setExecutor(withdrawMenu);
            getCommand("pegar").setTabCompleter(withdrawMenu);
        }
        villageWorkService = new VillageWorkService(this, villageStorageService);
        if (getCommand("trabalho") != null) {
            WorkCommand workCommand = new WorkCommand(villageWorkService);
            getCommand("trabalho").setExecutor(workCommand);
            getCommand("trabalho").setTabCompleter(workCommand);
        }
        villageStorageService.recover();
        villageStorageService.start();
        villageWorkService.start();
        getServer().getPluginManager().registerEvents(new TownLoginSummaryListener(this), this);
        newcomerService = new NewcomerService(this);
        getServer().getPluginManager().registerEvents(newcomerService, this);
        newcomerService.start();
        portalService = new PortalService(this);
        getServer().getPluginManager().registerEvents(portalService, this);
        portalService.reload();
        portalService.start();
        ObraPlacement obraPlacement = new ObraPlacement(this);
        getServer().getPluginManager().registerEvents(obraPlacement, this);
        obraService = new ObraService(this, obraPlacement);
        civsDesigner = new CivsDesigner(this, obraPlacement, obraService);
        ObraListener obraListener = new ObraListener(this, obraService, civsDesigner);
        getServer().getPluginManager().registerEvents(obraListener, this);
        obraService.listeners().forEach(l -> getServer().getPluginManager().registerEvents(l, this));
        getServer().getPluginManager().registerEvents(new CivsDesignerListener(this, civsDesigner, obraPlacement),
                this);
        if (getCommand("obra") != null) {
            getCommand("obra").setExecutor(obraListener);
            getCommand("obra").setTabCompleter(obraListener);
        }
        if (getCommand("pincel") != null) {
            getCommand("pincel").setExecutor((sender, command, label, args) -> {
                if (!(sender instanceof org.bukkit.entity.Player)) {
                    sender.sendMessage("§eComando exclusivo para jogadores.");
                    return true;
                }
                String[] delegated = new String[args.length + 1];
                delegated[0] = "pincel";
                System.arraycopy(args, 0, delegated, 1, args.length);
                return obraListener.onCommand(sender, command, "obra", delegated);
            });
            getCommand("pincel").setTabCompleter((sender, command, alias, args) -> {
                String[] delegated = new String[args.length + 1];
                delegated[0] = "pincel";
                System.arraycopy(args, 0, delegated, 1, args.length);
                return obraListener.onTabComplete(sender, command, "obra", delegated);
            });
        }
        if (getCommand("amigos") != null) {
            getCommand("amigos").setExecutor(obraService.friends());
            getCommand("amigos").setTabCompleter(obraService.friends());
        }
        obraService.start();
        civsDesigner.start();
        worldLifeStore = new WorldLifeStore(this);
        WorldRewards worldRewards = new WorldRewards(this);
        seasonService = new SeasonService(this, worldLifeStore);
        worldEventService = new WorldEventService(this, worldLifeStore, worldRewards);
        abandonmentService = new AbandonmentService(this, worldLifeStore, worldRewards);
        getServer().getPluginManager().registerEvents(seasonService, this);
        getServer().getPluginManager().registerEvents(worldEventService, this);
        getServer().getPluginManager().registerEvents(abandonmentService, this);
        wildVillageService = new WildVillageService(this, worldLifeStore, worldRewards);
        getServer().getPluginManager().registerEvents(wildVillageService, this);
        foodService = new FoodService(this);
        monsterZones = new MonsterZones(this, foodService);
        KitchenMenu kitchenMenu = new KitchenMenu(this, foodService);
        getServer().getPluginManager().registerEvents(foodService, this);
        getServer().getPluginManager().registerEvents(monsterZones, this);
        getServer().getPluginManager().registerEvents(kitchenMenu, this);
        if (getCommand("comida") != null) {
            getCommand("comida").setExecutor(kitchenMenu);
            getCommand("comida").setTabCompleter(kitchenMenu);
        }
        foodService.start();
        monsterZones.start();
        seasonService.start();
        worldEventService.start();
        abandonmentService.start();
        wildVillageService.start();
        festaService = new FestaService(this);
        getServer().getPluginManager().registerEvents(festaService, this);
        if (getCommand("natal") != null) {
            getCommand("natal").setExecutor(festaService);
            getCommand("natal").setTabCompleter(festaService);
        }
        festaService.start();
        newYearService = new NewYearService(this);
        getServer().getPluginManager().registerEvents(newYearService, this);
        if (getCommand("fogos") != null) {
            getCommand("fogos").setExecutor(newYearService);
            getCommand("fogos").setTabCompleter(newYearService);
        }
        newYearService.start();
        if (getCommand("mundo") != null) {
            WorldLifeCommand mundo = new WorldLifeCommand(seasonService, worldEventService, abandonmentService,
                    wildVillageService);
            getCommand("mundo").setExecutor(mundo);
            getCommand("mundo").setTabCompleter(mundo);
        }

        errorReportingManager = new ErrorReportingManager(this);
        errorReportingManager.enable(new ErrorReportingConfig(getConfig()));

        qaRecorder = new QaRecorder(this);
        qaRecorder.start();

        playerAuditLogger = new PlayerAuditLogger(this);
        getServer().getPluginManager().registerEvents(playerAuditLogger, this);
        playerAuditLogger.start();

        int autosaveMinutes = pluginConfig.getAutosaveMinutes();
        long autosaveTicks = autosaveMinutes * 60L * 20L;
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, profileManager::saveDirtyProfiles, autosaveTicks, autosaveTicks);

        Bukkit.getScheduler().runTaskTimer(this, this::resetScheduledQuestsForOnlinePlayers,
                20L * 60L, 20L * 60L);

        getLogger().info("RPGServer habilitado (v" + getDescription().getVersion() + ").");
    }

    private void resetScheduledQuestsForOnlinePlayers() {
        // Re-check economy objectives here too: earn_money/balance_min otherwise only advance on
        // join and after ChestShop transactions, so money earned during a session would not count
        // toward those objectives until relog.
        boolean checkEconomy = vaultHook != null && vaultHook.isEnabled();
        for (org.bukkit.entity.Player online : Bukkit.getOnlinePlayers()) {
            questManager.resetExpiredScheduledQuests(online);
            questManager.checkTownTypes(online);
            if (checkEconomy) {
                questManager.checkEconomyObjectives(online);
            }
        }
    }

    @Override
    public void onDisable() {
        if (playerAuditLogger != null) {
            playerAuditLogger.stop();
        }
        if (qaRecorder != null) {
            qaRecorder.stop();
        }
        if (festaService != null) {
            festaService.stop();
        }
        if (newYearService != null) {
            newYearService.stop();
        }
        if (weaponSheathService != null) {
            weaponSheathService.stop();
        }
        if (reforestationService != null) {
            reforestationService.stop();
        }
        if (lightModeService != null) {
            lightModeService.stop();
        }
        if (seatAnimationService != null) {
            seatAnimationService.stop();
        }
        if (tavernMusicService != null) {
            tavernMusicService.stop();
        }
        if (waypointTrackerService != null) {
            waypointTrackerService.stop();
        }
        if (villageCrafting != null) {
            villageCrafting.stop();
        }
        if (villageWorkService != null) {
            villageWorkService.stop();
        }
        if (villageStorageService != null) {
            villageStorageService.stop();
        }
        if (obraService != null) {
            obraService.stop();
        }
        if (civsDesigner != null) {
            civsDesigner.stop();
        }
        if (seasonService != null) {
            seasonService.stop();
        }
        if (worldEventService != null) {
            worldEventService.stop();
        }
        if (abandonmentService != null) {
            abandonmentService.stop();
        }
        if (wildVillageService != null) {
            wildVillageService.stop();
        }
        if (foodService != null) {
            monsterZones.stop();
            foodService.stop();
        }
        if (worldLifeStore != null) {
            worldLifeStore.save();
        }
        if (errorReportingManager != null) {
            errorReportingManager.disable();
        }
        if (questFeedbackService != null) {
            questFeedbackService.clearAll();
        }
        if (composedHudService != null) {
            composedHudService.stop();
        }
        if (hideHeartsPackService != null) {
            hideHeartsPackService.stop();
        }
        if (heartStackService != null) {
            heartStackService.stop();
        }
        if (hudMessageService != null) {
            hudMessageService.stop();
        }
        if (profileManager != null) {
            profileManager.saveAllSync();
        }
        if (chestShopHook != null) {
            chestShopHook.disable();
        }
        if (civsCustomMobHook != null) {
            civsCustomMobHook.disable();
        }
        if (veinMinerHook != null) {
            veinMinerHook.disable();
        }
        if (placeholderHook != null) {
            placeholderHook.disable();
        }
        instance = null;
    }

    public void reloadPlugin() {
        reloadConfig();
        pluginConfig = new PluginConfig(getConfig());
        messageUtil = new MessageUtil(pluginConfig);
        questManager.loadQuests();
        skillTreeManager.loadPerks();
        discoveryRegistry.load();
        lootTableService.load();
        refreshIntegrationHooks();
        for (org.bukkit.entity.Player online : Bukkit.getOnlinePlayers()) {
            questManager.ensureProfileSanitized(online);
            questFeedbackService.refreshTrackedHud(online);
        }
        if (composedHudService != null) {
            composedHudService.start();
        }
        if (hideHeartsPackService != null) {
            hideHeartsPackService.start();
        }
        if (heartStackService != null) {
            heartStackService.start();
        }
        reregisterIntegrationListeners();
        if (reforestationService != null) {
            reforestationService.start();
        }
        if (seasonService != null) {
            seasonService.start();
        }
        if (worldEventService != null) {
            worldEventService.start();
        }
        if (abandonmentService != null) {
            abandonmentService.start();
        }
        if (wildVillageService != null) {
            wildVillageService.start();
        }
        if (lightModeService != null) {
            lightModeService.start();
        }
        if (tavernMusicService != null) {
            tavernMusicService.start();
        }
        if (seatAnimationService != null) {
            seatAnimationService.start();
        }
        if (villageStorageService != null) {
            villageStorageService.start();
        }
        if (villageWorkService != null) {
            villageWorkService.start();
        }
        if (newcomerService != null) {
            newcomerService.start();
        }
        if (portalService != null) {
            portalService.reload();
            portalService.start();
        }
        if (foodService != null) {
            foodService.start();
        }
        if (monsterZones != null) {
            monsterZones.start();
        }
        if (obraService != null) {
            obraService.start();
        }
        if (civsDesigner != null) {
            civsDesigner.start();
        }
        if (festaService != null) {
            festaService.start();
        }
        if (newYearService != null) {
            newYearService.start();
        }
        if (errorReportingManager != null) {
            errorReportingManager.reload(new ErrorReportingConfig(getConfig()));
        }
    }

    private void refreshIntegrationHooks() {
        vaultHook.refresh();
        civsHook.refresh();
        auraSkillsHook.refresh();
        essentialsHook.refresh();
        luckPermsHook.refresh();
        placeholderHook.refresh();
    }

    private void registerIntegrationListeners() {
        if (vaultHook.isEnabled()) {
            economyQuestListener = new EconomyQuestListener(this);
            getServer().getPluginManager().registerEvents(economyQuestListener, this);
        }
        if (civsHook.isEnabled()) {
            civsQuestListener = new CivsQuestListener(this);
            civsInternalSkillListener = new CivsInternalSkillListener(this);
            auctionQuestListener = new AuctionQuestListener(this);
            civsSpellQuestListener = new CivsSpellQuestListener(this);
            getServer().getPluginManager().registerEvents(civsQuestListener, this);
            getServer().getPluginManager().registerEvents(civsInternalSkillListener, this);
            getServer().getPluginManager().registerEvents(auctionQuestListener, this);
            getServer().getPluginManager().registerEvents(civsSpellQuestListener, this);
            combatQuestListener = new CombatQuestListener(this);
            getServer().getPluginManager().registerEvents(combatQuestListener, this);
            guideNpcQuestListener = new GuideNpcQuestListener(this);
            getServer().getPluginManager().registerEvents(guideNpcQuestListener, this);
            rpgTutorialBridgeListener = new RpgTutorialBridgeListener(this);
            getServer().getPluginManager().registerEvents(rpgTutorialBridgeListener, this);
        }
        if (auraSkillsHook.isEnabled()) {
            // Listener hard-imports AuraSkills event types — only construct when API is live.
            try {
                Class<?> listenerClass = Class.forName(
                        "dev.daniel730.rpgserver.listener.AuraSkillsQuestListener");
                auraSkillsQuestListener = (Listener) listenerClass
                        .getConstructor(RpgServerPlugin.class)
                        .newInstance(this);
                getServer().getPluginManager().registerEvents(auraSkillsQuestListener, this);
            } catch (ReflectiveOperationException ex) {
                getLogger().warning("AuraSkills listener indisponível: " + ex.getMessage());
            }
        }
    }

    public void reregisterCivsIntegrationListeners() {
        reregisterIntegrationListeners();
    }

    private void reregisterIntegrationListeners() {
        if (chestShopHook != null) {
            chestShopHook.disable();
            chestShopHook.enable();
        }
        if (civsCustomMobHook != null) {
            civsCustomMobHook.disable();
            civsCustomMobHook.enable();
        }
        if (veinMinerHook != null) {
            veinMinerHook.disable();
            veinMinerHook.enable();
        }
        unregisterListener(economyQuestListener);
        unregisterListener(civsQuestListener);
        unregisterListener(civsInternalSkillListener);
        unregisterListener(auctionQuestListener);
        unregisterListener(civsSpellQuestListener);
        unregisterListener(combatQuestListener);
        unregisterListener(guideNpcQuestListener);
        unregisterListener(rpgTutorialBridgeListener);
        unregisterListener(auraSkillsQuestListener);
        economyQuestListener = null;
        civsQuestListener = null;
        civsInternalSkillListener = null;
        auctionQuestListener = null;
        civsSpellQuestListener = null;
        combatQuestListener = null;
        guideNpcQuestListener = null;
        rpgTutorialBridgeListener = null;
        auraSkillsQuestListener = null;
        registerIntegrationListeners();
    }

    private void unregisterListener(Listener listener) {
        if (listener != null) {
            HandlerList.unregisterAll(listener);
        }
    }

    public static RpgServerPlugin getInstance() {
        return instance;
    }

    public PluginConfig getPluginConfig() {
        return pluginConfig;
    }

    public VaultHook getVaultHook() {
        return vaultHook;
    }

    public CivsHook getCivsHook() {
        return civsHook;
    }

    public AuraSkillsHook getAuraSkillsHook() {
        return auraSkillsHook;
    }

    public ChestShopHook getChestShopHook() {
        return chestShopHook;
    }

    public CivsCustomMobHook getCivsCustomMobHook() {
        return civsCustomMobHook;
    }

    public EssentialsHook getEssentialsHook() {
        return essentialsHook;
    }

    public PlaceholderHook getPlaceholderHook() {
        return placeholderHook;
    }

    public LuckPermsHook getLuckPermsHook() {
        return luckPermsHook;
    }

    public VeinMinerHook getVeinMinerHook() {
        return veinMinerHook;
    }

    public ProfileManager getProfileManager() {
        return profileManager;
    }

    public QuestManager getQuestManager() {
        return questManager;
    }

    public VillageWorkService getVillageWorkService() {
        return villageWorkService;
    }

    /** Null while the plugin is starting. */
    public QaRecorder getQaRecorder() {
        return qaRecorder;
    }

    public PlayerHubService getPlayerHubService() {
        return playerHubService;
    }

    public QuestFeedbackService getQuestFeedbackService() {
        return questFeedbackService;
    }

    public ComposedHudService getComposedHudService() {
        return composedHudService;
    }

    public SkillTreeManager getSkillTreeManager() {
        return skillTreeManager;
    }

    public MessageUtil getMessageUtil() {
        return messageUtil;
    }

    public DiscoveryService getDiscoveryService() {
        return discoveryService;
    }

    public MinecraftPoiService getMinecraftPoiService() {
        return minecraftPoiService;
    }

    public DiscoveryRegistry getDiscoveryRegistry() {
        return discoveryRegistry;
    }

    public HuntSpawnService getHuntSpawnService() {
        return huntSpawnService;
    }

    public RebirthService getRebirthService() {
        return rebirthService;
    }

    public PathTraitService getPathTraitService() {
        return pathTraitService;
    }

    public WildVillageService getWildVillageService() {
        return wildVillageService;
    }

    public SeasonService getSeasonService() {
        return seasonService;
    }

    /** Where short messages go, since the action bar is taken by the hearts. */
    public HudMessageService getHudMessageService() {
        return hudMessageService;
    }

    public HeartStackService getHeartStackService() {
        return heartStackService;
    }

    public ObraService getObraService() {
        return obraService;
    }

    public PortalService getPortalService() {
        return portalService;
    }

    public MonsterZones getMonsterZones() {
        return monsterZones;
    }

    public WorldEventService getWorldEventService() {
        return worldEventService;
    }

    public AbandonmentService getAbandonmentService() {
        return abandonmentService;
    }

    public PvpToggleService getPvpToggleService() {
        return pvpToggleService;
    }

    public FoodService getFoodService() {
        return foodService;
    }

    public LootTableService getLootTableService() {
        return lootTableService;
    }

    public CivsDesigner getCivsDesigner() {
        return civsDesigner;
    }

    public LightModeService getLightModeService() {
        return lightModeService;
    }

    public TavernMusicService getTavernMusicService() {
        return tavernMusicService;
    }

    public VillageStorageService getVillageStorageService() {
        return villageStorageService;
    }
}
