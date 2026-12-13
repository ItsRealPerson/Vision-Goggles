package dev.itsrealperson.vision_goggles.client.lighting;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_goggles.util.FlashlightMode;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.Arrays;

/**
 * Dynamic RGBA32F light-data texture manager ({@code 6 x N} pixels on {@code GL_TEXTURE14})
 * for Vision Goggles dynamic spotlights (Vanilla + Sodium/Embeddium/Xenon/Rubidium).
 *
 * <p>Per-light texel layout (24 floats = 6 RGBA32F columns per row {@code i}):
 * <ul>
 *   <li>Col 0: {@code pos.xyz, physRange}</li>
 *   <li>Col 1: {@code dir.xyz, cosOuter}</li>
 *   <li>Col 2: {@code right.xyz, cosInner}</li>
 *   <li>Col 3: {@code up.xyz, centerRange}</li>
 *   <li>Col 4: {@code color.rgb, intensity}</li>
 *   <li>Col 5: {@code shadowTile (-1..3), inWater (0/1), tanOuter, flags (bit0=local, bit1=wall, bit2=ir)}</li>
 * </ul>
 */
public class FlashlightUniforms {
    public static final int COOKIE_TEX_UNIT = 12;
    public static final int LIGHT_DATA_TEX_UNIT = 14;
    public static final int LIGHT_DATA_COLS = 6;
    public static final int FLOATS_PER_LIGHT = LIGHT_DATA_COLS * 4; // 24 floats
    public static final int INITIAL_CAPACITY = 16;
    public static final int DEFAULT_MAX_LIGHTS = 64;
    /** Compatibility alias reflecting the default active GPU light budget. */
    public static final int GLSL_MAX = DEFAULT_MAX_LIGHTS;

    public static final int FLAG_LOCAL = 1;
    public static final int FLAG_WALL  = 2;
    public static final int FLAG_IR    = 4;

    private static final ResourceLocation COOKIE_TEXTURE =
            new ResourceLocation("vision_goggles", "textures/effect/flashlight_cookie.png");
    private static final float[] BLACK_BORDER = new float[]{0f, 0f, 0f, 0f};

    public static int currentCount = 0;

    private static int capacity = 0;
    private static FloatBuffer lightDataBuffer = null;
    private static int lightDataTexId = 0;
    private static int gpuTexCapacity = 0;
    private static boolean gpuBufferDirty = false;

    // Cached GL uniform locations per vanilla shader programId
    private static final int U_LIGHT_COUNT   = 0;
    private static final int U_LIGHT_DATA    = 1;
    private static final int U_IVIEW_ROT_MAT = 2;
    private static final int U_COOKIE        = 3;
    private static final int U_HAS_COOKIE    = 4;
    private static final int U_SHADOW_ATLAS  = 5;
    private static final int U_SHADOW_COUNT  = 6;
    private static final int U_SHADOW_VP     = 7;
    private static final int UNIFORM_SLOT_COUNT = 8;
    private static final int MAX_CACHED_PROGRAMS = 512;
    private static final Int2ObjectOpenHashMap<int[]> VANILLA_UNIFORM_CACHE = new Int2ObjectOpenHashMap<>();
    private static final float[] IVIEW_ROT_MAT_SCRATCH = new float[9];
    private static int configuredCookieTexId = -1;

    public static final org.joml.Quaternionf currentCamRot = new org.joml.Quaternionf();

    public static int getActiveCount() {
        return currentCount;
    }

    public static int getCapacity() {
        return capacity;
    }

    static void ensureCapacity(int requiredLights) {
        if (requiredLights <= capacity && lightDataBuffer != null) {
            return;
        }
        int newCap = (capacity == 0) ? INITIAL_CAPACITY : capacity;
        while (newCap < requiredLights) {
            newCap <<= 1;
        }
        int totalFloats = newCap * FLOATS_PER_LIGHT;
        if (lightDataBuffer == null) {
            lightDataBuffer = MemoryUtil.memAllocFloat(totalFloats);
        } else {
            lightDataBuffer = MemoryUtil.memRealloc(lightDataBuffer, totalFloats);
        }
        capacity = newCap;
    }

