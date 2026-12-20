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
 * Step 2 ({@link GoggleAssemblyMinigame.Step#SOLDER}) mechanic for {@code ANTENNA} blueprints:
 * Parabolic RF dish alignment with center pivot (drag circularly with LMB to lock Azimuth in round 1
 * and Elevation in round 2 by sustaining {@code RSSI >= 0.90} for {@code 0.7s}).
 *
 * <p>Zero per-frame allocations in {@link #update} and {@link #render}.</p>
 */
public final class AntennaDishMechanic implements AssemblyStepMechanic {

    public static final int TOTAL_ROUNDS = 2;
    public static final float RSSI_LOCK_THRESHOLD = 0.90f;
    public static final float LOCK_HOLD_SECONDS = 0.70f;
    public static final float DECAY_RATE = 0.85f;
    public static final float MISTAKE_PROGRESS_THRESHOLD = 0.35f;

    private static final float BEAM_SIGMA_RAD = 0.52f;
    private static final float MIN_TARGET_SEPARATION_RAD = 1.30f; // ~74.5 deg

    private static final int WORK_X0 = GoggleAssemblyMinigame.WORK_X;
    private static final int WORK_Y0 = GoggleAssemblyMinigame.WORK_Y;
    private static final int WORK_W = GoggleAssemblyMinigame.WORK_W;
    private static final int WORK_H = GoggleAssemblyMinigame.WORK_H;

    // Parabolic dish dial geometry (modal-local)
    public static final float DISH_CX = WORK_X0 + 88.0f;
    public static final float DISH_CY = WORK_Y0 + 64.0f;
    public static final float DISH_RADIUS = 42.0f;

    // Vertical RSSI meter geometry (modal-local)
    private static final int METER_X0 = WORK_X0 + 166;
    private static final int METER_Y0 = WORK_Y0 + 22;
    private static final int METER_W = 28;
    private static final int METER_H = 84;

    private static final int DIAL_SEGMENTS = 32;
    private static final float[] COS_DIAL = new float[DIAL_SEGMENTS];
    private static final float[] SIN_DIAL = new float[DIAL_SEGMENTS];

    static {
        for (int i = 0; i < DIAL_SEGMENTS; i++) {
            double a = (Math.PI * 2.0 * i) / DIAL_SEGMENTS - Math.PI * 0.5;
            COS_DIAL[i] = (float) Math.cos(a);
            SIN_DIAL[i] = (float) Math.sin(a);
        }
    }

    private static final String[] AXIS_BADGES = {"AZM 1/2", "ELV 2/2"};
    private static final String[] LOCK_FLOAT_KEYS = {
            "gui.vision_goggles.minigame.antenna.azimuth_ok",
            "gui.vision_goggles.minigame.antenna.signal_ok"
    };
    private static final String[] LOCK_FLOAT_FALLBACKS = {
            "AZIMUT OK",
            "SEÑAL OK!"
    };
    private static final Component FOOTER_HINT =
            Component.translatable("gui.vision_goggles.minigame.antenna.hint.dish");

    private final float[] targetAngle = new float[TOTAL_ROUNDS];
    private final float[] roundAccuracy = new float[TOTAL_ROUNDS];

    private int round = 0;
    private float dishAngle = 0.0f;
    private float rssi = 0.0f;
    private float holdTimer = 0.0f;
    private float holdProgress = 0.0f;
    private boolean dragging = false;
    private boolean armedLossPenalty = false;
    private float rssiAccum = 0.0f;
    private float rssiTime = 0.0f;

    private int mistakes = 0;
    private boolean completed = false;
    private float animTime = 0.0f;
    private float noisePhase = 0.0f;
    private float tickAccum = 0.0f;

    public AntennaDishMechanic(@Nullable GoggleAssemblyMinigame.BlueprintVisualProfile profile) {
        generateTargets(0x414E54454E4E4131L);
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
        resetState(ctx != null ? ctx.seed() : 0x414E54454E4E4131L);
    }

    @Override
    public void onSeedChanged(long seed, MechanicContext ctx) {
        resetState(seed);
    }

    private void resetState(long seed) {
        this.round = 0;
        this.holdTimer = 0.0f;
        this.holdProgress = 0.0f;
        this.dragging = false;
        this.armedLossPenalty = false;
        this.rssiAccum = 0.0f;
        this.rssiTime = 0.0f;
        this.mistakes = 0;
        this.completed = false;
        this.animTime = 0.0f;
        this.tickAccum = 0.0f;
        this.roundAccuracy[0] = 0.0f;
        this.roundAccuracy[1] = 0.0f;
        generateTargets(seed);
        this.rssi = computeRssi(dishAngle, targetAngle[0], 0.0f);
    }

    private void generateTargets(long seed) {
        long s = mix64(seed ^ 0x414E545F44495348L);
        float twoPi = (float) (Math.PI * 2.0);

        s = mix64(s + 0x9E3779B97F4A7C15L);
        targetAngle[0] = (((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L) * twoPi;

        s = mix64(s + 0xBF58476D1CE4E5B9L);
        float offset = MIN_TARGET_SEPARATION_RAD
                + (((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L) * (twoPi - 2.0f * MIN_TARGET_SEPARATION_RAD);
        targetAngle[1] = wrapPositive(targetAngle[0] + offset);

        // Start dish visibly away from round 0 target (~140..220 degrees away)
        s = mix64(s + 0x94D049BB133111EBL);
        float startShift = 2.45f + (((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L) * 1.38f;
        this.dishAngle = wrapPositive(targetAngle[0] + startShift);

        s = mix64(s + 0xA0761D6478BD642FL);
        this.noisePhase = (((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L) * twoPi;
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private float computeRssi(float angle, float target, float t) {
        float err = Math.abs(wrapSigned(angle - target));
        float norm = err / BEAM_SIGMA_RAD;
        float base = (float) Math.exp(-(norm * norm));
        // Subtle deterministic RF noise (tapered near exact bore-sight so dead-on never falsely dips < 0.90)
        float noiseScale = 0.55f + 0.45f * Ease.clamp01(err / 0.25f);
        float noise = (0.018f * (float) Math.sin(t * 9.3f + noisePhase)
                + 0.010f * (float) Math.sin(t * 17.7f + noisePhase * 1.7f)) * noiseScale;
        return Ease.clamp01(base + noise);
    }

    @Override
    public void update(GoggleAssemblyMinigame.Step step, float dt, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed || dt <= 0.0f) {
            return;
        }
        animTime += dt;
        rssi = computeRssi(dishAngle, targetAngle[round], animTime);

        // Hot/cold audio ping scaling with RSSI
        if (rssi >= 0.18f && ctx != null) {
            float interval = 0.30f - 0.215f * Ease.clamp01(rssi); // 0.30s cold -> 0.085s hot
            tickAccum += dt;
            if (tickAccum >= interval) {
                tickAccum = 0.0f;
                float pitch = 0.75f + 0.90f * rssi;
                ctx.sound().playCountTick(pitch);
            }
        } else {
            tickAccum = 0.30f;
        }

        if (rssi >= RSSI_LOCK_THRESHOLD) {
            holdTimer += dt;
            holdProgress = Ease.clamp01(holdTimer / LOCK_HOLD_SECONDS);
            rssiAccum += rssi * dt;
            rssiTime += dt;

            if (holdProgress > MISTAKE_PROGRESS_THRESHOLD) {
                armedLossPenalty = true;
            }

            if (holdTimer >= LOCK_HOLD_SECONDS) {
                float acc = (rssiTime > 1e-5f) ? Ease.clamp01(rssiAccum / rssiTime) : 1.0f;
                roundAccuracy[round] = acc;

                if (ctx != null) {
                    ctx.fx().ring(DISH_CX, DISH_CY, 8.0f, 44.0f, 0.38f, VisionGuiTheme.ACCENT_OK);
                    ctx.fx().burst(DISH_CX, DISH_CY, 14, 24.0f, 70.0f, 0.38f, 2.4f, 1.0f,
                            VisionGuiTheme.ACCENT_OK, VisionGuiTheme.ACCENT_INFO, GuiFx.Shape.CROSS, 0.90f, 65.0f);
                    ctx.shake().trigger(1.8f, 0.24f);
                    ctx.sound().playLockOn(round == 0 ? 1.00f : 1.24f);
                    String label = safeTranslate(LOCK_FLOAT_KEYS[round], LOCK_FLOAT_FALLBACKS[round]);
                    ctx.fx().floatText(DISH_CX, DISH_CY - 22.0f, label, VisionGuiTheme.ACCENT_OK, 0.80f);
                }

                round++;
                holdTimer = 0.0f;
                holdProgress = 0.0f;
                armedLossPenalty = false;
                rssiAccum = 0.0f;
                rssiTime = 0.0f;

                if (round >= TOTAL_ROUNDS) {
                    completed = true;
                    dragging = false;
                } else {
                    rssi = computeRssi(dishAngle, targetAngle[round], animTime);
                }
            }
        } else {
            if (armedLossPenalty) {
                mistakes++;
                armedLossPenalty = false;
            }
            if (holdTimer > 0.0f) {
                holdTimer = Math.max(0.0f, holdTimer - dt * DECAY_RATE * LOCK_HOLD_SECONDS);
                holdProgress = Ease.clamp01(holdTimer / LOCK_HOLD_SECONDS);
            }
        }
    }

    private void updateAngleFromPointer(float lx, float ly) {
        float dx = lx - DISH_CX;
        float dy = ly - DISH_CY;
        if (dx * dx + dy * dy >= 16.0f) {
            dishAngle = wrapPositive((float) Math.atan2(dy, dx));
            if (!completed) {
                rssi = computeRssi(dishAngle, targetAngle[round], animTime);
            }
        }
    }

    @Override
    public boolean mouseClicked(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed) {
            return true;
        }
        if (button == 0) {
            dragging = true;
            updateAngleFromPointer(lx, ly);
        }
        return true;
    }

    @Override
    public boolean mouseDragged(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed) {
            return true;
        }
        if (button == 0 && dragging) {
            updateAngleFromPointer(lx, ly);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (button == 0) {
            dragging = false;
        }
        return true;
    }

    @Override
    public void render(GoggleAssemblyMinigame.Step step, GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER) {
            return;
        }
        int wx = mx + WORK_X0;
        int wy = my + WORK_Y0;
        int dcx = mx + Math.round(DISH_CX);
        int dcy = my + Math.round(DISH_CY);
        int accent = (ctx != null) ? ctx.accentColor() : VisionGuiTheme.ACCENT_INFO;
        boolean hot = rssi >= RSSI_LOCK_THRESHOLD;

        // 1. Dark recessed RF bench backdrop
        VisionGuiTheme.drawRecessedBox(g, wx + 4, wy + 4, WORK_W - 8, WORK_H - 8);
        g.fill(wx + 5, wy + 5, wx + WORK_W - 5, wy + WORK_H - 5, 0xCC0D1318);

        // 2. Compass / azimuth-elevation dial ring
        for (int i = 0; i < DIAL_SEGMENTS; i++) {
            int px = dcx + Math.round(COS_DIAL[i] * DISH_RADIUS);
            int py = dcy + Math.round(SIN_DIAL[i] * DISH_RADIUS);
            int col = ((i & 3) == 0) ? 0xAA6A7A8A : 0x553A4A58;
            g.fill(px - 1, py - 1, px + 1, py + 1, col);
        }
        // Subtle cardinal crosshairs inside dial
        g.fill(dcx - 36, dcy, dcx + 37, dcy + 1, 0x224CC9C0);
        g.fill(dcx, dcy - 36, dcx + 1, dcy + 37, 0x224CC9C0);

        // Lock progress ring around dial
        if (holdProgress > 0.005f) {
            int lit = Math.round(holdProgress * DIAL_SEGMENTS);
            float progR = DISH_RADIUS + 4.0f;
            for (int i = 0; i < lit; i++) {
                int px = dcx + Math.round(COS_DIAL[i] * progR);
                int py = dcy + Math.round(SIN_DIAL[i] * progR);
                g.fill(px - 1, py - 1, px + 2, py + 2, VisionGuiTheme.ACCENT_OK);
            }
        }

        // 3. Rotating parabolic dish arc + feed horn arm
        float dirX = (float) Math.cos(dishAngle);
        float dirY = (float) Math.sin(dishAngle);
        float perpX = -dirY;
        float perpY = dirX;
        int dishCol = hot ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.BEVEL_LIGHT;

        // Parabolic reflector curve (11 sample points behind pivot facing dishAngle)
        for (int k = -5; k <= 5; k++) {
            float u = k / 5.0f; // [-1..1]
            float back = -6.0f + (u * u) * 10.0f;
            float side = u * 22.0f;
            int px = dcx + Math.round(dirX * back + perpX * side);
            int py = dcy + Math.round(dirY * back + perpY * side);
            g.fill(px - 2, py - 2, px + 2, py + 2, VisionGuiTheme.BORDER_OUTER);
            g.fill(px - 1, py - 1, px + 1, py + 1, dishCol);
        }

        // Feed horn boom & emitter tip along dishAngle
        for (int s = 0; s <= 26; s += 3) {
            int px = dcx + Math.round(dirX * s);
            int py = dcy + Math.round(dirY * s);
            g.fill(px - 1, py - 1, px + 1, py + 1, accent);
        }
        int tipX = dcx + Math.round(dirX * 28.0f);
        int tipY = dcy + Math.round(dirY * 28.0f);
        g.fill(tipX - 2, tipY - 2, tipX + 3, tipY + 3, hot ? VisionGuiTheme.ACCENT_OK : VisionGuiTheme.ACCENT_WARN);

        // Animated RF pulse arcs radiating from feed horn when signal is warm
        if (rssi >= 0.45f) {
            float wavePhase = (animTime * (2.0f + 3.0f * rssi)) % 1.0f;
            float waveDist = 30.0f + wavePhase * 12.0f;
            int waveAlpha = Math.round((1.0f - wavePhase) * (110.0f + 120.0f * rssi));
            int waveCol = (Math.max(20, Math.min(255, waveAlpha)) << 24)
                    | ((hot ? VisionGuiTheme.ACCENT_OK : accent) & 0x00FFFFFF);
            for (int k = -2; k <= 2; k++) {
                float a = dishAngle + k * 0.22f;
                int px = dcx + Math.round((float) Math.cos(a) * waveDist);
                int py = dcy + Math.round((float) Math.sin(a) * waveDist);
                g.fill(px - 1, py - 1, px + 1, py + 1, waveCol);
            }
        }

        // Center steel pivot hub
        g.fill(dcx - 4, dcy - 4, dcx + 5, dcy + 5, VisionGuiTheme.BORDER_OUTER);
        g.fill(dcx - 3, dcy - 3, dcx + 4, dcy + 4, VisionGuiTheme.BG_BUTTON);
        g.fill(dcx - 1, dcy - 1, dcx + 2, dcy + 2, VisionGuiTheme.BEVEL_LIGHT);

        // 4. Right vertical RSSI meter bar with 90% threshold hairline
        int mx0 = mx + METER_X0;
        int my0 = my + METER_Y0;
        VisionGuiTheme.drawRecessedBox(g, mx0, my0, METER_W, METER_H);
        g.drawCenteredString(font, "RSSI", mx0 + METER_W / 2, my0 - 11, VisionGuiTheme.TEXT_MUTED);

        int innerX0 = mx0 + 3;
        int innerX1 = mx0 + METER_W - 3;
        int innerY0 = my0 + 3;
        int innerY1 = my0 + METER_H - 3;
        int innerH = innerY1 - innerY0;

        int fillH = Math.round(Ease.clamp01(rssi) * innerH);
        if (fillH > 0) {
            int barColor = hot ? VisionGuiTheme.ACCENT_OK
                    : (rssi >= 0.60f ? VisionGuiTheme.ACCENT_WARN : VisionGuiTheme.ACCENT_DANGER);
            g.fill(innerX0, innerY1 - fillH, innerX1, innerY1, barColor);
            // Bright top cap
            g.fill(innerX0, innerY1 - fillH, innerX1, Math.min(innerY1, innerY1 - fillH + 2), 0x88FFFFFF);
        }

        // 90% lock threshold hairline
        int threshY = innerY1 - Math.round(RSSI_LOCK_THRESHOLD * innerH);
        g.fill(mx0 - 2, threshY, mx0 + METER_W + 2, threshY + 1, VisionGuiTheme.ACCENT_OK);

        // 5. Top-left round / axis badge (zero alloc)
        int badgeX = wx + 8;
        int badgeY = wy + 8;
        VisionGuiTheme.drawRecessedBox(g, badgeX, badgeY, 50, 14);
        int idx = Math.min(round, TOTAL_ROUNDS - 1);
        g.drawCenteredString(font, AXIS_BADGES[idx], badgeX + 25, badgeY + 3, VisionGuiTheme.TEXT_PRIMARY);
    }

    @Override
    public double getAccuracy() {
        double sum = 0.0;
        for (int i = 0; i < TOTAL_ROUNDS; i++) {
            sum += roundAccuracy[i];
        }
        double base = sum / TOTAL_ROUNDS;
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
                ? "gui.vision_goggles.minigame.antenna.step.dish"
                : null;
    }

    @Override
    public String getPhaseCardKey(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER)
                ? "gui.vision_goggles.minigame.antenna.phase.dish"
                : null;
    }

    @Override
    public String getPhaseCardFallback(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER) ? "PHASE 2 · ANTENNA" : null;
    }

    @Override
    public Component getFooterHint(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER) ? FOOTER_HINT : null;
    }

    // ─── Getters & Headless Controls for Tests ────────────────────────────────

    public void setDishAngle(float radians) {
        this.dishAngle = wrapPositive(radians);
        if (!completed) {
            this.rssi = computeRssi(dishAngle, targetAngle[round], animTime);
        }
    }

    public int getRound() { return round; }
    public float getDishAngle() { return dishAngle; }
    public float getTargetAngle(int r) { return targetAngle[Math.max(0, Math.min(TOTAL_ROUNDS - 1, r))]; }
    public float getCurrentTargetAngle() { return targetAngle[Math.min(round, TOTAL_ROUNDS - 1)]; }
    public float getRssi() { return rssi; }
    public float getHoldProgress() { return holdProgress; }
    public boolean isDragging() { return dragging; }

    private static float wrapPositive(float rad) {
        float twoPi = (float) (Math.PI * 2.0);
        float v = rad % twoPi;
        return (v < 0.0f) ? (v + twoPi) : v;
    }

    private static float wrapSigned(float rad) {
        float twoPi = (float) (Math.PI * 2.0);
        float v = (rad + (float) Math.PI) % twoPi;
        if (v < 0.0f) v += twoPi;
        return v - (float) Math.PI;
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
