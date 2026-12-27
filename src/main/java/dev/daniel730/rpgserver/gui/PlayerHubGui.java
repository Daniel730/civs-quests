package dev.daniel730.rpgserver.gui;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.config.PluginConfig;
import dev.daniel730.rpgserver.discovery.MinecraftPoiService;
import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.obra.ObraService;
import dev.daniel730.rpgserver.profile.PlayerProfile;
import dev.daniel730.rpgserver.perk.PerkDefinition;
import dev.daniel730.rpgserver.progression.SkillTreeManager;
import dev.daniel730.rpgserver.quest.Quest;
import dev.daniel730.rpgserver.quest.QuestManager;
import dev.daniel730.rpgserver.quest.QuestSchedule;
import dev.daniel730.rpgserver.storage.VillageWorkService;
import dev.daniel730.rpgserver.util.ArchetypeUtil;
import dev.daniel730.rpgserver.util.MessageUtil;
import dev.daniel730.rpgserver.tracker.WaypointTrackerService;
import dev.daniel730.rpgserver.util.ProgressBarUtil;
import dev.daniel730.rpgserver.village.VillageTask;
import dev.daniel730.rpgserver.village.VillageTasks;
import dev.daniel730.rpgserver.world.NewcomerService;
import dev.daniel730.rpgserver.world.PortalService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public final class PlayerHubGui {

    private static final int INVENTORY_SIZE = 54;
    private static final int CONTENT_START = 9;
    private static final int CONTENT_END = 44;
    static final int[] QUEST_TREE_SLOTS = {11, 20, 29, 38};
    static final int[] INICIO_SLOTS = {13, 19, 21, 23, 25, 29, 31, 33};
    static final int[] CIVS_SLOTS = {10, 12, 13, 14, 16, 19, 21, 23, 25, 28, 29, 30, 31, 32, 33, 34, 38, 39, 40, 41, 42, 43};
    static final int[] RPG_SLOTS = {11, 13, 15, 20, 22, 24, 31};
    static final int[] CONFIG_SLOTS = {11, 13, 15, 16, 20, 22, 24, 29, 31, 33};
    static final int[] TASK_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34};
    static final int[] TASK_NAV_SLOTS = {37, 40, 43};
    static final int[] INNER_QUEST_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
    private static final int QUEST_PREVIEW_LIMIT = 5;

    private PlayerHubGui() {
    }

    public static void open(RpgServerPlugin plugin, Player player, PlayerHubHolder holder) {
        GuiMotion.cancel(holder);
        Inventory inventory = Bukkit.createInventory(holder, INVENTORY_SIZE,
                plugin.getMessageUtil().parse(plugin.getPluginConfig().getHubTitle()));
        holder.setInventory(inventory);
        boolean reduced = GuiMotion.reducedMotion(plugin);
        if (!reduced) {
            GuiMotion.skeleton(inventory, GuiMotion.slotRange(CONTENT_START, CONTENT_END));
        }
        player.openInventory(inventory);
        // First open may use a short HUB stagger; tab switches use INSTANT (Emil frequency).
        render(plugin, player, holder, GuiMotion.MotionProfile.HUB);
    }

    /** Tab switches / re-renders — always INSTANT (high frequency). */
    public static void render(RpgServerPlugin plugin, Player player, PlayerHubHolder holder) {
        render(plugin, player, holder, GuiMotion.MotionProfile.INSTANT);
    }

    public static void render(RpgServerPlugin plugin, Player player, PlayerHubHolder holder,
                              GuiMotion.MotionProfile profile) {
        GuiMotion.cancel(holder);
        PlayerProfile profileData = plugin.getProfileManager().getOrCreate(player);
        MessageUtil messages = plugin.getMessageUtil();
        PluginConfig config = plugin.getPluginConfig();
        Inventory inventory = holder.getInventory();
        boolean reduced = GuiMotion.reducedMotion(plugin);
        GuiMotion.MotionProfile effective = GuiMotion.effectiveProfile(profile, reduced);

        inventory.clear();
        holder.clearActions();
        if (holder.getVillageTasks() == null || holder.getActiveTab() == PlayerHubHolder.HubTab.AVISOS
                && holder.getScreen() == PlayerHubHolder.HubScreen.TAB) {
            holder.setVillageTasks(VillageTasks.of(plugin, player));
        }

        fillBorder(inventory, profileData.getArchetype());
        renderTabs(holder, messages, config);
        renderFooter(plugin, holder, messages, config);

        List<GuiMotion.SlotItem> content = new ArrayList<>();
        switch (holder.getScreen()) {
            case PATH_PICKER -> renderPathPickerTab(plugin, player, profileData, holder, messages, config, content);
            case PATH_DETAIL -> renderPathDetailView(plugin, player, profileData, holder, messages, config, content);
            case QUEST_TREE -> renderQuestTreeView(plugin, player, profileData, holder, messages, config, content);
            case TELEPORTS -> renderTeleportsView(plugin, player, holder, messages, content);
            case BUILDINGS -> renderBuildingsView(plugin, player, holder, messages, content);
            case POIS -> renderPoisView(plugin, player, profileData, holder, messages, content);
            case TOWN_ECONOMY -> renderTownEconomyView(plugin, player, holder, messages, content);
            case TAB -> renderActiveTab(plugin, player, profileData, holder, messages, config, content);
        }

        if (effective != GuiMotion.MotionProfile.INSTANT && !content.isEmpty()) {
            GuiMotion.skeleton(inventory, GuiMotion.slotRange(CONTENT_START, CONTENT_END));
        }
        GuiMotion.enter(plugin, holder, inventory, content, effective, false);
    }

    private static void renderActiveTab(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                        PlayerHubHolder holder, MessageUtil messages, PluginConfig config,
                                        List<GuiMotion.SlotItem> content) {
        switch (holder.getActiveTab()) {
            case INICIO -> renderInicioTab(plugin, player, profile, holder, messages, config, content);
            case CIVS -> renderCivsTab(plugin, player, holder, messages, config, content);
            case AVISOS -> renderTasksTab(holder, messages, content);
            case RPG -> renderRpgTab(plugin, player, profile, holder, messages, config, content);
            case CONFIG -> renderConfigTab(plugin, player, profile, holder, messages, config, content);
            case QUESTS -> renderQuestsTab(plugin, player, profile, holder, messages, config, content);
        }
    }

    private static void renderTabs(PlayerHubHolder holder, MessageUtil messages, PluginConfig config) {
        for (PlayerHubHolder.HubTab tab : PlayerHubHolder.HubTab.values()) {
            int slot = tab.getTabSlot();
            boolean active = tab == holder.getActiveTab() && holder.getScreen() == PlayerHubHolder.HubScreen.TAB;
            inventorySet(holder, slot, createTabItem(messages, config, tab, active, holder.getVillageTasks().size()));
            if (!active) {
                holder.mapAction(slot, PlayerHubHolder.HubClick.tab(tab));
            }
        }
    }

    private static void renderFooter(RpgServerPlugin plugin, PlayerHubHolder holder,
                                     MessageUtil messages, PluginConfig config) {
        holder.mapAction(PlayerHubHolder.FOOTER_REFRESH_SLOT, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.REFRESH));
        inventorySet(holder, PlayerHubHolder.FOOTER_REFRESH_SLOT,
                actionItem(Material.SPECTRAL_ARROW, messages.parse(config.getHubFooterRefresh()), true));

        if (holder.canGoBack()) {
            holder.mapAction(PlayerHubHolder.FOOTER_BACK_SLOT, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.BACK));
            inventorySet(holder, PlayerHubHolder.FOOTER_BACK_SLOT,
                    actionItem(Material.ARROW, messages.parse(config.getHubFooterBack()), true));
        } else {
            inventorySet(holder, PlayerHubHolder.FOOTER_BACK_SLOT,
                    infoItem(Material.GRAY_STAINED_GLASS_PANE, Component.empty(), List.of()));
        }

        holder.mapAction(PlayerHubHolder.FOOTER_TRACK_SLOT,
                PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.TRACK_NEXT));
        inventorySet(holder, PlayerHubHolder.FOOTER_TRACK_SLOT,
                actionItem(Material.COMPASS, messages.parse(config.getHubFooterTrack()), true));

        holder.mapAction(PlayerHubHolder.FOOTER_SYNC_SLOT, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.SYNC));
        inventorySet(holder, PlayerHubHolder.FOOTER_SYNC_SLOT,
                actionItem(Material.REPEATER, messages.parse(config.getHubFooterSync()), true));

        holder.mapAction(PlayerHubHolder.FOOTER_CLOSE_SLOT, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.CLOSE));
        inventorySet(holder, PlayerHubHolder.FOOTER_CLOSE_SLOT,
                actionItem(Material.BARRIER, messages.parse(config.getHubFooterClose()), false));
    }

    private static void renderInicioTab(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                        PlayerHubHolder holder, MessageUtil messages, PluginConfig config,
                                        List<GuiMotion.SlotItem> content) {
        QuestManager questManager = plugin.getQuestManager();

        inventorySet(holder, content, 13, createProfileItem(plugin, player, profile, messages, config, questManager));

        holder.mapAction(19, PlayerHubHolder.HubClick.command("obra"));
        inventorySet(holder, content, 19, actionItem(Material.BELL,
                messages.parse("<gold><bold>Obras da Vila</bold></gold>"),
                List.of(messages.parse("<gray>Edifícios coletivos, anéis e entregas.</gray>"),
                        messages.parse("<yellow>▶ Abrir /obra</yellow>")), true));

        holder.mapAction(21, PlayerHubHolder.HubClick.subview(PlayerHubHolder.HubScreen.PATH_PICKER));
        inventorySet(holder, content, 21, actionItem(Material.MAP,
                messages.parse(config.getHubInicioChoosePath()),
                List.of(messages.parse(config.getHubInicioChoosePathLore())), true));

        Optional<Quest> next = questManager.findNextAvailableQuest(player, profile);
        if (next.isEmpty() && profile.getArchetype() == null) {
            next = questManager.getPathQuests(player, profile).stream().findFirst();
        }
        if (next.isPresent()) {
            Quest quest = next.get();
            holder.mapAction(23, PlayerHubHolder.HubClick.trackQuest(quest.getId()));
            inventorySet(holder, content, 23, actionItem(Material.COMPASS,
                    messages.parse(config.getHubInicioNextQuest()),
                    List.of(messages.parse(config.getHubInicioNextQuestLore()
                            .replace("{quest}", quest.getName()))), true));
        } else {
            inventorySet(holder, content, 23, infoItem(Material.GRAY_DYE,
                    messages.parse(config.getHubInicioNoQuest()),
                    List.of(messages.parse("<dark_gray>Nenhuma missão pendente.</dark_gray>"))));
        }

        holder.mapAction(25, PlayerHubHolder.HubClick.subview(PlayerHubHolder.HubScreen.TELEPORTS));
        inventorySet(holder, content, 25, actionItem(Material.ENDER_PEARL,
                messages.parse(config.getHubCivsLocationsTitle()),
                List.of(messages.parse("<gray>Lobby, vilas, warps, obras e portos Civs.</gray>"),
                        messages.parse("<yellow>▶ Abrir Locais e Teleportes</yellow>")), true));

        holder.mapAction(29, PlayerHubHolder.HubClick.command("obra modelos"));
        inventorySet(holder, content, 29, actionItem(Material.WRITABLE_BOOK,
                messages.parse("<aqua><bold>Construções Prontas</bold></aqua>"),
                List.of(messages.parse("<gray>Modelos prontos do Civs e obras pequenas.</gray>"),
                        messages.parse("<yellow>▶ Abrir /obra modelos</yellow>")), true));

        Quest tracked = questManager.findTrackedQuest(profile);
        if (tracked != null) {
            QuestManager.QuestProgress progress = questManager.getQuestProgress(profile, tracked);
            inventorySet(holder, content, 31, createProgressItem(messages, tracked, progress));
        } else {
            holder.mapAction(31, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.OPEN_JOURNAL));
            inventorySet(holder, content, 31, actionItem(Material.BOOK,
                    messages.parse(config.getHubRpgJournalTitle()),
                    List.of(messages.parse(config.getHubRpgJournalLore())), true));
        }

        boolean musicOn = plugin.getTavernMusicService() != null
                && !plugin.getTavernMusicService().isMuted(player.getUniqueId());
        holder.mapAction(33, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.TOGGLE_MUSIC));
        inventorySet(holder, content, 33, actionItem(Material.JUKEBOX,
                messages.parse("<light_purple><bold>Música da Taverna</bold></light_purple>"),
                List.of(messages.parse("<gray>Estado:</gray> " + (musicOn ? "<green>Ligada</green>" : "<red>Desligada</red>")),
                        messages.parse("<yellow>▶ Clique para alternar</yellow>")), musicOn));
    }

    private static void renderPathPickerTab(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                            PlayerHubHolder holder, MessageUtil messages, PluginConfig config,
                                            List<GuiMotion.SlotItem> content) {
        QuestManager questManager = plugin.getQuestManager();
        inventorySet(holder, content, 4, infoItem(Material.MAP,
                messages.parse("<gold><bold>Escolha seu Caminho</bold></gold>"),
                List.of(messages.parse("<gray>Clique para ver detalhes antes de aceitar.</gray>"))));

        List<Quest> paths = questManager.getPathQuests(player, profile);
        int[] slots = {20, 22, 24};
        Material[] icons = {Material.IRON_SWORD, Material.EMERALD, Material.BRICKS};
        for (int i = 0; i < paths.size() && i < slots.length; i++) {
            Quest path = paths.get(i);
            int slot = slots[i];
            holder.mapAction(slot, PlayerHubHolder.HubClick.openPathDetail(path.getId()));
            inventorySet(holder, content, slot, createPathHead(messages, path, icons[i]));
        }

        if (profile.getArchetype() != null && !profile.getArchetype().isBlank()) {
            inventorySet(holder, content, 31, infoItem(ArchetypeUtil.glassPane(profile.getArchetype()),
                    messages.parse("<gray>Caminho atual:</gray> "
                            + ArchetypeUtil.coloredDisplayName(profile.getArchetype())),
                    List.of(messages.parse("<dark_gray>Outros caminhos ficam bloqueados.</dark_gray>"))));
        }
    }

    private static void renderPathDetailView(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                             PlayerHubHolder holder, MessageUtil messages, PluginConfig config,
                                             List<GuiMotion.SlotItem> content) {
        QuestManager questManager = plugin.getQuestManager();
        String questId = holder.getSelectedPathQuestId();
        Quest path = questId == null ? null : questManager.getQuest(questId);
        if (path == null) {
            inventorySet(holder, content, 22, infoItem(Material.BARRIER,
                    messages.parse("<red>Caminho inválido</red>"),
                    List.of(messages.parse("<gray>Volte e escolha novamente.</gray>"))));
            return;
        }

        String archetype = path.getArchetype();
        inventorySet(holder, content, 4, infoItem(ArchetypeUtil.glassPane(archetype),
                messages.parse(ArchetypeUtil.coloredDisplayName(archetype) + " — <white>" + path.getName() + "</white>"),
                List.of(messages.parse("<gray>" + empty(path.getDescription()) + "</gray>"))));

        PluginConfig.PathTraitConfig trait = config.getPathTrait(archetype);
        List<Component> traitLore = new ArrayList<>();
        if (trait != null) {
            traitLore.add(messages.parse("<green>Buff:</green> <white>" + formatTrait(trait.buffStat(), trait.buffValue()) + "</white>"));
            traitLore.add(messages.parse("<red>Debuff:</red> <white>" + formatTrait(trait.debuffStat(), trait.debuffValue()) + "</white>"));
        } else {
            for (PerkDefinition perk : plugin.getSkillTreeManager().getPerksForBranch(archetype, "")) {
                traitLore.add(messages.parse("<green>" + perk.getName() + ":</green> <white>"
                        + perk.getDescription() + "</white>"));
            }
        }
        inventorySet(holder, content, 20, infoItem(Material.GOLDEN_APPLE,
                messages.parse(trait != null ? "<gold>Traços do Caminho</gold>" : "<gold>Poderes do Caminho</gold>"), traitLore));

        List<Quest> chain = questManager.getArchetypeStoryQuests(player, profile, archetype);
        List<Component> chainLore = new ArrayList<>();
        int shown = 0;
        for (Quest quest : chain) {
            if (shown >= QUEST_PREVIEW_LIMIT) {
                break;
            }
            chainLore.add(messages.parse("<gray>•</gray> <white>" + quest.getName() + "</white>"));
            shown++;
        }
        if (chainLore.isEmpty()) {
            chainLore.add(messages.parse("<gray>• " + path.getName() + "</gray>"));
        }
        inventorySet(holder, content, 24, infoItem(Material.WRITABLE_BOOK,
                messages.parse("<aqua>Cadeia de Missões</aqua>"), chainLore));

        holder.mapAction(31, PlayerHubHolder.HubClick.acceptPath(path.getId()));
        inventorySet(holder, content, 31, actionItem(Material.LIME_CONCRETE,
                messages.parse("<green><bold>Aceitar Caminho</bold></green>"),
                List.of(messages.parse("<gray>Inicia a missão de entrada e trava outros caminhos.</gray>")), true));
    }

    private static String formatTrait(String stat, double value) {
        if (stat == null || stat.isBlank()) {
            return "—";
        }
        String sign = value >= 0 ? "+" : "";
        return stat + " " + sign + value;
    }

    private static String empty(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    private static void renderQuestTreeView(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                            PlayerHubHolder holder, MessageUtil messages, PluginConfig config,
                                            List<GuiMotion.SlotItem> content) {
        QuestManager questManager = plugin.getQuestManager();
        String archetype = profile.getArchetype();
        inventorySet(holder, content, 4, infoItem(Material.OAK_SAPLING,
                messages.parse(config.getHubRpgQuestTreeTitle()),
                List.of(messages.parse(config.getHubRpgQuestTreeLore()))));

        if (archetype == null || archetype.isBlank()) {
            inventorySet(holder, content, 22, infoItem(Material.BARRIER,
                    messages.parse("<red>Escolha um caminho primeiro</red>"),
                    List.of(messages.parse("<gray>Use Início → Escolher Caminho.</gray>"))));
            return;
        }

        List<Quest> chain = questManager.getArchetypeStoryQuests(player, profile, archetype);
        int slotIndex = 0;
        for (Quest quest : chain) {
            if (slotIndex >= QUEST_TREE_SLOTS.length) {
                break;
            }
            int slot = QUEST_TREE_SLOTS[slotIndex++];
            QuestManager.QuestStatus status = questManager.getQuestStatus(player, profile, quest);
            boolean tracked = quest.getId().equals(profile.getTrackedQuestId());
            inventorySet(holder, content, slot, createQuestTreeNode(plugin, player, profile, quest, status, tracked));
            mapQuestNodeAction(holder, slot, quest, status, tracked);
        }
    }

    private static void renderCivsTab(RpgServerPlugin plugin, Player player, PlayerHubHolder holder,
                                      MessageUtil messages, PluginConfig config,
                                      List<GuiMotion.SlotItem> content) {
        // Row 1: Obras & Vila
        placeCommandAction(holder, content, 10, Material.BELL,
                "<gold><bold>Obras da Vila</bold></gold>",
                "<gray>Edifícios coletivos, anéis e entregas.</gray>", "obra");
        placeCommandAction(holder, content, 12, Material.WRITABLE_BOOK,
                "<aqua><bold>Construções Prontas</bold></aqua>",
                "<gray>Modelos do Civs com estilo e paleta.</gray>", "obra modelos");
        String seasonLabel = plugin.getSeasonService() != null && plugin.getSeasonService().isEnabled()
                ? plugin.getSeasonService().current().displayName()
                : "Desativada";
        placeCommandAction(holder, content, 13, Material.SUNFLOWER,
                "<gold><bold>Mundo Vivo (/mundo)</bold></gold>",
                "<gray>Estação atual: <white>" + seasonLabel + "</white>. Eventos e vilas.</gray>", "mundo");
        placeCommandAction(holder, content, 14, Material.LANTERN,
                "<green><bold>Obras Pequenas</bold></green>",
                "<gray>Casas de moradores, hortas e praças.</gray>", "obra pequenas");
        placeCommandAction(holder, content, 16, Material.DIRT_PATH,
                "<yellow><bold>Caminhos da Vila</bold></yellow>",
                "<gray>Liga sua posição à estrada/vila próxima.</gray>", "obra caminhos conectar");

        // Row 2: Civs
        boolean civs = plugin.getCivsHook().isEnabled();
        if (civs) {
            placeCivsMenuAction(holder, content, 19, Material.GOLDEN_HELMET, config.getHubCivsTownTitle(),
                    config.getHubCivsTownLore(), "main");
            placeCivsMenuAction(holder, content, 21, Material.EMERALD, "<green><bold>Loja de Plantas</bold></green>",
                    "<gray>Compre plantas de construções no Civs.</gray>", "shop?sort=category");
            placeCivsMenuAction(holder, content, 23, Material.BLUE_BED, config.getHubCivsTownInfoTitle(),
                    config.getHubCivsTownInfoLore(), "select-town");
            holder.mapAction(25, PlayerHubHolder.HubClick.subview(PlayerHubHolder.HubScreen.BUILDINGS));
            inventorySet(holder, content, 25, actionItem(Material.BRICKS,
                    messages.parse("<gold><bold>Construções da Vila</bold></gold>"),
                    List.of(messages.parse("<gray>Filtre por farms, lojas, casas ou paradas</gray>"),
                            messages.parse("<gray>e rastreie qualquer uma com partículas.</gray>"),
                            messages.parse("<yellow>▶ Clique para abrir</yellow>")), true));

            // Row 3: Serviços
            holder.mapAction(28, PlayerHubHolder.HubClick.subview(PlayerHubHolder.HubScreen.TELEPORTS));
            inventorySet(holder, content, 28, actionItem(Material.ENDER_PEARL,
                    messages.parse(config.getHubCivsLocationsTitle()),
                    List.of(messages.parse("<gray>Lobby, vilas, warps, obras e portos Civs.</gray>"),
                            messages.parse("<yellow>▶ Abrir Locais e Teleportes</yellow>")), true));
            placeCommandAction(holder, content, 29, Material.ANVIL,
                    "<gold><bold>Forja da Vila</bold></gold>",
                    "<gray>Equipamentos e melhorias (/obra forja).</gray>", "obra forja");
            placeCivsMenuAction(holder, content, 30, Material.ENCHANTING_TABLE, config.getHubCivsSpellsTitle(),
                    config.getHubCivsSpellsLore(), "class");
            placeCommandAction(holder, content, 31, Material.WHEAT,
                    "<yellow><bold>Suprimentos</bold></yellow>",
                    "<gray>Mantimentos da vila (/obra suprimentos).</gray>", "obra suprimentos");
            placeCivsMenuAction(holder, content, 32, Material.GOLD_INGOT, config.getHubCivsAuctionTitle(),
                    config.getHubCivsAuctionLore(), "auction-browse");
        } else {
            inventorySet(holder, content, 22, infoItem(Material.BARRIER,
                    messages.parse("<red>Civs indisponível</red>"),
                    List.of(messages.parse("<gray>Integração Civs desligada ou plugin ausente.</gray>"))));
        }

        // Slot 33 (slot 44 is part of the right border glass pane)
        holder.mapAction(33, PlayerHubHolder.HubClick.subview(PlayerHubHolder.HubScreen.TOWN_ECONOMY));
        inventorySet(holder, content, 33, createTownProfitShortcut(plugin, player, messages));

        int crateCount = plugin.getCivsDesigner() != null ? plugin.getCivsDesigner().crate(player) : 0;
        placeCommandAction(holder, content, 34, Material.CHEST,
                "<gold><bold>Caixa do Mestre</bold></gold>",
                crateCount > 0 ? "<yellow>" + crateCount + " itens guardados para receber.</yellow>"
                        : "<gray>Itens devolvidos de obras/terraformação.</gray>", "obra caixa");

        // Row 4: Gestão automática da vila
        placeCommandAction(holder, content, 38, Material.BARREL,
                "<gold><bold>Organizar Baús (/baus)</bold></gold>",
                "<gray>Separa e organiza os baús da vila automaticamente.</gray>", "baus");
        placeCommandAction(holder, content, 39, Material.CHEST_MINECART,
                "<gold><bold>Pegar do Armazém (/pegar)</bold></gold>",
                "<gray>Traz itens do armazém da vila direto para a mochila.</gray>", "pegar");
        if (civs) {
            placeCivsMenuAction(holder, content, 40, Material.MAP, "<aqua><bold>Minhas Plantas (/plantas)</bold></aqua>",
                    "<gray>Guarda suas plantas sem ocupar o inventário.</gray>", "blueprints");
        }
        placeCommandAction(holder, content, 41, Material.POPPY,
                "<light_purple><bold>Amigos (/amigos)</bold></light_purple>",
                "<gray>Amizade com os moradores, passeios e aventuras.</gray>", "amigos");
        placeCommandAction(holder, content, 42, Material.SCAFFOLDING,
                "<green><bold>Reorganizar Vila</bold></green>",
                "<gray>Move construções e abre espaço para grandes obras.</gray>", "obra reorganizar");
        placeCommandAction(holder, content, 43, Material.GOLDEN_SHOVEL,
                "<gold><bold>Pincel de Terreno</bold></gold>",
                "<gray>Nivele, suavize e crie rampas (/pincel).</gray>", "obra pincel");
    }

    /** What waits to be done in the player's villages; farms and towns say it here instead of in the chat. */
    private static void renderTasksTab(PlayerHubHolder holder, MessageUtil messages,
                                       List<GuiMotion.SlotItem> content) {
        List<VillageTask> tasks = holder.getVillageTasks();
        if (tasks.isEmpty()) {
            inventorySet(holder, content, 22, infoItem(Material.LIME_DYE,
                    messages.parse("<green><bold>Tudo em dia</bold></green>"),
                    List.of(messages.parse("<gray>Nada para fazer na sua vila agora.</gray>"))));
            return;
        }
        int pages = pages(tasks.size());
        int page = Math.clamp(holder.getTaskPage(), 0, pages - 1);
        holder.setTaskPage(page);
        int first = page * TASK_SLOTS.length;
        for (int i = 0; i < TASK_SLOTS.length && first + i < tasks.size(); i++) {
            VillageTask task = tasks.get(first + i);
            int slot = TASK_SLOTS[i];
            List<Component> lore = new ArrayList<>();
            lore.add(messages.parse(task.kind().label()));
            task.lines().forEach(line -> lore.add(line.colorIfAbsent(NamedTextColor.WHITE)));
            lore.add(Component.empty());
            if (task.open() != null) {
                holder.mapAction(slot, task.open());
                lore.add(messages.parse("<yellow>▶ Clique: " + task.opens() + "</yellow>"));
            }
            if (task.at() != null) {
                holder.mapTrack(slot, WaypointTrackerService.trackCommand(task.title(), task.at()));
                lore.add(messages.parse("<aqua>▶ Botão direito: rastrear</aqua>"));
            }
            lore.replaceAll(line -> line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            inventorySet(holder, content, slot, actionItem(taskIcon(task.icon()),
                    LegacyComponentSerializer.legacySection().deserialize(task.title())
                            .colorIfAbsent(NamedTextColor.WHITE)
                            .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE), lore, false));
        }
        inventorySet(holder, content, TASK_NAV_SLOTS[1], infoItem(Material.PAPER,
                messages.parse("<gold>" + tasks.size() + (tasks.size() == 1 ? " coisa" : " coisas")
                        + " para fazer</gold>"),
                pages == 1 ? List.of() : List.of(messages.parse("<gray>Página " + (page + 1) + " de " + pages
                        + "</gray>"))));
        if (page > 0) {
            holder.mapAction(TASK_NAV_SLOTS[0], PlayerHubHolder.HubClick.taskPage(page - 1));
            inventorySet(holder, content, TASK_NAV_SLOTS[0],
                    actionItem(Material.ARROW, messages.parse("<yellow>← Anteriores</yellow>"), false));
        }
        if (page < pages - 1) {
            holder.mapAction(TASK_NAV_SLOTS[2], PlayerHubHolder.HubClick.taskPage(page + 1));
            inventorySet(holder, content, TASK_NAV_SLOTS[2],
                    actionItem(Material.ARROW, messages.parse("<yellow>Próximos →</yellow>"), false));
        }
    }

    static int pages(int tasks) {
        return Math.max(1, Math.ceilDiv(tasks, TASK_SLOTS.length));
    }

    private static Material taskIcon(Material icon) {
        return icon != null && icon.isItem() && !icon.isAir() ? icon : Material.CHEST;
    }

    private static void renderTeleportsView(RpgServerPlugin plugin, Player player,
                                            PlayerHubHolder holder, MessageUtil messages,
                                            List<GuiMotion.SlotItem> content) {
        inventorySet(holder, content, 4, infoItem(Material.ENDER_PEARL,
                messages.parse("<aqua><bold>Locais e Teleportes</bold></aqua>"),
                List.of(messages.parse("<gray>Clique em um destino para viajar imediatamente.</gray>"))));

        int globalSlot = 10;
        int globalEnd = 16;
        java.util.Set<String> archNames = new java.util.HashSet<>();

        String lobbyRaw = plugin.getConfig().getString("newcomers.location", "");
        Location lobby = lobbyRaw.isBlank() ? null : NewcomerService.parsePoint(lobbyRaw);
        if (lobby != null && globalSlot <= globalEnd) {
            placeTeleportItem(holder, content, globalSlot++, Material.LANTERN, "Taverna dos Amigos",
                    "<gray>Lobby inicial do servidor</gray>", lobby, true, messages);
        }

        if (plugin.getPortalService() != null) {
            for (PortalService.Destination dest : plugin.getPortalService().destinations()) {
                if (globalSlot > globalEnd) {
                    break;
                }
                Location target = NewcomerService.parsePoint(dest.targetSpec());
                if (target != null) {
                    archNames.add(dest.name().toLowerCase(Locale.ROOT));
                    placeTeleportItem(holder, content, globalSlot++, Material.LODESTONE, dest.name(),
                            "<gray>Portal da Taverna</gray>", target, true, messages);
                }
            }
        }

        Location bed = player.getRespawnLocation(false); // checking the bed would load its chunk right now
        if (bed != null && globalSlot <= globalEnd) {
            placeTeleportItem(holder, content, globalSlot++, Material.RED_BED, "Cama / Respawn",
                    "<gray>Seu ponto de renascimento</gray>", bed, false, messages);
        }

        if (plugin.getCivsHook() != null && plugin.getCivsHook().isEnabled()) {
            for (CivsHook.TownSnapshot town : plugin.getCivsHook().listTowns()) {
                if (globalSlot > globalEnd) {
                    break;
                }
                if (!town.members().contains(player.getUniqueId())) {
                    continue;
                }
                if (archNames.contains(town.name().toLowerCase(Locale.ROOT))) {
                    continue;
                }
                Location center = town.center();
                if (center != null && center.getWorld() != null) {
                    placeTeleportItem(holder, content, globalSlot++, Material.BELL, "Vila: " + town.name(),
                            "<gray>Centro da sua vila</gray>", center, false, messages);
                }
            }
        }

        int warpSlot = 19;
        int warpEnd = 25;
        if (plugin.getEssentialsHook() != null && plugin.getEssentialsHook().isEnabled()) {
            for (String warp : plugin.getEssentialsHook().listWarps()) {
                if (warpSlot > warpEnd) {
                    break;
                }
                String label = formatWarpName(warp);
                holder.mapAction(warpSlot, PlayerHubHolder.HubClick.warp(warp));
                inventorySet(holder, content, warpSlot++, actionItem(Material.ENDER_EYE,
                        messages.parse("<light_purple><bold>" + label + "</bold></light_purple>"),
                        List.of(messages.parse("<gray>Warp do servidor</gray>"),
                                messages.parse("<yellow>▶ Clique para viajar</yellow>")), true));
            }
        }

        int workSlot = 28;
        int workEnd = 33;
        if (plugin.getObraService() != null) {
            for (ObraService.WorkPoint point : plugin.getObraService().teleportPoints(player)) {
                if (workSlot > workEnd) {
                    break;
                }
                String stages = "<gray>Etapas:</gray> <white>" + point.done() + "/" + point.total() + "</white>";
                placeTeleportItem(holder, content, workSlot++, point.icon(), point.name(), stages,
                        point.location(), false, messages);
            }
        }

        boolean hasCivsPort = plugin.getCivsHook() != null && plugin.getCivsHook().isEnabled();
        if (hasCivsPort) {
            holder.mapAction(34, PlayerHubHolder.HubClick.civsMenu("port"));
            inventorySet(holder, content, 34, actionItem(Material.OBSIDIAN,
                    messages.parse("<gold><bold>Portos do Civs</bold></gold>"),
                    List.of(messages.parse("<gray>Sala de Conselho, Prefeitura e outros.</gray>"),
                            messages.parse("<yellow>▶ Abrir menu do Civs</yellow>")), true));
        }

        if (globalSlot == 10 && warpSlot == 19 && workSlot == 28 && !hasCivsPort) {
            inventorySet(holder, content, 22, infoItem(Material.GRAY_DYE,
                    messages.parse("<gray>Nenhum destino disponível</gray>"),
                    List.of(messages.parse("<dark_gray>Portais, warps e obras aparecerão aqui.</dark_gray>"))));
        }
    }

    /** {@code exact}: somebody chose that very spot. Otherwise a floor is looked for there when the player travels. */
    private static void placeTeleportItem(PlayerHubHolder holder, List<GuiMotion.SlotItem> content,
                                          int slot, Material icon, String label, String subtitle,
                                          Location target, boolean exact, MessageUtil messages) {
        holder.mapAction(slot, PlayerHubHolder.HubClick.teleport(label));
        holder.mapTeleport(slot, target, exact);
        String coords = "<dark_gray>" + target.getWorld().getName() + " • "
                + target.getBlockX() + ", " + target.getBlockY() + ", " + target.getBlockZ() + "</dark_gray>";
        inventorySet(holder, content, slot, actionItem(icon != null ? icon : Material.COMPASS,
                messages.parse("<aqua><bold>" + label + "</bold></aqua>"),
                List.of(messages.parse(subtitle),
                        messages.parse(coords),
                        messages.parse("<yellow>▶ Clique para viajar</yellow>")), true));
    }

    private static String formatWarpName(String warp) {
        if (warp == null || warp.isBlank()) {
            return "Warp";
        }
        String spaced = warp.replace('_', ' ').replace('-', ' ').trim();
        return Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    private static ItemStack createTownProfitShortcut(RpgServerPlugin plugin, Player player, MessageUtil messages) {
        List<Component> lore = new ArrayList<>();
        String townName = resolvePlayerTown(plugin, player);
        VillageWorkService.TownReport rep = townName != null && plugin.getVillageWorkService() != null
                ? plugin.getVillageWorkService().report(townName)
                : null;
        if (rep != null) {
            lore.add(messages.parse("<gray>Vila:</gray> <white>" + rep.town() + "</white>"));
            lore.add(messages.parse("<gray>Hoje:</gray> <gold>" + formatCoins(rep.coinsToday())
                    + "</gold><dark_gray>/" + formatCoins(rep.coinsCapToday()) + " moedas</dark_gray>"));
            lore.add(messages.parse("<gray>Dividendos:</gray> "
                    + (rep.pendingDividend() >= 1.0
                    ? "<green>" + formatCoins(rep.pendingDividend()) + " moedas</green>"
                    : "<gray>" + formatCoins(rep.pendingDividend()) + " moedas</gray>")));
        } else {
            lore.add(messages.parse("<gray>Produção diária, bônus de obras</gray>"));
            lore.add(messages.parse("<gray>e dividendos dos moradores.</gray>"));
        }
        lore.add(Component.empty());
        lore.add(messages.parse("<yellow>▶ Ver produção e resgatar</yellow>"));
        return actionItem(Material.GOLD_BLOCK, messages.parse("<gold><bold>Lucro da Vila</bold></gold>"), lore, true);
    }

    private static void renderTownEconomyView(RpgServerPlugin plugin, Player player, PlayerHubHolder holder,
                                              MessageUtil messages, List<GuiMotion.SlotItem> content) {
        String townName = resolvePlayerTown(plugin, player);
        if (townName == null) {
            inventorySet(holder, content, 22, infoItem(Material.BARRIER,
                    messages.parse("<red><bold>Você não está em uma vila</bold></red>"),
                    List.of(messages.parse("<gray>Entre ou participe de uma vila no Civs</gray>"),
                            messages.parse("<gray>para ver a produção e resgatar dividendos.</gray>"))));
            return;
        }
        VillageWorkService workService = plugin.getVillageWorkService();
        if (workService == null) {
            inventorySet(holder, content, 22, infoItem(Material.BARRIER,
                    messages.parse("<red><bold>Economia da vila indisponível</bold></red>"),
                    List.of(messages.parse("<gray>O serviço de trabalho dos moradores está desligado.</gray>"))));
            return;
        }
        VillageWorkService.TownReport rep = workService.report(townName);
        if (rep == null) {
            inventorySet(holder, content, 22, infoItem(Material.BARRIER,
                    messages.parse("<red><bold>Sem dados para " + townName + "</bold></red>"),
                    List.of(messages.parse("<gray>Não foi possível carregar o relatório desta vila.</gray>"))));
            return;
        }

        ObraService.TownBonuses bonuses = plugin.getObraService() != null
                ? plugin.getObraService().townBonuses(townName)
                : null;

        // Slot 4: Título da vila + nível do trabalho
        List<Component> headerLore = new ArrayList<>();
        headerLore.add(messages.parse("<gray>Nível " + rep.level() + " — </gray><yellow>" + rep.levelName() + "</yellow>"));
        headerLore.add(messages.parse("<gray>Moradores:</gray> <white>" + rep.workers() + "/" + rep.residents() + " trabalhando</white>"));
        headerLore.add(messages.parse("<gray>Viagens feitas:</gray> <white>" + rep.trips() + "</white>"));
        if (!rep.hasWarehouse()) {
            headerLore.add(messages.parse("<red>▲ Sem armazém na vila</red>"));
        }
        inventorySet(holder, content, 4, infoItem(Material.GOLD_BLOCK,
                messages.parse("<gold><bold>" + rep.town() + "</bold></gold>"), headerLore));

        // Slot 19: Produção Hoje
        inventorySet(holder, content, 19, infoItem(Material.WHEAT,
                messages.parse("<yellow><bold>Produção Hoje</bold></yellow>"),
                List.of(
                        messages.parse("<gray>Colhidos:</gray> <white>" + rep.harvestedToday() + "</white>"),
                        messages.parse("<gray>Levados às construções:</gray> <white>" + rep.suppliedToday() + "</white>"),
                        messages.parse("<gray>Vendas:</gray> <gold>" + formatCoins(rep.salesToday()) + " moedas</gold>"),
                        messages.parse("<gray>Teto diário:</gray> <gold>" + formatCoins(rep.coinsToday())
                                + "</gold><dark_gray>/" + formatCoins(rep.coinsCapToday()) + " moedas</dark_gray>"),
                        messages.parse("<gray>Status:</gray> " + (rep.residents() == 0
                                ? "<yellow>Sem moradores</yellow>"
                                : rep.idle() ? "<red>Ocioso</red>" : "<green>Ativo</green>"))
                )));

        // Slot 21: Bônus das Obras Grandes
        double incomeMult = bonuses != null ? bonuses.incomeMultiplier() : rep.incomeMultiplier();
        double saleMult = bonuses != null ? bonuses.saleMultiplier() : rep.saleMultiplier();
        long incomeBonusPct = Math.round((incomeMult - 1.0) * 100.0);
        long saleBonusPct = Math.round((saleMult - 1.0) * 100.0);
        List<Component> bonusLore = new ArrayList<>();
        bonusLore.add(messages.parse("<gray>Produção:</gray> <green>+" + incomeBonusPct + "%</green>"));
        bonusLore.add(messages.parse("<gray>Venda:</gray> <green>+" + saleBonusPct + "%</green>"));
        if (bonuses != null) {
            bonusLore.add(messages.parse("<gray>Obras concluídas:</gray> <white>" + bonuses.completedWorks()
                    + " (níveis: " + bonuses.totalLevels() + ")</white>"));
            bonusLore.add(Component.empty());
            bonusLore.add(messages.parse(bonusCheck(bonuses.hasCastle(), "Castelo")));
            bonusLore.add(messages.parse(bonusCheck(bonuses.hasMarket(), "Mercado")));
            bonusLore.add(messages.parse(bonusCheck(bonuses.hasKitchen(), "Cozinha")));
            bonusLore.add(messages.parse(bonusCheck(bonuses.hasDojo(), "Dojo")));
            bonusLore.add(messages.parse(bonusCheck(bonuses.hasWall(), "Muralha")));
        }
        inventorySet(holder, content, 21, infoItem(Material.BEACON,
                messages.parse("<aqua><bold>Bônus das Obras Grandes</bold></aqua>"), bonusLore));

        // Slot 23: Botão Resgatar Dividendos
        boolean isOwner = plugin.getCivsHook().isTownOwner(player, townName) || player.hasPermission("rpg.admin");
        boolean hasDividend = rep.pendingDividend() >= 0.01;
        boolean canClaim = isOwner && hasDividend;
        if (isOwner) {
            holder.mapAction(23, PlayerHubHolder.HubClick.claimTownDividend(townName));
        }
        inventorySet(holder, content, 23, actionItem(
                canClaim ? Material.LIME_CONCRETE : Material.LIGHT_GRAY_CONCRETE,
                messages.parse((canClaim ? "<green>" : "<gray>") + "<bold>Resgatar Dividendos</bold>"
                        + (canClaim ? "</green>" : "</gray>")),
                List.of(
                        messages.parse("<gray>Disponível:</gray> " + (hasDividend ? "<gold>" : "<white>")
                                + formatCoins(rep.pendingDividend()) + " moedas" + (hasDividend ? "</gold>" : "</white>")),
                        Component.empty(),
                        messages.parse(!isOwner
                                ? "<dark_gray>Apenas o dono da vila pode resgatar</dark_gray>"
                                : canClaim
                                ? "<yellow>▶ Clique para resgatar</yellow>"
                                : "<dark_gray>Sem dividendos disponíveis no momento</dark_gray>")
                ), canClaim));

        // Slot 25: Botão Ligar/Desligar Trabalho
        if (isOwner) {
            holder.mapAction(25, PlayerHubHolder.HubClick.toggleTownWork(townName));
        }
        inventorySet(holder, content, 25, actionItem(
                rep.on() ? Material.REDSTONE_TORCH : Material.LEVER,
                messages.parse("<gold><bold>Trabalho dos Moradores</bold></gold>"),
                List.of(
                        messages.parse("<gray>Estado:</gray> " + (rep.on() ? "<green>Ligado</green>" : "<red>Desligado</red>")),
                        messages.parse("<gray>Colhem, abastecem e vendem</gray>"),
                        messages.parse("<gray>o excedente automaticamente.</gray>"),
                        Component.empty(),
                        messages.parse(isOwner
                                ? "<yellow>▶ Clique para " + (rep.on() ? "desligar" : "ligar") + "</yellow>"
                                : "<dark_gray>Apenas o dono pode ligar ou desligar</dark_gray>")
                ), rep.on()));

        // Slot 29: Botão Contratos & Caravana
        holder.mapAction(29, PlayerHubHolder.HubClick.command("obra contratos"));
        inventorySet(holder, content, 29, actionItem(Material.WRITABLE_BOOK,
                messages.parse("<yellow><bold>Contratos & Caravana</bold></yellow>"),
                List.of(
                        messages.parse("<gray>Entregas semanais em lote direto dos</gray>"),
                        messages.parse("<gray>seus baús e caravana entre vilas.</gray>"),
                        Component.empty(),
                        messages.parse("<yellow>▶ Abrir /obra contratos</yellow>")
                ), true));

        // Slot 31: Botão Ver Construções
        holder.mapAction(31, PlayerHubHolder.HubClick.subview(PlayerHubHolder.HubScreen.BUILDINGS));
        inventorySet(holder, content, 31, actionItem(Material.BRICKS,
                messages.parse("<gold><bold>Ver Construções</bold></gold>"),
                List.of(
                        messages.parse("<gray>Confira farms paradas e rastreie</gray>"),
                        messages.parse("<gray>qualquer construção com partículas.</gray>"),
                        Component.empty(),
                        messages.parse("<yellow>▶ Abrir Construções</yellow>")
                ), true));

        // Slot 33: Botão Cerco da Muralha
        holder.mapAction(33, PlayerHubHolder.HubClick.command("obra cerco"));
        inventorySet(holder, content, 33, actionItem(Material.SHIELD,
                messages.parse("<red><bold>Cerco da Muralha</bold></red>"),
                List.of(
                        messages.parse("<gray>Defenda a vila contra 3 ondas</gray>"),
                        messages.parse("<gray>e ganhe moedas, XP e itens raros.</gray>"),
                        Component.empty(),
                        messages.parse("<yellow>▶ Abrir /obra cerco</yellow>")
                ), true));
    }

    private static String resolvePlayerTown(RpgServerPlugin plugin, Player player) {
        CivsHook civs = plugin.getCivsHook();
        if (civs == null || !civs.isEnabled()) {
            return null;
        }
        String here = civs.townNameAt(player.getLocation());
        if (here != null && !here.isBlank()
                && (civs.isTownMember(player, here) || civs.isTownOwner(player, here))) {
            return here;
        }
        for (CivsHook.TownSnapshot town : civs.listTowns()) {
            if (town.members().contains(player.getUniqueId())) {
                return town.name();
            }
        }
        return (here != null && !here.isBlank()) ? here : null;
    }

    private static String bonusCheck(boolean active, String name) {
        return active ? "<green>✔ " + name + "</green>" : "<gray>✘ " + name + "</gray>";
    }

    private static String formatCoins(double amount) {
        return Math.abs(amount - Math.rint(amount)) < 0.005
                ? String.format(Locale.US, "%.0f", amount)
                : String.format(Locale.US, "%.2f", amount);
    }

    private static void placeCommandAction(PlayerHubHolder holder, List<GuiMotion.SlotItem> content,
                                           int slot, Material material, String title, String lore, String command) {
        MessageUtil messages = RpgServerPlugin.getInstance().getMessageUtil();
        holder.mapAction(slot, PlayerHubHolder.HubClick.command(command));
        inventorySet(holder, content, slot, actionItem(material, messages.parse(title),
                List.of(messages.parse(lore), messages.parse("<yellow>▶ Clique para abrir</yellow>")), true));
    }

    private static void renderRpgTab(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                     PlayerHubHolder holder, MessageUtil messages, PluginConfig config,
                                     List<GuiMotion.SlotItem> content) {
        SkillTreeManager skillTree = plugin.getSkillTreeManager();
        long unlocked = skillTree.getAllPerks().stream()
                .filter(p -> skillTree.getPerkStatus(profile, p) == SkillTreeManager.PerkStatus.UNLOCKED)
                .count();
        long total = skillTree.getAllPerks().size();

        // Row 1
        holder.mapAction(11, PlayerHubHolder.HubClick.subview(PlayerHubHolder.HubScreen.QUEST_TREE));
        inventorySet(holder, content, 11, actionItem(Material.OAK_SAPLING,
                messages.parse(config.getHubRpgQuestTreeTitle()),
                List.of(messages.parse(config.getHubRpgQuestTreeLore())), true));

        holder.mapAction(13, PlayerHubHolder.HubClick.openSkillTree());
        inventorySet(holder, content, 13, actionItem(Material.ENCHANTED_BOOK,
                messages.parse("<light_purple><bold>Perks do Caminho</bold></light_purple>"),
                List.of(messages.parse("<gray>O que cada perk faz e que quest o desbloqueia.</gray>")), true));

        holder.mapAction(15, PlayerHubHolder.HubClick.openCodex());
        inventorySet(holder, content, 15, actionItem(Material.MAP,
                messages.parse("<aqua><bold>Codex</bold></aqua>"),
                List.of(messages.parse("<gray>POIs e biomas descobertos.</gray>")), true));

        // Row 2
        inventorySet(holder, content, 20, createScheduleStatusItem(plugin, player, profile, messages, config, QuestSchedule.DAILY));
        inventorySet(holder, content, 22, infoItem(Material.EXPERIENCE_BOTTLE,
                messages.parse(config.getHubRpgPerkSummaryTitle()
                        .replace("{unlocked}", String.valueOf(unlocked))
                        .replace("{total}", String.valueOf(total))),
                List.of(messages.parse(config.getHubRpgPerkSummaryLore()))));
        inventorySet(holder, content, 24, createScheduleStatusItem(plugin, player, profile, messages, config, QuestSchedule.WEEKLY));

        // Row 3
        holder.mapAction(29, PlayerHubHolder.HubClick.subview(PlayerHubHolder.HubScreen.POIS));
        inventorySet(holder, content, 29, actionItem(Material.SPYGLASS,
                messages.parse("<aqua><bold>Pontos de Interesse</bold></aqua>"),
                List.of(messages.parse("<gray>Estruturas reais do Minecraft próximas</gray>"),
                        messages.parse("<gray>para explorar, descobrir e rastrear.</gray>"),
                        messages.parse("<yellow>▶ Clique para abrir</yellow>")), true));
        holder.mapAction(31, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.OPEN_JOURNAL));
        inventorySet(holder, content, 31, actionItem(Material.WRITABLE_BOOK,
                messages.parse(config.getHubRpgJournalTitle()),
                List.of(messages.parse(config.getHubRpgJournalLore())), true));
    }

    private static void renderBuildingsView(RpgServerPlugin plugin, Player player, PlayerHubHolder holder,
                                            MessageUtil messages, List<GuiMotion.SlotItem> content) {
        if (holder.getTrackedBuildings() == null) {
            holder.setTrackedBuildings(plugin.getCivsHook() != null && plugin.getCivsHook().isEnabled()
                    ? plugin.getCivsHook().trackedBuildings(player) : List.of());
        }
        CivsHook.BuildingCategory filter = holder.getBuildingCategory();
        List<CivsHook.TrackedBuilding> filtered = holder.getTrackedBuildings().stream()
                .filter(b -> switch (filter) {
                    case ALL -> true;
                    case PROBLEMS -> b.stopReason() != null;
                    default -> b.category() == filter;
                }).toList();
        int pages = pages(filtered.size());
        int page = Math.clamp(holder.getBuildingPage(), 0, pages - 1);
        holder.setBuildingPage(page);
        if (filtered.isEmpty()) {
            inventorySet(holder, content, 22, infoItem(Material.GRAY_DYE,
                    messages.parse("<gray>Nenhuma construção neste filtro</gray>"),
                    List.of(messages.parse("<dark_gray>Troque o filtro no funil abaixo.</dark_gray>"))));
        } else {
            int first = page * TASK_SLOTS.length;
            Location here = player.getLocation();
            for (int i = 0; i < TASK_SLOTS.length && first + i < filtered.size(); i++) {
                CivsHook.TrackedBuilding b = filtered.get(first + i);
                int slot = TASK_SLOTS[i];
                boolean problem = b.stopReason() != null;
                String statusLine = problem ? "<red>▲ " + b.statusHint() + "</red>" : "<green>● Funcionando</green>";
                String where = (b.town().isEmpty() ? "Selvagem" : b.town()) + " • " + b.category().label();
                String dist = here.getWorld() != null && here.getWorld().equals(b.at().getWorld())
                        ? Math.round(here.distance(b.at())) + "m • "
                        : b.at().getWorld().getName() + " • ";
                String coords = "<dark_gray>" + dist + b.at().getBlockX() + ", " + b.at().getBlockY() + ", "
                        + b.at().getBlockZ() + "</dark_gray>";
                holder.mapAction(slot, PlayerHubHolder.HubClick.command(
                        WaypointTrackerService.trackCommand(b.name(), b.at())));
                holder.mapSecondaryAction(slot, PlayerHubHolder.HubClick.civsMenu("region?region=" + b.id()));
                inventorySet(holder, content, slot, actionItem(taskIcon(b.icon()),
                        messages.parse((problem ? "<red>" : "<white>") + b.name() + (problem ? "</red>" : "</white>")),
                        List.of(messages.parse(statusLine),
                                messages.parse("<gray>" + where + "</gray>"),
                                messages.parse(coords),
                                Component.empty(),
                                messages.parse("<aqua>▶ Clique: rastrear com partículas</aqua>"),
                                messages.parse("<yellow>▶ Botão direito: abrir no Civs</yellow>")), false));
            }
        }
        if (page > 0) {
            holder.mapAction(37, PlayerHubHolder.HubClick.buildingPage(page - 1));
            inventorySet(holder, content, 37,
                    actionItem(Material.ARROW, messages.parse("<yellow>← Anteriores</yellow>"), false));
        }
        holder.mapAction(38, PlayerHubHolder.HubClick.buildingFilter());
        inventorySet(holder, content, 38, actionItem(Material.HOPPER,
                messages.parse("<aqua>Mostrando: <white>" + filter.label() + "</white></aqua>"),
                List.of(messages.parse("<gray>Clique para alternar o filtro.</gray>")), false));
        inventorySet(holder, content, 40, infoItem(Material.PAPER,
                messages.parse("<gold>" + filtered.size() + (filtered.size() == 1 ? " construção" : " construções")
                        + "</gold>"),
                List.of(messages.parse("<gray>Página " + (page + 1) + " de " + pages + "</gray>"))));
        holder.mapAction(42, PlayerHubHolder.HubClick.civsMenu("region-list"));
        inventorySet(holder, content, 42, actionItem(Material.BOOK,
                messages.parse("<gray>Menu do Civs (Lista bruta)</gray>"),
                List.of(messages.parse("<dark_gray>Abre a lista original do Civs.</dark_gray>")), false));
        if (page < pages - 1) {
            holder.mapAction(43, PlayerHubHolder.HubClick.buildingPage(page + 1));
            inventorySet(holder, content, 43,
                    actionItem(Material.ARROW, messages.parse("<yellow>Próximos →</yellow>"), false));
        }
    }

    private static void renderPoisView(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                       PlayerHubHolder holder, MessageUtil messages,
                                       List<GuiMotion.SlotItem> content) {
        inventorySet(holder, content, 4, infoItem(Material.SPYGLASS,
                messages.parse("<aqua><bold>Pontos de Interesse</bold></aqua>"),
                List.of(messages.parse("<gray>Clique em uma estrutura para rastrear a mais próxima.</gray>"))));
        List<MinecraftPoiService.StructurePoi> pois = MinecraftPoiService.catalogFor(player.getWorld().getEnvironment());
        for (int i = 0; i < pois.size() && i < TASK_SLOTS.length; i++) {
            MinecraftPoiService.StructurePoi poi = pois.get(i);
            int slot = TASK_SLOTS[i];
            boolean found = profile.hasDiscoveredPoi(poi.typeId());
            holder.mapAction(slot, PlayerHubHolder.HubClick.trackMcPoi(poi.id()));
            String state = found ? "<green>✔ Descoberto</green>" : "<gray>○ Não descoberto</gray>";
            long nextReward = Math.round(found ? poi.repeatReward() : poi.firstReward());
            inventorySet(holder, content, slot, actionItem(poi.icon(),
                    messages.parse((found ? "<green>" : "<white>") + poi.name() + (found ? "</green>" : "</white>")),
                    List.of(messages.parse(state),
                            messages.parse("<gray>Recompensa: <gold>+" + nextReward + " moedas</gold></gray>"),
                            Component.empty(),
                            messages.parse("<aqua>▶ Clique: localizar e rastrear</aqua>")), found));
        }
    }

    private static void renderConfigTab(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                        PlayerHubHolder holder, MessageUtil messages, PluginConfig config,
                                        List<GuiMotion.SlotItem> content) {
        boolean notifications = plugin.getQuestFeedbackService().isNotificationsEnabled(profile);
        boolean bossBar = plugin.getQuestFeedbackService().isBossBarEnabled(profile);
        boolean lightMode = plugin.getLightModeService() != null && plugin.getLightModeService().isOn(player);
        boolean musicOn = plugin.getTavernMusicService() != null
                && !plugin.getTavernMusicService().isMuted(player.getUniqueId());
        boolean terraform = plugin.getCivsDesigner() != null && plugin.getCivsDesigner().prefersTerraform(player);
        boolean autoPath = plugin.getCivsDesigner() != null && plugin.getCivsDesigner().prefersAutoPath(player);

        // Row 1
        holder.mapAction(11, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.TOGGLE_NOTIFICATIONS));
        inventorySet(holder, content, 11, toggleItem(messages, config.getHubConfigNotificationsTitle(),
                config.getHubConfigNotificationsLore(), notifications));

        holder.mapAction(13, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.TOGGLE_BOSSBAR));
        inventorySet(holder, content, 13, toggleItem(messages, config.getHubConfigBossBarTitle(),
                config.getHubConfigBossBarLore(), bossBar));

        holder.mapAction(15, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.TOGGLE_LIGHT_MODE));
        inventorySet(holder, content, 15, toggleItem(messages, Material.FEATHER,
                "<aqua>Modo Leve (/leve)</aqua>",
                "<gray>Reduz partículas e distância para PCs fracos.</gray>", lightMode));

        boolean pvpOn = plugin.getPvpToggleService() != null && plugin.getPvpToggleService().isPvpOn(player);
        holder.mapAction(16, PlayerHubHolder.HubClick.command(pvpOn ? "pvp off" : "pvp on"));
        inventorySet(holder, content, 16, toggleItem(messages, Material.IRON_SWORD,
                "<red>PvP Pessoal (/pvp)</red>",
                "<gray>Só luta quem ligar o próprio PvP.</gray>", pvpOn));

        // Row 2
        holder.mapAction(20, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.TOGGLE_MUSIC));
        inventorySet(holder, content, 20, toggleItem(messages, Material.JUKEBOX,
                "<light_purple>Música da Taverna</light_purple>",
                "<gray>Ativa/silencia a música posicional.</gray>", musicOn));

        holder.mapAction(22, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.TOGGLE_TERRAFORM));
        inventorySet(holder, content, 22, toggleItem(messages, Material.IRON_SHOVEL,
                "<gold>Terraformação padrão</gold>",
                "<gray>Nivela e devolve blocos ao construir.</gray>", terraform));

        holder.mapAction(24, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.TOGGLE_AUTOPATH));
        inventorySet(holder, content, 24, toggleItem(messages, Material.DIRT_PATH,
                "<yellow>Caminhos automáticos</yellow>",
                "<gray>Liga novas construções às estradas.</gray>", autoPath));

        // Row 3
        holder.mapAction(29, PlayerHubHolder.HubClick.command("veinminer toggle"));
        inventorySet(holder, content, 29, actionItem(Material.DIAMOND_PICKAXE,
                messages.parse("<yellow><bold>VeinMiner: Tudo</bold></yellow>"),
                List.of(messages.parse("<gray>Liga/desliga quebrar blocos em cadeia</gray>"),
                        messages.parse("<gray>para todas as ferramentas.</gray>"),
                        messages.parse("<dark_gray>Comando: /veinminer toggle</dark_gray>"),
                        Component.empty(),
                        messages.parse("<yellow>▶ Clique para alternar</yellow>")), false));

        if (plugin.getPluginConfig().isRebirthEnabled()
                && plugin.getRebirthService().canRebirth(profile)) {
            holder.mapAction(31, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.OPEN_REBIRTH));
            inventorySet(holder, content, 31, actionItem(Material.TOTEM_OF_UNDYING,
                    messages.parse("<gold>Renascimento</gold>"),
                    List.of(messages.parse("<gray>Reinicie seu caminho mantendo o codex.</gray>"),
                            messages.parse("<yellow>▶ Confirmar renascimento</yellow>")), true));
        } else {
            inventorySet(holder, content, 31, infoItem(Material.OAK_SIGN,
                    messages.parse(config.getHubConfigHintTitle()),
                    List.of(messages.parse(config.getHubConfigHintLore()))));
        }

        holder.mapAction(33, PlayerHubHolder.HubClick.command("veinminer toggle Axe"));
        inventorySet(holder, content, 33, actionItem(Material.IRON_AXE,
                messages.parse("<gold><bold>VeinMiner: Machado</bold></gold>"),
                List.of(messages.parse("<gray>Liga/desliga só para troncos/madeira.</gray>"),
                        messages.parse("<gray>Ótimo para construir farms com logs!</gray>"),
                        messages.parse("<dark_gray>Comando: /veinminer toggle Axe</dark_gray>"),
                        Component.empty(),
                        messages.parse("<yellow>▶ Clique para alternar</yellow>")), false));
    }

    private static void renderQuestsTab(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                        PlayerHubHolder holder, MessageUtil messages, PluginConfig config,
                                        List<GuiMotion.SlotItem> content) {
        QuestManager questManager = plugin.getQuestManager();
        List<Quest> preview = collectQuestChainPreview(plugin, player, profile);

        int idx = 0;
        for (Quest quest : preview) {
            if (idx >= INNER_QUEST_SLOTS.length) {
                break;
            }
            int slot = INNER_QUEST_SLOTS[idx++];
            QuestManager.QuestStatus status = questManager.getQuestStatus(player, profile, quest);
            boolean tracked = quest.getId().equals(profile.getTrackedQuestId());
            inventorySet(holder, content, slot, createQuestPreviewItem(plugin, player, profile, quest, status, tracked));
            mapQuestNodeAction(holder, slot, quest, status, tracked);
        }

        holder.mapAction(40, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.OPEN_JOURNAL));
        inventorySet(holder, content, 40, actionItem(Material.WRITABLE_BOOK,
                messages.parse(config.getHubQuestsOpenJournalTitle()),
                List.of(messages.parse(config.getHubQuestsOpenJournalLore())), true));
    }

    private static void mapQuestNodeAction(PlayerHubHolder holder, int slot, Quest quest,
                                           QuestManager.QuestStatus status, boolean tracked) {
        if (status == QuestManager.QuestStatus.NOT_STARTED) {
            holder.mapAction(slot, PlayerHubHolder.HubClick.trackQuest(quest.getId()));
        } else if (status == QuestManager.QuestStatus.IN_PROGRESS && !tracked) {
            holder.mapAction(slot, PlayerHubHolder.HubClick.trackQuest(quest.getId()));
        } else if (status == QuestManager.QuestStatus.IN_PROGRESS) {
            holder.mapAction(slot, PlayerHubHolder.HubClick.trackQuest(quest.getId()));
        } else if (status == QuestManager.QuestStatus.LOCKED) {
            holder.mapAction(slot, PlayerHubHolder.HubClick.of(PlayerHubHolder.HubAction.OPEN_JOURNAL));
        }
    }

    private static List<Quest> collectQuestChainPreview(RpgServerPlugin plugin, Player player,
                                                        PlayerProfile profile) {
        QuestManager questManager = plugin.getQuestManager();
        String archetype = profile.getArchetype();
        if (archetype == null || archetype.isBlank()) {
            return questManager.getPathQuests(player, profile).stream().limit(3).toList();
        }

        List<Quest> chain = questManager.getArchetypeStoryQuests(player, profile, archetype);
        List<Quest> preview = new ArrayList<>();
        boolean started = false;
        for (Quest quest : chain) {
            QuestManager.QuestStatus status = questManager.getQuestStatus(player, profile, quest);
            if (!started && status == QuestManager.QuestStatus.COMPLETED) {
                continue;
            }
            started = true;
            preview.add(quest);
            if (preview.size() >= QUEST_PREVIEW_LIMIT) {
                break;
            }
        }
        if (preview.isEmpty()) {
            return chain.stream().limit(QUEST_PREVIEW_LIMIT).toList();
        }
        return preview;
    }

    private static ItemStack createPathHead(MessageUtil messages, Quest path, Material fallback) {
        Material material = switch (path.getArchetype() != null ? path.getArchetype().toLowerCase(Locale.ROOT) : "") {
            case "warrior" -> Material.IRON_SWORD;
            case "merchant" -> Material.EMERALD;
            case "builder" -> Material.BRICKS;
            default -> fallback;
        };
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        String arch = path.getArchetype();
        meta.displayName(messages.parse(ArchetypeUtil.coloredDisplayName(arch) + " <white>— " + path.getName() + "</white>"));
        meta.lore(List.of(
                messages.parse("<gray>" + path.getDescription() + "</gray>"),
                Component.empty(),
                messages.parse("<yellow>▶ Clique para aceitar</yellow>")
        ));
        meta.addEnchant(Enchantment.UNBREAKING, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        item.setItemMeta(meta);
        return item;
    }

    private static ItemStack createQuestTreeNode(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                                 Quest quest, QuestManager.QuestStatus status, boolean tracked) {
        Material material = switch (status) {
            case COMPLETED -> Material.LIME_STAINED_GLASS_PANE;
            case IN_PROGRESS -> tracked ? Material.COMPASS : Material.YELLOW_STAINED_GLASS_PANE;
            case NOT_STARTED -> Material.WHITE_STAINED_GLASS_PANE;
            case LOCKED -> Material.RED_STAINED_GLASS_PANE;
        };
        MessageUtil messages = plugin.getMessageUtil();
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        String prefix = tracked ? "<gold>★ </gold>" : "";
        meta.displayName(messages.parse(prefix + statusColor(status) + quest.getName() + statusClose(status)));
        List<Component> lore = new ArrayList<>();
        lore.add(messages.parse("<dark_gray>" + status.getDisplay() + "</dark_gray>"));
        if (status != QuestManager.QuestStatus.LOCKED && status != QuestManager.QuestStatus.COMPLETED) {
            QuestManager.QuestProgress progress = plugin.getQuestManager().getQuestProgress(profile, quest);
            if (progress.total() > 0) {
                lore.add(messages.parse(ProgressBarUtil.miniMessageBar(progress.completed(), progress.total())));
            }
        }
        lore.add(Component.empty());
        lore.add(messages.parse(clickHint(status, tracked)));
        meta.lore(lore);
        if (tracked || status == QuestManager.QuestStatus.NOT_STARTED) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        item.setItemMeta(meta);
        return item;
    }

    private static String clickHint(QuestManager.QuestStatus status, boolean tracked) {
        return switch (status) {
            case NOT_STARTED -> "<yellow>▶ Clique para aceitar</yellow>";
            case IN_PROGRESS -> tracked ? "<aqua>Rastreando</aqua>" : "<gold>▶ Clique para rastrear</gold>";
            case COMPLETED -> "<green>✔ Concluída</green>";
            case LOCKED -> "<red>Bloqueada</red>";
        };
    }

    private static ItemStack createProfileItem(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                               MessageUtil messages, PluginConfig config,
                                               QuestManager questManager) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(player);
        meta.displayName(messages.parse(config.getHubInicioProfileTitle().replace("{player}", player.getName())));

        List<Component> lore = new ArrayList<>();
        String archetype = profile.getArchetype();
        if (archetype == null || archetype.isBlank()) {
            lore.add(messages.parse("<yellow>Caminho:</yellow> <gray>Não escolhido</gray>"));
        } else {
            lore.add(messages.parse("<gray>Caminho:</gray> " + ArchetypeUtil.coloredDisplayName(archetype)));
        }

        Quest tracked = questManager.findTrackedQuest(profile);
        if (tracked != null) {
            lore.add(messages.parse("<gray>Rastreando:</gray> <aqua>" + tracked.getName() + "</aqua>"));
        }

        String nextName = questManager.formatNextQuestName(player, profile);
        if (!"Nenhuma".equals(nextName)) {
            lore.add(messages.parse("<gray>Próxima:</gray> <white>" + nextName + "</white>"));
        }

        lore.add(Component.empty());
        lore.add(messages.parse("<dark_gray>Central do Reino — seu painel rápido.</dark_gray>"));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private static ItemStack createProgressItem(MessageUtil messages, Quest quest,
                                                QuestManager.QuestProgress progress) {
        ItemStack item = new ItemStack(Material.EXPERIENCE_BOTTLE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(messages.parse("<gold><bold>Progresso da Quest</bold></gold>"));
        meta.lore(List.of(
                messages.parse("<aqua>" + quest.getName() + "</aqua>"),
                messages.parse(ProgressBarUtil.miniMessageBar(progress.completed(), progress.total())),
                messages.parse("<dark_gray>" + progress.completed() + "/" + progress.total()
                        + " (" + ProgressBarUtil.percent(progress.completed(), progress.total()) + "%)</dark_gray>")
        ));
        item.setItemMeta(meta);
        return item;
    }

    private static ItemStack createScheduleStatusItem(RpgServerPlugin plugin, Player player,
                                                      PlayerProfile profile, MessageUtil messages,
                                                      PluginConfig config, QuestSchedule schedule) {
        QuestManager questManager = plugin.getQuestManager();
        List<Quest> scheduled = questManager.getScheduledQuests(player, profile, schedule);
        boolean anyAvailable = scheduled.stream()
                .anyMatch(q -> {
                    QuestManager.QuestStatus s = questManager.getQuestStatus(player, profile, q);
                    return s == QuestManager.QuestStatus.NOT_STARTED || s == QuestManager.QuestStatus.IN_PROGRESS;
                });
        boolean allDone = !scheduled.isEmpty() && scheduled.stream()
                .allMatch(q -> questManager.getQuestStatus(player, profile, q) == QuestManager.QuestStatus.COMPLETED);

        Material material = switch (schedule) {
            case DAILY -> anyAvailable ? Material.SUNFLOWER : (allDone ? Material.DEAD_BUSH : Material.SUNFLOWER);
            case WEEKLY -> anyAvailable ? Material.CLOCK : (allDone ? Material.BARRIER : Material.CLOCK);
            case NONE -> Material.PAPER;
        };

        String titleKey = schedule == QuestSchedule.DAILY ? config.getHubRpgDailyTitle() : config.getHubRpgWeeklyTitle();
        String statusLine;
        if (scheduled.isEmpty()) {
            statusLine = config.getHubRpgScheduleNone();
        } else if (allDone) {
            statusLine = config.getHubRpgScheduleDone();
        } else if (anyAvailable) {
            statusLine = config.getHubRpgScheduleAvailable();
        } else {
            statusLine = config.getHubRpgScheduleLocked();
        }

        return infoItem(material, messages.parse(titleKey),
                List.of(messages.parse(statusLine), messages.parse(config.getHubRpgScheduleHint())));
    }

    private static ItemStack createQuestPreviewItem(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                                    Quest quest, QuestManager.QuestStatus status, boolean tracked) {
        MessageUtil messages = plugin.getMessageUtil();
        Material material = switch (status) {
            case IN_PROGRESS -> tracked ? Material.COMPASS : Material.WRITABLE_BOOK;
            case NOT_STARTED -> Material.BOOK;
            case LOCKED -> Material.BARRIER;
            case COMPLETED -> Material.ENCHANTED_BOOK;
        };
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        String prefix = tracked ? "<gold>★ </gold>" : "";
        meta.displayName(messages.parse(prefix + statusColor(status) + quest.getName() + statusClose(status)));
        List<Component> lore = new ArrayList<>();
        lore.add(messages.parse("<dark_gray>" + status.getDisplay() + "</dark_gray>"));
        if (status != QuestManager.QuestStatus.LOCKED && status != QuestManager.QuestStatus.COMPLETED) {
            QuestManager.QuestProgress progress = plugin.getQuestManager().getQuestProgress(profile, quest);
            if (progress.total() > 0) {
                lore.add(messages.parse(ProgressBarUtil.miniMessageBar(progress.completed(), progress.total())));
            }
        }
        lore.add(Component.empty());
        lore.add(messages.parse(clickHint(status, tracked)));
        meta.lore(lore);
        if (tracked || status == QuestManager.QuestStatus.NOT_STARTED) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        item.setItemMeta(meta);
        return item;
    }

    private static ItemStack createTabItem(MessageUtil messages, PluginConfig config,
                                           PlayerHubHolder.HubTab tab, boolean active, int tasks) {
        Material material = switch (tab) {
            case INICIO -> Material.COMPASS;
            case CIVS -> Material.GRASS_BLOCK;
            case AVISOS -> Material.BELL;
            case RPG -> Material.NETHER_STAR;
            case CONFIG -> Material.COMPARATOR;
            case QUESTS -> Material.BOOK;
        };
        String title = switch (tab) {
            case INICIO -> config.getHubTabInicio();
            case CIVS -> config.getHubTabCivs();
            case AVISOS -> config.getHubTabAvisos();
            case RPG -> config.getHubTabRpg();
            case CONFIG -> config.getHubTabConfig();
            case QUESTS -> config.getHubTabQuests();
        };
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        String prefix = active ? "<gold><bold>" : "<gray>";
        String suffix = active ? "</bold></gold>" : "</gray>";
        meta.displayName(messages.parse(prefix + title + suffix));
        boolean waiting = tab == PlayerHubHolder.HubTab.AVISOS && tasks > 0;
        if (waiting) {
            item.setAmount(Math.min(tasks, item.getMaxStackSize()));
            meta.lore(List.of(messages.parse("<yellow>" + tasks + (tasks == 1 ? " coisa" : " coisas")
                    + " para fazer na vila</yellow>")));
        }
        if (active || waiting) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        item.setItemMeta(meta);
        return item;
    }

    private static ItemStack toggleItem(MessageUtil messages, String title, String loreLine, boolean enabled) {
        Material material = enabled ? Material.LIME_WOOL : Material.RED_WOOL;
        return toggleItem(messages, material, title, loreLine, enabled);
    }

    private static ItemStack toggleItem(MessageUtil messages, Material material,
                                        String title, String loreLine, boolean enabled) {
        String state = enabled ? "<green>Ligado</green>" : "<red>Desligado</red>";
        return actionItem(material, messages.parse(title),
                List.of(messages.parse(loreLine), messages.parse("<gray>Estado:</gray> " + state),
                        messages.parse("<yellow>▶ Clique para alternar</yellow>")), enabled);
    }

    private static void placeCivsMenuAction(PlayerHubHolder holder, List<GuiMotion.SlotItem> content,
                                            int slot, Material material,
                                            String title, String lore, String menuRef) {
        holder.mapAction(slot, PlayerHubHolder.HubClick.civsMenu(menuRef));
        inventorySet(holder, content, slot, actionItem(material,
                RpgServerPlugin.getInstance().getMessageUtil().parse(title),
                List.of(RpgServerPlugin.getInstance().getMessageUtil().parse(lore),
                        RpgServerPlugin.getInstance().getMessageUtil().parse("<yellow>▶ Clique para abrir</yellow>")),
                true));
    }

    private static ItemStack actionItem(Material material, Component name, boolean glint) {
        return actionItem(material, name, List.of(), glint);
    }

    private static ItemStack actionItem(Material material, Component name, List<Component> lore, boolean glint) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(name);
        if (!lore.isEmpty()) {
            meta.lore(lore);
        }
        if (glint) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        item.setItemMeta(meta);
        return item;
    }

    private static ItemStack infoItem(Material material, Component name, List<Component> lore) {
        return actionItem(material, name, lore, false);
    }

    private static void inventorySet(PlayerHubHolder holder, int slot, ItemStack item) {
        holder.getInventory().setItem(slot, item);
    }

    /**
     * Content slots (9–44) are deferred to {@link GuiMotion#enter}; chrome slots paint immediately.
     */
    private static void inventorySet(PlayerHubHolder holder, List<GuiMotion.SlotItem> content,
                                     int slot, ItemStack item) {
        if (content != null && slot >= CONTENT_START && slot <= CONTENT_END) {
            content.add(new GuiMotion.SlotItem(slot, item));
        } else {
            holder.getInventory().setItem(slot, item);
        }
    }

    private static void fillBorder(Inventory inventory, String playerArchetype) {
        ItemStack filler = createFiller(ArchetypeUtil.glassPane(playerArchetype));
        for (int slot = 0; slot < 9; slot++) {
            if (!isTabSlot(slot)) {
                inventory.setItem(slot, filler);
            }
        }
        for (int row = 1; row <= 4; row++) {
            inventory.setItem(row * 9, filler);
            inventory.setItem(row * 9 + 8, filler);
        }
        for (int slot = 45; slot < 54; slot++) {
            if (!isFooterSlot(slot)) {
                inventory.setItem(slot, filler);
            }
        }
    }

    private static boolean isTabSlot(int slot) {
        for (int tabSlot : PlayerHubHolder.TAB_SLOTS) {
            if (tabSlot == slot) {
                return true;
            }
        }
        return false;
    }

    private static boolean isFooterSlot(int slot) {
        return slot == PlayerHubHolder.FOOTER_REFRESH_SLOT
                || slot == PlayerHubHolder.FOOTER_BACK_SLOT
                || slot == PlayerHubHolder.FOOTER_TRACK_SLOT
                || slot == PlayerHubHolder.FOOTER_SYNC_SLOT
                || slot == PlayerHubHolder.FOOTER_CLOSE_SLOT;
    }

    private static ItemStack createFiller(Material material) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.empty());
        item.setItemMeta(meta);
        return item;
    }

    private static String statusColor(QuestManager.QuestStatus status) {
        return switch (status) {
            case IN_PROGRESS -> "<green>";
            case NOT_STARTED -> "<yellow>";
            case LOCKED -> "<red>";
            case COMPLETED -> "<aqua>";
        };
    }

    private static String statusClose(QuestManager.QuestStatus status) {
        return switch (status) {
            case IN_PROGRESS -> "</green>";
            case NOT_STARTED -> "</yellow>";
            case LOCKED -> "</red>";
            case COMPLETED -> "</aqua>";
        };
    }
}
