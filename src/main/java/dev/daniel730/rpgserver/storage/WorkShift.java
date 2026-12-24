package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.storage.WorkBox.Good;
import dev.daniel730.rpgserver.storage.WorkBox.Stack;
import dev.daniel730.rpgserver.storage.WorkRecipe.Need;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * What the residents carry in one shift: tools and supplies to the buildings that stopped, the harvest to the
 * warehouse, and what is left over to the market. Knows nothing about the world, so that the rules that matter, never
 * making or losing an item and never earning more than the day allows, can be tested on their own.
 */
final class WorkShift<K> {

    static final int SELLS = 2;
    static final int CRAFTS = 3;
    /** How many of something that does not stack, such as tools, are worth keeping. */
    private static final int KEEP_TOOLS = 8;
    private static final int SUPPLIES = 128;
    private static final int MOST_CYCLES = 8;
    private static final int CRAFT_DEPTH = 2;

    enum Kind { HARVEST, SUPPLY, SALE }

    /** {@code from} and {@code to} are buildings; null is the warehouse or, for a sale, the market. */
    record Trip(Kind kind, String from, String to, Material item, int amount, double coins, boolean crafted) { }

    /**
     * @param input    chest the building works from
     * @param stores   its other chests, where a farm leaves the harvest
     * @param supplied whether things may be brought to it
     */
    record Site<K>(String id, WorkBox<K> input, List<WorkBox<K>> stores, List<WorkRecipe> recipes, boolean supplied) {
        List<WorkBox<K>> boxes() {
            List<WorkBox<K>> out = new ArrayList<>(stores);
            out.add(input);
            return out;
        }
    }

    /**
     * @param loads   trips in this shift
     * @param coins   what may still be earned today
     * @param keep    the warehouse gets the harvest until it has this many of the item; the rest is for sale
     * @param reserve what the buildings must leave in the warehouse for the players
     * @param prices  coins for one of each item at the market
     */
    record Rules(int level, int loads, double coins, int keep, int reserve, int minLoad, int maxLoad,
                 Map<Material, Double> prices) { }

    /** One way of crafting: what goes in each cell of the table, and how many come out. */
    record Formula(List<Set<Material>> cells, int makes) { }

    interface Goods<K> {

        /** The kind of chest of the warehouse where the item belongs. */
        StorageCategory category(Material type);
        Good<K> of(Material type);

        List<Formula> formulas(Material type);
    }

    private final List<Site<K>> sites;
    private final List<WorkBox<K>> shelves;
    private final Rules rules;
    private final Goods<K> goods;
    private final List<Trip> trips = new ArrayList<>();
    /** Items made (more than zero), and used in crafting or sold (less than zero). */
    private final Map<K, Integer> ledger = new HashMap<>();
    /** What each item is worth to the buildings that pay for it. */
    private final Map<Material, Double> worth = new HashMap<>();
    /** Taken by Civs from the warehouse to make tools without end. */
    private final Set<Material> devoured = new HashSet<>();
    private double coins;
    private int loads;

    WorkShift(List<Site<K>> sites, List<WorkBox<K>> shelves, Rules rules, Goods<K> goods) {
        this.sites = sites;
        this.shelves = shelves;
        this.rules = rules;
        this.goods = goods;
        this.coins = rules.coins();
        for (Site<K> site : sites) {
            for (WorkRecipe recipe : site.supplied() ? site.recipes() : List.<WorkRecipe>of()) {
                for (Need need : recipe.uses()) {
                    if (recipe.payout() > 0) {
                        need.any().forEach((type, n) ->
                                worth.merge(type, recipe.payout() / recipe.uses().size() / n, Math::max));
                    } else if (need.delivered() && makesTools(recipe)) {
                        devoured.addAll(need.any().keySet());
                    }
                }
            }
        }
    }

