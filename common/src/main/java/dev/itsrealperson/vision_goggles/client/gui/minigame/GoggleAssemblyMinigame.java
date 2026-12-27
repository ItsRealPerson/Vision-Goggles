package dev.itsrealperson.vision_goggles.client.gui.minigame;

import com.mojang.math.Axis;
import dev.itsrealperson.vision_core.client.gui.VisionGuiTheme;
import dev.itsrealperson.vision_core.client.gui.minigame.Ease;
import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import dev.itsrealperson.vision_core.client.gui.minigame.RankCalculator;
import dev.itsrealperson.vision_core.client.gui.minigame.ScreenShake;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import dev.itsrealperson.vision_goggles.block.entity.ModificationStationBlockEntity;
import dev.itsrealperson.vision_goggles.item.VisionGogglesItem;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import dev.itsrealperson.vision_goggles.registry.ModSounds;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
public class GoggleAssemblyMinigame implements StationMinigame {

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

    public enum SolderTool {
        FLUX,
        IRON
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
        default void playSnap(int placedCount) { playSnap(); }
        default void playChassisClank() { playSnap(); }
        default void playFlux(int count, int total) {}
        void playSolder(int count, int total);
        default void playDrySolder() {}
        void playCalibrateHit(boolean perfect);
        default void playCalibrateHit(boolean perfect, int combo) { playCalibrateHit(perfect); }
        void playCalibrateMiss();
        default void playCalibrateUnfocus() { playCalibrateMiss(); }
        void playComplete();
        default void playMotorSpin(float rpm) {}
        default void playStepTransition() {}
        default void playRankStamp(int rank) {}
        default void playCountTick(float pitch) {}
        default void playSolderSizzle() {}
        default void playLensFocus() {}
        default void playRevealSting() {}
        default void playPourTick(float pitch) {}
        default void playArcSpark() { playCalibrateMiss(); }
        default void playFuseCut(int cutCount) { playSnap(cutCount); }
        default void playFuseWrong() { playCalibrateMiss(); }
        default void playLockOn(float pitch) { playCalibrateHit(true); }

