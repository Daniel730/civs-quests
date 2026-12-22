package dev.daniel730.rpgserver.obra;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Block states by position while a building is being generated, with the usual connections worked out. */
final class ObraGrid {

    static final String AIR = "air";
    static final String[] SIDES = {"north", "east", "south", "west"};
    static final int[][] STEP = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
    private static final List<String> NOT_FULL = List.of("lantern", "carpet", "fence", "_wall", "pane", "bars",
            "rod", "stairs", "chain", "poppy", "cornflower", "dandelion", "tulip", "wheat", "carrots", "potatoes",
            "beetroots", "water", "lava", "campfire", "cauldron", AIR, "slab", "trapdoor", "door", "potted", "banner",
            "ladder", "_bed", "cocoa", "bush", "sign", "leaves", "chest", "candle", "bell", "rail", "vine", "allium",
            "orchid", "bluet", "daisy", "lily", "torch", "button", "pressure_plate", "redstone_wire", "brewing",
            "anvil", "lectern", "grindstone", "cactus", "sugar_cane", "sapling", "enchanting", "petals", "short_grass",
            "fern", "cluster", "azalea");

    record Pos(int x, int y, int z) {
    }

    final Map<Pos, String> blocks = new HashMap<>();

    void set(int x, int y, int z, String state) {
        blocks.put(new Pos(x, y, z), state);
    }

    String get(int x, int y, int z) {
        return blocks.get(new Pos(x, y, z));
    }

    void remove(int x, int y, int z) {
        blocks.remove(new Pos(x, y, z));
    }

    static int side(String name) {
        return switch (name) {
            case "north" -> 0;
            case "east" -> 1;
            case "south" -> 2;
            case "west" -> 3;
            default -> -1;
        };
    }

    static String opposite(String side) {
        return SIDES[(side(side) + 2) % 4];
    }

    static String name(String state) {
        int bracket = state.indexOf('[');
        return bracket < 0 ? state : state.substring(0, bracket);
    }

