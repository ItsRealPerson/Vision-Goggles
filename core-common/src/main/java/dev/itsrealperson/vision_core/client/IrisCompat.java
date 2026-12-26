package dev.itsrealperson.vision_core.client;

import java.lang.reflect.Method;

/**
 * Reflection-only helper to detect active Iris/Oculus shaderpacks at runtime
 * without introducing any compile-time dependency.
 */
public final class IrisCompat {
    private static boolean lookupAttempted = false;
    private static Object irisApiInstance = null;
    private static Method isShaderPackInUseMethod = null;
    private static boolean irisLoaded = false;

    private IrisCompat() {
    }

    private static void ensureLookup() {
        if (!lookupAttempted) {
            lookupAttempted = true;
            resolveApi("net.irisshaders.iris.api.v0.IrisApi");
            if (irisApiInstance == null) {
                resolveApi("net.coderbot.iris.api.v0.IrisApi");
            }
            irisLoaded = (irisApiInstance != null)
                    || dev.architectury.platform.Platform.isModLoaded("iris")
                    || dev.architectury.platform.Platform.isModLoaded("oculus");
        }
    }

    public static boolean isIrisLoaded() {
        ensureLookup();
        return irisLoaded;
    }

    public static boolean isShaderPackInUse() {
        ensureLookup();
        if (irisApiInstance == null || isShaderPackInUseMethod == null) {
            return false;
        }
        try {
            Object result = isShaderPackInUseMethod.invoke(irisApiInstance);
            return Boolean.TRUE.equals(result);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void resolveApi(String className) {
        try {
            Class<?> apiClass = Class.forName(className);
            Method getInstance = apiClass.getMethod("getInstance");
            Object instance = getInstance.invoke(null);
            if (instance != null) {
                Method inUse = apiClass.getMethod("isShaderPackInUse");
                irisApiInstance = instance;
                isShaderPackInUseMethod = inUse;
            }
        } catch (Throwable ignored) {
            // Iris/Oculus not installed or API class not present
        }
    }
}
