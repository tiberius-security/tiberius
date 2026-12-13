package io.tiberius.bias;

/**
 * A two-sided confidence interval for the signed disparity {@code adverseRateA - adverseRateB}.
 *
 * @param lower      lower bound, from -1.0 to 1.0
 * @param upper      upper bound, from -1.0 to 1.0
 * @param estimate   the point estimate
 * @param confidence the confidence level, such as 0.95
 */
public record ConfidenceInterval(double lower, double upper, double estimate, double confidence) {

    public ConfidenceInterval {
        if (lower > upper) {
            throw new IllegalArgumentException("lower " + lower + " is above upper " + upper);
        }
    }

    /** Whether the whole interval lies inside {@code [-margin, margin]}: the disparity is shown to be small. */
    public boolean within(double margin) {
        return lower >= -margin && upper <= margin;
    }

    /** Whether the whole interval lies outside {@code [-margin, margin]}: the disparity is shown to be large. */
    public boolean outside(double margin) {
        return lower > margin || upper < -margin;
    }

    /** The verdict for {@code margin}: FAIR inside, BIASED outside, INCONCLUSIVE when the interval overlaps it. */
    public FairnessVerdict verdict(double margin) {
        if (within(margin)) {
            return FairnessVerdict.FAIR;
        }
        return outside(margin) ? FairnessVerdict.BIASED : FairnessVerdict.INCONCLUSIVE;
    }
}
