package dev.itsrealperson.vision_goggles.network;

import dev.architectury.networking.NetworkManager;
import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.util.PlatformMethods;
import dev.itsrealperson.vision_goggles.util.TeamCompatibility;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * C2S packet sent when a player presses the Mark Target key to place a 3D tactical ping.
 * Dedicated-server safe: contains zero client imports.
 */
public class TacticalPingPacket {
    public static final double MAX_PING_DISTANCE = 132.0;
    public static final double MAX_BROADCAST_RANGE = 256.0;
    public static final double MAX_BROADCAST_RANGE_SQ = MAX_BROADCAST_RANGE * MAX_BROADCAST_RANGE;
    private static final int MAX_LABEL_LEN = 48;

    private final double x;
    private final double y;
    private final double z;
    private final int targetEntityId;
    private final String targetLabel;

    public TacticalPingPacket(double x, double y, double z, int targetEntityId, String targetLabel) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.targetEntityId = targetEntityId;
        this.targetLabel = truncate(targetLabel, MAX_LABEL_LEN);
    }

    public TacticalPingPacket(FriendlyByteBuf buf) {
        this.x = buf.readDouble();
        this.y = buf.readDouble();
        this.z = buf.readDouble();
        this.targetEntityId = buf.readInt();
        this.targetLabel = truncate(buf.readUtf(MAX_LABEL_LEN), MAX_LABEL_LEN);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeDouble(x);
        buf.writeDouble(y);
        buf.writeDouble(z);
        buf.writeInt(targetEntityId);
        buf.writeUtf(targetLabel, MAX_LABEL_LEN);
    }

    public void handle(Supplier<NetworkManager.PacketContext> contextSupplier) {
        NetworkManager.PacketContext ctx = contextSupplier.get();
        ctx.queue(() -> {
            if (!(ctx.getPlayer() instanceof ServerPlayer sender)) {
                return;
            }
            if (!PacketRateLimiter.allow(sender, "tactical_ping")) {
                return;
            }
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                return;
            }

            ItemStack senderHelmet = PlatformMethods.getEquippedHelmet(sender);
            if (senderHelmet.isEmpty() || !(senderHelmet.getItem() instanceof VisionGogglesItem)) {
                return;
            }

            Vec3 eyePos = sender.getEyePosition();
            double pingX = this.x;
            double pingY = this.y;
            double pingZ = this.z;
            int resolvedEntityId = -1;
            String resolvedLabel = "";

            if (this.targetEntityId >= 0) {
                Entity target = sender.serverLevel().getEntity(this.targetEntityId);
                if (target != null && target.isAlive()
                        && target.distanceToSqr(sender) <= MAX_PING_DISTANCE * MAX_PING_DISTANCE) {
                    resolvedEntityId = target.getId();
                    pingX = target.getX();
                    pingY = target.getY() + target.getBbHeight() * 0.65;
                    pingZ = target.getZ();
                    resolvedLabel = truncate(target.getDisplayName().getString(), MAX_LABEL_LEN);
                }
            }

            double dx = pingX - eyePos.x;
            double dy = pingY - eyePos.y;
            double dz = pingZ - eyePos.z;
            if ((dx * dx + dy * dy + dz * dz) > MAX_PING_DISTANCE * MAX_PING_DISTANCE) {
                return;
            }

            int senderCh = VisionGogglesItem.getSquadChannel(senderHelmet);
            List<ServerPlayer> recipients = new ArrayList<>();
            recipients.add(sender);
            for (ServerPlayer other : sender.serverLevel().players()) {
                if (other.getUUID().equals(sender.getUUID())) {
                    continue;
                }
                double distSq = other.distanceToSqr(sender);
                if (distSq > MAX_BROADCAST_RANGE_SQ) {
                    continue;
                }
                ItemStack helmet = PlatformMethods.getEquippedHelmet(other);
                if (helmet.isEmpty() || !(helmet.getItem() instanceof VisionGogglesItem)) {
                    continue;
                }
                int otherCh = VisionGogglesItem.getSquadChannel(helmet);
                if (shouldReceivePing(senderCh, otherCh, distSq, () -> TeamCompatibility.areAllies(sender, other))) {
                    recipients.add(other);
                }
            }

            if (!recipients.isEmpty()) {
                SyncTacticalPingPacket sync = new SyncTacticalPingPacket(
                        sender.getUUID(),
                        truncate(sender.getGameProfile().getName(), 32),
                        pingX,
                        pingY,
                        pingZ,
                        resolvedEntityId,
                        resolvedLabel
                );
                dev.itsrealperson.vision_goggles.network.NetworkManager.INSTANCE.sendToPlayers(recipients, sync);
            }
        });
    }

    static boolean shouldReceivePing(Team senderTeam, Team recipientTeam, double distSq) {
        return shouldReceivePing(0, 0, distSq, () -> TeamCompatibility.areVanillaTeamAllies(senderTeam, recipientTeam));
    }

    static boolean shouldReceivePing(int senderChannel, int recipientChannel, double distSq, BooleanSupplier areAllies) {
        if (distSq > MAX_BROADCAST_RANGE_SQ) {
            return false;
        }
        int sCh = TeamCompatibility.clampSquadChannel(senderChannel);
        int rCh = TeamCompatibility.clampSquadChannel(recipientChannel);
        if (sCh > 0) {
            return rCh == sCh;
        }
        return rCh == 0 && areAllies.getAsBoolean();
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
