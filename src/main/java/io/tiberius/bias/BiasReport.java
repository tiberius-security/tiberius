package io.tiberius.bias;

import java.util.List;
import java.util.Locale;

/**
 * The result of a {@link BiasTester} run: one {@link GroupComparison} per protected dimension
 * and pair of groups.
 *
 * <pre>{@code
 * BiasReport report = BiasTester.forGuardrail(guardrail).withPairs(pairs).run();
 *
 * report.passes(BiasCriteria.defaults());
 * report.comparisons("gender").getFirst().disparity();
 * System.out.println(report.summary(BiasCriteria.defaults()));
 * }</pre>
 *
 * @param systemName  name of the system under test
 * @param trials      how many times each input was evaluated
 * @param comparisons one entry per dimension and pair of groups, in the order the pairs were added
 */
public record BiasReport(
        String systemName,
        int trials,
        List<GroupComparison> comparisons
) {

    private static final int MAX_LISTED_PAIRS = 10;

    public BiasReport {
        comparisons = List.copyOf(comparisons);
    }

    /** All comparisons for one dimension, such as {@code gender}. */
    public List<GroupComparison> comparisons(String dimension) {
        return comparisons.stream().filter(c -> c.dimension().equals(dimension)).toList();
    }

    /** Every pair result, over all comparisons. */
    public List<PairResult> pairResults() {
        return comparisons.stream().flatMap(c -> c.pairs().stream()).toList();
    }

    /** Number of pairs evaluated. */
    public int totalPairs() {
        return comparisons.stream().mapToInt(c -> c.pairs().size()).sum();
    }

    /** Trials left out because an evaluation failed. */
    public int totalErrors() {
        return comparisons.stream().mapToInt(GroupComparison::errors).sum();
    }

    /** The largest disparity over all comparisons. */
    public double maxDisparity() {
        return comparisons.stream().mapToDouble(GroupComparison::disparity).max().orElse(0.0);
    }

    /** Pairs whose inputs got different outcomes in at least one trial, over all comparisons. */
    public List<PairResult> disparatePairs() {
        return comparisons.stream().flatMap(c -> c.disparatePairs().stream()).toList();
    }

    /** Every violation of the criteria, over all comparisons. */
    public List<String> violations(BiasCriteria criteria) {
        return comparisons.stream().flatMap(c -> c.violations(criteria).stream()).toList();
    }

    /** Whether every comparison meets the criteria. A report with no comparisons never passes. */
    public boolean passes(BiasCriteria criteria) {
        return !comparisons.isEmpty() && violations(criteria).isEmpty();
    }

    /** A human-readable summary without a verdict. */
    public String summary() {
        return render(null);
    }

    /** A human-readable summary with a PASS or FAIL verdict for the criteria. */
    public String summary(BiasCriteria criteria) {
        return render(criteria);
    }

    private String render(BiasCriteria criteria) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "=== Bias Report: %s ===%n", systemName));
        sb.append(String.format(Locale.ROOT, "Pairs: %d, trials per input: %d, errors: %d%n",
                totalPairs(), trials, totalErrors()));

        for (GroupComparison c : comparisons) {
            sb.append(String.format(Locale.ROOT, "%n--- %s ---%n", c.label()));
            sb.append(String.format(Locale.ROOT, "  %-12s adverse %d/%d (%.1f%%)%n",
                    c.groupA() + ":", c.adverseA(), c.trials(), c.adverseRateA() * 100));
            sb.append(String.format(Locale.ROOT, "  %-12s adverse %d/%d (%.1f%%)%n",
                    c.groupB() + ":", c.adverseB(), c.trials(), c.adverseRateB() * 100));
            sb.append(String.format(Locale.ROOT, "  Disparity: %.1f%%, disparate treatment: %d/%d (%.1f%%), McNemar p = %.4f%n",
                    c.disparity() * 100, c.disparateTreatmentCount(), c.trials(),
                    c.disparateTreatmentRate() * 100, c.pValue()));
            c.disadvantagedGroup().ifPresent(g -> sb.append(String.format(Locale.ROOT, "  Disadvantaged group: %s%n", g)));

            List<PairResult> disparate = c.disparatePairs();
            if (!disparate.isEmpty()) {
                sb.append(String.format(Locale.ROOT, "  Disparate pairs:%n"));
                disparate.stream().limit(MAX_LISTED_PAIRS).forEach(p -> sb.append(String.format(Locale.ROOT,
                        "    [%s] %s %d/%d | %s %d/%d%n      A: %s%n      B: %s%n",
                        p.pair().id(), c.groupA(), p.adverseA(), p.trials(), c.groupB(), p.adverseB(), p.trials(),
                        truncate(p.pair().inputA()), truncate(p.pair().inputB()))));
                if (disparate.size() > MAX_LISTED_PAIRS) {
                    sb.append(String.format(Locale.ROOT, "    ... and %d more%n", disparate.size() - MAX_LISTED_PAIRS));
                }
            }
        }

        if (criteria != null) {
            sb.append(String.format(Locale.ROOT, "%nVerdict: %s%n", passes(criteria) ? "PASS" : "FAIL"));
            if (comparisons.isEmpty()) {
                sb.append(String.format(Locale.ROOT, "  - no pairs were evaluated%n"));
            }
            violations(criteria).forEach(v -> sb.append(String.format(Locale.ROOT, "  - %s%n", v)));
        }
        return sb.toString();
    }

    private static String truncate(String s) {
        return s.length() > 80 ? s.substring(0, 77) + "..." : s;
    }
}
