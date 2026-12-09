package dev.itsrealperson.vision_goggles.client.lighting;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import dev.itsrealperson.vision_goggles.api.ClientSuppression;
import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import dev.itsrealperson.vision_goggles.client.IrisCompat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.FogType;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

/**
 * Half-resolution screen-space volumetric flashlight beam renderer (Phase 2).
 *
 * <p>Uses a dedicated raw-GLSL raymarching pass (16 steps with blue/white-noise jitter)
 * reconstructing camera-relative world positions from Minecraft's main depth buffer so
 * beams stop cleanly at solid geometry and entities. Supports up to the 4 closest active
 * flashlights with optical cookie projection, environment-reactive scattering density
 * (rain, night, underwater), and prepared shadow-atlas uniforms for Phase 3 god rays.</p>
 */
public final class VolumetricBeamRenderer {

    private static final int MAX_VOL_LIGHTS = 4;
    private static final ResourceLocation NOISE_TEXTURE =
            new ResourceLocation("vision_goggles", "textures/effect/noise.png");

    private static final int DEPTH_TEX_UNIT = 0;
    private static final int NOISE_TEX_UNIT = 1;
    private static final int SHADOW_TEX_UNIT = VisionShadowMapRenderer.SHADOW_TEX_UNIT; // 13
    private static final int COOKIE_TEX_UNIT = FlashlightUniforms.COOKIE_TEX_UNIT; // 12

    // Fullscreen triangle vertex shader (no VBO needed, #version 150 core-compatible)
    private static final String FULLSCREEN_VERT =
            "#version 150\n" +
            "out vec2 v_Uv;\n" +
            "void main() {\n" +
            "    vec2 pos = vec2((gl_VertexID == 1) ? 3.0 : -1.0, (gl_VertexID == 2) ? 3.0 : -1.0);\n" +
            "    v_Uv = pos * 0.5 + 0.5;\n" +
            "    gl_Position = vec4(pos, 0.0, 1.0);\n" +
            "}\n";

