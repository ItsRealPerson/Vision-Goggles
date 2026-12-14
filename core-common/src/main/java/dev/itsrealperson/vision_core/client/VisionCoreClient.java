package dev.itsrealperson.vision_core.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.architectury.event.events.client.ClientPlayerEvent;
import dev.architectury.event.events.client.ClientTickEvent;
import dev.architectury.registry.ReloadListenerRegistry;
import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.api.ClientSuppression;
import dev.itsrealperson.vision_core.api.VisionCoreClientAPI;
import dev.itsrealperson.vision_core.api.VisionCoreLightingConfig;
import dev.itsrealperson.vision_core.client.cctv.CoreFeedManager;
import dev.itsrealperson.vision_core.client.lighting.ClientLightsTestCommand;
import dev.itsrealperson.vision_core.client.lighting.FlashlightUniforms;
import dev.itsrealperson.vision_core.client.lighting.FlashlightVisibility;
import dev.itsrealperson.vision_core.client.lighting.RemoteBeamSmoother;
import dev.itsrealperson.vision_core.client.lighting.VisionShadowMapRenderer;
import dev.itsrealperson.vision_core.client.lighting.VolumetricBeamRenderer;
import dev.itsrealperson.vision_core.client.smoke.CoreSmokeRenderer;
import dev.itsrealperson.vision_core.client.sodium.SodiumFlashlightUniforms;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Standalone client runtime for Vision Core ({@value VisionCore#MOD_ID}).
 *
 * <p>Drives per-frame dynamic spotlight collection, 4x4 shadow depth atlas rendering,
 * volumetric beam raymarching, resource reload cleanup, and the {@code /vglights} test command
 * independently of whether {@code vision_goggles} is installed.</p>
 */
@Environment(EnvType.CLIENT)
public final class VisionCoreClient {

    private static volatile boolean hooksRegistered = false;

    private VisionCoreClient() {
    }

    /**
     * Initializes Vision Core's client-side lighting runtime, reload listeners, disconnect cleanup,
     * and client commands. Safe to call multiple times (idempotent).
     */
    public static void init() {
        VisionCore.initClient();
        if (hooksRegistered) {
            return;
        }
        hooksRegistered = true;

        ClientLightsTestCommand.init();

        ClientTickEvent.CLIENT_POST.register(mc -> {
            CoreSmokeRenderer.tick(mc);
            CoreFeedManager.clientTick(mc);
        });

        ClientPlayerEvent.CLIENT_PLAYER_QUIT.register(player -> {
            ClientSuppression.clearAll();
            ClientLightsTestCommand.clear();
            FlashlightVisibility.setActiveFrustum(null);
            FlashlightUniforms.beginUpdate(null);
            RemoteBeamSmoother.INSTANCE.clear();
            CoreSmokeRenderer.clear();
            CoreFeedManager.clear();
        });

        ReloadListenerRegistry.register(
                PackType.CLIENT_RESOURCES,
                (ResourceManagerReloadListener) resourceManager -> {
                    FlashlightUniforms.clearCache();
                    SodiumFlashlightUniforms.clearCache();
                    VolumetricBeamRenderer.clearCache();
                    VisionShadowMapRenderer.INSTANCE.clearCache();
                    CoreSmokeRenderer.releaseSmokeTexture();
                }
        );
    }

    /**
     * Invoked at {@code LevelRenderer.renderLevel} HEAD by Vision Core's {@code MixinLevelRenderer}.
     */
    public static void onLevelRenderHead(LevelRenderer levelRenderer,
                                         PoseStack poseStack,
                                         float partialTick,
                                         Camera camera,
                                         Matrix4f projectionMatrix) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || camera == null) {
            return;
        }

        if (!VisionCoreLightingConfig.enableDynamicLighting) {
            FlashlightVisibility.setActiveFrustum(null);
            FlashlightUniforms.beginUpdate(null);
            return;
        }

        Vec3 camPos = camera.getPosition();
        Frustum frustum = null;
        if (poseStack != null && projectionMatrix != null) {
            frustum = new Frustum(poseStack.last().pose(), projectionMatrix);
            frustum.prepare(camPos.x, camPos.y, camPos.z);
        }

        FlashlightVisibility.recordFrame();
        FlashlightVisibility.setActiveFrustum(frustum, camPos.x, camPos.y, camPos.z);
        FlashlightUniforms.beginUpdate(camera.rotation());
        VisionCoreClientAPI.invokeFrameLightEmitters(partialTick);
        FlashlightUniforms.prioritizeAndCap(FlashlightVisibility.maxActiveLights);
        RemoteBeamSmoother.INSTANCE.pruneUnseen();

        if (VisionCoreLightingConfig.enableDynamicShadows) {
            VisionShadowMapRenderer.renderShadowPass(levelRenderer, camPos.x, camPos.y, camPos.z);
        }
    }

    /**
     * Invoked at {@code LevelRenderer.renderLevel} RETURN by Vision Core's {@code MixinLevelRenderer}.
     */
    public static void onLevelRenderReturn(Camera camera, float partialTick, Matrix4f projectionMatrix) {
        if (!VisionCoreLightingConfig.enableDynamicLighting || !VisionCoreLightingConfig.enableVolumetricBeams) {
            return;
        }
        VolumetricBeamRenderer.render(camera, partialTick, projectionMatrix);
    }
}
