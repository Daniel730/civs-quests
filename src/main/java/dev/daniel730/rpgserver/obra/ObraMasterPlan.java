package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;
import dev.daniel730.rpgserver.obra.ObraPather.Point;
import dev.daniel730.rpgserver.obra.ObraPlanner.Lot;
import dev.daniel730.rpgserver.obra.ObraPlanner.Piece;
import dev.daniel730.rpgserver.obra.ObraPlanner.Plan;
import dev.daniel730.rpgserver.obra.ObraPlanner.Step;
import dev.daniel730.rpgserver.obra.ObraShape.Rect;
import dev.daniel730.rpgserver.obra.ObraShape.Spot;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure 6-phase town master planner operating solely on {@link ObraTerrain} (safe to run off the main thread):
 * <ol>
 *   <li>Analyze clean terrain without movable buildings</li>
 *   <li>Plan tiered natural terraces (carving mountains or filling slopes as needed)</li>
 *   <li>Reserve &amp; terraform big-work spots first</li>
 *   <li>Connect avenues &amp; 1:1 paths across the already-terraformed terraces</li>
 *   <li>Delegate functional districts (all farms together) &amp; compute scalable usable space</li>
 *   <li>Emit deadlock-free ordered placement steps</li>
 * </ol>
 */
final class ObraMasterPlan {

    private static final int APRON = 4;
    private static final int SOIL_DEPTH = 3;
    private static final int BIG_LOT_PAD = 2;
    private static final int INTERNAL_STREET = ObraPlanner.STREET;
    static final int SPAWN_RESERVE = 4;
    static final int MAX_CARVE_DEPTH = 6;
    static final int MAX_FILL_HEIGHT = 4;
    static final int MAX_TIERS_PER_DISTRICT = 4;
    private static final int MOST_YIELDING = 60;
    private static final int CORNER = 4;
    private static final List<DistrictKind> DISTRICT_ORDER = List.of(
            DistrictKind.AGRICOLA, DistrictKind.COMERCIO, DistrictKind.OFICINAS, DistrictKind.RESIDENCIAL);

    enum DistrictKind {
        OBRAS_MAIORES("Obras Maiores", "§6", Material.GOLD_BLOCK),
        AGRICOLA("Agrícola", "§e", Material.YELLOW_CONCRETE),
        COMERCIO("Comércio", "§b", Material.LIGHT_BLUE_CONCRETE),
        OFICINAS("Oficinas", "§6", Material.ORANGE_CONCRETE),
        RESIDENCIAL("Residencial", "§a", Material.LIME_CONCRETE),
        /** Level ground ready for one building, see {@link ObraPlots}. */
        LOTE("Lote pronto", "§a", Material.LIME_CONCRETE);

        private final String label;
        private final String color;
        private final Material previewMaterial;

        DistrictKind(String label, String color, Material previewMaterial) {
            this.label = label;
            this.color = color;
            this.previewMaterial = previewMaterial;
        }

        String label() {
            return label;
        }

        String color() {
            return color;
        }

        Material previewMaterial() {
            return previewMaterial;
        }

        static DistrictKind fromGroup(String group) {
            return switch (group) {
                case "campo" -> AGRICOLA;
                case "comercio" -> COMERCIO;
                case "casas" -> RESIDENCIAL;
                default -> OFICINAS;
            };
        }
    }

    record Terrace(int id, DistrictKind kind, Rect area, int targetY, int apron, boolean carvedMountain,
                   boolean raisedFill) {
    }

    record DistrictReport(DistrictKind kind, Terrace terrace, int buildings, int capacity, int usableArea,
                          int freeSlots) {
    }

    record Result(Plan plan, List<Terrace> terraces, List<DistrictReport> districts, Set<Long> roads,
                  Map<String, DistrictKind> pieceDistrict, ObraModel terraformingModel) {
    }

    private record TerraceLayout(int width, int depth, int cols, int rows, int pitch, boolean horizontal, int capacity) {
    }

    private record Slot(Spot spot, Rect rect) {
    }

    private ObraMasterPlan() {
    }

    static Result build(ObraTerrain cleanTerrain, int cx, int cz, int radius, List<Piece> pieces,
                        List<Lot> bigLots, Collection<ObraAvenues.Gate> gates, Set<String> evicted,
                        Set<Long> yielding, Set<Long> fence) {
        return build(cleanTerrain, cx, cz, radius, pieces, bigLots, gates, evicted, yielding, fence, List.of(),
                List.of());
    }

    static Result build(ObraTerrain cleanTerrain, int cx, int cz, int radius, List<Piece> pieces,
                        List<Lot> bigLots, Collection<ObraAvenues.Gate> gates, Set<String> evicted,
                        Set<Long> yielding, Set<Long> fence, Collection<Point> npcPois) {
        return build(cleanTerrain, cx, cz, radius, pieces, bigLots, gates, evicted, yielding, fence, npcPois,
                List.of());
    }

    static Result build(ObraTerrain cleanTerrain, int cx, int cz, int radius, List<Piece> pieces,
                        List<Lot> bigLots, Collection<ObraAvenues.Gate> gates, Set<String> evicted,
                        Set<Long> yielding, Set<Long> fence, Collection<Point> npcPois,
                        Collection<Point> protectedDoors) {
        Set<Long> protectedDoorCols = new HashSet<>();
        if (protectedDoors != null) {
            for (Point d : protectedDoors) {
                protectedDoorCols.add(ObraTerraform.columnKey(d.x(), d.z()));
            }
        }
        List<Lot> standingFirst = bigLots.stream().sorted(Comparator.comparing((Lot l) -> !l.standing())
                .thenComparingInt(l -> -l.width() * l.depth())).toList();
        List<Lot> largestFirst = bigLots.stream().sorted(Comparator.comparingInt(l -> -l.width() * l.depth())).toList();
        Result first = lay(cleanTerrain, cx, cz, radius, pieces, standingFirst, gates, evicted, yielding, fence,
                npcPois, protectedDoorCols);
        if (first.plan().lots().size() == bigLots.size() || largestFirst.equals(standingFirst)) {
            return first;
        }
        Result second = lay(cleanTerrain, cx, cz, radius, pieces, largestFirst, gates, evicted, yielding, fence,
                npcPois, protectedDoorCols);
        return second.plan().lots().size() > first.plan().lots().size() ? second : first;
    }

