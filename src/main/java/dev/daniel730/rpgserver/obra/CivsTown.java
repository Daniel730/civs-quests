package dev.daniel730.rpgserver.obra;

/** Moves the finished buildings of a town, one by one or all together after a plan. */
final class CivsTown {

    private CivsTown() {
    }

    /** Buildings of the same trade are neighbours. */
    static String group(String type) {
        if (type.equals("@casa")) {
            return "casas";
        }
        if (type.equals("@horta") || type.contains("farm") || type.contains("ranch") || type.contains("lumberyard")
                || type.equals("greenhouse")) {
            return "campo";
        }
        if (type.contains("shop") || type.contains("market") || type.contains("warehouse")) {
            return "comercio";
        }
        return type.startsWith("@") ? "luzes" : "oficinas";
    }
}
