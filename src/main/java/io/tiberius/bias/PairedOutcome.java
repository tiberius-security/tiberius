package io.tiberius.bias;

/**
 * The outcome of one paired trial: the output type of {@link FairnessContract} for PUnit.
 *
 * @param pair     the pair that was evaluated
 * @param adverseA whether the group A input got the adverse outcome
 * @param adverseB whether the group B input got the adverse outcome
 */
public record PairedOutcome(BiasPair pair, boolean adverseA, boolean adverseB) {

    /** Whether both inputs got the same outcome. This is the postcondition PUnit checks. */
    public boolean treatedEqually() {
        return adverseA == adverseB;
    }
}
