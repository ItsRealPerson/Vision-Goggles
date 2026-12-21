package dev.itsrealperson.vision_core.client.lighting;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.api.ClientSuppression;
import dev.itsrealperson.vision_core.api.VisionCoreClientAPI;
import dev.itsrealperson.vision_core.client.IrisCompat;
import dev.itsrealperson.vision_core.client.cctv.CoreFeedManager;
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
 * Half-resolution screen-space volumetric flashlight beam renderer.
 *
 * <p>Reads spotlight parameters and per-light {@code mat4 lightVP} directly from the
 * {@code 10 x N} RGBA32F light-data texture ({@code GL_TEXTURE14}) and samples the 4x4
 * shadow atlas ({@code GL_TEXTURE13}, up to 16 shadowed lights) for volumetric god rays.
 * Supports dynamic FPS-driven {@code u_VGVolMaxLights} (up to 24) and {@code u_VGVolSteps}
 * (8..16) without shader recompilation.</p>
 */
public final class VolumetricBeamRenderer {

    public static final int MAX_VOL_LIGHTS = FlashlightVisibility.MAX_VOLUMETRIC_LIGHTS; // 24
    private static final ResourceLocation NOISE_TEXTURE =
            new ResourceLocation("vision_core", "textures/effect/noise.png");

    private static final int DEPTH_TEX_UNIT = 0;
    private static final int NOISE_TEX_UNIT = 1;
    private static final int COOKIE_TEX_UNIT = FlashlightUniforms.COOKIE_TEX_UNIT;       // 12
    private static final int SHADOW_TEX_UNIT = VisionShadowMapRenderer.SHADOW_TEX_UNIT;  // 13
    private static final int LIGHT_DATA_TEX_UNIT = FlashlightUniforms.LIGHT_DATA_TEX_UNIT; // 14

    // Fullscreen triangle vertex shader (no VBO needed, #version 150 core-compatible)
    private static final String FULLSCREEN_VERT =
            "#version 150\n" +
            "out vec2 v_Uv;\n" +
            "void main() {\n" +
            "    vec2 pos = vec2((gl_VertexID == 1) ? 3.0 : -1.0, (gl_VertexID == 2) ? 3.0 : -1.0);\n" +
            "    v_Uv = pos * 0.5 + 0.5;\n" +
            "    gl_Position = vec4(pos, 0.0, 1.0);\n" +
            "}\n";

