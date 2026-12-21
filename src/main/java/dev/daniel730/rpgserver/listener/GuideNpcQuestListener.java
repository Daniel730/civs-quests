package dev.daniel730.rpgserver.listener;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.gui.GuideConversationGui;
import dev.daniel730.rpgserver.gui.QuestJournalGui;
import dev.daniel730.rpgserver.profile.PlayerProfile;
import dev.daniel730.rpgserver.quest.Quest;
import dev.daniel730.rpgserver.quest.QuestManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.redcastlemedia.multitallented.civs.events.GuideNpcInteractEvent;
import org.redcastlemedia.multitallented.civs.npc.GuideNpcDefinition;
import org.redcastlemedia.multitallented.civs.npc.GuideNpcManager;

import java.util.List;
import java.util.Locale;

public final class GuideNpcQuestListener implements Listener {

    private final RpgServerPlugin plugin;
    // Não registado: só reutiliza aceitar/rastrear/abandonar do diário.
    private final QuestJournalListener questActions;

    public GuideNpcQuestListener(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.questActions = new QuestJournalListener(plugin);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGuideNpcInteract(GuideNpcInteractEvent event) {
        Player player = event.getPlayer();
        if (player == null || !player.isOnline()) {
            return;
        }
        String archetype = event.getArchetype() == null ? "neutral" : event.getArchetype().toLowerCase(Locale.ROOT);
        if ("neutral".equals(archetype) || archetype.isBlank()) {
            startWelcomeQuest(player);
        }
        GuideNpcDefinition guide = GuideNpcManager.getInstance().getGuide(event.getGuideId());
        String name = guide != null ? guide.getDisplayName() : "Guia";
        List<String> dialog = guide != null ? guide.getDialog() : List.of();
        GuideConversationGui.open(plugin, player, name, archetype, dialog);
    }

    /** O guia neutro continua a dar o tutorial logo no primeiro clique. */
    private void startWelcomeQuest(Player player) {
        PlayerProfile profile = plugin.getProfileManager().getOrCreate(player);
        QuestManager questManager = plugin.getQuestManager();
        String starterId = plugin.getPluginConfig().getStarterQuestId();
        if (!profile.getStartedQuestIds().contains(starterId) && !profile.isQuestComplete(starterId)) {
            Quest welcome = questManager.getQuest(starterId);
            if (welcome != null) {
                questManager.startQuest(player, profile, welcome);
            }
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof GuideConversationGui.Holder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)
                || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot == GuideConversationGui.CLOSE_SLOT) {
            player.closeInventory();
            return;
        }
        if (slot == GuideConversationGui.JOURNAL_SLOT) {
            plugin.getQuestFeedbackService().playJournalClick(player);
            QuestJournalGui.open(plugin, player);
            return;
        }
        String questId = holder.getQuestId(slot);
        Quest quest = questId == null ? null : plugin.getQuestManager().getQuest(questId);
        if (quest != null) {
            questActions.handleQuestClick(player, quest, event.isShiftClick(), () ->
                    plugin.getServer().getScheduler().runTask(plugin,
                            () -> GuideConversationGui.render(plugin, player, holder)));
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof GuideConversationGui.Holder) {
            event.setCancelled(true);
        }
    }
}
