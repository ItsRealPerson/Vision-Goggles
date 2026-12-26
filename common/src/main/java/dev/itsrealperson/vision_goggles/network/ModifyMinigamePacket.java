package dev.itsrealperson.vision_goggles.network;

import dev.architectury.networking.NetworkManager;
import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import dev.itsrealperson.vision_goggles.menu.ModificationStationMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.function.Supplier;

/**
 * C2S packet for optional manual minigame sessions in the Modification Station's Modify tab.
 */
public class ModifyMinigamePacket {
    public enum Action {
        START,
        FINISH
    }

    private final BlockPos pos;
    private final Action action;
    private final byte rank;

    public ModifyMinigamePacket(BlockPos pos, Action action) {
        this(pos, action, (byte) 0);
    }

    public ModifyMinigamePacket(BlockPos pos, Action action, byte rank) {
        this.pos = pos;
        this.action = (action != null) ? action : Action.START;
        this.rank = rank;
    }

    public ModifyMinigamePacket(FriendlyByteBuf buf) {
        this.pos = buf.readBlockPos();
        this.action = buf.readEnum(Action.class);
        this.rank = buf.readByte();
    }

    public BlockPos getPos() {
        return pos;
    }

    public Action getAction() {
        return action;
    }

    public byte getRank() {
        return rank;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBlockPos(this.pos);
        buf.writeEnum(this.action);
        buf.writeByte(this.rank);
    }

    public void handle(Supplier<NetworkManager.PacketContext> contextSupplier) {
        NetworkManager.PacketContext context = contextSupplier.get();
        context.queue(() -> {
            Player player = context.getPlayer();
            if (!(player instanceof ServerPlayer serverPlayer)) {
                return;
            }
            if (!serverPlayer.level().isLoaded(this.pos)) {
                return;
            }
            if (!(serverPlayer.containerMenu instanceof ModificationStationMenu menu)
                    || menu.getCurrentTab() != ModificationStationMenu.TAB_MODIFY) {
                return;
            }
            BlockEntity be = serverPlayer.level().getBlockEntity(this.pos);
            if (!(be instanceof ModificationStationBlockEntity station) || !station.stillValid(serverPlayer)) {
                return;
            }
            switch (this.action) {
                case START -> {
                    if (PacketRateLimiter.allow(serverPlayer, "modify_start")) {
                        station.startModifySession(serverPlayer);
                    }
                }
                case FINISH -> {
                    if (PacketRateLimiter.allow(serverPlayer, "modify_finish")) {
                        station.finishModifySession(serverPlayer, this.rank);
                    }
                }
            }
        });
    }
}
