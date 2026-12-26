package dev.itsrealperson.vision_core.client.gui.minigame;

/**
 * Dual-frequency damped sinusoidal screen shake (zero per-frame allocations).
 * Typical duration: 0.25s – 0.35s.
 */
public final class ScreenShake {
    private static final float DEFAULT_DURATION = 0.28f;
    private static final float DECAY_RATE = 5.5f;

    private float intensity = 0.0f;
    private float duration = 0.0f;
    private float elapsed = 0.0f;
    private float offsetX = 0.0f;
    private float offsetY = 0.0f;
    private boolean enabled = true;

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            reset();
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void trigger(float intensity, float duration) {
        if (!enabled || intensity <= 0.0f) return;
        float resolvedDuration = (duration > 0.0f) ? duration : DEFAULT_DURATION;
        if (intensity >= this.intensity || !isActive()) {
            this.intensity = intensity;
            this.duration = resolvedDuration;
            this.elapsed = 0.0f;
        } else {
            this.duration = Math.max(this.duration - this.elapsed, resolvedDuration);
            this.elapsed = 0.0f;
        }
    }

    public void update(float dt) {
        if (dt <= 0.0f) return;
        if (duration <= 0.0f || intensity <= 0.0f) {
            offsetX = 0.0f;
            offsetY = 0.0f;
            return;
        }
        elapsed += dt;
        if (elapsed >= duration) {
            reset();
            return;
        }
        float progress = elapsed / duration;
        float env = (float) Math.exp(-DECAY_RATE * progress) * (1.0f - progress);
        float amp = intensity * env;
        float sx = (float) (0.65 * Math.sin(elapsed * 73.0) + 0.35 * Math.sin(elapsed * 119.0 + 1.3));
        float sy = (float) (0.65 * Math.cos(elapsed * 89.0 + 0.7) + 0.35 * Math.sin(elapsed * 137.0));
        offsetX = sx * amp;
        offsetY = sy * amp;
    }

    public float getOffsetX() {
        return offsetX;
    }

    public float getOffsetY() {
        return offsetY;
    }

    public boolean isActive() {
        return duration > 0.0f && intensity > 0.0f && elapsed < duration;
    }

    public void reset() {
        intensity = 0.0f;
        duration = 0.0f;
        elapsed = 0.0f;
        offsetX = 0.0f;
        offsetY = 0.0f;
    }
}
