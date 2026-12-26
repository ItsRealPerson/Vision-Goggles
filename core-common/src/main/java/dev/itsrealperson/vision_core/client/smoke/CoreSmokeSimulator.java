package dev.itsrealperson.vision_core.client.smoke;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Generic world-space 3D volumetric smoke puff simulator for Vision Core.
 *
 * <p>Decoupled from specific items or entities: any emitter is identified by an arbitrary
 * {@code int sourceId}. Puffs are anchored in world coordinates when emitted:</p>
 * <ul>
 *     <li>While an emitter is falling or moving, puffs stay behind in mid-air where they were emitted,
 *     forming a continuous top-to-bottom smoke trail whose upper puffs dissipate first.</li>
 *     <li>Once the emitter settles on the ground (or remains low-speed for 3 consecutive ticks),
 *     stratified golden-spiral puffs fill and sustain a dense CS2-style ~11–13 block curtain
 *     ({@link #CLOUD_RADIUS} = 6.4m) clipped against solid blocks.</li>
 *     <li>Provides geometric line-of-sight occlusion ({@link #isOccludedBySmoke}) and camera
 *     immersion alpha ({@link #getSmokeImmersionAlpha}) queries for thermal/NVG/HUD systems.</li>
 * </ul>
 */
public final class CoreSmokeSimulator {

    public static final int MAX_TOTAL_PUFFS = 1280;
    public static final int TARGET_STATIONARY_PUFFS = 168;
    public static final float CLOUD_RADIUS = 6.4f;
    public static final float CLOUD_HEIGHT = 3.05f;

    /** Default neutral tactical smoke tint (light cool-gray). */
    public static final float DEFAULT_SMOKE_R = 0.96f;
    public static final float DEFAULT_SMOKE_G = 0.98f;
    public static final float DEFAULT_SMOKE_B = 1.00f;

    private static final int DEFAULT_MAX_SMOKE_TICKS = 320;
    private static final int SHELL_SLOTS = 168;
    private static final float[] SHELL_DIR_X = new float[SHELL_SLOTS];
    private static final float[] SHELL_DIR_Z = new float[SHELL_SLOTS];
    private static final float[] SHELL_RADIAL = new float[SHELL_SLOTS];
    private static final float[] SHELL_HEIGHT = new float[SHELL_SLOTS];

    static {
        Random rng = new Random(0x5A0C_E204L);
        double goldenAngle = Math.PI * (3.0 - Math.sqrt(5.0));
        for (int i = 0; i < SHELL_SLOTS; i++) {
            float hNorm = (i + 0.5f) / SHELL_SLOTS;
            // Flat-bottomed wide CS2 tactical curtain: full horizontal width from ground skirt to player eye height,
            // then smooth wide domed crown above hNorm > 0.38
            float domeProfile;
            if (hNorm <= 0.38f) {
                domeProfile = 1.0f;
            } else {
                float u = (hNorm - 0.38f) / 0.62f;
                domeProfile = (float) Math.sqrt(Math.max(0.10, 1.0 - u * u * 0.88));
            }
            // Area-uniform radial fill biased slightly outward so outer walls stay gap-free and thick
            float radialBase = (float) Math.pow(0.04 + 0.96 * rng.nextDouble(), 0.56);
            double theta = goldenAngle * i + rng.nextDouble() * 0.32;
            SHELL_DIR_X[i] = (float) Math.cos(theta);
            SHELL_DIR_Z[i] = (float) Math.sin(theta);
            SHELL_RADIAL[i] = radialBase * domeProfile;
            SHELL_HEIGHT[i] = hNorm;
        }
        // Deterministically shuffle slots so initial burst distributes evenly across base, mid-wall, outer rim, and crown
        for (int i = SHELL_SLOTS - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            swap(SHELL_DIR_X, i, j);
            swap(SHELL_DIR_Z, i, j);
            swap(SHELL_RADIAL, i, j);
            swap(SHELL_HEIGHT, i, j);
        }
    }

    private static void swap(float[] arr, int i, int j) {
        float tmp = arr[i];
        arr[i] = arr[j];
        arr[j] = tmp;
    }

    @FunctionalInterface
    public interface SolidBlockTester {
        boolean isSolid(int blockX, int blockY, int blockZ);
    }

    public static final class SmokePuff {
        public final int sourceId;
        public double x;
        public double y;
        public double z;
        public double prevX;
        public double prevY;
        public double prevZ;
        public double vx;
        public double vy;
        public double vz;
        public final float startRadius;
        public final float endRadius;
        public int age;
        public final int maxAge;
        public final float peakAlpha;
        public final float shadeJitter;
        public final float phase;
        public final float cosPhase;
        public final float sinPhase;
        public final boolean trail;
        public final float baseHeight;
        public final float r;
        public final float g;
        public final float b;
        public int cachedPackedLight = -1;
        public int lightCacheAge = -5;

        public SmokePuff(int sourceId, double x, double y, double z,
                         double vx, double vy, double vz,
                         float startRadius, float endRadius,
                         int maxAge, float peakAlpha, float shadeJitter, float phase,
                         boolean trail, float baseHeight) {
            this(sourceId, x, y, z, vx, vy, vz, startRadius, endRadius,
                    maxAge, peakAlpha, shadeJitter, phase, trail, baseHeight,
                    DEFAULT_SMOKE_R, DEFAULT_SMOKE_G, DEFAULT_SMOKE_B);
        }

        public SmokePuff(int sourceId, double x, double y, double z,
                         double vx, double vy, double vz,
                         float startRadius, float endRadius,
                         int maxAge, float peakAlpha, float shadeJitter, float phase,
                         boolean trail, float baseHeight,
                         float r, float g, float b) {
            this.sourceId = sourceId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.prevX = x;
            this.prevY = y;
            this.prevZ = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.startRadius = startRadius;
            this.endRadius = endRadius;
            this.age = 0;
            this.maxAge = Math.max(10, maxAge);
            this.peakAlpha = peakAlpha;
            this.shadeJitter = shadeJitter;
            this.phase = phase;
            this.cosPhase = (float) Math.cos(phase);
            this.sinPhase = (float) Math.sin(phase);
            this.trail = trail;
            this.baseHeight = baseHeight;
            this.r = clampColor(r, DEFAULT_SMOKE_R);
            this.g = clampColor(g, DEFAULT_SMOKE_G);
            this.b = clampColor(b, DEFAULT_SMOKE_B);
        }

        public boolean needsLightRefresh() {
            return cachedPackedLight < 0 || (age - lightCacheAge) >= 5;
        }

        public void updateCachedLight(int packedLight) {
            this.cachedPackedLight = packedLight;
            this.lightCacheAge = this.age;
        }

        public double interpX(float partialTick) {
            return prevX + (x - prevX) * partialTick;
        }

        public double interpY(float partialTick) {
            return prevY + (y - prevY) * partialTick;
        }

        public double interpZ(float partialTick) {
            return prevZ + (z - prevZ) * partialTick;
        }

        public float computeRadius(float partialTick) {
            float a = age + partialTick;
            float growTicks = trail ? 14.0f : 16.0f;
            float expand = smoothstep(0.0f, growTicks, a);
            float lifeFrac = Mth.clamp(a / (float) maxAge, 0.0f, 1.0f);
            float base = startRadius + (endRadius - startRadius) * expand;
            return base * (1.0f + 0.10f * lifeFrac);
        }

        public float computeAlpha(float partialTick) {
            float a = age + partialTick;
            float fadeIn = smoothstep(0.0f, trail ? 4.0f : 6.0f, a);
            float fadeOutStart = maxAge * (trail ? 0.45f : 0.78f);
            float fadeOut = smoothstep((float) maxAge, fadeOutStart, a);
            return Mth.clamp(peakAlpha * fadeIn * fadeOut, 0.0f, 1.0f);
        }
    }

    private static final class EmitterState {
        double lastX;
        double lastY;
        double lastZ;
        int stationaryTicks;
        int lowSpeedTicks;
        int shellCursor;
        long lastSeenTick;

        EmitterState(double x, double y, double z, long tick) {
            this.lastX = x;
            this.lastY = y;
            this.lastZ = z;
            this.lastSeenTick = tick;
        }
    }

    private final List<SmokePuff> puffs = new ArrayList<>(256);
    private final Map<Integer, EmitterState> emitters = new HashMap<>();
    private final Random random;
    private long simTick = 0L;

    public CoreSmokeSimulator() {
        this(new Random());
    }

    public CoreSmokeSimulator(long seed) {
        this(new Random(seed));
    }

    private CoreSmokeSimulator(Random random) {
        this.random = random;
    }

    public List<SmokePuff> getPuffs() {
        return Collections.unmodifiableList(puffs);
    }

    public int getPuffCount() {
        return puffs.size();
    }

    public void clear() {
        puffs.clear();
        emitters.clear();
        simTick = 0L;
    }

    /**
     * Advances all existing world-anchored puffs by one client tick, applying gentle damped drift
     * clipped against solid blocks and pruning expired puffs.
     */
    public void advancePuffs(SolidBlockTester solidTester) {
        simTick++;
        Iterator<SmokePuff> it = puffs.iterator();
        while (it.hasNext()) {
            SmokePuff puff = it.next();
            puff.prevX = puff.x;
            puff.prevY = puff.y;
            puff.prevZ = puff.z;

            puff.vx *= 0.86;
            puff.vy = puff.vy * 0.88 + (puff.trail ? 0.0022 : 0.0018);
            puff.vz *= 0.86;

            double nx = puff.x + puff.vx;
            double ny = puff.y + puff.vy;
            double nz = puff.z + puff.vz;

            int curBx = Mth.floor(puff.x);
            int curBy = Mth.floor(puff.y);
            int curBz = Mth.floor(puff.z);
            int newBx = Mth.floor(nx);
            int newBy = Mth.floor(ny);
            int newBz = Mth.floor(nz);

            boolean crossedBlock = (newBx != curBx) || (newBy != curBy) || (newBz != curBz);
            if (!crossedBlock || solidTester == null || !solidTester.isSolid(newBx, newBy, newBz)) {
                puff.x = nx;
                puff.y = ny;
                puff.z = nz;
            } else {
                puff.vx *= -0.15;
                puff.vy *= -0.10;
                puff.vz *= -0.15;
            }

            puff.age++;
            if (puff.age >= puff.maxAge) {
                it.remove();
            }
        }

        if ((simTick & 15L) == 0L && !emitters.isEmpty()) {
            emitters.values().removeIf(state -> (simTick - state.lastSeenTick) > 40L);
        }
    }

    /**
     * Emits world-anchored puffs from a generic continuous smoke source using default tactical smoke color.
     */
    public void emitSmokePuffs(int sourceId, double x, double y, double z,
                               boolean restingOnGround, float cloudScale,
                               SolidBlockTester solidTester) {
        emitSmokePuffs(sourceId, x, y, z, restingOnGround, 0, DEFAULT_MAX_SMOKE_TICKS,
                cloudScale, DEFAULT_SMOKE_R, DEFAULT_SMOKE_G, DEFAULT_SMOKE_B, solidTester);
    }

    /**
     * Emits world-anchored puffs from a generic continuous smoke source with custom RGB color tint.
     */
    public void emitSmokePuffs(int sourceId, double x, double y, double z,
                               boolean restingOnGround, float cloudScale,
                               float r, float g, float b,
                               SolidBlockTester solidTester) {
        emitSmokePuffs(sourceId, x, y, z, restingOnGround, 0, DEFAULT_MAX_SMOKE_TICKS,
                cloudScale, r, g, b, solidTester);
    }

    /**
     * Emits world-anchored puffs from a timed smoke source (such as a grenade or canister) with
     * configurable lifetime tapering, stationary cloud scale, and RGB tint.
     */
    public void emitSmokePuffs(int sourceId, double x, double y, double z,
                               boolean restingOnGround, int smokeAge, int maxSmokeTicks,
                               float cloudScale, float r, float g, float b,
                               SolidBlockTester solidTester) {
        float scale = Mth.clamp(Float.isNaN(cloudScale) || Float.isInfinite(cloudScale) ? 1.0f : cloudScale, 0.75f, 1.50f);
        float cr = clampColor(r, DEFAULT_SMOKE_R);
        float cg = clampColor(g, DEFAULT_SMOKE_G);
        float cb = clampColor(b, DEFAULT_SMOKE_B);
        int remaining = maxSmokeTicks - smokeAge;
        EmitterState state = emitters.get(sourceId);
        if (state == null) {
            state = new EmitterState(x, y, z, simTick);
            emitters.put(sourceId, state);
        }

        double dx = x - state.lastX;
        double dy = y - state.lastY;
        double dz = z - state.lastZ;
        double speed = Math.sqrt(dx * dx + dy * dy + dz * dz);
        boolean lowSpeed = speed <= 0.08 && Math.abs(dy) <= 0.05;
        if (lowSpeed) {
            state.lowSpeedTicks++;
        } else {
            state.lowSpeedTicks = 0;
        }
        // Fallback to stationary mode once position is stable for 3 consecutive ticks
        // (handles projectiles that call setPos() instead of Entity.move() and report onGround=false).
        boolean stationary = (restingOnGround && speed <= 0.10 && Math.abs(dy) <= 0.06)
                || state.lowSpeedTicks >= 3;
        boolean moving = !stationary;

        // Stop spawning fresh puffs in the final ~1.4s so existing puffs dissipate cleanly at maxSmokeTicks
        if (remaining > 28) {
            if (moving) {
                state.stationaryTicks = 0;
                emitFallingTrail(sourceId, state.lastX, state.lastY, state.lastZ, dx, dy, dz,
                        speed, remaining, cr, cg, cb, solidTester);
            } else {
                state.stationaryTicks++;
                emitStationaryCloud(sourceId, state, x, y, z, remaining, solidTester, scale, cr, cg, cb);
            }
        }

        state.lastX = x;
        state.lastY = y;
        state.lastZ = z;
        state.lastSeenTick = simTick;

        enforceCap();
    }

    private void emitFallingTrail(int sourceId, double lastX, double lastY, double lastZ,
                                  double dx, double dy, double dz, double speed,
                                  int remaining, float r, float g, float b,
                                  SolidBlockTester solidTester) {
        int steps = Mth.clamp((int) Math.ceil(speed / 0.42), 2, 6);
        for (int s = 0; s < steps; s++) {
            double frac = (s + 0.5) / (double) steps;
            double baseX = lastX + dx * frac;
            double baseY = lastY + dy * frac + 0.18;
            double baseZ = lastZ + dz * frac;

            double jx = (random.nextDouble() - 0.5) * 0.55;
            double jy = (random.nextDouble() - 0.5) * 0.32;
            double jz = (random.nextDouble() - 0.5) * 0.55;

            double px = baseX + jx;
            double py = baseY + jy;
            double pz = baseZ + jz;

            if (solidTester != null && solidTester.isSolid(Mth.floor(px), Mth.floor(py), Mth.floor(pz))) {
                px = baseX;
                py = baseY;
                pz = baseZ;
            }

            double vx = (random.nextDouble() - 0.5) * 0.045;
            double vy = 0.010 + random.nextDouble() * 0.018;
            double vz = (random.nextDouble() - 0.5) * 0.045;

            float startR = 0.58f + random.nextFloat() * 0.24f;
            float endR = 1.30f + random.nextFloat() * 0.50f;
            // Trail puffs live ~3.25-4.75s so the top of a falling trail fades out first
            int life = Math.max(30, Math.min(remaining + 18, 65 + random.nextInt(31)));
            float alpha = 0.78f + random.nextFloat() * 0.08f;
            float jitter = (random.nextFloat() - 0.5f) * 0.08f;
            float phase = random.nextFloat() * (float) (Math.PI * 2.0);

            puffs.add(new SmokePuff(sourceId, px, py, pz, vx, vy, vz,
                    startR, endR, life, alpha, jitter, phase, true, 0.55f, r, g, b));
        }
    }

    private void emitStationaryCloud(int sourceId, EmitterState state,
                                     double x, double y, double z,
                                     int remaining, SolidBlockTester solidTester,
                                     float cloudScale, float r, float g, float b) {
        int activeStationary = 0;
        for (int i = 0; i < puffs.size(); i++) {
            SmokePuff p = puffs.get(i);
            if (p.sourceId == sourceId && !p.trail) {
                activeStationary++;
            }
        }

        int toSpawn;
        if (activeStationary < TARGET_STATIONARY_PUFFS) {
            toSpawn = Math.min(12, TARGET_STATIONARY_PUFFS - activeStationary);
        } else if ((simTick & 1L) == 0L) {
            toSpawn = 1;
        } else {
            return;
        }

        // Fast horizontal bloom during first ~14 ticks; early puffs also receive outward rolling velocity
        // so the full ~11-13 block CS2 curtain establishes within ~15-20 ticks.
        float cloudExpand = smoothstep(0.0f, 14.0f, (float) state.stationaryTicks);
        float spawnHorizFrac = 0.54f + 0.46f * cloudExpand;
        float spawnVertFrac = 0.65f + 0.35f * cloudExpand;

        float effectiveRadius = CLOUD_RADIUS * cloudScale;
        float maxCenterHoriz = effectiveRadius * 0.92f;
        float maxCenterHeight = CLOUD_HEIGHT * cloudScale;
        double rayOriginY = y + 0.65;

        float seedAngle = (sourceId * 1.6180339f) % (float) (Math.PI * 2.0);
        float cosSeed = (float) Math.cos(seedAngle);
        float sinSeed = (float) Math.sin(seedAngle);

        for (int n = 0; n < toSpawn; n++) {
            int slot = Math.floorMod(state.shellCursor++, SHELL_SLOTS);
            float rx = SHELL_DIR_X[slot] * cosSeed - SHELL_DIR_Z[slot] * sinSeed;
            float rz = SHELL_DIR_X[slot] * sinSeed + SHELL_DIR_Z[slot] * cosSeed;
            float radial = SHELL_RADIAL[slot];
            float hNorm = SHELL_HEIGHT[slot];

            float horizDist = radial * maxCenterHoriz;
            float targetOx = rx * horizDist + (random.nextFloat() - 0.5f) * 0.45f * cloudScale;
            float targetOz = rz * horizDist + (random.nextFloat() - 0.5f) * 0.45f * cloudScale;
            float targetYOffset = Math.max(0.42f, 0.45f + hNorm * maxCenterHeight + (random.nextFloat() - 0.5f) * 0.20f * cloudScale);
            float rayDy = targetYOffset - 0.65f;

            // Clip against solid walls/ceilings starting above ground (y + 0.65) so flat terrain never shrinks the cloud
            float allowedFrac = clipAgainstSolidBlocks(solidTester, x, rayOriginY, z, targetOx, rayDy, targetOz);
            if (allowedFrac <= 0.08f) {
                continue;
            }

            double clippedOx = targetOx * allowedFrac;
            double clippedOz = targetOz * allowedFrac;

            double px = x + clippedOx * spawnHorizFrac;
            double py = Math.max(y + 0.42, rayOriginY + rayDy * allowedFrac * spawnVertFrac);
            double pz = z + clippedOz * spawnHorizFrac;

            // Carry early-burst puffs smoothly out to the full curtain perimeter over ~15-20 ticks (damping 0.86 -> 1/0.14)
            double remX = clippedOx * (1.0 - spawnHorizFrac);
            double remZ = clippedOz * (1.0 - spawnHorizFrac);
            double vx = remX * 0.14 + rx * 0.032 + (random.nextDouble() - 0.5) * 0.016;
            double vy = 0.004 + random.nextDouble() * 0.008;
            double vz = remZ * 0.14 + rz * 0.032 + (random.nextDouble() - 0.5) * 0.016;

            float wallScale = 0.68f + 0.32f * allowedFrac;
            float startR = (1.60f + (1.0f - radial * 0.20f) * 0.55f) * wallScale * cloudScale;
            float endR = (2.82f + (1.0f - radial * 0.22f) * 0.68f + random.nextFloat() * 0.30f) * wallScale * cloudScale;

            int desiredLife = 86 + random.nextInt(36);
            int life = Math.max(34, Math.min(desiredLife, remaining + 16));
            // Full 1.0 opacity during steady-state phase so horizon/sky cannot bleed through in normal or thermal view
            float alpha = 1.0f;
            float jitter = (random.nextFloat() - 0.5f) * 0.08f;
            float phase = random.nextFloat() * (float) (Math.PI * 2.0);
            float heightNorm = Mth.clamp((float) ((py - y) / Math.max(1.0f, maxCenterHeight + 1.0f)) * 0.68f + 0.26f, 0.0f, 1.0f);

            puffs.add(new SmokePuff(sourceId, px, py, pz, vx, vy, vz,
                    startR, endR, life, alpha, jitter, phase, false, heightNorm, r, g, b));
        }
    }

    /**
     * Returns {@code true} if the line of sight between {@code from} and {@code to} is optically
     * occluded by active volumetric smoke puffs (for thermal/IR target occlusion and LOS checks).
     */
    public boolean isOccludedBySmoke(Vec3 from, Vec3 to) {
        if (from == null || to == null) {
            return false;
        }
        return isOccludedBySmoke(from.x, from.y, from.z, to.x, to.y, to.z);
    }

    /**
     * Returns {@code true} if the segment {@code (x1,y1,z1) -> (x2,y2,z2)} is optically occluded
     * by active volumetric smoke puffs (accumulated opacity {@code >= 0.75}).
     */
    public boolean isOccludedBySmoke(double x1, double y1, double z1,
                                     double x2, double y2, double z2) {
        int count = puffs.size();
        if (count == 0) {
            return false;
        }
        double segX = x2 - x1;
        double segY = y2 - y1;
        double segZ = z2 - z1;
        double segLenSq = segX * segX + segY * segY + segZ * segZ;
        if (segLenSq < 1.0e-8) {
            return getSmokeImmersionAlpha(x1, y1, z1) >= 0.75f;
        }
        double invSegLenSq = 1.0 / segLenSq;

        float transmittance = 1.0f;
        for (int i = 0; i < count; i++) {
            SmokePuff p = puffs.get(i);
            float alpha = p.computeAlpha(0.0f);
            if (alpha <= 0.10f) {
                continue;
            }
            float radius = p.computeRadius(0.0f);
            float hitRadius = radius * 0.72f;
            if (hitRadius <= 0.05f) {
                continue;
            }

            double toPuffX = p.x - x1;
            double toPuffY = p.y - y1;
            double toPuffZ = p.z - z1;
            double t = (toPuffX * segX + toPuffY * segY + toPuffZ * segZ) * invSegLenSq;
            if (t < 0.0) {
                t = 0.0;
            } else if (t > 1.0) {
                t = 1.0;
            }

            double closestX = x1 + segX * t;
            double closestY = y1 + segY * t;
            double closestZ = z1 + segZ * t;
            double dx = p.x - closestX;
            double dy = p.y - closestY;
            double dz = p.z - closestZ;
            double distSq = dx * dx + dy * dy + dz * dz;
            double hitRadiusSq = (double) hitRadius * hitRadius;
            if (distSq >= hitRadiusSq) {
                continue;
            }

            float normDist = (float) (Math.sqrt(distSq) / radius);
            float coreFactor = 1.0f - smoothstep(0.56f, 0.72f, normDist);
            float localOpacity = Mth.clamp(alpha * coreFactor, 0.0f, 1.0f);
            transmittance *= (1.0f - localOpacity);
            if (transmittance <= 0.25f) {
                return true;
            }
        }
        return false;
    }

    /**
     * Computes a smooth {@code [0..1]} immersion alpha representing how deeply {@code eyePos}
     * is enveloped inside active volumetric smoke clouds.
     */
    public float getSmokeImmersionAlpha(Vec3 eyePos) {
        if (eyePos == null) {
            return 0.0f;
        }
        return getSmokeImmersionAlpha(eyePos.x, eyePos.y, eyePos.z);
    }

    /**
     * Computes a smooth {@code [0..1]} immersion alpha at world coordinate {@code (eyeX, eyeY, eyeZ)}.
     */
    public float getSmokeImmersionAlpha(double eyeX, double eyeY, double eyeZ) {
        return sampleSmokeImmersion(eyeX, eyeY, eyeZ)[3];
    }

    /**
     * Samples smoke immersion at {@code eyePos}, returning {@code [r, g, b, alpha]} in {@code [0..1]}
     * where {@code r, g, b} is the contribution-weighted average RGB tint of puffs enveloping the
     * camera (falling back to neutral smoke tint when clear).
     */
    public float[] sampleSmokeImmersion(Vec3 eyePos) {
        if (eyePos == null) {
            return new float[]{DEFAULT_SMOKE_R, DEFAULT_SMOKE_G, DEFAULT_SMOKE_B, 0.0f};
        }
        return sampleSmokeImmersion(eyePos.x, eyePos.y, eyePos.z);
    }

    /**
     * Samples smoke immersion at world coordinate {@code (eyeX, eyeY, eyeZ)}, returning
     * {@code [r, g, b, alpha]} in {@code [0..1]}.
     */
    public float[] sampleSmokeImmersion(double eyeX, double eyeY, double eyeZ) {
        int count = puffs.size();
        if (count == 0) {
            return new float[]{DEFAULT_SMOKE_R, DEFAULT_SMOKE_G, DEFAULT_SMOKE_B, 0.0f};
        }
        float transmittance = 1.0f;
        float weightSum = 0.0f;
        float rSum = 0.0f;
        float gSum = 0.0f;
        float bSum = 0.0f;
        for (int i = 0; i < count; i++) {
            SmokePuff p = puffs.get(i);
            float alpha = p.computeAlpha(0.0f);
            if (alpha <= 0.05f) {
                continue;
            }
            float radius = p.computeRadius(0.0f);
            float outerRadius = radius * 0.85f;
            if (outerRadius <= 0.05f) {
                continue;
            }
            double dx = p.x - eyeX;
            double dy = p.y - eyeY;
            double dz = p.z - eyeZ;
            double distSq = dx * dx + dy * dy + dz * dz;
            double outerSq = (double) outerRadius * outerRadius;
            if (distSq >= outerSq) {
                continue;
            }
            float normDist = (float) (Math.sqrt(distSq) / radius);
            float weight = 1.0f - smoothstep(0.45f, 0.85f, normDist);
            float contribution = Mth.clamp(alpha * weight, 0.0f, 1.0f);
            if (contribution <= 0.0f) {
                continue;
            }
            rSum += p.r * contribution;
            gSum += p.g * contribution;
            bSum += p.b * contribution;
            weightSum += contribution;
            transmittance *= (1.0f - contribution);
        }
        float immersion = transmittance <= 0.005f ? 1.0f : Mth.clamp(1.0f - transmittance, 0.0f, 1.0f);
        if (weightSum <= 1.0e-5f) {
            return new float[]{DEFAULT_SMOKE_R, DEFAULT_SMOKE_G, DEFAULT_SMOKE_B, immersion};
        }
        return new float[]{
                Mth.clamp(rSum / weightSum, 0.0f, 1.0f),
                Mth.clamp(gSum / weightSum, 0.0f, 1.0f),
                Mth.clamp(bSum / weightSum, 0.0f, 1.0f),
                immersion
        };
    }

    private void enforceCap() {
        int excess = puffs.size() - MAX_TOTAL_PUFFS;
        if (excess > 0) {
            puffs.subList(0, excess).clear();
        }
    }

    public static float clipAgainstSolidBlocks(SolidBlockTester solidTester,
                                               double cx, double cy, double cz,
                                               float dx, float dy, float dz) {
        if (solidTester == null) {
            return 1.0f;
        }
        double len = Math.sqrt((double) dx * dx + (double) dy * dy + (double) dz * dz);
        final int steps = Mth.clamp((int) Math.ceil(len * 1.25), 4, 10);
        float lastFree = 0.0f;
        for (int s = 1; s <= steps; s++) {
            float frac = (float) s / (float) steps;
            if (solidTester.isSolid(Mth.floor(cx + dx * frac), Mth.floor(cy + dy * frac), Mth.floor(cz + dz * frac))) {
                return lastFree;
            }
            lastFree = frac;
        }
        return 1.0f;
    }

    private static float clampColor(float value, float fallback) {
        if (!Float.isFinite(value)) {
            return fallback;
        }
        return Mth.clamp(value, 0.0f, 1.0f);
    }

    static float smoothstep(float edge0, float edge1, float x) {
        if (Math.abs(edge1 - edge0) < 1.0e-5f) {
            return x >= edge1 ? 1.0f : 0.0f;
        }
        float t = Mth.clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }
}
