package dev.itsrealperson.vision_goggles.api;

/**
 * Canonical rank constants and formatting helpers for Modification Station minigames.
 *
 * @since 2.1.0
 */
public final class AssemblyRank {
    public static final byte C = 0;
    public static final byte B = 1;
    public static final byte A = 2;
    public static final byte S = 3;

    private AssemblyRank() {
    }

    /**
     * Converts a rank byte into its display letter ({@code "C"}, {@code "B"}, {@code "A"}, or {@code "S"}).
     *
     * @param rank rank byte
     * @return single-letter rank string
     */
    public static String letter(byte rank) {
        return switch (rank) {
            case S -> "S";
            case A -> "A";
            case B -> "B";
            default -> "C";
        };
    }
}
