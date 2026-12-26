package dev.itsrealperson.vision_goggles.client.gui.minigame;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_core.client.gui.VisionGuiTheme;
import dev.itsrealperson.vision_core.client.gui.minigame.Ease;
import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Step 2 ({@link GoggleAssemblyMinigame.Step#SOLDER}) mechanic for {@code ORDNANCE} blueprints:
 * vertical charge dosing vessel (2 rounds, hold LMB or Space to pour, release inside target band).
 */
public final class OrdnanceDoseMechanic implements AssemblyStepMechanic {

    public enum DoseTheme {
        POWDER,
        ENERGY
    }

    public static final int TOTAL_ROUNDS = 2;
    public static final float BASE_POUR_SPEED = 0.55f;
    public static final float MAX_POUR_SPEED = 0.90f;
    public static final float RAMP_DURATION = 1.2f;
    public static final float ROUND1_HALF_BAND = 0.05f;
    public static final float ROUND2_HALF_BAND = 0.04f; // x0.8
    public static final float SPILL_OVERFLOW_MARGIN = 0.08f;
    public static final float ACCURACY_SCALE = 0.15f;
    public static final float PROXIMITY_TICK_THRESHOLD = 0.12f;

    private static final int KEY_SPACE = 32;

    private static final ResourceLocation TEX_DOSE =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/ordnance_dose.png"); // 64x64

    // Modal-local geometry for the 64x64 sprite rendered at 2x (128x128) centered in work area
    private static final int SPRITE_SIZE = 128;
    private static final int SPRITE_X = GoggleAssemblyMinigame.WORK_X + (GoggleAssemblyMinigame.WORK_W - SPRITE_SIZE) / 2;
    private static final int SPRITE_Y = GoggleAssemblyMinigame.WORK_Y + (GoggleAssemblyMinigame.WORK_H - SPRITE_SIZE) / 2;

    // Inner glass chamber bounds inside the 2x sprite (matches ordnance_dose.png glass x=17..46, y=21..54)
    private static final int GLASS_X0 = SPRITE_X + 36;
    private static final int GLASS_X1 = SPRITE_X + 92;
    private static final int GLASS_Y0 = SPRITE_Y + 42;
    private static final int GLASS_Y1 = SPRITE_Y + 108;
    private static final int GLASS_H = GLASS_Y1 - GLASS_Y0;
    private static final float VESSEL_CX = (GLASS_X0 + GLASS_X1) * 0.5f;
    private static final float SPOUT_Y = SPRITE_Y + 30.0f;

    private static final Component FOOTER_HINT =
            Component.translatable("gui.vision_goggles.minigame.ordnance.hint.dose");
    private static final String[] ROUND_BADGES = {"1/2", "2/2"};

    private final DoseTheme theme;
    private final float[] roundTargets = new float[TOTAL_ROUNDS];
    private final float[] roundAccuracy = new float[TOTAL_ROUNDS];

    private int round = 0;
    private float fill = 0.0f;
    private float holdTime = 0.0f;
    private boolean holdingMouse = false;
    private boolean holdingSpace = false;
    private boolean completed = false;
    private int mistakes = 0;

    private float animTime = 0.0f;
    private float streamAccum = 0.0f;
    private float pourTickAccum = 0.0f;
    private float proxTickAccum = 0.0f;
    private float spillFlashTimer = 0.0f;
    private int fxRng = 0x13579BDF;

    public OrdnanceDoseMechanic(@Nullable GoggleAssemblyMinigame.BlueprintVisualProfile profile) {
        this.theme = resolveTheme(profile);
        generateTargets(0x4F52444E414E4345L);
    }

    public static DoseTheme resolveTheme(@Nullable GoggleAssemblyMinigame.BlueprintVisualProfile profile) {
        if (profile == null) {
            return DoseTheme.POWDER;
        }
        String id = profile.id();
        if (id != null && id.toLowerCase(Locale.ROOT).contains("emp")) {
            return DoseTheme.ENERGY;
        }
        int accent = profile.accentColor();
        int r = (accent >> 16) & 0xFF;
        int b = accent & 0xFF;
        if (b >= 180 && b > r + 60) {
            return DoseTheme.ENERGY;
        }
        return DoseTheme.POWDER;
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
        resetState(ctx != null ? ctx.seed() : 0x4F52444E414E4345L);
    }

    @Override
    public void onSeedChanged(long seed, MechanicContext ctx) {
        resetState(seed);
    }

    private void resetState(long seed) {
        this.round = 0;
        this.fill = 0.0f;
        this.holdTime = 0.0f;
        this.holdingMouse = false;
        this.holdingSpace = false;
        this.completed = false;
        this.mistakes = 0;
        this.animTime = 0.0f;
        this.streamAccum = 0.0f;
        this.pourTickAccum = 0.0f;
        this.proxTickAccum = 0.0f;
        this.spillFlashTimer = 0.0f;
        this.roundAccuracy[0] = 0.0f;
        this.roundAccuracy[1] = 0.0f;
        this.fxRng = (int) (seed ^ (seed >>> 32)) | 1;
        generateTargets(seed);
    }

    private void generateTargets(long seed) {
        long s = mix64(seed ^ 0xA0761D6478BD642FL);
        for (int i = 0; i < TOTAL_ROUNDS; i++) {
            s = mix64(s + 0x9E3779B97F4A7C15L * (i + 1));
            float u = ((s >>> 40) & 0xFFFFFFL) / (float) 0x1000000L;
            roundTargets[i] = 0.55f + u * 0.30f; // [0.55, 0.85]
        }
        // Keep the two rounds visibly distinct if they landed nearly identical
        if (Math.abs(roundTargets[1] - roundTargets[0]) < 0.06f) {
            float shifted = roundTargets[1] + 0.12f;
            roundTargets[1] = (shifted > 0.85f) ? (roundTargets[1] - 0.12f) : shifted;
        }
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    @Override
    public void update(GoggleAssemblyMinigame.Step step, float dt, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed || dt <= 0.0f) {
            return;
        }
        animTime += dt;
        if (spillFlashTimer > 0.0f) {
            spillFlashTimer = Math.max(0.0f, spillFlashTimer - dt);
        }

        if (isPouring()) {
            holdTime += dt;
            float ramp = Ease.clamp01(holdTime / RAMP_DURATION);
            float speed = BASE_POUR_SPEED + (MAX_POUR_SPEED - BASE_POUR_SPEED) * ramp;
            fill += speed * dt;

            float target = getTarget();
            float fillY = fillToLocalY(Math.min(1.0f, fill));

            // Pouring particle stream (respects GuiFx fxLevel internally)
            streamAccum += dt;
            if (streamAccum >= 0.025f && ctx != null) {
                streamAccum = 0.0f;
                float jitterX = (nextFxFloat() - 0.5f) * 8.0f;
                if (theme == DoseTheme.ENERGY) {
                    ctx.fx().stream(
                            VESSEL_CX + jitterX, SPOUT_Y + 4.0f,
                            (nextFxFloat() - 0.5f) * 26.0f, 55.0f + nextFxFloat() * 45.0f,
                            0.22f, 2.2f, 1.0f,
                            0xFF38E4FF, 0xFFFFFFFF,
                            GuiFx.Shape.CROSS, 0.94f, 45.0f);
                } else {
                    ctx.fx().stream(
                            VESSEL_CX + jitterX, SPOUT_Y + 4.0f,
                            (nextFxFloat() - 0.5f) * 10.0f, 48.0f + nextFxFloat() * 32.0f,
                            0.28f, 2.0f, 1.2f,
                            0xFFE5B84B, 0xFF9A7426,
                            GuiFx.Shape.PIXEL, 0.96f, 130.0f);
                }
            }

            // Granular pour tick audio
            pourTickAccum += dt;
            if (pourTickAccum >= 0.095f && ctx != null) {
                pourTickAccum = 0.0f;
                float pitch = 0.92f + 0.48f * Ease.clamp01(fill);
                ctx.sound().playPourTick(pitch);
            }

            // Ascending proximity tick when within 0.12 of target
            float dist = Math.abs(fill - target);
            if (dist < PROXIMITY_TICK_THRESHOLD) {
                proxTickAccum += dt;
                if (proxTickAccum >= 0.09f && ctx != null) {
                    proxTickAccum = 0.0f;
                    float closeness = 1.0f - (dist / PROXIMITY_TICK_THRESHOLD);
                    ctx.sound().playCountTick(0.95f + 0.60f * closeness);
                }
            } else {
                proxTickAccum = 0.09f;
            }

            // Spill check: strictly > target + 0.08f
            if (fill > target + SPILL_OVERFLOW_MARGIN) {
                triggerSpill(ctx, fillY);
            }
        }
    }

    private void triggerSpill(@Nullable MechanicContext ctx, float spillY) {
        mistakes++;
        fill = 0.0f;
        holdTime = 0.0f;
        holdingMouse = false;
        holdingSpace = false;
        spillFlashTimer = 0.30f;
        if (ctx != null) {
            ctx.shake().trigger(2.0f, 0.25f);
            int burstColor = (theme == DoseTheme.ENERGY) ? 0xFF38E4FF : 0xFFFF8A33;
            ctx.fx().burst(VESSEL_CX, spillY, 14, 26.0f, 74.0f, 0.42f, 2.6f, 1.0f,
                    burstColor, VisionGuiTheme.ACCENT_DANGER,
                    theme == DoseTheme.ENERGY ? GuiFx.Shape.CROSS : GuiFx.Shape.PIXEL,
                    0.90f, 110.0f);
            ctx.fx().floatText(VESSEL_CX, GLASS_Y0 - 6.0f,
                    safeTranslate("gui.vision_goggles.minigame.ordnance.spill", "¡Derrame!"),
                    VisionGuiTheme.ACCENT_DANGER, 0.80f);
            ctx.sound().playArcSpark();
        }
    }

    private void evaluateRelease(@Nullable MechanicContext ctx) {
        holdTime = 0.0f;
        if (completed || fill <= 0.0f) {
            return;
        }
        float target = getTarget();
        float half = getHalfBand();
        float diff = Math.abs(fill - target);
        if (diff <= half) {
            float acc = Ease.clamp01(1.0f - diff / ACCURACY_SCALE);
            roundAccuracy[round] = acc;
            float lockY = fillToLocalY(Ease.clamp01(fill));
            if (ctx != null) {
                ctx.fx().ring(VESSEL_CX, lockY, 4.0f, 26.0f, 0.34f, VisionGuiTheme.ACCENT_OK);
                ctx.fx().burst(VESSEL_CX, lockY, 12, 22.0f, 62.0f, 0.36f, 2.4f, 1.0f,
                        VisionGuiTheme.ACCENT_OK, 0xFFFFFFFF, GuiFx.Shape.PIXEL, 0.91f, 80.0f);
                ctx.sound().playCalibrateHit(acc >= 0.90f, round + 1);
            }
            round++;
            fill = 0.0f;
            if (round >= TOTAL_ROUNDS) {
                completed = true;
            }
        }
    }

    @Override
    public boolean mouseClicked(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed) {
            return true;
        }
        if (button == 0) {
            holdingMouse = true;
            pourTickAccum = 0.095f;
        }
        return true;
    }

    @Override
    public boolean mouseReleased(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed) {
            return true;
        }
        if (button == 0 && holdingMouse) {
            holdingMouse = false;
            if (!holdingSpace) {
                evaluateRelease(ctx);
            }
        }
        return true;
    }

    @Override
    public boolean keyPressed(GoggleAssemblyMinigame.Step step, int keyCode, int scanCode, int modifiers, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed) {
            return false;
        }
        if (keyCode == KEY_SPACE) {
            if (!holdingSpace) {
                holdingSpace = true;
                pourTickAccum = 0.095f;
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean keyReleased(GoggleAssemblyMinigame.Step step, int keyCode, int scanCode, int modifiers, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER || completed) {
            return false;
        }
        if (keyCode == KEY_SPACE && holdingSpace) {
            holdingSpace = false;
            if (!holdingMouse) {
                evaluateRelease(ctx);
            }
            return true;
        }
        return false;
    }

    @Override
    public void render(GoggleAssemblyMinigame.Step step, GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.SOLDER) {
            return;
        }
        int sx = mx + SPRITE_X;
        int sy = my + SPRITE_Y;
        int gx0 = mx + GLASS_X0;
        int gx1 = mx + GLASS_X1;
        int gy0 = my + GLASS_Y0;
        int gy1 = my + GLASS_Y1;

        // 1. Vessel sprite base (64x64 at 2x = 128x128)
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(TEX_DOSE, sx, sy, SPRITE_SIZE, SPRITE_SIZE, 0.0f, 0.0f, 64, 64, 64, 64);

        // 2. Target band overlay inside glass (pulses brighter as fill approaches)
        float target = getTarget();
        float half = getHalfBand();
        int bandTop = my + Math.round(fillToLocalY(Math.min(1.0f, target + half)));
        int bandBot = my + Math.round(fillToLocalY(Math.max(0.0f, target - half)));
        float dist = Math.abs(fill - target);
        float proximity = Ease.clamp01(1.0f - dist / 0.16f);
        float pulse = 0.5f + 0.5f * (float) Math.sin(animTime * (6.0f + 10.0f * proximity));
        int bandAlpha = Math.round(52.0f + 88.0f * proximity * pulse);
        int bandFill = (bandAlpha << 24) | (VisionGuiTheme.ACCENT_OK & 0x00FFFFFF);
        g.fill(gx0 + 1, bandTop, gx1 - 1, Math.max(bandTop + 2, bandBot), bandFill);

        // Target center hairline
        int targetY = my + Math.round(fillToLocalY(target));
        g.fill(gx0 - 3, targetY, gx1 + 3, targetY + 1, VisionGuiTheme.ACCENT_OK);

        // Spill danger line at target + 0.08
        float spillLevel = Math.min(1.0f, target + SPILL_OVERFLOW_MARGIN);
        int spillLineY = my + Math.round(fillToLocalY(spillLevel));
        g.fill(gx0, spillLineY, gx1, spillLineY + 1, 0xAAEE4444);

        // 3. Liquid / powder / plasma fill column
        float clampedFill = Ease.clamp01(fill);
        if (clampedFill > 0.002f) {
            int fillTop = my + Math.round(fillToLocalY(clampedFill));
            int bodyColor;
            int topHighlight;
            if (theme == DoseTheme.ENERGY) {
                bodyColor = 0xCC1E90D6;
                topHighlight = 0xFF8CF2FF;
            } else {
                bodyColor = 0xDDE0A938;
                topHighlight = 0xFFFFE596;
            }
            if (fill > target + half) {
                bodyColor = 0xDDD9534F;
                topHighlight = 0xFFFFB0A8;
            }
            g.fill(gx0 + 1, fillTop, gx1 - 1, gy1, bodyColor);
            g.fill(gx0 + 1, fillTop, gx1 - 1, Math.min(gy1, fillTop + 2), topHighlight);
        }

        // Pouring stream column from nozzle into vessel
        if (isPouring()) {
            int streamX = (gx0 + gx1) / 2;
            int streamTop = my + Math.round(SPOUT_Y);
            int streamBot = my + Math.round(fillToLocalY(clampedFill));
            int streamCol = (theme == DoseTheme.ENERGY) ? 0xDD6CF0FF : 0xDDE5B84B;
            if (streamBot > streamTop) {
                g.fill(streamX - 1, streamTop, streamX + 1, streamBot, streamCol);
            }
        }

        // Brief red border flash on spill
        if (spillFlashTimer > 0.0f) {
            int alpha = Math.min(200, Math.round((spillFlashTimer / 0.30f) * 200.0f));
            int col = (alpha << 24) | (VisionGuiTheme.ACCENT_DANGER & 0x00FFFFFF);
            g.fill(gx0, gy0, gx1, gy1, col);
        }

        // 4. Compact round indicator badge (left side of work area, zero alloc)
        int badgeX = mx + GoggleAssemblyMinigame.WORK_X + 8;
        int badgeY = my + GoggleAssemblyMinigame.WORK_Y + 8;
        VisionGuiTheme.drawRecessedBox(g, badgeX, badgeY, 36, 16);
        int idx = Math.min(round, TOTAL_ROUNDS - 1);
        g.drawCenteredString(font, ROUND_BADGES[idx], badgeX + 18, badgeY + 4, VisionGuiTheme.TEXT_PRIMARY);
    }

    @Override
    public double getAccuracy() {
        double sum = 0.0;
        for (int i = 0; i < TOTAL_ROUNDS; i++) {
            sum += roundAccuracy[i];
        }
        return Ease.clamp01((float) (sum / TOTAL_ROUNDS));
    }

    @Override
    public int getMistakes() {
        return mistakes;
    }

    @Override
    public String getStepLabelKey(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER)
                ? "gui.vision_goggles.minigame.ordnance.step.dose"
                : null;
    }

    @Override
    public String getPhaseCardKey(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER)
                ? "gui.vision_goggles.minigame.ordnance.phase.dose"
                : null;
    }

    @Override
    public String getPhaseCardFallback(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER) ? "PHASE 2 · DOSE" : null;
    }

    @Override
    public Component getFooterHint(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.SOLDER) ? FOOTER_HINT : null;
    }

    // ─── Getters for tests & inspection ───────────────────────────────────────

    public DoseTheme getTheme() { return theme; }
    public int getRound() { return round; }
    public float getFill() { return fill; }
    public float getTarget() { return roundTargets[Math.min(round, TOTAL_ROUNDS - 1)]; }
    public float getTargetForRound(int r) { return roundTargets[Math.max(0, Math.min(TOTAL_ROUNDS - 1, r))]; }
    public float getHalfBand() { return (round == 0) ? ROUND1_HALF_BAND : ROUND2_HALF_BAND; }
    public boolean isPouring() { return holdingMouse || holdingSpace; }
    public float getRoundAccuracy(int r) { return roundAccuracy[Math.max(0, Math.min(TOTAL_ROUNDS - 1, r))]; }

    private static float fillToLocalY(float normalizedFill) {
        return GLASS_Y1 - normalizedFill * GLASS_H;
    }

    private float nextFxFloat() {
        int s = fxRng;
        s ^= (s << 13);
        s ^= (s >>> 17);
        s ^= (s << 5);
        fxRng = s;
        return (s & 0x00FFFFFF) / (float) 0x01000000;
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
