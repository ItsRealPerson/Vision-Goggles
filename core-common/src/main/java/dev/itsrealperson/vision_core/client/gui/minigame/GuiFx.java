package dev.itsrealperson.vision_core.client.gui.minigame;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Zero-allocation 2D GUI particle, expanding-ring, floating-text and flash effect pool
 * shared by tactical assembly minigames.
 */
public final class GuiFx {
    public static final int MAX = 256;
    public static final int MAX_RINGS = 16;
    public static final int MAX_TEXTS = 16;

    public enum Shape {
        PIXEL,
        CROSS,
        RING,
        TRAIL
    }

    // Particle pool (parallel primitive arrays, swap-with-last compaction)
    private final float[] x = new float[MAX];
    private final float[] y = new float[MAX];
    private final float[] vx = new float[MAX];
    private final float[] vy = new float[MAX];
    private final float[] prevX = new float[MAX];
    private final float[] prevY = new float[MAX];
    private final float[] life = new float[MAX];
    private final float[] maxLife = new float[MAX];
    private final float[] size0 = new float[MAX];
    private final float[] size1 = new float[MAX];
    private final int[] colorStart = new int[MAX];
    private final int[] colorEnd = new int[MAX];
    private final byte[] shape = new byte[MAX];
    private final float[] drag = new float[MAX];
    private final float[] gravity = new float[MAX];
    private int activeParticles = 0;

    // Expanding ring pool
    private final float[] ringX = new float[MAX_RINGS];
    private final float[] ringY = new float[MAX_RINGS];
    private final float[] ringR0 = new float[MAX_RINGS];
    private final float[] ringR1 = new float[MAX_RINGS];
    private final float[] ringLife = new float[MAX_RINGS];
    private final float[] ringMaxLife = new float[MAX_RINGS];
    private final int[] ringColor = new int[MAX_RINGS];
    private int activeRings = 0;

    // Floating text pool
    private final String[] textStr = new String[MAX_TEXTS];
    private final float[] textX = new float[MAX_TEXTS];
    private final float[] textY = new float[MAX_TEXTS];
    private final float[] textVy = new float[MAX_TEXTS];
    private final float[] textLife = new float[MAX_TEXTS];
    private final float[] textMaxLife = new float[MAX_TEXTS];
    private final int[] textColor = new int[MAX_TEXTS];
    private int activeTexts = 0;

    // Flash overlay state
    private float flashAlpha0 = 0.0f;
    private float flashLife = 0.0f;
    private float flashMaxLife = 0.0f;
    private int flashColorRgb = 0x00FFFFFF;

    // 0 = minimal (no flash/particles), 1 = reduced (half particles), 2 = full
    private int fxLevel = 2;

    // Deterministic zero-alloc xorshift32 PRNG
    private int rngState = 0x5F3759DF;

    public void setFxLevel(int level) {
        this.fxLevel = Math.max(0, Math.min(2, level));
        if (this.fxLevel == 0) {
            this.flashLife = 0.0f;
            this.flashAlpha0 = 0.0f;
        }
    }

    public int getFxLevel() {
        return fxLevel;
    }

    public int getActiveParticleCount() {
        return activeParticles;
    }

    public int getActiveRingCount() {
        return activeRings;
    }

    public int getActiveTextCount() {
        return activeTexts;
    }

    public float getFlashAlpha() {
        if (flashLife <= 0.0f || flashMaxLife <= 0.0f || fxLevel == 0) {
            return 0.0f;
        }
        return flashAlpha0 * Ease.clamp01(flashLife / flashMaxLife);
    }

    public void clear() {
        activeParticles = 0;
        activeRings = 0;
        for (int i = 0; i < activeTexts; i++) {
            textStr[i] = null;
        }
        activeTexts = 0;
        flashAlpha0 = 0.0f;
        flashLife = 0.0f;
        flashMaxLife = 0.0f;
    }

