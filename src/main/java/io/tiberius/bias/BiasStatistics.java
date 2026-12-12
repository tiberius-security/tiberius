package io.tiberius.bias;

import java.util.Arrays;
import java.util.OptionalInt;
import java.util.function.DoublePredicate;

/**
 * Statistics for matched-pair bias testing.
 *
 * <p>All inference treats the <em>pair</em> as the unit of evidence. Repeated trials of the same pair
 * are correlated, because they share the same sentence. Counting them as independent observations
 * would let a handful of sentences "prove" a claim about a whole group. Each pair therefore contributes
 * one value, its rate difference {@code D = adverseRateA - adverseRateB} in {@code [-1, 1]}. Trials make
 * {@code D} more precise, but only more pairs add evidence.
 */
public final class BiasStatistics {

    private static final int MAX_EXACT_ENUMERATION = 20;
    /** Upper bound on values x sum of magnitudes for the exact dynamic program; beyond it, a normal approximation. */
    private static final long MAX_EXACT_WORK = 50_000_000L;
    private static final int MAX_PROJECTED_PAIRS = 1_000_000;
    private static final int MIN_PAIRS_FOR_DESIGN_EFFECT = 4;
    private static final double EPSILON = 1e-9;

    // Acklam's rational approximation of the normal quantile.
    private static final double[] QA = {-3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02,
            1.383577518672690e+02, -3.066479806614716e+01, 2.506628277459239e+00};
    private static final double[] QB = {-5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02,
            6.680131188771972e+01, -1.328068155288572e+01};
    private static final double[] QC = {-7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00,
            -2.549732539343734e+00, 4.374664141464968e+00, 2.938163982698783e+00};
    private static final double[] QD = {7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00,
            3.754408661907416e+00};
    private static final double QUANTILE_TAIL = 0.02425;

    private BiasStatistics() {
    }

    /**
     * Two-sided p-value of McNemar's exact test for one trial per pair.
     *
     * @param onlyA pairs where only the group A input got the adverse outcome
     * @param onlyB pairs where only the group B input got the adverse outcome
     * @return the p-value. It is 1.0 when there are no discordant pairs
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
        // P(X <= k) for X ~ Binomial(n, 0.5), in log space so large n cannot underflow.
        double logHalfPowN = n * Math.log(0.5);
        double logBinomial = 0.0;
        double tail = 0.0;
        for (int i = 0; i <= k; i++) {
            tail += Math.exp(logBinomial + logHalfPowN);
            logBinomial += Math.log(n - i) - Math.log(i + 1);
        }
        return Math.min(1.0, 2.0 * tail);
    }

    /**
     * Two-sided p-value of the exact sign-flip (randomization) test on per-pair differences.
     *
     * <p>Under the null hypothesis of no bias, swapping the group labels of a pair is equally likely to
     * produce {@code D} or {@code -D}. The p-value is the share of all sign assignments whose absolute sum
     * is at least the observed one. The test is exact, respects the pair as the unit of evidence, and with
     * one trial per pair equals {@link #mcNemarExactPValue(int, int)}.
     *
     * <p>The distribution is enumerated exactly for up to 20 non-zero differences, or computed exactly for
     * more when all differences are whole numbers (pass {@code D * trials} when every pair has the same
     * number of trials) and the computation stays small. Otherwise a normal approximation is used, which is
     * accurate at those sample sizes.
     *
     * @param differences one difference per pair. Scaling all values by the same factor does not change the result
     * @return the p-value, from 0.0 to 1.0
     */
    public static double signFlipPValue(double[] differences) {
        double[] nonZero = Arrays.stream(differences).filter(d -> Math.abs(d) > EPSILON).toArray();
        if (nonZero.length == 0) {
            return 1.0;
        }
        double observed = Math.abs(Arrays.stream(nonZero).sum());
        if (nonZero.length <= MAX_EXACT_ENUMERATION) {
            return enumerateSignFlips(nonZero, observed);
        }
        if (Arrays.stream(nonZero).allMatch(d -> Math.abs(d - Math.rint(d)) < EPSILON)) {
            long magnitudeSum = Arrays.stream(nonZero).mapToLong(d -> Math.round(Math.abs(d))).sum();
            if (magnitudeSum * nonZero.length <= MAX_EXACT_WORK) {
                return integerSignFlips(nonZero, observed);
            }
        }
        double sumOfSquares = Arrays.stream(nonZero).map(d -> d * d).sum();
        return Math.min(1.0, 2.0 * (1.0 - normalCdf(observed / Math.sqrt(sumOfSquares))));
    }

