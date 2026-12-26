package dev.itsrealperson.vision_goggles.api;

/**
 * Declarative specification of the assembly minigame parameters for a
 * {@link dev.itsrealperson.vision_goggles.recipe.StationBlueprints.Blueprint}.
 *
 * @param type                 minigame flow type (defaults to {@link AssemblyMinigameType#GOGGLES} if {@code null})
 * @param requiredCalibrations number of Step 3 calibration/lock targets (clamped to {@code >= 1})
 * @param minSessionTicks      minimum server session duration in ticks ({@code 0} uses the default server formula)
 * @since 2.1.0
 */
public record AssemblyMinigameSpec(
        AssemblyMinigameType type,
        int requiredCalibrations,
        int minSessionTicks
) {
    public AssemblyMinigameSpec {
        type = (type != null) ? type : AssemblyMinigameType.GOGGLES;
        requiredCalibrations = Math.max(1, requiredCalibrations);
        minSessionTicks = Math.max(0, minSessionTicks);
    }

    /**
     * Creates a spec using the default server session duration formula ({@code minSessionTicks = 0}).
     *
     * @param type                 minigame flow type
     * @param requiredCalibrations number of Step 3 calibration targets (clamped to {@code >= 1})
     * @return new {@link AssemblyMinigameSpec}
     */
    public static AssemblyMinigameSpec of(AssemblyMinigameType type, int requiredCalibrations) {
        return new AssemblyMinigameSpec(type, Math.max(1, requiredCalibrations), 0);
    }
}