    List<Trip> run() {
        int supplies = (rules.loads() + 1) / 2;
        for (Site<K> site : sites) {
            if (loads < supplies) {
                supply(site);
            }
        }
        List<Site<K>> fullest = new ArrayList<>(sites);
        fullest.sort(Comparator.comparingDouble(this::emptiness));
        for (Site<K> site : fullest) {
            if (loads < rules.loads()) {
                harvest(site);
            }
        }
        for (Site<K> site : sites) {
            if (loads < rules.loads()) {
                supply(site);
            }
        }
        return trips;
    }

    Map<K, Integer> ledger() {
        return ledger;
    }

    int loads() {
        return loads;
    }

    /** Coins of today used up by this shift. */
    double used() {
        return rules.coins() - coins;
    }

    private double emptiness(Site<K> site) {
        List<WorkBox<K>> boxes = site.stores().isEmpty() ? List.of(site.input()) : site.stores();
        return boxes.stream().mapToInt(WorkBox::free).sum()
                / (double) boxes.stream().mapToInt(WorkBox::size).sum();
    }

    // ---- to the buildings -----------------------------------------------------

    private void supply(Site<K> site) {
        if (!site.supplied() || site.input().free() == 0) {
            return;
        }
        List<WorkRecipe> byTool = site.recipes().stream().filter(r -> r.uses().isEmpty() && !r.tools().isEmpty()).toList();
        if (!byTool.isEmpty() && byTool.stream().noneMatch(r -> r.tools().stream().allMatch(n -> has(site, n)))) {
            // one tool is enough: the plainest at hand, or else the plainest that can be made
            for (boolean craft : new boolean[]{false, true}) {
                for (WorkRecipe recipe : byTool) {
                    if (attempt(() -> bring(site, recipe, 1, craft))) {
                        return;
                    }
                }
            }
        }
        for (WorkRecipe recipe : site.recipes()) {
            if (recipe.uses().isEmpty() || makesTools(recipe) || !wanted(site, recipe)
                    || recipe.uses().stream().allMatch(n -> has(site, n))
                    && recipe.tools().stream().allMatch(n -> has(site, n))) {
                continue;
            }
            int cycles = Math.clamp(SUPPLIES / recipe.uses().stream().flatMap(n -> n.any().values().stream())
                    .mapToInt(n -> n).max().orElse(1), 1, MOST_CYCLES);
            if (recipe.payout() > 0) {
                cycles = (int) Math.min(cycles, coins / recipe.payout());
            }
            for (int c = cycles; c > 0; c = c > 1 ? 1 : 0) {
                int times = c;
                if (attempt(() -> bring(site, recipe, times, true))) {
                    coins -= recipe.payout() * times;
                    return;
                }
            }
        }
    }

    private boolean makesTools(WorkRecipe recipe) {
        return recipe.makes().stream().anyMatch(m -> goods.of(m).max() == 1);
    }

    /** False when there is already plenty of what the recipe makes. */
    private boolean wanted(Site<K> site, WorkRecipe recipe) {
        return recipe.makes().isEmpty() || recipe.makes().stream()
                .anyMatch(m -> stored(m) + count(site.boxes(), m) < keep(m));
    }

    private static <K> boolean has(Site<K> site, Need need) {
        return need.any().entrySet().stream().anyMatch(e -> site.input().count(e.getKey()) >= e.getValue());
    }

    /** Everything the recipe lacks to run this many times, in one trip. */
    private boolean bring(Site<K> site, WorkRecipe recipe, int times, boolean craft) {
        Trip told = null;
        for (Need need : recipe.tools()) {
            if (!has(site, need)) {
                Trip trip = tool(site, need, craft);
                if (trip == null) {
                    return false;
                }
                told = trip;
            }
        }
        for (Need need : recipe.uses()) {
            if (has(site, need)) {
                continue;
            }
            Trip trip = null;
            for (Map.Entry<Material, Integer> option : need.any().entrySet()) {
                if (need.delivered() && stored(option.getKey()) >= option.getValue()) {
                    return false; // on its way without anybody's help
                }
                int missing = option.getValue() * times - site.input().count(option.getKey());
                if (trip == null && missing > 0) {
                    trip = goods(site, need, option.getKey(), missing, recipe.payout() > 0, craft);
                }
            }
            if (trip == null) {
                return false;
            }
            told = trip;
        }
        if (told != null) {
            trips.add(told);
            loads++;
        }
        return told != null;
    }

