package dev.itsrealperson.vision_goggles.api;

/**
 * Compatibility facade over {@link dev.itsrealperson.vision_core.api.ClientSuppression}.
 *
 * <p>Retains the exact {@code 2.0.0} public API for satellite addons (e.g. IR &amp; Ballistics,
 * EagleEye &amp; Drones) while sharing the single underlying reference-counted registry in
 * {@code vision_core}.</p>
 *
 * @since 2.0.0
 */
public final class ClientSuppression {

    public enum Layer {
        HUD,
        SHADER,
        VISION_RENDER,
        KEYBINDS
    }

    private ClientSuppression() {
    }

    private static dev.itsrealperson.vision_core.api.ClientSuppression.Layer toCore(Layer layer) {
        if (layer == null) return null;
        return switch (layer) {
            case HUD -> dev.itsrealperson.vision_core.api.ClientSuppression.Layer.HUD;
            case SHADER -> dev.itsrealperson.vision_core.api.ClientSuppression.Layer.SHADER;
            case VISION_RENDER -> dev.itsrealperson.vision_core.api.ClientSuppression.Layer.VISION_RENDER;
            case KEYBINDS -> dev.itsrealperson.vision_core.api.ClientSuppression.Layer.KEYBINDS;
        };
    }

    public static void push(Layer layer, String source) {
        dev.itsrealperson.vision_core.api.ClientSuppression.push(toCore(layer), source);
    }

    public static void pop(Layer layer, String source) {
        dev.itsrealperson.vision_core.api.ClientSuppression.pop(toCore(layer), source);
    }

    public static boolean isActive(Layer layer) {
        return dev.itsrealperson.vision_core.api.ClientSuppression.isActive(toCore(layer));
    }

    public static void clearSource(String source) {
        dev.itsrealperson.vision_core.api.ClientSuppression.clearSource(source);
    }

    public static void clearAll() {
        dev.itsrealperson.vision_core.api.ClientSuppression.clearAll();
    }
}
