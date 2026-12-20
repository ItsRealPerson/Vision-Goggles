package dev.itsrealperson.vision_goggles.client.gui.minigame;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_core.client.gui.VisionGuiTheme;
import dev.itsrealperson.vision_core.client.gui.minigame.Ease;
import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import dev.itsrealperson.vision_core.client.gui.minigame.ScreenShake;
import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import dev.itsrealperson.vision_goggles.registry.ModSounds;
import dev.itsrealperson.vision_goggles.util.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * Minigame A4: Optical Lens Polishing for optional manual lens repair
 * ({@code REPAIR_LENS}) in the Modification Station's Modify tab.
 * <p>
 * Renders a 40px-radius circular optical lens centered inside a 244x184 modal
 * (224x128 work area) at 2x integer pixel scale. 5–7 smudges/scratches of
 * hardness 1..3 are placed deterministically from a seed. Holding LMB and
 * rubbing accumulates progress capped at 160 px/s; continuous rubbing &gt; 1.2s
 * on the same spot overheats the optical coating (+1 mistake, shake, red flash).
 * Zero per-frame allocations in update/render.
 */
public class LensPolishMinigame implements StationMinigame {

    public enum State {
        IDLE,
        PLAYING,
        REVEAL
    }

    public interface SoundPlayer {
        SoundPlayer NOOP = new SoundPlayer() {
            @Override public void playPolishRub(float progressRatio) {}
            @Override public void playSpotClean(int cleanedCount) {}
            @Override public void playOverheat() {}
            @Override public void playRankStamp(int rank) {}
            @Override public void playRevealSting() {}
        };

        void playPolishRub(float progressRatio);
        void playSpotClean(int cleanedCount);
        void playOverheat();
        void playRankStamp(int rank);
        void playRevealSting();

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
                public void playPolishRub(float progressRatio) {
                    float pitch = 0.92f + 0.22f * Ease.clamp01(progressRatio);
                    playUi(resolveOr(ModSounds.MINIGAME_POLISH_RUB, SoundEvents.WOOL_STEP), pitch, 0.48f);
                }

                @Override
                public void playSpotClean(int cleanedCount) {
                    float pitch = 1.00f + 0.08f * Math.max(0, cleanedCount - 1);
                    playUi(resolveOr(ModSounds.MINIGAME_CALIBRATE_HIT, SoundEvents.AMETHYST_BLOCK_CHIME), pitch, 0.65f);
                }

                @Override
                public void playOverheat() {
                    playUi(resolveOr(ModSounds.MINIGAME_FUSE_WRONG, SoundEvents.FIRE_EXTINGUISH), 0.90f, 0.70f);
                }

                @Override
                public void playRankStamp(int rank) {
                    float pitch = 0.88f + Math.max(0, Math.min(3, rank)) * 0.10f;
                    playUi(resolveOr(ModSounds.MINIGAME_RANK_STAMP, SoundEvents.ANVIL_LAND), pitch, 0.78f);
                }