    // Half-res raymarch fragment shader reading 10xN RGBA32F u_VGLightData + 4x4 shadow atlas
    private static final String RAYMARCH_FRAG =
            "#version 150\n" +
            "in vec2 v_Uv;\n" +
            "out vec4 fragColor;\n" +
            "\n" +
            "uniform sampler2D u_DepthTex;\n" +
            "uniform sampler2D u_NoiseTex;\n" +
            "uniform sampler2D u_VGLightData;\n" +
            "uniform int       u_VGLightCount;\n" +
            "uniform int       u_VGVolMaxLights;\n" +
            "uniform int       u_VGVolSteps;\n" +
            "uniform sampler2D u_VGFlashlightCookie;\n" +
            "uniform int       u_VGHasCookie;\n" +
            "uniform sampler2DShadow u_VGShadowAtlas;\n" +
            "uniform int       u_VGShadowCount;\n" +
            "\n" +
            "uniform mat4  u_InvProj;\n" +
            "uniform mat3  u_InvViewRot;\n" +
            "uniform vec2  u_NoiseOffset;\n" +
            "uniform float u_Density;\n" +
            "uniform int   u_Underwater;\n" +
            "\n" +
            "float hgPhase(float cosTheta, float g) {\n" +
            "    float g2 = g * g;\n" +
            "    float denom = max(0.001, 1.0 + g2 - 2.0 * g * cosTheta);\n" +
            "    return (1.0 - g2) / (4.0 * 3.14159265 * pow(denom, 1.5));\n" +
            "}\n" +
            "\n" +
            "float sampleVolShadow(int lightIdx, int tile, vec3 samplePos) {\n" +
            "    if (u_VGShadowCount <= 0 || tile < 0 || tile >= 16) return 1.0;\n" +
            "    mat4 lightVP = mat4(\n" +
            "        texelFetch(u_VGLightData, ivec2(6, lightIdx), 0),\n" +
            "        texelFetch(u_VGLightData, ivec2(7, lightIdx), 0),\n" +
            "        texelFetch(u_VGLightData, ivec2(8, lightIdx), 0),\n" +
            "        texelFetch(u_VGLightData, ivec2(9, lightIdx), 0)\n" +
            "    );\n" +
            "    vec4 clip = lightVP * vec4(samplePos, 1.0);\n" +
            "    if (clip.w <= 0.001) return 1.0;\n" +
            "    vec3 proj = (clip.xyz / clip.w) * 0.5 + 0.5;\n" +
            "    if (proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0 || proj.z < 0.0 || proj.z > 1.0) return 1.0;\n" +
            "    int col = tile & 3;\n" +
            "    int row = tile >> 2;\n" +
            "    float sampleZ = min(proj.z, 0.9999);\n" +
            "    vec2 atlasUv = clamp(proj.xy, 0.002, 0.998) * 0.25 + vec2(float(col), float(row)) * 0.25;\n" +
            "    return texture(u_VGShadowAtlas, vec3(atlasUv, sampleZ - 0.0015));\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    int lightLimit = min(u_VGLightCount, clamp(u_VGVolMaxLights, 0, 24));\n" +
            "    if (lightLimit <= 0 || u_Density <= 0.0001) {\n" +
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
            "    int steps = clamp(u_VGVolSteps, 8, 16);\n" +
            "    vec3 rayDir = normalize(u_InvViewRot * normalize(viewPos.xyz));\n" +
            "    float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));\n" +
            "    float stepOffset = ign;\n" +
            "    float stepSize = maxDist / float(steps);\n" +
            "\n" +
            "    vec3 accum = vec3(0.0);\n" +
            "    float g = (u_Underwater > 0) ? 0.55 : 0.42;\n" +
            "\n" +
            "    for (int s = 0; s < steps; s++) {\n" +
            "        float t = (float(s) + stepOffset) * stepSize;\n" +
            "        vec3 samplePos = rayDir * t;\n" +
            "\n" +
            "        for (int i = 0; i < lightLimit; i++) {\n" +
            "            vec4 d0 = texelFetch(u_VGLightData, ivec2(0, i), 0);\n" +
            "            vec4 d1 = texelFetch(u_VGLightData, ivec2(1, i), 0);\n" +
            "            vec3 toPoint = samplePos - d0.xyz;\n" +
            "            float depthAlongAxis = dot(toPoint, d1.xyz);\n" +
            "            float physRange = d0.w;\n" +
            "            if (depthAlongAxis <= 0.15 || depthAlongAxis >= physRange) continue;\n" +
            "\n" +
            "            float dist = length(toPoint);\n" +
            "            if (dist < 0.15) continue;\n" +
            "            vec3 lDir = toPoint / dist;\n" +
            "            float spotEffect = dot(lDir, d1.xyz);\n" +
            "            float cosOuter = d1.w;\n" +
            "            if (spotEffect <= cosOuter) continue;\n" +
            "\n" +
            "            vec4 d4 = texelFetch(u_VGLightData, ivec2(4, i), 0);\n" +
            "            float intensity = d4.w;\n" +
            "            if (intensity <= 0.005) continue;\n" +
            "            vec3 col = d4.rgb;\n" +
            "            if (col.r <= 0.01 && col.g <= 0.01 && col.b <= 0.01) continue;\n" +
            "\n" +
            "            vec4 d2 = texelFetch(u_VGLightData, ivec2(2, i), 0);\n" +
            "            vec4 d3 = texelFetch(u_VGLightData, ivec2(3, i), 0);\n" +
            "            vec4 d5 = texelFetch(u_VGLightData, ivec2(5, i), 0);\n" +
            "\n" +
            "            float rCenter = d3.w;\n" +
            "            int shadowTile = int(floor(d5.x + 0.5));\n" +
            "            bool hasShadow = (u_VGShadowCount > 0 && shadowTile >= 0 && shadowTile < 16);\n" +
            "            float range = (!hasShadow && rCenter > 0.5 && rCenter < physRange) ? rCenter : physRange;\n" +
            "            if (depthAlongAxis >= range) continue;\n" +
            "\n" +
            "            float cosInner = d2.w;\n" +
            "            float coneFade = smoothstep(cosOuter, cosInner, spotEffect);\n" +
            "            float falloff = coneFade * coneFade * (3.0 - 2.0 * coneFade);\n" +
            "            if (u_VGHasCookie > 0) {\n" +
            "                float tanOuter = d5.z;\n" +
            "                float coneRadius = max(depthAlongAxis * tanOuter, 0.001);\n" +
            "                vec2 cookieUv = vec2(dot(toPoint, d2.xyz), dot(toPoint, d3.xyz)) / coneRadius * 0.5 + 0.5;\n" +
            "                falloff *= texture(u_VGFlashlightCookie, cookieUv).r;\n" +
            "            }\n" +
            "\n" +
            "            float shadow = sampleVolShadow(i, shadowTile, samplePos);\n" +
            "            if (shadow <= 0.001) continue;\n" +
            "\n" +
            "            bool isLocal = (int(d5.w + 0.5) & 1) != 0;\n" +
            "            bool inWater = (d5.y > 0.5);\n" +
            "            float nearFade = isLocal ? smoothstep(1.2, 4.0, t) : smoothstep(0.3, 1.5, t);\n" +
            "            float localScale = isLocal ? 0.32 : 1.0;\n" +
            "            float rangeFade = 1.0 - smoothstep(range * 0.65, range, depthAlongAxis);\n" +
            "            float atten = 1.0 / (1.0 + 0.14 * dist + 0.035 * dist * dist);\n" +
            "            float phase = 0.45 + 1.4 * hgPhase(dot(rayDir, lDir), g);\n" +
            "\n" +
            "            float waterBoost = inWater ? 2.1 : 1.0;\n" +
            "            vec3 waterTint = inWater ? vec3(0.62, 0.92, 1.08) : vec3(1.0);\n" +
            "            accum += (col * waterTint) * (intensity * localScale * waterBoost * falloff * nearFade * rangeFade * atten * phase * shadow) * stepSize;\n" +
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
    private static int uLightData = -1;
    private static int uLightCount = -1;
    private static int uVolMaxLights = -1;
    private static int uVolSteps = -1;
    private static int uCookieTex = -1;
    private static int uHasCookie = -1;
    private static int uShadowAtlas = -1;
    private static int uShadowCount = -1;
    private static int uInvProj = -1;
    private static int uInvViewRot = -1;
    private static int uNoiseOffset = -1;
    private static int uDensity = -1;
    private static int uUnderwater = -1;
    private static int uVolTex = -1;

