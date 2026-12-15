package dev.itsrealperson.vision_core.client.smoke;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Vision Core's 3D volumetric smoke engine ({@link CoreSmokeSimulator} and
 * {@link CoreSmokeRenderer} pure math helpers).
 */
class CoreSmokeEngineTest {

    private static final float EPS = 1.0e-4f;

    @Test
    void stationaryCloudBuildsDenseCs2CurtainRespectsWallsAndScale() {
        CoreSmokeSimulator sim = new CoreSmokeSimulator(777L);
        int sourceId = 99;
        CoreSmokeSimulator.SolidBlockTester flatFloor = (bx, by, bz) -> by < 0;

        for (int tick = 0; tick < 40; tick++) {
            sim.advancePuffs(flatFloor);
            sim.emitSmokePuffs(sourceId, 0.0, 0.0, 0.0, true, 1.0f, 0.2f, 0.9f, 0.3f, flatFloor);
        }

        List<CoreSmokeSimulator.SmokePuff> puffs = sim.getPuffs();
        assertTrue(puffs.size() >= 150, "Stationary CS2 cloud must have >= 150 dense puffs, got " + puffs.size());

        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        double maxHorizReach = 0.0;
        double maxTopReach = 0.0;
        long fullyOpaqueCount = 0;

        for (CoreSmokeSimulator.SmokePuff p : puffs) {
            if (p.x < minX) minX = p.x;
            if (p.x > maxX) maxX = p.x;
            if (p.z < minZ) minZ = p.z;
            if (p.z > maxZ) maxZ = p.z;

            double r = p.computeRadius(0.0f);
            double horiz = Math.hypot(p.x, p.z) + r * 0.56;
            if (horiz > maxHorizReach) maxHorizReach = horiz;
            double top = p.y + r * 0.56;
            if (top > maxTopReach) maxTopReach = top;
            if (p.computeAlpha(0.0f) >= 0.999f) fullyOpaqueCount++;

            assertEquals(0.2f, p.r, EPS);
            assertEquals(0.9f, p.g, EPS);
            assertEquals(0.3f, p.b, EPS);
        }

        double widthX = maxX - minX;
        double widthZ = maxZ - minZ;
        assertTrue(widthX >= 10.0 && widthZ >= 10.0,
                "CS2 curtain puff centers must span >= 10m wide, got widthX=" + widthX + ", widthZ=" + widthZ);
        assertTrue(maxHorizReach >= 6.5 && maxHorizReach <= 9.0,
                "Opaque horizontal reach should span ~11-13+m diameter, got reach=" + maxHorizReach);
        assertTrue(maxTopReach >= 5.0 && maxTopReach <= 6.5,
                "Vertical opaque dome height should match CS2 curtain (~5.5-6.0m), got " + maxTopReach);
        assertTrue(fullyOpaqueCount >= puffs.size() / 2,
                "Steady-state puffs must reach alpha=1.0, got " + fullyOpaqueCount + "/" + puffs.size());

        // Wall clipping blocks puffs from passing through a solid wall at x >= 2
        CoreSmokeSimulator walled = new CoreSmokeSimulator(777L);
        CoreSmokeSimulator.SolidBlockTester eastWall = (bx, by, bz) -> by < 0 || bx >= 2;
        for (int tick = 0; tick < 40; tick++) {
            walled.advancePuffs(eastWall);
            walled.emitSmokePuffs(sourceId, 0.0, 0.0, 0.0, true, 1.0f, eastWall);
        }
        double maxXBehindWall = walled.getPuffs().stream().mapToDouble(p -> p.x).max().orElse(0.0);
        assertTrue(maxXBehindWall < 2.2,
                "Puff centers must respect solid east wall at x=2, got maxX=" + maxXBehindWall);

        // cloudScale=1.35 expands cloud radius proportionally
        CoreSmokeSimulator scaled = new CoreSmokeSimulator(777L);
        for (int tick = 0; tick < 40; tick++) {
            scaled.advancePuffs(flatFloor);
            scaled.emitSmokePuffs(sourceId, 0.0, 0.0, 0.0, true, 1.35f, flatFloor);
        }
        double scaledMaxHoriz = scaled.getPuffs().stream()
                .mapToDouble(p -> Math.hypot(p.x, p.z) + p.computeRadius(0.0f) * 0.56)
                .max().orElse(0.0);
        assertTrue(scaledMaxHoriz > maxHorizReach * 1.20,
                "cloudScale=1.35 should visibly expand cloud radius (default=" + maxHorizReach + ", scaled=" + scaledMaxHoriz + ")");
    }

