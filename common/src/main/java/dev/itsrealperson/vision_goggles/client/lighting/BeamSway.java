package dev.itsrealperson.vision_goggles.client.lighting;

import org.joml.Vector3f;

/**
 * FPS-independent exponentially damped spring inertia (1 - exp(-14 * dt))
 * plus subtle walking micro-bobbing for the local player's flashlight beam.
 */
public class BeamSway {
    public static final float DAMPING_RATE = 14.0f;
    private static final float MAX_DT_SECONDS = 0.1f;

    private final Vector3f currentDir = new Vector3f(0f, 0f, 1f);
    private boolean initialized = false;
    private long lastNanoTime = 0L;
    private float walkPhase = 0f;

    public void reset() {
        this.initialized = false;
        this.lastNanoTime = 0L;
        this.walkPhase = 0f;
    }

    /**
     * Updates the smoothed beam direction and writes the result into {@code outDir}.
     *
     * @param targetDir normalized target look direction
     * @param up        camera up vector (for vertical walk bobbing)
     * @param right     camera right vector (for horizontal walk bobbing)
     * @param walkSpeed horizontal player speed in blocks/tick (0 when stationary)
     * @param nanoTime  current {@link System#nanoTime()}
     * @param outDir    destination vector (may be the same instance as {@code targetDir})
     * @return {@code outDir}
     */
    public Vector3f update(Vector3f targetDir, Vector3f up, Vector3f right, float walkSpeed, long nanoTime, Vector3f outDir) {
        if (!initialized) {
            currentDir.set(targetDir).normalize();
            lastNanoTime = nanoTime;
            initialized = true;
            return outDir.set(currentDir);
        }

        float dt = (nanoTime - lastNanoTime) * 1e-9f;
        lastNanoTime = nanoTime;
        if (dt < 0f) dt = 0f;
        if (dt > MAX_DT_SECONDS) dt = MAX_DT_SECONDS;

        float alpha = 1.0f - (float) Math.exp(-DAMPING_RATE * dt);
        currentDir.lerp(targetDir, alpha);
        if (currentDir.lengthSquared() > 1e-6f) {
            currentDir.normalize();
        } else {
            currentDir.set(targetDir).normalize();
        }

        outDir.set(currentDir);

        float clampedSpeed = Math.min(Math.max(walkSpeed, 0f), 1.0f);
        if (clampedSpeed > 0.01f && up != null && right != null) {
            walkPhase += dt * (7.5f + clampedSpeed * 4.5f);
            float bobX = (float) Math.sin(walkPhase) * 0.008f * clampedSpeed;
            float bobY = (float) Math.abs(Math.cos(walkPhase)) * 0.006f * clampedSpeed;
            outDir.fma(bobX, right).fma(bobY, up);
            if (outDir.lengthSquared() > 1e-6f) {
                outDir.normalize();
            }
        }

        return outDir;
    }

    public Vector3f getCurrentDir(Vector3f dest) {
        return dest.set(currentDir);
    }
}
