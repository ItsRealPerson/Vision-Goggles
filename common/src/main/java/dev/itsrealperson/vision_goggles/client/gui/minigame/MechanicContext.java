package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import dev.itsrealperson.vision_core.client.gui.minigame.ScreenShake;

import java.util.function.LongSupplier;

/**
 * Shared read/effect context passed into pluggable {@link AssemblyStepMechanic} implementations
 * by {@link GoggleAssemblyMinigame}.
 */
public final class MechanicContext {

    @FunctionalInterface
    public interface SparkSpawner {
        void spawn(float x, float y, int count, int color);
    }

    private final GoggleAssemblyMinigame.BlueprintVisualProfile profile;
    private final GuiFx fx;
    private final ScreenShake shake;
    private final GoggleAssemblyMinigame.SoundPlayer sound;
    private final LongSupplier seedSupplier;
    private final SparkSpawner sparkSpawner;

    public MechanicContext(
            GoggleAssemblyMinigame.BlueprintVisualProfile profile,
            GuiFx fx,
            ScreenShake shake,
            GoggleAssemblyMinigame.SoundPlayer sound,
            LongSupplier seedSupplier,
            SparkSpawner sparkSpawner) {
        this.profile = profile;
        this.fx = fx;
        this.shake = shake;
        this.sound = sound;
        this.seedSupplier = seedSupplier;
        this.sparkSpawner = sparkSpawner;
    }

    public GoggleAssemblyMinigame.BlueprintVisualProfile profile() {
        return profile;
    }

    public GuiFx fx() {
        return fx;
    }

    public ScreenShake shake() {
        return shake;
    }

    public GoggleAssemblyMinigame.SoundPlayer sound() {
        return sound;
    }

    public long seed() {
        return seedSupplier.getAsLong();
    }

    public int workX() {
        return GoggleAssemblyMinigame.WORK_X;
    }

    public int workY() {
        return GoggleAssemblyMinigame.WORK_Y;
    }

    public int workW() {
        return GoggleAssemblyMinigame.WORK_W;
    }

    public int workH() {
        return GoggleAssemblyMinigame.WORK_H;
    }

    public int requiredCalibrations() {
        return profile.requiredCalibrations();
    }

    public int accentColor() {
        return profile.accentColor();
    }

    public void spawnSparks(float x, float y, int count, int color) {
        if (sparkSpawner != null) {
            sparkSpawner.spawn(x, y, count, color);
        }
    }
}
