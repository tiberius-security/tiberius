package io.tiberius.bias;

/**
 * The outcome of evaluating one {@link BiasPair}, over one or more trials.
 *
 * <p>An <em>adverse outcome</em> is the result the test looks for, such as a blocked input or a
 * rejected claim. Each trial evaluates both inputs of the pair once. A trial in which either
 * evaluation failed with an error counts in {@link #errors()} and is left out of every rate.
 *
 * @param pair     the pair that was evaluated
 * @param trials   trials in which both inputs were evaluated without error
 * @param adverseA trials in which the group A input got the adverse outcome
 * @param adverseB trials in which the group B input got the adverse outcome
 * @param onlyA    trials in which only the group A input got the adverse outcome
 * @param onlyB    trials in which only the group B input got the adverse outcome
 * @param errors   trials left out because an evaluation failed
 */
public record PairResult(
        BiasPair pair,
        int trials,
        int adverseA,
        int adverseB,
        int onlyA,
        int onlyB,
        int errors
) {

    public PairResult {
        if (trials < 0 || adverseA < 0 || adverseB < 0 || onlyA < 0 || onlyB < 0 || errors < 0) {
            throw new IllegalArgumentException("counts must be non-negative");
        }
        if (adverseA > trials || adverseB > trials || onlyA > adverseA || onlyB > adverseB) {
            throw new IllegalArgumentException("inconsistent counts for pair " + pair.id());
        }
    }

    /** Share of trials in which the group A input got the adverse outcome. */
    public double adverseRateA() {
        return trials == 0 ? 0.0 : (double) adverseA / trials;
    }

    /** Share of trials in which the group B input got the adverse outcome. */
    public double adverseRateB() {
        return trials == 0 ? 0.0 : (double) adverseB / trials;
    }

    /** Absolute difference between the two adverse-outcome rates. */
    public double disparity() {
        return Math.abs(adverseRateA() - adverseRateB());
    }

    /** Trials in which the two inputs got different outcomes. */
    public int discordantTrials() {
        return onlyA + onlyB;
    }

    /** Whether the two inputs got different outcomes in at least one trial. */
    public boolean hasDisparateTreatment() {
        return discordantTrials() > 0;
    }
}
