package dev.daniel730.rpgserver.music;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TavernMusicTest {

    @Test
    public void zoneDistanceChecksWorldAndRadius() {
        List<MusicTrack> tracks = List.of(new MusicTrack("taverna.a", "A", "taverna", 100));
        MusicZone zone = new MusicZone("taverna", "world", 2143, 64, -1846, 42, 1.0f, 3, tracks);
        assertTrue(zone.contains("world", 2143, 64, -1846));
        assertTrue(zone.contains("WORLD", 2170, 70, -1846));
        assertFalse(zone.contains("world", 2200, 64, -1846));
        assertFalse(zone.contains("world_nether", 2143, 64, -1846));
    }

    @Test
    public void pickerAlternatesGenreAndNeverRepeatsImmediately() {
        List<MusicTrack> tracks = List.of(
                new MusicTrack("taverna.folk1", "Folk 1", "taverna", 180),
                new MusicTrack("taverna.folk2", "Folk 2", "taverna", 180),
                new MusicTrack("taverna.rock1", "Rock 1", "rock", 200),
                new MusicTrack("taverna.rock2", "Rock 2", "rock", 200));
        PlaylistPicker picker = new PlaylistPicker(new Random(42));
        MusicTrack prev = null;
        for (int i = 0; i < 20; i++) {
            MusicTrack next = picker.next(tracks, prev);
            assertNotNull(next);
            if (prev != null) {
                assertNotEquals("must not repeat immediately", prev.sound(), next.sound());
                assertNotEquals("should alternate genre when both exist", prev.genre(), next.genre());
            }
            prev = next;
        }
    }

    @Test
    public void sha1ParserAcceptsValidHexAndRejectsInvalid() {
        byte[] ok = MusicConfig.parseSha1("4b64647b036236a330318231936f736662947e46");
        assertNotNull(ok);
        assertEquals(20, ok.length);
        assertNull(MusicConfig.parseSha1("short"));
        assertNull(MusicConfig.parseSha1("zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"));
        assertNull(MusicConfig.parseSha1(null));
    }

    @Test
    public void configLoadsZonesAndPack() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                music:
                  enabled: true
                  resource-pack:
                    url: "https://example.com/taverna.zip"
                    sha1: "4b64647b036236a330318231936f736662947e46"
                    send-on-join: true
                  zones:
                    taverna:
                      world: world
                      x: 2143
                      y: 64
                      z: -1846
                      radius: 42
                      volume: 1.0
                      gap-seconds: 3
                      tracks:
                        - sound: "taverna.minstrel_guild"
                          title: "Minstrel Guild"
                          genre: taverna
                          duration-seconds: 186
                """);
        MusicConfig cfg = MusicConfig.from(yaml);
        assertTrue(cfg.isEnabled());
        assertTrue(cfg.hasValidPack());
        assertTrue(cfg.findZoneAt("world", 2143, 64, -1846).isPresent());
        assertTrue(cfg.findZoneAt("world", 0, 64, 0).isEmpty());
    }
}
