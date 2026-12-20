package dev.itsrealperson.vision_goggles.client.gui.minigame;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_core.client.gui.VisionGuiTheme;
import dev.itsrealperson.vision_core.client.gui.minigame.Ease;
import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import dev.itsrealperson.vision_core.client.gui.minigame.ScreenShake;
import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import dev.itsrealperson.vision_goggles.recipe.ModifyScenario;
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
 * Minigame A3: Thermal PCB Diagnosis for optional manual electrical repair
 * in the Modification Station's Modify tab.
 * <p>
 * 12 components (4x3) on a 96x64 Jappa PCB rendered at 2x integer scale inside
 * a 244x184 modal (224x128 work area). 3 defective components and 2 warm
 * healthy decoys are chosen deterministically from a seed. The cursor acts as a
 * 15px thermal scanner revealing heat signatures; clicking faults marks them,
 * clicking healthy (or warm decoy) components blows 1 of 3 fuses. Zero
 * per-frame allocations in update/render.
 */
public class PcbDiagnosisMinigame implements StationMinigame {

    public enum State {
        IDLE,
        PLAYING,
        REVEAL
    }

    public interface SoundPlayer {
        SoundPlayer NOOP = new SoundPlayer() {
            @Override public void playScanPing(int foundCount) {}
            @Override public void playFuseWrong() {}
            @Override public void playRankStamp(int rank) {}
            @Override public void playRevealSting() {}
        };

        void playScanPing(int foundCount);
        void playFuseWrong();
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
                public void playScanPing(int foundCount) {
                    float pitch = 0.96f + 0.12f * Math.max(0, foundCount - 1);
                    playUi(resolveOr(ModSounds.MINIGAME_SCAN_PING, SoundEvents.EXPERIENCE_ORB_PICKUP), pitch, 0.72f);
                }

