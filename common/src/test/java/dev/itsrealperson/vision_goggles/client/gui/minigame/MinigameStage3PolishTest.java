package dev.itsrealperson.vision_goggles.client.gui.minigame;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MinigameStage3PolishTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class Stage3SoundSpy implements GoggleAssemblyMinigame.SoundPlayer {
        int snaps, clanks, solders, drySolders, solderSizzles, stepTransitions;

        @Override public void playSnap() { snaps++; }
        @Override public void playSnap(int placedCount) { snaps++; }
        @Override public void playChassisClank() { clanks++; }
        @Override public void playSolder(int count, int total) { solders++; }
        @Override public void playDrySolder() { drySolders++; }
        @Override public void playSolderSizzle() { solderSizzles++; }
        @Override public void playCalibrateHit(boolean perfect) {}
        @Override public void playCalibrateMiss() {}
        @Override public void playComplete() {}
        @Override public void playStepTransition() { stepTransitions++; }
    }

    @Test
    void p3NodeSolderAnimProgressesZeroToOneByDtAndSpawnsCurrentPulses() {
        Stage3SoundSpy sound = new Stage3SoundSpy();
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless("night_vision_goggles", 1, null);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        game.mouseClicked(mx + game.getPartX(0), my + game.getPartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(0), my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());

        // Flux first 2 nodes then switch to IRON
        assertTrue(game.trySolderAt(game.getSolderNodeX(0), game.getSolderNodeY(0)));
        assertTrue(game.trySolderAt(game.getSolderNodeX(1), game.getSolderNodeY(1)));
        game.selectSolderTool(GoggleAssemblyMinigame.SolderTool.IRON);

        // Solder node 0 -> nodeSolderAnim[0] starts at 0 and progresses 0 -> 1 in ~0.18s
        assertTrue(game.trySolderAt(game.getSolderNodeX(0), game.getSolderNodeY(0)));
        assertTrue(game.isSolderNodeDone(0));
        assertEquals(0.0f, game.getNodeSolderAnim(0), 0.0001f);

        game.update(0.09f);
        float mid = game.getNodeSolderAnim(0);
        assertTrue(mid > 0.45f && mid < 0.55f, "Halfway through 0.18s should be ~0.5, got " + mid);

        game.update(0.10f);
        assertEquals(1.0f, game.getNodeSolderAnim(0), 0.0001f);

        // Solder consecutive node 1 -> spawns a flowing current pulse along trace segment
        assertTrue(game.trySolderAt(game.getSolderNodeX(1), game.getSolderNodeY(1)));
        assertTrue(game.getActiveCurrentPulseCount() >= 1, "Completing a link should spawn a current pulse");

        // Advance dt so pulse finishes traversing the ~20px segment at 60 px/s (~0.33s)
        for (int i = 0; i < 12; i++) {
            game.update(0.05f);
        }
        assertEquals(0, game.getActiveCurrentPulseCount(), "Current pulse should complete and clear");
    }

    @Test
    void p3DrySizzleTriggersRedSparksShakeSizzleAndFloatTextWithoutSoldering() {
        Stage3SoundSpy sound = new Stage3SoundSpy();
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless("night_vision_goggles", 1, null);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        game.mouseClicked(mx + game.getPartX(0), my + game.getPartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(0), my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());

        game.selectSolderTool(GoggleAssemblyMinigame.SolderTool.IRON);
        game.getFx().clear();
        game.getShake().reset();

        assertFalse(game.trySolderAt(game.getSolderNodeX(0), game.getSolderNodeY(0)));
        assertFalse(game.isSolderNodeDone(0));
        assertEquals(0, game.getSolderedCount());
        assertEquals(1, sound.solderSizzles, "Dry solder should call playSolderSizzle()");
        assertEquals(1, sound.drySolders, "Dry solder should preserve playDrySolder()");
        assertTrue(game.getShake().isActive(), "Dry solder should trigger short screen shake");
        assertTrue(game.getFx().getActiveParticleCount() > 0, "Dry solder should burst red sparks");
        assertTrue(game.getFx().getActiveTextCount() > 0, "Dry solder should emit floating 'missing flux' text");

        // Immediate second attempt is gated by drySizzleCooldown
        assertFalse(game.trySolderAt(game.getSolderNodeX(0), game.getSolderNodeY(0)));
        assertEquals(1, sound.solderSizzles, "drySizzleCooldown should throttle repeated sizzles");
    }

    @Test
    void p4PartSnapAnimAndBounceBackOutElasticProgressByDtWithoutBlockingRegrab() {
        Stage3SoundSpy sound = new Stage3SoundSpy();
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        List<GoggleAssemblyMinigame.AssemblyPiece> pieces = List.of(
                new GoggleAssemblyMinigame.AssemblyPiece(null, "tactical_frame", 1),
                new GoggleAssemblyMinigame.AssemblyPiece(null, "hydro_module", 1),
                new GoggleAssemblyMinigame.AssemblyPiece(null, "nvg_battery", 1)
        );
        game.startWithPieces("hydro_goggles", pieces, null, null);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Snap chassis first -> triggers shake + ring + burst + clank
        game.getFx().clear();
        game.getShake().reset();
        game.mouseClicked(mx + game.getPartX(0), my + game.getPartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(0), my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        assertTrue(game.isChassisPlaced());
        assertEquals(1, sound.clanks);
        assertTrue(game.getShake().isActive(), "Chassis placement should trigger shake");
        assertTrue(game.getFx().getActiveRingCount() >= 1, "Chassis placement should spawn expanding ring");
        assertTrue(game.getFx().getActiveParticleCount() > 0, "Chassis placement should spawn burst sparks");

        // Drag part 1 away from target and release -> bounce-back (Ease.outElastic, 0.26s) + error border flash
        float origX1 = game.getPartX(1);
        float origY1 = game.getPartY(1);
        game.mouseClicked(mx + origX1, my + origY1, 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + origX1 + 24.0f, my + origY1 + 12.0f, 0, SCREEN_W, SCREEN_H);
        game.mouseReleased(mx + origX1 + 24.0f, my + origY1 + 12.0f, 0, SCREEN_W, SCREEN_H);

        assertFalse(game.isPartSnapped(1));
        assertEquals(0.0f, game.getPartReturnAnim(1), 0.0001f);
        assertTrue(game.getPartErrorFlash(1) > 0.0f, "Bad drop should trigger brief red border flash");
        assertNotEquals(origX1, game.getRenderedPartX(1), 1.0f, "Rendered pos starts at drop point before dt");

        game.update(0.13f);
        float returnMid = game.getPartReturnAnim(1);
        assertTrue(returnMid > 0.45f && returnMid < 0.55f, "Halfway through 0.26s bounce-back should be ~0.5");

        // Re-grabbing mid bounce-back must NOT be blocked
        assertTrue(game.mouseClicked(mx + game.getPartX(1), my + game.getPartY(1), 0, SCREEN_W, SCREEN_H));
        assertEquals(1.0f, game.getPartReturnAnim(1), 0.0001f, "Re-grabbing should cancel bounce-back immediately");

        // Snap part 1 -> partSnapAnim[1] progresses 0 -> 1 over 0.18s
        game.mouseDragged(mx + game.getTargetX(1), my + game.getTargetY(1), 0, SCREEN_W, SCREEN_H);
        assertTrue(game.isPartSnapped(1));
        assertEquals(0.0f, game.getPartSnapAnim(1), 0.0001f);

        game.update(0.09f);
        float snapMid = game.getPartSnapAnim(1);
        assertTrue(snapMid > 0.45f && snapMid < 0.55f, "Halfway through 0.18s snap spring should be ~0.5");
        game.update(0.10f);
        assertEquals(1.0f, game.getPartSnapAnim(1), 0.0001f);
    }

    @Test
    void p5PhaseTransitionCardAndAnimatedStepperAdvanceWithoutBlockingInput() {
        Stage3SoundSpy sound = new Stage3SoundSpy();
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless("night_vision_goggles", 1, null);

        assertEquals(0.0f, game.getStepperProgress(), 0.0001f);
        assertFalse(game.isPhaseCardActive());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Transition ASSEMBLE -> SOLDER
        game.mouseClicked(mx + game.getPartX(0), my + game.getPartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(0), my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());
        assertEquals(1, sound.stepTransitions);
        assertTrue(game.isPhaseCardActive());
        assertTrue(game.getPhaseCardTimer() <= GoggleAssemblyMinigame.PHASE_CARD_DURATION + 0.0001f);
        assertTrue(game.getStepperFlashTimer(0) > 0.0f, "Completed tab 0 should flash");
        assertEquals(0.0f, game.getStepperProgress(), 0.0001f, "Stepper must animate smoothly with dt, not jump");

        // Input MUST NOT be blocked while phase card is active (purely visual)
        assertTrue(game.trySolderAt(game.getSolderNodeX(0), game.getSolderNodeY(0)));
        assertTrue(game.isSolderNodeFluxed(0), "Player can immediately apply flux during 0.35s phase card");

        // Stepper fills smoothly with dt and phase card expires at 0.35s
        game.update(0.15f);
        float progMid = game.getStepperProgress();
        assertTrue(progMid > 0.1f && progMid < 1.0f, "Stepper should be smoothly filling: " + progMid);
        assertTrue(game.isPhaseCardActive());

        game.update(0.21f);
        assertFalse(game.isPhaseCardActive(), "Phase card must expire by 0.35s");
        assertEquals(1.0f, game.getStepperProgress(), 0.001f);

        // Complete SOLDER -> transition to CALIBRATE
        for (int i = 1; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
        }
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
        }
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
        assertEquals(2, sound.stepTransitions);
        assertTrue(game.isPhaseCardActive());
        assertTrue(game.getStepperFlashTimer(1) > 0.0f, "Completed tab 1 should flash");

        // Calibration input also works immediately during phase card
        game.setCalibrationCursorForTest(game.getTargetZoneCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        assertEquals(1, game.getCalibrationsDone());

        // Stepper smoothly reaches 2.0
        for (int i = 0; i < 8; i++) {
            game.update(0.05f);
        }
        assertEquals(2.0f, game.getStepperProgress(), 0.001f);
        assertFalse(game.isPhaseCardActive());
    }
}
