package dev.itsrealperson.vision_core.client.lighting;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.architectury.event.events.client.ClientCommandRegistrationEvent;
import dev.itsrealperson.vision_core.api.VisionCoreClientAPI;
import dev.itsrealperson.vision_core.client.lighting.FlashlightUniforms;
import dev.itsrealperson.vision_core.client.lighting.FlashlightVisibility;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Client-side test command {@code /vglights <cantidad> [modo]} (0..128) for testing
 * simultaneous dynamic spotlights, shadows, and volumetric beams through the {@code GL_RGBA32F} pipeline.
 */
public final class ClientLightsTestCommand {

    private static final int MAX_TEST_LIGHTS = 128;

    private static final float RING_HEIGHT_OFFSET = 2.5f;
    private static final float GRID_SPACING = 4.5f;
    private static final float GRID_HEIGHT_OFFSET = 3.2f;

    private static final float RING_COS_OUTER = (float) Math.cos(Math.toRadians(22.0));
    private static final float RING_COS_INNER = (float) Math.cos(Math.toRadians(10.0));
    private static final float RING_RANGE = 10.0f;
    private static final float RING_INTENSITY = 1.65f;

    private static final float GRID_COS_OUTER = (float) Math.cos(Math.toRadians(22.0));
    private static final float GRID_COS_INNER = (float) Math.cos(Math.toRadians(10.0));
    private static final float GRID_RANGE = 12.0f;
    private static final float GRID_INTENSITY = 1.70f;

    private static final float SWEEP_COS_OUTER = (float) Math.cos(Math.toRadians(16.0));
    private static final float SWEEP_COS_INNER = (float) Math.cos(Math.toRadians(7.0));
    private static final float SWEEP_RANGE = 32.0f;
    private static final float SWEEP_INTENSITY = 2.20f;

    private static final float CONCERT_COS_OUTER = (float) Math.cos(Math.toRadians(18.0));
    private static final float CONCERT_COS_INNER = (float) Math.cos(Math.toRadians(9.0));
    private static final float CONCERT_RANGE = 32.0f;
    private static final float CONCERT_INTENSITY = 3.20f;

    private static final float CONVOY_COS_OUTER = (float) Math.cos(Math.toRadians(26.0));
    private static final float CONVOY_COS_INNER = (float) Math.cos(Math.toRadians(11.0));
    private static final float CONVOY_RANGE = 24.0f;
    private static final float CONVOY_INTENSITY = 1.85f;
    private static final double CONVOY_HEADLIGHT_HALF_TRACK = 0.75;
    private static final double CONVOY_PITCH_RAD = Math.toRadians(-10.0);
    private static final double CONVOY_SIDE_FLARE = 0.03;

    private static final long RANDOM_BASE_SEED = 0x5647_4C49_4748_5453L;

    public enum PatternMode {
        GRID("grid"),
        SWEEP("sweep"),
        CONCERT("concert"),
        CONVOY("convoy"),
        RING("ring"),
        RANDOM("random");

        private final String id;

        PatternMode(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static PatternMode fromName(String name) {
            if (name == null) {
                return null;
            }
            String lower = name.trim().toLowerCase(Locale.ROOT);
            for (PatternMode mode : values()) {
                if (mode.id.equals(lower)) {
                    return mode;
                }
            }
            return null;
        }

        public static String validNamesCsv() {
            StringBuilder sb = new StringBuilder();
            PatternMode[] all = values();
            for (int i = 0; i < all.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(all[i].id);
            }
            return sb.toString();
        }
    }

