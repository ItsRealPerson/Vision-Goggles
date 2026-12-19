package dev.itsrealperson.vision_core.client.gui.minigame;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EaseTest {

    @Test
    void allEasingsGuaranteeExactEndpointsAndClamping() {
        assertEquals(0.0f, Ease.outCubic(0.0f));
        assertEquals(1.0f, Ease.outCubic(1.0f));
        assertEquals(0.0f, Ease.outCubic(-0.5f));
        assertEquals(1.0f, Ease.outCubic(1.5f));

        assertEquals(0.0f, Ease.inOutSine(0.0f));
        assertEquals(1.0f, Ease.inOutSine(1.0f));
        assertEquals(0.0f, Ease.inOutSine(-1.0f));
        assertEquals(1.0f, Ease.inOutSine(2.0f));

        assertEquals(0.0f, Ease.outBack(0.0f));
        assertEquals(1.0f, Ease.outBack(1.0f));
        assertEquals(0.0f, Ease.outBack(-0.2f, 2.5f));
        assertEquals(1.0f, Ease.outBack(1.2f, 2.5f));

        assertEquals(0.0f, Ease.outElastic(0.0f));
        assertEquals(1.0f, Ease.outElastic(1.0f));
        assertEquals(0.0f, Ease.outElastic(-0.1f));
        assertEquals(1.0f, Ease.outElastic(1.1f));

        assertEquals(0.0f, Ease.outBounce(0.0f));
        assertEquals(1.0f, Ease.outBounce(1.0f));
        assertEquals(0.0f, Ease.outBounce(-0.3f));
        assertEquals(1.0f, Ease.outBounce(1.3f));
    }

    @Test
    void easingCurveCharacteristics() {
        assertTrue(Ease.outCubic(0.5f) > 0.5f);
        assertEquals(0.5f, Ease.inOutSine(0.5f), 0.001f);
        assertTrue(Ease.outBack(0.65f) > 1.0f, "outBack should overshoot above 1.0 before settling");
        assertTrue(Ease.outBack(0.65f, 3.0f) > Ease.outBack(0.65f, 1.0f));
        for (int i = 0; i <= 20; i++) {
            float v = Ease.outBounce(i / 20.0f);
            assertTrue(v >= 0.0f && v <= 1.0001f, "outBounce must stay within [0, 1], got " + v);
        }
    }
}
