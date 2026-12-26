package dev.itsrealperson.vision_goggles.network;

import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import dev.itsrealperson.vision_core.scripting.LuaSyncSecurity;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import dev.itsrealperson.vision_goggles.scripting.LuaCustomModule;
import dev.itsrealperson.vision_goggles.scripting.LuaModuleManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * C2S packet allowing OP level 2+ administrators to securely upload a local Lua script
 * to the server, validate it in the sandbox, save it, reload, and broadcast to all players.
 */
public class UploadLuaScriptPacket {
    private final String fileName;
    private final byte[] compressedSource;

    public UploadLuaScriptPacket(String fileName, byte[] compressedSource) {
        this.fileName = fileName != null ? fileName : "";
        this.compressedSource = compressedSource != null ? compressedSource : new byte[0];
    }

    public UploadLuaScriptPacket(FriendlyByteBuf buf) {
        this.fileName = buf.readUtf(128);
        this.compressedSource = buf.readByteArray(LuaSyncSecurity.MAX_SCRIPT_BYTES);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(this.fileName, 128);
        buf.writeByteArray(this.compressedSource);
    }

    public void handle(Supplier<NetworkManager.PacketContext> contextSupplier) {
        NetworkManager.PacketContext context = contextSupplier.get();
        context.queue(() -> {
            if (!(context.getPlayer() instanceof ServerPlayer serverPlayer)) {
                return;
            }

            // 1. Permission check (configurable OP level, default 4)
            int requiredLevel = dev.itsrealperson.vision_goggles.util.ModConfig.getLuaAdminLevel();
            if (!serverPlayer.hasPermissions(requiredLevel)) {
                serverPlayer.sendSystemMessage(Component.literal("§c[Vision Goggles] Permiso denegado: necesitas OP nivel " + requiredLevel + "+ para subir scripts Lua al servidor."));
                Vision_goggles.LOGGER.warn("[Vision Goggles] Player '{}' attempted unauthorized Lua script upload: {}",
                        serverPlayer.getGameProfile().getName(), fileName);
                return;
            }

            // 2. Filename sanitization (anti path-traversal)
            Path modulesDir = Platform.getConfigFolder().resolve("vision_goggles").resolve("modules");
            Path targetPath;
            try {
                targetPath = LuaSyncSecurity.resolveSafeUploadPath(modulesDir, fileName);
            } catch (IllegalArgumentException e) {
                serverPlayer.sendSystemMessage(Component.literal("§c[Vision Goggles] Nombre de archivo rechazado: " + e.getMessage()));
                return;
            }

            // 3. Size limit (max 64 KB both compressed and uncompressed)
            if (compressedSource.length == 0 || compressedSource.length > LuaSyncSecurity.MAX_SCRIPT_BYTES) {
                serverPlayer.sendSystemMessage(Component.literal("§c[Vision Goggles] Archivo comprimido vacío o excede el límite de 64 KB."));
                return;
            }

            String luaSource;
            try {
                byte[] rawBytes = LuaSyncSecurity.gzipDecompressBounded(compressedSource, LuaSyncSecurity.MAX_SCRIPT_BYTES);
                luaSource = new String(rawBytes, StandardCharsets.UTF_8);
            } catch (Exception e) {
                serverPlayer.sendSystemMessage(Component.literal("§c[Vision Goggles] Error descomprimiendo script (o excede 64 KB): " + e.getMessage()));
                return;
            }

            // 4. Sandboxed syntax & module validation before writing to disk
            String validationError = LuaSyncSecurity.validateLuaSyntaxSandboxed(
                    fileName,
                    luaSource,
                    table -> LuaCustomModule.fromLuaTable(table, fileName, false)
            );
            if (validationError != null) {
                serverPlayer.sendSystemMessage(Component.literal("§c[Vision Goggles] Script rechazado por validación Lua: §f" + validationError));
                return;
            }

            // 5. Save to disk, reload server modules, and broadcast to all connected players
            try {
                Files.createDirectories(modulesDir);
                Files.writeString(targetPath, luaSource, StandardCharsets.UTF_8);
                LuaModuleManager.reload();
                SyncLuaScriptsPacket.broadcastToAll(serverPlayer.getServer());

                int totalPlayers = serverPlayer.getServer() != null && serverPlayer.getServer().getPlayerList() != null
                        ? serverPlayer.getServer().getPlayerList().getPlayers().size()
                        : 1;
                serverPlayer.sendSystemMessage(Component.literal(
                        "§a[Vision Goggles] Script §e" + fileName + " §asubido, recargado y sincronizado con §e" + totalPlayers + " §ajugador(es)."
                ));
                Vision_goggles.LOGGER.info("[Vision Goggles] Admin '{}' uploaded and synced Lua script '{}'.",
                        serverPlayer.getGameProfile().getName(), fileName);
            } catch (Exception e) {
                serverPlayer.sendSystemMessage(Component.literal("§c[Vision Goggles] Error guardando script en el servidor: " + e.getMessage()));
                Vision_goggles.LOGGER.error("[Vision Goggles] Failed to save uploaded Lua script '{}': {}", fileName, e.getMessage(), e);
            }
        });
    }
}
