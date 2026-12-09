package dev.itsrealperson.vision_goggles.client.lighting;

import dev.itsrealperson.vision_goggles.Vision_goggles;
import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.SectionPos;
import org.joml.Matrix4f;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * 100% reflective TerrainShadowBackend for Sodium 0.5 / Embeddium / Rubidium / Xenon
 * and Sodium 0.6+ without any compile-time imports of Sodium classes.
 *
 * <p>All reflection handles are discovered and cached once in defensive try/catch blocks.
 * If any internal field or method signature differs on an unrecognized fork, {@link #isAvailable()}
 * cleanly returns {@code false} so {@link VisionShadowMapRenderer} falls back safely without crashing.</p>
 */
public final class ReflectiveSodiumShadowBackend implements TerrainShadowBackend {

    private static final String[] WORLD_RENDERER_CLASSES = {
            "me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer",
            "net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer"
    };

    private static final String[] INSTANCE_METHODS = {
            "instanceNullable",
            "instance"
    };

    private static final String[] RENDER_PASS_CLASSES = {
            "me.jellysquid.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses",
            "net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses"
    };

    private static final String[] MATRICES_CLASSES = {
            "me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderMatrices",
            "net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices"
    };

    private static final String[] RENDER_DEVICE_CLASSES = {
            "me.jellysquid.mods.sodium.client.gl.device.RenderDevice",
            "net.caffeinemc.mods.sodium.client.gl.device.RenderDevice",
            "org.embeddedt.embeddium.client.gl.device.RenderDevice"
    };

    private static final String[] CAMERA_TRANSFORM_CLASSES = {
            "me.jellysquid.mods.sodium.client.render.viewport.CameraTransform",
            "net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform"
    };

    private static final String[] CHUNK_RENDER_LIST_CLASSES = {
            "me.jellysquid.mods.sodium.client.render.chunk.lists.ChunkRenderList",
            "net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList"
    };

    private static final String[] SORTED_RENDER_LISTS_CLASSES = {
            "me.jellysquid.mods.sodium.client.render.chunk.lists.SortedRenderLists",
            "net.caffeinemc.mods.sodium.client.render.chunk.lists.SortedRenderLists"
    };

    private static final int SHADOW_SECTION_RADIUS_XZ = 3;
    private static final int SHADOW_SECTION_RADIUS_Y = 2;

    private boolean probed = false;
    private boolean available = false;
    private boolean lightFrustumListsAvailable = false;

    private MethodHandle mhInstance;
    private Field fRenderSectionManager;
    private Field fChunkRenderer;
    private Field fSectionByPosition;
    private MethodHandle mhRenderLayer;
    private MethodHandle mhNewMatrices;
    private MethodHandle mhEnterManagedCode;
    private MethodHandle mhExitManagedCode;
    private Object renderDeviceInstance;
    private MethodHandle mhCreateCommandList;
    private MethodHandle mhFlushCommandList;
    private MethodHandle mhNewCameraTransform;
    private MethodHandle mhNewChunkRenderList;
    private MethodHandle mhChunkRenderListAdd;
    private MethodHandle mhNewSortedRenderLists;
    private MethodHandle mhSectionGetRegion;
    private MethodHandle mhSectionIsDisposed;
    private MethodHandle mhSectionGetFlags;
    private MethodHandle mhChunkRendererRender;
    private Object solidRenderPass;
    private Object cutoutRenderPass;

    private void probeOnce() {
        if (probed) return;
        probed = true;

        try {
            Class<?> swrClass = findFirstClass(WORLD_RENDERER_CLASSES);
            if (swrClass == null) {
                available = false;
                return;
            }

            MethodHandles.Lookup lookup = MethodHandles.publicLookup();

            // Locate SodiumWorldRenderer.instanceNullable() or instance()
            for (String mName : INSTANCE_METHODS) {
                try {
                    Method m = swrClass.getMethod(mName);
                    mhInstance = lookup.unreflect(m);
                    break;
                } catch (NoSuchMethodException ignored) {
                }
            }
            if (mhInstance == null) {
                available = false;
                return;
            }

            // Locate renderSectionManager field
            fRenderSectionManager = findField(swrClass, "renderSectionManager");
            if (fRenderSectionManager == null) {
                available = false;
                return;
            }

            Class<?> rsmClass = fRenderSectionManager.getType();
            fChunkRenderer = findField(rsmClass, "chunkRenderer");
            fSectionByPosition = findField(rsmClass, "sectionByPosition");

            // Locate DefaultTerrainRenderPasses.SOLID / CUTOUT
            Class<?> passesClass = findFirstClass(RENDER_PASS_CLASSES);
            if (passesClass != null) {
                Field fSolid = findField(passesClass, "SOLID");
                Field fCutout = findField(passesClass, "CUTOUT");
                if (fSolid != null) solidRenderPass = fSolid.get(null);
                if (fCutout != null) cutoutRenderPass = fCutout.get(null);
            }

            // Locate ChunkRenderMatrices(Matrix4fc/Matrix4f projection, Matrix4fc/Matrix4f modelView)
            Class<?> matricesClass = findFirstClass(MATRICES_CLASSES);
            if (matricesClass != null) {
                for (var ctor : matricesClass.getConstructors()) {
                    Class<?>[] params = ctor.getParameterTypes();
                    if (params.length == 2
                            && params[0].isAssignableFrom(Matrix4f.class)
                            && params[1].isAssignableFrom(Matrix4f.class)) {
                        mhNewMatrices = lookup.unreflectConstructor(ctor);
                        break;
                    }
                }
            }

            // Locate renderLayer(ChunkRenderMatrices, TerrainRenderPass, double, double, double) on RenderSectionManager
            if (matricesClass != null && solidRenderPass != null) {
                for (Method m : rsmClass.getDeclaredMethods()) {
                    if (!m.getName().equals("renderLayer")) continue;
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length == 5
                            && params[0].isAssignableFrom(matricesClass)
                            && params[1].isInstance(solidRenderPass)
                            && params[2] == double.class
                            && params[3] == double.class
                            && params[4] == double.class) {
                        m.setAccessible(true);
                        mhRenderLayer = MethodHandles.lookup().unreflect(m);
                        break;
                    }
                }
            }

            // Locate RenderDevice.enterManagedCode() / exitManagedCode() + INSTANCE.createCommandList()
            Class<?> renderDeviceClass = findFirstClass(RENDER_DEVICE_CLASSES);
            if (renderDeviceClass != null) {
                try {
                    Method mEnter = renderDeviceClass.getMethod("enterManagedCode");
                    Method mExit = renderDeviceClass.getMethod("exitManagedCode");
                    mhEnterManagedCode = lookup.unreflect(mEnter);
                    mhExitManagedCode = lookup.unreflect(mExit);
                } catch (NoSuchMethodException ignored) {
                }
                try {
                    Field fInstance = findField(renderDeviceClass, "INSTANCE");
                    if (fInstance != null) {
                        renderDeviceInstance = fInstance.get(null);
                    }
                    Method mCreateCl = renderDeviceClass.getMethod("createCommandList");
                    mhCreateCommandList = lookup.unreflect(mCreateCl);
                    Class<?> clClass = mCreateCl.getReturnType();
                    Method mFlush = clClass.getMethod("flush");
                    mhFlushCommandList = lookup.unreflect(mFlush);
                } catch (Throwable ignored) {
                }
            }

            // Probe light-centered section list construction so floors/ceilings outside the viewer's
            // frustum (e.g. 2nd floor platform above a 1st floor viewer) still cast full shadows.
            probeLightFrustumHandles(lookup, matricesClass);

            // Only mark available if all required handles resolved cleanly
            available = (mhInstance != null
                    && fRenderSectionManager != null
                    && mhRenderLayer != null
                    && mhNewMatrices != null
                    && solidRenderPass != null);

            if (available) {
                Vision_goggles.LOGGER.info("[Vision Goggles] ReflectiveSodiumShadowBackend initialized for {} (lightFrustumLists={})",
                        swrClass.getName(), lightFrustumListsAvailable);
            } else {
                Vision_goggles.LOGGER.warn("[Vision Goggles] ReflectiveSodiumShadowBackend incomplete for {} (mhInstance={}, rsm={}, renderLayer={}, newMatrices={}, solidPass={})",
                        swrClass.getName(), mhInstance != null, fRenderSectionManager != null,
                        mhRenderLayer != null, mhNewMatrices != null, solidRenderPass != null);
            }
        } catch (Throwable t) {
            Vision_goggles.LOGGER.warn("[Vision Goggles] ReflectiveSodiumShadowBackend unavailable, using fallback: {}", t.getMessage());
            available = false;
        }
    }

    @Override
    public boolean isAvailable() {
        if (!probed) probeOnce();
        if (!available) return false;
        try {
            Object swr = mhInstance.invoke();
            if (swr == null) return false;
            return fRenderSectionManager.get(swr) != null;
        } catch (Throwable t) {
            available = false;
            return false;
        }
    }

    @Override
    public void renderTerrainDepth(Matrix4f lightView, Matrix4f lightProj, double camX, double camY, double camZ) {
        if (!isAvailable()) return;
        try {
            Object swr = mhInstance.invoke();
            if (swr == null) return;
            Object rsm = fRenderSectionManager.get(swr);
            if (rsm == null) return;

            Object matrices = mhNewMatrices.invoke(lightProj, lightView);
            if (mhEnterManagedCode != null && mhExitManagedCode != null) {
                mhEnterManagedCode.invoke();
                try {
                    renderPasses(rsm, matrices, camX, camY, camZ);
                } finally {
                    mhExitManagedCode.invoke();
                }
            } else {
                renderPasses(rsm, matrices, camX, camY, camZ);
            }
        } catch (Throwable t) {
            Vision_goggles.LOGGER.warn("[Vision Goggles] ReflectiveSodiumShadowBackend failed at runtime, disabling: {}", t.getMessage());
            available = false;
        }
    }

    private void renderPasses(Object rsm, Object matrices, double lightX, double lightY, double lightZ) throws Throwable {
        if (lightFrustumListsAvailable) {
            Object shadowLists = buildLightRenderLists(rsm, lightX, lightY, lightZ);
            if (shadowLists != null) {
                Object chunkRenderer = fChunkRenderer.get(rsm);
                if (chunkRenderer != null) {
                    Object cmdList = mhCreateCommandList.invoke(renderDeviceInstance);
                    Object camTransform = mhNewCameraTransform.invoke(lightX, lightY, lightZ);
                    try {
                        mhChunkRendererRender.invoke(chunkRenderer, matrices, cmdList, shadowLists, solidRenderPass, camTransform);
                        if (cutoutRenderPass != null) {
                            mhChunkRendererRender.invoke(chunkRenderer, matrices, cmdList, shadowLists, cutoutRenderPass, camTransform);
                        }
                    } finally {
                        mhFlushCommandList.invoke(cmdList);
                    }
                    return;
                }
            }
        }
        mhRenderLayer.invoke(rsm, matrices, solidRenderPass, lightX, lightY, lightZ);
        if (cutoutRenderPass != null) {
            mhRenderLayer.invoke(rsm, matrices, cutoutRenderPass, lightX, lightY, lightZ);
        }
    }

    @SuppressWarnings("unchecked")
    private Object buildLightRenderLists(Object rsm, double lightX, double lightY, double lightZ) {
        try {
            Object mapObj = fSectionByPosition.get(rsm);
            if (!(mapObj instanceof Long2ReferenceMap<?> sectionMap) || sectionMap.isEmpty()) {
                return null;
            }
            int lsx = SectionPos.blockToSectionCoord((int) Math.floor(lightX));
            int lsy = SectionPos.blockToSectionCoord((int) Math.floor(lightY));
            int lsz = SectionPos.blockToSectionCoord((int) Math.floor(lightZ));

            Map<Object, Object> byRegion = new IdentityHashMap<>();
            ObjectArrayList<Object> lists = new ObjectArrayList<>();

            for (int dx = -SHADOW_SECTION_RADIUS_XZ; dx <= SHADOW_SECTION_RADIUS_XZ; dx++) {
                for (int dy = -SHADOW_SECTION_RADIUS_Y; dy <= SHADOW_SECTION_RADIUS_Y; dy++) {
                    for (int dz = -SHADOW_SECTION_RADIUS_XZ; dz <= SHADOW_SECTION_RADIUS_XZ; dz++) {
                        Object section = sectionMap.get(SectionPos.asLong(lsx + dx, lsy + dy, lsz + dz));
                        if (section == null) continue;
                        if ((boolean) mhSectionIsDisposed.invoke(section)) continue;
                        if ((int) mhSectionGetFlags.invoke(section) == 0) continue;
                        Object region = mhSectionGetRegion.invoke(section);
                        if (region == null) continue;

                        Object renderList = byRegion.get(region);
                        if (renderList == null) {
                            renderList = mhNewChunkRenderList.invoke(region);
                            byRegion.put(region, renderList);
                            lists.add(renderList);
                        }
                        mhChunkRenderListAdd.invoke(renderList, section);
                    }
                }
            }
            return mhNewSortedRenderLists.invoke(lists);
        } catch (Throwable t) {
            Vision_goggles.LOGGER.warn("[Vision Goggles] Light-centered Sodium shadow list failed, falling back to viewer lists: {}", t.getMessage());
            lightFrustumListsAvailable = false;
            return null;
        }
    }

    private void probeLightFrustumHandles(MethodHandles.Lookup lookup, Class<?> matricesClass) {
        try {
            if (fChunkRenderer == null || fSectionByPosition == null || renderDeviceInstance == null
                    || mhCreateCommandList == null || mhFlushCommandList == null || matricesClass == null
                    || solidRenderPass == null) {
                return;
            }
            Class<?> camTransformClass = findFirstClass(CAMERA_TRANSFORM_CLASSES);
            Class<?> chunkRenderListClass = findFirstClass(CHUNK_RENDER_LIST_CLASSES);
            Class<?> sortedRenderListsClass = findFirstClass(SORTED_RENDER_LISTS_CLASSES);
            if (camTransformClass == null || chunkRenderListClass == null || sortedRenderListsClass == null) {
                return;
            }

            Constructor<?> camCtor = camTransformClass.getConstructor(double.class, double.class, double.class);
            mhNewCameraTransform = lookup.unreflectConstructor(camCtor);

            Constructor<?> crlCtor = null;
            for (Constructor<?> c : chunkRenderListClass.getConstructors()) {
                if (c.getParameterCount() == 1) {
                    crlCtor = c;
                    break;
                }
            }
            if (crlCtor == null) return;
            mhNewChunkRenderList = lookup.unreflectConstructor(crlCtor);

            Method mAdd = null;
            for (Method m : chunkRenderListClass.getMethods()) {
                if (m.getName().equals("add") && m.getParameterCount() == 1) {
                    mAdd = m;
                    break;
                }
            }
            if (mAdd == null) return;
            mhChunkRenderListAdd = lookup.unreflect(mAdd);

            Class<?> sectionClass = mAdd.getParameterTypes()[0];
            mhSectionGetRegion = lookup.unreflect(sectionClass.getMethod("getRegion"));
            mhSectionIsDisposed = lookup.unreflect(sectionClass.getMethod("isDisposed"));
            mhSectionGetFlags = lookup.unreflect(sectionClass.getMethod("getFlags"));

            Constructor<?> srlCtor = sortedRenderListsClass.getDeclaredConstructor(ObjectArrayList.class);
            srlCtor.setAccessible(true);
            mhNewSortedRenderLists = MethodHandles.lookup().unreflectConstructor(srlCtor);

            Class<?> crClass = fChunkRenderer.getType();
            for (Method m : crClass.getMethods()) {
                if (!m.getName().equals("render") || m.getParameterCount() != 5) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p[0].isAssignableFrom(matricesClass)
                        && p[2].isAssignableFrom(sortedRenderListsClass)
                        && p[3].isInstance(solidRenderPass)
                        && p[4].isAssignableFrom(camTransformClass)) {
                    mhChunkRendererRender = lookup.unreflect(m);
                    break;
                }
            }

            lightFrustumListsAvailable = (mhNewCameraTransform != null
                    && mhNewChunkRenderList != null
                    && mhChunkRenderListAdd != null
                    && mhSectionGetRegion != null
                    && mhSectionIsDisposed != null
                    && mhSectionGetFlags != null
                    && mhNewSortedRenderLists != null
                    && mhChunkRendererRender != null);
        } catch (Throwable ignored) {
            lightFrustumListsAvailable = false;
        }
    }

    private static Class<?> findFirstClass(String[] names) {
        for (String name : names) {
            try {
                return Class.forName(name, false, ReflectiveSodiumShadowBackend.class.getClassLoader());
            } catch (ClassNotFoundException ignored) {
            }
        }
        return null;
    }

    private static Field findField(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }
}
