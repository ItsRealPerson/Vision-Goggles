package dev.itsrealperson.vision_core.scripting;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.ZeroArgFunction;

import java.util.Arrays;

@Environment(EnvType.CLIENT)
public class LuaHudCanvas {

    public interface DrawCommand {
        void execute(GuiGraphics g, Minecraft mc);
    }

    public static final int MAX_FRAME_COMMANDS = 1000;

    static final int OP_TEXT         = 1;
    static final int OP_RECT         = 2;
    static final int OP_PROGRESS_BAR = 3;
    static final int OP_LINE         = 4;
    static final int OP_CIRCLE       = 5;
    static final int OP_DISC         = 6;

    private static final int CIRCLE_SEGMENTS = 32;
    private static final float[] CIRCLE_COS = new float[CIRCLE_SEGMENTS + 1];
    private static final float[] CIRCLE_SIN = new float[CIRCLE_SEGMENTS + 1];

    static {
        double step = (2.0 * Math.PI) / CIRCLE_SEGMENTS;
        for (int i = 0; i <= CIRCLE_SEGMENTS; i++) {
            double angle = i * step;
            CIRCLE_COS[i] = (float) Math.cos(angle);
            CIRCLE_SIN[i] = (float) Math.sin(angle);
        }
    }

    /**
     * Reusable Structure-of-Arrays command buffer that eliminates per-primitive lambda allocations
     * on every HUD frame while preserving exact draw ordering and command capacity caps.
     */
    static final class CommandPool {
        final int maxCapacity;
        int[] op;
        float[] p0;
        float[] p1;
        float[] p2;
        float[] p3;
        float[] p4;
        int[] color;
        String[] text;
        int count;

        CommandPool(int initialCapacity, int maxCapacity) {
            this.maxCapacity = Math.max(1, maxCapacity);
            int cap = Math.min(this.maxCapacity, Math.max(1, initialCapacity));
            this.op = new int[cap];
            this.p0 = new float[cap];
            this.p1 = new float[cap];
            this.p2 = new float[cap];
            this.p3 = new float[cap];
            this.p4 = new float[cap];
            this.color = new int[cap];
            this.text = new String[cap];
            this.count = 0;
        }

        boolean push(int opcode, float a0, float a1, float a2, float a3, float a4, int argb, String str) {
            if (count >= maxCapacity) {
                return false;
            }
            if (count == op.length) {
                int newCap = Math.min(maxCapacity, op.length << 1);
                op = Arrays.copyOf(op, newCap);
                p0 = Arrays.copyOf(p0, newCap);
                p1 = Arrays.copyOf(p1, newCap);
                p2 = Arrays.copyOf(p2, newCap);
                p3 = Arrays.copyOf(p3, newCap);
                p4 = Arrays.copyOf(p4, newCap);
                color = Arrays.copyOf(color, newCap);
                text = Arrays.copyOf(text, newCap);
            }
            int idx = count++;
            op[idx] = opcode;
            p0[idx] = a0;
            p1[idx] = a1;
            p2[idx] = a2;
            p3[idx] = a3;
            p4[idx] = a4;
            color[idx] = argb;
            text[idx] = str;
            return true;
        }

        void reset() {
            if (count > 0) {
                Arrays.fill(text, 0, count, null);
                count = 0;
            }
        }
    }

    private static final CommandPool FRAME_POOL = new CommandPool(64, MAX_FRAME_COMMANDS);

    private static boolean queueCommand(int opcode, float p0, float p1, float p2, float p3, float p4, int color, String text) {
        synchronized (FRAME_POOL) {
            return FRAME_POOL.push(opcode, p0, p1, p2, p3, p4, color, text);
        }
    }

    // Alert banner state
    private static String currentAlertText = null;
    private static int currentAlertColor = 0xFFFF2222;
    private static long alertEndTime = 0;

