package dev.itsrealperson.vision_goggles.client.gui.minigame;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.itsrealperson.vision_core.client.gui.VisionGuiTheme;
import dev.itsrealperson.vision_core.client.gui.minigame.Ease;
import dev.itsrealperson.vision_core.client.gui.minigame.GuiFx;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Step 3 ({@link GoggleAssemblyMinigame.Step#CALIBRATE}) mechanic for {@code ORDNANCE} blueprints:
 * 3-wire fuze sequence cutting (2 rounds with distinct seeded permutations of {@code [0, 1, 2]},
 * 2.0s initial order reveal, 1.0s re-reveal on wrong cut).
 */
public final class OrdnanceFuseMechanic implements AssemblyStepMechanic {

    public static final int WIRE_COUNT = 3;
    public static final int TOTAL_ROUNDS = 2;
    public static final int TOTAL_CUTS = WIRE_COUNT * TOTAL_ROUNDS; // 6
    public static final float INITIAL_REVEAL_SECONDS = 2.0f;
    public static final float MISTAKE_REVEAL_SECONDS = 1.0f;

    private static final ResourceLocation TEX_FUSE =
            new ResourceLocation("vision_goggles", "textures/gui/minigame/ordnance_fuse.png"); // 64x32

    // 64x32 rendered at 2x = 128x64 centered inside work area
    private static final int SPRITE_W = 128;
    private static final int SPRITE_H = 64;
    private static final int SPRITE_X = GoggleAssemblyMinigame.WORK_X + (GoggleAssemblyMinigame.WORK_W - SPRITE_W) / 2;
    private static final int SPRITE_Y = GoggleAssemblyMinigame.WORK_Y + (GoggleAssemblyMinigame.WORK_H - SPRITE_H) / 2;

    // Wire channel x-span inside the 2x sprite (matches ordnance_fuse.png x=12..51 -> +24..+102)
    private static final int WIRE_X0 = SPRITE_X + 24;
    private static final int WIRE_X1 = SPRITE_X + 104;
    private static final float WIRE_CX = (WIRE_X0 + WIRE_X1) * 0.5f;
    // Wire y centers aligned with terminal posts in ordnance_fuse.png (y=9.5, 15.5, 21.5 -> *2 = +19, +31, +43)
    private static final int[] WIRE_Y = {
            SPRITE_Y + 19,
            SPRITE_Y + 31,
            SPRITE_Y + 43
    };
    private static final int WIRE_HIT_HALF_H = 6;

    // All 6 permutations of [0, 1, 2]
    private static final int[][] PERMUTATIONS = {
            {0, 1, 2},
            {0, 2, 1},
            {1, 0, 2},
            {1, 2, 0},
            {2, 0, 1},
            {2, 1, 0}
    };

    private static final String[] ORDER_LABELS = {"1", "2", "3"};
    private static final String[] ROUND_BADGES = {"1/2", "2/2"};
    private static final Component FOOTER_HINT =
            Component.translatable("gui.vision_goggles.minigame.ordnance.hint.fuse");

    private final int[][] roundOrders = new int[TOTAL_ROUNDS][WIRE_COUNT];
    private final boolean[] wireCut = new boolean[WIRE_COUNT];

    private int round = 0;
    private int nextCutIndex = 0;
    private int totalCutsDone = 0;
    private int firstTryHits = 0;
    private boolean hadMistakeOnCurrentCut = false;
    private int mistakes = 0;
    private float revealTimer = INITIAL_REVEAL_SECONDS;
    private boolean completed = false;

    public OrdnanceFuseMechanic(@Nullable GoggleAssemblyMinigame.BlueprintVisualProfile profile) {
        generateOrders(0x4655534553454544L);
    }

    @Override
    public boolean handlesStep(GoggleAssemblyMinigame.Step step) {
        return step == GoggleAssemblyMinigame.Step.CALIBRATE;
    }

    @Override
    public boolean isStepComplete(GoggleAssemblyMinigame.Step step) {
        return step == GoggleAssemblyMinigame.Step.CALIBRATE && completed;
    }

    @Override
    public void init(MechanicContext ctx) {
        resetState(ctx != null ? ctx.seed() : 0x4655534553454544L);
    }

    @Override
    public void onSeedChanged(long seed, MechanicContext ctx) {
        resetState(seed);
    }

    private void resetState(long seed) {
        this.round = 0;
        this.nextCutIndex = 0;
        this.totalCutsDone = 0;
        this.firstTryHits = 0;
        this.hadMistakeOnCurrentCut = false;
        this.mistakes = 0;
        this.revealTimer = INITIAL_REVEAL_SECONDS;
        this.completed = false;
        for (int i = 0; i < WIRE_COUNT; i++) {
            wireCut[i] = false;
        }
        generateOrders(seed);
    }

    private void generateOrders(long seed) {
        long s0 = mix64(seed ^ 0x517CC1B727220A95L);
        int p0 = Math.floorMod((int) (s0 ^ (s0 >>> 32)), PERMUTATIONS.length);
        long s1 = mix64(s0 + 0x9E3779B97F4A7C15L);
        int offset = 1 + Math.floorMod((int) (s1 ^ (s1 >>> 32)), PERMUTATIONS.length - 1);
        int p1 = (p0 + offset) % PERMUTATIONS.length; // Guaranteed distinct from p0

        for (int i = 0; i < WIRE_COUNT; i++) {
            roundOrders[0][i] = PERMUTATIONS[p0][i];
            roundOrders[1][i] = PERMUTATIONS[p1][i];
        }
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    @Override
    public void update(GoggleAssemblyMinigame.Step step, float dt, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.CALIBRATE || completed || dt <= 0.0f) {
            return;
        }
        if (revealTimer > 0.0f) {
            revealTimer = Math.max(0.0f, revealTimer - dt);
        }
    }

    @Override
    public boolean mouseClicked(GoggleAssemblyMinigame.Step step, float lx, float ly, int button, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.CALIBRATE || completed || button != 0) {
            return true;
        }
        int clickedWire = hitTestWire(lx, ly);
        if (clickedWire < 0 || wireCut[clickedWire]) {
            return true;
        }

        int expectedWire = roundOrders[round][nextCutIndex];
        float wy = WIRE_Y[clickedWire];
        int wireColor = GoggleAssemblyMinigame.WIRE_COLORS[clickedWire];

        if (clickedWire == expectedWire) {
            wireCut[clickedWire] = true;
            if (!hadMistakeOnCurrentCut) {
                firstTryHits++;
            }
            hadMistakeOnCurrentCut = false;
            nextCutIndex++;
            totalCutsDone++;

            if (ctx != null) {
                ctx.fx().burst(WIRE_CX, wy, 12, 24.0f, 68.0f, 0.34f, 2.4f, 1.0f,
                        wireColor, 0xFFFFFFFF, GuiFx.Shape.PIXEL, 0.90f, 95.0f);
                ctx.fx().floatText(WIRE_CX, wy - 7.0f, "OK", VisionGuiTheme.ACCENT_OK, 0.55f);
                ctx.sound().playFuseCut(totalCutsDone);
            }

            if (nextCutIndex >= WIRE_COUNT) {
                round++;
                if (round >= TOTAL_ROUNDS) {
                    completed = true;
                } else {
                    for (int i = 0; i < WIRE_COUNT; i++) {
                        wireCut[i] = false;
                    }
                    nextCutIndex = 0;
                    hadMistakeOnCurrentCut = false;
                    revealTimer = INITIAL_REVEAL_SECONDS;
                }
            }
        } else {
            mistakes++;
            hadMistakeOnCurrentCut = true;
            revealTimer = MISTAKE_REVEAL_SECONDS;

            if (ctx != null) {
                if (ctx.fx().getFxLevel() > 0) {
                    ctx.fx().flash(0.35f, 0.22f, VisionGuiTheme.ACCENT_DANGER & 0x00FFFFFF);
                }
                ctx.shake().trigger(1.8f, 0.22f);
                ctx.sound().playFuseWrong();
            }
        }
        return true;
    }

    private static int hitTestWire(float lx, float ly) {
        if (lx < WIRE_X0 - 4 || lx > WIRE_X1 + 4) {
            return -1;
        }
        for (int i = 0; i < WIRE_COUNT; i++) {
            if (Math.abs(ly - WIRE_Y[i]) <= WIRE_HIT_HALF_H) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public void render(GoggleAssemblyMinigame.Step step, GuiGraphics g, Font font, int mx, int my, int mouseX, int mouseY, MechanicContext ctx) {
        if (step != GoggleAssemblyMinigame.Step.CALIBRATE) {
            return;
        }
        int sx = mx + SPRITE_X;
        int sy = my + SPRITE_Y;
        int wx0 = mx + WIRE_X0;
        int wx1 = mx + WIRE_X1;
        int wcx = mx + Math.round(WIRE_CX);

        // 1. Fuze housing sprite (64x32 at 2x = 128x64)
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(TEX_FUSE, sx, sy, SPRITE_W, SPRITE_H, 0.0f, 0.0f, 64, 32, 64, 32);

        // 2. Render 3 colored wires (intact or cut with gap + bare copper tips)
        int hovered = hitTestWire(mouseX - mx, mouseY - my);
        int activeRound = Math.min(round, TOTAL_ROUNDS - 1);

        for (int i = 0; i < WIRE_COUNT; i++) {
            int wy = my + WIRE_Y[i];
            int color = GoggleAssemblyMinigame.WIRE_COLORS[i];
            int darkOutline = VisionGuiTheme.BORDER_OUTER;
            if (wireCut[i]) {
                // Left stub and right stub with central gap
                int leftEnd = wcx - 9;
                int rightStart = wcx + 9;
                g.fill(wx0, wy - 2, leftEnd, wy + 2, darkOutline);
                g.fill(wx0, wy - 1, leftEnd - 1, wy + 1, color);
                g.fill(leftEnd - 1, wy - 1, leftEnd + 1, wy + 1, 0xFFE39A3A); // copper core

                g.fill(rightStart, wy - 2, wx1, wy + 2, darkOutline);
                g.fill(rightStart + 1, wy - 1, wx1, wy + 1, color);
                g.fill(rightStart - 1, wy - 1, rightStart + 1, wy + 1, 0xFFE39A3A);
            } else {
                // Hover highlight behind intact wire
                if (hovered == i) {
                    g.fill(wx0, wy - 4, wx1, wy + 4, 0x33FFFFFF);
                }
                g.fill(wx0, wy - 2, wx1, wy + 2, darkOutline);
                g.fill(wx0, wy - 1, wx1, wy + 1, color);
                // Specular top pixel line
                g.fill(wx0 + 2, wy - 1, wx1 - 2, wy, 0x55FFFFFF);
            }
        }

        // 3. Order numbers (1, 2, 3) displayed during reveal window
        if (revealTimer > 0.0f && !completed) {
            float fade = Ease.clamp01(revealTimer / 0.35f);
            int alpha = Math.max(40, Math.min(255, Math.round(fade * 255.0f)));
            int bgCol = ((alpha * 200 / 255) << 24) | (VisionGuiTheme.BG_INSET & 0x00FFFFFF);
            int txtCol = (alpha << 24) | (VisionGuiTheme.TEXT_PRIMARY & 0x00FFFFFF);
            int borderCol = (alpha << 24) | (VisionGuiTheme.ACCENT_WARN & 0x00FFFFFF);

            for (int stepIdx = 0; stepIdx < WIRE_COUNT; stepIdx++) {
                int wireIdx = roundOrders[activeRound][stepIdx];
                if (wireCut[wireIdx]) {
                    continue;
                }
                int wy = my + WIRE_Y[wireIdx];
                int bx = wcx - 6;
                int by = wy - 5;
                g.fill(bx - 1, by - 1, bx + 13, by + 11, borderCol);
                g.fill(bx, by, bx + 12, by + 10, bgCol);
                g.drawCenteredString(font, ORDER_LABELS[stepIdx], wcx, by + 1, txtCol);
            }
        }

        // 4. Compact round indicator badge (zero alloc)
        int badgeX = mx + GoggleAssemblyMinigame.WORK_X + 8;
        int badgeY = my + GoggleAssemblyMinigame.WORK_Y + 8;
        VisionGuiTheme.drawRecessedBox(g, badgeX, badgeY, 36, 16);
        g.drawCenteredString(font, ROUND_BADGES[activeRound], badgeX + 18, badgeY + 4, VisionGuiTheme.TEXT_PRIMARY);
    }

    @Override
    public double getAccuracy() {
        return Ease.clamp01(firstTryHits / (float) TOTAL_CUTS);
    }

    @Override
    public int getMistakes() {
        return mistakes;
    }

    @Override
    public String getStepLabelKey(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.CALIBRATE)
                ? "gui.vision_goggles.minigame.ordnance.step.fuse"
                : null;
    }

    @Override
    public String getPhaseCardKey(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.CALIBRATE)
                ? "gui.vision_goggles.minigame.ordnance.phase.fuse"
                : null;
    }

    @Override
    public String getPhaseCardFallback(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.CALIBRATE) ? "PHASE 3 · FUZE" : null;
    }

    @Override
    public Component getFooterHint(GoggleAssemblyMinigame.Step step) {
        return (step == GoggleAssemblyMinigame.Step.CALIBRATE) ? FOOTER_HINT : null;
    }

    // ─── Getters for tests & inspection ───────────────────────────────────────

    public int getRound() { return round; }
    public int getNextCutIndex() { return nextCutIndex; }
    public float getRevealTimer() { return revealTimer; }
    public boolean isOrderVisible() { return revealTimer > 0.0f && !completed; }
    public int getExpectedWireIndex() {
        return roundOrders[Math.min(round, TOTAL_ROUNDS - 1)][Math.min(nextCutIndex, WIRE_COUNT - 1)];
    }
    public int getRoundOrder(int r, int stepIdx) {
        return roundOrders[Math.max(0, Math.min(TOTAL_ROUNDS - 1, r))][Math.max(0, Math.min(WIRE_COUNT - 1, stepIdx))];
    }
    public boolean isWireCut(int wireIdx) {
        return wireIdx >= 0 && wireIdx < WIRE_COUNT && wireCut[wireIdx];
    }
    public float getWireCenterX(int wireIdx) { return WIRE_CX; }
    public float getWireCenterY(int wireIdx) { return WIRE_Y[Math.max(0, Math.min(WIRE_COUNT - 1, wireIdx))]; }
    public int getFirstTryHits() { return firstTryHits; }
}
