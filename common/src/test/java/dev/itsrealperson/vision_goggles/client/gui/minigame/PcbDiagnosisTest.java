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
        int warmDecoyCount = 0;
        for (int i = 0; i < PcbDiagnosisMinigame.COMPONENT_COUNT; i++) {
            assertEquals(a.isComponentFaulty(i), b.isComponentFaulty(i),
                    "Same seed must produce identical fault mask at index " + i);
            assertEquals(a.isComponentWarmDecoy(i), b.isComponentWarmDecoy(i),
                    "Same seed must produce identical warm decoy mask at index " + i);
            assertFalse(a.isComponentFaulty(i) && a.isComponentWarmDecoy(i),
                    "Component cannot be both faulty and warm decoy at index " + i);
            if (a.isComponentFaulty(i)) {
                faultCount++;
            }
            if (a.isComponentWarmDecoy(i)) {
                warmDecoyCount++;
            }
        }
        assertEquals(PcbDiagnosisMinigame.FAULT_COUNT, faultCount, "Must have exactly 3 defective components");
        assertEquals(PcbDiagnosisMinigame.WARM_DECOY_COUNT, warmDecoyCount, "Must have exactly 2 warm decoys");
    }

    @Test
    void tighterScannerRadiusAndWarmDecoyBlowsFuse() {
        assertEquals(15.0f, PcbDiagnosisMinigame.SCANNER_RADIUS, 1e-6f);
        assertEquals(14.0f, PcbDiagnosisMinigame.TIME_LIMIT_SECONDS, 1e-6f);
        assertEquals(8.5f, PcbDiagnosisMinigame.RANK_S_MAX_SECONDS, 1e-6f);

        SoundSpy spy = new SoundSpy();
        PcbDiagnosisMinigame game = new PcbDiagnosisMinigame(spy);
        game.start(2026L, 2, null);

        // Scanner radius check: 14px is inside, 17px is outside
        float cx0 = game.getComponentCenterX(0);
        float cy0 = game.getComponentCenterY(0);
        assertTrue(game.isWithinScannerRadius(0, cx0 + 14.0f, cy0));
        assertFalse(game.isWithinScannerRadius(0, cx0 + 17.0f, cy0));

        // Clicking a warm decoy counts as a mistake (blows a fuse)
        int decoyIdx = -1;
        for (int i = 0; i < PcbDiagnosisMinigame.COMPONENT_COUNT; i++) {
            if (game.isComponentWarmDecoy(i)) {
                decoyIdx = i;
                break;
            }
        }
        assertTrue(decoyIdx >= 0, "Must have a warm decoy");
        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        game.mouseClicked(mx + game.getComponentCenterX(decoyIdx), my + game.getComponentCenterY(decoyIdx), 0, SCREEN_W, SCREEN_H);
        assertEquals(0, game.getFoundFaults());
        assertEquals(1, game.getMistakes());
        assertEquals(2, game.getFusesRemaining());
        assertEquals(1, spy.fuseWrongs);
    }

    @Test
    void rankCalculationCoversAllBoundariesSABC() {
        // S: 3 found, 0 mistakes, <= 8.5s
        assertEquals(AssemblyRank.S, PcbDiagnosisMinigame.computeRank(3, 0, 6.5f));
        assertEquals(AssemblyRank.S, PcbDiagnosisMinigame.computeRank(3, 0, 8.5f));

        // A: 3 found, <= 1 mistake (or 0 mistakes but > 8.5s)
        assertEquals(AssemblyRank.A, PcbDiagnosisMinigame.computeRank(3, 0, 8.51f));
        assertEquals(AssemblyRank.A, PcbDiagnosisMinigame.computeRank(3, 1, 5.0f));
        assertEquals(AssemblyRank.A, PcbDiagnosisMinigame.computeRank(3, 1, 13.9f));

        // B: >= 2 found (including 3 found with 2 mistakes)
        assertEquals(AssemblyRank.B, PcbDiagnosisMinigame.computeRank(3, 2, 8.0f));
        assertEquals(AssemblyRank.B, PcbDiagnosisMinigame.computeRank(2, 0, 14.0f));
        assertEquals(AssemblyRank.B, PcbDiagnosisMinigame.computeRank(2, 3, 12.0f));

        // C: rest (0 or 1 found)
        assertEquals(AssemblyRank.C, PcbDiagnosisMinigame.computeRank(1, 0, 14.0f));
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
    void fourteenSecondTimeLimitEndsGameWithFoundFaults() {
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

        // Advance time to 14.0s in 0.1s steps
        for (int i = 0; i < 145; i++) {
            game.update(0.1f);
            if (game.getState() == PcbDiagnosisMinigame.State.REVEAL) {
                break;
            }
        }

        assertEquals(PcbDiagnosisMinigame.State.REVEAL, game.getState());
        assertEquals(PcbDiagnosisMinigame.TIME_LIMIT_SECONDS, game.getElapsedSeconds(), 1e-4f);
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
