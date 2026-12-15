package dev.itsrealperson.vision_goggles.client.gui.minigame;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Integrated 3-step tactile pixel-art assembly minigame rendered as a centered modal
 * inside {@link dev.itsrealperson.vision_goggles.client.gui.ModificationStationScreen}
 * without opening a new Screen or closing the server container.
 * <p>
 * Steps:
 * 1. ASSEMBLE - drag 3 parts onto dashed blue chassis guide slots (magnetic snap within 14px)
 * 2. SOLDER - trace 2 copper PCB circuits (18 nodes total) by holding and dragging
 * 3. CALIBRATE - hit 2 optical timing calibrations (click or Space) on a smooth bar
 */
public class GoggleAssemblyMinigame {

    public enum Step {
        ASSEMBLE,
        SOLDER,
        CALIBRATE,
        COMPLETE
    }

    public enum CalibrationRating {
        NONE,
        MISS,
        GOOD,
        PERFECT
    }

    public interface SoundPlayer {
        SoundPlayer NOOP = new SoundPlayer() {
            @Override public void playSnap() {}
            @Override public void playSolder(int count, int total) {}
            @Override public void playCalibrateHit(boolean perfect) {}
            @Override public void playCalibrateMiss() {}
            @Override public void playComplete() {}
        };

        void playSnap();
        void playSolder(int count, int total);
        void playCalibrateHit(boolean perfect);
        void playCalibrateMiss();
        void playComplete();

        static SoundPlayer minecraft() {
            return new SoundPlayer() {
                @Override
                public void playSnap() {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.getSoundManager() != null) {
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_STONECUTTER_SELECT_RECIPE, 1.15f, 0.7f));
                    }
                }

