package dev.itsrealperson.vision_goggles.client.lighting;

import dev.itsrealperson.vision_goggles.util.FlashlightMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

public class FlashlightUniforms {
    /** Hard GLSL limit — must match #define MAX_VISION_FLASHLIGHTS in the shaders. Never change without updating GLSL. */
    public static final int GLSL_MAX = 16;
    public static final int COOKIE_TEX_UNIT = 12;
    private static final ResourceLocation COOKIE_TEXTURE = new ResourceLocation("vision_goggles", "textures/effect/flashlight_cookie.png");
    private static final float[] BLACK_BORDER = new float[]{0f, 0f, 0f, 0f};
    public static int currentCount = 0;

    public static int getActiveCount() {
        return currentCount;
    }
    public static final float[] posArray       = new float[GLSL_MAX * 3];
    public static final float[] dirArray       = new float[GLSL_MAX * 3];
    public static final float[] colArray       = new float[GLSL_MAX * 3];
    public static final float[] coneInnerArray = new float[GLSL_MAX];
    public static final float[] coneOuterArray = new float[GLSL_MAX];
    public static final float[] rangeArray     = new float[GLSL_MAX];
    public static final float[] intensityArray = new float[GLSL_MAX];
    public static final float[] upArray        = new float[GLSL_MAX * 3];
    public static final float[] rightArray     = new float[GLSL_MAX * 3];
    public static final float[] range0Array    = new float[GLSL_MAX];
    public static final float[] range1Array    = new float[GLSL_MAX];
    public static final float[] range2Array    = new float[GLSL_MAX];
    public static final float[] range3Array    = new float[GLSL_MAX];
    public static final float[] range4Array    = new float[GLSL_MAX];
    public static final float[] range5Array    = new float[GLSL_MAX];
    public static final float[] range6Array    = new float[GLSL_MAX];
    public static final float[] range7Array    = new float[GLSL_MAX];
    public static final float[] range8Array    = new float[GLSL_MAX];
    public static final float[] isLocalArray   = new float[GLSL_MAX];
    public static final float[] isWallArray   = new float[GLSL_MAX];

    public static final org.joml.Quaternionf currentCamRot = new org.joml.Quaternionf();

    public static void beginUpdate(org.joml.Quaternionf camRot) {
        currentCount = 0;
        for (int i = 0; i < GLSL_MAX * 3; i++) {
            posArray[i] = 0;
            dirArray[i] = 0;
            colArray[i] = 0;
            upArray[i] = 0;
            rightArray[i] = 0;
        }
        for (int i = 0; i < GLSL_MAX; i++) {
            coneInnerArray[i] = 0;
            coneOuterArray[i] = 0;
            rangeArray[i]     = 0;
            intensityArray[i] = 0;
            range0Array[i]    = 0;
            range1Array[i]    = 0;
            range2Array[i]    = 0;
            range3Array[i]    = 0;
            range4Array[i]    = 0;
            range5Array[i]    = 0;
            range6Array[i]    = 0;
            range7Array[i]    = 0;
            range8Array[i]    = 0;
            isLocalArray[i]   = 0;
            isWallArray[i]   = 0;
        }
        if (camRot != null) {
            currentCamRot.set(camRot);
        }
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f color, FlashlightMode mode) {
        float[] dummy = new float[9];
        for (int i = 0; i < 9; i++) dummy[i] = mode.range;
        addFlashlight(pos, dir, new Vector3f(0, 1, 0), new Vector3f(1, 0, 0), color, mode, dummy, false, false);
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f color, FlashlightMode mode, float range) {
        float[] dummy = new float[9];
        for (int i = 0; i < 9; i++) dummy[i] = range;
        addFlashlight(pos, dir, new Vector3f(0, 1, 0), new Vector3f(1, 0, 0), color, mode, dummy, false, false);
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f up, Vector3f right, Vector3f color, FlashlightMode mode, float[] ranges) {
        addFlashlight(pos, dir, up, right, color, mode, ranges, false, false);
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f up, Vector3f right, Vector3f color, FlashlightMode mode, float[] ranges, boolean isLocal) {
        addFlashlight(pos, dir, up, right, color, mode, ranges, isLocal, false);
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f up, Vector3f right, Vector3f color, FlashlightMode mode, float[] ranges, boolean isLocal, boolean isWall) {
        addFlashlight(pos, dir, up, right, color, mode, ranges, isLocal, isWall, 1.0f);
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f up, Vector3f right, Vector3f color, FlashlightMode mode, float[] ranges, boolean isLocal, boolean isWall, float intensityMultiplier) {
        int serverLimit = GLSL_MAX;
        if (currentCount >= serverLimit) return;

        int offset = currentCount * 3;
        posArray[offset]     = pos.x();
        posArray[offset + 1] = pos.y();
        posArray[offset + 2] = pos.z();

        dirArray[offset]     = dir.x();
        dirArray[offset + 1] = dir.y();
        dirArray[offset + 2] = dir.z();

        upArray[offset]      = up.x();
        upArray[offset + 1]  = up.y();
        upArray[offset + 2]  = up.z();

        rightArray[offset]     = right.x();
        rightArray[offset + 1] = right.y();
        rightArray[offset + 2] = right.z();

        colArray[offset]     = color.x();
        colArray[offset + 1] = color.y();
        colArray[offset + 2] = color.z();

        coneInnerArray[currentCount] = mode.coneInner;
        coneOuterArray[currentCount] = mode.coneOuter;
        rangeArray[currentCount]     = ranges[0];
        float intensity = mode.intensity * intensityMultiplier;
        if (mode == FlashlightMode.STROBE) {
            intensity *= FlashlightMode.getStrobeFactor(System.nanoTime());
        }
        intensityArray[currentCount] = intensity;
        isLocalArray[currentCount]   = isLocal ? 1.0f : 0.0f;
        isWallArray[currentCount]   = isWall ? 1.0f : 0.0f;

        range0Array[currentCount] = (ranges.length > 0) ? ranges[0] : mode.range;
        range1Array[currentCount] = (ranges.length > 1) ? ranges[1] : 0.0f;
        range2Array[currentCount] = (ranges.length > 2) ? ranges[2] : 0.0f;
        range3Array[currentCount] = (ranges.length > 3) ? ranges[3] : 0.0f;
        range4Array[currentCount] = (ranges.length > 4) ? ranges[4] : 0.0f;
        range5Array[currentCount] = (ranges.length > 5) ? ranges[5] : 0.0f;
        range6Array[currentCount] = (ranges.length > 6) ? ranges[6] : 0.0f;
        range7Array[currentCount] = (ranges.length > 7) ? ranges[7] : 0.0f;
        range8Array[currentCount] = (ranges.length > 8) ? ranges[8] : 0.0f;

        currentCount++;
    }

