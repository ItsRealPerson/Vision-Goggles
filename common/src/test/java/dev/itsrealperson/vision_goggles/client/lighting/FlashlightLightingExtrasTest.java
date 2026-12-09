package dev.itsrealperson.vision_goggles.client.lighting;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FlashlightLightingExtrasTest {

    @Test
    void remoteBeamSmootherInterpolatesAndPrunes() {
        RemoteBeamSmoother smoother = new RemoteBeamSmoother();
        UUID player = UUID.randomUUID();
        long t0 = 1_000_000_000L;

        RemoteBeamSmoother.SmoothedPose p0 = smoother.smooth(player, 0.0, 64.0, 0.0, 0f, 0f, 1f, t0);
        assertEquals(0.0, p0.x, 1e-6);
        assertEquals(1.0f, p0.dz, 1e-5f);

        // 16 ms later, slight position & yaw shift -> should move partway, not jump all the way
        long t1 = t0 + 16_000_000L;
        RemoteBeamSmoother.SmoothedPose p1 = smoother.smooth(player, 0.5, 64.0, 0.0, 0.2f, 0f, 0.98f, t1);
        assertTrue(p1.x > 0.05 && p1.x < 0.45, "Expected partial exponential smoothing, got x=" + p1.x);
        assertTrue(p1.dx > 0.02f && p1.dx < 0.19f, "Expected partial dir smoothing, got dx=" + p1.dx);

        // Large teleport (> 3 blocks) -> snaps immediately
        long t2 = t1 + 16_000_000L;
        RemoteBeamSmoother.SmoothedPose p2 = smoother.smooth(player, 20.0, 64.0, 0.0, 0f, 0f, 1f, t2);
        assertEquals(20.0, p2.x, 1e-6);

        // Pruning removes unseen entries
        smoother.pruneUnseen(); // seen in this frame -> kept
        assertEquals(1, smoother.trackedCount());
        smoother.pruneUnseen(); // not seen in next frame -> removed
        assertEquals(0, smoother.trackedCount());
    }

    @Test
    void flashlightVisibilityCullsBehindCameraAndAcceptsInFront() {
        // Camera at origin looking toward -Z
        Matrix4f view = new Matrix4f().setLookAt(0f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f);
        Matrix4f proj = new Matrix4f().setPerspective((float) Math.toRadians(70.0), 16f / 9f, 0.05f, 128.0f);
        Frustum frustum = new Frustum(view, proj);
        frustum.prepare(0.0, 0.0, 0.0);

        // Cone directly in front of camera
        assertTrue(FlashlightVisibility.isConeVisible(
                frustum, new Vec3(0.0, 0.0, -5.0), new Vec3(0.0, 0.0, -1.0), 16.0f, 0.45f));

        // Cone far behind camera pointing away
        assertFalse(FlashlightVisibility.isConeVisible(
                frustum, new Vec3(0.0, 0.0, 30.0), new Vec3(0.0, 0.0, 1.0), 12.0f, 0.45f));

        // Dynamic shadow tile budget scales down with FPS
        assertEquals(4, FlashlightVisibility.computeDynamicShadowBudget(90, 4));
        assertEquals(3, FlashlightVisibility.computeDynamicShadowBudget(48, 4));
        assertEquals(2, FlashlightVisibility.computeDynamicShadowBudget(32, 4));
        assertEquals(1, FlashlightVisibility.computeDynamicShadowBudget(18, 4));
    }

    @Test
    void shadowTileCacheHitsWhenStationaryAndInvalidatesOnMoveRotateOrExpiry() {
        VisionShadowMapRenderer.TileCacheState cache = new VisionShadowMapRenderer.TileCacheState();
        assertTrue(cache.needsUpdate(0f, 0f, 0f, 0f, 0f, 1f, 18f, 0.85f, 100L, 10));

        cache.record(0f, 0f, 0f, 0f, 0f, 1f, 18f, 0.85f, 100L);

        // Truly stationary 5 ticks later (within 1mm) -> cache hit
        assertFalse(cache.needsUpdate(0.0005f, 0f, 0f, 0f, 0f, 1f, 18f, 0.85f, 105L, 10));

        // Moved >= 0.001 blocks (distSq >= 1e-6) -> invalidates
        assertTrue(cache.needsUpdate(0.002f, 0f, 0f, 0f, 0f, 1f, 18f, 0.85f, 105L, 10));

        // Rotated past dot <= 0.999998 -> invalidates
        assertTrue(cache.needsUpdate(0f, 0f, 0f, 0.003f, 0f, 0.999995f, 18f, 0.85f, 105L, 10));

        // Range or cone changed -> invalidates
        assertTrue(cache.needsUpdate(0f, 0f, 0f, 0f, 0f, 1f, 22f, 0.85f, 105L, 10));
        assertTrue(cache.needsUpdate(0f, 0f, 0f, 0f, 0f, 1f, 18f, 0.70f, 105L, 10));

        // Periodic refresh after 10 ticks -> invalidates
        assertTrue(cache.needsUpdate(0f, 0f, 0f, 0f, 0f, 1f, 18f, 0.85f, 110L, 10));
    }

    @Test
    void invalidateCacheNearSectionInvalidatesNearbyAndPreservesDistantTiles() {
        VisionShadowMapRenderer renderer = VisionShadowMapRenderer.INSTANCE;
        VisionShadowMapRenderer.TileCacheState nearTile = renderer.getTileCacheForTest(0);
        VisionShadowMapRenderer.TileCacheState farTile = renderer.getTileCacheForTest(1);

        // Tile 0 at (8, 64, 8) with range 24 -> section (0, 4, 0) center is (8, 72, 8), dist = 8 <= 44
        nearTile.record(8.0, 64.0, 8.0, 0f, 0f, 1f, 24.0f, 0.85f, 200L);
        // Tile 1 at (200, 64, 200) with range 24 -> dist from (8, 72, 8) is ~271 > 44
        farTile.record(200.0, 64.0, 200.0, 0f, 0f, 1f, 24.0f, 0.85f, 200L);

        VisionShadowMapRenderer.invalidateCacheNearSection(0, 4, 0);

        assertFalse(nearTile.valid, "Expected nearby tile to be invalidated on section dirty");
        assertTrue(farTile.valid, "Expected distant tile to remain valid on section dirty");

        // Clean up singleton state
        nearTile.invalidate();
        farTile.invalidate();
    }

    @Test
    void rgba32fLightBufferGrowsBeyond16AndPrioritizesByDistance() {
        FlashlightUniforms.clearCache();
        try {
            FlashlightUniforms.beginUpdate(null);
            // Add 40 lights (well beyond legacy MAX_LIGHTS = 16)
            for (int i = 0; i < 40; i++) {
                float dist = (i == 39) ? 1.5f : (5.0f + i * 2.0f);
                boolean isLocal = (i == 39);
                boolean inWater = (i == 10);
                FlashlightUniforms.addFlashlight(
                        new org.joml.Vector3f(dist, 0f, 0f),
                        new org.joml.Vector3f(0f, 0f, 1f),
                        new org.joml.Vector3f(0f, 1f, 0f),
                        new org.joml.Vector3f(1f, 0f, 0f),
                        new org.joml.Vector3f(1f, 0.9f, 0.8f),
                        dev.itsrealperson.vision_goggles.util.FlashlightMode.FOCUSED,
                        new float[]{16.0f},
                        isLocal,
                        false,
                        1.0f,
                        inWater
                );
            }
            assertEquals(40, FlashlightUniforms.getActiveCount());
            assertEquals(64, FlashlightUniforms.getCapacity()); // 16 -> 32 -> 64
            assertTrue(FlashlightUniforms.isLocal(39));
            assertTrue(FlashlightUniforms.isInWater(10));
            assertEquals(-1.0f, FlashlightUniforms.getShadowTile(39), 1e-6f);
            assertTrue(FlashlightUniforms.getTanOuter(0) > 0.0f);

            FlashlightUniforms.setShadowTile(39, 2);
            assertEquals(2.0f, FlashlightUniforms.getShadowTile(39), 1e-6f);

            // Prioritize and cap to 16 -> local light (was index 39) must be kept at index 0
            FlashlightUniforms.prioritizeAndCap(16);
            assertEquals(16, FlashlightUniforms.getActiveCount());
            assertTrue(FlashlightUniforms.isLocal(0));
            assertEquals(1.5f, FlashlightUniforms.getPosX(0), 1e-5f);
            assertEquals(2.0f, FlashlightUniforms.getShadowTile(0), 1e-6f);

            FlashlightUniforms.resetShadowTiles();
            assertEquals(-1.0f, FlashlightUniforms.getShadowTile(0), 1e-6f);
        } finally {
            FlashlightUniforms.clearCache();
        }
    }

    @Test
    void shaderPatchersUseRgba32fLightDataTexture() {
        String vanillaFsh = "#version 150\nin vec4 lightMapColor;\nvoid main() { vec4 c = lightMapColor; }\n";
        String patchedVanilla = ShaderRewriter.patchFsh(vanillaFsh);
        assertTrue(patchedVanilla.contains("uniform int       u_VGLightCount;"));
        assertTrue(patchedVanilla.contains("uniform sampler2D u_VGLightData;"));
        assertTrue(patchedVanilla.contains("texelFetch(u_VGLightData, ivec2(0, i), 0)"));
        assertFalse(patchedVanilla.contains("MAX_VISION_FLASHLIGHTS"));

        String sodiumFsh = "#version 330\nuniform sampler2D u_BlockTex;\nvoid main() {\n    vec4 diffuseColor = vec4(1.0);\n    diffuseColor.rgb *= v_Color.rgb;\n    fragColor = _linearFog(diffuseColor);\n}\n";
        String patchedSodium = SodiumShaderPatcher.patch(sodiumFsh);
        assertTrue(patchedSodium.contains("uniform int       u_VGLightCount;"));
        assertTrue(patchedSodium.contains("uniform sampler2D u_VGLightData;"));
        assertTrue(patchedSodium.contains("texelFetch(u_VGLightData, ivec2(0, i), 0)"));
        assertFalse(patchedSodium.contains("MAX_VISION_FLASHLIGHTS"));
    }

    @Test
    void focusedBeamSwayPreservesOrthonormalCookieBasis() {
        FlashlightUniforms.clearCache();
        try {
            FlashlightUniforms.beginUpdate(null);
            // Simulate a local FOCUSED beam swayed 20 deg diagonally away from camera (camUp=(0,1,0), camRight=(-1,0,0))
            org.joml.Vector3f swayedDir = new org.joml.Vector3f(0.32f, -0.18f, 0.93f).normalize();
            org.joml.Vector3f staleCamUp = new org.joml.Vector3f(0f, 1f, 0f);
            org.joml.Vector3f staleCamRight = new org.joml.Vector3f(-1f, 0f, 0f);

            FlashlightUniforms.addFlashlight(
                    new org.joml.Vector3f(0f, 0f, 0f),
                    swayedDir,
                    staleCamUp,
                    staleCamRight,
                    new org.joml.Vector3f(1f, 0.95f, 0.85f),
                    dev.itsrealperson.vision_goggles.util.FlashlightMode.FOCUSED,
                    new float[]{52.0f},
                    true, false, 1.0f, false);

            org.joml.Vector3f d = new org.joml.Vector3f(FlashlightUniforms.getDirX(0), FlashlightUniforms.getDirY(0), FlashlightUniforms.getDirZ(0));
            org.joml.Vector3f r = new org.joml.Vector3f(FlashlightUniforms.getRightX(0), FlashlightUniforms.getRightY(0), FlashlightUniforms.getRightZ(0));
            org.joml.Vector3f u = new org.joml.Vector3f(FlashlightUniforms.getUpX(0), FlashlightUniforms.getUpY(0), FlashlightUniforms.getUpZ(0));

            assertEquals(1.0f, d.length(), 1e-5f);
            assertEquals(1.0f, r.length(), 1e-5f);
            assertEquals(1.0f, u.length(), 1e-5f);
            assertEquals(0.0f, d.dot(r), 1e-5f, "right must be orthogonal to swayed dir to avoid cookie UV drift");
            assertEquals(0.0f, d.dot(u), 1e-5f, "up must be orthogonal to swayed dir to avoid cookie UV drift");
            assertEquals(0.0f, r.dot(u), 1e-5f, "right and up must be orthogonal");

            // A point directly along the beam axis at 10 blocks must project to cookieUv = (0.5, 0.5)
            org.joml.Vector3f toFrag = new org.joml.Vector3f(d).mul(10.0f);
            float coneRadius = 10.0f * FlashlightUniforms.getTanOuter(0);
            float uvX = toFrag.dot(r) / coneRadius * 0.5f + 0.5f;
            float uvY = toFrag.dot(u) / coneRadius * 0.5f + 0.5f;
            assertEquals(0.5f, uvX, 1e-5f);
            assertEquals(0.5f, uvY, 1e-5f);
        } finally {
            FlashlightUniforms.clearCache();
        }
    }
}
