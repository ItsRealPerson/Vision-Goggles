package dev.itsrealperson.vision_core.client.gui.minigame;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GuiFxTest {

    @Test
    void particlePoolNeverExceedsMaxAndExpiresCleanly() {
        GuiFx fx = new GuiFx();
        for (int i = 0; i < 20; i++) {
            fx.burst(50.0f, 50.0f, 32, 0xFFFFD84D);
        }
        assertEquals(GuiFx.MAX, fx.getActiveParticleCount(), "Pool must cap strictly at MAX=256");

        // Advance time beyond particle max lifetime
        for (int step = 0; step < 30; step++) {
            fx.update(0.05f);
        }
        assertEquals(0, fx.getActiveParticleCount(), "All expired particles must be compacted out");
    }

    @Test
    void fxLevelsControlFlashAndParticleScaling() {
        GuiFx fx = new GuiFx();

        fx.setFxLevel(0);
        fx.flash(0.8f, 0.25f);
        fx.burst(10.0f, 10.0f, 20, 0xFFFFFFFF);
        assertEquals(0.0f, fx.getFlashAlpha(), 0.001f, "Minimal FX must suppress flash");
        assertEquals(0, fx.getActiveParticleCount(), "Minimal FX must suppress burst particles");

        fx.setFxLevel(1);
        fx.burst(10.0f, 10.0f, 20, 0xFFFFFFFF);
        assertEquals(10, fx.getActiveParticleCount(), "Reduced FX must spawn half particles");

        fx.clear();
        fx.setFxLevel(2);
        fx.flash(0.6f, 0.25f);
        fx.burst(10.0f, 10.0f, 20, 0xFFFFFFFF);
        assertEquals(0.6f, fx.getFlashAlpha(), 0.01f);
        assertEquals(20, fx.getActiveParticleCount());
    }

    @Test
    void ringsTextsAndScreenShakeLifecycle() {
        GuiFx fx = new GuiFx();
        fx.ring(20.0f, 20.0f, 4.0f, 40.0f, 0.30f, 0xFF38E4FF);
        fx.floatText(20.0f, 20.0f, "PERFECT", 0xFFFFD84D, 0.40f);
        assertEquals(1, fx.getActiveRingCount());
        assertEquals(1, fx.getActiveTextCount());

        fx.update(0.50f);
        assertEquals(0, fx.getActiveRingCount());
        assertEquals(0, fx.getActiveTextCount());

        ScreenShake shake = new ScreenShake();
        shake.trigger(4.0f, 0.30f);
        assertTrue(shake.isActive());
        shake.update(0.04f);
        assertTrue(Math.abs(shake.getOffsetX()) > 0.0f || Math.abs(shake.getOffsetY()) > 0.0f);
        shake.update(0.35f);
        assertFalse(shake.isActive());
        assertEquals(0.0f, shake.getOffsetX());
        assertEquals(0.0f, shake.getOffsetY());

        shake.setEnabled(false);
        shake.trigger(4.0f, 0.30f);
        assertFalse(shake.isActive());
    }
}