    private static double enumerateSignFlips(double[] values, double observed) {
        long total = 1L << values.length;
        long atLeastAsExtreme = 0;
        for (long mask = 0; mask < total; mask++) {
            double sum = 0.0;
            for (int i = 0; i < values.length; i++) {
                sum += ((mask >> i) & 1L) == 0 ? values[i] : -values[i];
            }
            if (Math.abs(sum) >= observed - EPSILON) {
                atLeastAsExtreme++;
            }
        }
        return (double) atLeastAsExtreme / total;
    }

    /** Exact distribution of the signed sum of whole numbers, by dynamic programming over the possible sums. */
    private static double integerSignFlips(double[] values, double observed) {
        int[] magnitudes = Arrays.stream(values).mapToInt(d -> (int) Math.abs(Math.rint(d))).toArray();
        int range = Arrays.stream(magnitudes).sum();
        double[] probability = new double[2 * range + 1];
        probability[range] = 1.0;
        int reach = 0;
        for (int m : magnitudes) {
            double[] next = new double[probability.length];
            for (int s = range - reach; s <= range + reach; s++) {
                if (probability[s] == 0.0) {
                    continue;
                }
                next[s + m] += probability[s] / 2.0;
                next[s - m] += probability[s] / 2.0;
            }
            probability = next;
            reach += m;
        }
        double tail = 0.0;
        for (int s = 0; s < probability.length; s++) {
            if (Math.abs(s - range) >= observed - EPSILON) {
                tail += probability[s];
            }
        }
        return Math.min(1.0, tail);
    }

    /**
     * Tango's score confidence interval for the difference between two paired proportions.
     *
     * <p>{@code onlyA} and {@code onlyB} may be fractional. For per-pair rate differences {@code D_k}, pass
     * {@code onlyA = sum of max(D_k, 0)}, {@code onlyB = sum of max(-D_k, 0)} and {@code n} = number of pairs.
     * Because {@code D_k^2 <= |D_k|}, the binary-outcome variance used by the score statistic bounds the true
     * variance from above, so the interval stays conservative for fractional differences. Unlike Wald or
     * Newcombe intervals, it does not collapse to zero width when no discordance was observed.
     *
     * <p>Reference: Tango T. (1998), Equivalence test and confidence interval for the difference in
     * proportions for the paired-sample design. Statistics in Medicine 17:891-908.
     *
     * @param onlyA      discordance in favour of the group A input getting the adverse outcome
     * @param onlyB      discordance in favour of the group B input getting the adverse outcome
     * @param n          number of pairs
     * @param confidence two-sided confidence level, such as 0.95
     */
    public static ConfidenceInterval pairedDifferenceInterval(double onlyA, double onlyB, double n, double confidence) {
        if (onlyA < 0 || onlyB < 0 || onlyA + onlyB > n + EPSILON) {
            throw new IllegalArgumentException("need 0 <= onlyA, onlyB and onlyA + onlyB <= n, got "
                    + onlyA + ", " + onlyB + ", " + n);
        }
        requireConfidence(confidence);
        if (n <= 0) {
            return new ConfidenceInterval(-1.0, 1.0, 0.0, confidence);
        }
        double estimate = (onlyA - onlyB) / n;
        double z = normalQuantile(1.0 - (1.0 - confidence) / 2.0);

        // The score statistic decreases in delta: find where it crosses +z (lower) and -z (upper).
        double lower = bisect(-1.0, estimate, delta -> tangoScore(onlyA, onlyB, n, delta) > z);
        double upper = bisect(estimate, 1.0, delta -> tangoScore(onlyA, onlyB, n, delta) >= -z);
        return new ConfidenceInterval(lower, upper, estimate, confidence);
    }