    public static void addCustomSpot(Vector3f pos, Vector3f dir, Vector3f color, float coneInner, float coneOuter, float range, float intensity) {
        if (currentCount >= GLSL_MAX) return;

        int offset = currentCount * 3;
        posArray[offset]     = pos.x();
        posArray[offset + 1] = pos.y();
        posArray[offset + 2] = pos.z();

        dirArray[offset]     = dir.x();
        dirArray[offset + 1] = dir.y();
        dirArray[offset + 2] = dir.z();

        upArray[offset]      = 0.0f;
        upArray[offset + 1]  = 1.0f;
        upArray[offset + 2]  = 0.0f;

        rightArray[offset]     = 1.0f;
        rightArray[offset + 1] = 0.0f;
        rightArray[offset + 2] = 0.0f;

        colArray[offset]     = color.x();
        colArray[offset + 1] = color.y();
        colArray[offset + 2] = color.z();

        coneInnerArray[currentCount] = coneInner;
        coneOuterArray[currentCount] = coneOuter;
        rangeArray[currentCount]     = range;
        intensityArray[currentCount] = intensity;
        isLocalArray[currentCount]   = 0.0f;
        isWallArray[currentCount]    = 0.0f;

        range0Array[currentCount] = range;
        range1Array[currentCount] = 0.0f;
        range2Array[currentCount] = 0.0f;
        range3Array[currentCount] = 0.0f;
        range4Array[currentCount] = 0.0f;
        range5Array[currentCount] = 0.0f;
        range6Array[currentCount] = 0.0f;
        range7Array[currentCount] = 0.0f;
        range8Array[currentCount] = 0.0f;

        currentCount++;
    }

    /** Binds the optical flashlight cookie texture to GL_TEXTURE12 and restores the previous active texture unit and unit 0 binding. */
    public static boolean bindCookieTexture() {
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getTextureManager() == null) return false;
            AbstractTexture tex = mc.getTextureManager().getTexture(COOKIE_TEXTURE);
            if (tex == null) return false;
            int texId = tex.getId();
            if (texId <= 0) return false;

