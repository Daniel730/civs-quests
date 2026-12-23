package dev.daniel730.rpgserver.seat;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ChargedProjectiles;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.PotionContents;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * The pretend items of the seated moves. They are only drawn on the clients and never enter an inventory,
 * so there is nothing to duplicate or lose. The game lifts an arm according to the item being used.
 */
@SuppressWarnings("UnstableApiUsage")
final class SeatProps {

    private static final Key NOTHING = Key.key("minecraft", "air");
    private static final Color ALE = Color.fromRGB(0xE0, 0x8A, 0x1E);
    private static final float NEVER_ENDS = 3600f;

    private SeatProps() { }

    /** What the player eats: the food really in hand, or a steak. It is not consumed. */
    static ItemStack food(ItemStack inHand) {
        return !inHand.isEmpty() && inHand.hasData(DataComponentTypes.FOOD)
                ? inHand.asOne() : new ItemStack(Material.COOKED_BEEF);
    }

    /** For the others. */
    static ItemStack shown(SeatMove move, SeatMove.Arms arms, ItemStack food) {
        ItemStack item = dressed(Material.PAPER, move, food);
        ItemUseAnimation pose = switch (arms) {
            case REST -> ItemUseAnimation.NONE;
            case MOUTH -> ItemUseAnimation.TOOT_HORN;
            case MAIN_UP, OFF_UP -> ItemUseAnimation.TRIDENT;
            case FORWARD -> ItemUseAnimation.BOW;
        };
        item.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable()
                .consumeSeconds(NEVER_ENDS).animation(pose).hasConsumeParticles(false));
        return item;
    }

    /**
     * For the player, in third person. The own client drops an item the moment the use key is not held, so
     * the poses above do not last there. A loaded crossbow lifts the arms without being used.
     */
    static ItemStack own(SeatMove move, boolean raised, ItemStack food) {
        ItemStack item = dressed(Material.CROSSBOW, move, food);
        if (raised) {
            item.setData(DataComponentTypes.CHARGED_PROJECTILES,
                    ChargedProjectiles.chargedProjectiles().add(new ItemStack(Material.ARROW)));
        }
        return item;
    }

    private static ItemStack dressed(Material base, SeatMove move, ItemStack food) {
        ItemStack item = new ItemStack(base);
        item.setData(DataComponentTypes.ITEM_NAME, Component.empty());
        switch (move) {
            case EAT -> {
                Key model = food.getData(DataComponentTypes.ITEM_MODEL);
                item.setData(DataComponentTypes.ITEM_MODEL, model != null ? model : food.getType().getKey());
            }
            case DRINK, TOAST -> {
                item.setData(DataComponentTypes.ITEM_MODEL, Material.POTION.getKey());
                item.setData(DataComponentTypes.POTION_CONTENTS, PotionContents.potionContents().customColor(ALE));
            }
            default -> item.setData(DataComponentTypes.ITEM_MODEL, NOTHING);
        }
        return item;
    }
}