    private Trip tool(Site<K> site, Need need, boolean craft) {
        for (Material type : need.any().keySet()) {
            for (WorkBox<K> own : site.stores()) {
                if (own.count(type) > 0) {
                    return give(site, own.take(type, 1), site.id(), false);
                }
            }
            if (precious(type)) {
                continue;
            }
            for (Site<K> other : sites) {
                if (other != site && harvest(other, type) > 0) {
                    return give(site, take(other.boxes(), type, 1), other.id(), false);
                }
            }
            if (stored(type) > 0) {
                return give(site, take(shelves, type, 1), null, false);
            }
        }
        if (craft && rules.level() >= CRAFTS) {
            for (Material type : need.any().keySet()) {
                if (!precious(type) && craft(type, 1, 0)) {
                    return give(site, List.of(new Stack<>(goods.of(type), 1)), null, true);
                }
            }
        }
        return null;
    }

    private static boolean precious(Material type) {
        return type.name().startsWith("DIAMOND_") || type.name().startsWith("NETHERITE_");
    }

    /** All of it or nothing: straight from other buildings, then from the warehouse, then crafted. */
    private Trip goods(Site<K> site, Need need, Material type, int amount, boolean pays, boolean craft) {
        if (!pays && stored(type) < rules.reserve()) {
            return null; // the players come first
        }
        List<Stack<K>> got = new ArrayList<>();
        String from = null;
        int left = amount;
        for (Site<K> other : sites) {
            int there = other == site || left == 0 ? 0 : Math.min(left, harvest(other, type));
            if (there > 0) {
                got.addAll(take(other.boxes(), type, there));
                from = from == null ? other.id() : from;
                left -= there;
            }
        }
        int spare = need.delivered() ? 0 : Math.min(left, Math.max(0, stored(type) - rules.reserve()));
        got.addAll(take(shelves, type, spare));
        left -= spare;
        boolean crafted = left > 0;
        if (crafted) {
            if (!craft || rules.level() < CRAFTS || !craft(type, left, rules.reserve())) {
                return null;
            }
            got.add(new Stack<>(goods.of(type), left));
        }
        return give(site, got, from, crafted);
    }

    private Trip give(Site<K> site, List<Stack<K>> items, String from, boolean crafted) {
        int amount = 0;
        for (Stack<K> item : items) {
            if (site.input().add(item.good(), item.amount()) > 0) {
                return null;
            }
            amount += item.amount();
        }
        return new Trip(Kind.SUPPLY, from, site.id(), items.getFirst().good().type(), amount, 0, crafted);
    }

    // ---- crafting -------------------------------------------------------------

    /** Uses up what is in the warehouse, but for the reserve, and puts there what is left over from the recipes. */
    private boolean craft(Material type, int amount, int reserve) {
        Map<Material, Integer> before = new HashMap<>();
        shelves.forEach(shelf -> shelf.slots().forEach(s -> {
            if (s != null && s.good().common()) {
                before.merge(s.good().type(), s.amount(), Integer::sum);
            }
        }));
        Map<Material, Integer> after = new HashMap<>(before);
        if (!craft(type, amount, reserve, after, CRAFT_DEPTH, Set.of())) {
            return false;
        }
        Map<Material, Integer> extra = new LinkedHashMap<>();
        for (Map.Entry<Material, Integer> e : after.entrySet()) {
            int change = e.getValue() - before.getOrDefault(e.getKey(), 0);
            if (change < 0) {
                take(shelves, e.getKey(), -change).forEach(s -> note(s.good(), -s.amount()));
            } else if (change > 0) {
                extra.put(e.getKey(), change);
            }
        }
        note(goods.of(type), amount);
        for (Map.Entry<Material, Integer> e : extra.entrySet()) {
            note(goods.of(e.getKey()), e.getValue());
            if (store(new Stack<>(goods.of(e.getKey()), e.getValue())) > 0) {
                return false;
            }
        }
        return true;
    }

