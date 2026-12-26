package dev.daniel730.rpgserver.obra;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Pure geometry and material rules for the player-controlled Terrain Brush (/obra pincel).
 * Zero Bukkit/Paper imports so every mode is directly unit-testable.
 */
final class TerrainBrushMath {

    static final int[] RADII = {3, 5, 7};
    static final int MAX_STEP_DELTA = 12;
    static final int MAX_SMOOTH_DELTA = 3;
    static final int MAX_RAMP_LENGTH = 48;
    static final int RAMP_HALF_WIDTH = 1;
    static final int RAMP_HEADROOM = 4;

    private static final Set<String> NATURAL_TERRAIN = Set.of(
            "GRASS_BLOCK", "DIRT", "COARSE_DIRT", "ROOTED_DIRT", "PODZOL", "MYCELIUM",
            "DIRT_PATH", "MUD", "CLAY", "GRAVEL", "SAND", "RED_SAND", "SANDSTONE",
            "RED_SANDSTONE", "STONE", "COBBLESTONE", "MOSSY_COBBLESTONE", "ANDESITE",
            "DIORITE", "GRANITE", "DEEPSLATE", "COBBLED_DEEPSLATE", "TUFF", "CALCITE",
            "DRIPSTONE_BLOCK", "MOSS_BLOCK", "SNOW_BLOCK", "SNOW", "SHORT_GRASS",
            "TALL_GRASS", "FERN", "LARGE_FERN", "DEAD_BUSH", "DANDELION", "POPPY",
            "BLUE_ORCHID", "ALLIUM", "AZURE_BLUET", "OXEYE_DAISY", "CORNFLOWER",
            "LILY_OF_THE_VALLEY", "PINK_PETALS", "LEAF_LITTER", "WILDFLOWERS",
            "MOSS_CARPET", "VINE", "SUGAR_CANE"
    );

    private static final Set<String> NO_DROP_FOLIAGE = Set.of(
            "SHORT_GRASS", "TALL_GRASS", "FERN", "LARGE_FERN",
            "SNOW", "VINE", "LEAF_LITTER", "DEAD_BUSH"
    );

    private static final Set<String> FILL_MATERIALS = Set.of(
            "DIRT", "COARSE_DIRT", "GRASS_BLOCK", "COBBLESTONE", "STONE",
            "ANDESITE", "DIORITE", "GRANITE", "DEEPSLATE", "COBBLED_DEEPSLATE",
            "TUFF", "GRAVEL", "SAND", "SANDSTONE", "CLAY", "MUD"
    );

    enum Mode {
        NIVELAR("Nivelar", "Achata para a altura do bloco mirado"),
        SUAVIZAR("Suavizar", "Suaviza degraus e paredões íngremes"),
        SUBIR("Subir", "Eleva o terreno em domo orgânico"),
        CAVAR("Cavar", "Escava em bacia suave"),
        RAMPA("Rampa", "Cria rampa caminhável de 3 blocos entre Ponto A e B");

        private final String label;
        private final String description;

        Mode(String label, String description) {
            this.label = label;
            this.description = description;
        }

        String label() {
            return label;
        }

        String description() {
            return description;
        }

        Mode next() {
            Mode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }

        static Mode fromName(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String norm = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
                    .replaceAll("\\p{M}+", "")
                    .toUpperCase(Locale.ROOT);
            for (Mode m : values()) {
                if (m.name().equals(norm)) {
                    return m;
                }
            }
            return null;
        }
    }

    record BrushPlan(Map<Long, Integer> targetY, Map<Long, Integer> originalY,
                     Set<Long> rampCols, Set<Long> retainingCols) {
        static BrushPlan empty() {
            return new BrushPlan(Map.of(), Map.of(), Set.of(), Set.of());
        }

        boolean isEmpty() {
            return targetY.isEmpty();
        }
    }

    private TerrainBrushMath() {
    }

