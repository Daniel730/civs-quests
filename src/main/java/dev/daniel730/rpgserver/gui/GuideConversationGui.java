package dev.daniel730.rpgserver.gui;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.profile.PlayerProfile;
import dev.daniel730.rpgserver.quest.Quest;
import dev.daniel730.rpgserver.quest.QuestManager;
import dev.daniel730.rpgserver.util.ArchetypeUtil;
import dev.daniel730.rpgserver.util.MessageUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Conversa com um guia: cada NPC mostra a sua fala e só as quests do seu caminho,
 * em vez de todos abrirem o diário global.
 */
public final class GuideConversationGui {

    public static final int JOURNAL_SLOT = 21;
    public static final int CLOSE_SLOT = 23;
    private static final int[] QUEST_SLOTS = {10, 11, 12, 13, 14, 15, 16};

    private GuideConversationGui() {
    }

    public static void open(RpgServerPlugin plugin, Player player, String guideName, String archetype,
                            List<String> dialog) {
        Holder holder = new Holder(guideName, archetype, dialog);
        MessageUtil messages = plugin.getMessageUtil();
        String title = isNeutral(archetype)
                ? "<dark_gray>" + guideName + "</dark_gray>"
                : ArchetypeUtil.miniColorTag(archetype) + guideName + ArchetypeUtil.miniColorCloseTag(archetype);
        Inventory inventory = Bukkit.createInventory(holder, 27, messages.parse(title));
        holder.inventory = inventory;
        render(plugin, player, holder);
        player.openInventory(inventory);
    }

    public static void render(RpgServerPlugin plugin, Player player, Holder holder) {
        MessageUtil messages = plugin.getMessageUtil();
        PlayerProfile profile = plugin.getProfileManager().getOrCreate(player);
        QuestManager questManager = plugin.getQuestManager();
        Inventory inventory = holder.inventory;
        inventory.clear();
        holder.slotToQuestId.clear();

        ItemStack filler = item(ArchetypeUtil.glassPane(isNeutral(holder.archetype) ? null : holder.archetype),
                Component.empty(), List.of(), messages);
        for (int slot = 0; slot < 27; slot++) {
            inventory.setItem(slot, filler);
        }
        inventory.setItem(4, portrait(messages, holder, profile.getArchetype()));

        List<Quest> offers = offers(plugin, player, profile, questManager, holder.archetype);
        if (offers.isEmpty()) {
            inventory.setItem(13, item(Material.MAP,
                    messages.parse("<gray>Nada a oferecer por agora.</gray>"),
                    List.of("<dark_gray>Volte mais tarde ou veja o diário.</dark_gray>"), messages));
        }
        for (int i = 0; i < offers.size() && i < QUEST_SLOTS.length; i++) {
            Quest quest = offers.get(i);
            QuestManager.QuestStatus status = questManager.getQuestStatus(player, profile, quest);
            boolean tracked = quest.getId().equals(profile.getTrackedQuestId());
            inventory.setItem(QUEST_SLOTS[i],
                    QuestJournalGui.createQuestItem(plugin, player, profile, quest, status, tracked));
            holder.slotToQuestId.put(QUEST_SLOTS[i], quest.getId());
        }

        inventory.setItem(JOURNAL_SLOT, item(Material.WRITABLE_BOOK,
                messages.parse("<gold>Diário completo</gold>"),
                List.of("<gray>Todas as suas quests.</gray>"), messages));
        inventory.setItem(CLOSE_SLOT, item(Material.BARRIER,
                messages.parse("<red>Até logo</red>"), List.of(), messages));
    }

    /** Neutro: missão inicial + os três caminhos. Arquétipo: o caminho dele + a sua história. */
    private static List<Quest> offers(RpgServerPlugin plugin, Player player, PlayerProfile profile,
                                      QuestManager questManager, String archetype) {
        Set<Quest> result = new LinkedHashSet<>();
        if (isNeutral(archetype)) {
            Quest starter = questManager.getQuest(plugin.getPluginConfig().getStarterQuestId());
            if (starter != null) {
                result.add(starter);
            }
            result.addAll(questManager.getPathQuests(player, profile));
            return new ArrayList<>(result);
        }
        for (Quest path : questManager.getPathQuests(player, profile)) {
            if (archetype.equalsIgnoreCase(path.getArchetype())) {
                result.add(path);
            }
        }
        result.addAll(questManager.getArchetypeStoryQuests(player, profile, archetype));
        return new ArrayList<>(result);
    }

    private static ItemStack portrait(MessageUtil messages, Holder holder, String playerArchetype) {
        Material icon = switch (isNeutral(holder.archetype) ? "" : holder.archetype) {
            case "warrior" -> Material.IRON_SWORD;
            case "merchant" -> Material.GOLD_INGOT;
            case "builder" -> Material.BRICKS;
            default -> Material.LECTERN;
        };
        List<String> lore = new ArrayList<>();
        for (String line : holder.dialog) {
            lore.add("<white><i>\"" + line + "\"</i></white>");
        }
        lore.add("");
        lore.add(isNeutral(holder.archetype)
                ? "<gray>Guia do Conselho</gray>"
                : "<gray>Caminho:</gray> " + ArchetypeUtil.coloredDisplayName(holder.archetype));
        if (!isNeutral(holder.archetype) && !isNeutral(playerArchetype)
                && !holder.archetype.equalsIgnoreCase(playerArchetype)) {
            lore.add("<red>Você segue o caminho " + ArchetypeUtil.displayName(playerArchetype)
                    + " — estas missões não são para você.</red>");
        }
        return item(icon, messages.parse("<gold><bold>" + holder.guideName + "</bold></gold>"), lore, messages);
    }

    private static ItemStack item(Material material, Component name, List<String> lore, MessageUtil messages) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(name);
        List<Component> lines = new ArrayList<>();
        for (String line : lore) {
            lines.add(line.isEmpty() ? Component.empty() : messages.parse(line));
        }
        meta.lore(lines);
        item.setItemMeta(meta);
        return item;
    }

    private static boolean isNeutral(String archetype) {
        return archetype == null || archetype.isBlank() || "neutral".equalsIgnoreCase(archetype);
    }

    public static final class Holder implements InventoryHolder {
        private final String guideName;
        private final String archetype;
        private final List<String> dialog;
        private final Map<Integer, String> slotToQuestId = new HashMap<>();
        private Inventory inventory;

        Holder(String guideName, String archetype, List<String> dialog) {
            this.guideName = guideName;
            this.archetype = archetype;
            this.dialog = dialog == null ? List.of() : dialog;
        }

        public String getQuestId(int slot) {
            return slotToQuestId.get(slot);
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }
    }
}
