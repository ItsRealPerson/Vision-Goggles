package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MinigameStage2CalibrationTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class Stage2SoundSpy implements GoggleAssemblyMinigame.SoundPlayer {
        final List<Integer> hitCombos = new ArrayList<>();
        int misses = 0;
        int unfocuses = 0;
        int lensFocuses = 0;

        @Override public void playSnap() {}
        @Override public void playSolder(int count, int total) {}
        @Override public void playCalibrateHit(boolean perfect) { hitCombos.add(1); }
        @Override public void playCalibrateHit(boolean perfect, int combo) { hitCombos.add(combo); }
        @Override public void playCalibrateMiss() { misses++; }
        @Override public void playCalibrateUnfocus() { unfocuses++; }
        @Override public void playLensFocus() { lensFocuses++; }
        @Override public void playComplete() {}
    }

    private static void advanceToCalibrate(GoggleAssemblyMinigame game) {
        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        game.mouseClicked(mx + game.getPartX(0), my + game.getPartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(0), my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i));
        }
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i));
        }
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
    }

    @Test
    void losingThreeStabilityPipsResetsCurrentRoundPreservingProgressAndMisses() {
        Stage2SoundSpy sound = new Stage2SoundSpy();
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless("night_vision_goggles", 1, null);
        game.setCalibrationSeed(424242L);
        advanceToCalibrate(game);

        assertEquals(GoggleAssemblyMinigame.MAX_STABILITY_PIPS, game.getStabilityPips());

        // Complete round 0 cleanly first
        game.setCalibrationCursorForTest(game.getCalibrationTargetCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        assertEquals(1, game.getCalibrationsDone());
        assertEquals(3, game.getStabilityPips());

        // Miss twice on round 1 -> pips go 3 -> 2 -> 1
        game.setCalibrationCursorForTest(0.01f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
        assertEquals(2, game.getStabilityPips());
        assertEquals(1, sound.misses);
        assertEquals(0, sound.unfocuses);

        game.setCalibrationCursorForTest(0.01f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
        assertEquals(1, game.getStabilityPips());
        assertEquals(2, sound.misses);
        assertEquals(0, sound.unfocuses);

        // 3rd miss hits 0 pips -> unfocus reset: restores 3 pips, keeps calibrationsDone=1, keeps calibrationMisses=3
        game.setCalibrationCursorForTest(0.01f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
        assertEquals(GoggleAssemblyMinigame.MAX_STABILITY_PIPS, game.getStabilityPips());
        assertEquals(1, game.getCalibrationsDone(), "Must NOT lose previously completed rounds");
        assertEquals(3, game.getCalibrationMisses(), "Misses must remain counted for S/A/B/C rank");
        assertEquals(1, sound.unfocuses, "3rd miss should trigger unfocus sound");
        assertTrue(game.getFx().getFlashAlpha() > 0.0f, "Unfocus should trigger red flash");
        assertTrue(game.getFx().getActiveTextCount() > 0, "Unfocus should emit floating text");
        assertNotEquals(0.01f, game.getCalibrationCursor(), 0.001f, "Cursor should reset to fresh phase/pos");

        // Finish remaining 2 rounds -> 3 misses total -> Rank B (1), NOT S/A
        for (int i = 0; i < 2; i++) {
            game.setCalibrationCursorForTest(game.getCalibrationTargetCenter());
            game.triggerCalibration();
        }
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        assertEquals(3, game.getCalibrationMisses());
        assertEquals(ModificationStationBlockEntity.RANK_B, game.getRank());
    }

    @Test
    void goodZoneShrinksAcrossRounds10_09_08() {
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        game.startHeadless("night_vision_goggles", 1, null);
        game.setCalibrationSeed(9001L);
        advanceToCalibrate(game);

        // Round 0: 1.0x
        assertEquals(GoggleAssemblyMinigame.GOOD_HALF_WIDTH * 1.0f, game.getCurrentGoodHalfWidth(), 0.0001f);
        game.setCalibrationCursorForTest(game.getCalibrationTargetCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());

        // Round 1: 0.9x
        assertEquals(GoggleAssemblyMinigame.GOOD_HALF_WIDTH * 0.9f, game.getCurrentGoodHalfWidth(), 0.0001f);
        // Offset 0.133 is inside 0.14 (round 0) but outside 0.126 (round 1) -> MISS
        float c1 = game.getCalibrationTargetCenter();
        game.setCalibrationCursorForTest(c1 + 0.133f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
        // Advance round 1
        game.setCalibrationCursorForTest(c1);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());

        // Round 2: 0.8x
        assertEquals(GoggleAssemblyMinigame.GOOD_HALF_WIDTH * 0.8f, game.getCurrentGoodHalfWidth(), 0.0001f);
        // Offset 0.119 is inside 0.126 (round 1) but outside 0.112 (round 2) -> MISS
        float c2 = game.getCalibrationTargetCenter();
        game.setCalibrationCursorForTest(c2 + 0.119f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
        // Offset 0.105 is inside 0.112 (round 2) -> GOOD
        game.setCalibrationCursorForTest(c2 + 0.105f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.GOOD, game.triggerCalibration());
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
    }

    @Test
    void seededTargetCentersAreDeterministicInBoundsAndNonRepeating() {
        long seed = 0xCAFEBABE1234L;
        float[] runA = collectSeededCenters(seed);
        float[] runB = collectSeededCenters(seed);

        assertArrayEquals(runA, runB, 0.00001f, "Same seed must produce identical target centers");
        for (int i = 0; i < runA.length; i++) {
            assertTrue(runA[i] >= 0.24f && runA[i] <= 0.76f,
                    "Center " + i + " out of [0.24, 0.76]: " + runA[i]);
            if (i > 0) {
                assertTrue(Math.abs(runA[i] - runA[i - 1]) >= 0.135f,
                        "Consecutive centers too close: " + runA[i - 1] + " vs " + runA[i]);
            }
        }

        // Different seed should differ on at least one round
        float[] runC = collectSeededCenters(seed + 777L);
        boolean anyDiff = false;
        for (int i = 0; i < runA.length; i++) {
            if (Math.abs(runA[i] - runC[i]) > 0.001f) {
                anyDiff = true;
                break;
            }
        }
        assertTrue(anyDiff, "Different seeds should produce different target center sequences");
    }

    private static float[] collectSeededCenters(long seed) {
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        game.startHeadless("night_vision_goggles", 1, null);
        game.setCalibrationSeed(seed);
        advanceToCalibrate(game);

        float[] centers = new float[3];
        for (int i = 0; i < 3; i++) {
            centers[i] = game.getCalibrationTargetCenter();
            assertEquals(centers[i], game.getTargetZoneCenter(), 0.00001f);
            game.setCalibrationCursorForTest(centers[i]);
            game.triggerCalibration();
        }
        return centers;
    }

    @Test
    void comboRisesOnStreakResetsOnMissAndPlaysLensFocusOnFinalLens() {
        Stage2SoundSpy sound = new Stage2SoundSpy();
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless("night_vision_goggles", 1, null);
        game.setCalibrationSeed(7777L);
        advanceToCalibrate(game);

        assertEquals(0, game.getCalibrationCombo());

        // Hit 1 -> combo 1
        game.setCalibrationCursorForTest(game.getCalibrationTargetCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        assertEquals(1, game.getCalibrationCombo());

        // Hit 2 -> combo 2
        game.setCalibrationCursorForTest(game.getCalibrationTargetCenter() + 0.08f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.GOOD, game.triggerCalibration());
        assertEquals(2, game.getCalibrationCombo());

        // Miss -> resets combo to 0
        game.setCalibrationCursorForTest(0.01f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
        assertEquals(0, game.getCalibrationCombo());

        // Final lens hit -> combo 1 + lens focus sound + expanding ring
        game.setCalibrationCursorForTest(game.getCalibrationTargetCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        assertEquals(1, game.getCalibrationCombo());
        assertEquals(List.of(1, 2, 1), sound.hitCombos);
        assertEquals(1, sound.lensFocuses, "Closing the final lens must trigger playLensFocus()");
        assertTrue(game.getFx().getActiveRingCount() >= 2, "Final lens should spawn lens ring + reveal ring");
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
    }
}