            // If getTexture() triggered a lazy upload on unit 0, restore unit 0 immediately
            if (GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D) != prevTex0) {
                com.mojang.blaze3d.platform.GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                com.mojang.blaze3d.platform.GlStateManager._bindTexture(prevTex0);
            }

            GL13.glActiveTexture(GL13.GL_TEXTURE0 + COOKIE_TEX_UNIT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
            GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BORDER_COLOR, BLACK_BORDER);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            GL13.glActiveTexture(prevActive);
        }
    }

    /** Aplica todos los uniforms a un shader Vanilla */
    public static void applyToVanilla(ShaderInstance shader) {
        if (shader == null) return;
        int prog = shader.getId();

        if (VisionShadowMapRenderer.INSTANCE.renderingShadowPass) {
            int locCount = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightCount");
            if (locCount != -1) org.lwjgl.opengl.GL20.glUniform1i(locCount, 0);
            int locShadowCount = GL20.glGetUniformLocation(prog, "u_VGShadowCount");
            if (locShadowCount != -1) GL20.glUniform1i(locShadowCount, 0);
            return;
        }
        int effectiveCount = dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI.isFlashlightRenderingSuppressed()
                ? 0 : currentCount;
        int locCount     = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightCount");
        if (locCount != -1) {
            org.lwjgl.opengl.GL20.glUniform1i(locCount, effectiveCount);
        }
        if (effectiveCount == 0) return; // Fast path: skip uploading arrays when no flashlights are active

        int locRot = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "IViewRotMat");
        if (locRot != -1) {
            float[] m = new float[9];
            com.mojang.blaze3d.systems.RenderSystem.getInverseViewRotationMatrix().get(m);
            org.lwjgl.opengl.GL20.glUniformMatrix3fv(locRot, false, m);
        }

        int locPos       = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsPos");
        int locDir       = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsDir");
        int locUp        = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsUp");
        int locRight     = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRight");
        int locCol       = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsColor");
        int locInner     = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsConeInner");
        int locOuter     = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsConeOuter");
        int locRange     = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange");
        int locIntensity = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsIntensity");
        int locIsLocal   = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsIsLocal");

        int locRange0    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange0");
        int locRange1    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange1");
        int locRange2    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange2");
        int locRange3    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange3");
        int locRange4    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange4");
        int locRange5    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange5");
        int locRange6    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange6");
        int locRange7    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange7");
        int locRange8    = org.lwjgl.opengl.GL20.glGetUniformLocation(prog, "VisionFlashlightsRange8");

        if (locCount != -1)     org.lwjgl.opengl.GL20.glUniform1i(locCount, currentCount);
        if (locPos != -1)       org.lwjgl.opengl.GL20.glUniform3fv(locPos, posArray);
        if (locDir != -1)       org.lwjgl.opengl.GL20.glUniform3fv(locDir, dirArray);
        if (locUp != -1)        org.lwjgl.opengl.GL20.glUniform3fv(locUp, upArray);
        if (locRight != -1)     org.lwjgl.opengl.GL20.glUniform3fv(locRight, rightArray);
        if (locCol != -1)       org.lwjgl.opengl.GL20.glUniform3fv(locCol, colArray);
        if (locInner != -1)     org.lwjgl.opengl.GL20.glUniform1fv(locInner, coneInnerArray);
        if (locOuter != -1)     org.lwjgl.opengl.GL20.glUniform1fv(locOuter, coneOuterArray);
        if (locRange != -1)     org.lwjgl.opengl.GL20.glUniform1fv(locRange, rangeArray);
        if (locIntensity != -1) org.lwjgl.opengl.GL20.glUniform1fv(locIntensity, intensityArray);
        if (locIsLocal != -1)   org.lwjgl.opengl.GL20.glUniform1fv(locIsLocal, isLocalArray);

        if (locRange0 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange0, range0Array);
        if (locRange1 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange1, range1Array);
        if (locRange2 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange2, range2Array);
        if (locRange3 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange3, range3Array);
        if (locRange4 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange4, range4Array);
        if (locRange5 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange5, range5Array);
        if (locRange6 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange6, range6Array);
        if (locRange7 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange7, range7Array);
        if (locRange8 != -1)    org.lwjgl.opengl.GL20.glUniform1fv(locRange8, range8Array);

        boolean hasCookie = bindCookieTexture();
        int locCookie    = GL20.glGetUniformLocation(prog, "u_VGFlashlightCookie");
        int locHasCookie = GL20.glGetUniformLocation(prog, "u_VGHasCookie");
        if (locCookie != -1)    GL20.glUniform1i(locCookie, COOKIE_TEX_UNIT);
        if (locHasCookie != -1) GL20.glUniform1i(locHasCookie, hasCookie ? 1 : 0);

        boolean hasShadow = VisionShadowMapRenderer.INSTANCE.bindShadowAtlas();
        int locShadowAtlas    = GL20.glGetUniformLocation(prog, "u_VGShadowAtlas");
        int locShadowCount    = GL20.glGetUniformLocation(prog, "u_VGShadowCount");
        int locShadowLightIdx = GL20.glGetUniformLocation(prog, "u_VGShadowLightIdx");
        int locShadowVP       = GL20.glGetUniformLocation(prog, "u_VGShadowVP");
        if (locShadowAtlas != -1)    GL20.glUniform1i(locShadowAtlas, VisionShadowMapRenderer.SHADOW_TEX_UNIT);
        if (locShadowCount != -1)    GL20.glUniform1i(locShadowCount, hasShadow ? VisionShadowMapRenderer.INSTANCE.shadowCount : 0);
        if (hasShadow) {
            if (locShadowLightIdx != -1) GL20.glUniform1iv(locShadowLightIdx, VisionShadowMapRenderer.INSTANCE.shadowLightIndices);
            if (locShadowVP != -1)       GL20.glUniformMatrix4fv(locShadowVP, false, VisionShadowMapRenderer.INSTANCE.lightVPFlat);
        }
    }
}
