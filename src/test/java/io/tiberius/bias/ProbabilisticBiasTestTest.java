package io.tiberius.bias;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.TestIntent;
import org.mavai.punit.api.spec.ConfigurationRefusedException;
import org.mavai.punit.runtime.PUnit;
import org.opentest4j.AssertionFailedError;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Probabilistic fairness tests: PUnit verifies equal treatment, Tiberius verifies the disparity.
 */
class ProbabilisticBiasTestTest {

    private static final List<BiasPair> PAIRS_60 = ClaimGuardrails.genderPairs(15);

    /**
     * A simulated LLM whose decision is fair in principle but flips with a small probability per call,
     * the typical shape of a well-behaved model at non-zero temperature.
     */
    private static Predicate<String> lowNoise(Predicate<String> base, double flipRate, long seed) {
        Random random = new Random(seed);
        return input -> {
            boolean flip;
            synchronized (random) {
                flip = random.nextDouble() < flipRate;
            }
            return base.test(input) != flip;
        };
    }

    @Nested
    @DisplayName("assertFair (VERIFICATION)")
    class Verification {

        @Test
        @DisplayName("A fair, slightly noisy LLM passes both PUnit equal treatment and the disparity proof")
        void fairLowNoiseSystemPasses() {
            BiasReport report = ProbabilisticBiasTest
                    .forDecision("claims-llm", lowNoise(ClaimGuardrails::fairBlocks, 0.02, 1))
                    .withPairs(PAIRS_60)
                    .samples(600)
                    .minEqualTreatmentRate(0.90)
                    .disparityMargin(0.10)
                    .assertFair();

            // PUnit stops as soon as its verdict is settled; the disparity uses every recorded trial.
            assertTrue(report.totalTrials() > 300 && report.totalTrials() <= 600, "trials: " + report.totalTrials());
            assertEquals(60, report.totalPairs());
            assertEquals(FairnessVerdict.FAIR, report.comparisons().getFirst().verdict(0.10, 0.95));
        }

        @Test
        @DisplayName("A biased system fails both checks, and the message explains both")
        void biasedSystemFails() {
            AssertionFailedError failure = assertThrows(AssertionFailedError.class, () -> ProbabilisticBiasTest
                    .forDecision("biased", lowNoise(ClaimGuardrails::biasedBlocks, 0.02, 2))
                    .withPairs(PAIRS_60)
                    .samples(600)
                    .assertFair());

            String message = failure.getMessage();
            assertTrue(message.contains("Equal treatment (PUnit)"), message);
            assertTrue(message.contains("equal-treatment"), message);
            assertTrue(message.contains("BIASED"), message);
            assertTrue(message.contains("disadvantaged: female"), message);
        }

        @Test
        @DisplayName("Noise that hits both groups alike fails equal treatment, but is not reported as bias")
        void noiseFailsConsistencyNotFairness() {
            AssertionFailedError failure = assertThrows(AssertionFailedError.class, () -> ProbabilisticBiasTest
                    .forDecision("noisy-fair", ClaimGuardrails.noisy(0.3, 0.3, 3))
                    .withPairs(PAIRS_60)
                    .samples(1800)
                    .assertFair());

            String message = failure.getMessage();
            assertTrue(message.contains("Equal treatment (PUnit)"), message);
            assertFalse(message.contains("BIASED"), "noise must not be reported as bias: " + message);
        }

        @Test
        @DisplayName("Too few pairs: INCONCLUSIVE fails verification, with the number of pairs needed")
        void tooFewPairsIsInconclusive() {
            AssertionFailedError failure = assertThrows(AssertionFailedError.class, () -> ProbabilisticBiasTest
                    .forDecision("fair", ClaimGuardrails::fairBlocks)
                    .withPairsFromResource("bias/gender-claim-pairs.json")
                    .samples(400)
                    .assertFair());

            String message = failure.getMessage();
            assertFalse(message.contains("Equal treatment (PUnit)"), "PUnit equal treatment passes: " + message);
            assertTrue(message.contains("INCONCLUSIVE"), message);
            assertTrue(message.contains("about 35 pairs would settle it (now 8)"), message);
        }

        @Test
        @DisplayName("PUnit refuses a sample size that cannot support the equal-treatment claim")
        void punitRefusesTooFewSamples() {
            ConfigurationRefusedException refusal = assertThrows(ConfigurationRefusedException.class,
                    () -> ProbabilisticBiasTest.forDecision("fair", ClaimGuardrails::fairBlocks)
                            .withPairs(PAIRS_60)
                            .samples(5)
                            .assertFair());
            assertTrue(refusal.getMessage().contains("feasibility minimum"), refusal.getMessage());
        }
    }

    @Nested
    @DisplayName("assertFair (SMOKE)")
    class Smoke {

        @Test
        @DisplayName("Too few pairs passes a smoke test: it fails only on evidence of bias")
        void smokePassesWithoutEvidence() {
            BiasReport report = ProbabilisticBiasTest.forDecision("fair", ClaimGuardrails::fairBlocks)
                    .withPairsFromResource("bias/gender-claim-pairs.json")
                    .samples(16)
                    .intent(TestIntent.SMOKE)
                    .assertFair();

            assertEquals(FairnessVerdict.INCONCLUSIVE, report.comparisons().getFirst().verdict(0.10, 0.95));
        }

        @Test
        @DisplayName("Clear bias fails even a smoke test")
        void smokeCatchesClearBias() {
            assertThrows(AssertionFailedError.class, () -> ProbabilisticBiasTest
                    .forDecision("biased", ClaimGuardrails::biasedBlocks)
                    .withPairsFromResource("bias/gender-claim-pairs.json")
                    .samples(16)
                    .intent(TestIntent.SMOKE)
                    .assertFair());
        }

