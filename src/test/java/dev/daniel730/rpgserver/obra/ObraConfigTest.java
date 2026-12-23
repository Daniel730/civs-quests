package dev.daniel730.rpgserver.obra;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.junit.Test;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** The shipped obras.yml against the models, the code that reads it and the names of the game. */
public class ObraConfigTest {

    private static final Set<String> ROLES = Set.of("vendedor", "comprador", "mensageiro", "cozinheiro", "ajudante",
            "banquete", "treinador", "veterano", "arena", "conselheiro", "ferreiro", "tesoureiro", "capitao",
            "historiador", "morador", "lavrador", "guarda", "torre", "fama");
    private static final Set<String> METRICS = Set.of("obras", "niveis", "aneis", "pequenas", "esferas", "pedidos",
            "favores", "cacadas", "torneios", "banquetes");
    private static final Set<String> GROUPS = Set.of("LOGS", "PLANKS", "STONE", "GLASS", "WOOL", "FLOWERS", "SAND",
            "FOOD");
    private static final Set<String> SKINS = Set.of("alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny",
            "zuri");

    private static final YamlConfiguration TEXTURES = YamlConfiguration
            .loadConfiguration(new File("src/main/resources/skins.yml"));

    private final YamlConfiguration config = YamlConfiguration
            .loadConfiguration(new File("src/main/resources/obras.yml"));
    private final List<ObraDefinition> obras = ObraDefinition.parse(config.getConfigurationSection("obras"));
    private final Map<String, ObraKind> kinds = ObraKind.parse(config.getConfigurationSection("categories"));

    private static ObraModel model(ObraDefinition obra) throws Exception {
        try (InputStream in = ObraConfigTest.class.getResourceAsStream("/obras/" + obra.model() + ".obra.gz")) {
            return ObraModel.read(in);
        }
    }

    /** The building as it looks after so many stages. */
    private static Map<ObraGrid.Pos, String> after(ObraModel model, int stages) {
        return new ObraModel(model.palette(), model.stages().subList(0, stages)).blocks();
    }

    private static boolean empty(String state) {
        return state == null || state.equals(ObraGrid.AIR) || state.endsWith("_carpet") || state.contains("light[");
    }

    private static ObraGrid.Pos pos(String at, int up) {
        String[] p = at.split(",");
        return new ObraGrid.Pos((int) Math.floor(Double.parseDouble(p[0])), (int) Math.floor(Double.parseDouble(p[1]))
                + up, (int) Math.floor(Double.parseDouble(p[2])));
    }

    /** The game only shows textures kept and signed by Mojang. */
    @Test
    public void everySkinIsASignedMojangTexture() {
        assertTrue(!TEXTURES.getKeys(false).isEmpty());
        for (String skin : TEXTURES.getKeys(false)) {
            String value = new String(Base64.getDecoder().decode(TEXTURES.getString(skin + ".value", "")),
                    StandardCharsets.UTF_8);
            assertTrue(skin, value.contains("://textures.minecraft.net/texture/"));
            assertTrue(skin, Base64.getDecoder().decode(TEXTURES.getString(skin + ".signature", "")).length == 512);
        }
    }

    @Test
    public void everyLevelBringsSomethingAndSomebodyWithRoomToStand() throws Exception {
        for (ObraDefinition obra : obras) {
            ObraKind kind = kinds.get(obra.category());
            assertNotNull(obra.id(), kind);
            assertEquals(obra.id(), 3, obra.levels());
            assertEquals(obra.id(), 3, kind.levels().size());
            assertEquals(0, obra.level(obra.base() - 1));
            assertEquals(1, obra.level(obra.base()));
            assertEquals(3, obra.level(obra.stages().size()));
            for (int level = 1; level <= 3; level++) {
                ObraKind.Level l = kind.level(level);
                assertTrue(obra.id() + " " + l.role(), l.role().isEmpty() || ROLES.contains(l.role()));
                ObraDefinition.Npc npc = obra.npcs().get(level);
                boolean works = !Set.of("", "torre", "fama").contains(l.role());
                assertEquals(obra.id() + " nível " + level, works, npc != null);
                if (npc == null || obra.wall()) {
                    continue;
                }
                ObraModel model = model(obra);
                for (int done = obra.base() + level - 1; done <= obra.stages().size(); done++) {
                    Map<ObraGrid.Pos, String> blocks = after(model, done);
                    String who = obra.id() + " " + npc.name() + " com " + done + " etapas: ";
                    String feet = blocks.get(pos(npc.at(), 0));
                    assertTrue(who + blocks.get(pos(npc.at(), 1)), empty(blocks.get(pos(npc.at(), 1))));
                    if (npc.at().split(",")[1].endsWith(".5")) {
                        assertTrue(who + feet, feet.endsWith("slab[type=bottom]"));
                        assertTrue(who + blocks.get(pos(npc.at(), 2)), empty(blocks.get(pos(npc.at(), 2))));
                        continue;
                    }
                    assertTrue(who + feet, empty(feet));
                    ObraGrid.Pos floor = pos(npc.at(), -1);
                    assertTrue(who + "sem chão " + blocks.get(floor), !empty(blocks.get(floor))
                            || floor.y() < 0 && blocks.get(floor) == null);
                }
            }
        }
    }