    private static Result lay(ObraTerrain cleanTerrain, int cx, int cz, int radius, List<Piece> pieces,
                              List<Lot> orderedLots, Collection<ObraAvenues.Gate> gates, Set<String> evicted,
                              Set<Long> yielding, Set<Long> fence, Collection<Point> npcPois,
                              Set<Long> protectedDoorCols) {
        // Phase 1: Analyze clean terrain on an isolated simulation copy.
        ObraTerrain sim = cleanTerrain.copy();
        ObraTerrain.Relief relief = sim.relief(cx, cz, radius);
        int centerY = sim.fit(cx - 8, cz - 8, cx + 8, cz + 8).level();
        int reliefSpan = relief.p90() - relief.p10();
        int townGroundY = (relief.samples() >= 20 && reliefSpan >= 6)
                ? (int) Math.round(centerY * 0.65 + relief.medianY() * 0.35)
                : centerY;

        List<Terrace> terraces = new ArrayList<>();
        List<Rect> reservedTerraces = new ArrayList<>();
        Rect spawnPlaza = new Rect(cx - SPAWN_RESERVE, cz - SPAWN_RESERVE, cx + SPAWN_RESERVE, cz + SPAWN_RESERVE);
        reservedTerraces.add(spawnPlaza.grow(APRON));
        Set<Long> protectedCols = new HashSet<>();
        for (int x = spawnPlaza.minX(); x <= spawnPlaza.maxX(); x++) {
            for (int z = spawnPlaza.minZ(); z <= spawnPlaza.maxZ(); z++) {
                protectedCols.add(ObraTerraform.columnKey(x, z));
            }
        }
        if (npcPois != null) {
            for (Point poi : npcPois) {
                Rect poiBox = new Rect(poi.x() - 2, poi.z() - 2, poi.x() + 2, poi.z() + 2);
                reservedTerraces.add(poiBox.grow(APRON));
                for (int dx = -3; dx <= 3; dx++) {
                    for (int dz = -3; dz <= 3; dz++) {
                        protectedCols.add(ObraTerraform.columnKey(poi.x() + dx, poi.z() + dz));
                    }
                }
            }
        }
        Map<String, Spot> placedLots = new LinkedHashMap<>();
        List<String> without = new ArrayList<>();
        int nextId = 1;

        // Phase 2 & 3: Reserve big works first and simulate their terraformed plateaus.
        for (int i = 0; i < orderedLots.size(); i++) {
            Lot lot = orderedLots.get(i);
            Map<Lot, List<Candidate>> later = new LinkedHashMap<>();
            for (Lot other : orderedLots.subList(i + 1, orderedLots.size())) {
                List<Candidate> places = bigLots(sim, cx, cz, radius, townGroundY, other, reservedTerraces, yielding, fence);
                if (!places.isEmpty()) {
                    later.put(other, places);
                }
            }
            Candidate big = considerate(lot, bigLots(sim, cx, cz, radius, townGroundY, lot, reservedTerraces, yielding,
                    fence), later);
            if (big == null) {
                without.add(lot.category());
                continue;
            }
            placedLots.put(lot.category(), big.spot);
            Rect lotRect = lot.rect(big.spot);
            Rect terraceArea = lotRect.grow(BIG_LOT_PAD);
            int targetY = big.spot.y() - 1;
            Terrace t = makeTerrace(nextId++, DistrictKind.OBRAS_MAIORES, terraceArea, targetY, sim);
            terraces.add(t);
            applyTerrace(sim, t, yielding);
            reservedTerraces.add(terraceArea.grow(ObraPlanner.STREET));
        }

        // Partition regular buildings into functional districts (lamps placed separately after roads).
        Map<DistrictKind, List<Piece>> byDistrict = new EnumMap<>(DistrictKind.class);
        List<Piece> lamps = new ArrayList<>();
        for (Piece p : pieces) {
            if ("luzes".equals(p.group())) {
                lamps.add(p);
            } else {
                byDistrict.computeIfAbsent(DistrictKind.fromGroup(p.group()), k -> new ArrayList<>()).add(p);
            }
        }

        // Phase 2 (continued): Allocate & terraform tiered district terraces (up to MAX_TIERS_PER_DISTRICT).
        Map<DistrictKind, List<Terrace>> districtTerraces = new EnumMap<>(DistrictKind.class);
        Map<DistrictKind, List<TerraceLayout>> districtLayouts = new EnumMap<>(DistrictKind.class);
        for (DistrictKind kind : DISTRICT_ORDER) {
            List<Piece> groupPieces = byDistrict.getOrDefault(kind, List.of());
            if (groupPieces.isEmpty()) {
                continue;
            }
            int needed = groupPieces.size();
            int growthReserve = Math.max(2, (needed + 3) / 4);
            int targetSlots = needed + growthReserve;
            int maxR = groupPieces.stream().mapToInt(Piece::radius).max().orElse(4);
            int pitch = maxR * 2 + 2;

            List<Terrace> allocated = new ArrayList<>();
            List<TerraceLayout> allocatedLayouts = new ArrayList<>();
            int remaining = needed;
            Point anchor = null;
            for (int tier = 0; tier < MAX_TIERS_PER_DISTRICT && remaining > 0; tier++) {
                int want = tier == 0 ? targetSlots : remaining;
                List<TerraceLayout> layouts = candidateLayouts(Math.min(remaining, tier == 0 ? 2 : 1), want, pitch);
                TerraceChoice choice = findDistrictTerrace(sim, cx, cz, radius, townGroundY, relief, kind, layouts,
                        reservedTerraces, false, anchor, yielding);
                if (choice == null) {
                    choice = findDistrictTerrace(sim, cx, cz, radius, townGroundY, relief, kind, layouts,
                            reservedTerraces, true, anchor, yielding);
                }
                if (choice == null) {
                    break;
                }
                Terrace t = makeTerrace(nextId++, kind, choice.area, choice.targetY, sim);
                terraces.add(t);
                allocated.add(t);
                allocatedLayouts.add(choice.layout);
                applyTerrace(sim, t, yielding);
                reservedTerraces.add(choice.area.grow(ObraPlanner.STREET));
                remaining -= choice.layout.capacity;
                anchor = new Point((t.area.minX() + t.area.maxX()) / 2, (t.area.minZ() + t.area.maxZ()) / 2);
            }
            if (!allocated.isEmpty()) {
                districtTerraces.put(kind, allocated);
                districtLayouts.put(kind, allocatedLayouts);
            }
        }

        // Phase 4: Connect avenues and 1:1 paths on the already-terraformed simulation terrain.
        Set<Long> roads = new HashSet<>(ObraAvenues.plan(sim, gates, new Point(cx, cz), List.of()));
        List<Point> gatePoints = gates.stream().map(ObraAvenues.Gate::at).toList();
        List<Point> roots = new ArrayList<>();
        roots.add(new Point(cx, cz));
        roots.addAll(gatePoints);
        Map<Point, ObraPather.Style> doors = new LinkedHashMap<>();
        for (Terrace t : terraces) {
            Point entry = terraceEntry(t, cx, cz);
            if (sim.inside(entry.x(), entry.z())) {
                ObraPather.Style style = switch (t.kind) {
                    case AGRICOLA, RESIDENCIAL -> ObraPather.Style.VILLAGE;
                    default -> ObraPather.Style.STONE;
                };
                doors.put(entry, style);
            }
        }
        if (npcPois != null) {
            for (Point poi : npcPois) {
                if (sim.inside(poi.x(), poi.z())) {
                    doors.put(poi, ObraPather.Style.STONE);
                }
            }
        }
        if (!doors.isEmpty()) {
            ObraModel net = ObraPather.network(sim, roots, gatePoints, doors, radius * 3, true, new ArrayList<>());
            net.blocks().forEach((pos, st) -> {
                if (!ObraGrid.AIR.equals(st)) {
                    roads.add(ObraTerraform.columnKey(pos.x(), pos.z()));
                }
            });
        }

        // Phase 5: Delegate districts, compute usable space & assign buildings.
        Map<Piece, Spot> assigned = new LinkedHashMap<>();
        Map<String, DistrictKind> pieceDistrict = new LinkedHashMap<>();
        List<DistrictReport> reports = new ArrayList<>();
        List<Rect> occupiedRects = new ArrayList<>();
        occupiedRects.add(spawnPlaza);
        if (npcPois != null) {
            for (Point poi : npcPois) {
                occupiedRects.add(new Rect(poi.x() - 2, poi.z() - 2, poi.x() + 2, poi.z() + 2));
            }
        }
        for (Lot lot : orderedLots) {
            Spot sp = placedLots.get(lot.category());
            if (sp != null) {
                occupiedRects.add(lot.rect(sp).grow(1));
            }
        }
        List<Piece> overflow = new ArrayList<>();

        for (DistrictKind kind : DISTRICT_ORDER) {
            List<Piece> groupPieces = new ArrayList<>(byDistrict.getOrDefault(kind, List.of()));
            if (groupPieces.isEmpty()) {
                continue;
            }
            List<Terrace> ts = districtTerraces.get(kind);
            List<TerraceLayout> ls = districtLayouts.get(kind);
            if (ts == null || ts.isEmpty() || ls == null || ls.isEmpty()) {
                overflow.addAll(groupPieces);
                continue;
            }
            List<Slot> slots = new ArrayList<>();
            int usableArea = 0;
            for (int ti = 0; ti < ts.size(); ti++) {
                Terrace t = ts.get(ti);
                slots.addAll(enumerateSlots(t, ls.get(ti), sim, cx, cz, yielding));
                usableArea += (t.area.maxX() - t.area.minX() + 1) * (t.area.maxZ() - t.area.minZ() + 1);
            }
            List<Slot> available = new ArrayList<>(slots);
            groupPieces.sort(Comparator.comparingInt((Piece p) -> -p.radius()).thenComparing(Piece::id));
            int placedInDistrict = 0;
            for (Piece p : groupPieces) {
                Slot chosenSlot = pickNearestSlot(p, available, occupiedRects);
                if (chosenSlot == null) {
                    overflow.add(p);
                    continue;
                }
                available.remove(chosenSlot);
                Rect placed = p.rect(chosenSlot.spot);
                occupiedRects.add(placed.grow(1));
                assigned.put(p, chosenSlot.spot);
                pieceDistrict.put(p.id(), kind);
                placedInDistrict++;
            }
            int capacity = slots.size();
            reports.add(new DistrictReport(kind, ts.getFirst(), placedInDistrict, capacity, usableArea,
                    Math.max(0, capacity - placedInDistrict)));
        }

        // Place any overflow buildings on remaining open ground (avoiding already-assigned rectangles).
        for (Piece p : overflow.stream().sorted(Comparator.comparingInt(q -> -q.radius())).toList()) {
            Spot fallback = findFallbackSpot(sim, cx, cz, radius, townGroundY, p, occupiedRects, roads, yielding);
            if (fallback != null) {
                assigned.put(p, fallback);
                pieceDistrict.put(p.id(), DistrictKind.fromGroup(p.group()));
                occupiedRects.add(p.rect(fallback).grow(1));
            } else {
                without.add(p.id());
            }
        }

        // Place lamps along roads or near buildings without blocking doors.
        for (Piece lamp : lamps) {
            if (!evicted.contains(lamp.id()) && occupiedRects.stream().noneMatch(r -> ObraPlanner.touch(r, lamp.rect(lamp.at())))) {
                assigned.put(lamp, lamp.at());
                occupiedRects.add(lamp.rect(lamp.at()));
                continue;
            }
            Spot lampSpot = findLampSpot(sim, cx, cz, radius, lamp, roads, occupiedRects, yielding);
            if (lampSpot != null) {
                assigned.put(lamp, lampSpot);
                occupiedRects.add(lamp.rect(lampSpot));
            }
        }

        // Compute terraforming model against the original clean terrain.
        ObraModel terraformingModel = buildTerraformModel(terraces, cleanTerrain, yielding, protectedDoorCols,
                protectedCols);

        // Phase 6: Build deadlock-free ordered step sequence.
        List<Rect> workRects = new ArrayList<>();
        for (Lot lot : orderedLots) {
            Spot sp = placedLots.get(lot.category());
            if (sp != null) {
                workRects.add(lot.rect(sp).grow(1));
            }
        }
        List<Step> steps = ObraPlanner.orderSteps(pieces, assigned, workRects, Set.of(), sim, cx, cz, radius);
        assigned.forEach((p, spot) -> {
            Spot last = steps.stream().filter(s -> s.piece() == p).map(Step::to).reduce((a, b) -> b).orElse(p.at());
            if (spot != null && (last.x() != spot.x() || last.z() != spot.z())) {
                without.add(p.id());
            }
        });
        return new Result(new Plan(placedLots, steps, without), terraces, reports, roads, pieceDistrict,
                terraformingModel);
    }

