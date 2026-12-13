package dev.itsrealperson.vision_goggles.client;

import dev.itsrealperson.vision_goggles.client.ClientLightsTestCommand.PatternMode;
import dev.itsrealperson.vision_goggles.client.ClientLightsTestCommand.TestSpot;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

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
    void convoyPlacesPairedHeadlightsInFrontOfPlayer() {
        // Yaw = 0 faces +Z
        List<TestSpot> spots = ClientLightsTestCommand.generateSpots(PatternMode.CONVOY, 6, 0.0, 64.0, 0.0, 0.0f);
        assertEquals(6, spots.size());
        for (TestSpot spot : spots) {
            assertTrue(spot.wz() > 0.0, "Convoy headlights should be in front (+Z) when yaw=0");
            assertTrue(spot.baseDir().z() > 0.9f, "Convoy headlights should point forward (+Z)");
            assertTrue(spot.baseDir().y() < 0.0f, "Convoy headlights should angle downward toward the road");
        }
    }
}
