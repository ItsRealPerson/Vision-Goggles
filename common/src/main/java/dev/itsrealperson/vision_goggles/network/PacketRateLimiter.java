package dev.itsrealperson.vision_goggles.network;

import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight server-side per-player rate limiter for tactical C2S packets
 * that emit sounds or broadcast state updates.
 */
public final class PacketRateLimiter {
    public static final long MIN_INTERVAL_TICKS = 4L;
    private static final ConcurrentHashMap<UUID, ConcurrentHashMap<String, Long>> LAST_PACKET_TICK = new ConcurrentHashMap<>();

    private PacketRateLimiter() {}

    @Deprecated
    public static boolean allow(ServerPlayer player) {
        return allow(player, "default");
    }

    public static boolean allow(ServerPlayer player, String type) {
        if (player == null) {
            return false;
        }
        return allow(player.getUUID(), player.level().getGameTime(), type);
    }

    public static boolean allow(UUID uuid, long gameTime, String type) {
        if (uuid == null) {
            return false;
        }
        String key = (type == null || type.isEmpty()) ? "default" : type;
        ConcurrentHashMap<String, Long> perType = LAST_PACKET_TICK.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>());
        Long prev = perType.get(key);
        if (prev != null && gameTime >= prev && (gameTime - prev) < MIN_INTERVAL_TICKS) {
            return false;
        }
        perType.put(key, gameTime);
        return true;
    }

    public static void clearPlayer(UUID uuid) {
        if (uuid != null) {
            LAST_PACKET_TICK.remove(uuid);
        }
    }
}
