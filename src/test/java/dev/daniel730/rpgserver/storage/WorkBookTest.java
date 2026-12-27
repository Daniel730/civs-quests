package dev.daniel730.rpgserver.storage;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WorkBookTest {

    private static final WorkBook BOOK = new WorkBook(YamlConfiguration.loadConfiguration(new InputStreamReader(
            WorkBookTest.class.getResourceAsStream("/trabalho.yml"), StandardCharsets.UTF_8)));

    @Test
    public void everyItemForSaleExists() {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(new InputStreamReader(
                WorkBookTest.class.getResourceAsStream("/trabalho.yml"), StandardCharsets.UTF_8));
        assertEquals(yaml.getConfigurationSection("prices").getKeys(false).size(), BOOK.prices.size());
        assertEquals(18 / 64.0, BOOK.prices.get(Material.WHEAT), 1e-9);
    }

    @Test
    public void theTownLearnsWithTheTripsAndNeverHasMoreWorkersThanResidents() {
        assertEquals(1, BOOK.level(0));
        assertEquals(1, BOOK.level(119));
        assertEquals(2, BOOK.level(120));
        assertEquals(5, BOOK.level(100_000));
        assertEquals(3, BOOK.workers(0, 9));
        assertEquals(1, BOOK.workers(100_000, 1));
        assertEquals(0, BOOK.workers(0, 0));
        for (int i = 1; i < BOOK.levels.size(); i++) {
            assertTrue(BOOK.levels.get(i).trips() > BOOK.levels.get(i - 1).trips());
        }
    }

    @Test
    public void whatWasEarnedTodaySurvivesARestartAndIsForgottenTomorrow() {
        WorkBook.Town town = new WorkBook.Town();
        town.on = true;
        town.trips = 200;
        town.today(10);
        town.coins = 100;
        town.pendingDividend = 42.5;
        Map<String, WorkBook.Town> towns = new LinkedHashMap<>(Map.of("Vila Nova", town));
        WorkBook.Town read = WorkBook.read(WorkBook.write(towns)).get("Vila Nova");
        read.today(10);
        assertTrue(read.on);
        assertEquals(42.5, read.pendingDividend, 1e-9);
        assertEquals(3 * 180 - 100, BOOK.shift(read, 3, 1).coins(), 1e-9);
        read.today(11);
        assertEquals(200, read.trips);
        assertEquals(42.5, read.pendingDividend, 1e-9);
        assertEquals(3 * 180, BOOK.shift(read, 3, 1).coins(), 1e-9);
    }
}
