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
    private static final ConcurrentHashMap<UUID, Long> LAST_PACKET_TICK = new ConcurrentHashMap<>();

    private PacketRateLimiter() {}

    public static boolean allow(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        long now = player.level().getGameTime();
        UUID uuid = player.getUUID();
        Long prev = LAST_PACKET_TICK.get(uuid);
        if (prev != null && now >= prev && (now - prev) < MIN_INTERVAL_TICKS) {
            return false;
        }
        LAST_PACKET_TICK.put(uuid, now);
        return true;
    }

    public static void clearPlayer(UUID uuid) {
        if (uuid != null) {
            LAST_PACKET_TICK.remove(uuid);
        }
    }
}
