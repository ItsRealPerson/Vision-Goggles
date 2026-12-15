package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.util.ModConfig;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GoggleAssemblyMinigameTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class RecordingSound implements GoggleAssemblyMinigame.SoundPlayer {
        int snaps, solders, hits, perfects, misses, completes;
        @Override public void playSnap() { snaps++; }
        @Override public void playSolder(int count, int total) { solders++; }
        @Override public void playCalibrateHit(boolean perfect) { hits++; if (perfect) perfects++; }
        @Override public void playCalibrateMiss() { misses++; }
        @Override public void playComplete() { completes++; }
    }

    @Test
    void fullThreeStepFlowTriggersFinalCallbackOnce() {
        RecordingSound sound = new RecordingSound();
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);

        game.startHeadless("night_vision_goggles", completed::incrementAndGet);
        assertTrue(game.isActive());
        assertEquals(GoggleAssemblyMinigame.Step.ASSEMBLE, game.getStep());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Step 1: Dragging part 0 away from its target does NOT snap and returns to tray on release
        float origX0 = game.getPartX(0);
        float origY0 = game.getPartY(0);
        assertTrue(game.mouseClicked(mx + origX0, my + origY0, 0, SCREEN_W, SCREEN_H));
        assertTrue(game.mouseDragged(mx + origX0 + 8, my + origY0 + 8, 0, SCREEN_W, SCREEN_H));
        assertFalse(game.isPartSnapped(0));
        assertTrue(game.mouseReleased(mx + origX0 + 8, my + origY0 + 8, 0, SCREEN_W, SCREEN_H));
        assertEquals(origX0, game.getPartX(0), 0.01f);
        assertEquals(origY0, game.getPartY(0), 0.01f);

        // Snap all 3 parts within <= 14px magnetic threshold
        for (int i = 0; i < GoggleAssemblyMinigame.PART_COUNT; i++) {
            float px = game.getPartX(i);
            float py = game.getPartY(i);
            float tx = game.getTargetX(i);
            float ty = game.getTargetY(i);
            game.mouseClicked(mx + px, my + py, 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + tx + 8.0, my + ty - 6.0, 0, SCREEN_W, SCREEN_H); // distance = 10 <= 14
            game.mouseReleased(mx + tx + 8.0, my + ty - 6.0, 0, SCREEN_W, SCREEN_H);
            assertTrue(game.isPartSnapped(i), "Part " + i + " should magnetically snap");
        }
        assertEquals(3, sound.snaps);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());

        // Step 2: Out-of-order node should NOT solder before its predecessor
        assertFalse(game.trySolderAt(game.getSolderNodeX(3), game.getSolderNodeY(3)));
        assertEquals(0, game.getSolderedCount());

        // Solder all 18 nodes in order along both PCB traces
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            float nx = game.getSolderNodeX(i);
            float ny = game.getSolderNodeY(i);
            if (i == 0 || i == GoggleAssemblyMinigame.SOLDER_NODES_PER_TRACE) {
                game.mouseClicked(mx + nx, my + ny, 0, SCREEN_W, SCREEN_H);
            } else {
                game.mouseDragged(mx + nx, my + ny, 0, SCREEN_W, SCREEN_H);
            }
            assertTrue(game.isSolderNodeDone(i), "PCB node " + i + " should be soldered");
        }
        assertEquals(GoggleAssemblyMinigame.SOLDER_TOTAL_NODES, game.getSolderedCount());
        assertEquals(GoggleAssemblyMinigame.SOLDER_TOTAL_NODES, sound.solders);
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());

        // Step 3: Miss outside green zone should NOT lose progress or cancel
        game.setCalibrationCursorForTest(0.02f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.MISS, game.triggerCalibration());
        assertEquals(1, sound.misses);
        assertEquals(0, game.getCalibrationsDone());
        assertTrue(game.isActive());

        // First hit: GOOD (inside green zone, outside gold center)
        float center1 = game.getTargetZoneCenter();
        game.setCalibrationCursorForTest(center1 + 0.09f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.GOOD, game.triggerCalibration());
        assertEquals(1, game.getCalibrationsDone());
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());

        // Second hit via SPACE key: PERFECT (dead center)
        float center2 = game.getTargetZoneCenter();
        game.setCalibrationCursorForTest(center2);
        assertTrue(game.keyPressed(32, 0, 0)); // GLFW_KEY_SPACE = 32
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.getLastRating());
        assertEquals(2, game.getCalibrationsDone());
        assertEquals(1, sound.perfects);
        assertEquals(1, sound.completes);
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        assertEquals(0, completed.get(), "Callback fires after brief completion banner");

        // Advance past 0.6s banner -> closes modal and invokes callback exactly once
        game.update(0.35f);
        assertTrue(game.isActive());
        game.update(0.30f);
        assertFalse(game.isActive());
        assertEquals(1, completed.get());

        // Extra updates must not double-fire callback
        game.update(1.0f);
        assertEquals(1, completed.get());
    }

    @Test
    void escapeKeyCancelsWithoutInvokingCallback() {
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);

        game.startHeadless("tactical_flashlight", completed::incrementAndGet);
        assertTrue(game.isActive());

        // GLFW_KEY_ESCAPE = 256
        assertTrue(game.keyPressed(256, 0, 0));
        assertFalse(game.isActive());
        assertEquals(0, completed.get());
    }

    @Test
    void configToggleDefaultsToEnabled() {
        ModConfig.ClientConfig fresh = new ModConfig.ClientConfig();
        assertTrue(fresh.enableCraftingMinigames);
    }
}
