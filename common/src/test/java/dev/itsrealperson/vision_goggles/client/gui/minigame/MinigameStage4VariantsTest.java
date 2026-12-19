package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class MinigameStage4VariantsTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class VariantSoundSpy implements GoggleAssemblyMinigame.SoundPlayer {
        int stepTransitions;
        int motorSpins;
        int calibrateMisses;
        int calibrateHits;
        int rankStamps;
        int revealStings;
        int completes;
        final List<Integer> solderCounts = new ArrayList<>();

        @Override public void playSnap() {}
        @Override public void playSolder(int count, int total) { solderCounts.add(count); }
        @Override public void playCalibrateHit(boolean perfect) { calibrateHits++; }
        @Override public void playCalibrateHit(boolean perfect, int combo) { calibrateHits++; }
        @Override public void playCalibrateMiss() { calibrateMisses++; }
        @Override public void playComplete() { completes++; }
        @Override public void playMotorSpin(float rpm) { motorSpins++; }
        @Override public void playStepTransition() { stepTransitions++; }
        @Override public void playRankStamp(int rank) { rankStamps++; }
        @Override public void playRevealSting() { revealStings++; }
    }

    private static void completeAssembleStep(GoggleAssemblyMinigame game) {
        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        for (int i = 0; i < game.getPartCount(); i++) {
            if (game.isPartSnapped(i)) continue;
            game.mouseClicked(mx + game.getPartX(i), my + game.getPartY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
        }
    }

    private static void completeStandardSolderStep(GoggleAssemblyMinigame game) {
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
        }
        assertEquals(GoggleAssemblyMinigame.SolderTool.IRON, game.getActiveSolderTool());
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
        }
    }

    @Test
    void droneVariantFullFlowStreamLockTransitionTelemetryAndRankReveal() {
        String droneId = "test_stage4_recon_drone";
        GoggleAssemblyMinigame.registerCustomProfile(
                droneId, AssemblyMinigameType.DRONE, null, null, 0xFF38E4FF, 3);

        VariantSoundSpy sound = new VariantSoundSpy();
        AtomicBoolean completed = new AtomicBoolean(false);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless(droneId, 2, () -> completed.set(true));
        game.setFullRevealMode(true);
        game.setCalibrationSeed(404L);

        assertEquals(AssemblyMinigameType.DRONE, game.getMinigameType());
        assertEquals(3, game.getRequiredCalibrations());

        // Step 1: Assemble -> Step 2 (ROTORS) with P5 phase card
        completeAssembleStep(game);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());
        assertEquals(1, sound.stepTransitions);
        assertTrue(game.isPhaseCardActive());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Hold rotor 0 -> emits cyan air/spark stream while charging
        game.getFx().clear();
        game.getShake().reset();
        game.mouseClicked(mx + game.getRotorX(0), my + game.getRotorY(0), 0, SCREEN_W, SCREEN_H);
        game.update(0.05f);
        assertTrue(game.getFx().getActiveParticleCount() > 0, "Spinning rotor must emit GuiFx stream particles");
        assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);

        // Continue holding until rotor 0 locks (>= 0.85) -> burst + ring + shake + floatText
        game.getFx().clear();
        game.getShake().reset();
        for (int t = 0; t < 20 && !game.isRotorBalanced(0); t++) {
            game.update(0.05f);
            assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);
        }
        assertTrue(game.isRotorBalanced(0));
        assertTrue(game.getShake().isActive(), "Rotor lock should trigger screen shake");
        assertTrue(game.getFx().getActiveRingCount() >= 1, "Rotor lock should emit expanding ring");
        assertTrue(game.getFx().getActiveTextCount() >= 1, "Rotor lock should emit RPM OK! floatText");
        assertTrue(game.getFx().getActiveParticleCount() > 0, "Rotor lock should emit burst particles");

        // Lock remaining 3 rotors
        for (int r = 1; r < GoggleAssemblyMinigame.ROTOR_COUNT; r++) {
            game.mouseClicked(mx + game.getRotorX(r), my + game.getRotorY(r), 0, SCREEN_W, SCREEN_H);
            for (int t = 0; t < 22 && !game.isRotorBalanced(r); t++) {
                game.update(0.05f);
                assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);
            }
            assertTrue(game.isRotorBalanced(r));
        }

        // Ascending solder counts 1,2,3,4 and transition ROTORS -> TELEMETRY with P5 card
        assertEquals(List.of(1, 2, 3, 4), sound.solderCounts);
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
        assertEquals(2, sound.stepTransitions);
        assertTrue(game.isPhaseCardActive());
        assertEquals(GoggleAssemblyMinigame.PHASE_CARD_DURATION, game.getPhaseCardTimer(), 0.001f);

        // Step 3 (TELEMETRY): 3 pips + 3 perfect hits -> combo 3 -> Rank S + full P1 reveal
        assertEquals(GoggleAssemblyMinigame.MAX_STABILITY_PIPS, game.getStabilityPips());
        for (int c = 0; c < 3; c++) {
            game.setCalibrationCursorForTest(game.getTargetZoneCenter());
            assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
            assertEquals(c + 1, game.getCalibrationCombo());
            assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);
        }

        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        assertEquals(ModificationStationBlockEntity.RANK_S, game.getRank());
        assertEquals(1, sound.revealStings);
        assertFalse(completed.get());

        // Advance through P1 reveal timeline
        for (int i = 0; i < 60; i++) {
            game.update(0.05f);
            assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);
        }
        assertEquals(1, sound.rankStamps);
        assertTrue(completed.get());
        assertFalse(game.isActive());
    }

    @Test
    void datalinkVariantFullFlowWiresSyncOutOfOrderTransitionFrequencyAndReveal() {
        String linkId = "test_stage4_datalink_relay";
        GoggleAssemblyMinigame.registerCustomProfile(
                linkId, AssemblyMinigameType.DATALINK, null, null, 0xFF38E4FF, 3);

        VariantSoundSpy sound = new VariantSoundSpy();
        AtomicBoolean completed = new AtomicBoolean(false);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless(linkId, 2, () -> completed.set(true));
        game.setFullRevealMode(true);
        game.setCalibrationSeed(707L);

        assertEquals(AssemblyMinigameType.DATALINK, game.getMinigameType());

        // Step 1 -> Step 2 (CONNECT)
        completeAssembleStep(game);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());
        assertEquals(1, sound.stepTransitions);
        assertTrue(game.isPhaseCardActive());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Bad wire drop -> red burst + short shake, wire remains disconnected
        game.getFx().clear();
        game.getShake().reset();
        game.mouseClicked(mx + game.getWireStartX(0), my + game.getWireStartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getWireStartX(0) + 25.0f, my + game.getWireStartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseReleased(mx + game.getWireStartX(0) + 25.0f, my + game.getWireStartY(0), 0, SCREEN_W, SCREEN_H);
        assertFalse(game.isWireConnected(0));
        assertTrue(game.getShake().isActive(), "Bad wire drop should trigger short shake");
        assertTrue(game.getFx().getActiveParticleCount() > 0, "Bad wire drop should burst red particles");

        // Connect all 3 colored wires properly -> burst + ring + shake + BUS OK floatText
        for (int w = 0; w < GoggleAssemblyMinigame.WIRE_COUNT; w++) {
            game.getFx().clear();
            game.getShake().reset();
            game.mouseClicked(mx + game.getWireStartX(w), my + game.getWireStartY(w), 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + game.getWireEndX(w), my + game.getWireEndY(w), 0, SCREEN_W, SCREEN_H);
            assertTrue(game.isWireConnected(w));
            assertTrue(game.getShake().isActive());
            assertTrue(game.getFx().getActiveRingCount() >= 1);
            assertTrue(game.getFx().getActiveTextCount() >= 1);
            assertTrue(game.getFx().getActiveParticleCount() > 0);
            assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);
        }
        assertTrue(game.isDatalinkSyncPhase());

        // Out-of-order SYNC press (switch 2 before switch 0) -> brief red flash + shake, resets without locking up
        game.getFx().clear();
        game.getShake().reset();
        game.mouseClicked(mx + game.getSyncSwitchX(2), my + game.getSyncSwitchY(2), 0, SCREEN_W, SCREEN_H);
        assertEquals(0, game.getSyncSwitchProgress());
        assertTrue(game.getFx().getFlashAlpha() > 0.0f, "Out-of-order SYNC should trigger red flash");
        assertTrue(game.getShake().isActive(), "Out-of-order SYNC should trigger short shake");
        assertEquals(1, sound.calibrateMisses);

        // Press SYNC switches 1 -> 2 -> 3 in order -> cyan ring + floatText + shake, transitions to FREQUENCY
        for (int s = 0; s < GoggleAssemblyMinigame.SYNC_SWITCH_COUNT; s++) {
            game.getFx().clear();
            game.getShake().reset();
            game.mouseClicked(mx + game.getSyncSwitchX(s), my + game.getSyncSwitchY(s), 0, SCREEN_W, SCREEN_H);
            assertEquals(s + 1, game.getSyncSwitchProgress());
            assertTrue(game.getShake().isActive());
            assertTrue(game.getFx().getActiveRingCount() >= 1);
            assertTrue(game.getFx().getActiveTextCount() >= 1);
            assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);
        }

        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
        assertEquals(2, sound.stepTransitions);
        assertTrue(game.isPhaseCardActive());
        assertEquals(GoggleAssemblyMinigame.PHASE_CARD_DURATION, game.getPhaseCardTimer(), 0.001f);

        // Step 3 (FREQUENCY): 1 miss + 1 perfect + 2 good -> Rank A (93%)
        game.setCalibrationCursorForTest(0.0f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
        assertEquals(2, game.getStabilityPips());

        game.setCalibrationCursorForTest(game.getTargetZoneCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());

        for (int c = 0; c < 2; c++) {
            float goodPos = Math.min(0.99f, game.getTargetZoneCenter() + GoggleAssemblyMinigame.PERFECT_HALF_WIDTH + 0.02f);
            game.setCalibrationCursorForTest(goodPos);
            assertEquals(GoggleAssemblyMinigame.CalibrationRating.GOOD, game.triggerCalibration());
        }

        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        assertEquals(ModificationStationBlockEntity.RANK_A, game.getRank());
        assertEquals(0.93f, ModificationStationBlockEntity.batteryRatioForRank(game.getRankByte()), 0.001f);

        for (int i = 0; i < 60; i++) {
            game.update(0.05f);
            assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);
        }
        assertEquals(1, sound.rankStamps);
        assertTrue(completed.get());
    }

    @Test
    void flashlightVariantSupportsP5TransitionsP1RevealAndAllFourRanksSABC() {
        int[][] rankScenarios = {
                // {misses, perfect (1) or good (0), expectedRank, expectedPct}
                {0, 1, ModificationStationBlockEntity.RANK_S, 100},
                {1, 1, ModificationStationBlockEntity.RANK_A, 93},
                {0, 0, ModificationStationBlockEntity.RANK_B, 86},
                {4, 0, ModificationStationBlockEntity.RANK_C, 80}
        };

        for (int[] sc : rankScenarios) {
            int misses = sc[0];
            boolean perfect = sc[1] == 1;
            int expectedRank = sc[2];
            int expectedPct = sc[3];

            VariantSoundSpy sound = new VariantSoundSpy();
            AtomicBoolean done = new AtomicBoolean(false);
            GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
            game.startHeadless("tactical_flashlight", 3, () -> done.set(true));
            game.setFullRevealMode(true);
            game.setCalibrationSeed(909L + expectedRank);

            assertEquals(AssemblyMinigameType.FLASHLIGHT, game.getMinigameType());
            assertEquals(1, game.getRequiredCalibrations());

            completeAssembleStep(game);
            assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());
            assertEquals(1, sound.stepTransitions);
            assertTrue(game.isPhaseCardActive());

            completeStandardSolderStep(game);
            assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
            assertEquals(2, sound.stepTransitions);
            assertTrue(game.isPhaseCardActive());

            for (int m = 0; m < misses; m++) {
                float missPos = (game.getTargetZoneCenter() >= 0.5f) ? 0.0f : 1.0f;
                game.setCalibrationCursorForTest(missPos);
                assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
            }

            float hitPos = perfect
                    ? game.getTargetZoneCenter()
                    : Math.min(0.99f, game.getTargetZoneCenter() + GoggleAssemblyMinigame.PERFECT_HALF_WIDTH + 0.02f);
            game.setCalibrationCursorForTest(hitPos);
            assertEquals(perfect ? GoggleAssemblyMinigame.CalibrationRating.PERFECT : GoggleAssemblyMinigame.CalibrationRating.GOOD,
                    game.triggerCalibration());

            assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
            assertEquals(expectedRank, game.getRank());
            assertEquals(expectedPct, Math.round(ModificationStationBlockEntity.batteryRatioForRank(game.getRankByte()) * 100.0f));

            for (int i = 0; i < 60; i++) {
                game.update(0.05f);
                assertTrue(game.getFx().getActiveParticleCount() <= GuiFx.MAX);
            }
            assertEquals(1, sound.rankStamps);
            assertTrue(done.get());
        }
    }

    @Test
    void variantsRespectMinimalFxConfigLevelZero() {
        String droneId = "test_stage4_drone_minfx";
        GoggleAssemblyMinigame.registerCustomProfile(
                droneId, AssemblyMinigameType.DRONE, null, null, 0xFF38E4FF, 3);

        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        game.startHeadless(droneId, 1, null);
        game.getFx().setFxLevel(0);
        game.getShake().setEnabled(false);

        completeAssembleStep(game);
        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        game.mouseClicked(mx + game.getRotorX(0), my + game.getRotorY(0), 0, SCREEN_W, SCREEN_H);
        for (int t = 0; t < 20; t++) {
            game.update(0.05f);
        }
        assertTrue(game.isRotorBalanced(0));
        assertEquals(0, game.getFx().getActiveParticleCount(), "fxLevel=0 must suppress rotor stream/burst particles");
        assertEquals(0, game.getFx().getActiveRingCount(), "fxLevel=0 must suppress rings");
        assertFalse(game.getShake().isActive(), "Disabled shake must not activate");
    }
}