    public void burst(float px, float py, int count, int color) {
        burst(px, py, count, 22.0f, 64.0f, 0.40f, 2.5f, 1.0f, color, color, Shape.PIXEL, 0.92f, 90.0f);
    }

    public void burst(
            float px, float py, int count,
            float minSpeed, float maxSpeed,
            float duration, float s0, float s1,
            int cStart, int cEnd, Shape particleShape,
            float dragFactor, float gravityAccel) {
        if (count <= 0 || duration <= 0.0f) return;
        int scaledCount = scaleParticleCount(count);
        if (scaledCount <= 0) return;

        float baseAngleStep = (float) ((Math.PI * 2.0) / scaledCount);
        byte shapeOrd = (byte) ((particleShape != null ? particleShape : Shape.PIXEL).ordinal());
        float span = Math.max(0.0f, maxSpeed - minSpeed);

        for (int i = 0; i < scaledCount; i++) {
            float angle = baseAngleStep * i + (nextRandFloat() - 0.5f) * baseAngleStep * 0.65f;
            float speed = minSpeed + nextRandFloat() * span;
            float pvx = (float) Math.cos(angle) * speed;
            float pvy = (float) Math.sin(angle) * speed - 12.0f;
            float lifeJitter = duration * (0.75f + nextRandFloat() * 0.5f);
            spawnParticle(px, py, pvx, pvy, lifeJitter, s0, s1, cStart, cEnd, shapeOrd, dragFactor, gravityAccel);
        }
    }

    public void stream(
            float px, float py, float pvx, float pvy,
            float duration, float s0, float s1,
            int cStart, int cEnd, Shape particleShape,
            float dragFactor, float gravityAccel) {
        if (duration <= 0.0f || fxLevel == 0) return;
        if (fxLevel == 1 && (nextRandInt() & 1) == 0) return;
        byte shapeOrd = (byte) ((particleShape != null ? particleShape : Shape.TRAIL).ordinal());
        spawnParticle(px, py, pvx, pvy, duration, s0, s1, cStart, cEnd, shapeOrd, dragFactor, gravityAccel);
    }

    public void ring(float px, float py, float r0, float r1, float duration, int color) {
        if (duration <= 0.0f || fxLevel == 0) return;
        int slot;
        if (activeRings < MAX_RINGS) {
            slot = activeRings++;
        } else {
            slot = 0;
        }
        ringX[slot] = px;
        ringY[slot] = py;
        ringR0[slot] = r0;
        ringR1[slot] = r1;
        ringLife[slot] = duration;
        ringMaxLife[slot] = duration;
        ringColor[slot] = color;
    }

    public void floatText(float px, float py, String text, int color, float duration) {
        if (text == null || text.isEmpty() || duration <= 0.0f) return;
        int slot;
        if (activeTexts < MAX_TEXTS) {
            slot = activeTexts++;
        } else {
            slot = 0;
        }
        textStr[slot] = text;
        textX[slot] = px;
        textY[slot] = py;
        textVy[slot] = -18.0f;
        textLife[slot] = duration;
        textMaxLife[slot] = duration;
        textColor[slot] = color;
    }

    public void flash(float alpha, float duration) {
        flash(alpha, duration, 0x00FFFFFF);
    }

    public void flash(float alpha, float duration, int colorRgb) {
        if (fxLevel == 0 || alpha <= 0.0f || duration <= 0.0f) return;
        this.flashAlpha0 = Ease.clamp01(alpha);
        this.flashLife = duration;
        this.flashMaxLife = duration;
        this.flashColorRgb = colorRgb & 0x00FFFFFF;
    }

