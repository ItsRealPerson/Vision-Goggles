package dev.itsrealperson.vision_goggles.network;

import dev.architectury.networking.NetworkManager;
import dev.architectury.utils.Env;
import dev.architectury.utils.EnvExecutor;
import net.fabricmc.api.EnvType;
import net.minecraft.network.FriendlyByteBuf;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * S2C packet broadcasting a validated 3D tactical ping to eligible goggle-wearing players.
 * Dedicated-server safe: contains zero client imports.
 */
public class SyncTacticalPingPacket {
    private static final int MAX_NAME_LEN = 32;
    private static final int MAX_LABEL_LEN = 48;

    private final UUID senderUuid;
    private final String senderName;
    private final double x;
    private final double y;
    private final double z;
    private final int targetEntityId;
    private final String targetLabel;

    public SyncTacticalPingPacket(UUID senderUuid, String senderName,
                                  double x, double y, double z,
                                  int targetEntityId, String targetLabel) {
        this.senderUuid = senderUuid;
        this.senderName = senderName != null ? senderName : "";
        this.x = x;
        this.y = y;
        this.z = z;
        this.targetEntityId = targetEntityId;
        this.targetLabel = targetLabel != null ? targetLabel : "";
    }

    public SyncTacticalPingPacket(FriendlyByteBuf buf) {
        this.senderUuid = buf.readUUID();
        this.senderName = buf.readUtf(MAX_NAME_LEN);
        this.x = buf.readDouble();
        this.y = buf.readDouble();
        this.z = buf.readDouble();
        this.targetEntityId = buf.readInt();
        this.targetLabel = buf.readUtf(MAX_LABEL_LEN);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUUID(senderUuid);
        buf.writeUtf(senderName, MAX_NAME_LEN);
        buf.writeDouble(x);
        buf.writeDouble(y);
        buf.writeDouble(z);
        buf.writeInt(targetEntityId);
        buf.writeUtf(targetLabel, MAX_LABEL_LEN);
    }

    public void handle(Supplier<NetworkManager.PacketContext> contextSupplier) {
        NetworkManager.PacketContext context = contextSupplier.get();
        if (context.getEnv() != EnvType.CLIENT) {
            return;
        }
        context.queue(() -> EnvExecutor.runInEnv(Env.CLIENT, () -> () ->
                dev.itsrealperson.vision_goggles.client.TacticalPingManager.onPingReceived(
                        this.senderUuid,
                        this.senderName,
                        this.x,
                        this.y,
                        this.z,
                        this.targetEntityId,
                        this.targetLabel
                )
        ));
    }
}