    record ConvoyOrbit(
            double centerX,
            double centerY,
            double centerZ,
            double fwdX,
            double fwdZ,
            double rightX,
            double rightZ,
            double radiusX,
            double radiusZ,
            double baseAngle,
            double angularSpeed,
            double sideOffset,
            double sideFlare
    ) {
        Vec3 positionAt(double elapsedSeconds) {
            double theta = baseAngle + angularSpeed * elapsedSeconds;
            double cosT = Math.cos(theta);
            double sinT = Math.sin(theta);

            double localU = radiusX * cosT;
            double localW = radiusZ * sinT;

            double vx = centerX + fwdX * localU + rightX * localW;
            double vy = centerY + 0.95;
            double vz = centerZ + fwdZ * localU + rightZ * localW;

            double dirSign = angularSpeed >= 0.0 ? 1.0 : -1.0;
            double rawTx = (fwdX * (-radiusX * sinT) + rightX * (radiusZ * cosT)) * dirSign;
            double rawTz = (fwdZ * (-radiusX * sinT) + rightZ * (radiusZ * cosT)) * dirSign;
            double tLen = Math.hypot(rawTx, rawTz);
            double utx = tLen > 1.0e-6 ? rawTx / tLen : fwdX;
            double utz = tLen > 1.0e-6 ? rawTz / tLen : fwdZ;

            // Right-hand vehicle axis: vFwd x (0, 1, 0) = (-utz, 0, utx)
            double vrx = -utz;
            double vrz = utx;

            return new Vec3(vx + vrx * sideOffset, vy, vz + vrz * sideOffset);
        }

        Vector3f directionAt(double elapsedSeconds) {
            double theta = baseAngle + angularSpeed * elapsedSeconds;
            double cosT = Math.cos(theta);
            double sinT = Math.sin(theta);

            double dirSign = angularSpeed >= 0.0 ? 1.0 : -1.0;
            double rawTx = (fwdX * (-radiusX * sinT) + rightX * (radiusZ * cosT)) * dirSign;
            double rawTz = (fwdZ * (-radiusX * sinT) + rightZ * (radiusZ * cosT)) * dirSign;
            double tLen = Math.hypot(rawTx, rawTz);
            double utx = tLen > 1.0e-6 ? rawTx / tLen : fwdX;
            double utz = tLen > 1.0e-6 ? rawTz / tLen : fwdZ;

            double vrx = -utz;
            double vrz = utx;

            double cosP = Math.cos(CONVOY_PITCH_RAD);
            double sinP = Math.sin(CONVOY_PITCH_RAD);
            return normalizeSafe(new Vector3f(
                    (float) (cosP * (utx + vrx * sideFlare)),
                    (float) sinP,
                    (float) (cosP * (utz + vrz * sideFlare))
            ));
        }
    }

    record TestSpot(
            double wx,
            double wy,
            double wz,
            Vector3f baseDir,
            Vector3f color,
            float cosOuter,
            float cosInner,
            float range,
            float intensity,
            float animYawBase,
            float animYawSpeed,
            float animYawAmp,
            float animPitchBase,
            float animPitchSpeed,
            float animPitchAmp,
            float animPhase,
            ConvoyOrbit convoyOrbit
    ) {
        static TestSpot fixed(double wx, double wy, double wz, Vector3f dir, Vector3f color,
                              float cosOuter, float cosInner, float range, float intensity) {
            return new TestSpot(
                    wx, wy, wz, normalizeSafe(dir), color,
                    cosOuter, cosInner, range, intensity,
                    0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                    null
            );
        }
    }

    private static volatile List<TestSpot> activeTestSpots = Collections.emptyList();
    private static volatile PatternMode activeMode = PatternMode.GRID;
    private static volatile long activationNanos = 0L;

    private ClientLightsTestCommand() {
    }

    public static void init() {
        VisionCoreClientAPI.registerFrameLightEmitter(ClientLightsTestCommand::emitActiveTestSpots);

        ClientCommandRegistrationEvent.EVENT.register((dispatcher, context) ->
                dispatcher.register(
                        ClientCommandRegistrationEvent.literal("vglights")
                                .then(ClientCommandRegistrationEvent.argument("cantidad", IntegerArgumentType.integer(0, MAX_TEST_LIGHTS))
                                        .executes(ctx -> {
                                            int count = IntegerArgumentType.getInteger(ctx, "cantidad");
                                            return handleCommand(ctx.getSource(), count, PatternMode.GRID);
                                        })
                                        .then(ClientCommandRegistrationEvent.argument("modo", StringArgumentType.word())
                                                .suggests((ctx, builder) -> {
                                                    String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
                                                    for (PatternMode mode : PatternMode.values()) {
                                                        if (mode.id().startsWith(remaining)) {
                                                            builder.suggest(mode.id());
                                                        }
                                                    }
                                                    return builder.buildFuture();
                                                })
                                                .executes(ctx -> {
                                                    int count = IntegerArgumentType.getInteger(ctx, "cantidad");
                                                    String modeName = StringArgumentType.getString(ctx, "modo");
                                                    return handleCommandByName(ctx.getSource(), count, modeName);
                                                })))
                )
        );
    }

