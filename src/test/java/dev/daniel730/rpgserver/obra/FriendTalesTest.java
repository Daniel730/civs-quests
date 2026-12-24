package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.FriendTales.Kind;
import dev.daniel730.rpgserver.obra.FriendTales.Tale;
import dev.daniel730.rpgserver.obra.FriendTales.Taste;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** The shipped amizade.yml against the people of the towns and the names of the game. */
public class FriendTalesTest {

    private static final Set<String> GROUPS = Set.of("FLOWERS");
    private static final Set<String> SKINS = Set.of("alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny",
            "zuri");

    private final FriendTales tales;

    public FriendTalesTest() throws Exception {
        tales = new FriendTales(null);
    }

    private static void item(String who, String thing) {
        String name = thing.split(":")[0];
        assertTrue(who + ": " + thing, GROUPS.contains(name) || Material.getMaterial(name) != null);
    }

    @Test
    public void everybodyHasTastesAndLinesOfTheirOwn() {
        assertEquals(new LifeLines().people().getKeys(false), tales.people());
        for (String name : tales.people()) {
            assertFalse(name, tales.loves(name).isEmpty());
            tales.loves(name).forEach(i -> item(name, i));
            tales.strings("gente/" + name + "/detesta").forEach(i -> item(name, i));
            assertEquals(name, 3, tales.strings("gente/" + name + "/falas").size());
            assertTrue(name, tales.talk(name, 9).size() > tales.talk(name, 0).size());
        }
    }

    @Test
    public void whatIsGivenByFriendsExists() {
        List<String> things = new ArrayList<>(tales.strings("achados"));
        YamlConfiguration.loadConfiguration(new File("src/main/resources/amizade.yml"))
                .getConfigurationSection("mimos").getKeys(false).forEach(r -> things.addAll(tales.strings("mimos/" + r)));
        tales.people().forEach(p -> tales.stories(p).forEach(t -> things.addAll(t.extra())));
        assertTrue(things.size() > 40);
        for (String thing : things) {
            assertTrue(thing, thing.matches("[A-Z_]+:\\d+"));
            item("dado", thing);
        }
    }

    @Test
    public void theirOwnTasteWinsOverEverybodys() {
        assertEquals(Taste.ADORA, tales.taste("Holo", Material.APPLE));
        assertEquals(Taste.GOSTA, tales.taste("Holo", Material.CAKE));
        assertEquals(Taste.DETESTA, tales.taste("Capitão Byakuya", Material.CAKE));
        assertEquals("tanto-faz", FriendTales.key(Taste.TANTO_FAZ));
        for (Taste taste : Taste.values()) {
            assertFalse(tales.strings("todos/presente/" + FriendTales.key(taste)).isEmpty());
        }
    }

    @Test
    public void everyAdventureCanBeTold() {
        List<Tale> all = new ArrayList<>(tales.common());
        for (String name : tales.people()) {
            int before = 0;
            for (Tale story : tales.stories(name)) {
                assertTrue(name + ": " + story.title(), story.hearts() >= before);
                before = story.hearts();
                all.add(story);
            }
        }
        assertTrue(all.size() > 35);
        YamlConfiguration skins = YamlConfiguration.loadConfiguration(new File("src/main/resources/skins.yml"));
        Set<String> titles = new HashSet<>();
        for (Tale t : all) {
            assertTrue("título repetido: " + t.title(), titles.add(t.title()));
            assertTrue("longo demais para o rastreador: " + t.title(), t.title().length() <= 40);
            assertFalse(t.title(), t.text().isEmpty() || t.end().isEmpty());
            assertTrue(t.title(), t.biome().isEmpty() || !tales.biomes(t.biome()).isEmpty());
            assertEquals(t.title(), t.kind() == Kind.PERDIDO, !t.thing().isEmpty());
            assertEquals(t.title(), t.kind() == Kind.COVIL, !t.chief().isEmpty());
            assertEquals(t.title(), t.kind() == Kind.RESGATE, !t.who().isEmpty());
            assertTrue(t.title(), t.kind() != Kind.RESGATE || SKINS.contains(t.skin()) || skins.contains(t.skin()));
            assertTrue(t.title(), t.kind() != Kind.PASSEIO || !t.biome().isEmpty());
            Matcher words = Pattern.compile("\\{(\\w+)}").matcher(t.text() + t.end());
            while (words.find()) {
                assertTrue(t.title() + words.group(), Set.of("j", "coisa", "quem", "vila").contains(words.group(1)));
            }
        }
        // somebody without a story still has something to ask, wherever they live
        assertTrue(tales.common().stream().anyMatch(t -> t.biome().isEmpty() && t.kind() == Kind.PERDIDO));
        assertNotNull(tales.tale("Holo", "O caminho de Yoitsu"));
        assertNotNull(tales.tale("Holo", "O mapa do avô"));
    }

    @Test
    public void farAdventuresPayMoreUpToALimit() {
        assertEquals(80, tales.coins(400));
        assertEquals(115, tales.coins(1100));
        assertEquals(160, tales.coins(9000));
    }

    @Test
    public void wordsAreFilledInAndUnknownOnesStay() {
        Map<String, Component> words = Map.of("j", Component.text("Dani"));
        assertEquals("Oi, Dani! Dani?", plain(FriendTales.fill("Oi, {j}! {j}?", words)));
        assertEquals("Sem {nada", plain(FriendTales.fill("Sem {nada", words)));
        assertEquals("Um {x}", plain(FriendTales.fill("Um {x}", words)));
    }

    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }
}
