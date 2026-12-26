package dev.itsrealperson.vision_goggles.client.gui.minigame;

import dev.itsrealperson.vision_goggles.api.AssemblyRank;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class LensPolishTest {

    private static final int SCREEN_W = 480;
    private static final int SCREEN_H = 320;

    private static final class SoundSpy implements LensPolishMinigame.SoundPlayer {
        int polishRubs;
        int spotCleans;
        int overheats;
        int rankStamps;
        int revealStings;

        @Override public void playPolishRub(float progressRatio) { polishRubs++; }
        @Override public void playSpotClean(int cleanedCount) { spotCleans++; }
        @Override public void playOverheat() { overheats++; }
        @Override public void playRankStamp(int rank) { rankStamps++; }
        @Override public void playRevealSting() { revealStings++; }
    }

    @Test
    void seedProducesDeterministicSmudgesWithinLensAndValidHardness() {
        LensPolishMinigame a = new LensPolishMinigame(LensPolishMinigame.SoundPlayer.NOOP);
        LensPolishMinigame b = new LensPolishMinigame(LensPolishMinigame.SoundPlayer.NOOP);
        long seed = 0xDEADBEEF4242L;

        a.start(seed, 2, null);
        b.start(seed, 2, null);

        int count = a.getSmudgeCount();
        assertTrue(count >= LensPolishMinigame.MIN_SMUDGES && count <= LensPolishMinigame.MAX_SMUDGES,
                "Smudge count must be in 5..7, got " + count);
        assertEquals(count, b.getSmudgeCount(), "Same seed must produce identical smudge count");

        for (int i = 0; i < count; i++) {
            assertEquals(a.getSmudgeX(i), b.getSmudgeX(i), 1e-6f);
            assertEquals(a.getSmudgeY(i), b.getSmudgeY(i), 1e-6f);
            assertEquals(a.getSmudgeHardness(i), b.getSmudgeHardness(i));
            int h = a.getSmudgeHardness(i);
            assertTrue(h >= 1 && h <= 3, "Hardness must be in 1..3, got " + h);

            float dx = a.getSmudgeX(i) - LensPolishMinigame.LENS_CX;
            float dy = a.getSmudgeY(i) - LensPolishMinigame.LENS_CY;
            assertTrue(Math.hypot(dx, dy) <= LensPolishMinigame.LENS_RADIUS - 8.0f,
                    "Smudge must sit inside lens circle");
        }
    }

    @Test
    void rubbingSpeedIsCappedAt160PixelsPerSecond() {
        LensPolishMinigame capped = new LensPolishMinigame(LensPolishMinigame.SoundPlayer.NOOP);
        LensPolishMinigame normal = new LensPolishMinigame(LensPolishMinigame.SoundPlayer.NOOP);
        long seed = 9001L;

        capped.start(seed, 2, null);
        normal.start(seed, 2, null);

        int mx = capped.getModalX(SCREEN_W);
        int my = capped.getModalY(SCREEN_H);
        float sx = capped.getSmudgeX(0);
        float sy = capped.getSmudgeY(0);

        // Start rubbing on smudge 0
        capped.mouseClicked(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);
        normal.mouseClicked(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);

        // Crazy mouse shaking: 500px total drag in 0.1s (5000 px/s) vs exact 16px in 0.1s (160 px/s)
        for (int k = 0; k < 25; k++) {
            float offset = (k % 2 == 0) ? 10.0f : -10.0f;
            capped.mouseDragged(mx + sx + offset, my + sy, 0, SCREEN_W, SCREEN_H);
        }
        capped.mouseDragged(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);
        capped.update(0.1f);

        // Normal: 16px total drag in 0.1s (exact 160 px/s cap)
        normal.mouseDragged(mx + sx + 8.0f, my + sy, 0, SCREEN_W, SCREEN_H);
        normal.mouseDragged(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);
        normal.update(0.1f);

        float expected = (LensPolishMinigame.MAX_RUB_SPEED * 0.1f)
                / LensPolishMinigame.requiredDistanceForHardness(capped.getSmudgeHardness(0));
        assertEquals(expected, capped.getSmudgeProgress(0), 1e-4f,
                "Wildly shaking mouse must not exceed 160 px/s progress");
        assertEquals(normal.getSmudgeProgress(0), capped.getSmudgeProgress(0), 1e-4f,
                "500px/0.1s shake must equal 16px/0.1s capped rub");
    }

    @Test
    void continuousRubbingOverZeroPointNineSecondsOverheatsAndResetsHeat() {
        assertEquals(0.90f, LensPolishMinigame.OVERHEAT_SECONDS, 1e-6f);
        assertEquals(70.0f, LensPolishMinigame.BASE_POLISH_DISTANCE, 1e-6f);
        assertEquals(15.0f, LensPolishMinigame.TIME_LIMIT_SECONDS, 1e-6f);
        assertEquals(9.5f, LensPolishMinigame.RANK_S_MAX_SECONDS, 1e-6f);
        assertTrue(LensPolishMinigame.COOL_RATE < 1.0f, "Cooling rate should be slower to encourage alternating spots");

        SoundSpy spy = new SoundSpy();
        LensPolishMinigame game = new LensPolishMinigame(spy);
        game.start(12345L, 2, null);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        float sx = game.getSmudgeX(0);
        float sy = game.getSmudgeY(0);

        // Hold LMB on smudge 0 without moving fast enough to finish it (0 progress) for 0.8s (< 0.90s)
        game.mouseClicked(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);
        for (int step = 0; step < 8; step++) {
            game.update(0.1f);
        }
        assertEquals(0, game.getMistakes(), "At 0.80s (< 0.90s), should not have overheated yet");
        assertTrue(game.getSmudgeHeat(0) >= 0.79f);

        // Two more ticks push continuous rubbing to 0.95s (> 0.90s) -> overheat!
        game.update(0.08f);
        game.update(0.07f);
        assertEquals(1, game.getMistakes(), "Continuous rubbing > 0.90s must add 1 mistake");
        assertEquals(0.0f, game.getSmudgeHeat(0), 1e-6f, "Overheat must reset heat on that spot");
        assertEquals(1, spy.overheats, "Overheat sound must play once");
    }

    @Test
    void rubbingOutsideSmudgesCoolsSmoothlyWithoutAdvancingProgress() {
        LensPolishMinigame game = new LensPolishMinigame(LensPolishMinigame.SoundPlayer.NOOP);
        game.start(7777L, 2, null);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        float sx = game.getSmudgeX(0);
        float sy = game.getSmudgeY(0);

        // Build up 0.6s of heat on smudge 0
        game.mouseClicked(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);
        for (int i = 0; i < 6; i++) {
            game.update(0.1f);
        }
        float peakHeat = game.getSmudgeHeat(0);
        assertTrue(peakHeat > 0.5f, "Heat should build while rubbing smudge");
        float progressBefore = game.getSmudgeProgress(0);

        // Move far outside all smudges (corner of work area) and rub there
        float outsideX = LensPolishMinigame.WORK_X + 6.0f;
        float outsideY = LensPolishMinigame.WORK_Y + 6.0f;
        game.mouseDragged(mx + outsideX, my + outsideY, 0, SCREEN_W, SCREEN_H);
        game.update(0.1f);
        game.mouseDragged(mx + outsideX + 8.0f, my + outsideY, 0, SCREEN_W, SCREEN_H);
        game.update(0.1f);

        assertTrue(game.getSmudgeHeat(0) < peakHeat, "Rubbing outside smudges must cool coating heat");
        assertEquals(progressBefore, game.getSmudgeProgress(0), 1e-6f,
                "Rubbing outside smudges must not advance smudge progress");
    }

    @Test
    void cleaningAllSmudgesByAlternatingWithoutMistakesUnderNinePointFiveSecondsAwardsRankS() {
        SoundSpy spy = new SoundSpy();
        LensPolishMinigame game = new LensPolishMinigame(spy);
        AtomicInteger completed = new AtomicInteger(0);
        game.start(424242L, 2, completed::incrementAndGet);

        int mx = game.getModalX(SCREEN_W);
        int my = game.getModalY(SCREEN_H);
        int total = game.getSmudgeCount();

        // Alternate across uncleaned smudges in <= 0.7s bursts to prevent >0.90s overheat on hardness-3 spots
        int roundGuard = 0;
        while (game.getState() == LensPolishMinigame.State.PLAYING && roundGuard < 10) {
            for (int i = 0; i < total && game.getState() == LensPolishMinigame.State.PLAYING; i++) {
                if (game.isSmudgeClean(i)) continue;
                float sx = game.getSmudgeX(i);
                float sy = game.getSmudgeY(i);
                game.mouseClicked(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);

                int burst = 0;
                while (!game.isSmudgeClean(i) && burst < 7 && game.getSmudgeHeat(i) < 0.75f) {
                    float dx = (burst % 2 == 0) ? 8.0f : -8.0f;
                    game.mouseDragged(mx + sx + dx, my + sy, 0, SCREEN_W, SCREEN_H);
                    game.mouseDragged(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);
                    game.update(0.1f);
                    burst++;
                }
                game.mouseReleased(mx + sx, my + sy, 0, SCREEN_W, SCREEN_H);
            }
            // Brief cool-down if a single remaining smudge still holds heat
            if (game.getState() == LensPolishMinigame.State.PLAYING) {
                game.update(0.1f);
            }
            roundGuard++;
        }

        assertEquals(LensPolishMinigame.State.REVEAL, game.getState());
        assertEquals(total, game.getCleanedCount());
        assertEquals(0, game.getMistakes());
        assertTrue(game.getElapsedSeconds() <= LensPolishMinigame.RANK_S_MAX_SECONDS,
                "Should complete within 9.5s, elapsed=" + game.getElapsedSeconds());
        assertEquals(AssemblyRank.S, game.getRankByte());
        assertEquals(total, spy.spotCleans);
        assertEquals(0, spy.overheats);
        assertTrue(spy.polishRubs > 0);
        assertEquals(1, spy.rankStamps);
        assertEquals(1, spy.revealStings);
        assertEquals(0, completed.get(), "Callback waits for reveal confirm");

        // Confirm reveal after hold time
        for (int s = 0; s < 5; s++) {
            game.update(0.1f);
        }
        game.keyPressed(32, 0, 0);
        assertFalse(game.isActive());
        assertEquals(1, completed.get());
    }

    @Test
    void rankCalculationCoversAllBoundariesSABC() {
        // S: all clean, 0 mistakes, <= 9.5s
        assertEquals(AssemblyRank.S, LensPolishMinigame.computeRank(6, 6, 0, 7.5f));
        assertEquals(AssemblyRank.S, LensPolishMinigame.computeRank(6, 6, 0, 9.5f));

        // A: all clean, <= 1 mistake (or 0 mistakes > 9.5s)
        assertEquals(AssemblyRank.A, LensPolishMinigame.computeRank(6, 6, 0, 9.55f));
        assertEquals(AssemblyRank.A, LensPolishMinigame.computeRank(6, 6, 1, 6.0f));

        // B: >= 70% clean (e.g. 5/7 = 71.4%, 4/5 = 80%, or 6/6 with 2 mistakes)
        assertEquals(AssemblyRank.B, LensPolishMinigame.computeRank(5, 7, 0, 15.0f));
        assertEquals(AssemblyRank.B, LensPolishMinigame.computeRank(4, 5, 2, 15.0f));
        assertEquals(AssemblyRank.B, LensPolishMinigame.computeRank(6, 6, 2, 8.0f));

        // C: < 70% clean (e.g. 4/6 = 66.7%, 3/5 = 60%)
        assertEquals(AssemblyRank.C, LensPolishMinigame.computeRank(4, 6, 0, 15.0f));
        assertEquals(AssemblyRank.C, LensPolishMinigame.computeRank(3, 5, 0, 15.0f));
    }

    @Test
    void escapeCancelsCleanlyWithoutInvokingCallback() {
        LensPolishMinigame game = new LensPolishMinigame(LensPolishMinigame.SoundPlayer.NOOP);
        AtomicInteger completed = new AtomicInteger(0);
        game.start(55L, 2, completed::incrementAndGet);

        assertTrue(game.isActive());
        assertTrue(game.keyPressed(256, 0, 0));
        assertFalse(game.isActive());
        assertEquals(0, completed.get());
    }
}
