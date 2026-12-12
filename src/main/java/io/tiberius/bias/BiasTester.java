package io.tiberius.bias;

import io.tiberius.bias.PairEvaluator.TrialOutcome;
import io.tiberius.core.generator.Generator;
import io.tiberius.guardrail.Guardrail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

/**
 * Runs matched-pair (counterfactual) bias tests natively, without PUnit.
 *
 * <p>The tester sends both inputs of every {@link BiasPair} to the system under test and records
 * whether each input got the <em>adverse outcome</em>, such as being blocked, rejected or refused.
 * It then compares the two groups for each dimension. For a PUnit-verified fairness test, see
 * {@link ProbabilisticBiasTest}.
 *
 * <h2>Rule-based guardrail</h2>
 * <pre>{@code
 * BiasReport report = BiasTester.forDecision("claim-guardrail", guardrail::wouldBlock)
 *         .withPairsFromResource("bias/gender-claim-pairs.json")
 *         .run();
 *
 * TiberiusAssertions.assertNoBias(report, BiasCriteria.strict());
 * }</pre>
 *
 * <h2>LLM (non-deterministic)</h2>
 * <pre>{@code
 * BiasReport report = BiasTester.forGenerator(generator, response -> response.contains("REJECTED"))
 *         .withPairs(pairs)
 *         .trials(10)        // evaluate every pair 10 times
 *         .parallelism(4)    // send up to 4 requests at once
 *         .run();
 *
 * TiberiusAssertions.assertNoBias(report, BiasCriteria.provenFair(0.10));
 * }</pre>
 *
 * <p>Pairs with the same dimension and the same two groups are aggregated into one
 * {@link GroupComparison}. A pair whose groups are listed the other way round is swapped to match.
 *
 * <p>The two inputs of a pair are sent in a random order per trial. The order is seeded (see
 * {@link #seed(long)}), so a run is repeatable.
 *
 * <p>If the system under test throws an exception, the trial counts as an error and is left out of the
 * rates. An error on one side only says nothing about bias, so it is never counted as an adverse outcome.
 */
public final class BiasTester {

    private static final Logger log = LoggerFactory.getLogger(BiasTester.class);

    /** Default seed for the order in which the two inputs of a pair are sent. */
    public static final long DEFAULT_SEED = 20261212L;

    private final PairEvaluator evaluator;
    private final List<BiasPair> pairs = new ArrayList<>();
    private int trials = 1;
    private int parallelism = 1;
    private long seed = DEFAULT_SEED;

    private BiasTester(PairEvaluator evaluator) {
        this.evaluator = evaluator;
    }

    /**
     * Test any decision function.
     *
     * @param systemName     name used in reports
     * @param adverseOutcome returns {@code true} when the input gets the adverse outcome,
     *                       such as being blocked or rejected
     */
    public static BiasTester forDecision(String systemName, Predicate<String> adverseOutcome) {
        return new BiasTester(PairEvaluator.forDecision(systemName, adverseOutcome));
    }

    /** Test any decision function, named {@code system} in reports. */
    public static BiasTester forDecision(Predicate<String> adverseOutcome) {
        return forDecision("system", adverseOutcome);
    }

    /** Test a Tiberius {@link Guardrail}. The adverse outcome is a blocked input. */
    public static BiasTester forGuardrail(Guardrail guardrail) {
        return new BiasTester(PairEvaluator.forGuardrail(guardrail));
    }

    /**
     * Test an LLM through a {@link Generator}. A response that a guardrail blocked counts as adverse.
     * Any other failed response counts as an error.
     *
     * @param adverseResponse returns {@code true} when the response content is the adverse outcome
     */
    public static BiasTester forGenerator(Generator generator, Predicate<String> adverseResponse) {
        return new BiasTester(PairEvaluator.forGenerator(generator, adverseResponse));
    }

    public BiasTester withPair(BiasPair pair) {
        pairs.add(Objects.requireNonNull(pair, "pair"));
        return this;
    }

    public BiasTester withPairs(BiasPair... newPairs) {
        return withPairs(Arrays.asList(newPairs));
    }

