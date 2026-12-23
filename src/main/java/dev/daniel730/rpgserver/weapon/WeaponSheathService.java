package dev.daniel730.rpgserver.weapon;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The swap-hands key (F) puts the held weapon away and draws it again. The hand becomes really empty:
 * the player is moved to a free hotbar slot, or, with a full hotbar, the weapon goes to a free slot of
 * the backpack. The weapon never leaves the inventory, so nothing can be lost or copied. A fight draws
 * it by itself, and sneaking keeps the normal swap with the other hand.
 */
public final class WeaponSheathService implements Listener {

    private record Sheathed(int slot, Material type) { }

    private final RpgServerPlugin plugin;
    private final Map<UUID, Sheathed> sheathed = new HashMap<>();
    private final Set<UUID> hinted = new HashSet<>();

    public WeaponSheathService(RpgServerPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("weapon-sheath.enabled", true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (!enabled() || player.isSneaking()) {
            return;
        }
        PlayerInventory inventory = player.getInventory();
        Material held = inventory.getItemInMainHand().getType();
        if (WeaponSlots.isWeapon(held)) {
            event.setCancelled(true);
            sheathe(player, held);
        } else if (held.isAir() && (sheathed.containsKey(player.getUniqueId())
                || inventory.getItemInOffHand().isEmpty()) && draw(player)) {
            event.setCancelled(true);
        }
    }

    private void sheathe(Player player, Material weapon) {
        PlayerInventory inventory = player.getInventory();
        Material[] storage = types(inventory);
        int held = inventory.getHeldItemSlot();
        int slot = held;
        int free = WeaponSlots.freeHotbar(storage, held);
        if (free != WeaponSlots.NONE) {
            inventory.setHeldItemSlot(free);
        } else {
            slot = WeaponSlots.freeBackpack(storage);
            if (slot == WeaponSlots.NONE) {
                tell(player, Component.text("Mochila cheia: não há onde guardar a arma.", NamedTextColor.RED));
                return;
            }
            move(inventory, held, slot);
        }
        sheathed.put(player.getUniqueId(), new Sheathed(slot, weapon));
        hinted.add(player.getUniqueId());
        player.getWorld().playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, 0.7f, 0.9f);
        tell(player, Component.text("Arma guardada. ", NamedTextColor.GRAY).append(key())
                .append(Component.text(" para sacar.", NamedTextColor.GRAY)));
    }

    /** Expects an empty hand. False when there is no weapon to draw. */
    private boolean draw(Player player) {
        PlayerInventory inventory = player.getInventory();
        Sheathed last = sheathed.remove(player.getUniqueId());
        int slot = WeaponSlots.find(types(inventory), last == null ? 0 : last.slot,
                last == null ? null : last.type);
        if (slot == WeaponSlots.NONE) {
            return false;
        }
        if (slot < WeaponSlots.HOTBAR) {
            inventory.setHeldItemSlot(slot);
        } else {
            move(inventory, slot, inventory.getHeldItemSlot());
        }
        player.getWorld().playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 0.7f, 1.3f);
        return true;
    }

    /** A weapon that was put away comes back when the player hits a monster or something hits the player. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFight(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player victim && attacker(event.getDamager()) instanceof LivingEntity by
                && by != victim) {
            drawSoon(victim);
        }
        if (event.getDamager() instanceof Player player
                && (event.getEntity() instanceof Enemy || event.getEntity() instanceof Player)) {
            drawSoon(player);
        }
    }

    private static Object attacker(Entity damager) {
        return damager instanceof Projectile shot ? shot.getShooter() : damager;
    }

    /** One tick later, so that the hand does not change in the middle of the hit. */
    private void drawSoon(Player player) {
        if (!enabled() || !sheathed.containsKey(player.getUniqueId())) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && !player.isDead() && sheathed.containsKey(player.getUniqueId())
                    && player.getInventory().getItemInMainHand().isEmpty()) {
                draw(player);
            }
        });
    }

    /** Teaches the key once per visit, to whoever talks to an NPC with a weapon in hand. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onTalk(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        Entity npc = event.getRightClicked();
        if (enabled() && WeaponSlots.isWeapon(player.getInventory().getItemInMainHand().getType())
                && (npc instanceof AbstractVillager || npc instanceof Mannequin)
                && hinted.add(player.getUniqueId())) {
            tell(player, Component.text("Só conversando? ", NamedTextColor.GRAY).append(key())
                    .append(Component.text(" guarda a arma.", NamedTextColor.GRAY)));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        sheathed.remove(event.getPlayer().getUniqueId());
        hinted.remove(event.getPlayer().getUniqueId());
    }

    private void tell(Player player, Component text) {
        plugin.getHudMessageService().show(player, text);
    }

    /** Shows the key each player really uses. */
    private static Component key() {
        return Component.keybind("key.swapOffhand", NamedTextColor.YELLOW);
    }

    private static void move(PlayerInventory inventory, int from, int to) {
        ItemStack item = inventory.getItem(from);
        inventory.setItem(from, null);
        inventory.setItem(to, item);
    }

    private static Material[] types(PlayerInventory inventory) {
        ItemStack[] items = inventory.getStorageContents();
        Material[] types = new Material[items.length];
        for (int i = 0; i < items.length; i++) {
            types[i] = items[i] == null || items[i].isEmpty() ? null : items[i].getType();
        }
        return types;
    }
}
