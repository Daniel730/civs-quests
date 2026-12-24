package dev.daniel730.rpgserver.world;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class PvpToggleServiceTest {

    @Test
    public void blockedHitsAreCancelledBeforeCivsTagsCombat() throws Exception {
        EventPriority priority = PvpToggleService.class
                .getMethod("onDamage", EntityDamageByEntityEvent.class)
                .getAnnotation(EventHandler.class).priority();
        assertTrue(priority.getSlot() < EventPriority.NORMAL.getSlot());
    }
}
