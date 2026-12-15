package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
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

    // Modal geometry (modal-local coordinates)
    public static final int MODAL_W = 248;
    public static final int MODAL_H = 178;
    public static final int WORK_X = 10;
    public static final int WORK_Y = 34;
    public static final int WORK_W = MODAL_W - 20; // 228
    public static final int WORK_H = 122;

    // Step 1 constants
    public static final int PART_COUNT = 3;
    public static final int PART_SIZE = 24;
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
        // Left tray (2 parts) & Right tray (1 part)
        partOriginX[0] = WORK_X + 24;
        partOriginY[0] = WORK_Y + 34;

        partOriginX[1] = WORK_X + 24;
        partOriginY[1] = WORK_Y + 86;

        partOriginX[2] = WORK_X + WORK_W - 24;
        partOriginY[2] = WORK_Y + 60;

        // Target dashed blue guide slots inside the center housing diagram
        int cx = WORK_X + WORK_W / 2;
        int cy = WORK_Y + WORK_H / 2 + 2;
        if (isFlashlightBlueprint()) {
            targetX[0] = cx - 34; targetY[0] = cy;      // Emitter lens
            targetX[1] = cx;      targetY[1] = cy;      // Driver board
            targetX[2] = cx + 34; targetY[2] = cy;      // Battery tailcap
        } else {
            targetX[0] = cx - 26; targetY[0] = cy - 6;  // Optical lenses
            targetX[1] = cx + 26; targetY[1] = cy - 6;  // Sensor / DSP core
            targetX[2] = cx;      targetY[2] = cy + 26; // Battery / mount pack
        }

        for (int i = 0; i < PART_COUNT; i++) {
            partX[i] = partOriginX[i];
            partY[i] = partOriginY[i];
            partSnapped[i] = false;
        }
        draggingPart = -1;
    }

    private void initSolderLayout() {
        // PCB interior region: (WORK_X + 18 .. WORK_X + WORK_W - 18), (WORK_Y + 18 .. WORK_Y + WORK_H - 22)
        int left = WORK_X + 28;
        int right = WORK_X + WORK_W - 28;
        int topY = WORK_Y + 28;
        int midTopY = WORK_Y + 46;
        int midBotY = WORK_Y + 74;
        int botY = WORK_Y + 92;

        // Trace A (9 nodes): left-to-right upper trace with stepped routing around center IC
        float[][] traceA = {
                { left,            topY    },
                { left + 22,       topY    },
                { left + 44,       topY    },
                { left + 62,       midTopY },
                { left + 86,       midTopY },
                { left + 110,      midTopY },
                { left + 128,      topY    },
                { left + 150,      topY    },
                { right,           topY    }
        };

        // Trace B (9 nodes): left-to-right lower trace mirroring PCB bus
        float[][] traceB = {
                { left,            botY    },
                { left + 22,       botY    },
                { left + 44,       botY    },
                { left + 62,       midBotY },
                { left + 86,       midBotY },
                { left + 110,      midBotY },
                { left + 128,      botY    },
                { left + 150,      botY    },
                { right,           botY    }
        };

        for (int i = 0; i < SOLDER_NODES_PER_TRACE; i++) {
            nodeX[i] = traceA[i][0];
            nodeY[i] = traceA[i][1];
            nodeSoldered[i] = false;

            int j = SOLDER_NODES_PER_TRACE + i;
            nodeX[j] = traceB[i][0];
            nodeY[j] = traceB[i][1];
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
        return (screenW - MODAL_W) / 2;
    }

    public int getModalY(int screenH) {
        return (screenH - MODAL_H) / 2;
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

        // Recessed work area
        drawRecessedBox(g, mx + WORK_X, my + WORK_Y, WORK_W, WORK_H, 0xFF1A1D22);

        if (step == Step.ASSEMBLE) {
            renderAssembleStep(g, font, mx, my);
        } else if (step == Step.SOLDER) {
            renderSolderStep(g, font, mx, my);
        } else if (step == Step.CALIBRATE) {
            renderCalibrateStep(g, font, mx, my);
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

        // Footer hint
        renderFooter(g, font, mx, my);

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

    private void renderAssembleStep(GuiGraphics g, Font font, int mx, int my) {
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;

        // Blueprint grid dots inside work area
        for (int gx = wx + 8; gx < wx + WORK_W - 6; gx += 12) {
            for (int gy = wy + 8; gy < wy + WORK_H - 6; gy += 12) {
                g.fill(gx, gy, gx + 1, gy + 1, 0xFF232A33);
            }
        }

        // Center pixel-art chassis diagram
        drawChassisDiagram(g, mx + WORK_X + WORK_W / 2, my + WORK_Y + WORK_H / 2 + 2);

        // 3 dashed sky-blue guide slots
        String[] slotKeys = {
                "gui.vision_goggles.minigame.part.optics",
                "gui.vision_goggles.minigame.part.sensor",
                "gui.vision_goggles.minigame.part.power"
        };
        int dashPhase = (int) (elapsedSeconds * 8.0f);
        for (int i = 0; i < PART_COUNT; i++) {
            int tx = mx + Math.round(targetX[i]) - PART_SIZE / 2;
            int ty = my + Math.round(targetY[i]) - PART_SIZE / 2;
            if (partSnapped[i]) {
                drawBevelPanel(g, tx, ty, PART_SIZE, PART_SIZE, 0xFF244732, 0xFF478F64, 0xFF14291C, 0xFF0E1012);
                renderPartVisual(g, i, tx + 4, ty + 4);
            } else {
                g.fill(tx + 1, ty + 1, tx + PART_SIZE - 1, ty + PART_SIZE - 1, 0xFF152230);
                int dashCol = (draggingPart == i) ? 0xFF9CE0FF : 0xFF5CA8E6;
                drawDashedRect(g, tx, ty, PART_SIZE, PART_SIZE, dashCol, dashPhase);

                // Tiny slot label underneath
                g.pose().pushPose();
                g.pose().translate(mx + targetX[i], ty + PART_SIZE + 2, 0);
                g.pose().scale(0.62f, 0.62f, 1.0f);
                g.drawCenteredString(font, Component.translatable(slotKeys[i]), 0, 0, 0xFF7CB4DE);
                g.pose().popPose();
            }
        }

        // Tray recesses for unsnapped origins
        for (int i = 0; i < PART_COUNT; i++) {
            int ox = mx + Math.round(partOriginX[i]) - PART_SIZE / 2;
            int oy = my + Math.round(partOriginY[i]) - PART_SIZE / 2;
            drawRecessedBox(g, ox, oy, PART_SIZE, PART_SIZE, 0xFF14171C);
        }

        // Unsnapped draggable parts (draw non-dragged first, then dragged on top)
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < PART_COUNT; i++) {
                if (partSnapped[i]) continue;
                boolean isDragged = (i == draggingPart);
                if ((pass == 0 && isDragged) || (pass == 1 && !isDragged)) continue;

                int px = mx + Math.round(partX[i]) - PART_SIZE / 2;
                int py = my + Math.round(partY[i]) - PART_SIZE / 2;
                if (isDragged) {
                    g.fill(px + 2, py + 2, px + PART_SIZE + 2, py + PART_SIZE + 2, 0x70000000);
                }
                int body = isDragged ? 0xFF455060 : 0xFF333944;
                int light = isDragged ? 0xFF8AA4C4 : 0xFF5F6878;
                drawBevelPanel(g, px, py, PART_SIZE, PART_SIZE, body, light, 0xFF181B21, 0xFF0E1012);
                renderPartVisual(g, i, px + 4, py + 4);
            }
        }
    }

    private void renderPartVisual(GuiGraphics g, int partIdx, int x, int y) {
        if (partIdx >= 0 && partIdx < partIcons.size()) {
            ItemStack stack = partIcons.get(partIdx);
            if (stack != null && !stack.isEmpty()) {
                g.renderItem(stack, x, y);
                return;
            }
        }
        // Clean pixel-art fallback if no ItemStack
        int accent = getBlueprintAccentColor();
        if (partIdx == 0) {
            // Optical lens
            g.fill(x + 3, y + 3, x + 13, y + 13, 0xFF20262E);
            g.fill(x + 5, y + 5, x + 11, y + 11, accent);
            g.fill(x + 6, y + 6, x + 8, y + 8, 0xFFFFFFFF);
        } else if (partIdx == 1) {
            // Processor chip
            g.fill(x + 3, y + 3, x + 13, y + 13, 0xFF1B4A2D);
            g.fill(x + 5, y + 5, x + 11, y + 11, 0xFF2B2F36);
            g.fill(x + 7, y + 7, x + 9, y + 9, 0xFFE8C55A);
        } else {
            // Battery cell
            g.fill(x + 4, y + 2, x + 12, y + 14, 0xFF3D4550);
            g.fill(x + 6, y + 1, x + 10, y + 3, 0xFFB8C0C8);
            g.fill(x + 5, y + 6, x + 11, y + 12, 0xFF44C767);
        }
    }

    private void drawChassisDiagram(GuiGraphics g, int cx, int cy) {
        int accent = getBlueprintAccentColor();
        if (isFlashlightBlueprint()) {
            // Flashlight tube silhouette
            drawBevelPanel(g, cx - 56, cy - 18, 112, 36, 0xFF262B33, 0xFF424A56, 0xFF14171C, 0xFF0E1012);
            // Emitter bezel on left
            drawBevelPanel(g, cx - 60, cy - 22, 20, 44, 0xFF313842, 0xFF556070, 0xFF181B21, 0xFF0E1012);
            g.fill(cx - 58, cy - 16, cx - 55, cy + 16, accent);
            // Grip knurling lines
            for (int kx = cx - 10; kx <= cx + 16; kx += 4) {
                g.fill(kx, cy - 14, kx + 2, cy + 14, 0xFF1E2228);
            }
        } else {
            boolean isPro = blueprintId.contains("pro_modular");
            int shellBody = isPro ? 0xFF211E2B : 0xFF252A32;
            int shellLight = isPro ? 0xFF4B4263 : 0xFF444D5A;
            // Main visor bridge + housing
            drawBevelPanel(g, cx - 52, cy - 26, 104, 42, shellBody, shellLight, 0xFF14171C, 0xFF0E1012);
            // Lower battery/mount bracket
            drawBevelPanel(g, cx - 24, cy + 12, 48, 34, shellBody, shellLight, 0xFF14171C, 0xFF0E1012);
            // Center nose bridge notch & accent status LED
            g.fill(cx - 5, cy - 20, cx + 5, cy - 16, accent);
            if (blueprintId.contains("modular")) {
                // Tri-lens top sensor nub
                drawBevelPanel(g, cx - 10, cy - 33, 20, 9, shellBody, shellLight, 0xFF14171C, 0xFF0E1012);
            }
        }
    }

    private void renderSolderStep(GuiGraphics g, Font font, int mx, int my) {
        int pcbX = mx + WORK_X + 12;
        int pcbY = my + WORK_Y + 10;
        int pcbW = WORK_W - 24;
        int pcbH = WORK_H - 28;

        // Dark green pixel-art PCB substrate
        drawBevelPanel(g, pcbX, pcbY, pcbW, pcbH, 0xFF163822, 0xFF275938, 0xFF0D2114, 0xFF08140C);

        // Subtle PCB silkscreen grid & center DSP chip
        int icX = pcbX + pcbW / 2 - 22;
        int icY = pcbY + pcbH / 2 - 11;
        drawBevelPanel(g, icX, icY, 44, 22, 0xFF1D2025, 0xFF393E47, 0xFF101215, 0xFF090B0D);
        // Tiny silver IC pins
        for (int px = icX + 5; px < icX + 40; px += 6) {
            g.fill(px, icY - 2, px + 3, icY, 0xFF9EA6B0);
            g.fill(px, icY + 22, px + 3, icY + 24, 0xFF9EA6B0);
        }
        g.pose().pushPose();
        g.pose().translate(icX + 22, icY + 8, 0);
        g.pose().scale(0.65f, 0.65f, 1.0f);
        g.drawCenteredString(font, "VG-DSP", 0, 0, 0xFF7D8794);
        g.pose().popPose();

        // Corner brass mounting holes
        drawMountHole(g, pcbX + 6, pcbY + 6);
        drawMountHole(g, pcbX + pcbW - 9, pcbY + 6);
        drawMountHole(g, pcbX + 6, pcbY + pcbH - 9);
        drawMountHole(g, pcbX + pcbW - 9, pcbY + pcbH - 9);

        // Draw copper trace segments connecting consecutive nodes on each trace
        for (int trace = 0; trace < 2; trace++) {
            int base = trace * SOLDER_NODES_PER_TRACE;
            for (int i = 0; i < SOLDER_NODES_PER_TRACE - 1; i++) {
                int a = base + i;
                int b = base + i + 1;
                boolean lit = nodeSoldered[a] && nodeSoldered[b];
                int lineCol = lit ? 0xFFE8C55A : 0xFF6B4A2D;
                drawPixelLine(g, mx + Math.round(nodeX[a]), my + Math.round(nodeY[a]),
                        mx + Math.round(nodeX[b]), my + Math.round(nodeY[b]), lineCol);
            }
        }

        // Draw solder pads (nodes)
        int nextGuide = getNextGuideNode();
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            int nx = mx + Math.round(nodeX[i]);
            int ny = my + Math.round(nodeY[i]);
            if (nodeSoldered[i]) {
                // Gleaming gold/tin soldered joint
                g.fill(nx - 4, ny - 4, nx + 4, ny + 4, 0xFF9E7B23);
                g.fill(nx - 3, ny - 3, nx + 3, ny + 3, 0xFFE8C55A);
                g.fill(nx - 2, ny - 2, nx + 1, ny + 1, 0xFFFFF5BA);
            } else {
                boolean ready = isSolderNodeUnlockable(i);
                int outer = ready ? 0xFF5CA8E6 : 0xFF3E2918;
                int inner = ready ? 0xFF8C6239 : 0xFF5C3E24;
                g.fill(nx - 4, ny - 4, nx + 4, ny + 4, outer);
                g.fill(nx - 3, ny - 3, nx + 3, ny + 3, inner);
                g.fill(nx - 1, ny - 1, nx + 1, ny + 1, 0xFF14181D);
            }
        }

        // Animated guide arrow pointing at the next unsoldered node
        if (nextGuide >= 0) {
            int gx = mx + Math.round(nodeX[nextGuide]);
            int gy = my + Math.round(nodeY[nextGuide]) - 11 - (int) (Math.sin(elapsedSeconds * 7.0f) * 2.0f);
            g.fill(gx - 3, gy, gx + 4, gy + 2, 0xFFFFE066);
            g.fill(gx - 2, gy + 2, gx + 3, gy + 4, 0xFFFFE066);
            g.fill(gx - 1, gy + 4, gx + 2, gy + 5, 0xFFFFE066);
            g.fill(gx, gy + 5, gx + 1, gy + 6, 0xFFFFE066);
        }

        // Bottom counter inside work area: Circuit: X/18
        Component counter = Component.translatable("gui.vision_goggles.minigame.solder_counter", getSolderedCount(), SOLDER_TOTAL_NODES);
        g.drawCenteredString(font, counter, mx + WORK_X + WORK_W / 2, my + WORK_Y + WORK_H - 13, 0xFFE8F0E8);
    }

    private void renderCalibrateStep(GuiGraphics g, Font font, int mx, int my) {
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        int cx = wx + WORK_W / 2;

        // Dual optical lens reticle preview
        int lensY = wy + 34;
        drawLensReticle(g, font, cx - 34, lensY, "L", calibrationsDone >= 1);
        drawLensReticle(g, font, cx + 34, lensY, "R", calibrationsDone >= 2);

        // Progress badge between lenses
        String progress = calibrationsDone + "/" + REQUIRED_CALIBRATIONS;
        g.drawCenteredString(font, progress, cx, lensY - 4, 0xFFD0D8E2);

        // Horizontal calibration bar
        int barX = wx + 16;
        int barY = wy + 76;
        int barW = WORK_W - 32;
        int barH = 20;

        boolean missFlash = (lastRating == CalibrationRating.MISS && feedbackTimer > 0.25f);
        int borderFill = missFlash ? 0xFF4A1E1E : 0xFF13161B;
        drawRecessedBox(g, barX, barY, barW, barH, borderFill);

        int innerX = barX + 2;
        int innerY = barY + 2;
        int innerW = barW - 4;
        int innerH = barH - 4;

        // Good (green) zone
        int goodL = innerX + Math.round(clamp(targetCenter - GOOD_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        int goodR = innerX + Math.round(clamp(targetCenter + GOOD_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        g.fill(goodL, innerY, goodR, innerY + innerH, 0xFF2D7A47);
        g.fill(goodL, innerY, goodR, innerY + 2, 0xFF45B36A);

        // Perfect (gold) zone
        int perfL = innerX + Math.round(clamp(targetCenter - PERFECT_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        int perfR = innerX + Math.round(clamp(targetCenter + PERFECT_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        g.fill(perfL, innerY, perfR, innerY + innerH, 0xFFCFA026);
        g.fill(perfL, innerY, perfR, innerY + 2, 0xFFFFE066);

        // Tick marks along bottom of track
        for (int t = 1; t < 10; t++) {
            int tx = innerX + (innerW * t) / 10;
            g.fill(tx, innerY + innerH - 3, tx + 1, innerY + innerH, 0x55FFFFFF);
        }

        // Sliding needle cursor
        int needleX = innerX + Math.round(cursorPos * innerW);
        g.fill(needleX - 3, barY - 2, needleX + 3, barY + barH + 2, 0xFF0E1012);
        g.fill(needleX - 2, barY - 1, needleX + 2, barY + barH + 1, 0xFFFFFFFF);
        g.fill(needleX - 1, barY, needleX + 1, barY + barH, 0xFFD0E8FF);

        // Zone legend underneath
        g.pose().pushPose();
        g.pose().translate(cx, barY + barH + 6, 0);
        g.pose().scale(0.70f, 0.70f, 1.0f);
        Component legend = Component.translatable("gui.vision_goggles.minigame.calibrate_legend");
        g.drawCenteredString(font, legend, 0, 0, 0xFFAAB4C0);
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
            g.drawCenteredString(font, Component.translatable(key), cx, barY - 14, col);
        }
    }

    private void drawLensReticle(GuiGraphics g, Font font, int cx, int cy, String label, boolean calibrated) {
        int r = 18;
        int body = calibrated ? 0xFF1F402C : 0xFF232830;
        int light = calibrated ? 0xFF49A36B : 0xFF474E5A;
        drawBevelPanel(g, cx - r, cy - r, r * 2, r * 2, body, light, 0xFF12151A, 0xFF0E1012);
        // Inner dark optical glass
        g.fill(cx - 12, cy - 12, cx + 12, cy + 12, calibrated ? 0xFF153020 : 0xFF14181F);
        // Crosshair
        int crossCol = calibrated ? 0xFF66FF88 : 0xFF5CA8E6;
        g.fill(cx - 8, cy, cx + 9, cy + 1, crossCol);
        g.fill(cx, cy - 8, cx + 1, cy + 9, crossCol);
        // Label
        g.drawCenteredString(font, calibrated ? "✓" : label, cx, cy - 4, calibrated ? 0xFF99FFAA : 0xFFD0D8E2);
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
