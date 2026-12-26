package dev.itsrealperson.vision_core.client.gui.minigame;

/**
 * Pure-math easing functions for minigame animations.
 * All functions clamp input {@code t} to {@code [0, 1]} and guarantee
 * {@code f(0) == 0.0f} and {@code f(1) == 1.0f}.
 */
public final class Ease {
    public static final float DEFAULT_BACK_OVERSHOOT = 1.70158f;

    private Ease() {}

    public static float clamp01(float t) {
        if (t <= 0.0f) return 0.0f;
        if (t >= 1.0f) return 1.0f;
        return t;
    }

    public static float outCubic(float t) {
        if (t <= 0.0f) return 0.0f;
        if (t >= 1.0f) return 1.0f;
        float inv = 1.0f - t;
        return 1.0f - inv * inv * inv;
    }

    public static float inOutSine(float t) {
        if (t <= 0.0f) return 0.0f;
        if (t >= 1.0f) return 1.0f;
        return (float) (-(Math.cos(Math.PI * t) - 1.0) * 0.5);
    }

    public static float outBack(float t) {
        return outBack(t, DEFAULT_BACK_OVERSHOOT);
    }

    public static float outBack(float t, float s) {
        if (t <= 0.0f) return 0.0f;
        if (t >= 1.0f) return 1.0f;
        float c3 = s + 1.0f;
        float tm1 = t - 1.0f;
        return 1.0f + c3 * tm1 * tm1 * tm1 + s * tm1 * tm1;
    }

    public static float outElastic(float t) {
        if (t <= 0.0f) return 0.0f;
        if (t >= 1.0f) return 1.0f;
        double c4 = (2.0 * Math.PI) / 3.0;
        return (float) (Math.pow(2.0, -10.0 * t) * Math.sin((t * 10.0 - 0.75) * c4) + 1.0);
    }

    public static float outBounce(float t) {
        if (t <= 0.0f) return 0.0f;
        if (t >= 1.0f) return 1.0f;
        final float n1 = 7.5625f;
        final float d1 = 2.75f;
        if (t < 1.0f / d1) {
            return n1 * t * t;
        } else if (t < 2.0f / d1) {
            float u = t - 1.5f / d1;
            return n1 * u * u + 0.75f;
        } else if (t < 2.5f / d1) {
            float u = t - 2.25f / d1;
            return n1 * u * u + 0.9375f;
        } else {
            float u = t - 2.625f / d1;
            return n1 * u * u + 0.984375f;
        }
    }
}
