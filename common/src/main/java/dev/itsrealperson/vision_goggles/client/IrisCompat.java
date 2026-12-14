package dev.itsrealperson.vision_goggles.client;

import dev.itsrealperson.vision_goggles.Vision_goggles;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

/**
 * Vision Goggles wrapper over {@link dev.itsrealperson.vision_core.client.IrisCompat}
 * adding the one-time Vision Goggles chat warning.
 */
public final class IrisCompat {
    private static boolean warnedThisSession = false;

    private IrisCompat() {
    }

    public static boolean isIrisLoaded() {
        return dev.itsrealperson.vision_core.client.IrisCompat.isIrisLoaded();
    }

    public static boolean isShaderPackInUse() {
        return dev.itsrealperson.vision_core.client.IrisCompat.isShaderPackInUse();
    }

    public static void warnIfShaderPackActiveOnce(Player player) {
        if (warnedThisSession || player == null) {
            return;
        }
        if (isShaderPackInUse()) {
            warnedThisSession = true;
            player.displayClientMessage(
                    Component.translatable("message.vision_goggles.iris_shaderpack_warning")
                            .withStyle(ChatFormatting.YELLOW),
                    false
            );
            Vision_goggles.LOGGER.info("[Vision Goggles] Active Iris/Oculus shaderpack detected; warned user once.");
        }
    }
}