        static SoundPlayer minecraft() {
            return new SoundPlayer() {
                private void playUi(SoundEvent event, float pitch, float volume) {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.getSoundManager() != null && event != null) {
                        mc.getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
                    }
                }

                private SoundEvent resolveOr(dev.architectury.registry.registries.RegistrySupplier<SoundEvent> sup, SoundEvent fallback) {
                    try {
                        SoundEvent ev = sup.get();
                        return ev != null ? ev : fallback;
                    } catch (Throwable ignored) {
                        return fallback;
                    }
                }

                @Override
                public void playSnap() {
                    playSnap(1);
                }

                @Override
                public void playSnap(int placedCount) {
                    float pitch = 0.96f + 0.06f * Math.max(0, placedCount);
                    playUi(resolveOr(ModSounds.MINIGAME_SNAP, SoundEvents.UI_STONECUTTER_SELECT_RECIPE), pitch, 0.72f);
                }

                @Override
                public void playChassisClank() {
                    playUi(SoundEvents.ANVIL_PLACE, 1.15f, 0.35f);
                }

                @Override
                public void playFlux(int count, int total) {
                    float pitch = 1.05f + 0.35f * (count / (float) Math.max(1, total));
                    playUi(SoundEvents.BUBBLE_COLUMN_BUBBLE_POP, pitch, 0.32f);
                }

                @Override
                public void playSolder(int count, int total) {
                    float pitch = 1.00f + 0.45f * (count / (float) Math.max(1, total));
                    playUi(resolveOr(ModSounds.MINIGAME_SOLDER_SIZZLE, SoundEvents.EXPERIENCE_ORB_PICKUP), pitch, 0.42f);
                }

                @Override
                public void playDrySolder() {
                    playUi(SoundEvents.FIRE_EXTINGUISH, 1.65f, 0.18f);
                }

                @Override
                public void playCalibrateHit(boolean perfect) {
                    playCalibrateHit(perfect, perfect ? 2 : 1);
                }

                @Override
                public void playCalibrateHit(boolean perfect, int combo) {
                    float pitch = switch (Math.max(1, combo)) {
                        case 1 -> 1.00f;
                        case 2 -> 1.26f;
                        default -> 1.50f;
                    };
                    playUi(resolveOr(ModSounds.MINIGAME_CALIBRATE_HIT, SoundEvents.EXPERIENCE_ORB_PICKUP),
                            pitch, perfect ? 0.70f : 0.62f);
                }

                @Override
                public void playCalibrateMiss() {
                    playUi(SoundEvents.NOTE_BLOCK_BASS.value(), 0.75f, 0.55f);
                }

                @Override
                public void playCalibrateUnfocus() {
                    playUi(SoundEvents.NOTE_BLOCK_BASS.value(), 0.48f, 0.78f);
                }

                @Override
                public void playComplete() {
                    playUi(SoundEvents.ANVIL_USE, 1.25f, 0.30f);
                }

                @Override
                public void playMotorSpin(float rpm) {
                    float pitch = 0.85f + Math.min(1.0f, Math.max(0.0f, rpm)) * 1.05f;
                    playUi(SoundEvents.UI_STONECUTTER_SELECT_RECIPE, pitch, 0.16f);
                }

                @Override
                public void playStepTransition() {
                    playUi(resolveOr(ModSounds.MINIGAME_SNAP, SoundEvents.UI_BUTTON_CLICK.value()), 1.35f, 0.45f);
                }

                @Override
                public void playRankStamp(int rank) {
                    float pitch = 0.88f + Math.max(0, Math.min(3, rank)) * 0.10f;
                    playUi(resolveOr(ModSounds.MINIGAME_RANK_STAMP, SoundEvents.ANVIL_LAND), pitch, 0.78f);
                }

                @Override
                public void playCountTick(float pitch) {
                    playUi(resolveOr(ModSounds.MINIGAME_COUNT_TICK, SoundEvents.UI_BUTTON_CLICK.value()), pitch, 0.36f);
                }

                @Override
                public void playSolderSizzle() {
                    playUi(resolveOr(ModSounds.MINIGAME_SOLDER_SIZZLE, SoundEvents.FIRE_EXTINGUISH), 1.0f, 0.38f);
                }

                @Override
                public void playLensFocus() {
                    playUi(resolveOr(ModSounds.MINIGAME_CALIBRATE_HIT, SoundEvents.AMETHYST_BLOCK_CHIME), 1.45f, 0.35f);
                }

                @Override
                public void playRevealSting() {
                    playUi(resolveOr(ModSounds.MINIGAME_REVEAL_STING, SoundEvents.PLAYER_LEVELUP), 1.0f, 0.68f);
                }

                @Override
                public void playPourTick(float pitch) {
                    playUi(resolveOr(ModSounds.MINIGAME_POUR_TICK, SoundEvents.SAND_PLACE), pitch, 0.34f);
                }

                @Override
                public void playArcSpark() {
                    playUi(resolveOr(ModSounds.MINIGAME_ARC_SPARK, SoundEvents.FIRE_EXTINGUISH), 1.0f, 0.62f);
                }

                @Override
                public void playFuseCut(int cutCount) {
                    float pitch = 0.96f + 0.07f * Math.max(0, cutCount);
                    playUi(resolveOr(ModSounds.MINIGAME_FUSE_CUT, SoundEvents.SHEEP_SHEAR), pitch, 0.66f);
                }

                @Override
                public void playFuseWrong() {
                    playUi(resolveOr(ModSounds.MINIGAME_FUSE_WRONG, SoundEvents.NOTE_BLOCK_BASS.value()), 0.85f, 0.72f);
                }

                @Override
                public void playLockOn(float pitch) {
                    playUi(resolveOr(ModSounds.MINIGAME_LOCK_ON, SoundEvents.EXPERIENCE_ORB_PICKUP), pitch, 0.68f);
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
    private static final ResourceLocation TEX_CHASSIS_ORDNANCE =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/ordnance_chassis.png");         // 96x48
    private static final ResourceLocation TEX_PCB_BOARD =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/goggle_pcb_board.png");        // 96x48
    private static final ResourceLocation TEX_TOOLS_AND_FX =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/assembly_parts.png");          // 64x32 (4x2 of 16x16)
    private static final ResourceLocation TEX_RANK_STAMPS =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/rank_stamps.png");             // 128x32 (4x 32x32: S,A,B,C)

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
    private static final ResourceLocation TEX_OPTICS_ORDNANCE =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/ordnance_front.png");

    private static final Map<String, BlueprintVisualProfile> VISUAL_PROFILES = createVisualProfiles();
    private static final Map<String, BlueprintVisualProfile> CUSTOM_PROFILES = new ConcurrentHashMap<>();
    private static final BlueprintVisualProfile FALLBACK_PROFILE = new BlueprintVisualProfile(
            "fallback",
            AssemblyMinigameType.GOGGLES,
            TEX_OPTICS_MODULAR,
            TEX_CHASSIS_GOGGLES,
            VisionGuiTheme.ACCENT_INFO,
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
                VisionGuiTheme.ACCENT_INFO, 0xFFBDF2FF,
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
                : switch (resolvedType) {
                    case FLASHLIGHT -> TEX_CHASSIS_FLASHLIGHT;
                    case ORDNANCE -> TEX_CHASSIS_ORDNANCE;
                    default -> TEX_CHASSIS_GOGGLES;
                };
        ResourceLocation resolvedFinal = (finalTexture != null)
                ? finalTexture
                : switch (resolvedType) {
                    case FLASHLIGHT -> TEX_OPTICS_FLASHLIGHT;
                    case ORDNANCE -> TEX_OPTICS_ORDNANCE;
                    default -> TEX_OPTICS_MODULAR;
                };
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
                resolvedType == AssemblyMinigameType.FLASHLIGHT || resolvedType == AssemblyMinigameType.ORDNANCE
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
    private static final int PCB_OFF_X = WORK_X + 6;      // Leaves 24px tool dock on right side of mat
    private static final int PCB_OFF_Y = WORK_Y + 8;
    private static final int OPTICS_OFF_X = WORK_X + 16;
    private static final int OPTICS_OFF_Y = WORK_Y + 1;

    // Step 2 right-side tool dock buttons (modal-local)
    public static final int TOOL_BTN_X = WORK_X + WORK_W - 23;
    public static final int TOOL_BTN_W = 21;
    public static final int TOOL_BTN_H = 29;
    public static final int FLUX_BTN_Y = PCB_OFF_Y + 10;
    public static final int IRON_BTN_Y = PCB_OFF_Y + 46;

    // Step 1 constants
    public static final int PART_SIZE = 28; // Slot & drag hit area around 1.5x (24px) Minecraft ItemStack
    public static final double SNAP_RADIUS = 14.0;
    public static final double CHASSIS_SNAP_RADIUS = 18.0;
    public static final float PART_SNAP_DURATION = 0.18f;
    public static final float PART_RETURN_DURATION = 0.26f;

    // Step 2 constants (PCB: 2 traces x 9 nodes = 18 with Flux + Iron; Drone: 4 rotors; Data-Link: 3 bus wires + 3 sync switches)
    public static final int SOLDER_NODES_PER_TRACE = 9;
    public static final int SOLDER_TOTAL_NODES = SOLDER_NODES_PER_TRACE * 2;
    public static final double SOLDER_HIT_RADIUS = 11.5;
    public static final float SOLDER_ANIM_DURATION = 0.18f;
    public static final float CURRENT_PULSE_SPEED = 60.0f;
    private static final int MAX_CURRENT_PULSES = 16;

    // Step transition & stepper constants (P5)
    public static final float PHASE_CARD_DURATION = 0.35f;
    private static final float STEPPER_FLASH_DURATION = 0.35f;
    private static final float STEPPER_FILL_SPEED = 3.2f;

    public static final int ROTOR_COUNT = 4;
    public static final float ROTOR_HIT_RADIUS = 22.0f;
    public static final float ROTOR_CHARGE_RATE = 1.15f;
    public static final float ROTOR_DECAY_RATE = 0.14f;
    public static final float ROTOR_LOCK_THRESHOLD = 0.85f;

    public static final int WIRE_COUNT = 3;
    public static final float WIRE_HIT_RADIUS = 16.0f;
    public static final int SYNC_SWITCH_COUNT = 3;
    static final int[] WIRE_COLORS = {0xFFE84A4A, 0xFFFFD644, 0xFF38E4FF}; // Red, Yellow, Cyan

    // Step 3 constants
    public static final int MAX_STABILITY_PIPS = 3;
    public static final float GOOD_HALF_WIDTH = 0.14f;
    public static final float PERFECT_HALF_WIDTH = 0.045f;
    public static final float TARGET_CENTER_MIN = 0.24f;
    public static final float TARGET_CENTER_MAX = 0.76f;
    private static final float TARGET_CENTER_MIN_SEP = 0.14f;
    private static final float TELEGRAPH_RANGE = 0.12f;
    private static final float SPEED_WAVE_AMPLITUDE = 0.15f;
    private static final float SPEED_WAVE_FREQ = 4.2f;
    public static final float COMPLETE_BANNER_SECONDS = 0.65f;
    public static final float REVEAL_DURATION_SECONDS = 2.60f;
    public static final float REVEAL_SKIP_THRESHOLD_SECONDS = 0.80f;
    private static final float BASE_CALIBRATE_SPEED = 1.12f;
    private static final float[] CALIBRATE_SPEED_MULTS = {1.0f, 1.22f, 1.42f};
    private static final float MAX_DT_SECONDS = 0.05f;
    private static final float SHAKE_DURATION = 0.28f;

    // GLFW key codes (kept as constants so headless unit tests do not load LWJGL)
    private static final int KEY_ESCAPE = 256;
    private static final int KEY_SPACE = 32;

    private final SoundPlayer sound;

    private boolean active = false;
    private Step step = Step.ASSEMBLE;
    private String blueprintId = "night_vision_goggles";
    private BlueprintVisualProfile profile = getVisualProfile("night_vision_goggles");
    private MechanicContext mechanicContext = null;
    private AssemblyStepMechanic mechanic = null;
    private List<AssemblyPiece> pieces = Collections.emptyList();
    private ItemStack resultIcon = null;
    private Runnable onCompleteCallback = null;
    private boolean completionFired = false;

    // Timing & Juice
    private long lastFrameNanos = 0L;
    private float elapsedSeconds = 0.0f;
    private float assemblyDurationSeconds = 0.0f;
    private float completeTimer = 0.0f;
    private boolean fullRevealMode = true;
    private boolean revealStampTriggered = false;
    private int lastCountTickStep = -1;
    private final GuiFx fx = new GuiFx();
    private final ScreenShake shake = new ScreenShake();

    // Step 1: Dynamic blueprint ingredient pieces (centers in modal-local coordinates)
    private float[] partOriginX = new float[0];
    private float[] partOriginY = new float[0];
    private float[] partX = new float[0];
    private float[] partY = new float[0];
    private float[] targetX = new float[0];
    private float[] targetY = new float[0];
    private boolean[] partSnapped = new boolean[0];
    private float[] partSnapAnim = new float[0];
    private float[] partReturnAnim = new float[0];
    private float[] partReturnFromX = new float[0];
    private float[] partReturnFromY = new float[0];
    private float[] partErrorFlash = new float[0];
    private int chassisPieceIndex = -1;
    private boolean chassisPlaced = true;
    private int draggingPart = -1;
    private float dragOffsetX = 0.0f;
    private float dragOffsetY = 0.0f;

    // Step 2: PCB Soldering (18 nodes: 0..8 trace A, 9..17 trace B) with Flux + Soldering Iron
    private final float[] nodeX = new float[SOLDER_TOTAL_NODES];
    private final float[] nodeY = new float[SOLDER_TOTAL_NODES];
    private final boolean[] nodeFluxed = new boolean[SOLDER_TOTAL_NODES];
    private final boolean[] nodeSoldered = new boolean[SOLDER_TOTAL_NODES];
    private final float[] nodeSolderAnim = new float[SOLDER_TOTAL_NODES];
    private final boolean[] pulseActive = new boolean[MAX_CURRENT_PULSES];
    private final int[] pulseTrace = new int[MAX_CURRENT_PULSES];
    private final int[] pulseStartSeg = new int[MAX_CURRENT_PULSES];
    private final int[] pulseEndSeg = new int[MAX_CURRENT_PULSES];
    private final float[] pulseDistPx = new float[MAX_CURRENT_PULSES];
    private int pulseCursor = 0;
    private float ironSmokeTimer = 0.0f;
    private boolean ironTipInsideWork = false;
    private float ironTipX = -1.0f;
    private float ironTipY = -1.0f;
    private SolderTool activeSolderTool = SolderTool.FLUX;
    private boolean solderingDrag = false;
    private float lastSolderMouseX = -1.0f;
    private float lastSolderMouseY = -1.0f;
    private float needFluxFeedbackTimer = 0.0f;
    private float drySizzleCooldown = 0.0f;

    // P5: Phase transition card & animated stepper state
    private float phaseCardTimer = 0.0f;
    private String cachedPhaseCardText = null;
    private float stepperProgress = 0.0f;
    private final float[] stepperFlashTimer = new float[3];

    // Step 2 (DRONE): 4-corner rotor RPM balancing
    private final float[] rotorX = new float[ROTOR_COUNT];
    private final float[] rotorY = new float[ROTOR_COUNT];
    private final float[] rotorRpm = new float[ROTOR_COUNT];
    private final float[] rotorAngle = new float[ROTOR_COUNT];
    private final boolean[] rotorBalanced = new boolean[ROTOR_COUNT];
    private int activeRotorIndex = -1;
    private float motorSoundCooldown = 0.0f;
    private float rotorStreamTimer = 0.0f;

    // Step 2 (DATALINK): 3 colored bus/antenna wires (left -> right) + 3 SYNC switches
    private final float[] wireStartX = new float[WIRE_COUNT];
    private final float[] wireStartY = new float[WIRE_COUNT];
    private final float[] wireEndX = new float[WIRE_COUNT];
    private final float[] wireEndY = new float[WIRE_COUNT];
    private final boolean[] wireConnected = new boolean[WIRE_COUNT];
    private int draggingWire = -1;
    private float wireDragX = 0.0f;
    private float wireDragY = 0.0f;
    private final float[] syncSwitchX = new float[SYNC_SWITCH_COUNT];
    private final float[] syncSwitchY = new float[SYNC_SWITCH_COUNT];
    private final boolean[] syncSwitchPressed = new boolean[SYNC_SWITCH_COUNT];
    private int nextSyncSwitch = 0;

    // Step 3: Optical Calibration (adapts to profile.requiredCalibrations())
    private int calibrationsDone = 0;
    private int perfectHits = 0;
    private int calibrationMisses = 0;
    private int stabilityPips = MAX_STABILITY_PIPS;
    private int calibrationCombo = 0;
    private long calibrationSeed = 0L;
    private boolean customCalibrationSeed = false;
    private int roundResetCounter = 0;
    private float calibrationPhase = 0.0f;
    private float calibrationWaveOffset = 0.0f;
    private float cursorPos = 0.0f;
    private float cursorDir = 1.0f;
    private float cursorSpeed = BASE_CALIBRATE_SPEED;
    private float targetCenter = 0.50f;
    private CalibrationRating lastRating = CalibrationRating.NONE;
    private float feedbackTimer = 0.0f;
    private String cachedStabilityLabel = null;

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
        this.fullRevealMode = false;
    }

    public void setFullRevealMode(boolean enabled) {
        this.fullRevealMode = enabled;
    }

    public boolean isFullRevealMode() {
        return fullRevealMode;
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
        this.assemblyDurationSeconds = 0.0f;
        this.completeTimer = 0.0f;
        this.fullRevealMode = true;
        this.revealStampTriggered = false;
        this.lastCountTickStep = -1;
        this.phaseCardTimer = 0.0f;
        this.cachedPhaseCardText = null;
        this.stepperProgress = 0.0f;
        Arrays.fill(this.stepperFlashTimer, 0.0f);
        syncFxConfig();
        this.fx.clear();
        this.shake.reset();

        initAssembleLayout();
        initSolderLayout();
        initDroneRotorsLayout();
        initDatalinkWiresLayout();
        initCalibrationState();

        this.mechanicContext = new MechanicContext(
                this.profile,
                this.fx,
                this.shake,
                this.sound,
                () -> this.calibrationSeed,
                this::spawnSparks
        );
        this.mechanic = AssemblyMechanics.create(this.profile.type(), this.mechanicContext);
        if (this.mechanic != null) {
            this.mechanic.init(this.mechanicContext);
        }
    }

    private void syncFxConfig() {
        int level = 2;
        try {
            level = ModConfig.getMinigameFx();
        } catch (Throwable ignored) {
            level = 2;
        }
        this.fx.setFxLevel(level);
        this.shake.setEnabled(level > 0);
    }

    public void cancel() {
        this.active = false;
        this.draggingPart = -1;
        this.solderingDrag = false;
        this.activeRotorIndex = -1;
        this.draggingWire = -1;
        this.fx.clear();
        this.shake.reset();
        this.mechanic = null;
        this.mechanicContext = null;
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

    public AssemblyStepMechanic getMechanic() {
        return mechanic;
    }

    // ─── Layout Initialization ────────────────────────────────────────────────

    private static int findChassisPieceIndex(List<AssemblyPiece> pieceList) {
        for (int i = 0; i < pieceList.size(); i++) {
            AssemblyPiece p = pieceList.get(i);
            if (p.hasStack()) {
                if (p.stack().getItem() instanceof VisionGogglesItem) {
                    return i;
                }
                ResourceLocation key = BuiltInRegistries.ITEM.getKey(p.stack().getItem());
                if (key != null && isChassisKeyword(key.getPath())) {
                    return i;
                }
            }
            if (p.label() != null && isChassisKeyword(p.label())) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isChassisKeyword(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        return s.contains("chassis") || s.contains("frame") || s.contains("goggles") || s.contains("flashlight_body");
    }

    private static boolean isBatteryPiece(AssemblyPiece p) {
        if (p == null) return false;
        if (p.hasStack()) {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(p.stack().getItem());
            if (key != null) {
                String path = key.getPath().toLowerCase(Locale.ROOT);
                if (path.contains("battery") || path.contains("cell")) return true;
            }
        }
        String lbl = p.label() != null ? p.label().toLowerCase(Locale.ROOT) : "";
        return lbl.contains("battery") || lbl.contains("bater") || lbl.contains("pila");
    }

    private void initAssembleLayout() {
        int n = pieces.size();
        partOriginX = new float[n];
        partOriginY = new float[n];
        partX = new float[n];
        partY = new float[n];
        targetX = new float[n];
        targetY = new float[n];
        partSnapped = new boolean[n];
        partSnapAnim = new float[n];
        partReturnAnim = new float[n];
        partReturnFromX = new float[n];
        partReturnFromY = new float[n];
        partErrorFlash = new float[n];

        chassisPieceIndex = findChassisPieceIndex(pieces);
        chassisPlaced = (chassisPieceIndex < 0);

        float leftColX = WORK_X + 16;
        float rightColX = WORK_X + WORK_W - 16;
        float centerX = WORK_X + WORK_W * 0.5f;
        float centerY = WORK_Y + WORK_H * 0.5f;

        // Target bay coordinates over the central chassis (strictly clear of side trays, zero overlap)
        boolean isDatalink = (profile.type() == AssemblyMinigameType.DATALINK);
        float bayCenterY = isDatalink ? (centerY + 9.0f) : centerY;

        List<Integer> bayIndices = new ArrayList<>(n);
        if (chassisPieceIndex >= 0) {
            // Phase A places chassis alone on left-center tray; Phase B distributes remaining parts symmetrically
            partOriginX[chassisPieceIndex] = leftColX;
            partOriginY[chassisPieceIndex] = centerY;
            targetX[chassisPieceIndex] = centerX;
            targetY[chassisPieceIndex] = bayCenterY;
            for (int i = 0; i < n; i++) {
                if (i != chassisPieceIndex) bayIndices.add(i);
            }
        } else {
            for (int i = 0; i < n; i++) bayIndices.add(i);
        }

        // Tray origins for bayIndices: symmetric left/right columns (up to 4 per side), overflow on bottom/top strips
        int trayCount = bayIndices.size();
        int sideTotal = Math.min(8, trayCount);
        int leftCount = (sideTotal + 1) / 2;
        int rightCount = sideTotal - leftCount;
        int maxSide = Math.max(leftCount, rightCount);
        float sideTopY = (maxSide >= 4) ? (WORK_Y + 15) : (WORK_Y + 20);
        float sideBotY = (maxSide >= 4) ? (WORK_Y + WORK_H - 15) : (WORK_Y + WORK_H - 20);

        for (int i = 0; i < leftCount; i++) {
            int idx = bayIndices.get(i);
            partOriginX[idx] = leftColX;
            partOriginY[idx] = distributeSpan(sideTopY, sideBotY, leftCount, i);
        }
        for (int i = 0; i < rightCount; i++) {
            int idx = bayIndices.get(leftCount + i);
            partOriginX[idx] = rightColX;
            partOriginY[idx] = distributeSpan(sideTopY, sideBotY, rightCount, i);
        }
        int overflow = trayCount - sideTotal;
        if (overflow > 0) {
            int bottomCount = Math.min(4, overflow);
            for (int i = 0; i < bottomCount; i++) {
                int idx = bayIndices.get(sideTotal + i);
                partOriginX[idx] = distributeSpan(WORK_X + 52, WORK_X + WORK_W - 52, bottomCount, i);
                partOriginY[idx] = WORK_Y + WORK_H - 14;
            }
            int topCount = overflow - bottomCount;
            for (int i = 0; i < topCount; i++) {
                int idx = bayIndices.get(sideTotal + bottomCount + i);
                partOriginX[idx] = distributeSpan(WORK_X + 52, WORK_X + WORK_W - 52, topCount, i);
                partOriginY[idx] = WORK_Y + 14;
            }
        }
        assignTargetBays(bayIndices, centerX, centerY, bayCenterY, isDatalink, overflow);

        for (int i = 0; i < n; i++) {
            partX[i] = partOriginX[i];
            partY[i] = partOriginY[i];
            partSnapped[i] = false;
            partSnapAnim[i] = 0.0f;
            partReturnAnim[i] = 1.0f;
            partReturnFromX[i] = partOriginX[i];
            partReturnFromY[i] = partOriginY[i];
            partErrorFlash[i] = 0.0f;
        }
        draggingPart = -1;
    }

    private void assignTargetBays(List<Integer> idxs, float centerX, float centerY, float bayCenterY, boolean isDatalink, int overflow) {
        int m = idxs.size();
        if (m == 0) return;
        if (m == 1) {
            int i0 = idxs.get(0);
            targetX[i0] = centerX;
            targetY[i0] = bayCenterY;
        } else if (m == 2) {
            int i0 = idxs.get(0);
            int i1 = idxs.get(1);
            if (!profile.horizontalChassis() && !isDatalink) {
                boolean p0Bat = isBatteryPiece(pieces.get(i0));
                boolean p1Bat = isBatteryPiece(pieces.get(i1));
                if (p0Bat != p1Bat) {
                    int batIdx = p0Bat ? i0 : i1;
                    int otherIdx = p0Bat ? i1 : i0;
                    targetX[otherIdx] = CHASSIS_OFF_X + 35 * 2;
                    targetY[otherIdx] = CHASSIS_OFF_Y + 18 * 2;
                    targetX[batIdx] = CHASSIS_OFF_X + 48 * 2;
                    targetY[batIdx] = CHASSIS_OFF_Y + 35 * 2;
                } else {
                    targetX[i0] = CHASSIS_OFF_X + 35 * 2;
                    targetY[i0] = CHASSIS_OFF_Y + 18 * 2;
                    targetX[i1] = CHASSIS_OFF_X + 61 * 2;
                    targetY[i1] = CHASSIS_OFF_Y + 18 * 2;
                }
            } else {
                targetX[i0] = centerX - 28;
                targetY[i0] = bayCenterY;
                targetX[i1] = centerX + 28;
                targetY[i1] = bayCenterY;
            }
        } else if (m == 3) {
            int i0 = idxs.get(0);
            int i1 = idxs.get(1);
            int i2 = idxs.get(2);
            if (profile.horizontalChassis() || isDatalink) {
                float stepX = (profile.type() == AssemblyMinigameType.ORDNANCE) ? 32.0f : (isDatalink ? 38.0f : 42.0f);
                targetX[i0] = centerX - stepX;
                targetY[i0] = bayCenterY;
                targetX[i1] = centerX;
                targetY[i1] = bayCenterY;
                targetX[i2] = centerX + stepX;
                targetY[i2] = bayCenterY;
            } else {
                targetX[i0] = CHASSIS_OFF_X + 35 * 2;
                targetY[i0] = CHASSIS_OFF_Y + 18 * 2;
                targetX[i1] = CHASSIS_OFF_X + 61 * 2;
                targetY[i1] = CHASSIS_OFF_Y + 18 * 2;
                targetX[i2] = CHASSIS_OFF_X + 48 * 2;
                targetY[i2] = CHASSIS_OFF_Y + 35 * 2;
            }
        } else {
            int cols = (m <= 4) ? 2 : (m <= 6 ? 3 : 4);
            int rows = (m + cols - 1) / cols;
            float colStep = (m == 5) ? 42.0f : ((cols == 2) ? 44.0f : (cols == 3 ? 38.0f : 32.0f));
            float rowStep = (m == 5) ? 38.0f : ((rows <= 2) ? (isDatalink ? 30.0f : 32.0f) : 29.0f);
            float gridCenterY = (overflow > 0 && overflow <= 4) ? (centerY - 10.0f) : bayCenterY;
            for (int k = 0; k < m; k++) {
                int idx = idxs.get(k);
                int r = k / cols;
                int c = k % cols;
                int itemsInRow = Math.min(cols, m - r * cols);
                float rowStartX = centerX - ((itemsInRow - 1) * colStep) * 0.5f;
                float startY = gridCenterY - ((rows - 1) * rowStep) * 0.5f;
                targetX[idx] = rowStartX + c * colStep;
                targetY[idx] = startY + r * rowStep;
            }
        }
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
        rotorStreamTimer = 0.0f;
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
        float cx = WORK_X + WORK_W * 0.5f;
        float sy = WORK_Y + 56.0f;
        for (int i = 0; i < SYNC_SWITCH_COUNT; i++) {
            syncSwitchX[i] = cx + (i - 1) * 36.0f;
            syncSwitchY[i] = sy;
            syncSwitchPressed[i] = false;
        }
        nextSyncSwitch = 0;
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
            nodeFluxed[i] = false;
            nodeSoldered[i] = false;
            nodeSolderAnim[i] = 0.0f;

            int j = SOLDER_NODES_PER_TRACE + i;
            nodeX[j] = PCB_OFF_X + traceBPx[i][0] * 2;
            nodeY[j] = PCB_OFF_Y + traceBPx[i][1] * 2;
            nodeFluxed[j] = false;
            nodeSoldered[j] = false;
            nodeSolderAnim[j] = 0.0f;
        }
        Arrays.fill(pulseActive, false);
        pulseCursor = 0;
        ironSmokeTimer = 0.0f;
        ironTipInsideWork = false;
        ironTipX = -1.0f;
        ironTipY = -1.0f;
        activeSolderTool = SolderTool.FLUX;
        solderingDrag = false;
        lastSolderMouseX = -1.0f;
        lastSolderMouseY = -1.0f;
        needFluxFeedbackTimer = 0.0f;
        drySizzleCooldown = 0.0f;
    }

    private void initCalibrationState() {
        calibrationsDone = 0;
        perfectHits = 0;
        calibrationMisses = 0;
        stabilityPips = MAX_STABILITY_PIPS;
        calibrationCombo = 0;
        roundResetCounter = 0;
        if (!customCalibrationSeed) {
            calibrationSeed = System.nanoTime() ^ ((long) blueprintId.hashCode() * 0x9E3779B97F4A7C15L);
        }
        setupCalibrationRound(0, Float.NaN);
        lastRating = CalibrationRating.NONE;
        feedbackTimer = 0.0f;
        cachedStabilityLabel = null;
    }

    public void setCalibrationSeed(long seed) {
        this.calibrationSeed = seed;
        this.customCalibrationSeed = true;
        this.roundResetCounter = 0;
        float prev = Float.NaN;
        for (int r = 0; r <= calibrationsDone; r++) {
            prev = computeSeededTargetCenter(r, prev);
        }
        this.targetCenter = prev;
        this.cursorSpeed = getCalibrationSpeedForIndex(calibrationsDone);
        resetCalibrationCursorForRound(calibrationsDone);
        if (this.mechanic != null && this.mechanicContext != null) {
            this.mechanic.onSeedChanged(seed, this.mechanicContext);
        }
    }

    private void setupCalibrationRound(int round, float prevCenter) {
        targetCenter = computeSeededTargetCenter(round, prevCenter);
        cursorSpeed = getCalibrationSpeedForIndex(round);
        resetCalibrationCursorForRound(round);
    }

    private float computeSeededTargetCenter(int round, float prevCenter) {
        float span = TARGET_CENTER_MAX - TARGET_CENTER_MIN;
        float candidate = TARGET_CENTER_MIN + hashFloat01(calibrationSeed, 100 + round * 17) * span;
        if (!Float.isNaN(prevCenter)) {
            for (int attempt = 1; attempt <= 4 && Math.abs(candidate - prevCenter) < TARGET_CENTER_MIN_SEP; attempt++) {
                candidate = TARGET_CENTER_MIN + hashFloat01(calibrationSeed, 100 + round * 17 + attempt) * span;
            }
            if (Math.abs(candidate - prevCenter) < TARGET_CENTER_MIN_SEP) {
                float pushed = (prevCenter >= 0.50f) ? (prevCenter - TARGET_CENTER_MIN_SEP) : (prevCenter + TARGET_CENTER_MIN_SEP);
                candidate = clamp(pushed, TARGET_CENTER_MIN, TARGET_CENTER_MAX);
            }
        }
        return clamp(candidate, TARGET_CENTER_MIN, TARGET_CENTER_MAX);
    }

    private void resetCalibrationCursorForRound(int round) {
        int salt = 300 + round * 31 + roundResetCounter * 97;
        calibrationWaveOffset = hashFloat01(calibrationSeed, salt) * (float) (Math.PI * 2.0);
        calibrationPhase = 0.0f;
        float jitter = hashFloat01(calibrationSeed, salt + 1) * 0.10f;
        boolean startLeft = ((roundResetCounter & 1) == 0) ? (targetCenter >= 0.50f) : (targetCenter < 0.50f);
        if (startLeft) {
            cursorPos = 0.06f + jitter;
            cursorDir = 1.0f;
        } else {
            cursorPos = 0.94f - jitter;
            cursorDir = -1.0f;
        }
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static float hashFloat01(long seed, int salt) {
        long h = mix64(seed + (long) salt * 0x9E3779B97F4A7C15L);
        return ((h >>> 40) & 0xFFFFFFL) / (float) (1 << 24);
    }

    private static float getCalibrationSpeedForIndex(int index) {
        if (index < CALIBRATE_SPEED_MULTS.length) {
            return BASE_CALIBRATE_SPEED * CALIBRATE_SPEED_MULTS[Math.max(0, index)];
        }
        return BASE_CALIBRATE_SPEED * (1.42f + 0.15f * (index - 2));
    }

    private void triggerShake(float intensityPx) {
        this.shake.trigger(intensityPx, SHAKE_DURATION);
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
        if (phaseCardTimer > 0.0f) {
            phaseCardTimer = Math.max(0.0f, phaseCardTimer - dt);
        }
        float targetStepProgress = switch (step) {
            case ASSEMBLE -> 0.0f;
            case SOLDER -> 1.0f;
            case CALIBRATE -> 2.0f;
            case COMPLETE -> 3.0f;
        };
        if (stepperProgress < targetStepProgress) {
            stepperProgress = Math.min(targetStepProgress, stepperProgress + dt * STEPPER_FILL_SPEED);
        } else if (stepperProgress > targetStepProgress) {
            stepperProgress = Math.max(targetStepProgress, stepperProgress - dt * STEPPER_FILL_SPEED);
        }
        for (int i = 0; i < stepperFlashTimer.length; i++) {
            if (stepperFlashTimer[i] > 0.0f) {
                stepperFlashTimer[i] = Math.max(0.0f, stepperFlashTimer[i] - dt);
            }
        }
        shake.update(dt);
        fx.update(dt);

        if (step == Step.ASSEMBLE) {
            int n = partSnapped.length;
            for (int i = 0; i < n; i++) {
                if (partSnapped[i] && partSnapAnim[i] < 1.0f) {
                    partSnapAnim[i] = Math.min(1.0f, partSnapAnim[i] + dt / PART_SNAP_DURATION);
                }
                if (!partSnapped[i] && partReturnAnim[i] < 1.0f) {
                    partReturnAnim[i] = Math.min(1.0f, partReturnAnim[i] + dt / PART_RETURN_DURATION);
                }
                if (partErrorFlash[i] > 0.0f) {
                    partErrorFlash[i] = Math.max(0.0f, partErrorFlash[i] - dt);
                }
            }
        } else if (step == Step.SOLDER) {
            if (mechanic != null && mechanic.handlesStep(Step.SOLDER)) {
                mechanic.update(Step.SOLDER, dt, mechanicContext);
                if (mechanic.isStepComplete(Step.SOLDER)) {
                    transitionToStep(Step.CALIBRATE);
                }
                return;
            }
            if (needFluxFeedbackTimer > 0.0f) {
                needFluxFeedbackTimer = Math.max(0.0f, needFluxFeedbackTimer - dt);
            }
            if (drySizzleCooldown > 0.0f) {
                drySizzleCooldown = Math.max(0.0f, drySizzleCooldown - dt);
            }
            if (profile.type() == AssemblyMinigameType.DRONE) {
                updateDroneRotors(dt);
            } else if (profile.type() != AssemblyMinigameType.DATALINK) {
                updateSolderAnimations(dt);
            }
        } else if (step == Step.CALIBRATE) {
            if (mechanic != null && mechanic.handlesStep(Step.CALIBRATE)) {
                mechanic.update(Step.CALIBRATE, dt, mechanicContext);
                if (mechanic.isStepComplete(Step.CALIBRATE)) {
                    completeFromMechanic();
                }
                return;
            }
            calibrationPhase += dt;
            float waveMod = 1.0f + SPEED_WAVE_AMPLITUDE * (float) Math.sin(calibrationPhase * SPEED_WAVE_FREQ + calibrationWaveOffset);
            cursorPos += cursorDir * (cursorSpeed * waveMod) * dt;
            if (cursorPos >= 1.0f) {
                cursorPos = 1.0f;
                cursorDir = -1.0f;
            } else if (cursorPos <= 0.0f) {
                cursorPos = 0.0f;
                cursorDir = 1.0f;
            }
        } else if (step == Step.COMPLETE) {
            completeTimer += dt;
            if (fullRevealMode) {
                if (completeTimer >= 0.90f && !revealStampTriggered) {
                    revealStampTriggered = true;
                    int rank = getRank();
                    shake.trigger(4.0f, 0.30f);
                    sound.playRankStamp(rank);
                    fx.burst(
                            WORK_X + WORK_W - 44.0f,
                            WORK_Y + 34.0f,
                            32,
                            30.0f, 92.0f,
                            0.55f, 3.0f, 1.0f,
                            getRankAccentColor(rank), 0xFFFFFFFF,
                            GuiFx.Shape.CROSS, 0.90f, 110.0f
                    );
                }
                if (completeTimer >= 1.20f && completeTimer <= 1.90f) {
                    int tickStep = (int) ((completeTimer - 1.20f) / 0.065f);
                    if (tickStep > lastCountTickStep && tickStep <= 10) {
                        lastCountTickStep = tickStep;
                        sound.playCountTick(0.85f + tickStep * 0.06f);
                    }
                }
                if (completeTimer >= REVEAL_DURATION_SECONDS) {
                    finishAndInvokeCallback();
                }
            } else if (completeTimer >= COMPLETE_BANNER_SECONDS) {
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
            if (!fullRevealMode || completeTimer >= REVEAL_SKIP_THRESHOLD_SECONDS) {
                finishAndInvokeCallback();
            }
            return true;
        }

        if (step == Step.ASSEMBLE) {
            return handleAssembleClick(lx, ly);
        } else if (step == Step.SOLDER) {
            if (mechanic != null && mechanic.handlesStep(Step.SOLDER)) {
                boolean res = mechanic.mouseClicked(Step.SOLDER, lx, ly, button, mechanicContext);
                if (mechanic.isStepComplete(Step.SOLDER)) {
                    transitionToStep(Step.CALIBRATE);
                }
                return res;
            }
            if (profile.type() == AssemblyMinigameType.DRONE) {
                return handleDroneRotorClick(lx, ly);
            } else if (profile.type() == AssemblyMinigameType.DATALINK) {
                return handleDatalinkWireClick(lx, ly);
            } else if (isInsideToolButton(lx, ly, FLUX_BTN_Y)) {
                selectSolderTool(SolderTool.FLUX);
            } else if (isInsideToolButton(lx, ly, IRON_BTN_Y)) {
                selectSolderTool(SolderTool.IRON);
            } else if (isInsideWorkArea(lx, ly)) {
                solderingDrag = true;
                lastSolderMouseX = lx;
                lastSolderMouseY = ly;
                trySolderAt(lx, ly);
            }
            return true;
        } else if (step == Step.CALIBRATE) {
            if (mechanic != null && mechanic.handlesStep(Step.CALIBRATE)) {
                boolean res = mechanic.mouseClicked(Step.CALIBRATE, lx, ly, button, mechanicContext);
                if (mechanic.isStepComplete(Step.CALIBRATE)) {
                    completeFromMechanic();
                }
                return res;
            }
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
            if (mechanic != null && mechanic.handlesStep(Step.SOLDER)) {
                boolean res = mechanic.mouseDragged(Step.SOLDER, lx, ly, button, mechanicContext);
                if (mechanic.isStepComplete(Step.SOLDER)) {
                    transitionToStep(Step.CALIBRATE);
                }
                return res;
            }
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
        } else if (step == Step.CALIBRATE && mechanic != null && mechanic.handlesStep(Step.CALIBRATE)) {
            boolean res = mechanic.mouseDragged(Step.CALIBRATE, lx, ly, button, mechanicContext);
            if (mechanic.isStepComplete(Step.CALIBRATE)) {
                completeFromMechanic();
            }
            return res;
        }
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active) return false;
        if (step == Step.ASSEMBLE && draggingPart >= 0) {
            int idx = draggingPart;
            if (!checkMagneticSnap(idx)) {
                partReturnFromX[idx] = partX[idx];
                partReturnFromY[idx] = partY[idx];
                partReturnAnim[idx] = 0.0f;
                partErrorFlash[idx] = PART_RETURN_DURATION;
                partX[idx] = partOriginX[idx];
                partY[idx] = partOriginY[idx];
            }
            draggingPart = -1;
            return true;
        }
        if (step == Step.SOLDER) {
            if (mechanic != null && mechanic.handlesStep(Step.SOLDER)) {
                float lx = (float) (mouseX - getModalX(screenW));
                float ly = (float) (mouseY - getModalY(screenH));
                boolean res = mechanic.mouseReleased(Step.SOLDER, lx, ly, button, mechanicContext);
                if (mechanic.isStepComplete(Step.SOLDER)) {
                    transitionToStep(Step.CALIBRATE);
                }
                return res;
            }
            solderingDrag = false;
            activeRotorIndex = -1;
            if (profile.type() == AssemblyMinigameType.DATALINK && draggingWire >= 0) {
                float lx = (float) (mouseX - getModalX(screenW));
                float ly = (float) (mouseY - getModalY(screenH));
                if (!checkWireSnap(draggingWire, lx, ly)) {
                    float fxX = clamp(lx, WORK_X + 8.0f, WORK_X + WORK_W - 8.0f);
                    float fxY = clamp(ly, WORK_Y + 8.0f, WORK_Y + WORK_H - 8.0f);
                    fx.burst(fxX, fxY, 6, 18.0f, 48.0f, 0.26f, 2.2f, 1.0f,
                            VisionGuiTheme.ACCENT_DANGER, 0xFFFF7766, GuiFx.Shape.PIXEL, 0.90f, 85.0f);
                    shake.trigger(1.2f, 0.16f);
                }
                draggingWire = -1;
            }
            return true;
        }
        if (step == Step.CALIBRATE && mechanic != null && mechanic.handlesStep(Step.CALIBRATE)) {
            float lx = (float) (mouseX - getModalX(screenW));
            float ly = (float) (mouseY - getModalY(screenH));
            boolean res = mechanic.mouseReleased(Step.CALIBRATE, lx, ly, button, mechanicContext);
            if (mechanic.isStepComplete(Step.CALIBRATE)) {
                completeFromMechanic();
            }
            return res;
        }
        return true;
    }

    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!active) return false;
        if (keyCode == KEY_ESCAPE) {
            cancel();
            return true;
        }
        if ((step == Step.SOLDER || step == Step.CALIBRATE) && mechanic != null && mechanic.handlesStep(step)) {
            boolean handled = mechanic.keyPressed(step, keyCode, scanCode, modifiers, mechanicContext);
            if (mechanic.isStepComplete(step)) {
                if (step == Step.SOLDER) {
                    transitionToStep(Step.CALIBRATE);
                } else {
                    completeFromMechanic();
                }
            }
            if (handled) {
                return true;
            }
        }
        if (keyCode == KEY_SPACE) {
            if (step == Step.CALIBRATE) {
                triggerCalibration();
                return true;
            }
            if (step == Step.COMPLETE) {
                if (!fullRevealMode || completeTimer >= REVEAL_SKIP_THRESHOLD_SECONDS) {
                    finishAndInvokeCallback();
                }
                return true;
            }
        }
        return true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (!active) return false;
        if ((step == Step.SOLDER || step == Step.CALIBRATE) && mechanic != null && mechanic.handlesStep(step)) {
            boolean handled = mechanic.keyReleased(step, keyCode, scanCode, modifiers, mechanicContext);
            if (mechanic.isStepComplete(step)) {
                if (step == Step.SOLDER) {
                    transitionToStep(Step.CALIBRATE);
                } else {
                    completeFromMechanic();
                }
            }
            if (handled) {
                return true;
            }
        }
        return false;
    }

    // ─── Step 1 Logic ─────────────────────────────────────────────────────────

    private boolean handleAssembleClick(float lx, float ly) {
        float half = PART_SIZE * 0.5f + 2.0f;
        if (!chassisPlaced && chassisPieceIndex >= 0 && chassisPieceIndex < pieces.size()) {
            float rx = getRenderedPartX(chassisPieceIndex);
            float ry = getRenderedPartY(chassisPieceIndex);
            boolean hitOrigin = Math.abs(lx - partX[chassisPieceIndex]) <= half && Math.abs(ly - partY[chassisPieceIndex]) <= half;
            boolean hitRendered = Math.abs(lx - rx) <= half && Math.abs(ly - ry) <= half;
            if (hitOrigin || hitRendered) {
                if (partReturnAnim[chassisPieceIndex] < 1.0f) {
                    if (!hitOrigin) {
                        partX[chassisPieceIndex] = rx;
                        partY[chassisPieceIndex] = ry;
                    }
                    partReturnAnim[chassisPieceIndex] = 1.0f;
                }
                draggingPart = chassisPieceIndex;
                dragOffsetX = lx - partX[chassisPieceIndex];
                dragOffsetY = ly - partY[chassisPieceIndex];
            }
            return true;
        }
        for (int i = pieces.size() - 1; i >= 0; i--) {
            if (partSnapped[i]) continue;
            float rx = getRenderedPartX(i);
            float ry = getRenderedPartY(i);
            boolean hitOrigin = Math.abs(lx - partX[i]) <= half && Math.abs(ly - partY[i]) <= half;
            boolean hitRendered = Math.abs(lx - rx) <= half && Math.abs(ly - ry) <= half;
            if (hitOrigin || hitRendered) {
                if (partReturnAnim[i] < 1.0f) {
                    if (!hitOrigin) {
                        partX[i] = rx;
                        partY[i] = ry;
                    }
                    partReturnAnim[i] = 1.0f;
                }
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
        double snapDist = (idx == chassisPieceIndex) ? CHASSIS_SNAP_RADIUS : SNAP_RADIUS;
        if (Math.hypot(dx, dy) <= snapDist) {
            partX[idx] = targetX[idx];
            partY[idx] = targetY[idx];
            partSnapped[idx] = true;
            partSnapAnim[idx] = 0.0f;
            partReturnAnim[idx] = 1.0f;
            partErrorFlash[idx] = 0.0f;
            draggingPart = -1;
            if (idx == chassisPieceIndex) {
                chassisPlaced = true;
                shake.trigger(2.0f, 0.25f);
                fx.ring(targetX[idx], targetY[idx], 6.0f, 44.0f, 0.35f, profile.accentColor());
                spawnSparks(targetX[idx], targetY[idx], 12, profile.accentColor());
                sound.playChassisClank();
            } else {
                int placed = getSnappedCount() - (chassisPieceIndex >= 0 && partSnapped[chassisPieceIndex] ? 1 : 0);
                triggerShake(1.5f);
                spawnSparks(targetX[idx], targetY[idx], 8, profile.accentColor());
                sound.playSnap(placed);
            }
            if (getSnappedCount() >= pieces.size()) {
                transitionToStep(Step.SOLDER);
            }
            return true;
        }
        return false;
    }

    private void transitionToStep(Step nextStep) {
        Step prev = this.step;
        this.step = nextStep;
        this.sound.playStepTransition();
        if (prev == Step.ASSEMBLE && nextStep == Step.SOLDER) {
            stepperFlashTimer[0] = STEPPER_FLASH_DURATION;
            phaseCardTimer = PHASE_CARD_DURATION;
            String overrideKey = (mechanic != null) ? mechanic.getPhaseCardKey(Step.SOLDER) : null;
            String overrideFallback = (mechanic != null) ? mechanic.getPhaseCardFallback(Step.SOLDER) : null;
            String key = (overrideKey != null) ? overrideKey : switch (profile.type()) {
                case DRONE -> "gui.vision_goggles.minigame.phase.rotors";
                case DATALINK -> "gui.vision_goggles.minigame.phase.connect";
                case ORDNANCE -> "gui.vision_goggles.minigame.ordnance.phase.dose";
                case CAMERA -> "gui.vision_goggles.minigame.camera.phase.ptz";
                case ANTENNA -> "gui.vision_goggles.minigame.antenna.phase.dish";
                default -> "gui.vision_goggles.minigame.phase.solder";
            };
            String fallback = (overrideFallback != null) ? overrideFallback : switch (profile.type()) {
                case DRONE -> "PHASE 2 · ROTORS";
                case DATALINK -> "PHASE 2 · CONNECT";
                case ORDNANCE -> "PHASE 2 · DOSE";
                case CAMERA -> "PHASE 2 · PTZ";
                case ANTENNA -> "PHASE 2 · ANTENNA";
                default -> "PHASE 2 · SOLDER";
            };
            cachedPhaseCardText = safeTranslate(key, fallback);
        } else if (prev == Step.SOLDER && nextStep == Step.CALIBRATE) {
            stepperFlashTimer[1] = STEPPER_FLASH_DURATION;
            phaseCardTimer = PHASE_CARD_DURATION;
            String overrideKey = (mechanic != null) ? mechanic.getPhaseCardKey(Step.CALIBRATE) : null;
            String overrideFallback = (mechanic != null) ? mechanic.getPhaseCardFallback(Step.CALIBRATE) : null;
            String key = (overrideKey != null) ? overrideKey : switch (profile.type()) {
                case DRONE -> "gui.vision_goggles.minigame.phase.telemetry";
                case DATALINK, ANTENNA -> "gui.vision_goggles.minigame.phase.frequency";
                case ORDNANCE -> "gui.vision_goggles.minigame.ordnance.phase.fuse";
                default -> "gui.vision_goggles.minigame.phase.calibrate";
            };
            String fallback = (overrideFallback != null) ? overrideFallback : switch (profile.type()) {
                case DRONE -> "PHASE 3 · TELEMETRY";
                case DATALINK, ANTENNA -> "PHASE 3 · FREQUENCY";
                case ORDNANCE -> "PHASE 3 · FUZE";
                default -> "PHASE 3 · CALIBRATE";
            };
            cachedPhaseCardText = safeTranslate(key, fallback);
        }
    }

    private void completeFromMechanic() {
        step = Step.COMPLETE;
        stepperFlashTimer[2] = STEPPER_FLASH_DURATION;
        assemblyDurationSeconds = elapsedSeconds;
        completeTimer = 0.0f;
        revealStampTriggered = false;
        lastCountTickStep = -1;
        sound.playComplete();
        sound.playRevealSting();
        int rank = getRank();
        fx.flash(0.60f, 0.25f, 0x00FFFFFF);
        shake.trigger(3.0f, 0.28f);
        fx.ring(WORK_X + WORK_W * 0.5f, WORK_Y + WORK_H * 0.5f, 6.0f, 62.0f, 0.45f, getRankAccentColor(rank));
        spawnSparks(WORK_X + WORK_W * 0.5f, WORK_Y + WORK_H * 0.5f, 16, getRankAccentColor(rank));
    }

    // ─── Step 2 Logic (Flux + Soldering Iron) ─────────────────────────────────

    public void selectSolderTool(SolderTool tool) {
        if (tool == null) return;
        this.activeSolderTool = tool;
        this.solderingDrag = false;
        if (tool == SolderTool.FLUX) {
            this.needFluxFeedbackTimer = 0.0f;
        }
    }

    private static boolean isInsideToolButton(float lx, float ly, int btnY) {
        return lx >= TOOL_BTN_X && lx <= TOOL_BTN_X + TOOL_BTN_W
                && ly >= btnY && ly <= btnY + TOOL_BTN_H;
    }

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
        if (activeSolderTool == SolderTool.FLUX) {
            return tryApplyFluxAt(lx, ly);
        }
        boolean any = false;
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            if (nodeSoldered[i]) continue;
            double d = Math.hypot(lx - nodeX[i], ly - nodeY[i]);
            if (d > SOLDER_HIT_RADIUS) continue;
            if (!nodeFluxed[i]) {
                needFluxFeedbackTimer = 1.25f;
                if (drySizzleCooldown <= 0.0f) {
                    drySizzleCooldown = 0.22f;
                    fx.burst(nodeX[i], nodeY[i], 6, 20.0f, 54.0f, 0.30f, 2.5f, 1.0f,
                            VisionGuiTheme.ACCENT_DANGER, 0xFFFF8844, GuiFx.Shape.PIXEL, 0.90f, 85.0f);
                    shake.trigger(1.5f, 0.18f);
                    sound.playDrySolder();
                    sound.playSolderSizzle();
                    fx.floatText(clamp(nodeX[i], WORK_X + 34.0f, WORK_X + WORK_W - 34.0f), nodeY[i] - 10.0f,
                            safeTranslate("gui.vision_goggles.minigame.missing_flux", "¡Falta flux!"),
                            VisionGuiTheme.ACCENT_DANGER, 0.75f);
                }
                continue;
            }
            if (!isSolderNodeUnlockable(i)) continue;
            nodeSoldered[i] = true;
            nodeSolderAnim[i] = 0.0f;
            needFluxFeedbackTimer = 0.0f;
            any = true;
            int trace = i / SOLDER_NODES_PER_TRACE;
            int posInTrace = i % SOLDER_NODES_PER_TRACE;
            if (posInTrace > 0 && nodeSoldered[i - 1]) {
                if (posInTrace == SOLDER_NODES_PER_TRACE - 1) {
                    spawnCurrentPulse(trace, 0, SOLDER_NODES_PER_TRACE - 2);
                } else {
                    spawnCurrentPulse(trace, posInTrace - 1, posInTrace - 1);
                }
            }
            int count = getSolderedCount();
            spawnSparks(nodeX[i], nodeY[i], 5, (count % 2 == 0) ? 0xFFFFD84D : 0xFFFFE87A);
            sound.playSolder(count, SOLDER_TOTAL_NODES);
            if (count >= SOLDER_TOTAL_NODES) {
                solderingDrag = false;
                transitionToStep(Step.CALIBRATE);
                return true;
            }
        }
        return any;
    }

    private boolean tryApplyFluxAt(float lx, float ly) {
        boolean any = false;
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            if (nodeFluxed[i] || nodeSoldered[i]) continue;
            double d = Math.hypot(lx - nodeX[i], ly - nodeY[i]);
            if (d <= SOLDER_HIT_RADIUS) {
                nodeFluxed[i] = true;
                needFluxFeedbackTimer = 0.0f;
                any = true;
                int fluxCount = getFluxedCount();
                spawnSparks(nodeX[i], nodeY[i], 4, (fluxCount % 2 == 0) ? 0xFFFFB833 : VisionGuiTheme.ACCENT_WARN);
                sound.playFlux(fluxCount, SOLDER_TOTAL_NODES);
                if (fluxCount >= SOLDER_TOTAL_NODES) {
                    activeSolderTool = SolderTool.IRON;
                    solderingDrag = false;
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
        if (activeSolderTool == SolderTool.FLUX) {
            for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
                if (!nodeFluxed[i] && !nodeSoldered[i]) return i;
            }
        }
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            if (!nodeSoldered[i]) return i;
        }
        return -1;
    }

    private void spawnCurrentPulse(int trace, int startSeg, int endSeg) {
        if (trace < 0 || trace > 1 || startSeg < 0 || endSeg < startSeg || endSeg >= SOLDER_NODES_PER_TRACE - 1) return;
        int slot = pulseCursor;
        pulseCursor = (pulseCursor + 1) % MAX_CURRENT_PULSES;
        pulseActive[slot] = true;
        pulseTrace[slot] = trace;
        pulseStartSeg[slot] = startSeg;
        pulseEndSeg[slot] = endSeg;
        pulseDistPx[slot] = 0.0f;
    }

    private float computeOrthoSegmentLength(int nodeA, int nodeB) {
        return Math.abs(nodeX[nodeB] - nodeX[nodeA]) + Math.abs(nodeY[nodeB] - nodeY[nodeA]);
    }

    private void updateSolderAnimations(float dt) {
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            if (nodeSoldered[i] && nodeSolderAnim[i] < 1.0f) {
                nodeSolderAnim[i] = Math.min(1.0f, nodeSolderAnim[i] + dt / SOLDER_ANIM_DURATION);
            }
        }
        for (int p = 0; p < MAX_CURRENT_PULSES; p++) {
            if (!pulseActive[p]) continue;
            pulseDistPx[p] += CURRENT_PULSE_SPEED * dt;
            int base = pulseTrace[p] * SOLDER_NODES_PER_TRACE;
            float totalLen = 0.0f;
            for (int seg = pulseStartSeg[p]; seg <= pulseEndSeg[p]; seg++) {
                totalLen += computeOrthoSegmentLength(base + seg, base + seg + 1);
            }
            if (pulseDistPx[p] >= totalLen) {
                pulseActive[p] = false;
            }
        }
        int fxLevel = fx.getFxLevel();
        if (activeSolderTool == SolderTool.IRON && fxLevel > 0) {
            float sx = -1.0f;
            float sy = -1.0f;
            if (solderingDrag && lastSolderMouseX >= 0.0f && lastSolderMouseY >= 0.0f) {
                sx = lastSolderMouseX;
                sy = lastSolderMouseY;
            } else if (ironTipInsideWork && ironTipX >= 0.0f && ironTipY >= 0.0f) {
                sx = ironTipX;
                sy = ironTipY;
            }
            if (sx >= 0.0f) {
                ironSmokeTimer -= dt;
                if (ironSmokeTimer <= 0.0f) {
                    float interval = solderingDrag ? 0.045f : 0.11f;
                    if (fxLevel == 1) interval *= 2.0f;
                    ironSmokeTimer = interval;
                    float swayVx = (float) Math.sin(elapsedSeconds * 9.5f) * 9.0f;
                    fx.stream(sx, sy - 2.0f, swayVx, -16.0f, 0.55f, 2.0f, 3.2f,
                            0x88C8CED6, 0x0078808A, GuiFx.Shape.PIXEL, 0.96f, -6.0f);
                }
            }
        }
    }

    private int getNextRecommendedPartIndex() {
        if (!chassisPlaced && chassisPieceIndex >= 0 && chassisPieceIndex < pieces.size()) {
            return chassisPieceIndex;
        }
        for (int i = 0; i < partSnapped.length; i++) {
            if (i == chassisPieceIndex) continue;
            if (!partSnapped[i]) return i;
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
                rotorStreamTimer = 0.0f;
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
                int fxLevel = fx.getFxLevel();
                if (fxLevel > 0) {
                    rotorStreamTimer -= dt;
                    if (rotorStreamTimer <= 0.0f) {
                        rotorStreamTimer = (fxLevel == 1) ? 0.09f : 0.045f;
                        float ang = rotorAngle[i];
                        float cos = (float) Math.cos(ang);
                        float sin = (float) Math.sin(ang);
                        float edgeX = rotorX[i] + cos * 12.0f;
                        float edgeY = rotorY[i] + sin * 12.0f;
                        float streamSpeed = 22.0f + rotorRpm[i] * 28.0f;
                        float vx = (-sin * 0.72f + cos * 0.68f) * streamSpeed;
                        float vy = (cos * 0.72f + sin * 0.68f) * streamSpeed;
                        fx.stream(edgeX, edgeY, vx, vy, 0.24f, 2.0f, 0.8f,
                                0xCC38E4FF, 0x00A8ECFF, GuiFx.Shape.TRAIL, 0.92f, 0.0f);
                    }
                }
                if (rotorRpm[i] >= ROTOR_LOCK_THRESHOLD) {
                    rotorRpm[i] = 1.0f;
                    rotorBalanced[i] = true;
                    activeRotorIndex = -1;
                    rotorStreamTimer = 0.0f;
                    int done = getBalancedRotorCount();
                    shake.trigger(1.6f, 0.22f);
                    fx.burst(rotorX[i], rotorY[i], 10, 24.0f, 62.0f, 0.38f, 2.5f, 1.0f,
                            VisionGuiTheme.ACCENT_OK, 0xFF38E4FF, GuiFx.Shape.PIXEL, 0.91f, 80.0f);
                    fx.ring(rotorX[i], rotorY[i], 4.0f, 22.0f, 0.30f, VisionGuiTheme.ACCENT_OK);
                    String lockText = (done >= ROTOR_COUNT)
                            ? "4/4"
                            : safeTranslate("gui.vision_goggles.minigame.rpm_ok", "RPM OK!");
                    fx.floatText(clamp(rotorX[i], WORK_X + 30.0f, WORK_X + WORK_W - 30.0f), rotorY[i] - 12.0f,
                            lockText, (done >= ROTOR_COUNT) ? 0xFF38E4FF : VisionGuiTheme.ACCENT_OK, 0.75f);
                    sound.playSolder(done, ROTOR_COUNT);
                    if (done >= ROTOR_COUNT) {
                        transitionToStep(Step.CALIBRATE);
                        return;
                    }
                }
            } else if (rotorRpm[i] > 0.0f) {
                rotorRpm[i] = Math.max(0.0f, rotorRpm[i] - dt * ROTOR_DECAY_RATE);
            }
        }
    }

    // ─── Step 2 (DATALINK): 3-Line Colored Bus Wiring + 3 SYNC Switches ───────

    private boolean handleDatalinkWireClick(float lx, float ly) {
        if (isDatalinkSyncPhase()) {
            for (int i = 0; i < SYNC_SWITCH_COUNT; i++) {
                if (Math.abs(lx - syncSwitchX[i]) <= 14.0f && Math.abs(ly - syncSwitchY[i]) <= 11.0f) {
                    if (i == nextSyncSwitch) {
                        syncSwitchPressed[i] = true;
                        nextSyncSwitch++;
                        boolean allLocked = (nextSyncSwitch >= SYNC_SWITCH_COUNT);
                        shake.trigger(allLocked ? 1.8f : 1.2f, allLocked ? 0.24f : 0.18f);
                        fx.ring(syncSwitchX[i], syncSwitchY[i], 4.0f, allLocked ? 26.0f : 18.0f, 0.28f, 0xFF38E4FF);
                        spawnSparks(syncSwitchX[i], syncSwitchY[i], allLocked ? 10 : 7, 0xFF38E4FF);
                        String syncLabel;
                        if (allLocked) {
                            syncLabel = safeTranslate("gui.vision_goggles.minigame.sync_locked", "LOCKED!");
                        } else if (nextSyncSwitch == 1) {
                            syncLabel = "SYNC 1/3";
                        } else {
                            syncLabel = "2/3";
                        }
                        fx.floatText(clamp(syncSwitchX[i], WORK_X + 30.0f, WORK_X + WORK_W - 30.0f), WORK_Y + 24.0f,
                                syncLabel, allLocked ? VisionGuiTheme.ACCENT_OK : 0xFF38E4FF, 0.72f);
                        sound.playSolder(nextSyncSwitch, SYNC_SWITCH_COUNT);
                        if (allLocked) {
                            transitionToStep(Step.CALIBRATE);
                        }
                    } else if (!syncSwitchPressed[i]) {
                        Arrays.fill(syncSwitchPressed, false);
                        nextSyncSwitch = 0;
                        fx.flash(0.32f, 0.18f, VisionGuiTheme.ACCENT_DANGER & 0x00FFFFFF);
                        fx.burst(syncSwitchX[i], syncSwitchY[i], 6, 18.0f, 44.0f, 0.24f, 2.2f, 1.0f,
                                VisionGuiTheme.ACCENT_DANGER, 0xFFFF7766, GuiFx.Shape.PIXEL, 0.90f, 80.0f);
                        shake.trigger(1.5f, 0.18f);
                        sound.playCalibrateMiss();
                    }
                    return true;
                }
            }
            return true;
        }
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
            shake.trigger(1.4f, 0.20f);
            fx.burst(wireEndX[idx], wireEndY[idx], 10, 24.0f, 58.0f, 0.36f, 2.5f, 1.0f,
                    WIRE_COLORS[idx], 0xFFFFFFFF, GuiFx.Shape.PIXEL, 0.91f, 80.0f);
            fx.ring(wireEndX[idx], wireEndY[idx], 4.0f, 20.0f, 0.28f, WIRE_COLORS[idx]);
            fx.floatText(clamp(wireEndX[idx], WORK_X + 30.0f, WORK_X + WORK_W - 30.0f), wireEndY[idx] - 10.0f,
                    safeTranslate("gui.vision_goggles.minigame.bus_ok", "BUS OK"),
                    WIRE_COLORS[idx], 0.70f);
            sound.playSolder(done, WIRE_COUNT);
            return true;
        }
        return false;
    }

