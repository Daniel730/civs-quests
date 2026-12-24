package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.storage.WorkBox.Good;
import dev.daniel730.rpgserver.storage.WorkBox.Stack;
import dev.daniel730.rpgserver.storage.WorkRecipe.Need;
import dev.daniel730.rpgserver.storage.WorkShift.Formula;
import dev.daniel730.rpgserver.storage.WorkShift.Goods;
import dev.daniel730.rpgserver.storage.WorkShift.Kind;
import dev.daniel730.rpgserver.storage.WorkShift.Rules;
import dev.daniel730.rpgserver.storage.WorkShift.Site;
import org.bukkit.Material;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.bukkit.Material.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WorkShiftTest {

    private static final Map<Material, Double> PRICES = Map.of(WHEAT, 0.1, IRON_INGOT, 0.5, POTATO, 0.05);

    private static final Goods<String> GOODS = new Goods<>() {
        @Override
        public Good<String> of(Material type) {
            return good(type);
        }

        @Override
        public StorageCategory category(Material type) {
            return type == WHEAT || type == BREAD ? StorageCategory.FOOD : StorageCategory.OTHER;
        }

        @Override
        public List<Formula> formulas(Material type) {
            return switch (type) {
                case STONE_HOE -> List.of(new Formula(List.of(Set.of(COBBLESTONE), Set.of(COBBLESTONE),
                        Set.of(STICK), Set.of(STICK)), 1));
                case STICK -> List.of(new Formula(List.of(Set.of(OAK_PLANKS), Set.of(OAK_PLANKS)), 4));
                case OAK_PLANKS -> List.of(new Formula(List.of(Set.of(OAK_LOG)), 4));
                case BREAD -> List.of(new Formula(List.of(Set.of(WHEAT), Set.of(WHEAT), Set.of(WHEAT)), 1));
                default -> List.of();
            };
        }
    };

    private static Good<String> good(Material type) {
        return new Good<>(type.name(), type,
                type.name().endsWith("_HOE") || type.name().endsWith("_PICKAXE") ? 1 : 64, true);
    }

    private static WorkBox<String> box(Object... items) {
        List<Stack<String>> slots = new ArrayList<>();
        for (int i = 0; i < items.length; i += 2) {
            Good<String> good = good((Material) items[i]);
            for (int left = (int) items[i + 1]; left > 0; left -= good.max()) {
                slots.add(new Stack<>(good, Math.min(left, good.max())));
            }
        }
        while (slots.size() < 27) {
            slots.add(null);
        }
        return new WorkBox<>(slots, null);
    }

    private static WorkRecipe byTool(Material tool, Material makes) {
        return new WorkRecipe(List.of(), List.of(new Need(Map.of(tool, 1), false)), Set.of(makes), 0);
    }

    private static WorkRecipe from(Material use, int amount, boolean delivered, Material makes, double payout) {
        return new WorkRecipe(List.of(new Need(Map.of(use, amount), delivered)), List.of(),
                makes == null ? Set.of() : Set.of(makes), payout);
    }

    private static Site<String> site(String id, WorkBox<String> input, WorkRecipe... recipes) {
        return new Site<>(id, input, List.of(), List.of(recipes), true);
    }

    private static Rules rules(int level, int loads, double coins) {
        return new Rules(level, loads, coins, 640, 128, 32, 256, PRICES);
    }

    @Test
    public void harvestGoesToTheWarehouseAndTheToolStays() {
        WorkBox<String> farm = box(STONE_HOE, 1, WHEAT, 200);
        WorkBox<String> shelf = box();
        WorkShift<String> shift = new WorkShift<>(List.of(site("farm", farm, byTool(STONE_HOE, WHEAT))),
                List.of(shelf), rules(1, 2, 100), GOODS);
        shift.run();
        assertEquals(200, shelf.count(WHEAT));
        assertEquals(1, farm.count(STONE_HOE));
        assertTrue(shift.ledger().isEmpty());
        assertEquals(0, shift.used(), 0);
    }

    @Test
    public void onlyWhatPassesTheReserveOfTheWarehouseIsSoldAndNeverBeforeTheFair() {
        for (int level = 1; level <= 2; level++) {
            WorkBox<String> farm = box(STONE_HOE, 1, WHEAT, 200);
            WorkBox<String> shelf = box(WHEAT, 600);
            WorkShift<String> shift = new WorkShift<>(List.of(site("farm", farm, byTool(STONE_HOE, WHEAT))),
                    List.of(shelf), rules(level, 1, 100), GOODS);
            shift.run();
            assertEquals(640, shelf.count(WHEAT));
            assertEquals(level == 1 ? 160 : 0, farm.count(WHEAT));
            assertEquals(level == 1 ? 0 : 16, shift.used(), 1e-9);
        }
    }

    @Test
    public void theDayNeverEarnsMoreThanItsLimit() {
        WorkBox<String> farm = box(STONE_HOE, 1, WHEAT, 200);
        WorkShift<String> shift = new WorkShift<>(List.of(site("farm", farm, byTool(STONE_HOE, WHEAT))),
                List.of(box(WHEAT, 640)), rules(2, 5, 4), GOODS);
        shift.run();
        assertEquals(160, farm.count(WHEAT));
        assertEquals(4, shift.used(), 1e-9);
    }

    @Test
    public void nobodyWalksForAHandful() {
        List<WorkBox<String>> shelf = List.of(box(WHEAT, 630));
        assertTrue(new WorkShift<>(List.of(site("farm", box(WHEAT, 300), byTool(STONE_HOE, WHEAT))), shelf,
                rules(2, 5, 2), GOODS).run().isEmpty());
        assertTrue(new WorkShift<>(List.of(site("farm", box(WHEAT, 31), byTool(STONE_HOE, WHEAT))), List.of(box()),
                rules(2, 5, 9), GOODS).run().isEmpty());
    }

    /** What a shop pays for counts as earned when it leaves the mine: from the warehouse Civs takes it there. */
    @Test
    public void harvestThatShopsPayForIsLimitedToo() {
        WorkBox<String> mine = box(STONE_PICKAXE, 1, COAL, 500);
        WorkBox<String> shelf = box();
        WorkBox<String> shop = box();
        WorkShift<String> shift = new WorkShift<>(List.of(site("mine", mine, byTool(STONE_PICKAXE, COAL)),
                site("shop", shop, from(COAL, 8, true, null, 16))), List.of(shelf), rules(3, 6, 80), GOODS);
        shift.run();
        assertEquals(40, shop.count(COAL) + shelf.count(COAL));
        assertEquals(80, shift.used(), 1e-9);
    }

    @Test
    public void stoppedFarmGetsAToolFromTheWarehouseOrCraftedByTheWorkshop() {
        WorkBox<String> farm = box();
        WorkBox<String> shelf = box(STONE_HOE, 1);
        new WorkShift<>(List.of(site("farm", farm, byTool(STONE_HOE, WHEAT))), List.of(shelf), rules(1, 1, 0), GOODS)
                .run();
        assertEquals(1, farm.count(STONE_HOE));

        for (int level = 2; level <= 3; level++) {
            farm = box();
            shelf = box(OAK_LOG, 5, COBBLESTONE, 10);
            WorkShift<String> shift = new WorkShift<>(List.of(site("farm", farm, byTool(STONE_HOE, WHEAT))),
                    List.of(shelf), rules(level, 1, 0), GOODS);
            shift.run();
            assertEquals(level == 3 ? 1 : 0, farm.count(STONE_HOE));
            if (level == 3) {
                assertEquals(4, shelf.count(OAK_LOG));
                assertEquals(8, shelf.count(COBBLESTONE));
                assertEquals(2, shelf.count(OAK_PLANKS));
                assertEquals(2, shelf.count(STICK));
            }
        }
    }

    @Test
    public void diamondToolsAndWhatIsEnchantedStayInTheWarehouse() {
        WorkBox<String> shelf = new WorkBox<>(List.of(new Stack<>(good(DIAMOND_PICKAXE), 1),
                new Stack<>(new Good<>("Escavadora", STONE_PICKAXE, 1, false), 1)), null);
        WorkBox<String> mine = box();
        assertTrue(new WorkShift<>(List.of(site("mine", mine, byTool(STONE_PICKAXE, COAL),
                byTool(DIAMOND_PICKAXE, COAL))), List.of(shelf), rules(5, 4, 100), GOODS).run().isEmpty());
        assertEquals(26 + 1, mine.free());
    }

    @Test
    public void animalsEatOnlyWhatTheVillageCanSpare() {
        WorkBox<String> pen = box();
        WorkBox<String> shelf = box(WHEAT, 190);
        List<Site<String>> sites = List.of(site("pen", pen, from(WHEAT, 64, false, MUTTON, 0)));
        assertTrue(new WorkShift<>(sites, List.of(shelf), rules(1, 1, 0), GOODS).run().isEmpty());
        shelf.add(good(WHEAT), 100);
        new WorkShift<>(sites, List.of(shelf), rules(1, 1, 0), GOODS).run();
        assertEquals(128, pen.count(WHEAT));
        assertEquals(162, shelf.count(WHEAT));
    }

    /** Civs would turn all the iron of the warehouse into pickaxes. */
    @Test
    public void oreThatAToolFactoryWouldEatIsNotTakenToTheWarehouse() {
        WorkBox<String> mine = box(IRON_INGOT, 400);
        WorkBox<String> shelf = box();
        new WorkShift<>(List.of(site("mine", mine, byTool(STONE_PICKAXE, IRON_INGOT)),
                site("works", box(), from(IRON_INGOT, 8, true, IRON_PICKAXE, 0))), List.of(shelf),
                rules(1, 4, 100), GOODS).run();
        assertEquals(400, mine.count(IRON_INGOT));
        assertEquals(0, shelf.count(IRON_INGOT));
    }

    @Test
    public void aFullWarehouseKeepsRoomForThePlayers() {
        WorkBox<String> farm = box(WHEAT, 300);
        new WorkShift<>(List.of(site("farm", farm, byTool(STONE_HOE, WHEAT))), List.of(box(DIRT, 25 * 64)),
                rules(1, 1, 0), GOODS).run();
        assertEquals(300, farm.count(WHEAT));
    }

    @Test
    public void nothingIsMadeOrLostAndTheLimitHoldsWhateverTheTownHas() {
        Material[] any = {WHEAT, BREAD, POTATO, COAL, COBBLESTONE, OAK_LOG, STICK, STONE_HOE, STONE_PICKAXE, MUTTON,
                IRON_INGOT, IRON_PICKAXE, DEAD_BUSH};
        for (int seed = 0; seed < 3000; seed++) {
            Random random = new Random(seed);
            List<WorkBox<String>> boxes = new ArrayList<>();
            for (int i = 0; i < 11; i++) {
                List<Stack<String>> slots = new ArrayList<>();
                for (int s = 0; s < 27; s++) {
                    Good<String> good = good(any[random.nextInt(any.length)]);
                    slots.add(random.nextInt(10) < 10 - i % 8 ? new Stack<>(good, 1 + random.nextInt(good.max())) : null);
                }
                boxes.add(new WorkBox<>(slots, i % 2 == 0 ? null : StorageCategory.FOOD));
            }
            List<Site<String>> sites = List.of(
                    new Site<>("wheat", boxes.get(0), List.of(boxes.get(1)), List.of(byTool(STONE_HOE, WHEAT),
                            byTool(STONE_HOE, DEAD_BUSH)), true),
                    site("mine", boxes.get(2), byTool(STONE_PICKAXE, COAL), byTool(IRON_PICKAXE, COAL)),
                    site("mill", boxes.get(3), from(WHEAT, 2, true, BREAD, 0)),
                    site("pen", boxes.get(4), from(WHEAT, 64, false, MUTTON, 0)),
                    site("shelter", boxes.get(5), from(BREAD, 4, true, null, 4), from(POTATO, 32, true, null, 2.5)),
                    site("works", boxes.get(6), from(IRON_INGOT, 8, true, IRON_PICKAXE, 0)),
                    site("iron", boxes.get(7), byTool(STONE_PICKAXE, IRON_INGOT)));
            Map<String, Integer> before = total(boxes);
            double coins = random.nextInt(60);
            WorkShift<String> shift = new WorkShift<>(sites, boxes.subList(8, 11),
                    rules(1 + random.nextInt(5), 1 + random.nextInt(12), coins), GOODS);
            shift.run();
            shift.ledger().forEach((k, n) -> before.merge(k, n, Integer::sum));
            before.values().removeIf(n -> n == 0);
            assertEquals("seed " + seed, before, total(boxes));
            assertTrue("seed " + seed, shift.used() <= coins + 1e-6);
        }
    }

    @Test
    public void tripsSayWhatWasSold() {
        List<WorkShift.Trip> trips = new WorkShift<>(List.of(site("farm", box(POTATO, 300), byTool(STONE_HOE, POTATO))),
                List.of(box(POTATO, 640)), rules(2, 1, 100), GOODS).run();
        assertEquals(List.of(new WorkShift.Trip(Kind.SALE, "farm", null, POTATO, 256, 256 * 0.05, false)), trips);
    }

    private static Map<String, Integer> total(List<WorkBox<String>> boxes) {
        Map<String, Integer> out = new HashMap<>();
        boxes.forEach(b -> b.slots().forEach(s -> {
            if (s != null) {
                out.merge(s.good().kind(), s.amount(), Integer::sum);
            }
        }));
        return out;
    }
}
