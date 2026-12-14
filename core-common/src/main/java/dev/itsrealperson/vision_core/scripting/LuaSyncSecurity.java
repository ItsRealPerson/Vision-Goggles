package dev.itsrealperson.vision_core.scripting;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Security, sanitization, bounded GZIP compression, and sandboxed validation utilities
 * for authoritative Server-to-Client Lua script synchronization and Admin uploads.
 */
public final class LuaSyncSecurity {

    /** Maximum allowed size for a single Lua script (64 KB), both compressed and uncompressed. */
    public static final int MAX_SCRIPT_BYTES = 64 * 1024;

    /** Maximum allowed uncompressed payload size for a full server script sync (2 MB). */
    public static final int MAX_TOTAL_SYNC_UNCOMPRESSED_BYTES = 2 * 1024 * 1024;

    /** Maximum allowed compressed payload size for a full server script sync (2 MB). */
    public static final int MAX_TOTAL_SYNC_COMPRESSED_BYTES = 2 * 1024 * 1024;

    /** Maximum number of scripts allowed in a single sync payload. */
    public static final int MAX_SYNC_SCRIPT_COUNT = 256;

    /** Strict allowlist regex for uploaded/synced Lua script filenames (up to 65 chars total). */
    public static final Pattern SAFE_FILENAME_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,60}\\.lua$");

    /** Windows reserved device names (case-insensitive, disallowed as base filename). */
    private static final Pattern WINDOWS_RESERVED_NAME_PATTERN = Pattern.compile(
            "^(con|prn|aux|nul|com[1-9]|lpt[1-9])$", Pattern.CASE_INSENSITIVE
    );

    private LuaSyncSecurity() {
    }

    /**
     * Validates a Lua script filename against path traversal, OS reserved names, and strict naming rules.
     *
     * @throws IllegalArgumentException if the filename is null, blank, contains path separators,
     *                                  contains {@code ..}, is a Windows reserved name, or does not
     *                                  match {@link #SAFE_FILENAME_PATTERN}.
     */
    public static String validateFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("El nombre del archivo no puede estar vacío.");
        }
        if (fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) {
            throw new IllegalArgumentException("Nombre de archivo inválido (path traversal prohibido): " + fileName);
        }
        if (!SAFE_FILENAME_PATTERN.matcher(fileName).matches()) {
            throw new IllegalArgumentException("Nombre de archivo inválido. Debe cumplir ^[a-zA-Z0-9][a-zA-Z0-9._-]{0,60}\\.lua$: " + fileName);
        }
        String stem = fileName.substring(0, fileName.length() - 4);
        int firstDot = stem.indexOf('.');
        String baseStem = firstDot >= 0 ? stem.substring(0, firstDot) : stem;
        if (WINDOWS_RESERVED_NAME_PATTERN.matcher(stem).matches() || WINDOWS_RESERVED_NAME_PATTERN.matcher(baseStem).matches()) {
            throw new IllegalArgumentException("Nombre de archivo reservado por el sistema operativo: " + fileName);
        }
        return fileName;
    }

    /**
     * Validates {@code fileName} and resolves it inside {@code baseDir}, ensuring the normalized
     * path cannot escape {@code baseDir}.
     */
    public static Path resolveSafeUploadPath(Path baseDir, String fileName) {
        validateFileName(fileName);
        Path normalizedBase = baseDir.toAbsolutePath().normalize();
        Path target = normalizedBase.resolve(fileName).normalize();
        if (!target.startsWith(normalizedBase) || target.equals(normalizedBase)) {
            throw new IllegalArgumentException("La ruta del script escapa del directorio permitido: " + fileName);
        }
        return target;
    }

    /**
     * Compresses {@code raw} bytes using GZIP.
     */
    public static byte[] gzipCompress(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
            gzip.write(raw);
        }
        return baos.toByteArray();
    }

    /**
     * Decompresses GZIP bytes while enforcing a strict upper bound on uncompressed size
     * to prevent zip-bomb / memory exhaustion attacks.
     *
     * @throws IllegalArgumentException if the decompressed stream exceeds {@code maxUncompressedBytes}.
     * @throws IOException              if the input is not valid GZIP data.
     */
    public static byte[] gzipDecompressBounded(byte[] compressed, int maxUncompressedBytes) throws IOException {
        if (compressed == null) {
            throw new IllegalArgumentException("Payload comprimido nulo.");
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int totalRead = 0;
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            int n;
            while ((n = gzip.read(buffer)) != -1) {
                totalRead += n;
                if (totalRead > maxUncompressedBytes) {
                    throw new IllegalArgumentException("Payload descomprimido excede el límite permitido (" + maxUncompressedBytes + " bytes).");
                }
                baos.write(buffer, 0, n);
            }
        }
        return baos.toByteArray();
    }

    /**
     * Encodes a {@code filename -> luaSource} map into a GZIP-compressed byte array,
     * enforcing per-script and total uncompressed size limits.
     */
    public static byte[] encodeScriptsMap(Map<String, String> scripts) throws IOException {
        if (scripts == null) {
            throw new IllegalArgumentException("Mapa de scripts nulo.");
        }
        if (scripts.size() > MAX_SYNC_SCRIPT_COUNT) {
            throw new IllegalArgumentException("Demasiados scripts para sincronizar (" + scripts.size() + " > " + MAX_SYNC_SCRIPT_COUNT + ").");
        }
        ByteArrayOutputStream rawOut = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(rawOut)) {
            dos.writeInt(scripts.size());
            int totalBytes = 4;
            for (Map.Entry<String, String> entry : scripts.entrySet()) {
                String name = validateFileName(entry.getKey());
                String source = entry.getValue() != null ? entry.getValue() : "";
                byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
                byte[] sourceBytes = source.getBytes(StandardCharsets.UTF_8);
                if (sourceBytes.length > MAX_SCRIPT_BYTES) {
                    throw new IllegalArgumentException("El script '" + name + "' excede el límite de 64 KB (" + sourceBytes.length + " bytes).");
                }
                totalBytes += 4 + nameBytes.length + 4 + sourceBytes.length;
                if (totalBytes > MAX_TOTAL_SYNC_UNCOMPRESSED_BYTES) {
                    throw new IllegalArgumentException("El paquete total de scripts excede el límite de 2 MB descomprimidos.");
                }
                dos.writeInt(nameBytes.length);
                dos.write(nameBytes);
                dos.writeInt(sourceBytes.length);
                dos.write(sourceBytes);
            }
        }
        byte[] compressed = gzipCompress(rawOut.toByteArray());
        if (compressed.length > MAX_TOTAL_SYNC_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("El paquete comprimido de scripts excede el límite de 2 MB.");
        }
        return compressed;
    }

    /**
     * Decodes a GZIP-compressed {@code filename -> luaSource} map with strict zip-bomb
     * and filename sanitization checks.
     */
    public static Map<String, String> decodeScriptsMap(byte[] compressedPayload) throws IOException {
        if (compressedPayload == null || compressedPayload.length > MAX_TOTAL_SYNC_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("Payload comprimido nulo o excede el límite permitido.");
        }
        byte[] raw = gzipDecompressBounded(compressedPayload, MAX_TOTAL_SYNC_UNCOMPRESSED_BYTES);
        Map<String, String> result = new LinkedHashMap<>();
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(raw))) {
            int count = dis.readInt();
            if (count < 0 || count > MAX_SYNC_SCRIPT_COUNT) {
                throw new IllegalArgumentException("Cantidad inválida de scripts en payload: " + count);
            }
            for (int i = 0; i < count; i++) {
                int nameLen = dis.readInt();
                if (nameLen <= 0 || nameLen > 65) {
                    throw new IllegalArgumentException("Longitud de nombre de archivo inválida: " + nameLen);
                }
                byte[] nameBytes = dis.readNBytes(nameLen);
                if (nameBytes.length != nameLen) {
                    throw new IOException("Payload truncado al leer nombre de script.");
                }
                String name = validateFileName(new String(nameBytes, StandardCharsets.UTF_8));

                int srcLen = dis.readInt();
                if (srcLen < 0 || srcLen > MAX_SCRIPT_BYTES) {
                    throw new IllegalArgumentException("Tamaño de script inválido para '" + name + "': " + srcLen + " bytes (máx. " + MAX_SCRIPT_BYTES + ").");
                }
                byte[] srcBytes = dis.readNBytes(srcLen);
                if (srcBytes.length != srcLen) {
                    throw new IOException("Payload truncado al leer contenido de script: " + name);
                }
                result.put(name, new String(srcBytes, StandardCharsets.UTF_8));
            }
        }
        return result;
    }

    /**
     * Validates a Lua script in a disposable sandboxed {@link LuaSandboxRuntime} before writing it to disk.
     *
     * @return {@code null} if valid, or a human-readable error message if compilation/execution fails.
     */
    public static synchronized String validateLuaSyntaxSandboxed(String fileName, String luaSource) {
        return validateLuaSyntaxSandboxed(fileName, luaSource, null);
    }

    /**
     * Validates a Lua script in a disposable sandboxed {@link LuaSandboxRuntime} and optionally runs
     * a domain-specific schema validator against the resulting global {@code module} table.
     *
     * @param fileName        script filename used as chunk name
     * @param luaSource       raw Lua source code
     * @param moduleValidator optional consumer validating the parsed {@code module} {@link LuaTable};
     *                        may throw any exception to reject the script
     * @return {@code null} if valid, or a human-readable error message if compilation/execution/schema fails.
     */
    public static synchronized String validateLuaSyntaxSandboxed(String fileName, String luaSource, Consumer<LuaTable> moduleValidator) {
        if (luaSource == null) {
            return "El contenido del script es nulo.";
        }
        byte[] utf8 = luaSource.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_SCRIPT_BYTES) {
            return "El script excede el límite de 64 KB (" + utf8.length + " bytes).";
        }
        String content = luaSource.startsWith("\uFEFF") ? luaSource.substring(1) : luaSource;
        try {
            Globals disposable = LuaSandboxRuntime.createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount(SandboxedDebugLib.LOAD_TIMEOUT_MS);
            disposable.set("module", LuaValue.NIL);
            LuaValue chunk = disposable.load(content, fileName);
            chunk.call();

            LuaValue moduleObj = disposable.get("module");
            if (!moduleObj.istable()) {
                return "El script debe definir una tabla global 'module = { ... }'.";
            }
            if (moduleValidator != null) {
                moduleValidator.accept((LuaTable) moduleObj);
            }
            return null;
        } catch (LuaError error) {
            return "Error Lua: " + error.getMessage();
        } catch (Throwable t) {
            return "Error validando script: " + t.getMessage();
        }
    }
}
