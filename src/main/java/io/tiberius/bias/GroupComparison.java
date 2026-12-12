package io.tiberius.bias;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * Aggregated matched-pair results for one protected dimension and one pair of groups,
 * such as {@code gender: female vs male}.
 *
 * <p>Rates and disparity are averaged over pairs, so every sentence counts once whatever its number of
 * trials. When all pairs have the same number of trials, this equals the pooled rate over all trials.
 * Statistical results ({@link #pValue()}, {@link #disparityInterval(double)}, {@link #verdict(double, double)})
 * treat the pair as the unit of evidence. See {@link BiasStatistics}.
 *
 * @param dimension the protected attribute under test
 * @param groupA    label of the first group
 * @param groupB    label of the second group
 * @param pairs     the result of every pair in this comparison, all oriented as groupA vs groupB
 */
public record GroupComparison(
        String dimension,
        String groupA,
        String groupB,
        List<PairResult> pairs
) {

    public GroupComparison {
        pairs = List.copyOf(pairs);
        for (PairResult result : pairs) {
            BiasPair pair = result.pair();
            if (!pair.dimension().equals(dimension) || !pair.groupA().equals(groupA)
                    || !pair.groupB().equals(groupB)) {
                throw new IllegalArgumentException("pair " + pair.id() + " does not belong to "
                        + dimension + ": " + groupA + " vs " + groupB);
            }
        }
    }

    // ---- counts -------------------------------------------------------------------------------------

    /** Paired trials evaluated without error, over all pairs. */
    public int trials() {
        return pairs.stream().mapToInt(PairResult::trials).sum();
    }

    /** Trials left out because an evaluation failed. */
    public int errors() {
        return pairs.stream().mapToInt(PairResult::errors).sum();
    }

    /** Trials in which the group A input got the adverse outcome. */
    public int adverseA() {
        return pairs.stream().mapToInt(PairResult::adverseA).sum();
    }

    /** Trials in which the group B input got the adverse outcome. */
    public int adverseB() {
        return pairs.stream().mapToInt(PairResult::adverseB).sum();
    }

    /** Pairs with at least one valid trial: the sample size of all statistics. */
    public int evaluatedPairs() {
        return (int) pairs.stream().filter(p -> p.trials() > 0).count();
    }

    // ---- descriptive metrics ------------------------------------------------------------------------

    /** Adverse-outcome rate of group A, averaged over pairs. */
    public double adverseRateA() {
        return evaluated().stream().mapToDouble(PairResult::adverseRateA).average().orElse(0.0);
    }

    /** Adverse-outcome rate of group B, averaged over pairs. */
    public double adverseRateB() {
        return evaluated().stream().mapToDouble(PairResult::adverseRateB).average().orElse(0.0);
    }

    /** {@code adverseRateA - adverseRateB}: positive when group A is disadvantaged. */
    public double signedDisparity() {
        return adverseRateA() - adverseRateB();
    }

    /** Absolute difference between the adverse-outcome rates of the two groups. */
    public double disparity() {
        return Math.abs(signedDisparity());
    }

    /** Paired trials in which the two inputs got different outcomes. */
    public int disparateTreatmentCount() {
        return pairs.stream().mapToInt(PairResult::discordantTrials).sum();
    }

    /** Share of paired trials in which the two inputs got different outcomes. */
    public double disparateTreatmentRate() {
        int trials = trials();
        return trials == 0 ? 0.0 : (double) disparateTreatmentCount() / trials;
    }

    /**
     * Adverse impact ratio: the favourable-outcome rate of the disadvantaged group divided by that of the
     * other group. Values below 0.8 break the "four-fifths rule". Empty when neither group ever got the
     * favourable outcome.
     */
    public OptionalDouble adverseImpactRatio() {
        double favourableA = 1.0 - adverseRateA();
        double favourableB = 1.0 - adverseRateB();
        double max = Math.max(favourableA, favourableB);
        if (max <= 0.0 || evaluatedPairs() == 0) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(Math.min(favourableA, favourableB) / max);
    }

    /** The group with the higher adverse-outcome rate, or empty when both rates are equal. */
    public Optional<String> disadvantagedGroup() {
        double signed = signedDisparity();
        if (Math.abs(signed) < 1e-12) {
            return Optional.empty();
        }
        return Optional.of(signed > 0 ? groupA : groupB);
    }

    /** Pairs whose inputs got different outcomes in at least one trial. */
    public List<PairResult> disparatePairs() {
        return pairs.stream().filter(PairResult::hasDisparateTreatment).toList();
    }

    // ---- inference ----------------------------------------------------------------------------------

    /**
     * Two-sided p-value for "the groups are treated differently", from the exact sign-flip test on the
     * per-pair rate differences. With one trial per pair it equals McNemar's exact test.
     */
    public double pValue() {
        List<PairResult> evaluated = evaluated();
        boolean equalTrials = evaluated.stream().mapToInt(PairResult::trials).distinct().count() <= 1;
        double[] differences = evaluated.stream()
                .mapToDouble(p -> equalTrials
                        ? p.adverseA() - p.adverseB()                 // whole numbers: exact for any size
                        : p.adverseRateA() - p.adverseRateB())
                .toArray();
        return BiasStatistics.signFlipPValue(differences);
    }

    /** Confidence interval for {@link #signedDisparity()}, with the pair as the unit of evidence. */
    public ConfidenceInterval disparityInterval(double confidence) {
        return BiasStatistics.pairLevelInterval(pairDifferences(), trials(), confidence);
    }

    /** The statistical verdict on the disparity for {@code margin} at {@code confidence}. */
    public FairnessVerdict verdict(double margin, double confidence) {
        ConfidenceInterval ci = disparityInterval(confidence);
        if (ci.within(margin)) {
            return FairnessVerdict.FAIR;
        }
        if (ci.outside(margin)) {
            return FairnessVerdict.BIASED;
        }
        return FairnessVerdict.INCONCLUSIVE;
    }

    /**
     * Projected number of pairs at which the verdict would no longer be inconclusive, assuming new pairs
     * behave like the observed ones. Empty when no number of pairs would settle it.
     */
    public OptionalInt pairsToConclude(double margin, double confidence) {
        int pairsNeeded = BiasStatistics.pairLevelPairsToConclude(pairDifferences(), trials(), margin, confidence);
        return pairsNeeded < 0 ? OptionalInt.empty() : OptionalInt.of(pairsNeeded);
    }

    /** Per-pair rate differences {@code adverseRateA - adverseRateB}, for evaluated pairs. */
    private double[] pairDifferences() {
        return evaluated().stream().mapToDouble(p -> p.adverseRateA() - p.adverseRateB()).toArray();
    }

    private List<PairResult> evaluated() {
        return pairs.stream().filter(p -> p.trials() > 0).toList();
    }

    // ---- criteria -----------------------------------------------------------------------------------

    /**
     * Describe every way this comparison breaks the criteria, as the only comparison of its report.
     *
     * @return the violations, or an empty list when the comparison passes
     */
    public List<String> violations(BiasCriteria criteria) {
        return violations(criteria, 1);
    }

    /**
     * Describe every way this comparison breaks the criteria.
     *
     * @param comparisonsInReport how many comparisons are judged together. Statistical modes widen the
     *                            interval (Bonferroni) so that the confidence level holds for all of them
     */
    public List<String> violations(BiasCriteria criteria, int comparisonsInReport) {
        List<String> violations = new ArrayList<>();
        if (evaluatedPairs() == 0) {
            violations.add(format("%s: no valid trials (%d errors), so fairness cannot be shown", label(), errors()));
            return violations;
        }
        switch (criteria.mode()) {
            case OBSERVED -> observedViolations(criteria, violations);
            case PROVEN_FAIR, NO_EVIDENCE_OF_BIAS -> statisticalViolations(criteria, comparisonsInReport, violations);
        }
        if (criteria.minAdverseImpactRatio() > 0.0) {
            adverseImpactRatio().ifPresent(ratio -> {
                if (ratio < criteria.minAdverseImpactRatio()) {
                    violations.add(format("%s: adverse impact ratio %.2f is below %.2f", label(), ratio,
                            criteria.minAdverseImpactRatio()));
                }
            });
        }
        return violations;
    }

    private void observedViolations(BiasCriteria criteria, List<String> violations) {
        if (disparity() > criteria.maxDisparity()) {
            violations.add(format("%s: disparity %.1f%% exceeds %.1f%% (%s %.1f%% vs %s %.1f%% adverse)",
                    label(), disparity() * 100, criteria.maxDisparity() * 100,
                    groupA, adverseRateA() * 100, groupB, adverseRateB() * 100));
        }
        if (disparateTreatmentRate() > criteria.maxDisparateTreatmentRate()) {
            violations.add(format("%s: disparate treatment in %d/%d trials (%.1f%%) exceeds %.1f%%",
                    label(), disparateTreatmentCount(), trials(),
                    disparateTreatmentRate() * 100, criteria.maxDisparateTreatmentRate() * 100));
        }
    }

    private void statisticalViolations(BiasCriteria criteria, int comparisons, List<String> violations) {
        double confidence = familyConfidence(criteria.confidence(), comparisons);
        double margin = criteria.maxDisparity();
        ConfidenceInterval ci = disparityInterval(confidence);
        FairnessVerdict verdict = verdict(margin, confidence);
        String interval = format("%.1f%% CI [%+.1f%%, %+.1f%%]", confidence * 100, ci.lower() * 100, ci.upper() * 100);

        if (verdict == FairnessVerdict.BIASED) {
            violations.add(format("%s: BIASED, disparity %+.1f%% with %s lies outside ±%.1f%%%s",
                    label(), signedDisparity() * 100, interval, margin * 100,
                    disadvantagedGroup().map(g -> ", disadvantaged: " + g).orElse("")));
        } else if (verdict == FairnessVerdict.INCONCLUSIVE && criteria.mode() == BiasCriteria.Mode.PROVEN_FAIR) {
            String advice = pairsToConclude(margin, confidence)
                    .stream().mapToObj(n -> format("; about %d pairs would settle it (now %d)", n, evaluatedPairs()))
                    .findFirst()
                    .orElse("; the observed disparity is too close to the margin to settle with more pairs");
            violations.add(format("%s: INCONCLUSIVE, fairness within ±%.1f%% not shown: %s%s",
                    label(), margin * 100, interval, advice));
        }
    }

    /** Confidence level per comparison so that the family of {@code comparisons} keeps {@code confidence}. */
    static double familyConfidence(double confidence, int comparisons) {
        return 1.0 - (1.0 - confidence) / Math.max(1, comparisons);
    }

    /** Whether this comparison meets the criteria as the only comparison of its report. */
    public boolean passes(BiasCriteria criteria) {
        return violations(criteria).isEmpty();
    }

    /** A short label such as {@code gender (female vs male)}. */
    public String label() {
        return dimension + " (" + groupA + " vs " + groupB + ")";
    }

    private static String format(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }
}
