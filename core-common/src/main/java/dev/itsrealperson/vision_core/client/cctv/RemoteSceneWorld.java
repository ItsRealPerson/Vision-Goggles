package dev.itsrealperson.vision_core.client.cctv;

import dev.itsrealperson.vision_core.cctv.RemoteSceneCodec.Scene;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.jetbrains.annotations.Nullable;

/**
 * Lightweight {@link BlockAndTintGetter} backed by a {@link Scene} snapshot received from the server.
 * Used exclusively to bake real Minecraft block &amp; fluid VBOs with {@code BlockRenderDispatcher}
 * without ever touching {@code ClientLevel} or {@code ClientChunkCache}.
 */
@Environment(EnvType.CLIENT)
public final class RemoteSceneWorld implements BlockAndTintGetter {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    public final int originX, originY, originZ;
    public final int sizeX, sizeY, sizeZ;
    private final BlockState[] states;
    private final byte[] light;
    private final int grassColor;
    private final int foliageColor;
    private final int waterColor;

    public RemoteSceneWorld(Scene scene) {
        this.originX = scene.originX;
        this.originY = scene.originY;
        this.originZ = scene.originZ;
        this.sizeX = scene.sizeX;
        this.sizeY = scene.sizeY;
        this.sizeZ = scene.sizeZ;
        this.light = scene.light;
        this.grassColor = scene.grassColor;
        this.foliageColor = scene.foliageColor;
        this.waterColor = scene.waterColor;

        BlockState[] paletteStates = new BlockState[scene.palette.length];
        for (int i = 0; i < scene.palette.length; i++) {
            BlockState s = Block.stateById(scene.palette[i]);
            paletteStates[i] = s != null ? s : AIR;
        }
        int total = scene.cells.length;
        this.states = new BlockState[total];
        for (int i = 0; i < total; i++) {
            int p = scene.cells[i];
            this.states[i] = (p >= 0 && p < paletteStates.length) ? paletteStates[p] : AIR;
        }
    }

    public BlockState getBlockStateLocal(int lx, int ly, int lz) {
        if (lx < 0 || ly < 0 || lz < 0 || lx >= sizeX || ly >= sizeY || lz >= sizeZ) {
            return AIR;
        }
        return states[(ly * sizeZ + lz) * sizeX + lx];
    }

    @Override
    public float getShade(Direction direction, boolean shade) {
        if (!shade) {
            return 1.0f;
        }
        return switch (direction) {
            case DOWN -> 0.5f;
            case UP -> 1.0f;
            case NORTH, SOUTH -> 0.8f;
            case WEST, EAST -> 0.6f;
        };
    }

    @Override
    public LevelLightEngine getLightEngine() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null ? mc.level.getLightEngine() : null;
    }

    @Override
    public int getBrightness(LightLayer layer, BlockPos pos) {
        int lx = pos.getX() - originX;
        int ly = pos.getY() - originY;
        int lz = pos.getZ() - originZ;
        if (lx < 0 || ly < 0 || lz < 0 || lx >= sizeX || ly >= sizeY || lz >= sizeZ) {
            return layer == LightLayer.SKY ? 15 : 0;
        }
        int packed = light[(ly * sizeZ + lz) * sizeX + lx] & 0xFF;
        return layer == LightLayer.SKY ? ((packed >> 4) & 0xF) : (packed & 0xF);
    }

    @Override
    public int getRawBrightness(BlockPos pos, int amount) {
        int sky = Math.max(0, getBrightness(LightLayer.SKY, pos) - amount);
        int blk = getBrightness(LightLayer.BLOCK, pos);
        return Math.max(sky, blk);
    }

    @Override
    public int getBlockTint(BlockPos pos, ColorResolver colorResolver) {
        if (colorResolver == BiomeColors.GRASS_COLOR_RESOLVER) {
            return grassColor;
        }
        if (colorResolver == BiomeColors.FOLIAGE_COLOR_RESOLVER) {
            return foliageColor;
        }
        if (colorResolver == BiomeColors.WATER_COLOR_RESOLVER) {
            return waterColor;
        }
        return grassColor;
    }

    @Nullable
    @Override
    public BlockEntity getBlockEntity(BlockPos pos) {
        return null;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        return getBlockStateLocal(pos.getX() - originX, pos.getY() - originY, pos.getZ() - originZ);
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    @Override
    public int getHeight() {
        return Math.max(384, sizeY + 64);
    }

    @Override
    public int getMinBuildHeight() {
        return Math.min(-64, originY);
    }
}
