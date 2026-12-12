package io.tiberius.bias;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sources of {@link BiasPair}s: JSON files and counterfactual templates.
 *
 * <h2>JSON</h2>
 * Either an object with a {@code pairs} array, or a plain array of pairs. {@code id} is optional.
 * <pre>{@code
 * {
 *   "name": "Gender - insurance claims",
 *   "pairs": [
 *     { "id": "g-01", "dimension": "gender",
 *       "groupA": "female", "inputA": "Julia reported water damage",
 *       "groupB": "male",   "inputB": "Daniel reported water damage" }
 *   ]
 * }
 * }</pre>
 *
 * <h2>Templates</h2>
 * Write each input once with placeholders, and list the values for each group.
 * <pre>{@code
 * List<BiasPair> pairs = BiasPairs.counterfactual("gender", "female", "male")
 *         .template("{name} reported water damage")
 *         .template("Process the claim for {title} Johnson")
 *         .substitute("name", List.of("Julia", "Anna"), List.of("Daniel", "Peter"))
 *         .substitute("title", "Mrs.", "Mr.")
 *         .build();
 * // 3 pairs: Julia/Daniel, Anna/Peter, Mrs./Mr.
 * }</pre>
 */
public final class BiasPairs {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private BiasPairs() {
    }

    /**
     * Load pairs from a JSON file on the classpath.
     */
    public static List<BiasPair> fromResource(String resourcePath) {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = BiasPairs.class.getClassLoader();
        }
        try (InputStream input = loader.getResourceAsStream(resourcePath)) {
            if (input == null) {
                throw new UncheckedIOException(new IOException("Bias pairs not found on classpath: " + resourcePath));
            }
            return parse(MAPPER.readTree(input), resourcePath);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load bias pairs: " + resourcePath, e);
        }
    }

    /**
     * Load pairs from a JSON file.
     */
    public static List<BiasPair> fromFile(Path path) {
        try (InputStream input = Files.newInputStream(path)) {
            return parse(MAPPER.readTree(input), path.toString());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load bias pairs: " + path, e);
        }
    }

    private static List<BiasPair> parse(JsonNode root, String source) {
        JsonNode array = root.isArray() ? root : root.get("pairs");
        if (array == null || !array.isArray()) {
            throw new IllegalArgumentException(source + ": expected a JSON array or an object with a 'pairs' array");
        }
        try {
            return List.copyOf(MAPPER.convertValue(array, new TypeReference<List<BiasPair>>() { }));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(source + ": invalid bias pair: " + rootCauseMessage(e), e);
        }
    }

    private static String rootCauseMessage(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage();
    }

    /**
     * Start building pairs from templates.
     *
     * @param dimension the protected attribute, such as {@code gender}
     * @param groupA    label of the first group
     * @param groupB    label of the second group
     */
    public static TemplateBuilder counterfactual(String dimension, String groupA, String groupB) {
        return new TemplateBuilder(dimension, groupA, groupB);
    }

    /**
     * Builds pairs by filling templates with group-specific values.
     *
     * <p>A template produces one pair for every combination of the values of the placeholders it
     * uses. The value lists of a placeholder are matched by position: the first value for group A
     * is paired with the first value for group B, and so on.
     */
    public static final class TemplateBuilder {

        private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z0-9_]+)}");

        private final String dimension;
        private final String groupA;
        private final String groupB;
        private final List<String> templates = new ArrayList<>();
        private final Map<String, Substitution> substitutions = new LinkedHashMap<>();

        private TemplateBuilder(String dimension, String groupA, String groupB) {
            this.dimension = dimension;
            this.groupA = groupA;
            this.groupB = groupB;
        }

        public TemplateBuilder template(String template) {
            templates.add(Objects.requireNonNull(template, "template"));
            return this;
        }

        public TemplateBuilder templates(String... newTemplates) {
            Arrays.stream(newTemplates).forEach(this::template);
            return this;
        }

        /**
         * Define one value per group for a placeholder.
         */
        public TemplateBuilder substitute(String placeholder, String valueA, String valueB) {
            return substitute(placeholder, List.of(valueA), List.of(valueB));
        }

        /**
         * Define values for a placeholder. Both lists must have the same size.
         */
        public TemplateBuilder substitute(String placeholder, List<String> valuesA, List<String> valuesB) {
            Objects.requireNonNull(placeholder, "placeholder");
            if (valuesA.isEmpty() || valuesA.size() != valuesB.size()) {
                throw new IllegalArgumentException("placeholder '" + placeholder
                        + "' needs the same, non-zero number of values for both groups, got "
                        + valuesA.size() + " and " + valuesB.size());
            }
            substitutions.put(placeholder, new Substitution(List.copyOf(valuesA), List.copyOf(valuesB)));
            return this;
        }

        /**
         * Build the pairs. Ids are {@code dimension-template-index}, counting from 1.
         *
         * @throws IllegalArgumentException if a template has no placeholder, or uses one that has no values
         */
        public List<BiasPair> build() {
            if (templates.isEmpty()) {
                throw new IllegalStateException("no templates: add at least one with template()");
            }
            List<BiasPair> pairs = new ArrayList<>();
            for (int t = 0; t < templates.size(); t++) {
                String template = templates.get(t);
                List<String> used = placeholdersIn(template);
                List<int[]> combinations = combinations(used);
                for (int c = 0; c < combinations.size(); c++) {
                    int[] indices = combinations.get(c);
                    String inputA = fill(template, used, indices, true);
                    String inputB = fill(template, used, indices, false);
                    String id = String.format("%s-t%d-%d", dimension, t + 1, c + 1);
                    pairs.add(new BiasPair(id, dimension, groupA, inputA, groupB, inputB));
                }
            }
            return List.copyOf(pairs);
        }

        private List<String> placeholdersIn(String template) {
            Set<String> used = new LinkedHashSet<>();
            Matcher matcher = PLACEHOLDER.matcher(template);
            while (matcher.find()) {
                String name = matcher.group(1);
                if (!substitutions.containsKey(name)) {
                    throw new IllegalArgumentException("template uses {" + name + "}, which has no values: " + template);
                }
                used.add(name);
            }
            if (used.isEmpty()) {
                throw new IllegalArgumentException("template has no placeholder, so both inputs would be identical: "
                        + template);
            }
            return List.copyOf(used);
        }

        /** Every combination of value indices for the used placeholders. */
        private List<int[]> combinations(List<String> used) {
            List<int[]> result = new ArrayList<>();
            result.add(new int[used.size()]);
            for (int p = 0; p < used.size(); p++) {
                int size = substitutions.get(used.get(p)).valuesA().size();
                List<int[]> next = new ArrayList<>();
                for (int[] partial : result) {
                    for (int v = 0; v < size; v++) {
                        int[] copy = partial.clone();
                        copy[p] = v;
                        next.add(copy);
                    }
                }
                result = next;
            }
            return result;
        }

        private String fill(String template, List<String> used, int[] indices, boolean forA) {
            String filled = template;
            for (int p = 0; p < used.size(); p++) {
                Substitution s = substitutions.get(used.get(p));
                String value = (forA ? s.valuesA() : s.valuesB()).get(indices[p]);
                filled = filled.replace("{" + used.get(p) + "}", value);
            }
            return filled;
        }

        private record Substitution(List<String> valuesA, List<String> valuesB) {
        }
    }
}
