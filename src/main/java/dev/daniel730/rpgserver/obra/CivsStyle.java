package dev.daniel730.rpgserver.obra;

/** Architecture of a generated building. The details of each one live in {@link CivsHouse} and {@link CivsGrounds}. */
enum CivsStyle {
    MEDIEVAL("Medieval", "BELL", false, 1, "Enxaimel, telhado alto, águas-furtadas e chaminé", Roof.GABLE),
    JAPONES("Japonês", "PINK_PETALS", false, 1, "Telhado de pontas viradas, shoji e varanda", Roof.PAGODA),
    NORDICO("Nórdico", "IRON_AXE", false, 1, "Casa longa de telhado íngreme e empenas cruzadas", Roof.STEEP),
    PORTUGUES("Português", "BRICKS", false, 1, "Paredes caiadas, faixa colorida e telha baixa", Roof.HIP, Roof.GABLE),
    DESERTO("Oásis", "CACTUS", false, 0, "Terraços a várias alturas, cúpula e toldos", Roof.TERRACE),
    MODERNO("Moderno", "GLASS", false, 1, "Volumes soltos, vidro de alto a baixo e jardim no telhado", Roof.SLAB,
            Roof.SHED),
    ELFICO("Élfico", "OAK_SAPLING", true, 1, "Torres redondas, cones altos e folhagem", Roof.CONE, Roof.CANOPY),
    GOTICO("Gótico", "AMETHYST_CLUSTER", false, 0, "Contrafortes, pináculos, vitrais e rosácea", Roof.STEEP),
    INDUSTRIAL("Steampunk", "COPPER_BLOCK", false, 0, "Cobre, tubos, chaminés e telhado em serra", Roof.SAW,
            Roof.HIP),
    CASTELO("Castelinho", "IRON_SWORD", false, 0, "Ameias, torreões nos cantos e bandeiras", Roof.KEEP),
    COGUMELO("Cogumelo", "RED_MUSHROOM", true, 2, "Chapéu às pintas, estilo Smurfs", Roof.CAP),
    CAPSULA("Cápsula", "ENDER_PEARL", true, 0, "Cúpulas da Capsule Corp, de Dragon Ball", Roof.DOME);

    enum Roof { GABLE, HIP, STEEP, PAGODA, TERRACE, SLAB, SHED, SAW, KEEP, CONE, CANOPY, CAP, DOME, SPIRE }

    final String title;
    final String icon;
    final boolean round;
    final int overhang;
    final String about;
    final Roof[] roofs;

    CivsStyle(String title, String icon, boolean round, int overhang, String about, Roof... roofs) {
        this.title = title;
        this.icon = icon;
        this.round = round;
        this.overhang = overhang;
        this.about = about;
        this.roofs = roofs;
    }

    /** Dark posts and beams show on the walls. */
    boolean timber() {
        return this == MEDIEVAL || this == JAPONES || this == NORDICO;
    }

    boolean flat() {
        return this == DESERTO || this == MODERNO || this == CASTELO;
    }
}
