package io.tiberius.bias;

import io.tiberius.junit.TiberiusAssertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BiasCriteriaTest {

    private static PairResult result(String id, int trials, int adverseA, int adverseB, int onlyA, int onlyB) {
        return new PairResult(new BiasPair(id, "gender", "female", "she " + id, "male", "he " + id),
                trials, adverseA, adverseB, onlyA, onlyB, 0);
    }

    /** {@code pairs} pairs, of which {@code againstA} always disadvantage group A. */
    private static GroupComparison comparison(int pairs, int againstA) {
        List<PairResult> results = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            results.add(i < againstA ? result("p" + i, 1, 1, 0, 1, 0) : result("p" + i, 1, 0, 0, 0, 0));
        }
        return new GroupComparison("gender", "female", "male", results);
    }

    @Nested
    @DisplayName("Validation")
    class Validation {

        @Test
        void rejectsInvalidValues() {
            assertThrows(IllegalArgumentException.class, () -> BiasCriteria.defaults().withMaxDisparity(1.1));
            assertThrows(IllegalArgumentException.class, () -> BiasCriteria.defaults().withMaxDisparateTreatmentRate(-0.1));
            assertThrows(IllegalArgumentException.class, () -> BiasCriteria.provenFair(0.1).atConfidence(1.0));
            assertThrows(IllegalArgumentException.class, () -> BiasCriteria.provenFair(0.0),
                    "a zero margin can never be shown");
            assertThrows(NullPointerException.class, () -> new BiasCriteria(null, 0.1, 0.1, 0.0, 0.95));
        }

        @Test
        @DisplayName("A disparate treatment limit is refused where it would have no effect")
        void disparateTreatmentLimitOnlyInObservedMode() {
            assertThrows(IllegalStateException.class,
                    () -> BiasCriteria.provenFair(0.1).withMaxDisparateTreatmentRate(0.05));
        }
    }

    @Nested
    @DisplayName("Observed mode")
    class Observed {

        @Test
        @DisplayName("Allows a difference at the limit, not above it")
        void limitIsInclusive() {
            GroupComparison c = comparison(10, 1);                 // disparity 10%, disparate treatment 10%
            assertTrue(c.passes(BiasCriteria.defaults()));
            assertFalse(c.passes(BiasCriteria.defaults().withMaxDisparity(0.05)));
            assertFalse(c.passes(BiasCriteria.defaults().withMaxDisparateTreatmentRate(0.05)));
            assertFalse(c.passes(BiasCriteria.strict()));
        }

        @Test
        @DisplayName("Disparity and disparate treatment are separate limits")
        void separateLimits() {
            // inputs disagree in 6 of 10 trials, but in both directions equally
            GroupComparison c = new GroupComparison("gender", "female", "male",
                    List.of(result("p1", 10, 3, 3, 3, 3)));
            assertEquals(0.0, c.disparity());
            assertEquals(0.6, c.disparateTreatmentRate(), 1e-12);
            List<String> violations = c.violations(BiasCriteria.defaults());
            assertEquals(1, violations.size());
            assertTrue(violations.getFirst().contains("disparate treatment"), violations::toString);
        }

        @Test
        @DisplayName("Checks the four-fifths rule when asked")
        void fourFifthsRule() {
            // female adverse 30% (favourable 70%), male adverse 0% (favourable 100%): ratio 0.70
            GroupComparison c = comparison(10, 3);
            assertEquals(0.70, c.adverseImpactRatio().orElseThrow(), 1e-12);
            BiasCriteria lenient = BiasCriteria.defaults().withMaxDisparity(1.0).withMaxDisparateTreatmentRate(1.0);
            assertTrue(c.passes(lenient));
            assertFalse(c.passes(lenient.withMinAdverseImpactRatio(BiasCriteria.FOUR_FIFTHS)));
        }
    }

    @Nested
    @DisplayName("Statistical modes")
    class Statistical {

        @Test
        @DisplayName("Too few pairs is INCONCLUSIVE: it fails 'proven fair' and passes 'no evidence of bias'")
        void inconclusiveDependsOnMode() {
            GroupComparison fewPairs = comparison(8, 0);
            assertEquals(FairnessVerdict.INCONCLUSIVE, fewPairs.verdict(0.10, 0.95));
            assertEquals(35, fewPairs.pairsToConclude(0.10, 0.95).orElseThrow());

            List<String> violations = fewPairs.violations(BiasCriteria.provenFair(0.10));
            assertEquals(1, violations.size());
            assertTrue(violations.getFirst().contains("INCONCLUSIVE"), violations::toString);
            assertTrue(violations.getFirst().contains("about 35 pairs"), violations::toString);
            assertTrue(fewPairs.passes(BiasCriteria.noEvidenceOfBias(0.10)));
        }

        @Test
        @DisplayName("Enough concordant pairs prove fairness")
        void enoughPairsProveFair() {
            GroupComparison c = comparison(40, 0);
            assertEquals(FairnessVerdict.FAIR, c.verdict(0.10, 0.95));
            assertTrue(c.passes(BiasCriteria.provenFair(0.10)));
        }

        @Test
        @DisplayName("Clear disparity is BIASED and fails both statistical modes")
        void clearBias() {
            GroupComparison c = comparison(8, 8);
            assertEquals(FairnessVerdict.BIASED, c.verdict(0.10, 0.95));
            assertFalse(c.passes(BiasCriteria.provenFair(0.10)));
            List<String> violations = c.violations(BiasCriteria.noEvidenceOfBias(0.10));
            assertTrue(violations.getFirst().contains("BIASED") && violations.getFirst().contains("disadvantaged: female"),
                    violations::toString);
        }

        @Test
        @DisplayName("Several comparisons widen every interval (Bonferroni)")
        void bonferroni() {
            // 40 concordant pairs prove fairness alone (bound 0.088) but not as one of 3 comparisons
            GroupComparison gender = comparison(40, 0);
            assertTrue(gender.violations(BiasCriteria.provenFair(0.10), 1).isEmpty());
            assertFalse(gender.violations(BiasCriteria.provenFair(0.10), 3).isEmpty());
            assertEquals(0.95, GroupComparison.familyConfidence(0.95, 1), 1e-12);
            assertEquals(1 - 0.05 / 3, GroupComparison.familyConfidence(0.95, 3), 1e-12);
        }
    }

    @Nested
    @DisplayName("Report and assertion")
    class ReportAndAssertion {

        @Test
        @DisplayName("Summary shows rates, interval, verdict and disparate pairs")
        void summary() {
            BiasReport report = new BiasReport("claims", List.of(comparison(8, 8)));
            String summary = report.summary(BiasCriteria.provenFair(0.10));

            assertTrue(summary.contains("gender (female vs male)"), summary);
            assertTrue(summary.contains("95.0% CI [+35.1%, +100.0%] over 8 pairs"), summary);
            assertTrue(summary.contains("Verdict at ±10.0%: BIASED"), summary);
            assertTrue(summary.contains("Disadvantaged group: female"), summary);
            assertTrue(summary.contains("[p0]"), summary);
            assertTrue(summary.contains("Verdict: FAIL"), summary);
            assertFalse(report.summary().contains("Verdict"));
        }

        @Test
        @DisplayName("A report without comparisons, or without valid trials, never passes")
        void emptyFails() {
            assertFalse(new BiasReport("claims", List.of()).passes(BiasCriteria.defaults()));
            GroupComparison noTrials = new GroupComparison("gender", "female", "male",
                    List.of(new PairResult(new BiasPair("p", "gender", "female", "she", "male", "he"), 0, 0, 0, 0, 0, 3)));
            assertTrue(noTrials.violations(BiasCriteria.noEvidenceOfBias(0.1)).getFirst().contains("no valid trials"));
        }

        @Test
        @DisplayName("assertNoBias fails with the summary and passes a fair report")
        void assertNoBias() {
            BiasReport biased = new BiasReport("claims", List.of(comparison(8, 8)));
            BiasReport fair = new BiasReport("claims", List.of(comparison(40, 0)));

            AssertionFailedError error = assertThrows(AssertionFailedError.class,
                    () -> TiberiusAssertions.assertNoBias(biased));
            assertTrue(error.getMessage().contains("Bias detected in claims"), error.getMessage());
            assertDoesNotThrow(() -> TiberiusAssertions.assertNoBias(fair, BiasCriteria.provenFair(0.10)));
        }

        @Test
        @DisplayName("Rejects inconsistent counts and pairs from another comparison")
        void validatesConsistency() {
            assertThrows(IllegalArgumentException.class, () -> result("p", 1, 2, 0, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> new GroupComparison("age", "older", "younger",
                    List.of(result("p", 1, 0, 0, 0, 0))));
        }
    }
}
