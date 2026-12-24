package dev.daniel730.rpgserver.festa;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What the party puts in the tavern: blocks, which are written down in a file before they change so that all of them
 * can go back, and small ornaments that are only entities and are never saved.
 */
final class FestaDecor {

    /** {@code was} is what stood there when the decoration was drawn. */
    private record Piece(int x, int y, int z, BlockData data, Material was) {
    }

    /** Middle and size of a small cube; {@code blink} is 0 or 9 for what is always lit and 1 to 4 for the lights. */
    private record Ornament(BlockData data, float x, float y, float z, float w, float h, float d, int blink) {
    }

    /** Somewhere for a guest, from the origin. */
    record Seat(int x, int y, int z, float yaw) {
    }

    private static final Display.Brightness LIT = new Display.Brightness(15, 15);
    private static final Display.Brightness DIM = new Display.Brightness(5, 5);

    private final File file;
    private final List<Piece> pieces = new ArrayList<>();
    private final List<Ornament> ornaments = new ArrayList<>();
    private final List<Seat> seats = new ArrayList<>();
    /** Blocks that were changed and what they were, by block key. */
    private final Map<Long, String> before = new LinkedHashMap<>();
    private final Map<Long, Material> ours = new HashMap<>();
    private final List<BlockDisplay> shown = new ArrayList<>();
    private int beat;

    FestaDecor(File file) {
        this.file = file;
    }

