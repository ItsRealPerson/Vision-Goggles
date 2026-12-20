package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PcbDiagnosisTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class SoundSpy implements PcbDiagnosisMinigame.SoundPlayer {
        int scanPings;
        int fuseWrongs;
        int rankStamps;
        int revealStings;

        @Override public void playScanPing(int foundCount) { scanPings++; }
        @Override public void playFuseWrong() { fuseWrongs++; }
        @Override public void playRankStamp(int rank) { rankStamps++; }
        @Override public void playRevealSting() { revealStings++; }
    }

    @Test
    void seedProducesDeterministicLayoutWithExactlyThreeFaults() {
        PcbDiagnosisMinigame a = new PcbDiagnosisMinigame(PcbDiagnosisMinigame.SoundPlayer.NOOP);
        PcbDiagnosisMinigame b = new PcbDiagnosisMinigame(PcbDiagnosisMinigame.SoundPlayer.NOOP);
        long seed = 0xCAFEBABE12345678L;

        a.start(seed, 2, null);
        b.start(seed, 2, null);

        int faultCount = 0;
        for (int i = 0; i < PcbDiagnosisMinigame.COMPONENT_COUNT; i++) {
            assertEquals(a.isComponentFaulty(i), b.isComponentFaulty(i),
                    "Same seed must produce identical fault mask at index " + i);
            if (a.isComponentFaulty(i)) {
                faultCount++;
            }
        }
        assertEquals(PcbDiagnosisMinigame.FAULT_COUNT, faultCount, "Must have exactly 3 defective components");
    }

    @Test
    void rankCalculationCoversAllBoundariesSABC() {
        // S: 3 found, 0 mistakes, <= 10.0s
        assertEquals(AssemblyRank.S, PcbDiagnosisMinigame.computeRank(3, 0, 6.5f));
        assertEquals(AssemblyRank.S, PcbDiagnosisMinigame.computeRank(3, 0, 10.0f));

        // A: 3 found, <= 1 mistake (or 0 mistakes but > 10.0s)
        assertEquals(AssemblyRank.A, PcbDiagnosisMinigame.computeRank(3, 0, 10.01f));
        assertEquals(AssemblyRank.A, PcbDiagnosisMinigame.computeRank(3, 1, 5.0f));
        assertEquals(AssemblyRank.A, PcbDiagnosisMinigame.computeRank(3, 1, 17.9f));

        // B: >= 2 found (including 3 found with 2 mistakes)
        assertEquals(AssemblyRank.B, PcbDiagnosisMinigame.computeRank(3, 2, 8.0f));
        assertEquals(AssemblyRank.B, PcbDiagnosisMinigame.computeRank(2, 0, 18.0f));
        assertEquals(AssemblyRank.B, PcbDiagnosisMinigame.computeRank(2, 3, 12.0f));

        // C: rest (0 or 1 found)
        assertEquals(AssemblyRank.C, PcbDiagnosisMinigame.computeRank(1, 0, 18.0f));
        assertEquals(AssemblyRank.C, PcbDiagnosisMinigame.computeRank(0, 3, 5.0f));
    }

    @Test
    void clickingThreeFaultsWithinTenSecondsAwardsRankSAndTriggersCallback() {
        SoundSpy spy = new SoundSpy();
        PcbDiagnosisMinigame game = new PcbDiagnosisMinigame(spy);
        AtomicInteger completed = new AtomicInteger(0);
        game.start(42L, 2, completed::incrementAndGet);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Advance 4.0s total while clicking the 3 faulty components
        for (int i = 0; i < PcbDiagnosisMinigame.COMPONENT_COUNT; i++) {
            if (game.isComponentFaulty(i)) {
                game.update(0.1f);
                assertTrue(game.mouseClicked(mx + game.getComponentCenterX(i), my + game.getComponentCenterY(i), 0, SCREEN_W, SCREEN_H));
            }
        }

        assertEquals(PcbDiagnosisMinigame.State.REVEAL, game.getState());
        assertEquals(3, game.getFoundFaults());
        assertEquals(0, game.getMistakes());
        assertEquals(AssemblyRank.S, game.getRankByte());
        assertEquals(3, spy.scanPings);
        assertEquals(0, spy.fuseWrongs);
        assertEquals(1, spy.rankStamps);
        assertEquals(1, spy.revealStings);
        assertEquals(0, completed.get(), "Callback waits for reveal confirm");

        // Advance past reveal hold time and confirm with SPACE
        for (int step = 0; step < 5; step++) {
            game.update(0.1f);
        }
        game.keyPressed(32, 0, 0);
        assertFalse(game.isActive());
        assertEquals(1, completed.get());
    }

    @Test
    void threeHealthyMistakesBlowAllThreeFusesAndEndGame() {
        SoundSpy spy = new SoundSpy();
        PcbDiagnosisMinigame game = new PcbDiagnosisMinigame(spy);
        game.start(1337L, 2, null);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        int clickedHealthy = 0;
        for (int i = 0; i < PcbDiagnosisMinigame.COMPONENT_COUNT && clickedHealthy < 3; i++) {
            if (!game.isComponentFaulty(i)) {
                game.mouseClicked(mx + game.getComponentCenterX(i), my + game.getComponentCenterY(i), 0, SCREEN_W, SCREEN_H);
                clickedHealthy++;
            }
        }

        assertEquals(3, game.getMistakes());
        assertEquals(0, game.getFusesRemaining());
        assertEquals(3, spy.fuseWrongs);
        assertEquals(PcbDiagnosisMinigame.State.REVEAL, game.getState());
        assertEquals(AssemblyRank.C, game.getRankByte());
    }

    @Test
    void eighteenSecondTimeLimitEndsGameWithFoundFaults() {
        PcbDiagnosisMinigame game = new PcbDiagnosisMinigame(PcbDiagnosisMinigame.SoundPlayer.NOOP);
        game.start(777L, 2, null);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);

        // Find 2 faults first
        int found = 0;
        for (int i = 0; i < PcbDiagnosisMinigame.COMPONENT_COUNT && found < 2; i++) {
            if (game.isComponentFaulty(i)) {
                game.mouseClicked(mx + game.getComponentCenterX(i), my + game.getComponentCenterY(i), 0, SCREEN_W, SCREEN_H);
                found++;
            }
        }
        assertEquals(PcbDiagnosisMinigame.State.PLAYING, game.getState());

        // Advance time to 18.0s in 0.1s steps
        for (int i = 0; i < 185; i++) {
            game.update(0.1f);
            if (game.getState() == PcbDiagnosisMinigame.State.REVEAL) {
                break;
            }
        }

        assertEquals(PcbDiagnosisMinigame.State.REVEAL, game.getState());
        assertEquals(2, game.getFoundFaults());
        assertEquals(AssemblyRank.B, game.getRankByte());
    }

    @Test
    void escapeCancelsCleanlyWithoutInvokingCallback() {
        PcbDiagnosisMinigame game = new PcbDiagnosisMinigame(PcbDiagnosisMinigame.SoundPlayer.NOOP);
        AtomicInteger completed = new AtomicInteger(0);
        game.start(99L, 2, completed::incrementAndGet);

        assertTrue(game.isActive());
        assertTrue(game.keyPressed(256, 0, 0));
        assertFalse(game.isActive());
        assertEquals(0, completed.get());
    }
}
