package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/** What a building costs: the blocks Civs asks for, first from what the player has, then in coins. */
final class CivsCost {

    /** One need of the building and how it is paid. {@code coins} is what the missing blocks cost. */
    record Line(Material icon, Set<Material> items, int wanted, Map<Material, Integer> taken, int coins,
                boolean payable) {
        int have() {
            return taken.values().stream().mapToInt(Integer::intValue).sum();
        }

        boolean covered() {
            return payable || have() >= wanted;
        }
    }

    private CivsCost() {
    }

    static List<Line> lines(List<Map.Entry<Set<Material>, Integer>> needs, Material mark,
                            Map<Material, Integer> carried, ConfigurationSection config) {
        List<Set<Material>> items = new ArrayList<>();
        List<Integer> amounts = new ArrayList<>();
        boolean marked = false;
        for (Map.Entry<Set<Material>, Integer> need : needs) {
            Set<Material> any = new LinkedHashSet<>();
            need.getKey().forEach(m -> any.addAll(items(m)));
            items.add(any);
            boolean first = !marked && need.getKey().contains(mark); // the blueprint itself is one of the blocks
            marked |= first;
            amounts.add(need.getKey().contains(Material.WATER) ? 0 : need.getValue() - (first ? 1 : 0));
        }
        List<Map<Material, Integer>> taken = allocate(items, amounts, carried);
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < needs.size(); i++) {
            int missing = amounts.get(i) - taken.get(i).values().stream().mapToInt(Integer::intValue).sum();
            double price = price(needs.get(i).getKey(), config);
            if (amounts.get(i) > 0) {
                out.add(new Line(icon(items.get(i), taken.get(i)), items.get(i), amounts.get(i), taken.get(i),
                        price < 0 ? 0 : (int) Math.ceil(price * missing), missing == 0 || price >= 0));
            }
        }
        return out;
    }

    /** Pickiest needs choose first, and each one takes from the biggest pile it accepts. */
    static <T> List<Map<T, Integer>> allocate(List<Set<T>> any, List<Integer> amounts, Map<T, Integer> carried) {
        Map<T, Integer> left = new HashMap<>(carried);
        List<Map<T, Integer>> out = new ArrayList<>();
        any.forEach(a -> out.add(new LinkedHashMap<>()));
        IntStream.range(0, any.size()).boxed().sorted(Comparator.comparingInt((Integer i) -> any.get(i).size())
                .thenComparingInt(amounts::get)).forEach(i -> {
                    int missing = amounts.get(i);
                    List<T> piles = new ArrayList<>(left.keySet().stream().filter(any.get(i)::contains).toList());
                    piles.sort(Comparator.comparingInt((T t) -> -left.get(t)).thenComparing(String::valueOf));
                    for (T pile : piles) {
                        int n = Math.min(missing, left.get(pile));
                        if (n > 0) {
                            out.get(i).put(pile, n);
                            left.merge(pile, -n, Integer::sum);
                            missing -= n;
                        }
                    }
                });
        return out;
    }

    /** Coins for one block of a need, or -1 when it has to be delivered. */
    private static double price(Set<Material> any, ConfigurationSection config) {
        List<String> never = config.getStringList("no-coins");
        return any.stream().map(Material::name).filter(n -> !never.contains(n)).mapToDouble(n -> price(n, config))
                .min().orElse(-1);
    }

    private static double price(String name, ConfigurationSection config) {
        ConfigurationSection prices = config.getConfigurationSection("prices");
        if (prices == null) {
            return 2;
        }
        for (String key : prices.getKeys(false)) {
            if (key.equals(name) || key.startsWith("_") && name.endsWith(key)) {
                return prices.getDouble(key);
            }
        }
        return prices.getDouble("default", 2);
    }

    /** Items a player would use to put this block in the world. */
    private static Set<Material> items(Material block) {
        return switch (block) {
            case WATER -> Set.of();
            case LAVA -> Set.of(Material.LAVA_BUCKET);
            case FARMLAND, DIRT_PATH, GRASS_BLOCK -> Set.of(Material.GRASS_BLOCK, Material.DIRT);
            case WHEAT -> Set.of(Material.WHEAT_SEEDS, Material.WHEAT);
            case BEETROOTS -> Set.of(Material.BEETROOT_SEEDS, Material.BEETROOT);
            default -> {
                Material item = block.isItem() || !block.isBlock() ? block
                        : block.createBlockData().getPlacementMaterial();
                yield item.isAir() ? Set.of() : Set.of(item);
            }
        };
    }

    private static Material icon(Set<Material> items, Map<Material, Integer> taken) {
        return taken.isEmpty() ? items.stream().filter(Material::isItem).findFirst().orElse(Material.PAPER)
                : taken.keySet().iterator().next();
    }

    /** Plain blocks among the stacks; named, enchanted or special items are left alone. */
    static Map<Material, Integer> carried(Iterable<ItemStack> stacks) {
        Map<Material, Integer> out = new HashMap<>();
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty() && !stack.hasItemMeta()) {
                out.merge(stack.getType(), stack.getAmount(), Integer::sum);
            }
        }
        return out;
    }
}