    private boolean craft(Material type, int amount, int reserve, Map<Material, Integer> stock, int depth,
                          Set<Material> making) {
        Set<Material> path = new HashSet<>(making);
        path.add(type);
        for (Formula formula : goods.formulas(type)) {
            int runs = (amount + formula.makes() - 1) / formula.makes();
            Map<Set<Material>, Integer> cells = new LinkedHashMap<>();
            formula.cells().forEach(c -> cells.merge(c, runs, Integer::sum));
            Map<Material, Integer> trial = new HashMap<>(stock);
            boolean fine = true;
            for (Map.Entry<Set<Material>, Integer> cell : cells.entrySet()) {
                fine = fine && use(cell.getKey(), cell.getValue(), reserve, trial, depth, path);
            }
            if (fine) {
                trial.merge(type, runs * formula.makes() - amount, Integer::sum);
                stock.clear();
                stock.putAll(trial);
                return true;
            }
        }
        return false;
    }

    private boolean use(Set<Material> any, int amount, int reserve, Map<Material, Integer> stock, int depth,
                        Set<Material> making) {
        Material most = any.stream().filter(m -> !making.contains(m))
                .max(Comparator.comparingInt(m -> stock.getOrDefault(m, 0))).orElse(null);
        if (most != null && stock.getOrDefault(most, 0) - reserve >= amount) {
            stock.merge(most, -amount, Integer::sum);
            return true;
        }
        return depth > 0 && any.stream().filter(m -> !making.contains(m))
                .anyMatch(m -> craft(m, amount, reserve, stock, depth - 1, making));
    }

    // ---- from the buildings -----------------------------------------------------

    /** How many of this the building made and does not use itself. */
    private int harvest(Site<K> site, Material type) {
        return harvestOf(site).contains(type) ? count(site.boxes(), type) : 0;
    }

    private static Set<Material> harvestOf(Site<?> site) {
        Set<Material> out = new HashSet<>();
        site.recipes().forEach(r -> out.addAll(r.makes()));
        site.recipes().forEach(r -> {
            r.uses().forEach(n -> out.removeAll(n.any().keySet()));
            r.tools().forEach(n -> out.removeAll(n.any().keySet()));
        });
        return out;
    }

    private void harvest(Site<K> site) {
        List<Material> types = harvestOf(site).stream().filter(m -> count(site.boxes(), m) > 0)
                .sorted(Comparator.comparingInt((Material m) -> -count(site.boxes(), m)).thenComparing(m -> m)).toList();
        // first on paper: nobody walks for a handful, also when the warehouse or the money of the day is almost full
        Map<Material, Integer> toKeep = new LinkedHashMap<>();
        Map<Material, Integer> toSell = new LinkedHashMap<>();
        int carry = rules.maxLoad();
        double left = coins;
        int weight = 0;
        for (Material type : types) {
            int here = count(site.boxes(), type);
            double each = worth.getOrDefault(type, 0.0);
            int keep = devoured.contains(type) || !hasRoom() ? 0 : Math.max(0,
                    Math.min(Math.min(carry, here), Math.min(keep(type) - stored(type), affordable(left, each))));
            left -= keep * each;
            carry -= keep;
            Double price = rules.level() >= SELLS ? rules.prices().get(type) : null;
            int sell = price == null ? 0 : Math.min(Math.min(carry, here - keep), affordable(left, price));
            sell = sell < rules.minLoad() ? 0 : sell;
            left -= sell * (price == null ? 0 : price);
            carry -= sell;
            toKeep.put(type, keep);
            toSell.put(type, sell);
            weight += (keep + sell) * (goods.of(type).max() == 1 ? KEEP_TOOLS : 1);
        }
        if (weight < rules.minLoad()) {
            return;
        }
        Map<Material, Integer> kept = new LinkedHashMap<>();
        Map<Material, Integer> sold = new LinkedHashMap<>();
        double earned = 0;
        for (Material type : types) {
            int n = store(site, type, toKeep.get(type));
            if (n > 0) {
                coins -= n * worth.getOrDefault(type, 0.0);
                kept.put(type, n);
            }
            n = toSell.get(type);
            if (n > 0) {
                take(site.boxes(), type, n).forEach(s -> note(s.good(), -s.amount()));
                coins -= n * rules.prices().get(type);
                earned += n * rules.prices().get(type);
                sold.put(type, n);
            }
        }
        if (!kept.isEmpty()) {
            trips.add(trip(Kind.HARVEST, site, kept, 0));
        }
        if (!sold.isEmpty()) {
            trips.add(trip(Kind.SALE, site, sold, earned));
        }
        loads += kept.isEmpty() && sold.isEmpty() ? 0 : 1;
    }

