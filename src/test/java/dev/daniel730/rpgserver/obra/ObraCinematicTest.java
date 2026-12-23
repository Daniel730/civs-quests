package dev.daniel730.rpgserver.obra;

import dev.daniel730.rpgserver.obra.ObraCinematic.CameraPose;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ObraCinematicTest {

    @Test
    public void easeInOutBoundsAndMonotonicity() {
        assertEquals(0.0, ObraCinematic.easeInOut(-0.5), 1e-9);
        assertEquals(0.0, ObraCinematic.easeInOut(0.0), 1e-9);
        assertEquals(0.5, ObraCinematic.easeInOut(0.5), 1e-9);
        assertEquals(1.0, ObraCinematic.easeInOut(1.0), 1e-9);
        assertEquals(1.0, ObraCinematic.easeInOut(1.5), 1e-9);

        double prev = -1.0;
        for (int i = 0; i <= 100; i++) {
            double v = ObraCinematic.easeInOut(i / 100.0);
            assertTrue("easeInOut must be non-decreasing", v >= prev - 1e-12);
            prev = v;
        }
    }

    @Test
    public void frontAngleMatchesObraGridStepDirections() {
        for (int turns = 0; turns < 4; turns++) {
            double angle = ObraCinematic.frontAngle(turns);
            int[] step = ObraGrid.STEP[turns];
            assertEquals("cos mismatch for turns=" + turns, step[0], Math.cos(angle), 1e-9);
            assertEquals("sin mismatch for turns=" + turns, step[1], Math.sin(angle), 1e-9);
        }
    }

    @Test
    public void cameraOrbitIsSmoothFiniteAndFacesTargetAcrossAllTurns() {
        double cx = 2010.5;
        double cy = 72.0;
        double cz = -1990.5;
        int radius = 12;
        int duration = 100;
        double targetY = cy + Math.min(12.0, radius * 0.35 + 2.5);

        for (int turns = 0; turns < 4; turns++) {
            CameraPose first = ObraCinematic.frame(cx, cy, cz, radius, turns, 0, duration);
            CameraPose last = ObraCinematic.frame(cx, cy, cz, radius, turns, duration, duration);
            assertTrue("camera should rise over the orbit", last.y() > first.y());
            double firstDist = Math.hypot(first.x() - cx, first.z() - cz);
            double lastDist = Math.hypot(last.x() - cx, last.z() - cz);
            assertTrue("camera should pull back over the orbit", lastDist > firstDist);

            CameraPose prev = null;
            for (int tick = 0; tick <= duration; tick++) {
                CameraPose pose = ObraCinematic.frame(cx, cy, cz, radius, turns, tick, duration);
                assertTrue(Double.isFinite(pose.x()) && Double.isFinite(pose.y()) && Double.isFinite(pose.z()));
                assertTrue(Float.isFinite(pose.yaw()) && Float.isFinite(pose.pitch()));

                if (prev != null) {
                    double stepDist = Math.sqrt(Math.pow(pose.x() - prev.x(), 2)
                            + Math.pow(pose.y() - prev.y(), 2) + Math.pow(pose.z() - prev.z(), 2));
                    assertTrue("frame step too jerky: " + stepDist, stepDist < 2.0);
                }

                // Verify forward vector from (yaw, pitch) faces directly at (cx, targetY, cz).
                double yawRad = Math.toRadians(pose.yaw());
                double pitchRad = Math.toRadians(pose.pitch());
                double fx = -Math.sin(yawRad) * Math.cos(pitchRad);
                double fy = -Math.sin(pitchRad);
                double fz = Math.cos(yawRad) * Math.cos(pitchRad);

                double dx = cx - pose.x();
                double dy = targetY - pose.y();
                double dz = cz - pose.z();
                double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
                double dot = (fx * dx + fy * dy + fz * dz) / len;
                assertTrue("camera should face target (dot=" + dot + ")", dot > 0.999);
                prev = pose;
            }
        }
    }
}
