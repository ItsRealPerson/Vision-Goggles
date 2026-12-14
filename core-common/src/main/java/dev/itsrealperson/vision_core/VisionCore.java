package dev.itsrealperson.vision_core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Core entrypoint for Vision Core ({@value #MOD_ID}), the shared optical, shader, dynamic lighting,
 * and scripting runtime library for Vision Goggles and satellite mods.
 *
 * @since 2.0.0
 */
public final class VisionCore {
    public static final String MOD_ID = "vision_core";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static volatile boolean initialized = false;
    private static volatile boolean clientInitialized = false;

    private VisionCore() {
    }

    /**
     * Common/server-safe initialization invoked by platform entrypoints.
     */
    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        LOGGER.info("Initializing Vision Core ({})", MOD_ID);
    }

    /**
     * Client-side initialization invoked by platform client entrypoints.
     */
    public static void initClient() {
        if (clientInitialized) {
            return;
        }
        clientInitialized = true;
        LOGGER.info("Initializing Vision Core client runtime ({})", MOD_ID);
    }

    public static boolean isInitialized() {
        return initialized;
    }

    public static boolean isClientInitialized() {
        return clientInitialized;
    }
}