    private static Trip trip(Kind kind, Site<?> site, Map<Material, Integer> items, double earned) {
        Material most = items.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        return new Trip(kind, site.id(), null, most, items.values().stream().mapToInt(n -> n).sum(), earned, false);
    }

    private static int affordable(double coins, double each) {
        return each <= 0 ? Integer.MAX_VALUE : (int) Math.min(Integer.MAX_VALUE, coins / each);
    }

    private int keep(Material type) {
        return goods.of(type).max() == 1 ? Math.min(KEEP_TOOLS, rules.keep()) : rules.keep();
    }

    // ---- the warehouse ----------------------------------------------------------

    private int stored(Material type) {
        return count(shelves, type);
    }

    private int count(List<WorkBox<K>> boxes, Material type) {
        return boxes.stream().mapToInt(b -> b.count(type)).sum();
    }

    private List<Stack<K>> take(List<WorkBox<K>> boxes, Material type, int amount) {
        List<Stack<K>> out = new ArrayList<>();
        int left = amount;
        for (WorkBox<K> box : boxes) {
            for (Stack<K> stack : left > 0 ? box.take(type, left) : List.<Stack<K>>of()) {
                out.add(stack);
                left -= stack.amount();
            }
        }
        return out;
    }

    /** The last chests are for what the players bring. */
    private boolean hasRoom() {
        return shelves.stream().mapToInt(WorkBox::free).sum() * 10 > shelves.stream().mapToInt(WorkBox::size).sum();
    }

    /** Returns how many got there; the others stay in the building. */
    private int store(Site<K> site, Material type, int amount) {
        if (amount <= 0 || !hasRoom()) {
            return 0;
        }
        int done = 0;
        for (WorkBox<K> box : site.boxes()) {
            for (Stack<K> stack : done < amount ? box.take(type, amount - done) : List.<Stack<K>>of()) {
                int left = store(stack);
                if (left > 0) {
                    box.add(stack.good(), left);
                }
                done += stack.amount() - left;
            }
        }
        return done;
    }

    private int store(Stack<K> stack) {
        Material type = stack.good().type();
        StorageCategory category = goods.category(type);
        int left = stack.amount();
        for (WorkBox<K> shelf : shelves.stream().sorted(Comparator.comparingInt(s -> s.count(type) > 0 ? 0
                : s.category == category ? 1 : s.category == null ? 2 : s.category == StorageCategory.OTHER ? 3 : 4))
                .toList()) {
            left = left > 0 ? shelf.add(stack.good(), left) : 0;
        }
        return left;
    }

    private void note(Good<K> good, int amount) {
        ledger.merge(good.kind(), amount, Integer::sum);
    }

    /** Does it, or leaves everything as it was. */
    private boolean attempt(BooleanSupplier action) {
        List<WorkBox<K>> all = new ArrayList<>(shelves);
        sites.forEach(s -> all.addAll(s.boxes()));
        List<Object> saved = all.stream().map(WorkBox::save).toList();
        Map<K, Integer> before = new HashMap<>(ledger);
        if (action.getAsBoolean()) {
            return true;
        }
        for (int i = 0; i < all.size(); i++) {
            all.get(i).restore(saved.get(i));
        }
        ledger.clear();
        ledger.putAll(before);
        return false;
    }
}
