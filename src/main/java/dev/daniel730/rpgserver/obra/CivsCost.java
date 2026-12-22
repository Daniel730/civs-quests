package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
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

    /** One need of the building and how it is paid. {@code coins} is what the missing items cost. */
    record Line(Material icon, Set<Material> items, int wanted, Map<Material, Integer> taken, int coins,
                boolean payable) {
        int have() {
            return sum(taken);
        }

        boolean covered() {
            return payable || have() >= wanted;
        }
    }

    /** {@code reused}: items of the building that stood there and go into the new one. */
    record Bill(List<Line> lines, Map<Material, Integer> reused) {
        int coins() {
            return lines.stream().mapToInt(Line::coins).sum();
        }

        boolean covered() {
            return lines.stream().allMatch(Line::covered);
        }

        Map<Material, Integer> taken() {
            Map<Material, Integer> out = new LinkedHashMap<>();
            lines.forEach(l -> l.taken().forEach((m, n) -> out.merge(m, n, Integer::sum)));
            return out;
        }
    }

    private CivsCost() {
    }

    /** {@code standing}: items that come out of the building it replaces, used before the ones carried. */
    static Bill bill(List<Map.Entry<Set<Material>, Integer>> needs, Material mark, Map<Material, Integer> standing,
                     Map<Material, Integer> carried, ConfigurationSection config) {
        List<Set<Material>> items = new ArrayList<>();
        List<Integer> amounts = new ArrayList<>();
        boolean marked = false;
        for (Map.Entry<Set<Material>, Integer> need : needs) {
            Set<Material> any = new LinkedHashSet<>();
            need.getKey().forEach(m -> any.addAll(items(m)));
            items.add(any);
            boolean first = !marked && need.getKey().contains(mark); // the blueprint itself is one of them
            marked |= first;
            amounts.add(any.isEmpty() ? 0 : count(need) - (first ? 1 : 0));
        }
        Map<Material, Integer> reused = new HashMap<>();
        List<Map<Material, Integer>> known = allocate(items, amounts, standing);
        for (int i = 0; i < known.size(); i++) {
            amounts.set(i, amounts.get(i) - sum(known.get(i)));
            known.get(i).forEach((m, n) -> reused.merge(m, n, Integer::sum));
        }
        List<Map<Material, Integer>> taken = allocate(items, amounts, carried);
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < needs.size(); i++) {
            if (amounts.get(i) > 0) {
                int missing = amounts.get(i) - sum(taken.get(i));
                double price = price(items.get(i), config);
                lines.add(new Line(icon(items.get(i), taken.get(i)), items.get(i), amounts.get(i), taken.get(i),
                        price < 0 ? 0 : (int) Math.ceil(price * missing), missing == 0 || price >= 0));
            }
        }
        return new Bill(lines, reused);
    }

    /** Civs counts blocks, and a bed or a door is one item for two of them. */
    private static int count(Map.Entry<Set<Material>, Integer> need) {
        boolean pairs = need.getKey().stream().allMatch(m -> Tag.BEDS.isTagged(m) || Tag.DOORS.isTagged(m));
        return pairs ? (need.getValue() + 1) / 2 : need.getValue();
    }

    private static int sum(Map<?, Integer> amounts) {
        return amounts.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Pickiest needs choose first, and each one takes from the biggest pile it accepts. */
    static <T> List<Map<T, Integer>> allocate(List<Set<T>> any, List<Integer> amounts, Map<T, Integer> piles) {
        Map<T, Integer> left = new HashMap<>(piles);
        List<Map<T, Integer>> out = new ArrayList<>();
        any.forEach(a -> out.add(new LinkedHashMap<>()));
        IntStream.range(0, any.size()).boxed().sorted(Comparator.comparingInt((Integer i) -> any.get(i).size())
                .thenComparingInt(amounts::get)).forEach(i -> {
                    int missing = amounts.get(i);
                    List<T> fit = new ArrayList<>(left.keySet().stream().filter(any.get(i)::contains).toList());
                    fit.sort(Comparator.comparingInt((T t) -> -left.get(t)).thenComparing(String::valueOf));
                    for (T pile : fit) {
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

    /** Coins for one item of a need, or -1 when it has to be delivered. */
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

    /** Items a player would use to put this block in the world. Water is for free. */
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
    static Map<Material, Integer> plain(Collection<ItemStack> stacks) {
        Map<Material, Integer> out = new HashMap<>();
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty() && !stack.hasItemMeta()) {
                out.merge(stack.getType(), stack.getAmount(), Integer::sum);
            }
        }
        return out;
    }
}
