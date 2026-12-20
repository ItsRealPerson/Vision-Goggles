package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import org.jetbrains.annotations.Nullable;

/**
 * Factory creating pluggable {@link AssemblyStepMechanic} instances for newer
 * {@link AssemblyMinigameType} variants.
 *
 * <p>Legacy variants ({@link AssemblyMinigameType#GOGGLES}, {@link AssemblyMinigameType#FLASHLIGHT},
 * {@link AssemblyMinigameType#DRONE}, {@link AssemblyMinigameType#DATALINK}) return {@code null}
 * so {@link GoggleAssemblyMinigame} executes its built-in paths unchanged.</p>
 */
public final class AssemblyMechanics {

    private AssemblyMechanics() {
    }

    @Nullable
    public static AssemblyStepMechanic create(AssemblyMinigameType type, MechanicContext context) {
        return null;
    }
}
