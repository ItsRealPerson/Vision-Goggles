package dev.itsrealperson.vision_goggles.client;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ThermalEntityPainterPerfTest {

    @Test
    void ddaVisitsEachVoxelOnceAndHandlesNegativeAndDiagonalRays() {
        Set<Long> visited = new HashSet<>();
        AtomicInteger calls = new AtomicInteger();
        BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();

        ThermalEntityPainter.VoxelClassifier<Void> recorder = (ctx, pos) -> {
            calls.incrementAndGet();
            assertTrue(visited.add(pos.asLong()), "Voxel visited more than once: " + pos);
            return ThermalEntityPainter.DdaRaycaster.VOXEL_PASS;
        };

        // Positive X ray from (0.5, 0.5, 0.5) to (5.5, 0.5, 0.5): exactly 5 voxels
        float heat = ThermalEntityPainter.DdaRaycaster.trace(0.5, 0.5, 0.5, 5.5, 0.5, 0.5, null, scratch, recorder);
        assertEquals(1.0f, heat, 1e-6f);
        assertEquals(5, calls.get());

        // Negative 3D diagonal ray from (-0.2, 1.3, 0.8) to (-3.6, -1.2, -2.4)
        visited.clear();
        calls.set(0);
        heat = ThermalEntityPainter.DdaRaycaster.trace(-0.2, 1.3, 0.8, -3.6, -1.2, -2.4, null, scratch, recorder);
        assertEquals(1.0f, heat, 1e-6f);
        // Manhattan distance: |-4 - (-1)| + |-2 - 1| + |-3 - 0| = 3 + 3 + 3 = 9
        assertEquals(9, calls.get());
        assertTrue(visited.contains(BlockPos.asLong(-4, -2, -3)));
    }

    @Test
    void ddaAttenuatesThroughTransparentAndStopsAtOpaque() {
        Map<Long, Integer> grid = new HashMap<>();
        grid.put(BlockPos.asLong(2, 0, 0), ThermalEntityPainter.DdaRaycaster.VOXEL_TRANSPARENT);
        grid.put(BlockPos.asLong(4, 0, 0), ThermalEntityPainter.DdaRaycaster.VOXEL_TRANSPARENT);

        BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
        ThermalEntityPainter.VoxelClassifier<Map<Long, Integer>> mapClassifier =
                (ctx, pos) -> ctx.getOrDefault(pos.asLong(), ThermalEntityPainter.DdaRaycaster.VOXEL_PASS);

        float heatTwoGlass = ThermalEntityPainter.DdaRaycaster.trace(0.5, 0.5, 0.5, 6.5, 0.5, 0.5, grid, scratch, mapClassifier);
        assertEquals(0.36f, heatTwoGlass, 1e-5f);

        // Add opaque block at x=3 -> blocks ray immediately
        grid.put(BlockPos.asLong(3, 0, 0), ThermalEntityPainter.DdaRaycaster.VOXEL_OPAQUE);
        float heatBlocked = ThermalEntityPainter.DdaRaycaster.trace(0.5, 0.5, 0.5, 6.5, 0.5, 0.5, grid, scratch, mapClassifier);
        assertEquals(0.0f, heatBlocked, 1e-6f);

        // Short ray (< 0.5m) returns full heat immediately
        float heatShort = ThermalEntityPainter.DdaRaycaster.trace(0.5, 0.5, 0.5, 0.7, 0.5, 0.5, grid, scratch, mapClassifier);
        assertEquals(1.0f, heatShort, 1e-6f);
    }

    @Test
    void thermalHeatCacheRespectsTtlCameraMovementAndLevelSwitch() {
        ThermalEntityPainter.ThermalHeatCache cache = new ThermalEntityPainter.ThermalHeatCache();
        Object levelA = new Object();
        Object levelB = new Object();

        cache.prepare(levelA, 10.0, 64.0, 10.0);
        assertTrue(Float.isNaN(cache.getIfValid(42, 100L)));

        cache.put(42, 0.6f, 100L);
        assertEquals(0.6f, cache.getIfValid(42, 100L), 1e-6f);
        assertEquals(0.6f, cache.getIfValid(42, 102L), 1e-6f); // within 2-tick TTL

        // Small camera move (0.2m <= 0.35m) preserves cache
        cache.prepare(levelA, 10.2, 64.0, 10.0);
        assertEquals(0.6f, cache.getIfValid(42, 102L), 1e-6f);

        // Expired after > 2 ticks
        assertTrue(Float.isNaN(cache.getIfValid(42, 103L)));

        // Re-populate and test camera movement > 0.35m invalidation
        cache.put(42, 1.0f, 103L);
        cache.prepare(levelA, 10.7, 64.0, 10.0);
        assertEquals(0, cache.size());
        assertTrue(Float.isNaN(cache.getIfValid(42, 103L)));

        // Level change invalidates cache
        cache.put(42, 1.0f, 104L);
        cache.prepare(levelB, 10.7, 64.0, 10.0);
        assertEquals(0, cache.size());
        assertTrue(Float.isNaN(cache.getIfValid(42, 104L)));
    }
}
