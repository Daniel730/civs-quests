package dev.daniel730.rpgserver.obra;

import java.util.List;

/** Pure catalog of armory supplies and forge upgrades unlocked by town progress (no Bukkit). */
public final class NpcArmoryCatalog {

    public record SupplySpec(String id, String name, String materialName, int amount, int price,
                             int requiredWorks, int requiredLevels, String description) {
    }

    public record ForgeUpgradeSpec(String id, String name, String enchantName, int maxLevel,
                                   int baseCoins, String costMaterial, int costAmount,
                                   int requiredWorks, boolean needsCastle, String description) {
    }

    private static final List<SupplySpec> SUPPLIES = List.of(
            new SupplySpec("torch", "Tochas", "TORCH", 64, 45, 0, 0,
                    "Iluminação básica para cavernas e muralhas."),
            new SupplySpec("lantern", "Lanternas", "LANTERN", 16, 120, 0, 0,
                    "Luz firme para casas, praças e estradas."),
            new SupplySpec("arrow", "Flechas", "ARROW", 64, 80, 0, 0,
                    "Munição de reserva para arcos e defesa."),
            new SupplySpec("cooked_beef", "Bife Assado", "COOKED_BEEF", 32, 90, 0, 0,
                    "Provisão nutritiva para longas expedições."),
            new SupplySpec("firework_rocket", "Fogos de Artifício", "FIREWORK_ROCKET", 32, 180, 1, 0,
                    "Impulso para élitro ou celebrações."),
            new SupplySpec("name_tag", "Etiquetas", "NAME_TAG", 2, 400, 1, 0,
                    "Batize montarias, guardas e animais."),
            new SupplySpec("saddle", "Sela", "SADDLE", 1, 320, 1, 0,
                    "Pronta para cavalos e viagens rápidas."),
            new SupplySpec("experience_bottle", "Frascos de XP", "EXPERIENCE_BOTTLE", 16, 350, 2, 0,
                    "Experiência rápida para encantamentos."),
            new SupplySpec("golden_apple", "Maçãs Douradas", "GOLDEN_APPLE", 4, 480, 2, 0,
                    "Socorro de emergência em batalhas duras."),
            new SupplySpec("ender_pearl", "Pérolas do Ender", "ENDER_PEARL", 8, 420, 3, 0,
                    "Mobilidade tática para fugas e cercos."),
            new SupplySpec("emerald", "Esmeraldas", "EMERALD", 8, 600, 3, 0,
                    "Reserva de valor para trocas raras."),
            new SupplySpec("diamond", "Diamantes", "DIAMOND", 2, 900, 4, 0,
                    "Gema rara para armaria de elite.")
    );

    private static final List<ForgeUpgradeSpec> FORGE_UPGRADES = List.of(
            new ForgeUpgradeSpec("sharpness", "Têmpera da Lâmina", "SHARPNESS", 5, 350,
                    "IRON_INGOT", 8, 0, false, "Aumenta o dano de espadas."),
            new ForgeUpgradeSpec("efficiency", "Afiação da Picareta", "EFFICIENCY", 5, 320,
                    "IRON_INGOT", 8, 0, false, "Acelera a coleta com ferramentas."),
            new ForgeUpgradeSpec("protection", "Reforço da Armadura", "PROTECTION", 4, 400,
                    "IRON_INGOT", 10, 1, false, "Reduz o dano recebido em armaduras."),
            new ForgeUpgradeSpec("unbreaking", "Aço Temperado", "UNBREAKING", 3, 380,
                    "COAL", 24, 1, false, "Prolonga a durabilidade do equipamento."),
            new ForgeUpgradeSpec("fortune", "Olho de Garimpeiro", "FORTUNE", 3, 650,
                    "EMERALD", 4, 2, false, "Multiplica drops ao minerar e colher."),
            new ForgeUpgradeSpec("looting", "Saque do Caçador", "LOOTING", 3, 600,
                    "GOLD_INGOT", 8, 2, false, "Mais espólios de monstros derrotados."),
            new ForgeUpgradeSpec("mending", "Runa de Remendo", "MENDING", 1, 1500,
                    "DIAMOND", 4, 3, true, "Recupera durabilidade com XP coletado.")
    );

    private NpcArmoryCatalog() {
    }

    public static List<SupplySpec> supplies() {
        return SUPPLIES;
    }

    public static List<ForgeUpgradeSpec> forgeUpgrades() {
        return FORGE_UPGRADES;
    }

    public static int upgradeCostCoins(ForgeUpgradeSpec spec, int currentLevel) {
        return spec.baseCoins() * (Math.max(0, currentLevel) + 1);
    }

    public static int upgradeCostMaterial(ForgeUpgradeSpec spec, int currentLevel) {
        return spec.costAmount() * (Math.max(0, currentLevel) + 1);
    }

    public static boolean isUnlocked(int completedWorks, int totalLevels, boolean hasCastle,
                                     int reqWorks, int reqLevels, boolean needsCastle) {
        return completedWorks >= reqWorks && totalLevels >= reqLevels && (!needsCastle || hasCastle);
    }
}
