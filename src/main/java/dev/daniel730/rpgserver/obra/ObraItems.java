package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.inventory.ItemStack;

import java.util.Set;

/** Material groups accepted by deliveries, and which terrain a building may replace. */
final class ObraItems {

    private static final Set<Material> STONE = Set.of(Material.STONE, Material.COBBLESTONE, Material.STONE_BRICKS,
            Material.MOSSY_COBBLESTONE, Material.ANDESITE, Material.DIORITE, Material.GRANITE, Material.DEEPSLATE,
            Material.COBBLED_DEEPSLATE, Material.TUFF);
    private static final Set<Material> FOOD = Set.of(Material.BREAD, Material.WHEAT, Material.CARROT, Material.POTATO,
            Material.BAKED_POTATO, Material.BEEF, Material.COOKED_BEEF, Material.PORKCHOP, Material.COOKED_PORKCHOP,
            Material.CHICKEN, Material.COOKED_CHICKEN, Material.MUTTON, Material.COOKED_MUTTON, Material.COD,
            Material.COOKED_COD, Material.SALMON, Material.COOKED_SALMON, Material.EGG);
    private static final Set<Material> GROUND = Set.of(Material.GRASS_BLOCK, Material.PODZOL,
            Material.MYCELIUM, Material.DIRT, Material.COARSE_DIRT, Material.ROOTED_DIRT, Material.MUD,
            Material.GRAVEL, Material.CLAY, Material.SANDSTONE,
            Material.RED_SANDSTONE, Material.CALCITE, Material.DRIPSTONE_BLOCK, Material.POINTED_DRIPSTONE,
            Material.SNOW, Material.SNOW_BLOCK, Material.POWDER_SNOW, Material.MOSS_BLOCK, Material.MOSS_CARPET,
            Material.MAGMA_BLOCK, Material.OBSIDIAN, Material.BEE_NEST, Material.SUGAR_CANE, Material.PUMPKIN,
            Material.MELON, Material.CACTUS, Material.BROWN_MUSHROOM, Material.RED_MUSHROOM,
            Material.PINK_PETALS, Material.TORCH, Material.WALL_TORCH, Material.LILY_PAD, Material.KELP,
            Material.KELP_PLANT, Material.SEAGRASS, Material.TALL_SEAGRASS, Material.DIRT_PATH);

    private static final Set<Material> GROWN = Set.of(Material.SUGAR_CANE, Material.CACTUS, Material.BAMBOO,
            Material.KELP, Material.KELP_PLANT, Material.NETHER_WART, Material.COCOA, Material.SWEET_BERRY_BUSH,
            Material.MELON, Material.PUMPKIN, Material.BROWN_MUSHROOM, Material.RED_MUSHROOM, Material.LILY_PAD);

    private ObraItems() {
    }

    static boolean matches(String key, Material m) {
        return switch (key) {
            case "LOGS" -> Tag.LOGS.isTagged(m);
            case "PLANKS" -> Tag.PLANKS.isTagged(m);
            case "WOOL" -> Tag.WOOL.isTagged(m);
            case "FLOWERS" -> Tag.FLOWERS.isTagged(m);
            case "SAND" -> Tag.SAND.isTagged(m);
            case "GLASS" -> m == Material.GLASS || m.name().endsWith("_STAINED_GLASS");
            case "STONE" -> STONE.contains(m);
            case "FOOD" -> FOOD.contains(m);
            default -> m.name().equals(key);
        };
    }

    /** Named or special items (Civs blueprints, enchanted gear) are never taken. */
    static boolean deliverable(String key, ItemStack stack) {
        return stack != null && !stack.isEmpty() && !stack.hasItemMeta() && matches(key, stack.getType());
    }

    static Material icon(String key) {
        return switch (key) {
            case ObraDefinition.COINS -> Material.GOLD_NUGGET;
            case ObraDefinition.HUNT -> Material.IRON_SWORD;
            case "LOGS" -> Material.OAK_LOG;
            case "PLANKS" -> Material.OAK_PLANKS;
            case "WOOL" -> Material.WHITE_WOOL;
            case "FLOWERS" -> Material.POPPY;
            case "GLASS" -> Material.GLASS;
            case "STONE" -> Material.COBBLESTONE;
            case "FOOD" -> Material.BREAD;
            default -> {
                Material m = Material.matchMaterial(key);
                yield m != null && m.isItem() ? m : Material.PAPER;
            }
        };
    }

    static String label(String key) {
        return switch (key) {
            case ObraDefinition.COINS -> "Moedas";
            case ObraDefinition.HUNT -> "Monstros derrotados";
            case "LOGS" -> "Troncos (qualquer madeira)";
            case "PLANKS" -> "Tábuas (qualquer madeira)";
            case "WOOL" -> "Lã (qualquer cor)";
            case "FLOWERS" -> "Flores";
            case "GLASS" -> "Vidro";
            case "SAND" -> "Areia";
            case "STONE" -> "Pedra (pedregulho, pedra, andesito, ardósia...)";
            case "FOOD" -> "Comida (carne, peixe, pão, trigo, legumes)";
            case "IRON_INGOT" -> "Barra de ferro";
            case "GOLD_INGOT" -> "Barra de ouro";
            case "WHEAT_SEEDS" -> "Sementes de trigo";
            default -> key.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        };
    }

    /** Ground and plants: in a finished building they still give what they always give. */
    static boolean harvest(Material m) {
        return m != Material.LAVA && (m.isAir() || Tag.REPLACEABLE.isTagged(m) || Tag.DIRT.isTagged(m)
                || Tag.FLOWERS.isTagged(m) || Tag.SAPLINGS.isTagged(m) || Tag.CROPS.isTagged(m)
                || GROWN.contains(m));
    }

    /** Terrain that a building may replace. Anything else is treated as somebody's work and kept. */
    static boolean natural(Material m) {
        return m.isAir() || m == Material.WATER || m == Material.LAVA || Tag.REPLACEABLE.isTagged(m)
                || Tag.DIRT.isTagged(m) || Tag.BASE_STONE_OVERWORLD.isTagged(m) || Tag.SAND.isTagged(m)
                || Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m) || Tag.FLOWERS.isTagged(m)
                || Tag.SAPLINGS.isTagged(m) || Tag.ICE.isTagged(m) || Tag.TERRACOTTA.isTagged(m)
                || m.name().endsWith("_ORE") || GROUND.contains(m);
    }
}
