package dev.itsrealperson.vision_goggles;

import dev.itsrealperson.vision_goggles.scripting.LuaModuleManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LuaPathSanitizationTest {

    @TempDir
    Path tempDir;

    @Test
    void acceptsValidLuaFilenames() {
        Path resolved = LuaModuleManager.resolveSafeFile(tempDir, "01_radar_tactico_360.lua");
        assertEquals(tempDir.toAbsolutePath().normalize().resolve("01_radar_tactico_360.lua"), resolved);

        Path resolvedDash = LuaModuleManager.resolveSafeFile(tempDir, "my-custom.module_v2.lua");
        assertTrue(resolvedDash.startsWith(tempDir.toAbsolutePath().normalize()));
        assertEquals("my-custom.module_v2.lua", resolvedDash.getFileName().toString());
    }

    @Test
    void rejectsPathTraversalAndSeparators() {
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, "../escape.lua"));
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, ".."));
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, "sub/script.lua"));
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, "sub\\script.lua"));
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, "/etc/passwd"));
    }

    @Test
    void rejectsNullBlankAndCurrentDir() {
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, null));
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, ""));
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, "   "));
        assertThrows(IllegalArgumentException.class,
                () -> LuaModuleManager.resolveSafeFile(tempDir, "."));
    }
}
