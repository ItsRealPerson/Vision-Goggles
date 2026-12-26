package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import dev.itsrealperson.vision_core.client.gui.minigame.ScreenShake;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class OrdnanceMechanicTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;
    private static final int KEY_SPACE = 32;

    private static final class OrdnanceSoundSpy implements GoggleAssemblyMinigame.SoundPlayer {
        int pourTicks;
        int countTicks;
        int arcSparks;
        int fuseCuts;
        int fuseWrongs;
        int calibrateHits;
        int stepTransitions;
        int rankStamps;
        int revealStings;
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
        @Override public void playRevealSting() { revealStings++; }
        @Override public void playPourTick(float pitch) { pourTicks++; }
        @Override public void playArcSpark() { arcSparks++; }
        @Override public void playFuseCut(int cutCount) { fuseCuts++; }
        @Override public void playFuseWrong() { fuseWrongs++; }
    }

    private static MechanicContext createContext(
            String id, int accentColor, long seed, GuiFx fx, ScreenShake shake, GoggleAssemblyMinigame.SoundPlayer sound) {
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.ORDNANCE, null, null, accentColor, 2);
        GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(id);
        return new MechanicContext(profile, fx, shake, sound, () -> seed, (x, y, c, col) -> {});
    }

    @Test
    void factoryCreatesDedicatedMechanicsAndHorizontalChassisProfile() {
        String id = "test_ordnance_frag";
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.ORDNANCE, null, null, 0xFFE5B84B, 2);
        GoggleAssemblyMinigame.BlueprintVisualProfile profile = GoggleAssemblyMinigame.getVisualProfile(id);

        assertEquals(AssemblyMinigameType.ORDNANCE, profile.type());
        assertTrue(profile.horizontalChassis(), "ORDNANCE must use horizontal chassis in Step 1");

        AssemblyStepMechanic step2 = AssemblyMechanics.create(AssemblyMinigameType.ORDNANCE, 2, profile);
        AssemblyStepMechanic step3 = AssemblyMechanics.create(AssemblyMinigameType.ORDNANCE, 3, profile);
        assertInstanceOf(OrdnanceDoseMechanic.class, step2);
        assertInstanceOf(OrdnanceFuseMechanic.class, step3);
        assertNull(AssemblyMechanics.create(AssemblyMinigameType.ORDNANCE, 1, profile));
        assertNull(AssemblyMechanics.create(AssemblyMinigameType.GOGGLES, 2, profile));

        assertEquals(OrdnanceDoseMechanic.DoseTheme.POWDER, ((OrdnanceDoseMechanic) step2).getTheme());

        // EMP blueprint id -> ENERGY theme
        GoggleAssemblyMinigame.registerCustomProfile("test_emp_grenade", AssemblyMinigameType.ORDNANCE, null, null, 0xFFE5B84B, 2);
        OrdnanceDoseMechanic empDose = new OrdnanceDoseMechanic(GoggleAssemblyMinigame.getVisualProfile("test_emp_grenade"));
        assertEquals(OrdnanceDoseMechanic.DoseTheme.ENERGY, empDose.getTheme());

        // Blue energy accent -> ENERGY theme
        GoggleAssemblyMinigame.registerCustomProfile("test_plasma_charge", AssemblyMinigameType.ORDNANCE, null, null, 0xFF38E4FF, 2);
        OrdnanceDoseMechanic blueDose = new OrdnanceDoseMechanic(GoggleAssemblyMinigame.getVisualProfile("test_plasma_charge"));
        assertEquals(OrdnanceDoseMechanic.DoseTheme.ENERGY, blueDose.getTheme());
    }

    @Test
    void determinismWithSeedForDoseAndFuse() {
        GuiFx fx = new GuiFx();
        ScreenShake shake = new ScreenShake();
        MechanicContext ctx1 = createContext("test_ordnance_det", 0xFFE5B84B, 1337L, fx, shake, GoggleAssemblyMinigame.SoundPlayer.NOOP);
        MechanicContext ctx2 = createContext("test_ordnance_det", 0xFFE5B84B, 1337L, fx, shake, GoggleAssemblyMinigame.SoundPlayer.NOOP);

        OrdnanceDoseMechanic doseA = new OrdnanceDoseMechanic(ctx1.profile());
        OrdnanceDoseMechanic doseB = new OrdnanceDoseMechanic(ctx2.profile());
        doseA.init(ctx1);
        doseB.init(ctx2);

        for (int r = 0; r < OrdnanceDoseMechanic.TOTAL_ROUNDS; r++) {
            float tA = doseA.getTargetForRound(r);
            float tB = doseB.getTargetForRound(r);
            assertEquals(tA, tB, 1e-6f);
            assertTrue(tA >= 0.55f && tA <= 0.85f, "Target must be within [0.55, 0.85]");
        }

        OrdnanceFuseMechanic fuseA = new OrdnanceFuseMechanic(ctx1.profile());
        OrdnanceFuseMechanic fuseB = new OrdnanceFuseMechanic(ctx2.profile());
        fuseA.init(ctx1);
        fuseB.init(ctx2);

        for (int r = 0; r < OrdnanceFuseMechanic.TOTAL_ROUNDS; r++) {
            for (int i = 0; i < OrdnanceFuseMechanic.WIRE_COUNT; i++) {
                assertEquals(fuseA.getRoundOrder(r, i), fuseB.getRoundOrder(r, i));
            }
        }
        // Round 0 and Round 1 must have distinct permutations
        boolean differs = false;
        for (int i = 0; i < OrdnanceFuseMechanic.WIRE_COUNT; i++) {
            if (fuseA.getRoundOrder(0, i) != fuseA.getRoundOrder(1, i)) {
                differs = true;
                break;
            }
        }
        assertTrue(differs, "Fuse round 0 and round 1 cut orders must be distinct");
    }

    @Test
    void doseSpillAndTwoRoundsFlow() {
        GuiFx fx = new GuiFx();
        ScreenShake shake = new ScreenShake();
        OrdnanceSoundSpy sound = new OrdnanceSoundSpy();
        MechanicContext ctx = createContext("test_ordnance_dose", 0xFFE5B84B, 2026L, fx, shake, sound);

        OrdnanceDoseMechanic dose = new OrdnanceDoseMechanic(ctx.profile());
        dose.init(ctx);

        assertEquals(0, dose.getRound());
        assertEquals(0.05f, dose.getHalfBand(), 1e-6f);

        // Hold mouse until overflow > target + 0.08 -> spill!
        dose.mouseClicked(GoggleAssemblyMinigame.Step.SOLDER, 100f, 100f, 0, ctx);
        float target0 = dose.getTarget();
        for (int i = 0; i < 60 && dose.getMistakes() == 0; i++) {
            dose.update(GoggleAssemblyMinigame.Step.SOLDER, 0.05f, ctx);
        }
        assertEquals(1, dose.getMistakes(), "Exceeding target + 0.08 must register a spill mistake");
        assertEquals(0.0f, dose.getFill(), 1e-6f, "Spill must reset fill to 0");
        assertFalse(dose.isPouring(), "Spill must stop pouring");
        assertTrue(shake.isActive(), "Spill must trigger screen shake");
        assertTrue(fx.getActiveParticleCount() > 0, "Spill must emit burst particles");
        assertTrue(fx.getActiveTextCount() >= 1, "Spill must emit floatText");
        assertEquals(1, sound.arcSparks, "Spill must play arc_spark sound");
        assertTrue(sound.countTicks > 0, "Approaching target must play ascending proximity count ticks");
        assertTrue(sound.pourTicks > 0, "Pouring must play pour_tick sound");

        // Round 1: pour with mouse and release inside target band
        fx.clear();
        dose.mouseClicked(GoggleAssemblyMinigame.Step.SOLDER, 100f, 100f, 0, ctx);
        while (dose.getFill() < target0) {
            dose.update(GoggleAssemblyMinigame.Step.SOLDER, 0.01f, ctx);
        }
        dose.mouseReleased(GoggleAssemblyMinigame.Step.SOLDER, 100f, 100f, 0, ctx);
        assertEquals(1, dose.getRound(), "Releasing inside band advances to round 2");
        assertEquals(0.04f, dose.getHalfBand(), 1e-6f, "Round 2 half band must be 0.04 (x0.8)");
        assertTrue(fx.getActiveRingCount() >= 1, "Successful dose must emit ring");
        assertEquals(1, sound.calibrateHits);

        // Round 2: pour with SPACE key and release inside target band
        float target1 = dose.getTarget();
        assertTrue(dose.keyPressed(GoggleAssemblyMinigame.Step.SOLDER, KEY_SPACE, 0, 0, ctx));
        while (dose.getFill() < target1) {
            dose.update(GoggleAssemblyMinigame.Step.SOLDER, 0.01f, ctx);
        }
        assertTrue(dose.keyReleased(GoggleAssemblyMinigame.Step.SOLDER, KEY_SPACE, 0, 0, ctx));
        assertTrue(dose.isStepComplete(GoggleAssemblyMinigame.Step.SOLDER));
        assertTrue(dose.getAccuracy() >= 0.0 && dose.getAccuracy() <= 1.0);
        assertTrue(dose.getAccuracy() > 0.90, "Center hits should yield high accuracy");
    }

    @Test
    void fuseTwoRoundsWithReRevealOnMistake() {
        GuiFx fx = new GuiFx();
        fx.setFxLevel(2);
        ScreenShake shake = new ScreenShake();
        OrdnanceSoundSpy sound = new OrdnanceSoundSpy();
        MechanicContext ctx = createContext("test_ordnance_fuse", 0xFFE5B84B, 9001L, fx, shake, sound);

        OrdnanceFuseMechanic fuse = new OrdnanceFuseMechanic(ctx.profile());
        fuse.init(ctx);

        // Initially shows order for 2.0s, then hides
        assertTrue(fuse.isOrderVisible());
        assertEquals(2.0f, fuse.getRevealTimer(), 1e-5f);
        fuse.update(GoggleAssemblyMinigame.Step.CALIBRATE, 2.05f, ctx);
        assertFalse(fuse.isOrderVisible(), "Order must hide after 2.0s");

        // Click a WRONG wire -> mistake, red flash, shake, fuse_wrong, re-reveal 1.0s
        int expected = fuse.getExpectedWireIndex();
        int wrong = (expected + 1) % OrdnanceFuseMechanic.WIRE_COUNT;
        fuse.mouseClicked(GoggleAssemblyMinigame.Step.CALIBRATE,
                fuse.getWireCenterX(wrong), fuse.getWireCenterY(wrong), 0, ctx);

        assertEquals(1, fuse.getMistakes());
        assertEquals(1, sound.fuseWrongs);
        assertTrue(shake.isActive(), "Wrong wire must trigger shake");
        assertTrue(fx.getFlashAlpha() > 0.0f, "Wrong wire must trigger red flash when fxLevel > 0");
        assertTrue(fuse.isOrderVisible(), "Wrong wire must re-reveal order");
        assertEquals(1.0f, fuse.getRevealTimer(), 1e-5f, "Re-reveal duration must be 1.0s");

        // Complete all 6 cuts in correct order across 2 rounds
        for (int cut = 0; cut < OrdnanceFuseMechanic.TOTAL_CUTS; cut++) {
            int w = fuse.getExpectedWireIndex();
            fuse.mouseClicked(GoggleAssemblyMinigame.Step.CALIBRATE,
                    fuse.getWireCenterX(w), fuse.getWireCenterY(w), 0, ctx);
        }

        assertTrue(fuse.isStepComplete(GoggleAssemblyMinigame.Step.CALIBRATE));
        assertEquals(6, sound.fuseCuts);
        // 1st cut had a mistake prior, remaining 5 were first-try -> 5/6
        assertEquals(5, fuse.getFirstTryHits());
        assertEquals(5.0 / 6.0, fuse.getAccuracy(), 1e-5);
        assertTrue(fuse.getAccuracy() >= 0.0 && fuse.getAccuracy() <= 1.0);
    }

    @Test
    void fullOrdnanceMinigameIntegrationProducesRankSAndYieldBonus() {
        String id = "test_ordnance_full_s";
        GoggleAssemblyMinigame.registerCustomProfile(id, AssemblyMinigameType.ORDNANCE, null, null, 0xFFE5B84B, 2);

        boolean prevYieldBonus = ModConfig.common.ordnanceYieldBonus;
        ModConfig.common.ordnanceYieldBonus = true;
        try {
            OrdnanceSoundSpy sound = new OrdnanceSoundSpy();
            AtomicBoolean completed = new AtomicBoolean(false);
            GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
            game.startHeadless(id, 3, () -> completed.set(true));
            game.setFullRevealMode(true);
            game.setCalibrationSeed(777L);

            assertEquals(AssemblyMinigameType.ORDNANCE, game.getMinigameType());
            assertTrue(game.getVisualProfile().horizontalChassis());

            int mx = game.getModalX(SCREEN_W);
            int my = game.getModalY(SCREEN_H);

            // Step 1: Assemble all pieces
            for (int i = 0; i < game.getPartCount(); i++) {
                if (game.isPartSnapped(i)) continue;
                game.mouseClicked(mx + game.getPartX(i), my + game.getPartY(i), 0, SCREEN_W, SCREEN_H);
                game.mouseDragged(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
            }
            assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());
            assertTrue(game.isPhaseCardActive());

            AssemblyMechanics.CompositeStepMechanic composite =
                    assertInstanceOf(AssemblyMechanics.CompositeStepMechanic.class, game.getMechanic());
            OrdnanceDoseMechanic dose = assertInstanceOf(OrdnanceDoseMechanic.class, composite.getStep2Mechanic());
            OrdnanceFuseMechanic fuse = assertInstanceOf(OrdnanceFuseMechanic.class, composite.getStep3Mechanic());

            // Step 2: 2 perfect dosing rounds
            for (int r = 0; r < OrdnanceDoseMechanic.TOTAL_ROUNDS; r++) {
                float target = dose.getTarget();
                game.mouseClicked(mx + 100.0, my + 100.0, 0, SCREEN_W, SCREEN_H);
                while (dose.getFill() < target) {
                    game.update(0.01f);
                }
                game.mouseReleased(mx + 100.0, my + 100.0, 0, SCREEN_W, SCREEN_H);
            }
            assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
            assertEquals(2, sound.stepTransitions);

            // Step 3: 2 perfect fuze rounds (6/6 first-try cuts)
            for (int c = 0; c < OrdnanceFuseMechanic.TOTAL_CUTS; c++) {
                int w = fuse.getExpectedWireIndex();
                game.mouseClicked(mx + fuse.getWireCenterX(w), my + fuse.getWireCenterY(w), 0, SCREEN_W, SCREEN_H);
            }

            assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
            assertEquals(AssemblyRank.S, game.getRank());
            assertEquals(AssemblyRank.S, game.getRankByte());
            assertEquals(0, composite.getMistakes());
            assertTrue(composite.getAccuracy() >= 0.92);
            assertTrue(game.shouldShowOrdnanceYieldBonus(), "Rank S ORDNANCE with config enabled must show +1 unit bonus");

            ModConfig.common.ordnanceYieldBonus = false;
            assertFalse(game.shouldShowOrdnanceYieldBonus(), "Disabling config must hide +1 unit bonus");
            ModConfig.common.ordnanceYieldBonus = true;

            // Advance reveal timeline to completion
            for (int i = 0; i < 65; i++) {
                game.update(0.05f);
            }
            assertEquals(1, sound.rankStamps);
            assertTrue(completed.get());
            assertFalse(game.isActive());
        } finally {
            ModConfig.common.ordnanceYieldBonus = prevYieldBonus;
        }
    }
}
