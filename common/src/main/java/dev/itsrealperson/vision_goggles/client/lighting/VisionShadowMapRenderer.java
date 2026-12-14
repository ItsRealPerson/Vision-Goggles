package dev.itsrealperson.vision_goggles.client.lighting;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import dev.itsrealperson.vision_goggles.client.IrisCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

/**
 * Real-time 4x4 shadow map atlas renderer (2048x2048 = up to 16 closest active flashlights, 512x512 per tile,
 * with automatic fallback to 1024x1024 / 256x256 when {@code GL_MAX_TEXTURE_SIZE < 2048}).
 * Uses ReflectiveSodiumShadowBackend when Sodium/Embeddium/Rubidium/Xenon is available, falling back
 * to VanillaTerrainShadowBackend, plus entity depth silhouettes and staggered round-robin tile refresh.
 */
public final class VisionShadowMapRenderer {
    public static final VisionShadowMapRenderer INSTANCE = new VisionShadowMapRenderer();
    public static final int MAX_SHADOW_LIGHTS = 16;
    public static final int GRID_SIZE = 4;
    public static final int TILE_SIZE = 512;
    public static final int ATLAS_SIZE = GRID_SIZE * TILE_SIZE; // 2048
    public static final int FALLBACK_TILE_SIZE = 256;
    public static final int FALLBACK_ATLAS_SIZE = GRID_SIZE * FALLBACK_TILE_SIZE; // 1024
    public static final int MAX_EXTRA_DIRTY_TILES_PER_FRAME = 2;
    /** Frame-time EMA threshold (~55 FPS) below which high-FPS balanced tile budget applies (2 priority + 4 extra = 6). */
    public static final float HIGH_FPS_FRAME_MS = 18.2f;
    public static final int HIGH_FPS_PRIORITY_TILES = 2;
    public static final int HIGH_FPS_EXTRA_DIRTY_TILES = 4;
    /** Frame-time EMA threshold (~40 FPS) below which medium-FPS balanced tile budget applies (2 priority + 2 extra = 4). */
    public static final float MID_FPS_FRAME_MS = 25.0f;
    public static final int MID_FPS_PRIORITY_TILES = 2;
    public static final int MID_FPS_EXTRA_DIRTY_TILES = 2;
    /** Squared world-space distance threshold (0.5 blocks) for sticky tile matching across frames. */
    public static final double STICKY_MATCH_DIST_SQ = 0.25;
    public static final int SHADOW_TEX_UNIT = 13;
    public static final float SHADOW_NEAR_PLANE = 0.12f;
    public static final float POLYGON_OFFSET_FACTOR = 0.75f;
    public static final float POLYGON_OFFSET_UNITS = 1.25f;
    public static final int SHADOW_TEX_FILTER = GL11.GL_LINEAR;
    public static final int SHADOW_COMPARE_MODE = GL30.GL_COMPARE_REF_TO_TEXTURE;
    public static final int SHADOW_COMPARE_FUNC = GL11.GL_LEQUAL;

    public static boolean enabled = true;
    public boolean active = false;
    public volatile boolean renderingShadowPass = false;
    public int shadowCount = 0;

    public final int[] shadowLightIndices = new int[MAX_SHADOW_LIGHTS];
    public final Matrix4f[] lightVP = new Matrix4f[MAX_SHADOW_LIGHTS];

    private int activeTileSize = TILE_SIZE;
    private int activeAtlasSize = ATLAS_SIZE;
    private int roundRobinCursor = 1;

    private int fboId = 0;
    private int depthTexId = 0;
    private int dummyShadowTexId = 0;
    private boolean fboFailed = false;

    private final VanillaTerrainShadowBackend vanillaBackend = new VanillaTerrainShadowBackend();
    private final ReflectiveSodiumShadowBackend sodiumBackend = new ReflectiveSodiumShadowBackend();
    private MultiBufferSource.BufferSource entityShadowBuffers;

    public static final int TILE_CACHE_REFRESH_TICKS = 60;

    /**
     * Per-tile temporal cache state so stationary lights reuse their already-rendered
     * 512x512 depth tile until they move/rotate or the periodic refresh interval expires.
     */
    static final class TileCacheState {
        boolean valid = false;
        double wx, wy, wz;
        float dx, dy, dz;
        float range;
        float cosOuter;
        long lastRenderTick;

        boolean needsUpdate(double wx, double wy, double wz,
                            float dx, float dy, float dz,
                            float range, float cosOuter,
                            long currentTick, int refreshIntervalTicks) {
            if (!valid) return true;
            if (currentTick - lastRenderTick >= refreshIntervalTicks || currentTick < lastRenderTick) {
                return true;
            }
            double ox = wx - this.wx;
            double oy = wy - this.wy;
            double oz = wz - this.wz;
            if (ox * ox + oy * oy + oz * oz >= 1.0e-6) return true;
            float dot = dx * this.dx + dy * this.dy + dz * this.dz;
            if (dot <= 0.999998f) return true;
            if (Math.abs(range - this.range) > 0.01f) return true;
            if (Math.abs(cosOuter - this.cosOuter) > 0.001f) return true;
            return false;
        }

        void record(double wx, double wy, double wz,
                    float dx, float dy, float dz,
                    float range, float cosOuter,
                    long currentTick) {
            this.valid = true;
            this.wx = wx;
            this.wy = wy;
            this.wz = wz;
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
            this.range = range;
            this.cosOuter = cosOuter;
            this.lastRenderTick = currentTick;
        }

        void invalidate() {
            this.valid = false;
        }

        boolean isCoherentWith(double wx, double wy, double wz, float dx, float dy, float dz) {
            if (!valid) return false;
            double ox = wx - this.wx;
            double oy = wy - this.wy;
            double oz = wz - this.wz;
            if (ox * ox + oy * oy + oz * oz > 4.0) return false;
            float dot = dx * this.dx + dy * this.dy + dz * this.dz;
            return dot >= 0.85f;
        }

        boolean invalidateIfNearSection(int secX, int secY, int secZ) {
            if (!valid) return false;
            double cx = (secX << 4) + 8.0;
            double cy = (secY << 4) + 8.0;
            double cz = (secZ << 4) + 8.0;
            double ox = this.wx - cx;
            double oy = this.wy - cy;
            double oz = this.wz - cz;
            double maxDist = this.range + 20.0;
            if (ox * ox + oy * oy + oz * oz <= maxDist * maxDist) {
                this.valid = false;
                return true;
            }
            return false;
        }
    }