    public void update(float dt) {
        if (dt <= 0.0f) return;

        // Update particles with swap-with-last removal
        int i = 0;
        while (i < activeParticles) {
            float rem = life[i] - dt;
            if (rem <= 0.0f) {
                int last = --activeParticles;
                if (i != last) {
                    x[i] = x[last];
                    y[i] = y[last];
                    vx[i] = vx[last];
                    vy[i] = vy[last];
                    prevX[i] = prevX[last];
                    prevY[i] = prevY[last];
                    life[i] = life[last];
                    maxLife[i] = maxLife[last];
                    size0[i] = size0[last];
                    size1[i] = size1[last];
                    colorStart[i] = colorStart[last];
                    colorEnd[i] = colorEnd[last];
                    shape[i] = shape[last];
                    drag[i] = drag[last];
                    gravity[i] = gravity[last];
                }
                continue;
            }
            life[i] = rem;
            prevX[i] = x[i];
            prevY[i] = y[i];
            float d = drag[i];
            if (d > 0.0f && d < 1.0f) {
                float damp = (float) Math.pow(d, dt * 60.0f);
                vx[i] *= damp;
                vy[i] *= damp;
            }
            vy[i] += gravity[i] * dt;
            x[i] += vx[i] * dt;
            y[i] += vy[i] * dt;
            i++;
        }

        // Update expanding rings
        int r = 0;
        while (r < activeRings) {
            float rem = ringLife[r] - dt;
            if (rem <= 0.0f) {
                int last = --activeRings;
                if (r != last) {
                    ringX[r] = ringX[last];
                    ringY[r] = ringY[last];
                    ringR0[r] = ringR0[last];
                    ringR1[r] = ringR1[last];
                    ringLife[r] = ringLife[last];
                    ringMaxLife[r] = ringMaxLife[last];
                    ringColor[r] = ringColor[last];
                }
                continue;
            }
            ringLife[r] = rem;
            r++;
        }

        // Update floating texts
        int t = 0;
        while (t < activeTexts) {
            float rem = textLife[t] - dt;
            if (rem <= 0.0f) {
                int last = --activeTexts;
                if (t != last) {
                    textStr[t] = textStr[last];
                    textX[t] = textX[last];
                    textY[t] = textY[last];
                    textVy[t] = textVy[last];
                    textLife[t] = textLife[last];
                    textMaxLife[t] = textMaxLife[last];
                    textColor[t] = textColor[last];
                }
                textStr[last] = null;
                continue;
            }
            textLife[t] = rem;
            textY[t] += textVy[t] * dt;
            t++;
        }

        // Update flash
        if (flashLife > 0.0f) {
            flashLife = Math.max(0.0f, flashLife - dt);
        }
    }

    public void render(GuiGraphics g, int originX, int originY, Font font) {
        // 1. Expanding rings
        for (int i = 0; i < activeRings; i++) {
            float progress = 1.0f - Ease.clamp01(ringLife[i] / Math.max(0.001f, ringMaxLife[i]));
            float eased = Ease.outCubic(progress);
            int cx = originX + Math.round(ringX[i]);
            int cy = originY + Math.round(ringY[i]);
            int rad = Math.max(1, Math.round(ringR0[i] + (ringR1[i] - ringR0[i]) * eased));
            int alpha = (int) (220 * (1.0f - progress));
            if (alpha <= 4) continue;
            int col = (alpha << 24) | (ringColor[i] & 0x00FFFFFF);
            drawPixelRing(g, cx, cy, rad, col);
        }

        // 2. Particles
        for (int i = 0; i < activeParticles; i++) {
            float progress = 1.0f - Ease.clamp01(life[i] / Math.max(0.001f, maxLife[i]));
            int alpha = (int) (255 * (1.0f - progress));
            if (alpha <= 4) continue;
            int col = lerpColorRgb(colorStart[i], colorEnd[i], progress) | (alpha << 24);
            int px = originX + Math.round(x[i]);
            int py = originY + Math.round(y[i]);
            int rad = Math.max(1, Math.round((size0[i] + (size1[i] - size0[i]) * progress) * 0.5f));
            byte s = shape[i];

            if (s == 1) { // CROSS
                g.fill(px - rad, py, px + rad + 1, py + 1, col);
                g.fill(px, py - rad, px + 1, py + rad + 1, col);
            } else if (s == 2) { // RING
                drawPixelRing(g, px, py, Math.max(2, rad + 1), col);
            } else if (s == 3) { // TRAIL
                int ox = originX + Math.round(prevX[i]);
                int oy = originY + Math.round(prevY[i]);
                g.fill(px - rad, py - rad, px + rad, py + rad, col);
                int trailAlpha = (alpha >> 1) << 24;
                int trailCol = trailAlpha | (col & 0x00FFFFFF);
                int mx = (px + ox) >> 1;
                int my = (py + oy) >> 1;
                g.fill(mx - 1, my - 1, mx + 1, my + 1, trailCol);
            } else { // PIXEL
                g.fill(px - rad, py - rad, px + rad, py + rad, col);
            }
        }

        // 3. Floating texts
        if (font != null && activeTexts > 0) {
            for (int i = 0; i < activeTexts; i++) {
                String str = textStr[i];
                if (str == null) continue;
                float progress = 1.0f - Ease.clamp01(textLife[i] / Math.max(0.001f, textMaxLife[i]));
                int alpha = (int) (255 * (1.0f - progress * progress));
                if (alpha <= 10) continue;
                int col = (alpha << 24) | (textColor[i] & 0x00FFFFFF);
                int tx = originX + Math.round(textX[i]);
                int ty = originY + Math.round(textY[i]);
                g.drawCenteredString(font, str, tx, ty, col);
            }
        }
    }

