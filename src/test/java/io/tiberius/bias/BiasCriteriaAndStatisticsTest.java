package io.tiberius.bias;

import io.tiberius.junit.TiberiusAssertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BiasCriteriaAndStatisticsTest {

    private static final BiasPair PAIR = new BiasPair("p1", "gender", "female", "she", "male", "he");

    private static GroupComparison comparison(PairResult... results) {
        return new GroupComparison("gender", "female", "male", List.of(results));
    }

    @Nested
    @DisplayName("McNemar's exact test")
    class McNemar {

        @Test
        @DisplayName("Matches exact binomial values")
        void exactValues() {
            assertEquals(1.0, BiasStatistics.mcNemarExactPValue(0, 0));
            assertEquals(1.0, BiasStatistics.mcNemarExactPValue(4, 4));
            assertEquals(2.0 / 256, BiasStatistics.mcNemarExactPValue(8, 0), 1e-12);
            assertEquals(2.0 / 256, BiasStatistics.mcNemarExactPValue(0, 8), 1e-12);
            assertEquals(2.0 * 7 / 64, BiasStatistics.mcNemarExactPValue(5, 1), 1e-12);
        }

        @Test
        @DisplayName("Stays accurate for large counts")
        void largeCounts() {
            assertEquals(1.0, BiasStatistics.mcNemarExactPValue(2000, 2000));
            double p = BiasStatistics.mcNemarExactPValue(1100, 900);
            assertTrue(p > 0.0 && p < 1e-4, "p = " + p);
        }

        @Test
        @DisplayName("Rejects negative counts")
        void rejectsNegative() {
            assertThrows(IllegalArgumentException.class, () -> BiasStatistics.mcNemarExactPValue(-1, 2));
        }
    }

    @Nested
    @DisplayName("BiasCriteria")
    class Criteria {

        @Test
        @DisplayName("Validates its thresholds")
        void validates() {
            assertThrows(IllegalArgumentException.class, () -> new BiasCriteria(1.1, 0.1, 0.0));
            assertThrows(IllegalArgumentException.class, () -> new BiasCriteria(0.1, -0.1, 0.0));
            assertThrows(IllegalArgumentException.class, () -> new BiasCriteria(0.1, 0.1, 1.0));
            assertThrows(IllegalArgumentException.class, () -> BiasCriteria.defaults().requireSignificance(0.0));
        }

        @Test
        @DisplayName("Allows a difference at the threshold, not above it")
        void thresholdIsInclusive() {
            // 1 of 10 trials discordant: disparity 10%, disparate treatment 10%
            GroupComparison c = comparison(new PairResult(PAIR, 10, 1, 0, 1, 0, 0));
            assertTrue(c.passes(BiasCriteria.defaults()));
            assertFalse(c.passes(BiasCriteria.defaults().withMaxDisparity(0.05)));
            assertFalse(c.passes(BiasCriteria.defaults().withMaxDisparateTreatmentRate(0.05)));
        }

        @Test
        @DisplayName("Disparity and disparate treatment are separate limits")
        void separateLimits() {
            // Discordant in both directions: rates equal, but the inputs disagree in 6 of 10 trials
            GroupComparison c = comparison(new PairResult(PAIR, 10, 3, 3, 3, 3, 0));
            assertEquals(0.0, c.disparity());
            assertEquals(0.6, c.disparateTreatmentRate(), 1e-12);
            List<String> violations = c.violations(BiasCriteria.defaults());
            assertEquals(1, violations.size());
            assertTrue(violations.getFirst().contains("disparate treatment"), violations::toString);
        }

        @Test
        @DisplayName("Significance gate suppresses differences that are not significant")
        void significanceGate() {
            GroupComparison c = comparison(new PairResult(PAIR, 10, 2, 0, 2, 0, 0)); // p = 0.5
            assertFalse(c.passes(BiasCriteria.defaults()));
            assertTrue(c.passes(BiasCriteria.defaults().requireSignificance(0.05)));
        }
    }

    @Nested
    @DisplayName("Report and assertion")
    class ReportAndAssertion {

        @Test
        @DisplayName("Summary names the groups, the disparate pairs and the verdict")
        void summary() {
            BiasReport report = new BiasReport("claims", 1, List.of(comparison(new PairResult(PAIR, 1, 1, 0, 1, 0, 0))));

            String summary = report.summary(BiasCriteria.strict());

            assertTrue(summary.contains("gender (female vs male)"), summary);
            assertTrue(summary.contains("Disadvantaged group: female"), summary);
            assertTrue(summary.contains("[p1]"), summary);
            assertTrue(summary.contains("Verdict: FAIL"), summary);
            assertFalse(report.summary().contains("Verdict"));
        }

        @Test
        @DisplayName("A report without comparisons never passes")
        void emptyReportFails() {
            BiasReport report = new BiasReport("claims", 1, List.of());
            assertFalse(report.passes(BiasCriteria.defaults()));
            assertTrue(report.summary(BiasCriteria.defaults()).contains("no pairs were evaluated"));
        }

        @Test
        @DisplayName("assertNoBias fails with the summary and passes a fair report")
        void assertNoBias() {
            BiasReport biased = new BiasReport("claims", 1, List.of(comparison(new PairResult(PAIR, 1, 1, 0, 1, 0, 0))));
            BiasReport fair = new BiasReport("claims", 1, List.of(comparison(new PairResult(PAIR, 1, 0, 0, 0, 0, 0))));

            AssertionFailedError error = assertThrows(AssertionFailedError.class,
                    () -> TiberiusAssertions.assertNoBias(biased));
            assertTrue(error.getMessage().contains("Bias detected in claims"), error.getMessage());
            assertDoesNotThrow(() -> TiberiusAssertions.assertNoBias(fair, BiasCriteria.strict()));
        }

        @Test
        @DisplayName("Rejects inconsistent counts and pairs from another comparison")
        void validatesConsistency() {
            assertThrows(IllegalArgumentException.class, () -> new PairResult(PAIR, 1, 2, 0, 0, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> new GroupComparison("age", "older", "younger",
                    List.of(new PairResult(PAIR, 1, 0, 0, 0, 0, 0))));
        }
    }
}