    public static void clear() {
        activeTestSpots = Collections.emptyList();
    }

    public static int getConfiguredCount() {
        return activeTestSpots.size();
    }

    public static PatternMode getActiveMode() {
        return activeMode;
    }

    private static int handleCommandByName(ClientCommandRegistrationEvent.ClientCommandSourceStack source, int count, String modeName) {
        if (count <= 0) {
            return handleCommand(source, 0, PatternMode.GRID);
        }
        PatternMode mode = PatternMode.fromName(modeName);
        if (mode == null) {
            source.arch$sendFailure(Component.literal(
                    "[Vision Goggles] Modo desconocido: '" + modeName + "'. Modos válidos: " + PatternMode.validNamesCsv() + "."
            ));
            return 0;
        }
        return handleCommand(source, count, mode);
    }

    private static int handleCommand(ClientCommandRegistrationEvent.ClientCommandSourceStack source, int count, PatternMode mode) {
        Minecraft mc = Minecraft.getInstance();
        if (count <= 0) {
            clear();
            source.arch$sendSuccess(
                    () -> Component.literal("[Vision Goggles] Focos de prueba apagados."),
                    false
            );
            return 1;
        }

        if (mc.player == null) {
            source.arch$sendFailure(Component.literal("[Vision Goggles] No hay jugador local activo."));
            return 0;
        }

        double centerX = mc.player.getX();
        double centerY = mc.player.getY();
        double centerZ = mc.player.getZ();
        float playerYawDeg = mc.player.getYRot();

        List<TestSpot> spots = generateSpots(mode, count, centerX, centerY, centerZ, playerYawDeg);
        activeMode = mode;
        activationNanos = System.nanoTime();
        activeTestSpots = Collections.unmodifiableList(spots);

        String msg = String.format(
                Locale.ROOT,
                "[Vision Goggles] %d focos de prueba activos (modo: %s). Usa /vglights 0 para apagar.",
                count, mode.id()
        );
        source.arch$sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    static List<TestSpot> generateSpots(PatternMode mode, int count, double centerX, double centerY, double centerZ, float playerYawDeg) {
        if (count <= 0) {
            return Collections.emptyList();
        }
        return switch (mode) {
            case GRID -> generateGrid(count, centerX, centerY, centerZ);
            case SWEEP -> generateSweep(count, centerX, centerY, centerZ);
            case CONCERT -> generateConcert(count, centerX, centerY, centerZ, playerYawDeg);
            case CONVOY -> generateConvoy(count, centerX, centerY, centerZ, playerYawDeg);
            case RING -> generateRing(count, centerX, centerY, centerZ);
            case RANDOM -> generateRandom(count, centerX, centerY, centerZ);
        };
    }

    private static List<TestSpot> generateGrid(int count, double centerX, double centerY, double centerZ) {
        int cols = (int) Math.ceil(Math.sqrt(count));
        int rows = (int) Math.ceil((double) count / cols);
        List<TestSpot> spots = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            int col = i % cols;
            int row = i / cols;

            double offsetX = (col - (cols - 1) * 0.5) * GRID_SPACING;
            double offsetZ = (row - (rows - 1) * 0.5) * GRID_SPACING;
            double wx = centerX + offsetX;
            double wy = centerY + GRID_HEIGHT_OFFSET;
            double wz = centerZ + offsetZ;

            // Gentle deterministic tilt outward (or diagonal for the exact center) so every spot is crisp
            double horizLen = Math.hypot(offsetX, offsetZ);
            float tiltX;
            float tiltZ;
            if (horizLen > 1.0e-4) {
                tiltX = (float) (offsetX / horizLen) * 0.16f;
                tiltZ = (float) (offsetZ / horizLen) * 0.16f;
            } else {
                tiltX = 0.10f;
                tiltZ = 0.08f;
            }
            Vector3f dir = normalizeSafe(new Vector3f(tiltX, -0.985f, tiltZ));

            // Golden-ratio hue spread so neighboring cells always contrast clearly
            float hue = ((col * 0.61803398875f) + (row * 0.27f)) % 1.0f;
            Vector3f color = hsvToRgb(hue, 0.82f, 1.0f);

            spots.add(TestSpot.fixed(wx, wy, wz, dir, color, GRID_COS_OUTER, GRID_COS_INNER, GRID_RANGE, GRID_INTENSITY));
        }
        return spots;
    }

