package dev.itsrealperson.vision_goggles.network;

import dev.itsrealperson.vision_goggles.api.VisionGogglesAPI;
import dev.itsrealperson.vision_goggles.client.TacticalPingManager;
import dev.itsrealperson.vision_goggles.util.TeamCompatibility;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.*;

class TacticalPingTest {

    @Test
    void shouldReceivePingRespectsRangeAndTeams() {
        Scoreboard sb = new Scoreboard();
        PlayerTeam alpha = sb.addPlayerTeam("alpha");
        PlayerTeam bravo = sb.addPlayerTeam("bravo");

        // No teams assigned: receives within 256m, rejects beyond 256m
        assertTrue(TacticalPingPacket.shouldReceivePing(null, null, 100.0 * 100.0));
        assertTrue(TacticalPingPacket.shouldReceivePing(null, null, 256.0 * 256.0));
        assertFalse(TacticalPingPacket.shouldReceivePing(null, null, 256.1 * 256.1));

        // Same team receives; different team or null vs team does not
        assertTrue(TacticalPingPacket.shouldReceivePing(alpha, alpha, 50.0 * 50.0));
        assertFalse(TacticalPingPacket.shouldReceivePing(alpha, bravo, 50.0 * 50.0));
        assertFalse(TacticalPingPacket.shouldReceivePing(alpha, null, 50.0 * 50.0));
        assertFalse(TacticalPingPacket.shouldReceivePing(null, alpha, 50.0 * 50.0));
    }

    @Test
    void squadChannelClampsToValidRange() {
        assertEquals(0, TeamCompatibility.clampSquadChannel(-50));
        assertEquals(0, TeamCompatibility.clampSquadChannel(-1));
        assertEquals(0, TeamCompatibility.clampSquadChannel(0));
        assertEquals(7, TeamCompatibility.clampSquadChannel(7));
        assertEquals(99, TeamCompatibility.clampSquadChannel(99));
        assertEquals(99, TeamCompatibility.clampSquadChannel(100));
        assertEquals(99, TeamCompatibility.clampSquadChannel(9999));
    }

    @Test
    void squadChannelFilteringOverridesTeamsWhenPrivateAndUsesAlliesOnZero() {
        double near = 50.0 * 50.0;
        double tooFar = 300.0 * 300.0;

        // Private channel (> 0): matches only identical channel, never calls ally supplier
        AtomicBoolean allyCalled = new AtomicBoolean(false);
        assertTrue(TacticalPingPacket.shouldReceivePing(7, 7, near, () -> {
            allyCalled.set(true);
            return false;
        }));
        assertFalse(allyCalled.get(), "Private channel match must not require ally check");
        assertFalse(TacticalPingPacket.shouldReceivePing(7, 8, near, () -> true));
        assertFalse(TacticalPingPacket.shouldReceivePing(7, 0, near, () -> true));
        assertFalse(TacticalPingPacket.shouldReceivePing(7, 7, tooFar, () -> true));

        // Channel 0 (Auto/Team): recipient must also be on channel 0 AND be an ally
        assertTrue(TacticalPingPacket.shouldReceivePing(0, 0, near, () -> true));
        assertFalse(TacticalPingPacket.shouldReceivePing(0, 0, near, () -> false));
        assertFalse(TacticalPingPacket.shouldReceivePing(0, 7, near, () -> true));
        assertFalse(TacticalPingPacket.shouldReceivePing(0, 0, tooFar, () -> true));
    }

