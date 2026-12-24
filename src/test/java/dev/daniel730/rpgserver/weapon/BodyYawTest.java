package dev.daniel730.rpgserver.weapon;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BodyYawTest {

    private final BodyYaw body = new BodyYaw(0, 0, 0f);
    private double x;
    private double z;

    private float walk(double dx, double dz, float look) {
        float yaw = 0f;
        for (int i = 0; i < 40; i++) {
            yaw = body.tick(x += dx, z += dz, look, false);
        }
        return yaw;
    }

    @Test
    public void standingStillTheHeadTurnsAloneUpToTheNeck() {
        assertEquals(0f, walk(0, 0, 45f), 0.01f);
        assertEquals(40f, walk(0, 0, 90f), 0.01f);
    }

    @Test
    public void theBodyTurnsToWhereThePlayerWalks() {
        assertEquals(-45f, walk(0.15, 0.15, 0f), 0.5f);
        assertEquals(-50f, walk(0.2, 0, 0f), 0.5f); // straight to the side, held back by the neck
    }

    @Test
    public void walkingBackwardsKeepsTheBodyForward() {
        assertEquals(0f, walk(0, -0.2, 0f), 0.5f);
    }

    @Test
    public void crossingSouthTakesTheShortWay() {
        BodyYaw turned = new BodyYaw(0, 0, 170f);
        assertEquals(-179f, turned.tick(0, 0, -153f, true), 0.2f);
    }

    @Test
    public void swingingTheArmFacesTheTarget() {
        float yaw = 0f;
        for (int i = 0; i < 40; i++) {
            yaw = body.tick(0, 0, 30f, true);
        }
        assertEquals(30f, yaw, 0.01f);
    }
}
