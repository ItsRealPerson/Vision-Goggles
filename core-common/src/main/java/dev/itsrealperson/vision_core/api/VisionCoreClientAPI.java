package dev.itsrealperson.vision_core.api;

import dev.itsrealperson.vision_core.VisionCore;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/**
 * Client-only public API for Vision Core ({@value VisionCoreAPI#MOD_ID}).
 *
 * <p><b>Side:</b> Client-only ({@link EnvType#CLIENT}). Never reference or invoke from dedicated
 * server code or server threads.</p>
 *
 * <p>Phase 0 scaffold: dynamic flashlight/IR emitters, thermal mask overrides, optical post-process
 * hooks, and HUD overlay layers will be migrated here in Phase 1.</p>
 *
 * @since 2.0.0
 */
@Environment(EnvType.CLIENT)
public final class VisionCoreClientAPI {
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
}
