package dev.itsrealperson.vision_core.forge;

import dev.itsrealperson.vision_core.client.VisionCoreClient;
import dev.itsrealperson.vision_core.client.smoke.CoreSmokeRenderer;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;

/**
 * Client-only Forge event bridge for Vision Core.
 */
final class VisionCoreForgeClient {

    private static boolean registered = false;

    private VisionCoreForgeClient() {
    }

    static void init() {
        VisionCoreClient.init();
        if (registered) {
            return;
        }
        registered = true;
        MinecraftForge.EVENT_BUS.addListener(VisionCoreForgeClient::onRenderLevelStage);
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            CoreSmokeRenderer.render(event.getPoseStack(), event.getPartialTick());
        }
    }
}
