package dev.itsrealperson.vision_goggles.client.lighting;

import org.joml.Matrix4f;

/**
 * Abstraction for rendering opaque terrain depth into the currently bound shadow-map FBO.
 * Implementations exist for Vanilla LevelRenderer and reflective Sodium/Embeddium/Rubidium/Xenon.
 */
public interface TerrainShadowBackend {
    boolean isAvailable();

    void renderTerrainDepth(Matrix4f lightView, Matrix4f lightProj, double camX, double camY, double camZ);
}
