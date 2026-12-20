package dev.itsrealperson.vision_core.client.gui.minigame;

/**
 * Pure rank calculation helper for assembly and maintenance minigames.
 *
 * <p>Ranks are encoded as {@code byte} values matching {@code AssemblyRank}:
 * {@code 0 = C}, {@code 1 = B}, {@code 2 = A}, {@code 3 = S}.</p>
 */
public final class RankCalculator {
    public static final byte RANK_C = 0;
    public static final byte RANK_B = 1;
    public static final byte RANK_A = 2;
    public static final byte RANK_S = 3;

    private RankCalculator() {
    }

    /**
     * Computes a deterministic rank byte from normalized accuracy and mistake count.
     *
     * <ul>
     *   <li>{@code S (3)}: {@code accuracy >= 0.92 && mistakes == 0}</li>
     *   <li>{@code A (2)}: {@code accuracy >= 0.80 && mistakes <= 1}</li>
     *   <li>{@code B (1)}: {@code accuracy >= 0.60 && mistakes <= 3}</li>
     *   <li>{@code C (0)}: otherwise (including {@code NaN} or non-finite accuracy)</li>
     * </ul>
     *
     * @param accuracy normalized accuracy in {@code [0.0, 1.0]}
     * @param mistakes number of mistakes made during the minigame (negative values clamped to {@code 0})
     * @return rank byte in {@code [0, 3]}
     */
    public static byte compute(double accuracy, int mistakes) {
        if (!Double.isFinite(accuracy)) {
            return RANK_C;
        }
        int clampedMistakes = Math.max(0, mistakes);
        if (accuracy >= 0.92 && clampedMistakes == 0) {
            return RANK_S;
        }
        if (accuracy >= 0.80 && clampedMistakes <= 1) {
            return RANK_A;
        }
        if (accuracy >= 0.60 && clampedMistakes <= 3) {
            return RANK_B;
        }
        return RANK_C;
    }
}
