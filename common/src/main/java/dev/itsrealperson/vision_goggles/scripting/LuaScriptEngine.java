package dev.itsrealperson.vision_goggles.scripting;

import dev.architectury.platform.Platform;
import dev.itsrealperson.vision_core.scripting.LuaSandboxRuntime;
import dev.itsrealperson.vision_goggles.Vision_goggles;
import net.fabricmc.api.EnvType;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.ZeroArgFunction;

import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Vision Goggles scripting facade backed directly by Vision Core's {@link LuaSandboxRuntime}.
 * Registers Vision Goggles-specific globals ({@code getTime}, {@code printLog}, and client APIs
 * via {@code LuaClientBridge}) on every sandboxed {@link Globals} instance without duplicating
 * sandbox hardening or LuaJ lifecycle logic.
 */
public class LuaScriptEngine {

    /**
     * Unified lock guarding the live session {@link Globals} and all callbacks executing against it.
     * Lock ordering: {@code LuaModuleManager.class} monitor -> {@code LuaScriptEngine.LOCK} (never reversed).
     */
    public static final ReentrantLock LOCK = LuaSandboxRuntime.LOCK;

    private static volatile java.lang.reflect.Method cachedGetClientTimeMethod;
    private static volatile boolean getClientTimeResolved = false;

    static {
        LuaSandboxRuntime.registerGlobalsCustomizer(LuaScriptEngine::configureVisionGogglesGlobals);
    }

    private static java.lang.reflect.Method getClientTimeMethod() {
        if (!getClientTimeResolved) {
            try {
                Class<?> bridge = Class.forName("dev.itsrealperson.vision_goggles.client.scripting.LuaClientBridge");
                cachedGetClientTimeMethod = bridge.getMethod("getClientTime");
            } catch (Throwable ignored) {
                cachedGetClientTimeMethod = null;
            }
            getClientTimeResolved = true;
        }
        return cachedGetClientTimeMethod;
    }

    private static boolean isClientEnv() {
        try {
            return Platform.getEnv() == EnvType.CLIENT;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void configureVisionGogglesGlobals(Globals g) {
        g.set("getTime", new ZeroArgFunction() {
            @Override
            public LuaValue call() {
                if (isClientEnv()) {
                    try {
                        java.lang.reflect.Method m = getClientTimeMethod();
                        if (m != null) {
                            return LuaValue.valueOf((Double) m.invoke(null));
                        }
                    } catch (Throwable ignored) {
                    }
                }
                return LuaValue.valueOf(System.currentTimeMillis() / 1000.0);
            }
        });

        g.set("printLog", new OneArgFunction() {
            @Override
            public LuaValue call(LuaValue arg) {
                Vision_goggles.LOGGER.info("[Vision Goggles Lua] " + arg.tojstring());
                return LuaValue.NIL;
            }
        });

        // Register client-specific sub-APIs only if running on a client environment
        if (isClientEnv()) {
            try {
                Class<?> bridge = Class.forName("dev.itsrealperson.vision_goggles.client.scripting.LuaClientBridge");
                bridge.getMethod("registerClientApis", Globals.class).invoke(null, g);
            } catch (Throwable t) {
                Vision_goggles.LOGGER.error("[Vision Goggles] Failed to register client Lua APIs: " + t.getMessage());
            }
        }
    }

    public static void init() {
        LuaSandboxRuntime.init();
    }

    public static void reinit() {
        LuaSandboxRuntime.reinit();
    }

    public static Globals createSandboxedGlobals() {
        return LuaSandboxRuntime.createSandboxedGlobals();
    }

    public static Globals getGlobals() {
        return LuaSandboxRuntime.getGlobals();
    }

    public static void registerGlobalTable(String tableName, Map<String, Object> members) {
        LuaSandboxRuntime.registerGlobalTable(tableName, members);
    }

    public static Object fromLuaValue(LuaValue v) {
        return LuaSandboxRuntime.fromLuaValue(v);
    }

    public static LuaValue toLuaValue(Object obj) {
        return LuaSandboxRuntime.toLuaValue(obj);
    }

    public static LuaValue executeString(String code) {
        return LuaSandboxRuntime.executeString(code);
    }

    public static void patchStringFormat(Globals g) {
        LuaSandboxRuntime.patchStringFormat(g);
    }
}
