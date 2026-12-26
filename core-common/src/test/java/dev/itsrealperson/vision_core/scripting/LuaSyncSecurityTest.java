package dev.itsrealperson.vision_core.scripting;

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
    void filenameSanitizationAcceptsValidAndRejectsMaliciousAndWindowsReserved() {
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
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("CON.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("nul.test.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("com1.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName("lpt9.lua"));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName(""));
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.validateFileName(null));
    }

    @Test
    void enforces64KbScriptSizeLimitAndZipBombProtection() throws Exception {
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
    void gzipRoundTripPreservesScriptsMapAndEnforces65CharLimit() throws Exception {
        String name65 = "a".repeat(61) + ".lua";
        assertEquals(65, name65.length());

        Map<String, String> original = new LinkedHashMap<>();
        original.put("01_test.lua", "module = { id = 'vision_core:test1', name = 'Test 1', type = 'HUD_OVERLAY' }");
        original.put(name65, "module = { id = 'vision_core:m65', name = 'M65', type = 'HUD' }");

        byte[] encoded = LuaSyncSecurity.encodeScriptsMap(original);
        assertTrue(encoded.length > 0);

        Map<String, String> decoded = LuaSyncSecurity.decodeScriptsMap(encoded);
        assertEquals(original, decoded);

        String name66 = "a".repeat(62) + ".lua";
        Map<String, String> map66 = new LinkedHashMap<>();
        map66.put(name66, "module = {}");
        assertThrows(IllegalArgumentException.class, () -> LuaSyncSecurity.encodeScriptsMap(map66));
    }

    @Test
    void sandboxedValidationAcceptsValidAndRejectsInvalidLua() {
        String valid = "module = { id = 'vision_core:valid_mod', name = 'Valid Mod', type = 'HUD_OVERLAY' }";
        assertNull(LuaSyncSecurity.validateLuaSyntaxSandboxed("valid_mod.lua", valid));

        String syntaxError = "module = { id = 'unclosed";
        assertNotNull(LuaSyncSecurity.validateLuaSyntaxSandboxed("broken.lua", syntaxError));

        String missingModule = "local x = 1 + 2";
        String err = LuaSyncSecurity.validateLuaSyntaxSandboxed("nomod.lua", missingModule);
        assertNotNull(err);
        assertTrue(err.contains("module"));
    }
}
