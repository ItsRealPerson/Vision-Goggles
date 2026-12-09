package dev.itsrealperson.vision_goggles.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.architectury.event.events.client.ClientCommandRegistrationEvent;
import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import dev.itsrealperson.vision_goggles.client.lighting.FlashlightUniforms;
import dev.itsrealperson.vision_goggles.client.lighting.FlashlightVisibility;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Client-side test command {@code /vglights <cantidad>} (0..128) for stress-testing
 * simultaneous dynamic spotlights through the {@code GL_RGBA32F} lighting pipeline.
 */
public final class ClientLightsTestCommand {

    private static final int MAX_TEST_LIGHTS = 128;
    private static final float RING_HEIGHT_OFFSET = 2.5f;
    private static final float SPOT_RANGE = 10.0f;
    private static final float SPOT_INTENSITY = 1.65f;
    // cosOuter = cos(22 deg), cosInner = cos(10 deg)
    private static final float COS_OUTER = (float) Math.cos(Math.toRadians(22.0));
    private static final float COS_INNER = (float) Math.cos(Math.toRadians(10.0));

    private record TestSpot(double wx, double wy, double wz, Vector3f dir, Vector3f color) {}

    private static volatile List<TestSpot> activeTestSpots = Collections.emptyList();

    private ClientLightsTestCommand() {
    }

    public static void init() {
        VisionGogglesClientAPI.registerFrameLightEmitter(ClientLightsTestCommand::emitActiveTestSpots);

        ClientCommandRegistrationEvent.EVENT.register((dispatcher, context) ->
                dispatcher.register(
                        ClientCommandRegistrationEvent.literal("vglights")
                                .then(ClientCommandRegistrationEvent.argument("cantidad", IntegerArgumentType.integer(0, MAX_TEST_LIGHTS))
                                        .executes(ctx -> {
                                            int count = IntegerArgumentType.getInteger(ctx, "cantidad");
                                            return handleCommand(ctx.getSource(), count);
                                        }))
                )
        );
    }

    public static void clear() {
        activeTestSpots = Collections.emptyList();
    }

    public static int getConfiguredCount() {
        return activeTestSpots.size();
    }

    private static int handleCommand(ClientCommandRegistrationEvent.ClientCommandSourceStack source, int count) {
        Minecraft mc = Minecraft.getInstance();
        if (count <= 0) {
            clear();
            source.arch$sendSuccess(
                    () -> Component.literal("[Vision Goggles] Focos de prueba limpiados (activos en FlashlightUniforms: "
                            + FlashlightUniforms.getActiveCount() + ")."),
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
            Vector3f dir = new Vector3f((float) (cosA * 0.14), -0.99f, (float) (sinA * 0.14)).normalize();

            // Distinct warm/cool colors around the hue wheel
            float hue = (float) i / (float) count;
            Vector3f color = hsvToRgb(hue, 0.85f, 1.0f);

            spots.add(new TestSpot(wx, wy, wz, dir, color));
        }

        activeTestSpots = Collections.unmodifiableList(spots);

        int cap = FlashlightVisibility.maxActiveLights;
        int currentGpu = FlashlightUniforms.getActiveCount();
        String msg = String.format(
                Locale.ROOT,
                "[Vision Goggles] Activados %d focos de prueba en anillo (radio %.1fm, +%.1fm Y). FlashlightUniforms activos ahora: %d (cap GPU: %d).",
                count, radius, RING_HEIGHT_OFFSET, currentGpu, cap
        );
        source.arch$sendSuccess(() -> Component.literal(msg), false);
        return 1;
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
        Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        for (TestSpot spot : spots) {
            Vector3f relPos = new Vector3f(
                    (float) (spot.wx() - camPos.x),
                    (float) (spot.wy() - camPos.y),
                    (float) (spot.wz() - camPos.z)
            );
            FlashlightUniforms.addCustomSpot(
                    relPos,
                    spot.dir(),
                    spot.color(),
                    COS_OUTER,
                    COS_INNER,
                    SPOT_RANGE,
                    SPOT_INTENSITY
            );
        }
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
