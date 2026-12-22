package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Blocks of a building in world coordinates, grouped by stage and already in placement order.
 * Gzip file: "OBR1", palette (count + length-prefixed UTF-8 block states), stages (count, then per
 * stage a block count and x:int y:short z:int palette:ushort records).
 */
public record ObraModel(List<String> palette, List<List<Entry>> stages) {

    private static final int MAGIC = 0x4F425231; // "OBR1"

    public record Entry(int x, int y, int z, int state) {
    }

    public static ObraModel read(InputStream raw) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(raw)))) {
            if (in.readInt() != MAGIC) {
                throw new IOException("não é um modelo de obra");
            }
            List<String> palette = new ArrayList<>();
            for (int n = in.readUnsignedShort(); n > 0; n--) {
                palette.add(new String(in.readNBytes(in.readUnsignedShort()), StandardCharsets.UTF_8));
            }
            List<List<Entry>> stages = new ArrayList<>();
            for (int n = in.readUnsignedShort(); n > 0; n--) {
                int count = in.readInt();
                List<Entry> stage = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    Entry entry = new Entry(in.readInt(), in.readShort(), in.readInt(), in.readUnsignedShort());
                    if (entry.state() >= palette.size()) {
                        throw new IOException("bloco fora da paleta");
                    }
                    stage.add(entry);
                }
                stages.add(stage);
            }
            return new ObraModel(palette, stages);
        }
    }

    public void write(OutputStream raw) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(raw)))) {
            out.writeInt(MAGIC);
            out.writeShort(palette.size());
            for (String state : palette) {
                byte[] bytes = state.getBytes(StandardCharsets.UTF_8);
                out.writeShort(bytes.length);
                out.write(bytes);
            }
            out.writeShort(stages.size());
            for (List<Entry> stage : stages) {
                out.writeInt(stage.size());
                for (Entry e : stage) {
                    out.writeInt(e.x());
                    out.writeShort(e.y());
                    out.writeInt(e.z());
                    out.writeShort(e.state());
                }
            }
        }
    }

    /** The same building in other blocks. */
    ObraModel painted(UnaryOperator<String> paint) {
        return new ObraModel(palette.stream().map(paint).toList(), stages);
    }

    /** Block names by position, without "minecraft:", as the drawing tools use them. */
    Map<Pos, String> blocks() {
        Map<Pos, String> out = new LinkedHashMap<>();
        stages.forEach(stage -> stage.forEach(e -> out.put(new Pos(e.x(), e.y(), e.z()),
                palette.get(e.state()).replace("minecraft:", ""))));
        return out;
    }

    /** Final look: last state of every position across all stages. */
    public Map<Entry, Integer> merged() {
        Map<Entry, Integer> out = new LinkedHashMap<>();
        for (List<Entry> stage : stages) {
            for (Entry e : stage) {
                out.put(new Entry(e.x(), e.y(), e.z(), 0), e.state());
            }
        }
        return out;
    }
}
