package dev.daniel730.rpgserver.obra;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ObraModelTest {

    private static List<ObraDefinition> shipped() {
        return ObraDefinition.parse(YamlConfiguration
                .loadConfiguration(new File("src/main/resources/obras.yml")).getConfigurationSection("obras"));
    }

    @Test
    public void everyShippedBuildingHasAModelWithTheSameStages() throws Exception {
        List<ObraDefinition> obras = shipped();
        assertEquals(14, obras.size());
        for (ObraDefinition obra : obras) {
            if (obra.wall()) {
                assertEquals(6, obra.stages().size());
                continue;
            }
            try (InputStream in = getClass().getResourceAsStream("/obras/" + obra.model() + ".obra.gz")) {
                assertNotNull(obra.id(), in);
                ObraModel model = ObraModel.read(in);
                assertEquals(obra.id(), obra.stages().size(), model.stages().size());
                model.stages().forEach(stage -> assertFalse(obra.id(), stage.isEmpty()));
            }
        }
    }

    @Test
    public void buildingTurnsAroundItsMiddleWithItsBlocks() {
        ObraShape shape = ObraShape.of(new ObraModel(List.of("minecraft:stone", "minecraft:oak_stairs[facing=north]"),
                List.of(List.of(new ObraModel.Entry(0, 0, 0, 1), new ObraModel.Entry(4, 0, 2, 0)))));
        Map<ObraGrid.Pos, String> east = shape.placed(new ObraShape.Spot(100, 70, 50, 1), s -> s).get(0);
        assertEquals("minecraft:oak_stairs[facing=east]", east.get(new ObraGrid.Pos(101, 70, 48)));
        assertEquals("minecraft:stone", east.get(new ObraGrid.Pos(99, 70, 52)));
        assertEquals(new ObraShape.Rect(99, 48, 101, 52), shape.rect(new ObraShape.Spot(100, 70, 50, 1)));
        double[] npc = shape.point("0.5,0,0.5,180", new ObraShape.Spot(100, 70, 50, 1));
        assertEquals(101.5, npc[0], 1e-9);
        assertEquals(48.5, npc[2], 1e-9);
        assertEquals("east", 270, npc[3], 1e-9);
    }

    @Test
    public void rotationMovesConnectionsAndAxis() {
        assertEquals("oak_fence[east=true]", ObraGrid.rotate("oak_fence[north=true]", 1));
        assertEquals("oak_log[axis=z]", ObraGrid.rotate("oak_log[axis=x]", 3));
        assertEquals("oak_log[axis=y]", ObraGrid.rotate("oak_log[axis=y]", 1));
        assertEquals("stone", ObraGrid.rotate("stone", 2));
    }

    @Test
    public void paletteSwapsTheBlockAndKeepsItsState() {
        Map<String, Palette> all = Palette.parse(YamlConfiguration
                .loadConfiguration(new File("src/main/resources/obras.yml")).getConfigurationSection("palettes"));
        assertEquals(4, all.size());
        assertEquals("minecraft:sandstone_stairs[facing=east]",
                all.get("deserto").apply("minecraft:stone_brick_stairs[facing=east]"));
        assertEquals("minecraft:stone_bricks", all.get("cinza").apply("minecraft:stone_bricks"));
        assertEquals("minecraft:lantern", all.get("sombria").apply("minecraft:lantern"));
    }

    @Test
    public void wallClosesAroundTheTownAndSkipsWhatIsTaken() {
        ObraTerrain empty = new ObraTerrain(-60, -60, 121);
        ObraTerrain flat = new ObraTerrain(-60, -60, 121); // with a tall building where the wall goes
        for (int x = -60; x <= 60; x++) {
            for (int z = -60; z <= 60; z++) {
                boolean taken = x > 40 && z > 10 && z < 20;
                flat.set(x, z, taken ? 110 : 64, taken ? 110 : 64, taken);
                empty.set(x, z, 64, 64, false);
            }
        }
        for (String style : List.of("pedra", ObraWalls.SEIREITEI)) {
            for (String shape : List.of(ObraWalls.ROUND, ObraWalls.SQUARE)) {
                ObraWalls.Wall wall = ObraWalls.generate(flat, 0, 0, 48, shape, style, Map.of());
                assertEquals("the walkway does not climb to the roof", highest(
                        ObraWalls.generate(empty, 0, 0, 48, shape, style, Map.of())), highest(wall));
                assertEquals(6, wall.model().stages().size());
                wall.model().stages().subList(0, 4).forEach(stage -> assertTrue(shape, stage.size() > 2000));
                wall.model().stages().subList(4, 6).forEach(stage -> assertTrue(shape, stage.size() > 100));
                assertTrue(wall.model().merged().keySet().stream()
                        .noneMatch(e -> e.x() > 40 && e.z() > 10 && e.z() < 20));
            }
        }
    }

    private static int highest(ObraWalls.Wall wall) {
        return wall.model().merged().keySet().stream().mapToInt(ObraModel.Entry::y).max().orElseThrow();
    }

    @Test
    public void seireiteiNamesItsGatesAndItsThirteenSquads() {
        ObraTerrain flat = new ObraTerrain(-72, -72, 145);
        for (int x = -72; x <= 72; x++) {
            for (int z = -72; z <= 72; z++) {
                flat.set(x, z, 64, 64, false);
            }
        }
        for (String shape : List.of(ObraWalls.ROUND, ObraWalls.SQUARE)) {
            ObraWalls.Wall wall = ObraWalls.generate(flat, 0, 0, 58, shape, ObraWalls.SEIREITEI, Map.of());
            Map<ObraGrid.Pos, String> blocks = wall.model().blocks();
            Map<String, Integer> texts = new HashMap<>();
            for (String post : wall.posts()) {
                if (!post.startsWith(ObraWalls.SIGN)) {
                    continue;
                }
                String[] sign = post.substring(ObraWalls.SIGN.length() + 1).split("\\|");
                assertTrue(post, Integer.parseInt(sign[0]) < 4 && Float.parseFloat(sign[1]) > 0);
                texts.merge(sign[2].replaceAll("§.", ""), 1, Integer::sum);
                String[] p = sign[3].split(",");
                assertEquals(shape + " " + post, ObraGrid.AIR, blocks.getOrDefault(new ObraGrid.Pos(
                        (int) Math.floor(Double.parseDouble(p[0])), (int) Math.floor(Double.parseDouble(p[1])),
                        (int) Math.floor(Double.parseDouble(p[2]))), ObraGrid.AIR));
            }
            for (String gate : List.of("黒隆門", "青流門", "朱洼門", "白道門")) {
                assertEquals(shape + " " + texts, 2, (int) texts.getOrDefault(gate, 0));
            }
            for (String squad : List.of("一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二", "十三")) {
                assertTrue(shape + " " + squad + " " + texts, texts.containsKey(squad));
            }
        }
    }

    @Test
    public void paintingKeepsTheBuildingAndChangesOnlyItsBlocks() {
        ObraModel model = new ObraModel(List.of("minecraft:stone_bricks", "minecraft:lantern[hanging=true]"),
                List.of(List.of(new ObraModel.Entry(1, 2, 3, 0)), List.of(new ObraModel.Entry(1, 3, 3, 1))));
        Palette desert = Palette.parse(YamlConfiguration.loadConfiguration(new File("src/main/resources/obras.yml"))
                .getConfigurationSection("palettes")).get("deserto");
        ObraModel painted = model.painted(desert::apply);
        assertEquals(model.stages(), painted.stages());
        assertEquals(List.of("minecraft:cut_sandstone", "minecraft:lantern[hanging=true]"), painted.palette());
    }

    /** The second stage was built over a fence of the first one, which has other blocks now. */
    @Test
    public void undoingAStagePutsBackTheEarlierOnesInTheirNewBlocks() {
        ObraModel.Entry fence = new ObraModel.Entry(0, 0, 0, 0);
        ObraModel.Entry changed = new ObraModel.Entry(1, 0, 0, 0);
        ObraModel grey = new ObraModel(List.of("minecraft:oak_fence[east=true]", "minecraft:stone"),
                List.of(List.of(fence, changed), List.of(new ObraModel.Entry(0, 0, 0, 1),
                        new ObraModel.Entry(1, 0, 0, 1), new ObraModel.Entry(2, 0, 0, 1))));
        ObraModel red = grey.painted(s -> s.replace("oak", "mangrove"));
        ObraModel dark = grey.painted(s -> s.replace("oak", "crimson"));
        ObraModel kept = new ObraModel(List.of("minecraft:mangrove_fence[east=false]", "minecraft:gold_block"),
                List.of(List.of(new ObraModel.Entry(0, 0, 0, 0), new ObraModel.Entry(1, 0, 0, 1),
                        new ObraModel.Entry(2, 0, 0, 0))));

        Map<ObraGrid.Pos, String> now = ObraBuilder.asItIsNow(kept, 1, dark, List.of(grey, red, dark)).blocks();
        assertEquals("crimson_fence[east=true]", now.get(new ObraGrid.Pos(0, 0, 0)));
        assertEquals("a block somebody chose", "gold_block", now.get(new ObraGrid.Pos(1, 0, 0)));
        assertEquals("not ours", "mangrove_fence[east=false]", now.get(new ObraGrid.Pos(2, 0, 0)));
        assertEquals("same blocks", kept.blocks(),
                ObraBuilder.asItIsNow(kept, 1, red, List.of(grey, red, dark)).blocks());
    }

    @Test
    public void whoeverWorksOnTheWallHasRoomAndTheTowersSeeOut() {
        ObraTerrain hills = new ObraTerrain(-60, -60, 121);
        ObraTerrain valley = new ObraTerrain(-60, -60, 121); // the ground goes up outside the gates
        for (int x = -60; x <= 60; x++) {
            for (int z = -60; z <= 60; z++) {
                int y = 64 + (int) Math.round(2.5 * Math.sin(x / 17.0) + 2 * Math.cos(z / 13.0));
                hills.set(x, z, y, y, false);
                y = 64 + Math.clamp((Math.max(Math.abs(x), Math.abs(z)) - 46) / 2, 0, 5);
                valley.set(x, z, y, y, false);
            }
        }
        for (String style : List.of("pedra", ObraWalls.SEIREITEI)) {
            guardsAndTowers(hills, style);
            guardsAndTowers(valley, style);
        }
    }

    private static void guardsAndTowers(ObraTerrain hills, String style) {
        for (String shape : List.of(ObraWalls.ROUND, ObraWalls.SQUARE)) {
            ObraWalls.Wall wall = ObraWalls.generate(hills, 0, 0, 48, shape, style, Map.of());
            Map<ObraGrid.Pos, String> blocks = wall.model().blocks();
            Map<String, Integer> found = new HashMap<>();
            for (String post : wall.posts()) {
                String role = post.substring(0, post.indexOf(' '));
                if (role.equals(ObraWalls.SIGN)) {
                    continue;
                }
                found.merge(role, 1, Integer::sum);
                String[] p = post.substring(role.length() + 1).split(",");
                ObraGrid.Pos at = new ObraGrid.Pos((int) Math.floor(Double.parseDouble(p[0])),
                        (int) Math.floor(Double.parseDouble(p[1])), (int) Math.floor(Double.parseDouble(p[2])));
                assertEquals(shape + " " + post, ObraGrid.AIR, blocks.getOrDefault(at, ObraGrid.AIR));
                assertEquals(shape + " " + post, ObraGrid.AIR, blocks.getOrDefault(new ObraGrid.Pos(at.x(), at.y() + 1,
                        at.z()), ObraGrid.AIR));
                if (role.equals(ObraWalls.GUARD)) {
                    int yaw = Integer.parseInt(p[3]);
                    for (int i = 1; i <= 3; i++) {
                        int front = hills.surface(at.x() + (yaw == 90 ? -i : yaw == 270 ? i : 0),
                                at.z() + (yaw == 0 ? i : yaw == 180 ? -i : 0));
                        assertTrue(shape + " " + post + " looks at a bank of " + front, front <= at.y());
                    }
                }
                if (!role.equals(ObraWalls.TOWER)) {
                    assertTrue(shape + " " + post, hills.surface(at.x(), at.z()) == at.y() - 1 || !blocks.getOrDefault(
                            new ObraGrid.Pos(at.x(), at.y() - 1, at.z()), ObraGrid.AIR).equals(ObraGrid.AIR));
                }
            }
            assertEquals(shape, 1, (int) found.get(ObraWalls.CAPTAIN));
            assertEquals(shape, 8, (int) found.get(ObraWalls.GUARD));
            assertTrue(shape + " " + found, found.get(ObraWalls.TOWER) >= 6);
        }
    }

    @Test
    public void suggestionsAreFlatFreeAndApart() {
        ObraTerrain land = new ObraTerrain(-64, -64, 129);
        for (int x = -64; x <= 64; x++) {
            for (int z = -64; z <= 64; z++) {
                land.set(x, z, x < 0 ? 64 - x : 64, x < 0 ? 64 - x : 64, z > 0);
            }
        }
        ObraShape shape = ObraShape.of(new ObraModel(List.of("minecraft:stone"),
                List.of(List.of(new ObraModel.Entry(0, 0, 0, 0), new ObraModel.Entry(12, 5, 10, 0)))));
        List<ObraShape.Spot> spots = shape.suggest(land, 0, 0, 60, 0, 3, 3);
        assertFalse(spots.isEmpty());
        for (ObraShape.Spot s : spots) {
            ObraShape.Rect r = shape.rect(s);
            assertEquals(0, land.takenIn(r.minX(), r.minZ(), r.maxX(), r.maxZ()));
            assertEquals(65, s.y());
        }
    }

    @Test
    public void suggestionsLeaveTheBorderToTheWall() {
        ObraTerrain land = new ObraTerrain(-64, -64, 129);
        for (int x = -64; x <= 64; x++) {
            for (int z = -64; z <= 64; z++) {
                int y = Math.hypot(x, z) < 52 && Math.floorMod(x + z, 2) == 0 ? 65 : 64;
                land.set(x, z, y, y, Math.max(Math.abs(x), Math.abs(z)) < 26);
            }
        }
        ObraShape shape = ObraShape.of(new ObraModel(List.of("minecraft:stone"),
                List.of(List.of(new ObraModel.Entry(0, 0, 0, 0), new ObraModel.Entry(12, 5, 10, 0)))));
        for (ObraShape.Spot s : shape.suggest(land, 0, 0, 60, 60, 6, 3)) {
            ObraShape.Rect r = shape.rect(s);
            assertTrue(s.toString(), Math.hypot(Math.max(-r.minX(), r.maxX()), Math.max(-r.minZ(), r.maxZ())) < 53);
        }
        land.take(-46, -46, 46, 46);
        assertFalse("sem lugar dentro, serve a borda", shape.suggest(land, 0, 0, 64, 60, 6, 3).isEmpty());
    }

    @Test
    public void writtenModelReadsBackTheSame() throws Exception {
        ObraModel model = new ObraModel(List.of("minecraft:air", "minecraft:oak_stairs[facing=east]"),
                List.of(List.of(new ObraModel.Entry(-2035, -60, 2005, 1)),
                        List.of(new ObraModel.Entry(-2035, -60, 2005, 0))));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        model.write(out);
        ObraModel read = ObraModel.read(new ByteArrayInputStream(out.toByteArray()));
        assertEquals(model, read);
        assertEquals("a última etapa vence", Map.of(new ObraModel.Entry(-2035, -60, 2005, 0), 0), read.merged());
    }

    @Test
    public void stageCompletesOnlyWhenEveryNeedIsPaid() {
        ObraDefinition.Stage stage = new ObraDefinition.Stage("s", Map.of("LOGS", 10, "coins", 100), Map.of(),
                null);
        assertFalse(stage.complete(Map.of("LOGS", 10)));
        assertEquals(100, stage.missing("coins", Map.of("LOGS", 10)));
        assertTrue(stage.complete(Map.of("LOGS", 10, "coins", 100)));
        assertEquals(0.25, stage.weight("LOGS", 5), 1e-9);
    }

    @Test
    public void everyStageAsksForSomething() {
        shipped().forEach(o -> o.stages().forEach(s -> assertFalse(o.id(), s.needs().isEmpty())));
    }
}
