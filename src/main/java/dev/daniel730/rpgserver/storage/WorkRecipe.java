package dev.daniel730.rpgserver.storage;

import org.bukkit.Material;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** What a building does over and over: uses up some items, with some tools, to make others or to be paid. */
public record WorkRecipe(List<Need> uses, List<Need> tools, Set<Material> makes, double payout) {

    /**
     * Any one of these items, with how many of each. {@code delivered}: Civs itself takes it out of the warehouse when
     * it is there.
     */
    public record Need(Map<Material, Integer> any, boolean delivered) { }
}