    public static void beginUpdate(org.joml.Quaternionf camRot) {
        currentCount = 0;
        gpuBufferDirty = true;
        if (camRot != null) {
            currentCamRot.set(camRot);
        }
    }

    /**
     * Computes an orthonormal (right, up) basis perpendicular to {@code dir} for cookie projection
     * so spotlights work identically in every cardinal and vertical direction.
     */
    public static void computeOrthonormalBasis(Vector3f dir, Vector3f outRight, Vector3f outUp) {
        float dx = dir.x();
        float dy = dir.y();
        float dz = dir.z();
        float lenSq = dx * dx + dy * dy + dz * dz;
        if (lenSq < 1.0e-6f) {
            outRight.set(1.0f, 0.0f, 0.0f);
            outUp.set(0.0f, 1.0f, 0.0f);
            return;
        }
        float invLen = (float) (1.0 / Math.sqrt(lenSq));
        dx *= invLen;
        dy *= invLen;
        dz *= invLen;

        // Reference up switches to +Z when aiming nearly straight up/down to avoid degenerate cross product
        float refX = 0.0f;
        float refY = (Math.abs(dy) > 0.96f) ? 0.0f : 1.0f;
        float refZ = (Math.abs(dy) > 0.96f) ? 1.0f : 0.0f;

        // right = normalize(cross(dir, refUp))
        float rx = dy * refZ - dz * refY;
        float ry = dz * refX - dx * refZ;
        float rz = dx * refY - dy * refX;
        float rLen = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (rLen < 1.0e-6f) {
            outRight.set(1.0f, 0.0f, 0.0f);
            outUp.set(0.0f, 1.0f, 0.0f);
            return;
        }
        rx /= rLen;
        ry /= rLen;
        rz /= rLen;
        outRight.set(rx, ry, rz);

        // up = normalize(cross(right, dir))
        float ux = ry * dz - rz * dy;
        float uy = rz * dx - rx * dz;
        float uz = rx * dy - ry * dx;
        float uLen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (uLen > 1.0e-6f) {
            outUp.set(ux / uLen, uy / uLen, uz / uLen);
        } else {
            outUp.set(0.0f, 1.0f, 0.0f);
        }
    }