    @Test
    void fallingEmitterLeavesWorldAnchoredTrailAndUpperTrailDissipatesFirst() {
        CoreSmokeSimulator sim = new CoreSmokeSimulator(12345L);
        int sourceId = 42;

        // Phase 1: Emitter falls from y=20 down to y=1 over 20 ticks
        for (int tick = 0; tick < 20; tick++) {
            double y = 20.0 - tick * 1.0;
            sim.advancePuffs(null);
            sim.emitSmokePuffs(sourceId, 0.0, y, 0.0, false, 1.0f, null);
        }

        List<CoreSmokeSimulator.SmokePuff> afterFall = sim.getPuffs();
        long upperCountAfterFall = afterFall.stream().filter(p -> p.y >= 14.0).count();
        long lowerCountAfterFall = afterFall.stream().filter(p -> p.y <= 6.0).count();
        assertTrue(upperCountAfterFall > 0, "Upper trail puffs must remain anchored in mid-air");
        assertTrue(lowerCountAfterFall > 0, "Lower trail puffs must exist near the bottom of the fall");

        // Phase 2: Emitter rests on ground at y=0 for 100 more ticks
        for (int tick = 20; tick < 120; tick++) {
            sim.advancePuffs(null);
            sim.emitSmokePuffs(sourceId, 0.0, 0.0, 0.0, true, 1.0f, null);
        }

        List<CoreSmokeSimulator.SmokePuff> afterSettle = sim.getPuffs();
        long upperCountAfterSettle = afterSettle.stream().filter(p -> p.y >= 14.0).count();
        long groundCloudCount = afterSettle.stream().filter(p -> p.y < 6.0 && !p.trail).count();

        assertEquals(0L, upperCountAfterSettle, "Upper trail puffs must dissipate first while resting cloud remains");
        assertTrue(groundCloudCount >= 60, "Dense resting CS2 smoke cloud must consolidate on the ground");

        sim.clear();
        assertEquals(0, sim.getPuffCount());
    }

    @Test
    void thermalOcclusionAndCameraImmersionRespondToActiveSmokeVolume() {
        CoreSmokeSimulator sim = new CoreSmokeSimulator(404L);
        CoreSmokeSimulator.SolidBlockTester flatFloor = (bx, by, bz) -> by < 0;

        // Empty simulator must not occlude or immerse
        assertFalse(sim.isOccludedBySmoke(new Vec3(-12, 1.6, 0), new Vec3(12, 1.6, 0)));
        assertEquals(0.0f, sim.getSmokeImmersionAlpha(new Vec3(0, 1.6, 0)), EPS);

        // Build full stationary CS2 curtain at origin
        for (int tick = 0; tick < 35; tick++) {
            sim.advancePuffs(flatFloor);
            sim.emitSmokePuffs(7, 0.0, 0.0, 0.0, true, 1.0f, flatFloor);
        }

        // Line of sight piercing through the cloud center at eye height must be occluded
        assertTrue(sim.isOccludedBySmoke(new Vec3(-15, 1.6, 0), new Vec3(15, 1.6, 0)),
                "Thermal/LOS ray through center of CS2 smoke curtain must be occluded");

        // Line of sight well outside the cloud must remain clear
        assertFalse(sim.isOccludedBySmoke(new Vec3(-15, 1.6, 20), new Vec3(15, 1.6, 20)),
                "Ray 20m away from smoke cloud must not be occluded");
        assertFalse(sim.isOccludedBySmoke(new Vec3(-15, 16.0, 0), new Vec3(15, 16.0, 0)),
                "Ray high above smoke cloud must not be occluded");

        // Eye inside cloud center must have high immersion alpha; eye far away must be 0
        float insideAlpha = sim.getSmokeImmersionAlpha(new Vec3(0.0, 1.6, 0.0));
        float outsideAlpha = sim.getSmokeImmersionAlpha(new Vec3(25.0, 1.6, 0.0));
        assertTrue(insideAlpha >= 0.85f, "Eye inside CS2 smoke curtain must be strongly immersed, got " + insideAlpha);
        assertEquals(0.0f, outsideAlpha, EPS, "Eye far outside smoke cloud must have 0 immersion");

        sim.clear();
        assertFalse(sim.isOccludedBySmoke(new Vec3(-15, 1.6, 0), new Vec3(15, 1.6, 0)));
    }

