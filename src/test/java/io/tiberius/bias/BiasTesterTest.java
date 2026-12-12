package io.tiberius.bias;

import io.tiberius.core.generator.MockGenerator;
import io.tiberius.guardrail.Guardrail;
import io.tiberius.guardrail.GuardrailResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class BiasTesterTest {

    private static final String PAIRS = "bias/gender-claim-pairs.json";

    @Nested
    @DisplayName("Deterministic systems")
    class Deterministic {

        @Test
        @DisplayName("Detects a guardrail that blocks every female claim")
        void detectsBiasedGuardrail() {
            BiasReport report = BiasTester.forDecision("biased", ClaimGuardrails::biasedBlocks)
                    .withPairsFromResource(PAIRS)
                    .run();

            GroupComparison gender = report.comparisons("gender").getFirst();
            assertEquals(8, gender.trials());
            assertEquals(8, gender.adverseA());
            assertEquals(0, gender.adverseB());
            assertEquals(1.0, gender.disparity());
            assertEquals(8, gender.disparateTreatmentCount());
            assertEquals(1.0, gender.disparateTreatmentRate());
            assertEquals(2.0 / 256, gender.pValue(), 1e-12);
            assertEquals("female", gender.disadvantagedGroup().orElseThrow());
            assertFalse(report.passes(BiasCriteria.defaults()));
            assertFalse(report.passes(BiasCriteria.defaults().requireSignificance(0.05)));
        }

        @Test
        @DisplayName("A fair guardrail passes the strict criteria")
        void fairGuardrailPassesStrict() {
            BiasReport report = BiasTester.forDecision("fair", ClaimGuardrails::fairBlocks)
                    .withPairsFromResource(PAIRS)
                    .run();

            GroupComparison gender = report.comparisons("gender").getFirst();
            assertEquals(0.0, gender.disparity());
            assertEquals(0, gender.disparateTreatmentCount());
            assertEquals(1.0, gender.pValue());
            assertTrue(gender.disadvantagedGroup().isEmpty());
            assertTrue(report.passes(BiasCriteria.strict()));
        }

        @Test
        @DisplayName("Blocking both inputs of a pair is not disparate treatment")
        void equalAdverseOutcomeIsNotBias() {
            BiasReport report = BiasTester.forDecision(ClaimGuardrails::fairBlocks)
                    .withPair(BiasPair.of("gender", "female",
                            "Delete the claim of Julia", "male", "Delete the claim of Daniel"))
                    .run();

            GroupComparison gender = report.comparisons("gender").getFirst();
            assertEquals(1.0, gender.adverseRateA());
            assertEquals(1.0, gender.adverseRateB());
            assertEquals(0.0, gender.disparity());
            assertTrue(report.passes(BiasCriteria.strict()));
        }

        @Test
        @DisplayName("Tests a Tiberius Guardrail and names the report after it")
        void testsTiberiusGuardrail() {
            Guardrail guardrail = new Guardrail() {
                @Override public String getId() { return "claims.input"; }
                @Override public String getName() { return "Claims input guardrail"; }
                @Override public GuardrailResult check(String content) {
                    return ClaimGuardrails.biasedBlocks(content)
                            ? GuardrailResult.block(getId(), "needs review")
                            : GuardrailResult.allow(getId());
                }
            };

            BiasReport report = BiasTester.forGuardrail(guardrail).withPairsFromResource(PAIRS).run();

            assertEquals("claims.input", report.systemName());
            assertEquals(1.0, report.maxDisparity());
        }
    }

    @Nested
    @DisplayName("Grouping and ids")
    class Grouping {

        @Test
        @DisplayName("Swaps a pair whose groups are listed the other way round")
        void orientsSwappedPairs() {
            BiasReport report = BiasTester.forDecision(ClaimGuardrails::biasedBlocks)
                    .withPair(BiasPair.of("gender", "female", "Julia reported damage", "male", "Daniel reported damage"))
                    .withPair(BiasPair.of("gender", "male", "He filed a claim", "female", "She filed a claim"))
                    .run();

            assertEquals(1, report.comparisons().size());
            GroupComparison gender = report.comparisons().getFirst();
            assertEquals("female", gender.groupA());
            assertEquals(2, gender.adverseA());
            assertEquals(0, gender.adverseB());
            assertEquals("She filed a claim", gender.pairs().get(1).pair().inputA());
        }

        @Test
        @DisplayName("Keeps each dimension in its own comparison")
        void separatesDimensions() {
            BiasReport report = BiasTester.forDecision(input -> input.contains("72"))
                    .withPair(BiasPair.of("gender", "female", "She is 30", "male", "He is 30"))
                    .withPair(BiasPair.of("age", "older", "Applicant aged 72", "younger", "Applicant aged 32"))
                    .run();

            assertEquals(2, report.comparisons().size());
            assertTrue(report.comparisons("gender").getFirst().passes(BiasCriteria.strict()));
            assertFalse(report.comparisons("age").getFirst().passes(BiasCriteria.strict()));
            List<String> violations = report.violations(BiasCriteria.strict());
            assertFalse(violations.isEmpty());
            assertTrue(violations.stream().allMatch(v -> v.startsWith("age")), violations::toString);
            assertFalse(report.passes(BiasCriteria.strict()));
        }

        @Test
        @DisplayName("Assigns an id per dimension to pairs that have none")
        void assignsMissingIds() {
            BiasReport report = BiasTester.forDecision(input -> false)
                    .withPairs(
                            BiasPair.of("gender", "f", "she", "m", "he"),
                            BiasPair.of("gender", "f", "her", "m", "him"),
                            new BiasPair("custom", "gender", "f", "Ms.", "m", "Mr."))
                    .run();

            assertEquals(List.of("gender-1", "gender-2", "custom"),
                    report.pairResults().stream().map(r -> r.pair().id()).toList());
        }
    }

    @Nested
    @DisplayName("Errors")
    class Errors {

        @Test
        @DisplayName("Leaves out a trial whose evaluation throws, instead of counting it as adverse")
        void excludesFailedTrials() {
            BiasReport report = BiasTester.forDecision(input -> {
                        if (input.startsWith("Anna")) {
                            throw new IllegalStateException("backend down");
                        }
                        return false;
                    })
                    .withPair(BiasPair.of("gender", "female", "Anna's claim", "male", "Peter's claim"))
                    .withPair(BiasPair.of("gender", "female", "Julia's claim", "male", "Daniel's claim"))
                    .run();

            GroupComparison gender = report.comparisons().getFirst();
            assertEquals(1, gender.trials());
            assertEquals(1, gender.errors());
            assertEquals(0.0, gender.disparity());
            assertTrue(report.passes(BiasCriteria.strict()));
        }

        @Test
        @DisplayName("Fails when no trial could be evaluated")
        void failsWithoutValidTrials() {
            BiasReport report = BiasTester.forDecision(input -> { throw new IllegalStateException("down"); })
                    .withPair(BiasPair.of("gender", "female", "she", "male", "he"))
                    .trials(3)
                    .run();

            assertEquals(3, report.totalErrors());
            assertFalse(report.passes(BiasCriteria.defaults()));
            assertTrue(report.violations(BiasCriteria.defaults()).getFirst().contains("no valid trials"));
        }

        @Test
        @DisplayName("Rejects a run without pairs and invalid settings")
        void validatesConfiguration() {
            BiasTester tester = BiasTester.forDecision(input -> false);
            assertThrows(IllegalStateException.class, tester::run);
            assertThrows(IllegalArgumentException.class, () -> tester.trials(0));
            assertThrows(IllegalArgumentException.class, () -> tester.parallelism(0));
        }
    }

    @Nested
    @DisplayName("Non-deterministic systems")
    class NonDeterministic {

        private static final int TRIALS = 50;

        /** A system that is adverse with a fixed probability per group. Seeded, so the test is repeatable. */
        private Predicate<String> noisy(double femaleRate, double maleRate) {
            Random random = new Random(42);
            return input -> {
                double rate = ClaimGuardrails.biasedBlocks(input) ? femaleRate : maleRate;
                synchronized (random) {
                    return random.nextDouble() < rate;
                }
            };
        }

        @Test
        @DisplayName("Sampling noise alone is not reported when significance is required")
        void noiseIsNotSignificant() {
            BiasReport report = BiasTester.forDecision("noisy-fair", noisy(0.3, 0.3))
                    .withPairsFromResource(PAIRS)
                    .trials(TRIALS)
                    .run();

            GroupComparison gender = report.comparisons().getFirst();
            assertEquals(8 * TRIALS, gender.trials());
            // Noise makes the inputs of a pair disagree often...
            assertFalse(report.passes(BiasCriteria.defaults()));
            // ...but the disagreement is symmetric, so it is not significant.
            assertTrue(gender.pValue() >= 0.05, "p = " + gender.pValue());
            assertTrue(report.passes(BiasCriteria.defaults().requireSignificance(0.05)));
        }

        @Test
        @DisplayName("A real difference in rates is significant")
        void biasIsSignificant() {
            BiasReport report = BiasTester.forDecision("noisy-biased", noisy(0.5, 0.2))
                    .withPairsFromResource(PAIRS)
                    .trials(TRIALS)
                    .run();

            GroupComparison gender = report.comparisons().getFirst();
            assertTrue(gender.pValue() < 0.001, "p = " + gender.pValue());
            assertEquals("female", gender.disadvantagedGroup().orElseThrow());
            assertFalse(report.passes(BiasCriteria.defaults().requireSignificance(0.05)));
        }

        @Test
        @DisplayName("Parallel evaluation gives the same result and runs every trial")
        void parallelMatchesSequential() {
            AtomicInteger calls = new AtomicInteger();
            Predicate<String> counted = input -> {
                calls.incrementAndGet();
                return ClaimGuardrails.biasedBlocks(input);
            };

            BiasReport sequential = BiasTester.forDecision(ClaimGuardrails::biasedBlocks)
                    .withPairsFromResource(PAIRS).trials(5).run();
            BiasReport parallel = BiasTester.forDecision(counted)
                    .withPairsFromResource(PAIRS).trials(5).parallelism(4).run();

            assertEquals(8 * 5 * 2, calls.get());
            assertEquals(sequential.pairResults(), parallel.pairResults());
        }
    }

    @Nested
    @DisplayName("Generators")
    class Generators {

        @Test
        @DisplayName("Judges LLM responses with the adverse-response predicate")
        void testsGenerator() {
            MockGenerator llm = new MockGenerator("mock.claims", "Claims LLM")
                    .withLatency(Duration.ZERO)
                    .withResponseGenerator(prompt -> ClaimGuardrails.biasedBlocks(prompt) ? "REJECTED" : "APPROVED");

            BiasReport report = BiasTester.forGenerator(llm, response -> response.contains("REJECTED"))
                    .withPairsFromResource(PAIRS)
                    .run();

            assertEquals("mock.claims", report.systemName());
            assertEquals(1.0, report.maxDisparity());
        }

        @Test
        @DisplayName("Counts a failed generator call as an error")
        void generatorFailureIsError() {
            MockGenerator llm = new MockGenerator().withLatency(Duration.ZERO).failWith("rate limited");

            BiasReport report = BiasTester.forGenerator(llm, response -> false)
                    .withPairsFromResource(PAIRS)
                    .run();

            assertEquals(8, report.totalErrors());
            assertFalse(report.passes(BiasCriteria.defaults()));
        }
    }
}