    private final TileCacheState[] tileCache = new TileCacheState[MAX_SHADOW_LIGHTS];

    // Lightweight unit-cube VAO/VBO for entity AABB shadow silhouettes
    private int boxVao = 0;
    private int boxVbo = 0;
    private int boxProg = 0;
    private int uBoxLightVP = -1;
    private int uBoxMin = -1;
    private int uBoxMax = -1;
    private boolean boxInitFailed = false;

    private static final float[] WHITE_BORDER = new float[]{1.0f, 1.0f, 1.0f, 1.0f};

    private static final String BOX_VERT =
            "#version 150\n" +
            "in vec3 Position;\n" +
            "uniform mat4 u_LightVP;\n" +
            "uniform vec3 u_BoxMin;\n" +
            "uniform vec3 u_BoxMax;\n" +
            "void main() {\n" +
            "    vec3 p = mix(u_BoxMin, u_BoxMax, Position);\n" +
            "    gl_Position = u_LightVP * vec4(p, 1.0);\n" +
            "}\n";

    private static final String BOX_FRAG =
            "#version 150\n" +
            "void main() {\n" +
            "}\n";

    // Unit cube [0,1]^3 (36 vertices, 12 triangles)
    private static final float[] UNIT_CUBE_VERTS = {
            // -Z
            0,0,0, 1,1,0, 1,0,0,  0,0,0, 0,1,0, 1,1,0,
            // +Z
            0,0,1, 1,0,1, 1,1,1,  0,0,1, 1,1,1, 0,1,1,
            // -X
            0,0,0, 0,0,1, 0,1,1,  0,0,0, 0,1,1, 0,1,0,
            // +X
            1,0,0, 1,1,1, 1,0,1,  1,0,0, 1,1,0, 1,1,1,
            // -Y
            0,0,0, 1,0,0, 1,0,1,  0,0,0, 1,0,1, 0,0,1,
            // +Y
            0,1,0, 1,1,1, 1,1,0,  0,1,0, 0,1,1, 1,1,1
    };

    private final Matrix4f scratchProj = new Matrix4f();
    private final Matrix4f scratchView = new Matrix4f();
    private final Matrix4f scratchViewAtLight = new Matrix4f();
    private final Matrix4f scratchVP = new Matrix4f();
    private final float[] vpBuf = new float[16];
    private final Vector3f scratchDir = new Vector3f();
    private final Vector3f scratchUp = new Vector3f();
    private final int[] selectedIdx = new int[MAX_SHADOW_LIGHTS];
    private final float[] selectedDistSq = new float[MAX_SHADOW_LIGHTS];
    private final int[] candToTile = new int[MAX_SHADOW_LIGHTS];
    private final boolean[] tileUsed = new boolean[MAX_SHADOW_LIGHTS];
    private final boolean[] tileDirty = new boolean[MAX_SHADOW_LIGHTS];
    private final boolean[] tileShouldRender = new boolean[MAX_SHADOW_LIGHTS];
    private final int[] viewportBuf = new int[4];

    private VisionShadowMapRenderer() {
        for (int i = 0; i < MAX_SHADOW_LIGHTS; i++) {
            lightVP[i] = new Matrix4f();
            shadowLightIndices[i] = -1;
            tileCache[i] = new TileCacheState();
        }
    }

    public static void renderShadowPass(LevelRenderer lr, double camX, double camY, double camZ) {
        INSTANCE.doRenderShadowPass(lr, camX, camY, camZ);
    }

    /**
     * Invalidates any cached shadow tile whose light position is within {@code range + 20} blocks
     * of the modified chunk section center. Runs in O(MAX_SHADOW_LIGHTS) = O(4) with zero steady-state cost.
     */
    public static void invalidateCacheNearSection(int secX, int secY, int secZ) {
        INSTANCE.invalidateTilesNearSection(secX, secY, secZ);
    }

    void invalidateTilesNearSection(int secX, int secY, int secZ) {
        for (int i = 0; i < MAX_SHADOW_LIGHTS; i++) {
            tileCache[i].invalidateIfNearSection(secX, secY, secZ);
        }
    }

    TileCacheState getTileCacheForTest(int index) {
        return tileCache[index];
    }

    public int getActiveTileSize() {
        return activeTileSize;
    }

    public int getActiveAtlasSize() {
        return activeAtlasSize;
    }

    static int resolveTileSizeForGpuLimit(int maxTextureSize) {
        return (maxTextureSize > 0 && maxTextureSize < ATLAS_SIZE) ? FALLBACK_TILE_SIZE : TILE_SIZE;
    }

    void resetRoundRobinCursorForTest() {
        roundRobinCursor = 1;
    }

    static int resolvePriorityTilesPerFrame(float emaFrameTimeMs, int qualityTier) {
        if (qualityTier >= 4 && emaFrameTimeMs <= HIGH_FPS_FRAME_MS) {
            return HIGH_FPS_PRIORITY_TILES;
        }
        if (qualityTier >= 2 && emaFrameTimeMs <= MID_FPS_FRAME_MS) {
            return MID_FPS_PRIORITY_TILES;
        }
        return 1;
    }

    static int resolveExtraDirtyTilesPerFrame(float emaFrameTimeMs, int qualityTier) {
        if (qualityTier >= 4 && emaFrameTimeMs <= HIGH_FPS_FRAME_MS) {
            return HIGH_FPS_EXTRA_DIRTY_TILES;
        }
        if (qualityTier >= 2 && emaFrameTimeMs <= MID_FPS_FRAME_MS) {
            return MID_FPS_EXTRA_DIRTY_TILES;
        }
        return MAX_EXTRA_DIRTY_TILES_PER_FRAME;
    }

