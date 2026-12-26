package dev.itsrealperson.vision_core.client.lighting;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.itsrealperson.vision_core.VisionCore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

/**
 * Vanilla terrain depth backend for VisionShadowMapRenderer.
 * Renders visible RenderChunk VBOs (solid + cutout) using a minimal GLSL 150 depth-only shader.
 */
public final class VanillaTerrainShadowBackend implements TerrainShadowBackend {

    private static final String DEPTH_VERT =
            "#version 150\n" +
            "in vec3 Position;\n" +
            "uniform mat4 u_LightVP;\n" +
            "uniform vec3 u_ChunkOffset;\n" +
            "void main() {\n" +
            "    gl_Position = u_LightVP * vec4(Position + u_ChunkOffset, 1.0);\n" +
            "}\n";

    private static final String DEPTH_FRAG =
            "#version 150\n" +
            "void main() {\n" +
            "}\n";

    private static final String CUTOUT_DEPTH_VERT =
            "#version 150\n" +
            "in vec3 Position;\n" +
            "in vec2 UV0;\n" +
            "uniform mat4 u_LightVP;\n" +
            "uniform vec3 u_ChunkOffset;\n" +
            "out vec2 v_Uv;\n" +
            "void main() {\n" +
            "    v_Uv = UV0;\n" +
            "    gl_Position = u_LightVP * vec4(Position + u_ChunkOffset, 1.0);\n" +
            "}\n";

    private static final String CUTOUT_DEPTH_FRAG =
            "#version 150\n" +
            "in vec2 v_Uv;\n" +
            "uniform sampler2D u_BlockTex;\n" +
            "void main() {\n" +
            "    if (texture(u_BlockTex, v_Uv).a < 0.5) discard;\n" +
            "}\n";

    private int depthProgram = 0;
    private int uLightVP = -1;
    private int uChunkOffset = -1;
    private int cutoutDepthProgram = 0;
    private int uCutoutLightVP = -1;
    private int uCutoutChunkOffset = -1;
    private int uCutoutBlockTex = -1;
    private boolean initFailed = false;

    private final Matrix4f scratchVP = new Matrix4f();
    private final float[] vpBuf = new float[16];

    @Override
    public boolean isAvailable() {
        if (initFailed) return false;
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.levelRenderer instanceof ShadowChunkProvider;
    }

    @Override
    public void renderTerrainDepth(Matrix4f lightView, Matrix4f lightProj, double camX, double camY, double camZ) {
        if (initFailed) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !(mc.levelRenderer instanceof ShadowChunkProvider provider)) return;
        if (!ensureShader()) return;

        scratchVP.set(lightProj).mul(lightView);
        scratchVP.get(vpBuf);

        int blockAtlasTexId = resolveBlockAtlasTextureId(mc);
        boolean useCutoutAlpha = (cutoutDepthProgram != 0 && blockAtlasTexId > 0);
        if (useCutoutAlpha) {
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GlStateManager._bindTexture(blockAtlasTexId);
            GlStateManager._glUseProgram(cutoutDepthProgram);
            if (uCutoutLightVP != -1) {
                GL20.glUniformMatrix4fv(uCutoutLightVP, false, vpBuf);
            }
            if (uCutoutBlockTex != -1) {
                GL20.glUniform1i(uCutoutBlockTex, 0);
            }
        }

        GlStateManager._glUseProgram(depthProgram);
        if (uLightVP != -1) {
            GL20.glUniformMatrix4fv(uLightVP, false, vpBuf);
        }

        RenderType solid = RenderType.solid();
        RenderType cutout = RenderType.cutout();
        RenderType cutoutMipped = RenderType.cutoutMipped();
        final int[] activeProg = {depthProgram};

        provider.vision_core$forEachVisibleChunk(chunk -> {
            if (chunk == null) return;
            ChunkRenderDispatcher.CompiledChunk compiled = chunk.getCompiledChunk();
            if (compiled == null) return;

            boolean hasSolid = !compiled.isEmpty(solid);
            boolean hasCutout = !compiled.isEmpty(cutout);
            boolean hasCutoutMipped = !compiled.isEmpty(cutoutMipped);
            if (!hasSolid && !hasCutout && !hasCutoutMipped) return;

            BlockPos origin = chunk.getOrigin();
            float ox = (float) (origin.getX() - camX);
            float oy = (float) (origin.getY() - camY);
            float oz = (float) (origin.getZ() - camZ);

            // Distance cull chunks beyond 48 blocks from camera
            if (ox * ox + oy * oy + oz * oz > 48.0f * 48.0f) return;

            if (hasSolid) {
                if (activeProg[0] != depthProgram) {
                    GlStateManager._glUseProgram(depthProgram);
                    activeProg[0] = depthProgram;
                }
                if (uChunkOffset != -1) {
                    GL20.glUniform3f(uChunkOffset, ox, oy, oz);
                }
                drawLayer(chunk, solid);
            }
            if (hasCutout || hasCutoutMipped) {
                int targetProg = useCutoutAlpha ? cutoutDepthProgram : depthProgram;
                int offsetLoc = useCutoutAlpha ? uCutoutChunkOffset : uChunkOffset;
                if (activeProg[0] != targetProg) {
                    GlStateManager._glUseProgram(targetProg);
                    activeProg[0] = targetProg;
                }
                if (offsetLoc != -1) {
                    GL20.glUniform3f(offsetLoc, ox, oy, oz);
                }
                if (hasCutout) drawLayer(chunk, cutout);
                if (hasCutoutMipped) drawLayer(chunk, cutoutMipped);
            }
        });