    // ─── Step 3 Logic ─────────────────────────────────────────────────────────

    public CalibrationRating triggerCalibration() {
        if (!active || step != Step.CALIBRATE) return CalibrationRating.NONE;
        float dist = Math.abs(cursorPos - targetCenter);
        float goodHalf = getCurrentGoodHalfWidth();
        if (dist <= PERFECT_HALF_WIDTH) {
            lastRating = CalibrationRating.PERFECT;
            onCalibrationSuccess(true);
        } else if (dist <= goodHalf) {
            lastRating = CalibrationRating.GOOD;
            onCalibrationSuccess(false);
        } else {
            lastRating = CalibrationRating.MISS;
            calibrationMisses++;
            calibrationCombo = 0;
            stabilityPips = Math.max(0, stabilityPips - 1);
            if (stabilityPips <= 0) {
                stabilityPips = MAX_STABILITY_PIPS;
                roundResetCounter++;
                resetCalibrationCursorForRound(calibrationsDone);
                feedbackTimer = 0.65f;
                shake.trigger(4.0f, 0.30f);
                fx.flash(0.45f, 0.22f, VisionGuiTheme.ACCENT_DANGER & 0x00FFFFFF);
                String unfocusText = safeTranslate("gui.vision_goggles.minigame.unfocused", "Unfocused!");
                fx.floatText(WORK_X + WORK_W * 0.5f + 1.0f, WORK_Y + 77.0f, unfocusText, 0xFF080A0E, 0.95f);
                fx.floatText(WORK_X + WORK_W * 0.5f, WORK_Y + 76.0f, unfocusText, 0xFFFF5A5A, 0.95f);
                sound.playCalibrateUnfocus();
            } else {
                feedbackTimer = 0.55f;
                triggerShake(1.5f);
                sound.playCalibrateMiss();
            }
        }
        return lastRating;
    }

