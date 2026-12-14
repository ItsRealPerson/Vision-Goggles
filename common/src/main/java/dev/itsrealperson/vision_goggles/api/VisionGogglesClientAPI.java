package dev.itsrealperson.vision_goggles.api;

import dev.itsrealperson.vision_goggles.client.ThermalEntityPainter;
import dev.itsrealperson.vision_goggles.client.VisionHUDOverlay;
import dev.itsrealperson.vision_goggles.client.VisionRenderer;
import dev.itsrealperson.vision_goggles.client.VisionShaderManager;
import dev.itsrealperson.vision_goggles.client.hud.IHudModule;
import dev.itsrealperson.vision_goggles.client.lighting.FlashlightUniforms;
import dev.itsrealperson.vision_goggles.util.VisionMode;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Client-only public API for Vision Goggles addons (optical spectrum state, IR spotlight injection,
 * NVG glare triggers, thermal entity overrides/modifiers, suppression layers, and HUD overlays).
 *
 * <p><b>Side:</b> Client-only ({@link EnvType#CLIENT}). Never reference or invoke from dedicated
 * server code or server threads; use {@link VisionGogglesAPI} for common/server-safe queries.</p>
 *
 * <p><b>Thread safety:</b> Callback registration methods ({@link #registerFrameLightEmitter},
 * {@link #registerThermalEntityModifier}, {@link #registerThermalEntityColorOverride},
 * {@link #registerHudOverlayLayer}) are backed by {@link CopyOnWriteArrayList} and safe to call
 * during client initialization. Suppression calls delegate to the synchronized
 * {@link ClientSuppression} registry. Rendering, uniform emission, and optical state queries
 * should be invoked on the Minecraft client render/tick thread (external override fields are
 * {@code volatile} for safe visibility).</p>
 *
 * <p><b>Stability &amp; Deprecation Policy:</b> Public client API stable since {@code 2.0.0}.
 * Compatibility aliases are retained for satellite addons; any future removal or breaking change
 * will first be marked with {@code @Deprecated(since = "<version>", forRemoval = true)} and kept
 * for at least one minor release cycle before removal.</p>
 *
 * @since 2.0.0
 */
@Environment(EnvType.CLIENT)
public final class VisionGogglesClientAPI {

    private record ThermalColorOverride(Predicate<LivingEntity> matcher, ToIntFunction<LivingEntity> colorProvider) {}
    private record QueuedIrSpot(Vector3f worldPos, Vector3f direction, Vector3f rgbColor, float beamAngleRad, float range, float intensity) {}

    private static final List<BiFunction<LivingEntity, Float, Float>> THERMAL_ENTITY_MODIFIERS = new CopyOnWriteArrayList<>();
    private static final List<Predicate<LivingEntity>> THERMAL_EXCLUDED_ENTITIES = new CopyOnWriteArrayList<>();
    private static final List<ThermalColorOverride> THERMAL_COLOR_OVERRIDES = new CopyOnWriteArrayList<>();
    private static final List<Function<LivingEntity, Integer>> THERMAL_COLOR_FUNCTIONS = new CopyOnWriteArrayList<>();
    private static final List<Consumer<Float>> FRAME_LIGHT_EMITTERS = new CopyOnWriteArrayList<>();
    private static final List<QueuedIrSpot> QUEUED_IR_SPOTS = new CopyOnWriteArrayList<>();
    private static final List<BiConsumer<GuiGraphics, Float>> HUD_OVERLAY_LAYERS = new CopyOnWriteArrayList<>();
    private static volatile boolean insideFrameLightCallback = false;
    private static volatile VisionMode externalVisionOverride = null;
    private static volatile float externalVisionScopeRadius = 0.0f;
    private static volatile float externalScopeCenterU = 0.5f;
    private static volatile float externalScopeCenterV = 0.5f;
    private static volatile float externalScopeRadiusU = 0.0f;
    private static volatile float externalScopeRadiusV = 0.0f;
    private static volatile float externalShortCircuitIntensity = 0.0f;
    private static final java.util.concurrent.atomic.AtomicInteger FLASHLIGHT_SUPPRESSION_DEPTH = new java.util.concurrent.atomic.AtomicInteger(0);

    private VisionGogglesClientAPI() {
    }

    /**
     * Sets a full-screen external optical vision mode override.
     */
    public static void setExternalVisionOverride(@org.jetbrains.annotations.Nullable VisionMode mode) {
        setExternalVisionOverride(mode, 0.0f);
    }

    /**
     * Sets an external optical vision mode override (e.g. from weapon-mounted NVG or FLIR Thermal scopes).
     * When {@code scopeRadius > 0.0f}, the shader clips strictly to a circular/elliptical lens aperture
     * and leaves the surrounding view and world lightmap 100% untouched.
     * Pass {@code null} to clear the override and immediately restore normal or goggles vision.
     */
    public static void setExternalVisionOverride(@org.jetbrains.annotations.Nullable VisionMode mode, float scopeRadius) {
        externalVisionOverride = mode;
        externalVisionScopeRadius = (mode != null && scopeRadius > 0.0f) ? scopeRadius : 0.0f;
        if (mode == null || scopeRadius <= 0.0f) {
            clearExternalVisionScopeBounds();
        }
    }

    /**
     * Updates the live screen-space UV center and semi-axes of the active external scope lens for the current frame
     * (e.g. projected from a recoiling 3D weapon optic). All values are in OpenGL UV space {@code [0.0, 1.0]}.
     */
    public static void setExternalVisionScopeBounds(float centerU, float centerV, float radiusU, float radiusV) {
        if (Float.isFinite(centerU) && Float.isFinite(centerV)
                && Float.isFinite(radiusU) && Float.isFinite(radiusV)
                && radiusU > 0.001f && radiusV > 0.001f) {
            externalScopeCenterU = centerU;
            externalScopeCenterV = centerV;
            externalScopeRadiusU = radiusU;
            externalScopeRadiusV = radiusV;
        }
    }

    /** Clears per-frame live scope lens bounds, falling back to centered {@link #getExternalVisionScopeRadius()}. */
    public static void clearExternalVisionScopeBounds() {
        externalScopeCenterU = 0.5f;
        externalScopeCenterV = 0.5f;
        externalScopeRadiusU = 0.0f;
        externalScopeRadiusV = 0.0f;
    }

    /** Returns the active external optical vision mode override, or {@code null} if none is set. */
    @org.jetbrains.annotations.Nullable
    public static VisionMode getExternalVisionOverride() {
        return externalVisionOverride;
    }

    /** Returns the circular scope mask radius in aspect-corrected Y-normalized units (0.0 = full screen). */
    public static float getExternalVisionScopeRadius() {
        return externalVisionOverride != null ? externalVisionScopeRadius : 0.0f;
    }

    /** Returns the live scope lens UV center X (defaults to {@code 0.5f}). */
    public static float getExternalScopeCenterU() {
        return externalVisionOverride != null ? externalScopeCenterU : 0.5f;
    }

    /** Returns the live scope lens UV center Y (defaults to {@code 0.5f}). */
    public static float getExternalScopeCenterV() {
        return externalVisionOverride != null ? externalScopeCenterV : 0.5f;
    }

    /** Returns the live scope lens UV horizontal semi-axis ({@code 0.0f} when using fallback scalar radius). */
    public static float getExternalScopeRadiusU() {
        return externalVisionOverride != null ? externalScopeRadiusU : 0.0f;
    }

    /** Returns the live scope lens UV vertical semi-axis ({@code 0.0f} when using fallback scalar radius). */
    public static float getExternalScopeRadiusV() {
        return externalVisionOverride != null ? externalScopeRadiusV : 0.0f;
    }

    /** Alias for {@link #getExternalVisionScopeRadius()}. */
    public static float getExternalScopeRadius() {
        return getExternalVisionScopeRadius();
    }

    /** Returns true if the local player's visor is currently down and an optical shader mode is active, or an external override is active. */
    public static boolean isVisionActive() {
        return externalVisionOverride != null || (VisionRenderer.isVisorActive() && VisionRenderer.isVisionModeActive());
    }

    /** Returns true if the local player's visor or an external optic is currently active in Night Vision mode. */
    public static boolean isNightVisionActive() {
        VisionMode ext = externalVisionOverride;
        if (ext != null) {
            return ext == VisionMode.NIGHT_VISION;
        }
        return VisionRenderer.isVisorActive() && VisionRenderer.isVisionModeActive()
                && VisionRenderer.getCurrentVisionMode() == VisionMode.NIGHT_VISION;
    }

    /** Alias for {@link #isNightVisionActive()}. */
    public static boolean isLocalNightVisionActive() {
        return isNightVisionActive();
    }

    /** Returns true if the local player's visor or an external optic is currently active in Thermal mode. */
    public static boolean isThermalActive() {
        VisionMode ext = externalVisionOverride;
        if (ext != null) {
            return ext == VisionMode.THERMAL;
        }
        return (VisionRenderer.isVisorActive() && VisionRenderer.isVisionModeActive() && VisionRenderer.getCurrentVisionMode() == VisionMode.THERMAL)
                || (VisionRenderer.isVisorActive() && VisionShaderManager.isThermalShaderActive());
    }

    /** Alias for {@link #isThermalActive()}. */
    public static boolean isLocalThermalActive() {
        return isThermalActive();
    }

    /** Returns true if the local player's visor or an external optic is currently active in Biometric mode. */
    public static boolean isBiometricActive() {
        VisionMode ext = externalVisionOverride;
        if (ext != null) {
            return ext == VisionMode.BIOMETRIC;
        }
        return VisionRenderer.isVisorActive() && VisionRenderer.isVisionModeActive()
                && VisionRenderer.getCurrentVisionMode() == VisionMode.BIOMETRIC;
    }

    /** Returns true if the local player's visor or an external optic is currently active in Hydro mode. */
    public static boolean isHydroActive() {
        VisionMode ext = externalVisionOverride;
        if (ext != null) {
            return ext == VisionMode.HYDRO;
        }
        return VisionRenderer.isVisorActive() && VisionRenderer.isVisionModeActive()
                && VisionRenderer.getCurrentVisionMode() == VisionMode.HYDRO;
    }

    /** Returns the active {@link VisionMode} on the local client, or null if inactive. */
    public static VisionMode getActiveVisionMode() {
        VisionMode ext = externalVisionOverride;
        if (ext != null) {
            return ext;
        }
        return VisionRenderer.isVisorActive() ? VisionRenderer.getCurrentVisionMode() : null;
    }

    /** Alias for {@link #getActiveVisionMode()}. */
    public static VisionMode getLocalActiveMode() {
        VisionMode ext = externalVisionOverride;
        if (ext != null) {
            return ext;
        }
        if (!VisionRenderer.isVisorActive()) return null;
        VisionMode mode = VisionShaderManager.getActiveMode();
        return mode != null ? mode : VisionRenderer.getCurrentVisionMode();
    }

    /**
     * Returns the local player's current goggles battery percentage in {@code [0.0, 100.0]}.
     *
     * @return battery percentage
     * @since 2.0.0
     */
    public static float getBatteryPercent() {
        return VisionRenderer.getCurrentBatteryPct();
    }

    /**
     * Returns {@code true} if the local player's optical zoom is currently engaged.
     *
     * @return {@code true} when zoomed in
     * @since 2.0.0
     */
    public static boolean isZoomActive() {
        return VisionRenderer.isZoomActive();
    }

    /**
     * Returns the current optical zoom magnification factor ({@code 1.0f} when unzoomed).
     *
     * @return current zoom factor
     * @since 2.0.0
     */
    public static float getZoomFactor() {
        return VisionRenderer.getCurrentZoomFactor();
    }

    /** Triggers an immediate NVG optical glare/flash pulse (e.g. from IR lasers, flares, or weapon flashes). */
    public static void triggerOpticalGlare(float intensity) {
        if (intensity > 0.0f) {
            VisionShaderManager.triggerFlash(intensity);
        }
    }

    /** Alias for {@link #triggerOpticalGlare(float)}. */
    public static void triggerNvgGlare(float intensity) {
        if (intensity > 0.0f) {
            VisionShaderManager.triggerMuzzleFlash(intensity);
        }
    }

    /**
     * Sets an external water-like electronic short-circuit interference intensity in {@code [0.0f, 1.0f]}
     * (e.g. from EMP grenades) without turning off the goggles.
     */
    public static void setExternalShortCircuitIntensity(float intensity) {
        if (!Float.isFinite(intensity) || intensity <= 0.0f) {
            externalShortCircuitIntensity = 0.0f;
        } else {
            externalShortCircuitIntensity = Math.min(1.0f, intensity);
        }
    }

    /**
     * Returns the current external short-circuit interference intensity in {@code [0.0f, 1.0f]}.
     */
    public static float getExternalShortCircuitIntensity() {
        return externalShortCircuitIntensity;
    }

    /**
     * Registers a per-frame callback invoked inside {@link VisionRenderer#updateFlashlightEveryFrame}
     * immediately after {@link FlashlightUniforms#beginUpdate}, receiving the frame {@code partialTick}.
     */
    public static void registerFrameLightEmitter(Consumer<Float> emitter) {
        if (emitter != null && !FRAME_LIGHT_EMITTERS.contains(emitter)) {
            FRAME_LIGHT_EMITTERS.add(emitter);
        }
    }

    /**
     * Emits a collimated infrared beam or IR floodlight into {@link FlashlightUniforms} when
     * {@link #isNightVisionActive()} is true. Can be called either inside a {@link #registerFrameLightEmitter}
     * callback (recommended for frame-exact interpolation) or during client tick/render hooks.
     */
    public static void emitInfraredSpot(Vector3f worldPos, Vector3f direction, Vector3f rgbColor, float beamAngleRad, float range, float intensity) {
        if (!isNightVisionActive() || worldPos == null || direction == null || rgbColor == null || range <= 0.0f || intensity <= 0.0f) {
            return;
        }
        if (!insideFrameLightCallback) {
            if (QUEUED_IR_SPOTS.size() < 256) {
                QUEUED_IR_SPOTS.add(new QueuedIrSpot(
                        new Vector3f(worldPos),
                        new Vector3f(direction),
                        new Vector3f(rgbColor),
                        beamAngleRad,
                        range,
                        intensity
                ));
            }
            return;
        }
        submitInfraredSpotImmediate(worldPos, direction, rgbColor, beamAngleRad, range, intensity);
    }

    private static void submitInfraredSpotImmediate(Vector3f worldPos, Vector3f direction, Vector3f rgbColor, float beamAngleRad, float range, float intensity) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gameRenderer == null || mc.gameRenderer.getMainCamera() == null) {
            return;
        }
        Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        Vector3f relPos = new Vector3f(
                worldPos.x() - (float) camPos.x,
                worldPos.y() - (float) camPos.y,
                worldPos.z() - (float) camPos.z
        );
        Vector3f dir = new Vector3f(direction);
        if (dir.lengthSquared() > 1.0e-6f) {
            dir.normalize();
        } else {
            dir.set(0.0f, 0.0f, 1.0f);
        }

        float clampedAngle = Math.max(0.005f, Math.min(1.45f, beamAngleRad));
        float outerEdgeCos = (float) Math.cos(clampedAngle);
        float innerCoreCos = (float) Math.cos(clampedAngle * 0.45f);
        float coneInner = Math.min(outerEdgeCos, innerCoreCos - 0.002f);
        float coneOuter = Math.max(innerCoreCos, coneInner + 0.002f);

        float actualRange = range;
        if (mc.player != null && mc.level != null) {
            Vec3 startVec = new Vec3(worldPos.x(), worldPos.y(), worldPos.z());
            Vec3 endVec = startVec.add(dir.x() * range, dir.y() * range, dir.z() * range);
            var hitResult = mc.level.clip(new net.minecraft.world.level.ClipContext(
                    startVec,
                    endVec,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE,
                    mc.player
            ));
            if (hitResult.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                actualRange = (float) Math.min(range, hitResult.getLocation().distanceTo(startVec) + 1.0);
            }
        }

        FlashlightUniforms.addCustomSpot(relPos, dir, rgbColor, coneInner, coneOuter, actualRange, intensity);
    }

    /**
     * Internal hook called by {@link VisionRenderer#updateFlashlightEveryFrame} right after {@code FlashlightUniforms.beginUpdate(...)}.
     */
    public static void invokeFrameLightEmitters(float partialTick) {
        insideFrameLightCallback = true;
        try {
            for (Consumer<Float> emitter : FRAME_LIGHT_EMITTERS) {
                try {
                    emitter.accept(partialTick);
                } catch (Throwable ignored) {
                }
            }
            if (!QUEUED_IR_SPOTS.isEmpty()) {
                if (isNightVisionActive()) {
                    for (QueuedIrSpot spot : QUEUED_IR_SPOTS) {
                        submitInfraredSpotImmediate(spot.worldPos(), spot.direction(), spot.rgbColor(), spot.beamAngleRad(), spot.range(), spot.intensity());
                    }
                }
                QUEUED_IR_SPOTS.clear();
            }
        } finally {
            insideFrameLightCallback = false;
        }
    }

    /**
     * Registers a predicate identifying {@link LivingEntity} instances that do not emit thermal
     * heat (e.g. cold mechanical constructs, drones, or UGVs). Matching entities are excluded from
     * {@link ThermalEntityPainter#emitsThermalHeat(LivingEntity)}, skipped in {@code ThermalMask},
     * and reported with {@code emits_heat = false} in the Lua world scanner.
     *
     * @param matcher predicate returning {@code true} for entities that should not emit thermal heat
     * @since 2.0.0
     */
    public static void registerThermalExcludedEntity(Predicate<LivingEntity> matcher) {
        if (matcher != null) {
            THERMAL_EXCLUDED_ENTITIES.add(matcher);
        }
    }

    /**
     * Returns {@code true} if any registered exclusion predicate marks {@code entity} as thermally cold.
     *
     * @param entity living entity being evaluated; may be {@code null}
     * @return {@code true} if excluded from thermal emission
     * @since 2.0.0
     */
    public static boolean isThermalExcludedEntity(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        for (Predicate<LivingEntity> predicate : THERMAL_EXCLUDED_ENTITIES) {
            try {
                if (predicate.test(entity)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /**
     * Registers a modifier callback {@code (entity, baseHeat) -> modifiedHeat} invoked when
     * computing thermal signatures in {@code ThermalEntityPainter}.
     */
    public static void registerThermalEntityModifier(BiFunction<LivingEntity, Float, Float> modifier) {
        if (modifier != null) {
            THERMAL_ENTITY_MODIFIERS.add(modifier);
        }
    }

    /**
     * Evaluates all registered thermal entity heat modifiers for {@code entity}, clamping the
     * resulting normalized heat value to {@code [0.0f, 1.0f]}.
     *
     * @param entity   living entity being rendered into the thermal mask
     * @param baseHeat baseline heat value in {@code [0.0f, 1.0f]}
     * @return modified heat value in {@code [0.0f, 1.0f]}
     * @since 2.0.0
     */
    public static float applyThermalEntityModifiers(LivingEntity entity, float baseHeat) {
        float heat = baseHeat;
        for (BiFunction<LivingEntity, Float, Float> mod : THERMAL_ENTITY_MODIFIERS) {
            try {
                Float res = mod.apply(entity, heat);
                if (res != null) {
                    heat = Math.max(0.0f, Math.min(1.0f, res));
                }
            } catch (Throwable ignored) {
            }
        }
        return heat;
    }

    /**
     * Registers a thermal entity color override pair {@code (matcher, colorProvider)} used by
     * {@link ThermalEntityPainter#resolveEntityThermalColor(LivingEntity)}.
     */
    public static void registerThermalEntityColorOverride(Predicate<LivingEntity> matcher, ToIntFunction<LivingEntity> colorProvider) {
        if (matcher == null || colorProvider == null) {
            return;
        }
        THERMAL_COLOR_OVERRIDES.add(new ThermalColorOverride(matcher, colorProvider));
        ThermalEntityPainter.setHasPerEntityCustomColor(true);
    }

    /**
     * Single-function overload for thermal entity color override {@code entity -> nullableRgbInt}.
     */
    public static void registerThermalEntityColorOverride(Function<LivingEntity, Integer> override) {
        if (override != null) {
            THERMAL_COLOR_FUNCTIONS.add(override);
            ThermalEntityPainter.setHasPerEntityCustomColor(true);
        }
    }

    /**
     * Resolves the first matching custom thermal RGB color override for {@code entity}.
     *
     * @param entity living entity being rendered; may be {@code null}
     * @return packed {@code 0xRRGGBB} color override, or {@code null} if none matched
     * @since 2.0.0
     */
    public static Integer resolveThermalEntityColorOverride(LivingEntity entity) {
        if (entity == null) {
            return null;
        }
        for (ThermalColorOverride entry : THERMAL_COLOR_OVERRIDES) {
            try {
                if (entry.matcher().test(entity)) {
                    return entry.colorProvider().applyAsInt(entity) & 0x00FFFFFF;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Function<LivingEntity, Integer> fn : THERMAL_COLOR_FUNCTIONS) {
            try {
                Integer col = fn.apply(entity);
                if (col != null) {
                    return col & 0x00FFFFFF;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * Registers a custom HUD overlay layer {@code (guiGraphics, partialTicks)} rendered when
     * the local player's goggles visor is active.
     */
    public static void registerHudOverlayLayer(BiConsumer<GuiGraphics, Float> layer) {
        if (layer != null) {
            HUD_OVERLAY_LAYERS.add(layer);
        }
    }

    /**
     * Internal hook invoked by {@link VisionHUDOverlay#render(GuiGraphics, float)} to render all
     * registered {@link BiConsumer} HUD overlay layers.
     *
     * @param gui          active GUI graphics context
     * @param partialTicks frame partial tick
     * @since 2.0.0
     */
    public static void renderHudOverlayLayers(GuiGraphics gui, float partialTicks) {
        for (BiConsumer<GuiGraphics, Float> layer : HUD_OVERLAY_LAYERS) {
            try {
                layer.accept(gui, partialTicks);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Functional interface for custom HUD overlay layers rendered while Vision Goggles are active.
     *
     * @since 2.0.0
     */
    @FunctionalInterface
    public interface HudOverlayLayer {
        /**
         * Renders a custom HUD overlay layer on the client render thread.
         *
         * @param gui          active GUI graphics context
         * @param goggles      equipped goggles stack
         * @param partialTicks frame partial tick
         * @param width        scaled GUI width
         * @param height       scaled GUI height
         */
        void render(GuiGraphics gui, ItemStack goggles, float partialTicks, int width, int height);
    }

    /**
     * Registers a custom HUD overlay module rendered inside {@link VisionHUDOverlay#render(GuiGraphics, float)}
     * whenever Vision Goggles are equipped and active.
     */
    public static void registerHudOverlayLayer(IHudModule layer) {
        if (layer != null) {
            VisionHUDOverlay.registerModule(layer);
        }
    }

    /**
     * Functional overload to register a HUD overlay layer that always renders when the visor is active.
     */
    public static void registerHudOverlayLayer(HudOverlayLayer renderer) {
        if (renderer == null) {
            return;
        }
        VisionHUDOverlay.registerModule(new IHudModule() {
            @Override
            public boolean shouldRender(Player player, ItemStack goggles) {
                return true;
            }

            @Override
            public void render(GuiGraphics gui, ItemStack goggles, float partialTicks, int width, int height) {
                renderer.render(gui, goggles, partialTicks, width, height);
            }
        });
    }

    // --- Reference-counted client suppression API ---

    /**
     * Pushes a reference-counted suppression for {@code layer} attributed to {@code source}.
     * Thread-safe; delegates to {@link ClientSuppression#push(ClientSuppression.Layer, String)}.
     *
     * @param layer  client subsystem layer to suppress
     * @param source caller identifier (e.g. addon mod ID)
     * @since 2.0.0
     */
    public static void pushSuppression(ClientSuppression.Layer layer, String source) {
        ClientSuppression.push(layer, source);
    }

    /**
     * Pops a previously pushed suppression for {@code layer} attributed to {@code source}.
     * Thread-safe; delegates to {@link ClientSuppression#pop(ClientSuppression.Layer, String)}.
     *
     * @param layer  client subsystem layer to unsuppress
     * @param source caller identifier matching the earlier {@link #pushSuppression}
     * @since 2.0.0
     */
    public static void popSuppression(ClientSuppression.Layer layer, String source) {
        ClientSuppression.pop(layer, source);
    }

    /**
     * Returns {@code true} if {@code layer} is currently suppressed by at least one source.
     *
     * @param layer client subsystem layer to query
     * @return {@code true} if suppressed
     * @since 2.0.0
     */
    public static boolean isSuppressed(ClientSuppression.Layer layer) {
        return ClientSuppression.isActive(layer);
    }

    /**
     * Clears all suppression entries held by {@code source} across every {@link ClientSuppression.Layer}.
     *
     * @param source caller identifier to clear
     * @since 2.0.0
     */
    public static void clearSuppressionSource(String source) {
        ClientSuppression.clearSource(source);
    }

    /**
     * Returns {@code true} if the thermal PostChain is currently active (for optics addons).
     *
     * @return {@code true} when thermal post-processing is active
     * @since 2.0.0
     */
    public static boolean isThermalShaderActive() {
        return VisionShaderManager.isThermalShaderActive();
    }

    /** Maximum supported range (in blocks) for {@link #emitVehicleBeam}. */
    public static final float MAX_VEHICLE_BEAM_RANGE = 64.0f;
    /** Minimum supported outer cone half-angle (in degrees) for {@link #emitVehicleBeam}. */
    public static final float MIN_VEHICLE_BEAM_OUTER_DEGREES = 5.0f;
    /** Maximum supported outer cone half-angle (in degrees) for {@link #emitVehicleBeam} ({@code cos(65°) ≈ 0.4226 >= 0.42}). */
    public static final float MAX_VEHICLE_BEAM_OUTER_DEGREES = 65.0f;

    /**
     * Emits a custom spotlight in camera-relative space on the client render thread.
     * Public API equivalent of {@code FlashlightUniforms.addCustomSpot(...)}.
     *
     * @param relPos    camera-relative spotlight origin
     * @param dir       normalized world-space beam direction
     * @param color     linear RGB beam color
     * @param coneInner cosine of outer penumbra edge
     * @param coneOuter cosine of inner core edge
     * @param range     maximum beam range in blocks
     * @param intensity beam intensity multiplier
     * @since 2.0.0
     */
    public static void emitCustomSpot(Vector3f relPos,
                                      Vector3f dir,
                                      Vector3f color,
                                      float coneInner,
                                      float coneOuter,
                                      float range,
                                      float intensity) {
        FlashlightUniforms.addCustomSpot(relPos, dir, color, coneInner, coneOuter, range, intensity);
    }

    /**
     * Convenience helper for vehicle mods to emit a single wide, long-range headlight beam in one line.
     *
     * <p>Accepts world-space {@code pos} and {@code dir} (automatically converting to camera-relative
     * coordinates when the Minecraft client camera is active) and computes {@code cosOuter} /
     * {@code cosInner} from {@code outerDegrees}. Safely clamps {@code range} to {@code [1, 64]} blocks
     * and {@code outerDegrees} to {@code [5°, 65°]} ({@code cosOuter >= 0.42}), consuming only 1 spotlight
     * slot and 1 shadow atlas tile per vehicle.</p>
     *
     * @param pos          world-space origin of the headlight beam (e.g. interpolated vehicle front center)
     * @param dir          world-space beam direction (automatically normalized)
     * @param range        beam reach in blocks, clamped to {@code [1.0, 64.0]} (recommended {@code 50–55f})
     * @param outerDegrees outer cone half-angle in degrees, clamped to {@code [5.0, 65.0]} (recommended {@code 45–52f})
     * @param r            linear red component ({@code >= 0.0})
     * @param g            linear green component ({@code >= 0.0})
     * @param b            linear blue component ({@code >= 0.0})
     * @param intensity    beam intensity multiplier ({@code > 0.0}, e.g. {@code 1.35f–1.6f})
     * @since 2.0.0
     */
    public static void emitVehicleBeam(Vec3 pos,
                                       Vec3 dir,
                                       float range,
                                       float outerDegrees,
                                       float r,
                                       float g,
                                       float b,
                                       float intensity) {
        if (pos == null || dir == null || !Float.isFinite(range) || range <= 0.0f
                || !Float.isFinite(intensity) || intensity <= 0.0f) {
            return;
        }
        double camX = 0.0;
        double camY = 0.0;
        double camZ = 0.0;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
            Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
            camX = camPos.x;
            camY = camPos.y;
            camZ = camPos.z;
        }
        Vector3f relPos = new Vector3f(
                (float) (pos.x - camX),
                (float) (pos.y - camY),
                (float) (pos.z - camZ)
        );
        Vector3f normDir = new Vector3f((float) dir.x, (float) dir.y, (float) dir.z);
        if (normDir.lengthSquared() > 1.0e-6f) {
            normDir.normalize();
        } else {
            normDir.set(0.0f, 0.0f, 1.0f);
        }

        float clampedRange = Math.max(1.0f, Math.min(MAX_VEHICLE_BEAM_RANGE, range));
        float clampedOuterDeg = Float.isFinite(outerDegrees)
                ? Math.max(MIN_VEHICLE_BEAM_OUTER_DEGREES, Math.min(MAX_VEHICLE_BEAM_OUTER_DEGREES, outerDegrees))
                : 48.0f;
        float outerRad = (float) Math.toRadians(clampedOuterDeg);
        float innerRad = outerRad * 0.55f;
        float cosOuter = Math.max(0.42f, (float) Math.cos(outerRad));
        float cosInner = Math.max(cosOuter + 0.002f, (float) Math.cos(innerRad));

        float cr = Float.isFinite(r) ? Math.max(0.0f, r) : 1.0f;
        float cg = Float.isFinite(g) ? Math.max(0.0f, g) : 1.0f;
        float cb = Float.isFinite(b) ? Math.max(0.0f, b) : 1.0f;

        FlashlightUniforms.addCustomSpot(relPos, normDir, new Vector3f(cr, cg, cb), cosOuter, cosInner, clampedRange, intensity);
    }

    /**
     * Temporarily suppresses flashlight shader uniform application (forces {@code u_VGLightCount = 0})
     * for isolated offscreen render passes such as remote 1000-block CCTV scenes.
     * Must always be paired with {@link #popFlashlightSuppression()} in a {@code finally} block.
     */
    public static void pushFlashlightSuppression() {
        FLASHLIGHT_SUPPRESSION_DEPTH.incrementAndGet();
    }

    /**
     * Releases one level of flashlight shader suppression pushed by {@link #pushFlashlightSuppression()}.
     */
    public static void popFlashlightSuppression() {
        FLASHLIGHT_SUPPRESSION_DEPTH.updateAndGet(v -> v > 0 ? v - 1 : 0);
    }

    /**
     * Returns {@code true} while an isolated offscreen render pass has suppressed flashlight uniforms.
     */
    public static boolean isFlashlightRenderingSuppressed() {
        return FLASHLIGHT_SUPPRESSION_DEPTH.get() > 0;
    }
}
