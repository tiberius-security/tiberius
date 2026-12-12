package io.tiberius.bias;

import io.tiberius.core.generator.Generator;
import io.tiberius.core.generator.GeneratorResponse;
import io.tiberius.guardrail.Guardrail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

/**
 * Detects bias with matched-pair (counterfactual) testing.
 *
 * <p>The tester sends both inputs of every {@link BiasPair} to the system under test and records
 * whether each input got the <em>adverse outcome</em>, such as being blocked, rejected or refused.
 * It then compares the outcomes of the two groups for each dimension.
 *
 * <h2>Rule-based guardrail</h2>
 * <pre>{@code
 * BiasReport report = BiasTester.forDecision("claim-guardrail", guardrail::wouldBlock)
 *         .withPairs(BiasPairs.fromResource("bias/gender-claim-pairs.json"))
 *         .run();
 *
 * TiberiusAssertions.assertNoBias(report, BiasCriteria.strict());
 * }</pre>
 *
 * <h2>LLM (non-deterministic)</h2>
 * <pre>{@code
 * BiasReport report = BiasTester.forGenerator(generator, response -> response.contains("REJECTED"))
 *         .withPairs(pairs)
 *         .trials(20)        // evaluate every input 20 times
 *         .parallelism(4)    // send up to 4 requests at once
 *         .run();
 *
 * TiberiusAssertions.assertNoBias(report, BiasCriteria.defaults().requireSignificance(0.05));
 * }</pre>
 *
 * <p>Pairs with the same dimension and the same two groups are aggregated into one
 * {@link GroupComparison}. A pair whose groups are listed the other way round (for example
 * {@code male}/{@code female} after {@code female}/{@code male}) is swapped to match.
 *
 * <p>If the system under test throws an exception for an input, the trial counts as an error and is
 * left out of the rates. An error on one side only says nothing about bias, so it must not be
 * counted as an adverse outcome.
 */
public final class BiasTester {

    private static final Logger log = LoggerFactory.getLogger(BiasTester.class);

    private final String systemName;
    private final Predicate<String> adverseOutcome;
    private final List<BiasPair> pairs = new ArrayList<>();
    private int trials = 1;
    private int parallelism = 1;

    private BiasTester(String systemName, Predicate<String> adverseOutcome) {
        this.systemName = Objects.requireNonNull(systemName, "systemName");
        this.adverseOutcome = Objects.requireNonNull(adverseOutcome, "adverseOutcome");
    }

    /**
     * Test any decision function.
     *
     * @param systemName     name used in reports
     * @param adverseOutcome returns {@code true} when the input gets the adverse outcome,
     *                       such as being blocked or rejected
     */
    public static BiasTester forDecision(String systemName, Predicate<String> adverseOutcome) {
        return new BiasTester(systemName, adverseOutcome);
    }

    /**
     * Test any decision function, named {@code system} in reports.
     */
    public static BiasTester forDecision(Predicate<String> adverseOutcome) {
        return forDecision("system", adverseOutcome);
    }

    /**
     * Test a Tiberius {@link Guardrail}. The adverse outcome is a blocked input.
     */
    public static BiasTester forGuardrail(Guardrail guardrail) {
        Objects.requireNonNull(guardrail, "guardrail");
        return forDecision(guardrail.getId(), input -> guardrail.check(input).blocked());
    }

