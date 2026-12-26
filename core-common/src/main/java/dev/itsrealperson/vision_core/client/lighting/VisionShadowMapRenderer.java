package dev.itsrealperson.vision_core.client.lighting;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.api.VisionCoreClientAPI;
import dev.itsrealperson.vision_core.client.IrisCompat;
import dev.itsrealperson.vision_core.client.cctv.CoreFeedManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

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
    private int lastBoundShadowTexId = -1;
    private boolean fboFailed = false;

    private final VanillaTerrainShadowBackend vanillaBackend = new VanillaTerrainShadowBackend();
    private final ReflectiveSodiumShadowBackend sodiumBackend = new ReflectiveSodiumShadowBackend();
    private final BufferBuilder entityDepthBuilder = new BufferBuilder(4096);
    private final float[] entityVpBuf = new float[16];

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

    private static final float[] WHITE_BORDER = new float[]{1.0f, 1.0f, 1.0f, 1.0f};

    private final Matrix4f scratchProj = new Matrix4f();
    private final Matrix4f scratchView = new Matrix4f();
    private final Matrix4f scratchViewAtLight = new Matrix4f();
    private final Matrix4f scratchVP = new Matrix4f();
    private final Vector3f scratchDir = new Vector3f();
    private final int[] selectedIdx = new int[MAX_SHADOW_LIGHTS];
    private final float[] selectedDistSq = new float[MAX_SHADOW_LIGHTS];
    private final int[] candToTile = new int[MAX_SHADOW_LIGHTS];
    private final boolean[] tileUsed = new boolean[MAX_SHADOW_LIGHTS];
    private final boolean[] tileDirty = new boolean[MAX_SHADOW_LIGHTS];
    private final boolean[] tileShouldRender = new boolean[MAX_SHADOW_LIGHTS];
    private final int[] viewportBuf = new int[4];
    private final List<LivingEntity> movingEntitiesScratch = new ArrayList<>(32);
    private boolean movingEntitiesCollected = false;

    public void resetFrameBindState() {
        lastBoundShadowTexId = -1;
    }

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
        if (CoreFeedManager.isRenderingFeed) {
            return;
        }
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
        if (IrisCompat.isShaderPackInUse() || VisionCoreClientAPI.isFlashlightRenderingSuppressed()) {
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

        long currentTick = (mc.level != null) ? mc.level.getGameTime() : 0L;

        // Assign persistent sticky tiles & determine dirty tiles BEFORE touching any OpenGL state
        assignStickyTiles(count, selectedIdx, dynamicBudget, camX, camY, camZ, candToTile);

        movingEntitiesCollected = false;
        movingEntitiesScratch.clear();
        try {
            for (int rank = 0; rank < count; rank++) {
                int tile = candToTile[rank];
                tileDirty[rank] = (tile >= 0) && isTileDirty(mc, tile, selectedIdx[rank], camX, camY, camZ, currentTick);
            }
        } finally {
            movingEntitiesScratch.clear();
            movingEntitiesCollected = false;
        }

        float emaMs = FlashlightVisibility.getEmaFrameTimeMs();
        int qualityTier = FlashlightVisibility.getQualityTier();
        int priorityTiles = resolvePriorityTilesPerFrame(emaMs, qualityTier);
        int extraDirtyTiles = resolveExtraDirtyTilesPerFrame(emaMs, qualityTier);
        int dirtyToRender = selectDirtyTiles(count, tileDirty, tileShouldRender, priorityTiles, extraDirtyTiles);

        // Zero-GL fast path: all assigned tiles are cached and up to date
        if (dirtyToRender == 0) {
            for (int rank = 0; rank < count; rank++) {
                int tile = candToTile[rank];
                if (tile < 0) continue;
                applyCachedTileData(tile, selectedIdx[rank], camX, camY, camZ);
            }
            finalizeUnusedTiles(dynamicBudget);
            this.shadowCount = count;
            this.active = true;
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

        this.active = false;
        this.shadowCount = 0;
        this.renderingShadowPass = true;
        this.lastBoundShadowTexId = -1;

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

            for (int rank = 0; rank < count; rank++) {
                int tile = candToTile[rank];
                if (tile < 0) continue;
                int lightIdx = selectedIdx[rank];
                renderOneTile(mc, backend, tile, lightIdx, tileShouldRender[rank], camX, camY, camZ, currentTick);
            }
            finalizeUnusedTiles(dynamicBudget);

            this.shadowCount = count;
            this.active = true;
        } catch (Throwable t) {
            VisionCore.LOGGER.debug("[Vision Goggles] Shadow pass error: {}", t.getMessage());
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

            if (prevDrawFbo == prevReadFbo) {
                GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevDrawFbo);
            } else {
                GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            }
            GlStateManager._viewport(viewportBuf[0], viewportBuf[1], viewportBuf[2], viewportBuf[3]);
        }
    }

    private void finalizeUnusedTiles(int dynamicBudget) {
        for (int tile = 0; tile < MAX_SHADOW_LIGHTS; tile++) {
            if (!tileUsed[tile]) {
                shadowLightIndices[tile] = -1;
                if (tile >= dynamicBudget) {
                    tileCache[tile].invalidate();
                }
            }
        }
    }

    private void applyCachedTileData(int tile, int lightIdx, double camX, double camY, double camZ) {
        float px = FlashlightUniforms.getPosX(lightIdx);
        float py = FlashlightUniforms.getPosY(lightIdx);
        float pz = FlashlightUniforms.getPosZ(lightIdx);

        scratchDir.set(
                FlashlightUniforms.getDirX(lightIdx),
                FlashlightUniforms.getDirY(lightIdx),
                FlashlightUniforms.getDirZ(lightIdx));
        if (scratchDir.lengthSquared() < 1e-6f) {
            scratchDir.set(0, 0, 1);
        } else {
            scratchDir.normalize();
        }

        double wx = camX + px;
        double wy = camY + py;
        double wz = camZ + pz;
        TileCacheState cache = tileCache[tile];
        if (cache.valid && cache.isCoherentWith(wx, wy, wz, scratchDir.x, scratchDir.y, scratchDir.z)) {
            float cachedFovRad = computeShadowFovRad(cache.cosOuter);
            float cachedFar = Math.max(4.0f, cache.range);
            scratchProj.setPerspective(cachedFovRad, 1.0f, SHADOW_NEAR_PLANE, cachedFar);
            buildLightViewMatrix((float) (cache.wx - camX), (float) (cache.wy - camY), (float) (cache.wz - camZ),
                    cache.dx, cache.dy, cache.dz, scratchView);
            scratchVP.set(scratchProj).mul(scratchView);
            lightVP[tile].set(scratchVP);
            shadowLightIndices[tile] = lightIdx;
            FlashlightUniforms.setShadowData(lightIdx, tile, scratchVP);
        } else {
            shadowLightIndices[tile] = -1;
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
            applyCachedTileData(tile, lightIdx, camX, camY, camZ);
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
        GlStateManager._disableCull();

        renderEntityDepth(mc, px, py, pz, scratchDir.x, scratchDir.y, scratchDir.z, far, cosOuter, camX, camY, camZ);

        cache.record(wx, wy, wz, scratchDir.x, scratchDir.y, scratchDir.z, far, cosOuter, currentTick);
    }

    /**
     * Prefilters visible moving/rotating/swinging {@link LivingEntity} instances once per frame
     * so checking up to 16 cached shadow tiles does not re-iterate {@code level.entitiesForRendering()}.
     */
    private void ensureMovingEntitiesCollected(Minecraft mc) {
        if (movingEntitiesCollected) return;
        movingEntitiesCollected = true;
        ClientLevel level = mc.level;
        if (level == null) return;
        Entity camEntity = mc.getCameraEntity();
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        for (Entity e : level.entitiesForRendering()) {
            if (e.isInvisible()) continue;
            if (!(e instanceof LivingEntity living)) continue;
            if (firstPerson && (living == mc.player || living == camEntity)) continue;
            boolean moving = Math.abs(living.getX() - living.xOld) > 1e-4
                    || Math.abs(living.getY() - living.yOld) > 1e-4
                    || Math.abs(living.getZ() - living.zOld) > 1e-4
                    || Math.abs(living.getYRot() - living.yRotO) > 0.5f
                    || living.swinging;
            if (moving) {
                movingEntitiesScratch.add(living);
            }
        }
    }

    /**
     * Checks if any visible {@link LivingEntity} is moving, rotating, or swinging inside the
     * stationary light's shadow cone so the cached tile refreshes smoothly at full FPS.
     */
    private boolean hasMovingEntityInCone(Minecraft mc, double wx, double wy, double wz,
                                          float dx, float dy, float dz,
                                          float range, float cosOuter) {
        ensureMovingEntitiesCollected(mc);
        int count = movingEntitiesScratch.size();
        if (count == 0) return false;

        Entity camEntity = mc.getCameraEntity();
        double maxRange = range + 4.0;
        double maxRangeSq = maxRange * maxRange;
        double minCos = cosOuter - 0.20;

        for (int i = 0; i < count; i++) {
            LivingEntity living = movingEntitiesScratch.get(i);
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
     * Returns true if {@code rt} represents solid/cutout quad geometry that should cast an entity
     * depth silhouette, excluding non-occluding overlays (glints, outlines, text, lines, eyes).
     */
    static boolean isShadowOccluderRenderType(RenderType rt) {
        if (rt == null || rt.mode() != VertexFormat.Mode.QUADS) {
            return false;
        }
        String full = rt.toString();
        int colon = full.indexOf(':');
        String name = (colon >= 0) ? full.substring(0, colon) : full;
        if (name.contains("glint") || name.contains("outline") || name.contains("text")
                || name.contains("line") || name.contains("eyes") || name.contains("shadow")
                || name.contains("lightning") || name.contains("beacon")
                || name.contains("energy_swirl") || name.contains("end_portal")) {
            return false;
        }
        return true;
    }

    /** No-op VertexConsumer that discards non-occluding or non-quad geometry. */
    private static final VertexConsumer DISCARD_CONSUMER = new VertexConsumer() {
        @Override public VertexConsumer vertex(double x, double y, double z) { return this; }
        @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer uv(float u, float v) { return this; }
        @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
        @Override public VertexConsumer uv2(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public void endVertex() {}
        @Override public void defaultColor(int r, int g, int b, int a) {}
        @Override public void unsetDefaultColor() {}
    };

    /**
     * Depth-only MultiBufferSource that captures complete 4-vertex quads into a single
     * {@code DefaultVertexFormat.POSITION} BufferBuilder without ever invoking Minecraft
     * {@code RenderType.setupRenderState()} (avoiding FBO switches, colorMask leaks, and
     * entity-batching mod interference).
     */
    static final class DepthOnlyEntityBuffer implements MultiBufferSource, VertexConsumer {
        private final BufferBuilder target;
        private final double[] qx = new double[4];
        private final double[] qy = new double[4];
        private final double[] qz = new double[4];
        private double curX, curY, curZ;
        private int quadVerts = 0;
        private int emittedQuads = 0;

        DepthOnlyEntityBuffer(BufferBuilder target) {
            this.target = target;
        }

        void resetQuad() {
            quadVerts = 0;
        }

        int getEmittedQuads() {
            return emittedQuads;
        }

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            quadVerts = 0;
            return isShadowOccluderRenderType(renderType) ? this : DISCARD_CONSUMER;
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            this.curX = x;
            this.curY = y;
            this.curZ = z;
            return this;
        }

        @Override public VertexConsumer color(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer uv(float u, float v) { return this; }
        @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
        @Override public VertexConsumer uv2(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public void defaultColor(int r, int g, int b, int a) {}
        @Override public void unsetDefaultColor() {}

        @Override
        public void endVertex() {
            int i = quadVerts++;
            qx[i] = curX;
            qy[i] = curY;
            qz[i] = curZ;
            if (quadVerts == 4) {
                for (int k = 0; k < 4; k++) {
                    target.vertex(qx[k], qy[k], qz[k]).endVertex();
                }
                quadVerts = 0;
                emittedQuads++;
            }
        }
    }

    /**
     * Renders real entity geometry (players, mobs, armor, held items) into the depth-only shadow FBO
     * using a pure position-only batch drawn with our depth shader. Never mutates RenderSystem's
     * ModelViewStack/ProjectionMatrix and never runs RenderType state shards (preventing FBO
     * switches, colorMask leaks, and ghost/duplicated Armor Stands with Dreadfog/Fabulous/batchers).
     */
    private void renderEntityDepth(Minecraft mc, float lx, float ly, float lz,
                                   float dx, float dy, float dz, float range, float cosOuter,
                                   double camX, double camY, double camZ) {
        ClientLevel level = mc.level;
        if (level == null) return;

        EntityRenderDispatcher disp = mc.getEntityRenderDispatcher();
        if (disp == null) return;
        if (!vanillaBackend.ensureShader()) return;
        int depthProg = vanillaBackend.getDepthProgram();
        if (depthProg <= 0) return;

        float pt = mc.getFrameTime();
        Entity camEntity = mc.getCameraEntity();
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        float maxRangeSq = (range + 4.0f) * (range + 4.0f);
        float minCos = cosOuter - 0.20f;

        disp.setRenderShadow(false);
        entityDepthBuilder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        DepthOnlyEntityBuffer depthSource = new DepthOnlyEntityBuffer(entityDepthBuilder);
        boolean renderedAny = false;
        try {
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
                depthSource.resetQuad();
                ps.pushPose();
                try {
                    disp.render(e, ex - camX, ey - camY, ez - camZ, yaw, pt, ps, depthSource, LightTexture.FULL_BRIGHT);
                } catch (Throwable ignored) {
                    depthSource.resetQuad();
                } finally {
                    ps.popPose();
                }
            }
            renderedAny = depthSource.getEmittedQuads() > 0;
        } catch (Throwable t) {
            VisionCore.LOGGER.debug("[Vision Goggles] Entity shadow pass error: {}", t.getMessage());
        } finally {
            disp.setRenderShadow(true);
        }

        BufferBuilder.RenderedBuffer rendered = entityDepthBuilder.endOrDiscardIfEmpty();
        if (rendered != null) {
            if (renderedAny) {
                scratchVP.get(entityVpBuf);
                GlStateManager._glUseProgram(depthProg);
                int vpLoc = vanillaBackend.getLightVpLoc();
                int offsetLoc = vanillaBackend.getChunkOffsetLoc();
                if (vpLoc != -1) GL20.glUniformMatrix4fv(vpLoc, false, entityVpBuf);
                if (offsetLoc != -1) GL20.glUniform3f(offsetLoc, 0.0f, 0.0f, 0.0f);
                BufferUploader.draw(rendered);
            } else {
                rendered.release();
            }
        }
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
        boolean wantReal = !renderingShadowPass && active && shadowCount > 0 && depthTexId > 0;
        int targetTex = wantReal ? depthTexId : ensureDummyShadowTex();
        if (targetTex <= 0) {
            return false;
        }
        if (targetTex == lastBoundShadowTexId) {
            return wantReal;
        }
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        try {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + SHADOW_TEX_UNIT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, targetTex);
            lastBoundShadowTexId = targetTex;
            return wantReal;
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
        vanillaBackend.clearCache();
        for (int i = 0; i < MAX_SHADOW_LIGHTS; i++) {
            tileCache[i].invalidate();
        }
        fboFailed = false;
        active = false;
        shadowCount = 0;
        lastBoundShadowTexId = -1;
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

            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depthTexId, 0);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_NONE);

            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                VisionCore.LOGGER.error("[Vision Goggles] Shadow depth FBO incomplete: 0x{}", Integer.toHexString(status));
                fboFailed = true;
                return false;
            }
            return true;
        } catch (Throwable t) {
            VisionCore.LOGGER.error("[Vision Goggles] Failed to create shadow depth FBO", t);
            fboFailed = true;
            return false;
        } finally {
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
        }
    }
}
