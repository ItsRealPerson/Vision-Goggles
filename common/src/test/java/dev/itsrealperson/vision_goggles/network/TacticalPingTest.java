package dev.itsrealperson.vision_goggles.network;

import dev.itsrealperson.vision_goggles.client.TacticalPingManager;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.junit.jupiter.api.Test;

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
    void pingAlphaHoldsSteadyThenFadesOutOverFinalTwoSeconds() {
        assertEquals(1.0f, TacticalPingManager.computePingAlpha(0L), 1e-4f);
        assertEquals(1.0f, TacticalPingManager.computePingAlpha(8_000L), 1e-4f);
        assertEquals(0.5f, TacticalPingManager.computePingAlpha(9_000L), 1e-4f);
        assertEquals(0.0f, TacticalPingManager.computePingAlpha(10_000L), 1e-4f);
        assertEquals(0.0f, TacticalPingManager.computePingAlpha(15_000L), 1e-4f);
    }
}
