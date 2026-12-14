package dev.itsrealperson.vision_core.client.lighting;

import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;

import java.util.function.Consumer;

/**
 * Duck interface implemented by MixinLevelRenderer to iterate visible RenderChunks
 * without reflection or SRG/Intermediary mapping issues.
 */
public interface ShadowChunkProvider {
    void vision_core$forEachVisibleChunk(Consumer<ChunkRenderDispatcher.RenderChunk> consumer);
}