                @Override
                public void playRevealSting() {
                    playUi(resolveOr(ModSounds.MINIGAME_REVEAL_STING, SoundEvents.PLAYER_LEVELUP), 1.0f, 0.65f);
                }
            };
        }
    }

    // Modal & work-area geometry (2x integer scale for 96x96 atlas sprites)
    public static final int MODAL_W = 244;
    public static final int MODAL_H = 184;
    public static final int WORK_X = 10;
    public static final int WORK_Y = 34;
    public static final int WORK_W = 224;
    public static final int WORK_H = 128;

    public static final int ATLAS_SIZE = 96;
    public static final int LENS_TEX_SIZE = 48;
    public static final int SPRITE_SCALE = 2;
    public static final int LENS_DRAW_SIZE = LENS_TEX_SIZE * SPRITE_SCALE; // 96
    public static final float LENS_RADIUS = 40.0f;
    public static final float LENS_CX = WORK_X + WORK_W * 0.5f; // 122
    public static final float LENS_CY = WORK_Y + WORK_H * 0.5f; // 98
    public static final int LENS_DRAW_X = Math.round(LENS_CX) - LENS_DRAW_SIZE / 2; // 74
    public static final int LENS_DRAW_Y = Math.round(LENS_CY) - LENS_DRAW_SIZE / 2; // 50

    // Smudge & cloth sub-sprites in lens_polish.png (12x12 texels -> 24x24 at 2x)
    private static final int SMUDGE_TEX_SIZE = 12;
    private static final int SMUDGE_DRAW_SIZE = SMUDGE_TEX_SIZE * SPRITE_SCALE; // 24
    private static final int CLOTH_TEX_X = 48;
    private static final int CLOTH_TEX_Y = 16;
    private static final int CLOTH_TEX_SIZE = 12;
    private static final int CLOTH_DRAW_SIZE = CLOTH_TEX_SIZE * SPRITE_SCALE; // 24

    // Gameplay constants
    public static final int MIN_SMUDGES = 5;
    public static final int MAX_SMUDGES = 7;
    public static final float SMUDGE_HIT_RADIUS = 12.0f;
    private static final float SMUDGE_HIT_RADIUS_SQ = SMUDGE_HIT_RADIUS * SMUDGE_HIT_RADIUS;
    public static final float MAX_RUB_SPEED = 160.0f; // px/s cap
    public static final float BASE_POLISH_DISTANCE = 56.0f; // px per hardness level (56 / 112 / 168)
    public static final float OVERHEAT_SECONDS = 1.2f;
    public static final float COOL_RATE = 1.15f; // heat-seconds cooled per second
    public static final float TIME_LIMIT_SECONDS = 18.0f;
    public static final float RANK_S_MAX_SECONDS = 10.0f;

    private static final float RUB_SOUND_INTERVAL = 0.18f;
    private static final float RUB_PARTICLE_INTERVAL = 0.14f;
    private static final float REVEAL_MIN_HOLD_SECONDS = 0.35f;
    private static final float REVEAL_AUTO_CLOSE_SECONDS = 4.2f;

    private static final ResourceLocation TEX_LENS_POLISH =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/lens_polish.png");
    private static final ResourceLocation TEX_RANK_STAMPS =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/rank_stamps.png");

    // Pre-allocated lookup tables to guarantee zero per-frame allocations
    private static final String[][] SPOT_COUNTERS = buildSpotCounters();
    private static final String[] BONUS_LABELS = {"+25%", "+30%", "+35%", "+40%"};
    private static final String[] TIME_LABELS = buildTimeLabels();
    private static final int[] LENS_CHORD_HALF_W = buildChordTable(Math.round(LENS_RADIUS));

    private static String[][] buildSpotCounters() {
        String[][] table = new String[MAX_SMUDGES + 1][MAX_SMUDGES + 1];
        for (int total = 0; total <= MAX_SMUDGES; total++) {
            for (int cleaned = 0; cleaned <= total; cleaned++) {
                table[total][cleaned] = cleaned + "/" + total;
            }
        }
        return table;
    }

    private static String[] buildTimeLabels() {
        String[] labels = new String[181];
        for (int i = 0; i <= 180; i++) {
            labels[i] = (i / 10) + "." + (i % 10) + "s";
        }
        return labels;
    }

    private static int[] buildChordTable(int r) {
        int[] halfW = new int[r * 2 + 1];
        for (int dy = -r; dy <= r; dy++) {
            int rem = r * r - dy * dy;
            halfW[dy + r] = (rem > 0) ? (int) Math.floor(Math.sqrt(rem)) : 0;
        }
        return halfW;
    }

    // Zero-alloc per-smudge state arrays
    private final float[] smudgeX = new float[MAX_SMUDGES];
    private final float[] smudgeY = new float[MAX_SMUDGES];
    private final int[] smudgeHardness = new int[MAX_SMUDGES];
    private final float[] smudgeProgress = new float[MAX_SMUDGES];
    private final float[] smudgeHeat = new float[MAX_SMUDGES];
    private final boolean[] smudgeClean = new boolean[MAX_SMUDGES];

    private final GuiFx fx = new GuiFx();
    private final ScreenShake shake = new ScreenShake();
    private final SoundPlayer sound;

    private State state = State.IDLE;
    private boolean active = false;
    private Runnable onComplete = null;
    private boolean completionSent = false;

    private int smudgeCount = MIN_SMUDGES;
    private int cleanedCount = 0;
    private int mistakes = 0;
    private float elapsedSeconds = 0.0f;
    private float finalElapsedSeconds = 0.0f;
    private float revealTimer = 0.0f;
    private byte resultRank = AssemblyRank.C;
    private long lastFrameNanos = 0L;

    // Rubbing input state
    private boolean rubbing = false;
    private float cursorLocalX = LENS_CX;
    private float cursorLocalY = LENS_CY;
    private float pendingMoveDist = 0.0f;
    private float rubSoundCooldown = 0.0f;
    private float rubParticleCooldown = 0.0f;
    private float displayHeatRatio = 0.0f;

    // Cached localized strings (populated once in start() so render() allocates nothing)
    private String cachedTitle = "Optical Lens Polishing";
    private String cachedHint = "Hold LMB and rub smudges gently. Don't overheat!";
    private String cachedCleanWord = "Clean!";
    private String cachedOverheatWord = "Overheated!";
    private String cachedSpotsPrefix = "Spots:";
    private String cachedHeatPrefix = "Heat:";
    private String cachedRevealTitle = "POLISH COMPLETE";
    private String cachedRevealBonusPrefix = "Repair Bonus:";
    private String cachedContinueHint = "Click or press SPACE to continue";
    private String cachedCancelHint = "[ESC] Cancel";

    public LensPolishMinigame() {
        this(SoundPlayer.minecraft());
    }

    public LensPolishMinigame(SoundPlayer sound) {
        this.sound = (sound != null) ? sound : SoundPlayer.NOOP;
    }

    /**
     * Starts a new lens polishing session with the given deterministic seed.
     */
    public void start(long seed, Runnable onComplete) {
        start(seed, readConfigFxLevel(), onComplete);
    }

    /**
     * Starts a new lens polishing session with explicit seed and FX level (for tests).
     */
    public void start(long seed, int fxLevel, Runnable onComplete) {
        this.onComplete = onComplete;
        this.completionSent = false;
        this.active = true;
        this.state = State.PLAYING;
        this.cleanedCount = 0;
        this.mistakes = 0;
        this.elapsedSeconds = 0.0f;
        this.finalElapsedSeconds = 0.0f;
        this.revealTimer = 0.0f;
        this.resultRank = AssemblyRank.C;
        this.lastFrameNanos = System.nanoTime();
        this.rubbing = false;
        this.cursorLocalX = LENS_CX;
        this.cursorLocalY = LENS_CY;
        this.pendingMoveDist = 0.0f;
        this.rubSoundCooldown = 0.0f;
        this.rubParticleCooldown = 0.0f;
        this.displayHeatRatio = 0.0f;

        fx.clear();
        fx.setFxLevel(fxLevel);
        shake.reset();
        shake.setEnabled(fxLevel > 0);

        // Deterministic smudge generation (5..7 smudges, hardness 1..3, spaced inside lens radius)
        long rng = (seed == 0L) ? 0x9E3779B97F4A7C15L : seed;
        rng = xorshift64(rng);
        this.smudgeCount = MIN_SMUDGES + (int) Long.remainderUnsigned(rng, MAX_SMUDGES - MIN_SMUDGES + 1);

        final float maxPlaceR = LENS_RADIUS - 10.0f; // 30px
        final float minSepSq = 15.0f * 15.0f;
        for (int i = 0; i < MAX_SMUDGES; i++) {
            smudgeProgress[i] = 0.0f;
            smudgeHeat[i] = 0.0f;
            smudgeClean[i] = (i >= this.smudgeCount);
            smudgeHardness[i] = 1;
            smudgeX[i] = LENS_CX;
            smudgeY[i] = LENS_CY;
        }

        for (int i = 0; i < this.smudgeCount; i++) {
            rng = xorshift64(rng);
            smudgeHardness[i] = 1 + (int) Long.remainderUnsigned(rng, 3);

            float bestX = LENS_CX;
            float bestY = LENS_CY;
            boolean placed = false;
            for (int attempt = 0; attempt < 28; attempt++) {
                rng = xorshift64(rng);
                float angle = ((rng & 0xFFFFL) / 65535.0f) * 6.2831853f;
                rng = xorshift64(rng);
                float u = ((rng & 0xFFFFL) / 65535.0f);
                float rad = (float) Math.sqrt(u) * maxPlaceR;
                float cx = LENS_CX + (float) Math.cos(angle) * rad;
                float cy = LENS_CY + (float) Math.sin(angle) * rad;

                boolean overlaps = false;
                for (int j = 0; j < i; j++) {
                    float dx = cx - smudgeX[j];
                    float dy = cy - smudgeY[j];
                    if (dx * dx + dy * dy < minSepSq) {
                        overlaps = true;
                        break;
                    }
                }
                bestX = cx;
                bestY = cy;
                if (!overlaps) {
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                // Deterministic ring fallback guarantees clean spacing
                float fallbackAngle = (i * 6.2831853f) / this.smudgeCount;
                bestX = LENS_CX + (float) Math.cos(fallbackAngle) * 22.0f;
                bestY = LENS_CY + (float) Math.sin(fallbackAngle) * 22.0f;
            }
            smudgeX[i] = bestX;
            smudgeY[i] = bestY;
        }

        cacheLocalizedStrings();
    }

    private void cacheLocalizedStrings() {
        cachedTitle = tr("gui.vision_goggles.minigame.lens.title", "Optical Lens Polishing");
        cachedHint = tr("gui.vision_goggles.minigame.lens.hint", "Hold LMB and rub smudges gently. Don't overheat!");
        cachedCleanWord = tr("gui.vision_goggles.minigame.lens.clean", "Clean!");
        cachedOverheatWord = tr("gui.vision_goggles.minigame.lens.overheated", "Overheated!");
        cachedSpotsPrefix = tr("gui.vision_goggles.minigame.lens.spots", "Spots:");
        cachedHeatPrefix = tr("gui.vision_goggles.minigame.lens.heat", "Heat:");
        cachedRevealTitle = tr("gui.vision_goggles.minigame.lens.reveal_title", "POLISH COMPLETE");
        cachedRevealBonusPrefix = tr("gui.vision_goggles.minigame.lens.reveal_bonus", "Repair Bonus:");
        cachedContinueHint = tr("gui.vision_goggles.minigame.reveal.continue", "Click or press SPACE to continue");
        cachedCancelHint = tr("gui.vision_goggles.minigame.cancel_hint", "[ESC] Cancel");
    }

    private static String tr(String key, String fallback) {
        try {
            String s = Component.translatable(key).getString();
            return (s != null && !s.isEmpty() && !s.equals(key)) ? s : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int readConfigFxLevel() {
        try {
            return ModConfig.getMinigameFx();
        } catch (Throwable ignored) {
            return 2;
        }
    }

    private static long xorshift64(long x) {
        x ^= (x << 13);
        x ^= (x >>> 7);
        x ^= (x << 17);
        return x;
    }

    public static float requiredDistanceForHardness(int hardness) {
        return BASE_POLISH_DISTANCE * Math.max(1, Math.min(3, hardness));
    }

    /**
     * Pure rank calculator for Minigame A4:
     * <ul>
     *   <li>S: all smudges clean, 0 mistakes, {@code elapsedSeconds <= 10.0f}</li>
     *   <li>A: all smudges clean, {@code mistakes <= 1}</li>
     *   <li>B: {@code cleanedCount / smudgeCount >= 0.70}</li>
     *   <li>C: otherwise</li>
     * </ul>
     */
    public static byte computeRank(int cleanedCount, int totalSmudges, int mistakes, float elapsedSeconds) {
        if (totalSmudges <= 0) {
            return AssemblyRank.C;
        }
        if (cleanedCount >= totalSmudges && mistakes == 0 && elapsedSeconds <= RANK_S_MAX_SECONDS) {
            return AssemblyRank.S;
        }
        if (cleanedCount >= totalSmudges && mistakes <= 1) {
            return AssemblyRank.A;
        }
        if (cleanedCount * 100 >= totalSmudges * 70) {
            return AssemblyRank.B;
        }
        return AssemblyRank.C;
    }

    /**
     * Advances simulation by {@code dt} seconds (zero per-frame allocations).
     */
    public void update(float dt) {
        if (!active || dt <= 0.0f) {
            return;
        }
        float clampedDt = Math.min(dt, 0.1f);
        fx.update(clampedDt);
        shake.update(clampedDt);
        if (rubSoundCooldown > 0.0f) {
            rubSoundCooldown = Math.max(0.0f, rubSoundCooldown - clampedDt);
        }
        if (rubParticleCooldown > 0.0f) {
            rubParticleCooldown = Math.max(0.0f, rubParticleCooldown - clampedDt);
        }

        if (state == State.PLAYING) {
            elapsedSeconds += clampedDt;

            // Cap effective rubbing speed at MAX_RUB_SPEED (160 px/s)
            float maxDist = MAX_RUB_SPEED * clampedDt;
            float effectiveDist = Math.min(pendingMoveDist, maxDist);
            pendingMoveDist = 0.0f;

            int activeSpot = rubbing ? findActiveSmudgeAt(cursorLocalX, cursorLocalY) : -1;

            if (activeSpot >= 0) {
                // Cool all other spots while focusing on activeSpot
                for (int i = 0; i < smudgeCount; i++) {
                    if (i != activeSpot && smudgeHeat[i] > 0.0f) {
                        smudgeHeat[i] = Math.max(0.0f, smudgeHeat[i] - COOL_RATE * clampedDt);
                    }
                }

                // Accumulate polish progress proportional to speed-capped rub distance
                if (effectiveDist > 0.01f) {
                    float req = requiredDistanceForHardness(smudgeHardness[activeSpot]);
                    smudgeProgress[activeSpot] = Math.min(1.0f, smudgeProgress[activeSpot] + (effectiveDist / req));

                    if (rubSoundCooldown <= 0.0f) {
                        sound.playPolishRub(smudgeProgress[activeSpot]);
                        rubSoundCooldown = RUB_SOUND_INTERVAL;
                    }
                    if (rubParticleCooldown <= 0.0f && fx.getFxLevel() >= 2) {
                        fx.burst(cursorLocalX, cursorLocalY, 2, 0xFFD9F4FF);
                        rubParticleCooldown = RUB_PARTICLE_INTERVAL;
                    }
                }

                // Coating heat builds during continuous rubbing on the same spot
                smudgeHeat[activeSpot] += clampedDt;

                if (smudgeProgress[activeSpot] >= 1.0f) {
                    smudgeClean[activeSpot] = true;
                    smudgeProgress[activeSpot] = 1.0f;
                    smudgeHeat[activeSpot] = 0.0f;
                    cleanedCount++;

                    float sx = smudgeX[activeSpot];
                    float sy = smudgeY[activeSpot];
                    fx.burst(sx, sy, 14, 0xFFA6EEFF);
                    fx.ring(sx, sy, 4.0f, 18.0f, 0.35f, VisionGuiTheme.ACCENT_OK);
                    fx.floatText(sx, sy - 8.0f, cachedCleanWord, VisionGuiTheme.ACCENT_OK, 0.72f);
                    sound.playSpotClean(cleanedCount);

                    if (cleanedCount >= smudgeCount) {
                        enterReveal();
                    }
                } else if (smudgeHeat[activeSpot] > OVERHEAT_SECONDS) {
                    mistakes++;
                    smudgeHeat[activeSpot] = 0.0f;
                    float sx = smudgeX[activeSpot];
                    float sy = smudgeY[activeSpot];
                    shake.trigger(1.8f, 0.22f);
                    fx.flash(0.32f, 0.20f, 0x00D9534F);
                    fx.floatText(sx, sy - 8.0f, cachedOverheatWord, VisionGuiTheme.ACCENT_DANGER, 0.80f);
                    sound.playOverheat();
                }
            } else {
                // Outside smudges or not rubbing: cool all smudges smoothly, no progress
                for (int i = 0; i < smudgeCount; i++) {
                    if (smudgeHeat[i] > 0.0f) {
                        smudgeHeat[i] = Math.max(0.0f, smudgeHeat[i] - COOL_RATE * clampedDt);
                    }
                }
            }

            // Track max heat ratio for HUD bar
            float maxHeat = 0.0f;
            for (int i = 0; i < smudgeCount; i++) {
                if (!smudgeClean[i] && smudgeHeat[i] > maxHeat) {
                    maxHeat = smudgeHeat[i];
                }
            }
            displayHeatRatio = Ease.clamp01(maxHeat / OVERHEAT_SECONDS);

            if (state == State.PLAYING && elapsedSeconds >= TIME_LIMIT_SECONDS) {
                elapsedSeconds = TIME_LIMIT_SECONDS;
                enterReveal();
            }
        } else if (state == State.REVEAL) {
            revealTimer += clampedDt;
            if (revealTimer >= REVEAL_AUTO_CLOSE_SECONDS) {
                finishAndClose();
            }
        }
    }

    private int findActiveSmudgeAt(float lx, float ly) {
        int best = -1;
        float bestDistSq = SMUDGE_HIT_RADIUS_SQ;
        for (int i = 0; i < smudgeCount; i++) {
            if (smudgeClean[i]) continue;
            float dx = lx - smudgeX[i];
            float dy = ly - smudgeY[i];
            float d2 = dx * dx + dy * dy;
            if (d2 <= bestDistSq) {
                bestDistSq = d2;
                best = i;
            }
        }
        return best;
    }

    private void enterReveal() {
        if (state != State.PLAYING) {
            return;
        }
        state = State.REVEAL;
        rubbing = false;
        finalElapsedSeconds = Math.min(elapsedSeconds, TIME_LIMIT_SECONDS);
        resultRank = computeRank(cleanedCount, smudgeCount, mistakes, finalElapsedSeconds);
        revealTimer = 0.0f;

        sound.playRankStamp(resultRank);
        sound.playRevealSting();
        if (resultRank == AssemblyRank.S) {
            fx.burst(MODAL_W * 0.5f, WORK_Y + 46.0f, 18, VisionGuiTheme.ACCENT_WARN);
        } else if (resultRank == AssemblyRank.A) {
            fx.burst(MODAL_W * 0.5f, WORK_Y + 46.0f, 12, VisionGuiTheme.ACCENT_OK);
        }
    }

    private void finishAndClose() {
        if (!active) {
            return;
        }
        active = false;
        state = State.IDLE;
        rubbing = false;
        if (!completionSent && onComplete != null) {
            completionSent = true;
            onComplete.run();
        }
    }

    @Override
    public boolean isActive() {
        return active;
    }

    @Override
    public void cancel() {
        active = false;
        state = State.IDLE;
        rubbing = false;
        onComplete = null;
        fx.clear();
        shake.reset();
    }

    @Override
    public byte getRankByte() {
        return resultRank;
    }

    @Override
    public int getModalX(int screenW) {
        return (screenW - MODAL_W) / 2;
    }

    @Override
    public int getModalY(int screenH) {
        return (screenH - MODAL_H) / 2;
    }

    @Override
    public int getModalWidth() {
        return MODAL_W;
    }

    @Override
    public int getModalHeight() {
        return MODAL_H;
    }

    // ─── Test / inspection getters ────────────────────────────────────────────

    public State getState() {
        return state;
    }

    public int getSmudgeCount() {
        return smudgeCount;
    }

    public int getCleanedCount() {
        return cleanedCount;
    }

    public int getMistakes() {
        return mistakes;
    }

    public float getElapsedSeconds() {
        return elapsedSeconds;
    }

    public float getRemainingSeconds() {
        return Math.max(0.0f, TIME_LIMIT_SECONDS - elapsedSeconds);
    }

    public float getSmudgeX(int index) {
        return smudgeX[index];
    }

    public float getSmudgeY(int index) {
        return smudgeY[index];
    }

    public int getSmudgeHardness(int index) {
        return smudgeHardness[index];
    }

    public float getSmudgeProgress(int index) {
        return smudgeProgress[index];
    }

    public float getSmudgeHeat(int index) {
        return smudgeHeat[index];
    }

    public boolean isSmudgeClean(int index) {
        return index >= 0 && index < smudgeCount && smudgeClean[index];
    }

    public float getClarity() {
        return (smudgeCount > 0) ? ((float) cleanedCount / smudgeCount) : 1.0f;
    }

    // ─── Input handling ───────────────────────────────────────────────────────

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active || button != 0) {
            return active;
        }
        float lx = (float) (mouseX - getModalX(screenW));
        float ly = (float) (mouseY - getModalY(screenH));
        cursorLocalX = lx;
        cursorLocalY = ly;

        if (state == State.REVEAL) {
            if (revealTimer >= REVEAL_MIN_HOLD_SECONDS) {
                finishAndClose();
            }
            return true;
        }

        if (state == State.PLAYING) {
            rubbing = true;
            pendingMoveDist = 0.0f;
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active) return false;
        float lx = (float) (mouseX - getModalX(screenW));
        float ly = (float) (mouseY - getModalY(screenH));
        if (state == State.PLAYING && button == 0) {
            rubbing = true;
            float dx = lx - cursorLocalX;
            float dy = ly - cursorLocalY;
            pendingMoveDist += (float) Math.sqrt(dx * dx + dy * dy);
        }
        cursorLocalX = lx;
        cursorLocalY = ly;
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active) return false;
        if (button == 0) {
            rubbing = false;
            pendingMoveDist = 0.0f;
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!active) return false;
        // ESC cancels cleanly without affecting the fast path
        if (keyCode == 256) {
            cancel();
            return true;
        }
        // SPACE or ENTER confirms reveal screen
        if (state == State.REVEAL && (keyCode == 32 || keyCode == 257 || keyCode == 335)) {
            if (revealTimer >= REVEAL_MIN_HOLD_SECONDS) {
                finishAndClose();
            }
            return true;
        }
        return true;
    }

    // ─── Rendering (zero per-frame allocations) ───────────────────────────────

    @Override
    public void render(GuiGraphics g, Font font, int mouseX, int mouseY, int screenW, int screenH) {
        if (!active) return;

        long now = System.nanoTime();
        float dt = (lastFrameNanos == 0L) ? 0.016f : (now - lastFrameNanos) * 1.0e-9f;
        lastFrameNanos = now;

        int baseX = getModalX(screenW);
        int baseY = getModalY(screenH);
        float lx = mouseX - baseX;
        float ly = mouseY - baseY;
        if (!rubbing) {
            cursorLocalX = lx;
            cursorLocalY = ly;
        }
        update(dt);
        if (!active) return;

        g.pose().pushPose();
        g.pose().translate(0, 0, 350);
        try {
        // Dim backdrop behind modal
        g.fill(0, 0, screenW, screenH, 0x900A0C0F);

        int mx = baseX + Math.round(shake.getOffsetX());
        int my = baseY + Math.round(shake.getOffsetY());

        // Outer beveled workstation frame
        VisionGuiTheme.drawBeveledPanel(g, mx, my, MODAL_W, MODAL_H);
        // Header strip
        g.fill(mx + 4, my + 4, mx + MODAL_W - 4, my + 20, VisionGuiTheme.BG_INSET);
        g.drawString(font, cachedTitle, mx + 8, my + 8, VisionGuiTheme.TEXT_PRIMARY, true);

        // Status strip (Spots cleaned + Heat gauge + Countdown ring)
        renderStatusBar(g, font, mx, my);

        // Recessed work area
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        VisionGuiTheme.drawRecessedBox(g, wx - 1, wy - 1, WORK_W + 2, WORK_H + 2);

        // Draw optical lens (48x48 @ 2x integer scale = 96x96)
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_LENS_POLISH, mx + LENS_DRAW_X, my + LENS_DRAW_Y,
                LENS_DRAW_SIZE, LENS_DRAW_SIZE,
                0.0f, 0.0f, LENS_TEX_SIZE, LENS_TEX_SIZE, ATLAS_SIZE, ATLAS_SIZE);

        // Clarity haze & concentric clarity rings
        renderLensClarity(g, mx, my);

        // Uncleaned smudges with hardness sprite, progress bar, and heat warning ring
        renderSmudges(g, mx, my);

        // Polishing cloth following cursor
        if (state == State.PLAYING) {
            renderClothCursor(g, mx, my);
        }

        // Particles, expanding rings, floating texts & overheat flash
        fx.render(g, mx, my, font);
        fx.renderFlash(g, wx, wy, WORK_W, WORK_H);

        // Bottom hint strip
        g.pose().pushPose();
        g.pose().translate(mx + 8, my + MODAL_H - 13, 0);
        g.pose().scale(0.75f, 0.75f, 1.0f);
        g.drawString(font, cachedHint, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
        g.pose().popPose();

        // Compact Reveal overlay or Cancel hint
        if (state == State.REVEAL) {
            renderRevealOverlay(g, font, mx, my);
        } else {
            g.pose().pushPose();
            g.pose().translate(mx + MODAL_W - 6, my + 8, 0);
            g.pose().scale(0.72f, 0.72f, 1.0f);
            int cancelW = font.width(cachedCancelHint);
            g.drawString(font, cachedCancelHint, -cancelW, 0, VisionGuiTheme.TEXT_MUTED, true);
            g.pose().popPose();
        }
        } finally {
            g.pose().popPose();
        }
    }

    private void renderStatusBar(GuiGraphics g, Font font, int mx, int my) {
        int barY = my + 22;

        // Spots cleaned counter
        g.pose().pushPose();
        g.pose().translate(mx + 10, barY + 2, 0);
        g.pose().scale(0.78f, 0.78f, 1.0f);
        g.drawString(font, cachedSpotsPrefix, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
        int pw = font.width(cachedSpotsPrefix) + 4;
        int cIdx = Math.max(0, Math.min(smudgeCount, cleanedCount));
        String spotsStr = SPOT_COUNTERS[smudgeCount][cIdx];
        g.drawString(font, spotsStr, pw, 0, VisionGuiTheme.ACCENT_OK, true);
        g.pose().popPose();

        // Coating heat bar (center)
        int heatLabelX = mx + 82;
        g.pose().pushPose();
        g.pose().translate(heatLabelX, barY + 2, 0);
        g.pose().scale(0.78f, 0.78f, 1.0f);
        g.drawString(font, cachedHeatPrefix, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
        g.pose().popPose();

        int barX = mx + 114;
        int barW = 54;
        g.fill(barX, barY + 2, barX + barW, barY + 8, VisionGuiTheme.BORDER_OUTER);
        g.fill(barX + 1, barY + 3, barX + barW - 1, barY + 7, VisionGuiTheme.BG_INSET);
        int fillW = Math.round((barW - 2) * displayHeatRatio);
        if (fillW > 0) {
            int heatCol = (displayHeatRatio >= 0.75f) ? VisionGuiTheme.ACCENT_DANGER
                    : (displayHeatRatio >= 0.45f ? VisionGuiTheme.ACCENT_WARN : VisionGuiTheme.ACCENT_INFO);
            g.fill(barX + 1, barY + 3, barX + 1 + fillW, barY + 7, heatCol);
        }

        // Countdown ring + remaining seconds (right)
        float rem = getRemainingSeconds();
        float frac = Ease.clamp01(rem / TIME_LIMIT_SECONDS);
        int ringCol = (rem <= 5.0f) ? VisionGuiTheme.ACCENT_DANGER
                : (rem <= 10.0f ? VisionGuiTheme.ACCENT_WARN : VisionGuiTheme.ACCENT_INFO);
        int ringCx = mx + MODAL_W - 18;
        int ringCy = barY + 5;
        drawCountdownRing(g, ringCx, ringCy, 5, frac, ringCol);

        int tenths = Math.max(0, Math.min(180, Math.round(rem * 10.0f)));
        String timeStr = TIME_LABELS[tenths];
        g.pose().pushPose();
        g.pose().translate(ringCx - 8, barY + 2, 0);
        g.pose().scale(0.78f, 0.78f, 1.0f);
        int tw = font.width(timeStr);
        g.drawString(font, timeStr, -tw, 0, ringCol, true);
        g.pose().popPose();
    }

    private void renderLensClarity(GuiGraphics g, int mx, int my) {
        int cx = mx + Math.round(LENS_CX);
        int cy = my + Math.round(LENS_CY);
        float clarity = getClarity();
        int r = Math.round(LENS_RADIUS);

        // Blurry haze overlay fades out smoothly as lens becomes clean
        int hazeAlpha = Math.round((1.0f - clarity) * 105.0f);
        if (hazeAlpha > 3) {
            int hazeCol = (hazeAlpha << 24) | 0x008A9BA8;
            for (int dy = -r + 2; dy <= r - 2; dy += 2) {
                int hw = LENS_CHORD_HALF_W[dy + r];
                if (hw > 1) {
                    g.fill(cx - hw, cy + dy, cx + hw, cy + dy + 2, hazeCol);
                }
            }
        }

        // Concentric clarity rings intensify as smudges are cleared
        int ringAlpha = 35 + Math.round(clarity * 135.0f);
        int ringCol1 = (ringAlpha << 24) | 0x007CE8F5;
        int ringCol2 = ((ringAlpha * 2 / 3) << 24) | 0x00B8F6FF;
        drawPixelRing(g, cx, cy, 14, ringCol2);
        drawPixelRing(g, cx, cy, 26, ringCol1);
        drawPixelRing(g, cx, cy, 37, ringCol2);
    }

    private void renderSmudges(GuiGraphics g, int mx, int my) {
        for (int i = 0; i < smudgeCount; i++) {
            if (smudgeClean[i]) continue;
            int sx = mx + Math.round(smudgeX[i]);
            int sy = my + Math.round(smudgeY[i]);
            float remain = Ease.clamp01(1.0f - smudgeProgress[i]);
            int u = 48 + (smudgeHardness[i] - 1) * SMUDGE_TEX_SIZE;

            RenderSystem.enableBlend();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 0.25f + 0.75f * remain);
            g.blit(TEX_LENS_POLISH, sx - SMUDGE_DRAW_SIZE / 2, sy - SMUDGE_DRAW_SIZE / 2,
                    SMUDGE_DRAW_SIZE, SMUDGE_DRAW_SIZE,
                    (float) u, 0.0f, SMUDGE_TEX_SIZE, SMUDGE_TEX_SIZE, ATLAS_SIZE, ATLAS_SIZE);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

            // Heat ring warning around smudge when coating heats up
            float heatFrac = Ease.clamp01(smudgeHeat[i] / OVERHEAT_SECONDS);
            if (heatFrac > 0.20f) {
                int heatAlpha = Math.min(240, Math.round(heatFrac * 240.0f));
                int heatRgb = (heatFrac >= 0.75f) ? 0x00FF3B30
                        : (heatFrac >= 0.45f ? 0x00FFAE2B : 0x004CC9C0);
                drawPixelRing(g, sx, sy, 11, (heatAlpha << 24) | heatRgb);
            }

            // Compact progress bar under smudge when partially polished
            if (smudgeProgress[i] > 0.02f) {
                int pbX = sx - 8;
                int pbY = sy + 10;
                g.fill(pbX, pbY, pbX + 16, pbY + 3, VisionGuiTheme.BORDER_OUTER);
                int filled = Math.round(14.0f * smudgeProgress[i]);
                if (filled > 0) {
                    g.fill(pbX + 1, pbY + 1, pbX + 1 + filled, pbY + 2, VisionGuiTheme.ACCENT_OK);
                }
            }
        }
    }

    private void renderClothCursor(GuiGraphics g, int mx, int my) {
        if (cursorLocalX < WORK_X || cursorLocalX > WORK_X + WORK_W
                || cursorLocalY < WORK_Y || cursorLocalY > WORK_Y + WORK_H) {
            return;
        }
        int cx = mx + Math.round(cursorLocalX);
        int cy = my + Math.round(cursorLocalY);
        int bob = rubbing ? 1 : 0;
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, rubbing ? 0.96f : 0.80f);
        g.blit(TEX_LENS_POLISH, cx - CLOTH_DRAW_SIZE / 2, cy - CLOTH_DRAW_SIZE / 2 + bob,
                CLOTH_DRAW_SIZE, CLOTH_DRAW_SIZE,
                (float) CLOTH_TEX_X, (float) CLOTH_TEX_Y,
                CLOTH_TEX_SIZE, CLOTH_TEX_SIZE, ATLAS_SIZE, ATLAS_SIZE);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    private void renderRevealOverlay(GuiGraphics g, Font font, int mx, int my) {
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        g.fill(wx, wy, wx + WORK_W, wy + WORK_H, 0xBB101318);

        int cardW = 176;
        int cardH = 98;
        int cx0 = mx + (MODAL_W - cardW) / 2;
        int cy0 = wy + (WORK_H - cardH) / 2;
        VisionGuiTheme.drawBeveledPanel(g, cx0, cy0, cardW, cardH);

        g.drawCenteredString(font, cachedRevealTitle, cx0 + cardW / 2, cy0 + 8, VisionGuiTheme.ACCENT_INFO);

        int stampColIndex = 3 - Math.max(0, Math.min(3, resultRank));
        float stampT = Ease.outBack(Ease.clamp01(revealTimer / 0.35f));
        float stampScale = 0.5f + 0.5f * stampT;
        int stampCenterX = cx0 + 34;
        int stampCenterY = cy0 + 48;
        g.pose().pushPose();
        g.pose().translate(stampCenterX, stampCenterY, 0);
        g.pose().scale(stampScale, stampScale, 1.0f);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_RANK_STAMPS, -16, -16, 32, 32, stampColIndex * 32.0f, 0.0f, 32, 32, 128, 32);
        g.pose().popPose();

        int infoX = cx0 + 62;
        int rankIdx = Math.max(0, Math.min(3, resultRank));
        int bonusCol = (resultRank == AssemblyRank.S) ? VisionGuiTheme.ACCENT_WARN
                : (resultRank == AssemblyRank.A ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.TEXT_PRIMARY);
        g.drawString(font, cachedRevealBonusPrefix, infoX, cy0 + 26, VisionGuiTheme.TEXT_MUTED, true);
        g.drawString(font, BONUS_LABELS[rankIdx], infoX, cy0 + 37, bonusCol, true);

        g.pose().pushPose();
        g.pose().translate(infoX, cy0 + 52, 0);
        g.pose().scale(0.80f, 0.80f, 1.0f);
        g.drawString(font, cachedSpotsPrefix, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
        int cIdx = Math.max(0, Math.min(smudgeCount, cleanedCount));
        g.drawString(font, SPOT_COUNTERS[smudgeCount][cIdx],
                font.width(cachedSpotsPrefix) + 4, 0, VisionGuiTheme.TEXT_PRIMARY, true);
        int elapsedTenths = Math.max(0, Math.min(180, Math.round(finalElapsedSeconds * 10.0f)));
        g.drawString(font, TIME_LABELS[elapsedTenths], 0, 12, VisionGuiTheme.ACCENT_INFO, true);
        g.pose().popPose();

        if (revealTimer >= REVEAL_MIN_HOLD_SECONDS) {
            g.pose().pushPose();
            g.pose().translate(cx0 + cardW / 2, cy0 + cardH - 13, 0);
            g.pose().scale(0.74f, 0.74f, 1.0f);
            g.drawCenteredString(font, cachedContinueHint, 0, 0, VisionGuiTheme.TEXT_PRIMARY);
            g.pose().popPose();
        }
    }

    private static void drawPixelRing(GuiGraphics g, int cx, int cy, int r, int color) {
        if (r <= 0) return;
        int dx = r;
        int dy = 0;
        int err = 1 - dx;
        while (dx >= dy) {
            g.fill(cx + dx, cy + dy, cx + dx + 1, cy + dy + 1, color);
            g.fill(cx + dy, cy + dx, cx + dy + 1, cy + dx + 1, color);
            g.fill(cx - dy, cy + dx, cx - dy + 1, cy + dx + 1, color);
            g.fill(cx - dx, cy + dy, cx - dx + 1, cy + dy + 1, color);
            g.fill(cx - dx, cy - dy, cx - dx + 1, cy - dy + 1, color);
            g.fill(cx - dy, cy - dx, cx - dy + 1, cy - dx + 1, color);
            g.fill(cx + dy, cy - dx, cx + dy + 1, cy - dx + 1, color);
            g.fill(cx + dx, cy - dy, cx + dx + 1, cy - dy + 1, color);
            dy++;
            if (err < 0) {
                err += 2 * dy + 1;
            } else {
                dx--;
                err += 2 * (dy - dx + 1);
            }
        }
    }

    private static void drawCountdownRing(GuiGraphics g, int cx, int cy, int r, float fraction, int activeColor) {
        final int segments = 16;
        int lit = Math.round(Ease.clamp01(fraction) * segments);
        for (int s = 0; s < segments; s++) {
            double angle = -Math.PI * 0.5 + (s * (Math.PI * 2.0) / segments);
            int px = cx + Math.round((float) Math.cos(angle) * r);
            int py = cy + Math.round((float) Math.sin(angle) * r);
            int col = (s < lit) ? activeColor : VisionGuiTheme.BG_INSET;
            g.fill(px, py, px + 1, py + 1, col);
        }
    }
}
