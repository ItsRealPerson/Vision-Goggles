package dev.itsrealperson.vision_core.scripting;

import dev.itsrealperson.vision_core.api.VisionCoreAPI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaValue;

import java.time.Duration;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class LuaSandboxRuntimeTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    @AfterEach
    void cleanup() {
        SandboxedDebugLib.resetInstructionCount();
        LuaBudget.reset();
        LuaSandboxRuntime.reinit();
    }

    @Test
    void dangerousGlobalsAndStringHardeningEnforced() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaSandboxRuntime.createSandboxedGlobals();
            assertTrue(g.get("collectgarbage").isnil());
            assertTrue(g.get("coroutine").isnil());
            assertTrue(g.get("string").get("dump").isnil());
            assertTrue(g.get("luajava").isnil());
            assertTrue(g.get("io").isnil());
            assertTrue(g.get("debug").isnil());
            assertTrue(g.get("load").isnil());
            assertTrue(g.get("loadstring").isnil());
            assertTrue(g.get("loadfile").isnil());
            assertTrue(g.get("dofile").isnil());
            assertTrue(g.get("require").isnil());
            assertTrue(g.get("package").isnil());

            SandboxedDebugLib.resetInstructionCount();
            assertEquals("25.6m", g.load("return string.format('%.1fm', 25.557666)").call().tojstring());

            assertThrows(LuaError.class, () -> {
                SandboxedDebugLib.resetInstructionCount();
                g.load("return string.format('%1000000000d', 5)").call();
            });

            assertThrows(LuaError.class, () -> {
                SandboxedDebugLib.resetInstructionCount();
                g.load("return string.rep('A', " + (LuaLimits.MAX_REP_RESULT_BYTES + 1) + ")").call();
            });
        });
    }

    @Test
    void visionCoreApiRegisterLuaGlobalTableBindsWithoutExposingLuaJTypes() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Supplier<Double> supplyVal = () -> 42.5;
            Function<Object, Object> doubleIt = arg -> ((Number) arg).doubleValue() * 2.0;
            VisionCoreAPI.registerLuaGlobalTable("core_test_ext", Map.of(
                    "version", "2.0.0",
                    "getAnswer", supplyVal,
                    "twice", doubleIt
            ));

            Globals g = LuaSandboxRuntime.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();
            LuaValue res = g.load("return core_test_ext.version .. '|' .. core_test_ext.getAnswer() .. '|' .. core_test_ext.twice(10)").call();
            assertEquals("2.0.0|42.5|20", res.tojstring());
        });
    }

    @Test
    void soundClampsAndColorParserBehaveSafely() {
        assertEquals(0.0f, LuaSoundSystem.clampVolume(-5.0f));
        assertEquals(1.0f, LuaSoundSystem.clampVolume(9.0f));
        assertEquals(1.0f, LuaSoundSystem.clampVolume(Float.NaN));
        assertEquals(0.5f, LuaSoundSystem.clampPitch(0.1f));
        assertEquals(2.0f, LuaSoundSystem.clampPitch(8.0f));
        assertEquals(1.0f, LuaSoundSystem.clampPitch(Float.POSITIVE_INFINITY));

        assertEquals(0xFF00FF88, LuaSandboxRuntime.parseColor("#00FF88"));
        assertEquals(0x80112233, LuaSandboxRuntime.parseColor("#80112233"));
        assertEquals(0xFFFFFFFF, LuaSandboxRuntime.parseColor("invalid"));
    }
}
