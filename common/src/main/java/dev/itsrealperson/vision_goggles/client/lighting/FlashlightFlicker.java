package dev.itsrealperson.vision_goggles.client.lighting;

/**
 * Deterministic, smooth tactical micro-flicker for flashlights when battery drops
 * below 15% or when the bearer takes damage ({@code hurtTime > 0}).
 */
public final class FlashlightFlicker {
    public static final float LOW_BATTERY_THRESHOLD = 0.15f;
    public static final float MIN_INTENSITY = 0.20f;
    public static final float MAX_INTENSITY = 1.0f;

    private FlashlightFlicker() {}

    /**
     * Computes the flashlight intensity multiplier in {@code [0.20, 1.0]}.
     *
     * @param batteryFraction remaining battery in {@code [0.0, 1.0]}
     * @param hurtTime        player {@code hurtTime} ticks ({@code > 0} when recently damaged)
     * @param nanoTime        monotonic timestamp in nanoseconds
     * @return intensity multiplier in {@code [0.20, 1.0]}
     */
    public static float getIntensityMultiplier(float batteryFraction, int hurtTime, long nanoTime) {
        boolean lowBattery = batteryFraction < LOW_BATTERY_THRESHOLD;
        boolean damaged = hurtTime > 0;
        if (!lowBattery && !damaged) {
            return MAX_INTENSITY;
        }

        double t = nanoTime * 1e-9;
        // Multi-harmonic deterministic wave in [0, 1]
        double wave = 0.50 + 0.25 * Math.sin(t * 27.0)
                + 0.15 * Math.sin(t * 61.0 + 1.3)
                + 0.10 * Math.sin(t * 113.0 + 2.7);
        float normalizedWave = (float) Math.max(0.0, Math.min(1.0, wave));

        float severity = 0.0f;
        if (lowBattery) {
            float clampedBat = Math.max(0.0f, Math.min(LOW_BATTERY_THRESHOLD, batteryFraction));
            float batSeverity = 0.35f + 0.65f * (1.0f - (clampedBat / LOW_BATTERY_THRESHOLD));
            severity = Math.max(severity, batSeverity);
        }
        if (damaged) {
            float hurtSeverity = Math.min(1.0f, 0.55f + (hurtTime / 10.0f) * 0.45f);
            severity = Math.max(severity, hurtSeverity);
        }

        // Modulate intensity down from 1.0 towards MIN_INTENSITY based on severity & wave
        float dip = severity * (1.0f - normalizedWave) * (MAX_INTENSITY - MIN_INTENSITY);
        float result = MAX_INTENSITY - dip;
        return Math.max(MIN_INTENSITY, Math.min(MAX_INTENSITY, result));
    }
}
