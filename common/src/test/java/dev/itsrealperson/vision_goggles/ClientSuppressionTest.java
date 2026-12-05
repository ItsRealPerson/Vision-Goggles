package dev.itsrealperson.vision_goggles;

import dev.itsrealperson.vision_goggles.api.ClientSuppression;
import dev.itsrealperson.vision_goggles.api.ClientSuppression.Layer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientSuppressionTest {

    @BeforeEach
    void setUp() {
        ClientSuppression.clearAll();
    }

    @Test
    void pushAndPopSingleSourceTracksReferenceCount() {
        assertFalse(ClientSuppression.isActive(Layer.HUD));

        ClientSuppression.push(Layer.HUD, "drone_fpv");
        assertTrue(ClientSuppression.isActive(Layer.HUD));
        assertFalse(ClientSuppression.isActive(Layer.SHADER));

        ClientSuppression.push(Layer.HUD, "drone_fpv");
        ClientSuppression.pop(Layer.HUD, "drone_fpv");
        assertTrue(ClientSuppression.isActive(Layer.HUD), "Still active while refcount > 0");

        ClientSuppression.pop(Layer.HUD, "drone_fpv");
        assertFalse(ClientSuppression.isActive(Layer.HUD), "Inactive once refcount reaches 0");

        // Extra pop should be a safe no-op
        ClientSuppression.pop(Layer.HUD, "drone_fpv");
        assertFalse(ClientSuppression.isActive(Layer.HUD));
    }

    @Test
    void multipleSourcesKeepLayerActiveUntilAllPop() {
        ClientSuppression.push(Layer.SHADER, "mod_a");
        ClientSuppression.push(Layer.SHADER, "mod_b");
        assertTrue(ClientSuppression.isActive(Layer.SHADER));

        ClientSuppression.pop(Layer.SHADER, "mod_a");
        assertTrue(ClientSuppression.isActive(Layer.SHADER));

        ClientSuppression.pop(Layer.SHADER, "mod_b");
        assertFalse(ClientSuppression.isActive(Layer.SHADER));
    }

    @Test
    void clearSourceRemovesOnlyThatSourceAcrossLayers() {
        ClientSuppression.push(Layer.HUD, "mod_a");
        ClientSuppression.push(Layer.SHADER, "mod_a");
        ClientSuppression.push(Layer.KEYBINDS, "mod_a");
        ClientSuppression.push(Layer.SHADER, "mod_b");

        ClientSuppression.clearSource("mod_a");

        assertFalse(ClientSuppression.isActive(Layer.HUD));
        assertFalse(ClientSuppression.isActive(Layer.KEYBINDS));
        assertTrue(ClientSuppression.isActive(Layer.SHADER), "mod_b still holds SHADER");

        ClientSuppression.clearSource("mod_b");
        assertFalse(ClientSuppression.isActive(Layer.SHADER));
    }

    @Test
    void clearAllResetsAllLayers() {
        for (Layer layer : Layer.values()) {
            ClientSuppression.push(layer, "source");
            assertTrue(ClientSuppression.isActive(layer));
        }

        ClientSuppression.clearAll();

        for (Layer layer : Layer.values()) {
            assertFalse(ClientSuppression.isActive(layer));
        }
    }

    @Test
    void nullLayerAndBlankSourceHandledSafely() {
        assertFalse(ClientSuppression.isActive(null));
        assertDoesNotThrow(() -> ClientSuppression.push(null, "src"));
        assertDoesNotThrow(() -> ClientSuppression.pop(null, "src"));

        ClientSuppression.push(Layer.VISION_RENDER, "   ");
        assertTrue(ClientSuppression.isActive(Layer.VISION_RENDER));
        ClientSuppression.pop(Layer.VISION_RENDER, null);
        assertFalse(ClientSuppression.isActive(Layer.VISION_RENDER));
    }
}
