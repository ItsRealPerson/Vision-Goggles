package dev.itsrealperson.vision_core.fabric;

import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.client.VisionCoreClient;
import dev.itsrealperson.vision_core.client.smoke.CoreSmokeRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

/**
 * Fabric common and client entrypoint for Vision Core ({@value VisionCore#MOD_ID}).
 */
public final class VisionCoreFabric implements ModInitializer, ClientModInitializer {
    @Override
    public void onInitialize() {
        VisionCore.init();
    }

    @Override
    public void onInitializeClient() {
        VisionCoreClient.init();
        WorldRenderEvents.LAST.register(context ->
                CoreSmokeRenderer.render(context.matrixStack(), context.tickDelta()));
    }
}
