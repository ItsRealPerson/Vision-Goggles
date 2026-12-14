package dev.itsrealperson.vision_core.api;

import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.scripting.LuaSandboxRuntime;

import java.util.Map;

/**
 * Common/server-safe public API for Vision Core ({@value #MOD_ID}).
 *
 * <p><b>Side:</b> Common (safe to reference on both physical client and dedicated server). Never
 * imports {@code net.minecraft.client.*}; use {@link VisionCoreClientAPI} for client-only optical,
 * shader, FBO, and lighting hooks.</p>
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

    /**
     * Registers a global Lua table using standard Java types ({@link Map},
     * {@link java.util.function.Supplier}, {@link java.util.function.Function}) without exposing
     * relocated {@code org.luaj.vm2.*} classes across mod boundaries.
     *
     * <p>Thread-safe; call during mod initialization before Lua scripts execute.</p>
     *
     * @param tableName global Lua variable name to bind
     * @param members   map of member names to Java values/callbacks
     * @since 2.0.0
     */
    public static void registerLuaGlobalTable(String tableName, Map<String, Object> members) {
        LuaSandboxRuntime.registerGlobalTable(tableName, members);
    }
}
