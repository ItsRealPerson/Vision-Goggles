package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import dev.itsrealperson.vision_goggles.network.AssembleBlueprintPacket;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MinigameStage1RevealAndSecurityTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class RevealSoundSpy implements GoggleAssemblyMinigame.SoundPlayer {
        int revealStings, rankStamps, countTicks, stepTransitions;
        int lastStampRank = -1;

        @Override public void playSnap() {}
        @Override public void playSolder(int count, int total) {}
        @Override public void playCalibrateHit(boolean perfect) {}
        @Override public void playCalibrateMiss() {}
        @Override public void playComplete() {}
        @Override public void playStepTransition() { stepTransitions++; }
        @Override public void playRankStamp(int rank) { rankStamps++; lastStampRank = rank; }
        @Override public void playCountTick(float pitch) { countTicks++; }
        @Override public void playRevealSting() { revealStings++; }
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
    void fullRevealSequencePlaysAudioAndCompletesCallbackExactlyOnce() {
        RevealSoundSpy sound = new RevealSoundSpy();
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless("tactical_flashlight", 1, completed::incrementAndGet);
        game.setFullRevealMode(true);

        advanceToCalibrate(game);
        assertEquals(2, sound.stepTransitions);

        game.setCalibrationCursorForTest(game.getTargetZoneCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        assertEquals(ModificationStationBlockEntity.RANK_S, game.getRank());
        assertEquals(1, sound.revealStings);

        // Cannot skip before 0.80s
        game.update(0.40f);
        game.mouseClicked(SCREEN_W / 2.0, SCREEN_H / 2.0, 0, SCREEN_W, SCREEN_H);
        game.keyPressed(32, 0, 0); // Space
        assertTrue(game.isActive());
        assertEquals(0, completed.get());

        // Advance through rank stamp (0.90s) and count ticks (1.20s..1.90s) to full completion (2.60s)
        for (int i = 0; i < 45; i++) {
            game.update(0.05f);
        }
        assertEquals(1, sound.rankStamps);
        assertEquals(ModificationStationBlockEntity.RANK_S, sound.lastStampRank);
        assertTrue(sound.countTicks > 0, "Reveal count-up should emit count ticks");
        assertFalse(game.isActive());
        assertEquals(1, completed.get());

        // Extra updates must never double-fire callback
        game.update(2.0f);
        assertEquals(1, completed.get());
    }

    @Test
    void fullRevealSkipsAfter08sWithClickOrSpaceAndEscAlwaysCancels() {
        AtomicInteger cbSkip = new AtomicInteger(0);
        GoggleAssemblyMinigame g1 = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        g1.startHeadless("tactical_flashlight", 1, cbSkip::incrementAndGet);
        g1.setFullRevealMode(true);
        advanceToCalibrate(g1);
        g1.setCalibrationCursorForTest(g1.getTargetZoneCenter());
        g1.triggerCalibration();

        g1.update(0.85f);
        assertTrue(g1.isActive());
        g1.keyPressed(32, 0, 0); // Space after 0.8s skips
        assertFalse(g1.isActive());
        assertEquals(1, cbSkip.get());
        g1.update(3.0f);
        assertEquals(1, cbSkip.get());

        // ESC during reveal must cancel without invoking callback
        AtomicInteger cbEsc = new AtomicInteger(0);
        GoggleAssemblyMinigame g2 = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        g2.startHeadless("tactical_flashlight", 1, cbEsc::incrementAndGet);
        g2.setFullRevealMode(true);
        advanceToCalibrate(g2);
        g2.setCalibrationCursorForTest(g2.getTargetZoneCenter());
        g2.triggerCalibration();

        g2.update(1.0f);
        g2.keyPressed(256, 0, 0); // ESC
        assertFalse(g2.isActive());
        assertEquals(0, cbEsc.get());
    }

    @Test
    void rankCalculationCoversSABC() {
        // S: 3/3 perfect, 0 misses
        GoggleAssemblyMinigame gS = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        gS.startHeadless("night_vision_goggles", 1, null);
        advanceToCalibrate(gS);
        for (int i = 0; i < 3; i++) {
            gS.setCalibrationCursorForTest(gS.getTargetZoneCenter());
            gS.triggerCalibration();
        }
        assertEquals(3, gS.getRank());

        // A: 1 perfect, 2 good, 1 miss
        GoggleAssemblyMinigame gA = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        gA.startHeadless("night_vision_goggles", 1, null);
        advanceToCalibrate(gA);
        gA.setCalibrationCursorForTest(0.01f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, gA.triggerCalibration());
        gA.setCalibrationCursorForTest(gA.getTargetZoneCenter());
        gA.triggerCalibration();
        for (int i = 0; i < 2; i++) {
            gA.setCalibrationCursorForTest(gA.getTargetZoneCenter() + 0.09f);
            gA.triggerCalibration();
        }
        assertEquals(1, gA.getCalibrationMisses());
        assertEquals(2, gA.getRank());

        // B: 0 perfect, 3 misses
        GoggleAssemblyMinigame gB = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        gB.startHeadless("night_vision_goggles", 1, null);
        advanceToCalibrate(gB);
        for (int i = 0; i < 3; i++) {
            gB.setCalibrationCursorForTest(0.01f);
            gB.triggerCalibration();
        }
        for (int i = 0; i < 3; i++) {
            gB.setCalibrationCursorForTest(gB.getTargetZoneCenter() + 0.09f);
            gB.triggerCalibration();
        }
        assertEquals(3, gB.getCalibrationMisses());
        assertEquals(1, gB.getRank());

        // C: 4 misses
        GoggleAssemblyMinigame gC = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        gC.startHeadless("night_vision_goggles", 1, null);
        advanceToCalibrate(gC);
        for (int i = 0; i < 4; i++) {
            gC.setCalibrationCursorForTest(0.01f);
            gC.triggerCalibration();
        }
        for (int i = 0; i < 3; i++) {
            gC.setCalibrationCursorForTest(gC.getTargetZoneCenter() + 0.09f);
            gC.triggerCalibration();
        }
        assertEquals(4, gC.getCalibrationMisses());
        assertEquals(0, gC.getRank());
    }

    @Test
    void serverSessionValidationEnforcesTimingOwnershipAndRankClamp() {
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();

        // No session -> C
        assertEquals(ModificationStationBlockEntity.RANK_C,
                ModificationStationBlockEntity.validateSessionRank(null, -1L, 3, playerA, 500L, ModificationStationBlockEntity.RANK_S));

        // Wrong player -> C
        assertEquals(ModificationStationBlockEntity.RANK_C,
                ModificationStationBlockEntity.validateSessionRank(playerA, 100L, 3, playerB, 500L, ModificationStationBlockEntity.RANK_S));

        // Too short session (required 3 => min 120 ticks, elapsed 119 -> C)
        assertEquals(ModificationStationBlockEntity.RANK_C,
                ModificationStationBlockEntity.validateSessionRank(playerA, 100L, 3, playerA, 219L, ModificationStationBlockEntity.RANK_S));

        // Valid session (elapsed 120 >= 120 -> clamps to <= S)
        assertEquals(ModificationStationBlockEntity.RANK_S,
                ModificationStationBlockEntity.validateSessionRank(playerA, 100L, 3, playerA, 220L, (byte) 99));
        assertEquals(ModificationStationBlockEntity.RANK_A,
                ModificationStationBlockEntity.validateSessionRank(playerA, 100L, 3, playerA, 220L, ModificationStationBlockEntity.RANK_A));
        assertEquals(ModificationStationBlockEntity.RANK_C,
                ModificationStationBlockEntity.validateSessionRank(playerA, 100L, 3, playerA, 220L, (byte) -5));

        // Server battery ratio table
        assertEquals(1.00f, ModificationStationBlockEntity.batteryRatioForRank(ModificationStationBlockEntity.RANK_S), 0.001f);
        assertEquals(0.93f, ModificationStationBlockEntity.batteryRatioForRank(ModificationStationBlockEntity.RANK_A), 0.001f);
        assertEquals(0.86f, ModificationStationBlockEntity.batteryRatioForRank(ModificationStationBlockEntity.RANK_B), 0.001f);
        assertEquals(0.80f, ModificationStationBlockEntity.batteryRatioForRank(ModificationStationBlockEntity.RANK_C), 0.001f);

        // Packet defaults & enum order
        AssembleBlueprintPacket.Action[] vals = AssembleBlueprintPacket.Action.values();
        assertEquals(AssembleBlueprintPacket.Action.START_MINIGAME, vals[vals.length - 1]);
        AssembleBlueprintPacket pkt = new AssembleBlueprintPacket(BlockPos.ZERO, AssembleBlueprintPacket.Action.FINALIZE_ASSEMBLY, "night_vision_goggles", 0);
        assertEquals(ModificationStationBlockEntity.RANK_C, pkt.getRank());

        // Config default
        ModConfig.ClientConfig cfg = new ModConfig.ClientConfig();
        assertEquals(2, cfg.minigameFx);
    }

    @Test
    void stage1AssetsExistOnDisk() throws Exception {
        Path resRoot = Path.of("src/main/resources/assets/vision_goggles");
        assertTrue(Files.exists(resRoot.resolve("textures/gui/minigame/rank_stamps.png")));
        String soundsJson = Files.readString(resRoot.resolve("sounds.json"));
        for (String key : new String[]{
                "minigame.snap", "minigame.solder_sizzle", "minigame.calibrate_hit",
                "minigame.rank_stamp", "minigame.count_tick", "minigame.reveal_sting"
        }) {
            assertTrue(soundsJson.contains("\"" + key + "\""), "Missing sound event in sounds.json: " + key);
        }
    }
}