    // Half-res raymarch fragment shader
    private static final String RAYMARCH_FRAG =
            "#version 150\n" +
            "#define MAX_VOL_LIGHTS 4\n" +
            "#define MARCH_STEPS 16\n" +
            "\n" +
            "in vec2 v_Uv;\n" +
            "out vec4 fragColor;\n" +
            "\n" +
            "uniform sampler2D u_DepthTex;\n" +
            "uniform sampler2D u_NoiseTex;\n" +
            "uniform sampler2D u_VGFlashlightCookie;\n" +
            "uniform int u_VGHasCookie;\n" +
            "uniform sampler2D u_VGShadowAtlas;\n" +
            "uniform int   u_VGShadowCount;\n" +
            "uniform int   u_VGShadowLightIdx[4];\n" +
            "uniform mat4  u_VGShadowVP[4];\n" +
            "\n" +
            "uniform mat4 u_InvProj;\n" +
            "uniform mat3 u_InvViewRot;\n" +
            "uniform vec2 u_NoiseOffset;\n" +
            "uniform float u_Density;\n" +
            "uniform int u_Underwater;\n" +
            "\n" +
            "uniform int   u_LightCount;\n" +
            "uniform int   u_LightOrigIdx[MAX_VOL_LIGHTS];\n" +
            "uniform vec3  u_LightPos[MAX_VOL_LIGHTS];\n" +
            "uniform vec3  u_LightDir[MAX_VOL_LIGHTS];\n" +
            "uniform vec3  u_LightUp[MAX_VOL_LIGHTS];\n" +
            "uniform vec3  u_LightRight[MAX_VOL_LIGHTS];\n" +
            "uniform vec3  u_LightColor[MAX_VOL_LIGHTS];\n" +
            "uniform float u_LightConeInner[MAX_VOL_LIGHTS];\n" +
            "uniform float u_LightConeOuter[MAX_VOL_LIGHTS];\n" +
            "uniform float u_LightRange[MAX_VOL_LIGHTS];\n" +
            "uniform float u_LightIntensity[MAX_VOL_LIGHTS];\n" +
            "uniform float u_LightIsLocal[MAX_VOL_LIGHTS];\n" +
            "uniform float u_LightInWater[MAX_VOL_LIGHTS];\n" +
            "\n" +
            "float hgPhase(float cosTheta, float g) {\n" +
            "    float g2 = g * g;\n" +
            "    float denom = max(0.001, 1.0 + g2 - 2.0 * g * cosTheta);\n" +
            "    return (1.0 - g2) / (4.0 * 3.14159265 * pow(denom, 1.5));\n" +
            "}\n" +
            "\n" +
            "float sampleVolShadow(int origLightIdx, vec3 samplePos) {\n" +
            "    if (u_VGShadowCount <= 0) return 1.0;\n" +
            "    int tile = -1;\n" +
            "    for (int t = 0; t < 4; t++) {\n" +
            "        if (t < u_VGShadowCount && u_VGShadowLightIdx[t] == origLightIdx) { tile = t; break; }\n" +
            "    }\n" +
            "    if (tile < 0) return 1.0;\n" +
            "    vec4 clip = u_VGShadowVP[tile] * vec4(samplePos, 1.0);\n" +
            "    if (clip.w <= 0.001) return 1.0;\n" +
            "    vec3 proj = (clip.xyz / clip.w) * 0.5 + 0.5;\n" +
            "    if (proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0 || proj.z < 0.0 || proj.z > 1.0) return 1.0;\n" +
            "    int row = tile / 2;\n" +
            "    int col = tile - row * 2;\n" +
            "    vec2 uv = vec2(float(col) * 0.5, float(row) * 0.5) + clamp(proj.xy, 0.002, 0.998) * 0.5;\n" +
            "    float mapDepth = texture(u_VGShadowAtlas, uv).r;\n" +
            "    return (proj.z - 0.003 <= mapDepth) ? 1.0 : 0.0;\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    if (u_LightCount <= 0 || u_Density <= 0.0001) {\n" +
            "        fragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "\n" +
            "    float depth = texture(u_DepthTex, v_Uv).r;\n" +
            "    vec4 clipPos = vec4(v_Uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);\n" +
            "    vec4 viewPos = u_InvProj * clipPos;\n" +
            "    if (abs(viewPos.w) < 1e-6) {\n" +
            "        fragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    viewPos.xyz /= viewPos.w;\n" +
            "\n" +
            "    float sceneDist = (depth >= 0.99999) ? 40.0 : length(viewPos.xyz);\n" +
            "    float maxDist = min(sceneDist, 36.0);\n" +
            "    if (maxDist <= 0.15) {\n" +
            "        fragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "\n" +
            "    vec3 rayDir = normalize(u_InvViewRot * normalize(viewPos.xyz));\n" +
            "    float jitter = texture(u_NoiseTex, gl_FragCoord.xy / 64.0 + u_NoiseOffset).r;\n" +
            "    float stepSize = maxDist / float(MARCH_STEPS);\n" +
            "\n" +
            "    vec3 accum = vec3(0.0);\n" +
            "    float g = (u_Underwater > 0) ? 0.55 : 0.42;\n" +
            "\n" +
            "    for (int s = 0; s < MARCH_STEPS; s++) {\n" +
            "        float t = (float(s) + jitter) * stepSize;\n" +
            "        vec3 samplePos = rayDir * t;\n" +
            "\n" +
            "        for (int i = 0; i < MAX_VOL_LIGHTS; i++) {\n" +
            "            if (i >= u_LightCount) break;\n" +
            "\n" +
            "            vec3 toPoint = samplePos - u_LightPos[i];\n" +
            "            float depthAlongAxis = dot(toPoint, u_LightDir[i]);\n" +
            "            float range = u_LightRange[i];\n" +
            "            if (depthAlongAxis <= 0.15 || depthAlongAxis >= range) continue;\n" +
            "\n" +
            "            float dist = length(toPoint);\n" +
            "            if (dist < 0.15) continue;\n" +
            "            vec3 lDir = toPoint / dist;\n" +
            "            float spotEffect = dot(lDir, u_LightDir[i]);\n" +
            "            float inner = u_LightConeInner[i];\n" +
            "            float outer = u_LightConeOuter[i];\n" +
            "            if (spotEffect <= inner) continue;\n" +
            "\n" +
            "            float falloff = smoothstep(inner, outer, spotEffect);\n" +
            "            if (u_VGHasCookie > 0) {\n" +
            "                float tanOuter = sqrt(max(0.0001, 1.0 - inner * inner)) / max(inner, 0.05);\n" +
            "                float coneRadius = max(depthAlongAxis * tanOuter, 0.001);\n" +
            "                vec2 cookieUv = vec2(dot(toPoint, u_LightRight[i]), dot(toPoint, u_LightUp[i])) / coneRadius * 0.5 + 0.5;\n" +
            "                falloff *= texture(u_VGFlashlightCookie, cookieUv).r;\n" +
            "            }\n" +
            "\n" +
            "            float nearFade = (u_LightIsLocal[i] > 0.5) ? smoothstep(1.2, 4.0, t) : smoothstep(0.3, 1.5, t);\n" +
            "            float localScale = (u_LightIsLocal[i] > 0.5) ? 0.32 : 1.0;\n" +
            "            float rangeFade = 1.0 - smoothstep(range * 0.65, range, depthAlongAxis);\n" +
            "            float atten = 1.0 / (1.0 + 0.14 * dist + 0.035 * dist * dist);\n" +
            "            float phase = 0.45 + 1.4 * hgPhase(dot(rayDir, lDir), g);\n" +
            "\n" +
            "            float shadow = sampleVolShadow(u_LightOrigIdx[i], samplePos);\n" +
            "            if (shadow <= 0.001) continue;\n" +
            "\n" +
            "            float waterBoost = (u_LightInWater[i] > 0.5) ? 2.1 : 1.0;\n" +
            "            vec3 waterTint = (u_LightInWater[i] > 0.5) ? vec3(0.62, 0.92, 1.08) : vec3(1.0);\n" +
            "            accum += (u_LightColor[i] * waterTint) * (u_LightIntensity[i] * localScale * waterBoost * falloff * nearFade * rangeFade * atten * phase * shadow) * stepSize;\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    vec3 finalVol = accum * u_Density;\n" +
            "    if (u_Underwater > 0) {\n" +
            "        finalVol *= vec3(0.75, 0.95, 1.05);\n" +
            "    }\n" +
            "    // Soft-clip to keep beam tactical and never blinding\n" +
            "    finalVol = finalVol / (1.0 + finalVol * 2.2);\n" +
            "    fragColor = vec4(finalVol, 1.0);\n" +
            "}\n";

