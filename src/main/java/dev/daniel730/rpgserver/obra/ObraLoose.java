package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import org.bukkit.Material;
import org.bukkit.Tag;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Bits of hill and tops of trees that hang in the air after the master dug under them. What people built stays: any
 * worked block keeps the whole bit where it is.
 */
final class ObraLoose {

    static final int MOST_EARTH = 80;
    static final int MOST_TREE = 900;
    static final int MOST_PAVING = 4;
    /** Same, mixed with rock as in the roads of the master. */
    static final int MOST_MIXED = 24;
    /** A flat floor of earth this large with straight sides was laid by somebody. */
    static final int FLOOR = 16;

    /** {@code EARTH}: ground; {@code STREAK}: rock that runs through it in veins; {@code WOOD}: trunks and leaves; {@code PLANT}: what hangs or climbs on either;
     * {@code SPROUT}: what needs a block under it. */
    enum Kind { AIR, EARTH, WOOD, PLANT, SPROUT, STREAK, PAVING, KEPT }

    interface Lookup {
        Kind at(int x, int y, int z);
    }

    /** Plants that hold on to a side or a ceiling. */
    private static final Set<Material> HANGING = EnumSet.of(Material.VINE, Material.GLOW_LICHEN,
            Material.HANGING_ROOTS, Material.SPORE_BLOSSOM, Material.MANGROVE_PROPAGULE, Material.CAVE_VINES,
            Material.CAVE_VINES_PLANT, Material.PALE_HANGING_MOSS, Material.SCULK_VEIN, Material.RESIN_CLUMP,
            Material.WEEPING_VINES, Material.WEEPING_VINES_PLANT, Material.LILY_PAD, Material.FROGSPAWN,
            Material.SEAGRASS, Material.TALL_SEAGRASS, Material.BUBBLE_COLUMN, Material.FIRE, Material.SOUL_FIRE);

    private ObraLoose() {
    }

