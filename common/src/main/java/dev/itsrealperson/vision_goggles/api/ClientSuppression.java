package dev.itsrealperson.vision_goggles.api;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Client-side, reference-counted suppression registry shared by Vision Goggles addons.
 *
 * <p>Each addon pushes a {@link Layer} when it takes over the screen (e.g. drone FPV or turret
 * camera) and pops it when returning control. Multiple sources may suppress the same layer
 * concurrently; the layer remains suppressed until every source has popped its matching pushes.</p>
 *
 * <p><b>Side:</b> Client-only. Never invoke from a dedicated server thread.</p>
 *
 * <p><b>Thread safety:</b> All public static methods are {@code synchronized} on
 * {@code ClientSuppression.class} and therefore thread-safe, though suppression transitions are
 * intended to be driven from the client render/tick thread.</p>
 *
 * <p><b>Stability &amp; Deprecation Policy:</b> Public API stable since {@code 2.0.0}. Any future
 * removal or breaking change will first be marked with
 * {@code @Deprecated(since = "<version>", forRemoval = true)} and retained for at least one minor
 * release cycle before removal.</p>
 *
 * @since 2.0.0
 */
public final class ClientSuppression {

    /**
     * Suppressible Vision Goggles client subsystems.
     *
     * @since 2.0.0
     */
    public enum Layer {
        /** Vision Goggles' own HUD (battery, biometric, Lua layers). */
        HUD,
        /** The post-process PostChain (NVG / thermal / etc.). */
        SHADER,
        /** Vision render state: lightmap, visor, first-person hand occlusion. */
        VISION_RENDER,
        /** Vision Goggles keybinds (N toggle, zoom, flashlight, radial menu). */
        KEYBINDS
    }

    private static final Map<Layer, Map<String, Integer>> COUNTS = new EnumMap<>(Layer.class);

    private ClientSuppression() {}

    private static String safeSource(String source) {
        return (source == null || source.isBlank()) ? "anonymous" : source;
    }

    /**
     * Increments the suppression reference count of {@code layer} for {@code source}.
     *
     * @param layer  subsystem layer to suppress; ignored if {@code null}
     * @param source caller identifier (e.g. mod ID); blank/null defaults to {@code "anonymous"}
     * @since 2.0.0
     */
    public static synchronized void push(Layer layer, String source) {
        if (layer == null) return;
        COUNTS.computeIfAbsent(layer, l -> new HashMap<>())
              .merge(safeSource(source), 1, Integer::sum);
    }

    /**
     * Decrements the suppression reference count of {@code layer} for {@code source}, removing the
     * entry once it reaches {@code 0}. Safe to call even if no matching push is active.
     *
     * @param layer  subsystem layer to unsuppress; ignored if {@code null}
     * @param source caller identifier matching the earlier {@link #push(Layer, String)}
     * @since 2.0.0
     */
    public static synchronized void pop(Layer layer, String source) {
        if (layer == null) return;
        Map<String, Integer> map = COUNTS.get(layer);
        if (map == null) return;
        String key = safeSource(source);
        Integer value = map.get(key);
        if (value == null) return;
        if (value <= 1) map.remove(key);
        else map.put(key, value - 1);
        if (map.isEmpty()) COUNTS.remove(layer);
    }

    /**
     * Returns {@code true} if at least one source is currently suppressing {@code layer}.
     *
     * @param layer subsystem layer to query; {@code null} returns {@code false}
     * @return {@code true} if suppressed
     * @since 2.0.0
     */
    public static synchronized boolean isActive(Layer layer) {
        if (layer == null) return false;
        Map<String, Integer> map = COUNTS.get(layer);
        return map != null && !map.isEmpty();
    }

    /**
     * Removes all suppression entries held by {@code source} across every {@link Layer}.
     * Useful as a cleanup safety net when an addon view closes unexpectedly.
     *
     * @param source caller identifier whose entries should be cleared
     * @since 2.0.0
     */
    public static synchronized void clearSource(String source) {
        String key = safeSource(source);
        COUNTS.values().forEach(map -> map.remove(key));
        COUNTS.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    /**
     * Clears all suppression entries across all sources and layers (e.g. on world disconnect).
     *
     * @since 2.0.0
     */
    public static synchronized void clearAll() {
        COUNTS.clear();
    }
}
