package dev.daniel730.rpgserver.world;

import dev.daniel730.rpgserver.world.WildVillage.Mood;

import java.util.Collection;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** The numbers behind the seed's villages, apart from the server so they can be tested. */
final class WildVillageRules {

    static final int MAX_LEVEL = 5;
    static final long DAY_MS = 24L * 60L * 60L * 1000L;

    /** Vanilla's placement of villages: one try in every square of this many chunks. */
    private static final int SPACING = 34;
    private static final int SEPARATION = 8;
    private static final int SALT = 10387312;

    private static final List<String> TITLES = List.of("Aldeia", "Aldeia grande", "Vila", "Vila forte", "Cidadela");
    private static final List<String> FIRST = List.of("Monte", "Vale", "Porto", "Ponte", "Campo", "Pedra", "Fonte",
            "Serra", "Ribeira", "Torre", "Várzea", "Colina");
    private static final List<String> SECOND = List.of("do Corvo", "da Lua", "do Lobo", "das Brumas", "do Trigo",
            "da Raposa", "do Ferreiro", "dos Ventos", "da Coruja", "do Carvalho", "das Abelhas", "do Dragão",
            "da Neblina", "do Sino", "da Aurora", "do Urso");

    /** A style of building and the palettes that go with it. */
    record Taste(String style, List<String> looks) {
    }

    private WildVillageRules() {
    }

    static String title(int level) {
        return TITLES.get(Math.clamp(level, 1, MAX_LEVEL) - 1);
    }

    /** Same village, same name; another one when the name is in use. */
    static String name(long seed, Set<String> used) {
        Random r = new Random(seed);
        r.nextInt();
        String name = "";
        for (int i = 0; i < 200; i++) {
            name = FIRST.get(r.nextInt(FIRST.size())) + " " + SECOND.get(r.nextInt(SECOND.size()));
            if (!used.contains(name)) {
                return name;
            }
        }
        return name + " " + (used.size() + 1);
    }

    static List<Taste> tastes(String structure) {
        if (structure.contains("desert")) {
            return List.of(new Taste("DESERTO", List.of("areia", "aldeia")),
                    new Taste("PORTUGUES", List.of("areia", "tijolo")));
        }
        if (structure.contains("savanna")) {
            return List.of(new Taste("DESERTO", List.of("areia", "mangue")),
                    new Taste("PORTUGUES", List.of("tijolo", "mangue")), new Taste("CASTELO", List.of("areia")));
        }
        if (structure.contains("snowy")) {
            return List.of(new Taste("NORDICO", List.of("gelo", "pedra")), new Taste("GOTICO", List.of("pedra")));
        }
        if (structure.contains("taiga")) {
            return List.of(new Taste("NORDICO", List.of("pedra", "carvalho")),
                    new Taste("ELFICO", List.of("carvalho", "pedra")), new Taste("GOTICO", List.of("pedra")));
        }
        return List.of(new Taste("MEDIEVAL", List.of("carvalho", "aldeia")),
                new Taste("PORTUGUES", List.of("aldeia")),
                new Taste("JAPONES", List.of("cerejeira", "templo")), new Taste("COGUMELO", List.of("aldeia")));
    }

    static Mood mood(Random r) {
        return Mood.values()[r.nextInt(Mood.values().length)];
    }

    /** Houses the village should have raised by now: the first one makes it stand out from the start. */
    static int houses(int level, int perLevel) {
        return 1 + (Math.clamp(level, 1, MAX_LEVEL) - 1) * perLevel;
    }

    /** Each level takes half as long again as the first. */
    static long growthMs(int level, double days, Mood mood) {
        return (long) (days * DAY_MS * mood.growth * (1 + (level - 1) * 0.5));
    }

    static long warMs(double days, Mood mood, Random r) {
        return (long) (days * DAY_MS * (mood.war == 0 ? 1 : mood.war) * (0.75 + r.nextDouble() * 0.5));
    }

    static int strength(int level, Mood mood, int subjects) {
        return level * 10 + mood.strength + subjects * 3;
    }

    /** Whoever defends has the houses on their side. */
    static double winChance(int attacker, int defender) {
        double a = attacker * (double) attacker;
        double d = defender * (double) defender * 1.3;
        return a / (a + d);
    }

    /** Somebody to attack; the closer, the likelier. */
    static WildVillage target(WildVillage from, Collection<WildVillage> all, double range, Random r) {
        double total = 0;
        WildVillage picked = null;
        for (WildVillage v : all) {
            double distance = v.distance(from.x, from.z);
            if (v == from || !v.world.equals(from.world) || distance > range || v.side().equals(from.side())) {
                continue;
            }
            double weight = 1 / Math.max(64, distance);
            total += weight;
            if (r.nextDouble() * total < weight) {
                picked = v;
            }
        }
        return picked;
    }

    /** Coins waiting at the bell. They stop piling up after {@code maxDays}, so it pays to visit. */
    static int tribute(long since, long now, int level, double perLevelDay, double maxDays) {
        double days = Math.clamp((now - since) / (double) DAY_MS, 0, maxDays);
        return (int) Math.floor(days * level * perLevelDay);
    }

    static int waves(int level) {
        return 1 + level / 2;
    }

    static int waveSize(int level, int players) {
        return 3 + level + 2 * (Math.max(1, players) - 1);
    }

    /** Chunk where the seed would start a village in this square, as {x, z}; whether it did depends on the biome. */
    static int[] candidate(long seed, int squareX, int squareZ) {
        Random r = new Random(squareX * 341873128712L + squareZ * 132897987541L + seed + SALT);
        return new int[]{squareX * SPACING + r.nextInt(SPACING - SEPARATION),
            squareZ * SPACING + r.nextInt(SPACING - SEPARATION)};
    }

    static int square(int block) {
        return Math.floorDiv(block >> 4, SPACING);
    }
}