    public void renderFlash(GuiGraphics g, int x0, int y0, int width, int height) {
        float a = getFlashAlpha();
        if (a <= 0.005f) return;
        int alpha = Math.min(255, Math.max(0, Math.round(a * 255.0f)));
        int col = (alpha << 24) | flashColorRgb;
        g.fill(x0, y0, x0 + width, y0 + height, col);
    }

    private int scaleParticleCount(int requested) {
        if (fxLevel <= 0) return 0;
        if (fxLevel == 1) return Math.max(1, (requested + 1) / 2);
        return requested;
    }

    private void spawnParticle(
            float px, float py, float pvx, float pvy,
            float duration, float s0, float s1,
            int cStart, int cEnd, byte shapeOrd,
            float dragFactor, float gravityAccel) {
        if (activeParticles >= MAX) {
            return;
        }
        int idx = activeParticles++;
        x[idx] = px;
        y[idx] = py;
        prevX[idx] = px;
        prevY[idx] = py;
        vx[idx] = pvx;
        vy[idx] = pvy;
        life[idx] = duration;
        maxLife[idx] = duration;
        size0[idx] = s0;
        size1[idx] = s1;
        colorStart[idx] = cStart;
        colorEnd[idx] = cEnd;
        shape[idx] = shapeOrd;
        drag[idx] = dragFactor;
        gravity[idx] = gravityAccel;
    }

    private static void drawPixelRing(GuiGraphics g, int cx, int cy, int r, int color) {
        // 8-way midpoint circle segments (zero alloc)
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

    private static int lerpColorRgb(int c0, int c1, float t) {
        int r0 = (c0 >> 16) & 0xFF;
        int g0 = (c0 >> 8) & 0xFF;
        int b0 = c0 & 0xFF;
        int r1 = (c1 >> 16) & 0xFF;
        int g1 = (c1 >> 8) & 0xFF;
        int b1 = c1 & 0xFF;
        int r = r0 + Math.round((r1 - r0) * t);
        int gr = g0 + Math.round((g1 - g0) * t);
        int b = b0 + Math.round((b1 - b0) * t);
        return (r << 16) | (gr << 8) | b;
    }

    private int nextRandInt() {
        int s = rngState;
        s ^= (s << 13);
        s ^= (s >>> 17);
        s ^= (s << 5);
        rngState = s;
        return s;
    }

    private float nextRandFloat() {
        return (nextRandInt() & 0x00FFFFFF) / (float) 0x01000000;
    }
}
