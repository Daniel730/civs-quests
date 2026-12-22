package dev.daniel730.rpgserver.storage;

import org.bukkit.Material;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a storage chest holds. The names are the ones players already wrote on the signs of their chests; the order
 * of the constants matters only to {@link #of}, where the first match wins.
 */
enum StorageCategory {
    TOOLS("Ferramentas", "ferramenta", "ferramentas", "armas", "armaduras", "equipamento", "equipamentos"),
    REDSTONE("Redstone", "redstone", "mecanismos"),
    ORES("Minérios", "minerio", "minerios", "metais", "metal"),
    FOOD("Comida", "comida", "comidas", "alimentos"),
    MOBS("Monstros", "monstro", "monstros", "mobs", "pocoes"),
    ANIMALS("Animais", "animal", "animais", "la"),
    WOOD("Madeira", "madeira", "madeiras"),
    PLANTS("Plantas", "planta", "plantas", "sementes", "flores"),
    EARTH("Terra", "terra", "terras", "areia"),
    STONE("Pedra", "pedra", "pedras"),
    BUILDING("Construção", "construcao", "construcoes", "blocos", "decoracao"),
    OTHER("Outros", "outro", "outros", "diversos", "geral");

    private static final Pattern FURNITURE = Pattern.compile("GLOWSTONE|GRINDSTONE|STONECUTTER|LODESTONE");
    private static final Pattern TOOL = Pattern.compile(".*_(SWORD|AXE|PICKAXE|SHOVEL|HOE|SPEAR|HELMET|CHESTPLATE"
            + "|LEGGINGS|BOOTS|HORSE_ARMOR|NAUTILUS_ARMOR|ON_A_STICK)|BOW|CROSSBOW|TRIDENT|MACE|SHIELD|ELYTRA|SHEARS"
            + "|FISHING_ROD|FLINT_AND_STEEL|BRUSH|SPYGLASS|COMPASS|RECOVERY_COMPASS|CLOCK|LEAD|NAME_TAG|SADDLE|WOLF_ARMOR"
            + "|(SPECTRAL_|TIPPED_)?ARROW|TOTEM_OF_UNDYING|.*BUCKET");
    private static final Pattern CIRCUIT = Pattern.compile("REDSTONE.*|REPEATER|COMPARATOR|(STICKY_)?PISTON|OBSERVER"
            + "|DISPENSER|DROPPER|HOPPER|CRAFTER|LEVER|TRIPWIRE_HOOK|DAYLIGHT_DETECTOR|TARGET|SCULK_SENSOR"
            + "|CALIBRATED_SCULK_SENSOR|TNT|NOTE_BLOCK|LIGHTNING_ROD|.*(_BUTTON|_PRESSURE_PLATE|RAIL|MINECART)");
    private static final Pattern ORE = Pattern.compile("(RAW_|DEEPSLATE_)?(COAL|IRON|COPPER|GOLD|DIAMOND|EMERALD|LAPIS"
            + "|LAPIS_LAZULI|QUARTZ|NETHERITE)(_INGOT|_NUGGET|_SCRAP|_BLOCK|_ORE)?|.*_ORE|CHARCOAL|ANCIENT_DEBRIS"
            + "|AMETHYST_(SHARD|BLOCK|CLUSTER)|.*_UPGRADE_SMITHING_TEMPLATE");
    private static final Pattern MOB = Pattern.compile("ROTTEN_FLESH|BONE|BONE_MEAL|BONE_BLOCK|STRING|SPIDER_EYE"
            + "|FERMENTED_SPIDER_EYE|GUNPOWDER|SLIME_BALL|SLIME_BLOCK|MAGMA_CREAM|BLAZE_(ROD|POWDER)|BREEZE_ROD"
            + "|ENDER_(PEARL|EYE)|GHAST_TEAR|PHANTOM_MEMBRANE|PRISMARINE_(SHARD|CRYSTALS)|SHULKER_SHELL|WITHER_ROSE"
            + "|NETHER_STAR|DRAGON_BREATH|COBWEB|ECHO_SHARD|WIND_CHARGE|FIRE_CHARGE|GLOWSTONE_DUST|NETHER_WART"
            + "|EXPERIENCE_BOTTLE|GLASS_BOTTLE|.*(_SKULL|_HEAD|POTION|_SPAWN_EGG)");
    private static final Pattern ANIMAL = Pattern.compile("LEATHER|RABBIT_(HIDE|FOOT)|FEATHER|(GLOW_)?INK_SAC"
            + "|HONEYCOMB|(TURTLE|ARMADILLO)_SCUTE|(BLUE_|BROWN_)?EGG|NAUTILUS_SHELL|HEART_OF_THE_SEA|.*_WOOL");
    private static final Pattern PLANT = Pattern.compile(".*(_SAPLING|LEAVES|_SEEDS|_PROPAGULE|_TULIP|_BUSH|_FUNGUS"
            + "|_ROOTS|VINE|VINES|LICHEN|FERN|GRASS|PETALS|CORAL|CORAL_FAN|LEAF_LITTER|DRIPLEAF|AZALEA|_FLOWER)"
            + "|DANDELION|POPPY|ALLIUM|AZURE_BLUET|BLUE_ORCHID|OXEYE_DAISY|CORNFLOWER|LILY_OF_THE_VALLEY|LILY_PAD"
            + "|LILAC|PEONY|SUNFLOWER|TORCHFLOWER|PITCHER_(PLANT|POD)|WILDFLOWERS|.*EYEBLOSSOM|SPORE_BLOSSOM|CACTUS"
            + "|BAMBOO|SUGAR_CANE|KELP|SEAGRASS|SEA_PICKLE|WHEAT|HAY_BLOCK|PUMPKIN|CARVED_PUMPKIN|MELON|COCOA_BEANS"
            + "|MOSS_(BLOCK|CARPET)|(RED|BROWN)_MUSHROOM|MUSHROOM_STEM|.*_MUSHROOM_BLOCK|DEAD_BUSH|BUSH");
    private static final Pattern FOOD_EXTRA = Pattern.compile("SUGAR|CAKE|HONEY_BLOCK");
    private static final Pattern LUMBER = Pattern.compile("(STRIPPED_)?.*(_LOG|_WOOD|_STEM|_HYPHAE|_PLANKS)"
            + "|(STRIPPED_)?BAMBOO_BLOCK|BAMBOO_MOSAIC|STICK|(OAK|SPRUCE|BIRCH|JUNGLE|ACACIA|DARK_OAK|MANGROVE|CHERRY"
            + "|PALE_OAK|CRIMSON|WARPED|BAMBOO)_(MOSAIC_)?(SLAB|STAIRS|FENCE|FENCE_GATE|DOOR|TRAPDOOR)");
    private static final Pattern SOIL = Pattern.compile("(COARSE_|ROOTED_)?DIRT|GRASS_BLOCK|PODZOL|MYCELIUM|(PACKED_)?MUD"
            + "|MUDDY_MANGROVE_ROOTS|CLAY|CLAY_BALL|FLINT|SNOWBALL|SNOW|SNOW_BLOCK|(PACKED_|BLUE_)?ICE|(RED_|SOUL_)?SAND"
            + "|SOUL_SOIL|GRAVEL|.*_NYLIUM");
    private static final Pattern ROCK = Pattern.compile(".*(STONE|DEEPSLATE|GRANITE|DIORITE|ANDESITE|TUFF|CALCITE|BASALT"
            + "|OBSIDIAN|NETHERRACK|MAGMA_BLOCK|PRISMARINE|PURPUR|NETHER_BRICK).*");

    private final String label;
    private final List<String> signs;

    StorageCategory(String label, String... signs) {
        this.label = label;
        this.signs = List.of(signs);
    }

    String label() {
        return label;
    }

    static StorageCategory of(Material material) {
        return of(material.name(), material.isEdible(), material.isBlock());
    }

    static StorageCategory of(String name, boolean edible, boolean block) {
        if (matches(FURNITURE, name)) {
            return BUILDING;
        }
        if (matches(CIRCUIT, name)) {
            return REDSTONE;
        }
        if (matches(TOOL, name)) {
            return TOOLS;
        }
        if (matches(ORE, name)) {
            return ORES;
        }
        if (matches(MOB, name)) {
            return MOBS;
        }
        if (matches(ANIMAL, name)) {
            return ANIMALS;
        }
        if (edible || matches(FOOD_EXTRA, name)) {
            return FOOD;
        }
        if (matches(LUMBER, name)) {
            return WOOD;
        }
        if (matches(PLANT, name)) {
            return PLANTS;
        }
        if (matches(SOIL, name)) {
            return EARTH;
        }
        if (matches(ROCK, name)) {
            return STONE;
        }
        return block ? BUILDING : OTHER;
    }

    private static boolean matches(Pattern pattern, String name) {
        return pattern.matcher(name).matches();
    }

    /** Category written on a sign, with or without accents and a number, or null for any other text. */
    static StorageCategory fromSign(String text) {
        String plain = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").strip();
        for (StorageCategory category : values()) {
            if (category.signs.contains(plain)) {
                return category;
            }
        }
        return null;
    }

    static StorageCategory byName(String name) {
        for (StorageCategory category : values()) {
            if (category.name().equals(name)) {
                return category;
            }
        }
        return null;
    }
}