    // ---- Phase 2 & 3 helpers ------------------------------------------------

    private record Candidate(Spot spot, double score) {
    }

    private record TerraceChoice(Rect area, int targetY, TerraceLayout layout, double score) {
    }

    private static List<Candidate> bigLots(ObraTerrain sim, int cx, int cz, int radius, int townGroundY, Lot lot,
                                           List<Rect> reserved, Set<Long> yielding, Set<Long> fence) {
        List<Candidate> places = new ArrayList<>();
        int step = lot.standing() ? 1 : 2;
        for (int x = cx - radius; x <= cx + radius; x += step) {
            for (int z = cz - radius; z <= cz + radius; z += step) {
                for (int turns = 0; turns < 4; turns++) {
                    Rect r = lot.rect(new Spot(x, 0, z, turns)).grow(lot.standing() ? 0 : 1);
                    int out = Math.max(Math.max(cx - r.minX(), r.maxX() - cx), Math.max(cz - r.minZ(), r.maxZ() - cz))
                            - radius;
                    if (out > lot.out() || overlapsAny(reserved, r) || blockedBigLot(sim, lot, r, yielding, fence)) {
                        continue;
                    }
                    ObraTerrain.Fit fit = sim.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                    if (fit.spread() > 8
                            || maxSurface(sim, r) - fit.level() > 7
                            || fit.level() - minSurface(sim, r) > 5
                            || maxBaseline(sim, r) - fit.level() > 7
                            || fit.level() - minBaseline(sim, r) > 5) {
                        continue;
                    }
                    double score = fit.spread() * 1.5 + fit.water() * 0.6
                            + Math.abs(fit.level() - townGroundY) * 0.8 + Math.hypot(x - cx, z - cz) * 0.12
                            + Math.max(0, out) * 0.3;
                    places.add(new Candidate(new Spot(x, fit.level() + 1, z, turns), score));
                }
            }
        }
        places.sort(Comparator.comparingDouble(Candidate::score)); // stable, so ties go to the first one
        return places;
    }

