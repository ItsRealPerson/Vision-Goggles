package dev.itsrealperson.vision_core.api;

import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.client.lighting.FlashlightUniforms;
import dev.itsrealperson.vision_core.client.smoke.CoreSmokeRenderer;
import dev.itsrealperson.vision_core.client.smoke.CoreSmokeSimulator;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Client-only public API for Vision Core ({@value VisionCoreAPI#MOD_ID}).
 *
 * <p><b>Side:</b> Client-only ({@link EnvType#CLIENT}). Never reference or invoke from dedicated
 * server code or server threads.</p>
 *
 * <p>Provides dynamic spotlight / IR / vehicle beam emission, per-frame light emitter callbacks,
 * decoupled Night Vision state providers, and reference-counted suppression layers.</p>
 *
 * @since 2.0.0
 */
@Environment(EnvType.CLIENT)
public final class VisionCoreClientAPI {

    private record QueuedIrSpot(Vector3f worldPos, Vector3f direction, Vector3f rgbColor,
                                float beamAngleRad, float range, float intensity) {
    }

    /** Maximum supported range (in blocks) for {@link #emitVehicleBeam}. */
    public static final float MAX_VEHICLE_BEAM_RANGE = 64.0f;
    /** Minimum supported outer cone half-angle (in degrees) for {@link #emitVehicleBeam}. */
    public static final float MIN_VEHICLE_BEAM_OUTER_DEGREES = 5.0f;
    /** Maximum supported outer cone half-angle (in degrees) for {@link #emitVehicleBeam} ({@code cos(65°) ≈ 0.4226 >= 0.42}). */
    public static final float MAX_VEHICLE_BEAM_OUTER_DEGREES = 65.0f;

    private static final List<Consumer<Float>> FRAME_LIGHT_EMITTERS = new CopyOnWriteArrayList<>();
    private static final List<QueuedIrSpot> QUEUED_IR_SPOTS = new CopyOnWriteArrayList<>();
    private static final List<BooleanSupplier> NIGHT_VISION_PROVIDERS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger FLASHLIGHT_SUPPRESSION_DEPTH = new AtomicInteger(0);
    private static volatile boolean insideFrameLightCallback = false;

    private VisionCoreClientAPI() {
    }

    /**
     * Returns {@code true} once Vision Core client initialization has completed.
     *
     * @return client initialization state
     */
    public static boolean isClientReady() {
        return VisionCore.isClientInitialized();
    }

    /**
     * Registers a provider that reports whether Night Vision is currently active on the local client
     * (used to gate {@link #emitInfraredSpot}).
     */
    public static void registerNightVisionProvider(BooleanSupplier provider) {
        if (provider != null && !NIGHT_VISION_PROVIDERS.contains(provider)) {
            NIGHT_VISION_PROVIDERS.add(provider);
        }
    }

    /**
     * Returns {@code true} if any registered Night Vision provider reports that Night Vision is active.
     */
    public static boolean isNightVisionActive() {
        for (BooleanSupplier provider : NIGHT_VISION_PROVIDERS) {
            try {
                if (provider.getAsBoolean()) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /**
     * Registers a per-frame callback invoked at the start of {@code LevelRenderer.renderLevel}
     * immediately after {@link FlashlightUniforms#beginUpdate}, receiving the frame {@code partialTick}.
     */
    public static void registerFrameLightEmitter(Consumer<Float> emitter) {
        if (emitter != null && !FRAME_LIGHT_EMITTERS.contains(emitter)) {
            FRAME_LIGHT_EMITTERS.add(emitter);
        }
    }

    /**
     * Emits a custom spotlight in camera-relative space on the client render thread.
     */
    public static void emitCustomSpot(Vector3f relPos,
                                      Vector3f dir,
                                      Vector3f color,
                                      float coneInner,
                                      float coneOuter,
                                      float range,
                                      float intensity) {
        FlashlightUniforms.addCustomSpot(relPos, dir, color, coneInner, coneOuter, range, intensity);
    }

    /**
     * Emits a collimated infrared beam or IR floodlight into {@link FlashlightUniforms} when
     * {@link #isNightVisionActive()} is true. Can be called either inside a {@link #registerFrameLightEmitter}
     * callback (recommended for frame-exact interpolation) or during client tick/render hooks.
     */
    public static void emitInfraredSpot(Vector3f worldPos,
                                        Vector3f direction,
                                        Vector3f rgbColor,
                                        float beamAngleRad,
                                        float range,
                                        float intensity) {
        if (!isNightVisionActive() || worldPos == null || direction == null || rgbColor == null
                || range <= 0.0f || intensity <= 0.0f) {
            return;
        }
        if (!insideFrameLightCallback) {
            if (QUEUED_IR_SPOTS.size() < 256) {
                QUEUED_IR_SPOTS.add(new QueuedIrSpot(
                        new Vector3f(worldPos),
                        new Vector3f(direction),
                        new Vector3f(rgbColor),
                        beamAngleRad,
                        range,
                        intensity
                ));
            }
            return;
        }
        submitInfraredSpotImmediate(worldPos, direction, rgbColor, beamAngleRad, range, intensity);
    }

    private static void submitInfraredSpotImmediate(Vector3f worldPos,
                                                    Vector3f direction,
                                                    Vector3f rgbColor,
                                                    float beamAngleRad,
                                                    float range,
                                                    float intensity) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gameRenderer == null || mc.gameRenderer.getMainCamera() == null) {
            return;
        }
        Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        Vector3f relPos = new Vector3f(
                worldPos.x() - (float) camPos.x,
                worldPos.y() - (float) camPos.y,
                worldPos.z() - (float) camPos.z
        );
        Vector3f dir = new Vector3f(direction);
        if (dir.lengthSquared() > 1.0e-6f) {
            dir.normalize();
        } else {
            dir.set(0.0f, 0.0f, 1.0f);
        }

        float clampedAngle = Math.max(0.005f, Math.min(1.45f, beamAngleRad));
        float outerEdgeCos = (float) Math.cos(clampedAngle);
        float innerCoreCos = (float) Math.cos(clampedAngle * 0.45f);
        float coneInner = Math.min(outerEdgeCos, innerCoreCos - 0.002f);
        float coneOuter = Math.max(innerCoreCos, coneInner + 0.002f);

        float actualRange = range;
        if (mc.player != null && mc.level != null) {
            Vec3 startVec = new Vec3(worldPos.x(), worldPos.y(), worldPos.z());
            Vec3 endVec = startVec.add(dir.x() * range, dir.y() * range, dir.z() * range);
            var hitResult = mc.level.clip(new net.minecraft.world.level.ClipContext(
                    startVec,
                    endVec,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE,
                    mc.player
            ));
            if (hitResult.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                actualRange = (float) Math.min(range, hitResult.getLocation().distanceTo(startVec) + 1.0);
            }
        }

        FlashlightUniforms.addCustomSpot(relPos, dir, rgbColor, coneInner, coneOuter, actualRange, intensity);
    }

    /**
     * Convenience helper for vehicle mods to emit a single wide, long-range headlight beam in one line.
     */
    public static void emitVehicleBeam(Vec3 pos,
                                       Vec3 dir,
                                       float range,
                                       float outerDegrees,
                                       float r,
                                       float g,
                                       float b,
                                       float intensity) {
        if (pos == null || dir == null || !Float.isFinite(range) || range <= 0.0f
                || !Float.isFinite(intensity) || intensity <= 0.0f) {
            return;
        }
        double camX = 0.0;
        double camY = 0.0;
        double camZ = 0.0;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
            Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
            camX = camPos.x;
            camY = camPos.y;
            camZ = camPos.z;
        }
        Vector3f relPos = new Vector3f(
                (float) (pos.x - camX),
                (float) (pos.y - camY),
                (float) (pos.z - camZ)
        );
        Vector3f normDir = new Vector3f((float) dir.x, (float) dir.y, (float) dir.z);
        if (normDir.lengthSquared() > 1.0e-6f) {
            normDir.normalize();
        } else {
            normDir.set(0.0f, 0.0f, 1.0f);
        }

        float clampedRange = Math.max(1.0f, Math.min(MAX_VEHICLE_BEAM_RANGE, range));
        float clampedOuterDeg = Float.isFinite(outerDegrees)
                ? Math.max(MIN_VEHICLE_BEAM_OUTER_DEGREES, Math.min(MAX_VEHICLE_BEAM_OUTER_DEGREES, outerDegrees))
                : 48.0f;
        float outerRad = (float) Math.toRadians(clampedOuterDeg);
        float innerRad = outerRad * 0.55f;
        float cosOuter = Math.max(0.42f, (float) Math.cos(outerRad));
        float cosInner = Math.max(cosOuter + 0.002f, (float) Math.cos(innerRad));

        float cr = Float.isFinite(r) ? Math.max(0.0f, r) : 1.0f;
        float cg = Float.isFinite(g) ? Math.max(0.0f, g) : 1.0f;
        float cb = Float.isFinite(b) ? Math.max(0.0f, b) : 1.0f;

        FlashlightUniforms.addCustomSpot(relPos, normDir, new Vector3f(cr, cg, cb), cosOuter, cosInner, clampedRange, intensity);
    }

    /**
     * Internal hook called by {@code VisionCoreClient} right after {@code FlashlightUniforms.beginUpdate(...)}.
     */
    public static void invokeFrameLightEmitters(float partialTick) {
        insideFrameLightCallback = true;
        try {
            for (Consumer<Float> emitter : FRAME_LIGHT_EMITTERS) {
                try {
                    emitter.accept(partialTick);
                } catch (Throwable ignored) {
                }
            }
            if (!QUEUED_IR_SPOTS.isEmpty()) {
                if (isNightVisionActive()) {
                    for (QueuedIrSpot spot : QUEUED_IR_SPOTS) {
                        submitInfraredSpotImmediate(spot.worldPos(), spot.direction(), spot.rgbColor(),
                                spot.beamAngleRad(), spot.range(), spot.intensity());
                    }
                }
                QUEUED_IR_SPOTS.clear();
            }
        } finally {
            insideFrameLightCallback = false;
        }
    }

    // --- Reference-counted client suppression API ---

    public static void pushSuppression(ClientSuppression.Layer layer, String source) {
        ClientSuppression.push(layer, source);
    }

    public static void popSuppression(ClientSuppression.Layer layer, String source) {
        ClientSuppression.pop(layer, source);
    }

    public static boolean isSuppressed(ClientSuppression.Layer layer) {
        return ClientSuppression.isActive(layer);
    }

    public static void clearSuppressionSource(String source) {
        ClientSuppression.clearSource(source);
    }

    // --- Offscreen flashlight suppression ---

    /**
     * Temporarily suppresses flashlight shader uniform application (forces {@code u_VGLightCount = 0})
     * for isolated offscreen render passes such as remote CCTV scenes.
     * Must always be paired with {@link #popFlashlightSuppression()} in a {@code finally} block.
     */
    public static void pushFlashlightSuppression() {
        FLASHLIGHT_SUPPRESSION_DEPTH.incrementAndGet();
    }

    /**
     * Releases one level of flashlight shader suppression pushed by {@link #pushFlashlightSuppression()}.
     */
    public static void popFlashlightSuppression() {
        FLASHLIGHT_SUPPRESSION_DEPTH.updateAndGet(v -> v > 0 ? v - 1 : 0);
    }

    /**
     * Returns {@code true} while an isolated offscreen render pass has suppressed flashlight uniforms.
     */
    public static boolean isFlashlightRenderingSuppressed() {
        return FLASHLIGHT_SUPPRESSION_DEPTH.get() > 0;
    }

    // --- 3D Volumetric Smoke Engine API ---

    /**
     * Emits world-anchored 3D volumetric smoke puffs from a generic emitter identified by
     * {@code sourceId}, using the default neutral tactical smoke color.
     */
    public static void emitSmokePuffs(int sourceId,
                                      double x,
                                      double y,
                                      double z,
                                      boolean restingOnGround,
                                      float cloudScale) {
        CoreSmokeRenderer.emitSmokePuffs(sourceId, x, y, z, restingOnGround, cloudScale,
                CoreSmokeSimulator.DEFAULT_SMOKE_R,
                CoreSmokeSimulator.DEFAULT_SMOKE_G,
                CoreSmokeSimulator.DEFAULT_SMOKE_B);
    }

    /**
     * Emits world-anchored 3D volumetric smoke puffs from a generic emitter identified by
     * {@code sourceId}, with a custom RGB tint {@code (r, g, b)} in {@code [0..1]}.
     */
    public static void emitSmokePuffs(int sourceId,
                                      double x,
                                      double y,
                                      double z,
                                      boolean restingOnGround,
                                      float cloudScale,
                                      float r,
                                      float g,
                                      float b) {
        CoreSmokeRenderer.emitSmokePuffs(sourceId, x, y, z, restingOnGround, cloudScale, r, g, b);
    }

    /**
     * Emits world-anchored 3D volumetric smoke puffs from a timed emitter (e.g. a smoke grenade)
     * with explicit {@code smokeAge}/{@code maxSmokeTicks} tapering and custom RGB tint.
     */
    public static void emitSmokePuffs(int sourceId,
                                      double x,
                                      double y,
                                      double z,
                                      boolean restingOnGround,
                                      int smokeAge,
                                      int maxSmokeTicks,
                                      float cloudScale,
                                      float r,
                                      float g,
                                      float b) {
        CoreSmokeRenderer.emitSmokePuffs(sourceId, x, y, z, restingOnGround,
                smokeAge, maxSmokeTicks, cloudScale, r, g, b);
    }

    /**
     * Returns {@code true} if the line of sight between {@code from} and {@code to} is optically
     * occluded by active 3D volumetric smoke clouds (e.g. for thermal/IR target occlusion).
     */
    public static boolean isOccludedBySmoke(Vec3 from, Vec3 to) {
        return CoreSmokeRenderer.isOccludedBySmoke(from, to);
    }

    /**
     * Returns a smooth {@code [0..1]} immersion alpha indicating how deeply {@code eyePos} is
     * enveloped inside active 3D volumetric smoke clouds.
     */
    public static float getSmokeImmersionAlpha(Vec3 eyePos) {
        return CoreSmokeRenderer.getSmokeImmersionAlpha(eyePos);
    }
}