    @Test
    void puffLightCacheRefreshesEveryFiveTicks() {
        CoreSmokeSimulator.SmokePuff puff = new CoreSmokeSimulator.SmokePuff(
                1, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0f, 1.8f, 80, 0.9f, 0.0f, 0.5f, false, 0.5f);
        assertTrue(puff.needsLightRefresh());
        puff.updateCachedLight(0x00F000F0);
        for (int i = 1; i <= 4; i++) {
            puff.age = i;
            assertFalse(puff.needsLightRefresh(), "Light cache must hold for ticks 1..4");
        }
        puff.age = 5;
        assertTrue(puff.needsLightRefresh(), "Light cache must refresh on the 5th tick");
    }

    @Test
    void viewMatrixBillboardBasisAndRadialTextureMath() {
        float xRotDeg = 25.0f;
        float yRotDeg = 135.0f;
        float degToRad = (float) (Math.PI / 180.0);
        Quaternionf camRot = new Quaternionf().rotationYXZ(-yRotDeg * degToRad, xRotDeg * degToRad, 0.0f);
        Vector3f lookDir = new Vector3f(0.0f, 0.0f, 1.0f).rotate(camRot);

        Matrix4f viewMat = CoreSmokeRenderer.buildCameraViewMatrix(xRotDeg, yRotDeg);
        Vector4f front = new Vector4f(lookDir.x * 10.0f, lookDir.y * 10.0f, lookDir.z * 10.0f, 1.0f).mul(viewMat);
        assertEquals(0.0f, front.x, EPS);
        assertEquals(0.0f, front.y, EPS);
        assertEquals(-10.0f, front.z, EPS);

        Vector3f right = new Vector3f();
        Vector3f up = new Vector3f();
        Vector3f offCenter = new Vector3f(6.0f, 4.0f, -10.0f);
        CoreSmokeRenderer.computeViewSpaceBillboardBasis(offCenter, right, up);
        Vector3f toCam = new Vector3f(offCenter).negate().normalize();
        assertEquals(1.0f, right.length(), EPS);
        assertEquals(1.0f, up.length(), EPS);
        assertEquals(0.0f, right.dot(up), EPS);
        assertEquals(0.0f, right.dot(toCam), EPS);
        assertEquals(0.0f, up.dot(toCam), EPS);

        // Procedural 64x64 radial smoke texture: 100% opaque core up to r <= 0.56, feathered edge, clear corners
        assertEquals(255, (CoreSmokeRenderer.sampleRadialSmokePixelAbgr(0.5f, 0.5f) >>> 24) & 0xFF);
        assertEquals(255, (CoreSmokeRenderer.sampleRadialSmokePixelAbgr(0.76f, 0.5f) >>> 24) & 0xFF);
        int midAlpha = (CoreSmokeRenderer.sampleRadialSmokePixelAbgr(0.86f, 0.5f) >>> 24) & 0xFF;
        assertTrue(midAlpha > 10 && midAlpha < 245, "Expected feathered mid-ring alpha, got " + midAlpha);
        assertEquals(0, (CoreSmokeRenderer.sampleRadialSmokePixelAbgr(0.02f, 0.02f) >>> 24) & 0xFF);
        int centerLum = CoreSmokeRenderer.sampleRadialSmokePixelAbgr(0.5f, 0.5f) & 0xFF;
        int lowerRimLum = CoreSmokeRenderer.sampleRadialSmokePixelAbgr(0.5f, 0.82f) & 0xFF;
        assertTrue(centerLum > lowerRimLum + 20,
                "Expected visible 3D dome shading contrast between center (" + centerLum + ") and lower rim (" + lowerRimLum + ")");
    }