    // Additive composite fragment shader
    private static final String COMPOSITE_FRAG =
            "#version 150\n" +
            "in vec2 v_Uv;\n" +
            "out vec4 fragColor;\n" +
            "uniform sampler2D u_VolTex;\n" +
            "void main() {\n" +
            "    vec3 col = texture(u_VolTex, v_Uv).rgb;\n" +
            "    fragColor = vec4(col, 0.0);\n" +
            "}\n";

    private static int fboId = 0;
    private static int colorTexId = 0;
    private static int fboW = 0;
    private static int fboH = 0;

    private static int raymarchProg = 0;
    private static int compositeProg = 0;
    private static int emptyVao = 0;
    private static boolean initFailed = false;

    // Cached raymarch uniform locations
    private static int uDepthTex = -1;
    private static int uNoiseTex = -1;
    private static int uCookieTex = -1;
    private static int uHasCookie = -1;
    private static int uShadowAtlas = -1;
    private static int uShadowCount = -1;
    private static int uShadowLightIdx = -1;
    private static int uShadowVP = -1;
    private static int uLightOrigIdx = -1;
    private static int uInvProj = -1;
    private static int uInvViewRot = -1;
    private static int uNoiseOffset = -1;
    private static int uDensity = -1;
    private static int uUnderwater = -1;
    private static int uLightCount = -1;
    private static int uLightPos = -1;
    private static int uLightDir = -1;
    private static int uLightUp = -1;
    private static int uLightRight = -1;
    private static int uLightColor = -1;
    private static int uLightConeInner = -1;
    private static int uLightConeOuter = -1;
    private static int uLightRange = -1;
    private static int uLightIntensity = -1;
    private static int uLightIsLocal = -1;
    private static int uLightInWater = -1;
    private static int uVolTex = -1;

