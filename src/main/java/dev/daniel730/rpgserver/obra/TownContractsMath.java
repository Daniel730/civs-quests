package dev.daniel730.rpgserver.obra;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/** Pure deterministic calculations for weekly town contracts and inter-town caravans (no Bukkit). */
public final class TownContractsMath {

    public static final int CARAVAN_AMOUNT = 128;
    public static final int CARAVAN_BASE_COINS = 900;
    public static final int CARAVAN_DEST_BANK_BONUS = 250;

    public record ContractSpec(String id, String title, String materialKey, int amount,
                               int baseCoins, String bonusItem, int bonusAmount) {
    }

    private static final List<String> AGRICULTURAL = List.of(
            "WHEAT", "POTATO", "CARROT", "LEATHER", "WHITE_WOOL"
    );
    private static final List<String> STRUCTURAL = List.of(
            "OAK_LOG", "SPRUCE_LOG", "COBBLESTONE", "COAL"
    );
    private static final List<String> INDUSTRIAL = List.of(
            "COPPER_INGOT", "IRON_INGOT", "GUNPOWDER", "PRISMARINE_SHARD", "PRISMARINE_CRYSTALS"
    );
    private static final List<String> ALL_MATERIALS = List.of(
            "WHEAT", "POTATO", "CARROT", "OAK_LOG", "SPRUCE_LOG", "COBBLESTONE",
            "COAL", "COPPER_INGOT", "IRON_INGOT", "LEATHER", "WHITE_WOOL", "GUNPOWDER",
            "PRISMARINE_SHARD", "PRISMARINE_CRYSTALS"
    );

    private TownContractsMath() {
    }

    /** ISO week key in {@code YYYY-Www} format (e.g. {@code 2026-W52}). */
    public static String currentWeekKey(LocalDate date) {
        LocalDate safe = date == null ? LocalDate.now() : date;
        WeekFields iso = WeekFields.ISO;
        int weekYear = safe.get(iso.weekBasedYear());
        int week = safe.get(iso.weekOfWeekBasedYear());
        return String.format(Locale.ROOT, "%04d-W%02d", weekYear, week);
    }

    /** Bonus deposited into the destination town's bank when a caravan contract is completed. */
    public static int caravanDestBankBonus() {
        return CARAVAN_DEST_BANK_BONUS;
    }

    /** Generates 3 distinct deterministic weekly contracts for a town and week. */
    public static List<ContractSpec> weeklyContracts(String townName, String weekKey) {
        Random rng = seededRandom("weekly|" + normalize(townName) + "|" + normalize(weekKey));

        String agriMat = AGRICULTURAL.get(rng.nextInt(AGRICULTURAL.size()));
        int agriAmount = 256 + rng.nextInt(5) * 64; // 256..512
        int agriCoins = 450 + rng.nextInt(6) * 50;  // 450..700
        boolean goldenApple = rng.nextBoolean();
        ContractSpec agri = new ContractSpec(
                "semanal-agricola",
                "Abastecimento Agrícola",
                agriMat,
                agriAmount,
                agriCoins,
                goldenApple ? "GOLDEN_APPLE" : "EXPERIENCE_BOTTLE",
                goldenApple ? 2 : 8
        );

        String structMat = STRUCTURAL.get(rng.nextInt(STRUCTURAL.size()));
        int structAmount = 256 + rng.nextInt(5) * 64; // 256..512
        int structCoins = 500 + rng.nextInt(7) * 50;  // 500..800
        ContractSpec struct = new ContractSpec(
                "semanal-estrutural",
                "Suprimento de Obras",
                structMat,
                structAmount,
                structCoins,
                "EMERALD",
                6
        );

        String indMat = INDUSTRIAL.get(rng.nextInt(INDUSTRIAL.size()));
        int indAmount = 64 + rng.nextInt(5) * 32;   // 64..192
        int indCoins = 750 + rng.nextInt(10) * 50;  // 750..1200
        boolean scrap = rng.nextBoolean();
        ContractSpec ind = new ContractSpec(
                "semanal-industrial",
                "Encomenda Industrial",
                indMat,
                indAmount,
                indCoins,
                scrap ? "NETHERITE_SCRAP" : "DIAMOND",
                scrap ? 1 : 3
        );

        return List.of(agri, struct, ind);
    }

    /** Picks a distinct destination town for this week's caravan, or {@code null} when fewer than 2 towns exist. */
    public static String caravanDestination(String fromTown, List<String> allTowns, String weekKey) {
        if (fromTown == null || fromTown.isBlank() || allTowns == null || allTowns.isEmpty()) {
            return null;
        }
        String originKey = normalize(fromTown);
        Map<String, String> candidates = new LinkedHashMap<>();
        for (String candidate : allTowns) {
            if (candidate == null || candidate.isBlank()) {
                continue;
            }
            String key = normalize(candidate);
            if (!key.equals(originKey)) {
                candidates.putIfAbsent(key, candidate);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        List<String> sorted = new ArrayList<>(candidates.values());
        sorted.sort(Comparator.comparing(TownContractsMath::normalize));
        Random rng = seededRandom("caravan-dest|" + originKey + "|" + normalize(weekKey));
        return sorted.get(rng.nextInt(sorted.size()));
    }

    /** Generates the weekly caravan export contract, or {@code null} when fewer than 2 towns exist. */
    public static ContractSpec caravanContract(String fromTown, List<String> allTowns, String weekKey) {
        String destination = caravanDestination(fromTown, allTowns, weekKey);
        if (destination == null) {
            return null;
        }
        Random rng = seededRandom("caravan-mat|" + normalize(fromTown) + "|" + normalize(weekKey));
        String material = ALL_MATERIALS.get(rng.nextInt(ALL_MATERIALS.size()));
        return new ContractSpec(
                "caravana",
                "Caravana para " + destination,
                material,
                CARAVAN_AMOUNT,
                CARAVAN_BASE_COINS,
                "EMERALD",
                4
        );
    }

    /** Applies the town's sale multiplier without ever dropping below {@code baseCoins}. */
    public static int scaledReward(int baseCoins, double saleMultiplier) {
        if (baseCoins <= 0) {
            return 0;
        }
        if (!Double.isFinite(saleMultiplier)) {
            return baseCoins;
        }
        return Math.max(baseCoins, (int) Math.round(baseCoins * saleMultiplier));
    }

    /** How many items are still required to complete a contract. */
    public static int remaining(int amount, int delivered) {
        return Math.max(0, amount - Math.max(0, delivered));
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static Random seededRandom(String seedText) {
        // FNV-1a 64-bit for stable deterministic seeds across runs and JVMs.
        long hash = 0xcbf29ce484222325L;
        for (byte b : seedText.getBytes(StandardCharsets.UTF_8)) {
            hash ^= (b & 0xffL);
            hash *= 0x100000001b3L;
        }
        return new Random(hash);
    }
}
