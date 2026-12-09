package dev.itsrealperson.vision_goggles.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.itsrealperson.vision_goggles.client.VisionWorldRenderer;
import dev.itsrealperson.vision_goggles.client.lighting.ShadowChunkProvider;
import dev.itsrealperson.vision_goggles.client.lighting.VisionShadowMapRenderer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;
import java.util.function.Consumer;

@Mixin(LevelRenderer.class)
public class MixinLevelRenderer implements ShadowChunkProvider {

    @Shadow
    @Final
    private ObjectArrayList<?> renderChunksInFrustum;

    @Unique
    private static Field vision_goggles$chunkField;
    @Unique
    private static boolean vision_goggles$chunkFieldSearched;

    @Override
    public void vision_goggles$forEachVisibleChunk(Consumer<ChunkRenderDispatcher.RenderChunk> consumer) {
        if (this.renderChunksInFrustum == null || consumer == null) return;
        int size = this.renderChunksInFrustum.size();
        if (size == 0) return;

        if (!vision_goggles$chunkFieldSearched) {
            vision_goggles$chunkFieldSearched = true;
            Object sample = this.renderChunksInFrustum.get(0);
            if (sample != null) {
                for (Field f : sample.getClass().getDeclaredFields()) {
                    if (ChunkRenderDispatcher.RenderChunk.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        vision_goggles$chunkField = f;
                        break;
                    }
                }
            }
        }
        Field f = vision_goggles$chunkField;
        if (f == null) return;

        for (int i = 0; i < size; i++) {
            Object info = this.renderChunksInFrustum.get(i);
            if (info == null) continue;
            try {
                ChunkRenderDispatcher.RenderChunk chunk = (ChunkRenderDispatcher.RenderChunk) f.get(info);
                if (chunk != null) {
                    consumer.accept(chunk);
                }
            } catch (IllegalAccessException ignored) {
                return;
            }
        }
    }

    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
    private void vision_goggles$onSectionDirty(int sectionX, int sectionY, int sectionZ, boolean reRenderOnMainThread, CallbackInfo ci) {
        VisionShadowMapRenderer.invalidateCacheNearSection(sectionX, sectionY, sectionZ);
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void vision_goggles$updateFlashlight(PoseStack poseStack, float p_109601_, long p_109602_, boolean p_109603_, net.minecraft.client.Camera camera, net.minecraft.client.renderer.GameRenderer p_109605_, net.minecraft.client.renderer.LightTexture p_109606_, org.joml.Matrix4f p_109607_, CallbackInfo ci) {
        net.minecraft.client.renderer.culling.Frustum frustum = null;
        if (camera != null && poseStack != null && p_109607_ != null) {
            Vec3 camPos = camera.getPosition();
            frustum = new net.minecraft.client.renderer.culling.Frustum(poseStack.last().pose(), p_109607_);
            frustum.prepare(camPos.x, camPos.y, camPos.z);
        }
        dev.itsrealperson.vision_goggles.client.VisionRenderer.updateFlashlightEveryFrame(camera, p_109601_, frustum);
        if (camera != null) {
            Vec3 camPos = camera.getPosition();
            VisionShadowMapRenderer.renderShadowPass((LevelRenderer) (Object) this, camPos.x, camPos.y, camPos.z);
        }
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void vision_goggles$renderWorldEffects(PoseStack poseStack, float p_109601_, long p_109602_, boolean p_109603_, net.minecraft.client.Camera camera, net.minecraft.client.renderer.GameRenderer p_109605_, net.minecraft.client.renderer.LightTexture p_109606_, org.joml.Matrix4f p_109607_, CallbackInfo ci) {
        dev.itsrealperson.vision_goggles.client.lighting.VolumetricBeamRenderer.render(camera, p_109601_, p_109607_);
        VisionWorldRenderer.render(poseStack, camera, p_109601_);
    }
}