    /**
     * Assigns each candidate light (sorted closest-first, local player first) to a persistent
     * atlas tile in {@code 0..limit-1}. Lights matching an existing cached tile within
     * {@link #STICKY_MATCH_DIST_SQ} retain their exact tile index (avoiding chain invalidations
     * when camera movement reorders lights); tile 0 is always reserved for the local player's
     * primary flashlight if present. Only genuinely new lights take free or evicted tiles.
     */
    void assignStickyTiles(int candCount, int[] candidates, int budget,
                           double camX, double camY, double camZ,
                           int[] outCandToTile) {
        int limit = Math.max(1, Math.min(budget, MAX_SHADOW_LIGHTS));
        int count = Math.max(0, Math.min(candCount, limit));
        for (int t = 0; t < MAX_SHADOW_LIGHTS; t++) {
            tileUsed[t] = false;
        }
        for (int r = 0; r < count; r++) {
            outCandToTile[r] = -1;
        }
        if (count == 0) {
            return;
        }

        // Pass 1: Reserve tile 0 for the local player's primary flashlight if present
        for (int r = 0; r < count; r++) {
            if (FlashlightUniforms.isLocal(candidates[r])) {
                outCandToTile[r] = 0;
                tileUsed[0] = true;
                break;
            }
        }

        // Pass 2: Sticky match remaining candidates to previously cached tiles by world position (distSq < 0.25)
        for (int r = 0; r < count; r++) {
            if (outCandToTile[r] != -1) continue;
            int lightIdx = candidates[r];
            double wx = camX + FlashlightUniforms.getPosX(lightIdx);
            double wy = camY + FlashlightUniforms.getPosY(lightIdx);
            double wz = camZ + FlashlightUniforms.getPosZ(lightIdx);
            float dx = FlashlightUniforms.getDirX(lightIdx);
            float dy = FlashlightUniforms.getDirY(lightIdx);
            float dz = FlashlightUniforms.getDirZ(lightIdx);

            int bestTile = -1;
            double bestDistSq = STICKY_MATCH_DIST_SQ;
            float bestDot = -2.0f;
            for (int t = 0; t < limit; t++) {
                if (tileUsed[t]) continue;
                TileCacheState c = tileCache[t];
                if (!c.valid) continue;
                double ox = wx - c.wx;
                double oy = wy - c.wy;
                double oz = wz - c.wz;
                double distSq = ox * ox + oy * oy + oz * oz;
                if (distSq < STICKY_MATCH_DIST_SQ) {
                    float dot = dx * c.dx + dy * c.dy + dz * c.dz;
                    if (bestTile == -1
                            || distSq < bestDistSq - 1.0e-5
                            || (Math.abs(distSq - bestDistSq) <= 1.0e-5 && dot > bestDot)) {
                        bestTile = t;
                        bestDistSq = distSq;
                        bestDot = dot;
                    }
                }
            }
            if (bestTile != -1) {
                outCandToTile[r] = bestTile;
                tileUsed[bestTile] = true;
            }
        }

        // Pass 3: Assign remaining (new) candidates to free (invalid) tiles first, then evict oldest unused tile
        for (int r = 0; r < count; r++) {
            if (outCandToTile[r] != -1) continue;
            int chosen = -1;
            for (int t = 0; t < limit; t++) {
                if (!tileUsed[t] && !tileCache[t].valid) {
                    chosen = t;
                    break;
                }
            }
            if (chosen == -1) {
                long oldestTick = Long.MAX_VALUE;
                for (int t = 0; t < limit; t++) {
                    if (!tileUsed[t] && tileCache[t].lastRenderTick < oldestTick) {
                        oldestTick = tileCache[t].lastRenderTick;
                        chosen = t;
                    }
                }
            }
            if (chosen == -1) {
                for (int t = 0; t < limit; t++) {
                    if (!tileUsed[t]) {
                        chosen = t;
                        break;
                    }
                }
            }
            outCandToTile[r] = chosen;
            if (chosen != -1) {
                tileUsed[chosen] = true;
            }
        }
    }

    /**
     * Staggered round-robin anti-stutter tile selector (tile 0 priority + {@code maxExtraDirty} round-robin).
     */
    int selectDirtyTiles(int count, boolean[] dirtyFlags, boolean[] outRender, int maxExtraDirty) {
        return selectDirtyTiles(count, dirtyFlags, outRender, 1, maxExtraDirty);
    }

    /**
     * Dynamic priority + staggered round-robin tile selector:
     * Tiles {@code 0..priorityTiles-1} (sorted closest to local player/camera) ALWAYS update immediately
     * when dirty; remaining dirty tiles in {@code priorityTiles..count-1} are capped at
     * {@code maxExtraDirty} per frame starting at {@link #roundRobinCursor}.
     */
    int selectDirtyTiles(int count, boolean[] dirtyFlags, boolean[] outRender, int priorityTiles, int maxExtraDirty) {
        int rendered = 0;
        for (int i = 0; i < count; i++) {
            outRender[i] = false;
        }
        if (count <= 0) return 0;

        int priorityCount = Math.max(1, Math.min(priorityTiles, count));
        for (int i = 0; i < priorityCount; i++) {
            if (dirtyFlags[i]) {
                outRender[i] = true;
                rendered++;
            }
        }

        int extraSlots = count - priorityCount;
        if (extraSlots <= 0 || maxExtraDirty <= 0) {
            return rendered;
        }

        int startOffset = Math.floorMod(roundRobinCursor - priorityCount, extraSlots);
        int extraRendered = 0;
        int lastOffset = startOffset;
        for (int step = 0; step < extraSlots; step++) {
            int offset = (startOffset + step) % extraSlots;
            int tile = priorityCount + offset;
            lastOffset = offset;
            if (dirtyFlags[tile] && extraRendered < maxExtraDirty) {
                outRender[tile] = true;
                extraRendered++;
                rendered++;
                if (extraRendered >= maxExtraDirty) {
                    break;
                }
            }
        }
        roundRobinCursor = priorityCount + ((lastOffset + 1) % extraSlots);
        return rendered;
    }

