package dev.itsrealperson.vision_goggles.block.entity;

import dev.itsrealperson.vision_goggles.api.AssemblyMinigameSpec;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import dev.itsrealperson.vision_goggles.api.VisionGogglesAPI;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class YieldTest {

    private static StationBlueprints.Blueprint ordnanceBlueprint(int count) {
        return new StationBlueprints.Blueprint(
                "test_ordnance_40mm",
                () -> null,
                "cat",
                List.of(),
                false,
                count,
                AssemblyMinigameSpec.of(AssemblyMinigameType.ORDNANCE, 2)
        );
    }

    @Test
    void rankSOrdnanceAddsOneBonusCappedAtMaxStackSize() {
        StationBlueprints.Blueprint bp = ordnanceBlueprint(4);
        assertEquals(5, ModificationStationBlockEntity.computeOrdnanceYieldCount(4, 16, bp, AssemblyRank.S, true));
        // Capped at maxStackSize
        assertEquals(16, ModificationStationBlockEntity.computeOrdnanceYieldCount(16, 16, bp, AssemblyRank.S, true));
        assertEquals(1, ModificationStationBlockEntity.computeOrdnanceYieldCount(1, 1, bp, AssemblyRank.S, true));
    }

    @Test
    void configDisabledPreventsYieldBonus() {
        StationBlueprints.Blueprint bp = ordnanceBlueprint(4);
        assertEquals(4, ModificationStationBlockEntity.computeOrdnanceYieldCount(4, 16, bp, AssemblyRank.S, false));
    }

    @Test
    void ranksABCAndNonOrdnanceBlueprintsReceiveNoYieldBonus() {
        StationBlueprints.Blueprint ordnance = ordnanceBlueprint(4);
        assertEquals(4, ModificationStationBlockEntity.computeOrdnanceYieldCount(4, 16, ordnance, AssemblyRank.A, true));
        assertEquals(4, ModificationStationBlockEntity.computeOrdnanceYieldCount(4, 16, ordnance, AssemblyRank.B, true));
        assertEquals(4, ModificationStationBlockEntity.computeOrdnanceYieldCount(4, 16, ordnance, AssemblyRank.C, true));

        StationBlueprints.Blueprint camera = new StationBlueprints.Blueprint(
                "test_camera",
                () -> null,
                "cat",
                List.of(),
                false,
                2,
                AssemblyMinigameSpec.of(AssemblyMinigameType.CAMERA, 2)
        );
        assertEquals(2, ModificationStationBlockEntity.computeOrdnanceYieldCount(2, 16, camera, AssemblyRank.S, true));
    }

    @Test
    void assemblyRankHandlerExceptionsAreCaughtSafely() {
        String id = "test_throwing_rank_handler";
        AtomicBoolean invoked = new AtomicBoolean(false);
        VisionGogglesAPI.registerAssemblyRankHandler(id, (player, result, rank) -> {
            invoked.set(true);
            throw new IllegalStateException("Simulated addon failure");
        });

        assertDoesNotThrow(() -> ModificationStationBlockEntity.invokeAssemblyRankHandler(
                id, null, null, AssemblyRank.S));
        assertTrue(invoked.get());
    }
}