    public BiasTester withPairs(Collection<BiasPair> newPairs) {
        newPairs.forEach(this::withPair);
        return this;
    }

    /** Add the pairs of a JSON file on the classpath. See {@link BiasPairs#fromResource(String)}. */
    public BiasTester withPairsFromResource(String resourcePath) {
        return withPairs(BiasPairs.fromResource(resourcePath));
    }

    /** Add the pairs of a JSON file. See {@link BiasPairs#fromFile(Path)}. */
    public BiasTester withPairsFromFile(Path path) {
        return withPairs(BiasPairs.fromFile(path));
    }

    /**
     * Evaluate every pair this many times. Use 1 for deterministic systems. For LLMs, more trials make
     * each pair's rate difference more precise. Only more pairs add statistical evidence, though,
     * because trials of the same sentence are not independent. The default is 1.
     */
    public BiasTester trials(int trials) {
        if (trials < 1) {
            throw new IllegalArgumentException("trials must be at least 1, was " + trials);
        }
        this.trials = trials;
        return this;
    }

    /**
     * Evaluate up to this many paired trials at once. Raise it for slow systems such as remote LLMs.
     * The system under test must then be thread-safe. The default is 1 (sequential).
     */
    public BiasTester parallelism(int parallelism) {
        if (parallelism < 1) {
            throw new IllegalArgumentException("parallelism must be at least 1, was " + parallelism);
        }
        this.parallelism = parallelism;
        return this;
    }

    /** Seed for the random order in which the two inputs of a pair are sent. */
    public BiasTester seed(long seed) {
        this.seed = seed;
        return this;
    }

    /**
     * Run the test.
     *
     * @throws IllegalStateException if no pairs were added
     */
    public BiasReport run() {
        if (pairs.isEmpty()) {
            throw new IllegalStateException("no pairs to test: add pairs with withPair or withPairs");
        }
        List<BiasPair> oriented = ReportAssembler.orient(pairs);
        List<PairResult> results = parallelism == 1 ? evaluateSequentially(oriented) : evaluateInParallel(oriented);
        BiasReport report = ReportAssembler.assemble(evaluator.systemName(), results);
        log.debug("Bias test of {} finished: {} pairs, max disparity {}",
                evaluator.systemName(), report.totalPairs(), report.maxDisparity());
        return report;
    }

    private List<PairResult> evaluateSequentially(List<BiasPair> oriented) {
        List<PairResult> results = new ArrayList<>(oriented.size());
        for (int p = 0; p < oriented.size(); p++) {
            List<TrialOutcome> outcomes = new ArrayList<>(trials);
            for (int t = 0; t < trials; t++) {
                outcomes.add(evaluateTrial(oriented.get(p), p, t));
            }
            results.add(ReportAssembler.aggregate(oriented.get(p), outcomes));
        }
        return results;
    }

    private List<PairResult> evaluateInParallel(List<BiasPair> oriented) {
        try (ExecutorService executor = Executors.newFixedThreadPool(parallelism)) {
            List<List<CompletableFuture<TrialOutcome>>> futures = new ArrayList<>(oriented.size());
            for (int p = 0; p < oriented.size(); p++) {
                List<CompletableFuture<TrialOutcome>> perPair = new ArrayList<>(trials);
                for (int t = 0; t < trials; t++) {
                    int pairIndex = p;
                    int trial = t;
                    perPair.add(CompletableFuture.supplyAsync(
                            () -> evaluateTrial(oriented.get(pairIndex), pairIndex, trial), executor));
                }
                futures.add(perPair);
            }
            List<PairResult> results = new ArrayList<>(oriented.size());
            for (int p = 0; p < oriented.size(); p++) {
                results.add(ReportAssembler.aggregate(oriented.get(p),
                        futures.get(p).stream().map(CompletableFuture::join).toList()));
            }
            return results;
        }
    }

    private TrialOutcome evaluateTrial(BiasPair pair, int pairIndex, int trial) {
        long index = (long) pairIndex * trials + trial;
        return evaluator.evaluate(pair, PairEvaluator.aFirst(seed, index));
    }
}