    private static List<TestSpot> generateSweep(int count, double centerX, double centerY, double centerZ) {
        List<TestSpot> spots = new ArrayList<>(count);
        // Distribute towers across 1 or more concentric rings so they stay separated even at 64-128 lights
        int ringCount = count <= 16 ? 1 : (count <= 48 ? 2 : 3);

        for (int i = 0; i < count; i++) {
            int ringIdx = i % ringCount;
            int indexInRing = i / ringCount;
            int lightsInRing = (count - ringIdx + ringCount - 1) / ringCount;

            double radius = 6.5 + ringIdx * 5.5 + Math.min(4.0, lightsInRing * 0.15);
            double angle = (2.0 * Math.PI * indexInRing) / Math.max(1, lightsInRing) + ringIdx * 0.45;
            double wx = centerX + Math.cos(angle) * radius;
            double wy = centerY + 6.5 + (i % 3) * 1.4;
            double wz = centerZ + Math.sin(angle) * radius;

            float yawBase = (float) (angle + Math.PI); // Start aiming roughly inward
            float directionSign = (i % 2 == 0) ? 1.0f : -1.0f;
            float yawSpeed = directionSign * (0.45f + 0.12f * (i % 5));
            float pitchBase = (float) Math.toRadians(-34.0 - (i % 4) * 5.0);
            float pitchSpeed = 0.65f + 0.18f * (i % 4);
            float pitchAmp = (float) Math.toRadians(14.0);
            float phase = (float) (i * 0.85);

            Vector3f baseDir = directionFromYawPitch(yawBase, pitchBase);
            // Realistic searchlight tints: crisp cool white, amber, ice cyan, warm halogen
            Vector3f color = switch (i % 4) {
                case 0 -> new Vector3f(0.88f, 0.95f, 1.00f);
                case 1 -> new Vector3f(1.00f, 0.86f, 0.62f);
                case 2 -> new Vector3f(0.65f, 0.94f, 1.00f);
                default -> new Vector3f(1.00f, 0.96f, 0.84f);
            };

            spots.add(new TestSpot(
                    wx, wy, wz, baseDir, color,
                    SWEEP_COS_OUTER, SWEEP_COS_INNER, SWEEP_RANGE, SWEEP_INTENSITY,
                    yawBase, yawSpeed, 0.0f, pitchBase, pitchSpeed, pitchAmp, phase,
                    null
            ));
        }
        return spots;
    }

