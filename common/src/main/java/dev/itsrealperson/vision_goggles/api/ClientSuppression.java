package dev.itsrealperson.vision_goggles.api;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Client-side, reference-counted suppression state shared by addons.
 * Each addon "pushes" a layer when it takes over the screen (e.g. drone FPV)
 * and "pops" it when it returns. Multiple sources can suppress the same layer;
 * the layer stays suppressed until every source has popped.
 *
 * Client-only. Never call from a dedicated server thread.
 */
public final class ClientSuppression {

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

    /** Increments the suppression reference count of {@code layer} for {@code source}. */
    public static synchronized void push(Layer layer, String source) {
        if (layer == null) return;
        COUNTS.computeIfAbsent(layer, l -> new HashMap<>())
              .merge(safeSource(source), 1, Integer::sum);
    }

    /** Decrements the suppression reference count; removes the entry when it reaches 0. */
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

    /** {@code true} if at least one source is currently suppressing {@code layer}. */
    public static synchronized boolean isActive(Layer layer) {
        if (layer == null) return false;
        Map<String, Integer> map = COUNTS.get(layer);
        return map != null && !map.isEmpty();
    }

    /** Removes all suppression entries held by {@code source} (safety net). */
    public static synchronized void clearSource(String source) {
        String key = safeSource(source);
        COUNTS.values().forEach(map -> map.remove(key));
        COUNTS.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    /** Clears all suppression entries (e.g. when disconnecting from a world). */
    public static synchronized void clearAll() {
        COUNTS.clear();
    }
}
