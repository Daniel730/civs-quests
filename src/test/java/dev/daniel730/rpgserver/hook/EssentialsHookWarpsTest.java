package dev.daniel730.rpgserver.hook;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class EssentialsHookWarpsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void listWarpNamesSortsAndStripsYml() throws IOException {
        File warps = tmp.newFolder("warps");
        new File(warps, "villagers.yml").createNewFile();
        new File(warps, "montanhaferro.yml").createNewFile();
        new File(warps, "Spawn.YML").createNewFile();
        new File(warps, "ignore.txt").createNewFile();
        new File(warps, ".yml").createNewFile();
        new File(warps, "subdir.yml").mkdir();

        assertEquals(List.of("montanhaferro", "Spawn", "villagers"), EssentialsHook.listWarpNames(warps));
        assertTrue(EssentialsHook.listWarpNames(new File(tmp.getRoot(), "missing")).isEmpty());
    }
}