    /**
     * Re-orthogonalizes {@code (outRight, outUp)} to {@code dir} while preserving the camera/roll
     * orientation of {@code refUp} whenever it is not nearly collinear with {@code dir}.
     * Prevents cookie UV drift/shearing when {@code dir} is swayed or converged away from {@code camDir}.
     */
    public static void orthonormalizeBasis(Vector3f dir, Vector3f refUp, Vector3f outRight, Vector3f outUp) {
        float dx = dir.x();
        float dy = dir.y();
        float dz = dir.z();
        float lenSq = dx * dx + dy * dy + dz * dz;
        if (lenSq < 1.0e-6f) {
            outRight.set(1.0f, 0.0f, 0.0f);
            outUp.set(0.0f, 1.0f, 0.0f);
            return;
        }
        float invLen = (float) (1.0 / Math.sqrt(lenSq));
        dx *= invLen;
        dy *= invLen;
        dz *= invLen;

        if (refUp != null) {
            float refLenSq = refUp.x() * refUp.x() + refUp.y() * refUp.y() + refUp.z() * refUp.z();
            if (refLenSq > 1.0e-6f) {
                float invRefLen = (float) (1.0 / Math.sqrt(refLenSq));
                float rux = refUp.x() * invRefLen;
                float ruy = refUp.y() * invRefLen;
                float ruz = refUp.z() * invRefLen;
                float dot = dx * rux + dy * ruy + dz * ruz;
                if (Math.abs(dot) < 0.99f) {
                    // right = normalize(cross(dir, refUp))
                    float rx = dy * ruz - dz * ruy;
                    float ry = dz * rux - dx * ruz;
                    float rz = dx * ruy - dy * rux;
                    float rLen = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
                    if (rLen > 1.0e-6f) {
                        rx /= rLen;
                        ry /= rLen;
                        rz /= rLen;
                        outRight.set(rx, ry, rz);

                        // up = normalize(cross(right, dir))
                        float ux = ry * dz - rz * dy;
                        float uy = rz * dx - rx * dz;
                        float uz = rx * dy - ry * dx;
                        float uLen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
                        if (uLen > 1.0e-6f) {
                            outUp.set(ux / uLen, uy / uLen, uz / uLen);
                            return;
                        }
                    }
                }
            }
        }
        computeOrthonormalBasis(dir, outRight, outUp);
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f color, FlashlightMode mode) {
        float[] dummy = new float[9];
        for (int i = 0; i < 9; i++) dummy[i] = mode.range;
        Vector3f right = new Vector3f();
        Vector3f up = new Vector3f();
        computeOrthonormalBasis(dir, right, up);
        addFlashlight(pos, dir, up, right, color, mode, dummy, false, false);
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f color, FlashlightMode mode, float range) {
        float[] dummy = new float[9];
        for (int i = 0; i < 9; i++) dummy[i] = range;
        Vector3f right = new Vector3f();
        Vector3f up = new Vector3f();
        computeOrthonormalBasis(dir, right, up);
        addFlashlight(pos, dir, up, right, color, mode, dummy, false, false);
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
        addFlashlight(pos, dir, up, right, color, mode, ranges, isLocal, isWall, intensityMultiplier, false);
    }

    public static void addFlashlight(Vector3f pos, Vector3f dir, Vector3f up, Vector3f right, Vector3f color, FlashlightMode mode, float[] ranges, boolean isLocal, boolean isWall, float intensityMultiplier, boolean inWater) {
        float cr = color.x();
        float cg = color.y();
        float cb = color.z();
        if (inWater) {
            // Subtle aqua refraction tint (~45% blend toward (0.55, 0.88, 1.0))
            cr = cr * 0.55f + 0.55f * 0.45f;
            cg = cg * 0.55f + 0.88f * 0.45f;
            cb = cb * 0.55f + 1.00f * 0.45f;
        }

        // Note: mode.coneInner stores cos(outerHalfAngle), mode.coneOuter stores cos(innerHalfAngle)
        float cosOuter = mode.coneInner;
        float cosInner = mode.coneOuter;
        if (inWater) {
            double outerRad = Math.acos(Math.max(-1.0, Math.min(1.0, cosOuter)));
            cosOuter = (float) Math.cos(Math.min(Math.PI * 0.48, outerRad * 1.12));
        }

        float physRange = computePhysRange(cosOuter);
        float centerRange = (ranges != null && ranges.length > 0) ? ranges[0] : mode.range;
        float intensity = mode.intensity * intensityMultiplier;
        if (mode == FlashlightMode.STROBE) {
            intensity *= FlashlightMode.getStrobeFactor(System.nanoTime());
        }

        Vector3f normDir = new Vector3f(dir);
        if (normDir.lengthSquared() > 1.0e-6f) {
            normDir.normalize();
        } else {
            normDir.set(0.0f, 0.0f, 1.0f);
        }
        Vector3f orthoRight = new Vector3f();
        Vector3f orthoUp = new Vector3f();
        orthonormalizeBasis(normDir, up, orthoRight, orthoUp);

        int flags = (isLocal ? FLAG_LOCAL : 0) | (isWall ? FLAG_WALL : 0);
        packLight(pos.x(), pos.y(), pos.z(), physRange,
                  normDir.x(), normDir.y(), normDir.z(), cosOuter,
                  orthoRight.x(), orthoRight.y(), orthoRight.z(), cosInner,
                  orthoUp.x(), orthoUp.y(), orthoUp.z(), centerRange,
                  cr, cg, cb, intensity,
                  -1.0f, inWater ? 1.0f : 0.0f, computeTanOuter(cosOuter), (float) flags);
    }