    // Reusable scratch buffers (zero per-frame allocations)
    private static final Matrix4f scratchInvProj = new Matrix4f();
    private static final Matrix3f scratchInvViewRot = new Matrix3f();
    private static final float[] invProjBuf = new float[16];
    private static final float[] invViewRotBuf = new float[9];
    private static final int[] viewportBuf = new int[4];

    private VolumetricBeamRenderer() {}

    static String getRaymarchFragSourceForTest() {
        return RAYMARCH_FRAG;
    }

    /**
     * Renders the half-resolution volumetric flashlight beams and additively composites them
     * onto Minecraft's main framebuffer. Must be called on the render thread after world geometry
     * finishes rendering and before hand/HUD rendering.
     */
    public static void render(Camera camera, float partialTick, Matrix4f projectionMatrix) {
        if (CoreFeedManager.isRenderingFeed) return;
        if (initFailed || camera == null || projectionMatrix == null) return;
        if (!RenderSystem.isOnRenderThread()) return;

        // Mandatory safety guards
        if (VisionCoreClientAPI.isFlashlightRenderingSuppressed()) return;
        int activeLights = FlashlightUniforms.getActiveCount();
        if (activeLights <= 0) return;
        if (IrisCompat.isShaderPackInUse()) return;
        if (ClientSuppression.isActive(ClientSuppression.Layer.VISION_RENDER)) return;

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
            if (!FlashlightUniforms.bindLightDataTexture()) {
                return;
            }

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

            // Light data RGBA32F texture on unit 14 + dynamic FPS budgets
            if (uLightData != -1) GL20.glUniform1i(uLightData, LIGHT_DATA_TEX_UNIT);
            if (uLightCount != -1) GL20.glUniform1i(uLightCount, activeLights);
            int volMaxLights = Math.max(0, Math.min(MAX_VOL_LIGHTS, FlashlightVisibility.maxVolumetricLights));
            int volSteps = Math.max(FlashlightVisibility.MIN_VOLUMETRIC_STEPS,
                    Math.min(FlashlightVisibility.MAX_VOLUMETRIC_STEPS, FlashlightVisibility.volumetricSteps));
            if (uVolMaxLights != -1) GL20.glUniform1i(uVolMaxLights, volMaxLights);
            if (uVolSteps != -1) GL20.glUniform1i(uVolSteps, volSteps);

            // Bind optical cookie texture on unit 12
            boolean hasCookie = FlashlightUniforms.bindCookieTexture();
            if (uCookieTex != -1) GL20.glUniform1i(uCookieTex, COOKIE_TEX_UNIT);
            if (uHasCookie != -1) GL20.glUniform1i(uHasCookie, hasCookie ? 1 : 0);

            // Bind 4x4 shadow atlas on unit 13 for volumetric god rays
            boolean hasShadow = VisionShadowMapRenderer.INSTANCE.bindShadowAtlas();
            if (uShadowAtlas != -1) GL20.glUniform1i(uShadowAtlas, SHADOW_TEX_UNIT);
            if (uShadowCount != -1) GL20.glUniform1i(uShadowCount, hasShadow ? VisionShadowMapRenderer.INSTANCE.shadowCount : 0);

            // Upload camera & environment uniforms
            if (uInvProj != -1) GL20.glUniformMatrix4fv(uInvProj, false, invProjBuf);
            if (uInvViewRot != -1) GL20.glUniformMatrix3fv(uInvViewRot, false, invViewRotBuf);
            float frameHash = (float) ((level.getGameTime() & 255L) * 0.61803398875);
            if (uNoiseOffset != -1) GL20.glUniform2f(uNoiseOffset, frameHash, frameHash * 1.37f);
            if (uDensity != -1) GL20.glUniform1f(uDensity, density);
            if (uUnderwater != -1) GL20.glUniform1i(uUnderwater, underwater ? 1 : 0);

            GlStateManager._glBindVertexArray(emptyVao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

            // --- PASS 2: Additive composite onto main framebuffer ---
            if (prevDrawFbo == prevReadFbo) {
                GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevDrawFbo);
            } else {
                GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            }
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
            if (prevDrawFbo == prevReadFbo) {
                GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevDrawFbo);
            } else {
                GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            }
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
            uLightData = GL20.glGetUniformLocation(raymarchProg, "u_VGLightData");
            uLightCount = GL20.glGetUniformLocation(raymarchProg, "u_VGLightCount");
            uVolMaxLights = GL20.glGetUniformLocation(raymarchProg, "u_VGVolMaxLights");
            uVolSteps = GL20.glGetUniformLocation(raymarchProg, "u_VGVolSteps");
            uCookieTex = GL20.glGetUniformLocation(raymarchProg, "u_VGFlashlightCookie");
            uHasCookie = GL20.glGetUniformLocation(raymarchProg, "u_VGHasCookie");
            uShadowAtlas = GL20.glGetUniformLocation(raymarchProg, "u_VGShadowAtlas");
            uShadowCount = GL20.glGetUniformLocation(raymarchProg, "u_VGShadowCount");
            uInvProj = GL20.glGetUniformLocation(raymarchProg, "u_InvProj");
            uInvViewRot = GL20.glGetUniformLocation(raymarchProg, "u_InvViewRot");
            uNoiseOffset = GL20.glGetUniformLocation(raymarchProg, "u_NoiseOffset");
            uDensity = GL20.glGetUniformLocation(raymarchProg, "u_Density");
            uUnderwater = GL20.glGetUniformLocation(raymarchProg, "u_Underwater");

            uVolTex = GL20.glGetUniformLocation(compositeProg, "u_VolTex");
            VisionCore.LOGGER.info("[Vision Goggles] VolumetricBeamRenderer initialized successfully.");
            return true;
        } catch (Throwable t) {
            VisionCore.LOGGER.error("[Vision Goggles] Failed to initialize VolumetricBeamRenderer", t);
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

            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colorTexId, 0);

            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                // Fallback to RGBA8 if RGBA16F is unsupported on this driver
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
                if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                    VisionCore.LOGGER.error("[Vision Goggles] VolumetricBeamRenderer FBO incomplete: 0x{}", Integer.toHexString(status));
                    return false;
                }
            }

            fboW = w;
            fboH = h;
            return true;
        } finally {
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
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
            VisionCore.LOGGER.error("[Vision Goggles] Shader link failed ({}): {}", label, GL20.glGetProgramInfoLog(prog));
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
            VisionCore.LOGGER.error("[Vision Goggles] Shader compile failed ({}): {}", label, GL20.glGetShaderInfoLog(shader));
            GL20.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }
}
