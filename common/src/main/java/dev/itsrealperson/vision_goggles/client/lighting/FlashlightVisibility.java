package dev.itsrealperson.vision_goggles.client.lighting;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Fast cone-sphere frustum culling and dynamic FPS-driven budgeting for flashlights,
 * volumetric beams, and 4x4 shadow atlas tiles.
 */
public final class FlashlightVisibility {
    public static final int MIN_ACTIVE_LIGHTS = 64;
    public static final int MAX_ACTIVE_LIGHTS = 128;
    public static final int DEFAULT_MAX_ACTIVE_LIGHTS = MAX_ACTIVE_LIGHTS;

    public static final int MIN_VOLUMETRIC_LIGHTS = 8;
    public static final int MAX_VOLUMETRIC_LIGHTS = 24;
    public static final int DEFAULT_MAX_VOLUMETRIC_LIGHTS = MAX_VOLUMETRIC_LIGHTS;

    public static final int MIN_VOLUMETRIC_STEPS = 8;
    public static final int MAX_VOLUMETRIC_STEPS = 16;
    public static final int DEFAULT_VOLUMETRIC_STEPS = MAX_VOLUMETRIC_STEPS;

    public static final int MIN_SHADOW_LIGHTS = 4;
    public static final int MAX_SHADOW_LIGHTS = 16;
    public static final int DEFAULT_MAX_SHADOW_LIGHTS = MAX_SHADOW_LIGHTS;

    /** Frame time EMA threshold above which quality steps down (below ~35 FPS). */
    public static final float SCALE_DOWN_FRAME_MS = 28.0f;
    /** Frame time EMA threshold below which quality steps up (above ~54 FPS). */
    public static final float SCALE_UP_FRAME_MS = 18.5f;
    private static final float EMA_ALPHA = 0.12f;
    private static final int ADJUST_COOLDOWN_FRAMES = 10;

    // Discrete smooth quality tiers: 0 (min) -> 4 (max)
    // Upper tiers reduce volumetric beams/steps and shadow tiles before trimming active lights.
    private static final int[] TIER_ACTIVE_LIGHTS = {64, 96, 128, 128, 128};
    private static final int[] TIER_VOL_LIGHTS    = {8, 10, 14, 18, 24};
    private static final int[] TIER_VOL_STEPS     = {8, 10, 12, 14, 16};
    private static final int[] TIER_SHADOW_LIGHTS = {4, 6, 8, 12, 16};
    private static final int MAX_TIER = TIER_ACTIVE_LIGHTS.length - 1;

    /** Dynamic GPU cap for simultaneous active lights uploaded to the RGBA32F light texture (64..128). */
    public static volatile int maxActiveLights = DEFAULT_MAX_ACTIVE_LIGHTS;
    /** Dynamic GPU cap for simultaneous volumetric beams (8..24). */
    public static volatile int maxVolumetricLights = DEFAULT_MAX_VOLUMETRIC_LIGHTS;
    /** Dynamic raymarch step count for volumetric beams (8..16). */
    public static volatile int volumetricSteps = DEFAULT_VOLUMETRIC_STEPS;
    /** Dynamic GPU cap for simultaneous 4x4 shadow atlas tiles (4..16). */
    public static volatile int maxShadowLights = DEFAULT_MAX_SHADOW_LIGHTS;

    private static volatile Frustum activeFrustum;

    private static int currentTier = MAX_TIER;
    private static float emaFrameTimeMs = 16.0f;
    private static long lastFrameNanos = 0L;
    private static int cooldownFrames = 0;

    private static final float QUARTER_PI = (float) (Math.PI * 0.25);
    private static final float MAX_HALF_ANGLE = (float) (Math.PI * 0.48);

    private FlashlightVisibility() {
    }

    /**
     * Records the elapsed time since the previous render frame and smoothly adjusts
     * active light, volumetric, and shadow budgets using EMA + hysteresis.
     */
    public static void recordFrame() {
        long now = System.nanoTime();
        if (lastFrameNanos != 0L) {
            float dtMs = (now - lastFrameNanos) * 1.0e-6f;
            if (dtMs >= 0.5f && dtMs <= 250.0f) {
                recordFrameTimeMs(dtMs);
            }
        }
        lastFrameNanos = now;
    }

