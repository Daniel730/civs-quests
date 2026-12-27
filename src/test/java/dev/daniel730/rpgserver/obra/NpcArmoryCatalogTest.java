package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.NpcArmoryCatalog.ForgeUpgradeSpec;
import dev.daniel730.rpgserver.obra.NpcArmoryCatalog.SupplySpec;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NpcArmoryCatalogTest {

    @Test
    public void suppliesCatalogIsNonEmptyWithUniqueIds() {
        List<SupplySpec> supplies = NpcArmoryCatalog.supplies();
        assertFalse(supplies.isEmpty());
        Set<String> ids = new HashSet<>();
        for (SupplySpec spec : supplies) {
            assertTrue("Duplicate supply id: " + spec.id(), ids.add(spec.id()));
            assertTrue(spec.amount() > 0);
            assertTrue(spec.price() > 0);
            assertTrue(spec.requiredWorks() >= 0);
            assertTrue(spec.requiredLevels() >= 0);
        }
    }

    @Test
    public void forgeUpgradesCatalogIsNonEmptyWithUniqueIds() {
        List<ForgeUpgradeSpec> upgrades = NpcArmoryCatalog.forgeUpgrades();
        assertFalse(upgrades.isEmpty());
        Set<String> ids = new HashSet<>();
        for (ForgeUpgradeSpec spec : upgrades) {
            assertTrue("Duplicate upgrade id: " + spec.id(), ids.add(spec.id()));
            assertTrue(spec.maxLevel() >= 1);
            assertTrue(spec.baseCoins() > 0);
            assertTrue(spec.costAmount() > 0);
            assertTrue(spec.requiredWorks() >= 0);
        }
    }

    @Test
    public void upgradeCostsScaleLinearlyByNextLevel() {
        ForgeUpgradeSpec sharpness = NpcArmoryCatalog.forgeUpgrades().getFirst();
        assertEquals("sharpness", sharpness.id());
        assertEquals(350, NpcArmoryCatalog.upgradeCostCoins(sharpness, 0));
        assertEquals(700, NpcArmoryCatalog.upgradeCostCoins(sharpness, 1));
        assertEquals(1750, NpcArmoryCatalog.upgradeCostCoins(sharpness, 4));
        assertEquals(350, NpcArmoryCatalog.upgradeCostCoins(sharpness, -2));

        assertEquals(8, NpcArmoryCatalog.upgradeCostMaterial(sharpness, 0));
        assertEquals(16, NpcArmoryCatalog.upgradeCostMaterial(sharpness, 1));
        assertEquals(40, NpcArmoryCatalog.upgradeCostMaterial(sharpness, 4));
        assertEquals(8, NpcArmoryCatalog.upgradeCostMaterial(sharpness, -2));
    }

    @Test
    public void isUnlockedChecksWorksLevelsAndCastle() {
        assertTrue(NpcArmoryCatalog.isUnlocked(0, 0, false, 0, 0, false));
        assertFalse(NpcArmoryCatalog.isUnlocked(0, 0, false, 1, 0, false));
        assertFalse(NpcArmoryCatalog.isUnlocked(2, 1, true, 2, 3, false));
        assertTrue(NpcArmoryCatalog.isUnlocked(2, 3, false, 2, 3, false));

        // Castle requirement
        assertFalse(NpcArmoryCatalog.isUnlocked(3, 5, false, 3, 0, true));
        assertFalse(NpcArmoryCatalog.isUnlocked(2, 5, true, 3, 0, true));
        assertTrue(NpcArmoryCatalog.isUnlocked(3, 5, true, 3, 0, true));
    }
}