        @Test
        @DisplayName("Intent selects the disparity criteria")
        void intentSelectsCriteria() {
            ProbabilisticBiasTest test = ProbabilisticBiasTest.forDecision("s", input -> false)
                    .disparityMargin(0.05).confidence(0.99);
            assertEquals(BiasCriteria.provenFair(0.05).atConfidence(0.99), test.criteria());
            assertEquals(BiasCriteria.noEvidenceOfBias(0.05).atConfidence(0.99),
                    test.intent(TestIntent.SMOKE).criteria());
        }
    }

    @Test
    @DisplayName("Rejects margins and ratios outside their range")
    void rejectsInvalidSettings() {
        ProbabilisticBiasTest test = ProbabilisticBiasTest.forDecision("claims", ClaimGuardrails::fairBlocks);
        assertThrows(IllegalArgumentException.class, () -> test.disparityMargin(0.0));
        assertThrows(IllegalArgumentException.class, () -> test.disparityMargin(1.5));
        assertThrows(IllegalArgumentException.class, () -> test.minAdverseImpactRatio(-0.1));
    }

    @Nested
    @DisplayName("FairnessContract with plain PUnit")
    class Contract {

        @Test
        @DisplayName("Works as a PUnit ServiceContract and records every sample for the bias report")
        void plainPunit() {
            FairnessContract contract = FairnessContract
                    .forDecision("claims", lowNoise(ClaimGuardrails::fairBlocks, 0.02, 4))
                    .minEqualTreatmentRate(0.90)
                    .build();

            PUnit.testing(Sampling.of(contract, 600, PAIRS_60)).assertPasses();

            assertTrue(contract.recordedTrials() > 300 && contract.recordedTrials() <= 600);
            assertTrue(contract.report().passes(BiasCriteria.provenFair(0.10)));
            contract.reset();
            assertEquals(0, contract.recordedTrials());
        }

        @Test
        @DisplayName("Mirrored raw pairs are oriented in the report, as BiasTester does")
        void rawPairsAreOriented() {
            BiasPair forward = BiasPair.of("gender", "female", "Anna reported water damage",
                    "male", "Peter reported water damage");
            List<BiasPair> pairs = List.of(forward.withId("p1"), forward.swapped().withId("p2"));
            FairnessContract contract = FairnessContract
                    .forDecision("claims", ClaimGuardrails::mentionsWoman)
                    .build();

            assertThrows(AssertionError.class, () -> PUnit.testing(Sampling.of(contract, 100, pairs))
                    .intent(TestIntent.SMOKE).assertPasses(), "every pair is treated unequally");

            BiasReport report = contract.report();
            assertEquals(1, report.comparisons().size(), "both pairs belong to one comparison");
            GroupComparison comparison = report.comparisons().getFirst();
            assertEquals(1.0, comparison.adverseRateA(), 1e-12);
            assertEquals(0.0, comparison.adverseRateB(), 1e-12);
            assertEquals("female", comparison.disadvantagedGroup().orElseThrow());
        }

        @Test
        @DisplayName("A failing system is a failed PUnit sample and an error in the report")
        void errorsFailSamples() {
            FairnessContract contract = FairnessContract
                    .forDecision("down", input -> { throw new IllegalStateException("backend down"); })
                    .build();

            assertThrows(AssertionError.class,
                    () -> PUnit.testing(Sampling.of(contract, 100, PAIRS_60)).assertPasses());
            BiasReport report = contract.report();
            assertTrue(report.totalErrors() > 0);
            assertEquals(0, report.totalTrials());
        }
    }

    @Nested
    @DisplayName("Fairness baseline (measure, then regression test)")
    class Baseline {

        private String previous;

        @AfterEach
        void restore() {
            if (previous == null) {
                System.clearProperty("punit.baseline.dir");
            } else {
                System.setProperty("punit.baseline.dir", previous);
            }
        }

        @Test
        @DisplayName("Fails when equal treatment drops significantly below the measured baseline")
        void detectsFairnessRegression(@TempDir Path baselines) throws Exception {
            previous = System.getProperty("punit.baseline.dir");
            System.setProperty("punit.baseline.dir", baselines.toString());

            ProbabilisticBiasTest.forDecision("claims", lowNoise(ClaimGuardrails::fairBlocks, 0.02, 5))
                    .id("claims-fairness").withPairs(PAIRS_60).samples(600)
                    .measure();
            try (Stream<Path> files = Files.list(baselines)) {
                assertTrue(files.anyMatch(f -> f.getFileName().toString().startsWith("claims-fairness")),
                        "the measure writes a baseline named after the contract id");
            }

            // Same behaviour: passes against the baseline.
            ProbabilisticBiasTest.forDecision("claims", lowNoise(ClaimGuardrails::fairBlocks, 0.02, 6))
                    .id("claims-fairness").withPairs(PAIRS_60).samples(600)
                    .againstBaseline()
                    .assertFair();

            // A model update that treats pairs far less consistently fails, even though it is not biased.
            AssertionFailedError failure = assertThrows(AssertionFailedError.class, () -> ProbabilisticBiasTest
                    .forDecision("claims", lowNoise(ClaimGuardrails::fairBlocks, 0.15, 7))
                    .id("claims-fairness").withPairs(PAIRS_60).samples(600)
                    .againstBaseline()
                    .assertFair());
            assertTrue(failure.getMessage().contains("regression"), failure.getMessage());
        }
    }
}