                @Override
                public void playFuseWrong() {
                    playUi(resolveOr(ModSounds.MINIGAME_FUSE_WRONG, SoundEvents.NOTE_BLOCK_BASS.value()), 0.85f, 0.72f);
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

    // Modal & work-area geometry (2x integer scale for 96x64 PCB)
    public static final int MODAL_W = 244;
    public static final int MODAL_H = 184;
    public static final int WORK_X = 10;
    public static final int WORK_Y = 34;
    public static final int WORK_W = 224;
    public static final int WORK_H = 128;
    public static final int PCB_TEX_W = 96;
    public static final int PCB_TEX_H = 64;
    public static final int PCB_SCALE = 2;
    public static final int PCB_W = PCB_TEX_W * PCB_SCALE; // 192
    public static final int PCB_H = PCB_TEX_H * PCB_SCALE; // 128
    public static final int PCB_X = WORK_X + (WORK_W - PCB_W) / 2; // 26
    public static final int PCB_Y = WORK_Y;                         // 34

    // Gameplay constants
    public static final int COLS = 4;
    public static final int ROWS = 3;
    public static final int COMPONENT_COUNT = COLS * ROWS; // 12
    public static final int FAULT_COUNT = 3;
    public static final int WARM_DECOY_COUNT = 2;
    public static final int MAX_FUSES = 3;
    public static final float TIME_LIMIT_SECONDS = 14.0f;
    public static final float RANK_S_MAX_SECONDS = 8.5f;
    public static final float SCANNER_RADIUS = 15.0f;
    private static final float SCANNER_RADIUS_SQ = SCANNER_RADIUS * SCANNER_RADIUS;
    public static final int COMP_HALF_W = 13;
    public static final int COMP_HALF_H = 11;

    private static final float REVEAL_MIN_HOLD_SECONDS = 0.35f;
    private static final float REVEAL_AUTO_CLOSE_SECONDS = 4.2f;

    // Texture coordinates (in 96x64 PCB space) matching pcb_scan.png
    private static final int[] COL_TEX_X = {18, 38, 58, 78};
    private static final int[] ROW_TEX_Y = {16, 32, 48};

    private static final ResourceLocation TEX_PCB_SCAN =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/pcb_scan.png");
    private static final ResourceLocation TEX_RANK_STAMPS =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/rank_stamps.png");

    // Pre-allocated lookup tables to guarantee zero per-frame string allocations
    private static final String[] FOUND_COUNTERS = {"0/3", "1/3", "2/3", "3/3"};
    private static final String[] BONUS_LABELS = {"+35%", "+40%", "+45%", "+50%"};
    private static final String[] TIME_LABELS = buildTimeLabels();

    private static String[] buildTimeLabels() {
        String[] labels = new String[181];
        for (int i = 0; i <= 180; i++) {
            int whole = i / 10;
            int frac = i % 10;
            labels[i] = whole + "." + frac + "s";
        }
        return labels;
    }

    // Zero-alloc component state arrays
    private final float[] compX = new float[COMPONENT_COUNT];
    private final float[] compY = new float[COMPONENT_COUNT];
    private final boolean[] compFaulty = new boolean[COMPONENT_COUNT];
    private final boolean[] compWarmDecoy = new boolean[COMPONENT_COUNT];
    private final boolean[] compMarked = new boolean[COMPONENT_COUNT];
    private final float[] compReveal = new float[COMPONENT_COUNT];
    private final float[] compPhase = new float[COMPONENT_COUNT];
    private final int[] shuffleBuf = new int[COMPONENT_COUNT];

    private final GuiFx fx = new GuiFx();
    private final ScreenShake shake = new ScreenShake();
    private final SoundPlayer sound;

    private State state = State.IDLE;
    private boolean active = false;
    private Runnable onComplete = null;
    private boolean completionSent = false;

    private int foundFaults = 0;
    private int mistakes = 0;
    private float elapsedSeconds = 0.0f;
    private float finalElapsedSeconds = 0.0f;
    private float revealTimer = 0.0f;
    private byte resultRank = AssemblyRank.C;
    private long lastFrameNanos = 0L;

    // Cursor position in modal-local coordinates (for thermal scanner)
    private float cursorLocalX = WORK_X + WORK_W * 0.5f;
    private float cursorLocalY = WORK_Y + WORK_H * 0.5f;

    // Cached localized strings (populated once in start() so render() allocates nothing)
    private String cachedTitle = "PCB Thermal Diagnosis";
    private String cachedHint = "Scan components and click the 3 overheated faults.";
    private String cachedFaultWord = "Fault!";
    private String cachedHealthyWord = "Healthy";
    private String cachedFoundPrefix = "Faults: ";
    private String cachedFusesPrefix = "Fuses: ";
    private String cachedRevealTitle = "DIAGNOSIS COMPLETE";
    private String cachedRevealBonusPrefix = "Repair Bonus: ";
    private String cachedContinueHint = "Click or press SPACE to continue";
    private String cachedCancelHint = "[ESC] Cancel";

    public PcbDiagnosisMinigame() {
        this(SoundPlayer.minecraft());
    }

    public PcbDiagnosisMinigame(SoundPlayer sound) {
        this.sound = (sound != null) ? sound : SoundPlayer.NOOP;
        initComponentPositions();
    }

    private void initComponentPositions() {
        int idx = 0;
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                compX[idx] = PCB_X + COL_TEX_X[c] * PCB_SCALE;
                compY[idx] = PCB_Y + ROW_TEX_Y[r] * PCB_SCALE;
                idx++;
            }
        }
    }

    /**
     * Starts a new PCB thermal diagnosis session with the given deterministic seed.
     */
    public void start(long seed, Runnable onComplete) {
        start(seed, readConfigFxLevel(), onComplete);
    }

