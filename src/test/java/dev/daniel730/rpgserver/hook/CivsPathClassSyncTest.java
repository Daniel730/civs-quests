package dev.daniel730.rpgserver.hook;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class CivsPathClassSyncTest {

    @Test
    public void mapsRpgArchetypesToCivsClasses() {
        assertEquals("warrior", CivsHook.resolveCivsClassForArchetype("warrior"));
        assertEquals("warrior", CivsHook.resolveCivsClassForArchetype("WARRIOR"));
        assertEquals("warrior", CivsHook.resolveCivsClassForArchetype(" guerreiro "));
        assertEquals("merchant", CivsHook.resolveCivsClassForArchetype("merchant"));
        assertEquals("merchant", CivsHook.resolveCivsClassForArchetype("Mercador"));
        assertEquals("builder", CivsHook.resolveCivsClassForArchetype("builder"));
        assertEquals("builder", CivsHook.resolveCivsClassForArchetype("construtor"));
        assertEquals("default", CivsHook.resolveCivsClassForArchetype(null));
        assertEquals("default", CivsHook.resolveCivsClassForArchetype(""));
        assertEquals("default", CivsHook.resolveCivsClassForArchetype("explorer"));
    }

    @Test
    public void hubCivsTabNoLongerOpensClassList() throws Exception {
        String gui = Files.readString(Path.of("src/main/java/dev/daniel730/rpgserver/gui/PlayerHubGui.java"));
        assertFalse("PlayerHubGui must not link to class-list anymore", gui.contains("\"class-list\""));
    }

    @Test
    public void syncPlayerClassHandlesNullPlayerSafely() {
        CivsHook hook = new CivsHook(null);
        assertFalse(hook.syncPlayerClass(null, "warrior"));
    }
}
