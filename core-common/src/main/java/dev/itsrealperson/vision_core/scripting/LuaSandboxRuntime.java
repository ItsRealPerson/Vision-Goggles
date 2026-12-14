package dev.itsrealperson.vision_core.scripting;

import dev.itsrealperson.vision_core.VisionCore;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.ZeroArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Shared, hardened LuaJ 3.0.1 sandbox runtime provided by Vision Core.
 *
 * <p><b>Side:</b> Common (server-safe; never imports {@code net.minecraft.client.*}). Consumer mods
 * register their own client/common globals via {@link #registerGlobalsCustomizer(Consumer)} or
 * {@link #registerGlobalTable(String, Map)}.</p>
 */
public final class LuaSandboxRuntime {

    /**
     * Unified lock guarding the live session {@link Globals} and all callbacks executing against it.
     */
    public static final ReentrantLock LOCK = new ReentrantLock();

    private static volatile Globals globals;
    private static final Map<String, Map<String, Object>> EXTERNAL_GLOBAL_TABLES = new ConcurrentHashMap<>();
    private static final List<Consumer<Globals>> GLOBALS_CUSTOMIZERS = new CopyOnWriteArrayList<>();

    private LuaSandboxRuntime() {
    }

    /**
     * Registers a customizer invoked whenever a new sandboxed {@link Globals} environment is created
     * (both session {@link #reinit()} and disposable validation/{@link #executeString(String)} VMs).
     *
     * <p>Customizers run after base sandbox hardening and before external addon global tables.</p>
     */
    public static void registerGlobalsCustomizer(Consumer<Globals> customizer) {
        if (customizer != null && !GLOBALS_CUSTOMIZERS.contains(customizer)) {
            GLOBALS_CUSTOMIZERS.add(customizer);
        }
    }

    public static void init() {
        reinit();
    }

    /**
     * Re-initializes the shared session {@link Globals} from scratch so no globals,
     * metatables, or closures leak across server/local sessions.
     */
    public static void reinit() {
        LOCK.lock();
        try {
            globals = createSandboxedGlobals();
            VisionCore.LOGGER.info("[Vision Core] LuaSandboxRuntime initialized successfully with sandbox protection.");
        } catch (Exception e) {
            VisionCore.LOGGER.error("[Vision Core] Failed to initialize LuaSandboxRuntime: {}", e.getMessage(), e);
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Builds a fresh, fully sandboxed {@link Globals} instance. Used both for session
     * initialization ({@link #reinit()}) and as a disposable environment for validation
     * and ad-hoc script execution.
     */
    public static Globals createSandboxedGlobals() {
        Globals g = JsePlatform.standardGlobals();
        patchStringFormat(g);
        LuaLimits.install(g);

        // Enforce instruction count, memory, and wall-clock hooks
        SandboxedDebugLib debugLib = new SandboxedDebugLib();
        g.load(debugLib);

        // Sanitize globals: nullify dangerous tables and functions
        g.set("luajava", LuaValue.NIL);
        g.set("package", LuaValue.NIL);
        g.set("require", LuaValue.NIL);
        g.set("io", LuaValue.NIL);
        g.set("loadfile", LuaValue.NIL);
        g.set("dofile", LuaValue.NIL);
        g.set("load", LuaValue.NIL);
        g.set("loadstring", LuaValue.NIL);
        g.set("debug", LuaValue.NIL);
        g.set("collectgarbage", LuaValue.NIL);
        g.set("coroutine", LuaValue.NIL);

        // Sanitize 'os' table: retain only safe clock/time functions
        LuaValue os = g.get("os");
        if (os.istable()) {
            LuaTable safeOs = new LuaTable();
            safeOs.set("clock", os.get("clock"));
            safeOs.set("time", os.get("time"));
            safeOs.set("difftime", os.get("difftime"));
            safeOs.set("date", os.get("date"));
            g.set("os", safeOs);
        }

        // Default utility globals (may be overridden by registered customizers)
        g.set("getTime", new ZeroArgFunction() {
            @Override
            public LuaValue call() {
                return LuaValue.valueOf(System.currentTimeMillis() / 1000.0);
            }
        });

        g.set("printLog", new OneArgFunction() {
            @Override
            public LuaValue call(LuaValue arg) {
                VisionCore.LOGGER.info("[Vision Core Lua] {}", arg.tojstring());
                return LuaValue.NIL;
            }
        });

        // Allow host mods (e.g. Vision Goggles) to attach client/domain APIs
        for (Consumer<Globals> customizer : GLOBALS_CUSTOMIZERS) {
            try {
                customizer.accept(g);
            } catch (Throwable t) {
                VisionCore.LOGGER.error("[Vision Core] Failed to apply Lua globals customizer: {}", t.getMessage());
            }
        }

        // Re-apply any external global tables registered by addon mods
        for (Map.Entry<String, Map<String, Object>> entry : EXTERNAL_GLOBAL_TABLES.entrySet()) {
            applyGlobalTableToGlobals(g, entry.getKey(), entry.getValue());
        }

        return g;
    }

    public static Globals getGlobals() {
        Globals g = globals;
        if (g == null) {
            LOCK.lock();
            try {
                g = globals;
                if (g == null) {
                    reinit();
                    g = globals;
                }
            } finally {
                LOCK.unlock();
            }
        }
        return g;
    }

    /**
     * Registers a global Lua table using standard Java types ({@link Map}, {@link Supplier}, {@link Function})
     * so external addon mods never need to link directly against {@code org.luaj.vm2.*} (which is shaded and
     * relocated in production JARs).
     */
    public static void registerGlobalTable(String tableName, Map<String, Object> members) {
        if (tableName == null || tableName.isBlank() || members == null) {
            return;
        }
        EXTERNAL_GLOBAL_TABLES.put(tableName, members);
        LOCK.lock();
        try {
            Globals g = getGlobals();
            if (g != null) {
                applyGlobalTableToGlobals(g, tableName, members);
            }
        } finally {
            LOCK.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    private static void applyGlobalTableToGlobals(Globals g, String tableName, Map<String, Object> members) {
        LuaTable table = new LuaTable();
        for (Map.Entry<String, Object> entry : members.entrySet()) {
            String key = entry.getKey();
            Object val = entry.getValue();
            if (key == null || val == null) continue;
            if (val instanceof Supplier<?> supplier) {
                table.set(key, new ZeroArgFunction() {
                    @Override
                    public LuaValue call() {
                        try {
                            return toLuaValue(supplier.get());
                        } catch (Throwable t) {
                            return LuaValue.NIL;
                        }
                    }
                });
            } else if (val instanceof Function<?, ?> fn) {
                Function<Object, Object> rawFn = (Function<Object, Object>) fn;
                table.set(key, new OneArgFunction() {
                    @Override
                    public LuaValue call(LuaValue arg) {
                        try {
                            return toLuaValue(rawFn.apply(fromLuaValue(arg)));
                        } catch (Throwable t) {
                            return LuaValue.NIL;
                        }
                    }
                });
            } else {
                table.set(key, toLuaValue(val));
            }
        }
        g.set(tableName, table);
    }

    public static Object fromLuaValue(LuaValue v) {
        if (v == null || v.isnil()) return null;
        if (v.isboolean()) return v.toboolean();
        if (v.isnumber()) return v.todouble();
        if (v.isstring()) return v.tojstring();
        return v.tojstring();
    }

    public static LuaValue toLuaValue(Object obj) {
        if (obj == null) return LuaValue.NIL;
        if (obj instanceof LuaValue lv) return lv;
        if (obj instanceof Boolean b) return LuaValue.valueOf(b);
        if (obj instanceof Integer i) return LuaValue.valueOf(i);
        if (obj instanceof Long l) return LuaValue.valueOf(l.doubleValue());
        if (obj instanceof Float f) return LuaValue.valueOf(f.doubleValue());
        if (obj instanceof Double d) return LuaValue.valueOf(d);
        if (obj instanceof Number n) return LuaValue.valueOf(n.doubleValue());
        if (obj instanceof String s) return LuaValue.valueOf(s);
        if (obj instanceof Map<?, ?> map) {
            LuaTable t = new LuaTable();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() != null) {
                    t.set(String.valueOf(e.getKey()), toLuaValue(e.getValue()));
                }
            }
            return t;
        }
        if (obj instanceof List<?> list) {
            LuaTable t = new LuaTable();
            for (int i = 0; i < list.size(); i++) {
                t.set(i + 1, toLuaValue(list.get(i)));
            }
            return t;
        }
        return LuaValue.valueOf(String.valueOf(obj));
    }

    public static LuaValue executeString(String code) {
        try {
            Globals disposable = createSandboxedGlobals();
            SandboxedDebugLib.resetInstructionCount();
            LuaValue chunk = disposable.load(code);
            return chunk.call();
        } catch (LuaError error) {
            VisionCore.LOGGER.error("[Vision Core Lua Error] {}", error.getMessage());
            return LuaValue.valueOf("ERROR: " + error.getMessage());
        } catch (Throwable e) {
            VisionCore.LOGGER.error("[Vision Core Lua Error/Exception] {}", e.getMessage());
            return LuaValue.valueOf("ERROR: " + e.getMessage());
        }
    }

    /**
     * Parses a hex color string ({@code #RRGGBB} or {@code #AARRGGBB}) into a packed ARGB int,
     * defaulting to opaque white ({@code 0xFFFFFFFF}) on null or invalid input.
     */
    public static int parseColor(String hex) {
        if (hex == null || hex.isEmpty()) return 0xFFFFFFFF;
        try {
            String clean = hex.startsWith("#") ? hex.substring(1) : hex;
            if (clean.length() == 6) {
                return (int) (0xFF000000L | Long.parseLong(clean, 16));
            } else if (clean.length() == 8) {
                return (int) Long.parseLong(clean, 16);
            }
        } catch (Exception ignored) {
        }
        return 0xFFFFFFFF;
    }

    /**
     * LuaJ 3.0.1's built-in StringLib ignores floating-point precision in {@code string.format}
     * (e.g. {@code "%.0fm"} formats {@code 25.557666} as {@code "25.557666361660257m"}).
     * Replace {@code string.format} with a Locale.ROOT formatter preserving Lua semantics
     * and rejecting excessive width/precision (&gt; 99).
     */
    public static void patchStringFormat(Globals g) {
        LuaValue strVal = g.get("string");
        if (!strVal.istable()) return;
        LuaTable strTable = strVal.checktable();
        final LuaValue origFormat = strTable.get("format");

        strTable.set("format", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                String fmt = args.checkjstring(1);
                StringBuilder sb = new StringBuilder(fmt.length() + 16);
                int argIdx = 2;
                int i = 0;
                int len = fmt.length();

                while (i < len) {
                    int pct = fmt.indexOf('%', i);
                    if (pct < 0) {
                        sb.append(fmt, i, len);
                        break;
                    }
                    sb.append(fmt, i, pct);
                    if (pct + 1 >= len) {
                        throw new LuaError("invalid option '%' to 'format'");
                    }
                    char next = fmt.charAt(pct + 1);
                    if (next == '%') {
                        sb.append('%');
                        i = pct + 2;
                        continue;
                    }

                    int pos = pct + 1;
                    StringBuilder flags = new StringBuilder();
                    while (pos < len && "-+ #0".indexOf(fmt.charAt(pos)) >= 0) {
                        flags.append(fmt.charAt(pos++));
                    }
                    StringBuilder width = new StringBuilder();
                    while (pos < len && Character.isDigit(fmt.charAt(pos))) {
                        width.append(fmt.charAt(pos++));
                    }
                    StringBuilder prec = new StringBuilder();
                    boolean hasPrec = false;
                    if (pos < len && fmt.charAt(pos) == '.') {
                        hasPrec = true;
                        pos++;
                        while (pos < len && Character.isDigit(fmt.charAt(pos))) {
                            prec.append(fmt.charAt(pos++));
                        }
                        if (prec.length() == 0) {
                            prec.append('0');
                        }
                    }
                    if (width.length() > 2 || prec.length() > 2) {
                        throw new LuaError("string.format: ancho/precisión excede 99");
                    }
                    if (pos >= len) {
                        throw new LuaError("invalid conversion to 'format'");
                    }
                    char conv = fmt.charAt(pos++);
                    if (argIdx > args.narg()) {
                        throw new LuaError("bad argument #" + argIdx + " to 'format' (no value)");
                    }

                    StringBuilder spec = new StringBuilder("%").append(flags).append(width);
                    try {
                        switch (conv) {
                            case 'd': case 'i': {
                                long v = (long) args.checkdouble(argIdx++);
                                if (hasPrec && width.length() == 0 && flags.indexOf("0") < 0) {
                                    spec = new StringBuilder("%").append(flags).append('0').append(prec);
                                }
                                spec.append('d');
                                sb.append(String.format(Locale.ROOT, spec.toString(), v));
                                break;
                            }
                            case 'u': {
                                long v = (long) args.checkdouble(argIdx++);
                                if (v < 0) v = v & 0xFFFFFFFFL;
                                if (hasPrec && width.length() == 0 && flags.indexOf("0") < 0) {
                                    spec = new StringBuilder("%").append(flags).append('0').append(prec);
                                }
                                spec.append('d');
                                sb.append(String.format(Locale.ROOT, spec.toString(), v));
                                break;
                            }
                            case 'o': case 'x': case 'X': {
                                long v = (long) args.checkdouble(argIdx++);
                                if (hasPrec && width.length() == 0 && flags.indexOf("0") < 0) {
                                    spec = new StringBuilder("%").append(flags).append('0').append(prec);
                                }
                                spec.append(conv);
                                sb.append(String.format(Locale.ROOT, spec.toString(), v));
                                break;
                            }
                            case 'f': case 'e': case 'E': case 'g': case 'G': {
                                if (hasPrec) spec.append('.').append(prec);
                                spec.append(conv);
                                double v = args.checkdouble(argIdx++);
                                sb.append(String.format(Locale.ROOT, spec.toString(), v));
                                break;
                            }
                            case 'c': {
                                int ch = (int) args.checkdouble(argIdx++);
                                spec.append('c');
                                sb.append(String.format(Locale.ROOT, spec.toString(), (char) ch));
                                break;
                            }
                            case 's': {
                                LuaValue v = args.arg(argIdx++);
                                String s = v.isstring() ? v.tojstring() : g.get("tostring").call(v).tojstring();
                                if (flags.length() == 0 && width.length() == 0 && !hasPrec) {
                                    sb.append(s);
                                } else {
                                    if (hasPrec) spec.append('.').append(prec);
                                    spec.append('s');
                                    sb.append(String.format(Locale.ROOT, spec.toString(), s));
                                }
                                break;
                            }
                            case 'q': {
                                LuaValue v = args.arg(argIdx++);
                                if (!origFormat.isnil()) {
                                    sb.append(origFormat.call(LuaValue.valueOf("%q"), v).tojstring());
                                } else {
                                    String raw = v.tojstring().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\\n");
                                    sb.append('"').append(raw).append('"');
                                }
                                break;
                            }
                            default:
                                throw new LuaError("invalid option '%" + conv + "' to 'format'");
                        }
                    } catch (LuaError le) {
                        throw le;
                    } catch (Exception ex) {
                        throw new LuaError("invalid format specifier '%" + conv + "': " + ex.getMessage());
                    }
                    i = pos;
                }
                return LuaValue.valueOf(sb.toString());
            }
        });
    }
}