    /**
     * Starts a new PCB thermal diagnosis session with explicit seed and FX level (for tests).
     */
    public void start(long seed, int fxLevel, Runnable onComplete) {
        this.onComplete = onComplete;
        this.completionSent = false;
        this.active = true;
        this.state = State.PLAYING;
        this.foundFaults = 0;
        this.mistakes = 0;
        this.elapsedSeconds = 0.0f;
        this.finalElapsedSeconds = 0.0f;
        this.revealTimer = 0.0f;
        this.resultRank = AssemblyRank.C;
        this.lastFrameNanos = System.nanoTime();
        this.cursorLocalX = WORK_X + WORK_W * 0.5f;
        this.cursorLocalY = WORK_Y + WORK_H * 0.5f;

        fx.clear();
        fx.setFxLevel(fxLevel);
        shake.reset();
        shake.setEnabled(fxLevel > 0);

        // Deterministic component fault selection via xorshift64* + Fisher-Yates
        long rng = (seed == 0L) ? 0x9E3779B97F4A7C15L : seed;
        for (int i = 0; i < COMPONENT_COUNT; i++) {
            compFaulty[i] = false;
            compWarmDecoy[i] = false;
            compMarked[i] = false;
            compReveal[i] = 0.0f;
            shuffleBuf[i] = i;
            rng = xorshift64(rng);
            compPhase[i] = ((rng & 0xFFFFL) / 65535.0f) * 6.2831853f;
        }
        for (int i = COMPONENT_COUNT - 1; i > 0; i--) {
            rng = xorshift64(rng);
            int j = (int) (Long.remainderUnsigned(rng, i + 1));
            int tmp = shuffleBuf[i];
            shuffleBuf[i] = shuffleBuf[j];
            shuffleBuf[j] = tmp;
        }
        for (int i = 0; i < FAULT_COUNT; i++) {
            compFaulty[shuffleBuf[i]] = true;
        }
        for (int i = FAULT_COUNT; i < FAULT_COUNT + WARM_DECOY_COUNT; i++) {
            compWarmDecoy[shuffleBuf[i]] = true;
        }

        cacheLocalizedStrings();
    }