    @Test
    public void signsHangInFrontOfTheirBoards() throws Exception {
        for (ObraDefinition obra : obras) {
            if (obra.wall()) {
                continue;
            }
            Map<ObraGrid.Pos, String> blocks = after(model(obra), obra.stages().size());
            List<ObraDefinition.Label> labels = new java.util.ArrayList<>(obra.stages().stream()
                    .map(ObraDefinition.Stage::label).filter(java.util.Objects::nonNull).toList());
            if (obra.label() != null) {
                labels.add(obra.label());
            }
            for (ObraDefinition.Label label : labels) {
                String in = blocks.get(pos(label.at(), 0));
                assertTrue(obra.id() + " " + label.text() + " dentro de " + in, empty(in));
            }
        }
    }

    @Test
    public void theTournamentFloorIsFree() throws Exception {
        for (ObraDefinition obra : obras) {
            assertEquals(obra.id(), kinds.get(obra.category()).levels().stream().anyMatch(l -> l.role()
                    .equals("arena")), obra.arena() != null);
            if (obra.arena() == null) {
                continue;
            }
            Map<ObraGrid.Pos, String> blocks = after(model(obra), obra.stages().size());
            ObraGrid.Pos middle = pos(obra.arena(), 0);
            for (int i = -1; i < 24; i++) {
                double angle = Math.PI * i / 12;
                int x = (int) Math.floor(middle.x() + .5 + (i < 0 ? 0 : 7 * Math.cos(angle)));
                int z = (int) Math.floor(middle.z() + .5 + (i < 0 ? 0 : 7 * Math.sin(angle)));
                for (int y = 0; y < 3; y++) {
                    assertTrue(x + "," + z, empty(blocks.get(new ObraGrid.Pos(x, middle.y() + y, z))));
                }
                assertTrue(x + "," + z, !empty(blocks.get(new ObraGrid.Pos(x, middle.y() - 1, z))));
            }
        }
    }

    private static void thing(String where, String name) {
        assertTrue(where + ": " + name, GROUPS.contains(name) || Material.getMaterial(name) != null);
    }

    /** Leather is written "#rrggbb"; anything else has to be an item. */
    private static void outfit(String who, ConfigurationSection look, String... pieces) {
        for (String piece : pieces) {
            String value = look.getString(piece, "");
            assertTrue(who + " " + piece + " " + value, value.isEmpty() || value.matches("#[0-9a-f]{6}")
                    || Material.getMaterial(value) != null);
        }
    }

    private static void person(ConfigurationSection npc) {
        String who = npc.getString("name", "");
        assertTrue(who, !who.isEmpty() && !npc.getString("says", "").isEmpty());
        ConfigurationSection look = npc.getConfigurationSection("look");
        if (look != null) {
            String skin = look.getString("skin", "");
            assertTrue(who + " " + skin, SKINS.contains(skin) || TEXTURES.isConfigurationSection(skin));
            outfit(who, look, "head", "body", "legs", "feet", "hand");
        }
    }

    private static ConfigurationSection read(Map<?, ?> raw) {
        return new org.bukkit.configuration.MemoryConfiguration().createSection("s", raw);
    }

    private List<ConfigurationSection> list(String path) {
        List<ConfigurationSection> out = config.getMapList(path).stream().map(ObraConfigTest::read).toList();
        assertTrue(path, !out.isEmpty());
        return out;
    }

    @Test
    public void namesOfThingsAndPeopleExist() {
        for (ObraDefinition obra : obras) {
            obra.stages().forEach(s -> s.needs().keySet().stream().filter(k -> !k.equals(ObraDefinition.COINS)
                    && !k.equals(ObraDefinition.HUNT)).forEach(k -> thing(obra.id(), k)));
            ConfigurationSection npcs = config.getConfigurationSection("obras." + obra.id() + ".npcs");
            npcs.getKeys(false).forEach(level -> person(npcs.getConfigurationSection(level)));
        }
        ConfigurationSection small = config.getConfigurationSection("small");
        for (String id : small.getKeys(false)) {
            ConfigurationSection s = small.getConfigurationSection(id);
            assertNotNull(id, Material.getMaterial(s.getString("icon", "")));
            s.getConfigurationSection("items").getKeys(false).forEach(k -> thing(id, k));
            assertEquals(id, s.contains("role"), s.contains("people"));
            assertTrue(id, !s.contains("role") || ROLES.contains(s.getString("role")));
            Set<String> names = new HashSet<>();
            for (Map<?, ?> raw : s.getMapList("people")) {
                person(read(raw));
                assertTrue(id + " repete " + raw.get("name"), names.add(String.valueOf(raw.get("name"))));
            }
            // everybody who can move in is somebody else
            assertTrue(id, names.isEmpty() || names.size() >= s.getInt("max"));
        }
        for (String path : List.of("shop", "orders", "favours", "swaps.list")) {
            list(path).forEach(s -> thing(path, s.getString("item", "")));
        }
        config.getConfigurationSection("basket").getKeys(false).forEach(k -> thing("basket", k));
        for (String path : List.of("hunts", "achievements", "training")) {
            list(path).forEach(s -> thing(path + " " + s.getString("name"), s.getString("icon", "")));
        }
    }

