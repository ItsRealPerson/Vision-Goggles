package dev.itsrealperson.vision_core.client.lighting;

import dev.itsrealperson.vision_core.client.lighting.ClientLightsTestCommand.PatternMode;
import dev.itsrealperson.vision_core.client.lighting.ClientLightsTestCommand.TestSpot;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ClientLightsTestCommandTest {

    @Test
    void parsesAllModesCaseInsensitively() {
        assertEquals(PatternMode.GRID, PatternMode.fromName("grid"));
        assertEquals(PatternMode.SWEEP, PatternMode.fromName("SWEEP"));
        assertEquals(PatternMode.CONCERT, PatternMode.fromName("Concert"));
        assertEquals(PatternMode.CONVOY, PatternMode.fromName("convoy"));
        assertEquals(PatternMode.RING, PatternMode.fromName("ring"));
        assertEquals(PatternMode.RANDOM, PatternMode.fromName("random"));
        assertNull(PatternMode.fromName("unknown"));
        assertNull(PatternMode.fromName(null));
    }

    @Test
    void allModesGenerateExactCountAndNormalizedDirections() {
        int[] counts = { 1, 16, 32, 64, 128 };
        for (PatternMode mode : PatternMode.values()) {
            for (int count : counts) {
                List<TestSpot> spots = ClientLightsTestCommand.generateSpots(mode, count, 10.0, 64.0, -20.0, 45.0f);
                assertEquals(count, spots.size(), "Mode " + mode + " count mismatch");
                for (TestSpot spot : spots) {
                    Vector3f d0 = ClientLightsTestCommand.computeDirection(spot, mode, 0.0);
                    Vector3f d1 = ClientLightsTestCommand.computeDirection(spot, mode, 1.37);
                    assertEquals(1.0f, d0.length(), 1e-4f, "Mode " + mode + " dir at t=0 not normalized");
                    assertEquals(1.0f, d1.length(), 1e-4f, "Mode " + mode + " dir at t=1.37 not normalized");
                    assertTrue(Float.isFinite(d1.x()) && Float.isFinite(d1.y()) && Float.isFinite(d1.z()));
                    assertTrue(spot.cosInner() > spot.cosOuter(), "Mode " + mode + " cosInner must exceed cosOuter");
                    assertTrue(spot.range() > 0.0f && spot.intensity() > 0.0f);
                }
            }
        }
    }

    @Test
    void sweepAndConcertAnimateSmoothlyOverContinuousTime() {
        for (PatternMode mode : new PatternMode[]{ PatternMode.SWEEP, PatternMode.CONCERT }) {
            List<TestSpot> spots = ClientLightsTestCommand.generateSpots(mode, 8, 0.0, 70.0, 0.0, 0.0f);
            int moved = 0;
            for (TestSpot spot : spots) {
                Vector3f d0 = ClientLightsTestCommand.computeDirection(spot, mode, 0.0);
                Vector3f dStep = ClientLightsTestCommand.computeDirection(spot, mode, 0.016);
                Vector3f dLater = ClientLightsTestCommand.computeDirection(spot, mode, 0.75);
                if (d0.distance(dLater) > 0.05f) {
                    moved++;
                }
                assertTrue(d0.distance(dStep) < d0.distance(dLater),
                        "Mode " + mode + " should move smoothly over small delta t");
            }
            assertEquals(8, moved, "All spots in " + mode + " should animate");
        }
    }

    @Test
    void randomModeIsDeterministicBySeed() {
        List<TestSpot> first = ClientLightsTestCommand.generateSpots(PatternMode.RANDOM, 24, 5.0, 64.0, 5.0, 0.0f);
        List<TestSpot> second = ClientLightsTestCommand.generateSpots(PatternMode.RANDOM, 24, 5.0, 64.0, 5.0, 0.0f);
        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            assertEquals(first.get(i).wx(), second.get(i).wx(), 1e-9);
            assertEquals(first.get(i).wy(), second.get(i).wy(), 1e-9);
            assertEquals(first.get(i).wz(), second.get(i).wz(), 1e-9);
            assertEquals(first.get(i).baseDir(), second.get(i).baseDir());
            assertEquals(first.get(i).color(), second.get(i).color());
        }
    }

    @Test
    void convoy64FormsMovingMultiDirectionalCircuitWithPairedHeadlights() {
        List<TestSpot> spots = ClientLightsTestCommand.generateSpots(PatternMode.CONVOY, 64, 0.0, 64.0, 0.0, 0.0f);
        assertEquals(64, spots.size());

        boolean hasPosX = false;
        boolean hasNegX = false;
        boolean hasPosZ = false;
        boolean hasNegZ = false;
        float minDot = 1.0f;
        Set<Vector3f> distinctColors = new HashSet<>();

        for (int i = 0; i < spots.size(); i++) {
            TestSpot spot = spots.get(i);
            Vector3f d0 = ClientLightsTestCommand.computeDirection(spot, PatternMode.CONVOY, 0.0);
            Vec3 p0 = ClientLightsTestCommand.computePosition(spot, PatternMode.CONVOY, 0.0);
            Vec3 pStep = ClientLightsTestCommand.computePosition(spot, PatternMode.CONVOY, 0.016);
            Vec3 pLater = ClientLightsTestCommand.computePosition(spot, PatternMode.CONVOY, 0.80);

            assertTrue(d0.y() < -0.14f && d0.y() > -0.22f, "Convoy headlights should pitch ~ -10 deg downward");
            if (d0.x() > 0.5f) hasPosX = true;
            if (d0.x() < -0.5f) hasNegX = true;
            if (d0.z() > 0.5f) hasPosZ = true;
            if (d0.z() < -0.5f) hasNegZ = true;
            distinctColors.add(spot.color());

            // Continuous smooth motion along the oval circuit
            double stepDist = p0.distanceTo(pStep);
            double laterDist = p0.distanceTo(pLater);
            assertTrue(stepDist > 0.01 && stepDist < 0.35, "Small dt step should move smoothly without jumps");
            assertTrue(laterDist > stepDist * 5.0, "Vehicles should advance continuously along the circuit");
            assertEquals(p0.y, pLater.y, 1e-6, "Vehicles should stay level at road height");

            for (int j = i + 2; j < spots.size(); j += 2) {
                float dot = d0.dot(ClientLightsTestCommand.computeDirection(spots.get(j), PatternMode.CONVOY, 0.0));
                if (dot < minDot) {
                    minDot = dot;
                }
            }
        }

        // Verify paired headlights (left + right = 1.50m apart)
        for (int v = 0; v < spots.size(); v += 2) {
            Vec3 left = ClientLightsTestCommand.computePosition(spots.get(v), PatternMode.CONVOY, 0.45);
            Vec3 right = ClientLightsTestCommand.computePosition(spots.get(v + 1), PatternMode.CONVOY, 0.45);
            assertEquals(1.50, left.distanceTo(right), 1e-3, "Each vehicle's headlights should stay 1.5m (+/-0.75m) apart");
            assertEquals(spots.get(v).color(), spots.get(v + 1).color(), "Paired headlights on a vehicle must match color");
        }

        assertTrue(hasPosX && hasNegX && hasPosZ && hasNegZ,
                "Convoy 64 vehicles must aim across all four cardinal directions, not all forward");
        assertTrue(minDot < -0.7f, "Convoy 64 must include opposing vehicle headings (minDot=" + minDot + ")");
        assertTrue(distinctColors.size() >= 3, "Convoy should include multiple realistic headlight tints");
    }

    @Test
    void concertModeMountsElevatedTrussesAimingDownwardOntoStage() {
        List<TestSpot> spots = ClientLightsTestCommand.generateSpots(PatternMode.CONCERT, 64, 0.0, 64.0, 0.0, 30.0f);
        assertEquals(64, spots.size());
        double[] sampleTimes = { 0.0, 0.7, 1.8, 3.1 };
        for (TestSpot spot : spots) {
            assertTrue(spot.wy() >= 71.0, "Concert truss lights should mount elevated above stage (wy=" + spot.wy() + ")");
            assertTrue(spot.intensity() >= 3.0f, "Concert spots should have vivid intensity");
            for (double t : sampleTimes) {
                Vector3f dir = ClientLightsTestCommand.computeDirection(spot, PatternMode.CONCERT, t);
                assertTrue(dir.y() < -0.25f,
                        "Concert beams must aim downward onto the stage floor, not into empty sky (dir.y=" + dir.y() + ")");
            }
        }
    }
}
