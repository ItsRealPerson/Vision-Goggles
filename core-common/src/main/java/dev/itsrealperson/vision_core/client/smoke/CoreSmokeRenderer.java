package dev.itsrealperson.vision_core.client.smoke;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.itsrealperson.vision_core.VisionCore;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Standalone CS2-style 3D volumetric smoke cloud renderer for Vision Core.
 *
 * <p>Renders world-anchored {@link CoreSmokeSimulator.SmokePuff} volumes emitted via
 * {@link dev.itsrealperson.vision_core.api.VisionCoreClientAPI#emitSmokePuffs}:</p>
 * <ul>
 *     <li>Procedural 64×64 radial smoke texture with 100% opaque core ({@code alpha = 255} up to
 *     {@code r <= 0.56}) preventing horizon/sky bleed in both normal and Thermal vision.</li>
 *     <li>Single 4-vertex quad per puff using {@link GameRenderer#getParticleShader()} +
 *     {@link DefaultVertexFormat#PARTICLE} + real Minecraft Lightmap ({@code turnOnLightLayer} /
 *     {@code turnOffLightLayer}), fully compatible with True Darkness and dynamic flashlights.</li>
 *     <li>Reusable flat {@link RenderPuff} pool, strict back-to-front sorting, and anti-warping
 *     {@link #computeViewSpaceBillboardBasis} view-space billboards.</li>
 * </ul>
 */
@Environment(EnvType.CLIENT)
public final class CoreSmokeRenderer {

    private static final double MAX_RENDER_DIST_SQ = 112.0 * 112.0;
    private static final int SMOKE_TEX_SIZE = 64;
    private static final ResourceLocation SMOKE_TEX_ID =
            new ResourceLocation(VisionCore.MOD_ID, "dynamic/smoke_puff_radial");

    private static final Matrix4f IDENTITY_MAT = new Matrix4f();
    private static final Comparator<RenderPuff> BACK_TO_FRONT =
            (a, b) -> Float.compare(b.distSq, a.distSq);

    private static final CoreSmokeSimulator SIMULATOR = new CoreSmokeSimulator();
    private static Level lastLevel = null;

    private static DynamicTexture smokeTexture = null;
    private static boolean smokeTextureRegistered = false;

    private static RenderPuff[] renderPool = allocateRenderPool(CoreSmokeSimulator.MAX_TOTAL_PUFFS);
    private static final Matrix4f SCRATCH_VIEW_MAT = new Matrix4f();
    private static final Vector3f SCRATCH_VIEW_POS = new Vector3f();
    private static final Vector3f SCRATCH_RIGHT = new Vector3f();
    private static final Vector3f SCRATCH_UP = new Vector3f();
    private static final BlockPos.MutableBlockPos SCRATCH_LIGHT_POS = new BlockPos.MutableBlockPos();

    private static final class RenderPuff {
        CoreSmokeSimulator.SmokePuff puff;
        float vx;
        float vy;
        float vz;
        float distSq;
        float radius;
        float alpha;

        void set(CoreSmokeSimulator.SmokePuff puff, float vx, float vy, float vz,
                 float distSq, float radius, float alpha) {
            this.puff = puff;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.distSq = distSq;
            this.radius = radius;
            this.alpha = alpha;
        }
    }

    private CoreSmokeRenderer() {
    }

    private static RenderPuff[] allocateRenderPool(int size) {
        RenderPuff[] pool = new RenderPuff[size];
        for (int i = 0; i < size; i++) {
            pool[i] = new RenderPuff();
        }
        return pool;
    }

    private static void ensurePoolCapacity(int required) {
        if (required <= renderPool.length) {
            return;
        }
        int newCap = Math.max(required, renderPool.length * 2);
        int oldLen = renderPool.length;
        renderPool = Arrays.copyOf(renderPool, newCap);
        for (int i = oldLen; i < newCap; i++) {
            renderPool[i] = new RenderPuff();
        }
    }

    private static ResourceLocation ensureSmokeTexture(Minecraft mc) {
        if (smokeTextureRegistered && smokeTexture != null) {
            return SMOKE_TEX_ID;
        }
        NativeImage image = generateRadialSmokeImage(SMOKE_TEX_SIZE);
        DynamicTexture tex = new DynamicTexture(image);
        tex.setFilter(true, false);
        mc.getTextureManager().register(SMOKE_TEX_ID, tex);
        smokeTexture = tex;
        smokeTextureRegistered = true;
        return SMOKE_TEX_ID;
    }

    /**
     * Releases the procedural radial smoke {@link DynamicTexture} on resource reload or shutdown.
     */
    public static void releaseSmokeTexture() {
        if (smokeTexture != null) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getTextureManager() != null && smokeTextureRegistered) {
                mc.getTextureManager().release(SMOKE_TEX_ID);
            }
            smokeTexture.close();
            smokeTexture = null;
        }
        smokeTextureRegistered = false;
    }

    private static NativeImage generateRadialSmokeImage(int size) {
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, size, size, false);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (x == 0 || y == 0 || x == size - 1 || y == size - 1) {
                    image.setPixelRGBA(x, y, 0);
                    continue;
                }
                float u = (x + 0.5f) / (float) size;
                float v = (y + 0.5f) / (float) size;
                image.setPixelRGBA(x, y, sampleRadialSmokePixelAbgr(u, v));
            }
        }
        return image;
    }

    /**
     * Computes a deterministic ABGR pixel for the procedural radial smoke puff texture at UV {@code (u, v)}:
     * 100% opaque core ({@code alpha = 255}) up to {@code r <= 0.56} with smooth feathered falloff
     * and subtle 2-octave organic billow grain.
     */
    public static int sampleRadialSmokePixelAbgr(float u, float v) {
        float dx = (u - 0.5f) * 2.0f;
        float dy = (v - 0.5f) * 2.0f;
        float r = (float) Math.sqrt(dx * dx + dy * dy);
        if (r >= 1.0f) {
            return 0;
        }

        float n1 = valueNoise2D(u * 5.0f, v * 5.0f);
        float n2 = valueNoise2D(u * 10.0f + 13.7f, v * 10.0f + 7.3f);
        float noise = 0.65f * n1 + 0.35f * n2;

        // Keep r <= 0.56 strictly unwarped and 100% opaque (a = 255) so background horizon never bleeds through
        float edgeMask = smoothstep(0.56f, 0.96f, r);
        float rWarped = r + (noise - 0.5f) * 0.14f * edgeMask;

        float t = smoothstep(0.56f, 0.98f, rWarped);
        float alpha = (1.0f - t) * (1.0f - 0.15f * t);
        if (alpha <= 0.002f) {
            return 0;
        }

        float topShade = 1.0f - 0.05f * Mth.clamp(dy, -1.0f, 1.0f);
        float grain = (noise - 0.5f) * 0.07f;
        float lum = Mth.clamp(0.96f * topShade + grain, 0.86f, 1.0f);

        int a = Mth.clamp(Math.round(alpha * 255.0f), 0, 255);
        int c = Mth.clamp(Math.round(lum * 255.0f), 0, 255);
        return (a << 24) | (c << 16) | (c << 8) | c;
    }

    private static float valueNoise2D(float x, float y) {
        int xi = Mth.floor(x);
        int yi = Mth.floor(y);
        float xf = x - xi;
        float yf = y - yi;
        float u = xf * xf * (3.0f - 2.0f * xf);
        float v = yf * yf * (3.0f - 2.0f * yf);

        float n00 = hash2D(xi, yi);
        float n10 = hash2D(xi + 1, yi);
        float n01 = hash2D(xi, yi + 1);
        float n11 = hash2D(xi + 1, yi + 1);

        float nx0 = n00 + (n10 - n00) * u;
        float nx1 = n01 + (n11 - n01) * u;
        return nx0 + (nx1 - nx0) * v;
    }

    private static float hash2D(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= (h >>> 16);
        return (h & 0x7FFFFFFF) / (float) 0x7FFFFFFF;
    }

    /**
     * Emits world-anchored volumetric smoke puffs from a generic source using the active client level
     * for solid-block wall clipping.
     */
    public static void emitSmokePuffs(int sourceId, double x, double y, double z,
                                      boolean restingOnGround, float cloudScale,
                                      float r, float g, float b) {
        Minecraft mc = Minecraft.getInstance();
        CoreSmokeSimulator.SolidBlockTester solidTester = buildSolidTester(mc != null ? mc.level : null);
        SIMULATOR.emitSmokePuffs(sourceId, x, y, z, restingOnGround, cloudScale, r, g, b, solidTester);
    }

    /**
     * Emits world-anchored volumetric smoke puffs from a timed smoke source (e.g., smoke grenade)
     * with explicit age/max-duration tapering.
     */
    public static void emitSmokePuffs(int sourceId, double x, double y, double z,
                                      boolean restingOnGround, int smokeAge, int maxSmokeTicks,
                                      float cloudScale, float r, float g, float b) {
        Minecraft mc = Minecraft.getInstance();
        CoreSmokeSimulator.SolidBlockTester solidTester = buildSolidTester(mc != null ? mc.level : null);
        SIMULATOR.emitSmokePuffs(sourceId, x, y, z, restingOnGround, smokeAge, maxSmokeTicks,
                cloudScale, r, g, b, solidTester);
    }

    public static boolean isOccludedBySmoke(Vec3 from, Vec3 to) {
        return SIMULATOR.isOccludedBySmoke(from, to);
    }

    public static float getSmokeImmersionAlpha(Vec3 eyePos) {
        return SIMULATOR.getSmokeImmersionAlpha(eyePos);
    }

    public static List<CoreSmokeSimulator.SmokePuff> getActivePuffs() {
        return SIMULATOR.getPuffs();
    }

    /**
     * Advances world-anchored smoke puffs and refreshes cached per-puff packed light values every 5 ticks.
     * Automatically clears state on disconnect or dimension change.
     */
    public static void tick(Minecraft mc) {
        if (mc == null || mc.level == null || mc.player == null) {
            if (lastLevel != null || SIMULATOR.getPuffCount() > 0) {
                SIMULATOR.clear();
                lastLevel = null;
            }
            return;
        }
        if (mc.level != lastLevel) {
            SIMULATOR.clear();
            lastLevel = mc.level;
        }
        if (mc.isPaused()) {
            return;
        }

        Level level = mc.level;
        CoreSmokeSimulator.SolidBlockTester solidTester = buildSolidTester(level);
        SIMULATOR.advancePuffs(solidTester);

        // Refresh cached block/sky light per puff only once every 5 ticks
        List<CoreSmokeSimulator.SmokePuff> allPuffs = SIMULATOR.getPuffs();
        BlockPos.MutableBlockPos mpos = SCRATCH_LIGHT_POS;
        for (int i = 0; i < allPuffs.size(); i++) {
            CoreSmokeSimulator.SmokePuff puff = allPuffs.get(i);
            if (puff.needsLightRefresh()) {
                mpos.set(Mth.floor(puff.x), Mth.floor(puff.y), Mth.floor(puff.z));
                puff.updateCachedLight(LevelRenderer.getLightColor(level, mpos));
            }
        }
    }

    private static CoreSmokeSimulator.SolidBlockTester buildSolidTester(Level level) {
        if (level == null) {
            return null;
        }
        BlockPos.MutableBlockPos mpos = SCRATCH_LIGHT_POS;
        return (bx, by, bz) -> {
            mpos.set(bx, by, bz);
            return level.getBlockState(mpos).isSolidRender(level, mpos);
        };
    }

    public static void clear() {
        SIMULATOR.clear();
        lastLevel = null;
    }

    /**
     * Builds the deterministic camera view rotation matrix matching Minecraft's
     * {@code GameRenderer.renderLevel} convention ({@code Rx(xRot) * Ry(yRot + 180°)}).
     * Transforms camera-relative world coordinates into right-handed OpenGL view space
     * ({@code +X} right, {@code +Y} up, {@code -Z} forward).
     */
    public static Matrix4f buildCameraViewMatrix(float xRotDeg, float yRotDeg) {
        return fillCameraViewMatrix(new Matrix4f(), xRotDeg, yRotDeg);
    }

    private static Matrix4f fillCameraViewMatrix(Matrix4f out, float xRotDeg, float yRotDeg) {
        float degToRad = (float) (Math.PI / 180.0);
        return out.rotationX(xRotDeg * degToRad)
                .rotateY((yRotDeg + 180.0f) * degToRad);
    }

    /**
     * Computes an orthonormal billboard basis ({@code outRight}, {@code outUp}) directly in view space,
     * perpendicular to the camera-to-puff view ray {@code normalize(-centerView)}, eliminating
     * perspective edge-warping and floor-clipping swim.
     */
    public static void computeViewSpaceBillboardBasis(Vector3f centerView, Vector3f outRight, Vector3f outUp) {
        float distSq = centerView.lengthSquared();
        if (distSq < 1.0e-6f) {
            outRight.set(1.0f, 0.0f, 0.0f);
            outUp.set(0.0f, 1.0f, 0.0f);
            return;
        }
        float invDist = 1.0f / (float) Math.sqrt(distSq);
        float nx = -centerView.x * invDist;
        float ny = -centerView.y * invDist;
        float nz = -centerView.z * invDist;

        if (Math.abs(ny) < 0.99f) {
            float rx = nz;
            float rz = -nx;
            float rInvLen = 1.0f / (float) Math.sqrt(rx * rx + rz * rz);
            outRight.set(rx * rInvLen, 0.0f, rz * rInvLen);
        } else {
            float ry = -nz;
            float rz = ny;
            float rInvLen = 1.0f / (float) Math.sqrt(ry * ry + rz * rz);
            outRight.set(0.0f, ry * rInvLen, rz * rInvLen);
        }

        outUp.set(
                ny * outRight.z - nz * outRight.y,
                nz * outRight.x - nx * outRight.z,
                nx * outRight.y - ny * outRight.x
        );
    }

    /**
     * Renders all active world-anchored 3D volumetric smoke puffs after entities, translucent blocks,
     * particles, clouds, and weather have drawn into the scene color+depth buffers.
     */
    public static void render(PoseStack poseStack, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.gameRenderer == null || mc.gameRenderer.getMainCamera() == null) {
            return;
        }

        List<CoreSmokeSimulator.SmokePuff> puffs = SIMULATOR.getPuffs();
        int puffCount = puffs.size();
        if (puffCount == 0) {
            return;
        }

        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 camPos = camera.getPosition();
        Matrix4f cameraViewMat = fillCameraViewMatrix(SCRATCH_VIEW_MAT, camera.getXRot(), camera.getYRot());

        ensurePoolCapacity(puffCount);
        int visibleCount = 0;

        for (int i = 0; i < puffCount; i++) {
            CoreSmokeSimulator.SmokePuff puff = puffs.get(i);
            float alpha = puff.computeAlpha(partialTick);
            if (alpha <= 0.01f) {
                continue;
            }
            float radius = puff.computeRadius(partialTick);
            if (radius <= 0.05f) {
                continue;
            }

            double wx = puff.interpX(partialTick);
            double wy = puff.interpY(partialTick);
            double wz = puff.interpZ(partialTick);

            // Subtle world-space organic billow (independent of camera angle)
            float time = (puff.age + partialTick) * 0.08f;
            wx += Mth.sin(time + puff.phase) * 0.09;
            wy += Mth.cos(time * 0.85f + puff.phase * 1.3f) * 0.06;
            wz += Mth.sin(time * 0.92f + puff.phase * 0.7f) * 0.09;

            double relX = wx - camPos.x;
            double relY = wy - camPos.y;
            double relZ = wz - camPos.z;
            double distSqD = relX * relX + relY * relY + relZ * relZ;
            if (distSqD > MAX_RENDER_DIST_SQ) {
                continue;
            }

            SCRATCH_VIEW_POS.set((float) relX, (float) relY, (float) relZ);
            cameraViewMat.transformPosition(SCRATCH_VIEW_POS);

            // Frustum behind-camera cull (view space forward is -Z)
            if (SCRATCH_VIEW_POS.z > radius) {
                continue;
            }

            // Smooth near-camera fade to avoid hard near-plane clipping when walking inside the cloud
            float dist = (float) Math.sqrt(distSqD);
            float nearFade = smoothstep(0.35f, 1.35f, dist);
            float finalAlpha = alpha * nearFade;
            if (finalAlpha <= 0.01f) {
                continue;
            }

            renderPool[visibleCount++].set(puff, SCRATCH_VIEW_POS.x, SCRATCH_VIEW_POS.y, SCRATCH_VIEW_POS.z,
                    (float) distSqD, radius, finalAlpha);
        }

        if (visibleCount == 0) {
            return;
        }

        // Strict back-to-front sort in-place on the pooled array so alpha-blended puffs never pop when turning
        Arrays.sort(renderPool, 0, visibleCount, BACK_TO_FRONT);

        ResourceLocation smokeTexId = ensureSmokeTexture(mc);
        int prevTexture0 = RenderSystem.getShaderTexture(0);
        int prevTexture2 = RenderSystem.getShaderTexture(2);
        ShaderInstance prevShader = RenderSystem.getShader();

        PoseStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushPose();
        modelViewStack.setIdentity();
        RenderSystem.applyModelViewMatrix();

        mc.gameRenderer.lightTexture().turnOnLightLayer();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getParticleShader);
        RenderSystem.setShaderTexture(0, smokeTexId);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        try {
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder builder = tesselator.getBuilder();
            builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);

            Level level = mc.level;

            for (int i = 0; i < visibleCount; i++) {
                RenderPuff rp = renderPool[i];
                int packedLight = rp.puff.cachedPackedLight;
                if (packedLight < 0) {
                    SCRATCH_LIGHT_POS.set(Mth.floor(rp.puff.x), Mth.floor(rp.puff.y), Mth.floor(rp.puff.z));
                    packedLight = LevelRenderer.getLightColor(level, SCRATCH_LIGHT_POS);
                    rp.puff.updateCachedLight(packedLight);
                }

                // Albedo modulated by subtle vertical & per-puff variation; actual ambient darkness
                // (including True Darkness), daylight, torchlight, and dynamic flashlights are
                // driven 100% by Minecraft's real Lightmap (Sampler2).
                float shade = Mth.clamp(0.76f + 0.14f * rp.puff.baseHeight + rp.puff.shadeJitter * 0.6f, 0.72f, 0.92f);
                float r = shade * rp.puff.r;
                float g = shade * rp.puff.g;
                float b = shade * rp.puff.b;

                SCRATCH_VIEW_POS.set(rp.vx, rp.vy, rp.vz);
                computeViewSpaceBillboardBasis(SCRATCH_VIEW_POS, SCRATCH_RIGHT, SCRATCH_UP);

                emitTexturedBillboardQuad(builder, rp.vx, rp.vy, rp.vz,
                        SCRATCH_RIGHT, SCRATCH_UP, rp.radius,
                        rp.puff.cosPhase, rp.puff.sinPhase, r, g, b, rp.alpha, packedLight);
            }

            tesselator.end();
        } finally {
            mc.gameRenderer.lightTexture().turnOffLightLayer();
            RenderSystem.setShaderTexture(2, prevTexture2);
            RenderSystem.setShaderTexture(0, prevTexture0);
            if (prevShader != null) {
                RenderSystem.setShader(() -> prevShader);
            }
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            modelViewStack.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private static void emitTexturedBillboardQuad(BufferBuilder builder,
                                                  float cx, float cy, float cz,
                                                  Vector3f right, Vector3f up, float radius,
                                                  float cosRot, float sinRot,
                                                  float r, float g, float b, float alpha,
                                                  int packedLight) {
        float rx = (right.x * cosRot + up.x * sinRot) * radius;
        float ry = (right.y * cosRot + up.y * sinRot) * radius;
        float rz = (right.z * cosRot + up.z * sinRot) * radius;

        float ux = (-right.x * sinRot + up.x * cosRot) * radius;
        float uy = (-right.y * sinRot + up.y * cosRot) * radius;
        float uz = (-right.z * sinRot + up.z * cosRot) * radius;

        builder.vertex(IDENTITY_MAT, cx - rx - ux, cy - ry - uy, cz - rz - uz)
                .uv(0.0f, 1.0f).color(r, g, b, alpha).uv2(packedLight).endVertex();
        builder.vertex(IDENTITY_MAT, cx + rx - ux, cy + ry - uy, cz + rz - uz)
                .uv(1.0f, 1.0f).color(r, g, b, alpha).uv2(packedLight).endVertex();
        builder.vertex(IDENTITY_MAT, cx + rx + ux, cy + ry + uy, cz + rz + uz)
                .uv(1.0f, 0.0f).color(r, g, b, alpha).uv2(packedLight).endVertex();
        builder.vertex(IDENTITY_MAT, cx - rx + ux, cy - ry + uy, cz - rz + uz)
                .uv(0.0f, 0.0f).color(r, g, b, alpha).uv2(packedLight).endVertex();
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = Mth.clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }
}