        VertexBuffer.unbind();
    }

    private static int resolveBlockAtlasTextureId(Minecraft mc) {
        try {
            if (mc.getTextureManager() == null) return 0;
            AbstractTexture tex = mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
            return (tex != null) ? tex.getId() : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static void drawLayer(ChunkRenderDispatcher.RenderChunk chunk, RenderType rt) {
        VertexBuffer vb = chunk.getBuffer(rt);
        if (vb == null || vb.isInvalid()) return;
        vb.bind();
        vb.draw();
    }

    public boolean ensureShader() {
        if (depthProgram != 0) return true;
        if (initFailed) return false;
        try {
            int vs = compileShader(GL20.GL_VERTEX_SHADER, DEPTH_VERT, "vg_shadow_depth.vsh");
            if (vs == 0) {
                initFailed = true;
                return false;
            }
            int fs = compileShader(GL20.GL_FRAGMENT_SHADER, DEPTH_FRAG, "vg_shadow_depth.fsh");
            if (fs == 0) {
                GL20.glDeleteShader(vs);
                initFailed = true;
                return false;
            }
            int prog = GL20.glCreateProgram();
            GL20.glAttachShader(prog, vs);
            GL20.glAttachShader(prog, fs);
            // Position is always attribute 0 in Minecraft's DefaultVertexFormat.BLOCK / POSITION
            GL20.glBindAttribLocation(prog, 0, "Position");
            GL20.glLinkProgram(prog);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL20.GL_FALSE) {
                VisionCore.LOGGER.error("[Vision Goggles] Shadow depth shader link failed: {}", GL20.glGetProgramInfoLog(prog));
                GL20.glDeleteProgram(prog);
                initFailed = true;
                return false;
            }
            depthProgram = prog;
            uLightVP = GL20.glGetUniformLocation(prog, "u_LightVP");
            uChunkOffset = GL20.glGetUniformLocation(prog, "u_ChunkOffset");
            initCutoutShader();
            return true;
        } catch (Throwable t) {
            VisionCore.LOGGER.error("[Vision Goggles] Failed to compile shadow depth shader", t);
            initFailed = true;
            return false;
        }
    }

    private void initCutoutShader() {
        try {
            int vs = compileShader(GL20.GL_VERTEX_SHADER, CUTOUT_DEPTH_VERT, "vg_shadow_cutout.vsh");
            if (vs == 0) return;
            int fs = compileShader(GL20.GL_FRAGMENT_SHADER, CUTOUT_DEPTH_FRAG, "vg_shadow_cutout.fsh");
            if (fs == 0) {
                GL20.glDeleteShader(vs);
                return;
            }
            int prog = GL20.glCreateProgram();
            GL20.glAttachShader(prog, vs);
            GL20.glAttachShader(prog, fs);
            // DefaultVertexFormat.BLOCK: 0=Position, 1=Color, 2=UV0
            GL20.glBindAttribLocation(prog, 0, "Position");
            GL20.glBindAttribLocation(prog, 2, "UV0");
            GL20.glLinkProgram(prog);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL20.GL_FALSE) {
                VisionCore.LOGGER.warn("[Vision Goggles] Cutout shadow depth shader link failed: {}", GL20.glGetProgramInfoLog(prog));
                GL20.glDeleteProgram(prog);
                return;
            }
            cutoutDepthProgram = prog;
            uCutoutLightVP = GL20.glGetUniformLocation(prog, "u_LightVP");
            uCutoutChunkOffset = GL20.glGetUniformLocation(prog, "u_ChunkOffset");
            uCutoutBlockTex = GL20.glGetUniformLocation(prog, "u_BlockTex");
        } catch (Throwable t) {
            VisionCore.LOGGER.warn("[Vision Goggles] Cutout shadow shader init failed, falling back to opaque depth: {}", t.getMessage());
        }
    }

    public int getDepthProgram() {
        return depthProgram;
    }

    public int getLightVpLoc() {
        return uLightVP;
    }

    public int getChunkOffsetLoc() {
        return uChunkOffset;
    }

    public void clearCache() {
        if (depthProgram != 0) {
            GL20.glDeleteProgram(depthProgram);
            depthProgram = 0;
        }
        if (cutoutDepthProgram != 0) {
            GL20.glDeleteProgram(cutoutDepthProgram);
            cutoutDepthProgram = 0;
        }
        uLightVP = -1;
        uChunkOffset = -1;
        uCutoutLightVP = -1;
        uCutoutChunkOffset = -1;
        uCutoutBlockTex = -1;
        initFailed = false;
    }

    private static int compileShader(int type, String src, String label) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, src);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL20.GL_FALSE) {
            VisionCore.LOGGER.error("[Vision Goggles] Shadow shader compile failed ({}): {}", label, GL20.glGetShaderInfoLog(shader));
            GL20.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }
}
