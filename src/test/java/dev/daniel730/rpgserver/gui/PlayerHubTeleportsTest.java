package dev.daniel730.rpgserver.gui;

import dev.daniel730.rpgserver.world.PortalService;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PlayerHubTeleportsTest {

    @Test
    public void hubHolderMapsAndClearsTeleportTargets() {
        PlayerHubHolder holder = new PlayerHubHolder();
        holder.mapAction(10, PlayerHubHolder.HubClick.teleport("Taverna dos Amigos"));
        assertEquals(PlayerHubHolder.HubAction.TELEPORT_LOCATION, holder.getAction(10).action());
        assertEquals("Taverna dos Amigos", holder.getAction(10).payload());

        // Null target is safely ignored
        holder.mapTeleport(10, null, true);
        assertNull(holder.getTeleportTarget(10));

        // Non-null target stored and cleared
        org.bukkit.Location loc = new org.bukkit.Location(null, 10.5, 64.0, -20.5);
        holder.mapTeleport(10, loc, true);
        assertTrue(holder.isExactTarget(10));
        assertNotNull(holder.getTeleportTarget(10));
        assertEquals(10.5, holder.getTeleportTarget(10).getX(), 0.001);

        holder.clearActions();
        assertNull(holder.getAction(10));
        assertNull(holder.getTeleportTarget(10));
        assertFalse(holder.isExactTarget(10));
    }

    @Test
    public void hubHolderSupportsTeleportsScreenAndWarpAction() {
        PlayerHubHolder holder = new PlayerHubHolder();
        holder.pushScreen(PlayerHubHolder.HubScreen.TELEPORTS);
        assertEquals(PlayerHubHolder.HubScreen.TELEPORTS, holder.getScreen());
        assertEquals(PlayerHubHolder.HubAction.WARP, PlayerHubHolder.HubClick.warp("spawn").action());
        assertEquals("spawn", PlayerHubHolder.HubClick.warp("spawn").payload());
    }

    @Test
    public void portalDestinationRecordExposesFields() {
        PortalService.Destination dest = new PortalService.Destination("kingdomshow", "Kingdomshow",
                "world,2028.5,68,-2009.5,-90");
        assertEquals("kingdomshow", dest.id());
        assertEquals("Kingdomshow", dest.name());
        assertEquals("world,2028.5,68,-2009.5,-90", dest.targetSpec());
        assertEquals(List.of(dest).size(), 1);
    }
}