    public static void addCustomSpot(Vector3f pos, Vector3f dir, Vector3f color, float coneInner, float coneOuter, float range, float intensity) {
        Vector3f normDir = new Vector3f(dir);
        if (normDir.lengthSquared() > 1.0e-6f) {
            normDir.normalize();
        } else {
            normDir.set(0.0f, -1.0f, 0.0f);
        }
        Vector3f right = new Vector3f();
        Vector3f up = new Vector3f();
        computeOrthonormalBasis(normDir, right, up);

        float cosOuter = coneInner;
        float cosInner = coneOuter;
        float physRange = Math.max(computePhysRange(cosOuter), range);

        packLight(pos.x(), pos.y(), pos.z(), physRange,
                  normDir.x(), normDir.y(), normDir.z(), cosOuter,
                  right.x(), right.y(), right.z(), cosInner,
                  up.x(), up.y(), up.z(), range,
                  color.x(), color.y(), color.z(), intensity,
                  -1.0f, 0.0f, computeTanOuter(cosOuter), (float) FLAG_IR);
    }

    private static float computePhysRange(float cosOuter) {
        return (cosOuter > 0.90f) ? 32.0f : ((cosOuter > 0.50f) ? 16.0f : 8.0f);
    }

    private static float computeTanOuter(float cosOuter) {
        float sinSq = Math.max(0.0001f, 1.0f - cosOuter * cosOuter);
        return (float) Math.sqrt(sinSq) / Math.max(cosOuter, 0.05f);
    }

    private static void packLight(
            float px, float py, float pz, float physRange,
            float dx, float dy, float dz, float cosOuter,
            float rx, float ry, float rz, float cosInner,
            float ux, float uy, float uz, float centerRange,
            float cr, float cg, float cb, float intensity,
            float shadowTile, float inWater, float tanOuter, float flags) {
        int idx = currentCount;
        ensureCapacity(idx + 1);
        int base = idx * FLOATS_PER_LIGHT;

        // Col 0: pos.xyz, physRange
        lightDataBuffer.put(base,      px);
        lightDataBuffer.put(base + 1,  py);
        lightDataBuffer.put(base + 2,  pz);
        lightDataBuffer.put(base + 3,  physRange);

        // Col 1: dir.xyz, cosOuter
        lightDataBuffer.put(base + 4,  dx);
        lightDataBuffer.put(base + 5,  dy);
        lightDataBuffer.put(base + 6,  dz);
        lightDataBuffer.put(base + 7,  cosOuter);

        // Col 2: right.xyz, cosInner
        lightDataBuffer.put(base + 8,  rx);
        lightDataBuffer.put(base + 9,  ry);
        lightDataBuffer.put(base + 10, rz);
        lightDataBuffer.put(base + 11, cosInner);

        // Col 3: up.xyz, centerRange
        lightDataBuffer.put(base + 12, ux);
        lightDataBuffer.put(base + 13, uy);
        lightDataBuffer.put(base + 14, uz);
        lightDataBuffer.put(base + 15, centerRange);

        // Col 4: color.rgb, intensity
        lightDataBuffer.put(base + 16, cr);
        lightDataBuffer.put(base + 17, cg);
        lightDataBuffer.put(base + 18, cb);
        lightDataBuffer.put(base + 19, intensity);

        // Col 5: shadowTile, inWater, tanOuter, flags
        lightDataBuffer.put(base + 20, shadowTile);
        lightDataBuffer.put(base + 21, inWater);
        lightDataBuffer.put(base + 22, tanOuter);
        lightDataBuffer.put(base + 23, flags);

        currentCount = idx + 1;
        gpuBufferDirty = true;
    }

