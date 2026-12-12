package io.tiberius.bias;

/**
 * Statistics for matched-pair bias testing.
 */
public final class BiasStatistics {

    private BiasStatistics() {
    }

    /**
     * Two-sided p-value of McNemar's exact test.
     *
     * <p>McNemar's test is the standard significance test for paired binary outcomes. It looks only
     * at the discordant pairs. When there is no bias, an adverse outcome for group A alone is as
     * likely as one for group B alone, so {@code onlyA} follows Binomial(onlyA + onlyB, 0.5).
     * The test is exact, so it is valid for the small samples typical of bias test suites.
     *
     * @param onlyA paired trials where only the group A input got the adverse outcome
     * @param onlyB paired trials where only the group B input got the adverse outcome
     * @return the p-value, from 0.0 to 1.0. It is 1.0 when there are no discordant trials
     */
    public static double mcNemarExactPValue(int onlyA, int onlyB) {
        if (onlyA < 0 || onlyB < 0) {
            throw new IllegalArgumentException("counts must be non-negative: onlyA=" + onlyA + ", onlyB=" + onlyB);
        }
        int n = onlyA + onlyB;
        if (n == 0) {
            return 1.0;
        }
        int k = Math.min(onlyA, onlyB);

        // Sum P(X <= k) for X ~ Binomial(n, 0.5) in log space so large n cannot underflow.
        double logHalfPowN = n * Math.log(0.5);
        double logBinomial = 0.0; // log C(n, 0)
        double tail = 0.0;
        for (int i = 0; i <= k; i++) {
            tail += Math.exp(logBinomial + logHalfPowN);
            logBinomial += Math.log(n - i) - Math.log(i + 1);
        }
        return Math.min(1.0, 2.0 * tail);
    }
}