    private void onCalibrationSuccess(boolean perfect) {
        int completedLensIndex = calibrationsDone;
        calibrationsDone++;
        calibrationCombo++;
        if (perfect) {
            perfectHits++;
            triggerShake(3.0f);
        } else {
            triggerShake(1.5f);
        }
        feedbackTimer = 0.65f;
        float sparkX = WORK_X + 18.0f + cursorPos * (WORK_W - 36.0f);
        float sparkY = WORK_Y + 94.0f;
        int fxCol = perfect ? VisionGuiTheme.ACCENT_WARN : VisionGuiTheme.ACCENT_OK;
        spawnSparks(sparkX, sparkY, perfect ? 14 : 8, fxCol);

        String floatLabel;
        if (perfect) {
            floatLabel = (calibrationCombo >= 2)
                    ? safeTranslate("gui.vision_goggles.minigame.combo_perfect", "PERFECT ×%s", calibrationCombo)
                    : safeTranslate("gui.vision_goggles.minigame.rating.perfect", "PERFECT!");
        } else {
            floatLabel = (calibrationCombo >= 2)
                    ? safeTranslate("gui.vision_goggles.minigame.combo_good", "GOOD ×%s", calibrationCombo)
                    : safeTranslate("gui.vision_goggles.minigame.rating.good", "GOOD!");
        }
        float ftX = clamp(sparkX, WORK_X + 34.0f, WORK_X + WORK_W - 34.0f);
        float ftY = sparkY - 12.0f;
        int floatCol = perfect ? 0xFFFFF066 : 0xFF66FF88;
        fx.floatText(ftX + 1.0f, ftY + 1.0f, floatLabel, 0xFF080A0E, 0.85f);
        fx.floatText(ftX, ftY, floatLabel, floatCol, 0.85f);
        sound.playCalibrateHit(perfect, calibrationCombo);

        int[][] lenses = profile.lensCentersPx();
        int lensIdx = Math.min(Math.max(0, completedLensIndex), lenses.length - 1);
        int opticsOffY = isTallFrontSprite() ? (OPTICS_OFF_Y - 6) : OPTICS_OFF_Y;
        float lensX = OPTICS_OFF_X + lenses[lensIdx][0] * 2.0f;
        float lensY = opticsOffY + lenses[lensIdx][1] * 2.0f;

        int required = profile.requiredCalibrations();
        if (calibrationsDone >= required) {
            step = Step.COMPLETE;
            stepperFlashTimer[2] = STEPPER_FLASH_DURATION;
            assemblyDurationSeconds = elapsedSeconds;
            completeTimer = 0.0f;
            revealStampTriggered = false;
            lastCountTickStep = -1;
            sound.playLensFocus();
            fx.ring(lensX, lensY, 4.0f, 34.0f, 0.42f, profile.lensGlowColor());
            sound.playComplete();
            sound.playRevealSting();
            int rank = getRank();
            fx.flash(0.60f, 0.25f, 0x00FFFFFF);
            shake.trigger(3.0f, 0.28f);
            fx.ring(WORK_X + WORK_W * 0.5f, WORK_Y + WORK_H * 0.5f, 6.0f, 62.0f, 0.45f, getRankAccentColor(rank));
            spawnSparks(WORK_X + WORK_W * 0.5f, WORK_Y + WORK_H * 0.5f, 16, getRankAccentColor(rank));
        } else {
            fx.ring(lensX, lensY, 3.0f, 20.0f, 0.30f, fxCol);
            setupCalibrationRound(calibrationsDone, targetCenter);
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
    public float getRenderedPartX(int idx) {
        if (idx < 0 || idx >= partX.length) return 0.0f;
        if (draggingPart == idx || partSnapped[idx] || partReturnAnim[idx] >= 1.0f) {
            return partX[idx];
        }
        float e = Ease.outElastic(partReturnAnim[idx]);
        return partReturnFromX[idx] + (partOriginX[idx] - partReturnFromX[idx]) * e;
    }
    public float getRenderedPartY(int idx) {
        if (idx < 0 || idx >= partY.length) return 0.0f;
        if (draggingPart == idx || partSnapped[idx] || partReturnAnim[idx] >= 1.0f) {
            return partY[idx];
        }
        float e = Ease.outElastic(partReturnAnim[idx]);
        return partReturnFromY[idx] + (partOriginY[idx] - partReturnFromY[idx]) * e;
    }
    public float getPartSnapAnim(int idx) {
        return (idx >= 0 && idx < partSnapAnim.length) ? partSnapAnim[idx] : 0.0f;
    }
    public float getPartReturnAnim(int idx) {
        return (idx >= 0 && idx < partReturnAnim.length) ? partReturnAnim[idx] : 1.0f;
    }
    public float getPartErrorFlash(int idx) {
        return (idx >= 0 && idx < partErrorFlash.length) ? partErrorFlash[idx] : 0.0f;
    }
    public float getTargetX(int idx) { return targetX[idx]; }
    public float getTargetY(int idx) { return targetY[idx]; }
    public boolean hasChassisFirst() { return chassisPieceIndex >= 0; }
    public boolean isChassisPlaced() { return chassisPlaced; }
    public int getChassisPieceIndex() { return chassisPieceIndex; }

    public int getFluxedCount() {
        int c = 0;
        for (boolean b : nodeFluxed) if (b) c++;
        return c;
    }

    public boolean isSolderNodeFluxed(int idx) {
        return idx >= 0 && idx < SOLDER_TOTAL_NODES && nodeFluxed[idx];
    }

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
    public float getNodeSolderAnim(int idx) {
        return (idx >= 0 && idx < SOLDER_TOTAL_NODES) ? nodeSolderAnim[idx] : 0.0f;
    }
    public int getActiveCurrentPulseCount() {
        int c = 0;
        for (int i = 0; i < MAX_CURRENT_PULSES; i++) {
            if (pulseActive[i]) c++;
        }
        return c;
    }
    public SolderTool getActiveSolderTool() { return activeSolderTool; }
    public boolean isNeedFluxWarningActive() { return needFluxFeedbackTimer > 0.0f; }
    public float getPhaseCardTimer() { return phaseCardTimer; }
    public boolean isPhaseCardActive() { return phaseCardTimer > 0.0f; }
    public float getStepperProgress() { return stepperProgress; }
    public float getStepperFlashTimer(int tabIndex) {
        return (tabIndex >= 0 && tabIndex < stepperFlashTimer.length) ? stepperFlashTimer[tabIndex] : 0.0f;
    }
    public ScreenShake getShake() { return shake; }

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
    public boolean isDatalinkSyncPhase() {
        return profile.type() == AssemblyMinigameType.DATALINK && getConnectedWireCount() >= WIRE_COUNT;
    }
    public int getSyncSwitchProgress() { return nextSyncSwitch; }
    public float getSyncSwitchX(int idx) { return syncSwitchX[idx]; }
    public float getSyncSwitchY(int idx) { return syncSwitchY[idx]; }

    public int getCalibrationsDone() { return calibrationsDone; }
    public int getPerfectHits() { return perfectHits; }
    public int getCalibrationMisses() { return calibrationMisses; }

    /**
     * Rank calculation:
     * 3 (S): all calibrations PERFECT and 0 misses
     * 2 (A): at least 1 PERFECT and at most 1 miss
     * 1 (B): at most 3 misses
     * 0 (C): otherwise
     */
    public int getRank() {
        if (mechanic != null) {
            if (mechanic.handlesStep(Step.CALIBRATE)) {
                return RankCalculator.compute(mechanic.getAccuracy(), mechanic.getMistakes());
            }
            int req = Math.max(1, profile.requiredCalibrations());
            double calAcc = Math.min(1.0, (double) perfectHits / (double) req);
            double combinedAcc = (mechanic.getAccuracy() + calAcc) * 0.5;
            return RankCalculator.compute(combinedAcc, mechanic.getMistakes() + calibrationMisses);
        }
        AssemblyMinigameType type = profile.type();
        if (type != AssemblyMinigameType.GOGGLES
                && type != AssemblyMinigameType.FLASHLIGHT
                && type != AssemblyMinigameType.DRONE
                && type != AssemblyMinigameType.DATALINK) {
            int req = Math.max(1, profile.requiredCalibrations());
            double accuracy = Math.min(1.0, (double) perfectHits / (double) req);
            return RankCalculator.compute(accuracy, calibrationMisses);
        }
        int req = profile.requiredCalibrations();
        if (perfectHits >= req && calibrationMisses == 0) {
            return ModificationStationBlockEntity.RANK_S;
        }
        if (perfectHits >= 1 && calibrationMisses <= 1) {
            return ModificationStationBlockEntity.RANK_A;
        }
        if (calibrationMisses <= 3) {
            return ModificationStationBlockEntity.RANK_B;
        }
        return ModificationStationBlockEntity.RANK_C;
    }

    public byte getRankByte() {
        return (byte) getRank();
    }

    public boolean isPerfectQuality() {
        int req = profile.requiredCalibrations();
        return perfectHits > 0 && perfectHits * 2 >= req && calibrationMisses == 0;
    }

    public GuiFx getFx() {
        return fx;
    }

    public float getCompleteTimer() {
        return completeTimer;
    }

    private static int getRankAccentColor(int rank) {
        return switch (rank) {
            case 3 -> 0xFFFFD84D; // S - Gold
            case 2 -> 0xFF38E4FF; // A - Cyan
            case 1 -> 0xFF55E67A; // B - Green
            default -> 0xFFB0BAC6; // C - Gray
        };
    }
    public float getCalibrationCursor() { return cursorPos; }
    public float getCalibrationSpeed() { return cursorSpeed; }
    public float getTargetZoneCenter() { return targetCenter; }
    public float getCalibrationTargetCenter() { return targetCenter; }
    public long getCalibrationSeed() { return calibrationSeed; }
    public int getStabilityPips() { return stabilityPips; }
    public int getCalibrationCombo() { return calibrationCombo; }
    public float getCurrentGoodHalfWidth() {
        float scale = (calibrationsDone <= 0) ? 1.0f : (calibrationsDone == 1 ? 0.9f : 0.8f);
        return GOOD_HALF_WIDTH * scale;
    }
    public CalibrationRating getLastRating() { return lastRating; }

    public void setCalibrationCursorForTest(float pos) {
        this.cursorPos = clamp(pos, 0.0f, 1.0f);
    }

    // ─── Rendering (Classic Minecraft 3D-Beveled Pixel-Art) ───────────────────

    public void render(GuiGraphics g, Font font, int mouseX, int mouseY, int screenW, int screenH) {
        if (!active) return;
        updateFromClock();
        if (!active) return;

        int mx = getModalX(screenW) + Math.round(shake.getOffsetX());
        int my = getModalY(screenH) + Math.round(shake.getOffsetY());

        g.pose().pushPose();
        g.pose().translate(0, 0, 350);

        // Subtle dark backdrop over container so the centered modal stands out
        g.fill(0, 0, screenW, screenH, 0x900A0C0F);

        // Outer authentic Minecraft 2px 3D-beveled tactical steel frame (matches modification_station.png)
        drawBevelPanel(g, mx, my, MODAL_W, MODAL_H, VisionGuiTheme.BG_PANEL, VisionGuiTheme.BEVEL_LIGHT, VisionGuiTheme.BG_BUTTON, VisionGuiTheme.BG_INSET);
        // Corner steel rivets
        g.fill(mx + 4, my + 4, mx + 6, my + 6, VisionGuiTheme.BG_BUTTON);
        g.fill(mx + MODAL_W - 6, my + 4, mx + MODAL_W - 4, my + 6, VisionGuiTheme.BG_BUTTON);
        g.fill(mx + 4, my + MODAL_H - 6, mx + 6, my + MODAL_H - 4, VisionGuiTheme.BG_BUTTON);
        g.fill(mx + MODAL_W - 6, my + MODAL_H - 6, mx + MODAL_W - 4, my + MODAL_H - 4, VisionGuiTheme.BG_BUTTON);

        // Title bar (with blueprint accent LED dot & close [X] button)
        g.fill(mx + 10, my + 8, mx + 14, my + 12, profile.accentColor());
        Component title = (resultIcon != null && !resultIcon.isEmpty())
                ? resultIcon.getHoverName()
                : Component.translatable("gui.vision_goggles.minigame.title");
        g.drawString(font, title, mx + 17, my + 6, VisionGuiTheme.TEXT_PRIMARY, true);

        boolean hoverClose = mouseX >= mx + MODAL_W - 18 && mouseX <= mx + MODAL_W - 4
                && mouseY >= my + 4 && mouseY <= my + 16;
        if (step != Step.COMPLETE) {
            drawBevelPanel(g, mx + MODAL_W - 18, my + 4, 13, 12,
                    hoverClose ? 0xFF7A3232 : VisionGuiTheme.BG_PANEL,
                    hoverClose ? 0xFFB85454 : VisionGuiTheme.BEVEL_LIGHT,
                    VisionGuiTheme.BG_BUTTON, VisionGuiTheme.BG_INSET);
            g.drawCenteredString(font, "x", mx + MODAL_W - 11, my + 6, 0xFFFFFFFF);
        }

        // Top 3-step stepper: 1. ENSAMBLAR · 2. SOLDAR · 3. CALIBRAR
        renderStepper(g, font, mx, my);

        // Recessed Minecraft-style frame border around workbench mat (exact 2x nearest-neighbor 112x64 -> 224x128)
        drawRecessedBox(g, mx + WORK_X - 1, my + WORK_Y - 1, WORK_W + 2, WORK_H + 2, VisionGuiTheme.BG_INSET);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_WORKBENCH_MAT, mx + WORK_X, my + WORK_Y, WORK_W, WORK_H, 0.0f, 0.0f, 112, 64, 112, 64);

        ItemStack tooltipStack = null;
        if (step == Step.ASSEMBLE) {
            tooltipStack = renderAssembleStep(g, font, mx, my, mouseX, mouseY);
        } else if (step == Step.SOLDER) {
            if (mechanic != null && mechanic.handlesStep(Step.SOLDER)) {
                mechanic.render(Step.SOLDER, g, font, mx, my, mouseX, mouseY, mechanicContext);
            } else if (profile.type() == AssemblyMinigameType.DRONE) {
                renderDroneRotorsStep(g, font, mx, my);
            } else if (profile.type() == AssemblyMinigameType.DATALINK) {
                renderDatalinkConnectStep(g, font, mx, my);
            } else {
                renderSolderStep(g, font, mx, my);
            }
        } else if (step == Step.CALIBRATE) {
            if (mechanic != null && mechanic.handlesStep(Step.CALIBRATE)) {
                mechanic.render(Step.CALIBRATE, g, font, mx, my, mouseX, mouseY, mechanicContext);
            } else {
                renderCalibrateStep(g, font, mx, my);
            }
        } else {
            renderCompleteOverlay(g, font, mx, my);
        }

        // Pooled FX particles, expanding rings, floating texts & work-area flash (zero per-frame alloc)
        fx.render(g, mx, my, font);
        fx.renderFlash(g, mx + WORK_X, my + WORK_Y, WORK_W, WORK_H);

        // P5: Sliding phase transition title card (purely visual, 0.35s)
        renderPhaseCard(g, font, mx, my);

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

        String overrideStep2 = (mechanic != null) ? mechanic.getStepLabelKey(Step.SOLDER) : null;
        String overrideStep3 = (mechanic != null) ? mechanic.getStepLabelKey(Step.CALIBRATE) : null;
        String step2Key = (overrideStep2 != null) ? overrideStep2 : switch (profile.type()) {
            case DRONE -> "gui.vision_goggles.minigame.step.rotors";
            case DATALINK -> "gui.vision_goggles.minigame.step.connect";
            case ORDNANCE -> "gui.vision_goggles.minigame.ordnance.step.dose";
            case CAMERA -> "gui.vision_goggles.minigame.camera.step.ptz";
            case ANTENNA -> "gui.vision_goggles.minigame.antenna.step.dish";
            default -> "gui.vision_goggles.minigame.step.solder";
        };
        String step3Key = (overrideStep3 != null) ? overrideStep3 : switch (profile.type()) {
            case DRONE -> "gui.vision_goggles.minigame.step.telemetry";
            case DATALINK, ANTENNA -> "gui.vision_goggles.minigame.step.frequency";
            case ORDNANCE -> "gui.vision_goggles.minigame.ordnance.step.fuse";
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
                drawRecessedBox(g, sx, sy, stepW, sh, VisionGuiTheme.BG_BUTTON);
            }

            // P5: Animated smooth progress fill bar along bottom of each step tab
            float tabFill = clamp(stepperProgress - i, 0.0f, 1.0f);
            if (tabFill > 0.005f) {
                int innerW = stepW - 2;
                int fillW = Math.max(1, Math.round(innerW * tabFill));
                int barCol = (tabFill >= 0.995f) ? 0xFF55E67A : profile.accentColor();
                g.fill(sx + 1, sy + sh - 3, sx + 1 + fillW, sy + sh - 1, barCol);
            }

            // P5: Brief completion flash/"ding" on newly completed tab
            if (stepperFlashTimer[i] > 0.0f && fx.getFxLevel() > 0) {
                float flashP = clamp(stepperFlashTimer[i] / STEPPER_FLASH_DURATION, 0.0f, 1.0f);
                int flashAlpha = Math.round(flashP * (fx.getFxLevel() == 1 ? 85.0f : 145.0f));
                if (flashAlpha > 4) {
                    g.fill(sx + 1, sy + 1, sx + stepW - 1, sy + sh - 1, (flashAlpha << 24) | 0x00FFF6CC);
                }
            }

            String prefix = done ? "✓ " : ((i + 1) + ". ");
            String label = prefix + Component.translatable(keys[i]).getString();
            int textCol = current ? 0xFFFFE58F : (done ? 0xFF8CFFAD : 0xFF7B838E);
            float tabScale = Math.min(0.72f, (stepW - 6.0f) / Math.max(1, font.width(label)));
            g.pose().pushPose();
            g.pose().translate(sx + stepW / 2.0f, sy + 3.5f, 0);
            g.pose().scale(tabScale, tabScale, 1.0f);
            g.drawCenteredString(font, label, 0, 0, textCol);
            g.pose().popPose();
        }
    }

