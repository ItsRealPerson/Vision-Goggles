package dev.itsrealperson.vision_goggles.client.gui.minigame;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Integrated 3-step tactile pixel-art assembly minigame rendered as a centered modal
 * inside {@link dev.itsrealperson.vision_goggles.client.gui.ModificationStationScreen}
 * without opening a new Screen or closing the server container.
 * <p>
 * 100% blueprint-driven:
 * <ul>
 *   <li>Step 1 (ASSEMBLE): dynamically spawns the exact {@link StationBlueprints.IngredientReq} items
 *       of the selected blueprint rendered as real Minecraft {@link ItemStack}s at 1.5x scale with
 *       count badges and tooltips, snapping into blue dashed guide bays over the blueprint chassis.</li>
 *   <li>Step 2 (SOLDER): traces 2 copper PCB circuits (18 nodes total) with blueprint-tinted LEDs and accents.</li>
 *   <li>Step 3 (CALIBRATE): renders the faithful 2D pixel-art front sprite for the exact goggle/tool model
 *       and calibrates its real lenses (1 for flashlight, 2 asymmetric for biometric, 3 for tri-lens goggles).</li>
 * </ul>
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

    /**
     * Visual and gameplay profile for each blueprint in {@link StationBlueprints} (built-in or addon-registered).
     */
    public record BlueprintVisualProfile(
            String id,
            AssemblyMinigameType type,
            ResourceLocation opticsTexture,
            ResourceLocation chassisTexture,
            int accentColor,
            int lensGlowColor,
            int[][] lensCentersPx,
            boolean horizontalChassis
    ) {
        public int requiredCalibrations() {
            return Math.max(1, lensCentersPx.length);
        }
    }

    /**
     * One draggable recipe ingredient piece in Step 1.
     */
    public record AssemblyPiece(ItemStack stack, String label, int count) {
        public boolean hasStack() {
            return stack != null && !stack.isEmpty();
        }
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
        default void playMotorSpin(float rpm) {}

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

                @Override
                public void playMotorSpin(float rpm) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.getSoundManager() != null) {
                        float pitch = 0.85f + Math.min(1.0f, Math.max(0.0f, rpm)) * 1.05f;
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_STONECUTTER_SELECT_RECIPE, pitch, 0.16f));
                    }
                }
            };
        }
    }

    // Shared 2D Pixel-Art Sprite Assets (rendered at exact integer scale, nearest-neighbor)
    private static final ResourceLocation TEX_WORKBENCH_MAT =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/workbench_mat.png");           // 112x64
    private static final ResourceLocation TEX_CHASSIS_GOGGLES =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_chassis_base.png");     // 96x48
    private static final ResourceLocation TEX_CHASSIS_FLASHLIGHT =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/flashlight_chassis_base.png"); // 96x48
    private static final ResourceLocation TEX_PCB_BOARD =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_pcb_board.png");        // 96x48
    private static final ResourceLocation TEX_TOOLS_AND_FX =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/assembly_parts.png");          // 64x32 (4x2 of 16x16)

    // Blueprint-specific faithful 96x48 front optics sprites
    private static final ResourceLocation TEX_OPTICS_NVG =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_night_vision_goggles.png");
    private static final ResourceLocation TEX_OPTICS_THERMAL =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_thermal_goggles.png");
    private static final ResourceLocation TEX_OPTICS_HYDRO =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_hydro_goggles.png");
    private static final ResourceLocation TEX_OPTICS_BIO =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_biometric_goggles.png");
    private static final ResourceLocation TEX_OPTICS_MODULAR =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_modular_goggles.png");
    private static final ResourceLocation TEX_OPTICS_PRO_MODULAR =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_pro_modular_goggles.png");
    private static final ResourceLocation TEX_OPTICS_FLASHLIGHT =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/optics_tactical_flashlight.png");

    private static final Map<String, BlueprintVisualProfile> VISUAL_PROFILES = createVisualProfiles();
    private static final Map<String, BlueprintVisualProfile> CUSTOM_PROFILES = new ConcurrentHashMap<>();
    private static final BlueprintVisualProfile FALLBACK_PROFILE = new BlueprintVisualProfile(
            "fallback",
            AssemblyMinigameType.GOGGLES,
            TEX_OPTICS_MODULAR,
            TEX_CHASSIS_GOGGLES,
            0xFF58C8F0,
            0xFFA8ECFF,
            new int[][]{{24, 33}, {72, 33}},
            false
    );

    private static Map<String, BlueprintVisualProfile> createVisualProfiles() {
        Map<String, BlueprintVisualProfile> map = new LinkedHashMap<>();
        map.put("night_vision_goggles", new BlueprintVisualProfile(
                "night_vision_goggles", AssemblyMinigameType.GOGGLES, TEX_OPTICS_NVG, TEX_CHASSIS_GOGGLES,
                0xFF7CFF1A, 0xFF22E86B,
                new int[][]{{24, 32}, {48, 17}, {72, 32}},
                false
        ));
        map.put("thermal_goggles", new BlueprintVisualProfile(
                "thermal_goggles", AssemblyMinigameType.GOGGLES, TEX_OPTICS_THERMAL, TEX_CHASSIS_GOGGLES,
                0xFFFF6A00, 0xFFFFAE19,
                new int[][]{{24, 34}, {48, 25}, {72, 34}},
                false
        ));
        map.put("hydro_goggles", new BlueprintVisualProfile(
                "hydro_goggles", AssemblyMinigameType.GOGGLES, TEX_OPTICS_HYDRO, TEX_CHASSIS_GOGGLES,
                0xFF00E5FF, 0xFF66F7FF,
                new int[][]{{24, 33}, {48, 17}, {72, 33}},
                false
        ));
        map.put("biometric_goggles", new BlueprintVisualProfile(
                "biometric_goggles", AssemblyMinigameType.GOGGLES, TEX_OPTICS_BIO, TEX_CHASSIS_GOGGLES,
                0xFFFF1E2D, 0xFFFF4D6A,
                new int[][]{{28, 28}, {68, 27}},
                false
        ));
        map.put("modular_goggles", new BlueprintVisualProfile(
                "modular_goggles", AssemblyMinigameType.GOGGLES, TEX_OPTICS_MODULAR, TEX_CHASSIS_GOGGLES,
                0xFFA8ECFF, 0xFFD9F7FF,
                new int[][]{{24, 33}, {48, 19}, {72, 33}},
                false
        ));
        map.put("pro_modular_goggles", new BlueprintVisualProfile(
                "pro_modular_goggles", AssemblyMinigameType.GOGGLES, TEX_OPTICS_PRO_MODULAR, TEX_CHASSIS_GOGGLES,
                0xFF58C8F0, 0xFFBDF2FF,
                new int[][]{{24, 33}, {48, 19}, {72, 33}},
                false
        ));
        map.put("tactical_flashlight", new BlueprintVisualProfile(
                "tactical_flashlight", AssemblyMinigameType.FLASHLIGHT, TEX_OPTICS_FLASHLIGHT, TEX_CHASSIS_FLASHLIGHT,
                0xFFFFF0A6, 0xFFFFF6CC,
                new int[][]{{48, 24}},
                true
        ));
        return Collections.unmodifiableMap(map);
    }

    public static void registerCustomProfile(
            String blueprintId,
            AssemblyMinigameType type,
            ResourceLocation chassisTexture,
            ResourceLocation finalTexture,
            int accentColor,
            int targetCount) {
        if (blueprintId == null || blueprintId.isBlank()) return;
        AssemblyMinigameType resolvedType = (type != null) ? type : AssemblyMinigameType.GOGGLES;
        ResourceLocation resolvedChassis = (chassisTexture != null)
                ? chassisTexture
                : (resolvedType == AssemblyMinigameType.FLASHLIGHT ? TEX_CHASSIS_FLASHLIGHT : TEX_CHASSIS_GOGGLES);
        ResourceLocation resolvedFinal = (finalTexture != null)
                ? finalTexture
                : (resolvedType == AssemblyMinigameType.FLASHLIGHT ? TEX_OPTICS_FLASHLIGHT : TEX_OPTICS_MODULAR);
        int opaqueAccent = ((accentColor & 0xFF000000) == 0) ? (0xFF000000 | accentColor) : accentColor;
        int targets = Math.max(1, targetCount);
        int[][] centers = generateTargetPoints(targets, resolvedType);
        CUSTOM_PROFILES.put(blueprintId, new BlueprintVisualProfile(
                blueprintId,
                resolvedType,
                resolvedFinal,
                resolvedChassis,
                opaqueAccent,
                opaqueAccent,
                centers,
                resolvedType == AssemblyMinigameType.FLASHLIGHT
        ));
    }

    private static int[][] generateTargetPoints(int count, AssemblyMinigameType type) {
        if (count == 1) {
            return new int[][]{{48, 24}};
        }
        if (count == 2) {
            return new int[][]{{28, 24}, {68, 24}};
        }
        if (count == 3) {
            return (type == AssemblyMinigameType.DRONE)
                    ? new int[][]{{24, 26}, {48, 18}, {72, 26}}
                    : new int[][]{{24, 24}, {48, 24}, {72, 24}};
        }
        int[][] pts = new int[count][2];
        for (int i = 0; i < count; i++) {
            int x = 18 + (60 * i) / (count - 1);
            int y = (i % 2 == 0) ? 20 : 28;
            pts[i][0] = x;
            pts[i][1] = y;
        }
        return pts;
    }

    public static BlueprintVisualProfile getVisualProfile(String blueprintId) {
        if (blueprintId == null || blueprintId.isEmpty()) {
            return VISUAL_PROFILES.get("night_vision_goggles");
        }
        BlueprintVisualProfile custom = CUSTOM_PROFILES.get(blueprintId);
        if (custom != null) return custom;
        BlueprintVisualProfile exact = VISUAL_PROFILES.get(blueprintId);
        if (exact != null) return exact;
        if (blueprintId.contains("flashlight")) return VISUAL_PROFILES.get("tactical_flashlight");
        if (blueprintId.contains("thermal")) return VISUAL_PROFILES.get("thermal_goggles");
        if (blueprintId.contains("hydro")) return VISUAL_PROFILES.get("hydro_goggles");
        if (blueprintId.contains("bio")) return VISUAL_PROFILES.get("biometric_goggles");
        if (blueprintId.contains("pro_modular")) return VISUAL_PROFILES.get("pro_modular_goggles");
        if (blueprintId.contains("modular")) return VISUAL_PROFILES.get("modular_goggles");
        if (blueprintId.contains("night_vision") || blueprintId.contains("nvg")) {
            return VISUAL_PROFILES.get("night_vision_goggles");
        }
        return FALLBACK_PROFILE;
    }

    public static int getDefaultIngredientCountForBlueprint(String blueprintId) {
        if ("modular_goggles".equals(blueprintId) || "pro_modular_goggles".equals(blueprintId)) {
            return 6;
        }
        return 3;
    }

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
    private static final int OPTICS_OFF_Y = WORK_Y + 1;

    // Step 1 constants
    public static final int PART_SIZE = 28; // Slot & drag hit area around 1.5x (24px) Minecraft ItemStack
    public static final double SNAP_RADIUS = 14.0;

    // Step 2 constants (PCB: 2 traces x 9 nodes = 18; Drone: 4 rotors; Data-Link: 3 bus wires)
    public static final int SOLDER_NODES_PER_TRACE = 9;
    public static final int SOLDER_TOTAL_NODES = SOLDER_NODES_PER_TRACE * 2;
    public static final double SOLDER_HIT_RADIUS = 11.5;

    public static final int ROTOR_COUNT = 4;
    public static final float ROTOR_HIT_RADIUS = 22.0f;
    public static final float ROTOR_CHARGE_RATE = 1.45f;

    public static final int WIRE_COUNT = 3;
    public static final float WIRE_HIT_RADIUS = 16.0f;
    private static final int[] WIRE_COLORS = {0xFFE84A4A, 0xFFFFD644, 0xFF38E4FF}; // Red, Yellow, Cyan

    // Step 3 constants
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
    private BlueprintVisualProfile profile = getVisualProfile("night_vision_goggles");
    private List<AssemblyPiece> pieces = Collections.emptyList();
    private ItemStack resultIcon = null;
    private Runnable onCompleteCallback = null;
    private boolean completionFired = false;

    // Timing
    private long lastFrameNanos = 0L;
    private float elapsedSeconds = 0.0f;
    private float completeTimer = 0.0f;

    // Step 1: Dynamic blueprint ingredient pieces (centers in modal-local coordinates)
    private float[] partOriginX = new float[0];
    private float[] partOriginY = new float[0];
    private float[] partX = new float[0];
    private float[] partY = new float[0];
    private float[] targetX = new float[0];
    private float[] targetY = new float[0];
    private boolean[] partSnapped = new boolean[0];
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

    // Step 2 (DRONE): 4-corner rotor RPM balancing
    private final float[] rotorX = new float[ROTOR_COUNT];
    private final float[] rotorY = new float[ROTOR_COUNT];
    private final float[] rotorRpm = new float[ROTOR_COUNT];
    private final float[] rotorAngle = new float[ROTOR_COUNT];
    private final boolean[] rotorBalanced = new boolean[ROTOR_COUNT];
    private int activeRotorIndex = -1;
    private float motorSoundCooldown = 0.0f;

    // Step 2 (DATALINK): 3 colored bus/antenna wires (left -> right)
    private final float[] wireStartX = new float[WIRE_COUNT];
    private final float[] wireStartY = new float[WIRE_COUNT];
    private final float[] wireEndX = new float[WIRE_COUNT];
    private final float[] wireEndY = new float[WIRE_COUNT];
    private final boolean[] wireConnected = new boolean[WIRE_COUNT];
    private int draggingWire = -1;
    private float wireDragX = 0.0f;
    private float wireDragY = 0.0f;

    // Step 3: Optical Calibration (adapts to profile.requiredCalibrations())
    private int calibrationsDone = 0;
    private float cursorPos = 0.0f;
    private float cursorDir = 1.0f;
    private float cursorSpeed = 1.12f;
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
        List<AssemblyPiece> list = new ArrayList<>();
        ItemStack res = null;
        if (blueprint != null) {
            res = blueprint.createDefaultResult();
            List<StationBlueprints.IngredientReq> reqs = blueprint.ingredients();
            if (reqs != null) {
                for (StationBlueprints.IngredientReq req : reqs) {
                    ItemStack stack = req.asStack();
                    String label = stack.getHoverName().getString();
                    list.add(new AssemblyPiece(stack, label, req.count()));
                }
            }
        }
        if (list.isEmpty()) {
            list.add(new AssemblyPiece(res, id, 1));
        }
        startWithPieces(id, list, res, onComplete);
    }

    public void startHeadless(String blueprintId, Runnable onComplete) {
        startHeadless(blueprintId, getDefaultIngredientCountForBlueprint(blueprintId), onComplete);
    }

    public void startHeadless(String blueprintId, int ingredientCount, Runnable onComplete) {
        int count = Math.max(1, ingredientCount);
        List<AssemblyPiece> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(new AssemblyPiece(null, "part_" + i, 1));
        }
        startWithPieces(blueprintId, list, null, onComplete);
    }

    public void startWithPieces(String blueprintId, List<AssemblyPiece> pieceList, ItemStack resultIcon, Runnable onComplete) {
        this.blueprintId = (blueprintId != null && !blueprintId.isEmpty()) ? blueprintId : "night_vision_goggles";
        this.profile = getVisualProfile(this.blueprintId);
        if (pieceList == null || pieceList.isEmpty()) {
            this.pieces = List.of(new AssemblyPiece(null, "part_0", 1));
        } else {
            this.pieces = new ArrayList<>(pieceList);
        }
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
        initDroneRotorsLayout();
        initDatalinkWiresLayout();
        initCalibrationState();
    }

    public void cancel() {
        this.active = false;
        this.draggingPart = -1;
        this.solderingDrag = false;
        this.activeRotorIndex = -1;
        this.draggingWire = -1;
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

    public BlueprintVisualProfile getVisualProfile() {
        return profile;
    }

    public int getPartCount() {
        return pieces.size();
    }

    public List<AssemblyPiece> getPieces() {
        return Collections.unmodifiableList(pieces);
    }

    public AssemblyMinigameType getMinigameType() {
        return profile.type();
    }

    public int getRequiredCalibrations() {
        return profile.requiredCalibrations();
    }

    // ─── Layout Initialization ────────────────────────────────────────────────

    private void initAssembleLayout() {
        int n = pieces.size();
        partOriginX = new float[n];
        partOriginY = new float[n];
        partX = new float[n];
        partY = new float[n];
        targetX = new float[n];
        targetY = new float[n];
        partSnapped = new boolean[n];

        float leftColX = WORK_X + 16;
        float rightColX = WORK_X + WORK_W - 16;
        float centerX = WORK_X + WORK_W * 0.5f;
        float centerY = WORK_Y + WORK_H * 0.5f;

        // Tray origins: up to 4 cleanly spaced per side; overflow (>8) placed in compact bottom/top strips
        int sideTotal = Math.min(8, n);
        int leftCount = (sideTotal + 1) / 2;
        int rightCount = sideTotal - leftCount;
        int maxSide = Math.max(leftCount, rightCount);
        float sideTopY = (maxSide >= 4) ? (WORK_Y + 15) : (WORK_Y + 20);
        float sideBotY = (maxSide >= 4) ? (WORK_Y + WORK_H - 15) : (WORK_Y + WORK_H - 20);

        for (int i = 0; i < leftCount; i++) {
            partOriginX[i] = leftColX;
            partOriginY[i] = distributeSpan(sideTopY, sideBotY, leftCount, i);
        }
        for (int i = 0; i < rightCount; i++) {
            int idx = leftCount + i;
            partOriginX[idx] = rightColX;
            partOriginY[idx] = distributeSpan(sideTopY, sideBotY, rightCount, i);
        }
        int overflow = n - sideTotal;
        if (overflow > 0) {
            int bottomCount = Math.min(4, overflow);
            for (int i = 0; i < bottomCount; i++) {
                int idx = sideTotal + i;
                partOriginX[idx] = distributeSpan(WORK_X + 52, WORK_X + WORK_W - 52, bottomCount, i);
                partOriginY[idx] = WORK_Y + WORK_H - 14;
            }
            int topCount = overflow - bottomCount;
            for (int i = 0; i < topCount; i++) {
                int idx = sideTotal + bottomCount + i;
                partOriginX[idx] = distributeSpan(WORK_X + 52, WORK_X + WORK_W - 52, topCount, i);
                partOriginY[idx] = WORK_Y + 14;
            }
        }

        // Target bay coordinates over the central chassis (strictly clear of side trays, zero overlap)
        boolean isDatalink = (profile.type() == AssemblyMinigameType.DATALINK);
        float bayCenterY = isDatalink ? (centerY + 9.0f) : centerY;
        if (n == 1) {
            targetX[0] = centerX;
            targetY[0] = bayCenterY;
        } else if (n == 2) {
            targetX[0] = centerX - 28;
            targetY[0] = bayCenterY;
            targetX[1] = centerX + 28;
            targetY[1] = bayCenterY;
        } else if (n == 3) {
            if (profile.horizontalChassis() || isDatalink) {
                // Tactical flashlight cutaway or Data-Link bay: 3 horizontal bays inside main chassis body
                float stepX = isDatalink ? 38.0f : 42.0f;
                targetX[0] = centerX - stepX;
                targetY[0] = bayCenterY;
                targetX[1] = centerX;
                targetY[1] = bayCenterY;
                targetX[2] = centerX + stepX;
                targetY[2] = bayCenterY;
            } else {
                // Specialized goggles/drones: 2 upper bays + 1 lower power bay
                targetX[0] = CHASSIS_OFF_X + 35 * 2;
                targetY[0] = CHASSIS_OFF_Y + 18 * 2;
                targetX[1] = CHASSIS_OFF_X + 61 * 2;
                targetY[1] = CHASSIS_OFF_Y + 18 * 2;
                targetX[2] = CHASSIS_OFF_X + 48 * 2;
                targetY[2] = CHASSIS_OFF_Y + 35 * 2;
            }
        } else {
            // 4..12+ ingredients: crisp centered grid strictly inside central chassis bay area
            int cols = (n <= 4) ? 2 : (n <= 6 ? 3 : 4);
            int rows = (n + cols - 1) / cols;
            float colStep = (cols == 2) ? 44.0f : (cols == 3 ? 38.0f : 32.0f);
            float rowStep = (rows <= 2) ? (isDatalink ? 30.0f : 32.0f) : 29.0f;
            float gridCenterY = (overflow > 0 && overflow <= 4) ? (centerY - 10.0f) : bayCenterY;
            for (int i = 0; i < n; i++) {
                int r = i / cols;
                int c = i % cols;
                int itemsInRow = Math.min(cols, n - r * cols);
                float rowStartX = centerX - ((itemsInRow - 1) * colStep) * 0.5f;
                float startY = gridCenterY - ((rows - 1) * rowStep) * 0.5f;
                targetX[i] = rowStartX + c * colStep;
                targetY[i] = startY + r * rowStep;
            }
        }

        for (int i = 0; i < n; i++) {
            partX[i] = partOriginX[i];
            partY[i] = partOriginY[i];
            partSnapped[i] = false;
        }
        draggingPart = -1;
    }

    private static float distributeSpan(float start, float end, int count, int index) {
        if (count <= 1) {
            return (start + end) * 0.5f;
        }
        float step = (end - start) / (count - 1);
        return start + step * index;
    }

    private void initDroneRotorsLayout() {
        rotorX[0] = WORK_X + 46;            rotorY[0] = WORK_Y + 32;
        rotorX[1] = WORK_X + WORK_W - 46;   rotorY[1] = WORK_Y + 32;
        rotorX[2] = WORK_X + 46;            rotorY[2] = WORK_Y + WORK_H - 40;
        rotorX[3] = WORK_X + WORK_W - 46;   rotorY[3] = WORK_Y + WORK_H - 40;
        for (int i = 0; i < ROTOR_COUNT; i++) {
            rotorRpm[i] = 0.0f;
            rotorAngle[i] = i * 0.7f;
            rotorBalanced[i] = false;
        }
        activeRotorIndex = -1;
        motorSoundCooldown = 0.0f;
    }

    private void initDatalinkWiresLayout() {
        float lx = WORK_X + 34;
        float rx = WORK_X + WORK_W - 34;
        float[] rows = {WORK_Y + 26, WORK_Y + 56, WORK_Y + 86};
        int[] rightOrder = {1, 2, 0}; // Red -> mid, Yellow -> bot, Cyan -> top
        for (int i = 0; i < WIRE_COUNT; i++) {
            wireStartX[i] = lx;
            wireStartY[i] = rows[i];
            wireEndX[i] = rx;
            wireEndY[i] = rows[rightOrder[i]];
            wireConnected[i] = false;
        }
        draggingWire = -1;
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
        cursorSpeed = 1.12f;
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

        if (step == Step.SOLDER && profile.type() == AssemblyMinigameType.DRONE) {
            updateDroneRotors(dt);
        } else if (step == Step.CALIBRATE) {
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
            if (profile.type() == AssemblyMinigameType.DRONE) {
                return handleDroneRotorClick(lx, ly);
            } else if (profile.type() == AssemblyMinigameType.DATALINK) {
                return handleDatalinkWireClick(lx, ly);
            } else if (isInsideWorkArea(lx, ly)) {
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
        } else if (step == Step.SOLDER) {
            if (profile.type() == AssemblyMinigameType.DRONE) {
                handleDroneRotorDrag(lx, ly);
                return true;
            } else if (profile.type() == AssemblyMinigameType.DATALINK) {
                handleDatalinkWireDrag(lx, ly);
                return true;
            } else if (solderingDrag) {
                trySolderSegment(lastSolderMouseX, lastSolderMouseY, lx, ly);
                lastSolderMouseX = lx;
                lastSolderMouseY = ly;
                return true;
            }
        }
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active) return false;
        if (step == Step.ASSEMBLE && draggingPart >= 0) {
            int idx = draggingPart;
            if (!checkMagneticSnap(idx)) {
                partX[idx] = partOriginX[idx];
                partY[idx] = partOriginY[idx];
            }
            draggingPart = -1;
            return true;
        }
        if (step == Step.SOLDER) {
            solderingDrag = false;
            activeRotorIndex = -1;
            if (profile.type() == AssemblyMinigameType.DATALINK && draggingWire >= 0) {
                float lx = (float) (mouseX - getModalX(screenW));
                float ly = (float) (mouseY - getModalY(screenH));
                checkWireSnap(draggingWire, lx, ly);
                draggingWire = -1;
            }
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
        for (int i = pieces.size() - 1; i >= 0; i--) {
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
        if (idx < 0 || idx >= pieces.size() || partSnapped[idx]) return false;
        double dx = partX[idx] - targetX[idx];
        double dy = partY[idx] - targetY[idx];
        if (Math.hypot(dx, dy) <= SNAP_RADIUS) {
            partX[idx] = targetX[idx];
            partY[idx] = targetY[idx];
            partSnapped[idx] = true;
            draggingPart = -1;
            spawnSparks(targetX[idx], targetY[idx], 7, profile.accentColor());
            sound.playSnap();
            if (getSnappedCount() >= pieces.size()) {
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
                spawnSparks(nodeX[i], nodeY[i], 4, (count % 2 == 0) ? 0xFFFFE066 : profile.accentColor());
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

    // ─── Step 2 (DRONE): 4-Corner Rotor RPM Balancing ─────────────────────────

    private boolean handleDroneRotorClick(float lx, float ly) {
        activeRotorIndex = -1;
        for (int i = 0; i < ROTOR_COUNT; i++) {
            if (rotorBalanced[i]) continue;
            if (Math.hypot(lx - rotorX[i], ly - rotorY[i]) <= ROTOR_HIT_RADIUS) {
                activeRotorIndex = i;
                sound.playMotorSpin(rotorRpm[i]);
                motorSoundCooldown = 0.14f;
                return true;
            }
        }
        return true;
    }

    private void handleDroneRotorDrag(float lx, float ly) {
        if (activeRotorIndex >= 0 && !rotorBalanced[activeRotorIndex]) {
            if (Math.hypot(lx - rotorX[activeRotorIndex], ly - rotorY[activeRotorIndex]) > ROTOR_HIT_RADIUS * 1.35f) {
                activeRotorIndex = -1;
            }
        }
    }

    private void updateDroneRotors(float dt) {
        if (motorSoundCooldown > 0.0f) {
            motorSoundCooldown = Math.max(0.0f, motorSoundCooldown - dt);
        }
        for (int i = 0; i < ROTOR_COUNT; i++) {
            float speed = rotorBalanced[i] ? 16.0f : (1.5f + rotorRpm[i] * 14.5f);
            rotorAngle[i] += speed * dt;

            if (rotorBalanced[i]) continue;
            if (activeRotorIndex == i) {
                rotorRpm[i] = Math.min(1.0f, rotorRpm[i] + dt * ROTOR_CHARGE_RATE);
                if (motorSoundCooldown <= 0.0f) {
                    sound.playMotorSpin(rotorRpm[i]);
                    motorSoundCooldown = 0.14f;
                }
                if (rotorRpm[i] >= 1.0f) {
                    rotorBalanced[i] = true;
                    activeRotorIndex = -1;
                    int done = getBalancedRotorCount();
                    spawnSparks(rotorX[i], rotorY[i], 8, 0xFF4CFF88);
                    sound.playSolder(done, ROTOR_COUNT);
                    if (done >= ROTOR_COUNT) {
                        step = Step.CALIBRATE;
                        return;
                    }
                }
            } else if (rotorRpm[i] > 0.0f) {
                rotorRpm[i] = Math.max(0.0f, rotorRpm[i] - dt * 0.25f);
            }
        }
    }

    // ─── Step 2 (DATALINK): 3-Line Colored Bus Wiring ─────────────────────────

    private boolean handleDatalinkWireClick(float lx, float ly) {
        draggingWire = -1;
        for (int i = 0; i < WIRE_COUNT; i++) {
            if (wireConnected[i]) continue;
            if (Math.hypot(lx - wireStartX[i], ly - wireStartY[i]) <= WIRE_HIT_RADIUS) {
                draggingWire = i;
                wireDragX = lx;
                wireDragY = ly;
                return true;
            }
        }
        return true;
    }

    private void handleDatalinkWireDrag(float lx, float ly) {
        if (draggingWire < 0) return;
        wireDragX = clamp(lx, WORK_X + 6, WORK_X + WORK_W - 6);
        wireDragY = clamp(ly, WORK_Y + 6, WORK_Y + WORK_H - 6);
        if (checkWireSnap(draggingWire, wireDragX, wireDragY)) {
            draggingWire = -1;
        }
    }

    private boolean checkWireSnap(int idx, float lx, float ly) {
        if (idx < 0 || idx >= WIRE_COUNT || wireConnected[idx]) return false;
        if (Math.hypot(lx - wireEndX[idx], ly - wireEndY[idx]) <= WIRE_HIT_RADIUS) {
            wireConnected[idx] = true;
            int done = getConnectedWireCount();
            spawnSparks(wireEndX[idx], wireEndY[idx], 7, WIRE_COLORS[idx]);
            sound.playSolder(done, WIRE_COUNT);
            if (done >= WIRE_COUNT) {
                step = Step.CALIBRATE;
            }
            return true;
        }
        return false;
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
        float sparkY = WORK_Y + 94;
        spawnSparks(sparkX, sparkY, perfect ? 10 : 6, perfect ? 0xFFFFE066 : profile.accentColor());
        sound.playCalibrateHit(perfect);

        int required = profile.requiredCalibrations();
        if (calibrationsDone >= required) {
            step = Step.COMPLETE;
            completeTimer = 0.0f;
            sound.playComplete();
            spawnSparks(WORK_X + WORK_W * 0.5f, WORK_Y + WORK_H * 0.5f, 14, profile.accentColor());
        } else {
            // Shift target zone across lenses (0.50 -> 0.34 -> 0.66)
            float[] centers = {0.50f, 0.34f, 0.66f};
            targetCenter = centers[calibrationsDone % centers.length];
            cursorSpeed = 1.12f + calibrationsDone * 0.14f;
        }
    }

    // ─── Pure State Accessors (for UI & Unit Tests) ───────────────────────────

    public int getSnappedCount() {
        int c = 0;
        for (boolean b : partSnapped) if (b) c++;
        return c;
    }

    public boolean isPartSnapped(int idx) {
        return idx >= 0 && idx < partSnapped.length && partSnapped[idx];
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

    // Drone Step 2 accessors
    public int getBalancedRotorCount() {
        int c = 0;
        for (boolean b : rotorBalanced) if (b) c++;
        return c;
    }
    public boolean isRotorBalanced(int idx) { return idx >= 0 && idx < ROTOR_COUNT && rotorBalanced[idx]; }
    public float getRotorX(int idx) { return rotorX[idx]; }
    public float getRotorY(int idx) { return rotorY[idx]; }
    public float getRotorRpm(int idx) { return rotorRpm[idx]; }

    // Data-Link Step 2 accessors
    public int getConnectedWireCount() {
        int c = 0;
        for (boolean b : wireConnected) if (b) c++;
        return c;
    }
    public boolean isWireConnected(int idx) { return idx >= 0 && idx < WIRE_COUNT && wireConnected[idx]; }
    public float getWireStartX(int idx) { return wireStartX[idx]; }
    public float getWireStartY(int idx) { return wireStartY[idx]; }
    public float getWireEndX(int idx) { return wireEndX[idx]; }
    public float getWireEndY(int idx) { return wireEndY[idx]; }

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

        // Outer authentic Minecraft 2px 3D-beveled tactical steel frame (matches modification_station.png)
        drawBevelPanel(g, mx, my, MODAL_W, MODAL_H, 0xFF4D5560, 0xFF828D9B, 0xFF2D333B, 0xFF1E2228);
        // Corner steel rivets
        g.fill(mx + 4, my + 4, mx + 6, my + 6, 0xFF2D333B);
        g.fill(mx + MODAL_W - 6, my + 4, mx + MODAL_W - 4, my + 6, 0xFF2D333B);
        g.fill(mx + 4, my + MODAL_H - 6, mx + 6, my + MODAL_H - 4, 0xFF2D333B);
        g.fill(mx + MODAL_W - 6, my + MODAL_H - 6, mx + MODAL_W - 4, my + MODAL_H - 4, 0xFF2D333B);

        // Title bar (with blueprint accent LED dot & close [X] button)
        g.fill(mx + 10, my + 8, mx + 14, my + 12, profile.accentColor());
        Component title = (resultIcon != null && !resultIcon.isEmpty())
                ? resultIcon.getHoverName()
                : Component.translatable("gui.vision_goggles.minigame.title");
        g.drawString(font, title, mx + 17, my + 6, 0xFFE6ECF5, true);

        boolean hoverClose = mouseX >= mx + MODAL_W - 18 && mouseX <= mx + MODAL_W - 4
                && mouseY >= my + 4 && mouseY <= my + 16;
        if (step != Step.COMPLETE) {
            drawBevelPanel(g, mx + MODAL_W - 18, my + 4, 13, 12,
                    hoverClose ? 0xFF7A3232 : 0xFF4D5560,
                    hoverClose ? 0xFFB85454 : 0xFF828D9B,
                    0xFF2D333B, 0xFF1E2228);
            g.drawCenteredString(font, "x", mx + MODAL_W - 11, my + 6, 0xFFFFFFFF);
        }

        // Top 3-step stepper: 1. ENSAMBLAR · 2. SOLDAR · 3. CALIBRAR
        renderStepper(g, font, mx, my);

        // Recessed Minecraft-style frame border around workbench mat (exact 2x nearest-neighbor 112x64 -> 224x128)
        drawRecessedBox(g, mx + WORK_X - 1, my + WORK_Y - 1, WORK_W + 2, WORK_H + 2, 0xFF1E2228);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_WORKBENCH_MAT, mx + WORK_X, my + WORK_Y, WORK_W, WORK_H, 0.0f, 0.0f, 112, 64, 112, 64);

        ItemStack tooltipStack = null;
        if (step == Step.ASSEMBLE) {
            tooltipStack = renderAssembleStep(g, font, mx, my, mouseX, mouseY);
        } else if (step == Step.SOLDER) {
            if (profile.type() == AssemblyMinigameType.DRONE) {
                renderDroneRotorsStep(g, font, mx, my);
            } else if (profile.type() == AssemblyMinigameType.DATALINK) {
                renderDatalinkConnectStep(g, font, mx, my);
            } else {
                renderSolderStep(g, font, mx, my);
            }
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

        // Tool cursor overlay (rendered above sparks when inside work area)
        renderToolCursor(g, mx, my, mouseX, mouseY);

        // Footer hint
        renderFooter(g, font, mx, my);

        // Real Minecraft item tooltip for hovered ingredient in Step 1 (when not dragging)
        if (tooltipStack != null && !tooltipStack.isEmpty() && draggingPart < 0) {
            g.renderTooltip(font, tooltipStack, mouseX, mouseY);
        }

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.pose().popPose();
    }

    private void renderStepper(GuiGraphics g, Font font, int mx, int my) {
        int sy = my + 18;
        int sh = 13;
        int gap = 3;
        int totalW = MODAL_W - 20;
        int stepW = (totalW - gap * 2) / 3;

        String step2Key = switch (profile.type()) {
            case DRONE -> "gui.vision_goggles.minigame.step.rotors";
            case DATALINK -> "gui.vision_goggles.minigame.step.connect";
            default -> "gui.vision_goggles.minigame.step.solder";
        };
        String step3Key = switch (profile.type()) {
            case DRONE -> "gui.vision_goggles.minigame.step.telemetry";
            case DATALINK -> "gui.vision_goggles.minigame.step.frequency";
            default -> "gui.vision_goggles.minigame.step.calibrate";
        };
        String[] keys = {
                "gui.vision_goggles.minigame.step.assemble",
                step2Key,
                step3Key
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
                drawBevelPanel(g, sx, sy, stepW, sh, 0xFF3F5063, 0xFF7590AD, 0xFF232C36, 0xFF1A1E24);
            } else if (done) {
                drawBevelPanel(g, sx, sy, stepW, sh, 0xFF244B34, 0xFF478C63, 0xFF162E20, 0xFF1A1E24);
            } else {
                drawRecessedBox(g, sx, sy, stepW, sh, 0xFF323840);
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

    private ItemStack renderAssembleStep(GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY) {
        // Blueprint-specific open chassis (96x48 at 2x = 192x96)
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(profile.chassisTexture(), mx + CHASSIS_OFF_X, my + CHASSIS_OFF_Y, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);

        // Blueprint-colored status LED on top center of goggle chassis only
        if (TEX_CHASSIS_GOGGLES.equals(profile.chassisTexture())) {
            g.fill(mx + CHASSIS_OFF_X + 46 * 2, my + CHASSIS_OFF_Y + 10 * 2,
                    mx + CHASSIS_OFF_X + 50 * 2, my + CHASSIS_OFF_Y + 12 * 2, profile.accentColor());
        }

        int n = pieces.size();
        // Dynamic authentic Minecraft recessed inventory slots on left/right edges of mat
        for (int i = 0; i < n; i++) {
            int ox = mx + Math.round(partOriginX[i]) - PART_SIZE / 2;
            int oy = my + Math.round(partOriginY[i]) - PART_SIZE / 2;
            drawRecessedBox(g, ox, oy, PART_SIZE, PART_SIZE, 0xE6343C44);
        }

        float pulse = 0.78f + 0.22f * (float) Math.sin(elapsedSeconds * 6.0f);
        ItemStack hoveredStack = null;

        // Dashed blue guide slots & already-snapped real Minecraft ingredient items
        for (int i = 0; i < n; i++) {
            int tx = mx + Math.round(targetX[i]) - PART_SIZE / 2;
            int ty = my + Math.round(targetY[i]) - PART_SIZE / 2;
            AssemblyPiece piece = pieces.get(i);

            if (partSnapped[i]) {
                // Slight recessed glow behind snapped item
                g.fill(tx + 1, ty + 1, tx + PART_SIZE - 1, ty + PART_SIZE - 1, 0x3022B854);
                renderScaledItem(g, font, piece, mx + Math.round(targetX[i]), my + Math.round(targetY[i]), false);
                // Crisp 1x (16x16) OK green LED checkmark badge (0, 1) in bottom-right
                blitToolSprite(g, 0, 1, tx + PART_SIZE - 13, ty + PART_SIZE - 13, 16);
                if (isPointInBox(mouseX, mouseY, tx, ty, PART_SIZE, PART_SIZE) && piece.hasStack()) {
                    hoveredStack = piece.stack();
                }
            } else {
                // Animated sky-blue dashed socket sprite (3, 0)
                float tint = (draggingPart == i) ? 1.0f : pulse;
                RenderSystem.setShaderColor(tint, tint, 1.0f, 1.0f);
                blitToolSprite(g, 3, 0, tx, ty, PART_SIZE);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
                if (hoveredStack == null && isPointInBox(mouseX, mouseY, tx, ty, PART_SIZE, PART_SIZE) && piece.hasStack()) {
                    hoveredStack = piece.stack();
                }
            }
        }

        // Unsnapped draggable real Minecraft ingredient items (non-dragged first, dragged on top)
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < n; i++) {
                if (partSnapped[i]) continue;
                boolean isDragged = (i == draggingPart);
                if ((pass == 0 && isDragged) || (pass == 1 && !isDragged)) continue;

                int cx = mx + Math.round(partX[i]);
                int cy = my + Math.round(partY[i]);
                AssemblyPiece piece = pieces.get(i);
                renderScaledItem(g, font, piece, cx, cy, isDragged);

                if (isPointInBox(mouseX, mouseY, cx - PART_SIZE / 2, cy - PART_SIZE / 2, PART_SIZE, PART_SIZE) && piece.hasStack()) {
                    hoveredStack = piece.stack();
                }
            }
        }
        return hoveredStack;
    }

    private void renderScaledItem(GuiGraphics g, Font font, AssemblyPiece piece, int centerX, int centerY, boolean lifted) {
        int half = 12; // 16 * 1.5 / 2 = 12px
        if (lifted) {
            g.fill(centerX - half + 2, centerY - half + 3, centerX + half + 1, centerY + half + 2, 0x55000000);
        }
        if (piece.hasStack()) {
            g.pose().pushPose();
            g.pose().translate(centerX - half, centerY - half - (lifted ? 1 : 0), 10);
            g.pose().scale(1.5f, 1.5f, 1.0f);
            g.renderItem(piece.stack(), 0, 0);
            g.pose().popPose();
        } else {
            // Headless / fallback placeholder cube
            drawBevelPanel(g, centerX - 9, centerY - 9, 18, 18, 0xFF3E4652, 0xFF6B7787, 0xFF1F242B, 0xFF0E1012);
        }

        if (piece.count() > 1) {
            String qty = String.valueOf(piece.count());
            g.pose().pushPose();
            g.pose().translate(centerX + half - 1, centerY + half - 7, 220);
            g.pose().scale(0.85f, 0.85f, 1.0f);
            int w = font.width(qty);
            g.drawString(font, qty, -w, 0, 0xFFFFE58F, true);
            g.pose().popPose();
        }
    }

    private void renderSolderStep(GuiGraphics g, Font font, int mx, int my) {
        // Minecrafty pixel-art PCB board (96x48 at 2x = 192x96)
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_PCB_BOARD, mx + PCB_OFF_X, my + PCB_OFF_Y, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);

        // Blueprint-adapted PCB center IC accent bar & pulsing status LEDs
        int accent = profile.accentColor();
        float progress = getSolderedCount() / (float) SOLDER_TOTAL_NODES;
        int icX = mx + PCB_OFF_X + 41 * 2;
        int icY = my + PCB_OFF_Y + 23 * 2;
        int barFillW = Math.max(4, Math.round(28 * progress));
        g.fill(icX, icY, icX + 28, icY + 3, 0xFF101418);
        g.fill(icX, icY, icX + barFillW, icY + 3, accent);

        // Right-side twin SMD status LEDs tinted to blueprint accent
        boolean ledBlink = ((int) (elapsedSeconds * 4.0f) % 2) == 0;
        int led1 = (progress >= 0.5f || ledBlink) ? accent : 0xFF283038;
        int led2 = (progress >= 1.0f || !ledBlink) ? profile.lensGlowColor() : 0xFF283038;
        g.fill(mx + PCB_OFF_X + 80 * 2, my + PCB_OFF_Y + 21 * 2, mx + PCB_OFF_X + 84 * 2, my + PCB_OFF_Y + 22 * 2 + 1, led1);
        g.fill(mx + PCB_OFF_X + 80 * 2, my + PCB_OFF_Y + 27 * 2, mx + PCB_OFF_X + 84 * 2, my + PCB_OFF_Y + 28 * 2 + 1, led2);

        // Bright orthogonal silver-tin soldered trace segments over completed links
        for (int trace = 0; trace < 2; trace++) {
            int base = trace * SOLDER_NODES_PER_TRACE;
            for (int i = 0; i < SOLDER_NODES_PER_TRACE - 1; i++) {
                int a = base + i;
                int b = base + i + 1;
                if (nodeSoldered[a] && nodeSoldered[b]) {
                    drawOrthogonalSolderTrace(g,
                            mx + Math.round(nodeX[a]), my + Math.round(nodeY[a]),
                            mx + Math.round(nodeX[b]), my + Math.round(nodeY[b]));
                }
            }
        }

        // Draw realistic silver-tin solder domes (2, 0) & next-node highlight
        int nextGuide = getNextGuideNode();
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            int nx = mx + Math.round(nodeX[i]);
            int ny = my + Math.round(nodeY[i]);
            if (nodeSoldered[i]) {
                blitToolSprite(g, 2, 0, nx - 8, ny - 8, 16);
            } else if (isSolderNodeUnlockable(i)) {
                g.fill(nx - 5, ny - 5, nx + 5, ny - 4, accent);
                g.fill(nx - 5, ny + 4, nx + 5, ny + 5, accent);
                g.fill(nx - 5, ny - 4, nx - 4, ny + 4, accent);
                g.fill(nx + 4, ny - 4, nx + 5, ny + 4, accent);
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

    private void renderDroneRotorsStep(GuiGraphics g, Font font, int mx, int my) {
        // Drone chassis centered on mat
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(profile.chassisTexture(), mx + CHASSIS_OFF_X, my + CHASSIS_OFF_Y, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);

        for (int i = 0; i < ROTOR_COUNT; i++) {
            int rx = mx + Math.round(rotorX[i]);
            int ry = my + Math.round(rotorY[i]);
            boolean done = rotorBalanced[i];
            boolean holding = (activeRotorIndex == i);

            // Outer rotor housing ring
            int ringCol = done ? 0xFF3AD86A : (holding ? 0xFFFFE066 : profile.accentColor());
            drawRecessedBox(g, rx - 15, ry - 15, 30, 30, 0xCC12191E);
            g.fill(rx - 15, ry - 15, rx + 15, ry - 14, ringCol);
            g.fill(rx - 15, ry + 14, rx + 15, ry + 15, ringCol);

            // Animated spinning 4-blade pixel rotor
            double ang = rotorAngle[i];
            int bladeCol = done ? 0xFF8CFFAD : (holding ? 0xFFFFFFFF : 0xFFB0C0CC);
            for (int b = 0; b < 4; b++) {
                double a = ang + b * (Math.PI * 0.5);
                int bx = rx + (int) Math.round(Math.cos(a) * 11.0);
                int by = ry + (int) Math.round(Math.sin(a) * 11.0);
                drawPixelLine(g, rx, ry, bx, by, bladeCol);
            }
            // Center hub rivet
            g.fill(rx - 2, ry - 2, rx + 3, ry + 3, 0xFF1F252C);
            g.fill(rx - 1, ry - 1, rx + 2, ry + 2, ringCol);

            // RPM progress bar right underneath rotor
            int barW = 28;
            int bx = rx - barW / 2;
            int by = ry + 17;
            drawRecessedBox(g, bx, by, barW, 5, 0xFF111518);
            int fillW = Math.round((barW - 2) * rotorRpm[i]);
            int fillCol = done ? 0xFF3AD86A : (rotorRpm[i] > 0.55f ? 0xFFFFD644 : 0xFFE85A4A);
            if (fillW > 0) {
                g.fill(bx + 1, by + 1, bx + 1 + fillW, by + 4, fillCol);
            }
            if (done) {
                blitToolSprite(g, 0, 1, rx + 4, ry + 2, 14);
            }
        }

        // Bottom counter bar: Rotors: X/4
        int barW = 112;
        int barX = mx + WORK_X + (WORK_W - barW) / 2;
        int barY = my + WORK_Y + WORK_H - 17;
        drawRecessedBox(g, barX, barY, barW, 13, 0xDD141B18);
        Component counter = Component.translatable("gui.vision_goggles.minigame.rotors_counter", getBalancedRotorCount(), ROTOR_COUNT);
        g.drawCenteredString(font, counter, mx + WORK_X + WORK_W / 2, barY + 3, 0xFFE8F5E8);
    }

    private void renderDatalinkConnectStep(GuiGraphics g, Font font, int mx, int my) {
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        // Dark RF bus routing board
        drawRecessedBox(g, wx + 14, wy + 8, WORK_W - 28, WORK_H - 30, 0xDD11191E);
        // Subtle RF grid lines
        for (int gx = wx + 36; gx < wx + WORK_W - 24; gx += 20) {
            g.fill(gx, wy + 10, gx + 1, wy + WORK_H - 24, 0x224488AA);
        }

        // Draw connected wires
        for (int i = 0; i < WIRE_COUNT; i++) {
            int sx = mx + Math.round(wireStartX[i]);
            int sy = my + Math.round(wireStartY[i]);
            int ex = mx + Math.round(wireEndX[i]);
            int ey = my + Math.round(wireEndY[i]);
            if (wireConnected[i]) {
                drawPixelLine(g, sx + 7, sy, ex - 7, ey, WIRE_COLORS[i]);
            }
        }

        // Active dragged wire
        if (draggingWire >= 0 && draggingWire < WIRE_COUNT) {
            int sx = mx + Math.round(wireStartX[draggingWire]);
            int sy = my + Math.round(wireStartY[draggingWire]);
            int dx = mx + Math.round(wireDragX);
            int dy = my + Math.round(wireDragY);
            drawPixelLine(g, sx + 7, sy, dx, dy, WIRE_COLORS[draggingWire]);
        }

        // Draw left & right color-coded terminal jacks
        boolean pulse = ((int) (elapsedSeconds * 5.0f) % 2) == 0;
        for (int i = 0; i < WIRE_COUNT; i++) {
            int col = WIRE_COLORS[i];
            int sx = mx + Math.round(wireStartX[i]);
            int sy = my + Math.round(wireStartY[i]);
            int ex = mx + Math.round(wireEndX[i]);
            int ey = my + Math.round(wireEndY[i]);

            drawBevelPanel(g, sx - 10, sy - 8, 20, 16, 0xFF283038, 0xFF53606E, 0xFF151A1F, 0xFF0B0E11);
            g.fill(sx - 6, sy - 4, sx + 6, sy + 4, col);

            drawBevelPanel(g, ex - 10, ey - 8, 20, 16, 0xFF283038, 0xFF53606E, 0xFF151A1F, 0xFF0B0E11);
            g.fill(ex - 6, ey - 4, ex + 6, ey + 4, col);

            if (wireConnected[i]) {
                blitToolSprite(g, 0, 1, ex - 2, ey - 2, 14);
            } else if (draggingWire == i && pulse) {
                g.fill(ex - 11, ey - 9, ex + 11, ey - 8, 0xFFFFFFFF);
                g.fill(ex - 11, ey + 8, ex + 11, ey + 9, 0xFFFFFFFF);
            }
        }

        // Bottom counter bar: Bus: X/3
        int barW = 112;
        int barX = mx + WORK_X + (WORK_W - barW) / 2;
        int barY = my + WORK_Y + WORK_H - 17;
        drawRecessedBox(g, barX, barY, barW, 13, 0xDD141B18);
        Component counter = Component.translatable("gui.vision_goggles.minigame.connect_counter", getConnectedWireCount(), WIRE_COUNT);
        g.drawCenteredString(font, counter, mx + WORK_X + WORK_W / 2, barY + 3, 0xFFE8F5E8);
    }

    private void renderCalibrateStep(GuiGraphics g, Font font, int mx, int my) {
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        int cx = wx + WORK_W / 2;

        // Faithful Minecrafty front view of the EXACT blueprint model (96x48 at 2x = 192x96)
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(profile.opticsTexture(), mx + OPTICS_OFF_X, my + OPTICS_OFF_Y, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);

        // Visual focus / telemetry / RF signal overlay on EVERY target point of this model
        int[][] lenses = profile.lensCentersPx();
        for (int k = 0; k < lenses.length; k++) {
            int lx = mx + OPTICS_OFF_X + lenses[k][0] * 2;
            int ly = my + OPTICS_OFF_Y + lenses[k][1] * 2;
            drawOpticalLensOverlay(g, lx, ly, calibrationsDone > k, calibrationsDone == k, profile.lensGlowColor());
        }

        if (profile.type() == AssemblyMinigameType.DATALINK) {
            // Subtle RF waveform preview strip just above the tuning bar
            int waveY = wy + 86;
            for (int px = 0; px < WORK_W - 44; px += 4) {
                float phase = (px * 0.14f) + elapsedSeconds * 7.5f;
                int amp = (int) Math.round(Math.sin(phase) * (Math.abs(cursorPos - targetCenter) <= GOOD_HALF_WIDTH ? 4.0 : 2.0));
                g.fill(wx + 22 + px, waveY - amp, wx + 24 + px, waveY - amp + 2, profile.accentColor());
            }
        } else if (profile.type() == AssemblyMinigameType.DRONE) {
            // Gyro horizon bar across top of work area
            int hy = wy + 10;
            int tilt = (int) Math.round((cursorPos - targetCenter) * 14.0f);
            g.fill(cx - 26, hy + tilt / 2, cx - 8, hy + tilt / 2 + 1, profile.accentColor());
            g.fill(cx + 8, hy - tilt / 2, cx + 26, hy - tilt / 2 + 1, profile.accentColor());
            g.fill(cx - 2, hy, cx + 2, hy + 1, 0xFFFFE066);
        }

        // Horizontal Minecrafty beveled calibration bar (positioned cleanly below lenses)
        int barX = wx + 18;
        int barY = wy + 94;
        int barW = WORK_W - 36;
        int barH = 16;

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
        g.pose().translate(cx, barY + barH + 4, 0);
        g.pose().scale(0.68f, 0.68f, 1.0f);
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
            g.drawCenteredString(font, Component.translatable(key), cx, barY - 11, col);
        }
    }

    private void drawOpticalLensOverlay(GuiGraphics g, int cx, int cy, boolean calibrated, boolean activeTarget, int glowColor) {
        if (calibrated) {
            int softGlow = (0x38 << 24) | (glowColor & 0x00FFFFFF);
            int brightCross = (0xCC << 24) | (glowColor & 0x00FFFFFF);
            g.fill(cx - 10, cy - 10, cx + 10, cy + 10, softGlow);
            g.fill(cx - 8, cy, cx + 9, cy + 1, brightCross);
            g.fill(cx, cy - 8, cx + 1, cy + 9, brightCross);
            // Crisp OK green LED badge (0, 1) on bottom-right rim of lens
            blitToolSprite(g, 0, 1, cx + 5, cy + 4, 16);
        } else if (activeTarget) {
            float dist = Math.min(1.0f, Math.abs(cursorPos - targetCenter) * 2.5f);
            int spread = 4 + Math.round(dist * 7.0f);
            int col = (Math.abs(cursorPos - targetCenter) <= GOOD_HALF_WIDTH) ? 0xEEFFE066 : 0xCC8FD2FF;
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
        if (step == Step.SOLDER && profile.type() != AssemblyMinigameType.DRONE && profile.type() != AssemblyMinigameType.DATALINK) {
            int jitter = solderingDrag ? (int) (Math.sin(elapsedSeconds * 45.0f) * 1.0f) : 0;
            blitToolSprite(g, 0, 0, drawX + jitter, drawY, 32); // Soldering iron / cautin
        } else {
            blitToolSprite(g, 1, 0, drawX, drawY, 32); // Screwdriver / calibration wrench
        }
    }

    private void blitToolSprite(GuiGraphics g, int col, int row, int x, int y, int drawSize) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(TEX_TOOLS_AND_FX, x, y, drawSize, drawSize, col * 16.0f, row * 16.0f, 16, 16, 64, 32);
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
        Component hintComp = switch (step) {
            case ASSEMBLE -> Component.translatable("gui.vision_goggles.minigame.hint.assemble", pieces.size());
            case SOLDER -> switch (profile.type()) {
                case DRONE -> Component.translatable("gui.vision_goggles.minigame.hint.rotors");
                case DATALINK -> Component.translatable("gui.vision_goggles.minigame.hint.connect");
                default -> Component.translatable("gui.vision_goggles.minigame.hint.solder");
            };
            case CALIBRATE -> switch (profile.type()) {
                case DRONE -> Component.translatable("gui.vision_goggles.minigame.hint.telemetry");
                case DATALINK -> Component.translatable("gui.vision_goggles.minigame.hint.frequency");
                default -> Component.translatable("gui.vision_goggles.minigame.hint.calibrate");
            };
            case COMPLETE -> Component.translatable("gui.vision_goggles.minigame.complete_sub");
        };

        float escScale = 0.68f;
        String esc = Component.translatable("gui.vision_goggles.minigame.cancel_hint").getString();
        float escWidthPx = (step != Step.COMPLETE) ? (font.width(esc) * escScale + 6.0f) : 0.0f;
        float maxHintW = (MODAL_W - 20) - escWidthPx;
        int rawHintW = Math.max(1, font.width(hintComp));
        float hintScale = Math.min(0.70f, maxHintW / rawHintW);

        g.pose().pushPose();
        g.pose().translate(mx + 10, my + MODAL_H - 15, 0);
        g.pose().scale(hintScale, hintScale, 1.0f);
        g.drawString(font, hintComp, 0, 0, 0xFFE6ECF5, true);
        g.pose().popPose();

        if (step != Step.COMPLETE) {
            g.pose().pushPose();
            g.pose().translate(mx + MODAL_W - 10, my + MODAL_H - 15, 0);
            g.pose().scale(escScale, escScale, 1.0f);
            int w = font.width(esc);
            g.drawString(font, esc, -w, 0, 0xFFC5D0DC, true);
            g.pose().popPose();
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private boolean isInsideWorkArea(float lx, float ly) {
        return lx >= WORK_X && lx <= WORK_X + WORK_W && ly >= WORK_Y && ly <= WORK_Y + WORK_H;
    }

    private static boolean isPointInBox(int px, int py, int x, int y, int w, int h) {
        return px >= x && px <= x + w && py >= y && py <= y + h;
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

    private static void drawOrthogonalSolderTrace(GuiGraphics g, int x0, int y0, int x1, int y1) {
        int tinMid = 0xFFC8D4E2;
        int tinHi = 0xFFEFF6FC;
        if (y0 == y1) {
            int lx = Math.min(x0, x1);
            int rx = Math.max(x0, x1);
            g.fill(lx, y0 - 1, rx + 1, y0 + 2, tinMid);
            g.fill(lx, y0 - 1, rx + 1, y0, tinHi);
        } else {
            // 90-degree horizontal then vertical elbow matching goggle_pcb_board.png traces
            int lx = Math.min(x0, x1);
            int rx = Math.max(x0, x1);
            g.fill(lx, y0 - 1, rx + 1, y0 + 2, tinMid);
            g.fill(lx, y0 - 1, rx + 1, y0, tinHi);
            int ty = Math.min(y0, y1);
            int by = Math.max(y0, y1);
            g.fill(x1 - 1, ty, x1 + 2, by + 1, tinMid);
            g.fill(x1 - 1, ty, x1, by + 1, tinHi);
        }
    }

    private static void drawRecessedBox(GuiGraphics g, int x, int y, int w, int h, int fill) {
        // Authentic Minecraft recessed inventory slot (dark top-left shadow, bright bottom-right rim)
        g.fill(x, y, x + w, y + h, fill);
        g.fill(x, y, x + w - 1, y + 1, 0xFF1A1F24);
        g.fill(x, y, x + 1, y + h - 1, 0xFF1A1F24);
        g.fill(x + 1, y + h - 1, x + w, y + h, 0xFF7A8694);
        g.fill(x + w - 1, y + 1, x + w, y + h, 0xFF7A8694);
    }

    private static void drawBevelPanel(GuiGraphics g, int x, int y, int w, int h, int body, int light, int dark, int outline) {
        // Authentic 2px Minecraft 3D-beveled panel
        g.fill(x, y, x + w, y + h, outline);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, body);
        if (w >= 8 && h >= 8) {
            g.fill(x + 1, y + 1, x + w - 2, y + 3, light);
            g.fill(x + 1, y + 1, x + 3, y + h - 2, light);
            g.fill(x + 2, y + h - 3, x + w - 1, y + h - 1, dark);
            g.fill(x + w - 3, y + 2, x + w - 1, y + h - 1, dark);
        } else {
            g.fill(x + 1, y + 1, x + w - 2, y + 2, light);
            g.fill(x + 1, y + 1, x + 2, y + h - 2, light);
            g.fill(x + 2, y + h - 2, x + w - 1, y + h - 1, dark);
            g.fill(x + w - 2, y + 2, x + w - 1, y + h - 1, dark);
        }
    }
}
