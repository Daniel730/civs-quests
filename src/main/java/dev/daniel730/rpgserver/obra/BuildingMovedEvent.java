package dev.daniel730.rpgserver.obra;

import org.bukkit.Location;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Map;

/** A finished building went to another place with everything in it. */
public final class BuildingMovedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Map<Location, Location> chests;

    BuildingMovedEvent(Map<Location, Location> chests) {
        this.chests = Map.copyOf(chests);
    }

    /** Where every chest, furnace and the like was, and where it is now. */
    public Map<Location, Location> chests() {
        return chests;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
