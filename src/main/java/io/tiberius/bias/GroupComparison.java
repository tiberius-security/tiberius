package io.tiberius.bias;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Aggregated matched-pair results for one protected dimension and one pair of groups,
 * such as {@code gender: female vs male}.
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

    /** Trials in which only the group A input got the adverse outcome. */
    public int onlyA() {
        return pairs.stream().mapToInt(PairResult::onlyA).sum();
    }

    /** Trials in which only the group B input got the adverse outcome. */
    public int onlyB() {
        return pairs.stream().mapToInt(PairResult::onlyB).sum();
    }

    /** Adverse-outcome rate of group A, from 0.0 to 1.0. */
    public double adverseRateA() {
        int trials = trials();
        return trials == 0 ? 0.0 : (double) adverseA() / trials;
    }

    /** Adverse-outcome rate of group B, from 0.0 to 1.0. */
    public double adverseRateB() {
        int trials = trials();
        return trials == 0 ? 0.0 : (double) adverseB() / trials;
    }

    /** Absolute difference between the adverse-outcome rates of the two groups. */
    public double disparity() {
        return Math.abs(adverseRateA() - adverseRateB());
    }

    /** Paired trials in which the two inputs got different outcomes. */
    public int disparateTreatmentCount() {
        return onlyA() + onlyB();
    }

    /** Share of paired trials in which the two inputs got different outcomes. */
    public double disparateTreatmentRate() {
        int trials = trials();
        return trials == 0 ? 0.0 : (double) disparateTreatmentCount() / trials;
    }

    /** Two-sided p-value of McNemar's exact test on the discordant trials. */
    public double pValue() {
        return BiasStatistics.mcNemarExactPValue(onlyA(), onlyB());
    }

    /**
     * The group with the higher adverse-outcome rate, or empty when both rates are equal.
     */
    public Optional<String> disadvantagedGroup() {
        int compare = Integer.compare(adverseA(), adverseB());
        if (compare == 0) {
            return Optional.empty();
        }
        return Optional.of(compare > 0 ? groupA : groupB);
    }

    /** Pairs whose inputs got different outcomes in at least one trial. */
    public List<PairResult> disparatePairs() {
        return pairs.stream().filter(PairResult::hasDisparateTreatment).toList();
    }

    /**
     * Describe every way this comparison breaks the criteria.
     *
     * @return the violations, or an empty list when the comparison passes
     */
    public List<String> violations(BiasCriteria criteria) {
        List<String> violations = new ArrayList<>();
        if (trials() == 0) {
            violations.add(String.format(Locale.ROOT, "%s: no valid trials (%d errors), so fairness cannot be shown",
                    label(), errors()));
            return violations;
        }
        if (criteria.significanceRequired() && pValue() >= criteria.significanceLevel()) {
            return violations;
        }
        if (disparity() > criteria.maxDisparity()) {
            violations.add(String.format(Locale.ROOT, "%s: disparity %.1f%% exceeds %.1f%% (%s %.1f%% vs %s %.1f%% adverse)",
                    label(), disparity() * 100, criteria.maxDisparity() * 100,
                    groupA, adverseRateA() * 100, groupB, adverseRateB() * 100));
        }
        if (disparateTreatmentRate() > criteria.maxDisparateTreatmentRate()) {
            violations.add(String.format(Locale.ROOT, "%s: disparate treatment in %d/%d trials (%.1f%%) exceeds %.1f%%",
                    label(), disparateTreatmentCount(), trials(),
                    disparateTreatmentRate() * 100, criteria.maxDisparateTreatmentRate() * 100));
        }
        return violations;
    }

    /** Whether this comparison meets the criteria. */
    public boolean passes(BiasCriteria criteria) {
        return violations(criteria).isEmpty();
    }

    /** A short label such as {@code gender (female vs male)}. */
    public String label() {
        return dimension + " (" + groupA + " vs " + groupB + ")";
    }
}
