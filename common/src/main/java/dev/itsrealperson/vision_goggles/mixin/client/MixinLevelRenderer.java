package dev.itsrealperson.vision_goggles.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.itsrealperson.vision_goggles.client.VisionWorldRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public class MixinLevelRenderer {

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void vision_goggles$renderWorldEffects(PoseStack poseStack, float partialTick, long finishNanoTime,
                                                   boolean renderBlockOutline, Camera camera, GameRenderer gameRenderer,
                                                   LightTexture lightTexture, Matrix4f projectionMatrix, CallbackInfo ci) {
        VisionWorldRenderer.render(poseStack, camera, partialTick);
    }
}