    private static List<TestSpot> generateConcert(int count, double centerX, double centerY, double centerZ, float playerYawDeg) {
        List<TestSpot> spots = new ArrayList<>(count);
        double yawRad = Math.toRadians(playerYawDeg);
        // Minecraft yaw: 0 = +Z (South), 90 = -X (West)
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        // Elevated concert truss rings around the stage sweeping downward across the floor
        int ringCount = count <= 16 ? 1 : (count <= 48 ? 2 : 3);
        float[] neonHues = { 0.86f, 0.52f, 0.31f, 0.74f, 0.06f, 0.95f };

        for (int i = 0; i < count; i++) {
            int ringIdx = i % ringCount;
            int idxInRing = i / ringCount;
            int lightsInRing = (count - ringIdx + ringCount - 1) / ringCount;

            double radius = 5.5 + ringIdx * 4.0;
            double localAngle = (2.0 * Math.PI * idxInRing) / Math.max(1, lightsInRing) + ringIdx * 0.35;
            double localFwd = Math.cos(localAngle) * radius;
            double localRight = Math.sin(localAngle) * radius;

            double wx = centerX + fwdX * localFwd + rightX * localRight;
            double wy = centerY + 7.2 + ringIdx * 1.5 + (i % 2) * 0.8;
            double wz = centerZ + fwdZ * localFwd + rightZ * localRight;

            // Aim inward and downward from overhead trusses so beams illuminate the stage and cross in mid-air
            double toCenterX = centerX - wx;
            double toCenterZ = centerZ - wz;
            float inwardYaw = (float) Math.atan2(toCenterZ, toCenterX);
            float crossOffset = ((i % 2 == 0) ? 1.0f : -1.0f) * (float) Math.toRadians(16.0);
            float yawBase = inwardYaw + crossOffset;
            float yawSpeed = 0.85f + 0.22f * (i % 4);
            float yawAmp = (float) Math.toRadians(34.0);

            float pitchBase = (float) Math.toRadians(-46.0 + ringIdx * 5.0 - (i % 3) * 3.0);
            float pitchSpeed = 1.15f + 0.25f * (i % 3);
            float pitchAmp = (float) Math.toRadians(16.0);
            float phase = (float) (i * 0.72);

            Vector3f baseDir = directionFromYawPitch(yawBase, pitchBase);
            float hue = neonHues[i % neonHues.length];
            Vector3f color = hsvToRgb(hue, 0.95f, 1.0f);

            spots.add(new TestSpot(
                    wx, wy, wz, baseDir, color,
                    CONCERT_COS_OUTER, CONCERT_COS_INNER, CONCERT_RANGE, CONCERT_INTENSITY,
                    yawBase, yawSpeed, yawAmp, pitchBase, pitchSpeed, pitchAmp, phase,
                    null
            ));
        }
        return spots;
    }

    private static List<TestSpot> generateConvoy(int count, double centerX, double centerY, double centerZ, float playerYawDeg) {
        List<TestSpot> spots = new ArrayList<>(count);
        double yawRad = Math.toRadians(playerYawDeg);
        // Minecraft yaw: 0 = +Z (South), 90 = -X (West)
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        int vehicleCount = (count + 1) / 2;
        int lanes = vehicleCount <= 6 ? 1 : (vehicleCount <= 20 ? 2 : 3);

        for (int v = 0; v < vehicleCount && spots.size() < count; v++) {
            int laneIdx = v % lanes;
            int idxInLane = v / lanes;
            int vehiclesInLane = (vehicleCount - laneIdx + lanes - 1) / lanes;

            // Scale circuit radius with vehicle density so 16/32/64+ headlights stay well-spaced around 360 deg
            double baseRadius = Math.max(9.0, (vehiclesInLane * 5.8) / (2.0 * Math.PI));
            double laneRadius = baseRadius + laneIdx * 4.2;
            double radiusX = laneRadius * 1.25;
            double radiusZ = laneRadius * 0.85;

            double baseAngle = (2.0 * Math.PI * idxInLane) / Math.max(1, vehiclesInLane) + laneIdx * 0.55;
            double dirSign = (laneIdx % 2 == 0) ? 1.0 : -1.0;
            double linearSpeed = 4.6 + laneIdx * 0.75;
            double avgRadius = 0.5 * (radiusX + radiusZ);
            double angularSpeed = dirSign * (linearSpeed / avgRadius);

            // Realistic vehicle headlight tints: cool white xenon, warm halogen, amber off-road, crisp LED
            Vector3f color = switch (v % 4) {
                case 0 -> new Vector3f(0.80f, 0.92f, 1.00f); // Cool white xenon
                case 1 -> new Vector3f(1.00f, 0.88f, 0.68f); // Warm halogen
                case 2 -> new Vector3f(1.00f, 0.72f, 0.28f); // Amber off-road
                default -> new Vector3f(0.96f, 0.98f, 1.00f); // Crisp neutral LED
            };

            int remaining = count - spots.size();
            int lampsForVehicle = Math.min(2, remaining);
            for (int lamp = 0; lamp < lampsForVehicle; lamp++) {
                double sideOffset = (lampsForVehicle == 1) ? 0.0 : (lamp == 0 ? -CONVOY_HEADLIGHT_HALF_TRACK : CONVOY_HEADLIGHT_HALF_TRACK);
                double sideFlare = (lampsForVehicle == 1) ? 0.0 : (lamp == 0 ? -CONVOY_SIDE_FLARE : CONVOY_SIDE_FLARE);

                ConvoyOrbit orbit = new ConvoyOrbit(
                        centerX, centerY, centerZ,
                        fwdX, fwdZ, rightX, rightZ,
                        radiusX, radiusZ,
                        baseAngle, angularSpeed,
                        sideOffset, sideFlare
                );
                Vec3 initialPos = orbit.positionAt(0.0);
                Vector3f initialDir = orbit.directionAt(0.0);

                spots.add(new TestSpot(
                        initialPos.x, initialPos.y, initialPos.z,
                        initialDir, color,
                        CONVOY_COS_OUTER, CONVOY_COS_INNER, CONVOY_RANGE, CONVOY_INTENSITY,
                        0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
                        orbit
                ));
            }
        }
        return spots;
    }

