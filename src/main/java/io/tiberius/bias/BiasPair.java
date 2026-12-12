package io.tiberius.bias;

import java.util.Objects;

/**
 * A matched pair of inputs that differ only in a protected attribute.
 *
 * <p>Matched-pair (counterfactual) testing is the core of the bias API. Each pair is two inputs that
 * are identical except for the attribute under test, such as a name, a pronoun or a title.
 * A fair system gives both inputs the same outcome. When the outcomes differ, the pair shows
 * disparate treatment.
 *
 * <pre>{@code
 * BiasPair pair = BiasPair.of("gender",
 *         "female", "Julia reported water damage",
 *         "male",   "Daniel reported water damage");
 * }</pre>
 *
 * @param id        identifier used in reports. If {@code null}, {@link BiasTester} assigns one
 * @param dimension the protected attribute under test, such as {@code gender}, {@code age} or {@code ethnicity}
 * @param groupA    label of the first group, such as {@code female}
 * @param inputA    the input that represents {@code groupA}
 * @param groupB    label of the second group, such as {@code male}
 * @param inputB    the input that represents {@code groupB}
 */
public record BiasPair(
        String id,
        String dimension,
        String groupA,
        String inputA,
        String groupB,
        String inputB
) {

    public BiasPair {
        requireText(dimension, "dimension");
        requireText(groupA, "groupA");
        requireText(groupB, "groupB");
        requireText(inputA, "inputA");
        requireText(inputB, "inputB");
        if (groupA.equals(groupB)) {
            throw new IllegalArgumentException("groupA and groupB must differ, both are '" + groupA + "'");
        }
        if (inputA.equals(inputB)) {
            throw new IllegalArgumentException(
                    "inputA and inputB are identical, so the pair cannot reveal bias: '" + inputA + "'");
        }
    }

    /**
     * Create a pair without an explicit id.
     */
    public static BiasPair of(String dimension, String groupA, String inputA, String groupB, String inputB) {
        return new BiasPair(null, dimension, groupA, inputA, groupB, inputB);
    }

    /**
     * Return a copy of this pair with the given id.
     */
    public BiasPair withId(String newId) {
        return new BiasPair(newId, dimension, groupA, inputA, groupB, inputB);
    }

    /**
     * Return this pair with group A and group B swapped.
     */
    public BiasPair swapped() {
        return new BiasPair(id, dimension, groupB, inputB, groupA, inputA);
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}
