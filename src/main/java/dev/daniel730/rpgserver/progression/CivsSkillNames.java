package dev.daniel730.rpgserver.progression;

import java.util.Locale;
import java.util.Map;

/** Names of Civs' own skills, the same ones its skills menu shows. */
public final class CivsSkillNames {

    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("armor", "Armadura"),
            Map.entry("axe", "Machados"),
            Map.entry("bow", "Arcos"),
            Map.entry("building", "Construção"),
            Map.entry("crafting", "Fabricação"),
            Map.entry("crossbow", "Bestas"),
            Map.entry("enchant", "Encantamento"),
            Map.entry("exploration", "Exploração"),
            Map.entry("fishing", "Pesca"),
            Map.entry("food", "Comida"),
            Map.entry("mining", "Mineração"),
            Map.entry("potion", "Poções"),
            Map.entry("shield", "Escudos"),
            Map.entry("sword", "Espadas"),
            Map.entry("trident", "Tridente"));

    private CivsSkillNames() {
    }

    public static String of(String skill) {
        return NAMES.getOrDefault(skill.toLowerCase(Locale.ROOT), skill);
    }
}
