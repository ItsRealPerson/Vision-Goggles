package dev.itsrealperson.vision_goggles.client.lighting;

/**
 * Deterministic tactical micro-glitch flicker for flashlights when battery drops
 * below 15% or when the bearer takes damage ({@code hurtTime > 0}).
 *
 * <p>Uses sparse, brief electrical dropouts separated by rock-steady {@code 1.0}
 * plateaus rather than a continuous sine wave, avoiding rhythmic pulsing.</p>
 */
public final class FlashlightFlicker {
    public static final float LOW_BATTERY_THRESHOLD = 0.15f;
    public static final float MIN_INTENSITY = 0.20f;
    public static final float MAX_INTENSITY = 1.0f;

    /** Window length (seconds) between potential low-battery micro-glitches. */
    private static final double LOW_BATTERY_WINDOW_SEC = 2.4;
    /** Duration (seconds) of a single crisp low-battery dropout pulse. */
    private static final double LOW_BATTERY_GLITCH_SEC = 0.065;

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
        float result = MAX_INTENSITY;

        if (lowBattery) {
            float clampedBat = Math.max(0.0f, Math.min(LOW_BATTERY_THRESHOLD, batteryFraction));
            float criticality = 1.0f - (clampedBat / LOW_BATTERY_THRESHOLD); // 0 at 15%, 1 at 0%
            // Sparse deterministic micro-glitch window: steady 1.0 for ~95%+ of the time
            long windowIdx = (long) Math.floor(t / LOW_BATTERY_WINDOW_SEC);
            double localT = t - (windowIdx * LOW_BATTERY_WINDOW_SEC);
            double hash = hashUnit(windowIdx);
            // Place a brief dropout at a deterministic offset inside each window
            double glitchStart = 0.35 + hash * (LOW_BATTERY_WINDOW_SEC - 0.70);
            float dipEnvelope = pulseEnvelope(localT, glitchStart, LOW_BATTERY_GLITCH_SEC);
            // Critical battery (< 6%) adds a crisp secondary micro-blip right after the first
            if (criticality > 0.60f) {
                float secondBlip = pulseEnvelope(localT, glitchStart + 0.11, 0.045) * 0.75f;
                dipEnvelope = Math.max(dipEnvelope, secondBlip);
            }
            if (dipEnvelope > 0.0f) {
                float batSeverity = 0.30f + 0.70f * criticality;
                float dip = batSeverity * dipEnvelope * (MAX_INTENSITY - MIN_INTENSITY);
                result = Math.min(result, MAX_INTENSITY - dip);
            }
        }

        if (damaged) {
            // Brief crisp electrical jolt while hurtTime > 0 (lasts <= 0.5s)
            double phase = (t * 18.0) - Math.floor(t * 18.0);
            float jolt = (phase < 0.35) ? 1.0f : 0.0f;
            float hurtSeverity = Math.min(1.0f, 0.55f + (hurtTime / 10.0f) * 0.45f);
            float dip = hurtSeverity * jolt * (MAX_INTENSITY - MIN_INTENSITY);
            result = Math.min(result, MAX_INTENSITY - dip);
        }

        return Math.max(MIN_INTENSITY, Math.min(MAX_INTENSITY, result));
    }

    private static float pulseEnvelope(double localT, double start, double duration) {
        double dt = localT - start;
        if (dt <= 0.0 || dt >= duration) {
            return 0.0f;
        }
        // Smooth raised-cosine micro-blip so it doesn't alias harshly across framerates
        double u = dt / duration;
        return (float) Math.sin(u * Math.PI);
    }

    private static double hashUnit(long n) {
        long x = n * 0x9E3779B97F4A7C15L;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL;
        x = x ^ (x >>> 31);
        return ((x >>> 11) * (1.0 / (1L << 53)));
    }
}