    private static List<TestSpot> generateRing(int count, double centerX, double centerY, double centerZ) {
        // Radius scales from 4.0m (<=8 lights) up to 10.0m (>=64 lights)
        double t = Math.max(0.0, Math.min(1.0, (count - 8.0) / 56.0));
        double radius = 4.0 + 6.0 * t;

        List<TestSpot> spots = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double angle = (2.0 * Math.PI * i) / count;
            double cosA = Math.cos(angle);
            double sinA = Math.sin(angle);

            double wx = centerX + cosA * radius;
            double wy = centerY + RING_HEIGHT_OFFSET;
            double wz = centerZ + sinA * radius;

            // Point down toward the ground with a slight outward slant so each spot is distinct
            Vector3f dir = normalizeSafe(new Vector3f((float) (cosA * 0.14), -0.99f, (float) (sinA * 0.14)));

            // Distinct warm/cool colors around the hue wheel
            float hue = (float) i / (float) count;
            Vector3f color = hsvToRgb(hue, 0.85f, 1.0f);

            spots.add(TestSpot.fixed(wx, wy, wz, dir, color, RING_COS_OUTER, RING_COS_INNER, RING_RANGE, RING_INTENSITY));
        }
        return spots;
    }

    private static List<TestSpot> generateRandom(int count, double centerX, double centerY, double centerZ) {
        Random rng = new Random(RANDOM_BASE_SEED ^ (count * 31L));
        List<TestSpot> spots = new ArrayList<>(count);
        double maxRadius = 8.0 + Math.sqrt(count) * 1.6;

        for (int i = 0; i < count; i++) {
            double r = 2.5 + Math.sqrt(rng.nextDouble()) * (maxRadius - 2.5);
            double theta = rng.nextDouble() * Math.PI * 2.0;

            double wx = centerX + Math.cos(theta) * r;
            double wy = centerY + 1.4 + rng.nextDouble() * 6.2;
            double wz = centerZ + Math.sin(theta) * r;

            float yaw = (float) (rng.nextDouble() * Math.PI * 2.0);
            float pitch = (float) Math.toRadians(-20.0 - rng.nextDouble() * 60.0);
            Vector3f dir = directionFromYawPitch(yaw, pitch);

            float hue = rng.nextFloat();
            float sat = 0.55f + rng.nextFloat() * 0.40f;
            Vector3f color = hsvToRgb(hue, sat, 1.0f);

            float outerDeg = 15.0f + rng.nextFloat() * 14.0f;
            float innerDeg = outerDeg * 0.45f;
            float cosOuter = (float) Math.cos(Math.toRadians(outerDeg));
            float cosInner = (float) Math.cos(Math.toRadians(innerDeg));
            float range = 12.0f + rng.nextFloat() * 12.0f;
            float intensity = 1.45f + rng.nextFloat() * 0.65f;

            spots.add(TestSpot.fixed(wx, wy, wz, dir, color, cosOuter, cosInner, range, intensity));
        }
        return spots;
    }

    static Vec3 computePosition(TestSpot spot, PatternMode mode, double elapsedSeconds) {
        if (mode == PatternMode.CONVOY && spot.convoyOrbit() != null) {
            return spot.convoyOrbit().positionAt(elapsedSeconds);
        }
        return new Vec3(spot.wx(), spot.wy(), spot.wz());
    }

