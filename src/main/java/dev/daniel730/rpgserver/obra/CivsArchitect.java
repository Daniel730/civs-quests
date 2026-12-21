package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.CivsSpec.Need;
import dev.daniel730.rpgserver.obra.ObraGrid.Pos;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws a building for any Civs type: the style and the plan number give its shape, the look its blocks, and
 * everything Civs asks for ends up inside its box.
 */
final class CivsArchitect {

    /** The drawing, the height of the block that marks the region (x and z are 0) and what could not fit. */
    record Design(ObraModel model, int centerY, List<Need> missing) {
    }

    private CivsArchitect() {
    }

    static Design draw(CivsSpec spec, CivsStyle style, CivsLook look, long plan) {
        CivsCanvas c = new CivsCanvas(spec, style, look, plan);
        boolean house = isHouse(spec);
        if (house) {
            new CivsHouse(c).build();
        } else {
            new CivsGrounds(c).build();
        }
        CivsNeeds needs = new CivsNeeds(c);
        needs.fulfil();
        if (house) {
            CivsHouse.rug(c);
        }
        List<Need> missing = needs.missing();
        c.set(0, c.centerY, 0, ObraGrid.AIR); // the region's own block is placed last, by Civs' rules
        c.grid.slopeRoof(Map.of("@roof", "@roof_stairs", "@trim", "@wood_stairs"));
        Map<Pos, String> plain = new HashMap<>();
        c.grid.blocks.forEach((p, s) -> plain.put(p, look.block(s)));
        c.grid.blocks.clear();
        c.grid.blocks.putAll(plain);
        c.grid.connect();
        return new Design(ObraGrid.model(List.of(c.grid.blocks)), c.centerY, missing);
    }

    /** Anything with a door, or with walls enough to need one. */
    static boolean isHouse(CivsSpec spec) {
        return spec.radius() >= 3 && (spec.asks("oak_door") || spec.asks("iron_door") || spec.amount("oak_planks") >= 60);
    }

    /** Same middle for every drawing, so that Civs' box and the building always match. */
    static ObraShape shape(Design design, CivsSpec spec) {
        ObraShape s = ObraShape.of(design.model());
        int r = spec.radius();
        return new ObraShape(design.model(), 0, 0, Math.min(-r, s.minX()), Math.max(r, s.maxX()), s.minY(), s.maxY(),
                Math.min(-r, s.minZ()), Math.max(r, s.maxZ()));
    }
}
