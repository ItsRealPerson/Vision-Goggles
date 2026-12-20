package dev.itsrealperson.vision_goggles.block.entity;

import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import dev.itsrealperson.vision_goggles.recipe.ModifyScenario;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ModifySessionTest {

    @Test
    void finishWithoutStartLeavesRankNoneAndBaseFraction() {
        ModificationStationBlockEntity.ModifySessionState session = new ModificationStationBlockEntity.ModifySessionState();
        UUID player = UUID.randomUUID();
        int fp = 12345;
        session.onSlotsChanged(fp);

        byte result = session.finish(player, 200L, fp, AssemblyRank.S);
        assertEquals(ModificationStationBlockEntity.RANK_NONE, result);
        assertEquals(ModificationStationBlockEntity.RANK_NONE, session.getModifyRank());
        assertEquals(ModifyScenario.REPAIR_ELECTRICAL.baseFraction(),
                session.getRepairFraction(ModifyScenario.REPAIR_ELECTRICAL), 1e-6f);
    }

    @Test
    void validRankSGrantsExactlyBasePlusFifteenPercent() {
        ModificationStationBlockEntity.ModifySessionState session = new ModificationStationBlockEntity.ModifySessionState();
        UUID player = UUID.randomUUID();
        int fp = 55511;
        session.onSlotsChanged(fp);

        assertTrue(session.start(player, 100L, ModifyScenario.REPAIR_ELECTRICAL, fp));
        // Elapsed = 80 ticks (exact minimum for REPAIR_ELECTRICAL)
        byte result = session.finish(player, 180L, fp, AssemblyRank.S);
        assertEquals(AssemblyRank.S, result);
        assertEquals(ModifyScenario.REPAIR_ELECTRICAL.baseFraction() + 0.15f,
                session.getRepairFraction(ModifyScenario.REPAIR_ELECTRICAL), 1e-6f);
        assertEquals(0.50f, session.getRepairFraction(ModifyScenario.REPAIR_ELECTRICAL), 1e-6f);
        assertNull(session.getModifyPlayer(), "Session must be consumed after FINISH");
    }

    @Test
    void changingSlotInvalidatesRankAndActiveSession() {
        ModificationStationBlockEntity.ModifySessionState session = new ModificationStationBlockEntity.ModifySessionState();
        UUID player = UUID.randomUUID();
        int fp1 = 1001;
        int fp2 = 1002;

        // 1. Changing slot after earning Rank S resets modifyRank to RANK_NONE
        session.onSlotsChanged(fp1);
        assertTrue(session.start(player, 100L, ModifyScenario.REPAIR_ELECTRICAL, fp1));
        assertEquals(AssemblyRank.S, session.finish(player, 200L, fp1, AssemblyRank.S));
        assertEquals(0.50f, session.getRepairFraction(ModifyScenario.REPAIR_ELECTRICAL), 1e-6f);

        session.onSlotsChanged(fp2);
        assertEquals(ModificationStationBlockEntity.RANK_NONE, session.getModifyRank());
        assertEquals(0.35f, session.getRepairFraction(ModifyScenario.REPAIR_ELECTRICAL), 1e-6f);

        // 2. Changing slot mid-session causes FINISH to fail and stay RANK_NONE
        assertTrue(session.start(player, 300L, ModifyScenario.REPAIR_ELECTRICAL, fp2));
        byte afterSwap = session.finish(player, 420L, fp1, AssemblyRank.S);
        assertEquals(ModificationStationBlockEntity.RANK_NONE, afterSwap);
        assertEquals(0.35f, session.getRepairFraction(ModifyScenario.REPAIR_ELECTRICAL), 1e-6f);
    }

    @Test
    void repeatedFinishDoesNotAccumulateAndResetsToRankNone() {
        ModificationStationBlockEntity.ModifySessionState session = new ModificationStationBlockEntity.ModifySessionState();
        UUID player = UUID.randomUUID();
        int fp = 9900;
        session.onSlotsChanged(fp);

        assertTrue(session.start(player, 50L, ModifyScenario.REPAIR_ELECTRICAL, fp));
        assertEquals(AssemblyRank.S, session.finish(player, 150L, fp, AssemblyRank.S));
        assertEquals(0.50f, session.getRepairFraction(ModifyScenario.REPAIR_ELECTRICAL), 1e-6f);

        // Repeated FINISH without a new START must fail validation and reset to RANK_NONE
        byte second = session.finish(player, 250L, fp, AssemblyRank.S);
        assertEquals(ModificationStationBlockEntity.RANK_NONE, second);
        assertEquals(ModificationStationBlockEntity.RANK_NONE, session.getModifyRank());
        assertEquals(0.35f, session.getRepairFraction(ModifyScenario.REPAIR_ELECTRICAL), 1e-6f);
    }

    @Test
    void rejectsTooFastExpiredAndWrongPlayerSessions() {
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();
        int fp = 4242;

        // Too fast (79 < 80 ticks)
        assertEquals(ModificationStationBlockEntity.RANK_NONE,
                ModificationStationBlockEntity.validateModifyFinish(
                        playerA, 100L, ModifyScenario.REPAIR_ELECTRICAL, fp,
                        playerA, 179L, fp, AssemblyRank.S));

        // Expired (> MAX_SESSION_TICKS)
        assertEquals(ModificationStationBlockEntity.RANK_NONE,
                ModificationStationBlockEntity.validateModifyFinish(
                        playerA, 100L, ModifyScenario.REPAIR_ELECTRICAL, fp,
                        playerA, 100L + ModificationStationBlockEntity.MAX_SESSION_TICKS + 1, fp, AssemblyRank.S));

        // Wrong player
        assertEquals(ModificationStationBlockEntity.RANK_NONE,
                ModificationStationBlockEntity.validateModifyFinish(
                        playerA, 100L, ModifyScenario.REPAIR_ELECTRICAL, fp,
                        playerB, 200L, fp, AssemblyRank.S));

        // Exact max boundary is valid
        assertEquals(AssemblyRank.A,
                ModificationStationBlockEntity.validateModifyFinish(
                        playerA, 100L, ModifyScenario.REPAIR_ELECTRICAL, fp,
                        playerA, 100L + ModificationStationBlockEntity.MAX_SESSION_TICKS, fp, AssemblyRank.A));
    }

    @Test
    void repairLensSessionEnforces100TickMinimumAndAwards25To40Percent() {
        ModificationStationBlockEntity.ModifySessionState session = new ModificationStationBlockEntity.ModifySessionState();
        UUID player = UUID.randomUUID();
        int fp = 77889;
        session.onSlotsChanged(fp);

        // Fast path without manual session -> base 25%
        assertEquals(0.25f, session.getRepairFraction(ModifyScenario.REPAIR_LENS), 1e-6f);

        // 99 ticks < minModifyTicks (100) -> rejected (RANK_NONE)
        assertEquals(ModificationStationBlockEntity.RANK_NONE,
                ModificationStationBlockEntity.validateModifyFinish(
                        player, 200L, ModifyScenario.REPAIR_LENS, fp,
                        player, 299L, fp, AssemblyRank.S));

        // Exact 100 ticks -> accepted Rank S (+40%)
        assertTrue(session.start(player, 200L, ModifyScenario.REPAIR_LENS, fp));
        byte result = session.finish(player, 300L, fp, AssemblyRank.S);
        assertEquals(AssemblyRank.S, result);
        assertEquals(0.40f, session.getRepairFraction(ModifyScenario.REPAIR_LENS), 1e-6f);
        assertNull(session.getModifyPlayer(), "REPAIR_LENS session must be consumed after FINISH");
    }
}
