package dev.itsrealperson.vision_core.api;

/**
 * Runtime feature toggles for the Vision Core dynamic lighting engine.
 *
 * <p>Host mods (such as Vision Goggles) can synchronize their own configuration values into these
 * flags on startup and on config reload without creating any compile-time dependency from
 * {@code vision_core} back to the host mod.</p>
 *
 * @since 2.0.0
 */
public final class VisionCoreLightingConfig {

    /** Master toggle for dynamic spotlight uniform collection and upload. */
    public static volatile boolean enableDynamicLighting = true;

    /** Enables the 4x4 shadow depth atlas pass ({@code VisionShadowMapRenderer}). */
    public static volatile boolean enableDynamicShadows = true;

    /** Enables volumetric spotlight beam raymarching ({@code VolumetricBeamRenderer}). */
    public static volatile boolean enableVolumetricBeams = true;

    private VisionCoreLightingConfig() {
    }
}