    /**
     * Prioritizes collected lights by camera distance (with local player lights weighted closer)
     * and compacts the buffer to at most {@code maxLights} entries.
     */
    public static void prioritizeAndCap(int maxLights) {
        int cap = Math.max(1, maxLights);
        if (currentCount <= cap || lightDataBuffer == null) {
            return;
        }
        int n = currentCount;
        Integer[] order = new Integer[n];
        float[] scores = new float[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
            float px = getPosX(i);
            float py = getPosY(i);
            float pz = getPosZ(i);
            float distSq = px * px + py * py + pz * pz;
            scores[i] = isLocal(i) ? (distSq * 0.05f) : distSq;
        }
        Arrays.sort(order, (a, b) -> Float.compare(scores[a], scores[b]));

        float[] compacted = new float[cap * FLOATS_PER_LIGHT];
        for (int k = 0; k < cap; k++) {
            int srcBase = order[k] * FLOATS_PER_LIGHT;
            int dstBase = k * FLOATS_PER_LIGHT;
            for (int f = 0; f < FLOATS_PER_LIGHT; f++) {
                compacted[dstBase + f] = lightDataBuffer.get(srcBase + f);
            }
        }
        for (int f = 0; f < compacted.length; f++) {
            lightDataBuffer.put(f, compacted[f]);
        }
        currentCount = cap;
        gpuBufferDirty = true;
    }

    // --- Accessors for Shadow/Volumetric/HUD/Tests ---

    public static float getFloat(int lightIdx, int col, int comp) {
        if (lightDataBuffer == null || lightIdx < 0 || lightIdx >= currentCount) return 0.0f;
        return lightDataBuffer.get(lightIdx * FLOATS_PER_LIGHT + col * 4 + comp);
    }

    public static float getPosX(int i)        { return getFloat(i, 0, 0); }
    public static float getPosY(int i)        { return getFloat(i, 0, 1); }
    public static float getPosZ(int i)        { return getFloat(i, 0, 2); }
    public static float getPhysRange(int i)   { return getFloat(i, 0, 3); }

    public static float getDirX(int i)        { return getFloat(i, 1, 0); }
    public static float getDirY(int i)        { return getFloat(i, 1, 1); }
    public static float getDirZ(int i)        { return getFloat(i, 1, 2); }
    public static float getCosOuter(int i)    { return getFloat(i, 1, 3); }

    public static float getRightX(int i)      { return getFloat(i, 2, 0); }
    public static float getRightY(int i)      { return getFloat(i, 2, 1); }
    public static float getRightZ(int i)      { return getFloat(i, 2, 2); }
    public static float getCosInner(int i)    { return getFloat(i, 2, 3); }

    public static float getUpX(int i)         { return getFloat(i, 3, 0); }
    public static float getUpY(int i)         { return getFloat(i, 3, 1); }
    public static float getUpZ(int i)         { return getFloat(i, 3, 2); }
    public static float getCenterRange(int i) { return getFloat(i, 3, 3); }

    public static float getColorR(int i)      { return getFloat(i, 4, 0); }
    public static float getColorG(int i)      { return getFloat(i, 4, 1); }
    public static float getColorB(int i)      { return getFloat(i, 4, 2); }
    public static float getIntensity(int i)   { return getFloat(i, 4, 3); }

    public static float getShadowTile(int i)  { return getFloat(i, 5, 0); }
    public static float getInWater(int i)     { return getFloat(i, 5, 1); }
    public static float getTanOuter(int i)    { return getFloat(i, 5, 2); }
    public static int   getFlags(int i)       { return Math.round(getFloat(i, 5, 3)); }
    public static boolean isLocal(int i)      { return (getFlags(i) & FLAG_LOCAL) != 0; }
    public static boolean isInWater(int i)    { return getInWater(i) > 0.5f; }

    public static void resetShadowTiles() {
        if (lightDataBuffer == null || currentCount <= 0) return;
        for (int i = 0; i < currentCount; i++) {
            lightDataBuffer.put(i * FLOATS_PER_LIGHT + 20, -1.0f);
        }
        gpuBufferDirty = true;
    }

