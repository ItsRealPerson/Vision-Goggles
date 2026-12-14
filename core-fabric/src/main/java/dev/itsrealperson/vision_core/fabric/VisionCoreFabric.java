package dev.itsrealperson.vision_core.fabric;

import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.client.VisionCoreClient;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.ModInitializer;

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
    }
}
