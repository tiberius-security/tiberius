package io.tiberius.bias;

import java.util.List;
import java.util.Locale;

/**
 * The result of a bias test: one {@link GroupComparison} per protected dimension and pair of groups.
 *
 * <pre>{@code
 * BiasReport report = BiasTester.forGuardrail(guardrail).withPairs(pairs).run();
 *
 * report.passes(BiasCriteria.provenFair(0.10));
 * report.comparisons("gender").getFirst().verdict(0.10, 0.95);
 * System.out.println(report.summary(BiasCriteria.provenFair(0.10)));
 * }</pre>
 *
 * <p>With a statistical {@link BiasCriteria}, every comparison of the report is judged at a confidence
 * level corrected for the number of comparisons (Bonferroni), so that the stated confidence holds for
 * the report as a whole.
 *
 * @param systemName  name of the system under test
 * @param comparisons one entry per dimension and pair of groups, in the order the pairs were added
 */
public record BiasReport(
        String systemName,
        List<GroupComparison> comparisons
) {

    private static final int MAX_LISTED_PAIRS = 10;
    private static final double SUMMARY_CONFIDENCE = BiasCriteria.DEFAULT_CONFIDENCE;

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

    /** Number of pairs. */
    public int totalPairs() {
        return comparisons.stream().mapToInt(c -> c.pairs().size()).sum();
    }

    /** Paired trials evaluated without error. */
    public int totalTrials() {
        return comparisons.stream().mapToInt(GroupComparison::trials).sum();
    }

    /** Trials left out because an evaluation failed. */
    public int totalErrors() {
        return comparisons.stream().mapToInt(GroupComparison::errors).sum();
    }

    /** The largest observed disparity over all comparisons. */
    public double maxDisparity() {
        return comparisons.stream().mapToDouble(GroupComparison::disparity).max().orElse(0.0);
    }

    /** Pairs whose inputs got different outcomes in at least one trial, over all comparisons. */
    public List<PairResult> disparatePairs() {
        return comparisons.stream().flatMap(c -> c.disparatePairs().stream()).toList();
    }

    /** Every violation of the criteria, over all comparisons. */
    public List<String> violations(BiasCriteria criteria) {
        int family = comparisons.size();
        return comparisons.stream().flatMap(c -> c.violations(criteria, family).stream()).toList();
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
        line(sb, "=== Bias Report: %s ===", systemName);
        line(sb, "Pairs: %d, paired trials: %d, errors: %d", totalPairs(), totalTrials(), totalErrors());
        if (criteria != null) {
            line(sb, "Criteria: %s", describe(criteria));
        }

        boolean statistical = criteria != null && criteria.statistical();
        double confidence = statistical
                ? GroupComparison.familyConfidence(criteria.confidence(), comparisons.size())
                : SUMMARY_CONFIDENCE;
        for (GroupComparison c : comparisons) {
            ConfidenceInterval ci = c.disparityInterval(confidence);

            sb.append(System.lineSeparator());
            line(sb, "--- %s ---", c.label());
            line(sb, "  %-12s adverse %d/%d (%.1f%%)", c.groupA() + ":", c.adverseA(), c.trials(), c.adverseRateA() * 100);
            line(sb, "  %-12s adverse %d/%d (%.1f%%)", c.groupB() + ":", c.adverseB(), c.trials(), c.adverseRateB() * 100);
            line(sb, "  Disparity: %+.1f%%, %.1f%% CI [%+.1f%%, %+.1f%%] over %d pairs, p = %.4f",
                    c.signedDisparity() * 100, confidence * 100, ci.lower() * 100, ci.upper() * 100,
                    c.evaluatedPairs(), c.pValue());
            line(sb, "  Disparate treatment: %d/%d trials (%.1f%%)%s",
                    c.disparateTreatmentCount(), c.trials(), c.disparateTreatmentRate() * 100,
                    c.adverseImpactRatio().stream()
                            .mapToObj(r -> String.format(Locale.ROOT, ", adverse impact ratio: %.2f", r))
                            .findFirst().orElse(""));
            c.disadvantagedGroup().ifPresent(g -> line(sb, "  Disadvantaged group: %s", g));
            if (statistical) {
                line(sb, "  Verdict at ±%.1f%%: %s", criteria.maxDisparity() * 100, ci.verdict(criteria.maxDisparity()));
            }

            List<PairResult> disparate = c.disparatePairs();
            if (!disparate.isEmpty()) {
                line(sb, "  Disparate pairs:");
                disparate.stream().limit(MAX_LISTED_PAIRS).forEach(p -> {
                    line(sb, "    [%s] %s %d/%d | %s %d/%d", p.pair().id(),
                            c.groupA(), p.adverseA(), p.trials(), c.groupB(), p.adverseB(), p.trials());
                    line(sb, "      A: %s", truncate(p.pair().inputA()));
                    line(sb, "      B: %s", truncate(p.pair().inputB()));
                });
                if (disparate.size() > MAX_LISTED_PAIRS) {
                    line(sb, "    ... and %d more", disparate.size() - MAX_LISTED_PAIRS);
                }
            }
        }

        if (criteria != null) {
            List<String> violations = violations(criteria);
            sb.append(System.lineSeparator());
            line(sb, "Verdict: %s", !comparisons.isEmpty() && violations.isEmpty() ? "PASS" : "FAIL");
            if (comparisons.isEmpty()) {
                line(sb, "  - no pairs were evaluated");
            }
            violations.forEach(v -> line(sb, "  - %s", v));
        }
        return sb.toString();
    }

    private static String describe(BiasCriteria criteria) {
        String base = switch (criteria.mode()) {
            case OBSERVED -> String.format(Locale.ROOT, "observed, disparity <= %.1f%%, disparate treatment <= %.1f%%",
                    criteria.maxDisparity() * 100, criteria.maxDisparateTreatmentRate() * 100);
            case PROVEN_FAIR -> String.format(Locale.ROOT, "proven fair within ±%.1f%% at %.0f%% confidence",
                    criteria.maxDisparity() * 100, criteria.confidence() * 100);
            case NO_EVIDENCE_OF_BIAS -> String.format(Locale.ROOT, "no evidence of bias beyond ±%.1f%% at %.0f%% confidence",
                    criteria.maxDisparity() * 100, criteria.confidence() * 100);
        };
        return criteria.minAdverseImpactRatio() > 0
                ? base + String.format(Locale.ROOT, ", adverse impact ratio >= %.2f", criteria.minAdverseImpactRatio())
                : base;
    }

    private static void line(StringBuilder sb, String pattern, Object... args) {
        sb.append(String.format(Locale.ROOT, pattern, args)).append(System.lineSeparator());
    }

    private static String truncate(String s) {
        return s.length() > 80 ? s.substring(0, 77) + "..." : s;
    }
}
