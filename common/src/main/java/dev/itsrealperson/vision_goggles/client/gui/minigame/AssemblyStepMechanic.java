package dev.itsrealperson.vision_goggles.client.gui.minigame;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * Pluggable Step 2 / Step 3 mechanic for newer {@link dev.itsrealperson.vision_goggles.api.AssemblyMinigameType}
 * variants hosted by {@link GoggleAssemblyMinigame}.
 */
public interface AssemblyStepMechanic {

    /** Returns {@code true} if this mechanic owns logic/rendering for the given step. */
    boolean handlesStep(GoggleAssemblyMinigame.Step step);

    /** Returns {@code true} once the given step has been completed and should advance. */
    boolean isStepComplete(GoggleAssemblyMinigame.Step step);

    /** Called once when the minigame starts or resets. */
    default void init(MechanicContext ctx) {}

    /** Called when a deterministic test seed is assigned via {@link GoggleAssemblyMinigame#setCalibrationSeed(long)}. */
    default void onSeedChanged(long seed, MechanicContext ctx) {}

    /** Per-frame update while {@code step} is active. */
    void update(GoggleAssemblyMinigame.Step step, float dt, MechanicContext ctx);

    /** Renders the mechanic inside the modal work area (modal origin at {@code (mx, my)}). */
    void render(GoggleAssemblyMinigame.Step step, GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY, MechanicContext ctx);

    /** Modal-local click event ({@code lx, ly} relative to modal top-left). */
    default boolean mouseClicked(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        return true;
    }

    /** Modal-local drag event ({@code lx, ly} relative to modal top-left). */
    default boolean mouseDragged(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        return true;
    }

    /** Modal-local mouse release event ({@code lx, ly} relative to modal top-left). */
    default boolean mouseReleased(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        return true;
    }

    /** Key press event while {@code step} is active (ESC is handled by the host). */
    default boolean keyPressed(GoggleAssemblyMinigame.Step step, int keyCode, int scanCode, int modifiers, MechanicContext ctx) {
        return false;
    }

    /** Key release event while {@code step} is active. */
    default boolean keyReleased(GoggleAssemblyMinigame.Step step, int keyCode, int scanCode, int modifiers, MechanicContext ctx) {
        return false;
    }

    /** Normalized accuracy in {@code [0.0, 1.0]} fed into {@code RankCalculator.compute}. */
    double getAccuracy();

    /** Mistake count fed into {@code RankCalculator.compute}. */
    int getMistakes();

    /** Optional translation key override for the top stepper label of {@code step}. */
    @Nullable
    default String getStepLabelKey(GoggleAssemblyMinigame.Step step) {
        return null;
    }

    /** Optional translation key override for the P5 phase transition card when entering {@code step}. */
    @Nullable
    default String getPhaseCardKey(GoggleAssemblyMinigame.Step step) {
        return null;
    }

    /** Optional English fallback text for the P5 phase transition card when entering {@code step}. */
    @Nullable
    default String getPhaseCardFallback(GoggleAssemblyMinigame.Step step) {
        return null;
    }

    /** Optional footer hint component override for {@code step}. */
    @Nullable
    default Component getFooterHint(GoggleAssemblyMinigame.Step step) {
        return null;
    }
}