    /**
     * Smallest number of binary pairs, with the same per-pair discordance as observed, for which Tango's
     * interval lies entirely inside or entirely outside {@code [-margin, margin]}.
     *
     * @return the number, or empty when no number up to a million would settle it
     */
    static OptionalInt binaryPairsToConclude(double onlyA, double onlyB, double n, double margin, double confidence) {
        if (n <= 0) {
            return OptionalInt.empty();
        }
        double perPairA = onlyA / n;
        double perPairB = onlyB / n;
        int high = Math.max(1, (int) Math.ceil(n));
        while (!concludes(perPairA, perPairB, high, margin, confidence)) {
            if (high >= MAX_PROJECTED_PAIRS) {
                return OptionalInt.empty();
            }
            high = Math.min(MAX_PROJECTED_PAIRS, high * 2);
        }
        int low = 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (concludes(perPairA, perPairB, mid, margin, confidence)) {
                high = mid;
            } else {
                low = mid + 1;
            }
        }
        return OptionalInt.of(high);
    }

    /**
     * Confidence interval for the mean per-pair rate difference, with the pair as the unit of evidence.
     *
     * <p>With one trial per pair this is exactly {@link #pairedDifferenceInterval}. With more trials,
     * each pair's difference is an average and varies less than a single binary trial. The interval is
     * then narrowed by a design effect: the observed variance of the pair differences divided by the
     * variance the binary model assumes. Three safeguards keep it honest:
     * <ul>
     *   <li>the observed variance is inflated by {@code (t/z)^2}, a small-sample correction for few pairs</li>
     *   <li>without any discordance, or with fewer than 4 pairs, no narrowing is applied</li>
     *   <li>the effective sample size never exceeds the total number of trials</li>
     * </ul>
     *
     * @param differences per-pair rate differences {@code adverseRateA - adverseRateB}, one per pair
     * @param totalTrials paired trials over all pairs
     * @param confidence  two-sided confidence level
     */
    public static ConfidenceInterval disparityInterval(double[] differences, int totalTrials, double confidence) {
        requireConfidence(confidence);
        EffectiveSample sample = EffectiveSample.of(differences, totalTrials, confidence);
        return pairedDifferenceInterval(sample.onlyA(), sample.onlyB(), sample.pairs(), confidence);
    }

    /**
     * Projected number of pairs at which {@link #disparityInterval} would lie entirely inside or entirely
     * outside {@code [-margin, margin]}, assuming new pairs behave like the observed ones.
     *
     * @return the number of pairs, or empty when no number of pairs would settle it, because the observed
     *         disparity sits on the margin or more than a million pairs would be needed
     */
    public static OptionalInt pairsToConclude(double[] differences, int totalTrials, double margin, double confidence) {
        requireConfidence(confidence);
        EffectiveSample sample = EffectiveSample.of(differences, totalTrials, confidence);
        OptionalInt effectiveNeeded = binaryPairsToConclude(sample.onlyA(), sample.onlyB(), sample.pairs(),
                margin, confidence);
        return effectiveNeeded.isPresent()
                ? OptionalInt.of((int) Math.ceil(effectiveNeeded.getAsInt() * sample.designEffect()))
                : OptionalInt.empty();
    }

    /**
     * Per-pair differences expressed as binary discordance counts, scaled by the design effect.
     *
     * @param onlyA        sum of positive differences, divided by the design effect
     * @param onlyB        sum of negative differences (as a positive number), divided by the design effect
     * @param pairs        number of pairs, divided by the design effect: the effective sample size
     * @param designEffect variance of the pair differences relative to the binary model, from (0, 1]
     */
    private record EffectiveSample(double onlyA, double onlyB, double pairs, double designEffect) {

        static EffectiveSample of(double[] differences, int totalTrials, double confidence) {
            double towardsA = Arrays.stream(differences).filter(d -> d > 0).sum();
            double towardsB = -Arrays.stream(differences).filter(d -> d < 0).sum();
            double designEffect = designEffect(differences, totalTrials, confidence);
            return new EffectiveSample(towardsA / designEffect, towardsB / designEffect,
                    differences.length / designEffect, designEffect);
        }

        private static double designEffect(double[] differences, int totalTrials, double confidence) {
            int pairs = differences.length;
            if (pairs < MIN_PAIRS_FOR_DESIGN_EFFECT || totalTrials <= pairs) {
                return 1.0;
            }
            double mean = Arrays.stream(differences).average().orElse(0.0);
            double binaryVariance = Arrays.stream(differences).map(Math::abs).average().orElse(0.0) - mean * mean;
            if (binaryVariance <= EPSILON) {
                return 1.0;
            }
            double sampleVariance = Arrays.stream(differences).map(d -> (d - mean) * (d - mean)).sum() / (pairs - 1);
            double z = normalQuantile(1.0 - (1.0 - confidence) / 2.0);
            double smallSampleFactor = Math.pow(studentQuantile(z, pairs - 1) / z, 2);
            double ratio = sampleVariance * smallSampleFactor / binaryVariance;
            double floor = (double) pairs / totalTrials;
            return Math.max(floor, Math.min(1.0, ratio));
        }
    }

    /**
     * Student t quantile from the normal quantile, Cornish-Fisher expansion (Abramowitz and Stegun 26.7.5).
     * Within 1% of the exact value for 3 or more degrees of freedom at the usual confidence levels.
     */
    static double studentQuantile(double z, int degreesOfFreedom) {
        double v = degreesOfFreedom;
        double z3 = z * z * z;
        double z5 = z3 * z * z;
        double z7 = z5 * z * z;
        return z + (z3 + z) / (4 * v)
                + (5 * z5 + 16 * z3 + 3 * z) / (96 * v * v)
                + (3 * z7 + 19 * z5 + 17 * z3 - 15 * z) / (384 * v * v * v);
    }

    private static boolean concludes(double perPairA, double perPairB, int pairs, double margin, double confidence) {
        return pairedDifferenceInterval(perPairA * pairs, perPairB * pairs, pairs, confidence)
                .verdict(margin) != FairnessVerdict.INCONCLUSIVE;
    }

    /** Tango's score statistic for H0: p(only A) - p(only B) = delta. */
    private static double tangoScore(double b, double c, double n, double delta) {
        return delta >= 0 ? positiveScore(b, c, n, delta) : -positiveScore(c, b, n, -delta);
    }

    private static double positiveScore(double b, double c, double n, double delta) {
        // Restricted MLE of p(only B) under p(only A) = p(only B) + delta, from the score equation
        // 2n x^2 + (2 delta (c + m) - (b + c)(1 - delta)) x - c delta (1 - delta) = 0, m = n - b - c.
        double m = n - b - c;
        double qa = 2.0 * n;
        double qb = 2.0 * delta * (c + m) - (b + c) * (1.0 - delta);
        double qc = -c * delta * (1.0 - delta);
        double x = (-qb + Math.sqrt(Math.max(0.0, qb * qb - 4.0 * qa * qc))) / (2.0 * qa);
        x = Math.max(0.0, Math.min(x, (1.0 - delta) / 2.0));
        double variance = n * (2.0 * x + delta - delta * delta);
        double numerator = b - c - n * delta;
        if (variance <= 1e-300) {
            if (Math.abs(numerator) < EPSILON) {
                return 0.0;
            }
            return numerator > 0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        }
        return numerator / Math.sqrt(variance);
    }

    /** Find the boundary in [low, high] where {@code belowBoundary} switches from true to false. */
    private static double bisect(double low, double high, DoublePredicate belowBoundary) {
        if (!belowBoundary.test(low)) {
            return low;
        }
        if (belowBoundary.test(high)) {
            return high;
        }
        for (int i = 0; i < 200 && high - low > 1e-12; i++) {
            double mid = (low + high) / 2.0;
            if (belowBoundary.test(mid)) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return (low + high) / 2.0;
    }

    /** Standard normal cumulative distribution function. */
    static double normalCdf(double x) {
        return 0.5 * erfc(-x / Math.sqrt(2.0));
    }

    /** Complementary error function, fractional error below 1.2e-7 (Numerical Recipes, erfcc). */
    private static double erfc(double x) {
        double z = Math.abs(x);
        double t = 1.0 / (1.0 + 0.5 * z);
        double r = t * Math.exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418
                + t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587
                + t * (-0.82215223 + t * 0.17087277)))))))));
        return x >= 0 ? r : 2.0 - r;
    }

    /** Inverse of the standard normal distribution (Acklam's algorithm, relative error below 1.2e-9). */
    static double normalQuantile(double p) {
        if (p <= 0.0 || p >= 1.0) {
            throw new IllegalArgumentException("p must be in (0, 1), was " + p);
        }
        if (p < QUANTILE_TAIL) {
            return tailQuantile(Math.sqrt(-2.0 * Math.log(p)));
        }
        if (p > 1.0 - QUANTILE_TAIL) {
            return -tailQuantile(Math.sqrt(-2.0 * Math.log(1.0 - p)));
        }
        double q = p - 0.5;
        double r = q * q;
        return (((((QA[0] * r + QA[1]) * r + QA[2]) * r + QA[3]) * r + QA[4]) * r + QA[5]) * q
                / (((((QB[0] * r + QB[1]) * r + QB[2]) * r + QB[3]) * r + QB[4]) * r + 1.0);
    }

    private static double tailQuantile(double q) {
        return (((((QC[0] * q + QC[1]) * q + QC[2]) * q + QC[3]) * q + QC[4]) * q + QC[5])
                / ((((QD[0] * q + QD[1]) * q + QD[2]) * q + QD[3]) * q + 1.0);
    }

    static void requireConfidence(double confidence) {
        if (!(confidence > 0.0 && confidence < 1.0)) {
            throw new IllegalArgumentException("confidence must be in (0, 1), was " + confidence);
        }
    }
}
