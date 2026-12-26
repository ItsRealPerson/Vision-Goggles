package dev.itsrealperson.vision_core.api;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Client-side, reference-counted suppression registry shared by Vision Core, Vision Goggles,
 * and satellite addons.
 *
 * <p>Each addon pushes a {@link Layer} when it takes over the screen (e.g. drone FPV or turret
 * camera) and pops it when returning control. Multiple sources may suppress the same layer
 * concurrently; the layer remains suppressed until every source has popped its matching pushes.</p>
 *
 * <p><b>Side:</b> Client-only. Never invoke from a dedicated server thread.</p>
 *
 * <p><b>Thread safety:</b> All public static methods are {@code synchronized} on
 * {@code ClientSuppression.class} and therefore thread-safe.</p>
 *
 * @since 2.0.0
 */
public final class ClientSuppression {

    /**
     * Suppressible Vision client subsystems.
     *
     * @since 2.0.0
     */
    public enum Layer {
        /** Optical HUD overlays (battery, biometric, Lua layers). */
        HUD,
        /** Post-process PostChain (NVG / thermal / etc.). */
        SHADER,
        /** Vision render state: lightmap, visor, first-person hand occlusion, volumetric beams. */
        VISION_RENDER,
        /** Vision keybinds (toggle, zoom, flashlight, radial menu). */
        KEYBINDS
    }

    private static final Map<Layer, Map<String, Integer>> COUNTS = new EnumMap<>(Layer.class);

    private ClientSuppression() {
    }

    private static String safeSource(String source) {
        return (source == null || source.isBlank()) ? "anonymous" : source;
    }

    public static synchronized void push(Layer layer, String source) {
        if (layer == null) return;
        COUNTS.computeIfAbsent(layer, l -> new HashMap<>())
              .merge(safeSource(source), 1, Integer::sum);
    }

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

    public static synchronized boolean isActive(Layer layer) {
        if (layer == null) return false;
        Map<String, Integer> map = COUNTS.get(layer);
        return map != null && !map.isEmpty();
    }

    public static synchronized void clearSource(String source) {
        String key = safeSource(source);
        COUNTS.values().forEach(map -> map.remove(key));
        COUNTS.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    public static synchronized void clearAll() {
        COUNTS.clear();
    }
}
