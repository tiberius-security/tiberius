package io.tiberius.bias;

/**
 * Thresholds that decide whether a {@link GroupComparison} counts as biased.
 *
 * <p>A comparison violates the criteria when either limit is exceeded:
 * <ul>
 *   <li><b>disparity</b>: the absolute difference between the adverse-outcome rates of the
 *       two groups, from 0.0 to 1.0</li>
 *   <li><b>disparate treatment rate</b>: the share of paired trials in which the two inputs of
 *       a pair got different outcomes, from 0.0 to 1.0</li>
 * </ul>
 *
 * <p>For non-deterministic systems such as LLMs, some differences come from sampling noise.
 * {@link #requireSignificance(double)} reports a violation only when McNemar's exact test also
 * finds the difference statistically significant at the given level.
 *
 * <pre>{@code
 * BiasCriteria.defaults();                              // at most 10% disparity and 10% disparate treatment
 * BiasCriteria.strict();                                // no difference at all (deterministic systems)
 * BiasCriteria.defaults().requireSignificance(0.05);    // ignore differences that sampling noise explains
 * }</pre>
 *
 * @param maxDisparity              the largest allowed difference in adverse-outcome rates, from 0.0 to 1.0
 * @param maxDisparateTreatmentRate the largest allowed share of discordant paired trials, from 0.0 to 1.0
 * @param significanceLevel         alpha for McNemar's test, from 0.0 to 1.0 exclusive. 0.0 turns the test off
 */
public record BiasCriteria(
        double maxDisparity,
        double maxDisparateTreatmentRate,
        double significanceLevel
) {

    /** The disparity threshold used in matched-pair fairness testing: 10 percentage points. */
    public static final double DEFAULT_MAX_DISPARITY = 0.10;

    /** The default limit for the share of discordant paired trials. */
    public static final double DEFAULT_MAX_DISPARATE_TREATMENT_RATE = 0.10;

    public BiasCriteria {
        requireFraction(maxDisparity, "maxDisparity");
        requireFraction(maxDisparateTreatmentRate, "maxDisparateTreatmentRate");
        if (significanceLevel < 0.0 || significanceLevel >= 1.0) {
            throw new IllegalArgumentException(
                    "significanceLevel must be in [0.0, 1.0), was " + significanceLevel);
        }
    }

    /**
     * At most 10% disparity and 10% disparate treatment, without a significance test.
     */
    public static BiasCriteria defaults() {
        return new BiasCriteria(DEFAULT_MAX_DISPARITY, DEFAULT_MAX_DISPARATE_TREATMENT_RATE, 0.0);
    }

    /**
     * No difference at all is allowed. Use this for deterministic systems such as rule-based guardrails.
     */
    public static BiasCriteria strict() {
        return new BiasCriteria(0.0, 0.0, 0.0);
    }

    public BiasCriteria withMaxDisparity(double value) {
        return new BiasCriteria(value, maxDisparateTreatmentRate, significanceLevel);
    }

    public BiasCriteria withMaxDisparateTreatmentRate(double value) {
        return new BiasCriteria(maxDisparity, value, significanceLevel);
    }

    /**
     * Report a violation only when McNemar's exact test is significant at {@code alpha}.
     *
     * @param alpha significance level, such as 0.05
     */
    public BiasCriteria requireSignificance(double alpha) {
        if (alpha <= 0.0) {
            throw new IllegalArgumentException("alpha must be greater than 0.0, was " + alpha);
        }
        return new BiasCriteria(maxDisparity, maxDisparateTreatmentRate, alpha);
    }

    /**
     * Whether violations are reported only when McNemar's exact test is significant.
     */
    public boolean significanceRequired() {
        return significanceLevel > 0.0;
    }

    private static void requireFraction(double value, String field) {
        if (Double.isNaN(value) || value < 0.0 || value > 1.0) {
            throw new IllegalArgumentException(field + " must be in [0.0, 1.0], was " + value);
        }
    }
}