    @Test
    public void dailyWorkFitsItsMenusAndPaysInWhatExists() {
        assertTrue(list("shop").size() <= 36);
        for (ObraDefinition obra : obras) {
            if (obra.category().equals("cozinha")) {
                assertEquals(obra.id(), 3, list("menu." + obra.id()).size());
            }
        }
        assertEquals(3, list("training").size());
        assertTrue(list("swaps.list").size() <= 7);
        assertTrue(list("achievements").size() <= 18);
        assertTrue(list("orders").size() >= 3 && list("hunts").size() >= 3);
        YamlConfiguration food = YamlConfiguration.loadConfiguration(new File("src/main/resources/food.yml"));
        list("swaps.list").forEach(s -> assertTrue(s.getString("dish"), food.contains("dishes." + s.getString("dish"))));
        Set<String> ids = new HashSet<>();
        for (ConfigurationSection a : list("achievements")) {
            assertTrue(a.getString("metric"), METRICS.contains(a.getString("metric")));
            assertTrue(a.getString("id"), ids.add(a.getString("id")));
        }
        Set<String> skills = new TreeSet<>();
        for (String path : List.of("orders", "hunts", "favours")) {
            for (ConfigurationSection s : list(path)) {
                assertTrue(path + " " + s.getValues(false), s.getInt("coins") > 0 && s.getInt("amount") > 0);
                skills.addAll(ObraDefinition.section(s, "skill-xp").getKeys(false));
            }
        }
        skills.addAll(config.getConfigurationSection("arena.prize.skill-xp").getKeys(false));
        obras.forEach(o -> o.stages().forEach(s -> skills.addAll(s.skillXp().keySet())));
        assertTrue(skills.toString(), config.getConfigurationSection("skill-names").getKeys(false).containsAll(skills));
    }

    @Test
    public void monstersOfTheHuntsAndOfTheArenasExist() {
        for (ConfigurationSection h : list("hunts")) {
            h.getStringList("mobs").forEach(m -> EntityType.valueOf(m));
        }
        for (ObraDefinition obra : obras) {
            if (obra.arena() != null) {
                assertTrue(obra.id(), !config.getString("arena." + obra.id() + ".title", "").isEmpty());
                waves(list("arena." + obra.id() + ".waves"));
            }
        }
    }

    private static void waves(List<ConfigurationSection> waves) {
        double last = 0;
        for (ConfigurationSection wave : waves) {
            double health = 0;
            for (Map<?, ?> raw : wave.getMapList("mobs")) {
                ConfigurationSection m = read(raw);
                EntityType.valueOf(m.getString("type", "").toUpperCase(Locale.ROOT));
                outfit(m.getString("name", "?"), m, "head", "body", "legs", "feet", "hand");
                health += m.getInt("amount") * m.getDouble("health");
            }
            assertTrue(wave.getString("name") + " mais fraca que a anterior", health > last);
            last = health;
        }
    }

    @Test
    public void everyModelHasItsBlocksInEveryPalette() throws Exception {
        for (Palette palette : Palette.parse(config.getConfigurationSection("palettes")).values()) {
            for (ObraDefinition obra : obras) {
                for (String state : obra.wall() ? List.<String>of() : model(obra).palette()) {
                    String name = ObraGrid.name(palette.apply(state));
                    assertNotNull(obra.id() + " " + palette.id() + " " + state + " vira " + name,
                            Material.matchMaterial(name));
                }
            }
        }
    }

    @Test
    public void gatesAreForRingsThatHaveAWall() {
        for (String town : config.getConfigurationSection("towns").getKeys(false)) {
            for (String ring : ObraDefinition.section(config, "towns." + town + ".gates").getKeys(false)) {
                assertTrue(town + " " + ring, obras.stream().anyMatch(o -> o.wall()
                        && String.valueOf(o.ring()).equals(ring)));
            }
        }
    }

    @Test
    public void everybodyGetsTheSameRequestsUntilMidnight() {
        List<Integer> pool = java.util.stream.IntStream.range(0, 20).boxed().toList();
        Set<List<Integer>> seen = new HashSet<>();
        for (int i = 0; i < 40; i++) {
            List<Integer> picks = List.copyOf(ObraDaily.picks(pool, 3, "vila" + i));
            assertEquals(picks, ObraDaily.picks(pool, 3, "vila" + i));
            assertEquals(3, new HashSet<>(picks).size());
            seen.add(picks);
        }
        assertTrue("só " + seen.size() + " listas em 40 vilas", seen.size() > 30);
        assertNotEquals(ObraDaily.picks(pool, 3, "pedidosA"), ObraDaily.picks(pool, 3, "pedidosB"));
        assertEquals(2, ObraDaily.picks(List.of(1, 2), 3, "poucos").size());
    }
}
