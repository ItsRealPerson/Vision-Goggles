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

class PtzMechanicTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class PtzSoundSpy implements GoggleAssemblyMinigame.SoundPlayer {
        final List<Float> lockOnPitches = new ArrayList<>();
        int countTicks;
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
        @Override public void playCountTick(float pitch) { countTicks++; }
        @Override public void playLockOn(float pitch) { lockOnPitches.add(pitch); }
    }

    private static MechanicContext createContext(
            String id, long seed, GuiFx fx, ScreenShake shake, GoggleAssemblyMinigame.SoundPlayer sound) {
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.CAMERA, null, null, 0xFF4CC9C0, 2);
        GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(id);
        return new MechanicContext(profile, fx, shake, sound, () -> seed, (x, y, c, col) -> {});
    }

    @Test
    void factoryReturnsPtzForStep2AndNullForStep3() {
        String id = "test_camera_factory";
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.CAMERA, null, null, 0xFF4CC9C0, 2);
        GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(id);

        AssemblyStepMechanic step2 = AssemblyMechanics.create(AssemblyMinigameType.CAMERA, 2, profile);
        AssemblyStepMechanic step3 = AssemblyMechanics.create(AssemblyMinigameType.CAMERA, 3, profile);
        assertInstanceOf(PtzCalibrationMechanic.class, step2);
        assertNull(step3, "CAMERA Step 3 must return null to reuse standard lens CALIBRATE");
        assertNull(AssemblyMechanics.create(AssemblyMinigameType.CAMERA, 1, profile));
    }

    @Test
    void determinismWithSeedAndDecreasingWobbleAmplitude() {
        GuiFx fx = new GuiFx();
        ScreenShake shake = new ScreenShake();
        MechanicContext ctx1 = createContext("test_camera_det", 4242L, fx, shake, GoggleAssemblyMinigame.SoundPlayer.NOOP);
        MechanicContext ctx2 = createContext("test_camera_det", 4242L, fx, shake, GoggleAssemblyMinigame.SoundPlayer.NOOP);

        PtzCalibrationMechanic a = new PtzCalibrationMechanic(ctx1.profile());
        PtzCalibrationMechanic b = new PtzCalibrationMechanic(ctx2.profile());
        a.init(ctx1);
        b.init(ctx2);

        for (int i = 0; i < PtzCalibrationMechanic.TOTAL_TARGETS; i++) {
            assertEquals(a.getTargetX(i), b.getTargetX(i), 1e-6f);
            assertEquals(a.getTargetY(i), b.getTargetY(i), 1e-6f);
            assertTrue(a.getTargetX(i) > GoggleAssemblyMinigame.WORK_X
                    && a.getTargetX(i) < GoggleAssemblyMinigame.WORK_X + GoggleAssemblyMinigame.WORK_W);
            assertTrue(a.getTargetY(i) > GoggleAssemblyMinigame.WORK_Y
                    && a.getTargetY(i) < GoggleAssemblyMinigame.WORK_Y + GoggleAssemblyMinigame.WORK_H);
        }

        // Decreasing servo wobble amplitude across the 3 rings
        assertTrue(a.getWobbleAmplitude(0) > a.getWobbleAmplitude(1));
        assertTrue(a.getWobbleAmplitude(1) > a.getWobbleAmplitude(2));
        assertTrue(a.getWobbleAmplitude(2) > 0.0f);
    }

    @Test
    void holdSixTenthsLocksThreeRingsWithAscendingPitchAndDecayPenaltyOnLoss() {
        GuiFx fx = new GuiFx();
        ScreenShake shake = new ScreenShake();
        PtzSoundSpy sound = new PtzSoundSpy();
        MechanicContext ctx = createContext("test_camera_flow", 9988L, fx, shake, sound);

        PtzCalibrationMechanic ptz = new PtzCalibrationMechanic(ctx.profile());
        ptz.init(ctx);

        // Hold inside ring 0 past 0.35 progress (~0.30s -> 0.50 progress)
        float tx0 = ptz.getTargetX(0);
        float ty0 = ptz.getTargetY(0);
        ptz.setCursor(tx0, ty0);
        for (int i = 0; i < 15; i++) {
            ptz.update(GoggleAssemblyMinigame.Step.SOLDER, 0.02f, ctx);
        }
        float midProgress = ptz.getHoldProgress();
        assertTrue(midProgress > PtzCalibrationMechanic.MISTAKE_PROGRESS_THRESHOLD,
                "Expected progress > 0.35 after 0.30s hold");
        assertEquals(0, ptz.getMistakes());

        // Move far outside ring -> smooth decay + 1 mistake
        float farX = (tx0 > GoggleAssemblyMinigame.WORK_X + 112.0f)
                ? GoggleAssemblyMinigame.WORK_X + 10.0f
                : GoggleAssemblyMinigame.WORK_X + GoggleAssemblyMinigame.WORK_W - 10.0f;
        ptz.setCursor(farX, GoggleAssemblyMinigame.WORK_Y + 10.0f);
        ptz.update(GoggleAssemblyMinigame.Step.SOLDER, 0.10f, ctx);
        assertEquals(1, ptz.getMistakes(), "Losing lock after >0.35 progress must register a mistake");
        assertTrue(ptz.getHoldProgress() < midProgress, "Hold progress must decay smoothly on lock loss");
        assertTrue(ptz.getHoldProgress() > 0.0f, "Decay must be smooth, not instant drop to 0");

        // Now lock all 3 rings cleanly by holding centered for >= 0.6s each
        for (int r = 0; r < PtzCalibrationMechanic.TOTAL_TARGETS; r++) {
            float tx = ptz.getTargetX(r);
            float ty = ptz.getTargetY(r);
            fx.clear();
            int beforeTarget = ptz.getCurrentTarget();
            for (int tick = 0; tick < 50 && ptz.getCurrentTarget() == beforeTarget; tick++) {
                ptz.setCursor(tx, ty);
                ptz.update(GoggleAssemblyMinigame.Step.SOLDER, 0.02f, ctx);
            }
            assertEquals(r + 1, ptz.getCurrentTarget(), "Ring " + r + " must lock within ~0.6s");
            assertTrue(fx.getActiveRingCount() >= 1, "Lock must emit fx.ring");
            assertTrue(fx.getActiveParticleCount() > 0, "Lock must emit fx.burst");
            assertTrue(fx.getActiveTextCount() >= 1, "Lock must emit floatText");
            assertTrue(shake.isActive(), "Lock must trigger screen shake");
        }

        assertTrue(ptz.isStepComplete(GoggleAssemblyMinigame.Step.SOLDER));
        assertEquals(3, sound.lockOnPitches.size());
        assertTrue(sound.lockOnPitches.get(0) < sound.lockOnPitches.get(1), "lock_on pitch must ascend");
        assertTrue(sound.lockOnPitches.get(1) < sound.lockOnPitches.get(2), "lock_on pitch must ascend");
        assertTrue(ptz.getAccuracy() >= 0.0 && ptz.getAccuracy() <= 1.0);
    }

    @Test
    void fullCameraMinigameIntegrationReusesStep3CalibrateAndProducesRankS() {
        String id = "test_camera_full_s";
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.CAMERA, null, null, 0xFF4CC9C0, 2);

        PtzSoundSpy sound = new PtzSoundSpy();
        AtomicBoolean completed = new AtomicBoolean(false);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless(id, 3, () -> completed.set(true));
        game.setFullRevealMode(true);
        game.setCalibrationSeed(5150L);

        assertEquals(AssemblyMinigameType.CAMERA, game.getMinigameType());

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
        PtzCalibrationMechanic ptz = assertInstanceOf(PtzCalibrationMechanic.class, composite.getStep2Mechanic());
        assertNull(composite.getStep3Mechanic(), "CAMERA must reuse standard Step 3 CALIBRATE");

        // Step 2: Lock all 3 PTZ rings cleanly (0 mistakes)
        for (int r = 0; r < PtzCalibrationMechanic.TOTAL_TARGETS; r++) {
            float tx = ptz.getTargetX(r);
            float ty = ptz.getTargetY(r);
            for (int tick = 0; tick < 40 && ptz.getCurrentTarget() == r; tick++) {
                ptz.setCursor(tx, ty);
                game.update(0.02f);
            }
        }
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
        assertEquals(3, sound.lockOnPitches.size());
        assertEquals(0, ptz.getMistakes());

        // Step 3: Standard optical lens calibration (2 perfect hits)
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