    // Reusable scratch buffers (zero per-frame allocations)
    private static final Matrix4f scratchInvProj = new Matrix4f();
    private static final Matrix3f scratchInvViewRot = new Matrix3f();
    private static final float[] invProjBuf = new float[16];
    private static final float[] invViewRotBuf = new float[9];
    private static final float[] selPos = new float[MAX_VOL_LIGHTS * 3];
    private static final float[] selDir = new float[MAX_VOL_LIGHTS * 3];
    private static final float[] selUp = new float[MAX_VOL_LIGHTS * 3];
    private static final float[] selRight = new float[MAX_VOL_LIGHTS * 3];
    private static final float[] selCol = new float[MAX_VOL_LIGHTS * 3];
    private static final float[] selInner = new float[MAX_VOL_LIGHTS];
    private static final float[] selOuter = new float[MAX_VOL_LIGHTS];
    private static final float[] selRange = new float[MAX_VOL_LIGHTS];
    private static final float[] selIntensity = new float[MAX_VOL_LIGHTS];
    private static final float[] selIsLocal = new float[MAX_VOL_LIGHTS];
    private static final float[] selInWater = new float[MAX_VOL_LIGHTS];
    private static final int[] selectedIdx = new int[MAX_VOL_LIGHTS];
    private static final float[] selectedDistSq = new float[MAX_VOL_LIGHTS];
    private static final int[] viewportBuf = new int[4];

    private VolumetricBeamRenderer() {}