    public static void setShadowTile(int lightIdx, int tile) {
        if (lightDataBuffer == null || lightIdx < 0 || lightIdx >= currentCount) return;
        lightDataBuffer.put(lightIdx * FLOATS_PER_LIGHT + 20, (float) tile);
        gpuBufferDirty = true;
    }

    /**
     * Uploads (if dirty) and binds the {@code 6 x capacity} {@code GL_RGBA32F} light data texture
     * to {@code GL_TEXTURE14} using {@link GlStateManager} so Blaze3D state stays synchronized.
     */
    public static boolean bindLightDataTexture() {
        if (currentCount <= 0 || lightDataBuffer == null || capacity <= 0) {
            return false;
        }
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        try {
            if (lightDataTexId == 0) {
                lightDataTexId = GL11.glGenTextures();
                gpuTexCapacity = 0;
            }
            if (lightDataTexId <= 0) {
                return false;
            }

            GlStateManager._activeTexture(GL13.GL_TEXTURE0 + LIGHT_DATA_TEX_UNIT);
            GlStateManager._bindTexture(lightDataTexId);

            if (gpuTexCapacity != capacity) {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F,
                        LIGHT_DATA_COLS, capacity, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (FloatBuffer) null);
                gpuTexCapacity = capacity;
                gpuBufferDirty = true;
            }

            if (gpuBufferDirty) {
                int prevRowLen = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
                int prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
                int prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);

                lightDataBuffer.position(0);
                lightDataBuffer.limit(currentCount * FLOATS_PER_LIGHT);
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0,
                        LIGHT_DATA_COLS, currentCount, GL11.GL_RGBA, GL11.GL_FLOAT, lightDataBuffer);
                lightDataBuffer.limit(capacity * FLOATS_PER_LIGHT);
                lightDataBuffer.position(0);

                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRowLen);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, prevSkipRows);
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
                gpuBufferDirty = false;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            GlStateManager._activeTexture(prevActive);
        }
    }

    /**
     * Releases GPU texture and off-heap FloatBuffer resources. Called on resource reload/cleanup.
     */
    public static void clearCache() {
        if (lightDataTexId != 0) {
            if (RenderSystem.isOnRenderThread()) {
                GL11.glDeleteTextures(lightDataTexId);
                lightDataTexId = 0;
                gpuTexCapacity = 0;
            } else {
                int texToDelete = lightDataTexId;
                lightDataTexId = 0;
                gpuTexCapacity = 0;
                RenderSystem.recordRenderCall(() -> GL11.glDeleteTextures(texToDelete));
            }
        }
        if (lightDataBuffer != null) {
            MemoryUtil.memFree(lightDataBuffer);
            lightDataBuffer = null;
        }
        capacity = 0;
        currentCount = 0;
        gpuBufferDirty = false;
        VANILLA_UNIFORM_CACHE.clear();
        configuredCookieTexId = -1;
    }

    private static int[] getVanillaUniformLocations(int prog) {
        int[] locs = VANILLA_UNIFORM_CACHE.get(prog);
        if (locs != null) {
            return locs;
        }
        if (VANILLA_UNIFORM_CACHE.size() >= MAX_CACHED_PROGRAMS) {
            VANILLA_UNIFORM_CACHE.clear();
        }
        locs = new int[UNIFORM_SLOT_COUNT];
        locs[U_LIGHT_COUNT]   = GL20.glGetUniformLocation(prog, "u_VGLightCount");
        locs[U_LIGHT_DATA]    = GL20.glGetUniformLocation(prog, "u_VGLightData");
        locs[U_IVIEW_ROT_MAT] = GL20.glGetUniformLocation(prog, "IViewRotMat");
        locs[U_COOKIE]        = GL20.glGetUniformLocation(prog, "u_VGFlashlightCookie");
        locs[U_HAS_COOKIE]    = GL20.glGetUniformLocation(prog, "u_VGHasCookie");
        locs[U_SHADOW_ATLAS]  = GL20.glGetUniformLocation(prog, "u_VGShadowAtlas");
        locs[U_SHADOW_COUNT]  = GL20.glGetUniformLocation(prog, "u_VGShadowCount");
        locs[U_SHADOW_VP]     = GL20.glGetUniformLocation(prog, "u_VGShadowVP");
        VANILLA_UNIFORM_CACHE.put(prog, locs);
        return locs;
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
                GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                GlStateManager._bindTexture(prevTex0);
            }

            GlStateManager._activeTexture(GL13.GL_TEXTURE0 + COOKIE_TEX_UNIT);
            GlStateManager._bindTexture(texId);
            if (configuredCookieTexId != texId) {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_BORDER);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_BORDER);
                GL11.glTexParameterfv(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_BORDER_COLOR, BLACK_BORDER);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                configuredCookieTexId = texId;
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            GlStateManager._activeTexture(prevActive);
        }
    }

    /** Aplica todos los uniforms a un shader Vanilla */
    public static void applyToVanilla(ShaderInstance shader) {
        if (shader == null) return;
        int prog = shader.getId();
        int[] locs = getVanillaUniformLocations(prog);

        if (VisionShadowMapRenderer.INSTANCE.renderingShadowPass) {
            int locCount = locs[U_LIGHT_COUNT];
            if (locCount != -1) GL20.glUniform1i(locCount, 0);
            int locShadowCount = locs[U_SHADOW_COUNT];
            if (locShadowCount != -1) GL20.glUniform1i(locShadowCount, 0);
            return;
        }

        int effectiveCount = dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI.isFlashlightRenderingSuppressed()
                ? 0 : currentCount;
        int locCount = locs[U_LIGHT_COUNT];
        if (locCount == -1) return;
        if (effectiveCount == 0) {
            GL20.glUniform1i(locCount, 0);
            return;
        }

        boolean hasLightData = bindLightDataTexture();
        if (!hasLightData) {
            GL20.glUniform1i(locCount, 0);
            return;
        }

        GL20.glUniform1i(locCount, effectiveCount);
        int locLightData = locs[U_LIGHT_DATA];
        if (locLightData != -1) {
            GL20.glUniform1i(locLightData, LIGHT_DATA_TEX_UNIT);
        }

        int locRot = locs[U_IVIEW_ROT_MAT];
        if (locRot != -1) {
            RenderSystem.getInverseViewRotationMatrix().get(IVIEW_ROT_MAT_SCRATCH);
            GL20.glUniformMatrix3fv(locRot, false, IVIEW_ROT_MAT_SCRATCH);
        }

        boolean hasCookie = bindCookieTexture();
        int locCookie    = locs[U_COOKIE];
        int locHasCookie = locs[U_HAS_COOKIE];
        if (locCookie != -1)    GL20.glUniform1i(locCookie, COOKIE_TEX_UNIT);
        if (locHasCookie != -1) GL20.glUniform1i(locHasCookie, hasCookie ? 1 : 0);

        boolean hasShadow = VisionShadowMapRenderer.INSTANCE.bindShadowAtlas();
        int locShadowAtlas = locs[U_SHADOW_ATLAS];
        int locShadowCount = locs[U_SHADOW_COUNT];
        int locShadowVP    = locs[U_SHADOW_VP];
        if (locShadowAtlas != -1) GL20.glUniform1i(locShadowAtlas, VisionShadowMapRenderer.SHADOW_TEX_UNIT);
        if (locShadowCount != -1) GL20.glUniform1i(locShadowCount, hasShadow ? VisionShadowMapRenderer.INSTANCE.shadowCount : 0);
        if (hasShadow && locShadowVP != -1) {
            GL20.glUniformMatrix4fv(locShadowVP, false, VisionShadowMapRenderer.INSTANCE.lightVPFlat);
        }
    }
}
