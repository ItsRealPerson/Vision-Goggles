package dev.itsrealperson.vision_goggles.network;

import dev.architectury.networking.NetworkManager;
import dev.architectury.utils.Env;
import dev.architectury.utils.EnvExecutor;
import dev.itsrealperson.vision_goggles.client.ModClient;
import net.fabricmc.api.EnvType;
import net.minecraft.network.FriendlyByteBuf;

import java.util.function.Supplier;

public class ConfigSyncPacket {
    private final String jsonPayload;

    public ConfigSyncPacket(String jsonPayload) {
        this.jsonPayload = jsonPayload;
    }

    public ConfigSyncPacket(FriendlyByteBuf buf) {
        this.jsonPayload = buf.readUtf();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(this.jsonPayload);
    }

    public void handle(Supplier<NetworkManager.PacketContext> contextSupplier) {
        NetworkManager.PacketContext context = contextSupplier.get();
        if (context.getEnv() != EnvType.CLIENT) {
            return;
        }

        context.queue(() -> EnvExecutor.runInEnv(Env.CLIENT, () -> () -> ModClient.handleConfigSync(this.jsonPayload)));
    }
}
