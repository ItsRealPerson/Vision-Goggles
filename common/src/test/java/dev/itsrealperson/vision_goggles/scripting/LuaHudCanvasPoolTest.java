package dev.itsrealperson.vision_goggles.scripting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LuaHudCanvasPoolTest {

    @Test
    void commandPoolPreservesOrderGrowsAndReusesArraysOnReset() {
        LuaHudCanvas.CommandPool pool = new LuaHudCanvas.CommandPool(2, 5);

        assertTrue(pool.push(LuaHudCanvas.OP_TEXT, 10f, 20f, 1.5f, 0f, 0f, 0xFF00FF00, "TARGET"));
        assertTrue(pool.push(LuaHudCanvas.OP_RECT, 1f, 2f, 30f, 40f, 0f, 0xFFFFFFFF, null));
        // Triggers growth from 2 -> 4
        assertTrue(pool.push(LuaHudCanvas.OP_PROGRESS_BAR, 5f, 6f, 50f, 8f, 0.75f, 0xFF00FF88, null));
        assertTrue(pool.push(LuaHudCanvas.OP_LINE, 0f, 0f, 100f, 50f, 0f, 0xFFFF0000, null));
        // Triggers growth from 4 -> 5 (capped at maxCapacity)
        assertTrue(pool.push(LuaHudCanvas.OP_CIRCLE, 64f, 64f, 16f, 0f, 0f, 0xFF00FFFF, null));
        // Beyond maxCapacity -> rejected
        assertFalse(pool.push(LuaHudCanvas.OP_DISC, 10f, 10f, 5f, 0f, 0f, 0xFFFFFFFF, null));

        assertEquals(5, pool.count);
        assertEquals(LuaHudCanvas.OP_TEXT, pool.op[0]);
        assertEquals("TARGET", pool.text[0]);
        assertEquals(1.5f, pool.p2[0], 1e-6f);
        assertEquals(LuaHudCanvas.OP_PROGRESS_BAR, pool.op[2]);
        assertEquals(0.75f, pool.p4[2], 1e-6f);
        assertEquals(LuaHudCanvas.OP_CIRCLE, pool.op[4]);

        int[] opRefBefore = pool.op;
        String[] textRefBefore = pool.text;

        pool.reset();
        assertEquals(0, pool.count);
        assertNull(pool.text[0], "String slots must be nulled on reset to avoid retaining frame strings");
        assertSame(opRefBefore, pool.op, "Backing arrays should be reused across frames");
        assertSame(textRefBefore, pool.text, "Backing text array should be reused across frames");

        assertTrue(pool.push(LuaHudCanvas.OP_DISC, 32f, 32f, 12f, 0f, 0f, 0xFF112233, null));
        assertEquals(1, pool.count);
        assertEquals(LuaHudCanvas.OP_DISC, pool.op[0]);
    }
}