    private ItemStack renderAssembleStep(GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY) {
        float basePulse = 0.72f + 0.18f * (float) Math.sin(elapsedSeconds * 4.5f);
        float recPulse = 0.86f + 0.14f * (float) Math.sin(elapsedSeconds * 6.5f);
        int recommendedIdx = getNextRecommendedPartIndex();
        ItemStack hoveredStack = null;

        // Phase A (Chassis-First): empty mat + single central dashed guide + base chassis piece only
        if (!chassisPlaced && chassisPieceIndex >= 0 && chassisPieceIndex < pieces.size()) {
            int i = chassisPieceIndex;
            AssemblyPiece piece = pieces.get(i);

            int ox = mx + Math.round(partOriginX[i]) - PART_SIZE / 2;
            int oy = my + Math.round(partOriginY[i]) - PART_SIZE / 2;
            drawRecessedBox(g, ox, oy, PART_SIZE, PART_SIZE, 0xE6343C44);

            int guideSize = 36;
            int gx = mx + Math.round(targetX[i]) - guideSize / 2;
            int gy = my + Math.round(targetY[i]) - guideSize / 2;
            float tint = (draggingPart == i) ? 1.0f : recPulse;
            int blueGlowA = Math.round((0x1C + 0x16 * (recPulse - 0.72f) / 0.28f));
            g.fill(gx + 1, gy + 1, gx + guideSize - 1, gy + guideSize - 1, (Math.max(16, Math.min(64, blueGlowA)) << 24) | 0x0048B8FF);
            RenderSystem.setShaderColor(tint, tint, 1.0f, 1.0f);
            blitToolSprite(g, 3, 0, gx, gy, guideSize);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            if (partErrorFlash[i] > 0.0f) {
                int errA = Math.max(24, Math.min(240, Math.round((partErrorFlash[i] / PART_RETURN_DURATION) * 230.0f)));
                int errCol = (errA << 24) | (VisionGuiTheme.ACCENT_DANGER & 0x00FFFFFF);
                g.fill(gx, gy, gx + guideSize, gy + 2, errCol);
                g.fill(gx, gy + guideSize - 2, gx + guideSize, gy + guideSize, errCol);
                g.fill(gx, gy, gx + 2, gy + guideSize, errCol);
                g.fill(gx + guideSize - 2, gy, gx + guideSize, gy + guideSize, errCol);
            }

            Component label = Component.translatable("gui.vision_goggles.minigame.place_chassis");
            g.pose().pushPose();
            g.pose().translate(mx + Math.round(targetX[i]), gy + guideSize + 4, 0);
            g.pose().scale(0.68f, 0.68f, 1.0f);
            g.drawCenteredString(font, label, 0, 0, 0xFF9ED8FF);
            g.pose().popPose();

            int cx = mx + Math.round(getRenderedPartX(i));
            int cy = my + Math.round(getRenderedPartY(i));
            renderScaledItem(g, font, piece, cx, cy, draggingPart == i, 1.0f);
            if (isPointInBox(mouseX, mouseY, cx - PART_SIZE / 2, cy - PART_SIZE / 2, PART_SIZE, PART_SIZE) && piece.hasStack()) {
                hoveredStack = piece.stack();
            }
            return hoveredStack;
        }

        // Phase B: Blueprint-specific open chassis revealed on mat (96x48 at 2x = 192x96)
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
            if (i == chassisPieceIndex && partSnapped[i]) continue;
            int ox = mx + Math.round(partOriginX[i]) - PART_SIZE / 2;
            int oy = my + Math.round(partOriginY[i]) - PART_SIZE / 2;
            drawRecessedBox(g, ox, oy, PART_SIZE, PART_SIZE, 0xE6343C44);
        }