    static Kind kind(Material m) {
        if (m.isAir() || m == Material.WATER || m == Material.LAVA) {
            return Kind.AIR;
        }
        if (m.name().endsWith("_ORE")) {
            return Kind.KEPT;
        }
        if (ObraItems.natural(m)) {
            if (Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m)) {
                return Kind.WOOD;
            }
            return !m.isSolid() ? HANGING.contains(m) ? Kind.PLANT : Kind.SPROUT : !ObraItems.earth(m) ? Kind.KEPT : switch (m) {
                case ANDESITE, DIORITE, GRANITE, TUFF, GRAVEL, CLAY -> Kind.STREAK;
                default -> Kind.EARTH;
            };
        }
        return ObraItems.paving(m) || Tag.PLANKS.isTagged(m) || Tag.WOODEN_FENCES.isTagged(m)
                ? Kind.PAVING : Kind.KEPT; // old roads leave pieces of their bridges
    }

    /** Bits between the two corners that touch nothing which stands on the bottom or goes out of the sides. */
    static List<Set<Pos>> floating(Pos low, Pos high, Lookup world) {
        Box box = new Box(low, high, world);
        List<Set<Pos>> out = new ArrayList<>();
        box.parts(false, out); // trees grow over the corners, so whole trees hang only when no corner holds them
        box.sprouts(out);
        box.parts(true, out);  // earth in the air over a corner still looks loose
        return out;
    }

    private static final class Box {
        final Pos low;
        final int wide;
        final int high;
        final int deep;
        final Kind[] kinds;

        Box(Pos low, Pos high, Lookup world) {
            this.low = low;
            this.wide = high.x() - low.x() + 1;
            this.high = high.y() - low.y() + 1;
            this.deep = high.z() - low.z() + 1;
            this.kinds = new Kind[wide * this.high * deep];
            for (int x = 0; x < wide; x++) {
                for (int z = 0; z < deep; z++) {
                    for (int y = 0; y < this.high; y++) {
                        kinds[at(x, y, z)] = world.at(low.x() + x, low.y() + y, low.z() + z);
                    }
                }
            }
        }

        int at(int x, int y, int z) {
            return (x * deep + z) * high + y;
        }

        /** Flowers and grass whose ground is gone: the game drops them as soon as somebody touches one. */
        void sprouts(List<Set<Pos>> out) {
            for (int i = 0; i < kinds.length; i++) { // upwards, so that the top of a tall plant follows its foot
                if (i % high > 0 && kinds[i] == Kind.SPROUT && kinds[i - 1] == Kind.AIR) {
                    kinds[i] = Kind.AIR;
                    out.add(Set.of(new Pos(low.x() + i / high / deep, low.y() + i % high, low.z() + i / high % deep)));
                }
            }
        }

        /** {@code faces}: only blocks that share a face hold each other. */
        void parts(boolean faces, List<Set<Pos>> out) {
            BitSet seen = new BitSet(kinds.length);
            for (int start = 0; start < kinds.length; start++) {
                if (kinds[start] == Kind.AIR || seen.get(start)) {
                    continue;
                }
                List<Integer> part = new ArrayList<>(List.of(start));
                seen.set(start);
                boolean held = false;
                for (int i = 0; i < part.size(); i++) {
                    int y = part.get(i) % high;
                    int z = part.get(i) / high % deep;
                    int x = part.get(i) / high / deep;
                    held |= y == 0 || x == 0 || z == 0 || x == wide - 1 || z == deep - 1;
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            for (int dz = -1; dz <= 1; dz++) {
                                if (faces && Math.abs(dx) + Math.abs(dy) + Math.abs(dz) != 1 || x + dx < 0 || y + dy < 0
                                        || z + dz < 0 || x + dx >= wide || y + dy >= high || z + dz >= deep) {
                                    continue;
                                }
                                int next = at(x + dx, y + dy, z + dz);
                                if (kinds[next] != Kind.AIR && !seen.get(next)) {
                                    seen.set(next);
                                    part.add(next);
                                }
                            }
                        }
                    }
                }
                if (!held && loose(part, faces)) {
                    Set<Pos> bit = new LinkedHashSet<>();
                    part.forEach(i -> {
                        kinds[i] = Kind.AIR;
                        bit.add(new Pos(low.x() + i / high / deep, low.y() + i % high, low.z() + i / high % deep));
                    });
                    out.add(bit);
                }
            }
        }

        private boolean loose(List<Integer> part, boolean faces) {
            int earth = 0;
            int wood = 0;
            int paving = 0;
            int streaks = 0;
            int lowest = Integer.MAX_VALUE;
            int highest = Integer.MIN_VALUE;
            int x0 = wide;
            int x1 = 0;
            int z0 = deep;
            int z1 = 0;
            for (int i : part) {
                if (kinds[i] == Kind.KEPT) {
                    return false;
                }
                if (kinds[i] == Kind.WOOD) {
                    wood++;
                } else if (kinds[i] != Kind.PLANT && kinds[i] != Kind.SPROUT) {
                    earth++;
                    paving += kinds[i] == Kind.PAVING ? 1 : 0;
                    streaks += kinds[i] == Kind.STREAK ? 1 : 0;
                    lowest = Math.min(lowest, i % high);
                    highest = Math.max(highest, i % high);
                    x0 = Math.min(x0, i / high / deep);
                    x1 = Math.max(x1, i / high / deep);
                    z0 = Math.min(z0, i / high % deep);
                    z1 = Math.max(z1, i / high % deep);
                }
            }
            if (faces && wood > 0) {
                return false; // branches grow from corner to corner
            }
            boolean mixed = streaks > 0 && streaks < earth; // nobody lays a floor like that
            return earth <= MOST_EARTH && wood <= MOST_TREE && paving <= (mixed ? MOST_MIXED : MOST_PAVING)
                    && (mixed || earth < FLOOR || lowest < highest || earth * 5 < (x1 - x0 + 1) * (z1 - z0 + 1) * 4);
        }
    }
}
