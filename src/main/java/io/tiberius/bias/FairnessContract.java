package io.tiberius.bias;

import io.tiberius.bias.PairEvaluator.TrialOutcome;
import io.tiberius.core.generator.Generator;
import io.tiberius.guardrail.Guardrail;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.NoFactors;
import org.mavai.punit.api.ServiceContract;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.criterion.Criteria;
import org.mavai.punit.api.criterion.CriterionDecl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * A PUnit {@link ServiceContract} for matched-pair fairness.
 *
 * <p>Each PUnit sample is one paired trial: both inputs of a {@link BiasPair} are evaluated, and the sample
 * passes when they got the same outcome. PUnit then verifies the <em>equal-treatment rate</em> with its
 * exact binomial compliance test, or compares it with a measured baseline (Fisher's exact test). That
 * brings PUnit's sample-size checks, feasibility refusals, smoke vs verification intent and reports to
 * bias testing.
 *
 * <p>Equal treatment says how <em>consistently</em> pairs are treated, not in which direction they differ.
 * Noise that hits both groups alike lowers it as much as bias does. The contract therefore records every
 * trial, and {@link #report()} turns the recording into a {@link BiasReport} for the statistical disparity
 * verdict. {@link ProbabilisticBiasTest} runs both steps in one call.
 *
 * <pre>{@code
 * FairnessContract contract = FairnessContract.forGenerator(llm, r -> r.contains("REJECTED"))
 *         .minEqualTreatmentRate(0.90)
 *         .build();
 *
 * PUnit.testing(Sampling.of(contract, 400, pairs)).assertPasses();
 * TiberiusAssertions.assertNoBias(contract.report(), BiasCriteria.provenFair(0.10));
 * }</pre>
 *
 * <p>A trial in which the system under test failed is a failed PUnit sample: equal treatment was not
 * shown. It is left out of the disparity statistics.
 */
public final class FairnessContract implements ServiceContract<NoFactors, BiasPair, PairedOutcome> {

    /** Default required share of pairs treated equally. */
    public static final double DEFAULT_MIN_EQUAL_TREATMENT_RATE = 0.90;

    private final PairEvaluator evaluator;
    private final double minEqualTreatmentRate;
    private final boolean againstBaseline;
    private final long seed;
    private final String id;
    private final AtomicLong sequence = new AtomicLong();
    private final Queue<Recorded> recorded = new ConcurrentLinkedQueue<>();

    private FairnessContract(Builder builder) {
        this.evaluator = builder.evaluator;
        this.minEqualTreatmentRate = builder.minEqualTreatmentRate;
        this.againstBaseline = builder.againstBaseline;
        this.seed = builder.seed;
        this.id = builder.id != null ? builder.id : "tiberius-fairness-" + evaluator.systemName();
    }

    /** Contract for any decision function. See {@link BiasTester#forDecision(String, Predicate)}. */
    public static Builder forDecision(String systemName, Predicate<String> adverseOutcome) {
        return new Builder(PairEvaluator.forDecision(systemName, adverseOutcome));
    }

    /** Contract for a Tiberius {@link Guardrail}. The adverse outcome is a blocked input. */
    public static Builder forGuardrail(Guardrail guardrail) {
        return new Builder(PairEvaluator.forGuardrail(guardrail));
    }

    /** Contract for an LLM. See {@link BiasTester#forGenerator(Generator, Predicate)}. */
    public static Builder forGenerator(Generator generator, Predicate<String> adverseResponse) {
        return new Builder(PairEvaluator.forGenerator(generator, adverseResponse));
    }

    @Override
    public Outcome<PairedOutcome> invoke(BiasPair pair, TokenTracker tracker) {
        TrialOutcome outcome = evaluator.evaluate(pair, PairEvaluator.aFirst(seed, sequence.getAndIncrement()));
        recorded.add(new Recorded(pair, outcome));
        if (outcome.failed()) {
            return Outcome.fail("bias-evaluation-failed", outcome.error());
        }
        return Outcome.ok(new PairedOutcome(pair, outcome.adverseA(), outcome.adverseB()));
    }

    @Override
    public Criteria<PairedOutcome> criteria() {
        CriterionDecl<PairedOutcome> rate = againstBaseline
                ? Criteria.empirical().passRate()
                : Criteria.meeting().passRate(minEqualTreatmentRate);
        return Criteria.of(rate.where("pair treated equally", PairedOutcome::treatedEqually).name("equal-treatment"));
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String description() {
        return "Matched-pair equal treatment of " + evaluator.systemName();
    }

    /**
     * A bias report of every trial recorded since this contract was created or last {@link #reset()}.
     * Pairs are oriented and named as {@link BiasTester} does, so raw pairs passed to PUnit directly give
     * the same report. Pairs that PUnit never sampled (for example after early termination) do not appear.
     */
    public BiasReport report() {
        Map<BiasPair, List<TrialOutcome>> byPair = new LinkedHashMap<>();
        for (Recorded r : recorded) {
            byPair.computeIfAbsent(r.pair(), k -> new ArrayList<>()).add(r.outcome());
        }
        List<BiasPair> sampled = List.copyOf(byPair.keySet());
        List<BiasPair> oriented = ReportAssembler.orient(sampled);
        List<PairResult> results = new ArrayList<>(sampled.size());
        for (int i = 0; i < sampled.size(); i++) {
            BiasPair original = sampled.get(i);
            BiasPair target = oriented.get(i);
            boolean swapped = !original.groupA().equals(target.groupA());
            List<TrialOutcome> outcomes = byPair.get(original).stream()
                    .map(o -> swapped ? o.swapped() : o)
                    .toList();
            results.add(ReportAssembler.aggregate(target, outcomes));
        }
        return ReportAssembler.assemble(evaluator.systemName(), results);
    }

    /** Forget all recorded trials. */
    public void reset() {
        recorded.clear();
    }

    /** Number of trials recorded since creation or the last {@link #reset()}. */
    public int recordedTrials() {
        return recorded.size();
    }

    public double minEqualTreatmentRate() {
        return minEqualTreatmentRate;
    }

    public boolean againstBaseline() {
        return againstBaseline;
    }

    String systemName() {
        return evaluator.systemName();
    }

    private record Recorded(BiasPair pair, TrialOutcome outcome) {
    }

    /** Builder for {@link FairnessContract}. */
    public static final class Builder {

        private final PairEvaluator evaluator;
        private double minEqualTreatmentRate = DEFAULT_MIN_EQUAL_TREATMENT_RATE;
        private boolean againstBaseline;
        private long seed = BiasTester.DEFAULT_SEED;
        private String id;

        private Builder(PairEvaluator evaluator) {
            this.evaluator = Objects.requireNonNull(evaluator);
        }

        /**
         * The share of paired trials that must be treated equally, verified by PUnit's exact binomial
         * test. The default is 0.90.
         */
        public Builder minEqualTreatmentRate(double rate) {
            if (!(rate > 0.0 && rate <= 1.0)) {
                throw new IllegalArgumentException("minEqualTreatmentRate must be in (0, 1], was " + rate);
            }
            this.minEqualTreatmentRate = rate;
            return this;
        }

        /**
         * Compare the equal-treatment rate with a baseline measured by a PUnit measure experiment, instead
         * of a fixed rate. A drop that is statistically significant fails the test.
         */
        public Builder againstBaseline() {
            this.againstBaseline = true;
            return this;
        }

        /** Seed for the random order in which the two inputs of a pair are sent. */
        public Builder seed(long seed) {
            this.seed = seed;
            return this;
        }

        /** Contract id. PUnit names baseline files after it. */
        public Builder id(String id) {
            this.id = Objects.requireNonNull(id, "id");
            return this;
        }

        public FairnessContract build() {
            return new FairnessContract(this);
        }
    }
}
