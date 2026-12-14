package dev.itsrealperson.vision_core.api;

import dev.itsrealperson.vision_core.VisionCore;

/**
 * Common/server-safe public API for Vision Core ({@value #MOD_ID}).
 *
 * <p><b>Side:</b> Common (safe to reference on both physical client and dedicated server). Never
 * imports {@code net.minecraft.client.*}; use {@link VisionCoreClientAPI} for client-only optical,
 * shader, FBO, and lighting hooks.</p>
 *
 * <p>Phase 0 scaffold: shared registries and scripting bridges will be migrated here in Phases 1–2.</p>
 *
 * @since 2.0.0
 */
public final class VisionCoreAPI {
    /** Canonical mod identifier for Vision Core ({@value}). */
    public static final String MOD_ID = VisionCore.MOD_ID;

    /** Semantic API version string. */
    public static final String API_VERSION = "2.0.0";

    private VisionCoreAPI() {
    }

    /**
     * Returns {@code true} once Vision Core common initialization has completed.
     *
     * @return initialization state
     */
    public static boolean isReady() {
        return VisionCore.isInitialized();
    }
}
