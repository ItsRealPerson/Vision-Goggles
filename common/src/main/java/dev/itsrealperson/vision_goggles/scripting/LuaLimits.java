package dev.itsrealperson.vision_goggles.scripting;

import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;

import java.nio.charset.StandardCharsets;

/**
 * Hardening wrappers for LuaJ's {@code string} library to prevent memory exhaustion
 * via {@code string.rep} and catastrophic backtracking (ReDoS) via Lua pattern matching.
 */
public final class LuaLimits {

    public static final int MAX_REP_RESULT_BYTES = 64 * 1024;
    public static final int MAX_PATTERN_SUBJECT = 128;
    public static final int MAX_PATTERN_LENGTH = 32;
    public static final int MAX_PATTERN_QUANTIFIERS = 2;

    private LuaLimits() {
    }

    /**
     * Installs bounded wrappers for {@code string.rep}, {@code string.find}, {@code string.match},
     * {@code string.gmatch}, and {@code string.gsub} on the existing {@code string} table,
     * and removes {@code string.dump}. Does NOT touch {@code string.format}.
     */
    public static void install(Globals globals) {
        if (globals == null) {
            return;
        }
        LuaValue strVal = globals.get("string");
        if (!strVal.istable()) {
            return;
        }
        LuaTable strTable = strVal.checktable();

        // P1-a: disable bytecode dumping
        strTable.set("dump", LuaValue.NIL);

        final LuaValue origRep = strTable.get("rep");
        if (origRep.isfunction()) {
            strTable.set("rep", new VarArgFunction() {
                @Override
                public Varargs invoke(Varargs args) {
                    String s = args.checkjstring(1);
                    int n = args.checkint(2);
                    String sep = args.optjstring(3, "");
                    if (n > 0) {
                        long sBytes = s.getBytes(StandardCharsets.UTF_8).length;
                        long sepBytes = sep.getBytes(StandardCharsets.UTF_8).length;
                        long totalBytes = sBytes * (long) n + sepBytes * (long) (n - 1);
                        if (totalBytes > MAX_REP_RESULT_BYTES) {
                            throw new LuaError("string.rep excede el límite de " + MAX_REP_RESULT_BYTES + " bytes.");
                        }
                    }
                    return origRep.invoke(args);
                }
            });
        }

        final LuaValue origFind = strTable.get("find");
        if (origFind.isfunction()) {
            strTable.set("find", new VarArgFunction() {
                @Override
                public Varargs invoke(Varargs args) {
                    boolean plain = args.optboolean(4, false);
                    if (!plain) {
                        validatePattern(args.checkjstring(1), args.checkjstring(2), "string.find");
                    }
                    Varargs res = origFind.invoke(args);
                    SandboxedDebugLib.checkDeadline();
                    return res;
                }
            });
        }

        final LuaValue origMatch = strTable.get("match");
        if (origMatch.isfunction()) {
            strTable.set("match", new VarArgFunction() {
                @Override
                public Varargs invoke(Varargs args) {
                    validatePattern(args.checkjstring(1), args.checkjstring(2), "string.match");
                    Varargs res = origMatch.invoke(args);
                    SandboxedDebugLib.checkDeadline();
                    return res;
                }
            });
        }

        final LuaValue origGmatch = strTable.get("gmatch");
        if (origGmatch.isfunction()) {
            strTable.set("gmatch", new VarArgFunction() {
                @Override
                public Varargs invoke(Varargs args) {
                    validatePattern(args.checkjstring(1), args.checkjstring(2), "string.gmatch");
                    Varargs res = origGmatch.invoke(args);
                    SandboxedDebugLib.checkDeadline();
                    return res;
                }
            });
        }

        final LuaValue origGsub = strTable.get("gsub");
        if (origGsub.isfunction()) {
            strTable.set("gsub", new VarArgFunction() {
                @Override
                public Varargs invoke(Varargs args) {
                    validatePattern(args.checkjstring(1), args.checkjstring(2), "string.gsub");
                    Varargs res = origGsub.invoke(args);
                    SandboxedDebugLib.checkDeadline();
                    return res;
                }
            });
        }
    }

    public static void validatePattern(String subject, String pattern, String fnName) {
        if (subject.length() > MAX_PATTERN_SUBJECT) {
            throw new LuaError(fnName + ": la cadena de entrada excede el límite de " + MAX_PATTERN_SUBJECT + " caracteres.");
        }
        if (pattern.length() > MAX_PATTERN_LENGTH) {
            throw new LuaError(fnName + ": el patrón excede el límite de " + MAX_PATTERN_LENGTH + " caracteres.");
        }
        int quantifiers = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '%') {
                i++; // skip escaped character
                continue;
            }
            if (c == '*' || c == '+' || c == '-' || c == '?') {
                quantifiers++;
                if (quantifiers > MAX_PATTERN_QUANTIFIERS) {
                    throw new LuaError(fnName + ": el patrón excede el límite de " + MAX_PATTERN_QUANTIFIERS + " cuantificadores.");
                }
            }
        }
    }
}
