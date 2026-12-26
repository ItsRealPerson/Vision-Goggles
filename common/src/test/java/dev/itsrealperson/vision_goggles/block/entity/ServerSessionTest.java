package dev.itsrealperson.vision_goggles.block.entity;

import dev.itsrealperson.vision_goggles.api.AssemblyMinigameSpec;
import dev.itsrealperson.vision_goggles.api.AssemblyMinigameType;
import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import dev.itsrealperson.vision_goggles.recipe.StationBlueprints;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerSessionTest {

    @Test
    void rejectsMissingOrWrongOwnerSession() {
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();

        assertEquals(AssemblyRank.C, ModificationStationBlockEntity.validateSessionRank(
                null, 100L, 3, playerA, 300L, AssemblyRank.S));
        assertEquals(AssemblyRank.C, ModificationStationBlockEntity.validateSessionRank(
                playerA, -1L, 3, playerA, 300L, AssemblyRank.S));
        assertEquals(AssemblyRank.C, ModificationStationBlockEntity.validateSessionRank(
                playerA, 100L, 3, playerB, 300L, AssemblyRank.S));
    }

    @Test
    void rejectsTooShortAndExpiredSessions() {
        UUID player = UUID.randomUUID();
        int minTicks = ModificationStationBlockEntity.minSessionTicks(3); // 120 ticks

        // Too short (elapsed = 119 < 120)
        assertEquals(AssemblyRank.C, ModificationStationBlockEntity.validateSessionRank(
                player, 100L, 3, player, 100L + minTicks - 1, AssemblyRank.S));

        // Exactly at max boundary (elapsed == MAX_SESSION_TICKS) -> still valid
        assertEquals(AssemblyRank.S, ModificationStationBlockEntity.validateSessionRank(
                player, 100L, 3, player, 100L + ModificationStationBlockEntity.MAX_SESSION_TICKS, AssemblyRank.S));

        // Expired (elapsed > MAX_SESSION_TICKS) -> C
        assertEquals(AssemblyRank.C, ModificationStationBlockEntity.validateSessionRank(
                player, 100L, 3, player, 100L + ModificationStationBlockEntity.MAX_SESSION_TICKS + 1, AssemblyRank.S));
    }

    @Test
    void validSessionClampsRankToValidRange() {
        UUID player = UUID.randomUUID();
        long start = 1000L;
        long validTime = start + ModificationStationBlockEntity.minSessionTicks(2);

        assertEquals(AssemblyRank.S, ModificationStationBlockEntity.validateSessionRank(
                player, start, 2, player, validTime, (byte) 42));
        assertEquals(AssemblyRank.A, ModificationStationBlockEntity.validateSessionRank(
                player, start, 2, player, validTime, AssemblyRank.A));
        assertEquals(AssemblyRank.B, ModificationStationBlockEntity.validateSessionRank(
                player, start, 2, player, validTime, AssemblyRank.B));
        assertEquals(AssemblyRank.C, ModificationStationBlockEntity.validateSessionRank(
                player, start, 2, player, validTime, (byte) -3));
    }

    @Test
    void resolveRequiredCalibrationsPrefersSpecOverSubstringFallback() {
        StationBlueprints.Blueprint withSpec = new StationBlueprints.Blueprint(
                "custom_flashlight_override",
                () -> null,
                "cat",
                List.of(),
                false,
                1,
                AssemblyMinigameSpec.of(AssemblyMinigameType.ANTENNA, 4)
        );
        assertEquals(4, ModificationStationBlockEntity.resolveRequiredCalibrations(withSpec));

        StationBlueprints.Blueprint legacy = new StationBlueprints.Blueprint(
                "legacy_flashlight_item",
                () -> null,
                "cat",
                List.of(),
                false
        );
        assertEquals(1, ModificationStationBlockEntity.resolveRequiredCalibrations(legacy));
    }
}
