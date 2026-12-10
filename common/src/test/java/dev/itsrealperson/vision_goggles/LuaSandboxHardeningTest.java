package dev.itsrealperson.vision_goggles;

import dev.itsrealperson.vision_goggles.item.ModularGogglesItem;
import dev.itsrealperson.vision_goggles.scripting.LuaBudget;
import dev.itsrealperson.vision_goggles.scripting.LuaLimits;
import dev.itsrealperson.vision_goggles.scripting.LuaScriptEngine;
import dev.itsrealperson.vision_goggles.scripting.LuaSyncSecurity;
import dev.itsrealperson.vision_goggles.scripting.SandboxedDebugLib;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaValue;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

public class LuaSandboxHardeningTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    @AfterEach
    void cleanup() {
        ModConfig.client.acceptServerLuaScripts = true;
        SandboxedDebugLib.resetInstructionCount();
        LuaBudget.reset();
        LuaScriptEngine.reinit();
    }

    @Test
    void test01_dangerousGlobalsAreNullified() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            assertTrue(g.get("collectgarbage").isnil(), "collectgarbage must be nil");
            assertTrue(g.get("coroutine").isnil(), "coroutine must be nil");
            assertTrue(g.get("string").get("dump").isnil(), "string.dump must be nil");
            assertTrue(g.get("luajava").isnil(), "luajava must be nil");
            assertTrue(g.get("io").isnil(), "io must be nil");
            assertTrue(g.get("debug").isnil(), "debug must be nil");
            assertTrue(g.get("load").isnil(), "load must be nil");
            assertTrue(g.get("loadstring").isnil(), "loadstring must be nil");
            assertTrue(g.get("loadfile").isnil(), "loadfile must be nil");
            assertTrue(g.get("dofile").isnil(), "dofile must be nil");
            assertTrue(g.get("require").isnil(), "require must be nil");
            assertTrue(g.get("package").isnil(), "package must be nil");
        });
    }

    @Test
    void test02_stringRepBoundedTo64KB() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();

            LuaValue ok = g.load("return #string.rep('A', 64)").call();
            assertEquals(64, ok.toint());

            assertThrows(LuaError.class, () -> {
                SandboxedDebugLib.resetInstructionCount();
                g.load("return string.rep('A', " + (LuaLimits.MAX_REP_RESULT_BYTES + 1) + ")").call();
            });
        });
    }

    @Test
    void test03_stringPatternReDoSBlocked() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();

            assertThrows(LuaError.class, () -> {
                SandboxedDebugLib.resetInstructionCount();
                g.load("return string.find('aaaaaaaaaaaa', 'a*a*a*b')").call();
            });

            assertThrows(LuaError.class, () -> {
                SandboxedDebugLib.resetInstructionCount();
                g.load("return string.match('aaaaaaaaaaaa', 'a+a+a+b')").call();
            });

            assertThrows(LuaError.class, () -> {
                SandboxedDebugLib.resetInstructionCount();
                g.load("return string.gsub('aaaaaaaaaaaa', 'a*a*a*', 'x')").call();
            });
        });
    }

    @Test
    void test04_stringFindPlainAllowedWithoutPatternLimits() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();

            LuaValue res = g.load(
                    "local s = string.rep('a', 600) .. 'a*a*a*'\n" +
                    "local i, j = string.find(s, 'a*a*a*', 1, true)\n" +
                    "return i"
            ).call();
            assertEquals(601, res.toint());
        });
    }

    @Test
    void test05_stringFormatPrecisionPreserved() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();

            LuaValue res = g.load("return string.format('%.1fm', 25.557666)").call();
            assertEquals("25.6m", res.tojstring());
        });
    }

    @Test
    void test06_pcallCannotSwallowScriptQuotaExceededError() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();

            assertThrows(SandboxedDebugLib.ScriptQuotaExceededError.class, () ->
                    g.load("pcall(function() while true do end end)").call()
            );
        });
    }

    @Test
    void test07_wallClockDeadlineTriggersQuotaError() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount(5L);

            assertThrows(SandboxedDebugLib.ScriptQuotaExceededError.class, () ->
                    g.load("local s = 0; for i = 1, 500000 do s = s + i end; return s").call()
            );
        });
    }

    @Test
    void test08_luaBudgetEnforcesPerCallbackLimit() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            LuaBudget.reset();
            LuaBudget.charge(100_000);
            LuaBudget.charge(150_000);
            assertEquals(250_000, LuaBudget.getSpent());

            assertThrows(SandboxedDebugLib.ScriptQuotaExceededError.class, () -> LuaBudget.charge(1));
        });
    }

    @Test
    void test09_modularSlotsClampedAndResettable() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertEquals(1, ModConfig.MIN_SLOTS);
            assertEquals(16, ModConfig.MAX_SLOTS);
            assertEquals(ModConfig.MAX_SLOTS, ModConfig.clampSlots(999));
            assertEquals(ModConfig.MIN_SLOTS, ModConfig.clampSlots(-50));
            assertEquals(8, ModConfig.clampSlots(8));
        });
    }

    @Test
    void test10_validateLuaSyntaxHasNoSideEffectsAndIsolatesGlobals() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            LuaScriptEngine.reinit();

            String script =
                    "leaked_from_validation = 'should_not_leak'\n" +
                    "module = {\n" +
                    "  id = 'test_mod',\n" +
                    "  name = 'Test',\n" +
                    "  type = 'HUD',\n" +
                    "  modular_slots = 12,\n" +
                    "  pro_slots = 14\n" +
                    "}\n";

            String err = LuaSyncSecurity.validateLuaSyntaxSandboxed("test_mod.lua", script);
            assertNull(err, "Valid script should pass validation without side effects: " + err);
            assertTrue(LuaScriptEngine.getGlobals().get("leaked_from_validation").isnil(), "Validation must not leak globals");
        });
    }

    @Test
    void test11_reinitIsolatesGlobalsBetweenSessions() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            LuaScriptEngine.reinit();
            SandboxedDebugLib.resetInstructionCount();
            LuaScriptEngine.getGlobals().load("session_secret = 'server_a'").call();
            assertEquals("server_a", LuaScriptEngine.getGlobals().get("session_secret").tojstring());

            LuaScriptEngine.reinit();
            assertTrue(LuaScriptEngine.getGlobals().get("session_secret").isnil(), "reinit() must clear previous session globals");
        });
    }

    @Test
    void test12_acceptServerLuaScriptsClientConsentFlag() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            assertTrue(ModConfig.shouldAcceptServerLuaScripts(), "acceptServerLuaScripts should default to true");
            ModConfig.client.acceptServerLuaScripts = false;
            assertFalse(ModConfig.shouldAcceptServerLuaScripts(), "acceptServerLuaScripts=false must be respected");
        });
    }
}
