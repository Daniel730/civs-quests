package dev.daniel730.rpgserver.obra;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.zip.GZIPInputStream;

/**
 * The land around a town as the world generator made it, before anybody dug there. It is written once, from a new world
 * with the same seed ({@code scripts/obra/original_terrain.py}), and never changes.
 */
final class ObraOriginal {

    private static final int MAGIC = 0x4F4E4131; // "ONA1"

    private final int x0;
    private final int z0;
    private final int sizeX;
    private final int sizeZ;
    private final int y0;
    private final String[] palette;
    private final boolean[] earth;
    private final short[][] columns;           // by column, the blocks from y0 up; air above the last one
    private final Set<Long> own = new HashSet<>();

    private ObraOriginal(int x0, int z0, int sizeX, int sizeZ, int y0, String[] palette) {
        this.x0 = x0;
        this.z0 = z0;
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        this.y0 = y0;
        this.palette = palette;
        this.earth = new boolean[palette.length];
        for (int i = 0; i < palette.length; i++) {
            earth[i] = isEarth(ObraGrid.name(palette[i]));
        }
        this.columns = new short[sizeX * sizeZ][];
    }

    static File file(File dir, String town) {
        return new File(dir, town.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_") + ".gz");
    }

    /** Null when nobody wrote it down for that town. */
    static ObraOriginal read(File file) throws IOException {
        if (!file.isFile()) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(
                new FileInputStream(file))))) {
            if (in.readInt() != MAGIC) {
                throw new IOException("formato desconhecido em " + file.getName());
            }
            int[] head = new int[5];
            for (int i = 0; i < head.length; i++) {
                head[i] = in.readInt();
            }
            String[] palette = new String[in.readUnsignedShort()];
            for (int i = 0; i < palette.length; i++) {
                palette[i] = in.readUTF();
            }
            ObraOriginal out = new ObraOriginal(head[0], head[1], head[2], head[3], head[4], palette);
            for (int c = 0; c < out.columns.length; c++) {
                short[] column = new short[in.readUnsignedShort()];
                for (int y = 0; y < column.length; ) {
                    short id = in.readShort();
                    for (int run = in.readUnsignedShort(); run > 0; run--) {
                        column[y++] = id;
                    }
                }
                out.columns[c] = column;
            }
            for (int n = in.readInt(); n > 0; n--) {
                out.own.add(ObraTerraform.columnKey(in.readInt(), in.readInt()));
            }
            return out;
        }
    }

    /** For tests: {@code states} from {@code y0} up, by column. */
    static ObraOriginal of(int x0, int z0, int sizeX, int sizeZ, int y0,
                           BiFunction<Integer, Integer, String[]> states) {
        List<String> palette = new ArrayList<>();
        String[][] all = new String[sizeX * sizeZ][];
        for (int i = 0; i < all.length; i++) {
            all[i] = states.apply(x0 + i / sizeZ, z0 + i % sizeZ);
            for (String s : all[i]) {
                if (!palette.contains(s)) {
                    palette.add(s);
                }
            }
        }
        ObraOriginal out = new ObraOriginal(x0, z0, sizeX, sizeZ, y0, palette.toArray(String[]::new));
        for (int i = 0; i < all.length; i++) {
            out.columns[i] = new short[all[i].length];
            for (int y = 0; y < all[i].length; y++) {
                out.columns[i][y] = (short) palette.indexOf(all[i][y]);
            }
        }
        return out;
    }

    boolean inside(int x, int z) {
        return x >= x0 && z >= z0 && x < x0 + sizeX && z < z0 + sizeZ;
    }

    /** Players gave the column the shape it has. */
    boolean own(int x, int z) {
        return own.contains(ObraTerraform.columnKey(x, z));
    }

    int bottom() {
        return y0;
    }

    /** Highest block of that column, plants and leaves included. */
    int highest(int x, int z) {
        return y0 + column(x, z).length - 1;
    }

    String at(int x, int y, int z) {
        short[] c = inside(x, z) ? column(x, z) : new short[0];
        return y < y0 || y - y0 >= c.length ? ObraGrid.AIR : palette[c[y - y0]];
    }

    /** Rock or soil was there. */
    boolean earth(int x, int y, int z) {
        short[] c = inside(x, z) ? column(x, z) : new short[0];
        return y >= y0 && y - y0 < c.length && earth[c[y - y0]];
    }

    /** Height of the ground under the open sky, below plants, trees and water. */
    int ground(int x, int z) {
        int y = highest(x, z);
        while (y > y0 && !earth(x, y, z)) {
            y--;
        }
        return y;
    }

    boolean water(int x, int z) {
        return ObraGrid.name(at(x, ground(x, z) + 1, z)).equals("water");
    }

    private short[] column(int x, int z) {
        return columns[(x - x0) * sizeZ + z - z0];
    }

    private static boolean isEarth(String name) {
        return switch (name) {
            case "grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "mud", "clay", "sand",
                 "red_sand", "gravel", "sandstone", "red_sandstone", "stone", "andesite", "diorite", "granite", "tuff",
                 "deepslate", "calcite", "dripstone_block", "moss_block", "snow_block", "terracotta" -> true;
            default -> name.endsWith("_ore") || name.startsWith("infested_") || name.endsWith("_terracotta");
        };
    }
}
