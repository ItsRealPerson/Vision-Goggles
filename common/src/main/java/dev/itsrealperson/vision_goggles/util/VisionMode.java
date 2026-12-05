package dev.itsrealperson.vision_goggles.util;

import dev.itsrealperson.vision_goggles.Vision_goggles;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Built-in optical vision modes supported by Vision Goggles and external optics addons.
 *
 * <p><b>Side:</b> Common (safe to reference on both client and dedicated server). Note that
 * {@link #getShaderLocation()} points to a client-side PostChain asset.</p>
 *
 * <p><b>Thread safety:</b> Immutable enum; completely thread-safe.</p>
 *
 * <p><b>Stability &amp; Deprecation Policy:</b> Stable since {@code 2.0.0}. Numeric IDs
 * ({@code 0}–{@code 3}) and module {@link ResourceLocation} identifiers are persisted in item NBT
 * and network packets and will not be renumbered. Any future removal or deprecation will use
 * {@code @Deprecated(since = "<version>", forRemoval = true)} for at least one minor release
 * cycle before removal.</p>
 *
 * @since 2.0.0
 */
public enum VisionMode {
    /** Low-light phosphor amplification with IR spotlight sensitivity ({@code id = 0}). */
    NIGHT_VISION(0, "hud.vision_goggles.mode_night", "shaders/post/nvg.json", ModConstants.ID_NIGHT_VISION),
    /** FLIR thermal imaging with isolated entity heat mask ({@code id = 1}). */
    THERMAL(1, "hud.vision_goggles.mode_thermal", "shaders/post/thermal.json", ModConstants.ID_THERMAL),
    /** Underwater optical clarity and sonar-compatible mode ({@code id = 2}). */
    HYDRO(2, "hud.vision_goggles.mode_hydro", "shaders/post/hydro.json", ModConstants.ID_HYDRO),
    /** Tactical AR biometric target-lock and IFF mode ({@code id = 3}). */
    BIOMETRIC(3, "hud.vision_goggles.mode_bio", "shaders/post/bio.json", ModConstants.ID_BIOMETRIC);

    private final int id;
    private final String translationKey;
    private final ResourceLocation shaderLocation;
    private final ResourceLocation moduleLocation;

    VisionMode(int id, String translationKey, String shaderPath, String moduleLocation) {
        this.id = id;
        this.translationKey = translationKey;
        this.shaderLocation = new ResourceLocation(Vision_goggles.MOD_ID, shaderPath);
        this.moduleLocation = new ResourceLocation(moduleLocation);
    }

    /**
     * Returns the stable numeric ID persisted in NBT and network packets.
     *
     * @return numeric mode ID
     * @since 2.0.0
     */
    public int getId() {
        return id;
    }

    /**
     * Returns the localized display name {@link Component} for HUD/tooltip rendering.
     *
     * @return translatable display name component
     * @since 2.0.0
     */
    public Component getDisplayName() {
        return Component.translatable(translationKey);
    }

    /**
     * Returns the client-side PostChain JSON {@link ResourceLocation} for this mode.
     *
     * @return shader PostChain resource location
     * @since 2.0.0
     */
    public ResourceLocation getShaderLocation() {
        return shaderLocation;
    }

    /**
     * Returns the canonical hardware module {@link ResourceLocation} associated with this mode.
     *
     * @return module resource location
     * @since 2.0.0
     */
    public ResourceLocation getModuleLocation() {
        return moduleLocation;
    }

    /**
     * Resolves a {@link VisionMode} by its numeric {@link #getId()}, defaulting to
     * {@link #NIGHT_VISION} if the ID is unknown.
     *
     * @param id numeric mode ID
     * @return matching {@link VisionMode}, or {@link #NIGHT_VISION}
     * @since 2.0.0
     */
    public static VisionMode byId(int id) {
        for (VisionMode mode : values()) {
            if (mode.id == id) return mode;
        }
        return NIGHT_VISION; // Default
    }

    /**
     * Resolves a {@link VisionMode} by its module location string (e.g.
     * {@code "vision_goggles:thermal"}) or legacy enum constant name (e.g. {@code "THERMAL"}).
     *
     * @param location module location or enum name
     * @return matching {@link VisionMode}, or {@code null} if unrecognized
     * @since 2.0.0
     */
    public static VisionMode byLocation(String location) {
        for (VisionMode mode : values()) {
            if (mode.moduleLocation.toString().equals(location)) return mode;
        }
        // Fallback for legacy names
        try {
            return valueOf(location);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
