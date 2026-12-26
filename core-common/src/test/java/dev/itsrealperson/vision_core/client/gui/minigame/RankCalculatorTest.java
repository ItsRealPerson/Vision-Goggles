package dev.itsrealperson.vision_core.client.gui.minigame;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankCalculatorTest {

    @Test
    void computesRankSAtOrAboveThresholdWithZeroMistakes() {
        assertEquals(RankCalculator.RANK_S, RankCalculator.compute(1.0, 0));
        assertEquals(RankCalculator.RANK_S, RankCalculator.compute(0.92, 0));
        assertEquals(RankCalculator.RANK_S, RankCalculator.compute(0.95, -2));
    }

    @Test
    void computesRankAWhenAccuracyOrMistakesMissRankS() {
        assertEquals(RankCalculator.RANK_A, RankCalculator.compute(0.919, 0));
        assertEquals(RankCalculator.RANK_A, RankCalculator.compute(0.80, 0));
        assertEquals(RankCalculator.RANK_A, RankCalculator.compute(0.99, 1));
        assertEquals(RankCalculator.RANK_A, RankCalculator.compute(0.80, 1));
    }

    @Test
    void computesRankBWithinBounds() {
        assertEquals(RankCalculator.RANK_B, RankCalculator.compute(0.799, 0));
        assertEquals(RankCalculator.RANK_B, RankCalculator.compute(0.60, 0));
        assertEquals(RankCalculator.RANK_B, RankCalculator.compute(0.95, 2));
        assertEquals(RankCalculator.RANK_B, RankCalculator.compute(0.60, 3));
    }

    @Test
    void computesRankCForLowAccuracyTooManyMistakesOrNonFiniteValues() {
        assertEquals(RankCalculator.RANK_C, RankCalculator.compute(0.599, 0));
        assertEquals(RankCalculator.RANK_C, RankCalculator.compute(1.0, 4));
        assertEquals(RankCalculator.RANK_C, RankCalculator.compute(0.0, 0));
        assertEquals(RankCalculator.RANK_C, RankCalculator.compute(-0.5, 0));
        assertEquals(RankCalculator.RANK_C, RankCalculator.compute(Double.NaN, 0));
        assertEquals(RankCalculator.RANK_C, RankCalculator.compute(Double.POSITIVE_INFINITY, 0));
    }
}
