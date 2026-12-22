package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.RpgServerPlugin;
import dev.daniel730.rpgserver.hook.CivsHook.Blueprint;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Opens the ready-made buildings from the blueprint in the player's hand. */
public final class CivsDesignerListener implements Listener {

    private static final long HINT_EVERY = 10 * 60 * 1000L;

    private final RpgServerPlugin plugin;
    private final CivsDesigner designer;
    private final ObraPlacement placement;
    private final Map<UUID, Long> hinted = new HashMap<>();

    public CivsDesignerListener(RpgServerPlugin plugin, CivsDesigner designer, ObraPlacement placement) {
        this.plugin = plugin;
        this.designer = designer;
        this.placement = placement;
    }

    /** Civs opens its own page for the blueprint on any click in the air, so this one opens over it. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onUse(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getAction() != Action.RIGHT_CLICK_AIR || event.getHand() != EquipmentSlot.HAND
                || placement.active(player)) {
            return;
        }
        Blueprint blueprint = blueprint(player, event.getItem());
        if (blueprint == null) {
            return;
        }
        if (player.isSneaking()) {
            Bukkit.getScheduler().runTask(plugin, () -> designer.menu().openBlueprint(player, blueprint));
        } else {
            hint(player);
        }
    }

    /** Civs refuses the block while the building around it is missing. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlace(BlockPlaceEvent event) {
        if (event.isCancelled() && blueprint(event.getPlayer(), event.getItemInHand()) != null) {
            hint(event.getPlayer());
        }
    }

    private Blueprint blueprint(Player player, ItemStack item) {
        Blueprint blueprint = designer.enabled() ? plugin.getCivsHook().blueprint(item, player) : null;
        return CivsDesigner.supported(blueprint) ? blueprint : null;
    }

    private void hint(Player player) {
        long now = System.currentTimeMillis();
        if (now - hinted.getOrDefault(player.getUniqueId(), 0L) > HINT_EVERY) {
            hinted.put(player.getUniqueId(), now);
            player.sendMessage("§b⚒ Quer esta construção pronta? §fOlhe para o ar com a planta na mão e use"
                    + " §eagachar + clique direito§f para escolher o estilo e o lugar.");
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // Civs loads the player on join, so the paperwork waits a moment
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (event.getPlayer().isOnline()) {
                designer.welcome(event.getPlayer());
            }
        }, 120L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        designer.forget(event.getPlayer());
        hinted.remove(event.getPlayer().getUniqueId());
    }
}
