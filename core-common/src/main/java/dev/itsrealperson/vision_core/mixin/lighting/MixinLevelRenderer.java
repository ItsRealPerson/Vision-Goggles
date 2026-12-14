package dev.itsrealperson.vision_core.mixin.lighting;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.itsrealperson.vision_core.client.VisionCoreClient;
import dev.itsrealperson.vision_core.client.lighting.ShadowChunkProvider;
import dev.itsrealperson.vision_core.client.lighting.VisionShadowMapRenderer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.joml.Matrix4f;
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
    private static Field vision_core$chunkField;
    @Unique
    private static boolean vision_core$chunkFieldSearched;

    @Override
    public void vision_core$forEachVisibleChunk(Consumer<ChunkRenderDispatcher.RenderChunk> consumer) {
        if (this.renderChunksInFrustum == null || consumer == null) return;
        int size = this.renderChunksInFrustum.size();
        if (size == 0) return;

        if (!vision_core$chunkFieldSearched) {
            vision_core$chunkFieldSearched = true;
            Object sample = this.renderChunksInFrustum.get(0);
            if (sample != null) {
                for (Field f : sample.getClass().getDeclaredFields()) {
                    if (ChunkRenderDispatcher.RenderChunk.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        vision_core$chunkField = f;
                        break;
                    }
                }
            }
        }
        Field f = vision_core$chunkField;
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
    private void vision_core$onSectionDirty(int sectionX, int sectionY, int sectionZ, boolean reRenderOnMainThread, CallbackInfo ci) {
        VisionShadowMapRenderer.invalidateCacheNearSection(sectionX, sectionY, sectionZ);
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void vision_core$updateDynamicLighting(PoseStack poseStack, float partialTick, long finishNanoTime,
                                                   boolean renderBlockOutline, Camera camera, GameRenderer gameRenderer,
                                                   LightTexture lightTexture, Matrix4f projectionMatrix, CallbackInfo ci) {
        VisionCoreClient.onLevelRenderHead((LevelRenderer) (Object) this, poseStack, partialTick, camera, projectionMatrix);
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void vision_core$renderVolumetricBeams(PoseStack poseStack, float partialTick, long finishNanoTime,
                                                   boolean renderBlockOutline, Camera camera, GameRenderer gameRenderer,
                                                   LightTexture lightTexture, Matrix4f projectionMatrix, CallbackInfo ci) {
        VisionCoreClient.onLevelRenderReturn(camera, partialTick, projectionMatrix);
    }
}
