package dev.itsrealperson.vision_goggles.client.lighting;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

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
    void shaderPatchersUseRgba32fLightDataTextureAnd4x4AtlasWithoutShadowVpUniform() {
        String vanillaFsh = "#version 150\nin vec4 lightMapColor;\nvoid main() { vec4 c = lightMapColor; }\n";
        String patchedVanilla = ShaderRewriter.patchFsh(vanillaFsh);
        assertTrue(patchedVanilla.contains("uniform int       u_VGLightCount;"));
        assertTrue(patchedVanilla.contains("uniform sampler2D u_VGLightData;"));
        assertTrue(patchedVanilla.contains("uniform sampler2DShadow u_VGShadowAtlas;"));
        assertFalse(patchedVanilla.contains("uniform sampler2D u_VGShadowAtlas;"));
        assertTrue(patchedVanilla.contains("texelFetch(u_VGLightData, ivec2(0, i), 0)"));
        assertTrue(patchedVanilla.contains("texelFetch(u_VGLightData, ivec2(6, lightIdx), 0)"));
        assertTrue(patchedVanilla.contains("texelFetch(u_VGLightData, ivec2(9, lightIdx), 0)"));
        assertTrue(patchedVanilla.contains("tile & 3"));
        assertTrue(patchedVanilla.contains("tile >> 2"));
        assertTrue(patchedVanilla.contains("textureSize(u_VGShadowAtlas, 0)"));
        assertTrue(patchedVanilla.contains("VG_PCF_RING[8]"));
        assertTrue(patchedVanilla.contains("texture(u_VGShadowAtlas, vec3(atlasUv, sampleZ - baseBias))"));
        assertTrue(patchedVanilla.contains("texture(u_VGShadowAtlas, vec3(sampleUv, sampleZ - baseBias))"));
        assertTrue(patchedVanilla.contains("rawShadow /= 9.0;"));
        assertTrue(patchedVanilla.contains("mix(0.028, 0.012, clamp(ndotl, 0.0, 1.0))"));
        assertTrue(patchedVanilla.contains("float baseBias = 0.0008;"));
        assertTrue(patchedVanilla.contains("smoothstep(-0.06, 0.08, ndotl)"));
        assertTrue(patchedVanilla.contains("float diffuse = mix(0.35, 1.0, clamp(ndotl, 0.0, 1.0)) * grazing;"));
        assertTrue(patchedVanilla.contains("clamp(atlasUv + VG_PCF_RING[t] * pcfRadius, tileMin, tileMax)"));
        assertTrue(patchedVanilla.contains("mix(0.12, 1.0, rawShadow)"));
        assertTrue(patchedVanilla.contains("coneFade * coneFade * (3.0 - 2.0 * coneFade)"));
        assertFalse(patchedVanilla.contains("rpdb"));
        assertFalse(patchedVanilla.contains("dFdx(proj)"));
        assertFalse(patchedVanilla.contains("52.9829189"));
        assertFalse(patchedVanilla.contains("u_VGShadowVP"));
        assertFalse(patchedVanilla.contains("MAX_VISION_FLASHLIGHTS"));

        String sodiumFsh = "#version 330\nuniform sampler2D u_BlockTex;\nvoid main() {\n    vec4 diffuseColor = vec4(1.0);\n    diffuseColor.rgb *= v_Color.rgb;\n    fragColor = _linearFog(diffuseColor);\n}\n";
        String patchedSodium = SodiumShaderPatcher.patch(sodiumFsh);
        assertTrue(patchedSodium.contains("uniform int       u_VGLightCount;"));
        assertTrue(patchedSodium.contains("uniform sampler2D u_VGLightData;"));
        assertTrue(patchedSodium.contains("uniform sampler2DShadow u_VGShadowAtlas;"));
        assertFalse(patchedSodium.contains("uniform sampler2D u_VGShadowAtlas;"));
        assertTrue(patchedSodium.contains("texelFetch(u_VGLightData, ivec2(0, i), 0)"));
        assertTrue(patchedSodium.contains("texelFetch(u_VGLightData, ivec2(6, lightIdx), 0)"));
        assertTrue(patchedSodium.contains("texelFetch(u_VGLightData, ivec2(9, lightIdx), 0)"));
        assertTrue(patchedSodium.contains("tile & 3"));
        assertTrue(patchedSodium.contains("tile >> 2"));
        assertTrue(patchedSodium.contains("textureSize(u_VGShadowAtlas, 0)"));
        assertTrue(patchedSodium.contains("VG_PCF_RING[8]"));
        assertTrue(patchedSodium.contains("texture(u_VGShadowAtlas, vec3(atlasUv, sampleZ - baseBias))"));
        assertTrue(patchedSodium.contains("texture(u_VGShadowAtlas, vec3(sampleUv, sampleZ - baseBias))"));
        assertTrue(patchedSodium.contains("rawShadow /= 9.0;"));
        assertTrue(patchedSodium.contains("mix(0.028, 0.012, clamp(ndotl, 0.0, 1.0))"));
        assertTrue(patchedSodium.contains("float baseBias = 0.0008;"));
        assertTrue(patchedSodium.contains("smoothstep(-0.06, 0.08, ndotl)"));
        assertTrue(patchedSodium.contains("float diffuse = mix(0.35, 1.0, clamp(ndotl, 0.0, 1.0)) * grazing;"));
        assertTrue(patchedSodium.contains("clamp(atlasUv + VG_PCF_RING[t] * pcfRadius, tileMin, tileMax)"));
        assertTrue(patchedSodium.contains("mix(0.12, 1.0, rawShadow)"));
        assertTrue(patchedSodium.contains("coneFade * coneFade * (3.0 - 2.0 * coneFade)"));
        assertFalse(patchedSodium.contains("rpdb"));
        assertFalse(patchedSodium.contains("dFdx(proj)"));
        assertFalse(patchedSodium.contains("52.9829189"));
        assertFalse(patchedSodium.contains("u_VGShadowVP"));
        assertFalse(patchedSodium.contains("MAX_VISION_FLASHLIGHTS"));

        String volFrag = VolumetricBeamRenderer.getRaymarchFragSourceForTest();
        assertTrue(volFrag.contains("uniform sampler2D u_VGLightData;"));
        assertTrue(volFrag.contains("uniform sampler2DShadow u_VGShadowAtlas;"));
        assertFalse(volFrag.contains("uniform sampler2D u_VGShadowAtlas;"));
        assertTrue(volFrag.contains("texture(u_VGShadowAtlas, vec3(atlasUv, sampleZ - 0.0015))"));
        assertTrue(volFrag.contains("uniform int       u_VGVolMaxLights;"));
        assertTrue(volFrag.contains("uniform int       u_VGVolSteps;"));
        assertTrue(volFrag.contains("texelFetch(u_VGLightData, ivec2(6, lightIdx), 0)"));
        assertTrue(volFrag.contains("tile & 3"));
        assertTrue(volFrag.contains("tile >> 2"));
        assertTrue(volFrag.contains("52.9829189"));
        assertTrue(volFrag.contains("float stepOffset = ign;"));
        assertTrue(volFrag.contains("coneFade * coneFade * (3.0 - 2.0 * coneFade)"));
        assertFalse(volFrag.contains("u_VGShadowVP"));
    }

    @Test
    void rgba32f10xNPacksColumnMajorLightVPAndPreservesOnPrioritize() {
        FlashlightUniforms.clearCache();
        try {
            assertEquals(10, FlashlightUniforms.LIGHT_DATA_COLS);
            assertEquals(40, FlashlightUniforms.FLOATS_PER_LIGHT);

            FlashlightUniforms.beginUpdate(null);
            // Add 2 lights: distant remote at 0, close local at 1
            FlashlightUniforms.addFlashlight(
                    new org.joml.Vector3f(30f, 0f, 0f),
                    new org.joml.Vector3f(0f, 0f, 1f),
                    new org.joml.Vector3f(0f, 1f, 0f),
                    new org.joml.Vector3f(1f, 0f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f),
                    dev.itsrealperson.vision_goggles.util.FlashlightMode.FOCUSED,
                    new float[]{16.0f}, false, false, 1.0f, false);
            FlashlightUniforms.addFlashlight(
                    new org.joml.Vector3f(1f, 0f, 0f),
                    new org.joml.Vector3f(0f, 0f, 1f),
                    new org.joml.Vector3f(0f, 1f, 0f),
                    new org.joml.Vector3f(1f, 0f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f),
                    dev.itsrealperson.vision_goggles.util.FlashlightMode.FOCUSED,
                    new float[]{16.0f}, true, false, 1.0f, false);

            // Build a non-symmetric matrix with distinct column-major entries:
            // JOML Matrix4f(m00,m01,m02,m03, m10,m11,m12,m13, m20,m21,m22,m23, m30,m31,m32,m33)
            // writes column 0 = (m00,m01,m02,m03) ... column 3 = (m30,m31,m32,m33) via get(float[]).
            Matrix4f vp = new Matrix4f(
                    1f, 2f, 3f, 4f,
                    5f, 6f, 7f, 8f,
                    9f, 10f, 11f, 12f,
                    13f, 14f, 15f, 16f
            );
            FlashlightUniforms.setShadowData(1, 13, vp);

            // Verify cols 6..9 store exact column-major order matching GLSL mat4(c0, c1, c2, c3)
            for (int col = 0; col < 4; col++) {
                for (int comp = 0; comp < 4; comp++) {
                    float expected = col * 4 + comp + 1;
                    assertEquals(expected, FlashlightUniforms.getFloat(1, 6 + col, comp), 1e-6f,
                            "Mismatch at col=" + (6 + col) + " comp=" + comp);
                }
            }
            assertEquals(13.0f, FlashlightUniforms.getShadowTile(1), 1e-6f);

            // Prioritize moves local light from index 1 -> index 0 and must preserve cols 6..9
            FlashlightUniforms.prioritizeAndCap(128);
            assertTrue(FlashlightUniforms.isLocal(0));
            assertEquals(13.0f, FlashlightUniforms.getShadowTile(0), 1e-6f);
            float[] readBack = new float[16];
            FlashlightUniforms.getShadowVP(0, readBack);
            for (int f = 0; f < 16; f++) {
                assertEquals(f + 1.0f, readBack[f], 1e-6f);
            }
        } finally {
            FlashlightUniforms.clearCache();
        }
    }

    @Test
    void shadowAtlas4x4ConfigFallbackAndStaggeredRoundRobin() {
        assertEquals(16, VisionShadowMapRenderer.MAX_SHADOW_LIGHTS);
        assertEquals(4, VisionShadowMapRenderer.GRID_SIZE);
        assertEquals(512, VisionShadowMapRenderer.TILE_SIZE);
        assertEquals(2048, VisionShadowMapRenderer.ATLAS_SIZE);
        assertEquals(3, VisionShadowMapRenderer.MAX_EXTRA_DIRTY_TILES_PER_FRAME);

        // GPU limit fallback: < 2048 falls back to 256 (1024x1024), >= 2048 uses 512 (2048x2048)
        assertEquals(256, VisionShadowMapRenderer.resolveTileSizeForGpuLimit(1024));
        assertEquals(512, VisionShadowMapRenderer.resolveTileSizeForGpuLimit(2048));
        assertEquals(512, VisionShadowMapRenderer.resolveTileSizeForGpuLimit(4096));

        // Verify all 16 tile caches exist and can be accessed
        VisionShadowMapRenderer renderer = VisionShadowMapRenderer.INSTANCE;
        for (int t = 0; t < 16; t++) {
            assertNotNull(renderer.getTileCacheForTest(t));
        }

        // Round-robin test: all 16 tiles dirty -> tile 0 always updates + exactly 3 extra per frame
        renderer.resetRoundRobinCursorForTest();
        boolean[] allDirty = new boolean[16];
        java.util.Arrays.fill(allDirty, true);
        boolean[] outRender = new boolean[16];
        boolean[] seenExtra = new boolean[16];

        // Over 5 frames (5 * 3 = 15 extra tiles), every tile 1..15 must be refreshed exactly once
        for (int frame = 0; frame < 5; frame++) {
            int rendered = renderer.selectDirtyTiles(16, allDirty, outRender, 3);
            assertEquals(4, rendered, "Expected tile 0 + 3 extra dirty tiles on frame " + frame);
            assertTrue(outRender[0], "Tile 0 (local player) must always update when dirty");
            int extraCount = 0;
            for (int t = 1; t < 16; t++) {
                if (outRender[t]) {
                    assertFalse(seenExtra[t], "Tile " + t + " refreshed twice before full round-robin cycle");
                    seenExtra[t] = true;
                    extraCount++;
                }
            }
            assertEquals(3, extraCount);
        }
        for (int t = 1; t < 16; t++) {
            assertTrue(seenExtra[t], "Tile " + t + " was missed in round-robin cycle");
        }
    }

    @Test
    void dynamicDirtyTileBudgetScalesWithFpsAndKeepsClosestTilesFluid() {
        // High FPS (>55 FPS, ema <= 18.2ms, tier 4): all 16 dirty tiles refresh every frame
        assertEquals(16, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(16.0f, 4));
        assertEquals(0, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(16.0f, 4));

        // Medium FPS (40-55 FPS, e.g. 20ms ~ 50 FPS, tier 4 or 2): 6 closest tiles every frame + 4 round-robin
        assertEquals(6, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(20.0f, 4));
        assertEquals(4, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(20.0f, 4));
        assertEquals(6, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(24.0f, 2));
        assertEquals(4, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(24.0f, 2));

        // Low FPS (<40 FPS, ema > 25ms or tier <= 1): fallback to tile 0 + 3 round-robin
        assertEquals(1, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(28.0f, 4));
        assertEquals(3, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(28.0f, 4));
        assertEquals(1, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(16.0f, 1));
        assertEquals(3, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(16.0f, 1));

        VisionShadowMapRenderer renderer = VisionShadowMapRenderer.INSTANCE;
        boolean[] allDirty = new boolean[16];
        java.util.Arrays.fill(allDirty, true);
        boolean[] outRender = new boolean[16];

        // High FPS: all 16 tiles render in a single frame
        renderer.resetRoundRobinCursorForTest();
        assertEquals(16, renderer.selectDirtyTiles(16, allDirty, outRender, 16, 0));
        for (int t = 0; t < 16; t++) {
            assertTrue(outRender[t], "High FPS must refresh tile " + t + " immediately");
        }

        // Medium FPS: tiles 0..5 ALWAYS refresh every frame; tiles 6..15 rotate 4 per frame
        renderer.resetRoundRobinCursorForTest();
        boolean[] seenTail = new boolean[16];
        for (int frame = 0; frame < 3; frame++) {
            int rendered = renderer.selectDirtyTiles(16, allDirty, outRender, 6, 4);
            assertEquals(10, rendered, "Expected 6 priority + 4 round-robin tiles on frame " + frame);
            for (int t = 0; t < 6; t++) {
                assertTrue(outRender[t], "Priority tile " + t + " must refresh every frame");
            }
            int tailCount = 0;
            for (int t = 6; t < 16; t++) {
                if (outRender[t]) {
                    seenTail[t] = true;
                    tailCount++;
                }
            }
            assertEquals(4, tailCount);
        }
        for (int t = 6; t < 16; t++) {
            assertTrue(seenTail[t], "Tail tile " + t + " was missed in medium-FPS round-robin");
        }

        // Tile cache coherence: nearby moving light stays coherent, reassigned far light does not
        VisionShadowMapRenderer.TileCacheState cache = new VisionShadowMapRenderer.TileCacheState();
        cache.record(10.0, 64.0, 10.0, 0f, 0f, 1f, 18f, 0.85f, 100L);
        assertTrue(cache.isCoherentWith(10.5, 64.0, 10.2, 0.05f, 0f, 0.9987f));
        assertFalse(cache.isCoherentWith(25.0, 64.0, 10.0, 0f, 0f, 1f));
        assertFalse(cache.isCoherentWith(10.0, 64.0, 10.0, 0f, 0f, -1f));
    }

    @Test
    void dynamicFpsBudgetScalerUsesEmaAndHysteresis() {
        FlashlightVisibility.resetDynamicBudget();
        try {
            assertEquals(28.0f, FlashlightVisibility.SCALE_DOWN_FRAME_MS, 1e-5f);
            assertEquals(18.5f, FlashlightVisibility.SCALE_UP_FRAME_MS, 1e-5f);

            // Starts at maximum quality (tier 4: 128 / 24 / 16 / 16)
            assertEquals(4, FlashlightVisibility.getQualityTier());
            assertEquals(128, FlashlightVisibility.maxActiveLights);
            assertEquals(24, FlashlightVisibility.maxVolumetricLights);
            assertEquals(16, FlashlightVisibility.volumetricSteps);
            assertEquals(16, FlashlightVisibility.maxShadowLights);

            // 48-58 FPS band (20.5 ms ~ 49 FPS, below 28.0 ms scale-down threshold): must NOT step down
            for (int i = 0; i < 60; i++) {
                FlashlightVisibility.recordFrameTimeMs(20.5f);
            }
            assertEquals(4, FlashlightVisibility.getQualityTier());
            assertEquals(128, FlashlightVisibility.maxActiveLights);
            assertEquals(24, FlashlightVisibility.maxVolumetricLights);
            assertEquals(16, FlashlightVisibility.maxShadowLights);

            // Heavy load (32 ms ~ 31 FPS > 28.0 ms): upper tiers (3 and 2) trim volumetrics/shadows
            // first while keeping all 128 active lights intact.
            boolean observedTier3 = false;
            boolean observedTier2 = false;
            for (int i = 0; i < 90; i++) {
                FlashlightVisibility.recordFrameTimeMs(32.0f);
                int tier = FlashlightVisibility.getQualityTier();
                if (tier == 3) {
                    observedTier3 = true;
                    assertEquals(128, FlashlightVisibility.maxActiveLights);
                    assertEquals(18, FlashlightVisibility.maxVolumetricLights);
                    assertEquals(14, FlashlightVisibility.volumetricSteps);
                    assertEquals(12, FlashlightVisibility.maxShadowLights);
                } else if (tier == 2) {
                    observedTier2 = true;
                    assertEquals(128, FlashlightVisibility.maxActiveLights);
                    assertEquals(14, FlashlightVisibility.maxVolumetricLights);
                    assertEquals(12, FlashlightVisibility.volumetricSteps);
                    assertEquals(8, FlashlightVisibility.maxShadowLights);
                }
            }
            assertTrue(observedTier3, "Expected scaler to step through tier 3");
            assertTrue(observedTier2, "Expected scaler to step through tier 2");

            // Sustained heavy load reaches minimum tier 0 (64 / 8 / 8 / 4)
            assertEquals(0, FlashlightVisibility.getQualityTier());
            assertEquals(64, FlashlightVisibility.maxActiveLights);
            assertEquals(8, FlashlightVisibility.maxVolumetricLights);
            assertEquals(8, FlashlightVisibility.volumetricSteps);
            assertEquals(4, FlashlightVisibility.maxShadowLights);

            // Recovery at ~57 FPS (17.5 ms < 18.5 ms scale-up threshold): steps smoothly back up to max
            for (int i = 0; i < 120; i++) {
                FlashlightVisibility.recordFrameTimeMs(17.5f);
            }
            assertEquals(4, FlashlightVisibility.getQualityTier());
            assertEquals(128, FlashlightVisibility.maxActiveLights);
            assertEquals(24, FlashlightVisibility.maxVolumetricLights);
            assertEquals(16, FlashlightVisibility.volumetricSteps);
            assertEquals(16, FlashlightVisibility.maxShadowLights);
        } finally {
            FlashlightVisibility.resetDynamicBudget();
        }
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

    @Test
    void hardwarePcfSampler2DShadowWrapLambertAndCleanSingleBiasParity() {
        assertEquals(0.12f, VisionShadowMapRenderer.SHADOW_NEAR_PLANE, 1e-6f);
        assertEquals(0.75f, VisionShadowMapRenderer.POLYGON_OFFSET_FACTOR, 1e-6f);
        assertEquals(1.25f, VisionShadowMapRenderer.POLYGON_OFFSET_UNITS, 1e-6f);
        assertEquals(GL11.GL_LINEAR, VisionShadowMapRenderer.SHADOW_TEX_FILTER);
        assertEquals(GL30.GL_COMPARE_REF_TO_TEXTURE, VisionShadowMapRenderer.SHADOW_COMPARE_MODE);
        assertEquals(GL11.GL_LEQUAL, VisionShadowMapRenderer.SHADOW_COMPARE_FUNC);

        String vanillaFsh = "#version 150\nin vec4 lightMapColor;\nvoid main() { vec4 c = lightMapColor; }\n";
        String sodiumFsh = "#version 330\nuniform sampler2D u_BlockTex;\nvoid main() {\n    vec4 diffuseColor = vec4(1.0);\n    diffuseColor.rgb *= v_Color.rgb;\n    fragColor = _linearFog(diffuseColor);\n}\n";
        String patchedVanilla = ShaderRewriter.patchFsh(vanillaFsh);
        String patchedSodium = SodiumShaderPatcher.patch(sodiumFsh);

        for (String patched : new String[]{patchedVanilla, patchedSodium}) {
            assertTrue(patched.contains("uniform sampler2DShadow u_VGShadowAtlas;"));
            assertFalse(patched.contains("uniform sampler2D u_VGShadowAtlas;"));
            assertTrue(patched.contains("float normalOffset = (rawLen > 1e-6) ? mix(0.028, 0.012, clamp(ndotl, 0.0, 1.0)) : 0.0;"));
            assertTrue(patched.contains("float baseBias = 0.0008;"));
            assertTrue(patched.contains("float pcfRadius = 1.5 * texelSize;"));
            assertTrue(patched.contains("float grazing = (rawLen > 1e-6) ? smoothstep(-0.06, 0.08, ndotl) : 1.0;"));
            assertTrue(patched.contains("float diffuse = mix(0.35, 1.0, clamp(ndotl, 0.0, 1.0)) * grazing;"));
            assertTrue(patched.contains("shadowFactor * diffuse"));
            assertTrue(patched.contains("rawShadow += texture(u_VGShadowAtlas, vec3(sampleUv, sampleZ - baseBias));"));
            assertTrue(patched.contains("rawShadow /= 9.0;"));
            assertTrue(patched.contains("return mix(0.12, 1.0, rawShadow);"));
            assertFalse(patched.contains("rpdb"));
            assertFalse(patched.contains("dFdx(proj)"));
            assertFalse(patched.contains("dFdy(proj)"));
            assertFalse(patched.contains("vgLinZ("));
            assertFalse(patched.contains("52.9829189"));
        }

        String volFrag = VolumetricBeamRenderer.getRaymarchFragSourceForTest();
        assertTrue(volFrag.contains("uniform sampler2DShadow u_VGShadowAtlas;"));
        assertFalse(volFrag.contains("uniform sampler2D u_VGShadowAtlas;"));
        assertTrue(volFrag.contains("texture(u_VGShadowAtlas, vec3(atlasUv, sampleZ - 0.0015))"));
    }
}