    /**
     * Feeds a measured frame duration (in milliseconds) into the EMA + hysteresis scaler.
     * Steps down smoothly when EMA exceeds {@value #SCALE_DOWN_FRAME_MS} ms (below ~35 FPS)
     * and steps back up when EMA drops below {@value #SCALE_UP_FRAME_MS} ms (above ~54 FPS).
     */
    public static void recordFrameTimeMs(float frameTimeMs) {
        if (!Float.isFinite(frameTimeMs) || frameTimeMs <= 0.0f) {
            return;
        }
        float clamped = Math.max(1.0f, Math.min(100.0f, frameTimeMs));
        emaFrameTimeMs += (clamped - emaFrameTimeMs) * EMA_ALPHA;

        if (cooldownFrames > 0) {
            cooldownFrames--;
            return;
        }

        if (emaFrameTimeMs > SCALE_DOWN_FRAME_MS && currentTier > 0) {
            currentTier--;
            applyTier(currentTier);
            cooldownFrames = ADJUST_COOLDOWN_FRAMES;
        } else if (emaFrameTimeMs < SCALE_UP_FRAME_MS && currentTier < MAX_TIER) {
            currentTier++;
            applyTier(currentTier);
            cooldownFrames = ADJUST_COOLDOWN_FRAMES;
        }
    }

    /**
     * Resets the dynamic FPS budget scaler back to maximum quality (128 / 24 / 16 / 16).
     */
    public static void resetDynamicBudget() {
        currentTier = MAX_TIER;
        emaFrameTimeMs = 16.0f;
        lastFrameNanos = 0L;
        cooldownFrames = 0;
        applyTier(currentTier);
    }

    private static void applyTier(int tier) {
        int t = Math.max(0, Math.min(MAX_TIER, tier));
        maxActiveLights = TIER_ACTIVE_LIGHTS[t];
        maxVolumetricLights = TIER_VOL_LIGHTS[t];
        volumetricSteps = TIER_VOL_STEPS[t];
        maxShadowLights = TIER_SHADOW_LIGHTS[t];
    }

    public static float getEmaFrameTimeMs() {
        return emaFrameTimeMs;
    }

    public static int getQualityTier() {
        return currentTier;
    }

    /**
     * Stores the camera frustum captured at the start of {@code LevelRenderer.renderLevel}
     * so frame light emitters can frustum-cull spotlights before uploading them.
     */
    public static void setActiveFrustum(Frustum frustum) {
        activeFrustum = frustum;
    }

    /**
     * Returns the most recently captured camera frustum for the current render frame, or {@code null}.
     */
    public static Frustum getActiveFrustum() {
        return activeFrustum;
    }

    /**
     * Computes a tight bounding sphere {@code [cx, cy, cz, radius]} enclosing a spotlight cone.
     */
    public static double[] computeConeBoundingSphere(double ox, double oy, double oz,
                                                     double dx, double dy, double dz,
                                                     float range, float coneOuterRad) {
        double r = Math.max(0.25, range);
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double ndx = len > 1e-6 ? dx / len : 0.0;
        double ndy = len > 1e-6 ? dy / len : 0.0;
        double ndz = len > 1e-6 ? dz / len : 1.0;

        float angle = Math.max(0.05f, Math.min(MAX_HALF_ANGLE, coneOuterRad));
        double centerDist;
        double radius;
        if (angle > QUARTER_PI) {
            centerDist = r * Math.cos(angle);
            radius = r * Math.sin(angle);
        } else {
            double cosA = Math.cos(angle);
            centerDist = r / (2.0 * cosA);
            radius = centerDist;
        }
        // Small safety pad so grazing beams never pop
        radius += 0.5;
        return new double[]{
                ox + ndx * centerDist,
                oy + ndy * centerDist,
                oz + ndz * centerDist,
                radius
        };
    }

    /**
     * Builds the world-space AABB enclosing the cone's bounding sphere.
     */
    public static AABB computeConeBounds(Vec3 origin, Vec3 dir, float range, float coneOuterRad) {
        double[] sphere = computeConeBoundingSphere(
                origin.x, origin.y, origin.z,
                dir.x, dir.y, dir.z,
                range, coneOuterRad
        );
        double cx = sphere[0], cy = sphere[1], cz = sphere[2], rad = sphere[3];
        return new AABB(cx - rad, cy - rad, cz - rad, cx + rad, cy + rad, cz + rad);
    }

    /**
     * Tests whether a spotlight cone is potentially visible inside the camera frustum.
     */
    public static boolean isConeVisible(Frustum frustum, Vec3 origin, Vec3 dir, float range, float coneOuterRad) {
        if (frustum == null || origin == null || dir == null) {
            return true;
        }
        if (range <= 0.05f) {
            return false;
        }
        AABB bounds = computeConeBounds(origin, dir, range, coneOuterRad);
        return frustum.isVisible(bounds);
    }

    /**
     * Adapts the active shadow-tile budget based on current client FPS.
     */
    public static int computeDynamicShadowBudget(int currentFps, int maxTiles) {
        int cap = Math.max(1, maxTiles);
        if (currentFps <= 0) {
            return cap;
        }
        if (currentFps < 25) {
            return 1;
        }
        if (currentFps < 40) {
            return Math.min(2, cap);
        }
        if (currentFps < 55) {
            return Math.min(3, cap);
        }
        return cap;
    }
}
