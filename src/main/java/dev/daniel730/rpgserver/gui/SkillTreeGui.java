package dev.daniel730.rpgserver.gui;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.perk.PerkDefinition;
import dev.daniel730.rpgserver.profile.PlayerProfile;
import dev.daniel730.rpgserver.quest.Quest;
import dev.daniel730.rpgserver.progression.SkillTreeManager;
import dev.daniel730.rpgserver.util.ArchetypeUtil;
import dev.daniel730.rpgserver.util.MessageUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

public final class SkillTreeGui {
    private static final int SIZE = 54;

    private SkillTreeGui() {
    }

    public static void open(RpgServerPlugin plugin, Player player) {
        open(plugin, player, "");
    }

    public static void open(RpgServerPlugin plugin, Player player, String branch) {
        SkillTreeHolder holder = new SkillTreeHolder();
        holder.setBranch(branch);
        Inventory inventory = Bukkit.createInventory(holder, SIZE,
                plugin.getMessageUtil().parse("<light_purple><bold>Árvore de Perks</bold></light_purple>"));
        holder.setInventory(inventory);
        boolean reduced = GuiMotion.reducedMotion(plugin);
        if (!reduced) {
            GuiMotion.skeleton(inventory, GuiMotion.slotRange(10, 43));
        }
        player.openInventory(inventory);
        render(plugin, player, holder, GuiMotion.MotionProfile.RARE);
    }

    public static void render(RpgServerPlugin plugin, Player player, SkillTreeHolder holder) {
        render(plugin, player, holder, GuiMotion.MotionProfile.INSTANT);
    }

    public static void render(RpgServerPlugin plugin, Player player, SkillTreeHolder holder,
                              GuiMotion.MotionProfile profile) {
        GuiMotion.cancel(holder);
        PlayerProfile profileData = plugin.getProfileManager().getOrCreate(player);
        SkillTreeManager skillTree = plugin.getSkillTreeManager();
        MessageUtil messages = plugin.getMessageUtil();
        Inventory inventory = holder.getInventory();
        boolean reduced = GuiMotion.reducedMotion(plugin);
        GuiMotion.MotionProfile effective = GuiMotion.effectiveProfile(profile, reduced);

        inventory.clear();
        holder.clearMappings();

        fillBorder(inventory, profileData.getArchetype());

        inventory.setItem(4, infoItem(messages,
                messages.parse("<gold>Perks do Caminho</gold>"),
                List.of(messages.parse("<gray>Cada quest do teu caminho desbloqueia um perk.</gray>"))));

        List<GuiMotion.SlotItem> content = new ArrayList<>();
        String archetype = profileData.getArchetype();
        if (archetype == null || archetype.isBlank()) {
            content.add(new GuiMotion.SlotItem(22, infoItem(messages,
                    messages.parse("<red>Escolha um caminho primeiro</red>"),
                    List.of(messages.parse("<gray>Use a Central → Escolher Caminho.</gray>")))));
            finishEnter(plugin, holder, inventory, content, effective);
            return;
        }

        renderLegacyGrid(plugin, player, holder, profileData, skillTree, messages, content);
        finishEnter(plugin, holder, inventory, content, effective);
    }

    private static void finishEnter(RpgServerPlugin plugin, SkillTreeHolder holder, Inventory inventory,
                                    List<GuiMotion.SlotItem> content, GuiMotion.MotionProfile effective) {
        if (effective != GuiMotion.MotionProfile.INSTANT && !content.isEmpty()) {
            GuiMotion.skeleton(inventory, GuiMotion.slotRange(10, 43));
        }
        GuiMotion.enter(plugin, holder, inventory, content, effective, false);
    }


    private static void renderLegacyGrid(RpgServerPlugin plugin, Player player, SkillTreeHolder holder,
                                         PlayerProfile profile, SkillTreeManager skillTree,
                                         MessageUtil messages, List<GuiMotion.SlotItem> content) {
        List<PerkDefinition> perks = new ArrayList<>(skillTree.getPerksForArchetype(profile.getArchetype()));
        perks.sort((a, b) -> {
            int tier = Integer.compare(a.getTier(), b.getTier());
            if (tier != 0) {
                return tier;
            }
            return a.getName().compareToIgnoreCase(b.getName());
        });
        int[] slots = {19, 21, 23, 25, 28, 30, 32, 34};
        int index = 0;
        for (PerkDefinition perk : perks) {
            if (index >= slots.length) {
                break;
            }
            int slot = slots[index++];
            SkillTreeManager.PerkStatus status = skillTree.getPerkStatus(profile, perk);
            content.add(new GuiMotion.SlotItem(slot, createPerkItem(plugin, messages, perk, status, profile)));
            if (status == SkillTreeManager.PerkStatus.AVAILABLE) {
                holder.mapSlot(slot, perk.getId());
            }
        }
    }

    private static ItemStack createPerkItem(RpgServerPlugin plugin, MessageUtil messages, PerkDefinition perk,
                                            SkillTreeManager.PerkStatus status, PlayerProfile profile) {
        Material material = switch (status) {
            case UNLOCKED -> Material.ENCHANTED_BOOK;
            case AVAILABLE -> Material.BOOK;
            case CHOICE_LOCKED -> Material.BARRIER;
            case LOCKED -> Material.GRAY_DYE;
        };
        List<Component> lore = new ArrayList<>();
        if (!perk.getDescription().isBlank()) {
            lore.add(messages.parse("<white>" + perk.getDescription() + "</white>"));
        }
        for (String questId : perk.getRequiredIds()) {
            Quest quest = plugin.getQuestManager().getQuest(questId);
            lore.add(messages.parse("<gray>Desbloqueia com:</gray> <yellow>"
                    + (quest != null ? quest.getName() : questId) + "</yellow>"));
        }
        lore.add(messages.parse("<dark_gray>[" + status.getDisplay() + "]</dark_gray>"));
        if (status == SkillTreeManager.PerkStatus.AVAILABLE) {
            lore.add(messages.parse("<yellow>▶ Clique para desbloquear</yellow>"));
        }
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(messages.parse(color(status) + perk.getName() + "</color>"));
        meta.lore(lore);
        if (status == SkillTreeManager.PerkStatus.UNLOCKED) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        item.setItemMeta(meta);
        return item;
    }

    private static String color(SkillTreeManager.PerkStatus status) {
        return switch (status) {
            case UNLOCKED -> "<green>";
            case AVAILABLE -> "<yellow>";
            case CHOICE_LOCKED -> "<red>";
            case LOCKED -> "<gray>";
        };
    }

    private static void fillBorder(Inventory inventory, String archetype) {
        ItemStack pane = createFiller(ArchetypeUtil.glassPane(archetype));
        for (int i = 0; i < 9; i++) {
            inventory.setItem(i, pane);
        }
        for (int row = 1; row < 6; row++) {
            inventory.setItem(row * 9, pane);
            inventory.setItem(row * 9 + 8, pane);
        }
        for (int i = 45; i < 54; i++) {
            inventory.setItem(i, pane);
        }
    }

    private static ItemStack createFiller(Material material) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.empty());
        item.setItemMeta(meta);
        return item;
    }

    private static ItemStack infoItem(MessageUtil messages, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(name);
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private static ItemStack actionItem(MessageUtil messages, Material material, Component name,
                                        List<Component> lore, boolean glow) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(name);
        meta.lore(lore);
        if (glow) {
            meta.addEnchant(Enchantment.UNBREAKING, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        item.setItemMeta(meta);
        return item;
    }
}
