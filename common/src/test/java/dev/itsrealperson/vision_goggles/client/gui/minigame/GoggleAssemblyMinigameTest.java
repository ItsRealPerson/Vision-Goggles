package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.util.ModConfig;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    void fullThreeStepFlowForTriLensGogglesTriggersFinalCallbackOnce() {
        RecordingSound sound = new RecordingSound();
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);

        game.startHeadless("night_vision_goggles", completed::incrementAndGet);
        assertTrue(game.isActive());
        assertEquals(GoggleAssemblyMinigame.Step.ASSEMBLE, game.getStep());
        assertEquals(3, game.getPartCount());
        assertEquals(3, game.getRequiredCalibrations());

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
        for (int i = 0; i < game.getPartCount(); i++) {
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

        // Calibrate all 3 NVG lenses (GOOD, GOOD, PERFECT via Space)
        for (int k = 0; k < 2; k++) {
            float center = game.getTargetZoneCenter();
            game.setCalibrationCursorForTest(center + 0.09f);
            assertEquals(GoggleAssemblyMinigame.CalibrationRating.GOOD, game.triggerCalibration());
            assertEquals(k + 1, game.getCalibrationsDone());
            assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
        }

        float finalCenter = game.getTargetZoneCenter();
        game.setCalibrationCursorForTest(finalCenter);
        assertTrue(game.keyPressed(32, 0, 0)); // GLFW_KEY_SPACE = 32
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.getLastRating());
        assertEquals(3, game.getCalibrationsDone());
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
    void modularSixIngredientBlueprintLoadsAllSixPiecesCleanly() {
        RecordingSound sound = new RecordingSound();
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);

        game.startHeadless("pro_modular_goggles", completed::incrementAndGet);
        assertEquals(6, game.getPartCount());
        assertEquals(3, game.getRequiredCalibrations());
        assertEquals("optics_pro_modular_goggles.png",
                Path.of(game.getVisualProfile().opticsTexture().getPath()).getFileName().toString());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        for (int i = 0; i < 6; i++) {
            float px = game.getPartX(i);
            float py = game.getPartY(i);
            float tx = game.getTargetX(i);
            float ty = game.getTargetY(i);
            game.mouseClicked(mx + px, my + py, 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + tx, my + ty, 0, SCREEN_W, SCREEN_H);
            game.mouseReleased(mx + tx, my + ty, 0, SCREEN_W, SCREEN_H);
            assertTrue(game.isPartSnapped(i), "Modular piece " + i + " should snap");
        }
        assertEquals(6, sound.snaps);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());
    }

    @Test
    void allStationBlueprintsHaveDistinctFaithfulProfilesAndExistingTextures() throws Exception {
        // Parse StationBlueprints.java directly so headless JUnit never initializes Minecraft registries
        String src = Files.readString(Path.of("src/main/java/dev/itsrealperson/vision_goggles/recipe/StationBlueprints.java"));
        Matcher m = Pattern.compile("new Blueprint\\(\\s*\"([a-z0-9_]+)\"").matcher(src);
        List<String> blueprintIds = new ArrayList<>();
        while (m.find()) {
            blueprintIds.add(m.group(1));
        }
        assertTrue(blueprintIds.size() >= 7, "Expected 6 goggle blueprints + tactical_flashlight, found: " + blueprintIds);

        Set<String> opticsTextures = new HashSet<>();
        Path resRoot = Path.of("src/main/resources/assets/vision_goggles");

        for (String id : blueprintIds) {
            GoggleAssemblyMinigame.BlueprintVisualProfile prof = GoggleAssemblyMinigame.getVisualProfile(id);
            assertEquals(id, prof.id(), "Blueprint " + id + " must have a dedicated visual profile");
            assertTrue(opticsTextures.add(prof.opticsTexture().getPath()),
                    "Blueprint " + id + " must have its own unique optics texture");

            assertTrue(Files.exists(resRoot.resolve(prof.opticsTexture().getPath())),
                    "Missing optics texture on disk: " + prof.opticsTexture().getPath());
            assertTrue(Files.exists(resRoot.resolve(prof.chassisTexture().getPath())),
                    "Missing chassis texture on disk: " + prof.chassisTexture().getPath());

            int expectedParts = ("modular_goggles".equals(id) || "pro_modular_goggles".equals(id)) ? 6 : 3;
            assertEquals(expectedParts, GoggleAssemblyMinigame.getDefaultIngredientCountForBlueprint(id),
                    "Ingredient count mismatch for " + id);

            if ("tactical_flashlight".equals(id)) {
                assertEquals(1, prof.requiredCalibrations());
                assertTrue(prof.horizontalChassis());
            } else if ("biometric_goggles".equals(id)) {
                assertEquals(2, prof.requiredCalibrations());
            } else {
                assertEquals(3, prof.requiredCalibrations());
            }
        }
    }

    @Test
    void flashlightBlueprintCalibratesSingleLedReflector() {
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);

        game.startHeadless("tactical_flashlight", completed::incrementAndGet);
        assertEquals(3, game.getPartCount());
        assertEquals(1, game.getRequiredCalibrations());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        for (int i = 0; i < 3; i++) {
            game.mouseClicked(mx + game.getPartX(i), my + game.getPartY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseReleased(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
        }
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());

        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
        }
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());

        game.setCalibrationCursorForTest(game.getTargetZoneCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
    }

    @Test
    void escapeKeyCancelsWithoutInvokingCallback() {
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);

        game.startHeadless("tactical_flashlight", completed::incrementAndGet);
        assertTrue(game.isActive());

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
