package dev.itsrealperson.vision_goggles;

import dev.itsrealperson.vision_goggles.item.ModularGogglesItem;
import dev.itsrealperson.vision_goggles.network.PacketRateLimiter;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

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

    @Test
    void test13_reDoSLoopTriggersDeadlineUnder300Ms() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();
            long startMs = System.currentTimeMillis();
            assertThrows(SandboxedDebugLib.ScriptQuotaExceededError.class, () ->
                    g.load("local s = string.rep('a', 128); for i = 1, 5000 do string.find(s, '.-.-b') end").call()
            );
            long elapsedMs = System.currentTimeMillis() - startMs;
            assertTrue(elapsedMs < 300L, "ReDoS loop should trip deadline in < 300ms, took " + elapsedMs + "ms");
        });
    }

    @Test
    void test14_stringFormatRejectsExcessiveWidthOrPrecision() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();
            assertThrows(LuaError.class, () ->
                    g.load("return string.format('%1000000000d', 5)").call()
            );
        });
    }

    @Test
    void test15_stringFormatValidWidthAndPrecisionWork() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            Globals g = LuaScriptEngine.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();
            LuaValue res = g.load("return string.format('%5.2f|%03d|%x', 3.14159, 7, 255)").call();
            assertEquals(" 3.14|007|ff", res.tojstring());
        });
    }

    @Test
    void test16_applyCommonJsonBackupBehavior() {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            ModConfig.restoreLocalCommonConfig();
            ModConfig.common = new ModConfig.CommonConfig();
            ModConfig.common.nvgDurationTicks = 6000;

            ModConfig.applyCommonJson("{\"nvgDurationTicks\":1234}", false);
            assertEquals(1234, ModConfig.common.nvgDurationTicks);
            ModConfig.restoreLocalCommonConfig();
            assertEquals(1234, ModConfig.common.nvgDurationTicks, "allowBackup=false must not create a backup");

            ModConfig.applyCommonJson("{\"nvgDurationTicks\":4321}", true);
            assertEquals(4321, ModConfig.common.nvgDurationTicks);
            ModConfig.restoreLocalCommonConfig();
            assertEquals(1234, ModConfig.common.nvgDurationTicks, "allowBackup=true must restore previous config");

            ModConfig.common = new ModConfig.CommonConfig();
        });
    }

    @Test
    void test17_decodeScriptsMapAllows65CharFilenameAndRejects66() throws Exception {
        String name65 = "a".repeat(61) + ".lua";
        assertEquals(65, name65.length());
        Map<String, String> map = new LinkedHashMap<>();
        map.put(name65, "module = { id = 'm65', name = 'M65', type = 'HUD' }");

        byte[] encoded = LuaSyncSecurity.encodeScriptsMap(map);
        Map<String, String> decoded = LuaSyncSecurity.decodeScriptsMap(encoded);
        assertEquals(1, decoded.size());
        assertTrue(decoded.containsKey(name65));

        String name66 = "a".repeat(62) + ".lua";
        assertEquals(66, name66.length());
        Map<String, String> map66 = new LinkedHashMap<>();
        map66.put(name66, "module = {}");
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.encodeScriptsMap(map66));
    }

    @Test
    void test18_packetRateLimiterScopedPerPacketType() {
        UUID uuid = UUID.randomUUID();
        try {
            long tick = 100L;
            assertTrue(PacketRateLimiter.allow(uuid, tick, "a"));
            assertTrue(PacketRateLimiter.allow(uuid, tick, "b"), "Different packet type on same tick must be allowed");
            assertFalse(PacketRateLimiter.allow(uuid, tick, "a"), "Same packet type on same tick must be blocked");
            assertTrue(PacketRateLimiter.allow(uuid, tick + 4L, "a"), "Same packet type after +4 ticks must be allowed");
        } finally {
            PacketRateLimiter.clearPlayer(uuid);
        }
    }
}
