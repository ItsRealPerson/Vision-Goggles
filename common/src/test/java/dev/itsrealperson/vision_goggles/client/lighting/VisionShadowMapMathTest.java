package dev.itsrealperson.vision_goggles.client.lighting;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class VisionShadowMapMathTest {

    @Test
    void farPlaneCoversFullPhysicalRangeForCloseOccluders() {
        assertTrue(VisionShadowMapRenderer.computeShadowFarPlane(0.95f) >= 32.0f);
        assertTrue(VisionShadowMapRenderer.computeShadowFarPlane(0.75f) >= 16.0f);
        assertTrue(VisionShadowMapRenderer.computeShadowFarPlane(0.30f) >= 8.0f);
    }

    @Test
    void lightViewMatrixNeverProducesNaNWhenAimingStraightDownOrUp() {
        Matrix4f down = VisionShadowMapRenderer.buildLightViewMatrix(0f, 25f, 0f, 0f, -1f, 0f, new Matrix4f());
        Matrix4f up = VisionShadowMapRenderer.buildLightViewMatrix(0f, 0f, 0f, 0f, 1f, 0f, new Matrix4f());
        assertFinite(down);
        assertFinite(up);
    }

    private static void assertFinite(Matrix4f m) {
        float[] vals = new float[16];
        m.get(vals);
        for (float v : vals) {
            assertTrue(Float.isFinite(v), "Expected finite matrix element, got: " + v);
        }
    }
}