    /** The best place that still leaves every one of the {@code later} works a place, or simply the best one. */
    private static Candidate considerate(Lot lot, List<Candidate> places, Map<Lot, List<Candidate>> later) {
        for (Candidate place : places) {
            Rect room = lot.rect(place.spot).grow(BIG_LOT_PAD + ObraPlanner.STREET);
            if (later.entrySet().stream().allMatch(e -> e.getValue().stream().anyMatch(c -> !ObraPlanner.touch(room,
                    e.getKey().rect(c.spot).grow(e.getKey().standing() ? 0 : 1))))) {
                return place;
            }
        }
        return places.isEmpty() ? null : places.get(0);
    }

    private static boolean blockedBigLot(ObraTerrain land, Lot lot, Rect r, Set<Long> yielding, Set<Long> fence) {
        int n = land.takenIn(r.minX(), r.minZ(), r.maxX(), r.maxZ());
        if (!lot.standing() || n > MOST_YIELDING) {
            return n > 0;
        }
        for (int x = r.minX(); n > 0 && x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if (land.taken(x, z) && !yielding.contains(ObraTerraform.columnKey(x, z))) {
                    return true;
                }
            }
        }
        int side = 0;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            side += (fence.contains(ObraTerraform.columnKey(x, r.minZ() - 1)) ? 1 : 0)
                    + (fence.contains(ObraTerraform.columnKey(x, r.maxZ() + 1)) ? 1 : 0);
        }
        for (int z = r.minZ(); z <= r.maxZ(); z++) {
            side += (fence.contains(ObraTerraform.columnKey(r.minX() - 1, z)) ? 1 : 0)
                    + (fence.contains(ObraTerraform.columnKey(r.maxX() + 1, z)) ? 1 : 0);
        }
        return side > CORNER;
    }

    private static List<TerraceLayout> candidateLayouts(int needed, int targetSlots, int pitch) {
        List<TerraceLayout> out = new ArrayList<>();
        for (int slots = targetSlots; slots >= needed; slots--) {
            if (slots >= 3) {
                int cols = (slots + 1) / 2;
                int w = cols * pitch;
                int d = 2 * pitch + INTERNAL_STREET;
                out.add(new TerraceLayout(w, d, cols, 2, pitch, true, cols * 2));
                out.add(new TerraceLayout(d, w, cols, 2, pitch, false, cols * 2));
            }
            int w1 = slots * pitch;
            int d1 = pitch;
            out.add(new TerraceLayout(w1, d1, slots, 1, pitch, true, slots));
            if (slots > 1) {
                out.add(new TerraceLayout(d1, w1, slots, 1, pitch, false, slots));
            }
        }
        return out;
    }

    private static TerraceChoice findDistrictTerrace(ObraTerrain sim, int cx, int cz, int radius, int townGroundY,
                                                       ObraTerrain.Relief relief, DistrictKind kind,
                                                       List<TerraceLayout> layouts, List<Rect> reserved,
                                                       boolean allowHeavyTerraform, Point anchor, Set<Long> yielding) {
        TerraceChoice best = null;
        int minAllowed = townGroundY - (kind == DistrictKind.RESIDENCIAL ? 4 : 6);
        int maxAllowed = townGroundY + (kind == DistrictKind.RESIDENCIAL ? 14 : 6);
        if (relief != null && relief.samples() >= 20) {
            int lowRange = Math.max(0, townGroundY - Math.min(relief.p10(), relief.minY() + (relief.p10() - relief.minY()) / 2));
            int highRange = Math.max(0, Math.max(relief.p90(), relief.maxY() - (relief.maxY() - relief.p90()) / 2) - townGroundY);
            int downLimit = kind == DistrictKind.AGRICOLA ? Math.min(12, Math.max(6, lowRange))
                    : Math.min(16, Math.max(kind == DistrictKind.RESIDENCIAL ? 4 : 6, lowRange));
            int upLimit = kind == DistrictKind.AGRICOLA ? Math.min(10, Math.max(6, highRange / 2 + 4))
                    : kind == DistrictKind.RESIDENCIAL ? Math.min(28, Math.max(14, highRange))
                    : Math.min(20, Math.max(6, highRange));
            minAllowed = Math.min(minAllowed, townGroundY - downLimit);
            maxAllowed = Math.max(maxAllowed, townGroundY + upLimit);
        }
        int maxSpread = allowHeavyTerraform ? 10 : 5;
        int maxCarve = allowHeavyTerraform ? MAX_CARVE_DEPTH : 3;
        int maxFill = allowHeavyTerraform ? MAX_FILL_HEIGHT : 2;
        int step = 2;

        for (TerraceLayout layout : layouts) {
            int hw = layout.width / 2;
            int hd = layout.depth / 2;
            for (int x = cx - radius + hw + 1; x <= cx + radius - hw - 1; x += step) {
                for (int z = cz - radius + hd + 1; z <= cz + radius - hd - 1; z += step) {
                    Rect area = new Rect(x - hw, z - hd, x - hw + layout.width - 1, z - hd + layout.depth - 1);
                    if (area.minX() < cx - radius || area.maxX() > cx + radius
                            || area.minZ() < cz - radius || area.maxZ() > cz + radius
                            || overlapsAny(reserved, area)
                            || hasBlockingTaken(sim, area, yielding)) {
                        continue;
                    }
                    ObraTerrain.Fit fit = sim.fit(area.minX(), area.minZ(), area.maxX(), area.maxZ());
                    if (fit.spread() > maxSpread || fit.water() > 35
                            || fit.level() < minAllowed || fit.level() > maxAllowed) {
                        continue;
                    }
                    int targetY = fit.level();
                    Integer adjacentY = perimeterLevel(sim, area);
                    if (adjacentY != null && targetY == adjacentY + 1 && fit.spread() <= 4
                            && adjacentY >= minAllowed) {
                        targetY = adjacentY;
                    } else if (targetY == townGroundY + 1 && fit.spread() <= 3 && townGroundY >= minAllowed) {
                        targetY = townGroundY;
                    }
                    int carve = maxSurface(sim, area) - targetY;
                    int fill = targetY - minSurface(sim, area);
                    int baseCarve = maxBaseline(sim, area) - targetY;
                    int baseFill = targetY - minBaseline(sim, area);
                    if (Math.max(carve, baseCarve) > maxCarve || Math.max(fill, baseFill) > maxFill) {
                        continue;
                    }
                    int areaCols = (area.maxX() - area.minX() + 1) * (area.maxZ() - area.minZ() + 1);
                    int playerCols = sim.playerEditedIn(area.minX(), area.minZ(), area.maxX(), area.maxZ());
                    if (!allowHeavyTerraform && playerCols * 5 > areaCols) {
                        continue;
                    }
                    int disturbedPlayer = 0;
                    int flatPlayer = 0;
                    if (playerCols > 0) {
                        for (int px = area.minX(); px <= area.maxX(); px++) {
                            for (int pz = area.minZ(); pz <= area.maxZ(); pz++) {
                                if (sim.playerEdited(px, pz)) {
                                    if (Math.abs(sim.surface(px, pz) - targetY) > 1) {
                                        disturbedPlayer++;
                                    } else {
                                        flatPlayer++;
                                    }
                                }
                            }
                        }
                        if (disturbedPlayer > 6) {
                            continue;
                        }
                    }
                    Point entry = terraceEntry(new Terrace(0, kind, area, targetY, APRON, false, false), cx, cz);
                    if (sim.inside(entry.x(), entry.z()) && Math.abs(sim.surface(entry.x(), entry.z()) - targetY) > 5) {
                        continue;
                    }
                    double dist = anchor != null
                            ? Math.hypot(x - anchor.x(), z - anchor.z()) * 1.5
                            : Math.hypot(x - cx, z - cz);
                    double elevPenalty = switch (kind) {
                        case AGRICOLA -> Math.abs(targetY - townGroundY) * 1.4 + fit.spread() * 1.8
                                + (anchor != null ? dist : 0.0);
                        case COMERCIO -> dist * 0.6 + Math.abs(targetY - townGroundY) * 1.1;
                        case OFICINAS -> Math.abs(targetY - townGroundY) * 1.0 + dist * 0.2;
                        case RESIDENCIAL -> Math.max(0, targetY - townGroundY - 2) * 0.25 + dist * 0.15;
                        case OBRAS_MAIORES, LOTE -> dist * 0.15;
                    };
                    double score = fit.spread() * 0.8 + fit.water() * 0.5 + carve * 1.2 + fill * 2.2
                            + disturbedPlayer * 4.5 - flatPlayer * 0.25 + elevPenalty
                            - layout.capacity * 2.5 - (layout.rows == 2 ? 3.0 : 0.0);
                    if (best == null || score < best.score) {
                        best = new TerraceChoice(area, targetY, layout, score);
                    }
                }
            }
            if (best != null && layout.capacity >= layouts.getFirst().capacity - 1) {
                return best; // keep generous scalable capacity when found
            }
        }
        return best;
    }

    private static Terrace makeTerrace(int id, DistrictKind kind, Rect area, int targetY, ObraTerrain sim) {
        int maxS = maxSurface(sim, area);
        int minS = minSurface(sim, area);
        return new Terrace(id, kind, area, targetY, APRON, maxS - targetY >= 4, targetY - minS >= 4);
    }

    private static void applyTerrace(ObraTerrain sim, Terrace t, Set<Long> yielding) {
        Rect a = t.area;
        for (int x = a.minX() - t.apron; x <= a.maxX() + t.apron; x++) {
            for (int z = a.minZ() - t.apron; z <= a.maxZ() + t.apron; z++) {
                if (!sim.inside(x, z) || (sim.taken(x, z) && !isYielding(yielding, x, z))) {
                    continue;
                }
                int dx = Math.max(0, Math.max(a.minX() - x, x - a.maxX()));
                int dz = Math.max(0, Math.max(a.minZ() - z, z - a.maxZ()));
                int d = Math.max(dx, dz);
                if (d == 0) {
                    sim.setGround(x, z, t.targetY);
                } else if (Math.hypot(dx, dz) <= t.apron + 0.5) {
                    double frac = Math.min(1.0, Math.hypot(dx, dz) / (t.apron + 1.0));
                    int nat = sim.surface(x, z);
                    int blended = (int) Math.round(t.targetY * (1.0 - frac) + nat * frac);
                    sim.setGround(x, z, blended);
                }
            }
        }
    }

    private static boolean isYielding(Set<Long> yielding, int x, int z) {
        return yielding != null && yielding.contains(ObraTerraform.columnKey(x, z));
    }

    private static boolean hasBlockingTaken(ObraTerrain sim, Rect r, Set<Long> yielding) {
        if (sim.takenIn(r.minX(), r.minZ(), r.maxX(), r.maxZ()) == 0) {
            return false;
        }
        if (yielding == null || yielding.isEmpty()) {
            return true;
        }
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if (sim.taken(x, z) && !yielding.contains(ObraTerraform.columnKey(x, z))) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- Phase 4 & 5 helpers ------------------------------------------------

    private static Point terraceEntry(Terrace t, int cx, int cz) {
        int tx = (t.area.minX() + t.area.maxX()) / 2;
        int tz = (t.area.minZ() + t.area.maxZ()) / 2;
        int dx = cx - tx;
        int dz = cz - tz;
        if (Math.abs(dx) > Math.abs(dz)) {
            return new Point(dx > 0 ? t.area.maxX() + 1 : t.area.minX() - 1, tz);
        }
        return new Point(tx, dz > 0 ? t.area.maxZ() + 1 : t.area.minZ() - 1);
    }

    private static List<Slot> enumerateSlots(Terrace t, TerraceLayout layout, ObraTerrain sim, int cx, int cz,
                                             Set<Long> yielding) {
        List<Slot> out = new ArrayList<>();
        Rect a = t.area;
        int halfLot = (layout.pitch - 2) / 2;
        int y = t.targetY + 1;
        if (layout.horizontal) {
            if (layout.rows == 2) {
                int z0 = a.minZ() + halfLot;
                int z1 = a.minZ() + layout.pitch + INTERNAL_STREET + halfLot;
                for (int c = 0; c < layout.cols; c++) {
                    int x = a.minX() + c * layout.pitch + halfLot + 1;
                    addSlot(out, sim, x, y, z0, 2, halfLot, yielding); // north row faces south onto street
                    addSlot(out, sim, x, y, z1, 0, halfLot, yielding); // south row faces north onto street
                }
            } else {
                int z = (a.minZ() + a.maxZ()) / 2;
                int turns = cz > z ? 2 : 0;
                for (int c = 0; c < layout.cols; c++) {
                    int x = a.minX() + c * layout.pitch + halfLot + 1;
                    addSlot(out, sim, x, y, z, turns, halfLot, yielding);
                }
            }
        } else {
            if (layout.rows == 2) {
                int x0 = a.minX() + halfLot;
                int x1 = a.minX() + layout.pitch + INTERNAL_STREET + halfLot;
                for (int c = 0; c < layout.cols; c++) {
                    int z = a.minZ() + c * layout.pitch + halfLot + 1;
                    addSlot(out, sim, x0, y, z, 1, halfLot, yielding); // west row faces east onto street
                    addSlot(out, sim, x1, y, z, 3, halfLot, yielding); // east row faces west onto street
                }
            } else {
                int x = (a.minX() + a.maxX()) / 2;
                int turns = cx > x ? 1 : 3;
                for (int c = 0; c < layout.cols; c++) {
                    int z = a.minZ() + c * layout.pitch + halfLot + 1;
                    addSlot(out, sim, x, y, z, turns, halfLot, yielding);
                }
            }
        }
        return out;
    }

    private static void addSlot(List<Slot> out, ObraTerrain sim, int x, int y, int z, int turns, int halfLot,
                                Set<Long> yielding) {
        Rect r = new Rect(x - halfLot, z - halfLot, x + halfLot, z + halfLot);
        if (sim.inside(r.minX(), r.minZ()) && sim.inside(r.maxX(), r.maxZ())
                && !hasBlockingTaken(sim, r, yielding)) {
            out.add(new Slot(new Spot(x, y, z, turns), r));
        }
    }

    private static Slot pickNearestSlot(Piece p, List<Slot> available, List<Rect> occupied) {
        Slot best = null;
        double least = Double.MAX_VALUE;
        for (Slot s : available) {
            Rect pr = p.rect(s.spot);
            if (overlapsAny(occupied, pr)) {
                continue;
            }
            double dist = Math.hypot(s.spot.x() - p.at().x(), s.spot.z() - p.at().z());
            if (dist < least) {
                least = dist;
                best = s;
            }
        }
        return best;
    }

    private static Spot findFallbackSpot(ObraTerrain sim, int cx, int cz, int radius, int townGroundY, Piece p,
                                         List<Rect> occupied, Set<Long> roads, Set<Long> yielding) {
        Spot best = null;
        double least = Double.MAX_VALUE;
        for (int x = cx - radius + p.radius(); x <= cx + radius - p.radius(); x += 2) {
            for (int z = cz - radius + p.radius(); z <= cz + radius - p.radius(); z += 2) {
                Rect r = p.rect(new Spot(x, 0, z, 0));
                if (overlapsAny(occupied, r) || overlapsRoads(r, roads) || hasBlockingTaken(sim, r.grow(1), yielding)) {
                    continue;
                }
                ObraTerrain.Fit fit = sim.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                if (fit.spread() > ObraTerraform.MAX_SPREAD) {
                    continue;
                }
                int bestTurns = 0;
                double bestBonus = 0;
                for (int turns = 0; turns < 4; turns++) {
                    int[] f = ObraGrid.STEP[turns];
                    long key = ObraTerraform.columnKey(x + f[0] * (p.radius() + 2), z + f[1] * (p.radius() + 2));
                    if (roads.contains(key)) {
                        bestTurns = turns;
                        bestBonus = -6.0;
                        break;
                    }
                }
                double score = fit.spread() * 1.5 + Math.abs(fit.level() - townGroundY) * 0.5
                        + Math.hypot(x - p.at().x(), z - p.at().z()) * 0.15 + bestBonus;
                if (score < least) {
                    least = score;
                    best = new Spot(x, fit.level() + 1, z, bestTurns);
                }
            }
        }
        return best;
    }

    private static Spot findLampSpot(ObraTerrain sim, int cx, int cz, int radius, Piece lamp, Set<Long> roads,
                                     List<Rect> occupied, Set<Long> yielding) {
        Spot best = null;
        double least = Double.MAX_VALUE;
        for (int x = cx - radius + 1; x <= cx + radius - 1; x += 2) {
            for (int z = cz - radius + 1; z <= cz + radius - 1; z += 2) {
                if ((sim.taken(x, z) && !isYielding(yielding, x, z))
                        || roads.contains(ObraTerraform.columnKey(x, z))) {
                    continue;
                }
                Rect r = lamp.rect(new Spot(x, 0, z, 0));
                if (overlapsAny(occupied, r)) {
                    continue;
                }
                boolean nearRoad = false;
                for (int[] d : ObraGrid.STEP) {
                    if (roads.contains(ObraTerraform.columnKey(x + d[0], z + d[1]))) {
                        nearRoad = true;
                        break;
                    }
                }
                if (!nearRoad) {
                    continue;
                }
                double dist = Math.hypot(x - lamp.at().x(), z - lamp.at().z());
                if (dist < least) {
                    least = dist;
                    best = new Spot(x, sim.surface(x, z) + 1, z, lamp.at().turns());
                }
            }
        }
        return best;
    }

    // ---- District persistence & future build suggestions --------------------

    static String encodeTerrace(Terrace t) {
        return t.id + ";" + t.kind.name() + ";" + t.area.minX() + ";" + t.area.minZ() + ";"
                + t.area.maxX() + ";" + t.area.maxZ() + ";" + t.targetY + ";" + t.apron + ";"
                + t.carvedMountain + ";" + t.raisedFill;
    }

    static Terrace decodeTerrace(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] p = raw.split(";");
        if (p.length < 10) {
            return null;
        }
        try {
            return new Terrace(Integer.parseInt(p[0]), DistrictKind.valueOf(p[1]),
                    new Rect(Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                            Integer.parseInt(p[4]), Integer.parseInt(p[5])),
                    Integer.parseInt(p[6]), Integer.parseInt(p[7]),
                    Boolean.parseBoolean(p[8]), Boolean.parseBoolean(p[9]));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Suggests free, well-spaced build spots inside saved terraces belonging to a building's district.
     * Pure and JUnit-safe.
     */
    static List<Spot> suggestInDistrict(ObraShape shape, ObraTerrain terrain, List<Terrace> districtTerraces,
                                        int cx, int cz, int radius, int tolerance, int maxCount) {
        if (shape == null || terrain == null || districtTerraces == null || districtTerraces.isEmpty()
                || maxCount <= 0) {
            return List.of();
        }
        record CandidateSpot(Spot spot, double score) {
        }
        List<CandidateSpot> found = new ArrayList<>();
        for (Terrace t : districtTerraces) {
            Rect a = t.area;
            int tx = (a.minX() + a.maxX()) / 2;
            int tz = (a.minZ() + a.maxZ()) / 2;
            for (int x = a.minX(); x <= a.maxX(); x += 2) {
                for (int z = a.minZ(); z <= a.maxZ(); z += 2) {
                    int dx = tx - x;
                    int dz = tz - z;
                    int prefTurns = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? 1 : 3) : (dz > 0 ? 2 : 0);
                    CandidateSpot bestAt = null;
                    for (int turns = 0; turns < 4; turns++) {
                        Rect r = shape.rect(new Spot(x, 0, z, turns)).grow(1);
                        int far = Math.max(Math.max(cx - r.minX(), r.maxX() - cx),
                                Math.max(cz - r.minZ(), r.maxZ() - cz));
                        if (far > radius) {
                            continue;
                        }
                        if (r.minX() < a.minX() - 1 || r.maxX() > a.maxX() + 1
                                || r.minZ() < a.minZ() - 1 || r.maxZ() > a.maxZ() + 1) {
                            continue;
                        }
                        if (terrain.takenIn(r.minX(), r.minZ(), r.maxX(), r.maxZ()) > 0 || terrain.heldIn(r)) {
                            continue;
                        }
                        ObraTerrain.Fit fit = terrain.fit(r.minX(), r.minZ(), r.maxX(), r.maxZ());
                        if (fit.spread() > tolerance) {
                            continue;
                        }
                        double score = fit.spread() * 1.5
                                + Math.abs(fit.level() - t.targetY) * 1.2
                                + Math.hypot(x - cx, z - cz) * 0.08
                                + (turns == prefTurns ? 0.0 : 0.8);
                        if (bestAt == null || score < bestAt.score) {
                            bestAt = new CandidateSpot(new Spot(x, fit.level() + 1, z, turns), score);
                        }
                    }
                    if (bestAt != null) {
                        found.add(bestAt);
                    }
                }
            }
        }
        found.sort(Comparator.comparingDouble(CandidateSpot::score));
        int minSep = Math.max(4, Math.max(shape.maxX() - shape.minX(), shape.maxZ() - shape.minZ()) + 1);
        List<Spot> chosen = new ArrayList<>();
        for (CandidateSpot c : found) {
            boolean close = chosen.stream().anyMatch(other ->
                    Math.hypot(other.x() - c.spot.x(), other.z() - c.spot.z()) < minSep);
            if (!close) {
                chosen.add(c.spot);
                if (chosen.size() >= maxCount) {
                    break;
                }
            }
        }
        return chosen;
    }

    // ---- Terraforming model builder (for preview & Parte 2 execution) -------

    private static ObraModel buildTerraformModel(List<Terrace> terraces, ObraTerrain clean,
                                                 Set<Long> yielding, Set<Long> protectedDoorCols,
                                                 Set<Long> protectedCols) {
        Map<Pos, String> blocks = new LinkedHashMap<>();
        for (Terrace t : terraces) {
            Rect a = t.area;
            for (int x = a.minX() - t.apron; x <= a.maxX() + t.apron; x++) {
                for (int z = a.minZ() - t.apron; z <= a.maxZ() + t.apron; z++) {
                    if (!clean.inside(x, z) || (clean.taken(x, z) && !isYielding(yielding, x, z))
                            || (protectedCols != null && protectedCols.contains(ObraTerraform.columnKey(x, z)))
                            || clean.playerEdited(x, z)) {
                        continue;
                    }
                    int dx = Math.max(0, Math.max(a.minX() - x, x - a.maxX()));
                    int dz = Math.max(0, Math.max(a.minZ() - z, z - a.maxZ()));
                    int d = Math.max(dx, dz);
                    double dist = Math.hypot(dx, dz);
                    double edgeRadius = t.apron + 0.25 + (ObraNature.noise(x, z, 3, t.id * 17 + 5) - 0.5) * 1.6;
                    if (d > 0 && dist > edgeRadius) {
                        continue;
                    }
                    int nat = clean.surface(x, z);
                    int targetY;
                    if (d == 0) {
                        targetY = t.targetY;
                    } else {
                        double nSlope = ObraNature.noise(x, z, 3, t.id * 31 + 11) - 0.5;
                        double frac = Math.clamp((dist + nSlope * 0.9) / Math.max(1.0, edgeRadius + 0.4), 0.0, 1.0);
                        targetY = (int) Math.round(t.targetY * (1.0 - frac) + nat * frac);
                    }
                    if (nat < targetY && protectedDoorCols != null
                            && protectedDoorCols.contains(ObraTerraform.columnKey(x, z))) {
                        continue; // never raise apron dirt over a neighbor's doorway
                    }
                    boolean outerBand = d > 0 && dist >= edgeRadius - 1.25;
                    double wallNoise = ObraNature.noise(x, z, 2, t.id * 13 + 7);
                    if (nat > targetY) {
                        // Extend clearance upward so tree trunks/canopies inside the terrace aren't sliced at nat + 2
                        // (ObraLoose still sweeps disconnected canopies taller than this).
                        int cutTop = d == 0 ? nat + 6 : nat + 4;
                        for (int y = targetY + 1; y <= cutTop; y++) {
                            blocks.put(new Pos(x, y, z), ObraGrid.AIR);
                        }
                        boolean slopeCut = outerBand && nat - targetY >= 2 && (d == t.apron || wallNoise > 0.35);
                        if (slopeCut) {
                            int maxStep = 1 + (int) Math.round(wallNoise * 2.0);
                            int topCut = Math.min(nat, targetY + Math.min(3, maxStep));
                            blocks.put(new Pos(x, targetY, z), "andesite");
                            for (int y = targetY + 1; y <= topCut; y++) {
                                blocks.put(new Pos(x, y, z), retainingWallBlock(x, y, z, targetY + 1, topCut));
                            }
                        } else {
                            boolean innerSlopeCut = d > 0 && nat - targetY > SOIL_DEPTH;
                            blocks.put(new Pos(x, targetY, z),
                                    innerSlopeCut ? retainingBlock(x, targetY, z) : "grass_block");
                        }
                    } else if (nat < targetY) {
                        int bottom = Math.max(clean.floor(x, z) + 1, targetY - MAX_FILL_HEIGHT);
                        boolean edgeWall = outerBand && targetY - nat >= 2 && (d == t.apron || wallNoise > 0.35);
                        for (int y = bottom; y <= targetY; y++) {
                            blocks.put(new Pos(x, y, z), edgeWall
                                    ? retainingWallBlock(x, y, z, bottom, targetY)
                                    : y == targetY ? "grass_block" : "dirt");
                        }
                    }
                }
            }
        }
        return ObraGrid.model(List.of(blocks));
    }

    private static String retainingWallBlock(int x, int y, int z, int bottomY, int topY) {
        if (y == bottomY) {
            return "tuff";
        }
        if (y == topY) {
            return "andesite";
        }
        return Math.floorMod(x * 31 + y * 17 + z * 13, 6) == 0 ? "tuff" : "stone";
    }

    private static String retainingBlock(int x, int y, int z) {
        return switch (Math.floorMod(x * 31 + y * 17 + z * 13, 7)) {
            case 0 -> "tuff";
            case 1, 2 -> "andesite";
            default -> "stone";
        };
    }

    /** Returns the target ground Y of the terrace containing {@code (x, z)}, or null if outside all terraces. */
    static Integer terraceGroundYAt(List<Terrace> terraces, int x, int z) {
        if (terraces == null) {
            return null;
        }
        for (Terrace t : terraces) {
            Rect a = t.area;
            if (x >= a.minX() && x <= a.maxX() && z >= a.minZ() && z <= a.maxZ()) {
                return t.targetY;
            }
        }
        return null;
    }

    /** Lower median surface height of free non-water columns 1-2 blocks outside {@code area}, or null. */
    private static Integer perimeterLevel(ObraTerrain terrain, Rect area) {
        List<Integer> heights = new ArrayList<>();
        for (int x = area.minX() - 2; x <= area.maxX() + 2; x++) {
            for (int z = area.minZ() - 2; z <= area.maxZ() + 2; z++) {
                boolean inside = x >= area.minX() && x <= area.maxX() && z >= area.minZ() && z <= area.maxZ();
                if (inside || !terrain.inside(x, z) || terrain.taken(x, z) || terrain.water(x, z)) {
                    continue;
                }
                heights.add(terrain.surface(x, z));
            }
        }
        if (heights.isEmpty()) {
            return null;
        }
        heights.sort(Integer::compareTo);
        return heights.get((heights.size() - 1) / 2);
    }

    private static int maxSurface(ObraTerrain terrain, Rect r) {
        int max = Integer.MIN_VALUE;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                max = Math.max(max, terrain.surface(x, z));
            }
        }
        return max;
    }

    private static int minSurface(ObraTerrain terrain, Rect r) {
        int min = Integer.MAX_VALUE;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                min = Math.min(min, terrain.surface(x, z));
            }
        }
        return min;
    }

    private static int maxBaseline(ObraTerrain terrain, Rect r) {
        int max = Integer.MIN_VALUE;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                max = Math.max(max, terrain.baseline(x, z));
            }
        }
        return max;
    }

    private static int minBaseline(ObraTerrain terrain, Rect r) {
        int min = Integer.MAX_VALUE;
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                min = Math.min(min, terrain.baseline(x, z));
            }
        }
        return min;
    }

    private static boolean overlapsRoads(Rect r, Set<Long> roads) {
        if (roads == null || roads.isEmpty()) {
            return false;
        }
        for (int x = r.minX(); x <= r.maxX(); x++) {
            for (int z = r.minZ(); z <= r.maxZ(); z++) {
                if (roads.contains(ObraTerraform.columnKey(x, z))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean overlapsAny(List<Rect> rects, Rect candidate) {
        for (Rect r : rects) {
            if (ObraPlanner.touch(r, candidate)) {
                return true;
            }
        }
        return false;
    }
}
