package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Blocks a generated building is made of. The generator writes roles such as "@wall" or "@wood_door[...]". */
record CivsLook(String id, String name, String icon, Map<String, String> blocks) {

    static final List<String> COLORS = List.of("red", "orange", "yellow", "lime", "green", "cyan", "light_blue",
            "blue", "purple", "magenta", "pink", "white", "light_gray", "gray", "black", "brown");
    static final List<String> COLOR_NAMES = List.of("Vermelho", "Laranja", "Amarelo", "Lima", "Verde", "Ciano",
            "Azul-claro", "Azul", "Roxo", "Magenta", "Rosa", "Branco", "Cinza-claro", "Cinza", "Preto", "Castanho");

    static Map<String, CivsLook> parse(ConfigurationSection root) {
        Map<String, CivsLook> out = new LinkedHashMap<>();
        if (root != null) {
            for (String id : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(id);
                Map<String, String> blocks = new LinkedHashMap<>();
                for (String role : List.of("wall", "wall2", "frame", "base", "roof", "floor", "wood", "color", "leaf",
                        "post")) {
                    blocks.put(role, s.getString(role, "").toLowerCase(Locale.ROOT));
                }
                out.put(id, new CivsLook(id, s.getString("name", id), s.getString("icon", blocks.get("wall")), blocks));
            }
        }
        return out;
    }

    CivsLook withColor(String color) {
        Map<String, String> changed = new LinkedHashMap<>(blocks);
        changed.put("color", color);
        return new CivsLook(id, name, icon, changed);
    }

    /** Full block of a stair name: "oak_stairs" to "oak_planks", "brick_stairs" to "bricks". */
    private static String full(String roof) {
        return switch (roof) {
            case "brick", "stone_brick", "mud_brick", "prismarine_brick" -> roof + "s";
            case "sandstone", "red_sandstone", "dark_prismarine", "cobblestone" -> roof;
            case "quartz", "purpur" -> roof + "_block";
            default -> roof + "_planks";
        };
    }

    /** Stairs and slabs that go with the footing, by their name without the ending. */
    private static String step(String base) {
        return switch (base) {
            case "mud_bricks" -> "mud_brick";
            case "light_gray_concrete" -> "andesite";
            case "snow_block" -> "quartz";
            case "purple_concrete" -> "purpur";
            default -> base; // stones have their own
        };
    }

    /** Real block state of a role; anything that is not a role comes back unchanged. */
    String block(String state) {
        if (!state.startsWith("@")) {
            return state;
        }
        String name = ObraGrid.name(state);
        String rest = state.substring(name.length());
        if (name.startsWith("@step")) {
            return step(blocks.get("base")) + name.substring(5) + rest;
        }
        if (name.equals("@roof") || name.equals("@rib")) {
            return full(blocks.get("roof"));
        }
        if (name.equals("@trim")) {
            return blocks.get("wood") + "_planks";
        }
        if (name.equals("@leaf")) {
            return blocks.get("leaf") + (blocks.get("leaf").endsWith("_leaves") ? "[persistent=true]" : "");
        }
        if (name.equals("@frame")) {
            String frame = blocks.get("frame");
            boolean turns = frame.endsWith("_log") || frame.endsWith("_stem") || frame.endsWith("_pillar");
            return frame + (turns ? rest : "");
        }
        int cut = name.indexOf('_');
        String role = cut < 0 ? name.substring(1) : name.substring(1, cut);
        return blocks.get(role) + (cut < 0 ? "" : name.substring(cut)) + rest;
    }
}
