package dev.daniel730.rpgserver.storage;

import dev.daniel730.rpgserver.storage.StoragePlanner.Pile;
import dev.daniel730.rpgserver.storage.StoragePlanner.Result;
import dev.daniel730.rpgserver.storage.StoragePlanner.Role;
import dev.daniel730.rpgserver.storage.StoragePlanner.Unit;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class StoragePlannerTest {

    private static Pile<String> pile(StorageCategory category, String kind, int amount) {
        return new Pile<>(kind, amount, kind.startsWith("tool") ? 1 : 64, category, kind);
    }

    private static Unit<String> shelf(StorageCategory sign, Pile<String>... piles) {
        return new Unit<>(Role.SHELF, 27, sign, null, List.of(piles));
    }

    private static Unit<String> source(Pile<String>... piles) {
        return new Unit<>(Role.SOURCE, 27, null, null, List.of(piles));
    }

    private static Map<String, Integer> total(List<List<Pile<String>>> chests) {
        Map<String, Integer> out = new TreeMap<>();
        chests.forEach(c -> c.forEach(p -> out.merge(p.kind(), p.amount(), Integer::sum)));
        return out;
    }

    @Test
    @SuppressWarnings("unchecked")
    public void looseItemsEndUpOneCategoryPerChest() {
        List<Result<String>> r = StoragePlanner.plan(List.of(shelf(null), shelf(null), shelf(null),
                source(pile(StorageCategory.STONE, "stone", 40), pile(StorageCategory.WOOD, "oak", 10),
                        pile(StorageCategory.STONE, "stone", 40))));
        assertTrue(r.get(3).piles().isEmpty());
        for (int i = 0; i < 3; i++) {
            StorageCategory category = r.get(i).category();
            assertTrue(r.get(i).piles().stream().allMatch(p -> p.category() == category));
        }
        assertEquals(List.of(64, 16), r.stream().filter(x -> x.category() == StorageCategory.STONE)
                .flatMap(x -> x.piles().stream()).map(Pile::amount).toList());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void signedChestTakesItsCategoryAndTheRestStaysWhereItWas() {
        List<Result<String>> r = StoragePlanner.plan(List.of(shelf(StorageCategory.FOOD),
                source(pile(StorageCategory.FOOD, "bread", 5), pile(StorageCategory.STONE, "stone", 5))));
        assertEquals(Map.of("bread", 5), total(List.of(r.get(0).piles())));
        assertEquals(Map.of("stone", 5), total(List.of(r.get(1).piles())));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void fullStorageLeavesTheRestInTheSource() {
        Pile<String>[] many = new Pile[27];
        for (int i = 0; i < 27; i++) {
            many[i] = pile(StorageCategory.TOOLS, "tool" + i, 1);
        }
        List<Result<String>> r = StoragePlanner.plan(List.of(shelf(null, many),
                source(pile(StorageCategory.WOOD, "oak", 1))));
        assertEquals(27, r.get(0).piles().size());
        assertEquals(1, r.get(1).piles().size());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void chestKeepsItsCategoryWhenSomeoneDumpsOtherThingsInIt() {
        Pile<String>[] dirt = new Pile[20];
        for (int i = 0; i < 20; i++) {
            dirt[i] = pile(StorageCategory.EARTH, "dirt", 64);
        }
        List<Pile<String>> mixed = new ArrayList<>(List.of(dirt));
        mixed.add(pile(StorageCategory.FOOD, "bread", 3));
        List<Result<String>> r = StoragePlanner.plan(List.of(
                new Unit<>(Role.SHELF, 27, null, StorageCategory.FOOD, mixed), shelf(null)));
        assertEquals(StorageCategory.FOOD, r.get(0).category());
        assertEquals(StorageCategory.EARTH, r.get(1).category());
    }

    @Test
    public void neverMakesNorLosesItemsAndSettles() {
        Random random = new Random(7);
        for (int round = 0; round < 3000; round++) {
            List<Unit<String>> units = new ArrayList<>();
            int chests = 1 + random.nextInt(14);
            int fullness = random.nextInt(28);
            for (int c = 0; c < chests; c++) {
                int slots = random.nextInt(6) == 0 ? 54 : 27 - random.nextInt(3);
                List<Pile<String>> piles = new ArrayList<>();
                for (int s = 0; s < Math.min(slots, fullness + random.nextInt(4)); s++) {
                    StorageCategory category = StorageCategory.values()[random.nextInt(12)];
                    String kind = (category == StorageCategory.TOOLS ? "tool" : category.name()) + random.nextInt(5);
                    piles.add(pile(category, kind, kind.startsWith("tool") ? 1 : 1 + random.nextInt(64)));
                }
                boolean isSource = random.nextInt(4) == 0;
                StorageCategory sign = !isSource && random.nextInt(4) == 0
                        ? StorageCategory.values()[random.nextInt(12)] : null;
                units.add(new Unit<>(isSource ? Role.SOURCE : Role.SHELF, slots, sign, null, piles));
            }
            Map<String, Integer> all = total(units.stream().map(Unit::piles).toList());
            List<Result<String>> last = null;
            // chests of different sizes may need a second look, but it must stop there
            for (int pass = 0; pass < 4; pass++) {
                List<Result<String>> plan = StoragePlanner.plan(units);
                assertEquals(all, total(plan.stream().map(Result::piles).toList()));
                List<Unit<String>> after = new ArrayList<>();
                for (int i = 0; i < units.size(); i++) {
                    Unit<String> u = units.get(i);
                    assertTrue(plan.get(i).piles().size() <= u.slots());
                    assertTrue(plan.get(i).piles().stream().allMatch(p -> p.amount() > 0 && p.amount() <= p.max()));
                    after.add(new Unit<>(u.role(), u.slots(), u.sign(), plan.get(i).category(), plan.get(i).piles()));
                }
                if (pass == 3) {
                    assertEquals("round " + round, shape(last, units), shape(plan, units));
                }
                last = plan;
                units = after;
            }
        }
    }

    /** Short text of a plan, to read when it fails. */
    private static String shape(List<Result<String>> plan, List<Unit<String>> units) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < plan.size(); i++) {
            Map<StorageCategory, Integer> stacks = new TreeMap<>();
            plan.get(i).piles().forEach(p -> stacks.merge(p.category(), 1, Integer::sum));
            out.append('\n').append(units.get(i).role()).append(' ').append(units.get(i).slots()).append(" sign ")
                    .append(units.get(i).sign()).append(" is ").append(plan.get(i).category()).append(' ')
                    .append(stacks).append(plan.get(i).piles().hashCode());
        }
        return out.toString();
    }
}