    static Map<String, String> properties(String state) {
        Map<String, String> out = new TreeMap<>();
        int bracket = state.indexOf('[');
        if (bracket >= 0) {
            for (String pair : state.substring(bracket + 1, state.length() - 1).split(",")) {
                int eq = pair.indexOf('=');
                out.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        return out;
    }

    static String state(String name, Map<String, String> properties) {
        if (properties.isEmpty()) {
            return name;
        }
        List<String> pairs = new ArrayList<>();
        properties.forEach((k, v) -> pairs.add(k + "=" + v));
        return name + "[" + String.join(",", pairs) + "]";
    }

    /** The state after turning the building clockwise by quarter turns. */
    static String rotate(String state, int turns) {
        int t = Math.floorMod(turns, 4);
        if (t == 0 || state.indexOf('[') < 0) {
            return state;
        }
        Map<String, String> out = new TreeMap<>();
        properties(state).forEach((k, v) -> {
            if (side(k) >= 0) {
                out.put(SIDES[(side(k) + t) % 4], v);
            } else if (k.equals("facing") && side(v) >= 0) {
                out.put(k, SIDES[(side(v) + t) % 4]);
            } else if (k.equals("axis") && t % 2 == 1 && !v.equals("y")) {
                out.put(k, v.equals("x") ? "z" : "x");
            } else if (k.equals("rotation")) {
                out.put(k, String.valueOf((Integer.parseInt(v) + 4 * t) % 16));
            } else {
                out.put(k, v);
            }
        });
        return state(name(state), out);
    }

    static boolean full(String state) {
        return state != null && (state.startsWith("sea_lantern") || NOT_FULL.stream().noneMatch(state::contains)
                && !state.equals("red_mushroom") && !state.equals("brown_mushroom"));
    }

    /** Joins fences, walls, panes and stairs to their neighbours and keeps leaves and lanterns in place. */
    void connect() {
        Map<Pos, String> joined = new HashMap<>();
        blocks.forEach((p, state) -> {
            if (state.endsWith("_fence") || state.endsWith("_wall") || pane(state)) {
                Map<String, String> on = new TreeMap<>();
                for (int d = 0; d < 4; d++) {
                    if (joins(state, get(p.x + STEP[d][0], p.y, p.z + STEP[d][1]))) {
                        on.put(SIDES[d], state.endsWith("_wall") ? "low" : "true");
                    }
                }
                joined.put(p, state(state, on));
            } else if (state.equals("lantern") || state.equals("soul_lantern")) {
                String below = get(p.x, p.y - 1, p.z);
                String above = get(p.x, p.y + 1, p.z);
                boolean stands = full(below) || below != null && (name(below).endsWith("_fence")
                        || name(below).endsWith("_wall"));
                joined.put(p, stands || above == null || above.equals(AIR) ? state : state + "[hanging=true]");
            } else if (state.endsWith("_leaves")) {
                joined.put(p, state + "[persistent=true]");
            }
        });
        blocks.putAll(joined);
        Map<Pos, String> corners = new HashMap<>();
        blocks.forEach((p, state) -> {
            if (name(state).endsWith("_stairs")) {
                corners.put(p, corner(p, properties(state), name(state)));
            }
        });
        blocks.putAll(corners);
        connectChests();
    }

    /** Pairs adjacent single chests with the same material and facing into Minecraft left/right double chests. */
    void connectChests() {
        List<Pos> chests = new ArrayList<>();
        blocks.forEach((p, state) -> {
            String n = name(state);
            if ((n.equals("chest") || n.equals("trapped_chest"))
                    && properties(state).getOrDefault("type", "single").equals("single")) {
                chests.add(p);
            }
        });
        chests.sort(Comparator.comparingInt(Pos::y).thenComparingInt(Pos::z).thenComparingInt(Pos::x));
        java.util.Set<Pos> paired = new java.util.HashSet<>();
        for (Pos p : chests) {
            if (paired.contains(p)) {
                continue;
            }
            String stateP = blocks.get(p);
            String matP = name(stateP);
            Map<String, String> propsP = properties(stateP);
            int facing = side(propsP.getOrDefault("facing", "north"));
            if (facing < 0) {
                continue;
            }
            int cw = (facing + 1) % 4;
            Pos q = new Pos(p.x() + STEP[cw][0], p.y(), p.z() + STEP[cw][1]);
            if (paired.contains(q)) {
                continue;
            }
            String stateQ = blocks.get(q);
            if (stateQ == null || !name(stateQ).equals(matP)) {
                continue;
            }
            Map<String, String> propsQ = properties(stateQ);
            if (!propsQ.getOrDefault("type", "single").equals("single")
                    || side(propsQ.getOrDefault("facing", "north")) != facing) {
                continue;
            }
            propsP.put("type", "left");
            propsQ.put("type", "right");
            blocks.put(p, state(matP, propsP));
            blocks.put(q, state(matP, propsQ));
            paired.add(p);
            paired.add(q);
        }
    }

    /** Re-runs chest pairing on an already-saved model without altering any non-chest blocks. */
    static ObraModel pairChestsInModel(ObraModel model) {
        List<Map<Pos, String>> updatedStages = new ArrayList<>(model.stages().size());
        for (List<ObraModel.Entry> stage : model.stages()) {
            ObraGrid grid = new ObraGrid();
            for (ObraModel.Entry e : stage) {
                String state = model.palette().get(e.state());
                String plain = state.startsWith("minecraft:") ? state.substring("minecraft:".length()) : state;
                grid.set(e.x(), e.y(), e.z(), plain);
            }
            grid.connectChests();
            updatedStages.add(grid.blocks);
        }
        return model(updatedStages);
    }

    private static boolean pane(String state) {
        return state.endsWith("glass_pane") || state.equals("iron_bars");
    }

    private static boolean joins(String state, String other) {
        if (other == null) {
            return false;
        }
        String o = name(other);
        if (full(other)) {
            return true;
        }
        if (pane(state)) {
            return pane(o) || o.endsWith("_wall");
        }
        return state.endsWith("_wall") ? o.endsWith("_wall") || pane(o) || o.endsWith("_fence_gate")
                : o.endsWith("_fence") || o.endsWith("_fence_gate");
    }

    private String corner(Pos p, Map<String, String> own, String name) {
        int facing = side(own.getOrDefault("facing", "north"));
        String half = own.getOrDefault("half", "bottom");
        int front = stairAt(p, facing, half);
        int back = stairAt(p, (facing + 2) % 4, half);
        String shape = "straight";
        if (front >= 0 && front % 2 != facing % 2 && stairAt(p, (front + 2) % 4, half) != facing) {
            shape = front == (facing + 3) % 4 ? "outer_left" : "outer_right";
        } else if (back >= 0 && back % 2 != facing % 2 && stairAt(p, back, half) != facing) {
            shape = back == (facing + 3) % 4 ? "inner_left" : "inner_right";
        }
        own.put("facing", SIDES[facing]);
        own.put("half", half);
        own.put("shape", shape);
        return state(name, own);
    }

    /** Facing of the stair next to {@code p} on that side and half, or -1. */
    private int stairAt(Pos p, int side, String half) {
        String other = get(p.x + STEP[side][0], p.y, p.z + STEP[side][1]);
        if (other == null || !name(other).endsWith("_stairs")) {
            return -1;
        }
        Map<String, String> q = properties(other);
        return q.getOrDefault("half", "bottom").equals(half) ? side(q.getOrDefault("facing", "north")) : -1;
    }

    /** Turns the edges of sloped roofs into stairs facing the higher block; keys are full tiles. */
    void slopeRoof(Map<String, String> stairs) {
        Map<Pos, String> out = new HashMap<>();
        blocks.forEach((p, state) -> {
            if (!stairs.containsKey(state) || !empty(get(p.x, p.y + 1, p.z))) {
                return;
            }
            List<Integer> up = new ArrayList<>();
            for (int d = 0; d < 4; d++) {
                if (full(get(p.x + STEP[d][0], p.y + 1, p.z + STEP[d][1]))
                        && empty(get(p.x - STEP[d][0], p.y, p.z - STEP[d][1]))) {
                    up.add(d);
                }
            }
            if (up.size() == 1 || up.size() == 2) {
                out.put(p, stairs.get(state) + "[facing=" + SIDES[up.get(0)] + ",half=bottom]");
            }
        });
        blocks.putAll(out);
    }

    static boolean empty(String state) {
        return state == null || state.equals(AIR);
    }

    /** One model stage per map: air first from the top, then blocks from the ground up. */
    static ObraModel model(List<Map<Pos, String>> stages) {
        Map<String, Integer> palette = new java.util.LinkedHashMap<>();
        List<List<ObraModel.Entry>> out = new ArrayList<>();
        for (Map<Pos, String> stage : stages) {
            List<ObraModel.Entry> entries = new ArrayList<>(stage.size());
            Comparator<Map.Entry<Pos, String>> order = Comparator.comparing(e -> !e.getValue().equals(AIR));
            order = order.thenComparingInt(e -> e.getValue().equals(AIR) ? -e.getKey().y : e.getKey().y)
                    .thenComparingInt(e -> late(e.getValue()) ? 1 : 0)
                    .thenComparingInt(e -> e.getKey().x + e.getKey().z).thenComparingInt(e -> e.getKey().x);
            stage.entrySet().stream().sorted(order).forEach(e -> {
                String state = e.getValue().startsWith("minecraft:") ? e.getValue() : "minecraft:" + e.getValue();
                int index = palette.computeIfAbsent(state, k -> palette.size());
                entries.add(new ObraModel.Entry(e.getKey().x, e.getKey().y, e.getKey().z, index));
            });
            out.add(entries);
        }
        return new ObraModel(new ArrayList<>(palette.keySet()), out);
    }

    private static boolean late(String state) {
        return !full(state);
    }
}