    void load() throws IOException {
        pieces.clear();
        ornaments.clear();
        seats.clear();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                FestaDecor.class.getResourceAsStream("/festa/natal.txt")), StandardCharsets.UTF_8))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                switch (line.isEmpty() ? '#' : line.charAt(0)) {
                    case 'b' -> {
                        String[] p = line.substring(2).split("\\|");
                        BlockData data = Bukkit.createBlockData("minecraft:" + p[0]);
                        Material was = Objects.requireNonNull(Material.matchMaterial(p[1]), p[1]);
                        for (String at : p[2].split(" ")) {
                            String[] n = at.split(",");
                            pieces.add(new Piece(Integer.parseInt(n[0]), Integer.parseInt(n[1]),
                                    Integer.parseInt(n[2]), data, was));
                        }
                    }
                    case 'd' -> {
                        String[] p = line.substring(2).split(" ");
                        float[] n = new float[6];
                        for (int i = 0; i < n.length; i++) {
                            n[i] = Float.parseFloat(p[i + 1]);
                        }
                        ornaments.add(new Ornament(Bukkit.createBlockData("minecraft:" + p[0]), n[0], n[1], n[2], n[3],
                                n[4], n[5], Integer.parseInt(p[7])));
                    }
                    case 'p' -> {
                        String[] p = line.substring(2).split(" ");
                        seats.add(new Seat(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                                Float.parseFloat(p[3])));
                    }
                    default -> {
                    }
                }
            }
        }
        before.clear();
        if (file.isFile()) {
            for (String line : Files.readAllLines(file.toPath())) {
                int cut = line.indexOf(' ');
                before.put(Long.parseLong(line.substring(0, cut)), line.substring(cut + 1));
            }
        }
    }

    List<Seat> seats() {
        return seats;
    }

    /** Chunks everything is in, as x and z. */
    Collection<int[]> chunks(Location origin) {
        Map<Long, int[]> out = new HashMap<>();
        for (Piece p : pieces) {
            int x = origin.getBlockX() + p.x >> 4;
            int z = origin.getBlockZ() + p.z >> 4;
            out.put((long) x << 32 ^ z & 0xffffffffL, new int[]{x, z});
        }
        return out.values();
    }

    boolean placed() {
        return !before.isEmpty();
    }

    /** A block that belongs to the decoration. */
    boolean owns(Block block) {
        long key = block.getBlockKey();
        return before.containsKey(key) && block.getType() == ours.get(key);
    }

    /** Puts up what is missing. Chests, signs and whatever somebody built since the drawing stay. */
    int place(Location origin) throws IOException {
        World world = origin.getWorld();
        Map<Block, BlockData> change = new LinkedHashMap<>();
        ours.clear();
        for (Piece p : pieces) {
            Block block = world.getBlockAt(origin.getBlockX() + p.x, origin.getBlockY() + p.y,
                    origin.getBlockZ() + p.z);
            long key = block.getBlockKey();
            Material now = block.getType();
            ours.put(key, p.data.getMaterial());
            if (block.getBlockData().equals(p.data) || block.getState(false) instanceof TileState
                    || now != p.was && !(soft(now) && soft(p.was))) {
                continue;
            }
            before.putIfAbsent(key, block.getBlockData().getAsString());
            change.put(block, p.data);
        }
        if (!change.isEmpty()) {
            save(); // first on the disk, then in the world
            change.forEach((block, data) -> block.setBlockData(data, false));
        }
        return change.size();
    }

    /** Everything back to what it was, except what players changed in the meantime. */
    int remove(Location origin) throws IOException {
        World world = origin.getWorld();
        Map<Long, Material> put = new HashMap<>();
        for (Piece p : pieces) {
            put.put(Block.getBlockKey(origin.getBlockX() + p.x, origin.getBlockY() + p.y, origin.getBlockZ() + p.z),
                    p.data.getMaterial());
        }
        int count = 0;
        for (Map.Entry<Long, String> one : before.entrySet()) {
            Block block = world.getBlockAtKey(one.getKey());
            Material now = block.getType();
            Material was = put.get(one.getKey());
            if (now == was || soft(now) && (was == null || soft(was))) {
                block.setBlockData(Bukkit.createBlockData(one.getValue()), false);
                count++;
            }
        }
        before.clear();
        ours.clear();
        Files.deleteIfExists(file.toPath());
        return count;
    }

    private void save() throws IOException {
        List<String> lines = new ArrayList<>();
        before.forEach((key, data) -> lines.add(key + " " + data));
        File part = new File(file.getPath() + ".novo");
        Files.write(part.toPath(), lines);
        Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** Air, snow and small plants, which may take each other's place. */
    private static boolean soft(Material m) {
        return m.isAir() || m == Material.LIGHT || m == Material.SNOW || m == Material.WHITE_CARPET
                || m == Material.SHORT_GRASS || m == Material.FERN || m == Material.BUSH || m == Material.LEAF_LITTER
                || Tag.SMALL_FLOWERS.isTagged(m);
    }

    // ---- ornaments ----------------------------------------------------------

    /** Shows the ornaments, or puts all of them again when the chunks were unloaded. */
    void show(Location origin) {
        if (!shown.isEmpty() && shown.stream().allMatch(BlockDisplay::isValid)) {
            return;
        }
        hide();
        for (Ornament o : ornaments) {
            Location at = origin.clone().add(o.x, o.y, o.z);
            shown.add(at.getWorld().spawn(at, BlockDisplay.class, d -> {
                d.setPersistent(false);
                d.setBlock(o.data);
                d.setBrightness(LIT);
                d.setViewRange(o.blink == 9 ? 2f : 1f);
                d.setTransformation(new Transformation(new Vector3f(-o.w / 2, -o.h / 2, -o.d / 2), new Quaternionf(),
                        new Vector3f(o.w, o.h, o.d), new Quaternionf()));
            }));
        }
    }

    void hide() {
        shown.forEach(BlockDisplay::remove);
        shown.clear();
    }

    /** One colour of the lights goes down and the one before comes back. */
    void blink() {
        beat++;
        for (int i = 0; i < shown.size(); i++) {
            int group = ornaments.get(i).blink;
            if (group < 1 || group > 4) {
                continue;
            }
            if (group == beat % 4 + 1) {
                shown.get(i).setBrightness(DIM);
            } else if (group == (beat - 1) % 4 + 1) {
                shown.get(i).setBrightness(LIT);
            }
        }
    }
}