    public static void register(Globals globals) {
        LuaTable hud = new LuaTable();

        hud.set("getWidth", new ZeroArgFunction() {
            @Override
            public LuaValue call() {
                Minecraft mc = Minecraft.getInstance();
                return LuaValue.valueOf(mc.getWindow().getGuiScaledWidth());
            }
        });

        hud.set("getHeight", new ZeroArgFunction() {
            @Override
            public LuaValue call() {
                Minecraft mc = Minecraft.getInstance();
                return LuaValue.valueOf(mc.getWindow().getGuiScaledHeight());
            }
        });

        hud.set("drawText", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                int x = args.checkint(1);
                int y = args.checkint(2);
                String text = args.checkjstring(3);
                int color = LuaSandboxRuntime.parseColor(args.optjstring(4, "#00FF00"));
                float scale = (float) args.optdouble(5, 1.0);

                queueCommand(OP_TEXT, x, y, scale, 0f, 0f, color, text);
                return LuaValue.NIL;
            }
        });

        hud.set("drawRect", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                int x = args.checkint(1);
                int y = args.checkint(2);
                int w = args.checkint(3);
                int h = args.checkint(4);
                int color = LuaSandboxRuntime.parseColor(args.optjstring(5, "#FFFFFF"));

                queueCommand(OP_RECT, x, y, w, h, 0f, color, null);
                return LuaValue.NIL;
            }
        });

        hud.set("drawProgressBar", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                int x = args.checkint(1);
                int y = args.checkint(2);
                int w = args.checkint(3);
                int h = args.checkint(4);
                float progress = Math.max(0.0f, Math.min(1.0f, (float) args.checkdouble(5)));
                int color = LuaSandboxRuntime.parseColor(args.optjstring(6, "#00FF88"));

                queueCommand(OP_PROGRESS_BAR, x, y, w, h, progress, color, null);
                return LuaValue.NIL;
            }
        });

        hud.set("showAlert", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                String text = args.checkjstring(1);
                int color = LuaSandboxRuntime.parseColor(args.optjstring(2, "#FF3333"));
                double durationSec = args.optdouble(3, 2.5);

                currentAlertText = text;
                currentAlertColor = color;
                alertEndTime = System.currentTimeMillis() + (long) (durationSec * 1000);

                return LuaValue.NIL;
            }
        });

        // Draw a line between two screen points as a single 1px-thick oriented quad
        hud.set("drawLine", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                int x1 = args.checkint(1);
                int y1 = args.checkint(2);
                int x2 = args.checkint(3);
                int y2 = args.checkint(4);
                int color = LuaSandboxRuntime.parseColor(args.optjstring(5, "#FFFFFF"));

                queueCommand(OP_LINE, x1, y1, x2, y2, 0f, color, null);
                return LuaValue.NIL;
            }
        });

        // Draw a 32-segment polygon circle outline at (cx, cy) with radius in a single BufferBuilder batch
        hud.set("drawCircle", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                int cx = args.checkint(1);
                int cy = args.checkint(2);
                int radius = Math.min(512, Math.max(1, args.checkint(3)));
                int color = LuaSandboxRuntime.parseColor(args.optjstring(4, "#FFFFFF"));

                queueCommand(OP_CIRCLE, cx, cy, radius, 0f, 0f, color, null);
                return LuaValue.NIL;
            }
        });

        // Draw a filled circle (disc) as a single 32-segment triangle batch
        hud.set("drawDisc", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                int cx = args.checkint(1);
                int cy = args.checkint(2);
                int radius = Math.min(512, Math.max(1, args.checkint(3)));
                int color = LuaSandboxRuntime.parseColor(args.optjstring(4, "#FFFFFF"));

                queueCommand(OP_DISC, cx, cy, radius, 0f, 0f, color, null);
                return LuaValue.NIL;
            }
        });

        hud.set("getTextWidth", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                String text = args.checkjstring(1);
                float scale = (float) args.optdouble(2, 1.0);
                Minecraft mc = Minecraft.getInstance();
                return LuaValue.valueOf(mc.font.width(text) * scale);
            }
        });

        globals.set("hud", hud);
    }

    public static void render(GuiGraphics g, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        // Render queued frame commands from the flat zero-alloc pool
        synchronized (FRAME_POOL) {
            int n = FRAME_POOL.count;
            for (int i = 0; i < n; i++) {
                try {
                    executePooledCommand(g, mc, FRAME_POOL, i);
                } catch (Exception ignored) {
                }
            }
            FRAME_POOL.reset();
        }

        // Render active tactical alert banner
        if (currentAlertText != null && System.currentTimeMillis() < alertEndTime) {
            long remaining = alertEndTime - System.currentTimeMillis();
            // Blinking effect (cycle every 300ms)
            boolean blinkOn = (remaining / 300) % 2 == 0;
            if (blinkOn) {
                int screenWidth = mc.getWindow().getGuiScaledWidth();
                int textW = mc.font.width(currentAlertText);
                int cx = (screenWidth - textW) / 2;
                int cy = 35;

                // Translucent background
                g.fill(cx - 10, cy - 4, cx + textW + 10, cy + 14, 0xAA000000);
                // Warning text
                g.drawString(mc.font, currentAlertText, cx, cy, currentAlertColor, true);
            }
        } else {
            currentAlertText = null;
        }

        g.flush();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    private static void executePooledCommand(GuiGraphics g, Minecraft mc, CommandPool pool, int idx) {
        int opcode = pool.op[idx];
        int color = pool.color[idx];
        switch (opcode) {
            case OP_TEXT -> {
                float x = pool.p0[idx];
                float y = pool.p1[idx];
                float scale = pool.p2[idx];
                String text = pool.text[idx];
                if (text == null) return;
                g.pose().pushPose();
                g.pose().translate(x, y, 0);
                if (scale != 1.0f) {
                    g.pose().scale(scale, scale, 1.0f);
                }
                g.drawString(mc.font, text, 0, 0, color, false);
                g.pose().popPose();
            }
            case OP_RECT -> {
                int x = (int) pool.p0[idx];
                int y = (int) pool.p1[idx];
                int w = (int) pool.p2[idx];
                int h = (int) pool.p3[idx];
                g.fill(x, y, x + w, y + h, color);
            }
            case OP_PROGRESS_BAR -> {
                int x = (int) pool.p0[idx];
                int y = (int) pool.p1[idx];
                int w = (int) pool.p2[idx];
                int h = (int) pool.p3[idx];
                float progress = pool.p4[idx];
                // Background outline
                g.fill(x, y, x + w, y + h, 0x88111111);
                // Progress fill
                int fillW = (int) (w * progress);
                if (fillW > 0) {
                    g.fill(x, y, x + fillW, y + h, color);
                }
            }
            case OP_LINE -> {
                float x1 = pool.p0[idx];
                float y1 = pool.p1[idx];
                float x2 = pool.p2[idx];
                float y2 = pool.p3[idx];
                float dx = x2 - x1;
                float dy = y2 - y1;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                if (len < 0.001f) return;

                float nx = -dy / len * 0.5f;
                float ny = dx / len * 0.5f;

                int a = (color >> 24) & 0xFF;
                int r = (color >> 16) & 0xFF;
                int gr = (color >> 8) & 0xFF;
                int b = color & 0xFF;

                Matrix4f matrix = g.pose().last().pose();
                g.flush();
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.disableCull();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);

                Tesselator tesselator = Tesselator.getInstance();
                BufferBuilder builder = tesselator.getBuilder();
                builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                builder.vertex(matrix, x1 + nx, y1 + ny, 0).color(r, gr, b, a).endVertex();
                builder.vertex(matrix, x1 - nx, y1 - ny, 0).color(r, gr, b, a).endVertex();
                builder.vertex(matrix, x2 - nx, y2 - ny, 0).color(r, gr, b, a).endVertex();
                builder.vertex(matrix, x2 + nx, y2 + ny, 0).color(r, gr, b, a).endVertex();
                tesselator.end();

                RenderSystem.enableCull();
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            }
            case OP_CIRCLE -> {
                float cx = pool.p0[idx];
                float cy = pool.p1[idx];
                float radius = pool.p2[idx];
                float rIn = radius - 0.5f;
                float rOut = radius + 0.5f;

                int a = (color >> 24) & 0xFF;
                int red = (color >> 16) & 0xFF;
                int gr = (color >> 8) & 0xFF;
                int b = color & 0xFF;

                Matrix4f matrix = g.pose().last().pose();
                g.flush();
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.disableCull();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);

                Tesselator tesselator = Tesselator.getInstance();
                BufferBuilder builder = tesselator.getBuilder();
                builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
                    float cos1 = CIRCLE_COS[i];
                    float sin1 = CIRCLE_SIN[i];
                    float cos2 = CIRCLE_COS[i + 1];
                    float sin2 = CIRCLE_SIN[i + 1];

                    builder.vertex(matrix, cx + cos1 * rIn, cy + sin1 * rIn, 0).color(red, gr, b, a).endVertex();
                    builder.vertex(matrix, cx + cos1 * rOut, cy + sin1 * rOut, 0).color(red, gr, b, a).endVertex();
                    builder.vertex(matrix, cx + cos2 * rOut, cy + sin2 * rOut, 0).color(red, gr, b, a).endVertex();
                    builder.vertex(matrix, cx + cos2 * rIn, cy + sin2 * rIn, 0).color(red, gr, b, a).endVertex();
                }
                tesselator.end();

                RenderSystem.enableCull();
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            }
            case OP_DISC -> {
                float cx = pool.p0[idx];
                float cy = pool.p1[idx];
                float radius = pool.p2[idx];

                int a = (color >> 24) & 0xFF;
                int red = (color >> 16) & 0xFF;
                int gr = (color >> 8) & 0xFF;
                int b = color & 0xFF;

                Matrix4f matrix = g.pose().last().pose();
                g.flush();
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.disableCull();
                RenderSystem.setShader(GameRenderer::getPositionColorShader);

                Tesselator tesselator = Tesselator.getInstance();
                BufferBuilder builder = tesselator.getBuilder();
                builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
                for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
                    float x1 = cx + CIRCLE_COS[i] * radius;
                    float y1 = cy + CIRCLE_SIN[i] * radius;
                    float x2 = cx + CIRCLE_COS[i + 1] * radius;
                    float y2 = cy + CIRCLE_SIN[i + 1] * radius;

                    builder.vertex(matrix, cx, cy, 0).color(red, gr, b, a).endVertex();
                    builder.vertex(matrix, x1, y1, 0).color(red, gr, b, a).endVertex();
                    builder.vertex(matrix, x2, y2, 0).color(red, gr, b, a).endVertex();
                }
                tesselator.end();

                RenderSystem.enableCull();
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            }
            default -> {
            }
        }
    }
}