    static BrushPlan planDisk(Mode mode, int centerX, int centerZ, int targetLevelY, int radius,
                              Map<Long, Integer> surfaceHeights, Set<Long> protectedCols,
                              Predicate<Long> insideTown) {
        if (mode == null || mode == Mode.RAMPA || radius <= 0 || surfaceHeights == null || surfaceHeights.isEmpty()) {
            return BrushPlan.empty();
        }
        Set<Long> blocked = protectedCols == null ? Set.of() : protectedCols;
        Predicate<Long> allowedTown = insideTown == null ? c -> true : insideTown;

        if (mode == Mode.SUAVIZAR) {
            return planSmooth(centerX, centerZ, radius, surfaceHeights, blocked, allowedTown);
        }

        Map<Long, Integer> targetY = new HashMap<>();
        Map<Long, Integer> originalY = new HashMap<>();
        int r2 = radius * radius;
        double edgeStart = Math.max(1.0, radius - 0.8);
        double denom = radius + 0.5;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int d2 = dx * dx + dz * dz;
                if (d2 > r2) {
                    continue;
                }
                int x = centerX + dx;
                int z = centerZ + dz;
                long col = ObraTerraform.columnKey(x, z);
                Integer orig = surfaceHeights.get(col);
                if (orig == null || blocked.contains(col) || !allowedTown.test(col)) {
                    continue;
                }
                double dist = Math.sqrt(d2);
                int computed;
                switch (mode) {
                    case NIVELAR -> {
                        if (dist <= edgeStart) {
                            computed = targetLevelY;
                        } else if (Math.abs(targetLevelY - orig) > 1) {
                            computed = (int) Math.round(targetLevelY * 0.65 + orig * 0.35);
                        } else {
                            computed = targetLevelY;
                        }
                        computed = clamp(computed, orig - MAX_STEP_DELTA, orig + MAX_STEP_DELTA);
                    }
                    case SUBIR -> {
                        double t = dist / denom;
                        int delta = Math.max(1, (int) Math.ceil((1.0 - t * t) * 2.0));
                        computed = orig + Math.min(2, delta);
                    }
                    case CAVAR -> {
                        double t = dist / denom;
                        int delta = Math.max(1, (int) Math.ceil((1.0 - t * t) * 2.0));
                        computed = orig - Math.min(2, delta);
                    }
                    default -> computed = orig;
                }
                if (computed != orig) {
                    targetY.put(col, computed);
                    originalY.put(col, orig);
                }
            }
        }
        return targetY.isEmpty() ? BrushPlan.empty() : new BrushPlan(targetY, originalY, Set.of(), Set.of());
    }

    private static BrushPlan planSmooth(int centerX, int centerZ, int radius,
                                        Map<Long, Integer> surfaceHeights, Set<Long> blocked,
                                        Predicate<Long> allowedTown) {
        Map<Long, Integer> working = new HashMap<>(surfaceHeights);
        int r2 = radius * radius;

        for (int pass = 0; pass < 2; pass++) {
            Map<Long, Integer> next = new HashMap<>(working);
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx * dx + dz * dz > r2) {
                        continue;
                    }
                    int x = centerX + dx;
                    int z = centerZ + dz;
                    long col = ObraTerraform.columnKey(x, z);
                    Integer cur = working.get(col);
                    Integer orig = surfaceHeights.get(col);
                    if (cur == null || orig == null || blocked.contains(col) || !allowedTown.test(col)) {
                        continue;
                    }
                    int weightedSum = 0;
                    int totalWeight = 0;
                    for (int ox = -1; ox <= 1; ox++) {
                        for (int oz = -1; oz <= 1; oz++) {
                            Integer h = working.get(ObraTerraform.columnKey(x + ox, z + oz));
                            if (h == null) {
                                continue;
                            }
                            int w = (ox == 0 && oz == 0) ? 4 : (ox == 0 || oz == 0) ? 2 : 1;
                            weightedSum += h * w;
                            totalWeight += w;
                        }
                    }
                    if (totalWeight > 0) {
                        int avg = (int) Math.round((double) weightedSum / totalWeight);
                        next.put(col, clamp(avg, orig - MAX_SMOOTH_DELTA, orig + MAX_SMOOTH_DELTA));
                    }
                }
            }
            working = next;
        }

        Map<Long, Integer> targetY = new HashMap<>();
        Map<Long, Integer> originalY = new HashMap<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > r2) {
                    continue;
                }
                int x = centerX + dx;
                int z = centerZ + dz;
                long col = ObraTerraform.columnKey(x, z);
                Integer orig = surfaceHeights.get(col);
                Integer smoothed = working.get(col);
                if (orig == null || smoothed == null || blocked.contains(col) || !allowedTown.test(col)) {
                    continue;
                }
                if (smoothed != orig) {
                    targetY.put(col, smoothed);
                    originalY.put(col, orig);
                }
            }
        }
        return targetY.isEmpty() ? BrushPlan.empty() : new BrushPlan(targetY, originalY, Set.of(), Set.of());
    }

    static BrushPlan planRamp(int ax, int ay, int az, int bx, int by, int bz,
                              Map<Long, Integer> surfaceHeights, Set<Long> protectedCols,
                              Predicate<Long> insideTown) {
        if (surfaceHeights == null || surfaceHeights.isEmpty()) {
            return BrushPlan.empty();
        }
        double dx = bx - ax;
        double dz = bz - az;
        double len = Math.hypot(dx, dz);
        if (len < 1.0 || len > MAX_RAMP_LENGTH) {
            return BrushPlan.empty();
        }
        Set<Long> blocked = protectedCols == null ? Set.of() : protectedCols;
        Predicate<Long> allowedTown = insideTown == null ? c -> true : insideTown;

        double ux = dx / len;
        double uz = dz / len;
        double px = -uz;
        double pz = ux;

        int steps = Math.max(2, (int) Math.ceil(len * 2.5));
        Map<Long, Integer> targetY = new HashMap<>();
        Map<Long, Integer> originalY = new HashMap<>();
        Set<Long> rampCols = new HashSet<>();
        Set<Long> retainingCols = new HashSet<>();

        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            double cx = ax + ux * t * len;
            double cz = az + uz * t * len;
            int ry = (int) Math.round(ay + (by - ay) * t);

            for (int w = -RAMP_HALF_WIDTH; w <= RAMP_HALF_WIDTH; w++) {
                int x = (int) Math.round(cx + px * w);
                int z = (int) Math.round(cz + pz * w);
                long col = ObraTerraform.columnKey(x, z);
                Integer orig = surfaceHeights.get(col);
                if (orig == null || blocked.contains(col) || !allowedTown.test(col)) {
                    continue;
                }
                int clampedY = clamp(ry, orig - MAX_STEP_DELTA, orig + MAX_STEP_DELTA);
                targetY.put(col, clampedY);
                originalY.put(col, orig);
                rampCols.add(col);
                if (Math.abs(w) == RAMP_HALF_WIDTH && clampedY - orig >= 2) {
                    retainingCols.add(col);
                }
            }
        }
        return targetY.isEmpty() ? BrushPlan.empty() : new BrushPlan(targetY, originalY, rampCols, retainingCols);
    }

    static boolean isNaturalTerrainName(String materialName) {
        return materialName != null && NATURAL_TERRAIN.contains(materialName.toUpperCase(Locale.ROOT));
    }

    static String excavatedDropName(String materialName) {
        if (materialName == null) {
            return null;
        }
        String upper = materialName.toUpperCase(Locale.ROOT);
        if (!NATURAL_TERRAIN.contains(upper) || NO_DROP_FOLIAGE.contains(upper)) {
            return null;
        }
        return switch (upper) {
            case "GRASS_BLOCK", "PODZOL", "MYCELIUM", "DIRT_PATH" -> "DIRT";
            case "STONE" -> "COBBLESTONE";
            case "DEEPSLATE" -> "COBBLED_DEEPSLATE";
            default -> upper;
        };
    }

    static boolean isFillMaterialName(String materialName) {
        return materialName != null && FILL_MATERIALS.contains(materialName.toUpperCase(Locale.ROOT));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
