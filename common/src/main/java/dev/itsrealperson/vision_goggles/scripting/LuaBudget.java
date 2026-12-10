package dev.itsrealperson.vision_goggles.scripting;

/**
 * Per-callback native API cost budget for Lua scripts to prevent expensive host-side
 * operations (e.g. {@code world.scanBlocks}, {@code world.getEntitiesInRadius},
 * {@code sound.play*}) from freezing the client inside a single callback.
 */
public final class LuaBudget {

    public static final int PER_CALLBACK_LIMIT = 250_000;
    private static final ThreadLocal<Integer> SPENT = ThreadLocal.withInitial(() -> 0);

    private LuaBudget() {
    }

    public static void reset() {
        SPENT.set(0);
    }

    public static int getSpent() {
        return SPENT.get();
    }

    public static void charge(int cost) {
        if (cost <= 0) {
            return;
        }
        long next = (long) SPENT.get() + (long) cost;
        if (next > PER_CALLBACK_LIMIT) {
            SPENT.set(0);
            throw new SandboxedDebugLib.ScriptQuotaExceededError(
                    "El script excedió el presupuesto de API por callback (" + PER_CALLBACK_LIMIT + ")."
            );
        }
        SPENT.set((int) next);
    }
}
