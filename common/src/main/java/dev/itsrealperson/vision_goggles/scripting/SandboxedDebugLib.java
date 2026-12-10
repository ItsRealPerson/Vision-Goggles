package dev.itsrealperson.vision_goggles.scripting;

import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.DebugLib;

public class SandboxedDebugLib extends DebugLib {
    public static final int MAX_INSTRUCTIONS = 100_000;
    public static final long MAX_HEAP_DELTA = 96L * 1024 * 1024;
    public static final long DEFAULT_TIMEOUT_MS = 50L;
    public static final long LOAD_TIMEOUT_MS = 250L;

    private static final ThreadLocal<Integer> INSTRUCTION_COUNT = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Long> MEM_BASE = ThreadLocal.withInitial(() -> 0L);
    private static final ThreadLocal<Long> DEADLINE_NANOS = ThreadLocal.withInitial(() -> Long.MAX_VALUE);

    public static class ScriptQuotaExceededError extends Error {
        public ScriptQuotaExceededError(String message) {
            super(message);
        }
    }

    private static long usedHeapBytes() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    public static void resetInstructionCount() {
        resetInstructionCount(DEFAULT_TIMEOUT_MS);
    }

    public static void resetInstructionCount(long millis) {
        INSTRUCTION_COUNT.set(0);
        MEM_BASE.set(usedHeapBytes());
        long clampedMs = Math.max(1L, millis);
        DEADLINE_NANOS.set(System.nanoTime() + clampedMs * 1_000_000L);
        LuaBudget.reset();
    }

    public static void checkDeadline() {
        if (System.nanoTime() > DEADLINE_NANOS.get()) {
            INSTRUCTION_COUNT.set(0);
            throw new ScriptQuotaExceededError("La ejecución del script excedió el tiempo límite permitido.");
        }
    }

    @Override
    public void onInstruction(int pc, Varargs varargs, int top) {
        int count = INSTRUCTION_COUNT.get() + 1;
        if (count > MAX_INSTRUCTIONS) {
            INSTRUCTION_COUNT.set(0);
            throw new ScriptQuotaExceededError("La ejecución del script excedió el límite de " + MAX_INSTRUCTIONS + " instrucciones (posible bucle infinito o DoS).");
        }
        if ((count & 3) == 0) {
            long delta = usedHeapBytes() - MEM_BASE.get();
            if (delta > MAX_HEAP_DELTA) {
                INSTRUCTION_COUNT.set(0);
                throw new ScriptQuotaExceededError("La ejecución del script excedió el límite de memoria (" + (MAX_HEAP_DELTA / (1024 * 1024)) + " MB).");
            }
        }
        if ((count & 15) == 0) {
            checkDeadline();
        }
        INSTRUCTION_COUNT.set(count);
        super.onInstruction(pc, varargs, top);
    }
}
