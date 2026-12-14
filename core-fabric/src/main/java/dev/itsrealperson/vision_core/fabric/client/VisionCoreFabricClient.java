package dev.itsrealperson.vision_core.fabric.client;

import dev.itsrealperson.vision_core.client.VisionCoreClient;
import dev.itsrealperson.vision_core.client.smoke.CoreSmokeRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

/**
 * Fabric client-only entrypoint for Vision Core.
 */
public final class VisionCoreFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        VisionCoreClient.init();
        WorldRenderEvents.LAST.register(context ->
                CoreSmokeRenderer.render(context.matrixStack(), context.tickDelta()));
    }
}