    @Test
    void rgbTintClampsInvalidValuesAndPreservesNeutralDefault() {
        CoreSmokeSimulator sim = new CoreSmokeSimulator(9001L);

        // Default overload must keep neutral tactical smoke tint
        sim.advancePuffs(null);
        sim.emitSmokePuffs(1, 0.0, 0.0, 0.0, true, 1.0f, null);
        assertFalse(sim.getPuffs().isEmpty());
        for (CoreSmokeSimulator.SmokePuff p : sim.getPuffs()) {
            assertEquals(CoreSmokeSimulator.DEFAULT_SMOKE_R, p.r, EPS);
            assertEquals(CoreSmokeSimulator.DEFAULT_SMOKE_G, p.g, EPS);
            assertEquals(CoreSmokeSimulator.DEFAULT_SMOKE_B, p.b, EPS);
        }

        // Out-of-range and non-finite RGB values must clamp cleanly to [0..1] or fallback to default
        sim.clear();
        sim.advancePuffs(null);
        sim.emitSmokePuffs(2, 0.0, 0.0, 0.0, true, 1.0f, -0.5f, 2.5f, Float.NaN, null);
        assertFalse(sim.getPuffs().isEmpty());
        for (CoreSmokeSimulator.SmokePuff p : sim.getPuffs()) {
            assertEquals(0.0f, p.r, EPS);
            assertEquals(1.0f, p.g, EPS);
            assertEquals(CoreSmokeSimulator.DEFAULT_SMOKE_B, p.b, EPS);
        }

        sim.clear();
        sim.advancePuffs(null);
        sim.emitSmokePuffs(3, 0.0, 0.0, 0.0, true, 0, 200, 1.0f,
                Float.POSITIVE_INFINITY, 0.45f, Float.NEGATIVE_INFINITY, null);
        assertFalse(sim.getPuffs().isEmpty());
        for (CoreSmokeSimulator.SmokePuff p : sim.getPuffs()) {
            assertEquals(CoreSmokeSimulator.DEFAULT_SMOKE_R, p.r, EPS);
            assertEquals(0.45f, p.g, EPS);
            assertEquals(CoreSmokeSimulator.DEFAULT_SMOKE_B, p.b, EPS);
        }
    }

    @Test
    void immersionColorMatchesRedGreenYellowPurpleAndBlendsOverlap() {
        CoreSmokeSimulator.SolidBlockTester flatFloor = (bx, by, bz) -> by < 0;
        float[][] colors = {
                {0.92f, 0.24f, 0.22f}, // RED
                {0.25f, 0.85f, 0.34f}, // GREEN
                {0.96f, 0.84f, 0.20f}, // YELLOW
                {0.68f, 0.28f, 0.90f}, // PURPLE
                {CoreSmokeSimulator.DEFAULT_SMOKE_R, CoreSmokeSimulator.DEFAULT_SMOKE_G, CoreSmokeSimulator.DEFAULT_SMOKE_B} // NEUTRAL
        };
        for (int idx = 0; idx < colors.length; idx++) {
            CoreSmokeSimulator sim = new CoreSmokeSimulator(1000L + idx);
            float[] rgb = colors[idx];
            for (int tick = 0; tick < 25; tick++) {
                sim.advancePuffs(flatFloor);
                sim.emitSmokePuffs(idx + 1, 0.0, 0.0, 0.0, true, 1.0f, rgb[0], rgb[1], rgb[2], flatFloor);
            }
            float[] sample = sim.sampleSmokeImmersion(new Vec3(0.0, 1.6, 0.0));
            assertTrue(sample[3] >= 0.85f, "Expected strong immersion inside cloud " + idx + ", got " + sample[3]);
            assertEquals(rgb[0], sample[0], 1.0e-3f, "Red channel mismatch for color " + idx);
            assertEquals(rgb[1], sample[1], 1.0e-3f, "Green channel mismatch for color " + idx);
            assertEquals(rgb[2], sample[2], 1.0e-3f, "Blue channel mismatch for color " + idx);
        }

        // Overlapping green and yellow clouds at the same origin blend to intermediate RGB
        CoreSmokeSimulator overlap = new CoreSmokeSimulator(2026L);
        for (int tick = 0; tick < 25; tick++) {
            overlap.advancePuffs(flatFloor);
            overlap.emitSmokePuffs(10, 0.0, 0.0, 0.0, true, 1.0f, 0.25f, 0.85f, 0.34f, flatFloor);
            overlap.emitSmokePuffs(11, 0.0, 0.0, 0.0, true, 1.0f, 0.96f, 0.84f, 0.20f, flatFloor);
        }
        float[] blended = overlap.sampleSmokeImmersion(new Vec3(0.0, 1.6, 0.0));
        assertTrue(blended[3] >= 0.95f);
        assertTrue(blended[0] > 0.40f && blended[0] < 0.80f, "Expected blended R between green & yellow, got " + blended[0]);
        assertTrue(blended[1] > 0.80f && blended[1] < 0.88f, "Expected blended G near 0.845, got " + blended[1]);
        assertTrue(blended[2] > 0.21f && blended[2] < 0.33f, "Expected blended B between green & yellow, got " + blended[2]);
    }
}
