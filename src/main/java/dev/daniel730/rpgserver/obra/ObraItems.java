package dev.daniel730.rpgserver.obra;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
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
            Material.KELP_PLANT, Material.SEAGRASS, Material.TALL_SEAGRASS, Material.DIRT_PATH,
            Material.BAMBOO, Material.BAMBOO_SAPLING, Material.SWEET_BERRY_BUSH, Material.AZALEA,
            Material.FLOWERING_AZALEA, Material.BIG_DRIPLEAF, Material.BIG_DRIPLEAF_STEM, Material.SMALL_DRIPLEAF,
            Material.SPORE_BLOSSOM, Material.CAVE_VINES, Material.CAVE_VINES_PLANT, Material.COCOA, Material.COBWEB,
            Material.BROWN_MUSHROOM_BLOCK, Material.RED_MUSHROOM_BLOCK, Material.MUSHROOM_STEM,
            Material.MANGROVE_ROOTS, Material.MUDDY_MANGROVE_ROOTS, Material.CACTUS_FLOWER, Material.WILDFLOWERS,
            Material.FIREFLY_BUSH, Material.LEAF_LITTER, Material.PALE_MOSS_BLOCK, Material.PALE_MOSS_CARPET,
            Material.PALE_HANGING_MOSS, Material.CREAKING_HEART);

    private static final Set<Material> GROWN = Set.of(Material.SUGAR_CANE, Material.CACTUS, Material.BAMBOO,
            Material.KELP, Material.KELP_PLANT, Material.NETHER_WART, Material.COCOA, Material.SWEET_BERRY_BUSH,
            Material.MELON, Material.PUMPKIN, Material.BROWN_MUSHROOM, Material.RED_MUSHROOM, Material.LILY_PAD);

    private static final Set<Material> UTILITY_DROPS = Set.of(Material.CHEST, Material.TRAPPED_CHEST, Material.BARREL,
            Material.CRAFTING_TABLE, Material.FURNACE, Material.SMOKER, Material.BLAST_FURNACE, Material.TORCH,
            Material.WALL_TORCH, Material.LANTERN, Material.SOUL_TORCH, Material.SOUL_WALL_TORCH, Material.SOUL_LANTERN,
            Material.HAY_BLOCK, Material.COMPOSTER, Material.CAULDRON, Material.LOOM, Material.STONECUTTER,
            Material.GRINDSTONE, Material.LECTERN, Material.SMITHING_TABLE, Material.CARTOGRAPHY_TABLE,
            Material.FLETCHING_TABLE, Material.BEEHIVE, Material.BEE_NEST);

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

    /** How much of it the player carries. */
    static int count(Player player, String key) {
        int sum = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            sum += deliverable(key, stack) ? stack.getAmount() : 0;
        }
        return sum;
    }

    /** Takes up to {@code amount} from the player and tells how much that was. */
    static int take(Player player, String key, int amount) {
        ItemStack[] contents = player.getInventory().getStorageContents();
        int taken = 0;
        for (int i = 0; i < contents.length && taken < amount; i++) {
            if (deliverable(key, contents[i])) {
                int n = Math.min(contents[i].getAmount(), amount - taken);
                contents[i].setAmount(contents[i].getAmount() - n);
                taken += n;
            }
        }
        player.getInventory().setStorageContents(contents);
        return taken;
    }

    /** "BREAD:8", or null when there is no such item. */
    static ItemStack stack(String thing) {
        String[] parts = thing.split(":");
        Material m = Material.matchMaterial(parts[0]);
        return m == null || !m.isItem() ? null : new ItemStack(m, parts.length > 1 ? Integer.parseInt(parts[1]) : 1);
    }

    /** What does not fit lands at the player's feet. */
    static void give(Player player, ItemStack stack) {
        player.getInventory().addItem(stack).values().forEach(left ->
                player.getWorld().dropItem(player.getLocation(), left));
    }

    /** Several materials count as the same thing. */
    static boolean group(String key) {
        return Material.getMaterial(key) == null;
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
            case "SAND" -> Material.SAND;
            case "FOOD" -> Material.BREAD;
            default -> {
                Material m = Material.matchMaterial(key);
                yield m != null && m.isItem() ? m : Material.PAPER;
            }
        };
    }

    /** What players read; plain materials keep the game's own name, so everybody reads it in their language. */
    static Component name(String key) {
        String name = switch (key) {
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
            default -> null;
        };
        return name != null ? Component.text(name) : Component.translatable(icon(key).translationKey());
    }

    /** Ground and plants: in a finished building they still give what they always give. */
    static boolean harvest(Material m) {
        return m != Material.LAVA && (m.isAir() || Tag.REPLACEABLE.isTagged(m) || Tag.DIRT.isTagged(m)
                || Tag.FLOWERS.isTagged(m) || Tag.SAPLINGS.isTagged(m) || Tag.CROPS.isTagged(m)
                || GROWN.contains(m));
    }

    /** Common utility blocks, beds and leaves that always drop normally when broken. */
    static boolean isUtilityDrop(Material m) {
        String name = m.name();
        return UTILITY_DROPS.contains(m) || name.endsWith("_BED") || name.endsWith("_LEAVES");
    }

    /** Blocks that drop normally when broken (harvestable plants/ground plus common utilities, beds and leaves). */
    static boolean droppable(Material m) {
        return isUtilityDrop(m) || harvest(m);
    }

    /** Small things that people leave on the ground; a great work that needs the place gives them back. */
    static boolean loose(Material m) {
        return m == Material.CRAFTING_TABLE || m == Material.TORCH || m == Material.WALL_TORCH
                || m == Material.SOUL_TORCH || m == Material.SOUL_WALL_TORCH
                || m == Material.REDSTONE_TORCH || m == Material.REDSTONE_WALL_TORCH
                || m == Material.SCAFFOLDING || light(m);
    }

    /** Full blocks that people sink into the ground for light: on its own in the open, one is not a building. */
    static boolean light(Material m) {
        return switch (m) {
            case GLOWSTONE, SEA_LANTERN, SHROOMLIGHT, REDSTONE_LAMP, JACK_O_LANTERN, OCHRE_FROGLIGHT,
                 VERDANT_FROGLIGHT, PEARLESCENT_FROGLIGHT -> true;
            default -> false;
        };
    }

    /** Wood that no tree of this world is made of: somebody put it there. */
    static boolean worked(Material m) {
        String name = m.name();
        return name.startsWith("STRIPPED_") || name.endsWith("_WOOD") || name.endsWith("_HYPHAE")
                || name.equals("CRIMSON_STEM") || name.equals("WARPED_STEM");
    }

    /** What people pave a path with by hand. */
    static boolean cobble(Material m) {
        return switch (m) {
            case COBBLESTONE, COBBLESTONE_SLAB, COBBLESTONE_STAIRS, MOSSY_COBBLESTONE, MOSSY_COBBLESTONE_SLAB,
                 MOSSY_COBBLESTONE_STAIRS -> true;
            default -> false;
        };
    }

    static boolean slabOrStair(Material m) {
        String name = m.name();
        return name.endsWith("_SLAB") || name.endsWith("_STAIRS");
    }

    /** Path/ground paving blocks placed by players in the open (safe to replace outside Civs regions/obras). */
    static boolean paving(Material m) {
        if (cobble(m) || slabOrStair(m)) {
            return true;
        }
        return switch (m) {
            case POLISHED_BLACKSTONE_BRICKS, STONE_BRICKS, MOSSY_STONE_BRICKS, CRACKED_STONE_BRICKS, CHISELED_STONE_BRICKS,
                 COBBLED_DEEPSLATE, DEEPSLATE_BRICKS, CRACKED_DEEPSLATE_BRICKS, DEEPSLATE_TILES,
                 POLISHED_ANDESITE, POLISHED_DIORITE, POLISHED_GRANITE, POLISHED_DEEPSLATE,
                 POLISHED_TUFF, TUFF_BRICKS, SMOOTH_STONE, SANDSTONE, SMOOTH_SANDSTONE, CUT_SANDSTONE,
                 MUD_BRICKS, BRICKS, PACKED_MUD, GRAVEL, COARSE_DIRT, DIRT_PATH -> true;
            default -> false;
        };
    }

    /** The ground itself: dirt, rock, sand, ores. Under a building anything else belongs to it. */
    static boolean earth(Material m) {
        return natural(m) && !Tag.LOGS.isTagged(m) && m != Material.MAGMA_BLOCK && m != Material.OBSIDIAN
                && m != Material.PUMPKIN && m != Material.MELON;
    }

    /** Terrain that a building may replace. Anything else is treated as somebody's work and kept. */
    static boolean natural(Material m) {
        return m.isAir() || m == Material.WATER || m == Material.LAVA || Tag.REPLACEABLE.isTagged(m)
                || Tag.DIRT.isTagged(m) || Tag.BASE_STONE_OVERWORLD.isTagged(m) || Tag.SAND.isTagged(m)
                || Tag.LOGS.isTagged(m) && !worked(m) || Tag.LEAVES.isTagged(m) || Tag.FLOWERS.isTagged(m)
                || Tag.SAPLINGS.isTagged(m) || Tag.ICE.isTagged(m) || Tag.TERRACOTTA.isTagged(m)
                || m.name().endsWith("_ORE") || GROUND.contains(m);
    }
}
