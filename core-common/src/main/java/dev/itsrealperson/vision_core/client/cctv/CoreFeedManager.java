package dev.itsrealperson.vision_core.client.cctv;

import com.mojang.blaze3d.pipeline.TextureTarget;
import dev.itsrealperson.vision_core.client.IrisCompat;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Generic client-only CCTV feed FBO lifecycle manager and {@code nanoTime} round-robin scheduler.
 *
 * <p>Decoupled from specific camera blocks, entities, or mod networking: satellite mods register
 * displays and feeds keyed by generic {@code long feedKey} or {@link ResourceLocation}, optionally
 * supplying a {@link NativeCaptureHandler} for nearby live FBO captures and/or streaming remote
 * {@link dev.itsrealperson.vision_core.cctv.RemoteSceneCodec} snapshots into {@link RemoteSceneRenderer}.</p>
 *
 * <ul>
 *     <li>Uses cached {@link IrisCompat#isShaderPackInUse()} to automatically route to
 *     {@link RemoteSceneRenderer} when Iris/Oculus shaderpacks are active.</li>
 *     <li>Caps simultaneous active feeds at {@value #MAX_FEEDS} with LRU/staleness eviction.</li>
 *     <li>Adapts global capture cadence via {@link System#nanoTime()} when player FPS drops below 30.</li>
 *     <li>Cleans up all OpenGL {@link TextureTarget} FBOs and {@link RemoteSceneRenderer} state on
 *     disconnect or shutdown.</li>
 * </ul>
 */
@Environment(EnvType.CLIENT)
public final class CoreFeedManager {
    public static final int WIDTH = 256;
    public static final int HEIGHT = 144;
    /** Constant vertical FOV (deg) of offscreen CCTV captures. */
    public static final double FEED_FOV_DEG = 70.0;
    public static final int LARGE_WIDTH = 320;
    public static final int LARGE_HEIGHT = 180;
    public static final int MAX_FEEDS = 16;

    /** Global budget: cap native sub-passes to ~18 Hz (~55 ms) across all feeds. */
    public static final long MIN_GLOBAL_CAPTURE_INTERVAL_NS = 55_000_000L;
    /** Faster initial fill cadence (~25 ms) only when a feed has no frame yet. */
    public static final long INITIAL_FILL_GLOBAL_INTERVAL_NS = 25_000_000L;
    /** Per-feed budget: ~15 FPS (~66 ms) per unique feed. */
    public static final long MIN_PER_FEED_INTERVAL_NS = 66_000_000L;
    /** If the player's own frame time exceeds 33ms (under 30 FPS), throttle global captures to ~10 Hz. */
    public static final long LOW_FPS_FRAME_THRESHOLD_NS = 33_000_000L;
    public static final long LOW_FPS_GLOBAL_INTERVAL_NS = 100_000_000L;
    /** Grace period (500 ms) after exiting FPV so local chunk meshes rebuild without FBO stalls. */
    public static final long FPV_RETURN_GRACE_MS = 500L;

    private static final double UPDATE_RANGE = 32.0;
    private static final double FREE_RANGE = 36.0;
    private static final double ALWAYS_VISIBLE_RANGE_SQ = 16.0;
    private static final double MIN_VIEW_DOT = 0.15;

    /** Re-entrancy lock: true while a native CCTV sub-pass is rendering. */
    public static volatile boolean isRenderingFeed = false;

    /**
     * Pluggable handler invoked by {@link #renderPendingCapture(Minecraft)} to capture a native
     * live frame for {@code sourceKey} into the provided {@link FeedTarget} list.
     */
    @FunctionalInterface
    public interface NativeCaptureHandler {
        boolean capture(Minecraft mc, Object sourceKey, List<FeedTarget> targets, long nowNs);
    }

    /**
     * Handle representing an allocated offscreen {@link TextureTarget} for a display watching a feed.
     */
    public static final class FeedTarget {
        TextureTarget target;
        Object sourceKey;
        Vec3 displayWorldPos;
        long lastSeenTick;
        long lastCapturedNs;
        boolean hasFrame;
        boolean nativeEligible;
        int width = WIDTH;
        int height = HEIGHT;
        float sourceAspect = (float) WIDTH / (float) HEIGHT;

        public TextureTarget getOrCreateTarget() {
            if (target == null || target.width != width || target.height != height) {
                destroyTarget();
                target = new TextureTarget(width, height, true, Minecraft.ON_OSX);
                target.setFilterMode(GL11.GL_LINEAR);
                target.setClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            }
            return target;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public void markCaptured(float aspect, long nowNs) {
            this.sourceAspect = aspect > 0.01f ? aspect : (float) width / (float) height;
            this.hasFrame = true;
            this.lastCapturedNs = nowNs;
        }

        public void invalidateFrame() {
            this.hasFrame = false;
        }

        void destroyTarget() {
            if (target != null) {
                try {
                    target.destroyBuffers();
                } catch (Throwable ignored) {
                }
                target = null;
            }
            hasFrame = false;
        }
    }

    private static final class DisplayWatcher {
        Object sourceKey;
        Vec3 displayWorldPos;
        long lastSeenTick;
        boolean nativeEligible;
    }

    /** Shared per-camera FBOs keyed by {@code sourceKey} (capped at {@value #MAX_FEEDS} unique sources). */
    private static final Map<Object, FeedTarget> FEEDS = new HashMap<>();
    /** Lightweight per-display subscriptions keyed by {@code displayKey}; many displays share one {@link FeedTarget}. */
    private static final Map<Object, DisplayWatcher> WATCHERS = new HashMap<>();
    private static final Map<Object, Double> SCRATCH_SOURCE_MIN_DIST_SQ = new HashMap<>(MAX_FEEDS);
    private static NativeCaptureHandler nativeCaptureHandler = null;
    private static long disabledUntilTick = 0L;
    private static long fpvReturnGraceUntilMs = 0L;
    private static long lastFrameNs = 0L;
    private static long lastGlobalCaptureNs = 0L;

    private CoreFeedManager() {
    }

    public static void setNativeCaptureHandler(NativeCaptureHandler handler) {
        nativeCaptureHandler = handler;
    }

    public static void notifyFpvReturnGracePeriod() {
        notifyFpvReturnGracePeriod(FPV_RETURN_GRACE_MS);
    }

    public static void notifyFpvReturnGracePeriod(long durationMs) {
        if (durationMs <= 0L) {
            return;
        }
        long until = System.currentTimeMillis() + durationMs;
        if (until > fpvReturnGraceUntilMs) {
            fpvReturnGraceUntilMs = until;
        }
    }

    public static boolean isInFpvReturnGracePeriod() {
        return fpvReturnGraceUntilMs > 0L && System.currentTimeMillis() < fpvReturnGraceUntilMs;
    }

    /**
     * Checks whether the chunk at {@code pos} is genuinely loaded in the client's chunk cache
     * (rejecting {@link EmptyLevelChunk}).
     */
    public static boolean isClientChunkLoaded(ClientLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return false;
        }
        LevelChunk chunk = level.getChunkSource().getChunk(pos.getX() >> 4, pos.getZ() >> 4, false);
        return chunk != null && !(chunk instanceof EmptyLevelChunk);
    }

    /**
     * Registers or refreshes a display watching {@code sourceKey} (keyed by {@code long}) and
     * returns the OpenGL color texture ID if a frame is available (native FBO or remote VBO FBO),
     * else {@code -1}.
     */
    public static int touch(long displayKey, long sourceKey, Vec3 displayWorldPos,
                            long gameTime, int desiredWidth, int desiredHeight, boolean nativeEligible) {
        return touch((Object) displayKey, (Object) sourceKey, displayWorldPos,
                gameTime, desiredWidth, desiredHeight, nativeEligible);
    }

    /**
     * Registers or refreshes a display watching {@code sourceKey} (keyed by {@link ResourceLocation},
     * {@link Long}, or any value-key object) and returns the OpenGL color texture ID if available, else {@code -1}.
     */
    public static int touch(Object displayKey, Object sourceKey, Vec3 displayWorldPos,
                            long gameTime, int desiredWidth, int desiredHeight,
                            boolean nativeEligible) {
        if (isRenderingFeed || displayKey == null || sourceKey == null) {
            return -1;
        }
        int w = Math.max(64, desiredWidth);
        int h = Math.max(64, desiredHeight);

        DisplayWatcher watcher = WATCHERS.get(displayKey);
        Object prevSource = watcher != null ? watcher.sourceKey : null;
        if (watcher == null) {
            watcher = new DisplayWatcher();
            WATCHERS.put(displayKey, watcher);
        }
        watcher.sourceKey = sourceKey;
        watcher.displayWorldPos = displayWorldPos;
        watcher.lastSeenTick = gameTime;
        watcher.nativeEligible = nativeEligible;

        if (prevSource != null && !prevSource.equals(sourceKey) && !hasWatcherForSource(prevSource)) {
            FeedTarget orphan = FEEDS.remove(prevSource);
            if (orphan != null) {
                orphan.destroyTarget();
            }
        }

        // Deduplicate FBOs by sourceKey so many screens watching the same camera share one slot and never evict each other
        FeedTarget f = FEEDS.get(sourceKey);
        if (f == null) {
            if (FEEDS.size() >= MAX_FEEDS) {
                evictOldestFeed();
            }
            f = new FeedTarget();
            f.sourceKey = sourceKey;
            f.width = w;
            f.height = h;
            FEEDS.put(sourceKey, f);
        } else if (w > f.width || h > f.height) {
            // Grow to the largest active display watching this source (never shrink-thrash between 1x1 and 2x2)
            f.destroyTarget();
            f.width = Math.max(f.width, w);
            f.height = Math.max(f.height, h);
        }
        f.displayWorldPos = displayWorldPos;
        f.lastSeenTick = Math.max(f.lastSeenTick, gameTime);
        f.nativeEligible = nativeEligible;

        if (nativeEligible && f.hasFrame && f.target != null && !IrisCompat.isShaderPackInUse()) {
            return f.target.getColorTextureId();
        }
        return RemoteSceneRenderer.getTextureId(sourceKey, w, h);
    }

    public static void release(long displayKey) {
        release((Object) displayKey);
    }

    public static void release(Object displayKey) {
        if (displayKey == null) {
            return;
        }
        DisplayWatcher removed = WATCHERS.remove(displayKey);
        if (removed != null && removed.sourceKey != null && !hasWatcherForSource(removed.sourceKey)) {
            FeedTarget feed = FEEDS.remove(removed.sourceKey);
            if (feed != null) {
                feed.destroyTarget();
            }
        }
    }

    private static boolean hasWatcherForSource(Object sourceKey) {
        for (DisplayWatcher w : WATCHERS.values()) {
            if (sourceKey.equals(w.sourceKey)) {
                return true;
            }
        }
        return false;
    }

    public static float getFeedContentAspect(long displayKey, long sourceKey, boolean nativeEligible) {
        return getFeedContentAspect((Object) displayKey, (Object) sourceKey, nativeEligible);
    }

    public static float getFeedContentAspect(Object displayKey, Object sourceKey, boolean nativeEligible) {
        if (displayKey == null || sourceKey == null) {
            return (float) WIDTH / (float) HEIGHT;
        }
        if (nativeEligible && !IrisCompat.isShaderPackInUse()) {
            FeedTarget f = FEEDS.get(sourceKey);
            if (f != null && f.hasFrame && f.target != null && f.sourceAspect > 0.01f) {
                return f.sourceAspect;
            }
        }
        return RemoteSceneRenderer.getTextureAspect(sourceKey);
    }

    public static int getActiveFeedCount() {
        return FEEDS.size();
    }

    public static int getActiveWatcherCount() {
        return WATCHERS.size();
    }

    /**
     * Utility to blit the main render target color buffer into every {@link FeedTarget} in {@code targets}.
     */
    public static void blitMainTargetToFeeds(Minecraft mc, List<FeedTarget> targets, long nowNs) {
        if (mc == null || targets == null || targets.isEmpty()) {
            return;
        }
        var main = mc.getMainRenderTarget();
        int prevRead = GL30.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDraw = GL30.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            float aspect = main.height > 0 ? (float) main.width / (float) main.height : (float) WIDTH / (float) HEIGHT;
            for (FeedTarget feed : targets) {
                TextureTarget dst = feed.getOrCreateTarget();
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dst.frameBufferId);
                GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, feed.width, feed.height,
                        GL30.GL_COLOR_BUFFER_BIT, GL30.GL_LINEAR);
                feed.markCaptured(aspect, nowNs);
            }
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
            main.bindWrite(true);
        }
    }

    /**
     * Per-tick maintenance: frees out-of-range or stale feeds and prunes expired remote scenes.
     * Automatically clears all state when disconnected.
     */
    public static void clientTick(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null) {
            if (!FEEDS.isEmpty() || !WATCHERS.isEmpty() || RemoteSceneRenderer.hasPendingWork()) {
                clear();
            }
            return;
        }
        long now = mc.level.getGameTime();
        Iterator<Map.Entry<Object, DisplayWatcher>> wit = WATCHERS.entrySet().iterator();
        while (wit.hasNext()) {
            DisplayWatcher w = wit.next().getValue();
            boolean far = w.displayWorldPos != null
                    && mc.player.distanceToSqr(w.displayWorldPos) > FREE_RANGE * FREE_RANGE;
            if (far || now - w.lastSeenTick > 40L) {
                wit.remove();
            }
        }
        Iterator<Map.Entry<Object, FeedTarget>> fit = FEEDS.entrySet().iterator();
        while (fit.hasNext()) {
            Map.Entry<Object, FeedTarget> e = fit.next();
            FeedTarget f = e.getValue();
            if (!hasWatcherForSource(e.getKey()) || now - f.lastSeenTick > 40L) {
                f.destroyTarget();
                fit.remove();
            }
        }
        if (now % 40L == 0L) {
            RemoteSceneRenderer.pruneStale();
        }
    }

    /**
     * Invoked on the render thread strictly BEFORE {@code GameRenderer.renderLevel()}.
     * Advances pending {@link RemoteSceneRenderer} VBO/FBO work (always safe with Iris/Oculus)
     * and, if a {@link NativeCaptureHandler} is registered and no shaderpack is active, schedules
     * at most one native capture per frame using the {@code nanoTime} budget.
     */
    public static void renderPendingCapture(Minecraft mc) {
        if (isRenderingFeed || mc == null || mc.level == null || mc.player == null) {
            return;
        }
        if (isInFpvReturnGracePeriod()) {
            return;
        }
        if (RemoteSceneRenderer.hasPendingWork()) {
            RemoteSceneRenderer.renderPending(mc);
        }

        NativeCaptureHandler handler = nativeCaptureHandler;
        if (handler == null || FEEDS.isEmpty() || WATCHERS.isEmpty()) {
            return;
        }

        long nowNs = System.nanoTime();
        long frameDeltaNs = lastFrameNs == 0L ? 16_000_000L : Math.max(0L, nowNs - lastFrameNs);
        lastFrameNs = nowNs;

        long now = mc.level.getGameTime();
        if (now < disabledUntilTick || mc.getCameraEntity() != mc.player
                || (mc.screen != null && mc.screen.isPauseScreen())
                || IrisCompat.isShaderPackInUse()) {
            return;
        }

        long sinceLastGlobalNs = lastGlobalCaptureNs == 0L ? Long.MAX_VALUE / 4L : Math.max(0L, nowNs - lastGlobalCaptureNs);
        if (frameDeltaNs > LOW_FPS_FRAME_THRESHOLD_NS && sinceLastGlobalNs < LOW_FPS_GLOBAL_INTERVAL_NS) {
            return;
        }
        if (sinceLastGlobalNs < INITIAL_FILL_GLOBAL_INTERVAL_NS) {
            return;
        }

        Vec3 playerEye = mc.player.getEyePosition(1.0f);
        Vec3 playerLook = mc.player.getViewVector(1.0f);
        Map<Object, Double> sourceMinDistSq = SCRATCH_SOURCE_MIN_DIST_SQ;
        sourceMinDistSq.clear();
        double maxRangeSq = UPDATE_RANGE * UPDATE_RANGE;

        try {
            for (DisplayWatcher w : WATCHERS.values()) {
                if (!w.nativeEligible || now - w.lastSeenTick > 10L || w.sourceKey == null) {
                    continue;
                }
                double distSq = 0.0;
                if (w.displayWorldPos != null) {
                    distSq = playerEye.distanceToSqr(w.displayWorldPos);
                    if (distSq > maxRangeSq) {
                        continue;
                    }
                    if (distSq > ALWAYS_VISIBLE_RANGE_SQ) {
                        Vec3 toDisplay = w.displayWorldPos.subtract(playerEye).normalize();
                        if (playerLook.dot(toDisplay) <= MIN_VIEW_DOT) {
                            continue;
                        }
                    }
                }
                Double prevMin = sourceMinDistSq.get(w.sourceKey);
                if (prevMin == null || distSq < prevMin) {
                    sourceMinDistSq.put(w.sourceKey, distSq);
                }
            }
            if (sourceMinDistSq.isEmpty()) {
                return;
            }

            boolean allowSteadyState = sinceLastGlobalNs >= MIN_GLOBAL_CAPTURE_INTERVAL_NS;
            Object bestSource = null;
            FeedTarget bestFeed = null;
            boolean bestMissingFrame = false;
            double bestScore = -1.0;

            for (Map.Entry<Object, Double> e : sourceMinDistSq.entrySet()) {
                Object src = e.getKey();
                FeedTarget f = FEEDS.get(src);
                if (f == null || !f.nativeEligible) {
                    continue;
                }
                boolean missing = !f.hasFrame || f.target == null;
                if (!missing && !allowSteadyState) {
                    continue;
                }
                long ageNs = f.lastCapturedNs == 0L ? Long.MAX_VALUE / 4L : Math.max(0L, nowNs - f.lastCapturedNs);
                if (!missing && ageNs < MIN_PER_FEED_INTERVAL_NS) {
                    continue;
                }
                double dist = Math.sqrt(e.getValue());
                double score = missing
                        ? (1.0 / (1.0 + dist))
                        : ((double) ageNs / (1.0 + 0.04 * dist));
                if (bestSource == null
                        || (missing && !bestMissingFrame)
                        || (missing == bestMissingFrame && score > bestScore)) {
                    bestSource = src;
                    bestFeed = f;
                    bestMissingFrame = missing;
                    bestScore = score;
                }
            }
            if (bestSource == null || bestFeed == null) {
                return;
            }

            List<FeedTarget> targets = Collections.singletonList(bestFeed);
            isRenderingFeed = true;
            try {
                if (handler.capture(mc, bestSource, targets, nowNs)) {
                    lastGlobalCaptureNs = nowNs;
                }
            } catch (Throwable t) {
                System.err.println("[VisionCore/CoreFeedManager] Native CCTV capture failed (pausing 10s): " + t);
                disabledUntilTick = now + 200L;
                bestFeed.hasFrame = false;
            } finally {
                isRenderingFeed = false;
            }
        } finally {
            sourceMinDistSq.clear();
        }
    }

    private static void evictOldestFeed() {
        Object oldestKey = null;
        long oldestSeen = Long.MAX_VALUE;
        for (Map.Entry<Object, FeedTarget> e : FEEDS.entrySet()) {
            if (e.getValue().lastSeenTick < oldestSeen) {
                oldestSeen = e.getValue().lastSeenTick;
                oldestKey = e.getKey();
            }
        }
        if (oldestKey != null) {
            FeedTarget removed = FEEDS.remove(oldestKey);
            if (removed != null) {
                removed.destroyTarget();
            }
            Object evicted = oldestKey;
            WATCHERS.values().removeIf(w -> evicted.equals(w.sourceKey));
        }
    }

    /**
     * Releases all FBOs and clears both native feed targets and {@link RemoteSceneRenderer} caches.
     * Safe to call on disconnect or client shutdown.
     */
    public static void clear() {
        for (FeedTarget f : FEEDS.values()) {
            f.destroyTarget();
        }
        FEEDS.clear();
        WATCHERS.clear();
        RemoteSceneRenderer.clear();
        fpvReturnGraceUntilMs = 0L;
        lastFrameNs = 0L;
        lastGlobalCaptureNs = 0L;
        disabledUntilTick = 0L;
    }
}
