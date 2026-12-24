package dev.daniel730.rpgserver.weapon;

import dev.daniel730.rpgserver.RpgServerPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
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
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The swap-hands key (F) puts the held weapon on the player's back and draws it again. A fight draws it by
 * itself.
 *
 * <p>The weapon on the back is outside the inventory and is kept in the player's own data. The game writes
 * that data and the inventory in the same file, so a crash can neither lose the weapon nor copy it.</p>
 */
public final class WeaponSheathService implements Listener {

    private final RpgServerPlugin plugin;
    private final NamespacedKey weaponKey;
    private final NamespacedKey slotKey;
    private final Map<UUID, WeaponBack> backs = new HashMap<>();
    private final Set<UUID> hinted = new HashSet<>();
    private MountPacket mount;

    public WeaponSheathService(RpgServerPlugin plugin) {
        this.plugin = plugin;
        this.weaponKey = new NamespacedKey(plugin, "sheathed_weapon");
        this.slotKey = new NamespacedKey(plugin, "sheathed_slot");
    }

    public void start() {
        try {
            mount = new MountPacket();
            plugin.getServer().getScheduler().runTaskTimer(plugin, this::drawBacks, 1L, 1L);
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Arma nas costas sem desenho: " + e);
        }
        plugin.getServer().getOnlinePlayers().forEach(this::load);
    }

    private void drawBacks(BukkitTask task) {
        try {
            for (WeaponBack back : backs.values()) {
                back.update();
            }
        } catch (ReflectiveOperationException e) {
            task.cancel();
            backs.values().forEach(WeaponBack::remove);
            plugin.getLogger().warning("Arma nas costas sem desenho: " + e);
        }
    }

    public void stop() {
        backs.values().forEach(WeaponBack::remove);
        backs.clear();
    }

    /** Turning the feature off stops new weapons from going to the back, but those there can still be drawn. */
    private boolean enabled() {
        return plugin.getConfig().getBoolean("weapon-sheath.enabled", true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (enabled() && WeaponSlots.isWeapon(player.getInventory().getItemInMainHand().getType())) {
            event.setCancelled(true);
            sheathe(player);
        } else if (backs.containsKey(player.getUniqueId()) && !player.isSneaking()) {
            event.setCancelled(true);
            draw(player);
        }
    }

    /** With a weapon already on the back, the two change places. */
    private void sheathe(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack weapon = inventory.getItemInMainHand().clone();
        WeaponBack before = backs.get(player.getUniqueId());
        inventory.setItemInMainHand(before == null ? null : before.weapon());
        store(player, weapon, inventory.getHeldItemSlot());
        player.getWorld().playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, 0.7f, 0.9f);
        if (hinted.add(player.getUniqueId())) {
            tell(player, Component.text("Arma nas costas. ", NamedTextColor.GRAY).append(key())
                    .append(Component.text(" para sacar.", NamedTextColor.GRAY)));
        }
    }

    private void draw(Player player) {
        PlayerInventory inventory = player.getInventory();
        Material[] storage = types(inventory);
        int held = inventory.getHeldItemSlot();
        int home = player.getPersistentDataContainer().getOrDefault(slotKey, PersistentDataType.INTEGER, held);
        int slot = WeaponSlots.drawInto(storage, home, held);
        if (slot == WeaponSlots.NONE) {
            int free = WeaponSlots.freeBackpack(storage);
            if (free == WeaponSlots.NONE) {
                tell(player, Component.text("Mochila cheia: libere um espaço para sacar a arma.", NamedTextColor.RED));
                return;
            }
            inventory.setItem(free, inventory.getItem(held));
            slot = held;
        }
        inventory.setItem(slot, clear(player));
        inventory.setHeldItemSlot(slot);
        player.getWorld().playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 0.7f, 1.3f);
    }

    private void store(Player player, ItemStack weapon, int slot) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        data.set(weaponKey, PersistentDataType.BYTE_ARRAY, weapon.serializeAsBytes());
        data.set(slotKey, PersistentDataType.INTEGER, slot);
        show(player, weapon);
    }

    private void show(Player player, ItemStack weapon) {
        WeaponBack old = backs.put(player.getUniqueId(), new WeaponBack(plugin, mount, player, weapon));
        if (old != null) {
            old.remove();
        }
    }

    /** Takes the weapon off the back and returns it. */
    private ItemStack clear(Player player) {
        WeaponBack back = backs.remove(player.getUniqueId());
        back.remove();
        player.getPersistentDataContainer().remove(weaponKey);
        player.getPersistentDataContainer().remove(slotKey);
        return back.weapon();
    }

    private void load(Player player) {
        byte[] saved = player.getPersistentDataContainer().get(weaponKey, PersistentDataType.BYTE_ARRAY);
        if (saved != null) {
            show(player, ItemStack.deserializeBytes(saved));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent event) {
        WeaponBack back = backs.get(event.getPlayer().getUniqueId());
        if (back != null) {
            back.swing();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        WeaponBack back = backs.remove(event.getPlayer().getUniqueId());
        if (back != null) {
            back.remove();
        }
        hinted.remove(event.getPlayer().getUniqueId());
    }

    /** The weapon falls with the rest of the inventory. Last of all, because the arena clears the drops late. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        if (event.getKeepInventory() || !backs.containsKey(event.getPlayer().getUniqueId())) {
            return;
        }
        ItemStack weapon = clear(event.getPlayer());
        if (!weapon.containsEnchantment(Enchantment.VANISHING_CURSE)) {
            event.getDrops().add(weapon);
        }
    }

    /** The weapon comes back when the player hits a monster or something hits the player. */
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
        if (!backs.containsKey(player.getUniqueId())) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && !player.isDead() && backs.containsKey(player.getUniqueId())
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
                    .append(Component.text(" põe a arma nas costas.", NamedTextColor.GRAY)));
        }
    }

    private void tell(Player player, Component text) {
        plugin.getHudMessageService().show(player, text);
    }

    /** Shows the key each player really uses. */
    private static Component key() {
        return Component.keybind("key.swapOffhand", NamedTextColor.YELLOW);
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
