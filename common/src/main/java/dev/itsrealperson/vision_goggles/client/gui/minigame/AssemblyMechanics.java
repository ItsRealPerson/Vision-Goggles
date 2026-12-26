package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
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

    /**
     * Creates a single-step mechanic for the given {@code type} and 1-based {@code stepIndex}
     * ({@code 2} = Step 2 / SOLDER, {@code 3} = Step 3 / CALIBRATE).
     */
    @Nullable
    public static AssemblyStepMechanic create(
            AssemblyMinigameType type,
            int stepIndex,
            @Nullable GoggleAssemblyMinigame.BlueprintVisualProfile profile) {
        if (type == AssemblyMinigameType.ORDNANCE) {
            if (stepIndex == 2) {
                return new OrdnanceDoseMechanic(profile);
            }
            if (stepIndex == 3) {
                return new OrdnanceFuseMechanic(profile);
            }
        }
        if (type == AssemblyMinigameType.CAMERA) {
            if (stepIndex == 2) {
                return new PtzCalibrationMechanic(profile);
            }
            // Step 3 reuses standard optical lens CALIBRATE in GoggleAssemblyMinigame
            return null;
        }
        if (type == AssemblyMinigameType.ANTENNA) {
            if (stepIndex == 2) {
                return new AntennaDishMechanic(profile);
            }
            // Step 3 reuses standard RF FREQUENCY CALIBRATE in GoggleAssemblyMinigame
            return null;
        }
        return null;
    }

    /**
     * Creates the combined Step 2 + Step 3 mechanic adapter for {@link GoggleAssemblyMinigame}.
     */
    @Nullable
    public static AssemblyStepMechanic create(AssemblyMinigameType type, MechanicContext context) {
        GoggleAssemblyMinigame.BlueprintVisualProfile profile = (context != null) ? context.profile() : null;
        AssemblyStepMechanic step2 = create(type, 2, profile);
        AssemblyStepMechanic step3 = create(type, 3, profile);
        if (step2 == null && step3 == null) {
            return null;
        }
        return new CompositeStepMechanic(step2, step3);
    }

    /**
     * Routes Step 2 ({@link GoggleAssemblyMinigame.Step#SOLDER}) and Step 3
     * ({@link GoggleAssemblyMinigame.Step#CALIBRATE}) to their dedicated per-step mechanics
     * with zero per-frame allocations.
     */
    public static final class CompositeStepMechanic implements AssemblyStepMechanic {
        @Nullable private final AssemblyStepMechanic step2;
        @Nullable private final AssemblyStepMechanic step3;

        public CompositeStepMechanic(@Nullable AssemblyStepMechanic step2, @Nullable AssemblyStepMechanic step3) {
            this.step2 = step2;
            this.step3 = step3;
        }

        @Nullable
        public AssemblyStepMechanic getStep2Mechanic() {
            return step2;
        }

        @Nullable
        public AssemblyStepMechanic getStep3Mechanic() {
            return step3;
        }

        @Nullable
        private AssemblyStepMechanic forStep(GoggleAssemblyMinigame.Step step) {
            if (step == GoggleAssemblyMinigame.Step.SOLDER) return step2;
            if (step == GoggleAssemblyMinigame.Step.CALIBRATE) return step3;
            return null;
        }

        @Override
        public boolean handlesStep(GoggleAssemblyMinigame.Step step) {
            AssemblyStepMechanic m = forStep(step);
            return m != null && m.handlesStep(step);
        }

        @Override
        public boolean isStepComplete(GoggleAssemblyMinigame.Step step) {
            AssemblyStepMechanic m = forStep(step);
            return m != null && m.isStepComplete(step);
        }

        @Override
        public void init(MechanicContext ctx) {
            if (step2 != null) step2.init(ctx);
            if (step3 != null) step3.init(ctx);
        }

        @Override
        public void onSeedChanged(long seed, MechanicContext ctx) {
            if (step2 != null) step2.onSeedChanged(seed, ctx);
            if (step3 != null) step3.onSeedChanged(seed, ctx);
        }

        @Override
        public void update(GoggleAssemblyMinigame.Step step, float dt, MechanicContext ctx) {
            AssemblyStepMechanic m = forStep(step);
            if (m != null) m.update(step, dt, ctx);
        }

        @Override
        public void render(GoggleAssemblyMinigame.Step step, GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY, MechanicContext ctx) {
            AssemblyStepMechanic m = forStep(step);
            if (m != null) m.render(step, g, font, mx, my, mouseX, mouseY, ctx);
        }

        @Override
        public boolean mouseClicked(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
            AssemblyStepMechanic m = forStep(step);
            return m == null || m.mouseClicked(step, lx, ly, button, ctx);
        }

        @Override
        public boolean mouseDragged(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
            AssemblyStepMechanic m = forStep(step);
            return m == null || m.mouseDragged(step, lx, ly, button, ctx);
        }

        @Override
        public boolean mouseReleased(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
            AssemblyStepMechanic m = forStep(step);
            return m == null || m.mouseReleased(step, lx, ly, button, ctx);
        }

        @Override
        public boolean keyPressed(GoggleAssemblyMinigame.Step step, int keyCode, int scanCode, int modifiers, MechanicContext ctx) {
            AssemblyStepMechanic m = forStep(step);
            return m != null && m.keyPressed(step, keyCode, scanCode, modifiers, ctx);
        }

        @Override
        public boolean keyReleased(GoggleAssemblyMinigame.Step step, int keyCode, int scanCode, int modifiers, MechanicContext ctx) {
            AssemblyStepMechanic m = forStep(step);
            return m != null && m.keyReleased(step, keyCode, scanCode, modifiers, ctx);
        }

        @Override
        public double getAccuracy() {
            int count = 0;
            double sum = 0.0;
            if (step2 != null) {
                sum += step2.getAccuracy();
                count++;
            }
            if (step3 != null) {
                sum += step3.getAccuracy();
                count++;
            }
            return count == 0 ? 1.0 : Math.max(0.0, Math.min(1.0, sum / count));
        }

        @Override
        public int getMistakes() {
            int total = 0;
            if (step2 != null) total += Math.max(0, step2.getMistakes());
            if (step3 != null) total += Math.max(0, step3.getMistakes());
            return total;
        }

        @Override
        @Nullable
        public String getStepLabelKey(GoggleAssemblyMinigame.Step step) {
            AssemblyStepMechanic m = forStep(step);
            return m != null ? m.getStepLabelKey(step) : null;
        }

        @Override
        @Nullable
        public String getPhaseCardKey(GoggleAssemblyMinigame.Step step) {
            AssemblyStepMechanic m = forStep(step);
            return m != null ? m.getPhaseCardKey(step) : null;
        }

        @Override
        @Nullable
        public String getPhaseCardFallback(GoggleAssemblyMinigame.Step step) {
            AssemblyStepMechanic m = forStep(step);
            return m != null ? m.getPhaseCardFallback(step) : null;
        }

        @Override
        @Nullable
        public Component getFooterHint(GoggleAssemblyMinigame.Step step) {
            AssemblyStepMechanic m = forStep(step);
            return m != null ? m.getFooterHint(step) : null;
        }
    }
}
