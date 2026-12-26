package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.api.VisionGogglesClientAPI;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import net.minecraft.resources.ResourceLocation;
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
        int snaps, clanks, fluxes, solders, drySolders, hits, perfects, misses, completes, motorSpins;
        @Override public void playSnap() { snaps++; }
        @Override public void playChassisClank() { clanks++; }
        @Override public void playFlux(int count, int total) { fluxes++; }
        @Override public void playSolder(int count, int total) { solders++; }
        @Override public void playDrySolder() { drySolders++; }
        @Override public void playCalibrateHit(boolean perfect) { hits++; if (perfect) perfects++; }
        @Override public void playCalibrateMiss() { misses++; }
        @Override public void playComplete() { completes++; }
        @Override public void playMotorSpin(float rpm) { motorSpins++; }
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

        // Step 2: Starts with FLUX applicator; apply flux to all 18 pads -> auto-switches to IRON
        assertEquals(GoggleAssemblyMinigame.SolderTool.FLUX, game.getActiveSolderTool());
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            float nx = game.getSolderNodeX(i);
            float ny = game.getSolderNodeY(i);
            if (i == 0 || i == GoggleAssemblyMinigame.SOLDER_NODES_PER_TRACE) {
                game.mouseClicked(mx + nx, my + ny, 0, SCREEN_W, SCREEN_H);
            } else {
                game.mouseDragged(mx + nx, my + ny, 0, SCREEN_W, SCREEN_H);
            }
            assertTrue(game.isSolderNodeFluxed(i), "PCB node " + i + " should be fluxed");
        }
        assertEquals(GoggleAssemblyMinigame.SOLDER_TOTAL_NODES, game.getFluxedCount());
        assertEquals(GoggleAssemblyMinigame.SOLDER_TOTAL_NODES, sound.fluxes);
        assertEquals(GoggleAssemblyMinigame.SolderTool.IRON, game.getActiveSolderTool());

        // Out-of-order node should NOT solder before its predecessor
        assertFalse(game.trySolderAt(game.getSolderNodeX(3), game.getSolderNodeY(3)));
        assertEquals(0, game.getSolderedCount());

        // Solder all 18 fluxed nodes in order along both PCB traces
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

        // Advance past 0.65s banner -> closes modal and invokes callback exactly once
        game.update(0.35f);
        assertTrue(game.isActive());
        game.update(0.35f);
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

        // Flux then solder all 18 nodes
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
        }
        assertEquals(GoggleAssemblyMinigame.SolderTool.IRON, game.getActiveSolderTool());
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
    void multiItemRecipesOneToNineHaveZeroOverlapAndStayInsideChassisAndWorkArea() {
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        float half = GoggleAssemblyMinigame.PART_SIZE * 0.5f;

        String dlId = "test_datalink_bounds";
        ResourceLocation chassis = new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_chassis_base.png");
        ResourceLocation finalTex = new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_hydro_goggles.png");
        VisionGogglesClientAPI.registerAssemblyMinigameProfile(dlId, AssemblyMinigameType.DATALINK, chassis, finalTex, 0xFF00E5FF, 3);

        for (String bp : new String[]{"modular_goggles", "tactical_flashlight", dlId}) {
            for (int count = 1; count <= 9; count++) {
                game.startHeadless(bp, count, null);
                assertEquals(count, game.getPartCount());

                for (int i = 0; i < count; i++) {
                    float px = game.getPartX(i);
                    float py = game.getPartY(i);
                    float tx = game.getTargetX(i);
                    float ty = game.getTargetY(i);

                    // Strictly inside workbench mat
                    assertTrue(px - half >= GoggleAssemblyMinigame.WORK_X, "Tray left out of bounds for " + bp + " n=" + count + " idx=" + i);
                    assertTrue(px + half <= GoggleAssemblyMinigame.WORK_X + GoggleAssemblyMinigame.WORK_W, "Tray right out of bounds for " + bp + " n=" + count + " idx=" + i);
                    assertTrue(py - half >= GoggleAssemblyMinigame.WORK_Y, "Tray top out of bounds for " + bp + " n=" + count + " idx=" + i);
                    assertTrue(py + half <= GoggleAssemblyMinigame.WORK_Y + GoggleAssemblyMinigame.WORK_H, "Tray bottom out of bounds for " + bp + " n=" + count + " idx=" + i);

                    assertTrue(tx - half >= GoggleAssemblyMinigame.WORK_X, "Target left out of bounds for " + bp + " n=" + count + " idx=" + i);
                    assertTrue(tx + half <= GoggleAssemblyMinigame.WORK_X + GoggleAssemblyMinigame.WORK_W, "Target right out of bounds for " + bp + " n=" + count + " idx=" + i);
                    assertTrue(ty - half >= GoggleAssemblyMinigame.WORK_Y, "Target top out of bounds for " + bp + " n=" + count + " idx=" + i);
                    assertTrue(ty + half <= GoggleAssemblyMinigame.WORK_Y + GoggleAssemblyMinigame.WORK_H, "Target bottom out of bounds for " + bp + " n=" + count + " idx=" + i);

                    // Data-Link chassis body (y=12..45 at 2x -> Y=74..140) must contain all target guides for n<=8
                    if (dlId.equals(bp) && count <= 8) {
                        assertTrue(ty - half >= 74.0f, "Data-Link target top protrudes above chassis for n=" + count + " idx=" + i + " (top=" + (ty - half) + ")");
                        assertTrue(ty + half <= 140.0f, "Data-Link target bottom protrudes below chassis for n=" + count + " idx=" + i + " (bot=" + (ty + half) + ")");
                    }

                    // Pairwise non-overlap: tray-tray, target-target, and tray-target
                    for (int j = 0; j < count; j++) {
                        if (i != j) {
                            assertFalse(boxesOverlap(px, py, game.getPartX(j), game.getPartY(j), GoggleAssemblyMinigame.PART_SIZE),
                                    "Tray overlap for " + bp + " n=" + count + " between " + i + " and " + j);
                            assertFalse(boxesOverlap(tx, ty, game.getTargetX(j), game.getTargetY(j), GoggleAssemblyMinigame.PART_SIZE),
                                    "Target overlap for " + bp + " n=" + count + " between " + i + " and " + j);
                        }
                        assertFalse(boxesOverlap(px, py, game.getTargetX(j), game.getTargetY(j), GoggleAssemblyMinigame.PART_SIZE),
                                "Tray/target overlap for " + bp + " n=" + count + " tray=" + i + " target=" + j);
                    }
                }
            }
        }
    }

    private static boolean boxesOverlap(float x1, float y1, float x2, float y2, float size) {
        return Math.abs(x1 - x2) < size - 0.5f && Math.abs(y1 - y2) < size - 0.5f;
    }

    @Test
    void droneProfileRegisteredViaApiCompletesRotorsAndTelemetryFlow() {
        String bpId = "test_recon_drone";
        ResourceLocation chassis = new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_chassis_base.png");
        ResourceLocation finalTex = new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_modular_goggles.png");
        VisionGogglesClientAPI.registerAssemblyMinigameProfile(bpId, AssemblyMinigameType.DRONE, chassis, finalTex, 0xFF38E4FF, 2);

        RecordingSound sound = new RecordingSound();
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless(bpId, 5, completed::incrementAndGet);

        assertEquals(AssemblyMinigameType.DRONE, game.getMinigameType());
        assertEquals(2, game.getRequiredCalibrations());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Step 1: Assemble 5 parts
        for (int i = 0; i < 5; i++) {
            game.mouseClicked(mx + game.getPartX(i), my + game.getPartY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseReleased(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
        }
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());

        // Step 2 (DRONE): Hold click on all 4 corner rotors until RPM reaches 1.0
        for (int r = 0; r < GoggleAssemblyMinigame.ROTOR_COUNT; r++) {
            game.mouseClicked(mx + game.getRotorX(r), my + game.getRotorY(r), 0, SCREEN_W, SCREEN_H);
            for (int tick = 0; tick < 20; tick++) {
                game.update(0.05f);
            }
            game.mouseReleased(mx + game.getRotorX(r), my + game.getRotorY(r), 0, SCREEN_W, SCREEN_H);
            assertTrue(game.isRotorBalanced(r), "Rotor " + r + " should be balanced");
        }
        assertEquals(4, game.getBalancedRotorCount());
        assertTrue(sound.motorSpins > 0, "Drone rotor balancing should emit motor spin audio");
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());

        // Step 3 (DRONE): Lock 2 telemetry targets
        for (int k = 0; k < 2; k++) {
            game.setCalibrationCursorForTest(game.getTargetZoneCenter());
            assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        }
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        game.update(0.70f);
        assertFalse(game.isActive());
        assertEquals(1, completed.get());
    }

    @Test
    void datalinkProfileRegisteredViaApiCompletesBusWiringAndFrequencyFlow() {
        String bpId = "test_tactical_datalink";
        ResourceLocation chassis = new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_chassis_base.png");
        ResourceLocation finalTex = new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_hydro_goggles.png");
        VisionGogglesClientAPI.registerAssemblyMinigameProfile(bpId, AssemblyMinigameType.DATALINK, chassis, finalTex, 0xFF00E5FF, 3);

        RecordingSound sound = new RecordingSound();
        AtomicInteger completed = new AtomicInteger(0);
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless(bpId, 4, completed::incrementAndGet);

        assertEquals(AssemblyMinigameType.DATALINK, game.getMinigameType());
        assertEquals(3, game.getRequiredCalibrations());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Step 1: Assemble 4 parts
        for (int i = 0; i < 4; i++) {
            game.mouseClicked(mx + game.getPartX(i), my + game.getPartY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseReleased(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
        }
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());

        // Step 2 (DATALINK): Drag all 3 colored bus wires left -> right
        for (int w = 0; w < GoggleAssemblyMinigame.WIRE_COUNT; w++) {
            game.mouseClicked(mx + game.getWireStartX(w), my + game.getWireStartY(w), 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + game.getWireEndX(w), my + game.getWireEndY(w), 0, SCREEN_W, SCREEN_H);
            game.mouseReleased(mx + game.getWireEndX(w), my + game.getWireEndY(w), 0, SCREEN_W, SCREEN_H);
            assertTrue(game.isWireConnected(w), "Bus wire " + w + " should connect");
        }
        assertEquals(3, game.getConnectedWireCount());
        assertTrue(game.isDatalinkSyncPhase(), "Should enter SYNC switch phase after 3 wires");
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());

        // Wrong switch order (press 2 before 1) must reset progress and emit miss
        game.mouseClicked(mx + game.getSyncSwitchX(1), my + game.getSyncSwitchY(1), 0, SCREEN_W, SCREEN_H);
        assertEquals(0, game.getSyncSwitchProgress());
        assertEquals(1, sound.misses);

        // Press switches 1 -> 2 -> 3 in order
        for (int s = 0; s < GoggleAssemblyMinigame.SYNC_SWITCH_COUNT; s++) {
            game.mouseClicked(mx + game.getSyncSwitchX(s), my + game.getSyncSwitchY(s), 0, SCREEN_W, SCREEN_H);
            assertEquals(s + 1, game.getSyncSwitchProgress());
        }
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());

        // Step 3 (DATALINK): Tune 3 RF frequency targets
        for (int k = 0; k < 3; k++) {
            game.setCalibrationCursorForTest(game.getTargetZoneCenter());
            assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        }
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        game.update(0.70f);
        assertFalse(game.isActive());
        assertEquals(1, completed.get());
    }

    @Test
    void configToggleDefaultsToEnabled() {
        ModConfig.ClientConfig fresh = new ModConfig.ClientConfig();
        assertTrue(fresh.enableCraftingMinigames);
    }

    @Test
    void chassisFirstHidesChassisUntilBasePlacedThenRevealsOtherParts() {
        RecordingSound sound = new RecordingSound();
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        List<GoggleAssemblyMinigame.AssemblyPiece> pieces = List.of(
                new GoggleAssemblyMinigame.AssemblyPiece(null, "tactical_frame", 1),
                new GoggleAssemblyMinigame.AssemblyPiece(null, "hydro_module", 1),
                new GoggleAssemblyMinigame.AssemblyPiece(null, "nvg_battery", 1)
        );
        game.startWithPieces("hydro_goggles", pieces, null, null);

        assertTrue(game.hasChassisFirst());
        assertFalse(game.isChassisPlaced(), "Chassis must start unplaced on empty mat");
        assertEquals(0, game.getChassisPieceIndex());

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Attempting to drag a non-chassis piece before chassis is placed must be ignored
        game.mouseClicked(mx + game.getPartX(1), my + game.getPartY(1), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(1), my + game.getTargetY(1), 0, SCREEN_W, SCREEN_H);
        game.mouseReleased(mx + game.getTargetX(1), my + game.getTargetY(1), 0, SCREEN_W, SCREEN_H);
        assertFalse(game.isPartSnapped(1), "Non-chassis part cannot be placed before chassis");

        // Snap chassis within <= 18px threshold (distance = 16px)
        game.mouseClicked(mx + game.getPartX(0), my + game.getPartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(0) + 16.0f, my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseReleased(mx + game.getTargetX(0) + 16.0f, my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        assertTrue(game.isChassisPlaced(), "Chassis should now be mounted on mat");
        assertTrue(game.isPartSnapped(0));
        assertEquals(1, sound.clanks);
        // Remaining 2 parts must be symmetrically centered vertically on left/right trays
        assertEquals(game.getPartY(1), game.getPartY(2), 0.01f, "Remaining 2 parts must align symmetrically");

        // Now remaining pieces snap cleanly
        for (int i = 1; i < 3; i++) {
            game.mouseClicked(mx + game.getPartX(i), my + game.getPartY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseDragged(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
            game.mouseReleased(mx + game.getTargetX(i), my + game.getTargetY(i), 0, SCREEN_W, SCREEN_H);
            assertTrue(game.isPartSnapped(i));
        }
        assertEquals(2, sound.snaps);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());
    }

    @Test
    void fluxRequiredBeforeSolderingIronCanSolderAndCompletesStep2() {
        RecordingSound sound = new RecordingSound();
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(sound);
        game.startHeadless("night_vision_goggles", 1, null);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        game.mouseClicked(mx + game.getPartX(0), my + game.getPartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(0), my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        assertEquals(GoggleAssemblyMinigame.Step.SOLDER, game.getStep());
        assertEquals(GoggleAssemblyMinigame.SolderTool.FLUX, game.getActiveSolderTool());

        // Manually switch to IRON via tool dock button before applying flux -> dry sizzle, does NOT solder
        game.mouseClicked(mx + GoggleAssemblyMinigame.TOOL_BTN_X + 5, my + GoggleAssemblyMinigame.IRON_BTN_Y + 5, 0, SCREEN_W, SCREEN_H);
        assertEquals(GoggleAssemblyMinigame.SolderTool.IRON, game.getActiveSolderTool());
        assertFalse(game.trySolderAt(game.getSolderNodeX(0), game.getSolderNodeY(0)));
        assertFalse(game.isSolderNodeDone(0));
        assertEquals(0, game.getSolderedCount());
        assertTrue(game.isNeedFluxWarningActive(), "Trying to solder without flux should show warning");
        assertEquals(1, sound.drySolders);

        // Switch back to FLUX via tool dock button and coat all 18 pads
        game.mouseClicked(mx + GoggleAssemblyMinigame.TOOL_BTN_X + 5, my + GoggleAssemblyMinigame.FLUX_BTN_Y + 5, 0, SCREEN_W, SCREEN_H);
        assertEquals(GoggleAssemblyMinigame.SolderTool.FLUX, game.getActiveSolderTool());
        assertFalse(game.isNeedFluxWarningActive());

        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
            assertTrue(game.isSolderNodeFluxed(i));
        }
        assertEquals(GoggleAssemblyMinigame.SOLDER_TOTAL_NODES, game.getFluxedCount());
        assertEquals(GoggleAssemblyMinigame.SOLDER_TOTAL_NODES, sound.fluxes);
        assertEquals(GoggleAssemblyMinigame.SolderTool.IRON, game.getActiveSolderTool(), "Should auto-switch to IRON once all pads have flux");

        // Now soldering iron solders all 18 pads cleanly and advances to CALIBRATE
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
            assertTrue(game.isSolderNodeDone(i));
        }
        assertEquals(GoggleAssemblyMinigame.SOLDER_TOTAL_NODES, sound.solders);
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());
    }

    @Test
    void calibrationSpeedProgressesAndEvaluatesPerfectVsGoodQuality() {
        GoggleAssemblyMinigame game = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        game.startHeadless("night_vision_goggles", 1, null);
        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        game.mouseClicked(mx + game.getPartX(0), my + game.getPartY(0), 0, SCREEN_W, SCREEN_H);
        game.mouseDragged(mx + game.getTargetX(0), my + game.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        // Flux then solder all 18 nodes
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
        }
        assertEquals(GoggleAssemblyMinigame.SolderTool.IRON, game.getActiveSolderTool());
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(game.trySolderAt(game.getSolderNodeX(i), game.getSolderNodeY(i)));
        }
        assertEquals(GoggleAssemblyMinigame.Step.CALIBRATE, game.getStep());

        float s0 = game.getCalibrationSpeed();
        // Lens 1: GOOD
        game.setCalibrationCursorForTest(game.getTargetZoneCenter() + 0.09f);
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.GOOD, game.triggerCalibration());
        float s1 = game.getCalibrationSpeed();
        assertTrue(s1 > s0 * 1.15f, "Lens 2 should accelerate (~1.22x)");

        // Lens 2: PERFECT
        game.setCalibrationCursorForTest(game.getTargetZoneCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        float s2 = game.getCalibrationSpeed();
        assertTrue(s2 > s1 * 1.10f, "Lens 3 should accelerate further (~1.42x)");

        // Lens 3: PERFECT -> 2/3 perfect (>= 50%) => PERFECT quality
        game.setCalibrationCursorForTest(game.getTargetZoneCenter());
        assertEquals(GoggleAssemblyMinigame.CalibrationRating.PERFECT, game.triggerCalibration());
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, game.getStep());
        assertTrue(game.isPerfectQuality(), "2/3 perfect hits should grant PERFECT quality");

        // Separate run with 0/3 perfect => GOOD quality (not perfect)
        GoggleAssemblyMinigame goodOnly = new GoggleAssemblyMinigame(GoggleAssemblyMinigame.SoundPlayer.NOOP);
        goodOnly.startHeadless("night_vision_goggles", 1, null);
        goodOnly.mouseClicked(mx + goodOnly.getPartX(0), my + goodOnly.getPartY(0), 0, SCREEN_W, SCREEN_H);
        goodOnly.mouseDragged(mx + goodOnly.getTargetX(0), my + goodOnly.getTargetY(0), 0, SCREEN_W, SCREEN_H);
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(goodOnly.trySolderAt(goodOnly.getSolderNodeX(i), goodOnly.getSolderNodeY(i)));
        }
        for (int i = 0; i < GoggleAssemblyMinigame.SOLDER_TOTAL_NODES; i++) {
            assertTrue(goodOnly.trySolderAt(goodOnly.getSolderNodeX(i), goodOnly.getSolderNodeY(i)));
        }
        for (int k = 0; k < 3; k++) {
            goodOnly.setCalibrationCursorForTest(goodOnly.getTargetZoneCenter() + 0.09f);
            assertEquals(GoggleAssemblyMinigame.CalibrationRating.GOOD, goodOnly.triggerCalibration());
        }
        assertEquals(GoggleAssemblyMinigame.Step.COMPLETE, goodOnly.getStep());
        assertFalse(goodOnly.isPerfectQuality(), "0/3 perfect hits should be GOOD quality (80% battery)");
    }
}