    private void cacheLocalizedStrings() {
        cachedTitle = tr("gui.vision_goggles.minigame.pcb.title", "PCB Thermal Diagnosis");
        cachedHint = tr("gui.vision_goggles.minigame.pcb.hint", "Scan components and click the 3 overheated faults.");
        cachedFaultWord = tr("gui.vision_goggles.minigame.pcb.fault", "Fault!");
        cachedHealthyWord = tr("gui.vision_goggles.minigame.pcb.healthy", "Healthy");
        cachedFoundPrefix = tr("gui.vision_goggles.minigame.pcb.found", "Faults:");
        cachedFusesPrefix = tr("gui.vision_goggles.minigame.pcb.fuses", "Fuses:");
        cachedRevealTitle = tr("gui.vision_goggles.minigame.pcb.reveal_title", "DIAGNOSIS COMPLETE");
        cachedRevealBonusPrefix = tr("gui.vision_goggles.minigame.pcb.reveal_bonus", "Repair Bonus:");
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

    /**
     * Pure rank calculator for Minigame A3:
     * <ul>
     *   <li>S: 3 faults found, 0 mistakes, {@code elapsedSeconds <= 8.5f}</li>
     *   <li>A: 3 faults found, {@code mistakes <= 1}</li>
     *   <li>B: {@code foundFaults >= 2}</li>
     *   <li>C: otherwise</li>
     * </ul>
     */
    public static byte computeRank(int foundFaults, int mistakes, float elapsedSeconds) {
        if (foundFaults >= FAULT_COUNT && mistakes == 0 && elapsedSeconds <= RANK_S_MAX_SECONDS) {
            return AssemblyRank.S;
        }
        if (foundFaults >= FAULT_COUNT && mistakes <= 1) {
            return AssemblyRank.A;
        }
        if (foundFaults >= 2) {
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

        if (state == State.PLAYING) {
            elapsedSeconds += clampedDt;
            // Smoothly update per-component thermal scanner reveal
            for (int i = 0; i < COMPONENT_COUNT; i++) {
                float dx = cursorLocalX - compX[i];
                float dy = cursorLocalY - compY[i];
                boolean inRadius = (dx * dx + dy * dy) <= SCANNER_RADIUS_SQ;
                float target = (inRadius || compMarked[i]) ? 1.0f : 0.0f;
                float rate = inRadius ? 10.0f : 4.5f;
                float cur = compReveal[i];
                if (cur < target) {
                    compReveal[i] = Math.min(target, cur + rate * clampedDt);
                } else if (cur > target) {
                    compReveal[i] = Math.max(target, cur - rate * clampedDt);
                }
            }
            if (elapsedSeconds >= TIME_LIMIT_SECONDS) {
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

    private void enterReveal() {
        if (state != State.PLAYING) {
            return;
        }
        state = State.REVEAL;
        finalElapsedSeconds = Math.min(elapsedSeconds, TIME_LIMIT_SECONDS);
        resultRank = computeRank(foundFaults, mistakes, finalElapsedSeconds);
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

    public int getFoundFaults() {
        return foundFaults;
    }

    public int getMistakes() {
        return mistakes;
    }

    public int getFusesRemaining() {
        return Math.max(0, MAX_FUSES - mistakes);
    }

    public float getElapsedSeconds() {
        return elapsedSeconds;
    }

    public float getRemainingSeconds() {
        return Math.max(0.0f, TIME_LIMIT_SECONDS - elapsedSeconds);
    }

    public boolean isComponentFaulty(int index) {
        return index >= 0 && index < COMPONENT_COUNT && compFaulty[index];
    }

    public boolean isComponentWarmDecoy(int index) {
        return index >= 0 && index < COMPONENT_COUNT && compWarmDecoy[index];
    }

    public boolean isComponentMarked(int index) {
        return index >= 0 && index < COMPONENT_COUNT && compMarked[index];
    }

    public float getComponentCenterX(int index) {
        return compX[index];
    }

    public float getComponentCenterY(int index) {
        return compY[index];
    }

    public boolean isWithinScannerRadius(int index, float localMouseX, float localMouseY) {
        if (index < 0 || index >= COMPONENT_COUNT) return false;
        float dx = localMouseX - compX[index];
        float dy = localMouseY - compY[index];
        return (dx * dx + dy * dy) <= SCANNER_RADIUS_SQ;
    }

    public void setCursorLocal(float localX, float localY) {
        this.cursorLocalX = localX;
        this.cursorLocalY = localY;
    }

    // ─── Input handling ───────────────────────────────────────────────────────

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active || button != 0) {
            return active;
        }
        int mx = getModalX(screenW);
        int my = getModalY(screenH);
        float lx = (float) (mouseX - mx);
        float ly = (float) (mouseY - my);
        this.cursorLocalX = lx;
        this.cursorLocalY = ly;

        if (state == State.REVEAL) {
            if (revealTimer >= REVEAL_MIN_HOLD_SECONDS) {
                finishAndClose();
            }
            return true;
        }

        if (state == State.PLAYING) {
            int hit = findComponentAt(lx, ly);
            if (hit >= 0 && !compMarked[hit]) {
                compMarked[hit] = true;
                compReveal[hit] = 1.0f;
                float cx = compX[hit];
                float cy = compY[hit];
                if (compFaulty[hit]) {
                    foundFaults++;
                    fx.burst(cx, cy, 14, 0xFFFF8C1A);
                    fx.ring(cx, cy, 4.0f, 20.0f, 0.35f, VisionGuiTheme.ACCENT_OK);
                    fx.floatText(cx, cy - 8.0f, cachedFaultWord, VisionGuiTheme.ACCENT_OK, 0.75f);
                    sound.playScanPing(foundFaults);
                    if (foundFaults >= FAULT_COUNT) {
                        enterReveal();
                    }
                } else {
                    mistakes++;
                    shake.trigger(1.8f, 0.22f);
                    fx.flash(0.32f, 0.20f, 0x00D9534F);
                    fx.floatText(cx, cy - 8.0f, cachedHealthyWord, VisionGuiTheme.ACCENT_DANGER, 0.70f);
                    sound.playFuseWrong();
                    if (mistakes >= MAX_FUSES) {
                        enterReveal();
                    }
                }
            }
            return true;
        }
        return true;
    }

    private int findComponentAt(float lx, float ly) {
        for (int i = 0; i < COMPONENT_COUNT; i++) {
            if (Math.abs(lx - compX[i]) <= COMP_HALF_W && Math.abs(ly - compY[i]) <= COMP_HALF_H) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, int screenW, int screenH) {
        if (!active) return false;
        cursorLocalX = (float) (mouseX - getModalX(screenW));
        cursorLocalY = (float) (mouseY - getModalY(screenH));
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button, int screenW, int screenH) {
        return active;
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
        cursorLocalX = mouseX - baseX;
        cursorLocalY = mouseY - baseY;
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

        // Status strip (Found counter + 3 Fuse indicators + Countdown ring)
        renderStatusBar(g, font, mx, my);

        // Recessed work area
        int wx = mx + WORK_X;
        int wy = my + WORK_Y;
        VisionGuiTheme.drawRecessedBox(g, wx - 1, wy - 1, WORK_W + 2, WORK_H + 2);

        // Draw 96x64 PCB texture at exact 2x integer scale
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        g.blit(TEX_PCB_SCAN, mx + PCB_X, my + PCB_Y, PCB_W, PCB_H, 0.0f, 0.0f, PCB_TEX_W, PCB_TEX_H, PCB_TEX_W, PCB_TEX_H);

        // Draw 12 component thermal signatures & marked badges
        renderComponents(g, mx, my);

        // Thermal scanner cursor reticle (when playing and inside work area)
        if (state == State.PLAYING) {
            renderScannerReticle(g, mx, my);
        }

        // Particles, expanding rings, floating texts & damage flash
        fx.render(g, mx, my, font);
        fx.renderFlash(g, wx, wy, WORK_W, WORK_H);

        // Bottom hint strip
        g.pose().pushPose();
        g.pose().translate(mx + 8, my + MODAL_H - 13, 0);
        g.pose().scale(0.75f, 0.75f, 1.0f);
        g.drawString(font, cachedHint, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
        g.pose().popPose();

        // Compact Reveal overlay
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
        // Faults found counter
        g.pose().pushPose();
        g.pose().translate(mx + 10, barY + 2, 0);
        g.pose().scale(0.78f, 0.78f, 1.0f);
        g.drawString(font, cachedFoundPrefix, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
        int pw = font.width(cachedFoundPrefix) + 4;
        String foundStr = FOUND_COUNTERS[Math.max(0, Math.min(FAULT_COUNT, foundFaults))];
        g.drawString(font, foundStr, pw, 0, VisionGuiTheme.ACCENT_OK, true);
        g.pose().popPose();

        // 3 Fuse indicators (center)
        int fuseLabelX = mx + 86;
        g.pose().pushPose();
        g.pose().translate(fuseLabelX, barY + 2, 0);
        g.pose().scale(0.78f, 0.78f, 1.0f);
        g.drawString(font, cachedFusesPrefix, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
        g.pose().popPose();

        int fusesLeft = getFusesRemaining();
        int fuseStartX = mx + 124;
        for (int f = 0; f < MAX_FUSES; f++) {
            int fx0 = fuseStartX + f * 12;
            boolean intact = f < fusesLeft;
            g.fill(fx0, barY + 1, fx0 + 9, barY + 9, VisionGuiTheme.BORDER_OUTER);
            if (intact) {
                g.fill(fx0 + 1, barY + 2, fx0 + 8, barY + 8, VisionGuiTheme.ACCENT_WARN);
                g.fill(fx0 + 2, barY + 3, fx0 + 7, barY + 4, 0xFFFFEEAA);
            } else {
                g.fill(fx0 + 1, barY + 2, fx0 + 8, barY + 8, 0xFF3A1A1A);
            }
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

    private void renderComponents(GuiGraphics g, int mx, int my) {
        int fxLevel = fx.getFxLevel();
        for (int i = 0; i < COMPONENT_COUNT; i++) {
            int cx = mx + Math.round(compX[i]);
            int cy = my + Math.round(compY[i]);
            float rev = compReveal[i];
            boolean faulty = compFaulty[i];
            boolean warmDecoy = compWarmDecoy[i];
            boolean marked = compMarked[i];

            if (rev > 0.02f) {
                float pulseSpeed = faulty ? 8.5f : (warmDecoy ? 4.2f : 3.0f);
                float pulse = (fxLevel == 0) ? 0.75f
                        : (0.65f + 0.35f * (float) Math.sin(elapsedSeconds * pulseSpeed + compPhase[i]));
                float baseOuter = faulty ? 175.0f : (warmDecoy ? 135.0f : 115.0f);
                float baseInner = faulty ? 225.0f : (warmDecoy ? 170.0f : 145.0f);
                int alphaOuter = Math.min(220, Math.round(rev * baseOuter * pulse));
                int alphaInner = Math.min(245, Math.round(rev * baseInner * pulse));

                if (faulty) {
                    // Hot defective signature: intense red-orange halo + bright amber core
                    int halo = (alphaOuter << 24) | 0x00FF3B1F;
                    int core = (alphaInner << 24) | 0x00FFAE2B;
                    g.fill(cx - 11, cy - 9, cx + 11, cy + 9, halo);
                    g.fill(cx - 7, cy - 5, cx + 7, cy + 5, core);
                    if (fxLevel > 0) {
                        int hotCenter = (alphaInner << 24) | 0x00FFF2A6;
                        g.fill(cx - 3, cy - 2, cx + 3, cy + 2, hotCenter);
                    }
                } else if (warmDecoy) {
                    // Warm healthy decoy: moderate amber heat with slower pulse (no red-orange core)
                    int halo = (alphaOuter << 24) | 0x00C87D20;
                    int core = (alphaInner << 24) | 0x00E6A835;
                    g.fill(cx - 10, cy - 8, cx + 10, cy + 8, halo);
                    g.fill(cx - 6, cy - 4, cx + 6, cy + 4, core);
                } else {
                    // Cool healthy signature: deep blue / teal-green
                    int halo = (alphaOuter << 24) | 0x001D6FA5;
                    int core = (alphaInner << 24) | 0x003CC9A8;
                    g.fill(cx - 10, cy - 8, cx + 10, cy + 8, halo);
                    g.fill(cx - 6, cy - 4, cx + 6, cy + 4, core);
                }
            }

            // Marked component frame (green check box for found fault, dark red X for wrong pick)
            if (marked) {
                int borderCol = faulty ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.ACCENT_DANGER;
                drawRectOutline(g, cx - COMP_HALF_W + 1, cy - COMP_HALF_H + 1,
                        COMP_HALF_W * 2 - 2, COMP_HALF_H * 2 - 2, borderCol);
                if (faulty) {
                    // Crisp green corner indicator
                    g.fill(cx + 6, cy - 9, cx + 11, cy - 4, VisionGuiTheme.ACCENT_OK);
                } else {
                    // Red diagonal cross marks
                    g.fill(cx - 4, cy - 4, cx - 2, cy - 2, VisionGuiTheme.ACCENT_DANGER);
                    g.fill(cx - 2, cy - 2, cx + 2, cy + 2, VisionGuiTheme.ACCENT_DANGER);
                    g.fill(cx + 2, cy + 2, cx + 4, cy + 4, VisionGuiTheme.ACCENT_DANGER);
                    g.fill(cx + 2, cy - 4, cx + 4, cy - 2, VisionGuiTheme.ACCENT_DANGER);
                    g.fill(cx - 4, cy + 2, cx - 2, cy + 4, VisionGuiTheme.ACCENT_DANGER);
                }
            }
        }
    }

    private void renderScannerReticle(GuiGraphics g, int mx, int my) {
        if (cursorLocalX < WORK_X || cursorLocalX > WORK_X + WORK_W
                || cursorLocalY < WORK_Y || cursorLocalY > WORK_Y + WORK_H) {
            return;
        }
        int cx = mx + Math.round(cursorLocalX);
        int cy = my + Math.round(cursorLocalY);
        int r = Math.round(SCANNER_RADIUS);
        // Subtle thermal lens tint inside scanner bounds (compact square core + pixel ring)
        drawPixelRing(g, cx, cy, r, 0xCC4CC9C0);
        drawPixelRing(g, cx, cy, r - 1, 0x444CC9C0);
        // Crosshair ticks
        g.fill(cx - 5, cy, cx - 2, cy + 1, 0xDDE6EDF3);
        g.fill(cx + 3, cy, cx + 6, cy + 1, 0xDDE6EDF3);
        g.fill(cx, cy - 5, cx + 1, cy - 2, 0xDDE6EDF3);
        g.fill(cx, cy + 3, cx + 1, cy + 6, 0xDDE6EDF3);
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

        // Reveal title
        g.drawCenteredString(font, cachedRevealTitle, cx0 + cardW / 2, cy0 + 8, VisionGuiTheme.ACCENT_INFO);

        // Animated rank stamp (rank_stamps.png: 128x32 -> S=0, A=32, B=64, C=96)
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

        // Bonus & telemetry on right side of card
        int infoX = cx0 + 62;
        int rankIdx = Math.max(0, Math.min(3, resultRank));
        int bonusCol = (resultRank == AssemblyRank.S) ? VisionGuiTheme.ACCENT_WARN
                : (resultRank == AssemblyRank.A ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.TEXT_PRIMARY);
        g.drawString(font, cachedRevealBonusPrefix, infoX, cy0 + 26, VisionGuiTheme.TEXT_MUTED, true);
        g.drawString(font, BONUS_LABELS[rankIdx], infoX, cy0 + 37, bonusCol, true);

        g.pose().pushPose();
        g.pose().translate(infoX, cy0 + 52, 0);
        g.pose().scale(0.80f, 0.80f, 1.0f);
        g.drawString(font, cachedFoundPrefix, 0, 0, VisionGuiTheme.TEXT_MUTED, true);
        g.drawString(font, FOUND_COUNTERS[Math.max(0, Math.min(FAULT_COUNT, foundFaults))],
                font.width(cachedFoundPrefix) + 4, 0, VisionGuiTheme.TEXT_PRIMARY, true);
        int elapsedTenths = Math.max(0, Math.min(180, Math.round(finalElapsedSeconds * 10.0f)));
        g.drawString(font, TIME_LABELS[elapsedTenths], 0, 12, VisionGuiTheme.ACCENT_INFO, true);
        g.pose().popPose();

        // Continue hint
        if (revealTimer >= REVEAL_MIN_HOLD_SECONDS) {
            g.pose().pushPose();
            g.pose().translate(cx0 + cardW / 2, cy0 + cardH - 13, 0);
            g.pose().scale(0.74f, 0.74f, 1.0f);
            g.drawCenteredString(font, cachedContinueHint, 0, 0, VisionGuiTheme.TEXT_PRIMARY);
            g.pose().popPose();
        }
    }

    private static void drawRectOutline(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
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
        // 16-segment clockwise countdown ring starting at 12 o'clock (zero alloc)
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
