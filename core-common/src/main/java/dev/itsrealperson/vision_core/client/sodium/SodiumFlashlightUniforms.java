package dev.itsrealperson.vision_core.client.sodium;

import dev.itsrealperson.vision_core.client.lighting.FlashlightUniforms;
import dev.itsrealperson.vision_core.client.lighting.VisionShadowMapRenderer;
import org.lwjgl.opengl.GL20;
import java.util.HashMap;
import java.util.Map;

public class SodiumFlashlightUniforms {
    private static final Map<Integer, int[]> locCache = new HashMap<>();

    public static void clearCache() {
        locCache.clear();
    }

    private static final int LOC_COUNT        = 0;
    private static final int LOC_LIGHT_DATA   = 1;
    private static final int LOC_COOKIE       = 2;
    private static final int LOC_HAS_COOKIE   = 3;
    private static final int LOC_SHADOW_ATLAS = 4;
    private static final int LOC_SHADOW_COUNT = 5;
    private static final int LOC_COUNT_TOTAL  = 6;

    public static void upload(int program) {
        int[] locs = locCache.computeIfAbsent(program, p -> {
            int[] l = new int[LOC_COUNT_TOTAL];
            l[LOC_COUNT]        = GL20.glGetUniformLocation(p, "u_VGLightCount");
            l[LOC_LIGHT_DATA]   = GL20.glGetUniformLocation(p, "u_VGLightData");
            l[LOC_COOKIE]       = GL20.glGetUniformLocation(p, "u_VGFlashlightCookie");
            l[LOC_HAS_COOKIE]   = GL20.glGetUniformLocation(p, "u_VGHasCookie");
            l[LOC_SHADOW_ATLAS] = GL20.glGetUniformLocation(p, "u_VGShadowAtlas");
            l[LOC_SHADOW_COUNT] = GL20.glGetUniformLocation(p, "u_VGShadowCount");
            return l;
        });

        // Always assign u_VGShadowAtlas (sampler2DShadow) to unit 13 so it never collides with
        // sampler2D on unit 0 (which causes GL_INVALID_OPERATION in OpenGL 3.3 Core).
        if (locs[LOC_SHADOW_ATLAS] != -1) {
            GL20.glUniform1i(locs[LOC_SHADOW_ATLAS], VisionShadowMapRenderer.SHADOW_TEX_UNIT);
        }

        if (VisionShadowMapRenderer.INSTANCE.renderingShadowPass) {
            if (locs[LOC_COUNT] != -1) GL20.glUniform1i(locs[LOC_COUNT], 0);
            if (locs[LOC_SHADOW_COUNT] != -1) GL20.glUniform1i(locs[LOC_SHADOW_COUNT], 0);
            if (locs[LOC_SHADOW_ATLAS] != -1) VisionShadowMapRenderer.INSTANCE.bindShadowAtlas();
            return;
        }

        int effectiveCount = dev.itsrealperson.vision_core.api.VisionCoreClientAPI.isFlashlightRenderingSuppressed()
                ? 0 : FlashlightUniforms.currentCount;
        if (locs[LOC_COUNT] == -1) return;
        if (effectiveCount == 0) {
            GL20.glUniform1i(locs[LOC_COUNT], 0);
            if (locs[LOC_SHADOW_COUNT] != -1) GL20.glUniform1i(locs[LOC_SHADOW_COUNT], 0);
            if (locs[LOC_SHADOW_ATLAS] != -1) VisionShadowMapRenderer.INSTANCE.bindShadowAtlas();
            return;
        }

        boolean hasLightData = FlashlightUniforms.bindLightDataTexture();
        if (!hasLightData) {
            GL20.glUniform1i(locs[LOC_COUNT], 0);
            if (locs[LOC_SHADOW_COUNT] != -1) GL20.glUniform1i(locs[LOC_SHADOW_COUNT], 0);
            if (locs[LOC_SHADOW_ATLAS] != -1) VisionShadowMapRenderer.INSTANCE.bindShadowAtlas();
            return;
        }

        GL20.glUniform1i(locs[LOC_COUNT], effectiveCount);
        if (locs[LOC_LIGHT_DATA] != -1) {
            GL20.glUniform1i(locs[LOC_LIGHT_DATA], FlashlightUniforms.LIGHT_DATA_TEX_UNIT);
        }

        boolean hasCookie = FlashlightUniforms.bindCookieTexture();
        if (locs[LOC_COOKIE]     != -1) GL20.glUniform1i(locs[LOC_COOKIE],     FlashlightUniforms.COOKIE_TEX_UNIT);
        if (locs[LOC_HAS_COOKIE] != -1) GL20.glUniform1i(locs[LOC_HAS_COOKIE], hasCookie ? 1 : 0);

        boolean hasShadow = VisionShadowMapRenderer.INSTANCE.bindShadowAtlas();
        if (locs[LOC_SHADOW_COUNT] != -1) GL20.glUniform1i(locs[LOC_SHADOW_COUNT], hasShadow ? VisionShadowMapRenderer.INSTANCE.shadowCount : 0);
    }
}
