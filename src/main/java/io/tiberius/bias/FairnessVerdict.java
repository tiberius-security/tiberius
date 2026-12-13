package io.tiberius.bias;

/**
 * Statistical verdict on the disparity between two groups, for a margin and a confidence level.
 *
 * <p>Like a PUnit verdict, it never mistakes missing evidence for a result:
 * too few pairs give {@link #INCONCLUSIVE}, not a pass.
 */
public enum FairnessVerdict {

    /** The confidence interval lies inside {@code [-margin, margin]}: the disparity is shown to be small. */
    FAIR,

    /** The confidence interval lies outside {@code [-margin, margin]}: the disparity is shown to be large. */
    BIASED,

    /** The confidence interval overlaps the margin: the data cannot tell. More pairs are needed. */
    INCONCLUSIVE
}
