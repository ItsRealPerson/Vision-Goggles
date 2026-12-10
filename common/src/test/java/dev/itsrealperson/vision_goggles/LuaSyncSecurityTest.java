package dev.itsrealperson.vision_goggles;

import dev.itsrealperson.vision_goggles.scripting.LuaCustomModule;
import dev.itsrealperson.vision_goggles.scripting.LuaModuleManager;
import dev.itsrealperson.vision_goggles.scripting.LuaSyncSecurity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LuaSyncSecurityTest {

    @TempDir
    Path tempDir;

    @Test
    void filenameSanitizationAcceptsValidAndRejectsMalicious() {
        assertEquals("01_radar_tactico_360.lua", LuaSyncSecurity.validateFileName("01_radar_tactico_360.lua"));
        assertEquals("custom-hud_v2.0.lua", LuaSyncSecurity.validateFileName("custom-hud_v2.0.lua"));
        Path safe = LuaSyncSecurity.resolveSafeUploadPath(tempDir, "custom_hud.lua");
        assertTrue(safe.startsWith(tempDir.toAbsolutePath().normalize()));

        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("../evil.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("a/b.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("a\\b.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("script.txt"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName(".hidden.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("foo..bar.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName(""));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName(null));
    }

    @Test
    void enforces64KbScriptSizeLimitAndZipBombProtection() throws Exception {
        // 65 KB highly compressible payload (zip bomb test)
        byte[] oversized = "A".repeat(LuaSyncSecurity.MAX_SCRIPT_BYTES + 1024).getBytes(StandardCharsets.UTF_8);
        byte[] compressed = LuaSyncSecurity.gzipCompress(oversized);
        assertTrue(compressed.length < 1024, "Test payload should compress tightly");

        assertThrows(IllegalArgumentException.class,
                () -> LuaSyncSecurity.gzipDecompressBounded(compressed, LuaSyncSecurity.MAX_SCRIPT_BYTES));

        Map<String, String> oversizedMap = new LinkedHashMap<>();
        oversizedMap.put("too_big.lua", "A".repeat(LuaSyncSecurity.MAX_SCRIPT_BYTES + 1));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.encodeScriptsMap(oversizedMap));

        String validationErr = LuaSyncSecurity.validateLuaSyntaxSandboxed("too_big.lua", "A".repeat(LuaSyncSecurity.MAX_SCRIPT_BYTES + 1));
        assertNotNull(validationErr);
        assertTrue(validationErr.contains("64 KB"));
    }

    @Test
    void gzipRoundTripPreservesScriptsMap() throws Exception {
        Map<String, String> original = new LinkedHashMap<>();
        original.put("01_test.lua", "module = { id = 'vision_goggles:test1', name = 'Test 1', type = 'HUD_OVERLAY' }");
        original.put("02_test.lua", "module = { id = 'vision_goggles:test2', name = 'Test 2', type = 'VISION_MODE' }");

        byte[] encoded = LuaSyncSecurity.encodeScriptsMap(original);
        assertTrue(encoded.length > 0);

        Map<String, String> decoded = LuaSyncSecurity.decodeScriptsMap(encoded);
        assertEquals(original, decoded);
    }

    @Test
    void sandboxedValidationAcceptsValidAndRejectsInvalidLua() {
        String valid = "module = { id = 'vision_goggles:valid_mod', name = 'Valid Mod', type = 'HUD_OVERLAY' }";
        assertNull(LuaSyncSecurity.validateLuaSyntaxSandboxed("valid_mod.lua", valid));

        String syntaxError = "module = { id = 'unclosed";
        assertNotNull(LuaSyncSecurity.validateLuaSyntaxSandboxed("broken.lua", syntaxError));

        String missingModule = "local x = 1 + 2";
        String err = LuaSyncSecurity.validateLuaSyntaxSandboxed("nomod.lua", missingModule);
        assertNotNull(err);
        assertTrue(err.contains("module"));
    }

    @Test
    void authoritativeClientModeReplacesActiveModulesInMemory() {
        Map<String, String> firstBatch = new LinkedHashMap<>();
        firstBatch.put("local_only.lua", "module = { id = 'vision_goggles:local_only', name = 'Local Only', type = 'HUD_OVERLAY' }");
        LuaModuleManager.applyServerScripts(firstBatch);
        assertTrue(LuaModuleManager.isServerAuthoritativeMode());
        assertNotNull(LuaModuleManager.findModuleByIdOrPath("local_only"));

        // Server sends authoritative set without local_only -> local_only must be gone
        Map<String, String> serverBatch = new LinkedHashMap<>();
        serverBatch.put("server_only.lua", "module = { id = 'vision_goggles:server_only', name = 'Server Only', type = 'HUD_OVERLAY' }");
        LuaModuleManager.applyServerScripts(serverBatch);

        assertTrue(LuaModuleManager.isServerAuthoritativeMode());
        assertNull(LuaModuleManager.findModuleByIdOrPath("local_only"));
        LuaCustomModule serverMod = LuaModuleManager.findModuleByIdOrPath("server_only");
        assertNotNull(serverMod);
        assertEquals("Server Only", serverMod.getName());
        assertEquals(1, LuaModuleManager.getLoadedModules().size());
    }
}