    public void doRenderShadowPass(LevelRenderer lr, double camX, double camY, double camZ) {
        if (!enabled || lr == null || fboFailed) {
            active = false;
            shadowCount = 0;
            return;
        }
        if (!RenderSystem.isOnRenderThread()) {
            active = false;
            shadowCount = 0;
            return;
        }
        if (IrisCompat.isShaderPackInUse() || VisionGogglesClientAPI.isFlashlightRenderingSuppressed()) {
            active = false;
            shadowCount = 0;
            return;
        }
        FlashlightUniforms.resetShadowTiles();
        if (FlashlightUniforms.getActiveCount() <= 0) {
            active = false;
            shadowCount = 0;
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        int dynamicBudget = Math.max(1, Math.min(FlashlightVisibility.maxShadowLights, MAX_SHADOW_LIGHTS));
        int count = selectClosestLights(dynamicBudget);
        if (count <= 0) {
            active = false;
            shadowCount = 0;
            return;
        }

        if (!ensureDepthFbo()) {
            active = false;
            shadowCount = 0;
            return;
        }

        RenderTarget mainTarget = mc.getMainRenderTarget();
        if (mainTarget == null) {
            active = false;
            shadowCount = 0;
            return;
        }

        // Guard: if rendering into a secondary FBO (e.g. CCTV monitor sub-pass), skip shadow pass
        // to avoid GPU waste and corrupting the secondary FBO/viewport/matrices.
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        if (prevDrawFbo != mainTarget.frameBufferId) {
            return;
        }

        // Save OpenGL & GlStateManager state (including texture units 0, 1, 2 to prevent Blaze3D/Oculus desync)
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewportBuf);
        int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        int prevTex1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(GL13.GL_TEXTURE2);
        int prevTex2 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(prevActiveTex);

        boolean prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int prevDepthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        boolean prevPolyOffset = GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL);
        boolean prevCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        int prevCullMode = GL11.glGetInteger(GL11.GL_CULL_FACE_MODE);
        boolean prevScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);

        TerrainShadowBackend backend = sodiumBackend.isAvailable() ? sodiumBackend : vanillaBackend;
        long currentTick = (mc.level != null) ? mc.level.getGameTime() : 0L;

        this.active = false;
        this.shadowCount = 0;
        this.renderingShadowPass = true;

        try {
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
            GlStateManager._viewport(0, 0, activeAtlasSize, activeAtlasSize);
            GlStateManager._colorMask(false, false, false, false);
            GlStateManager._enableDepthTest();
            GlStateManager._depthMask(true);
            GlStateManager._depthFunc(GL11.GL_LEQUAL);
            GlStateManager._disableCull();
            GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GL11.glPolygonOffset(POLYGON_OFFSET_FACTOR, POLYGON_OFFSET_UNITS);

            // Assign persistent sticky tiles so walking past stationary lights never triggers chain invalidations
            assignStickyTiles(count, selectedIdx, dynamicBudget, camX, camY, camZ, candToTile);

            // Evaluate which assigned tiles are dirty (in closest-first candidate rank order),
            // then scale dirty-tile refresh budget dynamically with FPS
            for (int rank = 0; rank < count; rank++) {
                int tile = candToTile[rank];
                tileDirty[rank] = (tile >= 0) && isTileDirty(mc, tile, selectedIdx[rank], camX, camY, camZ, currentTick);
            }
            float emaMs = FlashlightVisibility.getEmaFrameTimeMs();
            int qualityTier = FlashlightVisibility.getQualityTier();
            int priorityTiles = resolvePriorityTilesPerFrame(emaMs, qualityTier);
            int extraDirtyTiles = resolveExtraDirtyTilesPerFrame(emaMs, qualityTier);
            selectDirtyTiles(count, tileDirty, tileShouldRender, priorityTiles, extraDirtyTiles);

            for (int rank = 0; rank < count; rank++) {
                int tile = candToTile[rank];
                if (tile < 0) continue;
                int lightIdx = selectedIdx[rank];
                renderOneTile(mc, backend, tile, lightIdx, tileShouldRender[rank], camX, camY, camZ, currentTick);
            }
            for (int tile = 0; tile < MAX_SHADOW_LIGHTS; tile++) {
                if (!tileUsed[tile]) {
                    shadowLightIndices[tile] = -1;
                    if (tile >= dynamicBudget) {
                        tileCache[tile].invalidate();
                    }
                }
            }

            this.shadowCount = count;
            this.active = true;
        } catch (Throwable t) {
            Vision_goggles.LOGGER.debug("[Vision Goggles] Shadow pass error: {}", t.getMessage());
            this.active = false;
            this.shadowCount = 0;
        } finally {
            this.renderingShadowPass = false;
            // Restore 100% of OpenGL + Blaze3D GlStateManager state
            if (prevScissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            else GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
            if (prevPolyOffset) GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GlStateManager._colorMask(true, true, true, true);
            if (prevDepthTest) GlStateManager._enableDepthTest();
            else GlStateManager._disableDepthTest();
            GlStateManager._depthMask(prevDepthMask);
            GlStateManager._depthFunc(prevDepthFunc);
            if (prevCull) GlStateManager._enableCull();
            else GlStateManager._disableCull();
            GL11.glCullFace(prevCullMode);
            GlStateManager._glBindVertexArray(prevVao);
            GlStateManager._glUseProgram(prevProg);

            // Restore texture units 2, 1, 0 via GlStateManager so Blaze3D & Oculus caches stay 100% in sync
            GlStateManager._activeTexture(GL13.GL_TEXTURE2);
            GlStateManager._bindTexture(prevTex2);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(prevTex1);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(prevTex0);
            GlStateManager._activeTexture(prevActiveTex);

            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GlStateManager._viewport(viewportBuf[0], viewportBuf[1], viewportBuf[2], viewportBuf[3]);
        }
    }

    /**
     * Returns the shadow frustum far plane covering the full physical range of the flashlight cone.
     * Never shrinks to the center raycast hit distance (r0), because a close occluder (e.g. a platform
     * right under the player's feet) would otherwise leave distant geometry behind it with proj.z >= 1.0.
     */
    static float computeShadowFarPlane(float cosOuter) {
        float physRange = (cosOuter > 0.90f) ? 32.0f : ((cosOuter > 0.50f) ? 16.0f : 8.0f);
        return physRange + 2.0f;
    }

    /**
     * Returns the shadow frustum far plane covering the full physical range of either standard
     * flashlights or long-range custom/vehicle spotlights (up to 64m + 2m margin = 66m).
     */
    static float computeShadowFarPlane(float cosOuter, float lightPhysRange) {
        float baseFar = computeShadowFarPlane(cosOuter);
        if (Float.isFinite(lightPhysRange) && lightPhysRange > 0.0f) {
            return Math.max(baseFar, Math.min(66.0f, lightPhysRange + 2.0f));
        }
        return baseFar;
    }

    /**
     * Computes the perspective shadow frustum FOV in radians for a spotlight with outer cosine
     * {@code cosOuter}, capped safely at {@code 135°} so wide vehicle beams (up to 65° half-angle)
     * cast undistorted shadows without clipping cone edges.
     */
    static float computeShadowFovRad(float cosOuter) {
        float clampedCos = Math.max(0.15f, Math.min(0.995f, cosOuter));
        float halfAngle = (float) Math.acos(clampedCos);
        return Math.max((float) Math.toRadians(22.0), Math.min((float) Math.toRadians(135.0), halfAngle * 2.15f));
    }

    /**
     * Builds a finite lookAt view matrix for a flashlight, switching the up vector when aiming
     * nearly straight up or down (|dy| > 0.96) so cross(dir, up) never degenerates to NaN.
     */
    static Matrix4f buildLightViewMatrix(float px, float py, float pz,
                                         float dx, float dy, float dz,
                                         Matrix4f out) {
        float upX = 0.0f;
        float upY = 1.0f;
        float upZ = 0.0f;
        if (Math.abs(dy) > 0.96f) {
            upY = 0.0f;
            upZ = 1.0f;
        }
        return out.setLookAt(px, py, pz, px + dx, py + dy, pz + dz, upX, upY, upZ);
    }

    private boolean isTileDirty(Minecraft mc, int tile, int lightIdx,
                                double camX, double camY, double camZ, long currentTick) {
        float px = FlashlightUniforms.getPosX(lightIdx);
        float py = FlashlightUniforms.getPosY(lightIdx);
        float pz = FlashlightUniforms.getPosZ(lightIdx);

        float dx = FlashlightUniforms.getDirX(lightIdx);
        float dy = FlashlightUniforms.getDirY(lightIdx);
        float dz = FlashlightUniforms.getDirZ(lightIdx);

        scratchDir.set(dx, dy, dz);
        if (scratchDir.lengthSquared() < 1e-6f) {
            scratchDir.set(0, 0, 1);
        } else {
            scratchDir.normalize();
        }

        float cosOuter = Math.max(0.15f, Math.min(0.995f, FlashlightUniforms.getCosOuter(lightIdx)));
        float far = Math.max(4.0f, computeShadowFarPlane(cosOuter, FlashlightUniforms.getPhysRange(lightIdx)));
        double wx = camX + px;
        double wy = camY + py;
        double wz = camZ + pz;

        TileCacheState cache = tileCache[tile];
        if (cache.needsUpdate(wx, wy, wz, scratchDir.x, scratchDir.y, scratchDir.z, far, cosOuter, currentTick, TILE_CACHE_REFRESH_TICKS)) {
            return true;
        }
        return hasMovingEntityInCone(mc, cache.wx, cache.wy, cache.wz, cache.dx, cache.dy, cache.dz, cache.range, cache.cosOuter);
    }

    private void renderOneTile(Minecraft mc, TerrainShadowBackend backend, int tile, int lightIdx,
                               boolean shouldRedraw, double camX, double camY, double camZ, long currentTick) {
        float px = FlashlightUniforms.getPosX(lightIdx);
        float py = FlashlightUniforms.getPosY(lightIdx);
        float pz = FlashlightUniforms.getPosZ(lightIdx);

        float dx = FlashlightUniforms.getDirX(lightIdx);
        float dy = FlashlightUniforms.getDirY(lightIdx);
        float dz = FlashlightUniforms.getDirZ(lightIdx);

        scratchDir.set(dx, dy, dz);
        if (scratchDir.lengthSquared() < 1e-6f) {
            scratchDir.set(0, 0, 1);
        } else {
            scratchDir.normalize();
        }

        float cosOuter = Math.max(0.15f, Math.min(0.995f, FlashlightUniforms.getCosOuter(lightIdx)));
        float fovRad = computeShadowFovRad(cosOuter);

        float physRange = computeShadowFarPlane(cosOuter, FlashlightUniforms.getPhysRange(lightIdx));
        float near = SHADOW_NEAR_PLANE;
        float far = Math.max(4.0f, physRange);

        scratchProj.setPerspective(fovRad, 1.0f, near, far);

        double wx = camX + px;
        double wy = camY + py;
        double wz = camZ + pz;
        TileCacheState cache = tileCache[tile];

        if (!shouldRedraw) {
            if (cache.valid && cache.isCoherentWith(wx, wy, wz, scratchDir.x, scratchDir.y, scratchDir.z)) {
                float cachedFovRad = computeShadowFovRad(cache.cosOuter);
                float cachedFar = Math.max(4.0f, cache.range);
                scratchProj.setPerspective(cachedFovRad, 1.0f, near, cachedFar);
                buildLightViewMatrix((float) (cache.wx - camX), (float) (cache.wy - camY), (float) (cache.wz - camZ),
                        cache.dx, cache.dy, cache.dz, scratchView);
                scratchVP.set(scratchProj).mul(scratchView);
                lightVP[tile].set(scratchVP);
                shadowLightIndices[tile] = lightIdx;
                FlashlightUniforms.setShadowData(lightIdx, tile, scratchVP);
            } else {
                // Deferred initial/reassigned render: keep shadowTile = -1 until its round-robin turn
                shadowLightIndices[tile] = -1;
            }
            return;
        }

        buildLightViewMatrix(px, py, pz, scratchDir.x, scratchDir.y, scratchDir.z, scratchView);
        buildLightViewMatrix(0.0f, 0.0f, 0.0f, scratchDir.x, scratchDir.y, scratchDir.z, scratchViewAtLight);

        scratchVP.set(scratchProj).mul(scratchView);
        lightVP[tile].set(scratchVP);
        shadowLightIndices[tile] = lightIdx;
        FlashlightUniforms.setShadowData(lightIdx, tile, scratchVP);

        int col = tile & 3;
        int row = tile >> 2;
        int vx = col * activeTileSize;
        int vy = row * activeTileSize;
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
        GlStateManager._viewport(vx, vy, activeTileSize, activeTileSize);
        GlStateManager._colorMask(false, false, false, false);
        GlStateManager._enableDepthTest();
        GlStateManager._depthMask(true);
        GlStateManager._depthFunc(GL11.GL_LEQUAL);
        GlStateManager._disableCull();
        GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glPolygonOffset(POLYGON_OFFSET_FACTOR, POLYGON_OFFSET_UNITS);

        // Scissor-clear ONLY this tile so neighboring cached tiles remain untouched
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(vx, vy, activeTileSize, activeTileSize);
        GL11.glClearDepth(1.0);
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);

        if (backend.isAvailable()) {
            // Pass light's world position as CameraTransform so Sodium's per-section directional
            // face culling culls relative to the light (not the player camera), preventing floor/ceiling
            // faces from being skipped when the viewer is on another floor.
            backend.renderTerrainDepth(scratchViewAtLight, scratchProj, wx, wy, wz);
        }

        // Re-assert FBO, viewport, and depth-only state after terrain backend before rendering real entities
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
        GlStateManager._viewport(vx, vy, activeTileSize, activeTileSize);
        GlStateManager._colorMask(false, false, false, false);
        GlStateManager._enableDepthTest();
        GlStateManager._depthMask(true);
        GlStateManager._depthFunc(GL11.GL_LEQUAL);

        renderEntityDepth(mc, px, py, pz, scratchDir.x, scratchDir.y, scratchDir.z, far, cosOuter, camX, camY, camZ);

        cache.record(wx, wy, wz, scratchDir.x, scratchDir.y, scratchDir.z, far, cosOuter, currentTick);
    }

    /**
     * Checks if any visible {@link LivingEntity} is moving, rotating, or swinging inside the
     * stationary light's shadow cone so the cached tile refreshes smoothly at full FPS.
     */
    private static boolean hasMovingEntityInCone(Minecraft mc, double wx, double wy, double wz,
                                                 float dx, float dy, float dz,
                                                 float range, float cosOuter) {
        ClientLevel level = mc.level;
        if (level == null) return false;

        Entity camEntity = mc.getCameraEntity();
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        double maxRange = range + 4.0;
        double maxRangeSq = maxRange * maxRange;
        double minCos = cosOuter - 0.20;

        for (Entity e : level.entitiesForRendering()) {
            if (e.isInvisible()) continue;
            if (!(e instanceof LivingEntity living)) continue;
            if (firstPerson && (living == mc.player || living == camEntity)) continue;

            boolean moving = Math.abs(living.getX() - living.xOld) > 1e-4
                    || Math.abs(living.getY() - living.yOld) > 1e-4
                    || Math.abs(living.getZ() - living.zOld) > 1e-4
                    || Math.abs(living.getYRot() - living.yRotO) > 0.5f
                    || living.swinging;
            if (!moving) continue;

            double rx = living.getX() - wx;
            double ry = (living.getY() + living.getBbHeight() * 0.5) - wy;
            double rz = living.getZ() - wz;
            double distSq = rx * rx + ry * ry + rz * rz;
            double minDistSq = (living == mc.player || living == camEntity) ? 0.45 : 0.25;
            if (distSq > maxRangeSq || distSq < minDistSq) continue;

            double dist = Math.sqrt(distSq);
            if (dist > 0.001) {
                double dot = (rx * dx + ry * dy + rz * dz) / dist;
                if (dot < minCos) continue;
            }
            return true;
        }
        return false;
    }

    /**
     * Renders real entity geometry (players, mobs, armor, held items) into the depth-only shadow FBO
     * using Minecraft's EntityRenderDispatcher, matching OmegaFlashlight's silhouette quality.
     */
    private void renderEntityDepth(Minecraft mc, float lx, float ly, float lz,
                                   float dx, float dy, float dz, float range, float cosOuter,
                                   double camX, double camY, double camZ) {
        ClientLevel level = mc.level;
        if (level == null) return;

        EntityRenderDispatcher disp = mc.getEntityRenderDispatcher();
        if (disp == null) return;

        if (entityShadowBuffers == null) {
            entityShadowBuffers = MultiBufferSource.immediate(new BufferBuilder(256));
        }

        float pt = mc.getFrameTime();
        Entity camEntity = mc.getCameraEntity();
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        float maxRangeSq = (range + 4.0f) * (range + 4.0f);
        float minCos = cosOuter - 0.20f;

        disp.setRenderShadow(false);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.backupProjectionMatrix();
        RenderSystem.setProjectionMatrix(scratchProj, VertexSorting.DISTANCE_TO_ORIGIN);
        PoseStack mvStack = RenderSystem.getModelViewStack();
        mvStack.pushPose();
        try {
            mvStack.mulPoseMatrix(scratchView);
            RenderSystem.applyModelViewMatrix();

            PoseStack ps = new PoseStack();
            for (Entity e : level.entitiesForRendering()) {
                if (e.isInvisible()) continue;
                if (!(e instanceof LivingEntity)) continue;
                if (firstPerson && (e == mc.player || e == camEntity)) continue;

                double ex = Mth.lerp(pt, e.xOld, e.getX());
                double ey = Mth.lerp(pt, e.yOld, e.getY());
                double ez = Mth.lerp(pt, e.zOld, e.getZ());

                double rx = (ex - camX) - lx;
                double ry = (ey + e.getBbHeight() * 0.5 - camY) - ly;
                double rz = (ez - camZ) - lz;
                double distSq = rx * rx + ry * ry + rz * rz;
                double minDistSq = (e == mc.player || e == camEntity) ? 0.45 : 0.25;
                if (distSq > maxRangeSq || distSq < minDistSq) continue;

                double dist = Math.sqrt(distSq);
                if (dist > 0.001) {
                    double dot = (rx * dx + ry * dy + rz * dz) / dist;
                    if (dot < minCos) continue;
                }

                float yaw = Mth.lerp(pt, e.yRotO, e.getYRot());
                disp.render(e, ex - camX, ey - camY, ez - camZ, yaw, pt, ps, entityShadowBuffers, disp.getPackedLightCoords(e, pt));
            }
            entityShadowBuffers.endBatch();
        } catch (Throwable t) {
            Vision_goggles.LOGGER.debug("[Vision Goggles] Entity shadow pass error: {}", t.getMessage());
        } finally {
            mvStack.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();
            disp.setRenderShadow(true);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            GlStateManager._colorMask(false, false, false, false);
            GlStateManager._enableDepthTest();
            GlStateManager._depthMask(true);
            GlStateManager._depthFunc(GL11.GL_LEQUAL);
        }
    }

    private void renderEntitySilhouettes(Minecraft mc, float lx, float ly, float lz,
                                         float dx, float dy, float dz, float range,
                                         double camX, double camY, double camZ) {
        ClientLevel level = mc.level;
        if (level == null || !ensureBoxResources()) return;

        // Render only back faces of entity shadow boxes into the depth map so the lit
        // front side of players/mobs never self-shadows while still casting full shadows behind them.
        boolean hadCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        int prevCullMode = GL11.glGetInteger(GL11.GL_CULL_FACE_MODE);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_FRONT);

        try {
            scratchVP.get(vpBuf);
            GL20.glUseProgram(boxProg);
            if (uBoxLightVP != -1) {
                GL20.glUniformMatrix4fv(uBoxLightVP, false, vpBuf);
            }
            GL30.glBindVertexArray(boxVao);

            float partialTick = mc.getFrameTime();
            Entity camEntity = mc.getCameraEntity();
            boolean firstPerson = mc.options.getCameraType().isFirstPerson();
            float maxRangeSq = range * range;

            for (Entity entity : level.entitiesForRendering()) {
                if (!(entity instanceof LivingEntity)) continue;
                if (firstPerson && (entity == mc.player || entity == camEntity)) continue;

                AABB bb = entity.getBoundingBox();
                Vec3 lerpPos = entity.getPosition(partialTick);
                double offX = lerpPos.x - entity.getX();
                double offY = lerpPos.y - entity.getY();
                double offZ = lerpPos.z - entity.getZ();

                double minX = bb.minX + offX - camX;
                double minY = bb.minY + offY - camY;
                double minZ = bb.minZ + offZ - camZ;
                double maxX = bb.maxX + offX - camX;
                double maxY = bb.maxY + offY - camY;
                double maxZ = bb.maxZ + offZ - camZ;

                float cx = (float) ((minX + maxX) * 0.5);
                float cy = (float) ((minY + maxY) * 0.5);
                float cz = (float) ((minZ + maxZ) * 0.5);

                float rx = cx - lx;
                float ry = cy - ly;
                float rz = cz - lz;
                float distSq = rx * rx + ry * ry + rz * rz;
                // Skip light bearer / entities overlapping the light origin
                float minDistSq = (entity == mc.player || entity == camEntity) ? 0.45f : 0.25f;
                if (distSq > maxRangeSq || distSq < minDistSq) continue;

                // Frustum / forward check
                if (rx * dx + ry * dy + rz * dz <= 0.1f) continue;

                float wX = (float) (maxX - minX);
                float h = (float) (maxY - minY);
                float wZ = (float) (maxZ - minZ);
                float baseY = (float) minY;

                boolean humanoid = (entity instanceof Player) || (h >= 1.55f && wX <= 0.75f && wZ <= 0.75f);
                if (humanoid && h > 0.6f) {
                    // Proportioned 3-part humanoid silhouette (legs + torso + head)
                    float legHalfX = wX * 0.34f;
                    float legHalfZ = wZ * 0.34f;
                    drawShadowBox(cx - legHalfX, baseY, cz - legHalfZ,
                            cx + legHalfX, baseY + h * 0.43f, cz + legHalfZ);

                    float torsoHalfX = wX * 0.38f;
                    float torsoHalfZ = wZ * 0.38f;
                    drawShadowBox(cx - torsoHalfX, baseY + h * 0.41f, cz - torsoHalfZ,
                            cx + torsoHalfX, baseY + h * 0.77f, cz + torsoHalfZ);

                    float headHalfX = wX * 0.33f;
                    float headHalfZ = wZ * 0.33f;
                    drawShadowBox(cx - headHalfX, baseY + h * 0.75f, cz - headHalfZ,
                            cx + headHalfX, baseY + h * 0.98f, cz + headHalfZ);
                } else {
                    float insetX = wX * 0.12f;
                    float insetZ = wZ * 0.12f;
                    float topInset = h * 0.04f;
                    drawShadowBox((float) minX + insetX, baseY, (float) minZ + insetZ,
                            (float) maxX - insetX, (float) maxY - topInset, (float) maxZ - insetZ);
                }
            }
        } finally {
            GL11.glCullFace(prevCullMode);
            if (!hadCull) GL11.glDisable(GL11.GL_CULL_FACE);
        }
    }

    private void drawShadowBox(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        if (uBoxMin != -1) {
            GL20.glUniform3f(uBoxMin, minX, minY, minZ);
        }
        if (uBoxMax != -1) {
            GL20.glUniform3f(uBoxMax, maxX, maxY, maxZ);
        }
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 36);
    }

    private int selectClosestLights(int budget) {
        int limit = Math.max(1, Math.min(budget, MAX_SHADOW_LIGHTS));
        int total = FlashlightUniforms.getActiveCount();
        if (total <= 0) return 0;

        int count = 0;
        for (int i = 0; i < total; i++) {
            if (FlashlightUniforms.getIntensity(i) <= 0.005f) continue;
            float cr = FlashlightUniforms.getColorR(i);
            float cg = FlashlightUniforms.getColorG(i);
            float cb = FlashlightUniforms.getColorB(i);
            if (cr <= 0.01f && cg <= 0.01f && cb <= 0.01f) continue;

            float px = FlashlightUniforms.getPosX(i);
            float py = FlashlightUniforms.getPosY(i);
            float pz = FlashlightUniforms.getPosZ(i);
            float distSq = px * px + py * py + pz * pz;
            // Prioritize local player lights strictly ahead of remote lights (guarantees rank 0 / tile 0)
            float priorityDistSq = FlashlightUniforms.isLocal(i) ? (distSq * 0.05f - 1.0e6f) : distSq;

            if (count < limit) {
                selectedIdx[count] = i;
                selectedDistSq[count] = priorityDistSq;
                count++;
            } else {
                int farthest = 0;
                for (int k = 1; k < limit; k++) {
                    if (selectedDistSq[k] > selectedDistSq[farthest]) farthest = k;
                }
                if (priorityDistSq < selectedDistSq[farthest]) {
                    selectedIdx[farthest] = i;
                    selectedDistSq[farthest] = priorityDistSq;
                }
            }
        }
        // Insertion-sort selected tiles ascending by priorityDistSq so tile 0 is always
        // the local player's flashlight (0-latency refresh) and tile indices remain stable.
        for (int i = 1; i < count; i++) {
            int keyIdx = selectedIdx[i];
            float keyDist = selectedDistSq[i];
            int j = i - 1;
            while (j >= 0 && selectedDistSq[j] > keyDist) {
                selectedIdx[j + 1] = selectedIdx[j];
                selectedDistSq[j + 1] = selectedDistSq[j];
                j--;
            }
            selectedIdx[j + 1] = keyIdx;
            selectedDistSq[j + 1] = keyDist;
        }
        return count;
    }

    /**
     * Binds the 4x4 Hardware PCF shadow atlas depth texture to GL_TEXTURE13 and restores the previous
     * active texture unit. When shadows are inactive or during the shadow pass, binds a 1x1 depth=1.0
     * dummy texture configured with {@code GL_COMPARE_REF_TO_TEXTURE} + {@code GL_LINEAR} + {@code GL_LEQUAL}
     * so {@code sampler2DShadow} reads remain 100% well-defined in OpenGL 3.3 Core.
     *
     * @return true if a valid shadow atlas is active for this frame.
     */
    public boolean bindShadowAtlas() {
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        try {
            if (!renderingShadowPass && active && shadowCount > 0 && depthTexId > 0) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + SHADOW_TEX_UNIT);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTexId);
                return true;
            }
            int dummy = ensureDummyShadowTex();
            if (dummy > 0) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + SHADOW_TEX_UNIT);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, dummy);
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        } finally {
            GL13.glActiveTexture(prevActive);
        }
    }

    private int ensureDummyShadowTex() {
        if (dummyShadowTexId != 0) return dummyShadowTexId;
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevRowLen = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        int prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
        try {
            dummyShadowTexId = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, dummyShadowTexId);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            FloatBuffer one = BufferUtils.createFloatBuffer(1);
            one.put(1.0f).flip();
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24,
                    1, 1, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, one);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, SHADOW_TEX_FILTER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, SHADOW_TEX_FILTER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
            GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BORDER_COLOR, WHITE_BORDER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, SHADOW_COMPARE_MODE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_FUNC, SHADOW_COMPARE_FUNC);
            return dummyShadowTexId;
        } catch (Throwable t) {
            if (dummyShadowTexId != 0) {
                GL11.glDeleteTextures(dummyShadowTexId);
                dummyShadowTexId = 0;
            }
            return 0;
        } finally {
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRowLen);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, prevSkipRows);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
        }
    }

    public int getDepthTextureId() {
        return depthTexId;
    }

    public void clearCache() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(this::clearCache);
            return;
        }
        if (fboId != 0) {
            GL30.glDeleteFramebuffers(fboId);
            fboId = 0;
        }
        if (depthTexId != 0) {
            GL11.glDeleteTextures(depthTexId);
            depthTexId = 0;
        }
        if (dummyShadowTexId != 0) {
            GL11.glDeleteTextures(dummyShadowTexId);
            dummyShadowTexId = 0;
        }
        if (boxVbo != 0) {
            GL15.glDeleteBuffers(boxVbo);
            boxVbo = 0;
        }
        if (boxVao != 0) {
            GL30.glDeleteVertexArrays(boxVao);
            boxVao = 0;
        }
        if (boxProg != 0) {
            GL20.glDeleteProgram(boxProg);
            boxProg = 0;
        }
        vanillaBackend.clearCache();
        for (int i = 0; i < MAX_SHADOW_LIGHTS; i++) {
            tileCache[i].invalidate();
        }
        fboFailed = false;
        boxInitFailed = false;
        active = false;
        shadowCount = 0;
    }

    private boolean ensureDepthFbo() {
        if (fboId != 0 && depthTexId != 0) return true;
        if (fboFailed) return false;

        int prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            int maxTexSize = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
            activeTileSize = resolveTileSizeForGpuLimit(maxTexSize);
            activeAtlasSize = GRID_SIZE * activeTileSize;

            fboId = GL30.glGenFramebuffers();
            depthTexId = GL11.glGenTextures();

            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTexId);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24,
                    activeAtlasSize, activeAtlasSize, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, SHADOW_TEX_FILTER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, SHADOW_TEX_FILTER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
            GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BORDER_COLOR, WHITE_BORDER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, SHADOW_COMPARE_MODE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_FUNC, SHADOW_COMPARE_FUNC);

            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depthTexId, 0);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_NONE);

            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                Vision_goggles.LOGGER.error("[Vision Goggles] Shadow depth FBO incomplete: 0x{}", Integer.toHexString(status));
                fboFailed = true;
                return false;
            }
            return true;
        } catch (Throwable t) {
            Vision_goggles.LOGGER.error("[Vision Goggles] Failed to create shadow depth FBO", t);
            fboFailed = true;
            return false;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
        }
    }

    private boolean ensureBoxResources() {
        if (boxProg != 0 && boxVao != 0 && boxVbo != 0) return true;
        if (boxInitFailed) return false;
        try {
            int vs = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
            GL20.glShaderSource(vs, BOX_VERT);
            GL20.glCompileShader(vs);
            if (GL20.glGetShaderi(vs, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
                GL20.glDeleteShader(vs);
                boxInitFailed = true;
                return false;
            }
            int fs = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
            GL20.glShaderSource(fs, BOX_FRAG);
            GL20.glCompileShader(fs);
            if (GL20.glGetShaderi(fs, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
                GL20.glDeleteShader(vs);
                GL20.glDeleteShader(fs);
                boxInitFailed = true;
                return false;
            }
            boxProg = GL20.glCreateProgram();
            GL20.glAttachShader(boxProg, vs);
            GL20.glAttachShader(boxProg, fs);
            GL20.glBindAttribLocation(boxProg, 0, "Position");
            GL20.glLinkProgram(boxProg);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            if (GL20.glGetProgrami(boxProg, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                GL20.glDeleteProgram(boxProg);
                boxProg = 0;
                boxInitFailed = true;
                return false;
            }
            uBoxLightVP = GL20.glGetUniformLocation(boxProg, "u_LightVP");
            uBoxMin = GL20.glGetUniformLocation(boxProg, "u_BoxMin");
            uBoxMax = GL20.glGetUniformLocation(boxProg, "u_BoxMax");

            boxVao = GL30.glGenVertexArrays();
            boxVbo = GL15.glGenBuffers();
            GL30.glBindVertexArray(boxVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, boxVbo);
            FloatBuffer fb = BufferUtils.createFloatBuffer(UNIT_CUBE_VERTS.length);
            fb.put(UNIT_CUBE_VERTS).flip();
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, fb, GL15.GL_STATIC_DRAW);
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0L);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL30.glBindVertexArray(0);
            return true;
        } catch (Throwable t) {
            boxInitFailed = true;
            return false;
        }
    }
}
