package dev.itsrealperson.vision_goggles.client.lighting;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeamSwayAndFlickerTest {

    @Test
    void beamSwayConvergesToTargetDirection() {
        BeamSway sway = new BeamSway();
        Vector3f startDir = new Vector3f(0f, 0f, 1f);
        Vector3f targetDir = new Vector3f(1f, 0f, 0f).normalize();
        Vector3f up = new Vector3f(0f, 1f, 0f);
        Vector3f right = new Vector3f(-1f, 0f, 0f);
        Vector3f out = new Vector3f();

        long t = 1_000_000_000L;
        // First call initializes to startDir
        sway.update(startDir, up, right, 0f, t, out);
        assertEquals(0f, out.distance(startDir), 1e-4f);

        // One 16ms step towards targetDir should move partially (inertia), not snap instantly
        t += 16_000_000L;
        sway.update(targetDir, up, right, 0f, t, out);
        float distAfterOneStep = out.distance(targetDir);
        assertTrue(distAfterOneStep > 0.1f && distAfterOneStep < startDir.distance(targetDir),
                "BeamSway should lag smoothly behind targetDir, dist=" + distAfterOneStep);

        // After ~1 second (60 steps of 16ms), should converge tightly to targetDir
        for (int i = 0; i < 60; i++) {
            t += 16_000_000L;
            sway.update(targetDir, up, right, 0f, t, out);
        }
        assertEquals(0f, out.distance(targetDir), 1e-3f, "BeamSway should converge to targetDir");
    }

    @Test
    void flickerReturnsOneWhenHealthyAndHighBattery() {
        for (long t = 0; t < 2_000_000_000L; t += 50_000_000L) {
            assertEquals(1.0f, FlashlightFlicker.getIntensityMultiplier(0.85f, 0, t), 1e-6f);
            assertEquals(1.0f, FlashlightFlicker.getIntensityMultiplier(0.15f, 0, t), 1e-6f);
        }
    }

    @Test
    void flickerModulatesWithinBoundsOnLowBattery() {
        float minSeen = Float.MAX_VALUE;
        float maxSeen = Float.MIN_VALUE;
        for (long t = 0; t < 3_000_000_000L; t += 10_000_000L) {
            float m = FlashlightFlicker.getIntensityMultiplier(0.05f, 0, t);
            assertTrue(m >= FlashlightFlicker.MIN_INTENSITY - 1e-6f && m <= FlashlightFlicker.MAX_INTENSITY + 1e-6f,
                    "Out of bounds: " + m);
            minSeen = Math.min(minSeen, m);
            maxSeen = Math.max(maxSeen, m);
        }
        assertTrue(minSeen < 0.85f, "Expected visible flicker dip on low battery, minSeen=" + minSeen);
        assertTrue(maxSeen > minSeen + 0.05f, "Expected modulation range, min=" + minSeen + " max=" + maxSeen);
    }

    @Test
    void flickerModulatesWithinBoundsOnDamage() {
        float minSeen = Float.MAX_VALUE;
        for (long t = 0; t < 2_000_000_000L; t += 10_000_000L) {
            float m = FlashlightFlicker.getIntensityMultiplier(1.0f, 8, t);
            assertTrue(m >= FlashlightFlicker.MIN_INTENSITY - 1e-6f && m <= FlashlightFlicker.MAX_INTENSITY + 1e-6f,
                    "Out of bounds on hurt: " + m);
            minSeen = Math.min(minSeen, m);
        }
        assertTrue(minSeen < 0.85f, "Expected visible flicker dip on damage, minSeen=" + minSeen);
    }

    @Test
    void lowBatteryFlickerStaysSteadyWithoutContinuousPulsing() {
        int totalSamples = 0;
        int steadySamples = 0;
        for (long t = 0; t < 6_000_000_000L; t += 10_000_000L) {
            float m = FlashlightFlicker.getIntensityMultiplier(0.08f, 0, t);
            totalSamples++;
            if (m >= 0.999f) {
                steadySamples++;
            }
        }
        double steadyRatio = (double) steadySamples / totalSamples;
        assertTrue(steadyRatio >= 0.85,
                "Low-battery flicker should stay steady most of the time (no continuous sine pulsing), steadyRatio=" + steadyRatio);
    }
}