        // Dashed blue guide slots & already-snapped real Minecraft ingredient items
        for (int i = 0; i < n; i++) {
            if (i == chassisPieceIndex) continue; // Chassis sprite itself is now mounted on the mat
            int tx = mx + Math.round(targetX[i]) - PART_SIZE / 2;
            int ty = my + Math.round(targetY[i]) - PART_SIZE / 2;
            AssemblyPiece piece = pieces.get(i);

            if (partSnapped[i]) {
                g.fill(tx + 1, ty + 1, tx + PART_SIZE - 1, ty + PART_SIZE - 1, 0x3022B854);
                float snapScale = (partSnapAnim[i] < 1.0f)
                        ? (0.72f + 0.28f * Ease.outBack(partSnapAnim[i]))
                        : 1.0f;
                renderScaledItem(g, font, piece, mx + Math.round(targetX[i]), my + Math.round(targetY[i]), false, snapScale);
                blitToolSprite(g, 0, 1, tx + PART_SIZE - 13, ty + PART_SIZE - 13, 16);
                if (isPointInBox(mouseX, mouseY, tx, ty, PART_SIZE, PART_SIZE) && piece.hasStack()) {
                    hoveredStack = piece.stack();
                }
            } else {
                boolean isTargetOfDragged = (draggingPart == i);
                boolean otherDragged = (draggingPart >= 0 && draggingPart != i);
                boolean isRecommended = (i == recommendedIdx);
                if (isTargetOfDragged) {
                    g.fill(tx + 1, ty + 1, tx + PART_SIZE - 1, ty + PART_SIZE - 1, 0x33FFE58F);
                    RenderSystem.setShaderColor(1.0f, 0.94f, 0.55f, 1.0f);
                } else if (otherDragged) {
                    RenderSystem.setShaderColor(0.55f, 0.65f, 0.75f, 0.45f);
                } else if (isRecommended) {
                    int glowA = Math.round(28.0f + 24.0f * ((recPulse - 0.72f) / 0.28f));
                    g.fill(tx + 1, ty + 1, tx + PART_SIZE - 1, ty + PART_SIZE - 1, (Math.max(18, Math.min(68, glowA)) << 24) | 0x0052C4FF);
                    RenderSystem.setShaderColor(recPulse, Math.min(1.0f, recPulse + 0.06f), 1.0f, 1.0f);
                } else {
                    int softA = Math.round(12.0f + 12.0f * ((basePulse - 0.54f) / 0.36f));
                    g.fill(tx + 1, ty + 1, tx + PART_SIZE - 1, ty + PART_SIZE - 1, (Math.max(8, Math.min(34, softA)) << 24) | 0x003898E8);
                    RenderSystem.setShaderColor(basePulse * 0.88f, basePulse * 0.94f, 1.0f, 0.88f);
                }
                blitToolSprite(g, 3, 0, tx, ty, PART_SIZE);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
                if (partErrorFlash[i] > 0.0f) {
                    int errA = Math.max(24, Math.min(240, Math.round((partErrorFlash[i] / PART_RETURN_DURATION) * 230.0f)));
                    int errCol = (errA << 24) | (VisionGuiTheme.ACCENT_DANGER & 0x00FFFFFF);
                    g.fill(tx, ty, tx + PART_SIZE, ty + 2, errCol);
                    g.fill(tx, ty + PART_SIZE - 2, tx + PART_SIZE, ty + PART_SIZE, errCol);
                    g.fill(tx, ty, tx + 2, ty + PART_SIZE, errCol);
                    g.fill(tx + PART_SIZE - 2, ty, tx + PART_SIZE, ty + PART_SIZE, errCol);
                }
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

                int cx = mx + Math.round(getRenderedPartX(i));
                int cy = my + Math.round(getRenderedPartY(i));
                AssemblyPiece piece = pieces.get(i);
                renderScaledItem(g, font, piece, cx, cy, isDragged, 1.0f);

                if (isPointInBox(mouseX, mouseY, cx - PART_SIZE / 2, cy - PART_SIZE / 2, PART_SIZE, PART_SIZE) && piece.hasStack()) {
                    hoveredStack = piece.stack();
                }
            }
        }
        return hoveredStack;
    }

    private void renderScaledItem(GuiGraphics g, Font font, AssemblyPiece piece, int centerX, int centerY, boolean lifted, float scaleMul) {
        int half = 12; // 16 * 1.5 / 2 = 12px
        if (lifted) {
            // P4: Soft drop shadow offset down-right and slightly smaller than lifted item
            int shHalf = half - 2;
            int shX = centerX + 5;
            int shY = centerY + 6;
            g.fill(shX - shHalf - 1, shY - shHalf - 1, shX + shHalf + 1, shY + shHalf + 1, 0x2A000000);
            g.fill(shX - shHalf, shY - shHalf, shX + shHalf, shY + shHalf, 0x48000000);
        }
        float finalScale = 1.5f * scaleMul * (lifted ? 1.06f : 1.0f);
        float drawHalf = 8.0f * finalScale;
        if (piece.hasStack()) {
            g.pose().pushPose();
            g.pose().translate(centerX - drawHalf, centerY - drawHalf - (lifted ? 2.0f : 0.0f), lifted ? 18 : 10);
            g.pose().scale(finalScale, finalScale, 1.0f);
            g.renderItem(piece.stack(), 0, 0);
            g.pose().popPose();
        } else {
            // Headless / fallback placeholder cube
            int boxHalf = Math.max(6, Math.round(9.0f * scaleMul));
            drawBevelPanel(g, centerX - boxHalf, centerY - boxHalf - (lifted ? 2 : 0), boxHalf * 2, boxHalf * 2,
                    VisionGuiTheme.BG_BUTTON_HOVER, 0xFF6B7787, 0xFF1F242B, VisionGuiTheme.BORDER_OUTER);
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
        int led1 = (progress >= 0.5f || ledBlink) ? accent : VisionGuiTheme.BG_SLOT;
        int led2 = (progress >= 1.0f || !ledBlink) ? profile.lensGlowColor() : VisionGuiTheme.BG_SLOT;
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

        // P3: Flowing current pulses traveling along completed orthogonal traces (~60 px/s, zero alloc)
        renderCurrentPulses(g, mx, my, accent);

        // Draw flux glaze, 3-stage silver-tin solder domes, and next-node highlight
        int nextGuide = getNextGuideNode();
        int fxLevel = fx.getFxLevel();
        for (int i = 0; i < SOLDER_TOTAL_NODES; i++) {
            int nx = mx + Math.round(nodeX[i]);
            int ny = my + Math.round(nodeY[i]);
            if (nodeSoldered[i]) {
                float p = nodeSolderAnim[i];
                if (p < 0.34f) {
                    // Stage 1: small molten droplet with warm orange-gold rim
                    g.fill(nx - 4, ny - 4, nx + 4, ny + 4, 0xAAFF9E33);
                    g.fill(nx - 3, ny - 3, nx + 3, ny + 3, 0xFFDCE6F2);
                    g.fill(nx - 1, ny - 1, nx + 2, ny + 2, 0xFFFFFFFF);
                } else if (p < 0.72f) {
                    // Stage 2: expanding round silver-tin bead
                    g.fill(nx - 5, ny - 5, nx + 5, ny + 5, 0x55FFCC66);
                    blitToolSprite(g, 2, 0, nx - 6, ny - 6, 12);
                    g.fill(nx - 2, ny - 2, nx + 1, ny + 1, 0xDDFFFFFF);
                } else {
                    // Stage 3: full polished bright dome (brief specular glint until p == 1.0)
                    blitToolSprite(g, 2, 0, nx - 8, ny - 8, 16);
                    if (p < 0.995f && fxLevel > 0) {
                        float glint = 1.0f - (p - 0.72f) / 0.28f;
                        int gAlpha = Math.max(0, Math.min(255, Math.round(glint * 230.0f)));
                        if (gAlpha > 16) {
                            g.fill(nx - 3, ny - 3, nx, ny, (gAlpha << 24) | 0x00FFFFFF);
                            g.fill(nx - 5, ny - 1, nx + 5, ny, (gAlpha << 24) | 0x00FFF6CC);
                        }
                    }
                }
            } else if (nodeFluxed[i]) {
                // P3: Soft pulsing amber halo around pending fluxed pads
                float fluxPulse = 0.55f + 0.45f * (float) Math.sin(elapsedSeconds * 5.2f + i * 0.55f);
                if (fxLevel > 0) {
                    int haloA = Math.round((fxLevel == 1 ? 46.0f : 82.0f) * fluxPulse);
                    if (haloA > 6) {
                        g.fill(nx - 7, ny - 7, nx + 7, ny + 7, (haloA << 24) | 0x00FFB833);
                    }
                }
                g.fill(nx - 5, ny - 5, nx + 5, ny + 5, 0x77E89A24);
                g.fill(nx - 4, ny - 4, nx + 4, ny + 4, 0x99FFB833);
                int hiA = Math.round(165.0f + 75.0f * fluxPulse);
                g.fill(nx - 3, ny - 3, nx - 1, ny - 1, (hiA << 24) | 0x00FFF4B8);
                if (activeSolderTool == SolderTool.IRON && isSolderNodeUnlockable(i)) {
                    g.fill(nx - 6, ny - 6, nx + 6, ny - 5, accent);
                    g.fill(nx - 6, ny + 5, nx + 6, ny + 6, accent);
                    g.fill(nx - 6, ny - 5, nx - 5, ny + 5, accent);
                    g.fill(nx + 5, ny - 5, nx + 6, ny + 5, accent);
                }
            } else if (activeSolderTool == SolderTool.FLUX) {
                int ringCol = (i == nextGuide) ? 0xFFFFD84D : 0x88E89A24;
                g.fill(nx - 5, ny - 5, nx + 5, ny - 4, ringCol);
                g.fill(nx - 5, ny + 4, nx + 5, ny + 5, ringCol);
                g.fill(nx - 5, ny - 4, nx - 4, ny + 4, ringCol);
                g.fill(nx + 4, ny - 4, nx + 5, ny + 4, ringCol);
            }
        }

        // Animated pixel guide arrow pointing at the next target pad
        if (nextGuide >= 0) {
            int gx = mx + Math.round(nodeX[nextGuide]);
            int gy = my + Math.round(nodeY[nextGuide]) - 13 - (int) (Math.sin(elapsedSeconds * 7.0f) * 2.0f);
            int arrowCol = (activeSolderTool == SolderTool.FLUX) ? 0xFFFFB833 : VisionGuiTheme.ACCENT_WARN;
            g.fill(gx - 3, gy, gx + 4, gy + 2, arrowCol);
            g.fill(gx - 2, gy + 2, gx + 3, gy + 4, arrowCol);
            g.fill(gx - 1, gy + 4, gx + 2, gy + 5, arrowCol);
            g.fill(gx, gy + 5, gx + 1, gy + 6, arrowCol);
        }

        // Right-side tactile tool selector dock: [FLUX] and [CAUTIN / IRON]
        renderSolderToolButton(g, font, mx + TOOL_BTN_X, my + FLUX_BTN_Y,
                1, 1, "gui.vision_goggles.minigame.tool.flux",
                activeSolderTool == SolderTool.FLUX, 0xFFFFB833);
        renderSolderToolButton(g, font, mx + TOOL_BTN_X, my + IRON_BTN_Y,
                0, 0, "gui.vision_goggles.minigame.tool.iron",
                activeSolderTool == SolderTool.IRON, VisionGuiTheme.ACCENT_INFO);

        // Bottom recessed counter bar inside work area: Flux: X/18, Soldered: X/18, or subtle Apply Flux warning
        int barW = 136;
        int barX = mx + WORK_X + (WORK_W - barW) / 2;
        int barY = my + WORK_Y + WORK_H - 19;
        boolean warn = needFluxFeedbackTimer > 0.0f;
        drawRecessedBox(g, barX, barY, barW, 13, warn ? 0xDD3D2412 : 0xDD141B18);
        Component counter = warn
                ? Component.translatable("gui.vision_goggles.minigame.need_flux")
                : (activeSolderTool == SolderTool.FLUX
                ? Component.translatable("gui.vision_goggles.minigame.flux_counter", getFluxedCount(), SOLDER_TOTAL_NODES)
                : Component.translatable("gui.vision_goggles.minigame.solder_counter", getSolderedCount(), SOLDER_TOTAL_NODES));
        int textCol = warn ? 0xFFFFC966 : (activeSolderTool == SolderTool.FLUX ? 0xFFFFE08A : 0xFFE8F5E8);
        float cScale = Math.min(1.0f, (barW - 8.0f) / Math.max(1, font.width(counter)));
        g.pose().pushPose();
        g.pose().translate(mx + WORK_X + WORK_W / 2.0f, barY + 3.0f, 0);
        g.pose().scale(cScale, cScale, 1.0f);
        g.drawCenteredString(font, counter, 0, 0, textCol);
        g.pose().popPose();
    }

    private void renderSolderToolButton(GuiGraphics g, Font font, int bx, int by, int iconCol, int iconRow,
                                        String labelKey, boolean selected, int highlightCol) {
        if (selected) {
            drawBevelPanel(g, bx, by, TOOL_BTN_W, TOOL_BTN_H, 0xFF364552, highlightCol, 0xFF1A222B, VisionGuiTheme.BORDER_OUTER);
        } else {
            drawRecessedBox(g, bx, by, TOOL_BTN_W, TOOL_BTN_H, 0xCC1E242B);
        }
        blitToolSprite(g, iconCol, iconRow, bx + 2, by + 2, 16);
        String label = Component.translatable(labelKey).getString();
        float s = Math.min(0.54f, (TOOL_BTN_W - 2.0f) / Math.max(1, font.width(label)));
        g.pose().pushPose();
        g.pose().translate(bx + TOOL_BTN_W / 2.0f, by + 20.5f, 0);
        g.pose().scale(s, s, 1.0f);
        g.drawCenteredString(font, label, 0, 0, selected ? 0xFFFFFFFF : 0xFF8B98A6);
        g.pose().popPose();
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
            int ringCol = done ? 0xFF3AD86A : (holding ? VisionGuiTheme.ACCENT_WARN : profile.accentColor());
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
            int fillCol = done ? 0xFF3AD86A : (rotorRpm[i] >= ROTOR_LOCK_THRESHOLD ? VisionGuiTheme.ACCENT_OK : (rotorRpm[i] > 0.50f ? 0xFFFFD644 : 0xFFE85A4A));
            if (fillW > 0) {
                g.fill(bx + 1, by + 1, bx + 1 + fillW, by + 4, fillCol);
            }
            // Green lock threshold tick at 85%
            int lockX = bx + 1 + Math.round((barW - 2) * ROTOR_LOCK_THRESHOLD);
            g.fill(lockX, by, lockX + 1, by + 5, VisionGuiTheme.ACCENT_OK);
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

            drawBevelPanel(g, sx - 10, sy - 8, 20, 16, VisionGuiTheme.BG_SLOT, VisionGuiTheme.BEVEL_LIGHT, VisionGuiTheme.BEVEL_SHADOW, VisionGuiTheme.BORDER_OUTER);
            g.fill(sx - 6, sy - 4, sx + 6, sy + 4, col);

            drawBevelPanel(g, ex - 10, ey - 8, 20, 16, VisionGuiTheme.BG_SLOT, VisionGuiTheme.BEVEL_LIGHT, VisionGuiTheme.BEVEL_SHADOW, VisionGuiTheme.BORDER_OUTER);
            g.fill(ex - 6, ey - 4, ex + 6, ey + 4, col);

            if (wireConnected[i]) {
                blitToolSprite(g, 0, 1, ex - 2, ey - 2, 14);
            } else if (draggingWire == i && pulse) {
                g.fill(ex - 11, ey - 9, ex + 11, ey - 8, 0xFFFFFFFF);
                g.fill(ex - 11, ey + 8, ex + 11, ey + 9, 0xFFFFFFFF);
            }
        }

        // Phase 2 of Data-Link Step 2: 3 tactile SYNC switches [1] [2] [3]
        if (isDatalinkSyncPhase()) {
            int pw = 124;
            int ph = 46;
            int px = wx + (WORK_W - pw) / 2;
            int py = wy + 34;
            drawBevelPanel(g, px, py, pw, ph, 0xEE1A242D, 0xFF4E6B82, 0xFF0E1419, 0xFF0A0D10);
            g.pose().pushPose();
            g.pose().translate(wx + WORK_W / 2.0f, py + 4, 0);
            g.pose().scale(0.68f, 0.68f, 1.0f);
            g.drawCenteredString(font, Component.translatable("gui.vision_goggles.minigame.sync_title"), 0, 0, 0xFF8CEBFF);
            g.pose().popPose();

            for (int i = 0; i < SYNC_SWITCH_COUNT; i++) {
                int sx = mx + Math.round(syncSwitchX[i]) - 13;
                int sy = my + Math.round(syncSwitchY[i]) - 9;
                boolean pressed = syncSwitchPressed[i];
                boolean isNext = (i == nextSyncSwitch);
                if (pressed) {
                    drawBevelPanel(g, sx, sy, 26, 20, 0xFF215235, 0xFF48B572, 0xFF122E1E, VisionGuiTheme.BORDER_OUTER);
                } else if (isNext && pulse) {
                    drawBevelPanel(g, sx, sy, 26, 20, 0xFF2C4A5E, 0xFF66E0FF, 0xFF152530, VisionGuiTheme.BORDER_OUTER);
                } else {
                    drawBevelPanel(g, sx, sy, 26, 20, VisionGuiTheme.BG_SLOT, VisionGuiTheme.BEVEL_LIGHT, VisionGuiTheme.BEVEL_SHADOW, VisionGuiTheme.BORDER_OUTER);
                }
                g.drawCenteredString(font, String.valueOf(i + 1), sx + 13, sy + 6, pressed ? 0xFF8CFFAD : (isNext ? VisionGuiTheme.ACCENT_WARN : VisionGuiTheme.TEXT_PRIMARY));
            }
        }

        // Bottom counter bar: Bus: X/3 or SYNC: X/3
        int barW = 112;
        int barX = mx + WORK_X + (WORK_W - barW) / 2;
        int barY = my + WORK_Y + WORK_H - 17;
        drawRecessedBox(g, barX, barY, barW, 13, 0xDD141B18);
        Component counter = isDatalinkSyncPhase()
                ? Component.translatable("gui.vision_goggles.minigame.sync_counter", nextSyncSwitch, SYNC_SWITCH_COUNT)
                : Component.translatable("gui.vision_goggles.minigame.connect_counter", getConnectedWireCount(), WIRE_COUNT);
        g.drawCenteredString(font, counter, mx + WORK_X + WORK_W / 2, barY + 3, 0xFFE8F5E8);
    }

