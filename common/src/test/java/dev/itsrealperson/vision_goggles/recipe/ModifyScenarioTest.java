package dev.itsrealperson.vision_goggles.recipe;

import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ModifyScenarioTest {

    @Test
    void baseFractionsAndMinModifyTicksMatchContract() {
        assertEquals(0.0f, ModifyScenario.NONE.baseFraction(), 1e-6f);
        assertEquals(0.35f, ModifyScenario.REPAIR_ELECTRICAL.baseFraction(), 1e-6f);
        assertEquals(0.25f, ModifyScenario.REPAIR_LENS.baseFraction(), 1e-6f);

        assertEquals(0, ModifyScenario.NONE.minModifyTicks());
        assertEquals(80, ModifyScenario.REPAIR_ELECTRICAL.minModifyTicks());
        assertEquals(100, ModifyScenario.REPAIR_LENS.minModifyTicks());
    }

    @Test
    void repairFractionMapsRanksCorrectlyForBothScenarios() {
        // Fast path (RANK_NONE = -1) returns exact base fraction
        assertEquals(0.35f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_ELECTRICAL, ModifyScenario.RANK_NONE), 1e-6f);
        assertEquals(0.25f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_LENS, ModifyScenario.RANK_NONE), 1e-6f);
        assertEquals(0.0f, ModifyScenario.repairFraction(ModifyScenario.NONE, AssemblyRank.S), 1e-6f);
        assertEquals(0.0f, ModifyScenario.repairFraction(null, AssemblyRank.S), 1e-6f);

        // REPAIR_ELECTRICAL: 35 / 40 / 45 / 50%
        assertEquals(0.35f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_ELECTRICAL, AssemblyRank.C), 1e-6f);
        assertEquals(0.40f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_ELECTRICAL, AssemblyRank.B), 1e-6f);
        assertEquals(0.45f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_ELECTRICAL, AssemblyRank.A), 1e-6f);
        assertEquals(0.50f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_ELECTRICAL, AssemblyRank.S), 1e-6f);

        // REPAIR_LENS: 25 / 30 / 35 / 40%
        assertEquals(0.25f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_LENS, AssemblyRank.C), 1e-6f);
        assertEquals(0.30f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_LENS, AssemblyRank.B), 1e-6f);
        assertEquals(0.35f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_LENS, AssemblyRank.A), 1e-6f);
        assertEquals(0.40f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_LENS, AssemblyRank.S), 1e-6f);

        // Out-of-range positive rank clamps to S (base + 0.15f)
        assertEquals(0.50f, ModifyScenario.repairFraction(ModifyScenario.REPAIR_ELECTRICAL, (byte) 99), 1e-6f);
    }

    @Test
    void detectFlagsRespectsDamagedGogglesAndLensRepairToggle() {
        assertEquals(ModifyScenario.REPAIR_ELECTRICAL, ModifyScenario.detectFlags(true, true, false, false));
        assertEquals(ModifyScenario.REPAIR_ELECTRICAL, ModifyScenario.detectFlags(true, true, false, true));
        assertEquals(ModifyScenario.NONE, ModifyScenario.detectFlags(false, true, false, true));

        assertEquals(ModifyScenario.NONE, ModifyScenario.detectFlags(true, false, true, false));
        assertEquals(ModifyScenario.REPAIR_LENS, ModifyScenario.detectFlags(true, false, true, true));
        assertEquals(ModifyScenario.NONE, ModifyScenario.detectFlags(false, false, true, true));
        assertEquals(ModifyScenario.NONE, ModifyScenario.detectFlags(true, false, false, true));
    }

    @Test
    void detectReturnsNoneForNullInputs() {
        assertEquals(ModifyScenario.NONE, ModifyScenario.detect(null, null, true));
        assertEquals(ModifyScenario.NONE, ModifyScenario.detect(null, null, false));
    }

    @Test
    void slotFingerprintIsDeterministicAndSensitiveToEveryField() {
        int base = ModifyScenario.computeSlotFingerprint(101, 1, 50, 777);
        assertEquals(base, ModifyScenario.computeSlotFingerprint(101, 1, 50, 777));
        assertNotEquals(base, ModifyScenario.computeSlotFingerprint(102, 1, 50, 777));
        assertNotEquals(base, ModifyScenario.computeSlotFingerprint(101, 2, 50, 777));
        assertNotEquals(base, ModifyScenario.computeSlotFingerprint(101, 1, 51, 777));
        assertNotEquals(base, ModifyScenario.computeSlotFingerprint(101, 1, 50, 778));
    }
}