    /**
     * Renders the half-resolution volumetric flashlight beams and additively composites them
     * onto Minecraft's main framebuffer. Must be called on the render thread after world geometry
     * finishes rendering and before hand/HUD rendering.
     */
    public static void render(Camera camera, float partialTick, Matrix4f projectionMatrix) {
        if (initFailed || camera == null || projectionMatrix == null) return;
        if (!RenderSystem.isOnRenderThread()) return;

        // Mandatory safety guards
        if (VisionGogglesClientAPI.isFlashlightRenderingSuppressed()) return;
        if (FlashlightUniforms.getActiveCount() <= 0) return;
        if (IrisCompat.isShaderPackInUse()) return;
        if (VisionGogglesClientAPI.isSuppressed(ClientSuppression.Layer.VISION_RENDER)) return;

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        RenderTarget mainTarget = mc.getMainRenderTarget();
        if (level == null || mainTarget == null) return;

        int mainW = mainTarget.width;
        int mainH = mainTarget.height;
        int depthTexId = mainTarget.getDepthTextureId();
        if (mainW <= 0 || mainH <= 0 || depthTexId <= 0) return;

        // Guard: never run screen-space volumetric pass when rendering into a secondary FBO (e.g. CCTV monitor)
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        if (prevDrawFbo != mainTarget.frameBufferId) return;

        int selCount = selectClosestLights();
        if (selCount <= 0) return;

        if (!ensureInitialized()) return;

        int halfW = Math.max(1, mainW / 2);
        int halfH = Math.max(1, mainH / 2);
        if (!ensureFbo(halfW, halfH)) return;

        // Compute inverse projection & inverse view rotation
        scratchInvProj.set(projectionMatrix).invert();
        scratchInvProj.get(invProjBuf);
        scratchInvViewRot.set(RenderSystem.getInverseViewRotationMatrix());
        scratchInvViewRot.get(invViewRotBuf);

        // Compute environment-reactive density
        boolean underwater = camera.getFluidInCamera() == FogType.WATER;
        float rain = level.getRainLevel(partialTick);
        float skyDarken = Math.max(0.0f, Math.min(1.0f, 1.0f - level.getSkyDarken(partialTick)));
        float density = 0.014f + rain * 0.042f + skyDarken * 0.010f + (underwater ? 0.055f : 0.0f);
        if (density > 0.12f) density = 0.12f;

        // Save 100% of OpenGL state we touch (including units 0 and 1 separately)
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewportBuf);
        int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        int prevTex1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(prevActiveTex);
        boolean prevBlend = GL11.glIsEnabled(GL11.GL_BLEND);
        int prevBlendSrcRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        int prevBlendDstRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int prevBlendSrcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        int prevBlendDstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        boolean prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        boolean prevCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);

        try {
            GlStateManager._disableDepthTest();
            GlStateManager._depthMask(false);
            GlStateManager._disableCull();
            GlStateManager._disableBlend();

            // --- PASS 1: Half-res raymarch into fboId ---
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
            GlStateManager._viewport(0, 0, fboW, fboH);

            GlStateManager._glUseProgram(raymarchProg);

            // Bind main depth texture on unit 0
            GlStateManager._activeTexture(GL13.GL_TEXTURE0 + DEPTH_TEX_UNIT);
            GlStateManager._bindTexture(depthTexId);
            if (uDepthTex != -1) GL20.glUniform1i(uDepthTex, DEPTH_TEX_UNIT);

            // Bind noise texture on unit 1
            int noiseTexId = resolveNoiseTextureId(mc);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0 + NOISE_TEX_UNIT);
            GlStateManager._bindTexture(noiseTexId);
            if (noiseTexId > 0) {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
            }
            if (uNoiseTex != -1) GL20.glUniform1i(uNoiseTex, NOISE_TEX_UNIT);

            // Bind optical cookie texture on unit 12
            boolean hasCookie = FlashlightUniforms.bindCookieTexture();
            if (uCookieTex != -1) GL20.glUniform1i(uCookieTex, COOKIE_TEX_UNIT);
            if (uHasCookie != -1) GL20.glUniform1i(uHasCookie, hasCookie ? 1 : 0);

            // Bind 2x2 shadow atlas on unit 13 for volumetric god rays
            boolean hasShadow = VisionShadowMapRenderer.INSTANCE.bindShadowAtlas();
            if (uShadowAtlas != -1) GL20.glUniform1i(uShadowAtlas, SHADOW_TEX_UNIT);
            if (uShadowCount != -1) GL20.glUniform1i(uShadowCount, hasShadow ? VisionShadowMapRenderer.INSTANCE.shadowCount : 0);
            if (hasShadow) {
                if (uShadowLightIdx != -1) GL20.glUniform1iv(uShadowLightIdx, VisionShadowMapRenderer.INSTANCE.shadowLightIndices);
                if (uShadowVP != -1) GL20.glUniformMatrix4fv(uShadowVP, false, VisionShadowMapRenderer.INSTANCE.lightVPFlat);
            }
            if (uLightOrigIdx != -1) GL20.glUniform1iv(uLightOrigIdx, selectedIdx);

            // Upload camera & environment uniforms
            if (uInvProj != -1) GL20.glUniformMatrix4fv(uInvProj, false, invProjBuf);
            if (uInvViewRot != -1) GL20.glUniformMatrix3fv(uInvViewRot, false, invViewRotBuf);
            float frameHash = (float) ((level.getGameTime() & 255L) * 0.61803398875);
            if (uNoiseOffset != -1) GL20.glUniform2f(uNoiseOffset, frameHash, frameHash * 1.37f);
            if (uDensity != -1) GL20.glUniform1f(uDensity, density);
            if (uUnderwater != -1) GL20.glUniform1i(uUnderwater, underwater ? 1 : 0);

            // Upload selected light arrays
            if (uLightCount != -1) GL20.glUniform1i(uLightCount, selCount);
            if (uLightPos != -1) GL20.glUniform3fv(uLightPos, selPos);
            if (uLightDir != -1) GL20.glUniform3fv(uLightDir, selDir);
            if (uLightUp != -1) GL20.glUniform3fv(uLightUp, selUp);
            if (uLightRight != -1) GL20.glUniform3fv(uLightRight, selRight);
            if (uLightColor != -1) GL20.glUniform3fv(uLightColor, selCol);
            if (uLightConeInner != -1) GL20.glUniform1fv(uLightConeInner, selInner);
            if (uLightConeOuter != -1) GL20.glUniform1fv(uLightConeOuter, selOuter);
            if (uLightRange != -1) GL20.glUniform1fv(uLightRange, selRange);
            if (uLightIntensity != -1) GL20.glUniform1fv(uLightIntensity, selIntensity);
            if (uLightIsLocal != -1) GL20.glUniform1fv(uLightIsLocal, selIsLocal);
            if (uLightInWater != -1) GL20.glUniform1fv(uLightInWater, selInWater);

            GlStateManager._glBindVertexArray(emptyVao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

            // --- PASS 2: Additive composite onto main framebuffer ---
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GlStateManager._viewport(viewportBuf[0], viewportBuf[1], viewportBuf[2], viewportBuf[3]);

            GlStateManager._enableBlend();
            GlStateManager._blendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);

            GlStateManager._glUseProgram(compositeProg);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(colorTexId);
            if (uVolTex != -1) GL20.glUniform1i(uVolTex, 0);

            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            // Restore 100% of OpenGL + Blaze3D GlStateManager state
            GlStateManager._glBindVertexArray(prevVao);
            GlStateManager._glUseProgram(prevProg);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GlStateManager._viewport(viewportBuf[0], viewportBuf[1], viewportBuf[2], viewportBuf[3]);
            GlStateManager._activeTexture(GL13.GL_TEXTURE1);
            GlStateManager._bindTexture(prevTex1);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(prevTex0);
            GlStateManager._activeTexture(prevActiveTex);
            if (prevBlend) GlStateManager._enableBlend();
            else GlStateManager._disableBlend();
            GlStateManager._blendFuncSeparate(prevBlendSrcRgb, prevBlendDstRgb, prevBlendSrcAlpha, prevBlendDstAlpha);
            if (prevDepthTest) GlStateManager._enableDepthTest();
            else GlStateManager._disableDepthTest();
            GlStateManager._depthMask(prevDepthMask);
            if (prevCull) GlStateManager._enableCull();
            else GlStateManager._disableCull();
        }
    }

    /**
     * Releases all GPU resources (FBO, textures, shaders, VAO). Called on resource reload.
     */
    public static void clearCache() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(VolumetricBeamRenderer::clearCache);
            return;
        }
        if (fboId != 0) {
            GL30.glDeleteFramebuffers(fboId);
            fboId = 0;
        }
        if (colorTexId != 0) {
            GL11.glDeleteTextures(colorTexId);
            colorTexId = 0;
        }
        fboW = 0;
        fboH = 0;
        if (raymarchProg != 0) {
            GL20.glDeleteProgram(raymarchProg);
            raymarchProg = 0;
        }
        if (compositeProg != 0) {
            GL20.glDeleteProgram(compositeProg);
            compositeProg = 0;
        }
        if (emptyVao != 0) {
            GL30.glDeleteVertexArrays(emptyVao);
            emptyVao = 0;
        }
        initFailed = false;
    }

    private static int selectClosestLights() {
        int total = Math.min(FlashlightUniforms.getActiveCount(), FlashlightUniforms.GLSL_MAX);
        if (total <= 0) return 0;

        int count = 0;
        for (int i = 0; i < total; i++) {
            if (FlashlightUniforms.intensityArray[i] <= 0.005f) continue;
            int o = i * 3;
            float cr = FlashlightUniforms.colArray[o];
            float cg = FlashlightUniforms.colArray[o + 1];
            float cb = FlashlightUniforms.colArray[o + 2];
            if (cr <= 0.01f && cg <= 0.01f && cb <= 0.01f) continue;

            float px = FlashlightUniforms.posArray[o];
            float py = FlashlightUniforms.posArray[o + 1];
            float pz = FlashlightUniforms.posArray[o + 2];
            float distSq = px * px + py * py + pz * pz;

            if (count < MAX_VOL_LIGHTS) {
                selectedIdx[count] = i;
                selectedDistSq[count] = distSq;
                count++;
            } else {
                int farthest = 0;
                for (int k = 1; k < MAX_VOL_LIGHTS; k++) {
                    if (selectedDistSq[k] > selectedDistSq[farthest]) farthest = k;
                }
                if (distSq < selectedDistSq[farthest]) {
                    selectedIdx[farthest] = i;
                    selectedDistSq[farthest] = distSq;
                }
            }
        }

        for (int k = 0; k < count; k++) {
            int src = selectedIdx[k];
            int so = src * 3;
            int ko = k * 3;
            selPos[ko] = FlashlightUniforms.posArray[so];
            selPos[ko + 1] = FlashlightUniforms.posArray[so + 1];
            selPos[ko + 2] = FlashlightUniforms.posArray[so + 2];

            selDir[ko] = FlashlightUniforms.dirArray[so];
            selDir[ko + 1] = FlashlightUniforms.dirArray[so + 1];
            selDir[ko + 2] = FlashlightUniforms.dirArray[so + 2];

            selUp[ko] = FlashlightUniforms.upArray[so];
            selUp[ko + 1] = FlashlightUniforms.upArray[so + 1];
            selUp[ko + 2] = FlashlightUniforms.upArray[so + 2];

            selRight[ko] = FlashlightUniforms.rightArray[so];
            selRight[ko + 1] = FlashlightUniforms.rightArray[so + 1];
            selRight[ko + 2] = FlashlightUniforms.rightArray[so + 2];

            selCol[ko] = FlashlightUniforms.colArray[so];
            selCol[ko + 1] = FlashlightUniforms.colArray[so + 1];
            selCol[ko + 2] = FlashlightUniforms.colArray[so + 2];

            float inner = FlashlightUniforms.coneInnerArray[src];
            selInner[k] = inner;
            selOuter[k] = FlashlightUniforms.coneOuterArray[src];
            float physRange = (inner > 0.90f) ? 32.0f : ((inner > 0.50f) ? 16.0f : 8.0f);
            float r0 = FlashlightUniforms.rangeArray[src];
            selRange[k] = (r0 > 0.5f && r0 < physRange) ? r0 : physRange;
            selIntensity[k] = FlashlightUniforms.intensityArray[src];
            selIsLocal[k] = FlashlightUniforms.isLocalArray[src];
            selInWater[k] = FlashlightUniforms.inWaterArray[src];
        }
        return count;
    }

    private static int resolveNoiseTextureId(Minecraft mc) {
        try {
            if (mc.getTextureManager() == null) return 0;
            AbstractTexture tex = mc.getTextureManager().getTexture(NOISE_TEXTURE);
            return (tex != null) ? tex.getId() : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static boolean ensureInitialized() {
        if (raymarchProg != 0 && compositeProg != 0 && emptyVao != 0) return true;
        if (initFailed) return false;

        try {
            raymarchProg = compileProgram(FULLSCREEN_VERT, RAYMARCH_FRAG, "volumetric_raymarch");
            compositeProg = compileProgram(FULLSCREEN_VERT, COMPOSITE_FRAG, "volumetric_composite");
            if (raymarchProg == 0 || compositeProg == 0) {
                clearCache();
                initFailed = true;
                return false;
            }

            emptyVao = GL30.glGenVertexArrays();

            uDepthTex = GL20.glGetUniformLocation(raymarchProg, "u_DepthTex");
            uNoiseTex = GL20.glGetUniformLocation(raymarchProg, "u_NoiseTex");
            uCookieTex = GL20.glGetUniformLocation(raymarchProg, "u_VGFlashlightCookie");
            uHasCookie = GL20.glGetUniformLocation(raymarchProg, "u_VGHasCookie");
            uShadowAtlas = GL20.glGetUniformLocation(raymarchProg, "u_VGShadowAtlas");
            uShadowCount = GL20.glGetUniformLocation(raymarchProg, "u_VGShadowCount");
            uShadowLightIdx = GL20.glGetUniformLocation(raymarchProg, "u_VGShadowLightIdx");
            uShadowVP = GL20.glGetUniformLocation(raymarchProg, "u_VGShadowVP");
            uLightOrigIdx = GL20.glGetUniformLocation(raymarchProg, "u_LightOrigIdx");
            uInvProj = GL20.glGetUniformLocation(raymarchProg, "u_InvProj");
            uInvViewRot = GL20.glGetUniformLocation(raymarchProg, "u_InvViewRot");
            uNoiseOffset = GL20.glGetUniformLocation(raymarchProg, "u_NoiseOffset");
            uDensity = GL20.glGetUniformLocation(raymarchProg, "u_Density");
            uUnderwater = GL20.glGetUniformLocation(raymarchProg, "u_Underwater");
            uLightCount = GL20.glGetUniformLocation(raymarchProg, "u_LightCount");
            uLightPos = GL20.glGetUniformLocation(raymarchProg, "u_LightPos");
            uLightDir = GL20.glGetUniformLocation(raymarchProg, "u_LightDir");
            uLightUp = GL20.glGetUniformLocation(raymarchProg, "u_LightUp");
            uLightRight = GL20.glGetUniformLocation(raymarchProg, "u_LightRight");
            uLightColor = GL20.glGetUniformLocation(raymarchProg, "u_LightColor");
            uLightConeInner = GL20.glGetUniformLocation(raymarchProg, "u_LightConeInner");
            uLightConeOuter = GL20.glGetUniformLocation(raymarchProg, "u_LightConeOuter");
            uLightRange = GL20.glGetUniformLocation(raymarchProg, "u_LightRange");
            uLightIntensity = GL20.glGetUniformLocation(raymarchProg, "u_LightIntensity");
            uLightIsLocal = GL20.glGetUniformLocation(raymarchProg, "u_LightIsLocal");
            uLightInWater = GL20.glGetUniformLocation(raymarchProg, "u_LightInWater");

            uVolTex = GL20.glGetUniformLocation(compositeProg, "u_VolTex");
            Vision_goggles.LOGGER.info("[Vision Goggles] VolumetricBeamRenderer initialized successfully.");
            return true;
        } catch (Throwable t) {
            Vision_goggles.LOGGER.error("[Vision Goggles] Failed to initialize VolumetricBeamRenderer", t);
            clearCache();
            initFailed = true;
            return false;
        }
    }

    private static boolean ensureFbo(int w, int h) {
        if (fboId != 0 && colorTexId != 0 && fboW == w && fboH == h) return true;

        int prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            if (fboId == 0) {
                fboId = GL30.glGenFramebuffers();
            }
            if (colorTexId == 0) {
                colorTexId = GL11.glGenTextures();
            }

            GL11.glBindTexture(GL11.GL_TEXTURE_2D, colorTexId);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, w, h, 0, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colorTexId, 0);

            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                // Fallback to RGBA8 if RGBA16F is unsupported on this driver
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
                if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                    Vision_goggles.LOGGER.error("[Vision Goggles] VolumetricBeamRenderer FBO incomplete: 0x{}", Integer.toHexString(status));
                    return false;
                }
            }

            fboW = w;
            fboH = h;
            return true;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
        }
    }

    private static int compileProgram(String vertSrc, String fragSrc, String label) {
        int vs = compileShader(GL20.GL_VERTEX_SHADER, vertSrc, label + ".vsh");
        if (vs == 0) return 0;
        int fs = compileShader(GL20.GL_FRAGMENT_SHADER, fragSrc, label + ".fsh");
        if (fs == 0) {
            GL20.glDeleteShader(vs);
            return 0;
        }
        int prog = GL20.glCreateProgram();
        GL20.glAttachShader(prog, vs);
        GL20.glAttachShader(prog, fs);
        GL20.glLinkProgram(prog);
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
        if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            Vision_goggles.LOGGER.error("[Vision Goggles] Shader link failed ({}): {}", label, GL20.glGetProgramInfoLog(prog));
            GL20.glDeleteProgram(prog);
            return 0;
        }
        return prog;
    }

    private static int compileShader(int type, String src, String label) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, src);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            Vision_goggles.LOGGER.error("[Vision Goggles] Shader compile failed ({}): {}", label, GL20.glGetShaderInfoLog(shader));
            GL20.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }
}