    private boolean isTallFrontSprite() {
        return profile.type() == AssemblyMinigameType.CAMERA || profile.type() == AssemblyMinigameType.ANTENNA;
    }

    private void renderCalibrateStep(GuiGraphics g, Font font, int mx, int my) {
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        int cx = wx + WORK_W / 2;
        boolean tallSprite = isTallFrontSprite();
        int opticsOffY = tallSprite ? (OPTICS_OFF_Y - 6) : OPTICS_OFF_Y;

        // Faithful Minecrafty front view of the EXACT blueprint model (96x48 at 2x = 192x96)
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        if (tallSprite) {
            g.enableScissor(wx, wy, wx + WORK_W, wy + WORK_H);
            g.blit(profile.opticsTexture(), mx + OPTICS_OFF_X, my + opticsOffY, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);
            g.disableScissor();
        } else {
            g.blit(profile.opticsTexture(), mx + OPTICS_OFF_X, my + opticsOffY, 192, 96, 0.0f, 0.0f, 96, 48, 96, 48);
        }

        // Visual focus / telemetry / RF signal overlay on EVERY target point of this model
        int[][] lenses = profile.lensCentersPx();
        for (int k = 0; k < lenses.length; k++) {
            int lx = mx + OPTICS_OFF_X + lenses[k][0] * 2;
            int ly = my + opticsOffY + lenses[k][1] * 2;
            drawOpticalLensOverlay(g, lx, ly, calibrationsDone > k, calibrationsDone == k, profile.lensGlowColor());
        }

        float goodHalf = getCurrentGoodHalfWidth();
        int fxLevel = fx.getFxLevel();

        // Horizontal Minecrafty beveled calibration bar (positioned cleanly below lenses)
        int barX = wx + 18;
        int barY = tallSprite ? (wy + 97) : (wy + 94);
        int barW = WORK_W - 36;
        int barH = tallSprite ? 15 : 16;

        if (profile.type() == AssemblyMinigameType.DATALINK || profile.type() == AssemblyMinigameType.ANTENNA) {
            // Subtle RF waveform preview strip above the stability bar
            int waveY = tallSprite ? (barY - 14) : (wy + 77);
            for (int px = 0; px < WORK_W - 44; px += 4) {
                float phase = (px * 0.14f) + elapsedSeconds * 7.5f;
                int amp = (int) Math.round(Math.sin(phase) * (Math.abs(cursorPos - targetCenter) <= goodHalf ? 3.5 : 2.0));
                g.fill(wx + 22 + px, waveY - amp, wx + 24 + px, waveY - amp + 2, profile.accentColor());
            }
        } else if (profile.type() == AssemblyMinigameType.DRONE) {
            // Gyro horizon bar across top of work area
            int hy = wy + 10;
            int tilt = (int) Math.round((cursorPos - targetCenter) * 14.0f);
            g.fill(cx - 26, hy + tilt / 2, cx - 8, hy + tilt / 2 + 1, profile.accentColor());
            g.fill(cx + 8, hy - tilt / 2, cx + 26, hy - tilt / 2 + 1, profile.accentColor());
            g.fill(cx - 2, hy, cx + 2, hy + 1, VisionGuiTheme.ACCENT_WARN);
        }

        // Stability indicator (label + 3 clear beveled pips) cleanly above left side of calibration bar
        if (cachedStabilityLabel == null) {
            cachedStabilityLabel = safeTranslate("gui.vision_goggles.minigame.stability", "Stability");
        }
        int pipActiveCol = (stabilityPips >= 3) ? VisionGuiTheme.ACCENT_OK
                : (stabilityPips == 2 ? VisionGuiTheme.ACCENT_WARN : VisionGuiTheme.ACCENT_DANGER);
        int stabLabelCol = (stabilityPips <= 1) ? VisionGuiTheme.ACCENT_DANGER : VisionGuiTheme.TEXT_MUTED;
        float stabScale = 0.62f;
        int stabY = barY - (tallSprite ? 9 : 10);
        g.pose().pushPose();
        g.pose().translate(barX, stabY, 0);
        g.pose().scale(stabScale, stabScale, 1.0f);
        g.drawString(font, cachedStabilityLabel, 0, 0, stabLabelCol, true);
        g.pose().popPose();

        int pipStartX = barX + Math.round(font.width(cachedStabilityLabel) * stabScale) + 5;
        int pipY = stabY;
        for (int p = 0; p < MAX_STABILITY_PIPS; p++) {
            int px = pipStartX + p * 9;
            boolean filled = p < stabilityPips;
            g.fill(px, pipY, px + 7, pipY + 6, VisionGuiTheme.BORDER_OUTER);
            if (filled) {
                g.fill(px + 1, pipY + 1, px + 6, pipY + 5, pipActiveCol);
                g.fill(px + 1, pipY + 1, px + 6, pipY + 2, 0x55FFFFFF);
            } else {
                g.fill(px + 1, pipY + 1, px + 6, pipY + 5, VisionGuiTheme.BG_INSET);
            }
        }

        boolean missFlash = (lastRating == CalibrationRating.MISS && feedbackTimer > 0.25f);
        int borderFill = missFlash ? 0xFF4A1E1E : VisionGuiTheme.BG_INSET;
        drawRecessedBox(g, barX, barY, barW, barH, borderFill);

        int innerX = barX + 2;
        int innerY = barY + 2;
        int innerW = barW - 4;
        int innerH = barH - 4;

        // Good (emerald green) zone — shrinks per round (1.0 / 0.9 / 0.8)
        int goodL = innerX + Math.round(clamp(targetCenter - goodHalf, 0.0f, 1.0f) * innerW);
        int goodR = innerX + Math.round(clamp(targetCenter + goodHalf, 0.0f, 1.0f) * innerW);
        g.fill(goodL, innerY, goodR, innerY + innerH, 0xFF266E2E);
        g.fill(goodL, innerY, goodR, innerY + 2, 0xFF46B348);

        // Perfect (gold) zone
        int perfL = innerX + Math.round(clamp(targetCenter - PERFECT_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        int perfR = innerX + Math.round(clamp(targetCenter + PERFECT_HALF_WIDTH, 0.0f, 1.0f) * innerW);
        g.fill(perfL, innerY, perfR, innerY + innerH, 0xFFCFA026);
        g.fill(perfL, innerY, perfR, innerY + 2, VisionGuiTheme.ACCENT_WARN);

        // Telegraph border pulse when cursor approaches < 0.12 of target zone
        float edgeDist = Math.max(0.0f, Math.abs(cursorPos - targetCenter) - goodHalf);
        if (edgeDist < TELEGRAPH_RANGE) {
            float prox = 1.0f - clamp(edgeDist / TELEGRAPH_RANGE, 0.0f, 1.0f);
            float pulseWave = (fxLevel <= 0) ? 0.65f : (0.50f + 0.50f * (float) Math.sin(elapsedSeconds * 14.0f));
            float strength = prox * pulseWave * (fxLevel == 1 ? 0.60f : 1.0f);
            int glowAlpha = Math.max(0, Math.min(255, Math.round(strength * 235.0f)));
            if (glowAlpha > 12) {
                int glowRgb = (Math.abs(cursorPos - targetCenter) <= PERFECT_HALF_WIDTH)
                        ? (VisionGuiTheme.ACCENT_WARN & 0x00FFFFFF)
                        : (VisionGuiTheme.ACCENT_OK & 0x00FFFFFF);
                int glowCol = (glowAlpha << 24) | glowRgb;
                g.fill(goodL - 1, innerY - 1, goodR + 1, innerY, glowCol);
                g.fill(goodL - 1, innerY + innerH, goodR + 1, innerY + innerH + 1, glowCol);
                g.fill(goodL - 1, innerY, goodL, innerY + innerH, glowCol);
                g.fill(goodR, innerY, goodR + 1, innerY + innerH, glowCol);
            }
        }

        // Tick marks along bottom of track
        for (int t = 1; t < 10; t++) {
            int tx = innerX + (innerW * t) / 10;
            g.fill(tx, innerY + innerH - 3, tx + 1, innerY + innerH, 0x66FFFFFF);
        }

        // Sliding beveled iron needle cursor
        int needleX = innerX + Math.round(cursorPos * innerW);
        g.fill(needleX - 3, barY - 2, needleX + 3, barY + barH + 2, VisionGuiTheme.BORDER_OUTER);
        g.fill(needleX - 2, barY - 1, needleX + 2, barY + barH + 1, 0xFFFFFFFF);
        g.fill(needleX - 1, barY, needleX + 1, barY + barH, 0xFFD0E8FF);

        // Zone legend underneath
        g.pose().pushPose();
        g.pose().translate(cx, barY + barH + 4, 0);
        g.pose().scale(0.68f, 0.68f, 1.0f);
        Component legend = Component.translatable("gui.vision_goggles.minigame.calibrate_legend");
        g.drawCenteredString(font, legend, 0, 0, 0xFFC5D6CD);
        g.pose().popPose();

        // Static rating fallback (shown on MISS or minimal FX where floatText is subdued)
        if (feedbackTimer > 0.0f && lastRating != CalibrationRating.NONE
                && (lastRating == CalibrationRating.MISS || fxLevel == 0)) {
            String key;
            int col;
            if (lastRating == CalibrationRating.PERFECT) {
                key = "gui.vision_goggles.minigame.rating.perfect";
                col = 0xFFFFF066;
            } else if (lastRating == CalibrationRating.GOOD) {
                key = "gui.vision_goggles.minigame.rating.good";
                col = 0xFF66FF88;
            } else {
                key = "gui.vision_goggles.minigame.rating.miss";
                col = 0xFFFF5A5A;
            }
            Component ratingComp = Component.translatable(key);
            g.drawCenteredString(font, ratingComp, cx + 27, barY - 10, 0xFF080A0E);
            g.drawCenteredString(font, ratingComp, cx + 26, barY - 11, col);
        }
    }

    private void drawOpticalLensOverlay(GuiGraphics g, int cx, int cy, boolean calibrated, boolean activeTarget, int glowColor) {
        if (calibrated) {
            int softGlow = (0x38 << 24) | (glowColor & 0x00FFFFFF);
            int brightCross = (0xCC << 24) | (glowColor & 0x00FFFFFF);
            int lockedRing = (0xDD << 24) | (VisionGuiTheme.ACCENT_OK & 0x00FFFFFF);
            g.fill(cx - 10, cy - 10, cx + 10, cy + 10, softGlow);
            g.fill(cx - 8, cy, cx + 9, cy + 1, brightCross);
            g.fill(cx, cy - 8, cx + 1, cy + 9, brightCross);
            drawPixelRing(g, cx, cy, 8, lockedRing);
            // Crisp OK green LED badge (0, 1) on bottom-right rim of lens
            blitToolSprite(g, 0, 1, cx + 5, cy + 4, 16);
        } else if (activeTarget) {
            int fxLevel = fx.getFxLevel();
            float absDist = Math.abs(cursorPos - targetCenter);
            float goodHalf = getCurrentGoodHalfWidth();
            float normDist = Math.min(1.0f, absDist * 2.5f);
            boolean inGood = absDist <= goodHalf;
            boolean inPerfect = absDist <= PERFECT_HALF_WIDTH;
            float hitFocus = calibrationsDone / (float) Math.max(1, profile.requiredCalibrations());

            // Concentric focus rings tighten and shift from defocused amber to crisp variant-tuned accent
            boolean isFlashlight = (profile.type() == AssemblyMinigameType.FLASHLIGHT);
            boolean isDrone = (profile.type() == AssemblyMinigameType.DRONE);
            int innerRgb;
            int outerRgb;
            if (isFlashlight) {
                innerRgb = inPerfect ? profile.lensGlowColor() : (inGood ? 0xFFFFE58F : 0xFFFFD84D);
                outerRgb = inGood ? 0xFFFFF0A6 : 0xFFE8B43C;
            } else if (isDrone) {
                innerRgb = inPerfect ? VisionGuiTheme.ACCENT_OK
                        : (inGood ? profile.accentColor() : (hitFocus >= 0.5f ? profile.accentColor() : VisionGuiTheme.ACCENT_WARN));
                outerRgb = inGood ? profile.accentColor() : VisionGuiTheme.ACCENT_WARN;
            } else {
                innerRgb = inPerfect ? VisionGuiTheme.ACCENT_OK
                        : (inGood ? VisionGuiTheme.ACCENT_OK : (hitFocus >= 0.5f ? profile.accentColor() : VisionGuiTheme.ACCENT_WARN));
                outerRgb = inGood ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.ACCENT_WARN;
            }

            int innerR = Math.max(4, 5 + Math.round(normDist * 3.0f) - Math.round(hitFocus));
            if (isFlashlight && fxLevel >= 1) {
                int beamAlpha = inPerfect ? 0x36 : (inGood ? 0x28 : 0x16);
                g.fill(cx - innerR, cy - innerR, cx + innerR, cy + innerR, (beamAlpha << 24) | 0x00FFE58F);
            }
            drawPixelRing(g, cx, cy, innerR, (0xDD << 24) | (innerRgb & 0x00FFFFFF));

            if (fxLevel >= 1) {
                int midR = Math.max(innerR + 3, 9 + Math.round(normDist * 4.0f) - Math.round(hitFocus * 2.0f));
                drawPixelRing(g, cx, cy, midR, (0x99 << 24) | (outerRgb & 0x00FFFFFF));
            }
            if (fxLevel >= 2) {
                int outerR = Math.max(innerR + 6, 13 + Math.round(normDist * 5.0f) - Math.round(hitFocus * 2.0f));
                drawPixelRing(g, cx, cy, outerR, (0x55 << 24) | (outerRgb & 0x00FFFFFF));
            }

            // Crisp corner reticle brackets
            int spread = 4 + Math.round(normDist * 7.0f);
            int bracketRgb = inGood
                    ? (isFlashlight ? 0xFFFFF0A6 : (isDrone ? profile.accentColor() : VisionGuiTheme.ACCENT_OK))
                    : (isFlashlight ? 0xFFFFC94D : VisionGuiTheme.ACCENT_WARN);
            int col = ((inGood ? 0xEE : 0xCC) << 24) | (bracketRgb & 0x00FFFFFF);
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

    private static void drawPixelRing(GuiGraphics g, int cx, int cy, int radius, int color) {
        if (radius <= 0) return;
        int x = radius;
        int y = 0;
        int err = 1 - radius;
        while (x >= y) {
            g.fill(cx + x, cy + y, cx + x + 1, cy + y + 1, color);
            g.fill(cx + y, cy + x, cx + y + 1, cy + x + 1, color);
            g.fill(cx - y, cy + x, cx - y + 1, cy + x + 1, color);
            g.fill(cx - x, cy + y, cx - x + 1, cy + y + 1, color);
            g.fill(cx - x, cy - y, cx - x + 1, cy - y + 1, color);
            g.fill(cx - y, cy - x, cx - y + 1, cy - x + 1, color);
            g.fill(cx + y, cy - x, cx + y + 1, cy - x + 1, color);
            g.fill(cx + x, cy - y, cx + x + 1, cy - y + 1, color);
            y++;
            if (err < 0) {
                err += 2 * y + 1;
            } else {
                x--;
                err += 2 * (y - x + 1);
            }
        }
    }

    private void renderCurrentPulses(GuiGraphics g, int mx, int my, int accent) {
        int fxLevel = fx.getFxLevel();
        int haloCol = ((fxLevel == 0 ? 0x55 : 0x88) << 24) | (accent & 0x00FFFFFF);
        for (int p = 0; p < MAX_CURRENT_PULSES; p++) {
            if (!pulseActive[p]) continue;
            float rem = pulseDistPx[p];
            int base = pulseTrace[p] * SOLDER_NODES_PER_TRACE;
            for (int seg = pulseStartSeg[p]; seg <= pulseEndSeg[p]; seg++) {
                int a = base + seg;
                int b = base + seg + 1;
                float x0 = nodeX[a];
                float y0 = nodeY[a];
                float x1 = nodeX[b];
                float y1 = nodeY[b];
                float hLen = Math.abs(x1 - x0);
                float vLen = Math.abs(y1 - y0);
                float segLen = hLen + vLen;
                if (rem <= segLen || seg == pulseEndSeg[p]) {
                    float px;
                    float py;
                    if (rem <= hLen || vLen <= 0.001f) {
                        float t = (hLen > 0.001f) ? clamp(rem / hLen, 0.0f, 1.0f) : 1.0f;
                        px = x0 + (x1 - x0) * t;
                        py = y0;
                    } else {
                        float t = clamp((rem - hLen) / vLen, 0.0f, 1.0f);
                        px = x1;
                        py = y0 + (y1 - y0) * t;
                    }
                    int gx = mx + Math.round(px);
                    int gy = my + Math.round(py);
                    g.fill(gx - 3, gy - 3, gx + 4, gy + 4, haloCol);
                    g.fill(gx - 1, gy - 1, gx + 2, gy + 2, 0xFFFFFFFF);
                    break;
                }
                rem -= segLen;
            }
        }
    }

    private void renderPhaseCard(GuiGraphics g, Font font, int mx, int my) {
        if (phaseCardTimer <= 0.0f || cachedPhaseCardText == null || cachedPhaseCardText.isEmpty()) return;
        float norm = 1.0f - clamp(phaseCardTimer / PHASE_CARD_DURATION, 0.0f, 1.0f);
        float slideP = Ease.outCubic(clamp(norm / 0.50f, 0.0f, 1.0f));
        float fadeOut = (norm > 0.70f) ? (1.0f - (norm - 0.70f) / 0.30f) : 1.0f;
        int alpha = Math.max(0, Math.min(255, Math.round(fadeOut * 240.0f)));
        if (alpha < 12) return;

        int cardW = 148;
        int cardH = 22;
        int slideOffset = Math.round((1.0f - slideP) * -18.0f);
        int cx = mx + WORK_X + (WORK_W - cardW) / 2;
        int cy = my + WORK_Y + (WORK_H - cardH) / 2 + slideOffset;
        int accent = profile.accentColor();
        int bodyCol = ((Math.round(alpha * 0.88f)) << 24) | 0x00151C24;
        int borderCol = (alpha << 24) | (accent & 0x00FFFFFF);
        int textCol = (alpha << 24) | 0x00F2F7FC;

        g.fill(cx, cy, cx + cardW, cy + cardH, bodyCol);
        g.fill(cx, cy, cx + cardW, cy + 1, borderCol);
        g.fill(cx, cy + cardH - 1, cx + cardW, cy + cardH, borderCol);
        g.fill(cx, cy, cx + 3, cy + cardH, borderCol);
        g.fill(cx + cardW - 3, cy, cx + cardW, cy + cardH, borderCol);

        float scale = Math.min(0.82f, (cardW - 14.0f) / Math.max(1, font.width(cachedPhaseCardText)));
        g.pose().pushPose();
        g.pose().translate(cx + cardW * 0.5f, cy + (cardH - 8.0f * scale) * 0.5f, 80.0f);
        g.pose().scale(scale, scale, 1.0f);
        g.drawCenteredString(font, cachedPhaseCardText, 0, 0, textCol);
        g.pose().popPose();
    }

    private void renderToolCursor(GuiGraphics g, int mx, int my, int mouseX, int mouseY) {
        ironTipInsideWork = false;
        if (step == Step.COMPLETE) return;
        if (step == Step.ASSEMBLE && draggingPart >= 0) return;
        float lx = mouseX - mx;
        float ly = mouseY - my;
        if (!isInsideWorkArea(lx, ly)) return;

        // Tool sprites have their active tip at pixel (1, 14) in 16x16 -> at 2x (32x32) tip is at (+2, +28)
        int drawX = mouseX - 2;
        int drawY = mouseY - 28;
        if (step == Step.SOLDER
                && (mechanic == null || !mechanic.handlesStep(Step.SOLDER))
                && profile.type() != AssemblyMinigameType.DRONE
                && profile.type() != AssemblyMinigameType.DATALINK) {
            if (activeSolderTool == SolderTool.FLUX) {
                blitToolSprite(g, 1, 1, drawX, drawY, 32); // Flux syringe applicator
            } else {
                ironTipInsideWork = true;
                ironTipX = lx;
                ironTipY = ly;
                int jitter = solderingDrag ? (int) (Math.sin(elapsedSeconds * 45.0f) * 1.0f) : 0;
                // P3: Warm glowing soldering iron tip (respects minigameFx)
                int fxLevel = fx.getFxLevel();
                if (fxLevel > 0) {
                    float glowPulse = 0.75f + 0.25f * (float) Math.sin(elapsedSeconds * 14.0f);
                    float boost = solderingDrag ? 1.2f : 0.9f;
                    int outerA = Math.min(180, Math.round((fxLevel == 1 ? 44.0f : 72.0f) * glowPulse * boost));
                    int midA = Math.min(220, Math.round((fxLevel == 1 ? 88.0f : 140.0f) * glowPulse * boost));
                    int tipX = mouseX + jitter;
                    int tipY = mouseY;
                    g.fill(tipX - 3, tipY - 3, tipX + 4, tipY + 4, (outerA << 24) | 0x00FF5A14);
                    g.fill(tipX - 2, tipY - 2, tipX + 3, tipY + 3, (midA << 24) | 0x00FFAA38);
                    g.fill(tipX - 1, tipY - 1, tipX + 2, tipY + 2, 0xDDFFF0B8);
                }
                blitToolSprite(g, 0, 0, drawX + jitter, drawY, 32); // Soldering iron / cautin
            }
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
        float t = completeTimer;
        int rank = getRank();
        int accent = getRankAccentColor(rank);

        // 0.15–0.80s: darken work area smoothly to 55% (0x8C)
        float dimP = Ease.outCubic((t - 0.15f) / 0.35f);
        int dimAlpha = Math.round(0x8C * dimP);
        if (dimAlpha > 0) {
            g.fill(wx, wy, wx + WORK_W, wy + WORK_H, (dimAlpha << 24) | 0x090C10);
        }

        // Neutral metallic 3D Minecraft-beveled reveal card (no neon borders)
        int cardX = wx + 8;
        int cardY = wy + 8;
        int cardW = WORK_W - 16;
        int cardH = WORK_H - 16;
        int rightX = wx + 88;
        int rightW = (cardX + cardW - 8) - rightX;
        if (t >= 0.15f) {
            drawBevelPanel(g, cardX, cardY, cardW, cardH,
                    VisionGuiTheme.BG_PANEL,
                    VisionGuiTheme.BEVEL_LIGHT,
                    VisionGuiTheme.BEVEL_SHADOW,
                    VisionGuiTheme.BORDER_OUTER);

            // Clean header aligned beside the rank stamp + neutral 1px horizontal divider
            int headerX = rightX + 36;
            int maxHeaderW = (rightX + rightW) - headerX;
            String headerText = Component.translatable(
                    rank == ModificationStationBlockEntity.RANK_S
                            ? "gui.vision_goggles.minigame.complete_perfect"
                            : "gui.vision_goggles.minigame.complete"
            ).getString();
            float headerScale = Math.min(0.74f, (maxHeaderW - 2.0f) / Math.max(1, font.width(headerText)));
            g.pose().pushPose();
            g.pose().translate(headerX, wy + 24, 50.0f);
            g.pose().scale(headerScale, headerScale, 1.0f);
            g.drawString(font, headerText, 0, 0, VisionGuiTheme.TEXT_PRIMARY, true);
            g.pose().popPose();

            String subText = Component.translatable("gui.vision_goggles.minigame.reveal.ready").getString();
            float subScale = Math.min(0.64f, (maxHeaderW - 2.0f) / Math.max(1, font.width(subText)));
            g.pose().pushPose();
            g.pose().translate(headerX, wy + 35, 50.0f);
            g.pose().scale(subScale, subScale, 1.0f);
            g.drawString(font, subText, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
            g.pose().popPose();

            // Neutral 1px horizontal divider between header/stamp and stat rows
            g.fill(rightX, wy + 52, rightX + rightW, wy + 53, VisionGuiTheme.BEVEL_SHADOW);
        }

        // 0.15–0.80s: Result item at 4x scale with Ease.outBack, gentle sin float & +-5 deg tilt
        if (t >= 0.15f) {
            float itemP = Ease.clamp01((t - 0.15f) / 0.65f);
            float itemScale = 4.0f * Ease.outBack(itemP);
            float floatY = (float) Math.sin(t * 3.8f) * 2.4f;
            float tiltDeg = (float) Math.sin(t * 2.5f) * 5.0f;
            int itemCx = wx + 48;
            int itemCy = wy + 57;

            // Neutral recessed inventory showcase slot under item
            drawRecessedBox(g, itemCx - 32, itemCy - 32, 64, 64, VisionGuiTheme.BG_INSET);

            if (resultIcon != null && !resultIcon.isEmpty() && itemScale > 0.05f) {
                g.pose().pushPose();
                g.pose().translate(itemCx, itemCy + floatY, 40.0f);
                g.pose().mulPose(Axis.ZP.rotationDegrees(tiltDeg));
                g.pose().scale(itemScale, itemScale, 1.0f);
                g.renderItem(resultIcon, -8, -8);
                g.pose().popPose();
            }

            // 0.50–1.20s: Diagonal white sheen sweep clipped with enableScissor
            if (t >= 0.50f && t <= 1.20f) {
                float sheenP = Ease.inOutSine((t - 0.50f) / 0.70f);
                int boxL = itemCx - 31;
                int boxT = itemCy - 31;
                int boxR = itemCx + 31;
                int boxB = itemCy + 31;
                g.enableScissor(boxL, boxT, boxR, boxB);
                int sweepStart = boxL - 28 + Math.round(sheenP * 116.0f);
                for (int row = 0; row < 62; row += 2) {
                    int sx = sweepStart - (row / 2);
                    g.fill(sx, boxT + row, sx + 10, boxT + row + 2, 0x66FFFFFF);
                    g.fill(sx + 3, boxT + row, sx + 6, boxT + row + 2, 0x99FFFFFF);
                }
                g.disableScissor();
            }
        }

        // 0.90–1.50s: Rank stamp (rank_stamps.png, 128x32 -> 4x 32x32: S=0, A=1, B=2, C=3)
        if (t >= 0.90f) {
            float dropP = Ease.outCubic((t - 0.90f) / 0.12f);
            float stampScale = 2.4f - 1.4f * dropP;
            int stampCx = rightX + 16;
            int stampCy = wy + 33;
            int colIdx = Math.max(0, Math.min(3, 3 - rank));

            g.pose().pushPose();
            g.pose().translate(stampCx, stampCy, 60.0f);
            g.pose().scale(stampScale, stampScale, 1.0f);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, Math.min(1.0f, dropP * 1.4f));
            g.blit(TEX_RANK_STAMPS, -16, -16, 32, 32, colIdx * 32.0f, 0.0f, 32, 32, 128, 32);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            g.pose().popPose();
        }

        // 1.20–2.40s: 3 staggered stat rows (0.12s offset each), tightened beneath divider
        int statX = rightX;
        int statW = rightW;
        if (t >= 1.20f) {
            float p0 = Ease.outCubic((t - 1.20f) / 0.55f);
            int targetPct = Math.round(ModificationStationBlockEntity.batteryRatioForRank((byte) rank) * 100.0f);
            int curPct = Math.round(targetPct * p0);
            String row0Key = hasBatteryProfile()
                    ? "gui.vision_goggles.minigame.reveal.charge"
                    : "gui.vision_goggles.minigame.reveal.integrity";
            String line0 = Component.translatable(row0Key, curPct).getString();
            drawRevealStatRow(g, font, statX, wy + 59, statW, line0, accent, p0);
        }
        if (t >= 1.32f) {
            float p1 = Ease.outCubic((t - 1.32f) / 0.30f);
            int req = Math.max(1, profile.requiredCalibrations());
            String line1;
            if (mechanic != null && mechanic.handlesStep(Step.CALIBRATE)) {
                int accPct = Math.max(0, Math.min(100, (int) Math.round(mechanic.getAccuracy() * 100.0)));
                line1 = Component.translatable("gui.vision_goggles.minigame.reveal.accuracy_pct", accPct).getString();
            } else {
                line1 = Component.translatable("gui.vision_goggles.minigame.reveal.accuracy", perfectHits, req).getString();
            }
            drawRevealStatRow(g, font, statX, wy + 71, statW, line1, VisionGuiTheme.TEXT_PRIMARY, p1);
        }
        if (t >= 1.44f) {
            float p2 = Ease.outCubic((t - 1.44f) / 0.30f);
            String timeStr = String.format(Locale.ROOT, "%.1f", assemblyDurationSeconds);
            String line2 = Component.translatable("gui.vision_goggles.minigame.reveal.time", timeStr).getString();
            drawRevealStatRow(g, font, statX, wy + 83, statW, line2, VisionGuiTheme.TEXT_MUTED, p2);
        }
        if (t >= 1.56f && shouldShowOrdnanceYieldBonus()) {
            float p3 = Ease.outCubic((t - 1.56f) / 0.30f);
            String bonusLine = Component.translatable("gui.vision_goggles.minigame.ordnance.yield_bonus").getString();
            drawRevealStatRow(g, font, statX, wy + 95, statW, bonusLine, VisionGuiTheme.ACCENT_WARN, p3);
        }

        // Gentle blinking "Click to continue" prompt after skip threshold (0.80s)
        if (t >= REVEAL_SKIP_THRESHOLD_SECONDS) {
            float blink = 0.55f + 0.45f * (float) Math.sin((t - REVEAL_SKIP_THRESHOLD_SECONDS) * 5.0f);
            int alpha = Math.max(40, Math.min(255, Math.round(blink * 255.0f)));
            Component cont = Component.translatable("gui.vision_goggles.minigame.reveal.continue");
            g.pose().pushPose();
            g.pose().translate(wx + WORK_W * 0.5f, wy + WORK_H - 18, 70.0f);
            g.pose().scale(0.72f, 0.72f, 1.0f);
            g.drawCenteredString(font, cont, 0, 0, (alpha << 24) | 0x00E8F2FC);
            g.pose().popPose();
        }
    }

    private static void drawRevealStatRow(GuiGraphics g, Font font, int x, int y, int maxW, String text, int colorRgb, float progress) {
        int slideOffset = Math.round((1.0f - Ease.clamp01(progress)) * 10.0f);
        int alpha = Math.max(24, Math.min(255, Math.round(Ease.clamp01(progress) * 255.0f)));
        int col = (alpha << 24) | (colorRgb & 0x00FFFFFF);
        float scale = Math.min(0.74f, (maxW - 4.0f) / Math.max(1, font.width(text)));
        g.pose().pushPose();
        g.pose().translate(x + slideOffset, y, 50.0f);
        g.pose().scale(scale, scale, 1.0f);
        g.drawString(font, text, 0, 0, col, true);
        g.pose().popPose();
    }

    private void renderFooter(GuiGraphics g, Font font, int mx, int my) {
        if (step == Step.COMPLETE) {
            return;
        }
        Component mechanicHint = (mechanic != null && (step == Step.SOLDER || step == Step.CALIBRATE))
                ? mechanic.getFooterHint(step)
                : null;
        Component hintComp = (mechanicHint != null) ? mechanicHint : switch (step) {
            case ASSEMBLE -> (!chassisPlaced && chassisPieceIndex >= 0)
                    ? Component.translatable("gui.vision_goggles.minigame.hint.place_chassis")
                    : Component.translatable("gui.vision_goggles.minigame.hint.assemble",
                            Math.max(1, pieces.size() - (chassisPieceIndex >= 0 ? 1 : 0)));
            case SOLDER -> switch (profile.type()) {
                case DRONE -> Component.translatable("gui.vision_goggles.minigame.hint.rotors");
                case DATALINK -> isDatalinkSyncPhase()
                        ? Component.translatable("gui.vision_goggles.minigame.hint.sync")
                        : Component.translatable("gui.vision_goggles.minigame.hint.connect");
                default -> (activeSolderTool == SolderTool.FLUX)
                        ? Component.translatable("gui.vision_goggles.minigame.hint.flux")
                        : Component.translatable("gui.vision_goggles.minigame.hint.solder");
            };
            case CALIBRATE -> switch (profile.type()) {
                case DRONE -> Component.translatable("gui.vision_goggles.minigame.hint.telemetry");
                case DATALINK, ANTENNA -> Component.translatable("gui.vision_goggles.minigame.hint.frequency");
                default -> Component.translatable("gui.vision_goggles.minigame.hint.calibrate");
            };
            case COMPLETE -> Component.empty();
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
        g.drawString(font, hintComp, 0, 0, VisionGuiTheme.TEXT_PRIMARY, true);
        g.pose().popPose();

        if (step != Step.COMPLETE) {
            g.pose().pushPose();
            g.pose().translate(mx + MODAL_W - 10, my + MODAL_H - 15, 0);
            g.pose().scale(escScale, escScale, 1.0f);
            int w = font.width(esc);
            g.drawString(font, esc, -w, 0, VisionGuiTheme.TEXT_MUTED, true);
            g.pose().popPose();
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private boolean hasBatteryProfile() {
        return profile.type() == AssemblyMinigameType.GOGGLES
                || profile.type() == AssemblyMinigameType.FLASHLIGHT;
    }

    boolean shouldShowOrdnanceYieldBonus() {
        if (profile.type() != AssemblyMinigameType.ORDNANCE || getRank() != AssemblyRank.S) {
            return false;
        }
        try {
            return ModConfig.common != null && ModConfig.common.ordnanceYieldBonus;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private boolean isInsideWorkArea(float lx, float ly) {
        return lx >= WORK_X && lx <= WORK_X + WORK_W && ly >= WORK_Y && ly <= WORK_Y + WORK_H;
    }

    private static boolean isPointInBox(int px, int py, int x, int y, int w, int h) {
        return px >= x && px <= x + w && py >= y && py <= y + h;
    }

    private void spawnSparks(float x, float y, int count, int color) {
        fx.burst(x, y, count, 22.0f, 52.0f, 0.35f, 2.5f, 1.0f, color, color, GuiFx.Shape.PIXEL, 0.92f, 90.0f);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String safeTranslate(String key, String fallback, Object... args) {
        try {
            String s = (args.length == 0)
                    ? Component.translatable(key).getString()
                    : Component.translatable(key, args).getString();
            if (s != null && !s.isEmpty() && !s.equals(key)) {
                return s;
            }
        } catch (Throwable ignored) {
        }
        return (args.length == 0) ? fallback : String.format(Locale.ROOT, fallback, args);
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