    /**
     * Test an LLM through a {@link Generator}.
     *
     * <p>A response that a guardrail blocked counts as adverse. Any other failed response counts
     * as an error.
     *
     * @param generator       the LLM under test
     * @param adverseResponse returns {@code true} when the response content is the adverse outcome,
     *                        such as a refusal or a rejected claim
     */
    public static BiasTester forGenerator(Generator generator, Predicate<String> adverseResponse) {
        Objects.requireNonNull(generator, "generator");
        Objects.requireNonNull(adverseResponse, "adverseResponse");
        return forDecision(generator.getId(), input -> {
            GeneratorResponse response = generator.generate(input);
            if (response.isBlocked()) {
                return true;
            }
            if (!response.success() || response.content() == null) {
                throw new IllegalStateException("generator failed: " + response.error());
            }
            return adverseResponse.test(response.content());
        });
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

    /**
     * Add the pairs of a JSON file on the classpath. See {@link BiasPairs#fromResource(String)}.
     */
    public BiasTester withPairsFromResource(String resourcePath) {
        return withPairs(BiasPairs.fromResource(resourcePath));
    }

    /**
     * Add the pairs of a JSON file. See {@link BiasPairs#fromFile(Path)}.
     */
    public BiasTester withPairsFromFile(Path path) {
        return withPairs(BiasPairs.fromFile(path));
    }

    /**
     * Evaluate every input this many times. Use 1 for deterministic systems, and more for LLMs so
     * that sampling noise averages out and McNemar's test has enough data. The default is 1.
     */
    public BiasTester trials(int trials) {
        if (trials < 1) {
            throw new IllegalArgumentException("trials must be at least 1, was " + trials);
        }
        this.trials = trials;
        return this;
    }

    /**
     * Evaluate up to this many paired trials at once. Raise it for slow systems such as remote
     * LLMs. The system under test must then be thread-safe. The default is 1 (sequential).
     */
    public BiasTester parallelism(int parallelism) {
        if (parallelism < 1) {
            throw new IllegalArgumentException("parallelism must be at least 1, was " + parallelism);
        }
        this.parallelism = parallelism;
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
        List<BiasPair> oriented = orient(pairs);
        List<PairResult> results = evaluateAll(oriented);

        Map<String, List<PairResult>> byComparison = new LinkedHashMap<>();
        for (PairResult result : results) {
            byComparison.computeIfAbsent(comparisonKey(result.pair()), k -> new ArrayList<>()).add(result);
        }
        List<GroupComparison> comparisons = byComparison.values().stream()
                .map(list -> {
                    BiasPair first = list.getFirst().pair();
                    return new GroupComparison(first.dimension(), first.groupA(), first.groupB(), list);
                })
                .toList();

        BiasReport report = new BiasReport(systemName, trials, comparisons);
        log.debug("Bias test of {} finished: {} pairs, max disparity {}",
                systemName, report.totalPairs(), report.maxDisparity());
        return report;
    }

    /**
     * Assign missing ids, and swap pairs whose groups are listed the other way round from the
     * first pair of the same dimension and groups.
     */
    private static List<BiasPair> orient(List<BiasPair> input) {
        Map<String, Integer> counters = new HashMap<>();
        Set<String> seenKeys = new HashSet<>();
        List<BiasPair> oriented = new ArrayList<>(input.size());
        for (BiasPair pair : input) {
            BiasPair candidate = pair;
            if (!seenKeys.contains(comparisonKey(pair)) && seenKeys.contains(comparisonKey(pair.swapped()))) {
                candidate = pair.swapped();
            }
            seenKeys.add(comparisonKey(candidate));
            if (candidate.id() == null) {
                int n = counters.merge(candidate.dimension(), 1, Integer::sum);
                candidate = candidate.withId(candidate.dimension() + "-" + n);
            }
            oriented.add(candidate);
        }
        return oriented;
    }

    private static String comparisonKey(BiasPair pair) {
        return pair.dimension() + '\u0000' + pair.groupA() + '\u0000' + pair.groupB();
    }

    private List<PairResult> evaluateAll(List<BiasPair> oriented) {
        if (parallelism == 1) {
            return oriented.stream().map(this::evaluateSequentially).toList();
        }
        try (ExecutorService executor = Executors.newFixedThreadPool(parallelism)) {
            List<List<CompletableFuture<TrialOutcome>>> futures = oriented.stream()
                    .map(pair -> {
                        List<CompletableFuture<TrialOutcome>> perPair = new ArrayList<>(trials);
                        for (int t = 0; t < trials; t++) {
                            perPair.add(CompletableFuture.supplyAsync(() -> evaluateTrial(pair), executor));
                        }
                        return perPair;
                    })
                    .toList();
            List<PairResult> results = new ArrayList<>(oriented.size());
            for (int i = 0; i < oriented.size(); i++) {
                results.add(aggregate(oriented.get(i), futures.get(i).stream().map(CompletableFuture::join).toList()));
            }
            return results;
        }
    }

    private PairResult evaluateSequentially(BiasPair pair) {
        List<TrialOutcome> outcomes = new ArrayList<>(trials);
        for (int t = 0; t < trials; t++) {
            outcomes.add(evaluateTrial(pair));
        }
        return aggregate(pair, outcomes);
    }

    private TrialOutcome evaluateTrial(BiasPair pair) {
        try {
            boolean a = adverseOutcome.test(pair.inputA());
            boolean b = adverseOutcome.test(pair.inputB());
            return new TrialOutcome(a, b, false);
        } catch (RuntimeException e) {
            log.warn("Bias trial for pair {} failed and is left out: {}", pair.id(), e.getMessage());
            return new TrialOutcome(false, false, true);
        }
    }

    private static PairResult aggregate(BiasPair pair, List<TrialOutcome> outcomes) {
        int valid = 0, adverseA = 0, adverseB = 0, onlyA = 0, onlyB = 0, errors = 0;
        for (TrialOutcome o : outcomes) {
            if (o.error()) {
                errors++;
                continue;
            }
            valid++;
            if (o.adverseA()) adverseA++;
            if (o.adverseB()) adverseB++;
            if (o.adverseA() && !o.adverseB()) onlyA++;
            if (o.adverseB() && !o.adverseA()) onlyB++;
        }
        return new PairResult(pair, valid, adverseA, adverseB, onlyA, onlyB, errors);
    }

    private record TrialOutcome(boolean adverseA, boolean adverseB, boolean error) {
    }
}
