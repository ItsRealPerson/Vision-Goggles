package dev.itsrealperson.vision_core.client.cctv;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import dev.itsrealperson.vision_core.VisionCore;
import dev.itsrealperson.vision_core.api.VisionCoreClientAPI;
import dev.itsrealperson.vision_core.cctv.RemoteSceneCodec;
import dev.itsrealperson.vision_core.cctv.RemoteSceneCodec.EntityEntry;
import dev.itsrealperson.vision_core.cctv.RemoteSceneCodec.EntityFrame;
import dev.itsrealperson.vision_core.cctv.RemoteSceneCodec.Scene;
import io.netty.buffer.Unpooled;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Generic client-only Minecraft VBO renderer for long-range CCTV remote scenes.
 *
 * <p>Bakes real block &amp; fluid meshes with {@link BlockRenderDispatcher} (using reusable
 * {@link BlockPos.MutableBlockPos} to avoid per-block heap allocations) into per-feed
 * {@link VertexBuffer}s and draws them plus remote entity snapshots to an offscreen
 * {@link TextureTarget} without ever invoking {@code GameRenderer.renderLevel()},
 * {@code LevelRenderer}, or {@code ClientChunkCache}. Fully compatible with Embeddium/Sodium
 * and Oculus/Iris.</p>
 *
 * <p>Feeds are keyed generically by either {@code long feedKey} (e.g. {@link BlockPos#asLong()})
 * or {@link ResourceLocation}.</p>
 */
@Environment(EnvType.CLIENT)
public final class RemoteSceneRenderer {
    public static final int REMOTE_SMALL_WIDTH = 384;
    public static final int REMOTE_SMALL_HEIGHT = 216;
    public static final int REMOTE_LARGE_WIDTH = 512;
    public static final int REMOTE_LARGE_HEIGHT = 288;
    private static final long STALE_MS = 20_000L;
    private static final int MAX_CACHED_SCENES = 16;
    private static final float FOV_DEG = (float) CoreFeedManager.FEED_FOV_DEG;
    /** Cap smooth remote entity/camera interpolation redraws to ~20 FPS (<0.25 ms each). */
    private static final long INTERP_REDRAW_INTERVAL_NS = 50_000_000L;
    private static final long ENTITY_CACHE_STALE_MS = 10_000L;
    private static final long DEFAULT_ENTITY_INTERVAL_NS = 200_000_000L;
    private static final long MIN_ENTITY_INTERVAL_NS = 50_000_000L;
    private static final long MAX_ENTITY_INTERVAL_NS = 400_000_000L;

    private static final class SceneEntry {
        Scene scene;
        RemoteSceneWorld world;
        VertexBuffer solidVbo;
        boolean hasSolid;
        VertexBuffer translucentVbo;
        boolean hasTranslucent;
        boolean dirtyVbo;
        boolean dirtyRender;

        List<EntityEntry> entities = Collections.emptyList();
        Map<Long, EntityEntry> prevEntitiesByKey = Collections.emptyMap();
        long dayTime;
        float prevCamYaw;
        float prevCamPitch;
        float camYaw;
        float camPitch;
        boolean hasOrientation;
        long lastEntityPacketNs;
        long entityIntervalNs = DEFAULT_ENTITY_INTERVAL_NS;
        long lastFboRenderNs;
        double camX, camY, camZ;

        TextureTarget fbo;
        int targetWidth = REMOTE_SMALL_WIDTH;
        int targetHeight = REMOTE_SMALL_HEIGHT;
        boolean hasFrame;
        long lastUpdatedMs;

        void closeVbos() {
            if (solidVbo != null) {
                try {
                    solidVbo.close();
                } catch (Throwable ignored) {
                }
                solidVbo = null;
            }
            hasSolid = false;
            if (translucentVbo != null) {
                try {
                    translucentVbo.close();
                } catch (Throwable ignored) {
                }
                translucentVbo = null;
            }
            hasTranslucent = false;
        }

        void closeAll() {
            closeVbos();
            if (fbo != null) {
                try {
                    fbo.destroyBuffers();
                } catch (Throwable ignored) {
                }
                fbo = null;
            }
            hasFrame = false;
        }
    }

    private static final EquipmentSlot[] SYNCED_SLOTS = new EquipmentSlot[]{
            EquipmentSlot.MAINHAND,
            EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD,
            EquipmentSlot.CHEST,
            EquipmentSlot.LEGS,
            EquipmentSlot.FEET
    };
    private static final Pose[] POSES = Pose.values();

    private static final class EntityAnimState {
        double lastX, lastY, lastZ;
        long lastUpdateNs;
        double tickAccum;
        long lastPacketNs = Long.MIN_VALUE;
        boolean initialized;
    }

    private static final class CctvRemotePlayer extends RemotePlayer {
        private byte lastModelMask = RemoteSceneCodec.DEFAULT_PLAYER_MODEL_MASK;

        CctvRemotePlayer(ClientLevel level, GameProfile profile, double x, double y, double z) {
            super(level, profile);
            this.entityData.set(DATA_PLAYER_MODE_CUSTOMISATION, RemoteSceneCodec.DEFAULT_PLAYER_MODEL_MASK);
            snapCloak(x, y, z);
        }

        void setModelCustomization(byte mask) {
            if (mask != lastModelMask) {
                lastModelMask = mask;
                this.entityData.set(DATA_PLAYER_MODE_CUSTOMISATION, mask);
            }
        }

        void snapCloak(double x, double y, double z) {
            this.xCloak = x;
            this.xCloakO = x;
            this.yCloak = y;
            this.yCloakO = y;
            this.zCloak = z;
            this.zCloakO = z;
        }

        void updateCloakPosition(double x, double y, double z) {
            this.xCloakO = this.xCloak;
            this.yCloakO = this.yCloak;
            this.zCloakO = this.zCloak;
            double dx = x - this.xCloak;
            double dy = y - this.yCloak;
            double dz = z - this.zCloak;
            if (dx > 10.0 || dx < -10.0) {
                this.xCloak = x;
                this.xCloakO = this.xCloak;
            }
            if (dz > 10.0 || dz < -10.0) {
                this.zCloak = z;
                this.zCloakO = this.zCloak;
            }
            if (dy > 10.0 || dy < -10.0) {
                this.yCloak = y;
                this.yCloakO = this.yCloak;
            }
            this.xCloak += dx * 0.25;
            this.zCloak += dz * 0.25;
            this.yCloak += dy * 0.25;
        }
    }

    /** Keyed by {@link Long} (for {@code long feedKey} / {@code BlockPos.asLong()}) or {@link ResourceLocation}. */
    private static final Map<Object, SceneEntry> SCENES = new HashMap<>();
    /** Local client-only entity instances (never added to ClientLevel) for real MC rendering in remote FBOs. */
    private static final Map<UUID, Entity> ENTITY_CACHE = new HashMap<>();
    private static final Map<UUID, Long> ENTITY_LAST_SEEN_MS = new HashMap<>();
    private static final Map<UUID, EntityAnimState> ENTITY_ANIM_STATE = new HashMap<>();
    private static ClientLevel cachedEntityLevel = null;

    // Optional reflection bridge to PlayerAnimator (dev.kosmx.playerAnim.api.IPlayer)
    private static boolean playerAnimProbed = false;
    private static Class<?> playerAnimIPlayerClass = null;
    private static Method playerAnimGetStackMethod = null;
    private static Method playerAnimStackTickMethod = null;

    private RemoteSceneRenderer() {
    }

    // --- Generic key overloads (long feedKey, ResourceLocation, BlockPos) ---

    public static void onSceneReceived(long feedKey, byte[] compressedBytes) {
        onSceneReceivedInternal(Long.valueOf(feedKey), compressedBytes);
    }

    public static void onSceneReceived(ResourceLocation feedId, byte[] compressedBytes) {
        if (feedId != null) {
            onSceneReceivedInternal(feedId, compressedBytes);
        }
    }

    public static void onSceneReceived(BlockPos cameraPos, byte[] compressedBytes) {
        if (cameraPos != null) {
            onSceneReceivedInternal(Long.valueOf(cameraPos.asLong()), compressedBytes);
        }
    }

    private static void onSceneReceivedInternal(Object key, byte[] compressedBytes) {
        if (key == null || compressedBytes == null || compressedBytes.length == 0) {
            return;
        }
        Scene decoded = RemoteSceneCodec.decodeScene(compressedBytes);
        if (decoded == null) {
            return;
        }
        SceneEntry entry = SCENES.get(key);
        if (entry == null) {
            if (SCENES.size() >= MAX_CACHED_SCENES) {
                evictOldest();
            }
            entry = new SceneEntry();
            SCENES.put(key, entry);
        }
        entry.scene = decoded;
        entry.world = new RemoteSceneWorld(decoded);
        entry.dayTime = decoded.dayTime;
        if (!entry.hasOrientation) {
            entry.prevCamYaw = decoded.yaw;
            entry.prevCamPitch = decoded.pitch;
            entry.hasOrientation = true;
        } else {
            entry.prevCamYaw = entry.camYaw;
            entry.prevCamPitch = entry.camPitch;
        }
        entry.camYaw = decoded.yaw;
        entry.camPitch = decoded.pitch;
        entry.camX = decoded.camX;
        entry.camY = decoded.camY;
        entry.camZ = decoded.camZ;
        entry.dirtyVbo = true;
        entry.dirtyRender = true;
        entry.lastUpdatedMs = System.currentTimeMillis();
    }

    public static void onEntitiesReceived(long feedKey, byte[] rawBytes) {
        onEntitiesReceivedInternal(Long.valueOf(feedKey), rawBytes);
    }

    public static void onEntitiesReceived(ResourceLocation feedId, byte[] rawBytes) {
        if (feedId != null) {
            onEntitiesReceivedInternal(feedId, rawBytes);
        }
    }

    public static void onEntitiesReceived(BlockPos cameraPos, byte[] rawBytes) {
        if (cameraPos != null) {
            onEntitiesReceivedInternal(Long.valueOf(cameraPos.asLong()), rawBytes);
        }
    }

    private static void onEntitiesReceivedInternal(Object key, byte[] rawBytes) {
        if (key == null || rawBytes == null || rawBytes.length == 0) {
            return;
        }
        SceneEntry entry = SCENES.get(key);
        if (entry == null || entry.scene == null) {
            return;
        }
        EntityFrame frame = RemoteSceneCodec.decodeEntities(rawBytes);
        if (frame == null) {
            return;
        }
        long nowNs = System.nanoTime();
        if (entry.lastEntityPacketNs > 0L) {
            long delta = nowNs - entry.lastEntityPacketNs;
            entry.entityIntervalNs = Math.max(MIN_ENTITY_INTERVAL_NS, Math.min(MAX_ENTITY_INTERVAL_NS, delta));
        } else {
            entry.entityIntervalNs = DEFAULT_ENTITY_INTERVAL_NS;
        }
        entry.lastEntityPacketNs = nowNs;

        if (!entry.entities.isEmpty()) {
            Map<Long, EntityEntry> prevMap = new HashMap<>(entry.entities.size() * 2);
            for (EntityEntry e : entry.entities) {
                prevMap.put(entityKey(e), e);
            }
            entry.prevEntitiesByKey = prevMap;
        } else {
            entry.prevEntitiesByKey = Collections.emptyMap();
        }
        entry.dayTime = frame.dayTime();
        entry.prevCamYaw = entry.hasOrientation ? entry.camYaw : frame.camYaw();
        entry.prevCamPitch = entry.hasOrientation ? entry.camPitch : frame.camPitch();
        entry.camYaw = frame.camYaw();
        entry.camPitch = frame.camPitch();
        entry.hasOrientation = true;
        entry.entities = frame.entities();
        entry.dirtyRender = true;
        entry.lastUpdatedMs = System.currentTimeMillis();
    }

    private static long entityKey(EntityEntry e) {
        return e.uuidMost() ^ Long.rotateLeft(e.uuidLeast(), 17);
    }

    public static int getTextureId(long feedKey, int desiredWidth, int desiredHeight) {
        return getTextureIdInternal(Long.valueOf(feedKey), desiredWidth, desiredHeight);
    }

    public static int getTextureId(long feedKey) {
        return getTextureIdInternal(Long.valueOf(feedKey), CoreFeedManager.WIDTH, CoreFeedManager.HEIGHT);
    }

    public static int getTextureId(ResourceLocation feedId, int desiredWidth, int desiredHeight) {
        return feedId == null ? -1 : getTextureIdInternal(feedId, desiredWidth, desiredHeight);
    }

    public static int getTextureId(ResourceLocation feedId) {
        return feedId == null ? -1 : getTextureIdInternal(feedId, CoreFeedManager.WIDTH, CoreFeedManager.HEIGHT);
    }

    public static int getTextureId(BlockPos cameraPos, int desiredWidth, int desiredHeight) {
        return cameraPos == null ? -1 : getTextureIdInternal(Long.valueOf(cameraPos.asLong()), desiredWidth, desiredHeight);
    }

    public static int getTextureId(BlockPos cameraPos) {
        return cameraPos == null ? -1 : getTextureIdInternal(Long.valueOf(cameraPos.asLong()), CoreFeedManager.WIDTH, CoreFeedManager.HEIGHT);
    }

    private static int getTextureIdInternal(Object key, int desiredWidth, int desiredHeight) {
        if (key == null) {
            return -1;
        }
        SceneEntry entry = SCENES.get(key);
        if (entry == null) {
            return -1;
        }
        if (System.currentTimeMillis() - entry.lastUpdatedMs > STALE_MS) {
            return -1;
        }
        boolean isLarge = desiredWidth >= CoreFeedManager.LARGE_WIDTH || desiredHeight >= CoreFeedManager.LARGE_HEIGHT;
        int w = isLarge ? REMOTE_LARGE_WIDTH : REMOTE_SMALL_WIDTH;
        int h = isLarge ? REMOTE_LARGE_HEIGHT : REMOTE_SMALL_HEIGHT;
        if (w > entry.targetWidth || h > entry.targetHeight) {
            entry.targetWidth = w;
            entry.targetHeight = h;
            entry.dirtyRender = true;
        }
        if (!entry.hasFrame || entry.fbo == null) {
            return -1;
        }
        return entry.fbo.getColorTextureId();
    }

    public static float getTextureAspect(long feedKey) {
        return getTextureAspectInternal(Long.valueOf(feedKey));
    }

    public static float getTextureAspect(ResourceLocation feedId) {
        return getTextureAspectInternal(feedId);
    }

    public static float getTextureAspect(BlockPos cameraPos) {
        return cameraPos == null
                ? (float) REMOTE_SMALL_WIDTH / (float) REMOTE_SMALL_HEIGHT
                : getTextureAspectInternal(Long.valueOf(cameraPos.asLong()));
    }

    private static float getTextureAspectInternal(Object key) {
        if (key != null) {
            SceneEntry entry = SCENES.get(key);
            if (entry != null && entry.fbo != null && entry.fbo.height > 0) {
                return (float) entry.fbo.width / (float) entry.fbo.height;
            }
        }
        return (float) REMOTE_SMALL_WIDTH / (float) REMOTE_SMALL_HEIGHT;
    }

    private static boolean needsInterpolationRedraw(SceneEntry entry, long nowNs) {
        if (entry.lastEntityPacketNs <= 0L) {
            return false;
        }
        boolean hasMotion = !entry.entities.isEmpty()
                || Math.abs(entry.camYaw - entry.prevCamYaw) > 0.05f
                || Math.abs(entry.camPitch - entry.prevCamPitch) > 0.05f;
        if (!hasMotion) {
            return false;
        }
        long elapsed = nowNs - entry.lastEntityPacketNs;
        return elapsed < entry.entityIntervalNs + INTERP_REDRAW_INTERVAL_NS
                && (nowNs - entry.lastFboRenderNs) >= INTERP_REDRAW_INTERVAL_NS;
    }

    public static boolean hasPendingWork() {
        long nowNs = System.nanoTime();
        for (SceneEntry entry : SCENES.values()) {
            if (entry.scene != null && (entry.dirtyVbo || entry.dirtyRender || needsInterpolationRedraw(entry, nowNs))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Called on the render thread strictly BEFORE {@code GameRenderer.renderLevel()}.
     * Bakes at most one dirty VBO per frame and renders any dirty or interpolating remote scene FBOs.
     */
    public static void renderPending(Minecraft mc) {
        if (mc == null || mc.level == null || SCENES.isEmpty()) {
            return;
        }
        long nowNs = System.nanoTime();
        boolean bakedOne = false;
        for (SceneEntry entry : SCENES.values()) {
            if (entry.scene == null || entry.world == null) {
                continue;
            }
            if (entry.dirtyVbo && !bakedOne) {
                try {
                    bakeVbos(mc, entry);
                } catch (Throwable t) {
                    VisionCore.LOGGER.warn("[VisionCore] Remote scene VBO bake failed: {}", t.toString());
                    entry.dirtyVbo = false;
                }
                bakedOne = true;
            }
            if (!entry.dirtyVbo && (entry.dirtyRender || needsInterpolationRedraw(entry, nowNs))) {
                try {
                    renderToFbo(mc, entry, nowNs);
                } catch (Throwable t) {
                    VisionCore.LOGGER.warn("[VisionCore] Remote scene FBO render failed: {}", t.toString());
                    entry.dirtyRender = false;
                }
            }
        }
    }

    private static void bakeVbos(Minecraft mc, SceneEntry entry) {
        RemoteSceneWorld world = entry.world;
        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();

        BufferBuilder solidBuf = new BufferBuilder(65536);
        BufferBuilder translucentBuf = new BufferBuilder(16384);
        solidBuf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
        translucentBuf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);

        PoseStack pose = new PoseStack();
        RandomSource random = RandomSource.create(42L);
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
        OffsetVertexConsumer solidLiquidConsumer = new OffsetVertexConsumer(solidBuf);
        OffsetVertexConsumer transLiquidConsumer = new OffsetVertexConsumer(translucentBuf);

        int ox = world.originX;
        int oy = world.originY;
        int oz = world.originZ;
        int sx = world.sizeX;
        int sy = world.sizeY;
        int sz = world.sizeZ;

        ModelBlockRenderer.enableCaching();
        try {
            for (int ly = 0; ly < sy; ly++) {
                int wy = oy + ly;
                for (int lz = 0; lz < sz; lz++) {
                    int wz = oz + lz;
                    for (int lx = 0; lx < sx; lx++) {
                        BlockState state = world.getBlockStateLocal(lx, ly, lz);
                        if (state.isAir()) {
                            continue;
                        }
                        int wx = ox + lx;
                        mpos.set(wx, wy, wz);

                        // Fast occlusion cull: skip blocks completely buried inside opaque neighbors
                        if (lx > 0 && ly > 0 && lz > 0 && lx + 1 < sx && ly + 1 < sy && lz + 1 < sz
                                && state.isSolidRender(world, mpos)
                                && isOpaqueLocal(world, lx + 1, ly, lz, wx + 1, wy, wz, neighborPos)
                                && isOpaqueLocal(world, lx - 1, ly, lz, wx - 1, wy, wz, neighborPos)
                                && isOpaqueLocal(world, lx, ly + 1, lz, wx, wy + 1, wz, neighborPos)
                                && isOpaqueLocal(world, lx, ly - 1, lz, wx, wy - 1, wz, neighborPos)
                                && isOpaqueLocal(world, lx, ly, lz + 1, wx, wy, wz + 1, neighborPos)
                                && isOpaqueLocal(world, lx, ly, lz - 1, wx, wy, wz - 1, neighborPos)) {
                            continue;
                        }

                        FluidState fluid = state.getFluidState();
                        if (!fluid.isEmpty()) {
                            RenderType fluidRt = ItemBlockRenderTypes.getRenderLayer(fluid);
                            OffsetVertexConsumer consumer = (fluidRt == RenderType.translucent())
                                    ? transLiquidConsumer : solidLiquidConsumer;
                            consumer.setOffset(lx - (wx & 15), ly - (wy & 15), lz - (wz & 15));
                            dispatcher.renderLiquid(mpos, world, consumer, state, fluid);
                        }

                        if (state.getRenderShape() != RenderShape.INVISIBLE) {
                            RenderType blockRt = ItemBlockRenderTypes.getChunkRenderType(state);
                            BufferBuilder target = (blockRt == RenderType.translucent()) ? translucentBuf : solidBuf;
                            pose.pushPose();
                            pose.translate(lx, ly, lz);
                            dispatcher.renderBatched(state, mpos, world, pose, target, true, random);
                            pose.popPose();
                        }
                    }
                }
            }
        } finally {
            ModelBlockRenderer.clearCache();
        }

        BufferBuilder.RenderedBuffer solidRb = solidBuf.end();
        if (solidRb.isEmpty()) {
            solidRb.release();
            entry.hasSolid = false;
        } else {
            if (entry.solidVbo == null) {
                entry.solidVbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
            }
            entry.solidVbo.bind();
            entry.solidVbo.upload(solidRb);
            VertexBuffer.unbind();
            entry.hasSolid = true;
        }

        BufferBuilder.RenderedBuffer transRb = translucentBuf.end();
        if (transRb.isEmpty()) {
            transRb.release();
            entry.hasTranslucent = false;
        } else {
            if (entry.translucentVbo == null) {
                entry.translucentVbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
            }
            entry.translucentVbo.bind();
            entry.translucentVbo.upload(transRb);
            VertexBuffer.unbind();
            entry.hasTranslucent = true;
        }

        entry.dirtyVbo = false;
        entry.dirtyRender = true;
    }

    private static boolean isOpaqueLocal(RemoteSceneWorld world, int lx, int ly, int lz,
                                         int wx, int wy, int wz, BlockPos.MutableBlockPos scratchPos) {
        BlockState s = world.getBlockStateLocal(lx, ly, lz);
        return !s.isAir() && s.isSolidRender(world, scratchPos.set(wx, wy, wz));
    }

    private static void renderToFbo(Minecraft mc, SceneEntry entry, long nowNs) {
        int w = entry.targetWidth;
        int h = entry.targetHeight;
        if (entry.fbo == null || entry.fbo.width != w || entry.fbo.height != h) {
            if (entry.fbo != null) {
                try {
                    entry.fbo.destroyBuffers();
                } catch (Throwable ignored) {
                }
            }
            entry.fbo = new TextureTarget(w, h, true, Minecraft.ON_OSX);
            entry.fbo.setFilterMode(GL11.GL_LINEAR);
        }

        float interpT = 1.0f;
        if (entry.lastEntityPacketNs > 0L && entry.entityIntervalNs > 0L) {
            interpT = Math.max(0.0f, Math.min(1.0f,
                    (float) (nowNs - entry.lastEntityPacketNs) / (float) entry.entityIntervalNs));
        }
        float yaw = lerpAngleDeg(entry.prevCamYaw, entry.camYaw, interpT);
        float pitch = entry.prevCamPitch + (entry.camPitch - entry.prevCamPitch) * interpT;

        int sky = RemoteSceneCodec.skyColor(entry.dayTime);
        float skyR = ((sky >> 16) & 0xFF) / 255.0f;
        float skyG = ((sky >> 8) & 0xFF) / 255.0f;
        float skyB = (sky & 0xFF) / 255.0f;

        // Save all GL & RenderSystem state
        Matrix4f prevProj = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting prevSort = RenderSystem.getVertexSorting();
        Matrix4f prevMv = new Matrix4f(RenderSystem.getModelViewMatrix());
        ShaderInstance prevShader = RenderSystem.getShader();
        float prevFogStart = RenderSystem.getShaderFogStart();
        float prevFogEnd = RenderSystem.getShaderFogEnd();
        FogShape prevFogShape = RenderSystem.getShaderFogShape();
        float[] prevFogColor = RenderSystem.getShaderFogColor().clone();
        int prevRead = GL30.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDraw = GL30.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);

        // Temporarily disable mipmap filtering on the block atlas so small FBO rendering never picks blurry mip levels
        AbstractTexture blockAtlas = mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
        int atlasTexId = blockAtlas != null ? blockAtlas.getId() : 0;
        int prevAtlasMinFilter = GL11.GL_NEAREST_MIPMAP_LINEAR;
        int prevAtlasMagFilter = GL11.GL_NEAREST;
        boolean atlasFilterOverridden = false;

        try {
            VisionCoreClientAPI.pushFlashlightSuppression();
            entry.fbo.setClearColor(skyR, skyG, skyB, 1.0f);
            entry.fbo.clear(Minecraft.ON_OSX);
            entry.fbo.bindWrite(true);

            Matrix4f proj = new Matrix4f().perspective(
                    (float) Math.toRadians(FOV_DEG),
                    (float) w / (float) h,
                    0.05f,
                    128.0f
            );
            RenderSystem.setProjectionMatrix(proj, VertexSorting.DISTANCE_TO_ORIGIN);

            float rx = (float) (entry.camX - entry.scene.originX);
            float ry = (float) (entry.camY - entry.scene.originY);
            float rz = (float) (entry.camZ - entry.scene.originZ);

            // Pure rotation matrix for block VBOs (translation passed via CHUNK_OFFSET, matching vanilla LevelRenderer)
            Matrix4f rotMat = new Matrix4f()
                    .rotateX((float) Math.toRadians(pitch))
                    .rotateY((float) Math.toRadians(yaw + 180.0f));

            RenderSystem.setShaderFogShape(FogShape.SPHERE);
            RenderSystem.setShaderFogColor(skyR, skyG, skyB, 1.0f);
            RenderSystem.setShaderFogStart(64.0f);
            RenderSystem.setShaderFogEnd(256.0f);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();

            RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
            if (atlasTexId > 0) {
                RenderSystem.activeTexture(GL13.GL_TEXTURE0);
                RenderSystem.bindTexture(atlasTexId);
                prevAtlasMinFilter = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
                prevAtlasMagFilter = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                atlasFilterOverridden = true;
            }
            mc.gameRenderer.lightTexture().turnOnLightLayer();

            if (entry.hasSolid && entry.solidVbo != null) {
                ShaderInstance cutoutShader = GameRenderer.getRendertypeCutoutShader();
                if (cutoutShader == null) {
                    cutoutShader = GameRenderer.getRendertypeCutoutMippedShader();
                }
                if (cutoutShader != null) {
                    if (cutoutShader.CHUNK_OFFSET != null) {
                        cutoutShader.CHUNK_OFFSET.set(-rx, -ry, -rz);
                    }
                    entry.solidVbo.bind();
                    entry.solidVbo.drawWithShader(rotMat, proj, cutoutShader);
                    VertexBuffer.unbind();
                    if (cutoutShader.CHUNK_OFFSET != null) {
                        cutoutShader.CHUNK_OFFSET.set(0.0f, 0.0f, 0.0f);
                    }
                }
            }

            if (entry.hasTranslucent && entry.translucentVbo != null) {
                ShaderInstance transShader = GameRenderer.getRendertypeTranslucentShader();
                if (transShader != null) {
                    if (transShader.CHUNK_OFFSET != null) {
                        transShader.CHUNK_OFFSET.set(-rx, -ry, -rz);
                    }
                    RenderSystem.enableBlend();
                    RenderSystem.defaultBlendFunc();
                    entry.translucentVbo.bind();
                    entry.translucentVbo.drawWithShader(rotMat, proj, transShader);
                    VertexBuffer.unbind();
                    if (transShader.CHUNK_OFFSET != null) {
                        transShader.CHUNK_OFFSET.set(0.0f, 0.0f, 0.0f);
                    }
                    RenderSystem.disableBlend();
                }
            }

            mc.gameRenderer.lightTexture().turnOffLightLayer();

            if (!entry.entities.isEmpty()) {
                Matrix4f entityViewMat = new Matrix4f(rotMat).translate(-rx, -ry, -rz);
                renderEntities(mc, entry, yaw, pitch, entityViewMat, interpT, nowNs);
            }

            entry.hasFrame = true;
            entry.dirtyRender = false;
            entry.lastFboRenderNs = nowNs;
        } finally {
            VisionCoreClientAPI.popFlashlightSuppression();
            if (atlasFilterOverridden && atlasTexId > 0) {
                RenderSystem.activeTexture(GL13.GL_TEXTURE0);
                RenderSystem.bindTexture(atlasTexId);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, prevAtlasMinFilter);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, prevAtlasMagFilter);
            }
            mc.gameRenderer.lightTexture().turnOffLightLayer();
            RenderSystem.disableBlend();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.setShaderFogShape(prevFogShape);
            RenderSystem.setShaderFogStart(prevFogStart);
            RenderSystem.setShaderFogEnd(prevFogEnd);
            if (prevFogColor.length >= 4) {
                RenderSystem.setShaderFogColor(prevFogColor[0], prevFogColor[1], prevFogColor[2], prevFogColor[3]);
            }
            RenderSystem.setProjectionMatrix(prevProj, prevSort);
            RenderSystem.getModelViewMatrix().set(prevMv);
            if (prevShader != null) {
                RenderSystem.setShader(() -> prevShader);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    private static float lerpAngleDeg(float from, float to, float t) {
        float diff = ((to - from + 540.0f) % 360.0f) - 180.0f;
        return from + diff * t;
    }

    private static void renderEntities(Minecraft mc, SceneEntry entry, float camYaw, float camPitch,
                                       Matrix4f fallbackViewMat, float interpT, long nowNs) {
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        if (cachedEntityLevel != level) {
            ENTITY_CACHE.clear();
            ENTITY_LAST_SEEN_MS.clear();
            ENTITY_ANIM_STATE.clear();
            cachedEntityLevel = level;
        }

        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();
        Quaternionf prevCamOrient = new Quaternionf(dispatcher.cameraOrientation());
        boolean prevShadows = mc.options.entityShadows().get();

        // Conjugate of the CCTV camera view rotation so 2D items / billboards face the CCTV lens
        Quaternionf cctvOrient = new Quaternionf()
                .rotateY((float) Math.toRadians(-(camYaw + 180.0f)))
                .rotateX((float) Math.toRadians(-camPitch));

        PoseStack mvStack = RenderSystem.getModelViewStack();
        mvStack.pushPose();
        mvStack.setIdentity();
        RenderSystem.applyModelViewMatrix();

        PoseStack entityPose = new PoseStack();
        entityPose.mulPose(Axis.XP.rotationDegrees(camPitch));
        entityPose.mulPose(Axis.YP.rotationDegrees(camYaw + 180.0f));
        Lighting.setupLevel(entityPose.last().pose());

        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        List<EntityEntry> failedFallback = null;
        long nowMs = System.currentTimeMillis();
        int gameTick = (int) (level.getGameTime() & 0x7FFFFFFF);
        float itemSpinTick = (float) ((nowNs / 50_000_000.0) % 6283.185);
        BlockPos.MutableBlockPos lightPos = new BlockPos.MutableBlockPos();

        try {
            dispatcher.overrideCameraOrientation(cctvOrient);
            dispatcher.setRenderShadow(false);

            for (EntityEntry e : entry.entities) {
                double ex = e.x();
                double ey = e.y();
                double ez = e.z();
                float bodyRot = e.yRot();
                float xRot = e.xRot();
                float headRot = e.yHeadRot();
                if (interpT < 1.0f && !entry.prevEntitiesByKey.isEmpty()) {
                    EntityEntry prev = entry.prevEntitiesByKey.get(entityKey(e));
                    if (prev != null) {
                        double dx = ex - prev.x();
                        double dy = ey - prev.y();
                        double dz = ez - prev.z();
                        if (dx * dx + dy * dy + dz * dz <= 64.0) {
                            ex = prev.x() + dx * interpT;
                            ey = prev.y() + dy * interpT;
                            ez = prev.z() + dz * interpT;
                        }
                        bodyRot = lerpAngleDeg(prev.yRot(), bodyRot, interpT);
                        xRot = prev.xRot() + (xRot - prev.xRot()) * interpT;
                        headRot = lerpAngleDeg(prev.yHeadRot(), headRot, interpT);
                    }
                }

                UUID uuid = new UUID(e.uuidMost(), e.uuidLeast());
                ENTITY_LAST_SEEN_MS.put(uuid, nowMs);
                Entity localEntity = resolveLocalEntity(mc, level, uuid, e, ex, ey, ez);
                if (localEntity == null) {
                    if (failedFallback == null) failedFallback = new ArrayList<>();
                    failedFallback.add(e);
                    continue;
                }

                localEntity.setPosRaw(ex, ey, ez);
                localEntity.xo = ex;
                localEntity.yo = ey;
                localEntity.zo = ez;
                localEntity.setYRot(bodyRot);
                localEntity.yRotO = bodyRot;
                localEntity.setXRot(xRot);
                localEntity.xRotO = xRot;
                localEntity.tickCount = gameTick;
                if (localEntity instanceof LivingEntity living) {
                    applyLivingState(living, uuid, e, ex, ey, ez, bodyRot, headRot, entry.lastEntityPacketNs, nowNs);
                }

                lightPos.set(
                        (int) Math.floor(ex),
                        (int) Math.floor(ey + Math.min(0.5, e.height() * 0.5)),
                        (int) Math.floor(ez)
                );
                int blockLight = entry.world != null ? entry.world.getBrightness(LightLayer.BLOCK, lightPos) : 12;
                int skyLight = entry.world != null ? entry.world.getBrightness(LightLayer.SKY, lightPos) : 15;
                int packedLight = LightTexture.pack(blockLight, skyLight);

                double relX = ex - entry.camX;
                double relY = ey - entry.camY;
                double relZ = ez - entry.camZ;
                float partial = e.item() ? itemSpinTick : 1.0f;

                try {
                    dispatcher.render(localEntity, relX, relY, relZ, bodyRot, partial, entityPose, bufferSource, packedLight);
                } catch (Throwable t) {
                    if (failedFallback == null) failedFallback = new ArrayList<>();
                    failedFallback.add(e);
                }
            }

            bufferSource.endBatch();
        } finally {
            dispatcher.overrideCameraOrientation(prevCamOrient);
            dispatcher.setRenderShadow(prevShadows);
            mvStack.popPose();
            RenderSystem.applyModelViewMatrix();
        }

        if (failedFallback != null && !failedFallback.isEmpty()) {
            renderFallbackSilhouettes(entry, failedFallback, fallbackViewMat, interpT);
        }
    }

    private static void applyLivingState(LivingEntity living, UUID uuid, EntityEntry e,
                                         double ex, double ey, double ez,
                                         float bodyRot, float headRot,
                                         long lastEntityPacketNs, long nowNs) {
        living.yBodyRot = bodyRot;
        living.yBodyRotO = bodyRot;
        living.yHeadRot = headRot;
        living.yHeadRotO = headRot;

        Pose pose = (e.poseOrdinal() >= 0 && e.poseOrdinal() < POSES.length) ? POSES[e.poseOrdinal()] : Pose.STANDING;
        if (living.getPose() != pose) {
            living.setPose(pose);
        }
        living.setSprinting(e.sprinting());
        living.setShiftKeyDown(e.crouching());

        if (living instanceof CctvRemotePlayer rp) {
            rp.setModelCustomization(e.playerModelMask());
        }

        EntityAnimState anim = ENTITY_ANIM_STATE.computeIfAbsent(uuid, k -> new EntityAnimState());
        boolean packetChanged = !anim.initialized || anim.lastPacketNs != lastEntityPacketNs;

        if (packetChanged) {
            byte[][] equipBytes = e.equipmentBytes();
            boolean handItemChanged = false;
            for (int s = 0; s < SYNCED_SLOTS.length; s++) {
                byte[] raw = (equipBytes != null && s < equipBytes.length) ? equipBytes[s] : RemoteSceneCodec.EMPTY_BYTES;
                ItemStack targetStack = (raw != null && raw.length > 0) ? decodeItemStack(raw) : ItemStack.EMPTY;
                if (!ItemStack.matches(living.getItemBySlot(SYNCED_SLOTS[s]), targetStack)) {
                    if (SYNCED_SLOTS[s] == EquipmentSlot.MAINHAND || SYNCED_SLOTS[s] == EquipmentSlot.OFFHAND) {
                        handItemChanged = true;
                    }
                    living.setItemSlot(SYNCED_SLOTS[s], targetStack);
                }
            }

            if (handItemChanged && living.isUsingItem()) {
                living.stopUsingItem();
            }
            if (e.usingItem()) {
                InteractionHand hand = e.usingOffhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                if (!living.isUsingItem() || living.getUsedItemHand() != hand) {
                    living.startUsingItem(hand);
                }
            } else if (living.isUsingItem()) {
                living.stopUsingItem();
            }

            living.swinging = e.swinging();
            living.swingingArm = e.swingOffhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            if (e.swinging()) {
                living.swingTime = e.swingTime();
                living.attackAnim = e.attackAnim();
                living.oAttackAnim = e.attackAnim();
            } else {
                living.swingTime = 0;
                living.attackAnim = 0.0f;
                living.oAttackAnim = 0.0f;
            }
            living.hurtTime = e.hurtTime();
            anim.lastPacketNs = lastEntityPacketNs;
        }

        if (!anim.initialized) {
            anim.lastX = ex;
            anim.lastY = ey;
            anim.lastZ = ez;
            anim.lastUpdateNs = nowNs;
            anim.tickAccum = 0.0;
            anim.initialized = true;
            living.setOnGround(pose != Pose.FALL_FLYING && pose != Pose.SWIMMING);
            if (living instanceof CctvRemotePlayer rp) {
                rp.snapCloak(ex, ey, ez);
            }
            if (e.walkSpeed() > 0.0f) {
                living.walkAnimation.update(e.walkSpeed(), 0.4f);
            }
            return;
        }

        double dtTicks = Math.max(0.0, Math.min(4.0, (nowNs - anim.lastUpdateNs) / 50_000_000.0));
        anim.lastUpdateNs = nowNs;
        anim.tickAccum += dtTicks;
        int steps = (int) Math.floor(anim.tickAccum);
        if (steps > 0) {
            anim.tickAccum -= steps;
            double horizDist = Math.hypot(ex - anim.lastX, ez - anim.lastZ);
            if (horizDist > 8.0) {
                horizDist = 0.0;
            }
            boolean grounded = Math.abs(ey - anim.lastY) < 0.05 && pose != Pose.FALL_FLYING && pose != Pose.SWIMMING;
            living.setOnGround(grounded);
            float computedSpeed = (float) Math.min((horizDist / (double) steps) * 4.0, 1.0);
            float targetSpeed = Math.min(1.0f, Math.max(e.walkSpeed(), computedSpeed));
            for (int i = 0; i < steps; i++) {
                living.walkAnimation.update(targetSpeed, 0.4f);
                if (living instanceof CctvRemotePlayer rp) {
                    rp.updateCloakPosition(ex, ey, ez);
                    rp.oBob = rp.bob;
                    rp.bob += (Math.min(0.1f, targetSpeed * 0.1f) - rp.bob) * 0.4f;
                    tickPlayerAnimator(rp);
                }
                if (!packetChanged || i > 0) {
                    if (living.swinging) {
                        living.oAttackAnim = living.attackAnim;
                        living.swingTime++;
                        if (living.swingTime >= 6) {
                            living.swingTime = 0;
                            living.swinging = false;
                        }
                        living.attackAnim = (float) living.swingTime / 6.0f;
                    }
                    if (living.hurtTime > 0) {
                        living.hurtTime--;
                    }
                }
            }
            anim.lastX = ex;
            anim.lastY = ey;
            anim.lastZ = ez;
        }
    }

    private static void tickPlayerAnimator(LivingEntity entity) {
        if (!playerAnimProbed) {
            playerAnimProbed = true;
            try {
                Class<?> iPlayer = Class.forName("dev.kosmx.playerAnim.api.IPlayer");
                Method getStack = iPlayer.getMethod("getAnimationStack");
                Class<?> stackClass = getStack.getReturnType();
                Method tick = stackClass.getMethod("tick");
                playerAnimIPlayerClass = iPlayer;
                playerAnimGetStackMethod = getStack;
                playerAnimStackTickMethod = tick;
            } catch (Throwable ignored) {
                playerAnimIPlayerClass = null;
                playerAnimGetStackMethod = null;
                playerAnimStackTickMethod = null;
            }
        }
        if (playerAnimIPlayerClass != null && playerAnimIPlayerClass.isInstance(entity)) {
            try {
                Object stack = playerAnimGetStackMethod.invoke(entity);
                if (stack != null) {
                    playerAnimStackTickMethod.invoke(stack);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static Entity resolveLocalEntity(Minecraft mc, ClientLevel level, UUID uuid,
                                             EntityEntry e, double ex, double ey, double ez) {
        Entity cached = ENTITY_CACHE.get(uuid);
        if (e.item()) {
            ItemStack stack = decodeItemStack(e.itemStackBytes());
            if (stack.isEmpty()) {
                return null;
            }
            if (cached instanceof ItemEntity itemEntity && itemEntity.level() == level) {
                if (!ItemStack.matches(itemEntity.getItem(), stack)) {
                    itemEntity.setItem(stack);
                }
                return itemEntity;
            }
            ItemEntity created = new ItemEntity(level, ex, ey, ez, stack);
            created.setUUID(uuid);
            ENTITY_CACHE.put(uuid, created);
            return created;
        }
        if (e.player()) {
            if (cached instanceof RemotePlayer rp && rp.level() == level) {
                return rp;
            }
            GameProfile profile = null;
            if (mc.getConnection() != null) {
                PlayerInfo info = mc.getConnection().getPlayerInfo(uuid);
                if (info != null && info.getProfile() != null) {
                    profile = info.getProfile();
                }
            }
            if (profile == null && mc.player != null && uuid.equals(mc.player.getUUID())) {
                profile = mc.player.getGameProfile();
            }
            if (profile == null) {
                String name = (e.playerName() != null && !e.playerName().isEmpty()) ? e.playerName() : "Player";
                profile = new GameProfile(uuid, name);
            }
            CctvRemotePlayer created = new CctvRemotePlayer(level, profile, ex, ey, ez);
            ENTITY_CACHE.put(uuid, created);
            return created;
        }
        if (cached != null && cached.level() == level
                && BuiltInRegistries.ENTITY_TYPE.getId(cached.getType()) == e.typeId()) {
            return cached;
        }
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.byId(e.typeId());
        if (type == null) {
            return null;
        }
        try {
            Entity created = type.create(level);
            if (created != null) {
                created.setUUID(uuid);
                ENTITY_CACHE.put(uuid, created);
            }
            return created;
        } catch (Throwable t) {
            return null;
        }
    }

    private static ItemStack decodeItemStack(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return ItemStack.EMPTY;
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            return buf.readItem();
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        } finally {
            buf.release();
        }
    }

    private static void renderFallbackSilhouettes(SceneEntry entry, List<EntityEntry> list,
                                                  Matrix4f viewMat, float interpT) {
        PoseStack mvStack = RenderSystem.getModelViewStack();
        mvStack.pushPose();
        mvStack.last().pose().set(viewMat);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.disableBlend();

        try {
            BufferBuilder bb = Tesselator.getInstance().getBuilder();
            bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            boolean any = false;

            int ox = entry.scene.originX;
            int oy = entry.scene.originY;
            int oz = entry.scene.originZ;
            float lightScale = 0.55f + 0.45f * RemoteSceneCodec.daylight(entry.dayTime);

            for (EntityEntry e : list) {
                double ex = e.x();
                double ey = e.y();
                double ez = e.z();
                if (interpT < 1.0f && !entry.prevEntitiesByKey.isEmpty()) {
                    EntityEntry prev = entry.prevEntitiesByKey.get(entityKey(e));
                    if (prev != null) {
                        double dx = ex - prev.x();
                        double dy = ey - prev.y();
                        double dz = ez - prev.z();
                        if (dx * dx + dy * dy + dz * dz <= 64.0) {
                            ex = prev.x() + dx * interpT;
                            ey = prev.y() + dy * interpT;
                            ez = prev.z() + dz * interpT;
                        }
                    }
                }
                float cx = (float) (ex - ox);
                float cy = (float) (ey - oy);
                float cz = (float) (ez - oz);
                float hw = Math.max(0.18f, e.width() * 0.5f);
                float eh = Math.max(0.25f, e.height());

                int r, g, b;
                if (e.item()) {
                    r = 240; g = 220; b = 95;
                } else if (e.player()) {
                    r = 60; g = 185; b = 225;
                } else {
                    EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.byId(e.typeId());
                    if (type != null && type.getCategory() == MobCategory.MONSTER) {
                        r = 220; g = 65; b = 55;
                    } else {
                        r = 230; g = 215; b = 175;
                    }
                }
                int cr = Math.min(255, (int) (r * lightScale));
                int cg = Math.min(255, (int) (g * lightScale));
                int cb = Math.min(255, (int) (b * lightScale));
                emitBox(bb, cx - hw, cy, cz - hw, cx + hw, cy + eh, cz + hw, cr, cg, cb);
                any = true;
            }

            if (any) {
                BufferUploader.drawWithShader(bb.end());
            } else {
                bb.end().release();
            }
        } finally {
            RenderSystem.enableCull();
            mvStack.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    private static void emitBox(BufferBuilder bb,
                                float x0, float y0, float z0,
                                float x1, float y1, float z1,
                                int r, int g, int b) {
        quad(bb, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b);
        quad(bb, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r / 2, g / 2, b / 2);
        int nsR = (r * 4) / 5, nsG = (g * 4) / 5, nsB = (b * 4) / 5;
        quad(bb, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, nsR, nsG, nsB);
        quad(bb, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, nsR, nsG, nsB);
        int ewR = (r * 3) / 5, ewG = (g * 3) / 5, ewB = (b * 3) / 5;
        quad(bb, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, ewR, ewG, ewB);
        quad(bb, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, ewR, ewG, ewB);
    }

    private static void quad(BufferBuilder bb,
                             float x0, float y0, float z0,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             int r, int g, int b) {
        bb.vertex(x0, y0, z0).color(r, g, b, 255).endVertex();
        bb.vertex(x1, y1, z1).color(r, g, b, 255).endVertex();
        bb.vertex(x2, y2, z2).color(r, g, b, 255).endVertex();
        bb.vertex(x3, y3, z3).color(r, g, b, 255).endVertex();
    }

    public static void pruneStale() {
        long now = System.currentTimeMillis();
        if (!SCENES.isEmpty()) {
            Iterator<Map.Entry<Object, SceneEntry>> it = SCENES.entrySet().iterator();
            while (it.hasNext()) {
                SceneEntry e = it.next().getValue();
                if (now - e.lastUpdatedMs > STALE_MS) {
                    e.closeAll();
                    it.remove();
                }
            }
        }
        if (!ENTITY_LAST_SEEN_MS.isEmpty()) {
            Iterator<Map.Entry<UUID, Long>> eit = ENTITY_LAST_SEEN_MS.entrySet().iterator();
            while (eit.hasNext()) {
                Map.Entry<UUID, Long> entry = eit.next();
                if (now - entry.getValue() > ENTITY_CACHE_STALE_MS) {
                    ENTITY_CACHE.remove(entry.getKey());
                    ENTITY_ANIM_STATE.remove(entry.getKey());
                    eit.remove();
                }
            }
        }
    }

    private static void evictOldest() {
        Object oldestKey = null;
        long oldestTime = Long.MAX_VALUE;
        for (Map.Entry<Object, SceneEntry> e : SCENES.entrySet()) {
            if (e.getValue().lastUpdatedMs < oldestTime) {
                oldestTime = e.getValue().lastUpdatedMs;
                oldestKey = e.getKey();
            }
        }
        if (oldestKey != null) {
            SceneEntry removed = SCENES.remove(oldestKey);
            if (removed != null) {
                removed.closeAll();
            }
        }
    }

    public static void clear() {
        for (SceneEntry e : SCENES.values()) {
            e.closeAll();
        }
        SCENES.clear();
        ENTITY_CACHE.clear();
        ENTITY_LAST_SEEN_MS.clear();
        ENTITY_ANIM_STATE.clear();
        cachedEntityLevel = null;
    }

    /**
     * Offsets vertices emitted by {@code LiquidBlockRenderer} (which uses chunk-local {@code pos & 15} coordinates)
     * into scene-origin-relative coordinates.
     */
    private static final class OffsetVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private double ox, oy, oz;

        OffsetVertexConsumer(VertexConsumer delegate) {
            this.delegate = delegate;
        }

        void setOffset(double ox, double oy, double oz) {
            this.ox = ox;
            this.oy = oy;
            this.oz = oz;
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            return delegate.vertex(x + ox, y + oy, z + oz);
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            return delegate.color(r, g, b, a);
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            return delegate.uv(u, v);
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            return delegate.overlayCoords(u, v);
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            return delegate.uv2(u, v);
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            return delegate.normal(x, y, z);
        }

        @Override
        public void endVertex() {
            delegate.endVertex();
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            delegate.defaultColor(r, g, b, a);
        }

        @Override
        public void unsetDefaultColor() {
            delegate.unsetDefaultColor();
        }
    }
}
