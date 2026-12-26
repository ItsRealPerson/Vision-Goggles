package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import dev.itsrealperson.vision_core.client.gui.minigame.ScreenShake;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AntennaMechanicTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class AntennaSoundSpy implements GoggleAssemblyMinigame.SoundPlayer {
        final List<Float> lockOnPitches = new ArrayList<>();
        final List<Float> countTickPitches = new ArrayList<>();
        int calibrateHits;
        int stepTransitions;
        int rankStamps;
        int completes;

        @Override public void playSnap() {}
        @Override public void playSolder(int count, int total) {}
        @Override public void playCalibrateHit(boolean perfect) { calibrateHits++; }
        @Override public void playCalibrateHit(boolean perfect, int combo) { calibrateHits++; }
        @Override public void playCalibrateMiss() {}
        @Override public void playComplete() { completes++; }
        @Override public void playStepTransition() { stepTransitions++; }
        @Override public void playRankStamp(int rank) { rankStamps++; }
        @Override public void playCountTick(float pitch) { countTickPitches.add(pitch); }
        @Override public void playLockOn(float pitch) { lockOnPitches.add(pitch); }
    }

    private static MechanicContext createContext(
            String id, long seed, GuiFx fx, ScreenShake shake, GoggleAssemblyMinigame.SoundPlayer sound) {
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.ANTENNA, null, null, 0xFF4CC9C0, 2);
        GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(id);
        return new MechanicContext(profile, fx, shake, sound, () -> seed, (x, y, c, col) -> {});
    }

    @Test
    void factoryReturnsAntennaDishForStep2AndNullForStep3() {
        String id = "test_antenna_factory";
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.ANTENNA, null, null, 0xFF4CC9C0, 2);
        GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(id);

        AssemblyStepMechanic step2 = AssemblyMechanics.create(AssemblyMinigameType.ANTENNA, 2, profile);
        AssemblyStepMechanic step3 = AssemblyMechanics.create(AssemblyMinigameType.ANTENNA, 3, profile);
        assertInstanceOf(AntennaDishMechanic.class, step2);
        assertNull(step3, "ANTENNA Step 3 must return null to reuse standard RF CALIBRATE");
        assertNull(AssemblyMechanics.create(AssemblyMinigameType.ANTENNA, 1, profile));
    }

    @Test
    void determinismWithSeedForAzimuthAndElevationTargets() {
        GuiFx fx = new GuiFx();
        ScreenShake shake = new ScreenShake();
        MechanicContext ctx1 = createContext("test_antenna_det", 7331L, fx, shake, GoggleAssemblyMinigame.SoundPlayer.NOOP);
        MechanicContext ctx2 = createContext("test_antenna_det", 7331L, fx, shake, GoggleAssemblyMinigame.SoundPlayer.NOOP);

        AntennaDishMechanic a = new AntennaDishMechanic(ctx1.profile());
        AntennaDishMechanic b = new AntennaDishMechanic(ctx2.profile());
        a.init(ctx1);
        b.init(ctx2);

        assertEquals(a.getTargetAngle(0), b.getTargetAngle(0), 1e-6f);
        assertEquals(a.getTargetAngle(1), b.getTargetAngle(1), 1e-6f);
        assertEquals(a.getDishAngle(), b.getDishAngle(), 1e-6f);
        assertTrue(a.getRssi() < AntennaDishMechanic.RSSI_LOCK_THRESHOLD,
                "Dish must start misaligned below lock threshold");
    }

    @Test
    void circularDragHotColdAudioDecayAndTwoRoundHoldLock() {
        GuiFx fx = new GuiFx();
        ScreenShake shake = new ScreenShake();
        AntennaSoundSpy sound = new AntennaSoundSpy();
        MechanicContext ctx = createContext("test_antenna_flow", 12345L, fx, shake, sound);

        AntennaDishMechanic dish = new AntennaDishMechanic(ctx.profile());
        dish.init(ctx);

        // Drag onto azimuth target (round 0) and hold ~0.35s (> 0.35 progress)
        float azTarget = dish.getTargetAngle(0);
        float px = AntennaDishMechanic.DISH_CX + (float) Math.cos(azTarget) * 32.0f;
        float py = AntennaDishMechanic.DISH_CY + (float) Math.sin(azTarget) * 32.0f;
        dish.mouseClicked(GoggleAssemblyMinigame.Step.SOLDER, px, py, 0, ctx);
        dish.mouseDragged(GoggleAssemblyMinigame.Step.SOLDER, px, py, 0, ctx);
        assertTrue(dish.isDragging());
        assertTrue(dish.getRssi() >= AntennaDishMechanic.RSSI_LOCK_THRESHOLD);

        for (int i = 0; i < 18; i++) {
            dish.update(GoggleAssemblyMinigame.Step.SOLDER, 0.02f, ctx);
        }
        float midProgress = dish.getHoldProgress();
        assertTrue(midProgress > AntennaDishMechanic.MISTAKE_PROGRESS_THRESHOLD);
        assertTrue(sound.countTickPitches.size() > 0, "Hot signal must emit playCountTick audio cues");

        // Drag away -> smooth decay + 1 mistake
        float oppAngle = azTarget + (float) Math.PI;
        float ox = AntennaDishMechanic.DISH_CX + (float) Math.cos(oppAngle) * 32.0f;
        float oy = AntennaDishMechanic.DISH_CY + (float) Math.sin(oppAngle) * 32.0f;
        dish.mouseDragged(GoggleAssemblyMinigame.Step.SOLDER, ox, oy, 0, ctx);
        dish.update(GoggleAssemblyMinigame.Step.SOLDER, 0.10f, ctx);
        assertEquals(1, dish.getMistakes(), "Losing lock after >0.35 progress must count as a mistake");
        assertTrue(dish.getHoldProgress() < midProgress, "Hold progress must decay smoothly on lock loss");
        assertTrue(dish.getHoldProgress() > 0.0f);

        // Lock Round 0 (Azimuth) by sustaining RSSI >= 0.90 for 0.70s
        fx.clear();
        dish.mouseDragged(GoggleAssemblyMinigame.Step.SOLDER, px, py, 0, ctx);
        for (int i = 0; i < 50 && dish.getRound() == 0; i++) {
            dish.update(GoggleAssemblyMinigame.Step.SOLDER, 0.02f, ctx);
        }
        assertEquals(1, dish.getRound(), "Azimuth must lock after 0.7s hold");
        assertTrue(fx.getActiveRingCount() >= 1);
        assertTrue(fx.getActiveParticleCount() > 0);
        assertTrue(fx.getActiveTextCount() >= 1);
        assertTrue(shake.isActive());
        assertEquals(1, sound.lockOnPitches.size());

        // Lock Round 1 (Elevation) by dragging to elevation target and holding 0.70s
        fx.clear();
        float elTarget = dish.getTargetAngle(1);
        float ex = AntennaDishMechanic.DISH_CX + (float) Math.cos(elTarget) * 32.0f;
        float ey = AntennaDishMechanic.DISH_CY + (float) Math.sin(elTarget) * 32.0f;
        dish.mouseDragged(GoggleAssemblyMinigame.Step.SOLDER, ex, ey, 0, ctx);
        for (int i = 0; i < 50 && !dish.isStepComplete(GoggleAssemblyMinigame.Step.SOLDER); i++) {
            dish.update(GoggleAssemblyMinigame.Step.SOLDER, 0.02f, ctx);
        }
        dish.mouseReleased(GoggleAssemblyMinigame.Step.SOLDER, ex, ey, 0, ctx);
        assertFalse(dish.isDragging());
        assertTrue(dish.isStepComplete(GoggleAssemblyMinigame.Step.SOLDER));
        assertEquals(2, sound.lockOnPitches.size());
        assertTrue(sound.lockOnPitches.get(1) > sound.lockOnPitches.get(0));
        assertTrue(dish.getAccuracy() >= 0.0 && dish.getAccuracy() <= 1.0);
    }

    @Test
    void fullAntennaMinigameIntegrationReusesStep3FrequencyCalibrateAndProducesRankS() {
        String id = "test_antenna_full_s";
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.ANTENNA, null, null, 0xFF4CC9C0, 2);

        AntennaSoundSpy sound = new AntennaSoundSpy();
        AtomicBoolean completed = new AtomicBoolean(false);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless(id, 3, () -> completed.set(true));
        game.setFullRevealMode(true);
        game.setCalibrationSeed(8080L);

        assertEquals(AssemblyMinigameType.ANTENNA, game.getMinigameType());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Step 1: Assemble all pieces
        for (int i = 0; i < game.getPartCount(); i++) {
            if (game.isPartSnapped(i)) continue;
            game.mouseClicked(mx + game.getPartX(i), my + game.getPartY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
        }
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());

        AssemblyMechanics.CompositeStepMechanic composite =
                assertInstanceOf(AssemblyMechanics.CompositeStepMechanic.class, game.getMechanic());
        AntennaDishMechanic dish = assertInstanceOf(AntennaDishMechanic.class, composite.getStep2Mechanic());
        assertNull(composite.getStep3Mechanic(), "ANTENNA must reuse standard Step 3 RF FREQUENCY CALIBRATE");

        // Step 2: Lock Azimuth & Elevation cleanly (0 mistakes)
        for (int r = 0; r < AntennaDishMechanic.TOTAL_ROUNDS; r++) {
            dish.setDishAngle(dish.getTargetAngle(r));
            for (int tick = 0; tick < 50 && dish.getRound() == r; tick++) {
                game.update(0.02f);
            }
        }
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
        assertEquals(2, sound.lockOnPitches.size());
        assertEquals(0, dish.getMistakes());

        // Step 3: Standard RF frequency calibration (2 perfect hits)
        for (int k = 0; k < 2; k++) {
            game.setCalibrationCursorForTest(game.getTargetZoneCenter());
            assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        }

        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        assertEquals(AssemblyRank.S, game.getRank());
        assertEquals(AssemblyRank.S, game.getRankByte());

        for (int i = 0; i < 65; i++) {
            game.update(0.05f);
        }
        assertTrue(completed.get());
        assertFalse(game.isActive());
    }
}