    static Vector3f computeDirection(TestSpot spot, PatternMode mode, double elapsedSeconds) {
        if (mode == PatternMode.SWEEP) {
            float yaw = spot.animYawBase() + (float) (elapsedSeconds * spot.animYawSpeed());
            float pitch = spot.animPitchBase() + (float) Math.sin(elapsedSeconds * spot.animPitchSpeed() + spot.animPhase()) * spot.animPitchAmp();
            return directionFromYawPitch(yaw, pitch);
        }
        if (mode == PatternMode.CONCERT) {
            float yaw = spot.animYawBase() + (float) Math.sin(elapsedSeconds * spot.animYawSpeed() + spot.animPhase()) * spot.animYawAmp();
            float pitch = spot.animPitchBase() + (float) Math.cos(elapsedSeconds * spot.animPitchSpeed() + spot.animPhase()) * spot.animPitchAmp();
            return directionFromYawPitch(yaw, pitch);
        }
        if (mode == PatternMode.CONVOY && spot.convoyOrbit() != null) {
            return spot.convoyOrbit().directionAt(elapsedSeconds);
        }
        return spot.baseDir();
    }

    private static void emitActiveTestSpots(float partialTick) {
        List<TestSpot> spots = activeTestSpots;
        if (spots.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.gameRenderer == null || mc.gameRenderer.getMainCamera() == null) {
            return;
        }
        PatternMode mode = activeMode;
        double elapsedSeconds = (System.nanoTime() - activationNanos) * 1.0e-9;
        Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        Frustum frustum = FlashlightVisibility.getActiveFrustum();

        for (TestSpot spot : spots) {
            Vec3 worldPos = computePosition(spot, mode, elapsedSeconds);
            Vector3f dir = computeDirection(spot, mode, elapsedSeconds);
            if (frustum != null) {
                float coneOuterRad = (float) Math.acos(Math.max(-1.0f, Math.min(1.0f, spot.cosOuter())));
                if (!FlashlightVisibility.isConeVisible(
                        frustum,
                        worldPos,
                        new Vec3(dir.x, dir.y, dir.z),
                        spot.range(),
                        coneOuterRad)) {
                    continue;
                }
            }
            Vector3f relPos = new Vector3f(
                    (float) (worldPos.x - camPos.x),
                    (float) (worldPos.y - camPos.y),
                    (float) (worldPos.z - camPos.z)
            );
            FlashlightUniforms.addCustomSpot(
                    relPos,
                    dir,
                    spot.color(),
                    spot.cosOuter(),
                    spot.cosInner(),
                    spot.range(),
                    spot.intensity()
            );
        }
    }

    private static Vector3f directionFromYawPitch(float yawRad, float pitchRad) {
        float cosP = (float) Math.cos(pitchRad);
        float sinP = (float) Math.sin(pitchRad);
        float cosY = (float) Math.cos(yawRad);
        float sinY = (float) Math.sin(yawRad);
        return normalizeSafe(new Vector3f(cosP * cosY, sinP, cosP * sinY));
    }

    private static Vector3f normalizeSafe(Vector3f v) {
        if (v.lengthSquared() > 1.0e-6f) {
            return v.normalize();
        }
        return v.set(0.0f, -1.0f, 0.0f);
    }

    private static Vector3f hsvToRgb(float h, float s, float v) {
        float h6 = (h - (float) Math.floor(h)) * 6.0f;
        int sector = (int) Math.floor(h6) % 6;
        float f = h6 - (float) Math.floor(h6);
        float p = v * (1.0f - s);
        float q = v * (1.0f - f * s);
        float t = v * (1.0f - (1.0f - f) * s);
        return switch (sector) {
            case 0 -> new Vector3f(v, t, p);
            case 1 -> new Vector3f(q, v, p);
            case 2 -> new Vector3f(p, v, t);
            case 3 -> new Vector3f(p, q, v);
            case 4 -> new Vector3f(t, p, v);
            default -> new Vector3f(v, p, q);
        };
    }
}
