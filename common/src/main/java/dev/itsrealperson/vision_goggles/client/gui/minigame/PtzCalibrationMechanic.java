package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_core.client.gui.VisionGuiTheme;
import dev.itsrealperson.vision_core.client.gui.minigame.Ease;
import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * Step 2 ({@link GoggleAssemblyMinigame.Step#SOLDER}) mechanic for {@code CAMERA} blueprints:
 * PTZ optical viewfinder with 3 seeded target rings (hold reticle inside each ring for {@code 0.6s}
 * while countering deterministic sinusoidal servo wobble of decreasing amplitude).
 *
 * <p>Zero per-frame allocations in {@link #update} and {@link #render}.</p>
 */
public final class PtzCalibrationMechanic implements AssemblyStepMechanic {

    public static final int TOTAL_TARGETS = 3;
    public static final float LOCK_HOLD_SECONDS = 0.60f;
    public static final float RING_RADIUS = 17.0f;
    public static final float DECAY_RATE = 0.85f;
    public static final float MISTAKE_PROGRESS_THRESHOLD = 0.35f;

    /** Decreasing deterministic servo wobble amplitudes (px) for rings 0, 1, 2. */
    public static final float[] WOBBLE_AMPLITUDES = {5.5f, 3.8f, 2.4f};
    private static final float[] WOBBLE_FREQ_X = {3.4f, 4.1f, 4.8f};
    private static final float[] WOBBLE_FREQ_Y = {2.9f, 3.6f, 4.3f};

    private static final int WORK_X0 = GoggleAssemblyMinigame.WORK_X;
    private static final int WORK_Y0 = GoggleAssemblyMinigame.WORK_Y;
    private static final int WORK_W = GoggleAssemblyMinigame.WORK_W;
    private static final int WORK_H = GoggleAssemblyMinigame.WORK_H;
    private static final float MARGIN_X = 34.0f;
    private static final float MARGIN_Y = 28.0f;
    private static final float MIN_TARGET_SEP = 44.0f;

    private static final int RING_SEGMENTS = 24;
    private static final float[] COS_RING = new float[RING_SEGMENTS];
    private static final float[] SIN_RING = new float[RING_SEGMENTS];

    static {
        for (int i = 0; i < RING_SEGMENTS; i++) {
            double a = (Math.PI * 2.0 * i) / RING_SEGMENTS - Math.PI * 0.5;
            COS_RING[i] = (float) Math.cos(a);
            SIN_RING[i] = (float) Math.sin(a);
        }
    }

    private static final String[] TARGET_BADGES = {"1/3", "2/3", "3/3"};
    private static final String[] LOCK_FLOAT_KEYS = {
            "gui.vision_goggles.minigame.camera.lock_1",
            "gui.vision_goggles.minigame.camera.lock_2",
            "gui.vision_goggles.minigame.camera.lock_ok"
    };
    private static final String[] LOCK_FLOAT_FALLBACKS = {
            "LOCK 1/3",
            "LOCK 2/3",
            "PTZ OK!"
    };
    private static final Component FOOTER_HINT =
            Component.translatable("gui.vision_goggles.minigame.camera.hint.ptz");

    private final float[] targetX = new float[TOTAL_TARGETS];
    private final float[] targetY = new float[TOTAL_TARGETS];
    private final float[] wobblePhaseX = new float[TOTAL_TARGETS];
    private final float[] wobblePhaseY = new float[TOTAL_TARGETS];
    private final float[] targetAccuracy = new float[TOTAL_TARGETS];

    private int currentTarget = 0;
    private float cursorX = WORK_X0 + WORK_W * 0.5f;
    private float cursorY = WORK_Y0 + WORK_H * 0.5f;
    private float reticleX = WORK_X0 + WORK_W * 0.5f;
    private float reticleY = WORK_Y0 + WORK_H * 0.5f;
    private float wobbleX = 0.0f;
    private float wobbleY = 0.0f;

    private float holdTimer = 0.0f;
    private float holdProgress = 0.0f;
    private boolean lockedOn = false;
    private boolean armedLossPenalty = false;
    private float inRingPrecisionSum = 0.0f;
    private float inRingTimeSum = 0.0f;

    private int mistakes = 0;
    private boolean completed = false;
    private float animTime = 0.0f;
    private float tickAccum = 0.0f;
    private float lossFlashTimer = 0.0f;

    public PtzCalibrationMechanic(@Nullable GoggleAssemblyMinigame.BlueprintVisualProfile profile) {
        generateTargets(0x43414D4552415054L);
    }

    @Override
    public boolean handlesStep(GoggleAssemblyMinigame.Step step) {
        return step == GoggleAssemblyMinigame.Step.SOLDER;
    }

    @Override
    public boolean isStepComplete(GoggleAssemblyMinigame.Step step) {
        return step == GoggleAssemblyMinigame.Step.SOLDER && completed;
    }

    @Override
    public void init(MechanicContext ctx) {
        resetState(ctx != null ? ctx.seed() : 0x43414D4552415054L);
    }

    @Override
    public void onSeedChanged(long seed, MechanicContext ctx) {
        resetState(seed);
    }

    private void resetState(long seed) {
        this.currentTarget = 0;
        this.cursorX = WORK_X0 + WORK_W * 0.5f;
        this.cursorY = WORK_Y0 + WORK_H * 0.5f;
        this.reticleX = this.cursorX;
        this.reticleY = this.cursorY;
        this.wobbleX = 0.0f;
        this.wobbleY = 0.0f;
        this.holdTimer = 0.0f;
        this.holdProgress = 0.0f;
        this.lockedOn = false;
        this.armedLossPenalty = false;
        this.inRingPrecisionSum = 0.0f;
        this.inRingTimeSum = 0.0f;
        this.mistakes = 0;
        this.completed = false;
        this.animTime = 0.0f;
        this.tickAccum = 0.0f;
        this.lossFlashTimer = 0.0f;
        for (int i = 0; i < TOTAL_TARGETS; i++) {
            targetAccuracy[i] = 0.0f;
        }
        generateTargets(seed);
    }

    private void generateTargets(long seed) {
        long s = mix64(seed ^ 0x50545A5F43414D31L);
        float minX = WORK_X0 + MARGIN_X;
        float maxX = WORK_X0 + WORK_W - MARGIN_X;
        float minY = WORK_Y0 + MARGIN_Y;
        float maxY = WORK_Y0 + WORK_H - MARGIN_Y;
        float spanX = maxX - minX;
        float spanY = maxY - minY;

        for (int i = 0; i < TOTAL_TARGETS; i++) {
            float tx = minX + 0.5f * spanX;
            float ty = minY + 0.5f * spanY;
            for (int attempt = 0; attempt < 8; attempt++) {
                s = mix64(s + 0x9E3779B97F4A7C15L);
                float ux = ((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L;
                s = mix64(s + 0xBF58476D1CE4E5B9L);
                float uy = ((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L;
                tx = minX + ux * spanX;
                ty = minY + uy * spanY;
                boolean farEnough = true;
                for (int prev = 0; prev < i; prev++) {
                    float dx = tx - targetX[prev];
                    float dy = ty - targetY[prev];
                    if (dx * dx + dy * dy < MIN_TARGET_SEP * MIN_TARGET_SEP) {
                        farEnough = false;
                        break;
                    }
                }
                if (farEnough) {
                    break;
                }
            }
            targetX[i] = tx;
            targetY[i] = ty;

            s = mix64(s + 0x94D049BB133111EBL);
            wobblePhaseX[i] = (((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L) * (float) (Math.PI * 2.0);
            s = mix64(s + 0xA0761D6478BD642FL);
            wobblePhaseY[i] = (((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L) * (float) (Math.PI * 2.0);
        }
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private void updateWobbleAndReticle() {
        int idx = Math.min(currentTarget, TOTAL_TARGETS - 1);
        float amp = WOBBLE_AMPLITUDES[idx];
        float fx = WOBBLE_FREQ_X[idx];
        float fy = WOBBLE_FREQ_Y[idx];
        float px = wobblePhaseX[idx];
        float py = wobblePhaseY[idx];
        float wx = (float) (Math.sin(animTime * fx + px) * 0.70 + Math.sin(animTime * (fx * 1.93f) + py) * 0.30) * amp;
        float wy = (float) (Math.cos(animTime * fy + py) * 0.70 + Math.sin(animTime * (fy * 1.77f) + px) * 0.30) * amp;
        this.wobbleX = wx;
        this.wobbleY = wy;
        this.reticleX = clamp(cursorX + wx, WORK_X0 + 6.0f, WORK_X0 + WORK_W - 6.0f);
        this.reticleY = clamp(cursorY + wy, WORK_Y0 + 6.0f, WORK_Y0 + WORK_H - 6.0f);
    }

    @Override
    public void update(GoggleAssemblyMinigame.Step step, float dt, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed || dt <= 0.0f) {
            return;
        }
        animTime += dt;
        if (lossFlashTimer > 0.0f) {
            lossFlashTimer = Math.max(0.0f, lossFlashTimer - dt);
        }

        updateWobbleAndReticle();

        float tx = targetX[currentTarget];
        float ty = targetY[currentTarget];
        float dx = reticleX - tx;
        float dy = reticleY - ty;
        float dist = (float) Math.sqrt(dx * dx + dy * dy);

        if (dist <= RING_RADIUS) {
            lockedOn = true;
            holdTimer += dt;
            holdProgress = Ease.clamp01(holdTimer / LOCK_HOLD_SECONDS);
            float samplePrecision = 0.72f + 0.28f * (1.0f - Ease.clamp01(dist / RING_RADIUS));
            inRingPrecisionSum += samplePrecision * dt;
            inRingTimeSum += dt;

            if (holdProgress > MISTAKE_PROGRESS_THRESHOLD) {
                armedLossPenalty = true;
            }

            tickAccum += dt;
            if (tickAccum >= 0.12f && ctx != null) {
                tickAccum = 0.0f;
                ctx.sound().playCountTick(1.02f + 0.55f * holdProgress);
            }

            if (holdTimer >= LOCK_HOLD_SECONDS) {
                float acc = (inRingTimeSum > 1e-5f) ? Ease.clamp01(inRingPrecisionSum / inRingTimeSum) : 1.0f;
                targetAccuracy[currentTarget] = acc;

                if (ctx != null) {
                    ctx.fx().ring(tx, ty, 5.0f, 30.0f, 0.36f, VisionGuiTheme.ACCENT_OK);
                    ctx.fx().burst(tx, ty, 12, 24.0f, 66.0f, 0.36f, 2.4f, 1.0f,
                            VisionGuiTheme.ACCENT_OK, 0xFFFFFFFF, GuiFx.Shape.CROSS, 0.90f, 70.0f);
                    ctx.shake().trigger(1.6f, 0.22f);
                    ctx.sound().playLockOn(0.95f + 0.16f * currentTarget);
                    String label = safeTranslate(LOCK_FLOAT_KEYS[currentTarget], LOCK_FLOAT_FALLBACKS[currentTarget]);
                    ctx.fx().floatText(tx, ty - 14.0f, label, VisionGuiTheme.ACCENT_OK, 0.78f);
                }

                currentTarget++;
                holdTimer = 0.0f;
                holdProgress = 0.0f;
                lockedOn = false;
                armedLossPenalty = false;
                inRingPrecisionSum = 0.0f;
                inRingTimeSum = 0.0f;
                tickAccum = 0.0f;

                if (currentTarget >= TOTAL_TARGETS) {
                    completed = true;
                }
            }
        } else {
            lockedOn = false;
            if (armedLossPenalty) {
                mistakes++;
                armedLossPenalty = false;
                lossFlashTimer = 0.22f;
            }
            if (holdTimer > 0.0f) {
                holdTimer = Math.max(0.0f, holdTimer - dt * DECAY_RATE * LOCK_HOLD_SECONDS);
                holdProgress = Ease.clamp01(holdTimer / LOCK_HOLD_SECONDS);
            }
            tickAccum = 0.12f;
        }
    }

    @Override
    public boolean mouseClicked(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (step == GoggleAssemblyMinigame.Step.SOLDER && !completed) {
            setCursor(lx, ly);
        }
        return true;
    }

    @Override
    public boolean mouseDragged(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (step == GoggleAssemblyMinigame.Step.SOLDER && !completed) {
            setCursor(lx, ly);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (step == GoggleAssemblyMinigame.Step.SOLDER && !completed) {
            setCursor(lx, ly);
        }
        return true;
    }

    @Override
    public void render(GoggleAssemblyMinigame.Step step, GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER) {
            return;
        }
        // Track live cursor inside work area (no click required)
        setCursor(mouseX - mx, mouseY - my);

        int wx = mx + WORK_X0;
        int wy = my + WORK_Y0;
        int accent = (ctx != null) ? ctx.accentColor() : VisionGuiTheme.ACCENT_INFO;

        // 1. Dark recessed optical viewfinder viewport
        VisionGuiTheme.drawRecessedBox(g, wx + 4, wy + 4, WORK_W - 8, WORK_H - 8);
        g.fill(wx + 5, wy + 5, wx + WORK_W - 5, wy + WORK_H - 5, 0xCC0D1418);

        // Subtle tactical gridlines (zero alloc)
        for (int gx = wx + 32; gx < wx + WORK_W - 12; gx += 32) {
            g.fill(gx, wy + 6, gx + 1, wy + WORK_H - 6, 0x1E4CC9C0);
        }
        for (int gy = wy + 32; gy < wy + WORK_H - 12; gy += 32) {
            g.fill(wx + 6, gy, wx + WORK_W - 6, gy + 1, 0x1E4CC9C0);
        }

        // Viewfinder L-shaped corner brackets
        int brkCol = (0xAA << 24) | (accent & 0x00FFFFFF);
        drawCornerBracket(g, wx + 10, wy + 10, 1, 1, 8, brkCol);
        drawCornerBracket(g, wx + WORK_W - 11, wy + 10, -1, 1, 8, brkCol);
        drawCornerBracket(g, wx + 10, wy + WORK_H - 11, 1, -1, 8, brkCol);
        drawCornerBracket(g, wx + WORK_W - 11, wy + WORK_H - 11, -1, -1, 8, brkCol);

        // 2. Previously locked target pips (green check dots)
        for (int i = 0; i < currentTarget && i < TOTAL_TARGETS; i++) {
            int px = mx + Math.round(targetX[i]);
            int py = my + Math.round(targetY[i]);
            g.fill(px - 3, py, px + 4, py + 1, 0x884CD97B);
            g.fill(px, py - 3, px + 1, py + 4, 0x884CD97B);
            g.fill(px - 1, py - 1, px + 2, py + 2, VisionGuiTheme.ACCENT_OK);
        }

        // 3. Active target ring + radial lock progress arc
        if (!completed && currentTarget < TOTAL_TARGETS) {
            int tcx = mx + Math.round(targetX[currentTarget]);
            int tcy = my + Math.round(targetY[currentTarget]);
            float pulse = 0.5f + 0.5f * (float) Math.sin(animTime * (lockedOn ? 12.0f : 5.0f));
            int ringColor = lockedOn ? VisionGuiTheme.ACCENT_OK : accent;
            if (lossFlashTimer > 0.0f) {
                ringColor = VisionGuiTheme.ACCENT_DANGER;
            }
            int outerAlpha = Math.round(150.0f + 95.0f * pulse);
            int ringColAlpha = (outerAlpha << 24) | (ringColor & 0x00FFFFFF);

            // Base dashed/pixel ring at RING_RADIUS
            for (int i = 0; i < RING_SEGMENTS; i++) {
                int rx = tcx + Math.round(COS_RING[i] * RING_RADIUS);
                int ry = tcy + Math.round(SIN_RING[i] * RING_RADIUS);
                g.fill(rx - 1, ry - 1, rx + 1, ry + 1, ringColAlpha);
            }

            // Inner progress ring filling clockwise with holdProgress
            int litSegments = Math.round(holdProgress * RING_SEGMENTS);
            float innerR = RING_RADIUS - 3.5f;
            for (int i = 0; i < litSegments; i++) {
                int rx = tcx + Math.round(COS_RING[i] * innerR);
                int ry = tcy + Math.round(SIN_RING[i] * innerR);
                g.fill(rx - 1, ry - 1, rx + 2, ry + 2, VisionGuiTheme.ACCENT_OK);
            }

            // Center target pip
            g.fill(tcx - 2, tcy, tcx + 3, tcy + 1, ringColAlpha);
            g.fill(tcx, tcy - 2, tcx + 1, tcy + 3, ringColAlpha);
        }

        // 4. Raw cursor ghost dot (shows servo lag/wobble reference)
        int rawX = mx + Math.round(cursorX);
        int rawY = my + Math.round(cursorY);
        g.fill(rawX - 1, rawY - 1, rawX + 2, rawY + 2, 0x55FFFFFF);

        // 5. PTZ Servo Reticle crosshair at (reticleX, reticleY)
        int rcx = mx + Math.round(reticleX);
        int rcy = my + Math.round(reticleY);
        int retCol = lockedOn ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.TEXT_PRIMARY;
        g.fill(rcx - 9, rcy, rcx - 3, rcy + 1, retCol);
        g.fill(rcx + 4, rcy, rcx + 10, rcy + 1, retCol);
        g.fill(rcx, rcy - 9, rcx + 1, rcy - 3, retCol);
        g.fill(rcx, rcy + 4, rcx + 1, rcy + 10, retCol);
        g.fill(rcx - 1, rcy - 1, rcx + 2, rcy + 2, lockedOn ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.ACCENT_WARN);

        // 6. Compact top-left target counter badge (zero alloc)
        int badgeX = wx + 8;
        int badgeY = wy + 8;
        VisionGuiTheme.drawRecessedBox(g, badgeX, badgeY, 34, 14);
        int badgeIdx = Math.min(currentTarget, TOTAL_TARGETS - 1);
        g.drawCenteredString(font, TARGET_BADGES[badgeIdx], badgeX + 17, badgeY + 3, VisionGuiTheme.TEXT_PRIMARY);
    }

    private static void drawCornerBracket(GuiGraphics g, int x, int y, int dx, int dy, int len, int color) {
        int x1 = Math.min(x, x + dx * len);
        int x2 = Math.max(x, x + dx * len) + 1;
        int y1 = Math.min(y, y + dy * len);
        int y2 = Math.max(y, y + dy * len) + 1;
        g.fill(x1, y, x2, y + 1, color);
        g.fill(x, y1, x + 1, y2, color);
    }

    @Override
    public double getAccuracy() {
        double sum = 0.0;
        for (int i = 0; i < TOTAL_TARGETS; i++) {
            sum += targetAccuracy[i];
        }
        double base = sum / TOTAL_TARGETS;
        double penalized = base - mistakes * 0.06;
        return Math.max(0.0, Math.min(1.0, penalized));
    }

    @Override
    public int getMistakes() {
        return mistakes;
    }

    @Override
    public String getStepLabelKey(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER)
                ? "gui.vision_goggles.minigame.camera.step.ptz"
                : null;
    }

    @Override
    public String getPhaseCardKey(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER)
                ? "gui.vision_goggles.minigame.camera.phase.ptz"
                : null;
    }

    @Override
    public String getPhaseCardFallback(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER) ? "PHASE 2 · PTZ" : null;
    }

    @Override
    public Component getFooterHint(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER) ? FOOTER_HINT : null;
    }

    // ─── Getters & Headless Controls for Tests ────────────────────────────────

    public void setCursor(float lx, float ly) {
        this.cursorX = clamp(lx, WORK_X0 + 6.0f, WORK_X0 + WORK_W - 6.0f);
        this.cursorY = clamp(ly, WORK_Y0 + 6.0f, WORK_Y0 + WORK_H - 6.0f);
        updateWobbleAndReticle();
    }

    public int getCurrentTarget() { return currentTarget; }
    public float getTargetX(int idx) { return targetX[Math.max(0, Math.min(TOTAL_TARGETS - 1, idx))]; }
    public float getTargetY(int idx) { return targetY[Math.max(0, Math.min(TOTAL_TARGETS - 1, idx))]; }
    public float getCurrentTargetX() { return targetX[Math.min(currentTarget, TOTAL_TARGETS - 1)]; }
    public float getCurrentTargetY() { return targetY[Math.min(currentTarget, TOTAL_TARGETS - 1)]; }
    public float getReticleX() { return reticleX; }
    public float getReticleY() { return reticleY; }
    public float getWobbleX() { return wobbleX; }
    public float getWobbleY() { return wobbleY; }
    public float getHoldProgress() { return holdProgress; }
    public boolean isLockedOn() { return lockedOn; }
    public float getWobbleAmplitude(int idx) { return WOBBLE_AMPLITUDES[Math.max(0, Math.min(TOTAL_TARGETS - 1, idx))]; }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String safeTranslate(String key, String fallback) {
        try {
            if (I18n.exists(key)) {
                return I18n.get(key);
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }
}
