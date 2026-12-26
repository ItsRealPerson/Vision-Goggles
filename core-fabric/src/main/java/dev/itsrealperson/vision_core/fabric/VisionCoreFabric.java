package dev.itsrealperson.vision_core.fabric;

import dev.itsrealperson.vision_core.VisionCore;
import net.fabricmc.api.ModInitializer;

/**
 * Fabric common entrypoint for Vision Core ({@value VisionCore#MOD_ID}).
 *
 * <p>Kept strictly free of client-only imports so dedicated servers can load it safely.</p>
 */
public final class VisionCoreFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        VisionCore.init();
    }
}
