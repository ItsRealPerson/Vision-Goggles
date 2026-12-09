package dev.itsrealperson.vision_goggles.client.lighting;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Fast cone-sphere frustum culling and dynamic shadow-tile budgeting for flashlights.
 */
public final class FlashlightVisibility {
    public static final int DEFAULT_MAX_ACTIVE_LIGHTS = 64;
    /** Configurable GPU cap for simultaneous active lights uploaded to the RGBA32F light texture. */
    public static volatile int maxActiveLights = DEFAULT_MAX_ACTIVE_LIGHTS;

    private static final float QUARTER_PI = (float) (Math.PI * 0.25);
    private static final float MAX_HALF_ANGLE = (float) (Math.PI * 0.48);

    private FlashlightVisibility() {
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
