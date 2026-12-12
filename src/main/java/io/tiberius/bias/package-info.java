/**
 * Bias detection with matched-pair (counterfactual) testing and probabilistic verdicts.
 *
 * <p>Each test case is a {@link io.tiberius.bias.BiasPair}: two inputs that are identical except for a
 * protected attribute such as gender, age or ethnicity. A fair system gives both inputs the same outcome.
 *
 * <h2>Two ways to run</h2>
 * <ul>
 *   <li>{@link io.tiberius.bias.BiasTester}: native runner with repeated trials and parallelism. Judge the
 *       resulting {@link io.tiberius.bias.BiasReport} with {@link io.tiberius.bias.BiasCriteria}.</li>
 *   <li>{@link io.tiberius.bias.ProbabilisticBiasTest}: PUnit verifies the equal-treatment rate
 *       ({@link io.tiberius.bias.FairnessContract}) and Tiberius verifies the disparity, in one assertion.</li>
 * </ul>
 *
 * <h2>Statistics</h2>
 * <ul>
 *   <li>The pair is the unit of evidence: repeated trials of one sentence make its estimate more precise,
 *       but only more pairs add evidence.</li>
 *   <li>Verdicts are three-valued ({@link io.tiberius.bias.FairnessVerdict}): FAIR, BIASED or INCONCLUSIVE.
 *       Missing evidence is never reported as fairness.</li>
 *   <li>Disparity interval: Tango score interval on per-pair differences, with a design-effect correction
 *       for repeated trials. Significance: exact sign-flip test, equal to McNemar's exact test for one
 *       trial per pair. Bonferroni correction across comparisons.</li>
 * </ul>
 *
 * <h2>Example</h2>
 * <pre>{@code
 * List<BiasPair> pairs = BiasPairs.counterfactual("gender", "female", "male")
 *         .template("{name} reported water damage")
 *         .substitute("name", femaleNames, maleNames)
 *         .build();
 *
 * ProbabilisticBiasTest.forGenerator(claimsLlm, response -> response.contains("REJECTED"))
 *         .withPairs(pairs)
 *         .samples(600)
 *         .assertFair();
 * }</pre>
 *
 * @see io.tiberius.junit.TiberiusAssertions#assertNoBias(BiasReport, BiasCriteria)
 */
package io.tiberius.bias;
