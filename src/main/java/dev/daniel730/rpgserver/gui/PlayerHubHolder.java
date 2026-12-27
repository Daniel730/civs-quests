package dev.daniel730.rpgserver.gui;

import dev.daniel730.rpgserver.hook.CivsHook;
import dev.daniel730.rpgserver.village.VillageTask;
import org.bukkit.Location;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PlayerHubHolder implements InventoryHolder {

    public static final int FOOTER_REFRESH_SLOT = 45;
    public static final int FOOTER_BACK_SLOT = 47;
    public static final int FOOTER_JOURNAL_SLOT = 48;
    public static final int FOOTER_TRACK_SLOT = 49;
    public static final int FOOTER_SYNC_SLOT = 51;
    public static final int FOOTER_CLOSE_SLOT = 53;

    public static final int[] TAB_SLOTS = {1, 2, 3, 5, 6, 7};

    private Inventory inventory;
    private HubTab activeTab = HubTab.INICIO;
    private HubScreen screen = HubScreen.TAB;
    private String selectedPathQuestId;
    private final Deque<HubScreen> screenStack = new ArrayDeque<>();
    private final Map<Integer, HubClick> slotActions = new HashMap<>();
    private final Map<Integer, Location> teleportTargets = new HashMap<>();
    private final Set<Integer> exactTargets = new HashSet<>();
    private final Map<Integer, String> trackCommands = new HashMap<>();
    private final Map<Integer, HubClick> secondaryActions = new HashMap<>();
    /** What was waiting in the player's villages when last looked at, or null. */
    private List<VillageTask> villageTasks;
    private int taskPage;
    /** Cached Civs buildings for the Buildings screen, or null. */
    private List<CivsHook.TrackedBuilding> trackedBuildings;
    private CivsHook.BuildingCategory buildingCategory = CivsHook.BuildingCategory.ALL;
    private int buildingPage;

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    public HubTab getActiveTab() {
        return activeTab;
    }

    public void setActiveTab(HubTab activeTab) {
        this.activeTab = activeTab;
    }

    public HubScreen getScreen() {
        return screen;
    }

    public void resetNavigation(HubTab tab) {
        screenStack.clear();
        screen = HubScreen.TAB;
        activeTab = tab;
        selectedPathQuestId = null;
        taskPage = 0;
    }

    public String getSelectedPathQuestId() {
        return selectedPathQuestId;
    }

    public void setSelectedPathQuestId(String selectedPathQuestId) {
        this.selectedPathQuestId = selectedPathQuestId;
    }

    public void pushScreen(HubScreen next) {
        screenStack.push(screen);
        screen = next;
    }

    public boolean popScreen() {
        if (screenStack.isEmpty()) {
            return false;
        }
        screen = screenStack.pop();
        return true;
    }

    public boolean canGoBack() {
        return !screenStack.isEmpty();
    }

    public void mapAction(int slot, HubClick action) {
        slotActions.put(slot, action);
    }

    public void clearActions() {
        slotActions.clear();
        teleportTargets.clear();
        exactTargets.clear();
        trackCommands.clear();
        secondaryActions.clear();
    }

    /** Action triggered by a right click on this slot. */
    public void mapSecondaryAction(int slot, HubClick action) {
        if (action != null) {
            secondaryActions.put(slot, action);
        }
    }

    public HubClick getSecondaryAction(int slot) {
        return secondaryActions.get(slot);
    }

    public List<CivsHook.TrackedBuilding> getTrackedBuildings() {
        return trackedBuildings;
    }

    public void setTrackedBuildings(List<CivsHook.TrackedBuilding> trackedBuildings) {
        this.trackedBuildings = trackedBuildings;
    }

    public CivsHook.BuildingCategory getBuildingCategory() {
        return buildingCategory;
    }

    public void setBuildingCategory(CivsHook.BuildingCategory buildingCategory) {
        this.buildingCategory = buildingCategory == null ? CivsHook.BuildingCategory.ALL : buildingCategory;
    }

    public int getBuildingPage() {
        return buildingPage;
    }

    public void setBuildingPage(int buildingPage) {
        this.buildingPage = buildingPage;
    }

    /** Command that guides the player to the place in the slot, run by a right click. */
    public void mapTrack(int slot, String command) {
        trackCommands.put(slot, command);
    }

    public String getTrackCommand(int slot) {
        return trackCommands.get(slot);
    }

    public List<VillageTask> getVillageTasks() {
        return villageTasks;
    }

    public void setVillageTasks(List<VillageTask> villageTasks) {
        this.villageTasks = villageTasks;
    }

    public int getTaskPage() {
        return taskPage;
    }

    public void setTaskPage(int taskPage) {
        this.taskPage = taskPage;
    }

    public void mapTeleport(int slot, Location target, boolean exact) {
        if (target != null) {
            teleportTargets.put(slot, target);
            if (exact) {
                exactTargets.add(slot);
            }
        }
    }

    /** Whether the target is a chosen spot, and not just the middle of a town or a building. */
    public boolean isExactTarget(int slot) {
        return exactTargets.contains(slot);
    }

    public Location getTeleportTarget(int slot) {
        return teleportTargets.get(slot);
    }

    public HubClick getAction(int slot) {
        return slotActions.get(slot);
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    public enum HubScreen {
        TAB,
        PATH_PICKER,
        PATH_DETAIL,
        QUEST_TREE,
        SKILL_TREE,
        CODEX,
        TELEPORTS,
        BUILDINGS,
        POIS,
        TOWN_ECONOMY
    }

    public enum HubTab {
        INICIO("Início", 0),
        CIVS("Civs", 1),
        AVISOS("Avisos", 2),
        RPG("RPG", 3),
        CONFIG("Config", 4),
        QUESTS("Quests", 5);

        private final String label;
        private final int index;

        HubTab(String label, int index) {
            this.label = label;
            this.index = index;
        }

        public String getLabel() {
            return label;
        }

        public int getTabSlot() {
            return TAB_SLOTS[index];
        }

        public static HubTab fromTabSlot(int slot) {
            for (HubTab tab : values()) {
                if (tab.getTabSlot() == slot) {
                    return tab;
                }
            }
            return null;
        }
    }

    public enum HubAction {
        TAB,
        COMMAND,
        TOGGLE_NOTIFICATIONS,
        TOGGLE_BOSSBAR,
        TOGGLE_LIGHT_MODE,
        TOGGLE_MUSIC,
        TOGGLE_TERRAFORM,
        TOGGLE_AUTOPATH,
        OPEN_JOURNAL,
        OPEN_SKILL_TREE,
        OPEN_CODEX,
        OPEN_SUBVIEW,
        OPEN_CIVS_MENU,
        TRACK_NEXT,
        TRACK_QUEST,
        SYNC,
        BACK,
        CLOSE,
        REFRESH,
        ACCEPT_PATH,
        OPEN_REBIRTH,
        TELEPORT_LOCATION,
        WARP,
        TASK_PAGE,
        BUILDING_FILTER,
        BUILDING_PAGE,
        TRACK_MC_POI,
        TOGGLE_TOWN_WORK,
        CLAIM_TOWN_DIVIDEND
    }

    public record HubClick(HubAction action, String payload) {
        public static HubClick tab(HubTab tab) {
            return new HubClick(HubAction.TAB, tab.name());
        }

        public static HubClick command(String command) {
            return new HubClick(HubAction.COMMAND, command);
        }

        public static HubClick subview(HubScreen screen) {
            return new HubClick(HubAction.OPEN_SUBVIEW, screen.name());
        }

        public static HubClick openSkillTree() {
            return new HubClick(HubAction.OPEN_SKILL_TREE, null);
        }

        public static HubClick openCodex() {
            return new HubClick(HubAction.OPEN_CODEX, null);
        }

        public static HubClick civsMenu(String menuName) {
            return new HubClick(HubAction.OPEN_CIVS_MENU, menuName);
        }

        public static HubClick of(HubAction action) {
            return new HubClick(action, null);
        }

        public static HubClick trackQuest(String questId) {
            return new HubClick(HubAction.TRACK_QUEST, questId);
        }

        public static HubClick acceptPath(String questId) {
            return new HubClick(HubAction.ACCEPT_PATH, questId);
        }

        public static HubClick openPathDetail(String questId) {
            return new HubClick(HubAction.OPEN_SUBVIEW, "PATH_DETAIL:" + questId);
        }

        public static HubClick teleport(String label) {
            return new HubClick(HubAction.TELEPORT_LOCATION, label);
        }

        public static HubClick taskPage(int page) {
            return new HubClick(HubAction.TASK_PAGE, String.valueOf(page));
        }

        public static HubClick warp(String warpName) {
            return new HubClick(HubAction.WARP, warpName);
        }

        public static HubClick buildingFilter() {
            return new HubClick(HubAction.BUILDING_FILTER, null);
        }

        public static HubClick buildingPage(int page) {
            return new HubClick(HubAction.BUILDING_PAGE, String.valueOf(page));
        }

        public static HubClick trackMcPoi(String poiId) {
            return new HubClick(HubAction.TRACK_MC_POI, poiId);
        }

        public static HubClick toggleTownWork(String town) {
            return new HubClick(HubAction.TOGGLE_TOWN_WORK, town);
        }

        public static HubClick claimTownDividend(String town) {
            return new HubClick(HubAction.CLAIM_TOWN_DIVIDEND, town);
        }
    }
}
