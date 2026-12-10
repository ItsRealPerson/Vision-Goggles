package dev.itsrealperson.vision_goggles.network;

import dev.architectury.networking.NetworkManager;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import dev.itsrealperson.vision_goggles.scripting.LuaModuleManager;
import dev.itsrealperson.vision_goggles.scripting.LuaSyncSecurity;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import net.fabricmc.api.EnvType;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.function.Supplier;

/**
 * S2C packet synchronizing the server's authoritative Lua scripts ({@code filename -> luaSource})
 * compressed with GZIP and bounded decompression to prevent zip-bombs.
 */
public class SyncLuaScriptsPacket {
    private final byte[] compressedPayload;

    public SyncLuaScriptsPacket(Map<String, String> scripts) {
        byte[] encoded;
        try {
            encoded = LuaSyncSecurity.encodeScriptsMap(scripts != null ? scripts : Collections.emptyMap());
        } catch (Exception e) {
            Vision_goggles.LOGGER.error("[Vision Goggles] Failed to encode Lua scripts for S2C sync: " + e.getMessage(), e);
            try {
                encoded = LuaSyncSecurity.encodeScriptsMap(Collections.emptyMap());
            } catch (IOException ignored) {
                encoded = new byte[0];
            }
        }
        this.compressedPayload = encoded;
    }

    public SyncLuaScriptsPacket(FriendlyByteBuf buf) {
        this.compressedPayload = buf.readByteArray(LuaSyncSecurity.MAX_TOTAL_SYNC_COMPRESSED_BYTES);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeByteArray(this.compressedPayload);
    }

    public void handle(Supplier<NetworkManager.PacketContext> contextSupplier) {
        NetworkManager.PacketContext context = contextSupplier.get();
        if (context.getEnv() != EnvType.CLIENT) {
            return;
        }
        context.queue(() -> {
            if (!ModConfig.shouldAcceptServerLuaScripts()) {
                Vision_goggles.LOGGER.info("[Vision Goggles] Scripts Lua del servidor ignorados por configuración del cliente (acceptServerLuaScripts=false).");
                return;
            }
            try {
                Map<String, String> scripts = LuaSyncSecurity.decodeScriptsMap(this.compressedPayload);
                LuaModuleManager.applyServerScripts(scripts);
                Vision_goggles.LOGGER.info("[Vision Goggles] Synced " + scripts.size() + " authoritative Lua script(s) from server.");
            } catch (Exception e) {
                Vision_goggles.LOGGER.error("[Vision Goggles] Failed to decode/apply server Lua scripts: " + e.getMessage(), e);
            }
        });
    }

    public static void sendToPlayer(ServerPlayer player) {
        if (player == null) {
            return;
        }
        dev.itsrealperson.vision_goggles.network.NetworkManager.INSTANCE.sendToPlayer(
                player,
                new SyncLuaScriptsPacket(LuaModuleManager.getServerScriptsSnapshot())
        );
    }

    public static void broadcastToAll(MinecraftServer server) {
        if (server == null || server.getPlayerList() == null) {
            return;
        }
        dev.itsrealperson.vision_goggles.network.NetworkManager.INSTANCE.sendToPlayers(
                server.getPlayerList().getPlayers(),
                new SyncLuaScriptsPacket(LuaModuleManager.getServerScriptsSnapshot())
        );
    }
}
