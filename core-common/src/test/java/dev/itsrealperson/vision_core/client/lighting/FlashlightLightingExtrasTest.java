package dev.itsrealperson.vision_core.client.lighting;

import dev.itsrealperson.vision_core.client.sodium.SodiumShaderPatcher;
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
                FlashlightUniforms.addSpotlight(
                        new org.joml.Vector3f(dist, 0f, 0f),
                        new org.joml.Vector3f(0f, 0f, 1f),
                        new org.joml.Vector3f(0f, 1f, 0f),
                        new org.joml.Vector3f(1f, 0f, 0f),
                        new org.joml.Vector3f(1f, 0.9f, 0.8f),
                        0.93f, 0.97f, 16.0f, 2.4f,
                        isLocal,
                        false,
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
            FlashlightUniforms.addSpotlight(
                    new org.joml.Vector3f(30f, 0f, 0f),
                    new org.joml.Vector3f(0f, 0f, 1f),
                    new org.joml.Vector3f(0f, 1f, 0f),
                    new org.joml.Vector3f(1f, 0f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f),
                    0.93f, 0.97f, 16.0f, 2.4f, false, false, false);
            FlashlightUniforms.addSpotlight(
                    new org.joml.Vector3f(1f, 0f, 0f),
                    new org.joml.Vector3f(0f, 0f, 1f),
                    new org.joml.Vector3f(0f, 1f, 0f),
                    new org.joml.Vector3f(1f, 0f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f),
                    0.93f, 0.97f, 16.0f, 2.4f, true, false, false);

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
        assertEquals(2, VisionShadowMapRenderer.MAX_EXTRA_DIRTY_TILES_PER_FRAME);
        assertEquals(60, VisionShadowMapRenderer.TILE_CACHE_REFRESH_TICKS);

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
        // High FPS (>55 FPS, ema <= 18.2ms, tier 4): balanced 2 priority + 4 extra = 6 tiles/frame
        assertEquals(2, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(16.0f, 4));
        assertEquals(4, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(16.0f, 4));

        // Medium FPS (40-55 FPS, e.g. 20ms ~ 50 FPS, tier 4 or 2): 2 priority + 2 extra = 4 tiles/frame
        assertEquals(2, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(20.0f, 4));
        assertEquals(2, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(20.0f, 4));
        assertEquals(2, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(24.0f, 2));
        assertEquals(2, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(24.0f, 2));

        // Low FPS (<40 FPS, ema > 25ms or tier <= 1): tile 0 (local) + 2 extra = 3 tiles/frame
        assertEquals(1, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(28.0f, 4));
        assertEquals(2, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(28.0f, 4));
        assertEquals(1, VisionShadowMapRenderer.resolvePriorityTilesPerFrame(16.0f, 1));
        assertEquals(2, VisionShadowMapRenderer.resolveExtraDirtyTilesPerFrame(16.0f, 1));

        VisionShadowMapRenderer renderer = VisionShadowMapRenderer.INSTANCE;
        boolean[] allDirty = new boolean[16];
        java.util.Arrays.fill(allDirty, true);
        boolean[] outRender = new boolean[16];

        // High FPS: 2 priority tiles (0..1) ALWAYS refresh + 4 round-robin from 2..15 = 6 tiles/frame
        renderer.resetRoundRobinCursorForTest();
        boolean[] seenHighTail = new boolean[16];
        for (int frame = 0; frame < 4; frame++) {
            int rendered = renderer.selectDirtyTiles(16, allDirty, outRender, 2, 4);
            assertEquals(6, rendered, "Expected 2 priority + 4 round-robin tiles on frame " + frame);
            assertTrue(outRender[0], "Priority tile 0 must refresh every frame");
            assertTrue(outRender[1], "Priority tile 1 must refresh every frame");
            int tailCount = 0;
            for (int t = 2; t < 16; t++) {
                if (outRender[t]) {
                    seenHighTail[t] = true;
                    tailCount++;
                }
            }
            assertEquals(4, tailCount);
        }
        for (int t = 2; t < 16; t++) {
            assertTrue(seenHighTail[t], "Tail tile " + t + " was missed in high-FPS round-robin");
        }

        // Medium FPS: tiles 0..1 ALWAYS refresh + 2 round-robin from 2..15 = 4 tiles/frame
        renderer.resetRoundRobinCursorForTest();
        boolean[] seenMidTail = new boolean[16];
        for (int frame = 0; frame < 7; frame++) {
            int rendered = renderer.selectDirtyTiles(16, allDirty, outRender, 2, 2);
            assertEquals(4, rendered, "Expected 2 priority + 2 round-robin tiles on frame " + frame);
            assertTrue(outRender[0], "Priority tile 0 must refresh every frame");
            assertTrue(outRender[1], "Priority tile 1 must refresh every frame");
            int tailCount = 0;
            for (int t = 2; t < 16; t++) {
                if (outRender[t]) {
                    seenMidTail[t] = true;
                    tailCount++;
                }
            }
            assertEquals(2, tailCount);
        }
        for (int t = 2; t < 16; t++) {
            assertTrue(seenMidTail[t], "Tail tile " + t + " was missed in medium-FPS round-robin");
        }

        // Tile cache coherence: nearby moving light stays coherent, reassigned far light does not
        VisionShadowMapRenderer.TileCacheState cache = new VisionShadowMapRenderer.TileCacheState();
        cache.record(10.0, 64.0, 10.0, 0f, 0f, 1f, 18f, 0.85f, 100L);
        assertTrue(cache.isCoherentWith(10.5, 64.0, 10.2, 0.05f, 0f, 0.9987f));
        assertFalse(cache.isCoherentWith(25.0, 64.0, 10.0, 0f, 0f, 1f));
        assertFalse(cache.isCoherentWith(10.0, 64.0, 10.0, 0f, 0f, -1f));
    }

    @Test
    void exactConeAabbTighterThanSphereAndCentralizedAddCustomSpotCulls() {
        // Downward-pointing grid spotlight at (0, 10, 5) with range 16 and narrow 20-deg half-angle (~0.35 rad)
        // Old bounding sphere extended ~8.5m laterally (minZ ~ -3.5, leaking in front of camera at Z=0 looking -Z).
        // Exact cone AABB has baseRadius = 16 * tan(0.35) ~ 5.84 and Y strictly in [10 - 16 - 0.25, 10 + 0.25].
        Vec3 apex = new Vec3(0.0, 10.0, 5.0);
        Vec3 down = new Vec3(0.0, -1.0, 0.0);
        float range = 16.0f;
        float halfAngle = 0.25f; // ~14.3 deg -> baseRadius ~ 4.08m vs bounding sphere radius ~ 8.76m
        net.minecraft.world.phys.AABB exact = FlashlightVisibility.computeConeBounds(apex, down, range, halfAngle);
        double[] sphere = FlashlightVisibility.computeConeBoundingSphere(apex.x, apex.y, apex.z, down.x, down.y, down.z, range, halfAngle);

        // Exact AABB must NOT extend ~7-8m backward past Z=5 (stays around 5 - 4.08 - 0.25 = +0.67 > 0)
        assertTrue(exact.minZ > 0.5, "Downward cone behind camera should not leak across Z=0, got minZ=" + exact.minZ);
        assertTrue(sphere[2] - sphere[3] < -3.0, "Legacy sphere leaked far in front of Z=0");
        assertEquals(apex.y + 0.25, exact.maxY, 1e-4, "Top of downward cone must stay tight at apex + 0.25");
        assertEquals(apex.y - range - 0.25, exact.minY, 1e-4, "Bottom of downward cone must stay tight at base - 0.25");

        // Camera at origin looking toward -Z: downward cone at Z=+5 is behind camera and must be culled
        Matrix4f view = new Matrix4f().setLookAt(0f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f);
        Matrix4f proj = new Matrix4f().setPerspective((float) Math.toRadians(70.0), 16f / 9f, 0.05f, 128.0f);
        Frustum frustum = new Frustum(view, proj);
        frustum.prepare(0.0, 0.0, 0.0);

        assertFalse(FlashlightVisibility.isConeVisible(frustum, apex, down, range, halfAngle),
                "Downward cone 5m behind camera must be frustum-culled by exact cone AABB");

        // Centralized frustum culling in FlashlightUniforms.addCustomSpot
        FlashlightUniforms.clearCache();
        try {
            FlashlightVisibility.setActiveFrustum(frustum, 0.0, 0.0, 0.0);
            FlashlightUniforms.beginUpdate(null);

            float cosOuter = (float) Math.cos(halfAngle);
            float cosInner = (float) Math.cos(halfAngle * 0.5f);
            // Behind camera -> culled
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(0f, 10f, 5f),
                    new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f),
                    cosOuter, cosInner, 16f, 1.0f);
            assertEquals(0, FlashlightUniforms.getActiveCount(), "Behind-camera custom spot must be culled");

            // In front of camera -> kept
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(0f, 10f, -8f),
                    new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f),
                    cosOuter, cosInner, 16f, 1.0f);
            assertEquals(1, FlashlightUniforms.getActiveCount(), "In-front custom spot must be kept");

            // When activeFrustum == null (tests / headless), culling is bypassed
            FlashlightVisibility.setActiveFrustum(null);
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(0f, 10f, 50f),
                    new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f),
                    cosOuter, cosInner, 16f, 1.0f);
            assertEquals(2, FlashlightUniforms.getActiveCount(), "Null frustum must not cull custom spots");
        } finally {
            FlashlightVisibility.setActiveFrustum(null);
            FlashlightUniforms.clearCache();
        }
    }

    @Test
    void stickyShadowTileAssignmentPreservesTilesOnReorderAndReservesTile0ForLocal() {
        VisionShadowMapRenderer renderer = VisionShadowMapRenderer.INSTANCE;
        FlashlightUniforms.clearCache();
        for (int t = 0; t < VisionShadowMapRenderer.MAX_SHADOW_LIGHTS; t++) {
            renderer.getTileCacheForTest(t).invalidate();
        }
        try {
            double camX = 100.0, camY = 64.0, camZ = 100.0;
            // Frame 1: two stationary lights A at (105,64,100) and B at (115,64,100)
            FlashlightUniforms.beginUpdate(null);
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(5f, 0f, 0f), new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f), 0.85f, 0.92f, 16f, 1.0f);
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(15f, 0f, 0f), new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f), 0.85f, 0.92f, 16f, 1.0f);

            int[] candsFrame1 = {0, 1};
            int[] tilesFrame1 = new int[16];
            renderer.assignStickyTiles(2, candsFrame1, 16, camX, camY, camZ, tilesFrame1);
            int tileA = tilesFrame1[0];
            int tileB = tilesFrame1[1];
            assertNotEquals(tileA, tileB);

            // Record both tiles in cache as rendered on tick 100
            renderer.getTileCacheForTest(tileA).record(105.0, 64.0, 100.0, 0f, -1f, 0f, 18f, 0.85f, 100L);
            renderer.getTileCacheForTest(tileB).record(115.0, 64.0, 100.0, 0f, -1f, 0f, 18f, 0.85f, 100L);

            // Frame 2: player walks to camX=112 so Light B (115) is now closer than Light A (105) -> reordered [B, A]
            double camX2 = 112.0;
            FlashlightUniforms.beginUpdate(null);
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(3f, 0f, 0f), new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f), 0.85f, 0.92f, 16f, 1.0f); // Light B (world 115)
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(-7f, 0f, 0f), new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f), 0.85f, 0.92f, 16f, 1.0f); // Light A (world 105)

            int[] candsFrame2 = {0, 1};
            int[] tilesFrame2 = new int[16];
            renderer.assignStickyTiles(2, candsFrame2, 16, camX2, camY, camZ, tilesFrame2);
            assertEquals(tileB, tilesFrame2[0], "Reordered Light B must keep its sticky tile");
            assertEquals(tileA, tilesFrame2[1], "Reordered Light A must keep its sticky tile");

            // Neither cached tile needs an update 5 ticks later
            assertFalse(renderer.getTileCacheForTest(tileB).needsUpdate(
                    115.0, 64.0, 100.0, 0f, -1f, 0f, 18f, 0.85f, 105L, VisionShadowMapRenderer.TILE_CACHE_REFRESH_TICKS));
            assertFalse(renderer.getTileCacheForTest(tileA).needsUpdate(
                    105.0, 64.0, 100.0, 0f, -1f, 0f, 18f, 0.85f, 105L, VisionShadowMapRenderer.TILE_CACHE_REFRESH_TICKS));

            // Frame 3: local player turns on flashlight -> always claims tile 0 while Light B keeps tileB
            FlashlightUniforms.beginUpdate(null);
            FlashlightUniforms.addSpotlight(
                    new org.joml.Vector3f(0f, 0f, 0f), new org.joml.Vector3f(0f, 0f, -1f),
                    new org.joml.Vector3f(0f, 1f, 0f), new org.joml.Vector3f(1f, 0f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f), 0.93f, 0.97f, 16f, 2.4f,
                    true, false, false); // local player
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(3f, 0f, 0f), new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f), 0.85f, 0.92f, 16f, 1.0f); // Light B
            FlashlightUniforms.addCustomSpot(
                    new org.joml.Vector3f(-7f, 0f, 0f), new org.joml.Vector3f(0f, -1f, 0f),
                    new org.joml.Vector3f(1f, 1f, 1f), 0.85f, 0.92f, 16f, 1.0f); // Light A

            int[] candsFrame3 = {0, 1, 2};
            int[] tilesFrame3 = new int[16];
            renderer.assignStickyTiles(3, candsFrame3, 16, camX2, camY, camZ, tilesFrame3);
            assertEquals(0, tilesFrame3[0], "Local player flashlight must always reserve tile 0");
            assertEquals(tileB, tilesFrame3[1], "Light B must keep its sticky tile when local light turns on");
            assertTrue(tilesFrame3[2] >= 1 && tilesFrame3[2] != tileB,
                    "Displaced Light A must move cleanly to a free tile");
        } finally {
            for (int t = 0; t < VisionShadowMapRenderer.MAX_SHADOW_LIGHTS; t++) {
                renderer.getTileCacheForTest(t).invalidate();
            }
            FlashlightUniforms.clearCache();
        }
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

            FlashlightUniforms.addSpotlight(
                    new org.joml.Vector3f(0f, 0f, 0f),
                    swayedDir,
                    staleCamUp,
                    staleCamRight,
                    new org.joml.Vector3f(1f, 0.95f, 0.85f),
                    0.93f, 0.97f, 52.0f, 2.4f,
                    true, false, false);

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

    @Test
    void emitVehicleBeamSupportsLongWideSingleSpotlightWithoutClipping() {
        FlashlightUniforms.clearCache();
        FlashlightVisibility.setActiveFrustum(null);
        try {
            FlashlightUniforms.beginUpdate(null);

            dev.itsrealperson.vision_core.api.VisionCoreClientAPI.emitVehicleBeam(
                    new Vec3(0.0, 1.0, -5.0),
                    new Vec3(0.0, -0.1, -1.0),
                    52.0f,
                    48.0f,
                    1.0f, 0.95f, 0.85f,
                    1.45f
            );

            assertEquals(1, FlashlightUniforms.getActiveCount(), "Single vehicle beam should occupy exactly 1 spotlight slot");
            assertEquals(52.0f, FlashlightUniforms.getPhysRange(0), 1e-4f, "Long vehicle range (52m) must not be clipped");
            assertEquals(52.0f, FlashlightUniforms.getCenterRange(0), 1e-4f, "Center range (52m) must not be clipped");

            float expectedCosOuter = (float) Math.cos(Math.toRadians(48.0));
            float expectedCosInner = (float) Math.cos(Math.toRadians(48.0 * 0.55));
            assertEquals(expectedCosOuter, FlashlightUniforms.getCosOuter(0), 1e-4f, "Wide outer angle (48 deg) must not be clipped");
            assertEquals(expectedCosInner, FlashlightUniforms.getCosInner(0), 1e-4f, "Inner hotspot angle must match 55% of outer angle");
            assertTrue(FlashlightUniforms.getCosInner(0) > FlashlightUniforms.getCosOuter(0), "cosInner must exceed cosOuter");
            assertEquals(1.0f, FlashlightUniforms.getColorR(0), 1e-5f);
            assertEquals(0.95f, FlashlightUniforms.getColorG(0), 1e-5f);
            assertEquals(0.85f, FlashlightUniforms.getColorB(0), 1e-5f);
            assertEquals(1.45f, FlashlightUniforms.getIntensity(0), 1e-5f);

            // Shadow frustum must cover full 52m range (+2m margin) and keep FOV <= 135 deg
            float shadowFar = VisionShadowMapRenderer.computeShadowFarPlane(
                    FlashlightUniforms.getCosOuter(0), FlashlightUniforms.getPhysRange(0));
            assertEquals(54.0f, shadowFar, 1e-4f);
            float shadowFovDeg = (float) Math.toDegrees(VisionShadowMapRenderer.computeShadowFovRad(FlashlightUniforms.getCosOuter(0)));
            assertTrue(shadowFovDeg >= 96.0f && shadowFovDeg <= 135.0f,
                    "Shadow FOV for 48-deg wide beam should cover cone without exceeding 135 deg, got " + shadowFovDeg);

            // Verify safe upper clamps (range -> 64m, outerDegrees -> 65 deg => cosOuter >= 0.42, shadow FOV <= 135 deg)
            dev.itsrealperson.vision_core.api.VisionCoreClientAPI.emitVehicleBeam(
                    new Vec3(2.0, 1.0, -6.0),
                    new Vec3(0.0, 0.0, -1.0),
                    120.0f,
                    85.0f,
                    1.0f, 1.0f, 1.0f,
                    1.2f
            );
            assertEquals(2, FlashlightUniforms.getActiveCount());
            assertEquals(64.0f, FlashlightUniforms.getPhysRange(1), 1e-4f);
            assertTrue(FlashlightUniforms.getCosOuter(1) >= 0.42f, "cosOuter must stay >= 0.42");
            float maxShadowFovDeg = (float) Math.toDegrees(VisionShadowMapRenderer.computeShadowFovRad(FlashlightUniforms.getCosOuter(1)));
            assertTrue(maxShadowFovDeg <= 135.01f, "Shadow FOV must never exceed 135 deg, got " + maxShadowFovDeg);
        } finally {
            FlashlightUniforms.clearCache();
        }
    }

    @Test
    void depthOnlyEntityBufferEmitsOnlyCompleteQuadsAndFiltersOverlays() {
        com.mojang.blaze3d.vertex.BufferBuilder bb = new com.mojang.blaze3d.vertex.BufferBuilder(256);
        bb.begin(com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION);
        VisionShadowMapRenderer.DepthOnlyEntityBuffer buf = new VisionShadowMapRenderer.DepthOnlyEntityBuffer(bb);

        // Emit 1 complete quad (4 vertices) + 2 dangling vertices (incomplete quad)
        buf.vertex(0, 0, 0).color(255, 255, 255, 255).uv(0, 0).overlayCoords(0, 0).uv2(0, 0).normal(0, 1, 0).endVertex();
        buf.vertex(1, 0, 0).endVertex();
        buf.vertex(1, 1, 0).endVertex();
        buf.vertex(0, 1, 0).endVertex();
        assertEquals(1, buf.getEmittedQuads(), "Complete 4-vertex quad must be emitted");

        buf.vertex(2, 0, 0).endVertex();
        buf.vertex(3, 0, 0).endVertex();
        assertEquals(1, buf.getEmittedQuads(), "Incomplete quad must not be emitted");

        buf.resetQuad();
        assertEquals(1, buf.getEmittedQuads());

        // High texture units (>= 12) exceed Vanilla MC's 12-slot GlStateManager.TEXTURES array
        assertTrue(FlashlightUniforms.COOKIE_TEX_UNIT >= 12);
        assertTrue(FlashlightUniforms.LIGHT_DATA_TEX_UNIT >= 12);
        assertTrue(VisionShadowMapRenderer.SHADOW_TEX_UNIT >= 12);

        com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer rendered = bb.endOrDiscardIfEmpty();
        assertNotNull(rendered, "BufferBuilder should contain the 1 emitted quad");
        assertEquals(4, rendered.drawState().vertexCount(), "Exactly 4 vertices (1 quad) must be in the buffer");
        rendered.release();
    }
}