    @Test
    void teamCompatibilityPrecedenceAndVanillaFallback() {
        // Custom API predicate wins when decisive
        assertTrue(TeamCompatibility.resolveAllyDecision(Boolean.TRUE, Boolean.FALSE, Boolean.FALSE, false));

        // FTB Teams party result wins when custom is undecided (null)
        assertTrue(TeamCompatibility.resolveAllyDecision(null, Boolean.TRUE, Boolean.FALSE, false));
        assertFalse(TeamCompatibility.resolveAllyDecision(null, Boolean.FALSE, Boolean.TRUE, true));

        // Solo FTB players (null) fall through to OPAC
        assertTrue(TeamCompatibility.resolveAllyDecision(null, null, Boolean.TRUE, false));
        assertFalse(TeamCompatibility.resolveAllyDecision(null, null, Boolean.FALSE, true));

        // No FTB/OPAC party falls through to vanilla /team
        assertTrue(TeamCompatibility.resolveAllyDecision(null, null, null, true));
        assertFalse(TeamCompatibility.resolveAllyDecision(null, null, null, false));

        // Vanilla helper
        Scoreboard sb = new Scoreboard();
        PlayerTeam red = sb.addPlayerTeam("red");
        PlayerTeam blue = sb.addPlayerTeam("blue");
        assertTrue(TeamCompatibility.areVanillaTeamAllies(null, null));
        assertTrue(TeamCompatibility.areVanillaTeamAllies(red, red));
        assertFalse(TeamCompatibility.areVanillaTeamAllies(red, blue));
        assertFalse(TeamCompatibility.areVanillaTeamAllies(red, null));
        assertFalse(TeamCompatibility.areVanillaTeamAllies(null, blue));
    }

    @Test
    void allyPredicateRegistrationIgnoresNullAndExposesUnmodifiableList() {
        int before = VisionGogglesAPI.getAllyPredicates().size();
        VisionGogglesAPI.registerAllyPredicate(null);
        assertEquals(before, VisionGogglesAPI.getAllyPredicates().size());

        BiPredicate<ServerPlayer, ServerPlayer> pred = (a, b) -> false;
        VisionGogglesAPI.registerAllyPredicate(pred);
        assertEquals(before + 1, VisionGogglesAPI.getAllyPredicates().size());
        assertTrue(VisionGogglesAPI.getAllyPredicates().contains(pred));
        assertThrows(UnsupportedOperationException.class, () -> VisionGogglesAPI.getAllyPredicates().clear());
        assertFalse(VisionGogglesAPI.areAllies(null, null));
    }

    @Test
    void pingAlphaHoldsSteadyThenFadesOutOverFinalTwoSeconds() {
        assertEquals(1.0f, TacticalPingManager.computePingAlpha(0L), 1e-4f);
        assertEquals(1.0f, TacticalPingManager.computePingAlpha(8_000L), 1e-4f);
        assertEquals(0.5f, TacticalPingManager.computePingAlpha(9_000L), 1e-4f);
        assertEquals(0.0f, TacticalPingManager.computePingAlpha(10_000L), 1e-4f);
        assertEquals(0.0f, TacticalPingManager.computePingAlpha(15_000L), 1e-4f);
    }

    @Test
    void pingDistanceUsesPlayerBodySegmentInsteadOfEyeCameraHeight() {
        double px = 10.5, feetY = 64.0, pz = -3.5, height = 1.8;

        // Block directly under player's feet must report 0m (previously 2m from 1.62m eye height)
        assertEquals(0, TacticalPingManager.computePingDistanceMeters(px, feetY, pz, height, px, feetY, pz));

        // Horizontal floor distances remain exact block counts
        assertEquals(5, TacticalPingManager.computePingDistanceMeters(px, feetY, pz, height, px, feetY, pz + 5.0));
        assertEquals(10, TacticalPingManager.computePingDistanceMeters(px, feetY, pz, height, px + 10.0, feetY, pz));

        // Eye-level wall right in front of face and ceiling right above head report 0m
        assertEquals(0, TacticalPingManager.computePingDistanceMeters(px, feetY, pz, height, px, feetY + 1.62, pz + 0.3));
        assertEquals(0, TacticalPingManager.computePingDistanceMeters(px, feetY, pz, height, px, feetY + 2.0, pz));

        // Elevated platform (3 blocks above ground, 4 blocks horizontally -> exact 3-4-5 triangle)
        assertEquals(5, TacticalPingManager.computePingDistanceMeters(px, 67.0, pz, height, px + 4.0, 64.0, pz));

        // High overhead target measured from top of head (feetY + height = 65.8 -> +10m = 75.8)
        assertEquals(10, TacticalPingManager.computePingDistanceMeters(px, feetY, pz, height, px, 75.8, pz));
    }
}
