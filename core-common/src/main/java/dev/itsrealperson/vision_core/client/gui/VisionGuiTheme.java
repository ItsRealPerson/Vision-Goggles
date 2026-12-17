package dev.itsrealperson.vision_core.client.gui;

import net.minecraft.client.gui.GuiGraphics;

/** Unified beveled-Minecraft GUI palette and helpers. */
public final class VisionGuiTheme {
    private VisionGuiTheme() {}

    public static final int BG_PANEL = 0xFF2B2F36;
    public static final int BG_INSET = 0xFF1C2026;
    public static final int BG_SLOT = 0xFF22262C;
    public static final int BG_BUTTON = 0xFF343A44;
    public static final int BG_BUTTON_HOVER = 0xFF414956;
    public static final int BORDER_OUTER = 0xFF0E1012;
    public static final int BEVEL_LIGHT = 0xFF545B66;
    public static final int BEVEL_SHADOW = 0xFF181B20;

    public static final int ACCENT_INFO = 0xFF4CC9C0;
    public static final int ACCENT_OK = 0xFF4CD97B;
    public static final int ACCENT_WARN = 0xFFE5B84B;
    public static final int ACCENT_DANGER = 0xFFD9534F;

    public static final int TEXT_PRIMARY = 0xFFE6EDF3;
    public static final int TEXT_MUTED = 0xFF9AA4B2;
    public static final int TEXT_DISABLED = 0xFF66707D;

    public static void drawBeveledPanel(GuiGraphics g, int x, int y, int w, int h) {
        drawBeveledPanel(g, x, y, w, h, BG_PANEL, BEVEL_LIGHT, BEVEL_SHADOW);
    }

    public static void drawBeveledPanel(GuiGraphics g, int x, int y, int w, int h, int fill, int hi, int sh) {
        g.fill(x, y, x + w, y + h, BORDER_OUTER);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, hi);
        g.fill(x + 1, y + 1, x + 2, y + h - 1, hi);
        g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, sh);
        g.fill(x + w - 2, y + 1, x + w - 1, y + h - 1, sh);
    }

    public static void drawRecessedBox(GuiGraphics g, int x, int y, int w, int h) {
        drawBeveledPanel(g, x, y, w, h, BG_INSET, BEVEL_SHADOW, BEVEL_LIGHT);
    }

    public static void drawButton(GuiGraphics g, int x, int y, int w, int h, boolean hovered, boolean active) {
        if (!active) {
            drawBeveledPanel(g, x, y, w, h, BG_INSET, BEVEL_SHADOW, BEVEL_SHADOW);
        } else {
            drawBeveledPanel(g, x, y, w, h, hovered ? BG_BUTTON_HOVER : BG_BUTTON, BEVEL_LIGHT, BEVEL_SHADOW);
        }
    }
}