                @Override
                public void playSolder(int count, int total) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.getSoundManager() != null) {
                        float pitch = 1.05f + 0.55f * (count / (float) Math.max(1, total));
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, pitch, 0.28f));
                    }
                }

                @Override
                public void playCalibrateHit(boolean perfect) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.getSoundManager() != null) {
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(
                                SoundEvents.EXPERIENCE_ORB_PICKUP,
                                perfect ? 1.65f : 1.25f,
                                0.55f
                        ));
                    }
                }

                @Override
                public void playCalibrateMiss() {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.getSoundManager() != null) {
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS.value(), 0.75f, 0.55f));
                    }
                }

                @Override
                public void playComplete() {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.getSoundManager() != null) {
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.ANVIL_USE, 1.25f, 0.35f));
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_LEVELUP, 1.35f, 0.40f));
                    }
                }
            };
        }
    }

    // 2D Pixel-Art Sprite Assets (rendered at exact integer scale, nearest-neighbor)
    private static final ResourceLocation TEX_WORKBENCH_MAT =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/workbench_mat.png");     // 112x64
    private static final ResourceLocation TEX_CHASSIS_BASE =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_chassis_base.png"); // 96x48
    private static final ResourceLocation TEX_PCB_BOARD =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_pcb_board.png");    // 96x48
    private static final ResourceLocation TEX_OPTICS_FRONT =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_optics_front.png"); // 96x48
    private static final ResourceLocation TEX_ASSEMBLY_PARTS =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/assembly_parts.png");      // 64x32 (4x2 of 16x16)

    // Modal geometry (modal-local coordinates, sized for exact 2x mat = 224x128)
    public static final int MODAL_W = 244;
    public static final int MODAL_H = 184;
    public static final int WORK_X = 10;
    public static final int WORK_Y = 34;
    public static final int WORK_W = 224; // 112 * 2
    public static final int WORK_H = 128; // 64 * 2

    // Sprite layout offsets inside work area (2x integer scale)
    private static final int CHASSIS_OFF_X = WORK_X + 16; // (224 - 192) / 2
    private static final int CHASSIS_OFF_Y = WORK_Y + 16; // (128 - 96) / 2
    private static final int PCB_OFF_X = WORK_X + 16;
    private static final int PCB_OFF_Y = WORK_Y + 8;
    private static final int OPTICS_OFF_X = WORK_X + 16;
    private static final int OPTICS_OFF_Y = WORK_Y + 2;

    // Step 1 constants
    public static final int PART_COUNT = 3;
    public static final int PART_SIZE = 32; // 16 * 2 exact nearest-neighbor
    public static final double SNAP_RADIUS = 14.0;

    // Step 2 constants (2 traces x 9 nodes = 18 nodes)
    public static final int SOLDER_NODES_PER_TRACE = 9;
    public static final int SOLDER_TOTAL_NODES = SOLDER_NODES_PER_TRACE * 2;
    public static final double SOLDER_HIT_RADIUS = 11.5;

    // Step 3 constants
    public static final int REQUIRED_CALIBRATIONS = 2;
    public static final float GOOD_HALF_WIDTH = 0.14f;
    public static final float PERFECT_HALF_WIDTH = 0.045f;
    public static final float COMPLETE_BANNER_SECONDS = 0.60f;
    private static final float MAX_DT_SECONDS = 0.05f;

    // GLFW key codes (kept as constants so headless unit tests do not load LWJGL)
    private static final int KEY_ESCAPE = 256;
    private static final int KEY_SPACE = 32;

    private final SoundPlayer sound;

    private boolean active = false;
    private Step step = Step.ASSEMBLE;
    private String blueprintId = "night_vision_goggles";
    private List<ItemStack> partIcons = Collections.emptyList();
    private ItemStack resultIcon = null;
    private Runnable onCompleteCallback = null;
    private boolean completionFired = false;

    // Timing
    private long lastFrameNanos = 0L;
    private float elapsedSeconds = 0.0f;
    private float completeTimer = 0.0f;

    // Step 1: Assemble parts (centers in modal-local coordinates)
    private final float[] partOriginX = new float[PART_COUNT];
    private final float[] partOriginY = new float[PART_COUNT];
    private final float[] partX = new float[PART_COUNT];
    private final float[] partY = new float[PART_COUNT];
    private final float[] targetX = new float[PART_COUNT];
    private final float[] targetY = new float[PART_COUNT];
    private final boolean[] partSnapped = new boolean[PART_COUNT];
    private int draggingPart = -1;
    private float dragOffsetX = 0.0f;
    private float dragOffsetY = 0.0f;

    // Step 2: PCB Soldering (18 nodes: 0..8 trace A, 9..17 trace B)
    private final float[] nodeX = new float[SOLDER_TOTAL_NODES];
    private final float[] nodeY = new float[SOLDER_TOTAL_NODES];
    private final boolean[] nodeSoldered = new boolean[SOLDER_TOTAL_NODES];
    private boolean solderingDrag = false;
    private float lastSolderMouseX = -1.0f;
    private float lastSolderMouseY = -1.0f;

    // Step 3: Optical Calibration
    private int calibrationsDone = 0;
    private float cursorPos = 0.0f;
    private float cursorDir = 1.0f;
    private float cursorSpeed = 1.15f;
    private float targetCenter = 0.50f;
    private CalibrationRating lastRating = CalibrationRating.NONE;
    private float feedbackTimer = 0.0f;

    // Lightweight pixel sparks
    private static final class Spark {
        float x, y, vx, vy, life, maxLife;
        int color;
        Spark(float x, float y, float vx, float vy, float life, int color) {
            this.x = x; this.y = y; this.vx = vx; this.vy = vy;
            this.life = life; this.maxLife = life; this.color = color;
        }
    }
    private final List<Spark> sparks = new ArrayList<>();

    public GoggleAssemblyMinigame() {
        this(SoundPlayer.minecraft());
    }

    public GoggleAssemblyMinigame(SoundPlayer sound) {
        this.sound = (sound != null) ? sound : SoundPlayer.NOOP;
    }

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    public void start(StationBlueprints.Blueprint blueprint, Runnable onComplete) {
        String id = (blueprint != null) ? blueprint.id() : "night_vision_goggles";
        List<ItemStack> icons = new ArrayList<>(PART_COUNT);
        ItemStack res = null;
        if (blueprint != null) {
            res = blueprint.createDefaultResult();
            List<StationBlueprints.IngredientReq> reqs = blueprint.ingredients();
            for (int i = 0; i < PART_COUNT; i++) {
                if (reqs != null && !reqs.isEmpty()) {
                    icons.add(reqs.get(Math.min(i, reqs.size() - 1)).asStack());
                } else {
                    icons.add(res);
                }
            }
        }
        start(id, icons, res, onComplete);
    }

    public void startHeadless(String blueprintId, Runnable onComplete) {
        start(blueprintId, Collections.emptyList(), null, onComplete);
    }

    public void start(String blueprintId, List<ItemStack> partIcons, ItemStack resultIcon, Runnable onComplete) {
        this.blueprintId = (blueprintId != null && !blueprintId.isEmpty()) ? blueprintId : "night_vision_goggles";
        this.partIcons = (partIcons != null) ? new ArrayList<>(partIcons) : Collections.emptyList();
        this.resultIcon = resultIcon;
        this.onCompleteCallback = onComplete;
        this.completionFired = false;

        this.active = true;
        this.step = Step.ASSEMBLE;
        this.lastFrameNanos = 0L;
        this.elapsedSeconds = 0.0f;
        this.completeTimer = 0.0f;
        this.sparks.clear();

        initAssembleLayout();
        initSolderLayout();
        initCalibrationState();
    }

    public void cancel() {
        this.active = false;
        this.draggingPart = -1;
        this.solderingDrag = false;
        this.sparks.clear();
        this.onCompleteCallback = null;
    }

    public boolean isActive() {
        return active;
    }

    public Step getStep() {
        return step;
    }

    public String getBlueprintId() {
        return blueprintId;
    }

    // ─── Layout Initialization ────────────────────────────────────────────────

    private void initAssembleLayout() {
        // Left tray (2 parts) & Right tray (1 part) aligned to workbench_mat.png recessed trays (2x)
        partOriginX[0] = WORK_X + 24; // (4 + 8) * 2
        partOriginY[0] = WORK_Y + 38; // (11 + 8) * 2

        partOriginX[1] = WORK_X + 24; // (4 + 8) * 2
        partOriginY[1] = WORK_Y + 90; // (37 + 8) * 2

        partOriginX[2] = WORK_X + 200; // (92 + 8) * 2
        partOriginY[2] = WORK_Y + 64;  // (24 + 8) * 2

        // Target dashed blue guide slots aligned to goggle_chassis_base.png bays (2x)
        targetX[0] = CHASSIS_OFF_X + 35 * 2; // Optical lenses bay
        targetY[0] = CHASSIS_OFF_Y + 18 * 2;

        targetX[1] = CHASSIS_OFF_X + 61 * 2; // Sensor / DSP bay
        targetY[1] = CHASSIS_OFF_Y + 18 * 2;

        targetX[2] = CHASSIS_OFF_X + 48 * 2; // Battery / mount bay
        targetY[2] = CHASSIS_OFF_Y + 35 * 2;

        for (int i = 0; i < PART_COUNT; i++) {
            partX[i] = partOriginX[i];
            partY[i] = partOriginY[i];
            partSnapped[i] = false;
        }
        draggingPart = -1;
    }

    private void initSolderLayout() {
        // Exact copper pad centers from goggle_pcb_board.png (96x48 rendered at 2x at PCB_OFF_X, PCB_OFF_Y)
        int[][] traceAPx = {
                {10, 10}, {20, 10}, {30, 10}, {38, 15}, {48, 15}, {58, 15}, {66, 10}, {76, 10}, {86, 10}
        };
        int[][] traceBPx = {
                {10, 37}, {20, 37}, {30, 37}, {38, 32}, {48, 32}, {58, 32}, {66, 37}, {76, 37}, {86, 37}
        };

        for (int i = 0; i < SOLDER_NODES_PER_TRACE; i++) {
            nodeX[i] = PCB_OFF_X + traceAPx[i][0] * 2;
            nodeY[i] = PCB_OFF_Y + traceAPx[i][1] * 2;
            nodeSoldered[i] = false;

            int j = SOLDER_NODES_PER_TRACE + i;
            nodeX[j] = PCB_OFF_X + traceBPx[i][0] * 2;
            nodeY[j] = PCB_OFF_Y + traceBPx[i][1] * 2;
            nodeSoldered[j] = false;
        }
        solderingDrag = false;
        lastSolderMouseX = -1.0f;
        lastSolderMouseY = -1.0f;
    }

    private void initCalibrationState() {
        calibrationsDone = 0;
        cursorPos = 0.08f;
        cursorDir = 1.0f;
        cursorSpeed = 1.15f;
        targetCenter = 0.50f;
        lastRating = CalibrationRating.NONE;
        feedbackTimer = 0.0f;
    }

    // ─── Update Tick (Wall-Clock & Headless Testable) ─────────────────────────

    public void updateFromClock() {
        long now = System.nanoTime();
        if (lastFrameNanos == 0L) {
            lastFrameNanos = now;
            return;
        }
        float dt = (now - lastFrameNanos) / 1_000_000_000.0f;
        lastFrameNanos = now;
        if (dt < 0.0f) dt = 0.0f;
        if (dt > MAX_DT_SECONDS) dt = MAX_DT_SECONDS;
        update(dt);
    }

    public void update(float dt) {
        if (!active || dt <= 0.0f) return;
        elapsedSeconds += dt;

        if (feedbackTimer > 0.0f) {
            feedbackTimer = Math.max(0.0f, feedbackTimer - dt);
        }

        // Update sparks
        Iterator<Spark> it = sparks.iterator();
        while (it.hasNext()) {
            Spark s = it.next();
            s.x += s.vx * dt;
            s.y += s.vy * dt;
            s.vy += 90.0f * dt;
            s.life -= dt;
            if (s.life <= 0.0f) {
                it.remove();
            }
        }

        if (step == Step.CALIBRATE) {
            cursorPos += cursorDir * cursorSpeed * dt;
            if (cursorPos >= 1.0f) {
                cursorPos = 1.0f;
                cursorDir = -1.0f;
            } else if (cursorPos <= 0.0f) {
                cursorPos = 0.0f;
                cursorDir = 1.0f;
            }
        } else if (step == Step.COMPLETE) {
            completeTimer += dt;
            if (completeTimer >= COMPLETE_BANNER_SECONDS) {
                finishAndInvokeCallback();
            }
        }
    }

    private void finishAndInvokeCallback() {
        if (completionFired) return;
        completionFired = true;
        active = false;
        Runnable cb = onCompleteCallback;
        onCompleteCallback = null;
        if (cb != null) {
            cb.run();
        }
    }

    // ─── Input Handling ───────────────────────────────────────────────────────

    public int getModalX(int screenW) {
        return Math.max(4, (screenW - MODAL_W) / 2);
    }

    public int getModalY(int screenH) {
        return Math.max(4, (screenH - MODAL_H) / 2);
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active) return false;
        if (button != 0) return true;

        float lx = (float) (mouseX - getModalX(screenW));
        float ly = (float) (mouseY - getModalY(screenH));

        // Top-right close [X] button (unless already completing)
        if (step != Step.COMPLETE && lx >= MODAL_W - 18 && lx <= MODAL_W - 4 && ly >= 4 && ly <= 16) {
            cancel();
            return true;
        }

        if (step == Step.COMPLETE) {
            finishAndInvokeCallback();
            return true;
        }

        if (step == Step.ASSEMBLE) {
            return handleAssembleClick(lx, ly);
        } else if (step == Step.SOLDER) {
            if (isInsideWorkArea(lx, ly)) {
                solderingDrag = true;
                lastSolderMouseX = lx;
                lastSolderMouseY = ly;
                trySolderAt(lx, ly);
            }
            return true;
        } else if (step == Step.CALIBRATE) {
            if (isInsideWorkArea(lx, ly)) {
                triggerCalibration();
            }
            return true;
        }
        return true;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active) return false;
        if (button != 0) return true;

        float lx = (float) (mouseX - getModalX(screenW));
        float ly = (float) (mouseY - getModalY(screenH));

        if (step == Step.ASSEMBLE && draggingPart >= 0) {
            float nx = clamp(lx - dragOffsetX, WORK_X + 12, WORK_X + WORK_W - 12);
            float ny = clamp(ly - dragOffsetY, WORK_Y + 12, WORK_Y + WORK_H - 12);
            partX[draggingPart] = nx;
            partY[draggingPart] = ny;
            checkMagneticSnap(draggingPart);
            return true;
        } else if (step == Step.SOLDER && solderingDrag) {
            trySolderSegment(lastSolderMouseX, lastSolderMouseY, lx, ly);
            lastSolderMouseX = lx;
            lastSolderMouseY = ly;
            return true;
        }
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active) return false;
        if (step == Step.ASSEMBLE && draggingPart >= 0) {
            int idx = draggingPart;
            if (!checkMagneticSnap(idx)) {
                // Return smoothly to tray slot
                partX[idx] = partOriginX[idx];
                partY[idx] = partOriginY[idx];
            }
            draggingPart = -1;
            return true;
        }
        if (step == Step.SOLDER) {
            solderingDrag = false;
            return true;
        }
        return true;
    }

    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!active) return false;
        if (keyCode == KEY_ESCAPE) {
            if (step == Step.COMPLETE) {
                finishAndInvokeCallback();
            } else {
                cancel();
            }
            return true;
        }
        if (keyCode == KEY_SPACE && step == Step.CALIBRATE) {
            triggerCalibration();
            return true;
        }
        return true;
    }

    // ─── Step 1 Logic ─────────────────────────────────────────────────────────

    private boolean handleAssembleClick(float lx, float ly) {
        float half = PART_SIZE * 0.5f + 2.0f;
        for (int i = PART_COUNT - 1; i >= 0; i--) {
            if (partSnapped[i]) continue;
            if (Math.abs(lx - partX[i]) <= half && Math.abs(ly - partY[i]) <= half) {
                draggingPart = i;
                dragOffsetX = lx - partX[i];
                dragOffsetY = ly - partY[i];
                return true;
            }
        }
        return true;
    }

    private boolean checkMagneticSnap(int idx) {
        if (idx < 0 || idx >= PART_COUNT || partSnapped[idx]) return false;
        double dx = partX[idx] - targetX[idx];
        double dy = partY[idx] - targetY[idx];
        if (Math.hypot(dx, dy) <= SNAP_RADIUS) {
            partX[idx] = targetX[idx];
            partY[idx] = targetY[idx];
            partSnapped[idx] = true;
            draggingPart = -1;
            spawnSparks(targetX[idx], targetY[idx], 7, 0xFF7CC4FF);
            sound.playSnap();
            if (getSnappedCount() >= PART_COUNT) {
                step = Step.SOLDER;
            }
            return true;
        }
        return false;
    }

    // ─── Step 2 Logic ─────────────────────────────────────────────────────────

    private void trySolderSegment(float x0, float y0, float x1, float y1) {
        if (x0 < 0 || y0 < 0) {
            trySolderAt(x1, y1);
            return;
        }
        float dist = (float) Math.hypot(x1 - x0, y1 - y0);
        int samples = Math.max(1, (int) Math.ceil(dist / 4.0f));
        for (int s = 1; s <= samples; s++) {
            float t = s / (float) samples;
            float px = x0 + (x1 - x0) * t;
            float py = y0 + (y1 - y0) * t;
            trySolderAt(px, py);
            if (step != Step.SOLDER) return;
        }
    }

    public boolean trySolderAt(float lx, float ly) {
        if (!active || step != Step.SOLDER) return false;
        boolean any = false;
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            if (nodeSoldered[i]) continue;
            if (!isSolderNodeUnlockable(i)) continue;
            double d = Math.hypot(lx - nodeX[i], ly - nodeY[i]);
            if (d <= SOLDER_HIT_RADIUS) {
                nodeSoldered[i] = true;
                any = true;
                int count = getSolderedCount();
                spawnSparks(nodeX[i], nodeY[i], 4, 0xFFFFE066);
                sound.playSolder(count, SOLDER_TOTAL_NODES);
                if (count >= SOLDER_TOTAL_NODES) {
                    solderingDrag = false;
                    step = Step.CALIBRATE;
                    return true;
                }
            }
        }
        return any;
    }

    /**
     * A node can be soldered if it is the start of its trace (index 0 or 9)
     * or if the immediately preceding node on its trace is already soldered.
     */
    public boolean isSolderNodeUnlockable(int index) {
        if (index < 0 || index >= SOLDER_TOTAL_NODES) return false;
        if (nodeSoldered[index]) return false;
        int posInTrace = index % SOLDER_NODES_PER_TRACE;
        return posInTrace == 0 || nodeSoldered[index - 1];
    }

    private int getNextGuideNode() {
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            if (!nodeSoldered[i]) return i;
        }
        return -1;
    }

    // ─── Step 3 Logic ─────────────────────────────────────────────────────────

    public CalibrationRating triggerCalibration() {
        if (!active || step != Step.CALIBRATE) return CalibrationRating.NONE;
        float dist = Math.abs(cursorPos - targetCenter);
        if (dist <= PERFECT_HALF_WIDTH) {
            lastRating = CalibrationRating.PERFECT;
            onCalibrationSuccess(true);
        } else if (dist <= GOOD_HALF_WIDTH) {
            lastRating = CalibrationRating.GOOD;
            onCalibrationSuccess(false);
        } else {
            lastRating = CalibrationRating.MISS;
            feedbackTimer = 0.55f;
            sound.playCalibrateMiss();
        }
        return lastRating;
    }

    private void onCalibrationSuccess(boolean perfect) {
        calibrationsDone++;
        feedbackTimer = 0.65f;
        float sparkX = WORK_X + 16 + cursorPos * (WORK_W - 32);
        float sparkY = WORK_Y + 86;
        spawnSparks(sparkX, sparkY, perfect ? 10 : 6, perfect ? 0xFFFFE066 : 0xFF55FF77);
        sound.playCalibrateHit(perfect);

        if (calibrationsDone >= REQUIRED_CALIBRATIONS) {
            step = Step.COMPLETE;
            completeTimer = 0.0f;
            sound.playComplete();
            spawnSparks(WORK_X + WORK_W * 0.5f, WORK_Y + WORK_H * 0.5f, 14, 0xFFFFE066);
        } else {
            // Shift target zone for the second optical lens
            targetCenter = (targetCenter > 0.45f) ? 0.36f : 0.64f;
            cursorSpeed = 1.32f;
        }
    }

    // ─── Pure State Accessors (for UI & Unit Tests) ───────────────────────────

    public int getSnappedCount() {
        int c = 0;
        for (boolean b : partSnapped) if (b) c++;
        return c;
    }

    public boolean isPartSnapped(int idx) {
        return idx >= 0 && idx < PART_COUNT && partSnapped[idx];
    }

    public float getPartX(int idx) { return partX[idx]; }
    public float getPartY(int idx) { return partY[idx]; }
    public float getTargetX(int idx) { return targetX[idx]; }
    public float getTargetY(int idx) { return targetY[idx]; }

    public int getSolderedCount() {
        int c = 0;
        for (boolean b : nodeSoldered) if (b) c++;
        return c;
    }

    public boolean isSolderNodeDone(int idx) {
        return idx >= 0 && idx < SOLDER_TOTAL_NODES && nodeSoldered[idx];
    }

    public float getSolderNodeX(int idx) { return nodeX[idx]; }
    public float getSolderNodeY(int idx) { return nodeY[idx]; }

    public int getCalibrationsDone() { return calibrationsDone; }
    public float getCalibrationCursor() { return cursorPos; }
    public float getTargetZoneCenter() { return targetCenter; }
    public CalibrationRating getLastRating() { return lastRating; }

    public void setCalibrationCursorForTest(float pos) {
        this.cursorPos = clamp(pos, 0.0f, 1.0f);
    }

    // ─── Rendering (Classic Minecraft 3D-Beveled Pixel-Art) ───────────────────

    public void render(GuiGraphics g, Font font, int mouseX, int mouseY, int screenW, int screenH) {
        if (!active) return;
        updateFromClock();
        if (!active) return;

        int mx = getModalX(screenW);
        int my = getModalY(screenH);

        g.pose().pushPose();
        g.pose().translate(0, 0, 350);

        // Subtle dark backdrop over container so the centered modal stands out
        g.fill(0, 0, screenW, screenH, 0x900A0C0F);

        // Outer Minecraft 3D-beveled industrial gunmetal panel
        drawBevelPanel(g, mx, my, MODAL_W, MODAL_H, 0xFF2B2F36, 0xFF545B66, 0xFF191C20, 0xFF0E1012);
        // Corner rivets
        g.fill(mx + 3, my + 3, mx + 5, my + 5, 0xFF424852);
        g.fill(mx + MODAL_W - 5, my + 3, mx + MODAL_W - 3, my + 5, 0xFF424852);
        g.fill(mx + 3, my + MODAL_H - 5, mx + 5, my + MODAL_H - 3, 0xFF424852);
        g.fill(mx + MODAL_W - 5, my + MODAL_H - 5, mx + MODAL_W - 3, my + MODAL_H - 3, 0xFF424852);

        // Title bar & close [X] button
        Component title = Component.translatable("gui.vision_goggles.minigame.title");
        g.drawString(font, title, mx + 10, my + 6, 0xFFE6ECF5, true);

        boolean hoverClose = mouseX >= mx + MODAL_W - 18 && mouseX <= mx + MODAL_W - 4
                && mouseY >= my + 4 && mouseY <= my + 16;
        if (step != Step.COMPLETE) {
            drawBevelPanel(g, mx + MODAL_W - 18, my + 4, 13, 12,
                    hoverClose ? 0xFF6B2D2D : 0xFF3A3F48,
                    hoverClose ? 0xFFA34B4B : 0xFF5E6673,
                    0xFF181B20, 0xFF0E1012);
            g.drawCenteredString(font, "x", mx + MODAL_W - 11, my + 6, 0xFFFFFFFF);
        }

        // Top 3-step stepper: 1. ENSAMBLAR · 2. SOLDAR · 3. CALIBRAR
        renderStepper(g, font, mx, my);

        // Recessed workbench mat (exact 2x nearest-neighbor 112x64 -> 224x128)
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_WORKBENCH_MAT, mx + WORK_X, my + WORK_Y, WORK_W, WORK_H, 0.0f, 0.0f, 112, 64, 112, 64);

        if (step == Step.ASSEMBLE) {
            renderAssembleStep(g, font, mx, my, mouseX, mouseY);
        } else if (step == Step.SOLDER) {
            renderSolderStep(g, font, mx, my, mouseX, mouseY);
        } else if (step == Step.CALIBRATE) {
            renderCalibrateStep(g, font, mx, my, mouseX, mouseY);
        } else {
            renderCompleteOverlay(g, font, mx, my);
        }

        // Pixel sparks
        for (Spark s : sparks) {
            int sx = mx + Math.round(s.x);
            int sy = my + Math.round(s.y);
            int alpha = (int) (255 * Math.min(1.0f, s.life / Math.max(0.01f, s.maxLife)));
            int col = (alpha << 24) | (s.color & 0x00FFFFFF);
            g.fill(sx - 1, sy - 1, sx + 1, sy + 1, col);
        }

        // Tool cursor overlay (rendered above sparks when inside work area)
        renderToolCursor(g, mx, my, mouseX, mouseY);

        // Footer hint
        renderFooter(g, font, mx, my);

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.pose().popPose();
    }

    private void renderStepper(GuiGraphics g, Font font, int mx, int my) {
        int sy = my + 18;
        int sh = 13;
        int gap = 3;
        int totalW = MODAL_W - 20;
        int stepW = (totalW - gap * 2) / 3;

        String[] keys = {
                "gui.vision_goggles.minigame.step.assemble",
                "gui.vision_goggles.minigame.step.solder",
                "gui.vision_goggles.minigame.step.calibrate"
        };
        int activeIdx = switch (step) {
            case ASSEMBLE -> 0;
            case SOLDER -> 1;
            case CALIBRATE -> 2;
            case COMPLETE -> 3;
        };

        for (int i = 0; i < 3; i++) {
            int sx = mx + 10 + i * (stepW + gap);
            boolean done = i < activeIdx;
            boolean current = i == activeIdx;
            if (current) {
                drawBevelPanel(g, sx, sy, stepW, sh, 0xFF3B4859, 0xFF6B85A6, 0xFF1F2730, 0xFF0E1012);
            } else if (done) {
                drawBevelPanel(g, sx, sy, stepW, sh, 0xFF244732, 0xFF42825B, 0xFF15291D, 0xFF0E1012);
            } else {
                drawRecessedBox(g, sx, sy, stepW, sh, 0xFF1C1F25);
            }

            String prefix = done ? "✓ " : ((i + 1) + ". ");
            String label = prefix + Component.translatable(keys[i]).getString();
            int textCol = current ? 0xFFFFE58F : (done ? 0xFF8CFFAD : 0xFF7B838E);
            g.pose().pushPose();
            g.pose().translate(sx + stepW / 2.0f, sy + 3.5f, 0);
            g.pose().scale(0.72f, 0.72f, 1.0f);
            g.drawCenteredString(font, label, 0, 0, textCol);
            g.pose().popPose();
        }
    }

    private void renderAssembleStep(GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY) {
        // Center Minecrafty pixel-art open goggle chassis (96x48 at 2x = 192x96)
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_CHASSIS_BASE, mx + CHASSIS_OFF_X, my + CHASSIS_OFF_Y, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);

        // 3 dashed sky-blue guide slots & snapped pixel-art parts
        String[] slotKeys = {
                "gui.vision_goggles.minigame.part.optics",
                "gui.vision_goggles.minigame.part.sensor",
                "gui.vision_goggles.minigame.part.power"
        };
        float pulse = 0.78f + 0.22f * (float) Math.sin(elapsedSeconds * 6.0f);

        for (int i = 0; i < PART_COUNT; i++) {
            int tx = mx + Math.round(targetX[i]) - PART_SIZE / 2;
            int ty = my + Math.round(targetY[i]) - PART_SIZE / 2;
            if (partSnapped[i]) {
                // Snapped pixel-art part inside the chassis bay
                blitPartSprite(g, i, 0, tx, ty, PART_SIZE);
                // Crisp 1x (16x16) OK green LED badge in bottom-right corner
                blitPartSprite(g, 3, 1, tx + PART_SIZE - 14, ty + PART_SIZE - 14, 16);
            } else {
                // Animated sky-blue dashed socket sprite (2, 1) at 2x (32x32)
                float tint = (draggingPart == i) ? 1.0f : pulse;
                RenderSystem.setShaderColor(tint, tint, 1.0f, 1.0f);
                blitPartSprite(g, 2, 1, tx, ty, PART_SIZE);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

                // Tiny slot label underneath
                g.pose().pushPose();
                g.pose().translate(mx + targetX[i], ty + PART_SIZE + 1, 0);
                g.pose().scale(0.62f, 0.62f, 1.0f);
                g.drawCenteredString(font, Component.translatable(slotKeys[i]), 0, 0, 0xFF9CD4FF);
                g.pose().popPose();
            }
        }

        // Unsnapped draggable pixel-art parts (draw non-dragged first, then dragged on top)
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < PART_COUNT; i++) {
                if (partSnapped[i]) continue;
                boolean isDragged = (i == draggingPart);
                if ((pass == 0 && isDragged) || (pass == 1 && !isDragged)) continue;

                int px = mx + Math.round(partX[i]) - PART_SIZE / 2;
                int py = my + Math.round(partY[i]) - PART_SIZE / 2;
                if (isDragged) {
                    // Subtle dark drop shadow under lifted part
                    g.fill(px + 4, py + 4, px + PART_SIZE - 2, py + PART_SIZE - 2, 0x55000000);
                    blitPartSprite(g, i, 0, px, py - 1, PART_SIZE);
                } else {
                    blitPartSprite(g, i, 0, px, py, PART_SIZE);
                }
            }
        }
    }

    private void renderSolderStep(GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY) {
        // Minecrafty pixel-art PCB board (96x48 at 2x = 192x96)
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_PCB_BOARD, mx + PCB_OFF_X, my + PCB_OFF_Y, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);

        // Bright soldered tin/gold trace segments over completed links
        for (int trace = 0; trace < 2; trace++) {
            int base = trace * SOLDER_NODES_PER_TRACE;
            for (int i = 0; i < SOLDER_NODES_PER_TRACE - 1; i++) {
                int a = base + i;
                int b = base + i + 1;
                if (nodeSoldered[a] && nodeSoldered[b]) {
                    drawPixelLine(g, mx + Math.round(nodeX[a]), my + Math.round(nodeY[a]),
                            mx + Math.round(nodeX[b]), my + Math.round(nodeY[b]), 0xFFE8C55A);
                }
            }
        }

        // Draw solder joints (tin drop sprite) & next-node highlight
        int nextGuide = getNextGuideNode();
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            int nx = mx + Math.round(nodeX[i]);
            int ny = my + Math.round(nodeY[i]);
            if (nodeSoldered[i]) {
                // Crisp 1x (16x16) gleaming solder tin bead / spark sprite (1, 1)
                blitPartSprite(g, 1, 1, nx - 8, ny - 8, 16);
            } else if (isSolderNodeUnlockable(i)) {
                // Subtle cyan ring around currently unlockable solder pad
                g.fill(nx - 5, ny - 5, nx + 5, ny - 4, 0xFF8FD2FF);
                g.fill(nx - 5, ny + 4, nx + 5, ny + 5, 0xFF8FD2FF);
                g.fill(nx - 5, ny - 4, nx - 4, ny + 4, 0xFF8FD2FF);
                g.fill(nx + 4, ny - 4, nx + 5, ny + 4, 0xFF8FD2FF);
            }
        }

        // Animated pixel guide arrow pointing at the next unsoldered pad
        if (nextGuide >= 0) {
            int gx = mx + Math.round(nodeX[nextGuide]);
            int gy = my + Math.round(nodeY[nextGuide]) - 13 - (int) (Math.sin(elapsedSeconds * 7.0f) * 2.0f);
            g.fill(gx - 3, gy, gx + 4, gy + 2, 0xFFFFE066);
            g.fill(gx - 2, gy + 2, gx + 3, gy + 4, 0xFFFFE066);
            g.fill(gx - 1, gy + 4, gx + 2, gy + 5, 0xFFFFE066);
            g.fill(gx, gy + 5, gx + 1, gy + 6, 0xFFFFE066);
        }

        // Bottom recessed counter bar inside work area: Circuit: X/18
        int barW = 112;
        int barX = mx + WORK_X + (WORK_W - barW) / 2;
        int barY = my + WORK_Y + WORK_H - 19;
        drawRecessedBox(g, barX, barY, barW, 13, 0xDD141B18);
        Component counter = Component.translatable("gui.vision_goggles.minigame.solder_counter", getSolderedCount(), SOLDER_TOTAL_NODES);
        g.drawCenteredString(font, counter, mx + WORK_X + WORK_W / 2, barY + 3, 0xFFE8F5E8);
    }

    private void renderCalibrateStep(GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY) {
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        int cx = wx + WORK_W / 2;

        // Minecrafty front view of optical goggles (96x48 at 2x = 192x96)
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_OPTICS_FRONT, mx + OPTICS_OFF_X, my + OPTICS_OFF_Y, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);

        // Visual focus / illumination overlay on Left (px=29, py=24) & Right (px=67, py=24) lenses
        int leftLensX = mx + OPTICS_OFF_X + 29 * 2;
        int rightLensX = mx + OPTICS_OFF_X + 67 * 2;
        int lensY = my + OPTICS_OFF_Y + 24 * 2;
        drawOpticalLensOverlay(g, leftLensX, lensY, calibrationsDone >= 1, calibrationsDone == 0);
        drawOpticalLensOverlay(g, rightLensX, lensY, calibrationsDone >= 2, calibrationsDone == 1);

        // Horizontal Minecrafty beveled calibration bar
        int barX = wx + 18;
        int barY = wy + 88;
        int barW = WORK_W - 36;
        int barH = 18;

        boolean missFlash = (lastRating == CalibrationRating.MISS && feedbackTimer > 0.25f);
        int borderFill = missFlash ? 0xFF4A1E1E : 0xFF13161B;
        drawRecessedBox(g, barX, barY, barW, barH, borderFill);

        int innerX = barX + 2;
        int innerY = barY + 2;
        int innerW = barW - 4;
        int innerH = barH - 4;

        // Good (emerald green) zone
        int goodL = innerX + Math.round(clamp(targetCenter - GOOD_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        int goodR = innerX + Math.round(clamp(targetCenter + GOOD_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        g.fill(goodL, innerY, goodR, innerY + innerH, 0xFF266E2E);
        g.fill(goodL, innerY, goodR, innerY + 2, 0xFF46B348);

        // Perfect (gold) zone
        int perfL = innerX + Math.round(clamp(targetCenter - PERFECT_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        int perfR = innerX + Math.round(clamp(targetCenter + PERFECT_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        g.fill(perfL, innerY, perfR, innerY + innerH, 0xFFCFA026);
        g.fill(perfL, innerY, perfR, innerY + 2, 0xFFFFE066);

        // Tick marks along bottom of track
        for (int t = 1; t < 10; t++) {
            int tx = innerX + (innerW * t) / 10;
            g.fill(tx, innerY + innerH - 3, tx + 1, innerY + innerH, 0x66FFFFFF);
        }

        // Sliding beveled iron needle cursor
        int needleX = innerX + Math.round(cursorPos * innerW);
        g.fill(needleX - 3, barY - 2, needleX + 3, barY + barH + 2, 0xFF0E1012);
        g.fill(needleX - 2, barY - 1, needleX + 2, barY + barH + 1, 0xFFFFFFFF);
        g.fill(needleX - 1, barY, needleX + 1, barY + barH, 0xFFD0E8FF);

        // Zone legend underneath
        g.pose().pushPose();
        g.pose().translate(cx, barY + barH + 5, 0);
        g.pose().scale(0.70f, 0.70f, 1.0f);
        Component legend = Component.translatable("gui.vision_goggles.minigame.calibrate_legend");
        g.drawCenteredString(font, legend, 0, 0, 0xFFC5D6CD);
        g.pose().popPose();

        // Floating rating feedback
        if (feedbackTimer > 0.0f && lastRating != CalibrationRating.NONE) {
            String key;
            int col;
            if (lastRating == CalibrationRating.PERFECT) {
                key = "gui.vision_goggles.minigame.rating.perfect";
                col = 0xFFFFE066;
            } else if (lastRating == CalibrationRating.GOOD) {
                key = "gui.vision_goggles.minigame.rating.good";
                col = 0xFF66FF88;
            } else {
                key = "gui.vision_goggles.minigame.rating.miss";
                col = 0xFFFF6666;
            }
            g.drawCenteredString(font, Component.translatable(key), cx, barY - 12, col);
        }
    }

    private void drawOpticalLensOverlay(GuiGraphics g, int cx, int cy, boolean calibrated, boolean activeTarget) {
        if (calibrated) {
            // Focused luminous emerald-cyan glow inside calibrated lens
            g.fill(cx - 10, cy - 10, cx + 10, cy + 10, 0x355CE0A4);
            g.fill(cx - 8, cy, cx + 9, cy + 1, 0xCC9BF5C4);
            g.fill(cx, cy - 8, cx + 1, cy + 9, 0xCC9BF5C4);
            // Crisp OK green LED badge on bottom-right rim of lens
            blitPartSprite(g, 3, 1, cx + 8, cy + 6, 16);
        } else if (activeTarget) {
            // Live animated focusing reticle that tightens as cursor approaches target center
            float dist = Math.min(1.0f, Math.abs(cursorPos - targetCenter) * 2.5f);
            int spread = 4 + Math.round(dist * 7.0f);
            int col = (Math.abs(cursorPos - targetCenter) <= GOOD_HALF_WIDTH) ? 0xEEFFE066 : 0xCC8FD2FF;
            // 4 corner bracket ticks converging on center
            g.fill(cx - spread, cy - spread, cx - spread + 4, cy - spread + 1, col);
            g.fill(cx - spread, cy - spread, cx - spread + 1, cy - spread + 4, col);
            g.fill(cx + spread - 3, cy - spread, cx + spread + 1, cy - spread + 1, col);
            g.fill(cx + spread, cy - spread, cx + spread + 1, cy - spread + 4, col);
            g.fill(cx - spread, cy + spread, cx - spread + 4, cy + spread + 1, col);
            g.fill(cx - spread, cy + spread - 3, cx - spread + 1, cy + spread + 1, col);
            g.fill(cx + spread - 3, cy + spread, cx + spread + 1, cy + spread + 1, col);
            g.fill(cx + spread, cy + spread - 3, cx + spread + 1, cy + spread + 1, col);
        }
    }

    private void renderToolCursor(GuiGraphics g, int mx, int my, int mouseX, int mouseY) {
        if (step == Step.COMPLETE) return;
        float lx = mouseX - mx;
        float ly = mouseY - my;
        if (!isInsideWorkArea(lx, ly)) return;

        // Tool sprites have their active tip at pixel (1, 14) in 16x16 -> at 2x (32x32) tip is at (+2, +28)
        int drawX = mouseX - 2;
        int drawY = mouseY - 28;
        if (step == Step.SOLDER) {
            int jitter = solderingDrag ? (int) (Math.sin(elapsedSeconds * 45.0f) * 1.0f) : 0;
            blitPartSprite(g, 3, 0, drawX + jitter, drawY, 32); // Soldering iron / cautin
        } else {
            blitPartSprite(g, 0, 1, drawX, drawY, 32); // Screwdriver / calibration wrench
        }
    }

    private void blitPartSprite(GuiGraphics g, int col, int row, int x, int y, int drawSize) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(TEX_ASSEMBLY_PARTS, x, y, drawSize, drawSize, col * 16.0f, row * 16.0f, 16, 16, 64, 32);
    }

    private void renderCompleteOverlay(GuiGraphics g, Font font, int mx, int my) {
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        int cx = wx + WORK_W / 2;
        int cy = wy + WORK_H / 2;

        drawBevelPanel(g, wx + 18, cy - 30, WORK_W - 36, 60, 0xFF203D2B, 0xFF4AA86E, 0xFF122419, 0xFF0E1012);
        if (resultIcon != null && !resultIcon.isEmpty()) {
            g.renderItem(resultIcon, cx - 8, cy - 22);
        }
        Component banner = Component.translatable("gui.vision_goggles.minigame.complete");
        g.drawCenteredString(font, banner, cx, cy + 2, 0xFFFFE58F);
        Component sub = Component.translatable("gui.vision_goggles.minigame.complete_sub");
        g.pose().pushPose();
        g.pose().translate(cx, cy + 16, 0);
        g.pose().scale(0.72f, 0.72f, 1.0f);
        g.drawCenteredString(font, sub, 0, 0, 0xFFB8F5C8);
        g.pose().popPose();
    }

    private void renderFooter(GuiGraphics g, Font font, int mx, int my) {
        String hintKey = switch (step) {
            case ASSEMBLE -> "gui.vision_goggles.minigame.hint.assemble";
            case SOLDER -> "gui.vision_goggles.minigame.hint.solder";
            case CALIBRATE -> "gui.vision_goggles.minigame.hint.calibrate";
            case COMPLETE -> "gui.vision_goggles.minigame.complete_sub";
        };
        g.pose().pushPose();
        g.pose().translate(mx + 10, my + MODAL_H - 15, 0);
        g.pose().scale(0.72f, 0.72f, 1.0f);
        g.drawString(font, Component.translatable(hintKey), 0, 0, 0xFFB8C0C8, false);
        g.pose().popPose();

        if (step != Step.COMPLETE) {
            g.pose().pushPose();
            g.pose().translate(mx + MODAL_W - 10, my + MODAL_H - 15, 0);
            g.pose().scale(0.70f, 0.70f, 1.0f);
            String esc = Component.translatable("gui.vision_goggles.minigame.cancel_hint").getString();
            int w = font.width(esc);
            g.drawString(font, esc, -w, 0, 0xFF7D8794, false);
            g.pose().popPose();
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private boolean isInsideWorkArea(float lx, float ly) {
        return lx >= WORK_X && lx <= WORK_X + WORK_W && ly >= WORK_Y && ly <= WORK_Y + WORK_H;
    }

    private boolean isFlashlightBlueprint() {
        return blueprintId != null && blueprintId.contains("flashlight");
    }

    private int getBlueprintAccentColor() {
        if (blueprintId.contains("thermal")) return 0xFFFF8833;
        if (blueprintId.contains("hydro")) return 0xFF33D4FF;
        if (blueprintId.contains("bio")) return 0xFFFFBF33;
        if (blueprintId.contains("pro_modular")) return 0xFFB366FF;
        if (blueprintId.contains("flashlight")) return 0xFFFFF2B2;
        return 0xFF4CE07A;
    }

    private void spawnSparks(float x, float y, int count, int color) {
        for (int i = 0; i < count; i++) {
            double ang = (Math.PI * 2.0 * i) / Math.max(1, count) + (elapsedSeconds * 3.0);
            float spd = 22.0f + (i % 3) * 14.0f;
            sparks.add(new Spark(x, y, (float) Math.cos(ang) * spd, (float) Math.sin(ang) * spd - 16.0f, 0.35f, color));
        }
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static void drawMountHole(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 4, y + 4, 0xFFB89B49);
        g.fill(x + 1, y + 1, x + 3, y + 3, 0xFF0E1410);
    }

    private static void drawPixelLine(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
        int dx = x1 - x0;
        int dy = y1 - y0;
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        if (steps == 0) {
            g.fill(x0 - 1, y0 - 1, x0 + 2, y0 + 2, color);
            return;
        }
        for (int i = 0; i <= steps; i += 2) {
            int px = x0 + (dx * i) / steps;
            int py = y0 + (dy * i) / steps;
            g.fill(px - 1, py - 1, px + 2, py + 2, color);
        }
    }

    private static void drawDashedRect(GuiGraphics g, int x, int y, int w, int h, int color, int phase) {
        for (int i = 0; i < w; i++) {
            if (((i + phase) / 3) % 2 == 0) {
                g.fill(x + i, y, x + i + 1, y + 1, color);
                g.fill(x + i, y + h - 1, x + i + 1, y + h, color);
            }
        }
        for (int j = 0; j < h; j++) {
            if (((j + phase) / 3) % 2 == 0) {
                g.fill(x, y + j, x + 1, y + j + 1, color);
                g.fill(x + w - 1, y + j, x + w, y + j + 1, color);
            }
        }
    }

    private static void drawRecessedBox(GuiGraphics g, int x, int y, int w, int h, int fill) {
        g.fill(x, y, x + w, y + h, fill);
        g.fill(x, y, x + w - 1, y + 1, 0xFF101215);
        g.fill(x, y, x + 1, y + h - 1, 0xFF101215);
        g.fill(x + 1, y + h - 1, x + w, y + h, 0xFF444A54);
        g.fill(x + w - 1, y + 1, x + w, y + h, 0xFF444A54);
    }

    private static void drawBevelPanel(GuiGraphics g, int x, int y, int w, int h, int body, int light, int dark, int outline) {
        g.fill(x, y, x + w, y + h, outline);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, body);
        g.fill(x + 1, y + 1, x + w - 2, y + 2, light);
        g.fill(x + 1, y + 1, x + 2, y + h - 2, light);
        g.fill(x + 2, y + h - 2, x + w - 1, y + h - 1, dark);
        g.fill(x + w - 2, y + 2, x + w - 1, y + h - 1, dark);
    }
}
