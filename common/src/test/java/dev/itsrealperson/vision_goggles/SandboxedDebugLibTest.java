package dev.itsrealperson.vision_goggles;

import dev.itsrealperson.vision_goggles.scripting.LuaScriptEngine;
import dev.itsrealperson.vision_goggles.scripting.SandboxedDebugLib;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaValue;

import static org.junit.jupiter.api.Assertions.*;

class SandboxedDebugLibTest {

    @BeforeAll
    static void initEngine() {
        LuaScriptEngine.init();
    }

    @Test
    void infiniteLoopAbortsWithScriptQuotaExceededError() {
        Globals globals = LuaScriptEngine.getGlobals();
        assertNotNull(globals);

        SandboxedDebugLib.resetInstructionCount();
        LuaValue chunk = globals.load("while true do end");
        assertThrows(SandboxedDebugLib.ScriptQuotaExceededError.class, chunk::call);
    }

    @Test
    void executeStringHandlesInfiniteLoopGracefully() {
        LuaValue result = LuaScriptEngine.executeString("while true do end");
        assertTrue(result.isstring());
        assertTrue(result.tojstring().startsWith("ERROR:"), "Expected ERROR prefix, got: " + result.tojstring());
    }

    @Test
    void loadAndLoadstringAreBlockedInSandbox() {
        Globals globals = LuaScriptEngine.getGlobals();
        assertTrue(globals.get("load").isnil(), "'load' must be nil in sandbox");
        assertTrue(globals.get("loadstring").isnil(), "'loadstring' must be nil in sandbox");
        assertTrue(globals.get("dofile").isnil(), "'dofile' must be nil in sandbox");
        assertTrue(globals.get("loadfile").isnil(), "'loadfile' must be nil in sandbox");
        assertTrue(globals.get("io").isnil(), "'io' must be nil in sandbox");
        assertTrue(globals.get("luajava").isnil(), "'luajava' must be nil in sandbox");

        LuaValue loadAttempt = LuaScriptEngine.executeString("return load('return 1')()");
        assertTrue(loadAttempt.tojstring().startsWith("ERROR:"));

        LuaValue loadstringAttempt = LuaScriptEngine.executeString("return loadstring('return 1')()");
        assertTrue(loadstringAttempt.tojstring().startsWith("ERROR:"));
    }

    @Test
    void validLuaExecutesWithinQuota() {
        LuaValue result = LuaScriptEngine.executeString("local s = 0; for i = 1, 10 do s = s + i end; return s");
        assertEquals(55, result.checkint());
    }
}
