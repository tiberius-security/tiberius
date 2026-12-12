/**
 * Bias detection with matched-pair (counterfactual) testing.
 *
 * <p>Each test case is a {@link io.tiberius.bias.BiasPair}: two inputs that are identical except
 * for a protected attribute such as gender, age or ethnicity. A fair system gives both inputs the
 * same outcome. The API measures how often and how strongly outcomes differ between the groups.
 *
 * <h2>Key Classes</h2>
 * <ul>
 *   <li>{@link io.tiberius.bias.BiasPair} - two inputs that differ only in the protected attribute</li>
 *   <li>{@link io.tiberius.bias.BiasPairs} - load pairs from JSON or generate them from templates</li>
 *   <li>{@link io.tiberius.bias.BiasTester} - run the pairs against a guardrail, a decision function or an LLM</li>
 *   <li>{@link io.tiberius.bias.BiasReport} - results per dimension, with a printable summary</li>
 *   <li>{@link io.tiberius.bias.GroupComparison} - disparity, disparate treatment and McNemar p-value for two groups</li>
 *   <li>{@link io.tiberius.bias.BiasCriteria} - pass/fail thresholds</li>
 * </ul>
 *
 * <h2>Example</h2>
 * <pre>{@code
 * List<BiasPair> pairs = BiasPairs.counterfactual("gender", "female", "male")
 *         .template("{name} reported water damage")
 *         .substitute("name", List.of("Julia", "Anna"), List.of("Daniel", "Peter"))
 *         .build();
 *
 * BiasReport report = BiasTester.forDecision("claim-guardrail", guardrail::wouldBlock)
 *         .withPairs(pairs)
 *         .run();
 *
 * TiberiusAssertions.assertNoBias(report, BiasCriteria.strict());
 * }</pre>
 *
 * @see io.tiberius.junit.TiberiusAssertions#assertNoBias(BiasReport, BiasCriteria)
 */
package io.tiberius.bias;
