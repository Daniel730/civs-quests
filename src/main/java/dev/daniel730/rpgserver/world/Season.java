package dev.daniel730.rpgserver.world;

public enum Season {
    SPRING("Primavera", "§a", "plantações e árvores crescem mais rápido"),
    SUMMER("Verão", "§e", "rajadas de vento varrem os campos"),
    AUTUMN("Outono", "§6", "colheita farta e muita chuva"),
    WINTER("Inverno", "§b", "nevascas, água congela e plantações quase param");

    private final String displayName;
    private final String color;
    private final String hint;

    Season(String displayName, String color, String hint) {
        this.displayName = displayName;
        this.color = color;
        this.hint = hint;
    }

    public String displayName() {
        return displayName;
    }

    public String colored() {
        return color + displayName;
    }

    public String hint() {
        return hint;
    }

    public static Season parse(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (s) {
            case "primavera", "spring" -> SPRING;
            case "verao", "verão", "summer" -> SUMMER;
            case "outono", "autumn", "fall" -> AUTUMN;
            case "inverno", "winter" -> WINTER;
            default -> null;
        };
    }
}
