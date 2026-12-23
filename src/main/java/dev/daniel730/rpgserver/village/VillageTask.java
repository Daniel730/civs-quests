package dev.daniel730.rpgserver.village;

import dev.daniel730.rpgserver.gui.PlayerHubHolder.HubClick;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;

import java.util.Comparator;
import java.util.List;

/**
 * Something waiting to be done in a village. {@code open} is what a click does and {@code at} the place it can be
 * tracked to; either may be null.
 */
public record VillageTask(Kind kind, Material icon, String title, List<Component> lines, HubClick open, String opens,
                          Location at) {

    /** In the order players see them. */
    public enum Kind {
        BROKEN("<red>Construção incompleta</red>"),
        STOPPED("<red>Produção parada</red>"),
        TOWN("<gold>Vila</gold>"),
        WORK("<aqua>Obra esperando entregas</aqua>"),
        RING("<aqua>Crescimento da vila</aqua>"),
        CRATE("<green>Para receber</green>");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** By kind, and the closest to {@code from} first; places in other worlds and tasks without one go last. */
    static Comparator<VillageTask> order(Location from) {
        return Comparator.comparing(VillageTask::kind).thenComparingDouble(t -> distance(from, t.at()));
    }

    private static double distance(Location from, Location to) {
        return from == null || to == null || to.getWorld() == null || !to.getWorld().equals(from.getWorld())
                ? Double.MAX_VALUE : from.distanceSquared(to);
    }
}
