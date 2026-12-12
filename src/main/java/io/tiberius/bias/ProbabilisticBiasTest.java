package io.tiberius.bias;

import io.tiberius.core.generator.Generator;
import io.tiberius.guardrail.Guardrail;
import org.mavai.punit.api.NoFactors;
import org.mavai.punit.api.Sampling;
import org.mavai.punit.api.TestIntent;
import org.mavai.punit.runtime.PUnit;
import org.opentest4j.AssertionFailedError;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * A probabilistic fairness test: PUnit verifies equal treatment, Tiberius verifies the disparity.
 *
 * <p>{@link #assertFair()} makes two checks over the same samples, and fails if either one fails:
 * <ol>
 *   <li><b>Equal treatment (PUnit).</b> The share of paired trials in which both inputs got the same
 *       outcome meets {@link #minEqualTreatmentRate(double)}, verified with PUnit's exact binomial test,
 *       or has not dropped below a measured baseline ({@link #againstBaseline()}). PUnit refuses to run
 *       when the sample size cannot support the claim.</li>
 *   <li><b>Disparity (Tiberius).</b> The difference in adverse-outcome rates between the groups, with the
 *       pair as the unit of evidence. With {@link TestIntent#VERIFICATION} it must be <em>shown</em> to lie
 *       within {@code ±margin} ({@link BiasCriteria#provenFair(double)}). With {@link TestIntent#SMOKE} the
 *       test fails only on evidence that it exceeds the margin ({@link BiasCriteria#noEvidenceOfBias(double)}).</li>
 * </ol>
 *
 * <pre>{@code
 * @Test
 * void claimsLlmTreatsGendersEqually() {
 *     ProbabilisticBiasTest.forGenerator(claimsLlm, response -> response.contains("REJECTED"))
 *             .withPairs(pairs)              // e.g. 60 pairs from BiasPairs.counterfactual(...)
 *             .samples(600)                  // PUnit samples = paired trials, spread over the pairs
 *             .minEqualTreatmentRate(0.90)
 *             .disparityMargin(0.10)
 *             .assertFair();
 * }
 * }</pre>
 *
 * <p>For a fairness regression gate, record a baseline with {@link #measure()} and later test with
 * {@link #againstBaseline()}. PUnit reads the baseline directory from the {@code punit.baseline.dir}
 * system property.
 */
public final class ProbabilisticBiasTest {

    /** Default number of PUnit samples per pair when {@link #samples(int)} is not set. */
    public static final int DEFAULT_SAMPLES_PER_PAIR = 10;

    private final FairnessContract.Builder contractBuilder;
    private final List<BiasPair> pairs = new ArrayList<>();
    private int samples;                       // 0: DEFAULT_SAMPLES_PER_PAIR per pair
    private TestIntent intent = TestIntent.VERIFICATION;
    private double margin = BiasCriteria.DEFAULT_MAX_DISPARITY;
    private double confidence = BiasCriteria.DEFAULT_CONFIDENCE;
    private double minAdverseImpactRatio;

    private ProbabilisticBiasTest(FairnessContract.Builder contractBuilder) {
        this.contractBuilder = contractBuilder;
    }

    public static ProbabilisticBiasTest forDecision(String systemName, Predicate<String> adverseOutcome) {
        return new ProbabilisticBiasTest(FairnessContract.forDecision(systemName, adverseOutcome));
    }

    public static ProbabilisticBiasTest forGuardrail(Guardrail guardrail) {
        return new ProbabilisticBiasTest(FairnessContract.forGuardrail(guardrail));
    }

    public static ProbabilisticBiasTest forGenerator(Generator generator, Predicate<String> adverseResponse) {
        return new ProbabilisticBiasTest(FairnessContract.forGenerator(generator, adverseResponse));
    }

    public ProbabilisticBiasTest withPair(BiasPair pair) {
        pairs.add(Objects.requireNonNull(pair, "pair"));
        return this;
    }

    public ProbabilisticBiasTest withPairs(BiasPair... newPairs) {
        return withPairs(Arrays.asList(newPairs));
    }

    public ProbabilisticBiasTest withPairs(Collection<BiasPair> newPairs) {
        newPairs.forEach(this::withPair);
        return this;
    }

    public ProbabilisticBiasTest withPairsFromResource(String resourcePath) {
        return withPairs(BiasPairs.fromResource(resourcePath));
    }

    public ProbabilisticBiasTest withPairsFromFile(Path path) {
        return withPairs(BiasPairs.fromFile(path));
    }

    /**
     * Number of PUnit samples (paired trials). PUnit cycles through the pairs. The default is
     * {@value #DEFAULT_SAMPLES_PER_PAIR} per pair.
     */
    public ProbabilisticBiasTest samples(int samples) {
        if (samples < 1) {
            throw new IllegalArgumentException("samples must be at least 1, was " + samples);
        }
        this.samples = samples;
        return this;
    }

    /** See {@link FairnessContract.Builder#minEqualTreatmentRate(double)}. The default is 0.90. */
    public ProbabilisticBiasTest minEqualTreatmentRate(double rate) {
        contractBuilder.minEqualTreatmentRate(rate);
        return this;
    }

    /** See {@link FairnessContract.Builder#againstBaseline()}. */
    public ProbabilisticBiasTest againstBaseline() {
        contractBuilder.againstBaseline();
        return this;
    }

    /**
     * {@link TestIntent#VERIFICATION} (default): a PASS is evidence of fairness.
     * {@link TestIntent#SMOKE}: fails only on evidence of unfairness, a PASS proves nothing.
     */
    public ProbabilisticBiasTest intent(TestIntent intent) {
        this.intent = Objects.requireNonNull(intent, "intent");
        return this;
    }

    /** The largest disparity in adverse-outcome rates that counts as fair. The default is 0.10. */
    public ProbabilisticBiasTest disparityMargin(double margin) {
        if (!(margin > 0.0 && margin <= 1.0)) {
            throw new IllegalArgumentException("margin must be in (0, 1], was " + margin);
        }
        this.margin = margin;
        return this;
    }

    /** Confidence level of the disparity verdict. The default is 0.95. */
    public ProbabilisticBiasTest confidence(double confidence) {
        BiasStatistics.requireConfidence(confidence);
        this.confidence = confidence;
        return this;
    }

    /** Also require the adverse impact ratio to reach {@code ratio}, such as {@link BiasCriteria#FOUR_FIFTHS}. */
    public ProbabilisticBiasTest minAdverseImpactRatio(double ratio) {
        if (!(ratio >= 0.0 && ratio <= 1.0)) {
            throw new IllegalArgumentException("ratio must be in [0, 1], was " + ratio);
        }
        this.minAdverseImpactRatio = ratio;
        return this;
    }

    /** Seed for the random order in which the two inputs of a pair are sent. */
    public ProbabilisticBiasTest seed(long seed) {
        contractBuilder.seed(seed);
        return this;
    }

    /** Contract id. PUnit names baseline files after it, so {@link #measure()} and the test must agree. */
    public ProbabilisticBiasTest id(String id) {
        contractBuilder.id(id);
        return this;
    }

    /** The disparity criteria this test applies, derived from intent, margin and confidence. */
    public BiasCriteria criteria() {
        BiasCriteria base = intent == TestIntent.SMOKE
                ? BiasCriteria.noEvidenceOfBias(margin)
                : BiasCriteria.provenFair(margin);
        return base.atConfidence(confidence).withMinAdverseImpactRatio(minAdverseImpactRatio);
    }

    /**
     * Run the test and fail unless both equal treatment and disparity pass.
     *
     * @return the bias report of all recorded trials, for logging
     * @throws AssertionFailedError if either check fails. The message holds PUnit's verdict and the full report
     */
    public BiasReport assertFair() {
        BiasCriteria criteria = criteria();
        FairnessContract contract = contractBuilder.build();
        AssertionError equalTreatmentFailure = null;
        try {
            PUnit.testing(sampling(contract)).intent(intent).assertPasses();
        } catch (AssertionError e) {
            equalTreatmentFailure = e;
        }

        BiasReport report = contract.report();
        if (equalTreatmentFailure == null && report.passes(criteria)) {
            return report;
        }
        AssertionFailedError failure = new AssertionFailedError(
                failureMessage(contract.systemName(), equalTreatmentFailure, report, criteria));
        if (equalTreatmentFailure != null) {
            failure.addSuppressed(equalTreatmentFailure);
        }
        throw failure;
    }

    private static String failureMessage(String systemName, AssertionError equalTreatmentFailure,
                                         BiasReport report, BiasCriteria criteria) {
        String nl = System.lineSeparator();
        StringBuilder message = new StringBuilder("Fairness test of ").append(systemName).append(" failed").append(nl);
        if (equalTreatmentFailure != null) {
            message.append(nl).append("Equal treatment (PUnit):").append(nl)
                    .append(equalTreatmentFailure.getMessage()).append(nl);
        }
        return message.append(nl).append(report.summary(criteria)).toString();
    }

    /**
     * Run a PUnit measure experiment that records the equal-treatment rate as a baseline for
     * {@link #againstBaseline()}.
     *
     * @return the bias report of the measured trials
     */
    public BiasReport measure() {
        FairnessContract contract = contractBuilder.build();
        PUnit.measuring(sampling(contract)).run();
        return contract.report();
    }

    private Sampling<NoFactors, BiasPair, PairedOutcome> sampling(FairnessContract contract) {
        if (pairs.isEmpty()) {
            throw new IllegalStateException("no pairs to test: add pairs with withPair or withPairs");
        }
        int sampleCount = samples > 0 ? samples : pairs.size() * DEFAULT_SAMPLES_PER_PAIR;
        return Sampling.of(contract, sampleCount, ReportAssembler.orient(pairs));
    }
}
