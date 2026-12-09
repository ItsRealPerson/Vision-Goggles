package dev.itsrealperson.vision_goggles.client.lighting;

import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Exponentially smooths remote player flashlight positions and directions (FPS-independent)
 * to eliminate 20 Hz network jitter in multiplayer.
 */
public final class RemoteBeamSmoother {
    public static final RemoteBeamSmoother INSTANCE = new RemoteBeamSmoother();

    private static final double SMOOTH_RATE = 18.0;
    private static final double MIN_DT_SEC = 0.001;
    private static final double MAX_DT_SEC = 0.100;
    private static final float SNAP_DIR_DOT = 0.85f;
    private static final double SNAP_POS_DIST_SQ = 9.0;

    public static final class SmoothedPose {
        public double x;
        public double y;
        public double z;
        public float dx;
        public float dy;
        public float dz;
        long lastNanos;

        SmoothedPose(double x, double y, double z, float dx, float dy, float dz, long nowNanos) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
            this.lastNanos = nowNanos;
        }
    }

    private final Map<UUID, SmoothedPose> poses = new HashMap<>();
    private final Set<UUID> seenThisFrame = new HashSet<>();

    public RemoteBeamSmoother() {
    }

    /**
     * Derives a stable per-slot UUID from a player UUID so multiple simultaneous flashlights
     * on the same remote player (e.g. helmet + handheld) smooth independently.
     */
    public static UUID slotKey(UUID playerId, int slotOrdinal) {
        if (playerId == null) return null;
        return new UUID(playerId.getMostSignificantBits(),
                playerId.getLeastSignificantBits() ^ ((long) slotOrdinal * 0x9E3779B97F4A7C15L));
    }

    /**
     * Smooths a remote light pose using FPS-independent exponential smoothing {@code 1 - exp(-18 * dt)}.
     */
    public SmoothedPose smooth(UUID id, double rawX, double rawY, double rawZ,
                               float rawDx, float rawDy, float rawDz, long nowNanos) {
        float lenSq = rawDx * rawDx + rawDy * rawDy + rawDz * rawDz;
        float ndx = rawDx;
        float ndy = rawDy;
        float ndz = rawDz;
        if (lenSq > 1e-8f) {
            float inv = (float) (1.0 / Math.sqrt(lenSq));
            ndx *= inv;
            ndy *= inv;
            ndz *= inv;
        } else {
            ndx = 0.0f;
            ndy = 0.0f;
            ndz = 1.0f;
        }

        if (id == null) {
            return new SmoothedPose(rawX, rawY, rawZ, ndx, ndy, ndz, nowNanos);
        }

        seenThisFrame.add(id);
        SmoothedPose pose = poses.get(id);
        if (pose == null) {
            pose = new SmoothedPose(rawX, rawY, rawZ, ndx, ndy, ndz, nowNanos);
            poses.put(id, pose);
            return pose;
        }

        double dtSec = (nowNanos - pose.lastNanos) * 1.0e-9;
        if (dtSec < MIN_DT_SEC) dtSec = MIN_DT_SEC;
        else if (dtSec > MAX_DT_SEC) dtSec = MAX_DT_SEC;
        pose.lastNanos = nowNanos;

        double ox = rawX - pose.x;
        double oy = rawY - pose.y;
        double oz = rawZ - pose.z;
        double posDistSq = ox * ox + oy * oy + oz * oz;
        float dot = pose.dx * ndx + pose.dy * ndy + pose.dz * ndz;

        if (posDistSq > SNAP_POS_DIST_SQ || dot < SNAP_DIR_DOT) {
            pose.x = rawX;
            pose.y = rawY;
            pose.z = rawZ;
            pose.dx = ndx;
            pose.dy = ndy;
            pose.dz = ndz;
            return pose;
        }

        double alpha = 1.0 - Math.exp(-SMOOTH_RATE * dtSec);
        pose.x += ox * alpha;
        pose.y += oy * alpha;
        pose.z += oz * alpha;

        float fAlpha = (float) alpha;
        float sx = pose.dx + (ndx - pose.dx) * fAlpha;
        float sy = pose.dy + (ndy - pose.dy) * fAlpha;
        float sz = pose.dz + (ndz - pose.dz) * fAlpha;
        float sLenSq = sx * sx + sy * sy + sz * sz;
        if (sLenSq > 1e-8f) {
            float inv = (float) (1.0 / Math.sqrt(sLenSq));
            pose.dx = sx * inv;
            pose.dy = sy * inv;
            pose.dz = sz * inv;
        } else {
            pose.dx = ndx;
            pose.dy = ndy;
            pose.dz = ndz;
        }
        return pose;
    }

    /**
     * Builds an orthonormal (up, right) basis from a normalized direction vector.
     */
    public static void buildBasis(Vector3f dir, Vector3f outUp, Vector3f outRight) {
        float refX = 0.0f, refY = 1.0f, refZ = 0.0f;
        if (Math.abs(dir.y) > 0.96f) {
            refY = 0.0f;
            refZ = 1.0f;
        }
        // right = normalize(cross(ref, dir))
        float rx = refY * dir.z - refZ * dir.y;
        float ry = refZ * dir.x - refX * dir.z;
        float rz = refX * dir.y - refY * dir.x;
        float rLen = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (rLen > 1e-6f) {
            rx /= rLen;
            ry /= rLen;
            rz /= rLen;
        } else {
            rx = 1.0f;
            ry = 0.0f;
            rz = 0.0f;
        }
        outRight.set(rx, ry, rz);
        // up = cross(dir, right)
        outUp.set(
                dir.y * rz - dir.z * ry,
                dir.z * rx - dir.x * rz,
                dir.x * ry - dir.y * rx
        ).normalize();
    }

    /**
     * Removes any tracked remote lights that were not updated in the current frame.
     */
    public void pruneUnseen() {
        if (poses.size() > seenThisFrame.size()) {
            poses.keySet().retainAll(seenThisFrame);
        }
        seenThisFrame.clear();
    }

    /**
     * Clears all smoothed state (call on disconnect or world change).
     */
    public void clear() {
        poses.clear();
        seenThisFrame.clear();
    }

    public int trackedCount() {
        return poses.size();
    }
}
